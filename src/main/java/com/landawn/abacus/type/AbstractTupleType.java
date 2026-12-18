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

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Writer;
import java.util.List;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.parser.ParserUtil.XmlEmbeddedJsonConfig;
import com.landawn.abacus.parser.XmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.IdentityHashSet;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Tuple;

/**
 * The abstract base class shared by every {@code TupleNType} ({@code Tuple1Type} ... {@code Tuple9Type}).
 * <p>
 * Concrete subclasses provide the type name, the Java {@link Class} of the wrapped tuple,
 * the per-element {@link Type} list, and a {@link #fromArray(Object[])} factory that
 * rebuilds a typed tuple from its deserialized element array. All other behavior
 * (serialization, deserialization with per-element type conversion, and JSON {@code [...]}
 * formatting) is implemented once here.
 * </p>
 *
 * <p>The nesting limit of 256 active containers is shared with other wrappers, including
 * tuples, optionals, pairs, triples and HBase columns. Plain appending also counts object arrays,
 * maps and collections. Exceeding the limit raises {@link IllegalArgumentException} during plain
 * appending or {@link ParsingException} when rendering a serialized value.</p>
 *
 * @param <T> the concrete {@link Tuple} subtype handled by this type
 */
@SuppressWarnings("java:S2160")
abstract class AbstractTupleType<T extends Tuple<T>> extends AbstractType<T> {

    static final JsonSerConfig XML_SLOT_JSON_CONFIG = new XmlEmbeddedJsonConfig();

    // JsonParserImpl skips its own circular-reference and nesting-depth tracking on directly serializable
    // containers (holders, pairs, triples and map entries). Plain append also needs to track arrays, maps
    // and collections. Only active ancestors count, so sharing a value between siblings is allowed.
    private static final ThreadLocal<ContainerPath> ACTIVE_SERIALIZING_CONTAINERS = new ThreadLocal<>();

    private static final ThreadLocal<ContainerPath> ACTIVE_APPENDING_CONTAINERS = new ThreadLocal<>();

    // A chain of distinct containers bypasses cycle detection. Count immutable wrappers too, without
    // adding them to the identity sets or changing where circular mutable references become null.
    // Only a counter survives on the thread. No container or type handler is retained here.
    private static final int MAX_CONTAINER_DEPTH = 256;
    private static final ThreadLocal<int[]> CONTAINER_DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    private final String declaringName;

    private final Class<T> typeClass;

    private final List<Type<?>> parameterTypes;

    /**
     * Constructs an {@code AbstractTupleType} with the given canonical/declaring names,
     * tuple class, and the per-element {@link Type} list.
     *
     * @param typeName the canonical type name (e.g. {@code "com.landawn.abacus.util.Tuple.Tuple3<...>"})
     * @param declaringName the simple-name form (e.g. {@code "Tuple3<...>"})
     * @param typeClass the {@link Class} of the concrete {@code TupleN} the subclass handles
     * @param parameterTypes the per-element {@link Type} list; arity must match {@code typeClass}
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected AbstractTupleType(final String typeName, final String declaringName, final Class<T> typeClass, final List<Type<?>> parameterTypes)
            throws IllegalArgumentException {
        super(typeName);
        this.declaringName = declaringName;
        this.typeClass = typeClass;
        this.parameterTypes = parameterTypes;
    }

    /**
     * Returns the simple-name declaring form of this tuple type.
     * For example, {@code "Tuple3<String, Integer, Boolean>"}.
     *
     * @return the declaring name of this tuple type
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the Java {@link Class} of the concrete tuple subtype handled by this type.
     *
     * @return the tuple class (e.g., {@code Tuple.Tuple3.class})
     */
    @Override
    public Class<T> javaType() {
        return typeClass;
    }

    /**
     * Returns the list of per-element {@link Type} instances for this tuple type.
     * The size of the list equals the arity of the tuple.
     *
     * @return an immutable list of element types in declaration order
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Returns {@code true} because tuple types are always parameterized with element types.
     *
     * @return {@code true}
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Serializes the tuple to its JSON array string representation.
     * Each element is serialized by its declared element type handler from {@link #parameterTypes()}
     * (or the element's runtime type handler when the declared element type is {@code Object}),
     * delegating to {@link #serializeTo(CharacterWriter, Tuple, JsonXmlSerConfig)}.
     *
     * @param x the tuple value to serialize, may be {@code null}
     * @return a JSON array string (e.g., {@code "[\"foo\", 42, true]"}), or {@code null} if {@code x} is {@code null}
     * @throws ParsingException if container nesting exceeds 256 active containers or a nested mutable container contains a cycle
     * @throws UncheckedIOException if the selected serializer reports an I/O failure
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final T x) throws RuntimeException {
        return x == null ? null : Utils.serializeTuple(this, x);
    }

    /**
     * Deserializes a JSON array string to a typed tuple.
     * <p>
     * The string is expected to be a JSON array whose length is exactly the arity of this tuple type.
     * Each tuple element is parsed directly using the corresponding entry in {@link #parameterTypes()},
     * preserving decimal precision and scale even in nested generic values.
     * </p>
     *
     * @param str the JSON array string to deserialize, may be {@code null} or empty
     * @return a new tuple instance, or {@code null} if {@code str} is {@code null} or empty (a blank, non-empty
     *         string is not treated as empty and is rejected)
     * @throws IllegalArgumentException if the parsed value is not an array whose length exactly matches the tuple
     *         arity (this includes a blank string, unbalanced brackets and trailing text)
     * @throws ParsingException if an element token is not valid JSON for its declared element type
     * @throws NumberFormatException if a numeric element token cannot be converted to its declared element type
     *         (for example the quoted text {@code "1.0"} into an {@code Integer} slot)
     * @throws ArithmeticException if a numeric element is outside the range accepted by its declared type.
     * @see #valueOf(Object)
     * @see #stringOf(Tuple)
     */
    @MayReturnNull
    @Override
    public T valueOf(final String str) throws IllegalArgumentException, ParsingException, NumberFormatException, ArithmeticException {
        if (Strings.isEmpty(str)) {
            return null; // NOSONAR
        }

        return fromArray(Utils.parseTupleElements(str, name(), parameterTypes));
    }

    /**
     * Rebuilds a typed tuple from its deserialized element array. Implementations should
     * cast each element from {@code converted[i]} to the element's declared type and call the
     * matching {@code Tuple.of(...)} factory.
     *
     * @param converted the element array (already type-converted by {@link #valueOf(String)});
     *                  guaranteed to have exactly {@code parameterTypes().size()} elements
     * @return a new tuple instance of the appropriate arity
     * @throws NullPointerException if {@code converted} is {@code null}
     * @throws ArrayIndexOutOfBoundsException if {@code converted} has fewer elements than the tuple arity
     */
    protected abstract T fromArray(Object[] converted) throws NullPointerException, ArrayIndexOutOfBoundsException;

    /**
     * Appends the tuple as display text, for example {@code [{k:1}]}.
     * A null tuple appears as the literal {@code null}.
     *
     * <p>Each element uses its declared handler. A non-null element declared as
     * {@code Object} uses the handler for its runtime class. This keeps nested maps,
     * collections and arrays in their plain text form. A null element uses its declared handler.
     * For a serialized representation, see {@link #stringOf(Tuple)}.</p>
     *
     * <p>When appending a non-null tuple to an unbuffered {@link java.io.Writer},
     * this method flushes its temporary buffer before returning. The caller retains
     * ownership of the destination.</p>
     *
     * @param appendable the target to append to
     * @param x the tuple value to append, may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws IllegalArgumentException if container nesting exceeds 256 active containers or a nested container contains a cycle
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void appendTo(final Appendable appendable, final T x) throws NullPointerException, IOException, RuntimeException {
        if (x == null) {
            appendable.append(NULL_STRING);
            return;
        }

        final int[] depth = enterContainer(true, null);
        try {
            final Object[] elements = x.toArray();

            if (appendable instanceof Writer writer) {
                final BufferedWriter bw = Utils.appendWriter(writer);
                Throwable failure = null;

                try {
                    bw.write(SK._BRACKET_L);

                    for (int i = 0; i < elements.length; i++) {
                        if (i > 0) {
                            bw.write(ELEMENT_SEPARATOR_CHAR_ARRAY);
                        }
                        appendElement(bw, parameterTypes.get(i), elements[i]);
                    }

                    bw.write(SK._BRACKET_R);
                } catch (final IOException | RuntimeException | Error e) {
                    failure = e;
                    throw e;
                } finally {
                    if (bw != writer) {
                        Utils.recycle(bw, failure);
                    }
                }
            } else {
                appendable.append(SK._BRACKET_L);

                for (int i = 0; i < elements.length; i++) {
                    if (i > 0) {
                        appendable.append(ELEMENT_SEPARATOR);
                    }
                    appendElement(appendable, parameterTypes.get(i), elements[i]);
                }

                appendable.append(SK._BRACKET_R);
            }
        } finally {
            depth[0]--;
        }
    }

    /**
     * Appends one slot of a wrapper or tuple-like value ({@code Optional}, {@code Nullable}, {@code Pair},
     * {@code Triple}, {@code TupleN}, {@code Indexed}, {@code Timed}) to an {@code Appendable}, resolving the handler
     * the same way {@link #serializeSlot(CharacterWriter, Type, Object, JsonXmlSerConfig)} does:
     * <ul>
     *   <li>a {@code null} value is written by the declared handler, so its {@code null} rendering applies;</li>
     *   <li>a declared {@code Object} slot carries no type information - and {@code ObjectType} has no {@code appendTo}
     *       of its own, so it falls back to {@code stringOf}, i.e. the JSON form - so the handler of the value's
     *       runtime class is used instead. A map, collection or bean slot value therefore keeps the
     *       {@code toString()}-style form ({@code {k:1}}, not {@code {"k": 1}}), matching what the same value appends
     *       as when it is not wrapped.</li>
     * </ul>
     *
     * @param appendable the target to append to
     * @param declaredType the slot's declared element type handler
     * @param value the slot value, may be {@code null}
     * @throws NullPointerException if the destination or declared type is {@code null}.
     * @throws IOException if the selected type handler or destination writer reports a checked I/O failure.
     * @throws RuntimeException if a value is incompatible with its declared type or its selected type handler cannot serialize it.
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    static void appendElement(final Appendable appendable, final Type declaredType, final Object value)
            throws NullPointerException, IOException, RuntimeException {
        final Type type = (value != null && declaredType.isObject()) ? TypeFactory.getType(value.getClass()) : declaredType;

        type.appendTo(appendable, value);
    }

    // Indexed and Timed both encode [long metadata, payload]. Keep their writer ownership and
    // runtime type selection identical, including when the payload's declared type is Object.
    static void appendWithMetadata(final Appendable out, final long metadata, final Type<?> valueType, final Object value) throws IOException {
        if (out instanceof Writer writer) {
            final BufferedWriter buffered = Utils.appendWriter(writer);
            Throwable failure = null;

            try {
                appendMetadataPair(buffered, metadata, valueType, value);
            } catch (final IOException | RuntimeException | Error e) {
                failure = e;
                throw e;
            } finally {
                if (buffered != writer) {
                    Utils.recycle(buffered, failure);
                }
            }
        } else {
            appendMetadataPair(out, metadata, valueType, value);
        }
    }

    private static void appendMetadataPair(final Appendable out, final long metadata, final Type<?> valueType, final Object value) throws IOException {
        final int[] depth = enterContainer(true, null);
        try {
            out.append(SK._BRACKET_L);
            if (out instanceof StringBuilder sb) {
                sb.append(metadata);
            } else {
                out.append(Long.toString(metadata));
            }
            out.append(ELEMENT_SEPARATOR);
            appendElement(out, valueType, value);
            out.append(SK._BRACKET_R);
        } finally {
            depth[0]--;
        }
    }

    static void serializeWithMetadata(final CharacterWriter writer, final long metadata, final Type<?> valueType, final Object value,
            final JsonXmlSerConfig<?> config) throws IOException {
        final int[] depth = enterContainer(false, null);
        try {
            writer.write(SK._BRACKET_L);
            final char quote = config != null && config.isWriteLongAsString() ? config.getStringQuotation() : 0;
            if (quote != 0) {
                writer.write(quote);
            }
            writer.write(metadata);
            if (quote != 0) {
                writer.write(quote);
            }
            writer.write(ELEMENT_SEPARATOR_CHAR_ARRAY);
            serializeSlot(writer, valueType, value, config);
            writer.write(SK._BRACKET_R);
        } finally {
            depth[0]--;
        }
    }

    // Single-slot wrappers can themselves hold other wrappers, including through an Object element.
    static <E> String stringOfWrapped(final Type<E> type, final E value) {
        final int[] depth = enterContainer(false, null);
        try {
            return type.stringOf(value);
        } finally {
            depth[0]--;
        }
    }

    // Immutable optionals need the same depth limit as stringOf, without an identity table.
    static void writeRawWrapped(final BufferedJsonWriter writer, final Type<?> type, final Object value, final JsonSerConfig config) throws IOException {
        final int[] depth = enterContainer(false, null);
        try {
            writeRawJsonValue(writer, type, value, config);
        } finally {
            depth[0]--;
        }
    }

    static void appendWrapped(final Appendable out, final Type<?> type, final Object value) throws IOException {
        final int[] depth = enterContainer(true, null);
        try {
            appendElement(out, type, value);
        } finally {
            depth[0]--;
        }
    }

    static void serializeWrapped(final CharacterWriter writer, final Type<?> type, final Object value, final JsonXmlSerConfig<?> config) throws IOException {
        final int[] depth = enterContainer(false, null);
        try {
            serializeSlot(writer, type, value, config);
        } finally {
            depth[0]--;
        }
    }

    private static int[] enterContainer(final boolean appending, final Object trackedContainer) {
        final int[] depth = CONTAINER_DEPTH.get();
        if (depth[0] >= MAX_CONTAINER_DEPTH) {
            throw depthExceeded(appending, trackedContainer);
        }

        depth[0]++;
        return depth;
    }

    private static RuntimeException depthExceeded(final boolean appending, final Object trackedContainer) {
        // Mutable containers check for cycles first. The caller's finally block only runs on success.
        if (trackedContainer != null) {
            removeContainer(appending ? ACTIVE_APPENDING_CONTAINERS : ACTIVE_SERIALIZING_CONTAINERS, trackedContainer);
        }

        final String message = "Container nesting depth exceeded " + MAX_CONTAINER_DEPTH;
        return appending ? new IllegalArgumentException(message) : new ParsingException(message);
    }

    static boolean enterMutableContainer(final Object container, final JsonXmlSerConfig<?> config) throws ParsingException {
        if (!addContainer(ACTIVE_SERIALIZING_CONTAINERS, container)) {
            if (config != null && config.isCircularReferenceSupported()) {
                return false;
            }

            throw new ParsingException("Self reference found in obj: " + ClassUtil.getClassName(container.getClass()));
        }

        enterContainer(false, container);
        return true;
    }

    static void exitMutableContainer(final Object container) {
        removeContainer(ACTIVE_SERIALIZING_CONTAINERS, container);
        CONTAINER_DEPTH.get()[0]--;
    }

    static void enterAppendContainer(final Object container) throws IllegalArgumentException {
        if (!addContainer(ACTIVE_APPENDING_CONTAINERS, container)) {
            throw new IllegalArgumentException("Self reference found in obj: " + ClassUtil.getClassName(container.getClass()));
        }

        enterContainer(true, container);
    }

    static void exitAppendContainer(final Object container) {
        removeContainer(ACTIVE_APPENDING_CONTAINERS, container);
        CONTAINER_DEPTH.get()[0]--;
    }

    // Most paths contain only a single entry, pair or holder. Allocate an identity table only
    // when a second container is nested, then drop the entire path when its root exits.
    private static final class ContainerPath {
        final Object root;
        IdentityHashSet<Object> nested;

        ContainerPath(final Object root) {
            this.root = root;
        }
    }

    private static boolean addContainer(final ThreadLocal<ContainerPath> path, final Object container) {
        final ContainerPath active = path.get();
        if (active == null) {
            path.set(new ContainerPath(container));
            return true;
        }
        if (active.root == container) {
            return false;
        }
        if (active.nested == null) {
            active.nested = new IdentityHashSet<>(4);
        }
        return active.nested.add(container);
    }

    private static void removeContainer(final ThreadLocal<ContainerPath> path, final Object container) {
        final ContainerPath active = path.get();
        if (active.root == container) {
            // Remove the application-defined path even on failure. Only the primitive depth array
            // can outlive the call on a worker thread.
            path.remove();
        } else {
            active.nested.remove(container);
        }
    }

    /**
     * Writes the tuple as {@code [first, ..., last]}, or the literal {@code null} for a null tuple.
     * Each position keeps its declared type handler. A non-null value declared as {@code Object}
     * uses its runtime handler, so an integer in that position stays a JSON number.
     *
     * <p>Configured date formats, quotation marks and null substitutions can change individual
     * values from their {@link #stringOf(Tuple)} representation. Nested structures retain their
     * delimiters as described in the {@link Type#serializeTo(CharacterWriter, Object, JsonXmlSerConfig)
     * embedded JSON rules}.</p>
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the tuple value to write, may be {@code null}
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws ParsingException if container nesting exceeds 256 active containers or a nested mutable container contains a cycle while
     *         circular-reference support is disabled
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final T x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
            return;
        }

        final int[] depth = enterContainer(false, null);
        try {
            final Object[] elements = x.toArray();

            writer.write(SK._BRACKET_L);

            for (int i = 0; i < elements.length; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR_CHAR_ARRAY);
                }
                serializeSlot(writer, parameterTypes.get(i), elements[i], config);
            }

            writer.write(SK._BRACKET_R);
        } finally {
            depth[0]--;
        }
    }

    /**
     * Writes one slot of a wrapper or tuple-like value ({@code Optional}, {@code Nullable}, {@code Pair}, {@code Triple},
     * {@code TupleN}, {@code Indexed}, {@code Timed}) to a {@code CharacterWriter}, resolving the handler the same way
     * the JSON serializer does for a collection element or map value:
     * <ul>
     *   <li>a {@code null} value is written by the declared handler, so its null-substitution flags apply;</li>
     *   <li>a declared {@code Object} slot carries no type information, so the handler of the value's runtime class is used
     *       (a registered subtype declared as its base type keeps the declared handler);</li>
     *   <li>a serializable handler (scalars, tuples, optionals, registered single-value types, {@code List<Integer>} ...)
     *       writes the value itself;</li>
     *   <li>a structured handler that is not serializable (bean, map, {@code List<Object>}, {@code Object[]}) would
     *       otherwise emit a quoted JSON <i>string</i>, so a {@link JsonSerConfig} writes the value as embedded JSON
     *       using that configuration. An {@link XmlSerConfig} instead uses {@code rawJsonConfig(config)}, which retains
     *       the JSON defaults while carrying circular-reference support and rejecting present-null {@code Nullable}
     *       values, including those nested inside the structured slot. Other configurations, including {@code null},
     *       use escaped {@code stringOf} text.
     *       Embedded JSON is written straight to the writer only with a {@code JsonSerConfig} and a JSON writer;
     *       otherwise it goes through {@code writeCharacter} so it is escaped for the target format. This also
     *       handles a {@code JsonSerConfig} reaching an XML or CSV writer through the public {@code Type.serializeTo}
     *       API. The embedded JSON is always written compactly: {@code prettyFormat} is deliberately not propagated
     *       to it, because this helper is not told the caller's current indentation and a pretty embedded structure
     *       would restart at the left margin. An unregistered plain object (serialization type {@code UNKNOWN}) keeps
     *       the handler's own quoted {@code toString()} form.</li>
     * </ul>
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param declaredType the slot's declared element type handler
     * @param value the slot value, may be {@code null}
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if the destination or declared type is {@code null}.
     * @throws IOException if the selected type handler or destination writer reports a checked I/O failure.
     * @throws RuntimeException if a value is incompatible with its declared type or its selected type handler cannot serialize it.
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    static void serializeSlot(final CharacterWriter writer, final Type declaredType, final Object value, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        if (value == null) {
            declaredType.serializeTo(writer, null, config);
            return;
        }

        // Only object conversions may supply another Java type for a declared slot. The
        // ordinary typed writer keeps its strict behavior for incompatible values.
        final boolean converting = config instanceof JsonSerConfig && config == Utils.Json.CONVERSION_CONFIG;
        final Type type = converting ? ParserUtil.containerElementType(declaredType, value)
                : declaredType.isObject() ? TypeFactory.getType(value.getClass()) : declaredType;

        if (converting && (type.isCollection() || type.isObjectArray())) {
            serializeContainer(writer, type, value, config);
        } else if (type.isSerializable() || type.serializationType() == SerializationType.UNKNOWN) {
            type.serializeTo(writer, value, config);
        } else {
            serializeContainer(writer, type, value, config);
        }
    }

    // Shared embedded-container path so CollectionType and ObjectArrayType (even when isSerializable()
    // is true for wrapper/tuple elements that may hold back-references) and non-serializable slots both
    // register active containers on JsonParserImpl's circular-reference path.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    static void serializeContainer(final CharacterWriter writer, final Type type, final Object value, final JsonXmlSerConfig<?> config) throws IOException {
        if (config instanceof JsonSerConfig jsonConfig) {
            // A standalone Type.serializeTo call has no active parser. Its nested write would otherwise
            // treat the slot as a new root, stripping the brackets that separate it from adjacent values.
            // The embedded writer also has no parent indentation, so keep the structure compact.
            final JsonSerConfig embeddedConfig = jsonConfig.isPrettyFormat() || !jsonConfig.isBracketRootValue()
                    ? jsonConfig.copy().setPrettyFormat(false).setBracketRootValue(true)
                    : jsonConfig;

            if (writer instanceof BufferedJsonWriter jsonWriter) {
                ParserUtil.serializeContainer(Utils.Json.PARSER, value, type, embeddedConfig, jsonWriter);
            } else {
                // A JSON config can still arrive on an XML or CSV writer (Type.serializeTo is public API): the
                // parser would write raw JSON - unescaped ", < and & - into that format. Emit the text through
                // writeCharacter so it is escaped for the target format, as CollectionType and ObjectArrayType do.
                writer.writeCharacter(ParserUtil.serializeContainer(Utils.Json.PARSER, value, type, embeddedConfig));
            }
        } else {
            // XML wrapper/tuple roots also embed structured slots as JSON. Keep that fallback's usual
            // JSON defaults, carrying circular-reference support and the presence check into nested values.
            writer.writeCharacter(config instanceof XmlSerConfig ? ParserUtil.serializeContainer(Utils.Json.PARSER, value, type, rawJsonConfig(config))
                    : type.stringOf(value));
        }
    }
}
