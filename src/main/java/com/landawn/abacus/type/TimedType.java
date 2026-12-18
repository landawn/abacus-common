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
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Timed;

/**
 * Type handler for {@link Timed} objects. This class provides serialization and
 * deserialization support for Timed instances, which wrap a value with a timestamp.
 * The serialization format is a JSON array: [timestamp, value].
 *
 * <p>The nesting limit of 256 active containers is shared with other wrappers, including
 * tuples, optionals, pairs, triples and HBase columns. Plain appending also counts object arrays,
 * maps and collections. Exceeding the limit raises {@link IllegalArgumentException} during plain
 * appending or {@link ParsingException} when rendering a serialized value.</p>
 *
 * @param <T> the type of value wrapped in the Timed object
 */
@SuppressWarnings("java:S2160")
public class TimedType<T> extends AbstractType<Timed<T>> { //NOSONAR

    private static final Type<Long> LONG_TYPE = TypeFactory.getType(Long.class);

    private static final Type<String> STR_TYPE = TypeFactory.getType(String.class);

    private final String declaringName;

    private final Type<T> valueType;

    private final List<Type<?>> parameterTypes;

    private final List<Type<?>> tupleParseTypes;

    /**
     * Constructs a TimedType instance with the specified value type.
     * This constructor is package-private and should only be called by TypeFactory.
     *
     * @param valueTypeName the name of the type wrapped in the Timed object
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    TimedType(final String valueTypeName) throws IllegalArgumentException {
        this(TypeFactory.getType(valueTypeName));
    }

    TimedType(final Type<T> valueType) {
        super(ClassUtil.getCanonicalClassName(Timed.class) + SK.LESS_THAN + valueType.name() + SK.GREATER_THAN);

        declaringName = ClassUtil.getSimpleClassName(Timed.class) + SK.LESS_THAN + valueType.declaringName() + SK.GREATER_THAN;
        this.valueType = valueType;
        parameterTypes = List.of(valueType);
        tupleParseTypes = List.of(STR_TYPE, valueType);
    }

    /**
     * Returns the declaring name of this type, formatted as {@code Timed<valueType.declaringName()>}.
     *
     * @return the declaring name of this Timed type
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the Class object representing the Timed type.
     *
     * @return the Class object for Timed
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Override
    public Class<Timed<T>> javaType() {
        return (Class) Timed.class;
    }

    /**
     * Returns the parameter types of this generic type.
     * For Timed, this is an immutable list containing a single element: the value type.
     *
     * @return an immutable list containing the value type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type is a parameterized type.
     * {@code TimedType} is always parameterized as it carries a value type parameter.
     *
     * @return {@code true}, indicating this is a parameterized type
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Writes a timed value as the JSON array {@code [timestamp, value]}.
     * The value is serialized by its declared element type handler from {@link #parameterTypes()}
     * (or the value's runtime type handler when the declared element type is {@code Object}),
     * delegating to {@link #serializeTo(CharacterWriter, Timed, JsonXmlSerConfig)}.
     *
     * @param x the Timed object to convert
     * @return the JSON string representation, or {@code null} if x is null
     * @throws ParsingException if container nesting exceeds 256 active containers or a nested mutable container contains a cycle
     * @throws UncheckedIOException if the selected serializer reports an I/O failure
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Timed<T> x) throws RuntimeException {
        return x == null ? null : Utils.serializeTuple(this, x);
    }

    /**
     * Creates a Timed object from its string representation.
     * Expects a JSON array format: [timestamp, value].
     *
     * <p>Each slot is parsed directly from its JSON token using the declared type, preserving decimal
     * precision and scale, including nested generic values.</p>
     * <p>The first slot must use integer notation and fit in a {@code long} (or be null, interpreted
     * as zero); fractional, scientific-notation, and out-of-range metadata is rejected, including
     * when quoted, and so is an empty or blank quoted timestamp ({@code ["", "a"]}). Quoted integer text is
     * JSON-decoded before validation.</p>
     *
     * @param str the string to parse
     * @return a Timed object containing the parsed timestamp and value, or {@code null} if {@code str} is {@code null}
     *         or empty (a blank, non-empty string is not treated as empty and is rejected); negative timestamps are
     *         accepted
     * @throws IllegalArgumentException if the parsed value is not an array with exactly two elements (this includes a blank string, unbalanced brackets
     *         and trailing text)
     * @throws ParsingException if the value token is not valid JSON for the declared value type
     * @throws NumberFormatException if the timestamp slot is not an integer literal (fractional or scientific notation, or an empty or blank
     *         string), or a value token cannot be converted to the declared value type
     * @throws ArithmeticException if the timestamp does not fit in a {@code long}, or a numeric value token is outside the range accepted by the declared value type
     * @see #valueOf(Object)
     * @see #stringOf(Timed)
     */
    @MayReturnNull
    @SuppressWarnings("unchecked")
    @Override
    public Timed<T> valueOf(final String str) throws IllegalArgumentException, ParsingException, NumberFormatException, ArithmeticException {
        if (Strings.isEmpty(str)) {
            return null; // NOSONAR
        }

        // Keep the decoded metadata text: ordinary numeric payload coercion may truncate a fraction.
        final Object[] a = Utils.parseTupleElements(str, name(), tupleParseTypes);

        // Only a JSON null timestamp means zero; the Long parser would read "" as null (blank text gets the same message here).
        if (a[0] != null && Strings.isBlank((String) a[0])) {
            throw new NumberFormatException("Timestamp of " + name() + " must be an integer, but was: \"" + EscapeUtil.escapeJava((String) a[0]) + "\"");
        }

        final Long parsedTimestamp = LONG_TYPE.valueOf((String) a[0]);
        final long timestamp = parsedTimestamp == null ? 0 : parsedTimestamp;
        final T value = (T) a[1];

        return Timed.of(value, timestamp);
    }

    /**
     * Appends the timed value as {@code [timestamp, value]} or the literal {@code null} for a null reference.
     * The value uses its declared handler. A non-null value declared as {@code Object}
     * uses its runtime handler, so nested maps, collections and arrays keep their display format.
     * For a serialized representation, see {@link #stringOf(Timed)}.
     *
     * <p>For a non-null timed value, the handler flushes any temporary buffer it creates.
     * The caller retains ownership of the destination.</p>
     *
     * @param appendable the destination
     * @param x the timed value to append, possibly {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}
     * @throws IOException if writing or flushing the temporary buffer fails
     * @throws IllegalArgumentException if the append path contains a cycle or more than 256 tracked containers
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void appendTo(final Appendable appendable, final Timed<T> x) throws NullPointerException, IOException, RuntimeException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            AbstractTupleType.appendWithMetadata(appendable, x.timestamp(), valueType, x.value());
        }
    }

    /**
     * Writes {@code [timestamp, value]} for a non-null {@link Timed} or the literal {@code null}
     * for a null reference.
     *
     * <p>With {@link JsonXmlSerConfig#isWriteLongAsString()} enabled and a nonzero string
     * quotation character, the writer quotes the timestamp, for example {@code ["7", "v"]}.
     * This preserves integers beyond 2<sup>53</sup> for JavaScript consumers.
     * {@link #valueOf(String)} accepts the quoted form.</p>
     *
     * <p>The declared value handler controls null substitutions. A non-null value declared as
     * {@code Object} uses its runtime type. For structured values see the
     * {@link Type#serializeTo(CharacterWriter, Object, JsonXmlSerConfig) embedded JSON rules}.</p>
     *
     * @param writer the CharacterWriter to write to
     * @param x the Timed object to write
     * @param config the serialization configuration for formatting options, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws ParsingException if container nesting exceeds 256 active containers or a nested mutable container contains a cycle while
     *         circular-reference support is disabled
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Timed<T> x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            AbstractTupleType.serializeWithMetadata(writer, x.timestamp(), valueType, x.value(), config);
        }
    }

    /**
     * Generates the type name for a Timed type with the specified value type.
     *
     * @param valueTypeName the name of the value type
     * @param isDeclaringName if {@code true}, formats {@code Timed<valueType.declaringName()>}; if {@code false}, formats {@code com.landawn.abacus.util.Timed<valueType.name()>}
     * @return the generated type name for Timed with the specified value type
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final String valueTypeName, final boolean isDeclaringName) throws IllegalArgumentException {
        if (isDeclaringName) {
            return ClassUtil.getSimpleClassName(Timed.class) + SK.LESS_THAN + TypeFactory.getType(valueTypeName).declaringName() + SK.GREATER_THAN;
        } else {
            return ClassUtil.getCanonicalClassName(Timed.class) + SK.LESS_THAN + TypeFactory.getType(valueTypeName).name() + SK.GREATER_THAN;
        }
    }
}
