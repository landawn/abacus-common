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

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.u.Optional;

/**
 * Generic type handler for {@link Optional} wrapper objects (a nested class of the
 * {@code com.landawn.abacus.util.u} utility class), providing serialization, deserialization,
 * and database interaction capabilities for optional values of any type.
 * <p>
 * Note: this handles the abacus-specific {@code Optional<T>}, not {@code java.util.Optional<T>}
 * (which is handled by {@code JdkOptionalType}).
 * <p>
 * Unlike {@link com.landawn.abacus.util.u.Nullable Nullable} (handled by {@link NullableType}),
 * an {@code Optional} cannot carry {@code null} as a present value: an absent value and a
 * {@code null} value are conflated as {@link Optional#empty()}. SQL {@code NULL} columns are
 * read as {@code Optional.empty()}. The element type defines the JDBC binding for an empty optional.
 * <p>
 * This type handler supports generic type parameters of the form {@code Optional<T>}.
 * {@link #stringOf(Optional)}, {@link #valueOf(String)}, {@link #appendTo(Appendable, Optional)} and
 * {@link #serializeTo(CharacterWriter, Optional, JsonXmlSerConfig)} all use the declared
 * {@linkplain #elementType() element type}, so a registered single-value subtype is formatted as its declared base
 * type. {@code appendTo} and {@code serializeTo} both fall back to the value's runtime class when the declared element
 * type is {@code Object}. {@code serializeTo} writes structured elements such as beans, maps and {@code List<Object>}
 * as embedded JSON. It selects bean properties from each bean's runtime class and retains explicitly named handlers
 * for compatible container elements, such as {@code Base64Encoded} in a {@code List<Base64Encoded>}.
 *
 * @param <T> the type of value wrapped by the {@code Optional}
 */
@SuppressWarnings("java:S2160")
public class OptionalType<T> extends AbstractOptionalType<Optional<T>> {

    /** The type name constant for Optional type identification, equal to {@code "Optional"}. */
    public static final String OPTIONAL = Optional.class.getSimpleName();

    private final String declaringName;

    private final List<Type<?>> parameterTypes;

    private final Type<T> elementType;

    private final Class<?> boxedElementClass;

    private final boolean elementInstancesPassThrough;
    private final boolean unwrapsOtherWrappers;

    /**
     * Constructs a new OptionalType with the specified parameter type.
     * This constructor is protected to allow subclassing while maintaining controlled instantiation
     * through the TypeFactory.
     *
     * @param parameterTypeName the name of the type parameter for the Optional (e.g., "String", "Integer")
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected OptionalType(final String parameterTypeName) throws IllegalArgumentException {
        this(TypeFactory.getType(parameterTypeName));
    }

    OptionalType(final Type<T> elementType) {
        super(OPTIONAL + SK.LESS_THAN + elementType.name() + SK.GREATER_THAN);

        declaringName = OPTIONAL + SK.LESS_THAN + elementType.declaringName() + SK.GREATER_THAN;
        this.elementType = elementType;
        parameterTypes = List.of(elementType);
        boxedElementClass = ClassUtil.wrapPrimitive(elementType.javaType());
        elementInstancesPassThrough = Utils.canReuseElement(elementType);
        unwrapsOtherWrappers = !Utils.isWrapperClass(boxedElementClass);
    }

    /**
     * Returns the declaring name of this type, which includes the full generic type declaration.
     * For example, "Optional&lt;String&gt;" for an Optional containing String values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Optional<String>> type = TypeFactory.getType("Optional<String>");
     * String name = type.declaringName();   // Returns "Optional<String>"
     * }</pre>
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
     * @return the {@link Optional} class object
     */
    @SuppressWarnings("rawtypes")
    @Override
    public Class<Optional<T>> javaType() {
        return (Class) Optional.class;
    }

    /**
     * Gets the type handler for the element type contained within the Optional.
     *
     * @return the Type handler for the wrapped element type
     */
    @Override
    public Type<T> elementType() {
        return elementType;
    }

    /**
     * Gets the immutable list of parameter types for this generic type.
     * For Optional, this returns a single-element list containing the element type.
     *
     * @return an immutable list containing the element type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type is a parameterized type.
     * {@code OptionalType} is always parameterized, as it is parameterized with an element type {@code T}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Optional<String>> type = TypeFactory.getType("Optional<String>");
     * boolean isParameterized = type.isParameterizedType();   // Returns true
     * }</pre>
     *
     * @return {@code true}, indicating this is a parameterized type
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Indicates whether values of this optional type require quoting in CSV format,
     * delegating to the declared {@linkplain #elementType() element type}.
     *
     * @return {@code true} if the wrapped element type requires CSV quoting, {@code false} otherwise
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return elementType.isCsvQuoteRequired();
    }

    /**
     * Returns the default value for Optional type, which is an empty Optional.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Optional<String>> type = TypeFactory.getType("Optional<String>");
     * Optional<String> defaultVal = type.defaultValue();   // Returns Optional.empty()
     * }</pre>
     *
     * @return Optional.empty()
     */
    @Override
    public Optional<T> defaultValue() {
        return Optional.empty();
    }

    /**
     * Converts an {@link Optional} object to its string representation.
     * If the Optional is {@code null} or empty, returns {@code null}. Otherwise,
     * delegates to the declared {@linkplain #elementType() element type}. Using the
     * declared type keeps this method symmetric with {@link #valueOf(String)}, which
     * parses the result with that same type handler.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Optional<String>> type = TypeFactory.getType("Optional<String>");
     * Optional<String> opt = Optional.of("hello");
     * String str = type.stringOf(opt);   // Returns "hello"
     *
     * Optional<String> empty = Optional.empty();
     * String str2 = type.stringOf(empty);   // Returns null
     * }</pre>
     *
     * @param x the Optional object to convert
     * @return the string representation of the contained value, or {@code null} if {@code x} is {@code null} or empty
     * @throws RuntimeException if a contained value is incompatible with its declared type or its type handler fails to produce a string.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Optional<T> x) throws RuntimeException {
        return (x == null || x.isEmpty()) ? null : AbstractTupleType.stringOfWrapped(elementType, x.get());
    }

    /**
     * Converts a string representation to an {@link Optional} object.
     * If the string is {@code null}, returns an empty Optional. Otherwise,
     * delegates to the element type's {@code valueOf} method and wraps the result
     * via {@link Optional#ofNullable(Object)} &mdash; so a {@code null} return value
     * from the element type yields {@link Optional#empty()} rather than a present
     * {@code Optional} containing {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Optional<Integer>> type = TypeFactory.getType("Optional<Integer>");
     * Optional<Integer> opt = type.valueOf("42");     // Returns Optional.of(42)
     *
     * Optional<Integer> empty = type.valueOf(null);   // Returns Optional.empty()
     * }</pre>
     *
     * @param str the string to convert
     * @return an Optional containing the parsed value, or an empty Optional if the input is {@code null} or the element type parses it to {@code null}
     * @throws RuntimeException if the declared element type rejects the non-null input during conversion.
     * @see #valueOf(Object)
     * @see #stringOf(Optional)
     */
    @Override
    public Optional<T> valueOf(final String str) throws RuntimeException {
        return str == null ? Optional.empty() : Optional.ofNullable(elementType.valueOf(str));
    }

    /**
     * Converts an arbitrary object to an {@link Optional} instance.
     *
     * <p>A {@code u.Optional}, {@code java.util.Optional}, {@code u.Nullable}, {@code Holder}, or primitive optional
     * ({@code u.OptionalBoolean..u.OptionalDouble}, {@code java.util.OptionalInt/Long/Double}) input is opened and its
     * value converted by the element type exactly like a bare value; an empty wrapper (or a held {@code null}) gives an empty {@code Optional}.
     * A wrapper of another kind than this one ({@code java.util.Optional} included) is kept as the element instead when the element
     * type is itself one of these wrapper classes.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return an {@code Optional} wrapping the converted value, or {@link Optional#empty()} if {@code obj} is {@code null}, empty, or converts to {@code null}
     * @throws RuntimeException if the declared element type rejects the non-null input during conversion
     */
    @SuppressWarnings("unchecked")
    @Override
    public Optional<T> valueOf(final Object obj) throws RuntimeException {
        final Object unwrapped = Utils.wrapperElement(obj, unwrapsOtherWrappers || obj instanceof Optional<?>);
        if (unwrapped == Utils.EMPTY_WRAPPER || unwrapped == null) {
            return Optional.empty();
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        } else if (elementInstancesPassThrough && boxedElementClass.isInstance(unwrapped)) {
            return Optional.of((T) unwrapped);
        }

        return Optional.ofNullable(elementType.valueOf(unwrapped));
    }

    /**
     * Retrieves a value from a ResultSet at the specified column index and wraps it in an {@link Optional}.
     * The method attempts to convert the retrieved value to the element type if necessary.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Optional<String>> type = TypeFactory.getType("Optional<String>");
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getString(1)).thenReturn("hello");
     *
     * // Column 1 contains the value "hello"
     * Optional<String> name = type.get(rs, 1);
     * if (name.isPresent()) {
     *     System.out.println("Name: " + name.get());
     * }
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) to retrieve the value from
     * @return an Optional containing the retrieved value, or empty Optional if the value is SQL NULL
     * @throws NullPointerException if {@code rs} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the JDBC read, SQL null check or release of a discarded JDBC resource fails.
     * @throws RuntimeException if the declared element type cannot convert the column value.
     */
    @Override
    public Optional<T> get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, RuntimeException {
        final T result = elementType.get(rs, columnIndex);

        return Utils.isJdbcNull(rs, elementType, result) ? Optional.empty()
                : Optional.of(boxedElementClass.isInstance(result) ? result : N.convert(result, elementType));
    }

    /**
     * Retrieves a value from a ResultSet using the specified column label and wraps it in an {@link Optional}.
     * The method attempts to convert the retrieved value to the element type if necessary.
     *
     * @param rs the ResultSet to read from
     * @param columnName the label for the column specified with the SQL AS clause
     * @return an Optional containing the retrieved value, or empty Optional if the value is SQL NULL
     * @throws NullPointerException if {@code rs} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the JDBC read, SQL null check or release of a discarded JDBC resource fails.
     * @throws RuntimeException if the declared element type cannot convert the column value.
     */
    @Override
    public Optional<T> get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, RuntimeException {
        final T result = elementType.get(rs, columnName);

        return Utils.isJdbcNull(rs, elementType, result) ? Optional.empty()
                : Optional.of(boxedElementClass.isInstance(result) ? result : N.convert(result, elementType));
    }

    /**
     * Sets a parameter in a PreparedStatement to the value contained in an {@link Optional}.
     * A {@code null} or empty optional passes {@code null} to the element handler.
     *
     * <p>The declared element handler performs the binding, including its null mapping and JDBC representation.</p>
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based) to set
     * @param x the Optional value to set
     * @throws NullPointerException if {@code statement} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     * @throws RuntimeException if the declared element type rejects or cannot convert the contained value for JDBC binding.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Optional<T> x) throws NullPointerException, SQLException, RuntimeException {
        elementType.set(statement, columnIndex, (x == null || x.isEmpty()) ? null : x.get());
    }

    /**
     * Sets a named parameter in a CallableStatement to the value contained in an {@link Optional}.
     * A {@code null} or empty optional passes {@code null} to the element handler.
     *
     * <p>The declared element handler performs the binding, including its null mapping and JDBC representation.</p>
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the Optional value to set
     * @throws NullPointerException if {@code statement} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     * @throws RuntimeException if the declared element type rejects or cannot convert the contained value for JDBC binding.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Optional<T> x)
            throws NullPointerException, SQLException, RuntimeException {
        elementType.set(statement, parameterName, (x == null || x.isEmpty()) ? null : x.get());
    }

    /**
     * Sets a parameter in a PreparedStatement to the value contained in an {@link Optional}, forwarding
     * {@code sqlTypeOrLength} to the declared element type handler.
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based) to set
     * @param x the Optional value to set
     * @param sqlTypeOrLength the SQL type code or stream/character length forwarded to the element handler
     * @throws NullPointerException if {@code statement} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     * @throws RuntimeException if the declared element type rejects or cannot convert the contained value for JDBC binding.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Optional<T> x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException, RuntimeException {
        elementType.set(statement, columnIndex, (x == null || x.isEmpty()) ? null : x.get(), sqlTypeOrLength);
    }

    /**
     * Sets a named parameter in a CallableStatement to the value contained in an {@link Optional}, forwarding
     * {@code sqlTypeOrLength} to the declared element type handler.
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the Optional value to set
     * @param sqlTypeOrLength the SQL type code or stream/character length forwarded to the element handler
     * @throws NullPointerException if {@code statement} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     * @throws RuntimeException if the declared element type rejects or cannot convert the contained value for JDBC binding.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Optional<T> x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException, RuntimeException {
        elementType.set(statement, parameterName, (x == null || x.isEmpty()) ? null : x.get(), sqlTypeOrLength);
    }

    /**
     * Appends the string representation of an {@link Optional} to an Appendable.
     * If the Optional is {@code null} or empty, appends the NULL_STRING constant.
     * Otherwise, delegates to the declared element type handler; when the declared element type is {@code Object} the
     * handler of the value's runtime class is used instead, exactly as
     * {@link #serializeTo(CharacterWriter, Optional, JsonXmlSerConfig)} does, so a map, collection or bean element
     * keeps the {@code toString()}-style form rather than falling back to {@code ObjectType}'s JSON {@code stringOf}.
     *
     * @param appendable the Appendable to write to
     * @param x the Optional value to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws RuntimeException if a contained value is incompatible with its declared type or its selected type handler fails while writing it.
     */
    @Override
    public void appendTo(final Appendable appendable, final Optional<T> x) throws NullPointerException, IOException, RuntimeException {
        Objects.requireNonNull(appendable);
        if (x == null || x.isEmpty()) {
            appendable.append(NULL_STRING);
        } else {
            AbstractTupleType.appendWrapped(appendable, elementType, x.get());
        }
    }

    /**
     * Writes the value of a {@link Optional} using the declared element type. For a non-null
     * value declared as {@code Object}, the runtime handler preserves the value's shape.
     * For example, {@code Optional.of(1)} writes the JSON number {@code 1}.
     *
     * <p>A null or empty optional passes null to the element handler.
     * With the respective substitution flags enabled, {@code Optional<Integer>} writes
     * {@code 0}, {@code Optional<Boolean>} writes {@code false}, and {@code Optional<String>}
     * writes {@code ""}. A substituted value reads back as present.</p>
     *
     * <p>The XML parsers use {@code isNull="true"} when emitting an empty optional property.</p>
     *
     * <p>For structured values, see the {@link Type#serializeTo(CharacterWriter, Object, JsonXmlSerConfig)
     * embedded JSON rules}.</p>
     *
     * @param writer the CharacterWriter to write to
     * @param x the Optional value to write
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Optional<T> x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        Objects.requireNonNull(writer);
        AbstractTupleType.serializeWrapped(writer, elementType, (x == null || x.isEmpty()) ? null : x.get(), config);
    }
}
