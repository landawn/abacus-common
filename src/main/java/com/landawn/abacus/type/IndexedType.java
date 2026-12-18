/*
 * Copyright (C) 2017 HaiYang Li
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
import java.util.List;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.EscapeUtil;
import com.landawn.abacus.util.Indexed;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link Indexed} objects.
 * An {@code Indexed} value pairs a payload with an index, useful for maintaining position information
 * during stream operations or when processing collections. This class provides serialization
 * and deserialization for {@code Indexed} instances.
 *
 * @param <T> the type of value stored in the {@code Indexed} container
 * @see Indexed
 */
@SuppressWarnings("java:S2160")
public class IndexedType<T> extends AbstractType<Indexed<T>> {

    private static final Type<Long> LONG_TYPE = TypeFactory.getType(Long.class);

    private static final Type<String> STR_TYPE = TypeFactory.getType(String.class);

    private final String declaringName;

    private final Type<T> valueType;

    private final List<Type<?>> parameterTypes;

    private final List<Type<?>> parseTypes;

    /**
     * Package-private constructor for IndexedType.
     * This constructor is called by the TypeFactory to create {@code Indexed<T>} type instances.
     *
     * @param valueTypeName the name of the type for values stored in the Indexed container
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    IndexedType(final String valueTypeName) throws IllegalArgumentException {
        this(TypeFactory.getType(valueTypeName));
    }

    IndexedType(final Type<T> valueType) {
        super(ClassUtil.getCanonicalClassName(Indexed.class) + SK.LESS_THAN + valueType.name() + SK.GREATER_THAN);

        declaringName = ClassUtil.getSimpleClassName(Indexed.class) + SK.LESS_THAN + valueType.declaringName() + SK.GREATER_THAN;
        this.valueType = valueType;
        parameterTypes = List.of(valueType);
        parseTypes = List.of(STR_TYPE, valueType);
    }

    /**
     * Returns the declaring name of this indexed type.
     * The declaring name represents the type in a simplified format suitable for type declarations,
     * using simple class names rather than fully qualified names.
     *
     * @return the declaring name of this type (e.g., "Indexed&lt;String&gt;")
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the Class object representing the Indexed type handled by this type handler.
     *
     * @return the Class object for Indexed
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Override
    public Class<Indexed<T>> javaType() {
        return (Class) Indexed.class;
    }

    /**
     * Returns an immutable list containing the parameter types of this generic indexed type.
     * For indexed types, this list contains a single element representing the value type.
     *
     * @return an immutable list containing the value type as the only parameter type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type is a generic type with type parameters.
     * Indexed types are always parameterized with the value type.
     *
     * @return {@code true}, as Indexed is a generic type
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Serializes an {@link Indexed} object to its JSON array representation ({@code [index, value]}).
     * The value is serialized by the declared value type handler (or the value's runtime type handler when the
     * declared value type is {@code Object}), delegating to {@link #serializeTo(CharacterWriter, Indexed, JsonXmlSerConfig)}.
     * An {@code Indexed<BooleanInt>} holding {@code true} at index {@code 3} is written as {@code [3, "1"]}.
     *
     * @param x the {@link Indexed} object to serialize; may be {@code null}
     * @return the JSON array string, or {@code null} if {@code x} is {@code null}
     * @throws UncheckedIOException if the selected serializer reports an I/O failure
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Indexed<T> x) throws RuntimeException {
        return x == null ? null : Utils.serializeTuple(this, x);
    }

    /**
     * Deserializes a JSON array string into an {@link Indexed} instance.
     * The string must be a JSON array of exactly two elements: {@code [index, value]},
     * where the first element is converted to a {@code long} index.
     *
     * <p>Each slot is parsed directly from its JSON token using the declared type, preserving decimal
     * precision and scale, including nested generic values.</p>
     * <p>The first slot must use integer notation and fit in a {@code long} (or be null, interpreted
     * as zero); fractional, scientific-notation, and out-of-range metadata is rejected, including
     * when quoted, and so is an empty or blank quoted index ({@code ["", "a"]}). Quoted integer text is
     * JSON-decoded before validation.</p>
     *
     * @param str the JSON array string to parse (e.g., {@code "[5,\"hello\"]"}); may be {@code null} or empty
     * @return the deserialized indexed value, or {@code null} if {@code str} is {@code null} or empty (a blank,
     *         non-empty string is not treated as empty and is rejected)
     * @throws IllegalArgumentException if the parsed value is not an array with exactly two elements (this includes a
     *         blank string, unbalanced brackets and trailing text), or if the index is negative (which
     *         {@link Indexed#of(Object, long)} rejects)
     * @throws ParsingException if the value token is not valid JSON for the declared value type
     * @throws NumberFormatException if the index slot is not an integer literal (fractional or scientific notation, or an
     *         empty or blank string), or a value token cannot be converted to the declared value type
     * @throws ArithmeticException if the index does not fit in a {@code long}, or a numeric value token is outside the range accepted by the declared value type
     * @see #valueOf(Object)
     * @see #stringOf(Indexed)
     */
    @MayReturnNull
    @SuppressWarnings("unchecked")
    @Override
    public Indexed<T> valueOf(final String str) throws IllegalArgumentException, ParsingException, NumberFormatException, ArithmeticException {
        if (Strings.isEmpty(str)) {
            return null; // NOSONAR
        }

        // Keep the decoded metadata text: ordinary numeric payload coercion may truncate a fraction.
        final Object[] a = Utils.parseTupleElements(str, name(), parseTypes);

        // Only a JSON null index means zero; the Long parser would read "" as null (blank text gets the same message here).
        if (a[0] != null && Strings.isBlank((String) a[0])) {
            throw new NumberFormatException("Index of " + name() + " must be an integer, but was: \"" + EscapeUtil.escapeJava((String) a[0]) + "\"");
        }

        final Long parsedIndex = LONG_TYPE.valueOf((String) a[0]);
        final long index = parsedIndex == null ? 0 : parsedIndex;
        final T value = (T) a[1];

        return Indexed.of(value, index);
    }

    /**
     * Appends the indexed value as {@code [index, value]} or the literal {@code null} for a null reference.
     * The value uses its declared handler. A non-null value declared as {@code Object}
     * uses its runtime handler, so nested maps, collections and arrays keep their display format.
     * For a serialized representation, see {@link #stringOf(Indexed)}.
     *
     * <p>For a non-null indexed value, the handler flushes any temporary buffer it creates.
     * The caller retains ownership of the destination.</p>
     *
     * @param appendable the destination
     * @param x the indexed value to append, possibly {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}
     * @throws IOException if writing or flushing the temporary buffer fails
     * @throws IllegalArgumentException if the append path contains a cycle or more than 256 tracked containers
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void appendTo(final Appendable appendable, final Indexed<T> x) throws NullPointerException, IOException, RuntimeException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            AbstractTupleType.appendWithMetadata(appendable, x.longIndex(), valueType, x.value());
        }
    }

    /**
     * Writes {@code [index, value]} for a non-null {@link Indexed} or the literal {@code null}
     * for a null reference.
     *
     * <p>With {@link JsonXmlSerConfig#isWriteLongAsString()} enabled and a nonzero string
     * quotation character, the writer quotes the index, for example {@code ["7", "v"]}.
     * This preserves integers beyond 2<sup>53</sup> for JavaScript consumers.
     * {@link #valueOf(String)} accepts the quoted form.</p>
     *
     * <p>The declared value handler controls null substitutions. A non-null value declared as
     * {@code Object} uses its runtime type. For structured values see the
     * {@link Type#serializeTo(CharacterWriter, Object, JsonXmlSerConfig) embedded JSON rules}.</p>
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x the {@link Indexed} object to write; may be {@code null}
     * @param config the serialization configuration to use; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Indexed<T> x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            AbstractTupleType.serializeWithMetadata(writer, x.longIndex(), valueType, x.value(), config);
        }
    }

    /**
     * Generates a type name string for an Indexed type with the specified value type.
     * The format depends on whether a declaring name (simplified) or full name is requested.
     *
     * @param valueTypeName the name of the value type
     * @param isDeclaringName {@code true} to generate a declaring name with simple class names, {@code false} for fully qualified names
     * @return the formatted type name (e.g., "Indexed&lt;String&gt;" or "com.landawn.abacus.util.Indexed&lt;String&gt;")
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final String valueTypeName, final boolean isDeclaringName) throws IllegalArgumentException {
        if (isDeclaringName) {
            return ClassUtil.getSimpleClassName(Indexed.class) + SK.LESS_THAN + TypeFactory.getType(valueTypeName).declaringName() + SK.GREATER_THAN;
        } else {
            return ClassUtil.getCanonicalClassName(Indexed.class) + SK.LESS_THAN + TypeFactory.getType(valueTypeName).name() + SK.GREATER_THAN;
        }
    }
}
