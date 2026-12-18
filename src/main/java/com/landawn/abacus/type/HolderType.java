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
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;

/**
 * Type handler for {@link Holder} wrapper objects, providing serialization, deserialization, and
 * database interaction for held values of any type.
 * <p>
 * A {@code Holder} is a plain mutable single-value container, not an optional wrapper; the JDK's
 * {@code java.util.Optional<T>} is handled by {@link JdkOptionalType} instead.
 * <p>
 * Unlike {@link com.landawn.abacus.util.u.Optional Optional} (which disallows {@code null} values),
 * a {@code Holder} may hold {@code null} as its current value. SQL {@code NULL} columns are
 * read as a {@code Holder} holding {@code null}. The element type defines the JDBC binding
 * for a {@code null} value.
 * <p>
 * This type handler supports generic type parameters of the form {@code Holder<T>}
 * and delegates element serialization/deserialization to the appropriate element type handler.
 *
 * <p>The nesting limit of 256 active containers is shared with other wrappers, including
 * tuples, optionals and HBase columns. Plain appending also counts object arrays, maps and
 * collections. Exceeding the limit raises {@link IllegalArgumentException} during plain appending
 * or {@link com.landawn.abacus.exception.ParsingException} when rendering a serialized value.</p>
 *
 * @param <T> the type of value wrapped by the {@code Holder}
 */
@SuppressWarnings("java:S2160")
public class HolderType<T> extends AbstractType<Holder<T>> {

    /** The type name constant for Holder type identification, equal to {@code "Holder"}. */
    public static final String HOLDER = Holder.class.getSimpleName();

    private final String declaringName;

    private final List<Type<?>> parameterTypes;

    private final Type<T> elementType;

    private final Class<?> boxedElementClass;

    private final boolean elementInstancesPassThrough;
    private final boolean unwrapsOtherWrappers;

    /**
     * Constructs a new HolderType with the specified parameter type.
     * This constructor is protected to allow subclassing while maintaining controlled instantiation
     * through the TypeFactory.
     *
     * @param parameterTypeName the name of the type parameter for the Holder (e.g., "String", "Integer")
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected HolderType(final String parameterTypeName) throws IllegalArgumentException {
        this(TypeFactory.getType(parameterTypeName));
    }

    HolderType(final Type<T> elementType) {
        super(HOLDER + SK.LESS_THAN + elementType.name() + SK.GREATER_THAN);

        declaringName = HOLDER + SK.LESS_THAN + elementType.declaringName() + SK.GREATER_THAN;
        this.elementType = elementType;
        parameterTypes = List.of(elementType);
        boxedElementClass = ClassUtil.wrapPrimitive(elementType.javaType());
        elementInstancesPassThrough = Utils.canReuseElement(elementType);
        unwrapsOtherWrappers = !Utils.isWrapperClass(boxedElementClass);
    }

    /**
     * Returns the declaring name of this type, which includes the full generic type declaration.
     * For example, "Holder&lt;String&gt;" for a Holder containing String values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Holder<String>> type = TypeFactory.getType("Holder<String>");
     * String name = type.declaringName();   // Returns "Holder<String>"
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
     * @return the {@link Holder} class object
     */
    @SuppressWarnings("rawtypes")
    @Override
    public Class<Holder<T>> javaType() {
        return (Class) Holder.class;
    }

    /**
     * Gets the type handler for the element type contained within the Holder.
     *
     * @return the Type handler for the wrapped element type
     */
    @Override
    public Type<T> elementType() {
        return elementType;
    }

    /**
     * Gets the immutable list of parameter types for this generic type.
     * For Holder, this returns a single-element list containing the element type.
     *
     * @return an immutable list containing the element type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type is a parameterized type.
     * HolderType is always parameterized as it wraps a value of type T.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Holder<String>> type = TypeFactory.getType("Holder<String>");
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
     * Indicates whether values of this holder type require quoting in CSV format,
     * delegating to the declared {@linkplain #elementType() element type}.
     *
     * @return {@code true} if the wrapped element type requires CSV quoting, {@code false} otherwise
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return elementType.isCsvQuoteRequired();
    }

    /**
     * Returns the default value for Holder type, which is a new {@link Holder}
     * holding a {@code null} value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Holder<String>> type = TypeFactory.getType("Holder<String>");
     * Holder<String> defaultVal = type.defaultValue();   // Returns a new Holder holding null
     * }</pre>
     *
     * @return a new {@link Holder} holding {@code null}
     */
    @Override
    public Holder<T> defaultValue() {
        return new Holder<>();
    }

    /**
     * Converts a {@link Holder} object to its string representation.
     * If the Holder is {@code null} or holds a {@code null} value, returns {@code null}. Otherwise,
     * delegates to the element type's string conversion.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Holder<String>> type = TypeFactory.getType("Holder<String>");
     * Holder<String> holder = Holder.of("hello");
     * String str = type.stringOf(holder);   // Returns "hello"
     *
     * Holder<String> nullHolder = Holder.of(null);
     * String str2 = type.stringOf(nullHolder);   // Returns null
     * }</pre>
     *
     * @param x the Holder object to convert; may be {@code null}
     * @return the string representation of the contained value,
     *         or {@code null} if {@code x} is {@code null} or holds a {@code null} value
     * @throws RuntimeException if a contained value is incompatible with its declared type or its type handler fails to produce a string.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Holder<T> x) throws RuntimeException {
        final T value = x == null ? null : x.value();

        if (value == null) {
            return null;
        }

        AbstractTupleType.enterMutableContainer(x, null);

        try {
            return elementType.stringOf(value);
        } finally {
            AbstractTupleType.exitMutableContainer(x);
        }
    }

    /**
     * Converts a string representation to a {@link Holder} object.
     * If the string is {@code null}, returns a new {@link Holder} holding {@code null}. Otherwise,
     * delegates to the element type's valueOf method and wraps the result.
     * The result may be a Holder containing {@code null} if the element type's
     * valueOf returns {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Holder<Integer>> type = TypeFactory.getType("Holder<Integer>");
     * Holder<Integer> holder = type.valueOf("42");          // Returns Holder.of(42)
     *
     * Holder<Integer> nullHolder = type.valueOf(null);   // Returns a new Holder holding null
     * }</pre>
     *
     * @param str the string to convert; may be {@code null}
     * @return a Holder containing the parsed value, or a Holder holding {@code null} if {@code str} is {@code null}
     * @throws RuntimeException if the declared element type rejects the non-null input during conversion.
     * @see #valueOf(Object)
     * @see #stringOf(Holder)
     */
    @Override
    public Holder<T> valueOf(final String str) throws RuntimeException {
        return str == null ? new Holder<>() : Holder.of(elementType.valueOf(str));
    }

    /**
     * Converts an arbitrary object to a {@link Holder} instance.
     *
     * <p>A {@code u.Optional}, {@code java.util.Optional}, {@code u.Nullable}, {@code Holder}, or primitive optional
     * ({@code u.OptionalBoolean..u.OptionalDouble}, {@code java.util.OptionalInt/Long/Double}) input is opened and its
     * value converted by the element type exactly like a bare value; an empty wrapper (or a held {@code null}) gives a {@code Holder} of {@code null}.
     * A wrapper of another kind than this one is kept as the element instead when the element type is itself one of
     * these wrapper classes.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return a {@code Holder} wrapping the converted value, or a new {@code Holder} holding {@code null} if {@code obj} is {@code null} or holds {@code null}
     * @throws RuntimeException if the declared element type rejects the non-null input during conversion
     */
    @SuppressWarnings("unchecked")
    @Override
    public Holder<T> valueOf(final Object obj) throws RuntimeException {
        final Object unwrapped = Utils.wrapperElement(obj, unwrapsOtherWrappers || obj instanceof Holder<?>);
        if (unwrapped == Utils.EMPTY_WRAPPER || unwrapped == null) {
            return new Holder<>();
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        } else if (elementInstancesPassThrough && boxedElementClass.isInstance(unwrapped)) {
            return Holder.of((T) unwrapped);
        }

        return Holder.of(elementType.valueOf(unwrapped));
    }

    /**
     * Retrieves a value from a ResultSet at the specified column index and wraps it in a {@link Holder}.
     * The method attempts to convert the retrieved value to the element type if necessary.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Holder<String>> type = TypeFactory.getType("Holder<String>");
     * try (ResultSet rs = stmt.executeQuery()) {
     *     if (rs.next()) {
     *         Holder<String> name = type.get(rs, 1);
     *         if (!name.isNull()) {
     *             System.out.println("Name: " + name.value());
     *         }
     *     }
     * }
     * }</pre>
     *
     * @param rs the {@link ResultSet} to read from
     * @param columnIndex the 1-based column index to retrieve the value from
     * @return a {@code Holder} containing the retrieved value, or a {@code Holder} holding {@code null} if the value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the JDBC read, SQL null check or release of a discarded JDBC resource fails.
     * @throws RuntimeException if the declared element type cannot convert the column value.
     */
    @Override
    public Holder<T> get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, RuntimeException {
        final T result = elementType.get(rs, columnIndex);

        return Utils.isJdbcNull(rs, elementType, result) ? new Holder<>()
                : Holder.of(boxedElementClass.isInstance(result) ? result : N.convert(result, elementType));
    }

    /**
     * Retrieves a value from a ResultSet using the specified column label and wraps it in a {@link Holder}.
     * The method attempts to convert the retrieved value to the element type if necessary.
     *
     * @param rs the ResultSet to read from
     * @param columnName the label for the column specified with the SQL AS clause
     * @return a Holder containing the retrieved value, or a Holder holding {@code null} if the value is SQL NULL
     * @throws NullPointerException if {@code rs} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the JDBC read, SQL null check or release of a discarded JDBC resource fails.
     * @throws RuntimeException if the declared element type cannot convert the column value.
     */
    @Override
    public Holder<T> get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, RuntimeException {
        final T result = elementType.get(rs, columnName);

        return Utils.isJdbcNull(rs, elementType, result) ? new Holder<>()
                : Holder.of(boxedElementClass.isInstance(result) ? result : N.convert(result, elementType));
    }

    /**
     * Sets a parameter in a PreparedStatement to the value contained in a {@link Holder}.
     * A {@code null} holder passes {@code null} to the element handler.
     *
     * <p>The declared element handler performs the binding, including its null mapping and JDBC representation.</p>
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based) to set
     * @param x the Holder value to set
     * @throws NullPointerException if {@code statement} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     * @throws RuntimeException if the declared element type rejects or cannot convert the contained value for JDBC binding.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Holder<T> x) throws NullPointerException, SQLException, RuntimeException {
        elementType.set(statement, columnIndex, x == null ? null : x.value());
    }

    /**
     * Sets a named parameter in a CallableStatement to the value contained in a {@link Holder}.
     * A {@code null} holder passes {@code null} to the element handler.
     *
     * <p>The declared element handler performs the binding, including its null mapping and JDBC representation.</p>
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the Holder value to set
     * @throws NullPointerException if {@code statement} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     * @throws RuntimeException if the declared element type rejects or cannot convert the contained value for JDBC binding.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Holder<T> x)
            throws NullPointerException, SQLException, RuntimeException {
        elementType.set(statement, parameterName, x == null ? null : x.value());
    }

    /**
     * Sets a parameter in a PreparedStatement to the value contained in a {@link Holder}, forwarding
     * {@code sqlTypeOrLength} to the declared element type handler.
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based) to set
     * @param x the Holder value to set
     * @param sqlTypeOrLength the SQL type code or stream/character length forwarded to the element handler
     * @throws NullPointerException if {@code statement} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     * @throws RuntimeException if the declared element type rejects or cannot convert the contained value for JDBC binding.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Holder<T> x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException, RuntimeException {
        elementType.set(statement, columnIndex, x == null ? null : x.value(), sqlTypeOrLength);
    }

    /**
     * Sets a named parameter in a CallableStatement to the value contained in a {@link Holder}, forwarding
     * {@code sqlTypeOrLength} to the declared element type handler.
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the Holder value to set
     * @param sqlTypeOrLength the SQL type code or stream/character length forwarded to the element handler
     * @throws NullPointerException if {@code statement} is {@code null} and the selected type handler accesses it.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     * @throws RuntimeException if the declared element type rejects or cannot convert the contained value for JDBC binding.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Holder<T> x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException, RuntimeException {
        elementType.set(statement, parameterName, x == null ? null : x.value(), sqlTypeOrLength);
    }

    /**
     * Appends the string representation of a {@link Holder} to an Appendable.
     * If the Holder is {@code null} or holds a {@code null} value, appends the {@code NULL_STRING} constant.
     * Otherwise, delegates to the declared element type handler - the handler for the {@code T} of
     * {@code Holder<T>}, not the handler of the contained value's runtime class; when the declared element type is
     * {@code Object} the handler of the value's runtime class is used instead, exactly as
     * {@link #serializeTo(CharacterWriter, Holder, JsonXmlSerConfig)} does, so a map, collection or bean value
     * keeps the {@code toString()}-style form rather than falling back to {@code ObjectType}'s JSON {@code stringOf}.
     *
     * @param appendable the Appendable to write to
     * @param x the Holder value to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws RuntimeException if a contained value is incompatible with its declared type or its selected type handler fails while writing it.
     */
    @Override
    public void appendTo(final Appendable appendable, final Holder<T> x) throws NullPointerException, IOException, RuntimeException {
        Objects.requireNonNull(appendable);

        // Single volatile snapshot prevents a concurrent setValue(null) from causing NPE on value.getClass().
        final T value = x == null ? null : x.value();

        if (value == null) {
            appendable.append(NULL_STRING);
        } else {
            AbstractTupleType.enterAppendContainer(x);

            try {
                AbstractTupleType.appendElement(appendable, elementType, value);
            } finally {
                AbstractTupleType.exitAppendContainer(x);
            }
        }
    }

    /**
     * Writes the value of a {@link Holder} using the declared element type. For a non-null
     * value declared as {@code Object}, the runtime handler preserves the value's shape.
     * For example, {@code Holder.of(1)} writes the JSON number {@code 1}.
     *
     * <p>A null holder or a holder containing null passes null to the element handler.
     * With the respective substitution flags enabled, {@code Holder<Integer>} writes
     * {@code 0}, {@code Holder<Boolean>} writes {@code false}, and {@code Holder<String>}
     * writes {@code ""}. The handler reads the holder once per call.</p>
     *
     * <p>For a reference back to an active holder, circular-reference support writes
     * the literal {@code null}. Without it, the handler rejects the cycle.</p>
     *
     * <p>For structured values, see the {@link Type#serializeTo(CharacterWriter, Object, JsonXmlSerConfig)
     * embedded JSON rules}.</p>
     *
     * @param writer the CharacterWriter to write to
     * @param x the Holder value to write, may be {@code null}
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Holder<T> x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        Objects.requireNonNull(writer);

        final T value = x == null ? null : x.value();

        if (value == null) {
            AbstractTupleType.serializeSlot(writer, elementType, null, config);
            return;
        }

        if (!AbstractTupleType.enterMutableContainer(x, config)) {
            writer.write(NULL_CHAR_ARRAY);
            return;
        }

        try {
            AbstractTupleType.serializeSlot(writer, elementType, value, config);
        } finally {
            AbstractTupleType.exitMutableContainer(x);
        }
    }
}
