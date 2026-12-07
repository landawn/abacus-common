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

package com.landawn.abacus.parser;

import static com.landawn.abacus.parser.AbstractJsonReader.eventChars;
import static com.landawn.abacus.parser.JsonReader.COLON;
import static com.landawn.abacus.parser.JsonReader.COMMA;
import static com.landawn.abacus.parser.JsonReader.END_BRACE;
import static com.landawn.abacus.parser.JsonReader.END_BRACKET;
import static com.landawn.abacus.parser.JsonReader.END_DOUBLE_QUOTE;
import static com.landawn.abacus.parser.JsonReader.END_SINGLE_QUOTE;
import static com.landawn.abacus.parser.JsonReader.EOF;
import static com.landawn.abacus.parser.JsonReader.START_BRACE;
import static com.landawn.abacus.parser.JsonReader.START_BRACKET;
import static com.landawn.abacus.parser.JsonReader.START_DOUBLE_QUOTE;
import static com.landawn.abacus.parser.JsonReader.START_SINGLE_QUOTE;
import static com.landawn.abacus.parser.JsonReader.UNDEFINED;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.CharBuffer;
import java.util.AbstractCollection;
import java.util.AbstractMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.type.ByteType;
import com.landawn.abacus.type.DoubleType;
import com.landawn.abacus.type.FloatType;
import com.landawn.abacus.type.IntegerType;
import com.landawn.abacus.type.LongType;
import com.landawn.abacus.type.ObjectType;
import com.landawn.abacus.type.ShortType;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.type.Type.SerializationType;
import com.landawn.abacus.util.Array;
import com.landawn.abacus.util.BooleanList;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.Charsets;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Dataset;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.EntityId;
import com.landawn.abacus.util.EscapeUtil;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.IdentityHashSet;
import com.landawn.abacus.util.ImmutableEntry;
import com.landawn.abacus.util.Indexed;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.MapEntity;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.MutableInt;
import com.landawn.abacus.util.MutableLong;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.NamingPolicy;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.PrimitiveList;
import com.landawn.abacus.util.RowDataset;
import com.landawn.abacus.util.Seid;
import com.landawn.abacus.util.Sheet;
import com.landawn.abacus.util.ShortList;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Timed;
import com.landawn.abacus.util.Triple;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple1;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.Tuple.Tuple4;
import com.landawn.abacus.util.Tuple.Tuple5;
import com.landawn.abacus.util.Tuple.Tuple6;
import com.landawn.abacus.util.Tuple.Tuple7;
import com.landawn.abacus.util.Tuple.Tuple8;
import com.landawn.abacus.util.Tuple.Tuple9;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.stream.Stream;

/**
 * Internal implementation of JSON parser for serialization and deserialization operations.
 *
 * <p>This class provides the core implementation for converting Java objects to JSON format
 * and vice versa. It extends {@link AbstractJsonParser} and provides optimized handling for
 * various data types including primitives, collections, maps, beans, datasets, and entity IDs.</p>
 *
 * <p>A blank primitive-list root is read as {@code null}, even with {@code readNullToEmpty} enabled; use {@code []} for
 * an empty primitive list. Root and nested primitive lists use their list type's element conversions, which can differ
 * from primitive-array conversions. Element-type and {@code ignoreNullOrEmpty} settings do not change these conversions.</p>
 *
 * <p>Failures from collection/map constructors are unwrapped and converted to runtime exceptions by
 * {@link com.landawn.abacus.util.ExceptionUtil#toRuntimeException(Throwable, boolean)}; for example, an {@link IOException} becomes an
 * {@link UncheckedIOException}.</p>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Efficient JSON serialization with configurable formatting options</li>
 *   <li>Robust JSON deserialization with type safety</li>
 *   <li>Support for complex types (Dataset, Sheet, EntityId, MapEntity)</li>
 *   <li>Circular reference handling: with {@code circularReferenceSupported} enabled an object already on the
 *       current serialization path is written as {@code null}; when disabled (default) no identities are tracked.
 *       In both modes a graph nested deeper than 256 structured values is rejected with a
 *       {@link ParsingException} - the cycle heuristic of the default mode, and a stack-overflow guard in the
 *       other. Deserialization separately permits 256 nested parsing dispatch levels. Ordinary Map/List
 *       roots are not counted, while typed wrapper dispatch can consume additional levels, so the read and
 *       write boundaries need not coincide</li>
 *   <li>Streaming support for large JSON arrays</li>
 *   <li>Numeric conversion on read: an <i>unquoted</i> decimal token read into an integral slot is truncated
 *       toward zero ({@code [1.50]} into a {@code List<Integer>} yields {@code [1]}), while the quoted form is
 *       parsed by the target type itself and rejects it - see
 *       {@link #readValue(JsonReader, boolean, com.landawn.abacus.type.Type)}</li>
 *   <li>Configurable {@code null} value handling and property exclusion</li>
 *   <li>Pretty printing and indentation support</li>
 * </ul>
 *
 * <p>This class is package-private and should be accessed through {@link ParserFactory} or
 * {@link JsonParser} interface.</p>
 *
 * @see AbstractJsonParser
 * @see JsonSerConfig
 * @see JsonDeserConfig
 * @see ParserFactory
 */
@SuppressWarnings("deprecation")
// Package-private extension lets compact XML values retain XML map constraints at nested JSON map boundaries.
class JsonParserImpl extends AbstractJsonParser {

    private static final String COLUMN_NAMES = "columnNames";

    private static final String COLUMN_TYPES = "columnTypes";

    private static final String COLUMNS = "columns";

    private static final String PROPERTIES = "properties";

    private static final String IS_FROZEN = "isFrozen";

    private static final String ROW_KEY_SET = "rowKeySet";
    private static final String COLUMN_KEY_SET = "columnKeySet";
    private static final String ROW_KEY_TYPE = "rowKeyType";
    private static final String COLUMN_KEY_TYPE = "columnKeyType";

    private static final Map<String, Integer> datasetSheetPropOrder = new HashMap<>();

    static {
        datasetSheetPropOrder.put(COLUMN_NAMES, 3);
        datasetSheetPropOrder.put(COLUMN_TYPES, 4);
        datasetSheetPropOrder.put(PROPERTIES, 5);
        datasetSheetPropOrder.put(IS_FROZEN, 6);
        datasetSheetPropOrder.put(COLUMNS, 7);
        datasetSheetPropOrder.put(ROW_KEY_SET, 8);
        datasetSheetPropOrder.put(COLUMN_KEY_SET, 9);
        datasetSheetPropOrder.put(ROW_KEY_TYPE, 10);
        datasetSheetPropOrder.put(COLUMN_KEY_TYPE, 11);
    }

    private static final JsonDeserConfig jdcForStringElement = JsonDeserConfig.create().setElementType(String.class);

    private static final JsonDeserConfig jdcForTypeElement = JsonDeserConfig.create().setElementType(Type.class);

    private static final JsonDeserConfig jdcForPropertiesElement = JsonDeserConfig.create().setElementType(String.class).setMapKeyType(String.class);

    // A short String source starts with an empty token buffer instead of a pooled one: JsonStringReader copies a token into
    // it only for an escape or trailing whitespace and then replaces it with a buffer of the needed size (it never writes
    // into the empty array, and Objectory.recycle ignores it). The pooled buffer's full wipe on recycle was most of a small
    // document's parse time; above this length that fixed cost is minor, while growing from empty for one long escaped
    // token would allocate and copy more than the pooled buffer.
    private static final int MAX_SOURCE_LENGTH_FOR_EMPTY_TOKEN_BUFFER = 256;

    private static final char[] EMPTY_TOKEN_BUFFER = {};

    private static char[] createTokenBuffer(final int sourceLength) {
        return sourceLength <= MAX_SOURCE_LENGTH_FOR_EMPTY_TOKEN_BUFFER ? EMPTY_TOKEN_BUFFER : Objectory.createCharArrayBuffer();
    }

    /**
     * Constructs a new {@code JsonParserImpl} with default configuration.
     */
    JsonParserImpl() {
    }

    /**
     * Constructs a new {@code JsonParserImpl} with the specified serialization and deserialization configurations.
     *
     * @param jsonSerConfig the serialization configuration
     * @param jsonDeserConfig the deserialization configuration
     */
    JsonParserImpl(final JsonSerConfig jsonSerConfig, final JsonDeserConfig jsonDeserConfig) {
        super(jsonSerConfig, jsonDeserConfig);
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation uses an internal {@link JsonReader} for parsing and applies the
     * configured property matching, type conversion, and null-handling rules.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true)
     *     .setReadNullToEmpty(true);
     *
     * String json = "{\"name\":\"John\",\"age\":30}";
     * User user = parser.parse(json, config, Type.of(User.class));
     *
     * // Deserialize collection with type safety
     * String jsonArray = "[{\"id\":1},{\"id\":2}]";
     * List<Item> items = parser.parse(jsonArray, config, Type.of(new TypeReference<List<Item>>() {}));
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the JSON string to parse; may be {@code null} or empty
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param targetType the type of the target object to deserialize into; must not be {@code null}
     * @return the deserialized object of type {@code T}; if the source is empty, an empty value (or the
     *         default value, depending on the target type) is returned; if the source is {@code null}, the
     *         same empty value is returned when {@code readNullToEmpty} is enabled, otherwise the
     *         target type's default value
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target type
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public <T> T parse(String source, JsonDeserConfig config, Type<? extends T> targetType)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(targetType, cs.targetType);

        final JsonDeserConfig configToUse = check(config);

        if ((Strings.isEmpty(source) && configToUse.isReadNullToEmpty()) || (source != null && source.isEmpty())) {
            return emptyOrDefault(targetType, configToUse);
        } else if (source == null) {
            return targetType.defaultValue();
        }

        if (canReadRootScalarDirectly(targetType)) {
            return readRootScalar(source, configToUse, targetType);
        }

        final char[] cbuf = createTokenBuffer(source.length());

        try {
            final JsonReader jr = JsonStringReader.parse(source, cbuf);

            return parse(source, jr, configToUse, targetType, null);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            Objectory.recycle(cbuf);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation delegates to {@link #parse(String, JsonDeserConfig, Type)}
     * after converting the class to a Type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     *
     * String json = "{\"name\":\"John\",\"age\":30}";
     * User user = parser.parse(json, config, User.class);
     * }</pre>
     *
     * @param <T> the type of the target class
     * @param source the JSON string to parse; may be {@code null} or empty
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param targetClass the class of the target object to deserialize into; must not be {@code null}
     * @return the deserialized object of type {@code T}; if the source is empty, an empty value (or the
     *         default value, depending on the target type) is returned; if the source is {@code null}, the
     *         same empty value is returned when {@code readNullToEmpty} is enabled, otherwise the
     *         target type's default value
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target class
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public <T> T parse(final String source, final JsonDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return parse(source, config, Type.of(targetClass));
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation parses a JSON array and populates the provided array with
     * deserialized elements. The array must be pre-allocated with sufficient size.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * String json = "[1, 2, 3, 4, 5]";
     * Integer[] numbers = new Integer[5];
     * parser.parseInto(json, config, numbers);
     * // numbers array is now filled: [1, 2, 3, 4, 5]
     * }</pre>
     *
     * @param source the JSON array string to parse; may be {@code null} or empty (in which case no action is taken)
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param output the pre-allocated array to populate with parsed values; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws IndexOutOfBoundsException if more parsed elements are retained than the output array can hold
     * @throws ParsingException if the source cannot be parsed as an element sequence
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public void parseInto(final String source, final JsonDeserConfig config, final Object[] output)
            throws IllegalArgumentException, IndexOutOfBoundsException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(output, cs.output);

        final JsonDeserConfig configToUse = check(config);

        // Empty-source guard like the Map overload: an empty source would otherwise reach the
        // EOF readValue path and fabricate a spurious "" element.
        if (Strings.isEmpty(source)) {
            return;
        }

        final char[] cbuf = createTokenBuffer(source.length());

        try {
            final JsonReader jr = JsonStringReader.parse(source, cbuf);

            parse(source, jr, configToUse, Type.of(output.getClass()), output);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            Objectory.recycle(cbuf);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation parses a JSON array and adds the deserialized elements to the
     * provided collection. The collection is not cleared before adding elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * String json = "[\"apple\", \"banana\", \"orange\"]";
     * List<String> fruits = new ArrayList<>();
     * parser.parseInto(json, config, fruits);
     * // fruits now contains: ["apple", "banana", "orange"]
     * }</pre>
     *
     * @param source the JSON array string to parse; may be {@code null} or empty (in which case no action is taken)
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param output the collection to populate with parsed elements; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws UnsupportedOperationException if parsing attempts to insert an element into a collection that does not support insertion
     * @throws ParsingException if the source cannot be parsed as an element sequence
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public void parseInto(final String source, final JsonDeserConfig config, final Collection<?> output)
            throws IllegalArgumentException, UnsupportedOperationException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(output, cs.output);

        final JsonDeserConfig configToUse = check(config);

        // Empty-source guard like the Map overload: an empty source would otherwise reach the
        // EOF readValue path and add a spurious "" element to the output collection.
        if (Strings.isEmpty(source)) {
            return;
        }

        final char[] cbuf = createTokenBuffer(source.length());

        try {
            final JsonReader jr = JsonStringReader.parse(source, cbuf);

            parse(source, jr, configToUse, Type.of(output.getClass()), output);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            Objectory.recycle(cbuf);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation parses a JSON object and adds the deserialized key-value pairs
     * to the provided map. The map is not cleared before adding entries.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * String json = "{\"key1\":\"value1\",\"key2\":\"value2\"}";
     * Map<String, String> map = new HashMap<>();
     * parser.parseInto(json, config, map);
     * // map now contains: {key1=value1, key2=value2}
     * }</pre>
     *
     * @param source the JSON object string to parse; may be {@code null} or empty (in which case no action is taken)
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param output the map to populate with parsed key-value pairs; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws UnsupportedOperationException if parsing attempts to insert an entry into a map that does not support insertion
     * @throws ParsingException if the JSON structure is invalid or not an object
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public void parseInto(final String source, final JsonDeserConfig config, final Map<?, ?> output)
            throws IllegalArgumentException, UnsupportedOperationException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(output, cs.output);

        final JsonDeserConfig configToUse = check(config);

        if (Strings.isEmpty(source)) {
            return;
        }

        final char[] cbuf = createTokenBuffer(source.length());

        try {
            final JsonReader jr = JsonStringReader.parse(source, cbuf);

            parse(source, jr, configToUse, mapType, output);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            Objectory.recycle(cbuf);
        }
    }

    /**
     * Reads and deserializes a JSON string using a {@link JsonReader} into the specified target type.
     *
     * <p>This is an internal method that performs the actual JSON parsing using a {@code JsonReader}.
     * It handles various serialization types including arrays, collections, maps, beans, datasets,
     * sheets, and entity IDs. The method dispatches to type-specific read methods based on the
     * serialization type of the target type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonReader jr = JsonStringReader.parse(jsonString, charBuffer);
     * MyBean bean = parse(jsonString, jr, config, Type.of(MyBean.class), null);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the original JSON string source
     * @param jr the JsonReader instance for parsing the JSON
     * @param config the deserialization configuration
     * @param targetType the type of the target object to deserialize into
     * @param output optional pre-existing output object (array, collection, or map) to populate; may be {@code null}
     * @return the deserialized object of type {@code T}
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if the JSON structure doesn't match the target type or is invalid
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     * @throws IndexOutOfBoundsException if {@code output} is an array that is too small for the parsed elements
     * @throws UnsupportedOperationException if {@code output} is a collection or map that does not support insertion
     */
    protected <T> T parse(final String source, final JsonReader jr, final JsonDeserConfig config, final Type<? extends T> targetType, final Object output)
            throws UncheckedIOException, ParsingException, IOException, IndexOutOfBoundsException, UnsupportedOperationException {
        final T result = doParse(source, jr, config, targetType, output);

        // Match deserialize(String, ...) (see read(Object, JsonReader, ...)): scalar SERIALIZABLE values are
        // converted directly from the source string; structured paths, including primitive lists, consume JsonReader
        // tokens and must reject a second root value or trailing junk.
        if (targetType.serializationType() != SerializationType.SERIALIZABLE || targetType.isArray() || targetType.isCollection()
                || targetType.isPrimitiveList()) {
            verifyEndOfInput(jr);
        }

        return result;
    }

    /**
     * Performs the actual dispatch of {@link #parse(String, JsonReader, JsonDeserConfig, Type, Object)}
     * to the type-specific read method, without the trailing end-of-input check.
     *
     * @param <T> the type of the target object
     * @param source the original JSON string source, used for scalar fallback conversion
     * @param jr the JsonReader instance for parsing the JSON
     * @param config the deserialization configuration
     * @param targetType the type of the target object to deserialize into
     * @param output optional pre-existing output object (array, collection, or map) to populate; may be {@code null}
     * @return the deserialized object of type {@code T}
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if the target type is not supported, or the JSON does not match it
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     * @throws IndexOutOfBoundsException if {@code output} is an array that is too small for the parsed elements
     * @throws UnsupportedOperationException if {@code output} is a collection or map that does not support insertion
     */
    @SuppressWarnings("unchecked")
    private <T> T doParse(final String source, final JsonReader jr, final JsonDeserConfig config, final Type<? extends T> targetType, final Object output)
            throws UncheckedIOException, ParsingException, IOException, IndexOutOfBoundsException, UnsupportedOperationException {
        final Class<? extends T> targetClass = targetType.javaType();
        final Object[] a = (output instanceof Object[]) ? (Object[]) output : null;
        final Collection<Object> c = (output instanceof Collection) ? (Collection<Object>) output : null;
        final Map<Object, Object> m = (output instanceof Map) ? (Map<Object, Object>) output : null;

        switch (targetType.serializationType()) {
            case SERIALIZABLE:
                if (targetType.isArray()) {
                    return readArray(jr, config, null, true, targetClass, targetType, a);
                } else if (targetType.isCollection()) {
                    return readCollection(jr, config, null, null, true, targetClass, targetType, c);
                } else if (targetType.isPrimitiveList()) {
                    return readPrimitiveList(jr, true, targetType);
                } else {
                    return (T) readNullToEmpty(targetType, rootScalarValue(targetType, source), config.isReadNullToEmpty(), config);
                }

            case ENTITY:
                return readBean(jr, config, true, targetClass, targetType);

            case MAP:
                return readMap(jr, config, null, true, targetClass, targetType, m);

            case ARRAY:
                return readArray(jr, config, null, true, targetClass, targetType, a);

            case COLLECTION:
                return readCollection(jr, config, null, null, true, targetClass, targetType, c);

            case MAP_ENTITY:
                return readMapEntity(jr, config, true, targetClass, targetType);

            case DATASET:
                return readDataset(jr, UNDEFINED, config, true, targetClass, targetType);

            case SHEET:
                return readSheet(jr, UNDEFINED, config, true, targetClass, targetType);

            case ENTITY_ID:
                return readEntityId(jr, config, true, targetClass, targetType);

            default:
                final int firstToken = jr.nextToken();

                checkNoTextBeforeRoot(jr, firstToken);

                if (Object.class.equals(targetClass)) {
                    if (firstToken == START_BRACE) {
                        return (T) readMap(jr, config, null, false, Map.class, null, null);
                    } else if (firstToken == START_BRACKET) {
                        return (T) readCollection(jr, config, null, null, false, List.class, null, null);
                    }
                }

                throw new ParsingException("Unsupported class: " + ClassUtil.getCanonicalClassName(targetType.javaType()) //NOSONAR
                        + ". Only Array/List/Map and Bean class with getter/setter methods are supported", firstToken); //NOSONAR
        }
    }

    /**
     * Whether a top-level value of {@code type} is written as its raw {@link Type#stringOf(Object) stringOf} text
     * (configuration not applied) instead of through the JSON writer. Primitive lists ({@code IntList},
     * {@code LongList}, {@code CharList}, ...) are containers, like arrays: the raw {@code stringOf} route would ignore the
     * configuration ({@code writeLongAsString}, char quotation, {@code bracketRootValue}) and single-quote {@code CharList}
     * elements.
     */
    private static boolean isWrittenAsRawText(final Type<?> type) {
        return type.isSerializable() && !(type.isCollection() || type.isArray() || type.isPrimitiveList() || type.javaType().isEnum());
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation converts Java objects to JSON string format with support for:</p>
     * <ul>
     *   <li>Circular reference handling: when {@code circularReferenceSupported} is enabled, an object already on
     *       the current serialization path is written as {@code null}; when disabled (default) no identities are
     *       tracked. In both modes a graph nested deeper than 256 structured values fails with a
     *       {@link ParsingException} (a cyclic graph exceeds that bound when identity tracking is disabled)</li>
     *   <li>Pretty printing and indentation</li>
     *   <li>Custom property naming policies</li>
     *   <li>Selective property inclusion/exclusion</li>
     *   <li>Special handling for Dataset, Sheet, EntityId, and MapEntity types</li>
     * </ul>
     *
     * <p>A top-level scalar (a {@code String}, {@code Character}, number, date/time, optional wrapper, ...) is written as
     * its raw text, not as a JSON string literal - {@code "abc"} is written as {@code abc} - and the configuration
     * (for example {@code writeLongAsString}) does not apply to it; {@link #deserialize(String, JsonDeserConfig, Class)}
     * reads that text back. Any other value whose type handler writes it as text, such as a {@code Pair} or a
     * {@code Multiset}, is written the same way. Enums, arrays, collections, primitive lists, maps and beans are written
     * as JSON with the configuration applied; a scalar nested in them is written as a JSON value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 30);
     * JsonSerConfig config = new JsonSerConfig()
     *     .setPrettyFormat(true)
     *     .setExclusion(Exclusion.NULL);
     *
     * String json = parser.serialize(user, config);
     * // Result (formatted):
     * // {
     * //     "name": "John",
     * //     "age": 30
     * // }
     * }</pre>
     *
     * @param obj the object to serialize; may be {@code null}
     * @param config the serialization configuration to use; may be {@code null} to use default configuration
     * @return the JSON string representation; returns empty string if {@code obj} is {@code null}
     * @throws ParsingException if the object type is not supported for serialization, if a bean exposes no
     *         serializable property while {@code failOnEmptyBean} is enabled, or if structured values are nested
     *         more than 256 levels deep - which a cyclic graph always is when {@code circularReferenceSupported}
     *         is disabled (the default), because nothing else stops the recursion
     * @throws UncheckedIOException if a value serializer cannot read an underlying stream or reader while generating its JSON
     *         representation
     */
    @Override
    public String serialize(final Object obj, final JsonSerConfig config) throws ParsingException, UncheckedIOException {
        final JsonSerConfig configToUse = check(config);

        if (obj == null) {
            return Strings.EMPTY;
        }

        final Class<?> cls = obj.getClass();
        final Type<Object> type = Type.of(cls);

        if (isWrittenAsRawText(type)) {
            return Strings.nullToEmpty(type.stringOf(obj));
        }

        final BufferedJsonWriter bw = Objectory.createBufferedJsonWriter();
        final BufferedJsonWriter prevWriter = ACTIVE_WRITER.get();
        final IdentityHashSet<Object> prevSerializedObjects = ACTIVE_SERIALIZED_OBJECTS.get();
        final IdentityHashSet<Object> serializedObjects = !configToUse.isCircularReferenceSupported() ? null : new IdentityHashSet<>();
        ACTIVE_WRITER.set(bw);
        if (serializedObjects != null) {
            ACTIVE_SERIALIZED_OBJECTS.set(serializedObjects);
        } else if (prevSerializedObjects != null) {
            ACTIVE_SERIALIZED_OBJECTS.remove();
        }

        try {
            write(obj, configToUse, serializedObjects, type, bw, false);

            return bw.toString();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (prevWriter == null) {
                ACTIVE_WRITER.remove();
            } else {
                ACTIVE_WRITER.set(prevWriter);
            }
            if (serializedObjects != null || prevSerializedObjects != null) {
                if (prevSerializedObjects == null) {
                    ACTIVE_SERIALIZED_OBJECTS.remove();
                } else {
                    ACTIVE_SERIALIZED_OBJECTS.set(prevSerializedObjects);
                }
            }
            Objectory.recycle(bw);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation serializes the object to JSON and writes it to the specified file.
     * If the file doesn't exist, it will be created. If it exists, it will be overwritten.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 30);
     * JsonSerConfig config = new JsonSerConfig()
     *     .setPrettyFormat(true);
     *
     * File outputFile = new File("user.json");
     * parser.serialize(user, config, outputFile);
     * // File now contains the JSON representation of the user
     * }</pre>
     *
     * @param obj the object to serialize; may be {@code null} (writes empty string to file)
     * @param config the serialization configuration to use; may be {@code null} to use default configuration
     * @param output the file to write the JSON to; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null} or a directory.
     * @throws ParsingException if the object type is not supported for serialization
     * @throws UncheckedIOException if creating, opening, writing, flushing or closing {@code output}, or reading a resource-backed value
     *         while producing JSON, fails
     */
    @Override
    public void serialize(final Object obj, final JsonSerConfig config, final File output)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(output, cs.output);

        final JsonSerConfig configToUse = check(config);

        if (obj == null) {
            try {
                IOUtil.write(Strings.EMPTY, output);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }

            return;
        }

        final Class<?> cls = obj.getClass();
        final Type<Object> type = Type.of(cls);

        if (isWrittenAsRawText(type)) {
            try {
                IOUtil.write(Strings.nullToEmpty(type.stringOf(obj)), output);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }

            return;
        }

        try {
            createNewFileIfNotExists(output);

            try (final Writer writer = IOUtil.newFileWriter(output)) {
                serialize(obj, configToUse, writer);

                writer.flush();
            }
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation serializes the object to JSON and writes it to the specified output stream.
     * The output stream is not closed by this method and should be managed by the caller.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 30);
     * JsonSerConfig config = new JsonSerConfig();
     *
     * try (OutputStream os = new FileOutputStream("user.json")) {
     *     parser.serialize(user, config, os);
     *     // Stream now contains the JSON representation
     * }
     * }</pre>
     *
     * @param obj the object to serialize; may be {@code null} (writes empty string to stream)
     * @param config the serialization configuration to use; may be {@code null} to use default configuration
     * @param output the output stream to write the JSON to; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws ParsingException if the object type is not supported for serialization
     * @throws UncheckedIOException if writing or flushing JSON to {@code output}, or reading a resource-backed value during
     *         serialization, fails
     */
    @Override
    public void serialize(final Object obj, final JsonSerConfig config, final OutputStream output)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(output, cs.output);

        final JsonSerConfig configToUse = check(config);

        if (obj == null) {
            try {
                IOUtil.write(Strings.EMPTY, output, true);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }

            return;
        }

        final Class<?> cls = obj.getClass();
        final Type<Object> type = Type.of(cls);

        if (isWrittenAsRawText(type)) {
            try {
                IOUtil.write(Strings.nullToEmpty(type.stringOf(obj)), output, true);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }

            return;
        }

        final BufferedJsonWriter bw = Objectory.createBufferedJsonWriter(output);
        final BufferedJsonWriter prevWriter = ACTIVE_WRITER.get();
        final IdentityHashSet<Object> prevSerializedObjects = ACTIVE_SERIALIZED_OBJECTS.get();
        final IdentityHashSet<Object> serializedObjects = !configToUse.isCircularReferenceSupported() ? null : new IdentityHashSet<>();
        ACTIVE_WRITER.set(bw);
        if (serializedObjects != null) {
            ACTIVE_SERIALIZED_OBJECTS.set(serializedObjects);
        } else if (prevSerializedObjects != null) {
            ACTIVE_SERIALIZED_OBJECTS.remove();
        }

        Throwable primaryFailure = null;

        try {
            write(obj, configToUse, serializedObjects, type, bw, true);
        } catch (final IOException e) {
            final UncheckedIOException unchecked = new UncheckedIOException(e);
            primaryFailure = unchecked;
            throw unchecked;
        } catch (final Throwable t) {
            primaryFailure = t;
            throw t;
        } finally {
            if (prevWriter == null) {
                ACTIVE_WRITER.remove();
            } else {
                ACTIVE_WRITER.set(prevWriter);
            }
            if (serializedObjects != null || prevSerializedObjects != null) {
                if (prevSerializedObjects == null) {
                    ACTIVE_SERIALIZED_OBJECTS.remove();
                } else {
                    ACTIVE_SERIALIZED_OBJECTS.set(prevSerializedObjects);
                }
            }
            try {
                // Keep Objectory.recycle(bw) in finally: moving it out of finally leaks the pooled writer/buffers
                // on failure without preventing partial output (large payloads already flush once the buffer fills).
                // Its flush must not mask the primary failure (as in the XML parsers' serialize(..., OutputStream)).
                Objectory.recycle(bw);
            } catch (final Throwable recycleFailure) {
                if (primaryFailure != null) {
                    if (recycleFailure != primaryFailure) {
                        primaryFailure.addSuppressed(recycleFailure);
                    }
                } else {
                    throw recycleFailure;
                }
            }
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation serializes the object to JSON and writes it to the specified writer.
     * The writer is not closed by this method and should be managed by the caller.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 30);
     * JsonSerConfig config = new JsonSerConfig()
     *     .setPrettyFormat(true);
     *
     * try (Writer writer = new FileWriter("user.json")) {
     *     parser.serialize(user, config, writer);
     *     // Writer now contains the JSON representation
     * }
     * }</pre>
     *
     * @param obj the object to serialize; may be {@code null} (writes empty string to writer)
     * @param config the serialization configuration to use; may be {@code null} to use default configuration
     * @param output the writer to write the JSON to; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws ParsingException if the object type is not supported for serialization
     * @throws UncheckedIOException if writing or flushing JSON to {@code output}, or reading a resource-backed value during
     *         serialization, fails
     */
    @Override
    public void serialize(final Object obj, final JsonSerConfig config, final Writer output)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(output, cs.output);

        final JsonSerConfig configToUse = check(config);

        if (obj == null) {
            try {
                IOUtil.write(Strings.EMPTY, output, true);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }

            return;
        }

        final Class<?> cls = obj.getClass();
        final Type<Object> type = Type.of(cls);

        if (isWrittenAsRawText(type)) {
            try {
                IOUtil.write(Strings.nullToEmpty(type.stringOf(obj)), output, true);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }

            return;
        }

        final boolean isBufferedWriter = output instanceof BufferedJsonWriter;
        final BufferedJsonWriter bw = isBufferedWriter ? (BufferedJsonWriter) output : Objectory.createBufferedJsonWriter(output);
        final BufferedJsonWriter prevWriter = ACTIVE_WRITER.get();
        final boolean isNestedIntoActiveWriter = isBufferedWriter && output == prevWriter;
        final IdentityHashSet<Object> prevSerializedObjects = ACTIVE_SERIALIZED_OBJECTS.get();
        final IdentityHashSet<Object> serializedObjects = !configToUse.isCircularReferenceSupported() ? null
                : (isNestedIntoActiveWriter && prevSerializedObjects != null ? prevSerializedObjects : new IdentityHashSet<>());
        final boolean updateSerializedObjects = !isNestedIntoActiveWriter ? (serializedObjects != null || prevSerializedObjects != null)
                : (serializedObjects != null && serializedObjects != prevSerializedObjects);
        if (!isNestedIntoActiveWriter) {
            ACTIVE_WRITER.set(bw);
        }
        if (updateSerializedObjects) {
            if (serializedObjects != null) {
                ACTIVE_SERIALIZED_OBJECTS.set(serializedObjects);
            } else {
                ACTIVE_SERIALIZED_OBJECTS.remove();
            }
        }

        Throwable primaryFailure = null;

        try {
            if (isNestedIntoActiveWriter) {
                write(obj, configToUse, false, null, serializedObjects, bw);
            } else {
                write(obj, configToUse, serializedObjects, type, bw, true);
            }
        } catch (final IOException e) {
            final UncheckedIOException unchecked = new UncheckedIOException(e);
            primaryFailure = unchecked;
            throw unchecked;
        } catch (final Throwable t) {
            primaryFailure = t;
            throw t;
        } finally {
            if (!isNestedIntoActiveWriter) {
                if (prevWriter == null) {
                    ACTIVE_WRITER.remove();
                } else {
                    ACTIVE_WRITER.set(prevWriter);
                }
            }
            if (updateSerializedObjects) {
                if (prevSerializedObjects == null) {
                    ACTIVE_SERIALIZED_OBJECTS.remove();
                } else {
                    ACTIVE_SERIALIZED_OBJECTS.set(prevSerializedObjects);
                }
            }
            if (!isBufferedWriter) {
                try {
                    // Keep Objectory.recycle(bw) in finally: moving it out of finally leaks the pooled writer/buffers
                    // on failure without preventing partial output (large payloads already flush once the buffer fills).
                    // Its flush must not mask the primary failure (as in the XML parsers' serialize(..., Writer)).
                    Objectory.recycle(bw);
                } catch (final Throwable recycleFailure) {
                    if (primaryFailure != null) {
                        if (recycleFailure != primaryFailure) {
                            primaryFailure.addSuppressed(recycleFailure);
                        }
                    } else {
                        throw recycleFailure;
                    }
                }
            }
        }
    }

    /**
     * Writes an object to JSON, dispatching to the appropriate type-specific writer based on the
     * object's serialization type (bean, map, array, collection, map entity, entity id, dataset, or sheet).
     *
     * @param obj the object to write (must not be {@code null})
     * @param config the serialization configuration
     * @param isFirstCall whether this is the top-level (root) write call
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of objects on the current path for circular reference detection, or {@code null}
     * @param bw the buffered JSON writer
     * @throws ParsingException if the object type (or that of a nested value) is not supported and the configuration requires failing on it,
     *         if the object or a nested value is a bean without serializable properties while {@code failOnEmptyBean} is enabled, or if
     *         structured values are nested more than {@link #MAX_SERIALIZATION_DEPTH} levels deep on the current thread (the signature of a
     *         cyclic object graph when circular-reference support is disabled)
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    @SuppressWarnings("rawtypes")
    protected void write(final Object obj, final JsonSerConfig config, final boolean isFirstCall, final String indentation,
            final IdentityHashSet<Object> serializedObjects, final BufferedJsonWriter bw) throws ParsingException, IOException {
        final Type<Object> type = Type.of(obj.getClass());

        if (serializedObjects != null && hasCircularReference(obj, type, serializedObjects, config)) {
            // Write a null placeholder: the caller has already emitted the name/comma for this
            // value position, so returning silently would produce malformed JSON ("name": }).
            bw.write(NULL_CHAR_ARRAY);

            return;
        }

        final SerializationType serializationType = type.serializationType();

        // Bounded-depth guard for structured values (same shape as NESTING_DEPTH on the deserialization
        // side): with circularReferenceSupported=false no identity set is allocated (measured at 4-19%
        // throughput), so a cyclic graph used to unwind in StackOverflowError instead of the documented
        // ParsingException. Per-thread rather than a threaded parameter so the protected write*
        // signatures stay untouched and so that a nested top-level serialize() (e.g. BeanType.stringOf
        // from a typed collection property) is counted on the same path instead of restarting at 0.
        // Scalars (SERIALIZABLE) never recurse from here, so they are not counted.
        final int[] depth = serializationType == SerializationType.SERIALIZABLE ? null : SERIALIZATION_DEPTH.get();

        if (depth != null && ++depth[0] > MAX_SERIALIZATION_DEPTH) {
            // Undo this level's increment: the finally block below is not reached from here, while the
            // outer levels unwind through theirs and restore the counter to zero at the root.
            depth[0]--;
            if (serializedObjects != null) {
                serializedObjects.remove(obj);
            }

            throw new ParsingException(
                    "Serialization nesting depth exceeded " + MAX_SERIALIZATION_DEPTH + " while writing " + ClassUtil.getClassName(obj.getClass())
                            + (config != null && config.isCircularReferenceSupported() ? " (exceeds maximum supported nesting depth)"
                                    : ": the object graph is probably circular (self reference). "
                                            + "Enable JsonSerConfig.setCircularReferenceSupported(true) to write repeated objects as null"));
        }

        try {
            switch (serializationType) {
                case SERIALIZABLE:
                    type.serializeTo(bw, obj, config);

                    break;

                case ENTITY:
                    writeBean(obj, config, isFirstCall, indentation, serializedObjects, type, bw);

                    break;

                case MAP:
                    writeMap((Map<?, ?>) obj, config, isFirstCall, indentation, serializedObjects, type, bw);

                    break;

                case ARRAY:
                    writeArray(obj, config, isFirstCall, indentation, serializedObjects, type, bw);

                    break;

                case COLLECTION:
                    writeCollection((Collection<?>) obj, config, isFirstCall, indentation, serializedObjects, type, bw);

                    break;

                case MAP_ENTITY:
                    writeMapEntity((MapEntity) obj, config, isFirstCall, indentation, serializedObjects, type, bw);

                    break;

                case ENTITY_ID:
                    writeEntityId((EntityId) obj, config, isFirstCall, indentation, serializedObjects, type, bw);

                    break;

                case DATASET:
                    writeDataset((Dataset) obj, config, isFirstCall, indentation, serializedObjects, type, bw);

                    break;

                case SHEET:
                    writeSheet((Sheet) obj, config, isFirstCall, indentation, serializedObjects, type, bw);

                    break;

                default:
                    if (config == null || config.isFailOnEmptyBean()) {
                        throw new ParsingException("Unsupported class: " + ClassUtil.getCanonicalClassName(type.javaType())
                                + ". Only Array/List/Map and Bean class with getter/setter methods are supported");
                    } else {
                        bw.write("{}");
                    }
            }
        } finally {
            // Reuse the zeroed primitive counter; it retains no serialized objects or configuration.
            if (depth != null) {
                --depth[0];
            }

            // Path-based cycle detection: remove this object so it's no longer "in progress"
            // once we finish writing it. Without this, two distinct branches of the bean graph
            // that share the same object (a DAG, not a cycle) would be misidentified as cyclic
            // and trigger a false ParsingException.
            if (serializedObjects != null) {
                serializedObjects.remove(obj);
            }
        }
    }

    /**
     * Maximum number of structured values (beans, maps, collections, arrays, {@code MapEntity}, ...) that may be
     * nested on one serialization path. The bound is a cycle heuristic for the default
     * {@code circularReferenceSupported=false} mode, which tracks no object identities: a graph deeper than
     * this is rejected with a {@link ParsingException} instead of unwinding in {@link StackOverflowError}.
     * It is enforced in both modes, so a legitimately deeper acyclic graph is rejected as well.
     *
     * <p>The bound limits recursive stack use. Deserialization has a separate 256-step budget whose
     * accounting differs: ordinary Map/List roots are not counted and typed wrappers can consume extra
     * steps. Neither bound guarantees sufficient native stack when the caller has little stack remaining.</p>
     */
    static final int MAX_SERIALIZATION_DEPTH = 256;

    /** Per-thread serialization nesting depth counter (used as a single-element mutable int). */
    private static final ThreadLocal<int[]> SERIALIZATION_DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    /** Per-thread active object-identity set so nested serializeTo/serialize calls share circular-reference tracking. */
    private static final ThreadLocal<IdentityHashSet<Object>> ACTIVE_SERIALIZED_OBJECTS = new ThreadLocal<>();

    private static final ThreadLocal<BufferedJsonWriter> ACTIVE_WRITER = new ThreadLocal<>();

    // Propagates JsonDeserConfig across subclass overrides of protected readValue(...) without changing its signature
    // or adding overhead to the standard JsonParserImpl path.
    private static final ThreadLocal<JsonDeserConfig> SUBCLASS_READ_VALUE_CONFIG = new ThreadLocal<>();

    /**
     * Writes a root-level object to JSON, optionally omitting the enclosing brackets for serializable
     * array/collection/primitive-list root values when {@code config.isBracketRootValue()} is {@code false}.
     *
     * @param obj the object to write
     * @param config the serialization configuration
     * @param serializedObjects set of objects on the current path for circular reference detection, or {@code null}
     * @param type the type information for the object
     * @param bw the buffered JSON writer
     * @param flush whether to flush the writer after writing
     * @throws ParsingException if a value written by this call, or nested within it, has an unsupported type or is a bean without serializable
     *         properties while {@code failOnEmptyBean} is enabled, or if structured values are nested more than
     *         {@link #MAX_SERIALIZATION_DEPTH} levels deep
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    protected void write(final Object obj, final JsonSerConfig config, final IdentityHashSet<Object> serializedObjects, final Type<Object> type,
            final BufferedJsonWriter bw, final boolean flush) throws ParsingException, IOException {
        if (config.isBracketRootValue() || !type.isSerializable()) {
            write(obj, config, true, null, serializedObjects, type, bw, flush);
        } else {
            if (type.isObjectArray() || type.isCollection()) {
                if (serializedObjects != null && hasCircularReference(obj, type, serializedObjects, config)) {
                    bw.write(NULL_CHAR_ARRAY);
                    if (flush) {
                        bw.flush();
                    }
                    return;
                }
                final int[] depth = SERIALIZATION_DEPTH.get();
                if (++depth[0] > MAX_SERIALIZATION_DEPTH) {
                    depth[0]--;
                    if (serializedObjects != null) {
                        serializedObjects.remove(obj);
                    }
                    throw new ParsingException(
                            "Serialization nesting depth exceeded " + MAX_SERIALIZATION_DEPTH + " while writing " + ClassUtil.getClassName(obj.getClass()));
                }
                try {
                    if (type.isObjectArray()) {
                        writeArray(obj, config, true, null, serializedObjects, type, bw);
                    } else {
                        writeCollection((Collection<?>) obj, config, true, null, serializedObjects, type, bw);
                    }
                } finally {
                    --depth[0];
                    if (serializedObjects != null) {
                        serializedObjects.remove(obj);
                    }
                }
            } else if (type.isPrimitiveArray()) {
                writeArray(obj, config, true, null, serializedObjects, type, bw);
            } else if (type.isPrimitiveList()) {
                // Written like the matching primitive array (as with brackets), so the brackets are omitted for it too.
                final PrimitiveList<?, ?, ?> list = (PrimitiveList<?, ?, ?>) obj;

                // A destination callback can mutate the list during a buffer flush. Keep the snapshot
                // used by primitive-list type handlers whenever writing can invoke application code.
                if (bw.isWriteCallbackFree() && canWritePrimitiveDirectly(config) && isBuiltinPrimitiveList(list)) {
                    writePrimitiveArrayElements(list.internalArray(), list.size(), config, config.isPrettyFormat(), config.getIndentation(), bw);
                } else {
                    final Object array = list.toArray();
                    writeArray(array, config, true, null, serializedObjects, Type.of(array.getClass()), bw);
                }
            } else {
                write(obj, config, true, null, serializedObjects, type, bw, flush);

                return;
            }

            // The writeArray/writeCollection overloads above don't flush; flush here so output reaches
            // the underlying stream/writer (matching the flushing path taken when bracketRootValue=true).
            if (flush) {
                bw.flush();
            }
        }
    }

    /**
     * Writes an object to JSON, returning immediately when {@code obj} is {@code null}, and
     * optionally flushing the writer afterwards.
     *
     * @param obj the object to write; if {@code null} nothing is written
     * @param config the serialization configuration
     * @param isFirstCall whether this is the top-level (root) write call
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of objects on the current path for circular reference detection, or {@code null}
     * @param type the type information for the object (unused; retained for signature consistency)
     * @param bw the buffered JSON writer
     * @param flush whether to flush the writer after writing
     * @throws ParsingException if a value written by this call, or nested within it, has an unsupported type or is a bean without serializable
     *         properties while {@code failOnEmptyBean} is enabled, or if structured values are nested more than
     *         {@link #MAX_SERIALIZATION_DEPTH} levels deep
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    @SuppressWarnings("unused")
    protected void write(final Object obj, final JsonSerConfig config, final boolean isFirstCall, final String indentation,
            final IdentityHashSet<Object> serializedObjects, final Type<Object> type, final BufferedJsonWriter bw, final boolean flush)
            throws ParsingException, IOException {
        if (obj == null) {
            return;
        }

        write(obj, config, isFirstCall, indentation, serializedObjects, bw);

        if (flush) {
            bw.flush();
        }
    }

    /**
     * Writes a bean object to JSON as an object with one entry per serializable property.
     *
     * @param obj the bean to write
     * @param config the serialization configuration
     * @param isFirstCall whether this is the top-level (root) write call
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of objects on the current path for circular reference detection, or {@code null}
     * @param type the type information for the bean
     * @param bw the buffered JSON writer
     * @throws ParsingException if the bean class exposes no serializable property (no getter, or every property excluded by {@code @JsonXmlField(ignore = true)}
     *         / {@code @Transient}) and {@code config.isFailOnEmptyBean()} is {@code true}; with the flag off such a bean is written as {@code {}};
     *         also if a property value cannot be written (see
     *         {@link #write(Object, JsonSerConfig, boolean, String, IdentityHashSet, BufferedJsonWriter)})
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    protected void writeBean(final Object obj, final JsonSerConfig config, final boolean isFirstCall, final String indentation,
            final IdentityHashSet<Object> serializedObjects, final Type<Object> type, final BufferedJsonWriter bw) throws ParsingException, IOException {
        //    if (hasCircularReference(obj, serializedObjects, config, bw)) {
        //        return;
        //    }

        final Class<?> cls = type.javaType();
        final BeanInfo beanInfo = ParserUtil.getBeanInfo(type.reflectType());

        // Gate on the flag only; the loop below already emits the correct "{}" (with wrapRootValue /
        // pretty-format / root-bracket handling) when there is nothing to write, exactly as it does today
        // for an all-transient or all-DESERIALIZE_ONLY bean.
        if (N.isEmpty(beanInfo.jsonXmlSerializablePropInfos) && config.isFailOnEmptyBean()) {
            throw new ParsingException("No serializable property is found in class: " + ClassUtil.getCanonicalClassName(cls));
        }

        final Exclusion exclusion = getExclusion(config, beanInfo);

        final boolean ignoreNullProperty = (exclusion == Exclusion.NULL) || (exclusion == Exclusion.DEFAULT);
        final boolean ignoreDefaultProperty = (exclusion == Exclusion.DEFAULT);

        final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(cls);
        final boolean writeNullToEmpty = config.isWriteNullToEmpty();
        // The three "write null X as ..." flags are consumed inside Type.serializeTo(writer, null, config);
        // types that do not know them write "null" there, so no per-type allow-list is needed.
        final boolean hasNullFlag = config.isWriteNullStringAsEmpty() || config.isWriteNullNumberAsZero() || config.isWriteNullBooleanAsFalse();
        final boolean quotePropName = config.isQuotePropName();
        final boolean isPrettyFormat = config.isPrettyFormat();
        final NamingPolicy jsonXmlNamingPolicy = config.getPropNamingPolicy() == null ? beanInfo.jsonXmlNamingPolicy : config.getPropNamingPolicy();
        final int nameTagIdx = jsonXmlNamingPolicy.ordinal();

        final PropInfo[] propInfoList = config.isSkipTransientField() ? beanInfo.nonTransientSeriPropInfos : beanInfo.jsonXmlSerializablePropInfos;
        PropInfo propInfo = null;
        String propName = null;
        Object propValue = null;

        if (config.isBracketRootValue() || !isFirstCall) {
            bw.write(_BRACE_L);
        }

        String nextIndentation = isPrettyFormat ? ((indentation == null ? Strings.EMPTY : indentation) + config.getIndentation()) : null;

        if (config.isWrapRootValue()) {
            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }

                bw.write(config.getIndentation());
            }

            if (config.isQuotePropName()) {
                bw.write(_DOUBLE_QUOTE);
                bw.write(ClassUtil.getSimpleClassName(cls));
                bw.write(_DOUBLE_QUOTE);
            } else {
                bw.write(ClassUtil.getSimpleClassName(cls));
            }

            bw.write(COLON_SPACE_CHAR_ARRAY);
            bw.write(_BRACE_L);

            if (isPrettyFormat) {
                nextIndentation += config.getIndentation();
            }
        }

        int cnt = 0;

        for (final PropInfo element : propInfoList) {
            propInfo = element;
            propName = propInfo.name;

            if (propInfo.jsonXmlExpose == JsonXmlField.Direction.DESERIALIZE_ONLY
                    || ((ignoredClassPropNames != null) && ignoredClassPropNames.contains(propName))) {
                continue;
            }

            propValue = propInfo.getPropValue(obj);

            if ((ignoreNullProperty && propValue == null) || (ignoreDefaultProperty && propValue != null && (propInfo.jsonXmlType != null)
                    && propInfo.jsonXmlType.isPrimitive() && propValue.equals(propInfo.jsonXmlType.defaultValue()))) {
                continue;
            }

            if (cnt++ > 0) {
                if (isPrettyFormat) {
                    bw.write(_COMMA);
                } else {
                    bw.write(COMMA_SPACE_CHAR_ARRAY);
                }
            }

            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write(nextIndentation);
            }

            if (propValue == null) {
                // writeNullToEmpty wins for the types that have an empty form ("" / [] / {}); a null
                // number/boolean has none, so it falls through to the flag branch (0 / false) below.
                if (writeNullToEmpty && (propInfo.jsonXmlType.isCharSequence() || propInfo.jsonXmlType.isCollection() || propInfo.jsonXmlType.isArray()
                        || propInfo.jsonXmlType.isMap())) {
                    if (quotePropName) {
                        bw.write(propInfo.jsonNameTags[nameTagIdx].quotedNameWithColon);
                    } else {
                        bw.write(propInfo.jsonNameTags[nameTagIdx].nameWithColon);
                    }

                    writeNullToEmpty(bw, propInfo.jsonXmlType);

                } else if (hasNullFlag) {
                    // writeNullStringAsEmpty / writeNullNumberAsZero / writeNullBooleanAsFalse: let the
                    // property type render the null ("" / 0 / false, or "null" when the flag does not apply).
                    // jsonXmlType, not writePropValue: the latter short-circuits a @JsonXmlField(numberFormat /
                    // dateFormat) property to "null", so such a property prints the plain 0/""/false instead.
                    if (quotePropName) {
                        bw.write(propInfo.jsonNameTags[nameTagIdx].quotedNameWithColon);
                    } else {
                        bw.write(propInfo.jsonNameTags[nameTagIdx].nameWithColon);
                    }

                    propInfo.jsonXmlType.serializeTo(bw, null, config);
                } else {
                    if (quotePropName) {
                        bw.write(propInfo.jsonNameTags[nameTagIdx].quotedNameNull);
                    } else {
                        bw.write(propInfo.jsonNameTags[nameTagIdx].nameNull);
                    }
                }
            } else {
                if (quotePropName) {
                    bw.write(propInfo.jsonNameTags[nameTagIdx].quotedNameWithColon);
                } else {
                    bw.write(propInfo.jsonNameTags[nameTagIdx].nameWithColon);
                }

                if (propInfo.isJsonRawValue) {
                    // Raw JSON: write the serialized payload verbatim. Routing through
                    // strType.serializeTo() would quote and JSON-escape the result, producing
                    // {"metadata":"{\"k\":\"v\"}"} instead of the documented {"metadata":{"k":"v"}}.
                    writeRawValue(propValue, config, nextIndentation, serializedObjects, bw);
                } else if (propInfo.jsonXmlType.isSerializable()) {
                    propInfo.writePropValue(bw, propValue, config);
                } else {
                    write(propValue, config, false, nextIndentation, serializedObjects, bw);
                }
            }
        }

        if (config.isWrapRootValue()) {
            if (isPrettyFormat && cnt > 0) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }

                bw.write(config.getIndentation());
            }

            bw.write(_BRACE_R);
        }

        if (config.isBracketRootValue() || !isFirstCall) {
            if (isPrettyFormat && (config.isWrapRootValue() || cnt > 0)) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }
            }

            bw.write(_BRACE_R);
        }
    }

    /**
     * Writes the value of a {@code @JsonXmlField(isJsonRawValue = true)} property without quoting or escaping it.
     *
     * <p>A value whose runtime type is a root scalar for {@link #serialize(Object, JsonSerConfig)} (a
     * {@code String} holding pre-serialized JSON, a number, a date, ...) is written as its
     * {@link Type#stringOf(Object) stringOf} text, exactly as the public {@code serialize} would render it at
     * the root. Any structured value (map, bean, collection, array, primitive list) is written through the shared
     * {@link #write(Object, JsonSerConfig, boolean, String, IdentityHashSet, BufferedJsonWriter)} path so that
     * it inherits the current circular-reference set, the current pretty-print indentation and the enclosing
     * brackets, instead of restarting a fresh top-level serialization (which ignored all three).</p>
     *
     * @param propValue the non-null raw property value
     * @param config the serialization configuration
     * @param indentation the indentation of the property, or {@code null} when not pretty printing
     * @param serializedObjects set of objects on the current path for circular reference detection, or {@code null}
     * @param bw the buffered JSON writer
     * @throws ParsingException if a value written by this call, or nested within it, has an unsupported type or is a bean without serializable
     *         properties while {@code failOnEmptyBean} is enabled, or if structured values are nested more than
     *         {@link #MAX_SERIALIZATION_DEPTH} levels deep
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    private void writeRawValue(final Object propValue, final JsonSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final BufferedJsonWriter bw) throws ParsingException, IOException {
        final Type<Object> rawType = Type.of(propValue.getClass());

        // Same root-scalar predicate as serialize(Object, JsonSerConfig): keeps raw String/Date/Integer
        // properties byte-identical (unquoted stringOf text).
        if (isWrittenAsRawText(rawType)) {
            bw.write(rawType.stringOf(propValue));
        } else {
            write(propValue, config, false, indentation, serializedObjects, bw);
        }
    }

    /**
     * Writes a map to JSON as an object with one entry per map entry.
     *
     * @param m the map to write
     * @param config the serialization configuration
     * @param isFirstCall whether this is the top-level (root) write call
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of objects on the current path for circular reference detection, or {@code null}
     * @param type the type information for the map
     * @param bw the buffered JSON writer
     * @throws ParsingException if a value written by this call, or nested within it, has an unsupported type or is a bean without serializable
     *         properties while {@code failOnEmptyBean} is enabled, or if structured values are nested more than
     *         {@link #MAX_SERIALIZATION_DEPTH} levels deep
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    @SuppressWarnings("unused")
    protected void writeMap(final Map<?, ?> m, final JsonSerConfig config, final boolean isFirstCall, final String indentation,
            final IdentityHashSet<Object> serializedObjects, final Type<Object> type, final BufferedJsonWriter bw) throws ParsingException, IOException {
        //    if (hasCircularReference(m, serializedObjects, config, bw)) {
        //        return;
        //    }

        final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(Map.class);
        // final boolean ignoreNullProperty = (config.getExclusion() == Exclusion.NULL) || (config.getExclusion() == Exclusion.DEFAULT);
        final boolean isQuoteMapKey = config.isQuoteMapKey();
        final boolean isPrettyFormat = config.isPrettyFormat();

        Type<Object> keyType = null;
        int i = 0;

        if (config.isBracketRootValue() || !isFirstCall) {
            bw.write(_BRACE_L);
        }

        final String nextIndentation = isPrettyFormat ? ((indentation == null ? Strings.EMPTY : indentation) + config.getIndentation()) : null;

        Object key = null;
        Object value = null;

        for (final Map.Entry<Object, Object> entry : ((Map<Object, Object>) m).entrySet()) {
            key = entry.getKey();

            if (key != null && (ignoredClassPropNames != null) && ignoredClassPropNames.contains(key.toString())) {
                continue;
            }

            value = entry.getValue();

            // ignoreNullProperty only for
            //    if (ignoreNullProperty && value == null) {
            //        continue;
            //    }

            if (i++ > 0) {
                if (isPrettyFormat) {
                    bw.write(_COMMA);
                } else {
                    bw.write(COMMA_SPACE_CHAR_ARRAY);
                }
            }

            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write(nextIndentation);
            }

            if (key == null) {
                if (isQuoteMapKey) {
                    bw.write(_DOUBLE_QUOTE);
                    bw.write(NULL_CHAR_ARRAY);
                    bw.write(_DOUBLE_QUOTE);
                } else {
                    bw.write(NULL_CHAR_ARRAY);
                }
            } else {
                keyType = Type.of(key.getClass());

                if (keyType.isSerializable() && !(keyType.isArray() || keyType.isCollection() || keyType.javaType().isEnum())) {
                    if (isConfigSensitiveKeyType(keyType, config)) {
                        writeMapKeyWithConfig(key, keyType, config, isQuoteMapKey, bw);
                    } else if (isQuoteMapKey || !(keyType.isNumber() || keyType.isBoolean())) {
                        bw.write(_DOUBLE_QUOTE);
                        bw.writeCharacter(keyType.stringOf(key));
                        bw.write(_DOUBLE_QUOTE);
                    } else {
                        bw.writeCharacter(keyType.stringOf(key));
                    }
                } else {
                    write(key, config, false, nextIndentation, serializedObjects, bw);
                }
            }

            bw.write(COLON_SPACE_CHAR_ARRAY);

            if (value == null) {
                bw.write(NULL_CHAR_ARRAY);
            } else {
                write(value, config, false, nextIndentation, serializedObjects, bw);
            }
        }

        if (config.isBracketRootValue() || !isFirstCall) {
            // i counts the entries actually written (ignoredPropNames may have skipped all of them).
            if (isPrettyFormat && i > 0) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }
            }

            bw.write(_BRACE_R);
        }
    }

    /**
     * Tells whether a scalar map key of the given type must be rendered through
     * {@code Type.serializeTo(writer, key, config)} rather than {@link Type#stringOf(Object)}
     * because one of the serialization options changes its text: {@code writeLongAsString} for the
     * long-carrying key types, {@code writeBigDecimalAsPlain} for {@code BigDecimal} keys and an explicit
     * textual {@code dateTimeFormat} for date/time keys.
     *
     * <p>The default {@link DateTimeFormat#LONG} is deliberately excluded: it renders a temporal as bare
     * epoch millis, which can lose sub-millisecond precision and offset/zone information, making distinct
     * temporal keys collide into one duplicate JSON name. Some temporal parsers also reject short numeric
     * strings as ambiguous. Date/time keys therefore keep the type's own text unless the caller changed
     * {@code dateTimeFormat} away from {@link DateTimeFormat#LONG} (including to {@code null}, which asks each
     * temporal type for its own default text).</p>
     *
     * @param keyType the runtime type of the key
     * @param config the serialization configuration
     * @return {@code true} if the key text depends on the configuration
     */
    private static boolean isConfigSensitiveKeyType(final Type<?> keyType, final JsonSerConfig config) {
        return (config.isWriteLongAsString() && isWriteLongAsStringKeyType(keyType)) //
                || (config.isWriteBigDecimalAsPlain() && BigDecimal.class.equals(keyType.javaType())) //
                || (config.getDateTimeFormat() != DateTimeFormat.LONG && isDateTimeKeyType(keyType));
    }

    private static boolean isDateTimeKeyType(final Type<?> keyType) {
        return keyType.isDate() || keyType.isCalendar() || keyType.isTemporal() || keyType.isJodaDateTime()
                || javax.xml.datatype.XMLGregorianCalendar.class.isAssignableFrom(keyType.javaType());
    }

    private static boolean isShortSignedDecimalInteger(final String str) {
        if (Strings.isEmpty(str) || str.length() > 4) {
            return false;
        }

        final int len = str.length();
        final char first = str.charAt(0);
        final int start = (first == '+' || first == '-') ? 1 : 0;

        if (start == len) {
            return false;
        }

        for (int i = start; i < len; i++) {
            final char ch = str.charAt(i);
            if (ch < '0' || ch > '9') {
                return false;
            }
        }

        return true;
    }

    /**
     * Tells whether the type's own writer honours {@code writeLongAsString}. {@link Type#isLong()} is reported
     * only by the {@code long}/{@code Long} handlers, but {@code AtomicLong} and {@code MutableLong} consult the
     * flag too, so a key of either type must be rendered the same way its value-position twin is.
     *
     * @param keyType the runtime type of the key
     * @return {@code true} if the type writes its long payload as a quoted string under {@code writeLongAsString}
     */
    private static boolean isWriteLongAsStringKeyType(final Type<?> keyType) {
        return keyType.isLong() || AtomicLong.class.equals(keyType.javaType()) || MutableLong.class.equals(keyType.javaType());
    }

    /**
     * Writes a scalar map key with the same text the value side would produce for the same object under
     * the same configuration ({@code writeLongAsString}, {@code writeBigDecimalAsPlain}, {@code dateTimeFormat}),
     * then applies the map-key quoting rule: a key the type itself quoted (a string-typed rendering such as an
     * ISO date or a long written as string) stays quoted, otherwise it is quoted unless {@code quoteMapKey} is
     * off and the key is a number or boolean.
     *
     * @param key the non-null key
     * @param keyType the runtime type of the key
     * @param config the serialization configuration
     * @param isQuoteMapKey the {@code quoteMapKey} setting
     * @param bw the buffered JSON writer
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    private static void writeMapKeyWithConfig(final Object key, final Type<Object> keyType, final JsonSerConfig config, final boolean isQuoteMapKey,
            final BufferedJsonWriter bw) throws IOException {
        final BufferedJsonWriter keyWriter = Objectory.createBufferedJsonWriter();
        String keyText = null;

        try {
            keyType.serializeTo(keyWriter, key, config);
            keyText = keyWriter.toString();
        } finally {
            Objectory.recycle(keyWriter);
        }

        final boolean quotedByType = ParserUtil.isQuoted(keyText, config);

        if (quotedByType) {
            // Already quoted and escaped by the type handler.
            bw.write(keyText);
        } else if (isQuoteMapKey || !(keyType.isNumber() || keyType.isBoolean())) {
            bw.write(_DOUBLE_QUOTE);
            bw.writeCharacter(keyText);
            bw.write(_DOUBLE_QUOTE);
        } else {
            bw.writeCharacter(keyText);
        }
    }

    /**
     * Writes an array (object or primitive) to JSON as a JSON array.
     *
     * @param obj the array to write
     * @param config the serialization configuration
     * @param isFirstCall whether this is the top-level (root) write call
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of objects on the current path for circular reference detection, or {@code null}
     * @param type the type information for the array
     * @param bw the buffered JSON writer
     * @throws ParsingException if a value written by this call, or nested within it, has an unsupported type or is a bean without serializable
     *         properties while {@code failOnEmptyBean} is enabled, or if structured values are nested more than
     *         {@link #MAX_SERIALIZATION_DEPTH} levels deep
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    protected void writeArray(final Object obj, final JsonSerConfig config, final boolean isFirstCall, final String indentation,
            final IdentityHashSet<Object> serializedObjects, final Type<Object> type, final BufferedJsonWriter bw) throws ParsingException, IOException {
        //    if (hasCircularReference(obj, serializedObjects, config, bw)) {
        //        return;
        //    }

        final boolean isPrimitiveArray = type.isPrimitiveArray();
        final boolean isPrettyFormat = config.isPrettyFormat();

        if (config.isBracketRootValue() || !isFirstCall) {
            bw.write(_BRACKET_L);
        }

        final String nextIndentation = isPrettyFormat ? ((indentation == null ? Strings.EMPTY : indentation) + config.getIndentation()) : null;

        final Object[] a = isPrimitiveArray ? null : (Object[]) obj;
        final int len = isPrimitiveArray ? Array.getLength(obj) : a.length;
        if (isPrimitiveArray && canWritePrimitiveDirectly(config)) {
            writePrimitiveArrayElements(obj, len, config, isPrettyFormat, nextIndentation, bw);
        } else {
            for (int i = 0; i < len; i++) {
                final Object element = isPrimitiveArray ? Array.get(obj, i) : a[i];

                if (i > 0) {
                    if (isPrettyFormat) {
                        bw.write(_COMMA);
                    } else {
                        bw.write(COMMA_SPACE_CHAR_ARRAY);
                    }
                }

                if (isPrettyFormat) {
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                    bw.write(nextIndentation);
                }

                if (element == null) {
                    bw.write(NULL_CHAR_ARRAY);
                } else {
                    write(element, config, false, nextIndentation, serializedObjects, bw);
                }
            }
        }

        if (config.isBracketRootValue() || !isFirstCall) {
            if (isPrettyFormat && len > 0) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }
            }

            bw.write(_BRACKET_R);
        }
    }

    private boolean canWritePrimitiveDirectly(final JsonSerConfig config) {
        // Preserve overridable element-writing/configuration hooks for subclasses.
        return getClass() == JsonParserImpl.class && config.getClass() == JsonSerConfig.class;
    }

    private static boolean isBuiltinPrimitiveList(final PrimitiveList<?, ?, ?> list) {
        return list instanceof CharList || list instanceof BooleanList || list instanceof ByteList || list instanceof ShortList || list instanceof IntList
                || list instanceof LongList || list instanceof FloatList || list instanceof DoubleList;
    }

    private static void writePrimitiveArrayElements(final Object array, final int length, final JsonSerConfig config, final boolean pretty,
            final String indentation, final BufferedJsonWriter bw) throws IOException {
        // These match the built-in wrapper Type writers used by Array.get(), without allocating wrappers.
        if (array instanceof int[] values) {
            for (int i = 0; i < length; i++) {
                writePrimitiveElementPrefix(i, pretty, indentation, bw);
                bw.writeInt(values[i]);
            }
        } else if (array instanceof long[] values) {
            // Loop-invariant settings are read once per array, not once per element.
            final char quotation = config.isWriteLongAsString() ? config.getStringQuotation() : 0;

            for (int i = 0; i < length; i++) {
                writePrimitiveElementPrefix(i, pretty, indentation, bw);
                if (quotation != 0) {
                    bw.write(quotation);
                    bw.write(values[i]);
                    bw.write(quotation);
                } else {
                    bw.write(values[i]);
                }
            }
        } else if (array instanceof double[] values) {
            for (int i = 0; i < length; i++) {
                writePrimitiveElementPrefix(i, pretty, indentation, bw);
                bw.write(values[i]);
            }
        } else if (array instanceof float[] values) {
            for (int i = 0; i < length; i++) {
                writePrimitiveElementPrefix(i, pretty, indentation, bw);
                IOUtil.write(values[i], bw);
            }
        } else if (array instanceof boolean[] values) {
            for (int i = 0; i < length; i++) {
                writePrimitiveElementPrefix(i, pretty, indentation, bw);
                bw.write(values[i] ? TRUE_CHAR_ARRAY : FALSE_CHAR_ARRAY);
            }
        } else if (array instanceof byte[] values) {
            for (int i = 0; i < length; i++) {
                writePrimitiveElementPrefix(i, pretty, indentation, bw);
                bw.write(values[i]);
            }
        } else if (array instanceof short[] values) {
            for (int i = 0; i < length; i++) {
                writePrimitiveElementPrefix(i, pretty, indentation, bw);
                bw.write(values[i]);
            }
        } else if (array instanceof char[] values) {
            final char quotation = config.getCharQuotation();

            for (int i = 0; i < length; i++) {
                writePrimitiveElementPrefix(i, pretty, indentation, bw);

                if (quotation != 0) {
                    bw.write(quotation);
                    if (values[i] == '\'' && quotation == '\'') {
                        bw.write('\\');
                    }
                }

                bw.writeCharacter(values[i]);

                if (quotation != 0) {
                    bw.write(quotation);
                }
            }
        } else {
            throw new IllegalArgumentException("Not a primitive array: " + array.getClass());
        }
    }

    private static void writePrimitiveElementPrefix(final int index, final boolean pretty, final String indentation, final BufferedJsonWriter bw)
            throws IOException {
        if (index > 0) {
            if (pretty) {
                bw.write(_COMMA);
            } else {
                bw.write(COMMA_SPACE_CHAR_ARRAY);
            }
        }

        if (pretty) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            bw.write(indentation);
        }
    }

    /**
     * Writes a collection to JSON as a JSON array.
     *
     * @param c the collection to write
     * @param config the serialization configuration
     * @param isFirstCall whether this is the top-level (root) write call
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of objects on the current path for circular reference detection, or {@code null}
     * @param type the type information for the collection
     * @param bw the buffered JSON writer
     * @throws ParsingException if a value written by this call, or nested within it, has an unsupported type or is a bean without serializable
     *         properties while {@code failOnEmptyBean} is enabled, or if structured values are nested more than
     *         {@link #MAX_SERIALIZATION_DEPTH} levels deep
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    @SuppressWarnings("unused")
    protected void writeCollection(final Collection<?> c, final JsonSerConfig config, final boolean isFirstCall, final String indentation,
            final IdentityHashSet<Object> serializedObjects, final Type<Object> type, final BufferedJsonWriter bw) throws ParsingException, IOException {
        //    if (hasCircularReference(c, serializedObjects, config, bw)) {
        //        return;
        //    }

        final boolean isPrettyFormat = config.isPrettyFormat();

        if (config.isBracketRootValue() || !isFirstCall) {
            bw.write(_BRACKET_L);
        }

        final String nextIndentation = isPrettyFormat ? ((indentation == null ? Strings.EMPTY : indentation) + config.getIndentation()) : null;
        int i = 0;

        for (final Object element : c) {
            if (i++ > 0) {
                if (isPrettyFormat) {
                    bw.write(_COMMA);
                } else {
                    bw.write(COMMA_SPACE_CHAR_ARRAY);
                }
            }

            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write(nextIndentation);
            }

            if (element == null) {
                bw.write(NULL_CHAR_ARRAY);
            } else {
                write(element, config, false, nextIndentation, serializedObjects, bw);
            }
        }

        if (config.isBracketRootValue() || !isFirstCall) {
            if (isPrettyFormat && N.notEmpty(c)) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }
            }

            bw.write(_BRACKET_R);
        }
    }

    /**
     * Writes a {@link MapEntity} to JSON as an object whose single property is the entity name
     * mapping to the entity's property map.
     *
     * @param mapEntity the map entity to write
     * @param config the serialization configuration
     * @param isFirstCall whether this is the top-level (root) write call
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of objects on the current path for circular reference detection, or {@code null}
     * @param type the type information for the map entity
     * @param bw the buffered JSON writer
     * @throws ParsingException if a value written by this call, or nested within it, has an unsupported type or is a bean without serializable
     *         properties while {@code failOnEmptyBean} is enabled, or if structured values are nested more than
     *         {@link #MAX_SERIALIZATION_DEPTH} levels deep
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    @SuppressWarnings("unused")
    protected void writeMapEntity(final MapEntity mapEntity, final JsonSerConfig config, final boolean isFirstCall, final String indentation,
            final IdentityHashSet<Object> serializedObjects, final Type<Object> type, final BufferedJsonWriter bw) throws ParsingException, IOException {
        //    if (hasCircularReference(mapEntity, serializedObjects, config, bw)) {
        //        return;
        //    }

        final NamingPolicy jsonXmlNamingPolicy = config.getPropNamingPolicy();
        final boolean quotePropName = config.isQuotePropName();
        final boolean isPrettyFormat = config.isPrettyFormat();

        if (config.isBracketRootValue() || !isFirstCall) {
            bw.write(_BRACE_L);
        }

        {
            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }

                bw.write(config.getIndentation());
            }
        }

        if (quotePropName) {
            bw.write(_DOUBLE_QUOTE);
            // writeCharacter (not write): names containing '"' or '\' must be escaped.
            // But generally, entityName/propName/columnName should not contain '"' or '\'.
            bw.writeCharacter(mapEntity.entityName());
            bw.write(_DOUBLE_QUOTE);
        } else {
            bw.writeCharacter(mapEntity.entityName());
        }

        bw.write(COLON_SPACE_CHAR_ARRAY);

        bw.write(_BRACE_L);

        if (!mapEntity.isEmpty()) {
            final String nextIndentation = isPrettyFormat
                    ? ((indentation == null ? Strings.EMPTY : indentation) + config.getIndentation() + config.getIndentation())
                    : null;
            int i = 0;

            for (final String propName : mapEntity.keySet()) {
                if (i++ > 0) {
                    if (isPrettyFormat) {
                        bw.write(_COMMA);
                    } else {
                        bw.write(COMMA_SPACE_CHAR_ARRAY);
                    }
                }

                if (isPrettyFormat) {
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                    bw.write(nextIndentation);
                }

                if (quotePropName) {
                    bw.write(_DOUBLE_QUOTE);
                    // writeCharacter (not write): names containing '"' or '\' must be escaped.
                    // But generally, entityName/propName/columnName should not contain '"' or '\'.
                    bw.writeCharacter(jsonXmlNamingPolicy == null ? propName : jsonXmlNamingPolicy.convert(propName));
                    bw.write(_DOUBLE_QUOTE);
                } else {
                    bw.writeCharacter(jsonXmlNamingPolicy == null ? propName : jsonXmlNamingPolicy.convert(propName));
                }

                bw.write(COLON_SPACE_CHAR_ARRAY);

                final Object propValue = mapEntity.get(propName);

                if (propValue == null) {
                    bw.write(NULL_CHAR_ARRAY);
                } else {
                    write(propValue, config, false, nextIndentation, serializedObjects, bw);
                }
            }
        }

        {
            if (isPrettyFormat && !mapEntity.isEmpty()) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }

                bw.write(config.getIndentation());
            }
        }

        bw.write(_BRACE_R);

        if (config.isBracketRootValue() || !isFirstCall) {
            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }
            }

            bw.write(_BRACE_R);
        }
    }

    /**
     * Writes an {@link EntityId} to JSON with the entity name wrapping an object containing its id properties.
     *
     * @param entityId the entity id to write
     * @param config the serialization configuration
     * @param isFirstCall whether this is the top-level (root) write call
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of objects on the current path for circular reference detection, or {@code null}
     * @param type the type information for the entity id
     * @param bw the buffered JSON writer
     * @throws ParsingException if a value written by this call, or nested within it, has an unsupported type or is a bean without serializable
     *         properties while {@code failOnEmptyBean} is enabled, or if structured values are nested more than
     *         {@link #MAX_SERIALIZATION_DEPTH} levels deep
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    @SuppressWarnings("unused")
    protected void writeEntityId(final EntityId entityId, final JsonSerConfig config, final boolean isFirstCall, final String indentation,
            final IdentityHashSet<Object> serializedObjects, final Type<Object> type, final BufferedJsonWriter bw) throws ParsingException, IOException {
        //    if (hasCircularReference(entityId, serializedObjects, config, bw)) {
        //        return;
        //    }

        final NamingPolicy jsonXmlNamingPolicy = config.getPropNamingPolicy();
        final boolean quotePropName = config.isQuotePropName();
        final boolean isPrettyFormat = config.isPrettyFormat();

        if (config.isBracketRootValue() || !isFirstCall) {
            bw.write(_BRACE_L);
        }

        {
            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }

                bw.write(config.getIndentation());
            }
        }

        if (quotePropName) {
            bw.write(_DOUBLE_QUOTE);
            // writeCharacter (not write): names containing '"' or '\' must be escaped.
            // But generally, entityName/propName/columnName should not contain '"' or '\'.
            bw.writeCharacter(entityId.entityName());
            bw.write(_DOUBLE_QUOTE);
        } else {
            bw.writeCharacter(entityId.entityName());
        }

        bw.write(COLON_SPACE_CHAR_ARRAY);

        bw.write(_BRACE_L);

        if (!entityId.isEmpty()) {
            final String nextIndentation = isPrettyFormat
                    ? ((indentation == null ? Strings.EMPTY : indentation) + config.getIndentation() + config.getIndentation())
                    : null;
            int i = 0;

            for (final String propName : entityId.keySet()) {
                if (i++ > 0) {
                    if (isPrettyFormat) {
                        bw.write(_COMMA);
                    } else {
                        bw.write(COMMA_SPACE_CHAR_ARRAY);
                    }
                }

                if (isPrettyFormat) {
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                    bw.write(nextIndentation);
                }

                if (quotePropName) {
                    bw.write(_DOUBLE_QUOTE);
                    // writeCharacter (not write): names containing '"' or '\' must be escaped.
                    // But generally, entityName/propName/columnName should not contain '"' or '\'.
                    bw.writeCharacter(jsonXmlNamingPolicy == null ? propName : jsonXmlNamingPolicy.convert(propName));
                    bw.write(_DOUBLE_QUOTE);
                } else {
                    bw.writeCharacter(jsonXmlNamingPolicy == null ? propName : jsonXmlNamingPolicy.convert(propName));
                }

                bw.write(COLON_SPACE_CHAR_ARRAY);

                final Object propValue = entityId.get(propName);

                if (propValue == null) {
                    bw.write(NULL_CHAR_ARRAY);
                } else {
                    write(propValue, config, false, nextIndentation, serializedObjects, bw);
                }
            }
        }

        {
            if (isPrettyFormat && !entityId.isEmpty()) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }

                bw.write(config.getIndentation());
            }
        }

        bw.write(_BRACE_R);

        if (config.isBracketRootValue() || !isFirstCall) {
            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }
            }

            bw.write(_BRACE_R);
        }
    }

    /**
     * Writes a {@link Dataset} to JSON, by columns or by rows depending on
     * {@code config.isWriteDatasetAsRows()}, optionally including column type information.
     *
     * @param dataset the dataset to write
     * @param config the serialization configuration
     * @param isFirstCall whether this is the top-level (root) write call
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of objects on the current path for circular reference detection, or {@code null}
     * @param type the type information for the dataset
     * @param bw the buffered JSON writer
     * @throws ParsingException if a value written by this call, or nested within it, has an unsupported type or is a bean without serializable
     *         properties while {@code failOnEmptyBean} is enabled, or if structured values are nested more than
     *         {@link #MAX_SERIALIZATION_DEPTH} levels deep
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    @SuppressWarnings("unused")
    protected void writeDataset(final Dataset dataset, final JsonSerConfig config, final boolean isFirstCall, final String indentation,
            final IdentityHashSet<Object> serializedObjects, final Type<Object> type, final BufferedJsonWriter bw) throws ParsingException, IOException {
        //    if (hasCircularReference(ds, serializedObjects, config, bw)) {
        //        return;
        //    }

        if (config.isWriteDatasetAsRows()) {
            // The private iterator's row is consumed synchronously by writeCollection. Reuse its
            // entries after each row has been written instead of materializing the whole table.
            final List<String> columnNames = dataset.columnNames();
            final int rowCount = dataset.size();
            final Collection<Map<String, Object>> rows = new AbstractCollection<>() {
                @Override
                public int size() {
                    return rowCount;
                }

                @Override
                public Iterator<Map<String, Object>> iterator() {
                    return new Iterator<>() {
                        private final Map<String, Object> row = new LinkedHashMap<>();
                        private int rowIndex;

                        @Override
                        public boolean hasNext() {
                            return rowIndex < rowCount;
                        }

                        @Override
                        public Map<String, Object> next() {
                            if (!hasNext()) {
                                throw new NoSuchElementException();
                            }
                            for (int column = 0; column < columnNames.size(); column++) {
                                row.put(columnNames.get(column), dataset.get(rowIndex, column));
                            }
                            rowIndex++;
                            return row;
                        }
                    };
                }
            };
            writeCollection(rows, config, isFirstCall, indentation, serializedObjects, type, bw);
            return;
        }

        final boolean quotePropName = config.isQuotePropName();
        final boolean isPrettyFormat = config.isPrettyFormat();
        final boolean writeColumnType = config.isWriteColumnType();

        final String nextIndentation = isPrettyFormat ? ((indentation == null ? Strings.EMPTY : indentation) + config.getIndentation()) : null;

        if (config.isBracketRootValue() || !isFirstCall) {
            bw.write(_BRACE_L);
        }

        final List<String> columnNames = dataset.columnNames();

        {
            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }

                bw.write(config.getIndentation());
            }
        }

        if (quotePropName) {
            bw.write(_DOUBLE_QUOTE);
            bw.write(COLUMN_NAMES);
            bw.write(_DOUBLE_QUOTE);
        } else {
            bw.write(COLUMN_NAMES);
        }

        bw.write(COLON_SPACE_CHAR_ARRAY);

        write(columnNames, config, false, nextIndentation, serializedObjects, bw);

        if (isPrettyFormat) {
            bw.write(_COMMA);
        } else {
            bw.write(COMMA_SPACE_CHAR_ARRAY);
        }

        if (writeColumnType) {
            {
                if (isPrettyFormat) {
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                    if (indentation != null) {
                        bw.write(indentation);
                    }

                    bw.write(config.getIndentation());
                }
            }

            if (quotePropName) {
                bw.write(_DOUBLE_QUOTE);
                bw.write(COLUMN_TYPES);
                bw.write(_DOUBLE_QUOTE);
            } else {
                bw.write(COLUMN_TYPES);
            }

            bw.write(COLON_SPACE_CHAR_ARRAY);

            final List<String> types = Objectory.createList();

            try {
                Class<?> eleTypeClass = null;

                for (int i = 0, len = columnNames.size(); i < len; i++) {
                    eleTypeClass = getElementType(dataset.getColumn(i));

                    types.add(eleTypeClass == null ? null : Type.of(eleTypeClass).name());
                }

                write(types, config, false, nextIndentation, serializedObjects, bw);
            } finally {
                Objectory.recycle(types);
            }

            if (isPrettyFormat) {
                bw.write(_COMMA);
            } else {
                bw.write(COMMA_SPACE_CHAR_ARRAY);
            }
        }

        if (N.notEmpty(dataset.getProperties())) {
            {
                if (isPrettyFormat) {
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                    if (indentation != null) {
                        bw.write(indentation);
                    }

                    bw.write(config.getIndentation());
                }
            }

            if (quotePropName) {
                bw.write(_DOUBLE_QUOTE);
                bw.write(PROPERTIES);
                bw.write(_DOUBLE_QUOTE);
            } else {
                bw.write(PROPERTIES);
            }

            bw.write(COLON_SPACE_CHAR_ARRAY);

            write(dataset.getProperties(), config, false, nextIndentation, serializedObjects, bw);

            if (isPrettyFormat) {
                bw.write(_COMMA);
            } else {
                bw.write(COMMA_SPACE_CHAR_ARRAY);
            }
        }

        if (dataset.isFrozen()) {
            {
                if (isPrettyFormat) {
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                    if (indentation != null) {
                        bw.write(indentation);
                    }

                    bw.write(config.getIndentation());
                }
            }

            if (quotePropName) {
                bw.write(_DOUBLE_QUOTE);
                bw.write(IS_FROZEN);
                bw.write(_DOUBLE_QUOTE);
            } else {
                bw.write(IS_FROZEN);
            }

            bw.write(COLON_SPACE_CHAR_ARRAY);

            bw.write(dataset.isFrozen());

            if (isPrettyFormat) {
                bw.write(_COMMA);
            } else {
                bw.write(COMMA_SPACE_CHAR_ARRAY);
            }
        }

        {
            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }

                bw.write(config.getIndentation());
            }
        }

        if (quotePropName) {
            bw.write(_DOUBLE_QUOTE);
            bw.write(COLUMNS);
            bw.write(_DOUBLE_QUOTE);
        } else {
            bw.write(COLUMNS);
        }

        bw.write(COLON_SPACE_CHAR_ARRAY);
        bw.write(_BRACE_L);

        if (columnNames.size() > 0) {
            // Only build the (never-read-when-compact) indentation string in pretty mode, matching the
            // isPrettyFormat ? ... : null convention used for nextIndentation elsewhere in this class.
            final String doubleIndentation = isPrettyFormat
                    ? Strings.nullToEmpty(indentation) + Strings.nullToEmpty(config.getIndentation()) + Strings.nullToEmpty(config.getIndentation())
                    : null;
            String columnName = null;
            List<Object> column = null;

            for (int i = 0, len = columnNames.size(); i < len; i++) {
                columnName = columnNames.get(i);
                column = dataset.getColumn(i);

                if (i > 0) {
                    if (isPrettyFormat) {
                        bw.write(_COMMA);
                    } else {
                        bw.write(COMMA_SPACE_CHAR_ARRAY);
                    }
                }

                if (isPrettyFormat) {
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                    bw.write(doubleIndentation);
                }

                if (quotePropName) {
                    bw.write(_DOUBLE_QUOTE);
                    // writeCharacter (not write): a raw name containing '"' or '\' would produce
                    // an invalid JSON key (ordinary map keys already escape via writeCharacter).
                    // But generally, entityName/propName/columnName should not contain '"' or '\'.
                    bw.writeCharacter(columnName);
                    bw.write(_DOUBLE_QUOTE);
                } else {
                    bw.writeCharacter(columnName);
                }

                bw.write(COLON_SPACE_CHAR_ARRAY);

                write(column, config, false, doubleIndentation, serializedObjects, bw);
            }
        }

        {
            if (isPrettyFormat && columnNames.size() > 0) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }

                bw.write(config.getIndentation());
            }
        }

        bw.write(_BRACE_R);

        if (config.isBracketRootValue() || !isFirstCall) {
            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }
            }

            bw.write(_BRACE_R);
        }
    }

    /**
     * Writes a {@link Sheet} to JSON, emitting its row keys, column keys, and cell values,
     * optionally including row/column key type and column type information per the configuration.
     * Repeated column labels use the same configured scalar representation as the column key set.
     *
     * @param sheet the sheet to write
     * @param config the serialization configuration
     * @param isFirstCall whether this is the top-level (root) write call
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of objects on the current path for circular reference detection, or {@code null}
     * @param type the type information for the sheet
     * @param bw the buffered JSON writer
     * @throws ParsingException if a value written by this call, or nested within it, has an unsupported type or is a bean without serializable
     *         properties while {@code failOnEmptyBean} is enabled, or if structured values are nested more than
     *         {@link #MAX_SERIALIZATION_DEPTH} levels deep
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    @SuppressWarnings({ "unused", "rawtypes" })
    protected void writeSheet(final Sheet sheet, final JsonSerConfig config, final boolean isFirstCall, final String indentation,
            final IdentityHashSet<Object> serializedObjects, final Type<Object> type, final BufferedJsonWriter bw) throws ParsingException, IOException {
        //    if (hasCircularReference(sheet, serializedObjects, config, bw)) {
        //        return;
        //    }

        final boolean quotePropName = config.isQuotePropName();
        final boolean isPrettyFormat = config.isPrettyFormat();
        final boolean writeRowColumnKeyType = config.isWriteRowColumnKeyType();
        final boolean writeColumnType = config.isWriteColumnType();

        final String nextIndentation = isPrettyFormat ? ((indentation == null ? Strings.EMPTY : indentation) + config.getIndentation()) : null;

        if (config.isBracketRootValue() || !isFirstCall) {
            bw.write(_BRACE_L);
        }

        if (writeRowColumnKeyType) {
            {
                if (isPrettyFormat) {
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                    if (indentation != null) {
                        bw.write(indentation);
                    }

                    bw.write(config.getIndentation());
                }
            }

            if (quotePropName) {
                bw.write(_DOUBLE_QUOTE);
                bw.write(ROW_KEY_TYPE);
                bw.write(_DOUBLE_QUOTE);
            } else {
                bw.write(ROW_KEY_TYPE);
            }

            bw.write(COLON_SPACE_CHAR_ARRAY);

            Class<?> eleTypeClass = getElementType(sheet.rowKeySet());
            final String rowKeyTypeName = eleTypeClass == null ? null : Type.of(eleTypeClass).name();

            if (rowKeyTypeName != null) {
                bw.write(_DOUBLE_QUOTE);
                bw.write(rowKeyTypeName);
                bw.write(_DOUBLE_QUOTE);
            } else {
                bw.write(NULL_CHAR_ARRAY);
            }

            if (isPrettyFormat) {
                bw.write(_COMMA);
            } else {
                bw.write(COMMA_SPACE_CHAR_ARRAY);
            }

            {
                if (isPrettyFormat) {
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                    if (indentation != null) {
                        bw.write(indentation);
                    }

                    bw.write(config.getIndentation());
                }
            }

            if (quotePropName) {
                bw.write(_DOUBLE_QUOTE);
                bw.write(COLUMN_KEY_TYPE);
                bw.write(_DOUBLE_QUOTE);
            } else {
                bw.write(COLUMN_KEY_TYPE);
            }

            bw.write(COLON_SPACE_CHAR_ARRAY);

            eleTypeClass = getElementType(sheet.columnKeySet());
            final String columnKeyTypeName = eleTypeClass == null ? null : Type.of(eleTypeClass).name();

            if (columnKeyTypeName != null) {
                bw.write(_DOUBLE_QUOTE);
                bw.write(columnKeyTypeName);
                bw.write(_DOUBLE_QUOTE);
            } else {
                bw.write(NULL_CHAR_ARRAY);
            }

            if (isPrettyFormat) {
                bw.write(_COMMA);
            } else {
                bw.write(COMMA_SPACE_CHAR_ARRAY);
            }
        }

        if (sheet.isFrozen()) {
            {
                if (isPrettyFormat) {
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                    if (indentation != null) {
                        bw.write(indentation);
                    }

                    bw.write(config.getIndentation());
                }
            }

            if (quotePropName) {
                bw.write(_DOUBLE_QUOTE);
                bw.write(IS_FROZEN);
                bw.write(_DOUBLE_QUOTE);
            } else {
                bw.write(IS_FROZEN);
            }

            bw.write(COLON_SPACE_CHAR_ARRAY);

            bw.write(sheet.isFrozen());

            if (isPrettyFormat) {
                bw.write(_COMMA);
            } else {
                bw.write(COMMA_SPACE_CHAR_ARRAY);
            }
        }

        {
            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }

                bw.write(config.getIndentation());
            }
        }

        if (quotePropName) {
            bw.write(_DOUBLE_QUOTE);
            bw.write(ROW_KEY_SET);
            bw.write(_DOUBLE_QUOTE);
        } else {
            bw.write(ROW_KEY_SET);
        }

        bw.write(COLON_SPACE_CHAR_ARRAY);

        write(sheet.rowKeySet(), config, false, nextIndentation, serializedObjects, bw);

        if (isPrettyFormat) {
            bw.write(_COMMA);
        } else {
            bw.write(COMMA_SPACE_CHAR_ARRAY);
        }

        {
            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }

                bw.write(config.getIndentation());
            }
        }

        if (quotePropName) {
            bw.write(_DOUBLE_QUOTE);
            bw.write(COLUMN_KEY_SET);
            bw.write(_DOUBLE_QUOTE);
        } else {
            bw.write(COLUMN_KEY_SET);
        }

        bw.write(COLON_SPACE_CHAR_ARRAY);

        write(sheet.columnKeySet(), config, false, nextIndentation, serializedObjects, bw);

        if (isPrettyFormat) {
            bw.write(_COMMA);
        } else {
            bw.write(COMMA_SPACE_CHAR_ARRAY);
        }

        if (writeColumnType) {
            {
                if (isPrettyFormat) {
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                    if (indentation != null) {
                        bw.write(indentation);
                    }

                    bw.write(config.getIndentation());
                }
            }

            if (quotePropName) {
                bw.write(_DOUBLE_QUOTE);
                bw.write(COLUMN_TYPES);
                bw.write(_DOUBLE_QUOTE);
            } else {
                bw.write(COLUMN_TYPES);
            }

            bw.write(COLON_SPACE_CHAR_ARRAY);

            final List<String> types = Objectory.createList();
            try {
                Class<?> eleTypeClass = null;

                for (final Object columnKey : sheet.columnKeySet()) {
                    eleTypeClass = getElementType(sheet.columnValues(columnKey));

                    types.add(eleTypeClass == null ? null : Type.of(eleTypeClass).name());
                }

                write(types, config, false, nextIndentation, serializedObjects, bw);
            } finally {
                Objectory.recycle(types);
            }

            if (isPrettyFormat) {
                bw.write(_COMMA);
            } else {
                bw.write(COMMA_SPACE_CHAR_ARRAY);
            }
        }

        {
            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }

                bw.write(config.getIndentation());
            }
        }

        if (quotePropName) {
            bw.write(_DOUBLE_QUOTE);
            bw.write(COLUMNS);
            bw.write(_DOUBLE_QUOTE);
        } else {
            bw.write(COLUMNS);
        }

        bw.write(COLON_SPACE_CHAR_ARRAY);
        bw.write(_BRACE_L);

        if (sheet.columnKeySet().size() > 0) {
            // Only build the (never-read-when-compact) indentation string in pretty mode, matching the
            // isPrettyFormat ? ... : null convention used for nextIndentation elsewhere in this class.
            final String doubleIndentation = isPrettyFormat
                    ? Strings.nullToEmpty(indentation) + Strings.nullToEmpty(config.getIndentation()) + Strings.nullToEmpty(config.getIndentation())
                    : null;
            String columnName = null;
            List column = null;
            int i = 0;

            for (final Object columnKey : sheet.columnKeySet()) {
                columnName = sheetColumnName(columnKey, config);
                column = sheet.columnValues(columnKey);

                if (i++ > 0) {
                    if (isPrettyFormat) {
                        bw.write(_COMMA);
                    } else {
                        bw.write(COMMA_SPACE_CHAR_ARRAY);
                    }
                }

                if (isPrettyFormat) {
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                    bw.write(doubleIndentation);
                }

                if (quotePropName) {
                    bw.write(_DOUBLE_QUOTE);
                    // writeCharacter (not write): a raw name containing '"' or '\' would produce
                    // an invalid JSON key (ordinary map keys already escape via writeCharacter).
                    // But generally, entityName/propName/columnName should not contain '"' or '\'.
                    bw.writeCharacter(columnName);
                    bw.write(_DOUBLE_QUOTE);
                } else {
                    bw.writeCharacter(columnName);
                }

                bw.write(COLON_SPACE_CHAR_ARRAY);

                write(column, config, false, doubleIndentation, serializedObjects, bw);
            }
        }

        {
            if (isPrettyFormat && sheet.columnKeySet().size() > 0) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }

                bw.write(config.getIndentation());
            }
        }

        bw.write(_BRACE_R);

        if (config.isBracketRootValue() || !isFirstCall) {
            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                if (indentation != null) {
                    bw.write(indentation);
                }
            }

            bw.write(_BRACE_R);
        }
    }

    /**
     * Renders a repeated Sheet column key using the same configured scalar text as its key-set entry.
     * Date formatting can change precision or zone, and BigDecimal formatting can change scale;
     * using the original object's text for the column label would no longer resolve the parsed key.
     *
     * @param key the non-null column key
     * @param config the serialization configuration
     * @return the unquoted column label, escaped by the enclosing object writer
     * @throws IOException if the key serializer fails to write its configured representation
     */
    private static String sheetColumnName(final Object key, final JsonSerConfig config) throws IOException {
        if (config.isWriteBigDecimalAsPlain() && key instanceof BigDecimal) {
            return ((BigDecimal) key).toPlainString();
        }

        final Type<Object> keyType = Type.of(key.getClass());
        if (config.getDateTimeFormat() != null && isDateTimeKeyType(keyType)) {
            final BufferedJsonWriter keyWriter = Objectory.createBufferedJsonWriter();
            try {
                keyType.serializeTo(keyWriter, key, config);
                final String text = keyWriter.toString();
                return ParserUtil.isQuoted(text, config) ? EscapeUtil.unescapeJson(text.substring(1, text.length() - 1)) : text;
            } finally {
                Objectory.recycle(keyWriter);
            }
        }

        return N.stringOf(key);
    }

    /**
     * Finds the most specific class that all non-null elements of the collection are assignable to.
     *
     * @param c the collection to inspect
     * @return the common element class, or {@code null} if the collection holds only {@code null}s
     *         or contains two elements whose classes are unrelated
     */
    private Class<?> getElementType(final Collection<?> c) {
        Class<?> cls = null;
        Class<?> eleClass = null;

        for (final Object e : c) {
            if (e != null) {
                eleClass = e instanceof Enum<?> en ? en.getDeclaringClass() : e.getClass();

                if ((cls == null) || eleClass.isAssignableFrom(cls)) {
                    cls = eleClass;
                } else if (cls.isAssignableFrom(eleClass)) {
                    // continue;
                } else {
                    return null; // end here because there are two incompatible type elements.
                }
            }
        }

        return cls;
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation deserializes a JSON string into an object of the specified type,
     * with full support for complex types including arrays, collections, maps, beans, datasets,
     * sheets, and entity IDs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true)
     *     .setReadNullToEmpty(true);
     *
     * String json = "{\"name\":\"John\",\"age\":30}";
     * User user = parser.deserialize(json, config, Type.of(User.class));
     *
     * // For complex collections
     * String jsonArray = "[{\"id\":1},{\"id\":2}]";
     * List<Item> items = parser.deserialize(jsonArray, config, Type.of(new TypeReference<List<Item>>() {}));
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the JSON string to deserialize; may be {@code null} or empty
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param targetType the type of the target object to deserialize into; must not be {@code null}
     * @return the deserialized object of type {@code T}; if the source is empty, an empty value (or the
     *         default value, depending on the target type) is returned; if the source is {@code null}, the
     *         same empty value is returned when {@code readNullToEmpty} is enabled, otherwise the
     *         target type's default value
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target type
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public <T> T deserialize(String source, JsonDeserConfig config, Type<? extends T> targetType)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(targetType, cs.targetType);

        final JsonDeserConfig configToUse = check(config);

        if ((Strings.isEmpty(source) && configToUse.isReadNullToEmpty()) || (source != null && source.isEmpty())) {
            return emptyOrDefault(targetType, configToUse);
        } else if (source == null) {
            return targetType.defaultValue();
        }

        if (canReadRootScalarDirectly(targetType)) {
            return readRootScalar(source, configToUse, targetType);
        }

        final char[] cbuf = createTokenBuffer(source.length());

        try {
            final JsonReader jr = JsonStringReader.parse(source, cbuf);

            return read(source, jr, configToUse, targetType.javaType(), targetType);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            Objectory.recycle(cbuf);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation delegates to {@link #deserialize(String, JsonDeserConfig, Type)}
     * after converting the class to a Type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * String json = "{\"name\":\"John\",\"age\":30}";
     * User user = parser.deserialize(json, config, User.class);
     * }</pre>
     *
     * @param <T> the type of the target class
     * @param source the JSON string to deserialize; may be {@code null} or empty
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param targetClass the class of the target object to deserialize into; must not be {@code null}
     * @return the deserialized object of type {@code T}; if the source is empty, an empty value (or the
     *         default value, depending on the target type) is returned; if the source is {@code null}, the
     *         same empty value is returned when {@code readNullToEmpty} is enabled, otherwise the
     *         target type's default value
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target class
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public <T> T deserialize(final String source, final JsonDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation efficiently parses a substring of a JSON string without creating
     * an intermediate String object, which improves performance when working with large strings.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "prefix{\"name\":\"John\",\"age\":30}suffix";
     * JsonDeserConfig config = new JsonDeserConfig();
     *
     * // Parse only the JSON object part (indices 6 to 30)
     * User user = parser.deserialize(json, 6, 30, config, Type.of(User.class));
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the JSON string containing the data to parse; may be {@code null} or empty
     * @param fromIndex the starting index (inclusive) of the JSON content
     * @param toIndex the ending index (exclusive) of the JSON content
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param targetType the type of the target object to deserialize into; must not be {@code null}
     * @return the deserialized object of type {@code T}; if the selected range is empty, an empty value (or
     *         the default value, depending on the target type) is returned; if the source is {@code null},
     *         the same empty value is returned when {@code readNullToEmpty} is enabled, otherwise the
     *         target type's default value
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or
     *         {@code toIndex > source.length()} (a null source has length zero)
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target type
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public <T> T deserialize(String source, int fromIndex, int toIndex, JsonDeserConfig config, Type<? extends T> targetType)
            throws IndexOutOfBoundsException, IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(source));
        N.checkArgNotNull(targetType, cs.targetType);

        final JsonDeserConfig configToUse = check(config);

        if ((Strings.isEmpty(source) && configToUse.isReadNullToEmpty()) || (source != null && fromIndex == toIndex)) {
            return emptyOrDefault(targetType, configToUse);
        } else if (source == null) {
            return targetType.defaultValue();
        }

        if (canReadRootScalarDirectly(targetType)) {
            return readRootScalar(fromIndex == 0 && toIndex == source.length() ? source : source.substring(fromIndex, toIndex), configToUse, targetType);
        }

        final char[] cbuf = createTokenBuffer(toIndex - fromIndex);

        try {
            final JsonReader jr = JsonStringReader.parse(source, fromIndex, toIndex, cbuf);
            final boolean needsScalarSource = targetType.serializationType() == SerializationType.SERIALIZABLE && !targetType.isArray()
                    && !targetType.isCollection() && !targetType.isPrimitiveList();
            final Object sourceToUse = !needsScalarSource || (fromIndex == 0 && toIndex == N.len(source)) ? source
                    : CharBuffer.wrap(source, fromIndex, toIndex);
            return read(sourceToUse, jr, configToUse, targetType.javaType(), targetType);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            Objectory.recycle(cbuf);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation delegates to {@link #deserialize(String, int, int, JsonDeserConfig, Type)}
     * after converting the class to a Type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "prefix{\"name\":\"John\"}suffix";
     * JsonDeserConfig config = new JsonDeserConfig();
     * User user = parser.deserialize(json, 6, 21, config, User.class);
     * }</pre>
     *
     * @param <T> the type of the target class
     * @param source the JSON string containing the data to parse; may be {@code null} or empty
     * @param fromIndex the starting index (inclusive) of the JSON content
     * @param toIndex the ending index (exclusive) of the JSON content
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param targetClass the class of the target object to deserialize into; must not be {@code null}
     * @return the deserialized object of type {@code T}; if the selected range is empty, an empty value (or
     *         the default value, depending on the target type) is returned; if the source is {@code null},
     *         the same empty value is returned when {@code readNullToEmpty} is enabled, otherwise the
     *         target type's default value
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or
     *         {@code toIndex > source.length()} (a null source has length zero)
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target class
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public <T> T deserialize(final String source, final int fromIndex, final int toIndex, final JsonDeserConfig config, final Class<? extends T> targetClass)
            throws IndexOutOfBoundsException, IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(source));
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, fromIndex, toIndex, config, Type.of(targetClass));
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation reads and deserializes a JSON file into an object of the specified type.
     * The file is automatically closed after reading, even if an exception occurs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     *
     * File jsonFile = new File("user.json");
     * User user = parser.deserialize(jsonFile, config, Type.of(User.class));
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the file containing the JSON data to deserialize; must not be {@code null}
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param targetType the type of the target object to deserialize into; must not be {@code null}
     * @return the deserialized object of type {@code T}; if the file supplies no characters at all, the same
     *         empty value (or default value, depending on the target type) as an empty {@code String} source, for example
     *         {@code null} for an {@code Object} or bean target and an empty list for a {@code List} target
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null}, or {@code source} is a directory, or a
     *         collection or map class to be instantiated for the result cannot be constructed (constructor failures are unwrapped
     *         and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws UncheckedIOException if opening {@code source} or reading JSON characters from its file reader fails
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target type
     */
    @Override
    public <T> T deserialize(File source, JsonDeserConfig config, Type<? extends T> targetType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(!source.isDirectory(), "source must not be a directory: %s", source);
        N.checkArgNotNull(targetType, cs.targetType);

        Reader reader = null;

        try {
            reader = IOUtil.newFileReader(source);

            return deserialize(reader, config, targetType);
        } finally {
            IOUtil.closeQuietly(reader);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation delegates to {@link #deserialize(File, JsonDeserConfig, Type)}
     * after converting the class to a Type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * File jsonFile = new File("user.json");
     * User user = parser.deserialize(jsonFile, config, User.class);
     * }</pre>
     *
     * @param <T> the type of the target class
     * @param source the file containing the JSON data to deserialize; must not be {@code null}
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param targetClass the class of the target object to deserialize into; must not be {@code null}
     * @return the deserialized object of type {@code T}; if the file supplies no characters at all, the same
     *         empty value (or default value, depending on the target type) as an empty {@code String} source, for example
     *         {@code null} for an {@code Object} or bean target and an empty list for a {@code List} target
     * @throws IllegalArgumentException if {@code source} or {@code targetClass} is {@code null}, or {@code source} is a directory, or a
     *         collection or map class to be instantiated for the result cannot be constructed (constructor failures are unwrapped
     *         and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws UncheckedIOException if opening {@code source} or reading JSON characters from its file reader fails
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target class
     */
    @Override
    public <T> T deserialize(final File source, final JsonDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, UncheckedIOException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(!source.isDirectory(), "source must not be a directory: %s", source);
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation reads and deserializes JSON from an input stream into an object of the specified type.
     * The input stream is not closed by this method and should be managed by the caller.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     *
     * try (InputStream is = new FileInputStream("user.json")) {
     *     User user = parser.deserialize(is, config, Type.of(User.class));
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the input stream containing the JSON data to deserialize; must not be {@code null}
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param targetType the type of the target object to deserialize into; must not be {@code null}
     * @return the deserialized object of type {@code T}; if the stream supplies no characters at all, the same
     *         empty value (or default value, depending on the target type) as an empty {@code String} source, for example
     *         {@code null} for an {@code Object} or bean target and an empty list for a {@code List} target
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws UncheckedIOException if reading JSON bytes from {@code source} fails (malformed UTF-8 is not reported: it is decoded as
     *         U+FFFD)
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target type
     */
    @Override
    public <T> T deserialize(InputStream source, JsonDeserConfig config, Type<? extends T> targetType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetType, cs.targetType);

        // RFC 8259 mandates UTF-8 for JSON over the wire, so the charset is pinned explicitly here.
        // (IOUtil.newInputStreamReader(InputStream) already defaults to UTF-8 - the library-wide
        // default, not the JVM platform charset - so this only makes the intent explicit.)
        // Reader is intentionally not closed here; the caller owns the InputStream lifecycle.
        final Reader reader = IOUtil.newInputStreamReader(source, Charsets.UTF_8); // NOSONAR

        return deserialize(reader, config, targetType);
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation delegates to {@link #deserialize(InputStream, JsonDeserConfig, Type)}
     * after converting the class to a Type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     *
     * try (InputStream is = new FileInputStream("user.json")) {
     *     User user = parser.deserialize(is, config, User.class);
     * }
     * }</pre>
     *
     * @param <T> the type of the target class
     * @param source the input stream containing the JSON data to deserialize; must not be {@code null}
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param targetClass the class of the target object to deserialize into; must not be {@code null}
     * @return the deserialized object of type {@code T}; if the stream supplies no characters at all, the same
     *         empty value (or default value, depending on the target type) as an empty {@code String} source, for example
     *         {@code null} for an {@code Object} or bean target and an empty list for a {@code List} target
     * @throws IllegalArgumentException if {@code source} or {@code targetClass} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws UncheckedIOException if reading JSON bytes from {@code source} fails (malformed UTF-8 is not reported: it is decoded as
     *         U+FFFD)
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target class
     */
    @Override
    public <T> T deserialize(final InputStream source, final JsonDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, UncheckedIOException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation reads and deserializes JSON from a Reader into an object of the specified type.
     * The reader is not closed by this method and should be managed by the caller.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     *
     * try (Reader reader = new FileReader("user.json")) {
     *     User user = parser.deserialize(reader, config, Type.of(User.class));
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the reader containing the JSON data to deserialize; must not be {@code null}
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param targetType the type of the target object to deserialize into; must not be {@code null}
     * @return the deserialized object of type {@code T}; if the reader supplies no characters at all, the same
     *         empty value (or default value, depending on the target type) as an empty {@code String} source, for example
     *         {@code null} for an {@code Object} or bean target and an empty list for a {@code List} target
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws UncheckedIOException if reading JSON characters from {@code source} fails
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target type
     */
    @Override
    public <T> T deserialize(Reader source, JsonDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetType, cs.targetType);

        return read(source, config, targetType);
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation delegates to {@link #deserialize(Reader, JsonDeserConfig, Type)}
     * after converting the class to a Type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     *
     * try (Reader reader = new FileReader("user.json")) {
     *     User user = parser.deserialize(reader, config, User.class);
     * }
     * }</pre>
     *
     * @param <T> the type of the target class
     * @param source the reader containing the JSON data to deserialize; must not be {@code null}
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param targetClass the class of the target object to deserialize into; must not be {@code null}
     * @return the deserialized object of type {@code T}; if the reader supplies no characters at all, the same
     *         empty value (or default value, depending on the target type) as an empty {@code String} source, for example
     *         {@code null} for an {@code Object} or bean target and an empty list for a {@code List} target
     * @throws IllegalArgumentException if {@code source} or {@code targetClass} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws UncheckedIOException if reading JSON characters from {@code source} fails
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target class
     */
    @Override
    public <T> T deserialize(final Reader source, final JsonDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, UncheckedIOException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    /**
     * Reads and deserializes JSON from a reader into the specified target type using a streaming reader.
     *
     * @param <T> the type of the target object
     * @param source the reader containing JSON data
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetType the type of the object to create
     * @return the deserialized object of type {@code T}; if the reader supplies no characters at all, the same
     *         empty value (or default value, depending on the target type) as an empty {@code String} source, for example
     *         {@code null} for an {@code Object} or bean target and an empty list for a {@code List} target (a subclass
     *         still converts a scalar root, such as {@code Optional}, from the empty text)
     * @throws ParsingException if the JSON is invalid or doesn't match the target type, or if {@code source} returns 0
     *         characters twice in a row before any data without reaching the end of input (a {@code Reader} contract
     *         violation), for every target type
     * @throws UncheckedIOException if reading JSON characters from {@code source} fails
     */
    protected <T> T read(final Reader source, final JsonDeserConfig config, final Type<? extends T> targetType) throws ParsingException, UncheckedIOException {
        final JsonDeserConfig configToUse = check(config);

        if (canReadRootScalarDirectly(targetType)) {
            final String text = readRootText(source);

            // An empty source reads like the empty String in deserialize(String, JsonDeserConfig, Type).
            return text.isEmpty() ? emptyOrDefault(targetType, configToUse) : readRootScalar(text, configToUse, targetType);
        }

        final char[] rbuf = Objectory.createCharArrayBuffer();
        final char[] cbuf = Objectory.createCharArrayBuffer();

        try {
            final JsonReader jr;

            if (targetType.serializationType() == SerializationType.SERIALIZABLE && !targetType.isArray() && !targetType.isCollection()
                    && !targetType.isPrimitiveList()) {
                // A scalar root (reached here only by a subclass) is converted from the Reader's whole text by the root
                // dispatch, so nothing may be read from the Reader before it.
                jr = JsonStreamReader.parse(source, rbuf, cbuf);
            } else {
                // Read the first chunk here, exactly as JsonStreamReader.refill() would (including its single retry after a
                // 0-char read), so that an empty source is detected without an extra read or buffering the input: it must
                // read like the empty String in deserialize(String, JsonDeserConfig, Type), not fall into the root dispatch
                // (which rejects an Object/CharSequence root at end of input).
                int n = source.read(rbuf, 0, rbuf.length);

                if (n == 0) {
                    n = source.read(rbuf, 0, rbuf.length);
                }

                if (n < 0) {
                    return emptyOrDefault(targetType, configToUse);
                } else if (n == 0) {
                    // Two 0-char reads in a row without end of input: the Reader violates its contract (a read of a
                    // non-empty buffer blocks or returns -1). Reject it instead of reading it as empty input.
                    throw new ParsingException("The Reader returned 0 characters twice without reaching the end of input");
                }

                jr = new JsonStreamReader(source, rbuf, 0, n, cbuf);
            }

            return read(source, jr, configToUse, targetType.javaType(), targetType);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            Objectory.recycle(cbuf);
            Objectory.recycle(rbuf);
        }
    }

    /**
     * Reads and deserializes a JSON value from the given reader as a top-level (first) call.
     *
     * @param <T> the type of the target object
     * @param source the original JSON source (string, reader, or other), used for scalar fallback conversion
     * @param jr the JSON reader to read tokens from
     * @param config the deserialization configuration
     * @param targetClass the class of the object to create
     * @param targetType the type of the object to create
     * @return the deserialized object of type {@code T}
     * @throws UncheckedIOException if reading the scalar root value from a {@link Reader} {@code source}, or reading from the character source
     *         underlying {@code jr}, fails
     * @throws ParsingException if the JSON is invalid or doesn't match the target type
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     */
    protected <T> T read(final Object source, final JsonReader jr, final JsonDeserConfig config, final Class<? extends T> targetClass,
            final Type<? extends T> targetType) throws UncheckedIOException, ParsingException, IOException {
        final T result = read(source, jr, UNDEFINED, config, true, targetClass, targetType);

        // Scalar SERIALIZABLE values are converted directly from the original source. Structured paths, including
        // primitive lists, consume JsonReader tokens and must reject a second root value or trailing junk.
        if (targetType.serializationType() != SerializationType.SERIALIZABLE || targetType.isArray() || targetType.isCollection()
                || targetType.isPrimitiveList()) {
            verifyEndOfInput(jr);
        }

        return result;
    }

    /**
     * Ensures that a complete structured JSON value is followed only by whitespace and EOF.
     *
     * @param jr the reader positioned immediately after the root value
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if another token or unquoted text follows the root value
     */
    private static void verifyEndOfInput(final JsonReader jr) throws UncheckedIOException, ParsingException {
        final int token = jr.nextToken();

        if (token != EOF || jr.hasText()) {
            throw new ParsingException("Unexpected content after the root JSON value", token);
        }
    }

    private static final JsonDeserConfig VALIDATE_CONFIG = new JsonDeserConfig();

    /**
     * {@inheritDoc}
     *
     * @param source the JSON text to validate (may be {@code null} or empty, both treated as valid empty input)
     * @throws ParsingException if {@code source} is not valid JSON
     * @throws UncheckedIOException if an unexpected I/O failure occurs while reading {@code source}
     */
    @Override
    public void validate(final String source) throws ParsingException, UncheckedIOException {
        if (Strings.isEmpty(source)) {
            return;
        }

        final char[] cbuf = createTokenBuffer(source.length());
        try {
            final JsonReader jr = JsonStringReader.parse(source, cbuf);
            final int token = jr.nextToken();
            checkNoTextBeforeRoot(jr, token);
            if (token == START_BRACE) {
                readMap(jr, VALIDATE_CONFIG, null, false, Map.class, null, null, true);
            } else if (token == START_BRACKET) {
                readCollection(jr, VALIDATE_CONFIG, null, null, false, List.class, null, null, true);
            } else {
                // Retain the generic root's conversion and error behavior outside structured input.
                deserialize(source, VALIDATE_CONFIG, Object.class);
                return;
            }
            verifyEndOfInput(jr);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            Objectory.recycle(cbuf);
        }
    }

    /**
     * Reads one primitive list using its type handler's element conversions. Converting through a primitive array changed
     * accepted values: CharList [1] became U+0001 instead of '1'. A quoted and an unquoted element read the same wherever
     * the list type's {@code valueOf} reads them the same (BooleanList ["1"] and [1] are both true, ["N"] and [N] both
     * false, and ["2"] and [2] both rejected). A quoted element is read by its decoded content, and an unquoted null is
     * the element default (0, NUL or false), as the primitive array handlers read them.
     * Root and nested lists share this path. Delimiters and separators are checked before converting the retained text.
     * Brackets are optional at the root; blank roots remain null, even with readNullToEmpty enabled. Element-type and
     * ignoreNullOrEmpty configuration do not override the list type's conversions or remove its elements.
     *
     * @param <T> the target type
     * @param jr the reader before the root value, or immediately after a nested opening bracket
     * @param isFirstCall whether this is a root value
     * @param targetType the primitive list type, whose valueOf defines conversions and null-element handling
     * @return the parsed list, or null for a blank root
     * @throws UncheckedIOException if reading fails
     * @throws ParsingException if delimiters or separators are invalid
     * @throws IllegalArgumentException if the type handler rejects an element
     */
    @SuppressWarnings("unchecked")
    private <T> T readPrimitiveList(final JsonReader jr, final boolean isFirstCall, final Type<? extends T> targetType)
            throws UncheckedIOException, ParsingException, IllegalArgumentException {
        final PrimitiveJsonBuffer primitive = PrimitiveJsonBuffer.createList(targetType);
        if (primitive != null) {
            return (T) readPrimitiveListDirect(jr, isFirstCall, targetType.elementType(), primitive);
        }

        final int firstToken = isFirstCall ? jr.nextToken() : START_BRACKET;
        if (isFirstCall) {
            checkNoTextBeforeRoot(jr, firstToken);
        }
        if (firstToken == EOF && !jr.hasText()) {
            return null;
        }

        final boolean bracketed = firstToken == START_BRACKET;
        final StringBuilder text = Objectory.createStringBuilder();
        try {
            if (bracketed) {
                text.append('[');
            }

            boolean quotedValueComplete = false;
            for (int token = bracketed ? jr.nextToken(strType) : firstToken;; token = jr.nextToken(strType)) {
                switch (token) {
                    case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:
                        if (quotedValueComplete || jr.hasText()) {
                            throw new ParsingException("A comma is required between primitive-list elements", token);
                        }
                        break;
                    case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:
                        quotedValueComplete = true;
                        break;
                    case COMMA:
                        if (quotedValueComplete && jr.hasText()) {
                            throw new ParsingException("A comma is required between primitive-list elements", token);
                        }
                        quotedValueComplete = false;
                        break;
                    case END_BRACKET, EOF:
                        if (bracketed != (token == END_BRACKET)) {
                            throw new ParsingException("Mismatched primitive-list brackets", token);
                        }
                        if (quotedValueComplete && jr.hasText()) {
                            throw new ParsingException("A comma is required between primitive-list elements", token);
                        }
                        appendJsonRawToken(text, jr, token);
                        return targetType.valueOf(text.toString());
                    default:
                        throw new ParsingException("Unexpected structure in primitive list", token);
                }
                // Preserve numeric spellings and quotation for the list type's own valueOf: CharList keeps single digits, for example.
                appendJsonRawToken(text, jr, token);
            }
        } finally {
            Objectory.recycle(text);
        }
    }

    private Object readPrimitiveListDirect(final JsonReader jr, final boolean isFirstCall, final Type<?> elementType, final PrimitiveJsonBuffer values) {
        final int firstToken = isFirstCall ? jr.nextToken() : START_BRACKET;
        if (isFirstCall) {
            checkNoTextBeforeRoot(jr, firstToken);
        }
        if (firstToken == EOF && !jr.hasText()) {
            return null;
        }

        final boolean bracketed = firstToken == START_BRACKET;
        boolean quotedValueComplete = false;
        boolean afterComma = false;
        int elementIndex = 0;
        int missingElementIndex = -1;
        RuntimeException conversionFailure = null;
        for (int token = bracketed ? jr.nextToken(strType) : firstToken;; token = jr.nextToken(strType)) {
            switch (token) {
                case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:
                    if (quotedValueComplete || jr.hasText()) {
                        throw new ParsingException("A comma is required between primitive-list elements", token);
                    }
                    break;
                case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:
                    if (missingElementIndex < 0) {
                        conversionFailure = appendPrimitiveListValue(values, elementType, jr.getText(), token, conversionFailure);
                    }
                    elementIndex++;
                    quotedValueComplete = true;
                    afterComma = false;
                    break;
                case COMMA:
                    if (quotedValueComplete && jr.hasText()) {
                        throw new ParsingException("A comma is required between primitive-list elements", token);
                    }
                    if (!quotedValueComplete) {
                        final String text = jr.getText().strip();
                        if (text.isEmpty()) {
                            if (missingElementIndex < 0) {
                                missingElementIndex = elementIndex;
                            }
                        } else if (missingElementIndex < 0) {
                            conversionFailure = appendPrimitiveListValue(values, elementType, text, token, conversionFailure);
                        }
                        elementIndex++;
                    }
                    quotedValueComplete = false;
                    afterComma = true;
                    break;
                case END_BRACKET, EOF:
                    if (bracketed != (token == END_BRACKET)) {
                        throw new ParsingException("Mismatched primitive-list brackets", token);
                    }
                    if (quotedValueComplete && jr.hasText()) {
                        throw new ParsingException("A comma is required between primitive-list elements", token);
                    }
                    if (!quotedValueComplete && (jr.hasText() || afterComma)) {
                        final String text = jr.getText().strip();
                        if (text.isEmpty()) {
                            // The former whole-value conversion strips Unicode whitespace before splitting.
                            // A wholly blank value is different from an empty element following a comma.
                            if (elementIndex == 0) {
                                return bracketed ? values.primitiveList() : null;
                            }
                            if (missingElementIndex < 0) {
                                missingElementIndex = elementIndex;
                            }
                        } else if (missingElementIndex < 0) {
                            conversionFailure = appendPrimitiveListValue(values, elementType, text, token, conversionFailure);
                        }
                    }
                    if (missingElementIndex >= 0) {
                        // Splitting formerly rejected the first missing element before converting any values.
                        throw new IllegalArgumentException("Missing array element at index " + missingElementIndex);
                    }
                    if (conversionFailure != null) {
                        throw conversionFailure;
                    }
                    return values.primitiveList();
                default:
                    throw new ParsingException("Unexpected structure in primitive list", token);
            }
        }
    }

    private static RuntimeException appendPrimitiveListValue(final PrimitiveJsonBuffer values, final Type<?> elementType, String text, final int token,
            final RuntimeException previousFailure) {
        final boolean quoted = token == END_DOUBLE_QUOTE || token == END_SINGLE_QUOTE;
        if (previousFailure != null) {
            return previousFailure;
        }
        try {
            if (quoted) {
                // Every primitive array handler reads a quoted element by its content with its escapes decoded once
                // (AbstractArrayType.jsonElementContent), so the element type receives the decoded text: "1" is 1 for an
                // IntList and true for a BooleanList, as for int[] and boolean[]. The handlers leave an EMPTY quoted element
                // quoted so that a numeric type reports it as malformed instead of reading its default; char and boolean
                // read empty content as their defaults.
                final Class<?> elementClass = elementType.javaType();
                if (text.isEmpty() && elementClass != char.class && elementClass != boolean.class) {
                    text = eventChars[token] + text + eventChars[token];
                }
            } else if ("null".equals(text)) {
                // A primitive element cannot hold null: an unquoted null is the element default (0, NUL or false), as the
                // primitive array handlers read it. It is not numeric or boolean text, so the element type would reject it.
                values.add(elementType.defaultValue());
                return null;
            }
            values.add(elementType.valueOf(text));
            return null;
        } catch (final RuntimeException e) {
            // The previous implementation checked all delimiters before invoking array conversion.
            // Keep malformed-structure errors ahead of scalar conversion errors.
            return e;
        }
    }

    /**
     * Reads and deserializes a JSON value, dispatching to the appropriate type-specific reader
     * based on the target type's serialization type (bean, map, array, collection, map entity,
     * dataset, sheet, or entity id).
     *
     * @param <T> the type of the target object
     * @param source the original JSON source, used for scalar fallback conversion
     * @param jr the JSON reader to read tokens from
     * @param lastToken the token already consumed by the caller, or {@link JsonReader#UNDEFINED} if none
     * @param config the deserialization configuration
     * @param isFirstCall whether this is the top-level (root) read call
     * @param targetClass the class of the object to create
     * @param targetType the type of the object to create
     * @return the deserialized object of type {@code T}
     * @throws UncheckedIOException if reading the scalar root value from a {@link Reader} {@code source}, or reading from the character source
     *         underlying {@code jr}, fails
     * @throws ParsingException if the JSON is invalid or the target type is unsupported
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     */
    @SuppressWarnings("unchecked")
    protected <T> T read(final Object source, final JsonReader jr, final int lastToken, final JsonDeserConfig config, final boolean isFirstCall,
            final Class<? extends T> targetClass, final Type<? extends T> targetType) throws UncheckedIOException, ParsingException, IOException {
        switch (targetType.serializationType()) {
            case SERIALIZABLE:
                if (targetType.isArray()) {
                    return readArray(jr, config, null, isFirstCall, targetClass, targetType, null);
                } else if (targetType.isCollection()) {
                    return readCollection(jr, config, null, null, isFirstCall, targetClass, targetType, null);
                } else if (targetType.isPrimitiveList()) {
                    return readPrimitiveList(jr, isFirstCall, targetType);
                } else {
                    return (T) readNullToEmpty(targetType,
                            rootScalarValue(targetType,
                                    source instanceof String ? (String) source
                                            : (source instanceof Reader ? readRootText((Reader) source) : source.toString())),
                            config.isReadNullToEmpty(), config);
                }

            case ENTITY:
                return readBean(jr, config, isFirstCall, targetClass, targetType);

            case MAP:
                return readMap(jr, config, null, isFirstCall, targetClass, targetType, null);

            case ARRAY:
                return readArray(jr, config, null, isFirstCall, targetClass, targetType, null);

            case COLLECTION:
                return readCollection(jr, config, null, null, isFirstCall, targetClass, targetType, null);

            case MAP_ENTITY:
                return readMapEntity(jr, config, isFirstCall, targetClass, targetType);

            case DATASET:
                return readDataset(jr, lastToken, config, isFirstCall, targetClass, targetType);

            case SHEET:
                return readSheet(jr, lastToken, config, isFirstCall, targetClass, targetType);

            case ENTITY_ID:
                return readEntityId(jr, config, isFirstCall, targetClass, targetType);

            default:
                final int firstTokenToUse = isFirstCall ? jr.nextToken() : lastToken;

                if (isFirstCall) {
                    checkNoTextBeforeRoot(jr, firstTokenToUse);
                }

                if (Object.class.equals(targetClass)) {
                    if (firstTokenToUse == START_BRACE) {
                        return (T) readMap(jr, config, null, false, Map.class, null, null);
                    } else if (firstTokenToUse == START_BRACKET) {
                        return (T) readCollection(jr, config, null, null, false, List.class, null, null);
                    }
                }

                throw new ParsingException("Unsupported class: " + ClassUtil.getCanonicalClassName(targetType.javaType())
                        + ". Only Array/List/Map and Bean class with getter/setter methods are supported", firstTokenToUse);
        }
    }

    /**
     * Reads a JSON object into a bean instance, mapping JSON property names to bean properties.
     * Name-based configuration prefers the literal JSON name, including aliases, then falls back to
     * the resolved Java property name. Ignored properties match either name.
     *
     * @param <T> the type of the target object
     * @param jr the JSON reader positioned at (or before) the opening brace
     * @param config the deserialization configuration
     * @param isFirstCall whether this is the top-level (root) read call
     * @param targetClass the bean class to create
     * @param targetType the bean type to create
     * @return the deserialized bean of type {@code T}, or {@code null} if the JSON text is empty
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if the JSON is invalid or an unmatched property is encountered
     *         while {@code ignoreUnmatchedProperty} is disabled
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     */
    @SuppressWarnings("unused")
    protected <T> T readBean(final JsonReader jr, final JsonDeserConfig config, final boolean isFirstCall, final Class<? extends T> targetClass,
            final Type<? extends T> targetType) throws UncheckedIOException, ParsingException, IOException {
        final boolean hasValueTypes = config.hasValueTypes();
        final boolean ignoreUnmatchedProperty = config.isIgnoreUnmatchedProperty();
        final boolean ignoreNullOrEmpty = config.isIgnoreNullOrEmpty();
        final boolean readNullToEmpty = config.isReadNullToEmpty();
        final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(targetClass);
        // Ordinary bean reads retain the allocation-free name lookup. Subclasses may compute handlers
        // dynamically, so only the concrete built-in configuration can prove wire names unnecessary.
        final boolean needsWireName = hasValueTypes || ignoredClassPropNames != null || config.getClass() != JsonDeserConfig.class || config.hasPropHandlers();
        final BeanInfo beanInfo = ParserUtil.getBeanInfo(targetType.reflectType());

        final int firstToken = isFirstCall ? jr.nextToken() : START_BRACE;

        if (isFirstCall) {
            checkNoTextBeforeRoot(jr, firstToken);
        }

        if (firstToken == EOF) {
            if (Strings.isNotEmpty(jr.getText())) {
                throw new ParsingException("Can't parse: " + jr.getText(), firstToken); //NOSONAR
            }

            return null; // result;
        }

        final Object result = beanInfo.createBeanResult();

        PropInfo propInfo = null;
        String propName = null;
        Object propValue = null;
        boolean isPropName = true;
        boolean propNameComplete = false;
        boolean valueComplete = false;
        boolean commaJustRead = false;
        Type<Object> propType = null;
        // Whether the current property is in ignoredPropNames, by its JSON name or by the bean property it resolved to.
        boolean isIgnoredProp = false;

        // for (int token = firstToken == START_BRACE ? jr.nextToken() :
        // firstToken;; token = isPropName ? jr.nextNameToken() :
        // jr.nextToken()) { // TODO: Investigate why jr.nextNameToken is slower despite fewer comparisons.
        for (int token = firstToken == START_BRACE ? jr.nextToken() : firstToken;; token = jr.nextToken(propInfo == null ? strType : propInfo.jsonXmlType)) {
            switch (token) {
                case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:

                    if (isPropName) {
                        if (propNameComplete || jr.hasText()) {
                            throw new ParsingException("A colon is required after a JSON property name", token);
                        }
                    } else if (valueComplete || jr.hasText()) {
                        throw new ParsingException("A comma is required between JSON object properties", token);
                    }

                    break;

                case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:

                    if (isPropName) {
                        // propName = jr.getText();
                        // propName = jr.readPropName(beanInfo);
                        // propInfo = beanInfo.getPropInfo(propName);

                        propInfo = jr.readPropInfo(beanInfo);

                        // Retain the wire name so it can take precedence over canonical-name configuration.
                        propName = propInfo == null || needsWireName ? jr.getText() : propInfo.name;
                        if (propInfo == null) {
                            propInfo = beanInfo.getPropInfo(propName);
                        }

                        propNameComplete = true;
                        commaJustRead = false;

                        if (propInfo == null) {
                            propType = null;
                        } else {
                            propType = nullTolerantPropType(hasValueTypes ? beanPropType(config, propName, propInfo) : propInfo.jsonXmlType, ignoreNullOrEmpty);
                        }

                        isIgnoredProp = isIgnoredBeanProp(ignoredClassPropNames, propName, propInfo);

                        if (isIgnoredProp) {
                            break;
                        }

                        if (propInfo == null) {
                            if (ignoreUnmatchedProperty) {
                                break;
                            } else {
                                throw new ParsingException("Unknown property: " + propName);
                            }
                        }
                    } else {
                        if (propInfo == null || propInfo.jsonXmlExpose == JsonXmlField.Direction.SERIALIZE_ONLY || isIgnoredProp) {
                            // ignore.
                        } else {
                            propValue = readValue(jr, readNullToEmpty, propInfo, propType == null ? propInfo.jsonXmlType : propType, config);
                            setPropValue(propInfo, propValue, result, ignoreNullOrEmpty);
                        }
                    }

                    if (!isPropName) {
                        valueComplete = true;
                    }

                    break;

                case COLON:

                    if (isPropName) {
                        isPropName = false;

                        if (propNameComplete) {
                            if (jr.hasText()) {
                                throw new ParsingException("A colon is required immediately after a JSON property name", token);
                            }
                        } else if (jr.hasText()) {
                            propName = jr.getText();
                            propInfo = beanInfo.getPropInfo(propName);

                            if (propInfo == null) {
                                propType = null;
                            } else {
                                propType = nullTolerantPropType(hasValueTypes ? beanPropType(config, propName, propInfo) : propInfo.jsonXmlType,
                                        ignoreNullOrEmpty);
                            }

                            isIgnoredProp = isIgnoredBeanProp(ignoredClassPropNames, propName, propInfo);

                            if (isIgnoredProp) {
                                break;
                            }

                            if (propInfo == null) {
                                if (ignoreUnmatchedProperty) {
                                    break;
                                } else {
                                    throw new ParsingException("Unknown property: " + propName);
                                }
                            }
                        } else {
                            throw new ParsingException("A JSON property name is required before a colon", token);
                        }

                        propNameComplete = false;
                        commaJustRead = false;
                    } else {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }

                    break;

                case COMMA:

                    if (isPropName) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    } else {
                        if (!valueComplete && !jr.hasText()) {
                            throw new ParsingException("A value is required after a JSON object colon", token);
                        }

                        isPropName = true;
                        propNameComplete = false;
                        commaJustRead = true;

                        if (valueComplete) {
                            if (jr.hasText()) {
                                throw new ParsingException("A comma is required between JSON object properties", token);
                            }

                            valueComplete = false;
                        } else if (jr.hasText()) {
                            if (propInfo == null || propInfo.jsonXmlExpose == JsonXmlField.Direction.SERIALIZE_ONLY || isIgnoredProp) {
                                // ignore.
                            } else {
                                propValue = readValue(jr, readNullToEmpty, propInfo, propType == null ? propInfo.jsonXmlType : propType, config);
                                setPropValue(propInfo, propValue, result, ignoreNullOrEmpty);
                            }
                        }
                    }

                    break;

                case START_BRACE:

                    if (isPropName) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }

                    if (valueComplete || jr.hasText()) {
                        throw new ParsingException("A comma is required between JSON object properties", token);
                    }

                    if (propInfo == null || propInfo.jsonXmlExpose == JsonXmlField.Direction.SERIALIZE_ONLY || isIgnoredProp) {
                        readDiscardedNestedValue(jr, defaultJsonDeserConfig, null, null, START_BRACE);
                    } else {
                        if (propInfo.isJsonRawValue && propInfo.jsonXmlType.isCharSequence()) {
                            propValue = readRawJsonValue(jr, START_BRACE, propInfo.name);
                        } else {
                            propValue = readBracedValue(jr, config, propType);
                        }

                        setPropValue(propInfo, propValue, result, ignoreNullOrEmpty);
                    }

                    valueComplete = true;

                    break;

                case START_BRACKET:

                    if (isPropName) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }

                    if (valueComplete || jr.hasText()) {
                        throw new ParsingException("A comma is required between JSON object properties", token);
                    }

                    if (propInfo == null || propInfo.jsonXmlExpose == JsonXmlField.Direction.SERIALIZE_ONLY || isIgnoredProp) {
                        // A known but discarded property resolves its handler like a matched one: JSON key first, then Java name.
                        readDiscardedNestedValue(jr, defaultJsonDeserConfig, propInfo != null ? beanPropHandler(config, propName, propInfo)
                                : Strings.isEmpty(propName) ? null : config.getPropHandler(propName), null, START_BRACKET);
                    } else {
                        if (propInfo.isJsonRawValue && propInfo.jsonXmlType.isCharSequence()) {
                            propValue = readRawJsonValue(jr, START_BRACKET, propInfo.name);
                        } else {
                            propValue = readBracketedValue(jr, config, beanPropHandler(config, propName, propInfo), propType);
                        }

                        setPropValue(propInfo, propValue, result, ignoreNullOrEmpty);
                    }

                    valueComplete = true;

                    break;

                case END_BRACE, EOF:

                    if (isPropName && (propNameComplete || commaJustRead || jr.hasText())) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    } else if ((firstToken == START_BRACE) == (token != END_BRACE)) {
                        throw new ParsingException("The JSON text should be wrapped or unwrapped with \"[]\" or \"{}\"", token); //NOSONAR
                    } else if (!isPropName && !valueComplete && !jr.hasText()) {
                        throw new ParsingException("A value is required after a JSON object colon", token);
                    } else if (valueComplete && jr.hasText()) {
                        throw new ParsingException("A comma is required between JSON object properties", token);
                    } else {
                        if (!valueComplete && jr.hasText()) {
                            if (propInfo == null || propInfo.jsonXmlExpose == JsonXmlField.Direction.SERIALIZE_ONLY || isIgnoredProp) {
                                // ignore.
                            } else {
                                propValue = readValue(jr, readNullToEmpty, propInfo, propType == null ? propInfo.jsonXmlType : propType, config);
                                setPropValue(propInfo, propValue, result, ignoreNullOrEmpty);
                            }
                        }
                    }

                    return beanInfo.finishBeanResult(result);
                default:
                    throw new ParsingException(getErrorMsg(jr, token), token);
            }
        }
    }

    /**
     * Tells whether a bean property named {@code propName} in the JSON text is excluded by {@code ignoredPropNames}.
     * The resolved property's own name is checked as well as the JSON name, because a key such as
     * {@code "firstname"} or an unquoted {@code first_name} resolves to property {@code firstName} through
     * {@link BeanInfo#getPropInfo(String)} and must be ignored exactly like {@code "firstName"}.
     *
     * @param ignoredPropNames the ignored property names of the bean class, or {@code null}
     * @param propName the property name as it appears in the JSON text
     * @param propInfo the property it resolved to, or {@code null}
     * @return {@code true} if the property must not be read
     */
    private static boolean isIgnoredBeanProp(final Collection<String> ignoredPropNames, final String propName, final PropInfo propInfo) {
        return ignoredPropNames != null
                && ((propName != null && ignoredPropNames.contains(propName)) || (propInfo != null && ignoredPropNames.contains(propInfo.name)));
    }

    /**
     * Converts the text of a scalar token read into the abstract {@code java.lang.Number} type. {@code Number}
     * has no String factory, so {@code NumberType.valueOf} / {@code Numbers.convert} reject it (the latter by
     * documented contract). The text is converted with {@link Numbers#createNumber(String)}, i.e. the same
     * Integer / Long / BigInteger / Double / BigDecimal promotion an untyped ({@code Object}) slot gets, so
     * {@code [1]} read as {@code List<Number>} holds the same {@code Integer 1} as {@code List<Object>}, and
     * {@code 2.5} is a {@code Double} unless it carries an explicit {@code f}/{@code F} suffix.
     *
     * @param text the token text (quoted or unquoted); {@code null}, empty or the literal {@code null} -> {@code null}
     * @return the number, or {@code null}
     * @throws NumberFormatException if the text is not a number (same failure as a typed numeric slot)
     */
    private static Number abstractNumberValue(final String text) throws NumberFormatException {
        if (Strings.isEmpty(text) || "null".equals(text)) {
            return null;
        }

        final Number num = Numbers.createNumber(text);

        if (num instanceof Float) {
            final char lastChar = text.charAt(text.length() - 1);

            if (!(lastChar == 'f' || lastChar == 'F')) {
                return Double.valueOf(text);
            }
        }

        return num;
    }

    // Scalar roots have always used the original text without consuming or validating a JsonReader.
    // Keep the reader-based dispatch for subclasses, whose protected parse/read hooks may inspect it.
    // IOUtil.readAllToString(source) for a scalar root, except that a Reader whose first two reads both return 0 characters
    // without reaching the end of input is rejected, as read(Reader, ...) does for the other roots, instead of silently
    // reading as empty input. After the first chunk the remaining text is read exactly as IOUtil.readAllToString does.
    private static String readRootText(final Reader source) throws ParsingException, UncheckedIOException {
        final char[] buf = Objectory.createCharArrayBuffer();
        StringBuilder sb = null;

        try {
            int n = source.read(buf, 0, buf.length);

            if (n == 0) {
                n = source.read(buf, 0, buf.length);
            }

            if (n < 0) {
                return Strings.EMPTY;
            } else if (n == 0) {
                throw new ParsingException("The Reader returned 0 characters twice without reaching the end of input");
            }

            sb = Objectory.createStringBuilder();
            sb.append(buf, 0, n);

            while ((n = IOUtil.read(source, buf, 0, buf.length)) > 0) {
                sb.append(buf, 0, n);
            }

            return sb.toString();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            Objectory.recycle(buf);

            if (sb != null) {
                Objectory.recycle(sb);
            }
        }
    }

    private boolean canReadRootScalarDirectly(final Type<?> targetType) {
        return getClass() == JsonParserImpl.class && targetType.serializationType() == SerializationType.SERIALIZABLE && !targetType.isArray()
                && !targetType.isCollection() && !targetType.isPrimitiveList();
    }

    @SuppressWarnings("unchecked")
    private <T> T readRootScalar(final String source, final JsonDeserConfig config, final Type<? extends T> targetType) {
        return (T) readNullToEmpty(targetType, rootScalarValue(targetType, source), config.isReadNullToEmpty(), config);
    }

    /**
     * Converts the whole source text of a scalar root value: {@code Type.valueOf(text)}, except for the abstract
     * {@code Number} target, which has no factory and is handled by {@link #abstractNumberValue(String)}.
     *
     * @param <T> the target type
     * @param targetType the root type
     * @param text the source text
     * @return the converted value
     */
    @SuppressWarnings("unchecked")
    private static <T> T rootScalarValue(final Type<? extends T> targetType, final String text) {
        return targetType.javaType() == Number.class ? (T) abstractNumberValue(text) : targetType.valueOf(text);
    }

    /**
     * Returns the type a bean property value should be read as. When {@code ignoreNullOrEmpty} is on, a
     * primitive property is read through its wrapper type so that a JSON {@code null} yields {@code null}
     * (and is then left unset, keeping the bean's default) instead of the primitive's zero value, which
     * would silently overwrite a non-zero default. Otherwise the declared type is returned unchanged.
     *
     * @param propType the declared (or configured) property type
     * @param ignoreNullOrEmpty the {@code ignoreNullOrEmpty} setting
     * @return the type to read the value as
     */
    @SuppressWarnings("unchecked")
    private static Type<Object> nullTolerantPropType(final Type<Object> propType, final boolean ignoreNullOrEmpty) {
        if (ignoreNullOrEmpty && propType.isPrimitive()) {
            return (Type<Object>) N.typeOf(ClassUtil.wrap(propType.javaType()));
        }

        return propType;
    }

    /** Resolves a configured wire name before the canonical Java name and declared property type. */
    private static Type<Object> beanPropType(final JsonDeserConfig config, final String wireName, final PropInfo propInfo) {
        final Type<Object> configured = config.getValueType(wireName);
        return configured != null ? configured
                : propInfo.name.equals(wireName) ? propInfo.jsonXmlType : config.getValueType(propInfo.name, propInfo.jsonXmlType);
    }

    /** Resolves a collection handler without letting an absent wire-name entry hide a Java-name entry. */
    private static BiConsumer<? super Collection<Object>, ?> beanPropHandler(final JsonDeserConfig config, final String wireName, final PropInfo propInfo) {
        final BiConsumer<? super Collection<Object>, ?> handler = Strings.isEmpty(wireName) ? null : config.getPropHandler(wireName);
        return handler != null || propInfo.name.equals(wireName) ? handler : config.getPropHandler(propInfo.name);
    }

    /**
     * Rejects unquoted text that precedes the opening brace/bracket of a root JSON value, so that
     * {@code abc[1]} or {@code 123{"a":1}} fail the same way trailing junk already does
     * (see {@link #verifyEndOfInput(JsonReader)}). Exactly one leading U+FEFF byte-order mark is
     * tolerated because BOM-prefixed files are common and were always accepted. Must only be called for
     * the first token of a root value: inside a structure the readers report a missing comma themselves,
     * and the un-bracketed CSV-row dialect ({@code a,b,c}) never starts with a brace/bracket token.
     *
     * @param jr the reader that has just returned {@code firstToken}
     * @param firstToken the first token of the root value
     * @throws ParsingException if non-BOM text precedes an object or array opening token
     */
    private static void checkNoTextBeforeRoot(final JsonReader jr, final int firstToken) throws ParsingException {
        if ((firstToken == START_BRACE || firstToken == START_BRACKET) && jr.hasText()) {
            final String text = jr.getText();

            if (!"\uFEFF".equals(text)) {
                throw new ParsingException("Unexpected content before the root JSON value: " + (text.length() > 64 ? text.substring(0, 64) + "..." : text),
                        firstToken);
            }
        }
    }

    /**
     * Sets a deserialized value on the target bean, optionally skipping values that are {@code null}
     * or an empty String/Collection/array/Map.
     *
     * @param <T> the type of the bean (or of the intermediate result object for immutable beans)
     * @param propInfo the metadata of the property to set
     * @param propValue the deserialized value
     * @param result the bean, builder, or argument array to set the value on
     * @param ignoreNullOrEmpty whether {@code null} and empty values should be left unset
     */
    <T> void setPropValue(final PropInfo propInfo, final Object propValue, final T result, final boolean ignoreNullOrEmpty) {
        if (!ignoreNullOrEmpty || !isNullOrEmptyValue(propInfo.jsonXmlType, propValue)) {
            propInfo.setPropValue(result, propValue);
        }
    }

    /**
     * Tests whether a deserialized value counts as "null or empty" for the given type: {@code null},
     * an empty CharSequence, Collection, array, or Map. The check follows the declared type; when the
     * declared type is plain {@code Object} (an untyped map value, collection element or {@code Object}
     * property) the runtime value decides, so {@code ""}, {@code []} and <code>{}</code> read into an
     * {@code Object} slot are empty too. Values of any other declared type (numbers, booleans, beans, ...)
     * are never empty. Because nested untyped containers are filtered first, the check cascades: an untyped
     * container whose every entry/element was skipped is itself empty and is skipped as well
     * (<code>{"x":{"y":""}}</code> and {@code [[]]} both read as empty under {@code ignoreNullOrEmpty}).
     *
     * @param type the declared type of the value
     * @param value the value to test, may be {@code null}
     * @return {@code true} if the value is {@code null} or the empty form of {@code type}
     */
    @SuppressWarnings("rawtypes")
    private boolean isNullOrEmptyValue(final Type<?> type, final Object value) {
        if (value == null) {
            return true;
        } else if (type.isCharSequence()) {
            return value instanceof CharSequence && ((CharSequence) value).isEmpty();
        } else if (type.isCollection()) {
            return value instanceof Collection && ((Collection) value).size() == 0;
        } else if (type.isArray()) {
            return value.getClass().isArray() && Array.getLength(value) == 0;
        } else if (type.isMap()) {
            return value instanceof Map && ((Map) value).isEmpty();
        } else if (type.isObject()) {
            // Untyped slot: the declared type says nothing, so look at what was actually read.
            return (value instanceof CharSequence && ((CharSequence) value).isEmpty()) //
                    || (value instanceof Collection && ((Collection) value).isEmpty()) //
                    || (value instanceof Map && ((Map) value).isEmpty()) //
                    || (value.getClass().isArray() && Array.getLength(value) == 0);
        }

        return false;
    }

    private static final BiConsumer<Collection<Object>, Object> DEFAULT_PROP_HANDLER = Collection::add;

    // Discard containers, not parsing: preserve scalar conversion, typed dispatch, handlers and nesting accounting.
    // Materialized typed values still undergo null/empty filtering: their size/isEmpty methods may be application code.
    private Object readDiscardedNestedValue(final JsonReader jr, final JsonDeserConfig config, final BiConsumer<? super Collection<Object>, ?> handler,
            final Type<?> type, final int token) throws IOException {
        if (type != null && !type.isObject()) {
            return token == START_BRACE ? readBracedValue(jr, config, type) : readBracketedValue(jr, config, handler, type);
        }

        enterNesting();
        try {
            return token == START_BRACE ? readMap(jr, config, type, false, Map.class, null, null, true)
                    : readCollection(jr, config, type, handler, false, List.class, null, null, true);
        } finally {
            exitNesting();
        }
    }

    private boolean canSkipDiscardedQuotedValue(final JsonReader jr, final JsonDeserConfig config, final Type<?> type, final boolean discard) {
        // A quoted built-in Object value is just the already validated token text. Preserve conversion
        // callbacks for parser/config/reader extensions and every explicitly typed value.
        return discard && getClass() == JsonParserImpl.class && config.getClass() == JsonDeserConfig.class && type == objType
                && type.getClass() == ObjectType.class && (jr.getClass() == JsonStringReader.class || jr.getClass() == JsonStreamReader.class);
    }

    /**
     * Supplies the creator and converter for a map that {@code readMap} constructs, keyed by the map class. The
     * default is the registered pair ({@code Immutable*} maps are filled through a mutable stand-in and converted on
     * return). The XML parsers override it for compact JSON map text, whose implementation class comes from document
     * metadata and must not break the declared value shape; ordinary JSON reads are unchanged.
     *
     * @param targetClass the map class to construct
     * @param config the deserialization configuration, whose per-key value types the XML parsers consult
     * @return the creator and converter pair, never {@code null}
     */
    protected Tuple2<Function<Class<?>, Object>, Function<Object, Object>> mapCreatorAndConverter(final Class<?> targetClass,
            @SuppressWarnings("unused") final JsonDeserConfig config) {
        return getCreatorAndConverterForTargetType(targetClass, null);
    }

    /**
     * Whether the configuration's global map key and value types fill the open key and value slots of a map read
     * into the given slot. The default leaves a map in an {@code Object} slot alone, as it always has; the XML
     * parsers' compact JSON reader applies them there as well, as the XML readers do for child elements.
     *
     * @param propType the slot's type, or {@code null} at the root
     * @return whether the global map key and value types apply
     */
    protected boolean globalMapTypesApply(final Type<?> propType) {
        return propType == null || !propType.isObject();
    }

    /**
     * Returns the map key or value type a nested braced value is read with. The default is the nested type's own
     * argument, so a global map key or value type applies to the root map and to typed map slots only. The XML parsers
     * override it for compact text, where the global type keeps filling the open arguments of the maps nested at any
     * level, as it does for child elements; ordinary JSON reads are unchanged.
     *
     * @param declared the nested map type's own key or value argument
     * @param config the configuration the nested value is read with; only the XML override consults its global types
     * @param key whether this is the key argument rather than the value argument
     * @return the type to configure
     */
    protected Type<?> nestedMapType(final Type<?> declared, @SuppressWarnings("unused") final JsonDeserConfig config,
            @SuppressWarnings("unused") final boolean key) {
        return declared;
    }

    /**
     * Returns the element configuration a nested bracketed value is read with. The default is the nested type's own
     * element, so global element configuration types the root container only. The XML parsers override it for compact
     * text, where the configured component reaches the innermost open elements of a nested container, as it does for
     * child elements; ordinary JSON reads are unchanged.
     *
     * @param declaredElement the nested type's own element
     * @param config the configuration the nested value is read with, before its element is set
     * @return the element type to configure
     */
    protected Type<?> nestedElementType(final Type<?> declaredElement, @SuppressWarnings("unused") final JsonDeserConfig config) {
        return declaredElement;
    }

    /**
     * Returns the type a map entry's JSON array value is read with when the entry has a per-key configured type. The
     * default is that configured type. The XML parsers override it for compact JSON map text, where a scalar per-key
     * type on a declared list or array value names the element type, as it does for the value's child elements;
     * ordinary JSON reads are unchanged.
     *
     * @param configured the entry's per-key configured type
     * @param declaredValueType the map's declared value type
     * @param config the configuration; only the XML override checks whether the key has its own override
     * @param propName the entry's key name
     * @return the type the bracketed value is read with
     */
    protected Type<?> bracketedValueType(final Type<?> configured, @SuppressWarnings("unused") final Type<?> declaredValueType,
            @SuppressWarnings("unused") final JsonDeserConfig config, @SuppressWarnings("unused") final String propName) {
        return configured;
    }

    /**
     * Reads a JSON object into a map, converting keys and values to the configured key/value types.
     *
     * @param <T> the type of the target object
     * @param jr the JSON reader positioned at (or before) the opening brace
     * @param config the deserialization configuration
     * @param propType the declared property type providing key/value type hints, or {@code null}
     * @param isFirstCall whether this is the top-level (root) read call
     * @param targetClass the map class to create
     * @param targetType the map type to create
     * @param output an existing map to populate, or {@code null} to create a new one
     * @return the deserialized map of type {@code T}
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if the JSON is invalid
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     * @throws UnsupportedOperationException if {@code output} does not support adding or replacing an entry
     */
    @SuppressWarnings("unchecked")
    protected <T> T readMap(final JsonReader jr, final JsonDeserConfig config, Type<?> propType, final boolean isFirstCall,
            final Class<? extends T> targetClass, final Type<? extends T> targetType, final Map<Object, Object> output)
            throws UncheckedIOException, ParsingException, IOException, UnsupportedOperationException {
        return readMap(jr, config, propType, isFirstCall, targetClass, targetType, output, false);
    }

    @SuppressWarnings("unchecked")
    private <T> T readMap(final JsonReader jr, final JsonDeserConfig config, Type<?> propType, final boolean isFirstCall, final Class<? extends T> targetClass,
            final Type<? extends T> targetType, final Map<Object, Object> output, final boolean discardResult)
            throws UncheckedIOException, ParsingException, IOException, UnsupportedOperationException {
        Type<?> keyType = defaultKeyType;

        if (propType != null && propType.isMap() && !propType.parameterTypes().get(0).isObject()) {
            keyType = propType.parameterTypes().get(0);
        } else if (targetType != null && targetType.isMap() && !targetType.parameterTypes().get(0).isObject()) {
            keyType = targetType.parameterTypes().get(0);
        } else if (globalMapTypesApply(propType) && (config.getMapKeyType() != null && !config.getMapKeyType().isObject())) {
            keyType = config.getMapKeyType();
        }

        final boolean isStringKey = String.class == keyType.javaType();
        // Custom map/key implementations can have observable insertion or comparison behavior. A config
        // subclass may also compute its factory setting; keep its original single getter call and dispatch.
        final boolean discard = discardResult && config.getClass() == JsonDeserConfig.class && config.getMapInstanceType() == HashMap.class
                && (keyType.isObject() || isStringKey);

        Type<?> valueType = defaultValueType;

        if (propType != null && propType.isMap() && !propType.parameterTypes().get(1).isObject()) {
            valueType = propType.parameterTypes().get(1);
        } else if (targetType != null && targetType.isMap() && !targetType.parameterTypes().get(1).isObject()) {
            valueType = targetType.parameterTypes().get(1);
        } else if (globalMapTypesApply(propType) && (config.getMapValueType() != null && !config.getMapValueType().isObject())) {
            valueType = config.getMapValueType();
        }

        final boolean hasValueTypes = config.hasValueTypes();
        final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(Map.class);
        final boolean ignoreNullOrEmpty = config.isIgnoreNullOrEmpty();
        final boolean readNullToEmpty = config.isReadNullToEmpty();
        // A non-String key's name is only consulted by per-key value types and ignored-name checks. A boxed
        // primitive key's toString() has no side effects, so it is not materialized per entry when nothing reads it.
        final boolean needsKeyName = hasValueTypes || ignoredClassPropNames != null || !keyType.isPrimitiveWrapper();

        final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = mapCreatorAndConverter(targetClass, config);

        // The configured implementation needs the same anonymous-class check as an explicitly declared target,
        // before a registered supplier can add initializer entries to the parsed data.
        @SuppressWarnings("rawtypes")
        final Map<Object, Object> result = discard ? null
                : output != null ? output
                        : Map.class.equals(targetClass) ? newReaderMap(config.getMapInstanceType())
                                : EnumMap.class.isAssignableFrom(targetClass) ? newEnumMap(targetClass, keyType, JsonDeserConfig.class)
                                        : Map.class.isAssignableFrom(targetClass) ? (Map<Object, Object>) creatorAndConverter._1.apply(targetClass)
                                                : N.newMap((Class<Map>) targetClass);

        String propName = null;
        boolean isKey = true;
        boolean keyComplete = false;
        boolean valueComplete = false;
        boolean commaJustRead = false;
        propType = null;

        Object key = null;
        Object value = null;

        final int firstToken = isFirstCall ? jr.nextToken() : START_BRACE;

        if (isFirstCall) {
            checkNoTextBeforeRoot(jr, firstToken);
        }

        if (firstToken == EOF) {
            // Same guard as readBean: an unquoted scalar root ("abc", "123", "null") is not an empty map.
            // Empty/blank text still yields the empty map (the documented value for an empty source).
            if (isFirstCall && Strings.isNotEmpty(jr.getText())) {
                throw new ParsingException("Can't parse: " + jr.getText(), firstToken);
            }

            return discard ? null : output != null ? (T) result : (T) creatorAndConverter._2.apply(result);
        }

        for (int token = firstToken == START_BRACE ? jr.nextToken() : firstToken;; token = jr.nextToken()) {
            switch (token) {
                case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:

                    if (isKey) {
                        if (keyComplete || jr.hasText()) {
                            throw new ParsingException("A colon is required after a JSON object key", token);
                        }
                    } else if (valueComplete || jr.hasText()) {
                        throw new ParsingException("A comma is required between JSON object properties", token);
                    }

                    break;

                case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:

                    if (isKey) {
                        key = isStringKey && !jr.hasText() ? "" : readValue(jr, readNullToEmpty, keyType, config);
                        propName = isStringKey ? (String) key : (needsKeyName && key != null ? key.toString() : null);
                        propType = hasValueTypes ? config.getValueType(propName, valueType) : valueType;
                        keyComplete = true;
                        commaJustRead = false;
                    } else {
                        if (propName != null && ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                            // ignore.
                        } else if (canSkipDiscardedQuotedValue(jr, config, propType, discard)) {
                            value = null;
                        } else {
                            value = readValue(jr, readNullToEmpty, propType, config);

                            if ((!ignoreNullOrEmpty || !isNullOrEmptyValue(propType, value)) && !discard) {
                                result.put(key, value);
                            }
                        }
                    }

                    if (!isKey) {
                        valueComplete = true;
                    }

                    break;

                case COLON:

                    if (isKey) {
                        isKey = false;

                        if (keyComplete) {
                            if (jr.hasText()) {
                                throw new ParsingException("A colon is required immediately after a JSON object key", token);
                            }
                        } else if (jr.hasText()) {
                            key = readValue(jr, readNullToEmpty, keyType, config);
                            propName = isStringKey ? (String) key : (needsKeyName && key != null ? key.toString() : null);
                            propType = hasValueTypes ? config.getValueType(propName, valueType) : valueType;
                        } else {
                            throw new ParsingException("A JSON object key is required before a colon", token);
                        }

                        keyComplete = false;
                        commaJustRead = false;
                    } else {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }

                    break;

                case COMMA:

                    if (isKey) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    } else {
                        if (!valueComplete && !jr.hasText()) {
                            throw new ParsingException("A value is required after a JSON object colon", token);
                        }

                        isKey = true;
                        keyComplete = false;
                        commaJustRead = true;

                        if (valueComplete) {
                            if (jr.hasText()) {
                                throw new ParsingException("A comma is required between JSON object properties", token);
                            }

                            valueComplete = false;
                        } else if (jr.hasText()) {
                            if (propName != null && ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                                // ignore.
                            } else {
                                value = readValue(jr, readNullToEmpty, propType, config);

                                if ((!ignoreNullOrEmpty || !isNullOrEmptyValue(propType, value)) && !discard) {
                                    result.put(key, value);
                                }
                            }
                        }
                    }

                    break;

                case START_BRACE:

                    if (isKey) {
                        if (keyComplete || jr.hasText()) {
                            throw new ParsingException("A colon is required after a JSON object key", token);
                        }

                        key = readBracedValue(jr, config, keyType);
                        propName = isStringKey ? (String) key : (needsKeyName && key != null ? key.toString() : null);
                        propType = hasValueTypes ? config.getValueType(propName, valueType) : valueType;
                        keyComplete = true;
                        commaJustRead = false;
                    } else {
                        if (valueComplete || jr.hasText()) {
                            throw new ParsingException("A comma is required between JSON object properties", token);
                        }

                        if (propName != null && ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                            readDiscardedNestedValue(jr, defaultJsonDeserConfig, null, null, START_BRACE);
                        } else {
                            //noinspection DataFlowIssue
                            value = discard ? readDiscardedNestedValue(jr, config, null, propType, START_BRACE) : readBracedValue(jr, config, propType);

                            if ((!ignoreNullOrEmpty || !isNullOrEmptyValue(propType, value)) && !discard) {
                                result.put(key, value);
                            }
                        }

                        valueComplete = true;
                    }

                    break;

                case START_BRACKET:

                    if (isKey) {
                        if (keyComplete || jr.hasText()) {
                            throw new ParsingException("A colon is required after a JSON object key", token);
                        }

                        key = readBracketedValue(jr, config, null, keyType);
                        propName = isStringKey ? (String) key : (needsKeyName && key != null ? key.toString() : null);
                        propType = hasValueTypes ? config.getValueType(propName, valueType) : valueType;
                        keyComplete = true;
                        commaJustRead = false;
                    } else {
                        if (valueComplete || jr.hasText()) {
                            throw new ParsingException("A comma is required between JSON object properties", token);
                        }

                        final BiConsumer<? super Collection<Object>, ?> handler = key instanceof String && Strings.isNotEmpty((String) key)
                                ? config.getPropHandler((String) key)
                                : null;
                        if (propName != null && ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                            readDiscardedNestedValue(jr, defaultJsonDeserConfig, handler, null, START_BRACKET);
                        } else {
                            // XML checks whether a per-key override may change this array's element type. Ordinary
                            // JSON keeps the type already resolved above, without calling custom configuration getters again.
                            final Type<?> bracketedType = hasValueTypes ? bracketedValueType(propType, valueType, config, propName) : propType;
                            value = discard ? readDiscardedNestedValue(jr, config, handler, bracketedType, START_BRACKET)
                                    : readBracketedValue(jr, config, handler, bracketedType);

                            if ((!ignoreNullOrEmpty || !isNullOrEmptyValue(bracketedType, value)) && !discard) {
                                result.put(key, value);
                            }
                        }

                        valueComplete = true;
                    }

                    break;

                case END_BRACE, EOF:

                    if (isKey && (keyComplete || commaJustRead || jr.hasText())) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    } else if ((firstToken == START_BRACE) == (token != END_BRACE)) {
                        throw new ParsingException("The JSON text should be wrapped or unwrapped with \"[]\" or \"{}\"", token);
                    } else if (!isKey && !valueComplete && !jr.hasText()) {
                        throw new ParsingException("A value is required after a JSON object colon", token);
                    } else if (valueComplete && jr.hasText()) {
                        throw new ParsingException("A comma is required between JSON object properties", token);
                    } else {
                        if (!valueComplete && jr.hasText()) {
                            if (propName != null && ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                                // ignore.
                            } else {
                                value = readValue(jr, readNullToEmpty, propType, config);

                                if ((!ignoreNullOrEmpty || !isNullOrEmptyValue(propType, value)) && !discard) {
                                    result.put(key, value);
                                }
                            }
                        }
                    }

                    return discard ? null : output != null ? (T) result : (T) creatorAndConverter._2.apply(result);

                default:
                    throw new ParsingException(getErrorMsg(jr, token), token);
            }
        }
    }

    /**
     * Reads a JSON array into an array (object or primitive), converting elements to the element type.
     *
     * @param <T> the type of the target object
     * @param jr the JSON reader positioned at (or before) the opening bracket
     * @param config the deserialization configuration
     * @param propType the declared property type providing element type hints, or {@code null}
     * @param isFirstCall whether this is the top-level (root) read call
     * @param targetClass the array class to create
     * @param targetType the array type to create
     * @param output an existing array to populate, or {@code null} to create a new one
     * @return the deserialized array of type {@code T}
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if the JSON is invalid
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     * @throws IndexOutOfBoundsException if more parsed elements are retained than the supplied output array can hold
     */
    @SuppressWarnings("unchecked")
    protected <T> T readArray(final JsonReader jr, final JsonDeserConfig config, final Type<?> propType, final boolean isFirstCall,
            final Class<? extends T> targetClass, final Type<? extends T> targetType, final Object[] output)
            throws UncheckedIOException, ParsingException, IOException, IndexOutOfBoundsException {
        return readArray(jr, config, propType, isFirstCall, isFirstCall ? jr.nextToken() : START_BRACKET, targetClass, targetType, output);
    }

    /**
     * {@link #readArray(JsonReader, JsonDeserConfig, Type, boolean, Class, Type, Object[])} with its first token already read.
     *
     * @param <T> the type of the target object
     * @param jr the JSON reader positioned after {@code firstToken}
     * @param config the deserialization configuration
     * @param propType the declared property type providing element type hints, or {@code null}
     * @param isFirstCall whether this is the top-level (root) read call
     * @param firstToken the root's first token for a first call, otherwise {@code START_BRACKET}
     * @param targetClass the array class to create
     * @param targetType the array type to create
     * @param output an existing array to populate, or {@code null} to create a new one
     * @return the deserialized array of type {@code T}
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if the JSON is invalid
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     * @throws IndexOutOfBoundsException if more parsed elements are retained than the supplied output array can hold
     */
    @SuppressWarnings("unchecked")
    private <T> T readArray(final JsonReader jr, final JsonDeserConfig config, final Type<?> propType, final boolean isFirstCall, final int firstToken,
            final Class<? extends T> targetClass, final Type<? extends T> targetType, final Object[] output)
            throws UncheckedIOException, ParsingException, IOException, IndexOutOfBoundsException {
        Type<?> eleType = defaultValueType;

        if (propType != null && (propType.isArray() || propType.isCollection()) && !propType.elementType().isObject()) {
            eleType = propType.elementType();
        } else if (targetType != null && (targetType.isArray() || targetType.isCollection()) && !targetType.elementType().isObject()) {
            eleType = targetType.elementType();
        } else if (propType == null || !propType.isObject()) {
            if (config.getElementType() != null && !config.getElementType().isObject()) {
                eleType = config.getElementType();
            } else {
                eleType = Type
                        .of(targetClass.isArray() && !Object.class.equals(targetClass.getComponentType()) ? targetClass.getComponentType() : Object.class);
            }
        }

        final boolean ignoreNullOrEmpty = config.isIgnoreNullOrEmpty();
        final boolean readNullToEmpty = config.isReadNullToEmpty();

        if (isFirstCall) {
            checkNoTextBeforeRoot(jr, firstToken);
        }

        if (firstToken == EOF) {
            if (!jr.hasText()) {
                return output != null ? (T) output : emptyOrDefault(targetType, config);
            }

            //    if (isFirstCall && N.notEmpty(jr.getText())) {
            //        throw new ParseException("Can't parse: " + jr.getText());
            //    }
            //
            //    return null; // (T) (a == null ? N.newArray(targetClass.getComponentType(), 0) : a);

            final Object value = readValue(jr, readNullToEmpty, eleType, config);
            final boolean keepValue = !ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value);

            if (output == null) {
                // Convert through the same path as the bracketed case so primitive array targets
                // (e.g. int[].class) are created correctly instead of failing the Object[] cast.
                final List<Object> c = Objectory.createList();

                try {
                    if (keepValue) {
                        c.add(value);
                    }

                    return collectionToArray(c, targetType);
                } finally {
                    Objectory.recycle(c);
                }
            }

            if (keepValue) {
                // The caller owns this array. Replacing it would silently discard the value in parseInto.
                // Use the same capacity check supplied by array assignment in the bracketed-input path.
                storeArrayElement(output, 0, value, targetType);
            }

            return (T) output;
        }

        if (output == null) {
            // Starts in the pooled list; addArrayElement switches a long primitive array to primitive storage.
            List<Object> c = Objectory.createList();
            Object value = null;
            boolean valueComplete = false;

            try {
                for (int preToken = firstToken,
                        token = firstToken == START_BRACKET ? jr.nextToken() : firstToken;; preToken = token, token = jr.nextToken(eleType)) {
                    switch (token) {
                        case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:

                            if (valueComplete || jr.hasText()) {
                                throw new ParsingException("A comma is required between JSON array elements", token);
                            }

                            break;

                        case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:

                            value = readValue(jr, readNullToEmpty, eleType, config);

                            if (!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) {
                                c = addArrayElement(c, value, targetType, eleType);
                            }

                            valueComplete = true;

                            break;

                        case COMMA:

                            if (valueComplete) {
                                if (jr.hasText()) {
                                    throw new ParsingException("A comma is required between JSON array elements", token);
                                }

                                valueComplete = false;
                            } else if (jr.hasText() || preToken == COMMA || (preToken == START_BRACKET && c.size() == 0)) {
                                value = readValue(jr, readNullToEmpty, eleType, config);

                                if (!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) {
                                    c = addArrayElement(c, value, targetType, eleType);
                                }
                            }

                            break;

                        case START_BRACE:

                            if (valueComplete || jr.hasText()) {
                                throw new ParsingException("A comma is required between JSON array elements", token);
                            }

                            value = readBracedValue(jr, config, eleType);

                            if (!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) {
                                c = addArrayElement(c, value, targetType, eleType);
                            }

                            valueComplete = true;

                            break;

                        case START_BRACKET:

                            if (valueComplete || jr.hasText()) {
                                throw new ParsingException("A comma is required between JSON array elements", token);
                            }

                            value = readBracketedValue(jr, config, null, eleType);

                            if (!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) {
                                c = addArrayElement(c, value, targetType, eleType);
                            }

                            valueComplete = true;

                            break;

                        case END_BRACKET, EOF:

                            if ((firstToken == START_BRACKET) == (token != END_BRACKET)) {
                                throw new ParsingException("The JSON text should be wrapped or unwrapped with \"[]\" or \"{}\"", token);
                            } else if (valueComplete && jr.hasText()) {
                                throw new ParsingException("A comma is required between JSON array elements", token);
                            } else if (!valueComplete && (jr.hasText() || preToken == COMMA)) {
                                value = readValue(jr, readNullToEmpty, eleType, config);

                                if (!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) {
                                    c = addArrayElement(c, value, targetType, eleType);
                                }
                            }

                            return c instanceof PrimitiveJsonBuffer primitive ? (T) primitive.array() : collectionToArray(c, targetType);

                        default:
                            throw new ParsingException(getErrorMsg(jr, token), token);
                    }
                }
            } finally {
                if (!(c instanceof PrimitiveJsonBuffer)) {
                    Objectory.recycle(c);
                }
            }
        } else {
            int idx = 0;
            Object value = null;
            boolean valueComplete = false;

            for (int preToken = firstToken,
                    token = firstToken == START_BRACKET ? jr.nextToken() : firstToken;; preToken = token, token = jr.nextToken(eleType)) {
                switch (token) {
                    case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:

                        if (valueComplete || jr.hasText()) {
                            throw new ParsingException("A comma is required between JSON array elements", token);
                        }

                        break;

                    case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:

                        value = readValue(jr, readNullToEmpty, eleType, config);

                        if (!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) {
                            storeArrayElement(output, idx++, value, targetType);
                        }

                        valueComplete = true;

                        break;

                    case COMMA:

                        if (valueComplete) {
                            if (jr.hasText()) {
                                throw new ParsingException("A comma is required between JSON array elements", token);
                            }

                            valueComplete = false;
                        } else if (jr.hasText() || preToken == COMMA || (preToken == START_BRACKET && idx == 0)) {
                            value = readValue(jr, readNullToEmpty, eleType, config);

                            if (!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) {
                                storeArrayElement(output, idx++, value, targetType);
                            }
                        }

                        break;

                    case START_BRACE:

                        if (valueComplete || jr.hasText()) {
                            throw new ParsingException("A comma is required between JSON array elements", token);
                        }

                        value = readBracedValue(jr, config, eleType);

                        if (!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) {
                            storeArrayElement(output, idx++, value, targetType);
                        }

                        valueComplete = true;

                        break;

                    case START_BRACKET:

                        if (valueComplete || jr.hasText()) {
                            throw new ParsingException("A comma is required between JSON array elements", token);
                        }

                        value = readBracketedValue(jr, config, null, eleType);

                        if (!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) {
                            storeArrayElement(output, idx++, value, targetType);
                        }

                        valueComplete = true;

                        break;

                    case END_BRACKET, EOF:

                        if ((firstToken == START_BRACKET) == (token != END_BRACKET)) {
                            throw new ParsingException("The JSON text should be wrapped or unwrapped with \"[]\" or \"{}\"", token);
                        } else if (valueComplete && jr.hasText()) {
                            throw new ParsingException("A comma is required between JSON array elements", token);
                        } else if (!valueComplete && (jr.hasText() || preToken == COMMA)) {
                            value = readValue(jr, readNullToEmpty, eleType, config);

                            if (!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) {
                                storeArrayElement(output, idx++, value, targetType);
                            }
                        }

                        return (T) output;

                    default:
                        throw new ParsingException(getErrorMsg(jr, token), token);
                }
            }
        }
    }

    private static void storeArrayElement(final Object[] output, final int index, final Object value, final Type<?> targetType) {
        try {
            output[index] = value;
        } catch (final ArrayStoreException e) {
            throw new ParsingException("Cannot store " + (value == null ? "null" : ClassUtil.getCanonicalClassName(value.getClass())) + " into "
                    + (targetType == null ? ClassUtil.getCanonicalClassName(output.getClass()) : targetType.name()), e);
        }
    }

    /**
     * Element count at which a primitive array target leaves the pooled reference list for primitive storage.
     * Arrays up to this size keep reusing the pooled list and allocate nothing extra; a longer array stops
     * retaining one numeric wrapper per element. The decision depends only on the array itself, never on the
     * position of the array in the input or on how much input follows it.
     */
    private static final int PRIMITIVE_ARRAY_BUFFER_THRESHOLD = 256;

    /**
     * Appends one retained array element, moving the elements read so far into primitive storage once the
     * array reaches {@link #PRIMITIVE_ARRAY_BUFFER_THRESHOLD} elements and the target is a primitive array.
     * The pooled list is recycled here when it is replaced.
     *
     * @param c the elements retained so far: the pooled list, or the primitive buffer that replaced it
     * @param value the element to append
     * @param arrayType the target array type
     * @param eleType the element type used to read {@code value}
     * @return the list now holding every retained element; callers must use it in place of {@code c}
     */
    private static List<Object> addArrayElement(final List<Object> c, final Object value, final Type<?> arrayType, final Type<?> eleType) {
        if (c.size() == PRIMITIVE_ARRAY_BUFFER_THRESHOLD && !(c instanceof PrimitiveJsonBuffer)) {
            final PrimitiveJsonBuffer primitive = PrimitiveJsonBuffer.create(arrayType, eleType, PRIMITIVE_ARRAY_BUFFER_THRESHOLD * 2);

            if (primitive != null) {
                for (int i = 0, size = c.size(); i < size; i++) {
                    primitive.add(c.get(i));
                }

                primitive.add(value);
                Objectory.recycle(c);

                return primitive;
            }
        }

        c.add(value);

        return c;
    }

    /**
     * Reads a JSON array into a collection, converting elements to the element type and
     * optionally applying a per-element property handler.
     *
     * @param <T> the type of the target object
     * @param jr the JSON reader positioned at (or before) the opening bracket
     * @param config the deserialization configuration
     * @param propType the declared property type providing element type hints, or {@code null}
     * @param propHandler an optional handler invoked for each element being added, or {@code null}
     * @param isFirstCall whether this is the top-level (root) read call
     * @param targetClass the collection class to create
     * @param targetType the collection type to create
     * @param output an existing collection to populate, or {@code null} to create a new one
     * @return the deserialized collection of type {@code T}
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if the JSON is invalid
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     * @throws UnsupportedOperationException if {@code output} does not support adding an element
     */
    @SuppressWarnings("unchecked")
    protected <T> T readCollection(final JsonReader jr, final JsonDeserConfig config, final Type<?> propType,
            final BiConsumer<? super Collection<Object>, ?> propHandler, final boolean isFirstCall, final Class<? extends T> targetClass,
            final Type<? extends T> targetType, final Collection<Object> output)
            throws UncheckedIOException, ParsingException, IOException, UnsupportedOperationException {
        return readCollection(jr, config, propType, propHandler, isFirstCall, targetClass, targetType, output, false);
    }

    @SuppressWarnings("unchecked")
    private <T> T readCollection(final JsonReader jr, final JsonDeserConfig config, final Type<?> propType,
            final BiConsumer<? super Collection<Object>, ?> propHandler, final boolean isFirstCall, final Class<? extends T> targetClass,
            final Type<? extends T> targetType, final Collection<Object> output, final boolean discardResult)
            throws UncheckedIOException, ParsingException, IOException, UnsupportedOperationException {
        // A handler receives and may retain the complete collection and its values.
        final boolean discard = discardResult && propHandler == null;
        Type<?> eleType = defaultValueType;

        if (propType != null && (propType.isCollection() || propType.isArray()) && !propType.elementType().isObject()) {
            eleType = propType.elementType();
        } else if (targetType != null && (targetType.isCollection() || targetType.isArray()) && !targetType.elementType().isObject()) {
            eleType = targetType.elementType();
        } else if ((propType == null || !propType.isObject()) && (config.getElementType() != null && !config.getElementType().isObject())) {
            eleType = config.getElementType();
        }

        final boolean ignoreNullOrEmpty = config.isIgnoreNullOrEmpty();
        final boolean readNullToEmpty = config.isReadNullToEmpty();
        @SuppressWarnings("rawtypes")
        final BiConsumer<Collection<Object>, Object> propHandlerToUse = propHandler == null ? DEFAULT_PROP_HANDLER : (BiConsumer) propHandler;

        final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> collectionCreator = collectionCreatorAndConverter(targetClass,
                output == null && propHandler == null);
        final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = collectionCreator == null
                ? getCreatorAndConverterForTargetType(targetClass, null)
                : collectionCreator;

        final Collection<Object> result = discard ? null
                : output == null
                        ? (Collection.class.isAssignableFrom(targetClass) ? (Collection<Object>) creatorAndConverter._1.apply(targetClass) : new ArrayList<>())
                        : output;

        final boolean skipQuotedValues = canSkipDiscardedQuotedValue(jr, config, eleType, discard);

        Object value = null;
        boolean valueComplete = false;

        final int firstToken = isFirstCall ? jr.nextToken() : START_BRACKET;

        if (isFirstCall) {
            checkNoTextBeforeRoot(jr, firstToken);
        }

        if (firstToken == EOF) {
            if (!jr.hasText()) {
                return discard ? null : output != null ? (T) result : (T) creatorAndConverter._2.apply(result);
            }

            //    if (isFirstCall && N.notEmpty(jr.getText())) {
            //        throw new ParseException("Can't parse: " + jr.getText());
            //    }
            //
            //    return null; // (T) result;

            value = readValue(jr, readNullToEmpty, eleType, config);

            if ((!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) && !discard) {
                // result.add(propValue);
                propHandlerToUse.accept(result, value);
            }

            return discard ? null : output != null ? (T) result : (T) creatorAndConverter._2.apply(result);
        }

        for (int preToken = firstToken, token = firstToken == START_BRACKET ? jr.nextToken() : firstToken;; preToken = token, token = jr.nextToken(eleType)) {
            switch (token) {
                case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:

                    if (valueComplete || jr.hasText()) {
                        throw new ParsingException("A comma is required between JSON array elements", token);
                    }

                    break;

                case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:

                    value = skipQuotedValues ? null : readValue(jr, readNullToEmpty, eleType, config);

                    if ((!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) && !discard) {
                        // result.add(propValue);
                        propHandlerToUse.accept(result, value);
                    }

                    valueComplete = true;

                    break;

                case COMMA:

                    if (valueComplete) {
                        if (jr.hasText()) {
                            throw new ParsingException("A comma is required between JSON array elements", token);
                        }

                        valueComplete = false;
                    } else if (jr.hasText() || preToken == COMMA || preToken == START_BRACKET) {
                        // preToken == START_BRACKET without a complete value only on the first element: a leading
                        // empty element. Not gated on result.size(), which counts a parseInto output's existing
                        // elements and dropped the leading empty element for a non-empty target (readArray uses idx).
                        value = readValue(jr, readNullToEmpty, eleType, config);

                        if ((!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) && !discard) {
                            // result.add(propValue);
                            propHandlerToUse.accept(result, value);
                        }
                    }

                    break;

                case START_BRACE:

                    if (valueComplete || jr.hasText()) {
                        throw new ParsingException("A comma is required between JSON array elements", token);
                    }

                    value = discard ? readDiscardedNestedValue(jr, config, null, eleType, START_BRACE) : readBracedValue(jr, config, eleType);

                    if ((!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) && !discard) {
                        // result.add(propValue);
                        propHandlerToUse.accept(result, value);
                    }

                    valueComplete = true;

                    break;

                case START_BRACKET:

                    if (valueComplete || jr.hasText()) {
                        throw new ParsingException("A comma is required between JSON array elements", token);
                    }

                    value = discard ? readDiscardedNestedValue(jr, config, null, eleType, START_BRACKET) : readBracketedValue(jr, config, null, eleType);

                    if ((!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) && !discard) {
                        // result.add(propValue);
                        propHandlerToUse.accept(result, value);
                    }

                    valueComplete = true;

                    break;

                case END_BRACKET, EOF:

                    if ((firstToken == START_BRACKET) == (token != END_BRACKET)) {
                        throw new ParsingException("The JSON text should be wrapped or unwrapped with \"[]\" or \"{}\"", token);
                    } else if (valueComplete && jr.hasText()) {
                        throw new ParsingException("A comma is required between JSON array elements", token);
                    } else if (!valueComplete && (jr.hasText() || preToken == COMMA)) {
                        value = readValue(jr, readNullToEmpty, eleType, config);

                        if ((!ignoreNullOrEmpty || !isNullOrEmptyValue(eleType, value)) && !discard) {
                            // result.add(propValue);
                            propHandlerToUse.accept(result, value);
                        }
                    }

                    return discard ? null : output != null ? (T) result : (T) creatorAndConverter._2.apply(result);

                default:
                    throw new ParsingException(getErrorMsg(jr, token), token);
            }
        }
    }

    /**
     * Reads a JSON object into a {@link MapEntity}, using the single top-level property name
     * as the entity name and its value as the entity's property map. Exactly one colon must
     * separate the entity name from its property map, including when the root braces are omitted.
     *
     * @param <T> the type of the target object
     * @param jr the JSON reader positioned at (or before) the opening brace
     * @param config the deserialization configuration
     * @param isFirstCall whether this is the top-level (root) read call
     * @param targetClass the target class to create
     * @param targetType the target type to create
     * @return the deserialized map entity of type {@code T}, or {@code null} if the JSON text is empty
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if the JSON is invalid
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     */
    @SuppressWarnings("unused")
    protected <T> T readMapEntity(final JsonReader jr, final JsonDeserConfig config, final boolean isFirstCall, final Class<? extends T> targetClass,
            final Type<? extends T> targetType) throws UncheckedIOException, ParsingException, IOException {
        final int firstToken = isFirstCall ? jr.nextToken() : START_BRACE;

        if (isFirstCall) {
            checkNoTextBeforeRoot(jr, firstToken);
        }

        if (firstToken == EOF) {
            if (Strings.isNotEmpty(jr.getText())) {
                throw new ParsingException("Can't parse: " + jr.getText(), firstToken);
            }

            return null;
        }

        MapEntity mapEntity = null;
        boolean colonRead = false;
        boolean valueRead = false;

        for (int token = firstToken == START_BRACE ? jr.nextToken() : firstToken;; token = jr.nextToken()) {
            switch (token) {
                case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:
                    if (mapEntity != null || jr.hasText()) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }
                    break;

                case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:
                    // A quoted entity name. The empty name is legal: EntityId.of("id", 1) / EntityId.create(Map)
                    // and MapEntity("") serialize as {"": {...}} and must read back.
                    if (mapEntity != null) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }

                    mapEntity = new MapEntity(jr.hasText() ? jr.getText() : Strings.EMPTY);

                    break;

                case COLON:
                    if (colonRead) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }
                    if (jr.hasText()) {
                        // unquoted entity name
                        if (mapEntity != null) {
                            throw new ParsingException(getErrorMsg(jr, token), token);
                        }

                        mapEntity = new MapEntity(jr.getText());
                    } else if (mapEntity == null) {
                        throw new ParsingException("Bean name cannot be null or empty", token);
                    }

                    colonRead = true;
                    break;

                case START_BRACE:
                    // Guard against malformed input like "{{...}}" where the entity name was never set:
                    // without this check, mapEntity.set(props) below would NPE instead of raising the
                    // same ParsingException already thrown for a missing name in the branch above.
                    if (mapEntity == null) {
                        throw new ParsingException("Bean name cannot be null or empty", token);
                    } else if (!colonRead || valueRead || jr.hasText()) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }

                    final Map<String, Object> props = readMap(jr, entityPropsConfig(config), propsMapType, false, Map.class, propsMapType, null);

                    mapEntity.set(props);
                    valueRead = true;

                    break;

                case END_BRACE, EOF:

                    if ((firstToken == START_BRACE) == (token != END_BRACE)) {
                        throw new ParsingException("The JSON text should be wrapped or unwrapped with \"[]\" or \"{}\"", token);
                    } else if (jr.hasText() || (mapEntity != null && !valueRead)) {
                        // {"E": 1} (scalar value) or {"E"} (no value): the entity value must be a JSON object.
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }

                    return (T) mapEntity;

                default:
                    throw new ParsingException(getErrorMsg(jr, token), token);
            }
        }
    }

    /**
     * Reads a JSON object into an {@link EntityId}, using its single top-level property name as
     * the entity name and the nested object's properties as the identifier values. Exactly one
     * colon must separate the entity name from that nested object, including for an unwrapped root.
     *
     * @param <T> the type of the target object
     * @param jr the JSON reader positioned at (or before) the opening brace
     * @param config the deserialization configuration
     * @param isFirstCall whether this is the top-level (root) read call
     * @param targetClass the target class to create
     * @param targetType the target type to create
     * @return the deserialized entity id of type {@code T}, or {@code null} if the JSON text is empty
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if the JSON is invalid
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     */
    @SuppressWarnings("unused")
    protected <T> T readEntityId(final JsonReader jr, final JsonDeserConfig config, final boolean isFirstCall, final Class<? extends T> targetClass,
            final Type<? extends T> targetType) throws UncheckedIOException, ParsingException, IOException {
        final int firstToken = isFirstCall ? jr.nextToken() : START_BRACE;

        if (isFirstCall) {
            checkNoTextBeforeRoot(jr, firstToken);
        }

        if (firstToken == EOF) {
            if (Strings.isNotEmpty(jr.getText())) {
                throw new ParsingException("Can't parse: " + jr.getText(), firstToken);
            }

            return null;
        }

        Seid entityId = null;
        boolean colonRead = false;
        boolean valueRead = false;

        for (int token = firstToken == START_BRACE ? jr.nextToken() : firstToken;; token = jr.nextToken()) {
            switch (token) {
                case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:
                    if (entityId != null || jr.hasText()) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }
                    break;

                case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:
                    // A quoted entity name. The empty name is legal: EntityId.of("id", 1) / EntityId.create(Map)
                    // serialize as {"": {"id": 1}} and must read back.
                    if (entityId != null) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }

                    entityId = Seid.of(jr.hasText() ? jr.getText() : Strings.EMPTY);

                    break;

                case COLON:
                    if (colonRead) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }
                    if (jr.hasText()) {
                        // unquoted entity name
                        if (entityId != null) {
                            throw new ParsingException(getErrorMsg(jr, token), token);
                        }

                        entityId = Seid.of(jr.getText());
                    } else if (entityId == null) {
                        throw new ParsingException("Bean name cannot be null or empty", token);
                    }

                    colonRead = true;
                    break;

                case START_BRACE:
                    // Guard against malformed input like "{{...}}" where the entity name was never set:
                    // without this check, entityId.set(props) below would NPE instead of raising the
                    // same ParsingException already thrown for a missing name in the branch above.
                    if (entityId == null) {
                        throw new ParsingException("Bean name cannot be null or empty", token);
                    } else if (!colonRead || valueRead || jr.hasText()) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }

                    final Map<String, Object> props = readMap(jr, entityPropsConfig(config), propsMapType, false, Map.class, propsMapType, null);

                    entityId.set(props);
                    valueRead = true;

                    break;

                case END_BRACE, EOF:

                    if ((firstToken == START_BRACE) == (token != END_BRACE)) {
                        throw new ParsingException("The JSON text should be wrapped or unwrapped with \"[]\" or \"{}\"", token);
                    } else if (jr.hasText() || (entityId != null && !valueRead)) {
                        // {"E": 1} (scalar value) or {"E"} (no value): the id value must be a JSON object.
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }

                    return (T) entityId;

                default:
                    throw new ParsingException(getErrorMsg(jr, token), token);
            }
        }
    }

    private JsonDeserConfig entityPropsConfig(final JsonDeserConfig config) {
        if (config == null || !config.hasSynthesizedMapTypes) {
            return config;
        }
        final JsonDeserConfig copy = config.copy();
        copy.hasSynthesizedMapTypes = false;
        copy.userMapKeyType = null;
        copy.userMapValueType = null;
        copy.setMapKeyType(config.userMapKeyType);
        copy.setMapValueType(config.userMapValueType);
        return copy.setMapKeyType(nestedMapType(strType, copy, true)).setMapValueType(nestedMapType(objType, copy, false));
    }

    /**
     * Reads a JSON object into a {@link Dataset}, supporting both column-oriented and
     * row-oriented serialized layouts with optional column type information.
     * Metadata and column objects require complete values and colon/comma separators.
     *
     * @param <T> the type of the target object
     * @param jr the JSON reader positioned at (or before) the opening brace
     * @param lastToken the token already consumed by the caller, or {@link JsonReader#UNDEFINED} if none
     * @param config the deserialization configuration
     * @param isFirstCall whether this is the top-level (root) read call
     * @param targetClass the target class to create
     * @param targetType the target type to create
     * @return the deserialized dataset of type {@code T}, or {@code null} if the JSON text is empty
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if the JSON is invalid or not a valid dataset structure
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     */
    @SuppressWarnings("unused")
    protected <T> T readDataset(final JsonReader jr, final int lastToken, final JsonDeserConfig config, final boolean isFirstCall,
            final Class<? extends T> targetClass, final Type<? extends T> targetType) throws UncheckedIOException, ParsingException, IOException {

        final int firstToken = isFirstCall ? jr.nextToken() : lastToken;

        if (isFirstCall) {
            checkNoTextBeforeRoot(jr, firstToken);
        }

        if (firstToken == EOF) {
            if (isFirstCall && Strings.isNotEmpty(jr.getText())) {
                throw new ParsingException("Can't parse: " + jr.getText(), firstToken);
            }

            return null;
        }

        Dataset rs = null;

        if (firstToken == START_BRACKET) {
            final Map<String, List<Object>> result = new LinkedHashMap<>();

            int token = jr.nextToken();

            if (jr.hasText()) {
                throw new ParsingException("A row-oriented Dataset JSON array may contain only JSON objects; found a scalar element", token);
            }

            while (token == COMMA) {
                token = jr.nextToken();

                if (jr.hasText()) {
                    throw new ParsingException("A row-oriented Dataset JSON array may contain only JSON objects; found a scalar element", token);
                }
            }

            if (token == START_BRACE) {
                final boolean hasValueTypes = config.hasValueTypes();
                final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(Map.class);
                final boolean readNullToEmpty = config.isReadNullToEmpty();

                final Type<?> keyType = strType;
                Type<?> valueType = objType;
                boolean isKey = true;
                boolean keyComplete = false;
                boolean valueComplete = false;
                String key = null;
                Object value = null;
                int valueCount = 0;
                boolean isBraceEnded = false;

                token = jr.nextToken();

                for (;; token = jr.nextToken()) {
                    switch (token) {
                        case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:
                            // Same structural checks as readMap: without them a missing colon or comma inside a row
                            // was accepted and silently rebound the cell ([{"a":"x" "y"}] read a = "y").
                            if (isKey) {
                                if (keyComplete || jr.hasText()) {
                                    throw new ParsingException("A colon is required after a JSON object key", token);
                                }
                            } else if (valueComplete || jr.hasText()) {
                                throw new ParsingException("A comma is required between JSON object properties", token);
                            }

                            break;

                        case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:
                            if (isKey) {
                                key = (String) readValue(jr, readNullToEmpty, keyType, config);
                                valueType = hasValueTypes ? config.getValueType(key, objType) : objType;
                                keyComplete = true;
                            } else {
                                if (key != null && ignoredClassPropNames != null && ignoredClassPropNames.contains(key)) {
                                    // ignore.
                                } else {
                                    value = readValue(jr, readNullToEmpty, valueType, config);

                                    addDatasetColumnValue(key, value, valueCount, result);
                                }

                                valueComplete = true;
                            }

                            break;

                        case COLON:
                            if (isKey) {
                                isKey = false;
                                valueComplete = false;

                                if (keyComplete) {
                                    if (jr.hasText()) {
                                        throw new ParsingException("A colon is required immediately after a JSON object key", token);
                                    }
                                } else if (jr.hasText()) {
                                    key = (String) readValue(jr, readNullToEmpty, keyType, config);
                                    valueType = hasValueTypes ? config.getValueType(key, objType) : objType;
                                } else {
                                    // {:1} or {"a":1,:2} -- without a key the value was stored under the previous row key
                                    throw new ParsingException("A JSON object key is required before a colon", token);
                                }

                                keyComplete = false;
                            } else {
                                throw new ParsingException(getErrorMsg(jr, token), token);
                            }

                            break;

                        case COMMA:
                            if (isKey) {
                                throw new ParsingException(getErrorMsg(jr, token), token);
                            } else if (!valueComplete && !jr.hasText()) {
                                // {"a":,"b":1} -- rejected like the Map/Bean/List readers do
                                throw new ParsingException("A value is required after a JSON object colon", token);
                            } else if (valueComplete && jr.hasText()) {
                                // {"a":"x" 5,"b":1} -- the stray text overwrote the cell
                                throw new ParsingException("A comma is required between JSON object properties", token);
                            } else {
                                isKey = true;

                                if (jr.hasText()) {
                                    if (key != null && ignoredClassPropNames != null && ignoredClassPropNames.contains(key)) {
                                        // ignore.
                                    } else {
                                        value = readValue(jr, readNullToEmpty, valueType, config);

                                        addDatasetColumnValue(key, value, valueCount, result);
                                    }
                                }
                            }

                            break;

                        case START_BRACE:
                            if (isKey) {
                                throw new ParsingException(getErrorMsg(jr, token), token);
                            } else if (valueComplete || jr.hasText()) {
                                throw new ParsingException("A comma is required between JSON object properties", token);
                            } else {
                                if (key != null && ignoredClassPropNames != null && ignoredClassPropNames.contains(key)) {
                                    readDiscardedNestedValue(jr, defaultJsonDeserConfig, null, null, START_BRACE);
                                } else {
                                    value = readBracedValue(jr, config, valueType);

                                    addDatasetColumnValue(key, value, valueCount, result);
                                }

                                valueComplete = true;
                            }

                            break;

                        case START_BRACKET:
                            if (isKey) {
                                throw new ParsingException(getErrorMsg(jr, token), token);
                            } else if (valueComplete || jr.hasText()) {
                                throw new ParsingException("A comma is required between JSON object properties", token);
                            } else {
                                if (key != null && ignoredClassPropNames != null && ignoredClassPropNames.contains(key)) {
                                    readDiscardedNestedValue(jr, defaultJsonDeserConfig, Strings.isEmpty(key) ? null : config.getPropHandler(key), null,
                                            START_BRACKET);
                                } else {
                                    value = readBracketedValue(jr, config, Strings.isEmpty(key) ? null : config.getPropHandler(key), valueType);

                                    addDatasetColumnValue(key, value, valueCount, result);
                                }

                                valueComplete = true;
                            }

                            break;

                        case END_BRACE:
                            if (isKey && key != null /* check for empty JSON text {} */
                                    || (isKey && key == null && jr.hasText()) /* check for invalid JSON text: {abc} */) {
                                throw new ParsingException(getErrorMsg(jr, token), token);
                            } else if (!isKey && !valueComplete && !jr.hasText()) {
                                // {"a":} -- rejected like the Map/Bean/List readers do
                                throw new ParsingException("A value is required after a JSON object colon", token);
                            } else if (valueComplete && jr.hasText()) {
                                // {"a":"x" 5} -- the stray text overwrote the cell
                                throw new ParsingException("A comma is required between JSON object properties", token);
                            } else {
                                if (jr.hasText()) {
                                    if (key != null && ignoredClassPropNames != null && ignoredClassPropNames.contains(key)) {
                                        // ignore.
                                    } else {
                                        value = readValue(jr, readNullToEmpty, valueType, config);

                                        addDatasetColumnValue(key, value, valueCount, result);
                                    }
                                }
                            }

                            valueCount++;

                            // Pad every column to the ROW COUNT (not the max column size): a row
                            // that omitted a column - or an empty {} row, even a trailing one -
                            // contributes null in that column (addDatasetColumnValue pads new
                            // columns to valueCount on creation for the same reason).
                            for (final List<Object> vc : result.values()) {
                                while (vc.size() < valueCount) {
                                    vc.add(null);
                                }
                            }

                            token = jr.nextToken();

                            // Rows must be comma-separated like the elements of every other array
                            // (readCollection / stream()). A leading, consecutive or trailing comma stays
                            // tolerated, as the empty-element dialect of arrays does.
                            if (token == START_BRACE) {
                                throw new ParsingException("A comma is required between JSON array elements", token);
                            }

                            while (token == COMMA && !jr.hasText()) {
                                token = jr.nextToken();
                            }

                            if (jr.hasText()) {
                                throw new ParsingException("A row-oriented Dataset JSON array may contain only JSON objects; found a scalar element", token);
                            }

                            isKey = true;
                            keyComplete = false;
                            valueComplete = false;
                            // Reset the stale key from the previous row: the END_BRACE guard above
                            // distinguishes an empty row ({}) from a dangling key by key == null,
                            // so a stale key made empty rows throw depending on their position.
                            key = null;
                            value = null;
                            isBraceEnded = true;

                            break;
                        case EOF:
                            throw new ParsingException("The JSON row object is missing its closing brace", token);
                        default:
                            throw new ParsingException(getErrorMsg(jr, token), token);
                    }

                    if (isBraceEnded) {
                        if (token == END_BRACKET) {
                            break;
                        } else if (token == EOF) {
                            throw new ParsingException("The JSON array is missing its closing bracket", token);
                        } else if (token != START_BRACE) {
                            throw new ParsingException(getErrorMsg(jr, token), token);
                        }

                        isBraceEnded = false;
                    }
                }
            } else if (token == EOF) {
                throw new ParsingException("The JSON array is missing its closing bracket", token);
            } else if (token != END_BRACKET) {
                throw new ParsingException(getErrorMsg(jr, token), token);
            }

            try {
                // Every column list in result is freshly created by addDatasetColumnValue and exclusively owned here.
                rs = RowDataset.fromOwnedColumns(new ArrayList<>(result.keySet()), new ArrayList<>(result.values()));
            } catch (final IllegalArgumentException e) {
                throw new ParsingException("Invalid Dataset JSON: " + e.getMessage(), e);
            }

            return (T) rs;
        } else {
            //        String beanName = null;
            //        Class<?> beanClass = null;
            List<String> columnNameList = null;
            Map<String, Integer> columnIndexes = null;
            List<List<Object>> columnList = null;
            Map<String, Object> properties = null;
            boolean isFrozen = false;
            boolean propHandlerUsed = false;

            List<Type<?>> columnTypeList = null;

            String columnName = null;
            Type<?> valueType = defaultValueType;
            boolean isKey = true;
            // 'columns' consumes columnNames/columnTypes while reading, so a later occurrence of either
            // could only be silently ignored; reject it the way readSheet rejects a late rowKeyType.
            boolean columnsRead = false;
            final JsonObjectState objectState = new JsonObjectState();

            for (int token = firstToken == START_BRACE ? jr.nextToken() : firstToken;; token = jr.nextToken()) {
                objectState.accept(jr, token);
                switch (token) {
                    case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:

                        break;

                    case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:

                        if (isKey) {
                            columnName = jr.getText();
                        } else {
                            final Integer order = datasetSheetPropOrder.get(columnName);

                            if (order == null) {
                                throw new ParsingException(getErrorMsg(jr, token), token);
                            }

                            if (order == 6) {
                                // Bug fix: "isFrozen":null reads as a null Boolean; assigning it to the primitive
                                // flag unboxed it (NullPointerException). A null flag now means not frozen.
                                isFrozen = Boolean.TRUE.equals(jr.readValue(boolType));
                            } else {
                                throw new ParsingException(getErrorMsg(jr, token), token);
                            }
                        }

                        break;

                    case COLON:
                        if (isKey) {
                            isKey = false;

                            if (jr.hasText()) {
                                columnName = jr.getText();
                            }
                        } else {
                            throw new ParsingException(getErrorMsg(jr, token), token);
                        }

                        break;

                    case COMMA:
                        if (isKey) {
                            throw new ParsingException(getErrorMsg(jr, token), token);
                        } else {
                            isKey = true;

                            if (jr.hasText()) {
                                final Integer order = datasetSheetPropOrder.get(columnName);

                                if (order == null) {
                                    throw new ParsingException(getErrorMsg(jr, token), token);
                                }

                                if (order == 6) {
                                    // Bug fix: a null "isFrozen" was unboxed (NullPointerException); null = not frozen.
                                    isFrozen = Boolean.TRUE.equals(jr.readValue(boolType));
                                } else {
                                    throw new ParsingException(getErrorMsg(jr, token), token);
                                }
                            }
                        }

                        break;

                    case START_BRACKET:
                        final Integer order = datasetSheetPropOrder.get(columnName);

                        if (order == null) {
                            throw new ParsingException(getErrorMsg(jr, token), token);
                        }

                        switch (order) {
                            case 3:
                                if (columnsRead) {
                                    throw new ParsingException("'" + COLUMN_NAMES + "' must appear before '" + COLUMNS + "' in Dataset JSON", token);
                                }

                                columnNameList = readCollection(jr, jdcForStringElement, null, null, false, List.class, null, null);
                                columnIndexes = null;
                                break;

                            case 4:
                                if (columnsRead) {
                                    throw new ParsingException("'" + COLUMN_TYPES + "' must appear before '" + COLUMNS + "' in Dataset JSON", token);
                                }

                                columnTypeList = readCollection(jr, jdcForTypeElement, null, null, false, List.class, null, null);
                                break;

                            default:
                                throw new ParsingException(getErrorMsg(jr, token), token);
                        }

                        break;

                    case START_BRACE:
                        if (PROPERTIES.equals(columnName)) {
                            properties = readMap(jr, jdcForPropertiesElement, null, false, Map.class, null, null);
                        } else if (COLUMNS.equals(columnName)) {
                            columnName = null;
                            isKey = true;
                            boolean readingColumns = true;
                            final JsonObjectState columnState = new JsonObjectState();

                            do {
                                token = jr.nextToken();
                                columnState.accept(jr, token);

                                switch (token) {
                                    case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:

                                        break;

                                    case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:
                                        if (isKey) {
                                            columnName = jr.getText();
                                        } else {
                                            throw new ParsingException(getErrorMsg(jr, token), token);
                                        }

                                        break;

                                    case COLON:
                                        if (isKey) {
                                            isKey = false;

                                            if (jr.hasText()) {
                                                columnName = jr.getText();
                                            }
                                        } else {
                                            throw new ParsingException(getErrorMsg(jr, token), token);
                                        }

                                        break;

                                    case COMMA:
                                        if (isKey) {
                                            throw new ParsingException(getErrorMsg(jr, token), token);
                                        } else {
                                            isKey = true;

                                            if (jr.hasText()) {
                                                throw new ParsingException(getErrorMsg(jr, token), token);
                                            }
                                        }

                                        break;

                                    case START_BRACKET:
                                        if (columnIndexes == null) {
                                            columnIndexes = firstColumnIndexes(columnNameList);
                                        }

                                        final int index = columnIndexes.getOrDefault(columnName, N.INDEX_NOT_FOUND);

                                        if (index == N.INDEX_NOT_FOUND) {
                                            throw new ParsingException("Column: " + columnName + " is not found column list: " + columnNameList);
                                        }

                                        if (N.notEmpty(columnTypeList) && index >= columnTypeList.size()) {
                                            // an inconsistent document fails like the other structural errors, not with IndexOutOfBoundsException
                                            throw new ParsingException("Invalid Dataset JSON: '" + COLUMN_TYPES + "' has " + columnTypeList.size()
                                                    + " entries, but column: " + columnName + " is at index " + index, token);
                                        }

                                        valueType = N.isEmpty(columnTypeList) ? null : columnTypeList.get(index);

                                        if (valueType == null) {
                                            valueType = defaultValueType;
                                        }

                                        final JsonDeserConfig colConfig = valueType == defaultValueType ? VALIDATE_CONFIG
                                                : (valueType == strType ? jdcForStringElement : JsonDeserConfig.create().setElementType(valueType));
                                        final BiConsumer<? super Collection<Object>, ?> columnPropHandler = Strings.isEmpty(columnName) ? null
                                                : config.getPropHandler(columnName);
                                        if (columnPropHandler != null) {
                                            propHandlerUsed = true;
                                        }
                                        final List<Object> column = readCollection(jr, colConfig, null, columnPropHandler, false, List.class, null, null);

                                        if (columnList == null) {
                                            //noinspection DataFlowIssue
                                            columnList = new ArrayList<>(columnNameList.size());
                                            N.fill(columnList, 0, columnNameList.size(), null);
                                        }

                                        columnList.set(index, column);

                                        break;

                                    case END_BRACE:
                                        if (jr.hasText()) {
                                            // it should not happen.
                                            throw new ParsingException(getErrorMsg(jr, token), token);
                                        }

                                        columnName = null;
                                        // the "columns" value is complete: a ',' (isFrozen / properties may
                                        // follow) or the closing '}' comes next
                                        isKey = false;
                                        readingColumns = false;
                                        columnsRead = true;
                                        break;

                                    default:
                                        throw new ParsingException(getErrorMsg(jr, token), token);
                                }
                            } while (readingColumns);
                        } else {
                            throw new ParsingException(getErrorMsg(jr, token) + ". Key: " + columnName + ",  Value: " + jr.getText(), token);
                        }

                        break;

                    case END_BRACE, EOF:

                        if ((firstToken == START_BRACE) == (token != END_BRACE)) {
                            throw new ParsingException("The JSON text should be wrapped or unwrapped with \"[]\" or \"{}\"", token);
                        } else if ((isKey && columnName != null) || (isKey && jr.hasText())) {
                            throw new ParsingException(getErrorMsg(jr, token), token);
                        } else if (jr.hasText()) {
                            // the last member is an unquoted scalar (only "isFrozen" can be one), e.g. ..., "isFrozen": true}
                            if (!Integer.valueOf(6).equals(datasetSheetPropOrder.get(columnName))) {
                                throw new ParsingException(getErrorMsg(jr, token), token);
                            }

                            // Bug fix: a trailing "isFrozen":null was unboxed (NullPointerException); null = not frozen.
                            isFrozen = Boolean.TRUE.equals(jr.readValue(boolType));
                        }

                        if (columnNameList == null) {
                            columnNameList = new ArrayList<>();
                        }

                        if (columnList == null) {
                            columnList = new ArrayList<>();
                        }

                        // rs = new RowDataset(beanName, beanClass, columnNameList, columnList, properties);
                        try {
                            // Adopt exclusively owned columns without deep-copying unless a custom propHandler saw a column list.
                            rs = propHandlerUsed ? new RowDataset(columnNameList, columnList, properties)
                                    : RowDataset.fromOwnedColumns(columnNameList, columnList, properties);
                        } catch (final IllegalArgumentException e) {
                            // a structurally inconsistent document (column count / length / duplicate names)
                            throw new ParsingException("Invalid Dataset JSON: " + e.getMessage(), e);
                        }

                        if (isFrozen) {
                            rs.freeze();
                        }

                        return (T) rs;

                    default:
                        throw new ParsingException(getErrorMsg(jr, token), token);
                }
            }
        }
    }

    /**
     * Appends one cell value to the column accumulator of a row-oriented Dataset being read, creating the
     * column on first sight and back-filling {@code null} for the rows in which the column was absent. A key
     * repeated inside the same row overwrites the cell (last wins, as for Map and bean targets).
     *
     * @param key the column name
     * @param value the cell value for the current row
     * @param valueCount the number of rows read so far, used to size the back-fill
     * @param output the column-name to column-values accumulator
     */
    @SuppressWarnings("unused")
    private void addDatasetColumnValue(final String key, final Object value, final int valueCount, final Map<String, List<Object>> output) {
        // Value should not be ignored for Dataset column.
        // if (!ignoreNullOrEmpty || (!isNullOrEmptyValue(keyType, key) && !isNullOrEmptyValue(valueType, value))) {
        List<Object> values = output.get(key);

        if (values == null) {
            values = valueCount > 0 ? new ArrayList<>(valueCount == Integer.MAX_VALUE ? valueCount : Math.max(10, valueCount + 1)) : new ArrayList<>();

            if (valueCount > 0) {
                N.fill(values, 0, valueCount, null);
            }

            output.put(key, values);
        }

        // After a completed row every column holds exactly valueCount cells, so a size above that means the
        // current row already wrote this column: overwrite instead of appending a phantom row.
        if (values.size() > valueCount) {
            values.set(values.size() - 1, value);
        } else {
            values.add(value);
        }
    }

    /**
     * Reads a JSON object into a {@link Sheet}, restoring its row keys, column keys, and cell values.
     * Array column names are matched by content to successive occurrences in {@code columnKeySet}; the
     * resulting Sheet retains those parsed key objects and uses identity equality for raw array keys.
     * The column key set must precede the columns and cannot be replaced after they have been read.
     * Metadata and column objects require complete values and colon/comma separators.
     *
     * @param <T> the type of the target object
     * @param jr the JSON reader positioned at (or before) the opening brace
     * @param lastToken the token already consumed by the caller, or {@link JsonReader#UNDEFINED} if none
     * @param config the deserialization configuration
     * @param isFirstCall whether this is the top-level (root) read call
     * @param targetClass the target class to create
     * @param targetType the target type to create
     * @return the deserialized sheet of type {@code T}, or {@code null} if the JSON text is empty
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if the JSON is invalid or not a valid sheet structure
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     */
    @SuppressWarnings({ "unused", "rawtypes" })
    protected <T> T readSheet(final JsonReader jr, final int lastToken, final JsonDeserConfig config, final boolean isFirstCall,
            final Class<? extends T> targetClass, final Type<? extends T> targetType) throws UncheckedIOException, ParsingException, IOException {

        final int firstToken = isFirstCall ? jr.nextToken() : lastToken;

        if (isFirstCall) {
            checkNoTextBeforeRoot(jr, firstToken);
        }

        if (firstToken == EOF) {
            if (isFirstCall && Strings.isNotEmpty(jr.getText())) {
                throw new ParsingException("Can't parse: " + jr.getText(), firstToken);
            }

            return null;
        }

        Sheet sheet = null;

        List<Object> rowKeyList = null;
        List<Object> columnKeyList = null;
        Map<Object, Integer> columnIndexes = null;
        List<List<Object>> columnList = null;

        String rowKeyType = null;
        String columnKeyType = null;
        List<Type<?>> columnTypeList = null;
        boolean columnsRead = false;
        Type<?> rowKeyValueType = strType;
        Type<?> columnKeyValueType = strType;
        Type<?> defaultColumnValueType = defaultValueType;

        if (targetType != null && targetType.parameterTypes().size() == 3) {
            final List<Type<?>> parameterTypes = targetType.parameterTypes();

            if (!parameterTypes.get(0).isObject()) {
                rowKeyValueType = parameterTypes.get(0);
            }

            if (!parameterTypes.get(1).isObject()) {
                columnKeyValueType = parameterTypes.get(1);
            }

            if (!parameterTypes.get(2).isObject()) {
                defaultColumnValueType = parameterTypes.get(2);
            }
        }

        String columnName = null;
        Type<?> valueType = defaultValueType;
        boolean isKey = true;
        boolean isFrozen = false;
        final JsonObjectState objectState = new JsonObjectState();

        for (int token = firstToken == START_BRACE ? jr.nextToken() : firstToken;; token = jr.nextToken()) {
            objectState.accept(jr, token);
            switch (token) {
                case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:

                    break;

                case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:
                    if (isKey) {
                        columnName = jr.getText();
                    } else {
                        final Integer order = datasetSheetPropOrder.get(columnName);

                        if (order == null) {
                            throw new ParsingException(getErrorMsg(jr, token), token);
                        }

                        switch (order) { //NOSONAR
                            case 6:
                                // Bug fix: "isFrozen":null reads as a null Boolean; assigning it to the primitive
                                // flag unboxed it (NullPointerException). A null flag now means not frozen.
                                isFrozen = Boolean.TRUE.equals(jr.readValue(boolType));
                                break;

                            case 10:
                                if (rowKeyList != null) {
                                    throw new ParsingException("'rowKeyType' must appear before 'rowKeySet' in Sheet JSON", token);
                                }

                                rowKeyType = jr.readValue(strType);

                                if (Strings.isNotEmpty(rowKeyType)) {
                                    rowKeyValueType = Type.of(rowKeyType);
                                }

                                break;

                            case 11:
                                if (columnKeyList != null) {
                                    throw new ParsingException("'columnKeyType' must appear before 'columnKeySet' in Sheet JSON", token);
                                }

                                columnKeyType = jr.readValue(strType);

                                if (Strings.isNotEmpty(columnKeyType)) {
                                    columnKeyValueType = Type.of(columnKeyType);
                                }

                                break;

                            default:
                                throw new ParsingException(getErrorMsg(jr, token), token);
                        }
                    }

                    break;

                case COLON:
                    if (isKey) {
                        isKey = false;

                        if (jr.hasText()) {
                            columnName = jr.getText();
                        }
                    } else {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }

                    break;

                case COMMA:
                    if (isKey) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    } else {
                        isKey = true;

                        if (jr.hasText()) {
                            final Integer order = datasetSheetPropOrder.get(columnName);

                            if (order == null) {
                                throw new ParsingException(getErrorMsg(jr, token), token);
                            }

                            switch (order) { //NOSONAR
                                case 6:
                                    // Bug fix: a null "isFrozen" was unboxed (NullPointerException); null = not frozen.
                                    isFrozen = Boolean.TRUE.equals(jr.readValue(boolType));
                                    break;

                                case 10:
                                    if (rowKeyList != null) {
                                        throw new ParsingException("'rowKeyType' must appear before 'rowKeySet' in Sheet JSON", token);
                                    }

                                    rowKeyType = jr.readValue(strType);

                                    if (Strings.isNotEmpty(rowKeyType)) {
                                        rowKeyValueType = Type.of(rowKeyType);
                                    }

                                    break;

                                case 11:
                                    if (columnKeyList != null) {
                                        throw new ParsingException("'columnKeyType' must appear before 'columnKeySet' in Sheet JSON", token);
                                    }

                                    columnKeyType = jr.readValue(strType);

                                    if (Strings.isNotEmpty(columnKeyType)) {
                                        columnKeyValueType = Type.of(columnKeyType);
                                    }

                                    break;

                                default:
                                    throw new ParsingException(getErrorMsg(jr, token), token);
                            }
                        }
                    }

                    break;

                case START_BRACKET:
                    final Integer order = datasetSheetPropOrder.get(columnName);

                    if (order == null) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }

                    switch (order) {
                        case 4:
                            if (columnsRead) {
                                throw new ParsingException("'columnTypes' must appear before 'columns' in Sheet JSON", token);
                            }

                            columnTypeList = readCollection(jr, jdcForTypeElement, null, null, false, List.class, null, null);
                            break;

                        case 8:
                            rowKeyList = readCollection(jr, rowKeyValueType == strType ? jdcForStringElement
                                    : (rowKeyValueType == defaultValueType ? VALIDATE_CONFIG : JsonDeserConfig.create().setElementType(rowKeyValueType)), null,
                                    null, false, List.class, null, null);
                            break;

                        case 9:
                            if (columnsRead) {
                                // Column positions have already been bound to this key order.
                                throw new ParsingException("'columnKeySet' must appear before 'columns' in Sheet JSON", token);
                            }

                            columnKeyList = readCollection(jr, columnKeyValueType == strType ? jdcForStringElement
                                    : (columnKeyValueType == defaultValueType ? VALIDATE_CONFIG : JsonDeserConfig.create().setElementType(columnKeyValueType)),
                                    null, null, false, List.class, null, null);
                            columnIndexes = null;
                            break;

                        default:
                            throw new ParsingException(getErrorMsg(jr, token), token);
                    }

                    break;

                case START_BRACE:
                    if (COLUMNS.equals(columnName)) {
                        // Even an empty columns object has consumed its type metadata.
                        columnsRead = true;
                        columnName = null;
                        isKey = true;
                        boolean readingColumns = true;
                        final JsonObjectState columnState = new JsonObjectState();

                        do {
                            token = jr.nextToken();
                            columnState.accept(jr, token);

                            switch (token) {
                                case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:

                                    break;

                                case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:
                                    if (isKey) {
                                        columnName = jr.getText();
                                    } else {
                                        throw new ParsingException(getErrorMsg(jr, token), token);
                                    }

                                    break;

                                case COLON:
                                    if (isKey) {
                                        isKey = false;

                                        if (jr.hasText()) {
                                            columnName = jr.getText();
                                        }
                                    } else {
                                        throw new ParsingException(getErrorMsg(jr, token), token);
                                    }

                                    break;

                                case COMMA:
                                    if (isKey) {
                                        throw new ParsingException(getErrorMsg(jr, token), token);
                                    } else {
                                        isKey = true;

                                        if (jr.hasText()) {
                                            throw new ParsingException(getErrorMsg(jr, token), token);
                                        }
                                    }

                                    break;

                                case START_BRACKET:
                                    if (columnKeyList == null) {
                                        throw new ParsingException("'columnKeySet' must appear before 'columns' in Sheet JSON");
                                    }

                                    final Object parsedColumnKey;

                                {
                                    Object tmpColumnKey;
                                    try {
                                        tmpColumnKey = columnKeyValueType.valueOf(columnName);
                                    } catch (final Exception e) {
                                        // Built-in temporal/date handlers reject 1..4-char numeric strings as ambiguous ISO dates,
                                        // whereas columnKeySet serialized epoch millis in [-999, 9999] as unquoted JSON numbers.
                                        if (isDateTimeKeyType(columnKeyValueType) && isShortSignedDecimalInteger(columnName)) {
                                            try {
                                                tmpColumnKey = columnKeyValueType.valueOf(Long.valueOf(columnName));
                                            } catch (final Exception e2) {
                                                throw new ParsingException("Column: " + columnName + " can't be parsed as type: " + columnKeyValueType.name(),
                                                        e2);
                                            }
                                        } else {
                                            throw new ParsingException("Column: " + columnName + " can't be parsed as type: " + columnKeyValueType.name(), e);
                                        }
                                    }
                                    parsedColumnKey = tmpColumnKey;
                                }

                                    int index = N.INDEX_NOT_FOUND;

                                    if (canIndexSheetColumnKeys(columnKeyValueType)) {
                                        // String and boxed numeric keys have stable, matching equals/hashCode
                                        // semantics. Other types retain their existing equality comparisons.
                                        if (columnIndexes == null) {
                                            columnIndexes = firstColumnIndexes(columnKeyList);
                                        }

                                        index = columnIndexes.getOrDefault(parsedColumnKey, N.INDEX_NOT_FOUND);
                                    } else if (parsedColumnKey != null && parsedColumnKey.getClass().isArray()) {
                                        // JSON repeats each column key as a property name. Parsing it creates a different
                                        // array, so resolve that wire representation by content while retaining the key
                                        // object from columnKeySet for Sheet's identity-based lookup. Equal-content array
                                        // keys are distinct columns: consume their occurrences in key-set order.
                                        // Only a null slot is unconsumed; an empty or all-null column still claims its key.
                                        for (int i = 0; i < columnKeyList.size(); i++) {
                                            if ((columnList == null || columnList.get(i) == null) && N.deepEquals(columnKeyList.get(i), parsedColumnKey)) {
                                                index = i;
                                                break;
                                            }
                                        }
                                    } else {
                                        index = N.indexOf(columnKeyList, parsedColumnKey);
                                    }

                                    if (index == N.INDEX_NOT_FOUND) {
                                        throw new ParsingException("Column: " + columnName + " is not found column list: " + columnKeyList);
                                    }

                                    if (N.notEmpty(columnTypeList) && index >= columnTypeList.size()) {
                                        // an inconsistent document fails like the other structural errors, not with IndexOutOfBoundsException
                                        throw new ParsingException("Invalid Sheet JSON: '" + COLUMN_TYPES + "' has " + columnTypeList.size()
                                                + " entries, but column: " + columnName + " is at index " + index, token);
                                    }

                                    valueType = N.isEmpty(columnTypeList) ? null : columnTypeList.get(index);

                                    if (valueType == null) {
                                        valueType = defaultColumnValueType;
                                    }

                                    final JsonDeserConfig colConfig = valueType == defaultValueType ? VALIDATE_CONFIG
                                            : (valueType == strType ? jdcForStringElement : JsonDeserConfig.create().setElementType(valueType));
                                    final List<Object> column = readCollection(jr, colConfig, null,
                                            Strings.isEmpty(columnName) ? null : config.getPropHandler(columnName), false, List.class, null, null);

                                    if (columnList == null) {
                                        //noinspection DataFlowIssue
                                        columnList = new ArrayList<>(columnKeyList.size());
                                        N.fill(columnList, 0, columnKeyList.size(), null);
                                    }

                                    columnList.set(index, column);

                                    break;

                                case END_BRACE:
                                    if (jr.hasText()) {
                                        // it should not happen.
                                        throw new ParsingException(getErrorMsg(jr, token), token);
                                    }

                                    columnName = null;
                                    // the "columns" value is complete: a ',' (isFrozen may follow) or '}' comes next
                                    isKey = false;
                                    readingColumns = false;
                                    break;

                                default:
                                    throw new ParsingException(getErrorMsg(jr, token), token);
                            }
                        } while (readingColumns);
                    } else {
                        throw new ParsingException(getErrorMsg(jr, token) + ". Key: " + columnName + ",  Value: " + jr.getText(), token);
                    }

                    break;

                case END_BRACE, EOF:

                    if ((firstToken == START_BRACE) == (token != END_BRACE)) {
                        throw new ParsingException("The JSON text should be wrapped or unwrapped with \"[]\" or \"{}\"", token);
                    } else if ((isKey && columnName != null) || (isKey && jr.hasText())) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    } else if (jr.hasText()) {
                        // the last member is an unquoted scalar, e.g. ..., "isFrozen": true}
                        final Integer lastOrder = datasetSheetPropOrder.get(columnName);

                        if (lastOrder == null) {
                            throw new ParsingException(getErrorMsg(jr, token), token);
                        }

                        switch (lastOrder) { //NOSONAR
                            case 6:
                                // Bug fix: a trailing "isFrozen":null was unboxed (NullPointerException); null = not frozen.
                                isFrozen = Boolean.TRUE.equals(jr.readValue(boolType));
                                break;

                            case 10:
                                if (rowKeyList != null) {
                                    throw new ParsingException("'rowKeyType' must appear before 'rowKeySet' in Sheet JSON", token);
                                }

                                rowKeyType = jr.readValue(strType);
                                // Validate a trailing unquoted "rowKeyType" name just as the in-loop case 10 does
                                // (rowKeyList is guaranteed null here, so no keys remain to convert).
                                if (Strings.isNotEmpty(rowKeyType)) {
                                    Type.of(rowKeyType);
                                }
                                break;

                            case 11:
                                if (columnKeyList != null) {
                                    throw new ParsingException("'columnKeyType' must appear before 'columnKeySet' in Sheet JSON", token);
                                }

                                columnKeyType = jr.readValue(strType);
                                // Validate a trailing unquoted "columnKeyType" name just as the in-loop case 11 does
                                // (columnKeyList is guaranteed null here, so no keys remain to convert).
                                if (Strings.isNotEmpty(columnKeyType)) {
                                    Type.of(columnKeyType);
                                }
                                break;

                            default:
                                throw new ParsingException(getErrorMsg(jr, token), token);
                        }
                    }

                    if (columnsRead && N.notEmpty(columnKeyList) && columnList == null) {
                        throw new ParsingException("Invalid Sheet JSON: 'columns' is empty while 'columnKeySet' has " + columnKeyList.size() + " keys");
                    }

                    if (rowKeyList == null) {
                        rowKeyList = new ArrayList<>();
                    }

                    if (columnList == null) {
                        columnList = new ArrayList<>();
                    }

                    try {
                        sheet = Sheet.columns(rowKeyList, columnKeyList, columnList);
                    } catch (final IllegalArgumentException e) {
                        // a structurally inconsistent document (key set sizes vs. column lengths, null columns)
                        throw new ParsingException("Invalid Sheet JSON: " + e.getMessage(), e);
                    }

                    if (isFrozen) {
                        sheet.freeze();
                    }

                    return (T) sheet;

                default:
                    throw new ParsingException(getErrorMsg(jr, token), token);
            }
        }
    }

    /**
     * Validates the object separators around Dataset/Sheet metadata and column values. Their typed
     * readers consume nested containers themselves, so a container-opening token completes one value
     * here; its matching closing token is handled by the nested reader, not this state.
     */
    private static final class JsonObjectState {
        /** Whether the next token belongs to a property name rather than its value. */
        private boolean readingName = true;
        /** Whether a quoted property name has already ended. */
        private boolean nameComplete;
        /** Whether a quoted scalar or nested container has already completed the value. */
        private boolean valueComplete;
        /** Whether the last separator requires another property instead of an object end. */
        private boolean commaJustRead;

        /** Starts before the first property of an empty or nonempty object. */
        private JsonObjectState() {
        }

        /**
         * Accepts one token from the containing object, before its typed reader processes the payload.
         *
         * @param jr the reader carrying the token's scalar text
         * @param token the current token, excluding the object's opening brace
         * @throws ParsingException if a colon, value, or comma is missing, or text follows a completed value
         */
        private void accept(final JsonReader jr, final int token) throws ParsingException {
            final boolean hasText = jr.hasText();
            switch (token) {
                case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:
                    if ((readingName ? nameComplete : valueComplete) || hasText) {
                        throw new ParsingException("A colon or comma is required between JSON object tokens", token);
                    }
                    break;
                case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:
                    if (readingName) {
                        nameComplete = true;
                        commaJustRead = false;
                    } else {
                        valueComplete = true;
                    }
                    break;
                case COLON:
                    if (!readingName || (nameComplete ? hasText : !hasText)) {
                        throw new ParsingException("A property name must be followed by exactly one colon", token);
                    }
                    readingName = false;
                    nameComplete = false;
                    commaJustRead = false;
                    break;
                case COMMA:
                    if (readingName || (valueComplete ? hasText : !hasText)) {
                        throw new ParsingException("A value and comma are required between JSON object properties", token);
                    }
                    readingName = true;
                    nameComplete = false;
                    valueComplete = false;
                    commaJustRead = true;
                    break;
                case START_BRACE, START_BRACKET:
                    if (readingName || valueComplete || hasText) {
                        throw new ParsingException("A colon or comma is required before a JSON object value", token);
                    }
                    valueComplete = true;
                    break;
                case END_BRACE, EOF:
                    if (readingName ? nameComplete || commaJustRead || hasText : valueComplete ? hasText : !hasText) {
                        throw new ParsingException("A complete property value is required before the end of a JSON object", token);
                    }
                    break;
                default:
                    // The type-specific reader rejects tokens that cannot occur in its object.
                    break;
            }
        }
    }

    /**
     * Reads a bracketed JSON value ({@code [...]}) into an array, collection, dataset, or
     * pair/triple, tracking JSON nesting depth to guard against stack-overflow on hostile input.
     * A map, bean, {@code MapEntity}, {@code EntityId} or {@code Sheet} type has no JSON-array form: such a slot
     * fails exactly as a top-level read of the same array text into that type fails (usually with a
     * {@code ParsingException}), wherever the slot is nested.
     *
     * @param jr the JSON reader positioned after the opening bracket
     * @param config the deserialization configuration
     * @param propHandler an optional handler invoked for each element being added, or {@code null}
     * @param type the target type for the bracketed value
     * @return the deserialized value
     * @throws ParsingException if the JSON nesting depth exceeds the allowed maximum, the JSON is invalid, or
     *         {@code type} is a map, bean, {@code MapEntity}, {@code EntityId} or {@code Sheet} type (a map type with a
     *         non-{@code String} key type may instead report the key conversion failure, as the top-level read does)
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     */
    protected Object readBracketedValue(final JsonReader jr, JsonDeserConfig config, final BiConsumer<? super Collection<Object>, ?> propHandler,
            final Type<?> type) throws ParsingException, UncheckedIOException, IOException {
        enterNesting();
        try {
            if (type.isPrimitiveList()) {
                return readPrimitiveList(jr, false, type);
            }
            if (isSingleValueObjectType(type)) {
                return readSingleValueObject(jr, START_BRACKET, type);
            }
            if (isGenericWrapper(type)) {
                return wrapValue(type, readBracketedValue(jr, tupleSlotConfig(config), propHandler, type.parameterTypes().get(0)));
            }

            if (list2PairTripleConverterMap.containsKey(type.javaType())) {
                return readTupleValue(jr, config, type);
            }

            if (type.parameterTypes().size() == 1) {
                final Type<?> resolvedEleType = nestedElementType(type.parameterTypes().get(0), config);
                config = config.copy();
                config.setElementType(resolvedEleType);
            }

            if (type.isArray()) {
                return readArray(jr, config, type, false, type.javaType(), type, null);
            } else if (type.isCollection()) {
                return readCollection(jr, config, type, propHandler, false, type.javaType(), type, null);
            } else if (type.isDataset()) {
                return readDataset(jr, START_BRACKET, config, false, type.javaType(), type);
            } else if (type.isSerializable() && !type.isObject()) {
                // A scalar slot (Integer, String, enum, ...) fed a JSON array: hand the raw text to
                // type.valueOf so the outcome equals the plain scalar sibling's (e.g. NumberFormatException
                // "[1] is not a valid Integer") instead of an ArrayList smuggled into a typed slot or wrapper.
                return readSingleValueObject(jr, START_BRACKET, type);
            } else if (isBracedOnlyType(type)) {
                // A map, bean, MapEntity, EntityId or Sheet slot fed a JSON array: the generic list fallback below would
                // put an ArrayList into the slot. Its own valueOf reads the raw text exactly as a top-level read of that
                // text does, so the slot fails with the same exception and message as the root and bean-property reads.
                return readSingleValueObject(jr, START_BRACKET, type);
            } else {
                // Tuple targets were dispatched to readTupleValue above, so no list converter can apply here.
                return readCollection(jr, config, type, propHandler, false, List.class, null, null);
            }
        } finally {
            exitNesting();
        }
    }

    private static boolean isGenericWrapper(final Type<?> type) {
        final Class<?> cls = type.javaType();
        return cls == java.util.Optional.class || cls == Optional.class || cls == Nullable.class || cls == Holder.class;
    }

    private static boolean isSingleValueObjectType(final Type<?> type) {
        return type instanceof ObjectType && !type.isObject();
    }

    /** The structured types {@code readBracedValueBody} builds from a JSON object and that have no JSON-array form. */
    private static boolean isBracedOnlyType(final Type<?> type) {
        return type.isBean() || type.isMap() || type.isMapEntity() || type.isEntityId() || Sheet.class.isAssignableFrom(type.javaType());
    }

    /**
     * Hands a detected value handler its original numeric tokens instead of an inferred List/Map.
     *
     * @param jr the JSON reader positioned after the opening delimiter
     * @param opening the opening delimiter token
     * @param type the target value type
     * @return the converted value
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if the value is unterminated, has mismatched delimiters, or exceeds the maximum JSON nesting depth
     */
    private Object readSingleValueObject(final JsonReader jr, final int opening, final Type<?> type) throws UncheckedIOException, ParsingException {
        final StringBuilder text = Objectory.createStringBuilder();
        try {
            text.append(eventChars[opening]);
            final ArrayDeque<Integer> closingTokens = new ArrayDeque<>();
            closingTokens.push(opening == START_BRACKET ? END_BRACKET : END_BRACE);

            while (!closingTokens.isEmpty()) {
                final int token = jr.nextToken(strType);
                if (token == EOF) {
                    throw new ParsingException("Unterminated value for " + type.name(), token);
                } else if (token == START_BRACKET || token == START_BRACE) {
                    // The caller already counted the outer container. Include its enclosing depth when
                    // bounding this iterative capture, and retain that depth during the typed reparse.
                    if (NESTING_DEPTH.get()[0] + closingTokens.size() > MAX_NESTING_DEPTH) {
                        throw new ParsingException("JSON nesting depth exceeded " + MAX_NESTING_DEPTH, token);
                    }
                    closingTokens.push(token == START_BRACKET ? END_BRACKET : END_BRACE);
                } else if (token == END_BRACKET || token == END_BRACE) {
                    if (closingTokens.pop() != token) {
                        throw new ParsingException("Mismatched delimiters in value for " + type.name(), token);
                    }
                }
                // Preserve every bare token and delimiter; re-escape decoded quoted text. The value
                // handler then validates the grammar while parsing with its resolved member metadata.
                appendJsonRawToken(text, jr, token);
            }

            // Number has no String factory (see abstractNumberValue), so its valueOf would report an
            // UnsupportedOperationException instead of the NumberFormatException every other numeric slot gives.
            final String raw = text.toString();
            return type.javaType() == Number.class ? abstractNumberValue(raw) : type.valueOf(raw);
        } finally {
            Objectory.recycle(text);
        }
    }

    /** A copy of {@code config} with the user's global map types restored in place of an enclosing map's synthesized ones. */
    private static JsonDeserConfig userMapTypesConfig(final JsonDeserConfig config) {
        final JsonDeserConfig restored = config.copy();
        restored.setMapKeyType(config.userMapKeyType);
        restored.setMapValueType(config.userMapValueType);
        restored.hasSynthesizedMapTypes = false;
        restored.userMapKeyType = null;
        restored.userMapValueType = null;
        return restored;
    }

    private static JsonDeserConfig tupleSlotConfig(final JsonDeserConfig config) {
        final JsonDeserConfig copy = config.copy().setElementType((Type<?>) null).setMapKeyType((Type<?>) null).setMapValueType((Type<?>) null);
        copy.hasSynthesizedMapTypes = false;
        copy.userMapKeyType = null;
        copy.userMapValueType = null;
        return copy;
    }

    /** Wraps an already typed structural value without a lossy serialization/conversion pass. */
    private static Object wrapValue(final Type<?> type, final Object value) {
        final Class<?> cls = type.javaType();
        if (cls == java.util.Optional.class) {
            return java.util.Optional.ofNullable(value);
        } else if (cls == Optional.class) {
            return Optional.ofNullable(value);
        } else if (cls == Nullable.class) {
            return Nullable.of(value);
        } else {
            return Holder.of(value);
        }
    }

    /** Reads heterogeneous slots with their declared types before any numeric inference.
     * @throws UncheckedIOException if reading the tuple from the character source underlying {@code jr} fails
     * @throws ParsingException if the JSON value does not contain the required tuple elements or has invalid delimiters
     * @throws IOException declared by the {@code read*} helpers it calls, but not thrown by the bundled {@link JsonReader} implementations,
     *         which report read failures as {@code UncheckedIOException}
     */
    private Object readTupleValue(final JsonReader jr, final JsonDeserConfig config, final Type<?> type)
            throws UncheckedIOException, ParsingException, IOException {
        final boolean hasMetadata = type.javaType() == Indexed.class || type.javaType() == Timed.class;
        final List<Type<?>> slotTypes = hasMetadata ? List.of(N.typeOf(Long.class), type.parameterTypes().get(0)) : type.parameterTypes();
        final List<Object> slots = new ArrayList<>(slotTypes.size());
        // An enclosing collection's homogeneous element hint must not leak into tuple slots. The slot config is only
        // needed for nested {...}/[...] slots and the error message only on failure, so both are built on demand.
        JsonDeserConfig slotConfig = null;
        boolean complete = false;

        while (true) {
            final Type<?> slotType = slotTypes.get(Math.min(slots.size(), slotTypes.size() - 1));
            final int token = jr.nextToken(slotType);

            switch (token) {
                case START_DOUBLE_QUOTE, START_SINGLE_QUOTE:
                    if (complete || jr.hasText() || slots.size() == slotTypes.size()) {
                        throw new ParsingException(tupleArityError(type, slotTypes.size()), token);
                    }
                    break;

                case END_DOUBLE_QUOTE, END_SINGLE_QUOTE:
                    if (complete || slots.size() == slotTypes.size()) {
                        throw new ParsingException(tupleArityError(type, slotTypes.size()), token);
                    }
                    if (hasMetadata && slots.isEmpty()) {
                        // getText() builds a new String on every call: read the metadata slot's text once.
                        final String text = jr.getText();

                        // Only a JSON null index/timestamp means zero, as in IndexedType/TimedType.valueOf; the Long parser maps "" to null.
                        if (Strings.isBlank(text)) {
                            throw new NumberFormatException((type.javaType() == Indexed.class ? "Index of " : "Timestamp of ") + type.name()
                                    + " must be an integer, but was: \"" + EscapeUtil.escapeJava(text) + "\"");
                        }
                        // Metadata must retain integer notation even when generic numeric payloads permit coercion.
                        slots.add(slotType.valueOf(text));
                    } else {
                        slots.add(readValue(jr, false, slotType));
                    }
                    complete = true;
                    break;

                case START_BRACE, START_BRACKET:
                    if (complete || jr.hasText() || slots.size() == slotTypes.size()) {
                        throw new ParsingException(tupleArityError(type, slotTypes.size()), token);
                    }
                    if (slotConfig == null) {
                        slotConfig = tupleSlotConfig(config);
                    }

                    slots.add(token == START_BRACE ? readBracedValue(jr, slotConfig, slotType) : readBracketedValue(jr, slotConfig, null, slotType));
                    complete = true;
                    break;

                case COMMA, END_BRACKET:
                    if (complete) {
                        if (jr.hasText()) {
                            throw new ParsingException(tupleArityError(type, slotTypes.size()), token);
                        }
                    } else {
                        if (!jr.hasText() || slots.size() == slotTypes.size()) {
                            throw new ParsingException(tupleArityError(type, slotTypes.size()), token);
                        }
                        // Preserve null slots, including primitive and optional descriptors.
                        if (hasMetadata && slots.isEmpty()) {
                            // getText() builds a new String on every call: the metadata slot is converted from the text it
                            // was checked with. The other slots keep the non-escaping check (the JIT elides that String).
                            final String text = jr.getText();

                            slots.add("null".equals(text) ? null : slotType.valueOf(text));
                        } else {
                            slots.add("null".equals(jr.getText()) ? null : readValue(jr, false, slotType));
                        }
                    }

                    if (token == END_BRACKET) {
                        if (slots.size() != slotTypes.size()) {
                            throw new ParsingException(tupleArityError(type, slotTypes.size()), token);
                        }
                        return list2PairTripleConverterMap.get(type.javaType()).apply(slots, type);
                    }
                    complete = false;
                    break;

                default:
                    throw new ParsingException(tupleArityError(type, slotTypes.size()), token);
            }
        }
    }

    private static String tupleArityError(final Type<?> type, final int slotCount) {
        return "Invalid " + type.name() + " format: expected exactly " + slotCount + " elements";
    }

    /**
     * Maximum nested parsing dispatch budget. Ordinary Map/List roots are not counted; typed wrappers
     * can consume additional steps. A 1,000-step budget could exhaust a default JVM stack before reaching
     * the guard as JIT compilation changed frame sizes. This lower bound leaves more stack headroom,
     * but cannot guarantee safety with arbitrarily little native stack remaining.
     */
    private static final int MAX_NESTING_DEPTH = 256;

    /** Per-thread JSON nesting depth counter (used as a single-element mutable int). */
    private static final ThreadLocal<int[]> NESTING_DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    /**
     * Increments the current thread's JSON nesting depth.
     *
     * @throws ParsingException if the depth would exceed {@code MAX_NESTING_DEPTH}
     */
    private static void enterNesting() throws ParsingException {
        final int[] depth = NESTING_DEPTH.get();
        if (++depth[0] > MAX_NESTING_DEPTH) {
            // Decrement before throwing so a caught exception leaves the counter consistent
            // for any subsequent parse on the same thread.
            depth[0]--;
            throw new ParsingException("JSON nesting depth exceeded " + MAX_NESTING_DEPTH + " (defends against stack-overflow DoS)");
        }
    }

    /**
     * Decrements the current thread's JSON nesting depth. The zeroed primitive counter is reused;
     * it retains no parsed values or configuration.
     */
    private static void exitNesting() {
        --NESTING_DEPTH.get()[0];
    }

    /**
     * Reads a braced JSON value ({@code {...}}) into a bean, map, map entity, entity id,
     * dataset, or sheet, tracking JSON nesting depth to guard against stack-overflow on
     * hostile input. A {@code Map.Entry} slot follows the rules of a top-level read of the same object: an
     * {@code AbstractMap.SimpleEntry} (an {@code ImmutableEntry} for an immutable entry type) is returned, an empty
     * object is {@code null}, and an object with more than one entry is rejected.
     *
     * @param jr the JSON reader positioned after the opening brace
     * @param config the deserialization configuration
     * @param type the target type for the braced value
     * @return the deserialized value
     * @throws ParsingException if the JSON nesting depth exceeds the allowed maximum or the JSON is invalid
     * @throws IllegalArgumentException if {@code type} is a {@code Map.Entry} type and the object has more than one entry
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     */
    protected Object readBracedValue(final JsonReader jr, JsonDeserConfig config, final Type<?> type)
            throws ParsingException, UncheckedIOException, IOException {
        enterNesting();
        try {
            return readBracedValueBody(jr, config, type);
        } finally {
            exitNesting();
        }
    }

    /**
     * Performs the actual dispatch of {@link #readBracedValue(JsonReader, JsonDeserConfig, Type)},
     * without the surrounding nesting-depth bookkeeping.
     *
     * @param jr the JSON reader positioned after the opening brace
     * @param config the deserialization configuration
     * @param type the target type for the braced value
     * @return the deserialized value; a plain {@code Map} when {@code type} is untyped or structured and has no
     *         registered converter; a serializable scalar type (Integer, String, enum, ...) is parsed from the raw
     *         JSON text by its own {@code valueOf}, so a mismatch fails the way the un-wrapped scalar slot fails
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if the braced value is malformed or does not match {@code type}, or the JSON nesting depth exceeds the allowed
     *         maximum
     * @throws IllegalArgumentException if {@code type} is a {@code Map.Entry} type and the object has more than one entry
     * @throws IOException declared by the {@code read*} helper signatures, but not thrown by the bundled {@link JsonReader}
     *         implementations, which report read failures as {@code UncheckedIOException}
     */
    private Object readBracedValueBody(final JsonReader jr, JsonDeserConfig config, final Type<?> type)
            throws UncheckedIOException, ParsingException, IOException {
        if (isSingleValueObjectType(type)) {
            return readSingleValueObject(jr, START_BRACE, type);
        }
        if (isGenericWrapper(type)) {
            return wrapValue(type, readBracedValue(jr, tupleSlotConfig(config), type.parameterTypes().get(0)));
        }

        if (!type.isBean() && type.parameterTypes().size() == 2) {
            final Type<?> origKeyType = config.hasSynthesizedMapTypes ? config.userMapKeyType : config.mapKeyType;
            final Type<?> origValType = config.hasSynthesizedMapTypes ? config.userMapValueType : config.mapValueType;
            final JsonDeserConfig baseConfig = config.copy();
            if (config.hasSynthesizedMapTypes) {
                // Restore original user map types before consulting nestedMapType so an enclosing map's
                // synthesized arguments never bleed into a nested map's open key/value slots.
                baseConfig.setMapKeyType(origKeyType);
                baseConfig.setMapValueType(origValType);
                baseConfig.hasSynthesizedMapTypes = false;
                baseConfig.userMapKeyType = null;
                baseConfig.userMapValueType = null;
            }
            final Type<?> resolvedKeyType = nestedMapType(type.parameterTypes().get(0), baseConfig, true);
            final Type<?> resolvedValType = nestedMapType(type.parameterTypes().get(1), baseConfig, false);
            baseConfig.setMapKeyType(resolvedKeyType);
            baseConfig.setMapValueType(resolvedValType);
            baseConfig.hasSynthesizedMapTypes = true;
            baseConfig.userMapKeyType = origKeyType;
            baseConfig.userMapValueType = origValType;
            config = baseConfig;
        } else if (config.hasSynthesizedMapTypes) {
            // Descending into a bean, open Object, or non-2-parameter braced type: clear enclosing synthesized map types.
            final JsonDeserConfig restored = config.copy();
            restored.setMapKeyType(config.userMapKeyType);
            restored.setMapValueType(config.userMapValueType);
            restored.hasSynthesizedMapTypes = false;
            restored.userMapKeyType = null;
            restored.userMapValueType = null;
            config = restored;
        }

        if (type.isBean()) {
            return readBean(jr, config, false, type.javaType(), type);
        } else if (type.isMap()) {
            return readMap(jr, config, type, false, type.javaType(), type, null);
        } else if (type.isDataset()) {
            return readDataset(jr, START_BRACE, config, false, type.javaType(), type);
        } else if (Sheet.class.isAssignableFrom(type.javaType())) {
            return readSheet(jr, START_BRACE, config, false, type.javaType(), type);
        } else if (type.isMapEntity()) {
            return readMapEntity(jr, config, false, type.javaType(), type);
        } else if (type.isEntityId()) {
            return readEntityId(jr, config, false, type.javaType(), type);
        } else if (type.isCollection() || type.isArray()) {
            // The generic getErrorMsg(jr, START_BRACE) text ends with the (empty) current token text here.
            throw new ParsingException("A JSON object ('{') cannot be read as " + type.name() + ": a JSON array ('[') is expected", START_BRACE);
        } else if (type.isSerializable() && !type.isObject() && (!Map.Entry.class.isAssignableFrom(type.javaType()) || type.javaType() == Pair.class)
                && !map2TargetTypeConverterMap.containsKey(type.javaType())) {
            // A scalar slot fed a JSON object: same treatment as readBracketedValue (raw text -> type.valueOf).
            // Pair implements Map.Entry, but its JSON form is an array like Triple's: the Map.Entry fallback below would
            // put a HashMap$Node into the Pair slot, while the root and bean-property reads reject the object.
            return readSingleValueObject(jr, START_BRACE, type);
        } else {
            final Map<Object, Object> map = readMap(jr, config, type, false, Map.class, null, null);
            final Function<Map<Object, Object>, ?> converter = map2TargetTypeConverterMap.get(type.javaType());

            if (converter == null) {
                if (AbstractMap.SimpleImmutableEntry.class.isAssignableFrom(type.javaType())) {
                    return map2TargetTypeConverterMap.get(AbstractMap.SimpleImmutableEntry.class).apply(map);
                } else if (Map.Entry.class.isAssignableFrom(type.javaType())) {
                    return map2TargetTypeConverterMap.get(Map.Entry.class).apply(map);
                } else {
                    return map;
                }
            } else {
                return converter.apply(map);
            }
        }
    }

    private static <K> Map<K, Integer> firstColumnIndexes(final List<K> keys) {
        final Map<K, Integer> indexes = N.newHashMap(keys == null ? 0 : keys.size());

        if (keys != null) {
            for (int i = 0, size = keys.size(); i < size; i++) {
                // Match indexOf's first occurrence even for a malformed duplicate-key document.
                indexes.putIfAbsent(keys.get(i), i);
            }
        }

        return indexes;
    }

    private static boolean canIndexSheetColumnKeys(final Type<?> type) {
        if (type == strType) {
            return true;
        }

        final Class<?> typeClass = type.getClass();
        return typeClass == ByteType.class || typeClass == ShortType.class || typeClass == IntegerType.class || typeClass == LongType.class
                || typeClass == FloatType.class || typeClass == DoubleType.class;
    }

    /**
     * Reads a scalar JSON value and converts it to the given type, optionally substituting an
     * empty value for {@code null} when {@code nullToEmpty} is {@code true}.
     *
     * <p><b>An unquoted decimal read into an integral target is truncated toward zero</b>, not rejected:
     * {@code [1.50]} into a {@code List<Integer>} yields {@code [1]}, and so does a {@code byte}/{@code short}/
     * {@code long}/{@code BigInteger} slot or a bean's {@code int} property. This is the long-standing contract of
     * this parser - an unquoted number token is parsed once and then <i>converted</i> to the declared target, the
     * same conversion {@code Numbers.convert} performs anywhere else - and it is deliberately <i>not</i> symmetric
     * with the quoted form: {@code ["1.50"]} is handed to {@code Integer}'s own {@code valueOf(String)} and still
     * raises {@code NumberFormatException}. A value the target cannot hold at all is still rejected, as
     * {@code ArithmeticException} from the conversion (e.g. {@code [3000000000.5]} into an {@code int} slot).</p>
     *
     * <p>The one deliberate exception is the metadata slot of {@link Indexed} and {@link Timed}: an index or
     * timestamp must be written in integer notation, so {@code readTupleValue(..)} reads that slot with
     * {@code Type.valueOf(String)} and a fractional token there fails.</p>
     *
     * @param jr the JSON reader positioned at the value token
     * @param nullToEmpty whether a {@code null} value should be replaced with an empty value
     * @param valueType the target type to convert the value to
     * @return the converted value
     */
    protected Object readValue(final JsonReader jr, final boolean nullToEmpty, final Type<?> valueType) {
        return readValueBody(jr, nullToEmpty, valueType, getClass() == JsonParserImpl.class ? null : SUBCLASS_READ_VALUE_CONFIG.get());
    }

    private Object readValue(final JsonReader jr, final boolean nullToEmpty, final Type<?> valueType, final JsonDeserConfig config) {
        if (getClass() != JsonParserImpl.class) {
            final JsonDeserConfig prev = SUBCLASS_READ_VALUE_CONFIG.get();
            SUBCLASS_READ_VALUE_CONFIG.set(config);
            try {
                return readValue(jr, nullToEmpty, valueType);
            } finally {
                if (prev == null) {
                    SUBCLASS_READ_VALUE_CONFIG.remove();
                } else {
                    SUBCLASS_READ_VALUE_CONFIG.set(prev);
                }
            }
        }
        return readValueBody(jr, nullToEmpty, valueType, config);
    }

    private Object readValueBody(final JsonReader jr, final boolean nullToEmpty, final Type<?> valueType, final JsonDeserConfig config) {
        if (valueType.javaType() == Number.class) {
            return readNullToEmpty(valueType, abstractNumberValue(jr.getText()), nullToEmpty, config);
        }

        if (isSingleValueObjectType(valueType)) {
            final String token = jr.getText();

            if (!("null".equals(token) && jr.readValue(objType) == null)) {
                // A cached Double cannot preserve a custom BigDecimal value's scale or precision.
                return readNullToEmpty(valueType, valueType.valueOf(token), nullToEmpty, config);
            }
        }
        if (isGenericWrapper(valueType) && !("null".equals(jr.getText()) && jr.readValue(objType) == null)) {
            // Read the contained type from the original token before wrapping. Converting a
            // cached untyped Number into Optional<BigDecimal>, for example, has already lost scale.
            return readNullToEmpty(valueType, wrapValue(valueType, readValue(jr, false, valueType.parameterTypes().get(0), config)), nullToEmpty, config);
        }

        return readNullToEmpty(valueType, jr.readValue(valueType), nullToEmpty, config);
    }

    /**
     * Reads a scalar JSON value and converts it to the given type, applying the property's
     * custom format (if any) and optionally substituting an empty value for {@code null}.
     *
     * @param jr the JSON reader positioned at the value token
     * @param nullToEmpty whether a {@code null} value should be replaced with an empty value
     * @param propInfo the property metadata supplying an optional custom format, or {@code null}
     * @param valueType the target type to convert the value to
     * @return the converted value
     */
    protected Object readValue(final JsonReader jr, final boolean nullToEmpty, final PropInfo propInfo, final Type<?> valueType) {
        return readValueBody(jr, nullToEmpty, propInfo, valueType, getClass() == JsonParserImpl.class ? null : SUBCLASS_READ_VALUE_CONFIG.get());
    }

    private Object readValue(final JsonReader jr, final boolean nullToEmpty, final PropInfo propInfo, final Type<?> valueType, final JsonDeserConfig config) {
        if (getClass() != JsonParserImpl.class) {
            final JsonDeserConfig prev = SUBCLASS_READ_VALUE_CONFIG.get();
            SUBCLASS_READ_VALUE_CONFIG.set(config);
            try {
                return readValue(jr, nullToEmpty, propInfo, valueType);
            } finally {
                if (prev == null) {
                    SUBCLASS_READ_VALUE_CONFIG.remove();
                } else {
                    SUBCLASS_READ_VALUE_CONFIG.set(prev);
                }
            }
        }
        return readValueBody(jr, nullToEmpty, propInfo, valueType, config);
    }

    private Object readValueBody(final JsonReader jr, final boolean nullToEmpty, final PropInfo propInfo, final Type<?> valueType,
            final JsonDeserConfig config) {
        if (propInfo != null && propInfo.hasFormat) {
            final String str = jr.readValue(strType);
            // Only dateFormat treats empty/"null" text as absent (matching PropInfo.isNullDateText);
            // for primitive long dateFormat properties overridden to a non-primitive target, avoid
            // coercing absent date text to 0L while still honoring nullToEmpty.
            if (propInfo.dateFormat != null && !valueType.isPrimitive() && long.class.equals(propInfo.clazz)
                    && (str == null || str.isEmpty() || "null".equalsIgnoreCase(str))) {
                return readNullToEmpty(valueType, null, nullToEmpty, config);
            }
            return readNullToEmpty(valueType, propInfo.readPropValue(str), nullToEmpty, config);
        }
        return readValue(jr, nullToEmpty, valueType, config);
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation creates a lazy stream that deserializes JSON array elements on-demand,
     * providing memory-efficient processing of large JSON arrays without loading all elements into memory.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "[{\"name\":\"John\",\"age\":30},{\"name\":\"Jane\",\"age\":25}]";
     * JsonDeserConfig config = new JsonDeserConfig();
     *
     * try (Stream<User> users = parser.stream(json, config, Type.of(User.class))) {
     *     users.filter(u -> u.getAge() > 25)
     *          .forEach(System.out::println);
     * }
     * // Stream is automatically closed with try-with-resources
     * }</pre>
     *
     * <p>The JSON root is checked before this method returns. Invalid array elements or later malformed JSON
     * can raise {@link ParsingException}, and an element class that cannot be instantiated
     * {@link IllegalArgumentException} (a collection or map class; constructor failures are unwrapped and converted to runtime exceptions)
     * or {@link UnsupportedOperationException} (a bean class), when the returned stream is consumed.</p>
     *
     * @param <T> the type of elements in the stream
     * @param source the JSON array string to stream; may be {@code null} or empty (returns empty stream)
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param elementType the type of elements to deserialize; must not be {@code null}
     * @return a Stream of deserialized elements; never {@code null}
     * @throws IllegalArgumentException if {@code elementType} is {@code null}, or the element type is unsupported for streaming
     * @throws ParsingException if tokenizing the input prefix fails, non-whitespace text appears before the root array, or the
     *         root is an unquoted scalar such as {@code 123} or the literal {@code null}
     * @throws UnsupportedOperationException if the root is neither a JSON array nor an unquoted scalar: a JSON object, a quoted string,
     *         unbracketed comma-separated elements such as {@code 1, 2}, or a stray closing bracket, colon or comma
     */
    @Override
    public <T> Stream<T> stream(final String source, final JsonDeserConfig config, final Type<? extends T> elementType)
            throws IllegalArgumentException, ParsingException, UnsupportedOperationException {
        checkStreamSupportedType(elementType);

        final JsonDeserConfig configToUse = check(config);

        if (Strings.isEmpty(source) || "[]".equals(source)) {
            return Stream.empty();
        }

        final char[] cbuf = createTokenBuffer(source.length());
        Stream<T> result = null;

        try {
            final JsonReader jr = JsonStringReader.parse(source, cbuf);

            result = this.<T> stream(source, jr, configToUse, elementType).onClose(() -> Objectory.recycle(cbuf));
        } finally {
            if (result == null) {
                Objectory.recycle(cbuf);
            }
        }

        return result;
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation creates a lazy stream from a JSON array file, automatically managing
     * the file reader resource. The file is opened when the stream is created and closed when
     * the stream is closed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File jsonFile = new File("users.json");
     * JsonDeserConfig config = new JsonDeserConfig();
     *
     * try (Stream<User> users = parser.stream(jsonFile, config, Type.of(User.class))) {
     *     long count = users.filter(u -> u.getAge() > 18)
     *                       .count();
     *     System.out.println("Adult users: " + count);
     * }
     * // File is automatically closed when stream is closed
     * }</pre>
     *
     * <p>The JSON root is checked before this method returns. Invalid array elements or later malformed JSON
     * can raise {@link ParsingException}, and an element class that cannot be instantiated
     * {@link IllegalArgumentException} (a collection or map class; constructor failures are unwrapped and converted to runtime exceptions)
     * or {@link UnsupportedOperationException} (a bean class), when the returned stream is consumed. Later source read failures raise
     * {@link UncheckedIOException} from the consuming operation.</p>
     *
     * @param <T> the type of elements in the stream
     * @param source the file containing the JSON array to stream; must not be {@code null}
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param elementType the type of elements to deserialize; must not be {@code null}
     * @return a Stream of deserialized elements; never {@code null}
     * @throws IllegalArgumentException if {@code source} is {@code null}, is a directory, {@code elementType} is {@code null}, or
     *         the element type is unsupported for streaming
     * @throws UncheckedIOException if opening the file or reading the initial JSON token fails
     * @throws ParsingException if tokenizing the input prefix fails, non-whitespace text appears before the root array, or the
     *         root is an unquoted scalar such as {@code 123} or the literal {@code null}
     * @throws UnsupportedOperationException if the root is neither a JSON array nor an unquoted scalar: a JSON object, a quoted string,
     *         unbracketed comma-separated elements such as {@code 1, 2}, or a stray closing bracket, colon or comma
     */
    @Override
    public <T> Stream<T> stream(final File source, final JsonDeserConfig config, final Type<? extends T> elementType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(!source.isDirectory(), "source must not be a directory: %s", source);
        checkStreamSupportedType(elementType);

        Stream<T> result = null;
        Reader reader = null;

        try {
            reader = IOUtil.newFileReader(source);

            result = stream(reader, true, config, elementType);
        } finally {
            if (result == null) {
                IOUtil.closeQuietly(reader);
            }
        }

        return result;
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation creates a lazy stream from a JSON array input stream with configurable
     * resource management. The caller can control whether the input stream should be automatically
     * closed when the stream is closed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * InputStream is = new FileInputStream("users.json");
     * JsonDeserConfig config = new JsonDeserConfig();
     *
     * // Stream will close the input stream when closed
     * try (Stream<User> users = parser.stream(is, true, config, Type.of(User.class))) {
     *     users.limit(10)
     *          .forEach(System.out::println);
     * }
     * // Input stream is automatically closed
     * }</pre>
     *
     * <p>The JSON root is checked before this method returns. Invalid array elements or later malformed JSON
     * can raise {@link ParsingException}, and an element class that cannot be instantiated
     * {@link IllegalArgumentException} (a collection or map class; constructor failures are unwrapped and converted to runtime exceptions)
     * or {@link UnsupportedOperationException} (a bean class), when the returned stream is consumed. Later source read failures raise
     * {@link UncheckedIOException} from the consuming operation.</p>
     *
     * @param <T> the type of elements in the stream
     * @param source the input stream containing the JSON array to stream; must not be {@code null}
     * @param closeInputStreamWhenStreamIsClosed {@code true} to close the input stream when the stream is closed
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param elementType the type of elements to deserialize; must not be {@code null}
     * @return a Stream of deserialized elements; never {@code null}
     * @throws IllegalArgumentException if {@code source} is {@code null}, {@code elementType} is {@code null}, or the element type
     *         is unsupported for streaming
     * @throws UncheckedIOException if reading the initial JSON token fails
     * @throws ParsingException if tokenizing the input prefix fails, non-whitespace text appears before the root array, or the
     *         root is an unquoted scalar such as {@code 123} or the literal {@code null}
     * @throws UnsupportedOperationException if the root is neither a JSON array nor an unquoted scalar: a JSON object, a quoted string,
     *         unbracketed comma-separated elements such as {@code 1, 2}, or a stray closing bracket, colon or comma
     */
    @Override
    public <T> Stream<T> stream(final InputStream source, final boolean closeInputStreamWhenStreamIsClosed, final JsonDeserConfig config,
            final Type<? extends T> elementType) throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException {
        N.checkArgNotNull(source, cs.source);

        // See deserialize(InputStream): JSON is UTF-8 per RFC 8259.
        final Reader reader = IOUtil.newInputStreamReader(source, Charsets.UTF_8); // NOSONAR

        return stream(reader, closeInputStreamWhenStreamIsClosed, config, elementType);
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation creates a lazy stream from a JSON array reader with configurable
     * resource management. The caller can control whether the reader should be automatically
     * closed when the stream is closed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Reader reader = new FileReader("users.json");
     * JsonDeserConfig config = new JsonDeserConfig();
     *
     * // Stream will close the reader when closed
     * try (Stream<User> users = parser.stream(reader, true, config, Type.of(User.class))) {
     *     List<User> topUsers = users.sorted(Comparator.comparing(User::getAge).reversed())
     *                                .limit(5)
     *                                .collect(Collectors.toList());
     * }
     * // Reader is automatically closed
     * }</pre>
     *
     * <p>The JSON root is checked before this method returns. Invalid array elements or later malformed JSON
     * can raise {@link ParsingException}, and an element class that cannot be instantiated
     * {@link IllegalArgumentException} (a collection or map class; constructor failures are unwrapped and converted to runtime exceptions)
     * or {@link UnsupportedOperationException} (a bean class), when the returned stream is consumed. Later source read failures raise
     * {@link UncheckedIOException} from the consuming operation.</p>
     *
     * @param <T> the type of elements in the stream
     * @param source the reader containing the JSON array to stream; must not be {@code null}
     * @param closeReaderWhenStreamIsClosed {@code true} to close the reader when the stream is closed
     * @param config the deserialization configuration to use; may be {@code null} to use default configuration
     * @param elementType the type of elements to deserialize; must not be {@code null}
     * @return a Stream of deserialized elements; never {@code null}
     * @throws IllegalArgumentException if {@code source} is {@code null}, {@code elementType} is {@code null}, or the element type
     *         is unsupported for streaming
     * @throws UncheckedIOException if reading the initial JSON token fails
     * @throws ParsingException if tokenizing the input prefix fails, non-whitespace text appears before the root array, or the
     *         root is an unquoted scalar such as {@code 123} or the literal {@code null}
     * @throws UnsupportedOperationException if the root is neither a JSON array nor an unquoted scalar: a JSON object, a quoted string,
     *         unbracketed comma-separated elements such as {@code 1, 2}, or a stray closing bracket, colon or comma
     */
    @Override
    public <T> Stream<T> stream(final Reader source, final boolean closeReaderWhenStreamIsClosed, final JsonDeserConfig config,
            final Type<? extends T> elementType) throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException {
        N.checkArgNotNull(source, cs.source);

        Stream<T> result = null;
        final char[] rbuf = Objectory.createCharArrayBuffer();
        final char[] cbuf = Objectory.createCharArrayBuffer();

        try {
            // Inside the try: with closeReaderWhenStreamIsClosed the caller handed us the source, so a rejected
            // element type must close it exactly as a rejected root does.
            checkStreamSupportedType(elementType);

            final JsonDeserConfig configToUse = check(config);

            final JsonReader jr = JsonStreamReader.parse(source, rbuf, cbuf);

            result = this.<T> stream(source, jr, configToUse, elementType).onClose(() -> {
                Objectory.recycle(rbuf);
                Objectory.recycle(cbuf);

                if (closeReaderWhenStreamIsClosed) {
                    IOUtil.closeQuietly(source);
                }
            });
        } finally {
            if (result == null) {
                Objectory.recycle(rbuf);
                Objectory.recycle(cbuf);

                if (closeReaderWhenStreamIsClosed) {
                    IOUtil.closeQuietly(source);
                }
            }
        }

        return result;
    }

    /**
     * @throws UncheckedIOException if reading the initial token from the underlying source fails
     * @throws ParsingException if tokenizing the input prefix fails, non-whitespace text appears before the root array, or the
     *         root is an unquoted scalar such as {@code 123} or the literal {@code null}
     * @throws UnsupportedOperationException if the root is neither a JSON array nor an unquoted scalar: a JSON object, a quoted string,
     *         unbracketed comma-separated elements such as {@code 1, 2}, or a stray closing bracket, colon or comma
     */
    private <T> Stream<T> stream(final Object source, final JsonReader jr, final JsonDeserConfig configToUse, final Type<? extends T> elementType)
            throws UncheckedIOException, ParsingException, UnsupportedOperationException {
        final Class<? extends T> elementClass = elementType.javaType();
        final int firstToken = jr.nextToken();

        checkNoTextBeforeRoot(jr, firstToken);

        if (firstToken == EOF) {
            if (jr.hasText()) {
                throw new ParsingException("Only a JSON array can be consumed as a stream", EOF);
            }

            return Stream.empty();
        } else if (firstToken != START_BRACKET) {
            throw new UnsupportedOperationException("Only Collection/Array JSON are supported by stream Methods");
        }

        final boolean ignoreNullOrEmpty = configToUse.isIgnoreNullOrEmpty();
        final boolean readNullToEmpty = configToUse.isReadNullToEmpty();
        final MutableBoolean hasNextFlag = MutableBoolean.of(false);
        final MutableBoolean afterComma = MutableBoolean.of(false);
        // START_BRACKET: positioned at the array start. COMMA: an unquoted scalar/null element is pending (its
        // text travels with the comma token). END_BRACKET: the closing bracket carried a trailing unquoted
        // scalar/null that is still to be read, or has just been read. UNDEFINED: a structured or quoted element was read.
        final MutableInt tokenHolder = MutableInt.of(START_BRACKET);
        // element already read by hasNext (ignoreNullOrEmpty look-ahead)
        final Holder<T> pending = new Holder<>();

        // Positions the reader on the next element; false once the closing bracket has been consumed
        // (verifyEndOfInput runs exactly once, on that call).
        final BooleanSupplier advance = () -> {
            if (tokenHolder.value() == END_BRACKET) {
                // The trailing scalar was read by next(): the array is closed.
                verifyEndOfInput(jr);
                return false;
            }

            if (tokenHolder.value() == START_BRACKET || tokenHolder.value() == COMMA) {
                // At the array start, or right after an empty/scalar element whose separator comma has
                // already been consumed: the next token starts the next element.
                afterComma.setValue(tokenHolder.value() == COMMA);
                tokenHolder.setAndGet(jr.nextToken());
            } else {
                tokenHolder.setAndGet(jr.nextToken());

                if (tokenHolder.value() == COMMA) {
                    if (jr.hasText()) {
                        // [{"a":1} x, {"b":2}]: text between a structured element and its comma, as deserialize rejects it
                        throw new ParsingException("A comma is required between JSON array elements", COMMA);
                    }

                    afterComma.setTrue();
                    tokenHolder.setAndGet(jr.nextToken());
                } else if (tokenHolder.value() == END_BRACKET) {
                    if (jr.hasText()) {
                        // [{"a":1} null]: a scalar directly after a structured element, as deserialize rejects it
                        throw new ParsingException("A comma is required between JSON array elements", END_BRACKET);
                    }

                    verifyEndOfInput(jr);
                    return false;
                } else if (tokenHolder.value() == EOF) {
                    throw new ParsingException("The JSON array is missing its closing bracket", EOF);
                } else {
                    throw new ParsingException("A comma or closing bracket is expected between JSON array elements", tokenHolder.value());
                }
            }

            final int currentToken = tokenHolder.value();
            if (currentToken == END_BRACKET) {
                if (jr.hasText() || afterComma.isTrue()) {
                    // A trailing unquoted scalar/null ([null], [{"a":1},null]) or trailing empty slot ([{"a":1}, ]):
                    // the bracket token carries its text, so it is read by next(); the array is closed on the following call.
                    afterComma.setFalse();
                    return true;
                }

                verifyEndOfInput(jr);
                return false;
            } else if (currentToken == EOF) {
                throw new ParsingException("The JSON array is missing its closing bracket", EOF);
            } else if (currentToken == COLON || currentToken == END_BRACE) {
                throw new ParsingException(getErrorMsg(jr, currentToken), currentToken);
            } else if (currentToken != COMMA && jr.hasText()) {
                // [1 {"a":1}]: unquoted text directly before a structured element, as deserialize rejects it.
                // Only a COMMA token legitimately carries an element's text; readElement would drop it here.
                throw new ParsingException("A comma is required between JSON array elements", currentToken);
            }

            afterComma.setFalse();
            return true;
        };

        final Supplier<T> readElement = () -> {
            final int token = tokenHolder.value();
            // an unquoted scalar/null element: its text is carried by the COMMA or END_BRACKET token
            final boolean scalar = token == COMMA || token == END_BRACKET;
            // a quoted element: the reader is on its opening quote; its text is carried by the closing quote token
            final boolean quoted = token == START_DOUBLE_QUOTE || token == START_SINGLE_QUOTE;

            try {
                if (quoted) {
                    // Read it as the scalar it is, as deserialize does. Handing the opening quote to read(..) made a
                    // Collection/array element reader act as if on '[' and swallow the following elements and the
                    // array's closing bracket (["a","b"] streamed [a, b] as ONE element).
                    final int closingToken = jr.nextToken();

                    if (closingToken != END_DOUBLE_QUOTE && closingToken != END_SINGLE_QUOTE) {
                        throw new ParsingException(getErrorMsg(jr, closingToken), closingToken);
                    }
                }

                @SuppressWarnings("unchecked")
                final T result;
                if (scalar || quoted) {
                    result = (T) readValue(jr, readNullToEmpty, elementType, configToUse);
                } else if (token == START_BRACE) {
                    if (elementType.isCollection() || elementType.isArray()) {
                        throw new ParsingException(getErrorMsg(jr, token), token);
                    }
                    if (elementType.isMap()) {
                        result = (T) readMap(jr, configToUse, null, false, elementClass, elementType, null);
                    } else if (Object.class.equals(elementClass)) {
                        result = (T) readMap(jr, configToUse, null, false, Map.class, null, null);
                    } else {
                        result = (T) readBracedValue(jr, configToUse, elementType);
                    }
                } else if (token == START_BRACKET) {
                    if (elementType.isCollection()) {
                        result = (T) readCollection(jr, configToUse, null, null, false, elementClass, elementType, null);
                    } else if (elementType.isArray()) {
                        result = (T) readArray(jr, configToUse, null, false, elementClass, elementType, null);
                    } else if (Object.class.equals(elementClass)) {
                        result = (T) readCollection(jr, configToUse, null, null, false, List.class, null, null);
                    } else {
                        result = (T) readBracketedValue(jr, configToUse, null, elementType);
                    }
                } else {
                    result = read(source, jr, token, configToUse, false, elementClass, elementType);
                }

                // Neutral value, NOT jr.lastToken(): after an element whose parse consumed exactly
                // one token (e.g. inner "[1]" or "[]"), lastToken() is the inner START_BRACKET,
                // which advance treats as the "positioned at array start" sentinel and then
                // mistakes the separator COMMA for an element - injecting spurious nulls.
                tokenHolder.setAndGet(scalar ? token : UNDEFINED);

                return result;
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
        };

        final BooleanSupplier hasNext = () -> {
            if (hasNextFlag.isTrue()) {
                return true;
            }

            while (advance.getAsBoolean()) {
                if (!ignoreNullOrEmpty) {
                    hasNextFlag.setTrue();
                    return true;
                }

                // ignoreNullOrEmpty: read ahead so null/empty elements are skipped exactly as readCollection does
                final T value = readElement.get();

                if (!isNullOrEmptyValue(elementType, value)) {
                    pending.setValue(value);
                    hasNextFlag.setTrue();
                    return true;
                }
            }

            return false;
        };

        final Supplier<T> next = () -> {
            hasNextFlag.setFalse();

            if (ignoreNullOrEmpty) {
                final T value = pending.value();
                pending.setValue(null);
                return value;
            }

            return readElement.get();
        };

        return Stream.iterate(hasNext, next);
    }

    /**
     * Verifies that the requested stream element type is one the streaming reader can produce.
     *
     * @param elementType the element type requested by the caller
     * @throws IllegalArgumentException if {@code elementType} is {@code null} or is not a
     *         Bean/Map/MapEntity/Collection/array/Dataset/Sheet/EntityId type.
     */
    private void checkStreamSupportedType(final Type<?> elementType) throws IllegalArgumentException {
        N.checkArgNotNull(elementType, cs.elementType);

        switch (elementType.serializationType()) { // NOSONAR
            case ENTITY, MAP, ARRAY, COLLECTION, MAP_ENTITY, DATASET, SHEET, ENTITY_ID:
                break;

            default:
                if (!(elementType.isBean() || elementType.isMap() || elementType.isCollection() || elementType.isArray())) {
                    throw new IllegalArgumentException(
                            "Only Bean/Map/MapEntity/Collection/Array/Dataset/Sheet/EntityId element types are supported by stream methods at present");
                }
        }
    }

    /**
     * Returns the "empty" value for the given type: an empty collection/array, an empty map, an empty
     * String, or - for every other type - the type's default value.
     *
     * @param <T> the target type
     * @param type the type to produce an empty value for
     * @return the empty value, or {@link Type#defaultValue()} when the type has no empty form
     */
    <T> T emptyOrDefault(final Type<? extends T> type) {
        return emptyOrDefault(type, null);
    }

    @SuppressWarnings({ "unchecked" })
    <T> T emptyOrDefault(final Type<? extends T> type, final JsonDeserConfig config) {
        if (type.isArray()) {
            return type.valueOf("[]");
        } else if (type.isCollection()) {
            final Class<?> targetClass = type.javaType();
            final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> collectionCreator = collectionCreatorAndConverter(targetClass, true);
            if (collectionCreator != null) {
                return (T) collectionCreator._2.apply(collectionCreator._1.apply(targetClass));
            }
            return type.valueOf("[]");
        } else if (type.isMap()) {
            final Class<?> targetClass = type.javaType();
            if (Map.class.equals(targetClass)) {
                return (T) newReaderMap(config != null ? config.getMapInstanceType() : HashMap.class);
            } else if (EnumMap.class.isAssignableFrom(targetClass)) {
                final Type<?> declaredKeyType = type.parameterTypes().isEmpty() ? objType : type.parameterTypes().get(0);
                // Fix (review 2026-11-26): a null EnumMap value nested in a map is read with the enclosing map's
                // synthesized config, whose map key type is that enclosing map's key (e.g. TimeUnit), not the user's.
                // Resolve the open key as readBracedValueBody does for a non-null value: from the user's global key
                // type through nestedMapType, so the empty map gets the same key type (or the same "EnumMap requires
                // an enum key type" failure) as a non-null value in that slot.
                final Type<?> configuredKeyType = config == null ? null
                        : config.hasSynthesizedMapTypes ? nestedMapType(declaredKeyType, userMapTypesConfig(config), true) : config.getMapKeyType();
                final Type<?> keyType = !declaredKeyType.isObject() ? declaredKeyType
                        : (configuredKeyType != null && !configuredKeyType.isObject() ? configuredKeyType : defaultKeyType);
                return (T) newEnumMap(targetClass, keyType, JsonDeserConfig.class);
            } else if (com.landawn.abacus.util.ImmutableBiMap.class.isAssignableFrom(targetClass)) {
                return (T) com.landawn.abacus.util.ImmutableBiMap.empty();
            }
            final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = mapCreatorAndConverter(targetClass, config);
            if (creatorAndConverter != null && Map.class.isAssignableFrom(targetClass)) {
                return (T) creatorAndConverter._2.apply(creatorAndConverter._1.apply(targetClass));
            }
            return type.valueOf("{}");
        } else if (type.isCharSequence()) {
            return type.valueOf("");
        } else {
            return type.defaultValue();
        }
    }

    /**
     * Writes the empty JSON form of the given type ({@code []}, <code>{}</code>, {@code ""}) in place of a
     * {@code null} value, falling back to the {@code null} literal for types with no empty form.
     *
     * @param bw the buffered JSON writer
     * @param type the declared type of the value being written
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    private void writeNullToEmpty(final BufferedJsonWriter bw, final Type<?> type) throws IOException {
        if (type.isCollection() || type.isArray()) {
            bw.write("[]");
        } else if (type.isMap()) {
            bw.write("{}");
        } else if (type.isCharSequence()) {
            bw.write("\"\"");
        } else {
            bw.write(NULL_CHAR_ARRAY);
        }
    }

    /**
     * Replaces a {@code null} value with the empty form of the given type when the {@code readNullToEmpty}
     * setting is enabled, honoring {@code config}'s {@code mapInstanceType} when {@code type} is {@code Map}.
     * Types with no empty form (and non-null values) are returned unchanged.
     *
     * @param type the declared type of the value
     * @param value the deserialized value, may be {@code null}
     * @param readNullToEmpty whether {@code null} should be replaced with an empty value
     * @param config the active deserialization configuration, or {@code null} for defaults
     * @return the value, or its empty replacement
     */
    Object readNullToEmpty(final Type<?> type, final Object value, final boolean readNullToEmpty, final JsonDeserConfig config) {
        if (value == null && readNullToEmpty) {
            if (type.isCollection() || type.isArray() || type.isMap() || type.isCharSequence()) {
                return emptyOrDefault(type, config);
            }
        }

        return value;
    }

    private static final Map<Class<?>, Function<Map<Object, Object>, ?>> map2TargetTypeConverterMap = new HashMap<>();

    static {
        // An AbstractMap.SimpleEntry, as MapEntryType.valueOf returns: SimpleEntry slots resolve to that same Map.Entry-typed
        // handler, so the HashMap's own node could not be stored in them. The entry rules are those of the top-level read
        // (MapEntryType/ImmutableMapEntryType.valueOf): an empty object is null and more than one entry is rejected.
        map2TargetTypeConverterMap.put(Map.Entry.class, t -> {
            final Map.Entry<Object, Object> entry = singleEntry(t, "Map.Entry");
            return entry == null ? null : new AbstractMap.SimpleEntry<>(entry);
        });

        map2TargetTypeConverterMap.put(AbstractMap.SimpleEntry.class, map2TargetTypeConverterMap.get(Map.Entry.class));

        // An ImmutableEntry (a SimpleImmutableEntry), as ImmutableMapEntryType.valueOf returns: ImmutableEntry slots resolve to
        // that same SimpleImmutableEntry-typed handler, so a plain SimpleImmutableEntry could not be stored in them.
        map2TargetTypeConverterMap.put(AbstractMap.SimpleImmutableEntry.class, t -> {
            final Map.Entry<Object, Object> entry = singleEntry(t, "Map.ImmutableEntry");
            return entry == null ? null : ImmutableEntry.copyOf(entry);
        });

        map2TargetTypeConverterMap.put(ImmutableEntry.class, map2TargetTypeConverterMap.get(AbstractMap.SimpleImmutableEntry.class));
    }

    /**
     * Returns the only entry of a JSON object read for a {@code Map.Entry} slot.
     *
     * @param map the object's entries
     * @param typeName the entry type name used in the error message
     * @return the entry, or {@code null} for an empty object
     * @throws IllegalArgumentException if the object has more than one entry
     */
    private static Map.Entry<Object, Object> singleEntry(final Map<Object, Object> map, final String typeName) throws IllegalArgumentException {
        if (N.isEmpty(map)) {
            return null;
        }

        if (map.size() != 1) {
            throw new IllegalArgumentException(typeName + " JSON must contain exactly one entry, but got: " + map.size());
        }

        return map.entrySet().iterator().next();
    }

    private static final Map<Class<?>, BiFunction<List<?>, Type<?>, Object>> list2PairTripleConverterMap = new HashMap<>();

    static {
        list2PairTripleConverterMap.put(Indexed.class, (list, type) -> Indexed.of(list.get(1), list.get(0) == null ? 0 : (Long) list.get(0)));
        list2PairTripleConverterMap.put(Timed.class, (list, type) -> Timed.of(list.get(1), list.get(0) == null ? 0 : (Long) list.get(0)));
        list2PairTripleConverterMap.put(Pair.class, (list, eleType) -> {
            return Pair.of(list.get(0), list.get(1));
        });

        list2PairTripleConverterMap.put(Triple.class, (list, eleType) -> {
            return Triple.of(list.get(0), list.get(1), list.get(2));
        });

        list2PairTripleConverterMap.put(Tuple1.class, (list, eleType) -> {
            return Tuple.of(list.get(0));
        });

        list2PairTripleConverterMap.put(Tuple2.class, (list, eleType) -> {
            return Tuple.of(list.get(0), list.get(1));
        });

        list2PairTripleConverterMap.put(Tuple3.class, (list, eleType) -> {
            return Tuple.of(list.get(0), list.get(1), list.get(2));
        });

        list2PairTripleConverterMap.put(Tuple4.class, (list, eleType) -> {
            return Tuple.of(list.get(0), list.get(1), list.get(2), list.get(3));
        });

        list2PairTripleConverterMap.put(Tuple5.class, (list, eleType) -> {
            return Tuple.of(list.get(0), list.get(1), list.get(2), list.get(3), list.get(4));
        });

        list2PairTripleConverterMap.put(Tuple6.class, (list, eleType) -> {
            return Tuple.of(list.get(0), list.get(1), list.get(2), list.get(3), list.get(4), list.get(5));
        });

        list2PairTripleConverterMap.put(Tuple7.class, (list, eleType) -> {
            return Tuple.of(list.get(0), list.get(1), list.get(2), list.get(3), list.get(4), list.get(5), list.get(6));
        });

        list2PairTripleConverterMap.put(Tuple8.class, (list, eleType) -> {
            return Tuple.of(list.get(0), list.get(1), list.get(2), list.get(3), list.get(4), list.get(5), list.get(6), list.get(7));
        });

        list2PairTripleConverterMap.put(Tuple9.class, (list, eleType) -> {
            return Tuple.of(list.get(0), list.get(1), list.get(2), list.get(3), list.get(4), list.get(5), list.get(6), list.get(7), list.get(8));
        });
    }

    /**
     * Builds the message for a {@link ParsingException} raised at an unexpected token, naming the token
     * and appending the reader's current text.
     *
     * @param jr the reader positioned at the offending token
     * @param token the unexpected token
     * @return the error message
     */
    private String getErrorMsg(final JsonReader jr, final int token) {
        switch (token) {
            case START_BRACE:
                return "Error on parsing at '{' with " + jr.getText();

            case END_BRACE:
                return "Error on parsing at '}' with " + jr.getText();

            case START_BRACKET:
                return "Error on parsing at '[' with " + jr.getText();

            case END_BRACKET:
                return "Error on parsing at ']' with " + jr.getText();

            case START_DOUBLE_QUOTE:
                return "Error on parsing at starting '\"' with " + jr.getText();

            case END_DOUBLE_QUOTE:
                return "Error on parsing at ending '\"' with " + jr.getText();

            case START_SINGLE_QUOTE:
                return "Error on parsing at starting ''' with " + jr.getText();

            case END_SINGLE_QUOTE:
                return "Error on parsing at ending ''' with " + jr.getText();

            case COLON:
                return "Error on parsing at ':' with " + jr.getText();

            case COMMA:
                return "Error on parsing at ',' with " + jr.getText();

            default:
                return "Unknown error on event : " + (token == EOF ? "EOF" : String.valueOf((char) token)) + " with " + jr.getText();
        }
    }

    /**
     * Captures the raw JSON text of the container value of a {@code @JsonXmlField(isJsonRawValue = true)}
     * {@code CharSequence} property, whose opening delimiter has already been consumed.
     *
     * <p>The delimiters are tracked on a stack rather than with one counter per delimiter kind, so a payload
     * that closes a {@code [} with a {@code }} is rejected instead of being stored as malformed "raw JSON",
     * and end of input is a failure rather than a terminator - the same rules
     * {@link #readSingleValueObject(JsonReader, int, Type)} applies to the identical capture.</p>
     *
     * @param jr the JSON reader positioned just after the opening delimiter
     * @param opening the opening delimiter token, {@code START_BRACE} or {@code START_BRACKET}
     * @param propName the name of the property being read, for the failure message
     * @return the raw JSON text of the value, opening and closing delimiters included
     * @throws UncheckedIOException if reading from the character source underlying {@code jr} fails
     * @throws ParsingException if the value is unterminated or its delimiters do not match
     */
    private static String readRawJsonValue(final JsonReader jr, final int opening, final String propName) throws UncheckedIOException, ParsingException {
        final StringBuilder sb = Objectory.createStringBuilder();

        try {
            sb.append(eventChars[opening]);

            final ArrayDeque<Integer> closingTokens = new ArrayDeque<>();
            closingTokens.push(opening == START_BRACKET ? END_BRACKET : END_BRACE);

            while (!closingTokens.isEmpty()) {
                final int nextToken = jr.nextToken();

                if (nextToken == EOF) {
                    throw new ParsingException("Unterminated raw JSON value for property: " + propName, nextToken);
                } else if (nextToken == START_BRACKET || nextToken == START_BRACE) {
                    if (NESTING_DEPTH.get()[0] + closingTokens.size() > MAX_NESTING_DEPTH) {
                        throw new ParsingException("JSON nesting depth exceeded " + MAX_NESTING_DEPTH, nextToken);
                    }
                    closingTokens.push(nextToken == START_BRACKET ? END_BRACKET : END_BRACE);
                } else if ((nextToken == END_BRACKET || nextToken == END_BRACE) && closingTokens.pop() != nextToken) {
                    throw new ParsingException("Mismatched delimiters in raw JSON value for property: " + propName, nextToken);
                }

                appendJsonRawToken(sb, jr, nextToken);
            }

            return sb.toString();
        } finally {
            Objectory.recycle(sb);
        }
    }

    /**
     * Reconstructs one JSON token for a raw JSON property or a primitive-list type handler.
     * Quoted string content is re-escaped because {@link JsonReader#getText()} returns the unescaped value.
     *
     * @param sb the buffer receiving the reconstructed fragment
     * @param jr the JSON reader whose current text is the token payload
     * @param token the token just returned by {@link JsonReader#nextToken()}
     */
    private static void appendJsonRawToken(final StringBuilder sb, final JsonReader jr, final int token) {
        if (token == END_DOUBLE_QUOTE) {
            // getText() is already unescaped; re-escape so embedded quotes/newlines stay valid JSON.
            final String text = jr.getText();
            if (Strings.isNotEmpty(text)) {
                sb.append(EscapeUtil.escapeJson(text));
            }
            sb.append(eventChars[token]);
            return;
        }

        if (token == END_SINGLE_QUOTE) {
            final String text = jr.getText();
            if (Strings.isNotEmpty(text)) {
                // Single-quoted JSON-like strings need both quote styles escaped for a safe rewrite.
                sb.append(EscapeUtil.escapeEcmaScript(text));
            }
            sb.append(eventChars[token]);
            return;
        }

        sb.append(jr.getText());

        if (token == EOF) {
            return;
        }

        if (token == COMMA || token == COLON) {
            sb.append(eventChars[token]);
            sb.append(' ');
        } else if (token >= 0 && token < eventChars.length && eventChars[token] != 0) {
            sb.append(eventChars[token]);
        }
    }
}
