/*
 * Copyright (C) 2015 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.type;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for Java {@link Enum} types.
 * This class provides serialization, deserialization, and database operations for enum constants.
 * It supports name (string), ordinal (numeric), and code (numeric, via an inherited or directly declared
 * public {@code int code()} method, or a public {@code int intValue()} method when {@code code()} is absent)
 * representations of enums, and handles custom JSON/XML field names through annotations.
 *
 * <p>{@code EnumType} instances are typically obtained through {@link TypeFactory} and support conversion
 * between enum values and their string/numeric representations. The configured representation controls
 * JDBC persistence and streaming JSON/XML output; {@link #stringOf(Enum)} itself returns the constant name
 * unless a JSON value accessor is configured.</p>
 *
 * <p>An enum annotated with a {@code @JsonXmlValue}/{@code @JsonXmlCreator} (or Jackson {@code @JsonValue}/
 * {@code @JsonCreator}) pair is written and read through those members and the pair takes precedence over the
 * configured representation, even {@code ORDINAL} or {@code CODE}. An enum carrying only a Jackson
 * {@code @JsonValue} (no creator) is also supported: its constants' values form a reverse map, so
 * {@link #valueOf(String)} and the {@code ResultSet} reads accept the value string first and the constant name
 * as a fallback. Two constants with the same value are rejected when the handler is built.</p>
 *
 * <p>When ORDINAL or CODE controls serialization, a JSON/XML name cannot equal the decimal token
 * written for another constant. Such a name would change the constant on a round trip. NAME mode
 * still accepts numeric aliases, and a name such as {@code "01"} does not conflict with the token
 * {@code 1}.</p>
 *
 * <p>The handler always describes the enum class itself: asking for the runtime class of a constant with a body
 * ({@code E.X.getClass()} when {@code X { ... }} overrides a method) yields a handler named after and equal to
 * {@code Type.of(E.class)}, not one named after the synthetic {@code E$1} class.</p>
 *
 * @param <T> the enum type, must extend {@code Enum<T>}
 */
@SuppressWarnings("java:S2160")
public final class EnumType<T extends Enum<T>> extends SingleValueType<T> {
    /** The type name constant for Enum type identification, equal to {@code "Enum"}. */
    public static final String ENUM = Enum.class.getSimpleName();

    private static final String NULL = "null";
    // Ordinals index constants, precomputed codes and optional output aliases directly.
    private final T[] constantsByOrdinal;
    private final Map<Integer, T> constantsByCode;
    private final int[] codesByOrdinal;
    private final String[] aliasesByOrdinal;
    private final Map<String, T> jsonXmlNameEnumMap;
    private final com.landawn.abacus.util.EnumType enumRepresentation;

    /**
     * Reverse map {@code jsonValueType.stringOf(value) -> constant} for an enum with a Jackson {@code @JsonValue}
     * but no creator; {@code null} for every other enum (those with a creator read through it).
     */
    private final Map<String, T> jsonValueEnumMap;

    /** Whether the annotated creator should see the literal "null" as a constant's value. */
    private final boolean claimsNullValue;

    /**
     * Package-private constructor for EnumType using the default NAME representation.
     * This constructor is called by the TypeFactory when no explicit representation is specified.
     *
     * @param enumClassName the fully qualified class name of the enum type
     * @throws IllegalArgumentException if {@code enumClassName} is {@code null}, names no loadable class, or names a class that
     *         is neither an enum nor an enum constant's body class; if the enum's value/creator annotations are invalid; or if
     *         JSON/XML names or creator-less {@code @JsonValue} values are ambiguous between constants.
     */
    EnumType(final String enumClassName) throws IllegalArgumentException {
        this(enumClassName, com.landawn.abacus.util.EnumType.NAME);
    }

    /**
     * Package-private constructor for EnumType with the specified enum representation.
     * This constructor is called by the TypeFactory to create enum type instances.
     *
     * @param className the fully qualified class name of the enum type, or of a constant's body class (which
     *                  resolves to, and is named after, its enum)
     * @param enumRepresentation the representation strategy to use ({@code NAME}, {@code ORDINAL}, or {@code CODE});
     *                           if {@code null}, defaults to {@code NAME}
     * @throws IllegalArgumentException if {@code className} is {@code null}, names no loadable class, or names a class that is
     *         neither an enum nor an enum constant's body class; if the enum's value/creator annotations are invalid; or if numeric codes,
     *         JSON/XML names or creator-less {@code @JsonValue} values are ambiguous between constants,
     *         including a name that matches another constant's serialized ordinal or code.
     * @throws RuntimeException if {@code CODE} representation is configured but the enum class has no
     *         public {@code int code()} or {@code int intValue()} method.
     */
    @SuppressFBWarnings("RCN_REDUNDANT_NULLCHECK_OF_NONNULL_VALUE")
    EnumType(final String className, final com.landawn.abacus.util.EnumType enumRepresentation) throws IllegalArgumentException, RuntimeException {
        this(ClassUtil.forName(className), enumRepresentation);
    }

    /**
     * Builds the lookup tables for an already resolved enum, including a class with a
     * constant-specific body. Ordinary names use the enum's own index. Aliases and custom
     * serialized values can require a separate index so that a value can be read back
     * unambiguously. In code mode each constant's numeric method is evaluated once.
     *
     * @param requestedClass the enum class or the runtime class of one of its constants
     * @param enumRepresentation the requested representation, defaulting to {@code NAME} when null
     * @throws NullPointerException if {@code requestedClass} is null
     * @throws IllegalArgumentException if the class does not identify an enum or its mapping is ambiguous
     * @throws RuntimeException if code mode cannot find a public instance method returning an int
     *         named {@code code} or {@code intValue}
     */
    @SuppressWarnings("unchecked")
    EnumType(final Class<?> requestedClass, final com.landawn.abacus.util.EnumType enumRepresentation) throws IllegalArgumentException, RuntimeException {
        super(enumTypeName(requestedClass, enumRepresentation), (Class<T>) getEnumClass(requestedClass));

        this.enumRepresentation = enumRepresentation == null ? com.landawn.abacus.util.EnumType.NAME : enumRepresentation;
        final T[] enumConstants = typeClass.getEnumConstants();
        final int count = enumConstants.length;
        jsonValueEnumMap = jsonValueType != null && jsonCreatorMethod == null ? HashMap.newHashMap(count) : null;

        Method getCodeMethod = null;
        if (this.enumRepresentation == com.landawn.abacus.util.EnumType.CODE) {
            constantsByOrdinal = null;
            constantsByCode = HashMap.newHashMap(count);
            codesByOrdinal = new int[count];

            // Numeric enums such as Month and YesNo expose intValue() instead of code().
            getCodeMethod = getPublicIntMethod(typeClass, "code");

            if (getCodeMethod == null) {
                getCodeMethod = getPublicIntMethod(typeClass, "intValue");
            }

            if (getCodeMethod == null) {
                throw new RuntimeException(
                        "No method: public int code() (or public int intValue()) found in enum class: " + ClassUtil.getCanonicalClassName(typeClass));
            }

            // The method is public, but a non-public enum (e.g. a private nested enum) still denies reflective access
            // from this library, so open it (as SingleValueType/NumberType do for their detected members).
            ClassUtil.setAccessibleQuietly(getCodeMethod, true);
        } else {
            constantsByOrdinal = enumConstants;
            constantsByCode = null;
            codesByOrdinal = null;
        }

        String[] aliases = null;
        int aliasCount = 0;
        boolean hasNumericName = false;
        boolean hasNull = false;

        for (final T enumConstant : enumConstants) {
            if (getCodeMethod != null) {
                final int code = ClassUtil.invokeMethod(enumConstant, getCodeMethod);
                final T previous = constantsByCode.putIfAbsent(code, enumConstant);

                if (previous != null) {
                    throw new IllegalArgumentException("Duplicate code " + code + " in enum class " + ClassUtil.getCanonicalClassName(typeClass) + ": "
                            + previous.name() + " and " + enumConstant.name());
                }

                codesByOrdinal[enumConstant.ordinal()] = code;
            }

            final String name = enumConstant.name();
            final String jsonXmlName = getJsonXmlName(enumConstant);
            if (!name.equals(jsonXmlName)) {
                if (aliases == null) {
                    aliases = new String[count];
                }
                aliases[enumConstant.ordinal()] = jsonXmlName;
                aliasCount++;
                hasNumericName |= Strings.isAsciiInteger(jsonXmlName);
            }

            hasNull |= NULL.equals(name);
            hasNumericName |= Strings.isAsciiInteger(name);
        }

        aliasesByOrdinal = jsonValueType == null && this.enumRepresentation == com.landawn.abacus.util.EnumType.NAME ? aliases : null;

        // Enum.valueOf already indexes ordinary constant names. Only aliases, special names
        // in generated classes and a creator-less value codec need our own fallback index.
        if (aliases != null || hasNumericName || hasNull || jsonValueEnumMap != null) {
            jsonXmlNameEnumMap = HashMap.newHashMap(count + aliasCount);
            for (final T constant : enumConstants) {
                if (aliases != null && aliases[constant.ordinal()] != null) {
                    registerJsonXmlName(aliases[constant.ordinal()], constant);
                }
                registerJsonXmlName(constant.name(), constant);
            }
        } else {
            jsonXmlNameEnumMap = null;
        }

        if (jsonValueType != null) {
            // An annotated accessor may claim the literal "null". Read it only once per constant.
            for (final T enumConstant : enumConstants) {
                final String valueStr = super.stringOf(enumConstant);

                hasNull |= NULL.equals(valueStr);

                if (jsonValueEnumMap != null) {
                    // Lone Jackson @JsonValue: the constants' values are the only way back, so they must be unambiguous.
                    final T previous = jsonValueEnumMap.putIfAbsent(valueStr, enumConstant);

                    if (previous != null) {
                        throw new IllegalArgumentException("Duplicate 'JsonValue' value '" + valueStr + "' in enum class "
                                + ClassUtil.getCanonicalClassName(typeClass) + ": " + previous.name() + " and " + enumConstant.name());
                    }
                }
            }
        } else if (this.enumRepresentation != com.landawn.abacus.util.EnumType.NAME && hasNumericName) {
            // Names take precedence on input. Check only the exact tokens serializeTo emits so aliases
            // with a leading plus sign or extra zeros keep their existing meaning.
            for (final T constant : enumConstants) {
                final String token = Integer.toString(numericValue(constant));
                final T alias = jsonXmlNameEnumMap.get(token);

                if (alias != null && alias != constant) {
                    throw new IllegalArgumentException("Ambiguous JSON/XML name '" + token + "' in enum class " + typeClass.getName() + ": " + alias.name()
                            + " uses the " + enumRepresentation + " emitted for " + constant.name());
                }
            }
        }
        claimsNullValue = hasNull;
    }

    /**
     * Returns the enumeration strategy used by this type handler:
     * {@code NAME}, {@code ORDINAL}, or {@code CODE}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EnumType<TimeUnit> nameType = (EnumType<TimeUnit>) (Type) TypeFactory.getType("java.util.concurrent.TimeUnit");
     * nameType.enumerated();   // returns com.landawn.abacus.util.EnumType.NAME
     *
     * EnumType<TimeUnit> ordType = (EnumType<TimeUnit>) (Type) TypeFactory.getType("java.util.concurrent.TimeUnit(ORDINAL)");
     * ordType.enumerated();    // returns com.landawn.abacus.util.EnumType.ORDINAL
     * }</pre>
     *
     * @return the configured enum representation
     */
    public com.landawn.abacus.util.EnumType enumerated() {
        return enumRepresentation;
    }

    /**
     * Indicates whether this enum type is serializable.
     * Enums are always serializable.
     *
     * @return {@code true}, as enums are always serializable
     */
    @Override
    public boolean isSerializable() {
        return true;
    }

    /**
     * Indicates that this handler treats enum constants as immutable values.
     * Enum constants are shared singleton instances; this classification does not prevent an enum class
     * from declaring mutable fields.
     *
     * @return {@code true}, because this handler treats enum constants as immutable
     */
    @Override
    public boolean isImmutable() {
        return true;
    }

    /**
     * Converts an enum value to its string representation.
     * If a custom JSON value type is defined, uses the parent class implementation.
     * Otherwise, returns the enum constant name.
     *
     * @param x the enum value to convert; may be {@code null}
     * @return the enum constant name (or, when a JSON value accessor is configured, that accessor's
     *         string form), or {@code null} if {@code x} is {@code null}
     * @throws RuntimeException if the annotated or auto-detected value accessor throws, propagated unwrapped
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final T x) throws RuntimeException {
        return (jsonValueType == null) ? (x == null ? null : x.name()) : super.stringOf(x);
    }

    /**
     * Converts a string representation back to an enum value.
     * Supports enum names, JSON/XML field names from annotations, and numeric strings.
     * Numeric strings are interpreted as ordinals (or codes when CODE is configured) unless the
     * same string is defined as a JSON/XML name; a numeric string outside the {@code int} range matches
     * no constant.
     * Empty strings return {@code null} for name-based enums; annotated value/creator codecs may claim an empty token.
     * The literal string {@code "null"} returns {@code null} unless some
     * constant claims it - as its name, its JSON/XML name, or its annotated JSON value - in which case that
     * constant is returned instead.
     *
     * <p>For an enum with a {@code @JsonValue}/{@code @JsonCreator} pair the non-null string is converted to the
     * value type and handed to the creator; whatever the creator throws is propagated unwrapped. The literal-null
     * rule is applied before the creator, but only while no constant's annotated value is {@code "null"}; when one
     * is, {@code "null"} reaches the creator like any other value. For an enum with a
     * lone Jackson {@code @JsonValue} the string is looked up in the reverse map of the constants' values, then
     * matched against the constant names (and JSON/XML names) as a fallback; as in the name-based branch, a constant
     * that claims the value {@code "null"} wins over the literal-null rule.</p>
     *
     * <p>A {@code null} input always yields {@code null}; a non-null empty token reaches an annotated codec.</p>
     *
     * <p>This empty-token policy belongs to the shared type codec and also applies when JSON, CSV, XML or JDBC
     * readers delegate to it. An annotated value-only enum with no constant claiming {@code ""} throws
     * {@code IllegalArgumentException}; an annotated creator may accept the empty token or reject it with its
     * own exception. Empty text is therefore not an implicit null for annotated enums. A JSON null, SQL NULL
     * or XML {@code isNull="true"} marker remains distinct from an empty token.</p>
     *
     * @param str the string to convert; may be {@code null} or empty
     * @return the enum value corresponding to the string, or {@code null} for {@code null} input, an empty name-based token,
     *         an unclaimed {@code "null"} literal, or numeric {@code "0"} when no constant maps to {@code 0}
     * @throws IllegalArgumentException if the string matches no constant (name, JSON/XML name, non-zero ordinal/code or
     *         annotated value); for an enum with an annotated creator, whatever that creator throws is propagated
     *         unwrapped instead
     * @see #valueOf(Object)
     * @see #stringOf(Enum)
     */
    @Override
    public T valueOf(final String str) throws IllegalArgumentException {
        if (str == null || jsonValueType == null && str.isEmpty()) {
            return null; // NOSONAR
        }

        if (jsonValueType == null) {
            final T value = jsonXmlNameEnumMap == null ? null : jsonXmlNameEnumMap.get(str);

            if (value != null) {
                return value;
            } else if (NULL.equals(str)) {
                return null; // NOSONAR
            }

            if (Strings.isAsciiInteger(str)) {
                final int intValue;

                try {
                    intValue = Numbers.toInt(str);
                } catch (final ArithmeticException e) {
                    // "99999999999" is "no such constant", not an arithmetic failure.
                    throw new IllegalArgumentException("No " + typeClass.getName() + " for value: " + str, e);
                }

                return valueOf(intValue);
            }
            return Enum.valueOf(typeClass, str);
        } else if (jsonValueEnumMap != null) {
            T value = jsonValueEnumMap.get(str);

            if (value == null) {
                value = jsonXmlNameEnumMap.get(str);
            }

            if (value != null) {
                return value;
            }

            // Same precedence as the name-based branch above: a constant claiming "null" wins over the literal-null rule.
            if (NULL.equals(str)) {
                return null; // NOSONAR
            }

            throw new IllegalArgumentException("No " + typeClass.getName() + " for value: " + str);
        } else if (!claimsNullValue && NULL.equals(str)) {
            return null; // NOSONAR
        } else {
            return super.valueOf(str);
        }
    }

    /**
     * Converts an integer ordinal or code value to its corresponding enum constant.
     * For {@code CODE} representation, the value is matched against the {@code code()} (or {@code intValue()}) values;
     * otherwise it is matched against ordinal values.
     * Returns {@code null} when {@code value} is {@code 0} and no constant is mapped to {@code 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EnumType<TimeUnit> t = (EnumType<TimeUnit>) (Type) TypeFactory.getType("java.util.concurrent.TimeUnit(ORDINAL)");
     * t.valueOf(0);   // returns TimeUnit.NANOSECONDS
     * t.valueOf(2);   // returns TimeUnit.MILLISECONDS
     * t.valueOf(99);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param value the ordinal or code value
     * @return the enum constant for the specified value, or {@code null} if the value is {@code 0} and no constant maps to {@code 0}
     * @throws IllegalArgumentException if no enum constant exists with the given value (and the value is not
     *         {@code 0}).
     */
    public T valueOf(final int value) throws IllegalArgumentException {
        final T result;
        if (constantsByCode != null) {
            result = constantsByCode.get(value);
        } else {
            result = value >= 0 && value < constantsByOrdinal.length ? constantsByOrdinal[value] : null;
        }

        if ((result == null) && (value != 0)) {
            throw new IllegalArgumentException("No " + typeClass.getName() + " for int value: " + value);
        }

        return result;
    }

    private int numericValue(final T constant) {
        final int ordinal = typeClass.cast(constant).ordinal();
        return codesByOrdinal == null ? ordinal : codesByOrdinal[ordinal];
    }

    /**
     * Converts an arbitrary object to an enum constant of this type.
     * An instance of {@link #javaType()} is returned directly. For other non-null inputs, the
     * handler for the input's runtime type produces the text passed to {@link #valueOf(String)}.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the corresponding enum constant, or {@code null} if {@code obj} converts to {@code null}
     * @throws IllegalArgumentException if the non-null object matches no constant of this enum type
     */
    @Override
    public T valueOf(final Object obj) throws IllegalArgumentException {
        if (typeClass.isInstance(obj)) {
            return typeClass.cast(obj);
        }

        return super.valueOf(obj);
    }

    /**
     * Retrieves an enum value from a {@link ResultSet} at the specified column index.
     * The retrieval method depends on the {@code enumRepresentation} setting:
     * <ul>
     *   <li>ORDINAL or CODE: reads the column as an integer and maps it to the enum constant</li>
     *   <li>NAME: reads the column as a string and maps it to the enum constant by name</li>
     *   <li>annotated value member: reads the column as the value type and maps it through the creator, or,
     *       when the enum has no creator, reads the column's string form and matches it against the
     *       constants' values, names and aliases</li>
     * </ul>
     * <p>An enum is expected to be stored either as a {@code String} (its name or annotated value) in a
     * variable-length character column, or as an {@code int} (ordinal, code or annotated value) in an integer
     * column; both forms read back exactly. A blank-padded {@code CHAR(n)} column, or an annotated {@code int}
     * value stored in a {@code DECIMAL} column with a scale, can return text that matches no constant. Annotated
     * values of other types (timestamps, binary, booleans whose text is also a constant name) are not supported
     * by a creator-less enum; declare a creator for them.</p>
     *
     * @param rs          the {@link ResultSet} containing the data
     * @param columnIndex the 1-based column index of the enum value
     * @return the enum value at the specified column, or {@code null} if the column value is SQL {@code NULL}, an empty
     *         {@code ""} string in {@code NAME} mode, an unclaimed {@code "null"} string in {@code NAME} or creator-less
     *         {@code @JsonValue} mode, or {@code 0} when no constant maps to {@code 0}
     * @throws NullPointerException if {@code rs} is null when this method or the selected value type accesses the JDBC resource
     * @throws SQLException if a database access error occurs or the column index is invalid
     * @throws NumberFormatException if an ORDINAL or CODE column value cannot be parsed as an integer
     * @throws ArithmeticException if an ORDINAL or CODE column value is {@code NaN}, infinite, or has an integer part outside the
     *         {@code int} range; a fractional numeric value (for example a {@code DECIMAL} {@code 1.5}) is truncated toward zero
     *         rather than rejected
     * @throws IllegalArgumentException if the stored name, non-zero ordinal/code or annotated value has no matching enum constant
     * @throws RuntimeException if the annotated creator throws (propagated unwrapped), or the column value cannot be converted
     *         to the target type
     */
    @Override
    public T get(final ResultSet rs, final int columnIndex)
            throws NullPointerException, SQLException, NumberFormatException, ArithmeticException, IllegalArgumentException, RuntimeException {
        if (jsonValueType != null && jsonValueEnumMap == null) {
            return super.get(rs, columnIndex);
        } else if (jsonValueType == null && enumRepresentation != com.landawn.abacus.util.EnumType.NAME) {
            final Object intValue = rs.getObject(columnIndex);
            return intValue == null ? null : valueOf(Numbers.toInt(intValue));
        }

        return valueOf(rs.getString(columnIndex));
    }

    /**
     * Retrieves an enum value from a {@link ResultSet} using the specified column label.
     * The retrieval method depends on the {@code enumRepresentation} setting:
     * <ul>
     *   <li>ORDINAL or CODE: reads the column as an integer and maps it to the enum constant</li>
     *   <li>NAME: reads the column as a string and maps it to the enum constant by name</li>
     *   <li>annotated value member: reads the column as the value type and maps it through the creator, or,
     *       when the enum has no creator, reads the column's string form and matches it against the
     *       constants' values, names and aliases</li>
     * </ul>
     * <p>An enum is expected to be stored either as a {@code String} (its name or annotated value) in a
     * variable-length character column, or as an {@code int} (ordinal, code or annotated value) in an integer
     * column; both forms read back exactly. A blank-padded {@code CHAR(n)} column, or an annotated {@code int}
     * value stored in a {@code DECIMAL} column with a scale, can return text that matches no constant. Annotated
     * values of other types (timestamps, binary, booleans whose text is also a constant name) are not supported
     * by a creator-less enum; declare a creator for them.</p>
     *
     * @param rs         the {@link ResultSet} containing the data
     * @param columnName the label of the column containing the enum value
     * @return the enum value in the specified column, or {@code null} if the column value is SQL {@code NULL}, an empty
     *         {@code ""} string in {@code NAME} mode, an unclaimed {@code "null"} string in {@code NAME} or creator-less
     *         {@code @JsonValue} mode, or {@code 0} when no constant maps to {@code 0}
     * @throws NullPointerException if {@code rs} is null when this method or the selected value type accesses the JDBC resource
     * @throws SQLException if a database access error occurs or the column label is not found
     * @throws NumberFormatException if an ORDINAL or CODE column value cannot be parsed as an integer
     * @throws ArithmeticException if an ORDINAL or CODE column value is {@code NaN}, infinite, or has an integer part outside the
     *         {@code int} range; a fractional numeric value (for example a {@code DECIMAL} {@code 1.5}) is truncated toward zero
     *         rather than rejected
     * @throws IllegalArgumentException if the stored name, non-zero ordinal/code or annotated value has no matching enum constant
     * @throws RuntimeException if the annotated creator throws (propagated unwrapped), or the column value cannot be converted
     *         to the target type
     */
    @Override
    public T get(final ResultSet rs, final String columnName)
            throws NullPointerException, SQLException, NumberFormatException, ArithmeticException, IllegalArgumentException, RuntimeException {
        if (jsonValueType != null && jsonValueEnumMap == null) {
            return super.get(rs, columnName);
        } else if (jsonValueType == null && enumRepresentation != com.landawn.abacus.util.EnumType.NAME) {
            final Object intValue = rs.getObject(columnName);
            return intValue == null ? null : valueOf(Numbers.toInt(intValue));
        }

        return valueOf(rs.getString(columnName));
    }

    /**
     * Sets an enum value as a parameter in a {@link PreparedStatement}.
     * The storage method depends on the {@code enumRepresentation} setting:
     * <ul>
     *   <li>ORDINAL or CODE: stores as integer (ordinal or code value); SQL {@code NULL} when {@code x} is {@code null}</li>
     *   <li>NAME: stores as string (enum constant name)</li>
     *   <li>Annotated value member: takes precedence and binds through the annotated value's type handler</li>
     * </ul>
     *
     * @param statement        the {@link PreparedStatement} in which to set the parameter
     * @param columnIndex the 1-based parameter index
     * @param x           the enum value to set; may be {@code null}
     * @throws NullPointerException if {@code statement} is null when this method or the selected value type accesses the JDBC resource
     * @throws SQLException if a database access error occurs or the parameter index is invalid
     * @throws RuntimeException if the annotated or auto-detected value accessor throws, propagated unwrapped
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final T x) throws NullPointerException, SQLException, RuntimeException {
        if (jsonValueType == null) {
            if (enumRepresentation != com.landawn.abacus.util.EnumType.NAME) {
                if (x == null) {
                    statement.setNull(columnIndex, Types.INTEGER);
                } else {
                    statement.setInt(columnIndex, numericValue(x));
                }
            } else {
                statement.setString(columnIndex, (x == null) ? null : x.name());
            }
        } else {
            super.set(statement, columnIndex, x);
        }
    }

    /**
     * Sets an enum value as a named parameter in a {@link CallableStatement}.
     * The storage method depends on the {@code enumRepresentation} setting:
     * <ul>
     *   <li>ORDINAL or CODE: stores as integer (ordinal or code value); SQL {@code NULL} when {@code x} is {@code null}</li>
     *   <li>NAME: stores as string (enum constant name)</li>
     *   <li>Annotated value member: takes precedence and binds through the annotated value's type handler</li>
     * </ul>
     *
     * @param statement          the {@link CallableStatement} in which to set the parameter
     * @param parameterName the name of the parameter to set
     * @param x             the enum value to set; may be {@code null}
     * @throws NullPointerException if {@code statement} is null when this method or the selected value type accesses the JDBC resource
     * @throws SQLException if a database access error occurs or the parameter name is not found
     * @throws RuntimeException if the annotated or auto-detected value accessor throws, propagated unwrapped
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final T x) throws NullPointerException, SQLException, RuntimeException {
        if (jsonValueType == null) {
            if (enumRepresentation != com.landawn.abacus.util.EnumType.NAME) {
                if (x == null) {
                    statement.setNull(parameterName, Types.INTEGER);
                } else {
                    statement.setInt(parameterName, numericValue(x));
                }
            } else {
                statement.setString(parameterName, (x == null) ? null : x.name());
            }
        } else {
            super.set(statement, parameterName, x);
        }
    }

    /**
     * Sets an enum value as a parameter in a {@link PreparedStatement} with an explicit SQL type or length hint.
     * When no annotated value member is present, delegates to {@link #set(PreparedStatement, int, Enum)} so
     * {@code ORDINAL}, {@code CODE}, and {@code NAME} bindings are preserved. In that case
     * the SQL type or length hint is ignored.
     *
     * @param statement the {@link PreparedStatement} in which to set the parameter
     * @param columnIndex the 1-based parameter index
     * @param x the enum value to set; may be {@code null}
     * @param sqlTypeOrLength the SQL type code or length hint (forwarded when an annotated value member is present)
     * @throws NullPointerException if {@code statement} is null when this method or the selected value type accesses the JDBC resource
     * @throws SQLException if a database access error occurs or the parameter index is invalid
     * @throws RuntimeException if the annotated or auto-detected value accessor throws, propagated unwrapped
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final T x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException, RuntimeException {
        if (jsonValueType == null) {
            set(statement, columnIndex, x);
        } else {
            super.set(statement, columnIndex, x, sqlTypeOrLength);
        }
    }

    /**
     * Sets an enum value as a named parameter in a {@link CallableStatement} with an explicit SQL type or length hint.
     * When no annotated value member is present, delegates to {@link #set(CallableStatement, String, Enum)} so
     * {@code ORDINAL}, {@code CODE}, and {@code NAME} bindings are preserved. In that case
     * the SQL type or length hint is ignored.
     *
     * @param statement the {@link CallableStatement} in which to set the parameter
     * @param parameterName the name of the parameter to set
     * @param x the enum value to set; may be {@code null}
     * @param sqlTypeOrLength the SQL type code or length hint (forwarded when an annotated value member is present)
     * @throws NullPointerException if {@code statement} is null when this method or the selected value type accesses the JDBC resource
     * @throws SQLException if a database access error occurs or the parameter name is not found
     * @throws RuntimeException if the annotated or auto-detected value accessor throws, propagated unwrapped
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final T x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException, RuntimeException {
        if (jsonValueType == null) {
            set(statement, parameterName, x);
        } else {
            super.set(statement, parameterName, x, sqlTypeOrLength);
        }
    }

    /**
     * Writes an enum value to a {@link CharacterWriter} with the specified serialization configuration.
     * The output format depends on the {@code enumRepresentation} setting:
     * <ul>
     *   <li>ORDINAL or CODE: writes the ordinal or code value as an unquoted integer</li>
     *   <li>NAME: writes the JSON/XML field name, optionally quoted based on {@code config}</li>
     *   <li>Annotated value member: takes precedence and writes through the annotated value's type handler</li>
     * </ul>
     * A {@code null} value writes the literal {@code null}.
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x      the enum value to write; may be {@code null}
     * @param config the serialization configuration for quotation settings; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the enum name, ordinal, code, annotated value, quotation marks or null literal to {@code writer}
     *         fails
     * @throws RuntimeException if the annotated or auto-detected value accessor throws, propagated unwrapped
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final T x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        Objects.requireNonNull(writer);
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else if (jsonValueType != null) {
            super.serializeTo(writer, x, config);
        } else if (enumRepresentation != com.landawn.abacus.util.EnumType.NAME) {
            writer.writeInt(numericValue(x));
        } else {
            final int ordinal = typeClass.cast(x).ordinal();
            final String alias = aliasesByOrdinal == null ? null : aliasesByOrdinal[ordinal];
            writeText(writer, alias == null ? x.name() : alias, config);
        }
    }

    /**
     * Builds the canonical handler name from the RESOLVED enum class so binary {@code $} names, unqualified
     * {@code java.lang} aliases, and constant body classes ({@code E$1}) all normalize to the same type name.
     * @throws IllegalArgumentException if {@code requested} is neither an enum class nor an enum constant's body class
     */
    private static String enumTypeName(final Class<?> requested, final com.landawn.abacus.util.EnumType enumRepresentation) throws IllegalArgumentException {
        final Class<?> enumClass = getEnumClass(requested);

        return ClassUtil.getCanonicalClassName(enumClass) + "("
                + (enumRepresentation == null ? com.landawn.abacus.util.EnumType.NAME : enumRepresentation).name() + ")";
    }

    private static Method getPublicIntMethod(final Class<?> enumClass, final String methodName) {
        try {
            final Method method = enumClass.getMethod(methodName);
            return !Modifier.isStatic(method.getModifiers()) && int.class.equals(method.getReturnType()) ? method : null;
        } catch (final NoSuchMethodException e) {
            return null;
        }
    }

    /**
     * Resolves the JSON/XML field name for the given enum constant.
     * Checks for {@link com.landawn.abacus.annotation.JsonXmlField}, then
     * {@code com.alibaba.fastjson2.annotation.JSONField}, then
     * {@code com.fasterxml.jackson.annotation.JsonProperty}. If none of these annotations
     * are present or their name is empty, the enum constant's natural name is returned.
     *
     * @param enumConstant the enum constant whose serialization name to resolve
     * @return the JSON/XML name for the enum constant (never {@code null})
     */
    private String getJsonXmlName(final T enumConstant) {
        try {
            final Field field = typeClass.getField(enumConstant.name());
            final JsonXmlField jsonXmlField = field.getAnnotation(JsonXmlField.class);

            if (jsonXmlField != null && Strings.isNotEmpty(jsonXmlField.name())) {
                return jsonXmlField.name();
            }

            try { //NOSONAR
                final com.alibaba.fastjson2.annotation.JSONField jsonField = field.getAnnotation(com.alibaba.fastjson2.annotation.JSONField.class);

                if (jsonField != null && Strings.isNotEmpty(jsonField.name())) {
                    return jsonField.name();
                }
            } catch (final Throwable e) {
                // ignore
            }

            try { //NOSONAR
                final com.fasterxml.jackson.annotation.JsonProperty jsonProperty = field.getAnnotation(com.fasterxml.jackson.annotation.JsonProperty.class);

                if (jsonProperty != null && Strings.isNotEmpty(jsonProperty.value())) {
                    return jsonProperty.value();
                }
            } catch (final Throwable e) {
                // ignore
            }
        } catch (NoSuchFieldException | SecurityException e) {
            // should never happen.
        }

        return enumConstant.name();
    }

    /**
     * @throws IllegalArgumentException if another constant in the enum already uses the supplied JSON/XML name
     */
    private void registerJsonXmlName(final String name, final T enumConstant) throws IllegalArgumentException {
        final T previous = jsonXmlNameEnumMap.putIfAbsent(name, enumConstant);

        if (previous != null && previous != enumConstant) {
            throw new IllegalArgumentException("Duplicate JSON/XML name '" + name + "' in enum class " + ClassUtil.getCanonicalClassName(typeClass) + ": "
                    + previous.name() + " and " + enumConstant.name());
        }
    }

    /**
     * Returns the enum class for the given class.
     * If the class is itself an enum, it is returned directly. For an anonymous subclass
     * implementing an enum constant's class body, its enum superclass is returned.
     * Otherwise an exception is thrown.
     *
     * @param targetClass the class to resolve as an enum class
     * @return the enum class
     * @throws IllegalArgumentException if {@code targetClass} is not an enum or an enum constant's subclass
     */
    private static Class<?> getEnumClass(final Class<?> targetClass) throws IllegalArgumentException {
        if (targetClass.isEnum()) {
            return targetClass;
        }

        final Class<?> superclass = targetClass.getSuperclass();

        // Constant-specific class bodies extend the enum; unrelated helper classes can also be enclosed by it.
        if (superclass != null && superclass.isEnum()) {
            return superclass;
        }

        throw new IllegalArgumentException("Not an enum class: " + targetClass);
    }
}
