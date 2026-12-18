/*
 * Copyright (c) 2016, Haiyang Li. All rights reserved.
 */

package com.landawn.abacus.type;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;

import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.parser.ParserUtil.XmlEmbeddedJsonConfig;
import com.landawn.abacus.parser.XmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.u.Nullable;

/**
 * Generic type handler for {@link Nullable} wrapper objects (a nested class of the
 * {@code com.landawn.abacus.util.u} utility class), providing serialization, deserialization,
 * and database interaction capabilities for {@code nullable} values of any type.
 * <p>
 * Unlike {@link com.landawn.abacus.util.u.Optional Optional} (handled by {@link OptionalType}),
 * a {@code Nullable} can carry {@code null} as a valid present value:
 * an "empty" {@code Nullable} (no value) and a {@code Nullable} holding {@code null} are
 * distinct states. SQL {@code NULL} columns are mapped here to a present {@code Nullable}
 * holding {@code null}, not to {@link Nullable#empty()}.
 * <p>
 * This type handler supports generic type parameters of the form {@code Nullable<T>}.
 * {@link #stringOf(Nullable)}, {@link #valueOf(String)}, {@link #appendTo(Appendable, Nullable)} and
 * {@link #serializeTo(CharacterWriter, Nullable, JsonXmlSerConfig)} all use the declared
 * {@linkplain #elementType() element type}, so a registered single-value subtype is formatted as its declared base
 * type. {@code appendTo} and {@code serializeTo} both fall back to the value's runtime class when the declared element
 * type is {@code Object}. {@code serializeTo} writes structured elements such as beans, maps and {@code List<Object>}
 * as embedded JSON. It selects bean properties from each bean's runtime class and retains explicitly named handlers
 * for compatible container elements, such as {@code Base64Encoded} in a {@code List<Base64Encoded>}.
 *
 * @param <T> the type of value wrapped by the {@code Nullable}
 */
@SuppressWarnings("java:S2160")
public class NullableType<T> extends AbstractOptionalType<Nullable<T>> {

    /** The type name constant for Nullable type identification, equal to {@code "Nullable"}. */
    public static final String NULLABLE = Nullable.class.getSimpleName();

    private final String declaringName;

    private final List<Type<?>> parameterTypes;

    private final Type<T> elementType;

    private final Class<?> boxedElementClass;

    private final boolean elementInstancesPassThrough;
    private final boolean unwrapsOtherWrappers;

    /**
     * Constructs a NullableType for the specified parameter type.
     * This constructor initializes the type handler for {@code Nullable} wrapper objects with a specific element type.
     *
     * @param parameterTypeName the fully qualified or simple name of the element type contained in the Nullable
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected NullableType(final String parameterTypeName) throws IllegalArgumentException {
        this(TypeFactory.getType(parameterTypeName));
    }

    NullableType(final Type<T> elementType) {
        super(NULLABLE + SK.LESS_THAN + elementType.name() + SK.GREATER_THAN);

        declaringName = NULLABLE + SK.LESS_THAN + elementType.declaringName() + SK.GREATER_THAN;
        this.elementType = elementType;
        parameterTypes = List.of(elementType);
        boxedElementClass = ClassUtil.wrapPrimitive(elementType.javaType());
        elementInstancesPassThrough = Utils.canReuseElement(elementType);
        unwrapsOtherWrappers = !Utils.isWrapperClass(boxedElementClass);
    }

    /**
     * Returns the declaring name of this type, which includes the full generic type declaration.
     * For example, "Nullable&lt;String&gt;" for a {@code Nullable} containing String values.
     *
     * @return the declaring name with generic type information
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the Java class type that this type handler manages.
     *
     * @return the {@link Nullable} class object
     */
    @SuppressWarnings("rawtypes")
    @Override
    public Class<Nullable<T>> javaType() {
        return (Class) Nullable.class;
    }

    /**
     * Gets the type handler for the element type contained within the {@code Nullable}.
     *
     * @return the Type handler for the wrapped element type
     */
    @Override
    public Type<T> elementType() {
        return elementType;
    }

    /**
     * Gets the immutable list of parameter types for this generic type.
     * For {@code Nullable}, this returns a single-element list containing the element type.
     *
     * @return an immutable list containing the element type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates that {@code Nullable} is a parameterized (generic) type.
     *
     * @return {@code true}
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Indicates whether values of this nullable type require quoting in CSV format,
     * delegating to the declared {@linkplain #elementType() element type}.
     *
     * @return {@code true} if the wrapped element type requires CSV quoting, {@code false} otherwise
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return elementType.isCsvQuoteRequired();
    }

    /**
     * Returns the default value for {@code Nullable} type, which is an empty {@code Nullable}.
     *
     * @return {@code Nullable.empty()}
     */
    @Override
    public Nullable<T> defaultValue() {
        return Nullable.empty();
    }

    /**
     * Converts a {@link Nullable} object to its string representation.
     * If the {@code Nullable} is {@code null} or holds a {@code null}/empty value
     * (as reported by {@link Nullable#isNull()}), returns {@code null}. Otherwise,
     * delegates to the declared {@linkplain #elementType() element type}. Using the
     * declared type keeps this method symmetric with {@link #valueOf(String)}, which
     * parses the result with that same type handler.
     *
     * <p>Both {@code Nullable.of(null)} and {@code Nullable.empty()} produce {@code null}.
     * Parsing that result returns {@code Nullable.empty()}. For other values, the declared
     * element handler determines which details survive a text conversion.</p>
     *
     * @param x the {@code Nullable} object to convert
     * @return the string representation of the contained value, or {@code null} if empty or null-valued
     * @throws RuntimeException if a contained value is incompatible with its declared type or its type handler fails to produce a string.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Nullable<T> x) throws RuntimeException {
        return (x == null || x.isNull()) ? null : AbstractTupleType.stringOfWrapped(elementType, x.get());
    }

    /**
     * Converts a string representation to a {@link Nullable} object.
     * If the string is {@code null}, returns an empty {@code Nullable}. Otherwise,
     * delegates to the element type's valueOf method and wraps the result.
     * <p>
     * A {@code non-null} string is always wrapped with {@link Nullable#of(Object)}: if the element type parses it to
     * {@code null} (for example {@code ""} for a {@code Nullable<Integer>}, whose element handler answers {@code null}
     * for an empty string) the result is a <i>present</i> {@code Nullable} holding {@code null}
     * ({@code isPresent() == true}, {@code isNull() == true}), unlike {@link OptionalType} and {@link JdkOptionalType}
     * which return an empty optional for the same input.
     *
     * @param str the string to convert
     * @return a {@code Nullable} containing the parsed value (possibly a present {@code null}), or an empty
     *         {@code Nullable} if {@code str} is {@code null}
     * @throws RuntimeException if the declared element type rejects the non-null input during conversion.
     * @see #valueOf(Object)
     * @see #stringOf(Nullable)
     */
    @Override
    public Nullable<T> valueOf(final String str) throws RuntimeException {
        return str == null ? Nullable.empty() : Nullable.of(elementType.valueOf(str));
    }

    /**
     * Converts an arbitrary object to a {@link Nullable} instance, preserving empty vs present-null states
     * when {@code obj} is already a {@link Nullable}.
     *
     * <p>A {@code u.Optional}, {@code java.util.Optional}, {@code u.Nullable}, {@code Holder}, or primitive optional
     * ({@code u.OptionalBoolean..u.OptionalDouble}, {@code java.util.OptionalInt/Long/Double}) input is opened and its
     * value converted by the element type exactly like a bare value; an empty optional or {@code Nullable} gives an
     * empty {@code Nullable}, while a present-null {@code Nullable} or a {@code Holder} of {@code null} gives a present
     * {@code null}. A wrapper of another kind than {@code Nullable} is kept as the element instead when the element type
     * is itself one of these wrapper classes.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return a {@code Nullable} wrapping the converted value, or {@link Nullable#empty()} if {@code obj} is {@code null} or an empty {@code Optional} or {@code Nullable}
     * @throws RuntimeException if the declared element type rejects the non-null input during conversion
     */
    @SuppressWarnings({ "unchecked" })
    @Override
    public Nullable<T> valueOf(final Object obj) throws RuntimeException {
        final Object unwrapped = Utils.wrapperElement(obj, unwrapsOtherWrappers || obj instanceof Nullable<?>);
        if (unwrapped == Utils.EMPTY_WRAPPER) {
            return Nullable.empty();
        } else if (unwrapped == null) {
            return Nullable.of((T) null);
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        } else if (elementInstancesPassThrough && boxedElementClass.isInstance(unwrapped)) {
            return Nullable.of((T) unwrapped);
        }

        return Nullable.of(elementType.valueOf(unwrapped));
    }

    /**
     * Retrieves a value from the specified column in a {@link ResultSet} and wraps it in a {@link Nullable}.
     * If necessary, the retrieved value is converted to the element type.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the 1-based index of the column to retrieve
     * @return a {@code Nullable} containing the retrieved value (which may hold {@code null} if the column is SQL {@code NULL})
     * @throws NullPointerException if {@code rs} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the JDBC read, SQL null check or release of a discarded JDBC resource fails.
     * @throws RuntimeException if the declared element type cannot convert the column value.
     */
    @Override
    public Nullable<T> get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, RuntimeException {
        final T result = elementType.get(rs, columnIndex);

        return Utils.isJdbcNull(rs, elementType, result) ? Nullable.of((T) null)
                : Nullable.of(boxedElementClass.isInstance(result) ? result : N.convert(result, elementType));
    }

    /**
     * Retrieves a value from the specified column in a {@link ResultSet} and wraps it in a {@link Nullable}.
     * If necessary, the retrieved value is converted to the element type.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the label of the column to retrieve (as specified in the SQL AS clause)
     * @return a {@code Nullable} containing the retrieved value (which may hold {@code null} if the column is SQL {@code NULL})
     * @throws NullPointerException if {@code rs} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the JDBC read, SQL null check or release of a discarded JDBC resource fails.
     * @throws RuntimeException if the declared element type cannot convert the column value.
     */
    @Override
    public Nullable<T> get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, RuntimeException {
        final T result = elementType.get(rs, columnName);

        return Utils.isJdbcNull(rs, elementType, result) ? Nullable.of((T) null)
                : Nullable.of(boxedElementClass.isInstance(result) ? result : N.convert(result, elementType));
    }

    /**
     * Sets a parameter in a {@link PreparedStatement} at the specified index to the value contained
     * in a {@link Nullable}. A {@code null} or empty wrapper passes {@code null} to the element handler.
     *
     * <p>The declared element handler performs the binding, including its null mapping and JDBC representation.</p>
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the 1-based index of the parameter to set
     * @param x the {@code Nullable} value to set, or {@code null} to use the element handler's null mapping
     * @throws NullPointerException if {@code statement} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     * @throws RuntimeException if the declared element type rejects or cannot convert the contained value for JDBC binding.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Nullable<T> x) throws NullPointerException, SQLException, RuntimeException {
        elementType.set(statement, columnIndex, (x == null || x.isNull()) ? null : x.get());
    }

    /**
     * Sets a parameter in a {@link CallableStatement} by name to the value contained in a {@link Nullable}.
     * A {@code null} or empty wrapper passes {@code null} to the element handler.
     *
     * <p>The declared element handler performs the binding, including its null mapping and JDBC representation.</p>
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the {@code Nullable} value to set, or {@code null} to use the element handler's null mapping
     * @throws NullPointerException if {@code statement} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     * @throws RuntimeException if the declared element type rejects or cannot convert the contained value for JDBC binding.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Nullable<T> x)
            throws NullPointerException, SQLException, RuntimeException {
        elementType.set(statement, parameterName, (x == null || x.isNull()) ? null : x.get());
    }

    /**
     * Sets a parameter in a {@link PreparedStatement} at the specified index to the value contained
     * in a {@link Nullable}, forwarding {@code sqlTypeOrLength} to the declared element type handler.
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the 1-based index of the parameter to set
     * @param x the {@code Nullable} value to set, or {@code null} to use the element handler's null mapping
     * @param sqlTypeOrLength the SQL type code or stream/character length forwarded to the element handler
     * @throws NullPointerException if {@code statement} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     * @throws RuntimeException if the declared element type rejects or cannot convert the contained value for JDBC binding.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Nullable<T> x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException, RuntimeException {
        elementType.set(statement, columnIndex, (x == null || x.isNull()) ? null : x.get(), sqlTypeOrLength);
    }

    /**
     * Sets a parameter in a {@link CallableStatement} by name to the value contained in a {@link Nullable},
     * forwarding {@code sqlTypeOrLength} to the declared element type handler.
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the {@code Nullable} value to set, or {@code null} to use the element handler's null mapping
     * @param sqlTypeOrLength the SQL type code or stream/character length forwarded to the element handler
     * @throws NullPointerException if {@code statement} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     * @throws RuntimeException if the declared element type rejects or cannot convert the contained value for JDBC binding.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Nullable<T> x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException, RuntimeException {
        elementType.set(statement, parameterName, (x == null || x.isNull()) ? null : x.get(), sqlTypeOrLength);
    }

    /**
     * Appends the string representation of a {@link Nullable} to an {@link Appendable}.
     * Writes {@code "null"} if {@code x} is {@code null} or wraps a {@code null} value;
     * otherwise delegates to the declared element type handler; when the declared element type is {@code Object} the
     * handler of the value's runtime class is used instead, exactly as
     * {@link #serializeTo(CharacterWriter, Nullable, JsonXmlSerConfig)} does, so a map, collection or bean element
     * keeps the {@code toString()}-style form rather than falling back to {@code ObjectType}'s JSON {@code stringOf}.
     *
     * @param appendable the target to write to
     * @param x the {@code Nullable} value to append, may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws RuntimeException if a contained value is incompatible with its declared type or its selected type handler fails while writing it.
     */
    @Override
    public void appendTo(final Appendable appendable, final Nullable<T> x) throws NullPointerException, IOException, RuntimeException {
        Objects.requireNonNull(appendable);
        if (x == null || x.isNull()) {
            appendable.append(NULL_STRING);
        } else {
            AbstractTupleType.appendWrapped(appendable, elementType, x.get());
        }
    }

    /**
     * Writes the value of a {@link Nullable} using the declared element type. For a non-null
     * value declared as {@code Object}, the runtime handler preserves the value's shape.
     * For example, {@code Nullable.of(1)} writes the JSON number {@code 1}.
     *
     * <p>With ordinary JSON settings, an empty, null or present-null wrapper passes null to the element handler.
     * With the respective substitution flags enabled, {@code Nullable<Integer>} writes
     * {@code 0}, {@code Nullable<Boolean>} writes {@code false}, and {@code Nullable<String>}
     * writes {@code ""}. A substituted value reads back as present.</p>
     *
     * <p>The XML parsers use {@code isNull="true"} when emitting an empty wrapper property.
     * A present-null {@code Nullable} has no distinct XML representation and is rejected,
     * including inside embedded JSON.</p>
     *
     * <p>For structured values, see the {@link Type#serializeTo(CharacterWriter, Object, JsonXmlSerConfig)
     * embedded JSON rules}.</p>
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code Nullable} value to write, may be {@code null}
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws ParsingException if this is a present-null Nullable and the configuration is XML or its internal embedded-JSON configuration
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Nullable<T> x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        Objects.requireNonNull(writer);
        checkXmlPresence(x, config);
        AbstractTupleType.serializeWrapped(writer, elementType, (x == null || x.isNull()) ? null : x.get(), config);
    }

    // Map keys and raw properties normally use stringOf, which merges the two null states.
    static void checkXmlPresence(final Nullable<?> value, final JsonXmlSerConfig<?> config) {
        if (value != null && value.isPresent() && value.get() == null && (config instanceof XmlSerConfig || config instanceof XmlEmbeddedJsonConfig)) {
            throw new ParsingException("Cannot serialize Nullable.of(null) distinctly from Nullable.empty()");
        }
    }
}
