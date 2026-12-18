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

import java.io.File;
import java.io.InputStream;
import java.io.Reader;
import java.util.Collection;
import java.util.Map;

import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.stream.Stream;

/**
 * Interface for JSON parsing and serialization operations.
 * This interface extends the base Parser interface and provides additional methods
 * specifically for JSON processing, including streaming support and direct string parsing.
 *
 * <p>Deserializing into an anonymous collection or map class throws {@link IllegalArgumentException} (see
 * {@link com.landawn.abacus.util.N#newInstance(Class) N.newInstance}); use a named class. Factories registered with Suppliers or
 * IntFunctions for such a concrete class are not used here. Serializing such a container, or parsing into an existing instance of it, is unaffected.</p>
 *
 * <p>The JsonParser provides various methods for:</p>
 * <ul>
 *   <li>Deserializing JSON strings, files, streams, and readers into Java objects</li>
 *   <li>Serializing Java objects to JSON format</li>
 *   <li>Streaming large JSON arrays for memory-efficient processing</li>
 *   <li>Customizing serialization and deserialization behavior through configuration</li>
 * </ul>
 *
 * <p>Numeric values requested as {@link java.math.BigDecimal} preserve the input's decimal
 * precision and scale. For integral elements and properties, the parser truncates simple
 * unquoted decimals toward zero. For example, {@code [1.50]} read as {@code List<Integer>}
 * yields {@code [1]}. Quoted values, exponent notation, negative zero and decimals outside
 * the numeric fast path (including mantissas above 2<sup>53</sup>) use the target's text
 * parser, which can reject fractional input with {@link NumberFormatException}.
 * Index and timestamp metadata in {@code Indexed}/{@code Timed} require integer notation.</p>
 *
 * <p>A scalar root (a number, boolean, date, enum, ...) is converted from the whole source text by its type
 * handler. A root text {@code null} that the handler rejects reads as {@code null}, or as the default value of a
 * primitive, {@code Optional} or {@code Nullable} target, as a {@code null} array element does. A handler that reads
 * the text keeps its result, unlike an element: a {@code String} root keeps the text {@code "null"}, an
 * {@code Optional<String>} or {@code Nullable<String>} root holds that text, and a {@code Nullable<Date>} root holds
 * {@code null}, where a {@code null} element yields an empty {@code Optional} or {@code Nullable}. The
 * {@code readNullToEmpty} setting does not change these roots.</p>
 *
 * <p>With the default date format, keys of type {@link javax.xml.datatype.XMLGregorianCalendar} in maps and
 * entries retain the calendar's XML text. A typed map key can read a complete date-time with a four-digit
 * year, an explicit zone and more than nine fractional digits, including keys in JSON embedded in XML.
 * Earlier readers reject these extra digits. Ordinary calendar values retain the nanosecond parsing limit.</p>
 *
 * <p>Typed {@link com.landawn.abacus.util.Sheet} row and column keys also accept this extended text.
 * When calendar keys on one axis produce duplicate labels, the writer uses their XML text for that axis.
 * Otherwise it keeps the configured precision, including epoch milliseconds by default. Non-colliding
 * keys with finer fractions can therefore lose precision, as can cells.</p>
 *
 * <p>Object properties require a value after the colon, including ignored or unknown properties.
 * Use an explicit {@code null} or a quoted empty string when that is the intended value;
 * a missing value is rejected with {@code ParsingException}.</p>
 *
 * <p><b>{@code parse()} vs {@code deserialize()}:</b></p>
 * <p>Both methods convert JSON text into Java objects. They overlap deliberately for {@code String} input:</p>
 * <ul>
 *   <li>{@code parse(String, ...)} — A {@code String}-only convenience surface and an intentional alias of
 *       the inherited {@code deserialize(String, ...)} overloads (same default/config behavior, including
 *       support for unbracketed array-like element sequences). The {@code parseInto(String, ...)} family
 *       additionally offers the populate-existing array/collection/map forms not present on {@code deserialize()}.
 *       Prefer {@code parse()} / {@code parseInto()} when working directly with JSON strings, especially for
 *       populating existing containers.</li>
 *   <li>{@code deserialize()} — Inherited from {@link Parser}, this is the general-purpose deserialization
 *       method that supports multiple input sources: {@code String}, {@code File}, {@code InputStream},
 *       and {@code Reader}. Use {@code deserialize()} when reading from files, streams, or readers.</li>
 *   <li>Range deserialization ({@link #deserialize(String, int, int, Type)} and its overloads) is a
 *       {@code String}-only optimization that lives under the {@code deserialize} name for grouping with the
 *       other {@code deserialize} overloads; there is no corresponding {@code parse(String, int, int, ...)} form.</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * JsonParser parser = ParserFactory.createJsonParser();
 *
 * // Parse JSON string to object
 * Person person = parser.parse("{\"name\":\"John\",\"age\":30}", Person.class);
 *
 * // Parse JSON with configuration
 * JsonDeserConfig config = new JsonDeserConfig()
 *     .setIgnoreUnmatchedProperty(true);
 * Person person2 = parser.parse(jsonString, config, Person.class);
 *
 * // Stream parsing for large JSON arrays
 * try (Stream<Person> stream = parser.stream(largeJsonFile, Type.of(Person.class))) {
 *     stream.filter(p -> p.getAge() > 18)
 *           .forEach(System.out::println);
 * }
 * }</pre>
 *
 * @see JsonSerConfig
 * @see JsonDeserConfig
 * @see ParserFactory
 */
public interface JsonParser extends Parser<JsonSerConfig, JsonDeserConfig> {

    /**
     * Validates a structured JSON document using the same syntax and scalar conversions as
     * {@code deserialize(source, new JsonDeserConfig(), Object.class)}. This is the parser's
     * permissive JSON dialect, not a separate strict-JSON syntax check. The bundled parser
     * discards container contents as it reads them instead of building a complete object graph.
     *
     * @param source the JSON object or array document; null and empty input follow deserialization defaults
     * @throws ParsingException if the document cannot be deserialized or has trailing content
     * @throws UncheckedIOException if a value converter reports an I/O failure
     */
    default void validate(final String source) throws ParsingException, UncheckedIOException {
        deserialize(source, new JsonDeserConfig(), Object.class);
    }

    /**
     * Parses a JSON string into an object of the specified type.
     * This is a convenience method that uses default deserialization configuration.
     *
     * <p>This {@code parse(String, ...)} overload is an intentional {@code String}-convenience alias of the
     * inherited {@link Parser#deserialize(String, Type)}; both produce identical results for {@code String}
     * input. See the class-level documentation for when to prefer {@code parse()} over {@code deserialize()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "{\"name\":\"John\",\"age\":30}";
     * Person person = parser.parse(json, Type.of(Person.class));
     *
     * // For collections
     * String jsonArray = "[{\"id\":1},{\"id\":2}]";
     * List<Item> items = parser.parse(jsonArray, Type.of(new com.landawn.abacus.util.TypeReference<List<Item>>() {}));
     * }</pre>
     *
     * @param <T> the target type parameter
     * @param source the JSON string to parse (may be {@code null} or empty, in which case the target
     *               type's default value, or an empty value, is returned)
     * @param targetType the type of the target object to deserialize into (must not be {@code null})
     * @return an instance of {@code T} parsed from the JSON string; if {@code source} is {@code null} or
     *         empty, the target type's default value (or an empty value) is returned
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws ParsingException if the source contains invalid JSON
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     * @see #parseInto(String, Collection)
     * @see #parseInto(String, Map)
     */
    <T> T parse(String source, Type<? extends T> targetType) throws IllegalArgumentException, ParsingException, UncheckedIOException;

    /**
     * Parses a JSON string into an object of the specified type.
     * This is a convenience method that uses default deserialization configuration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "{\"name\":\"John\",\"age\":30}";
     * Person person = parser.parse(json, Person.class);
     *
     * // For collections
     * String jsonArray = "[{\"id\":1},{\"id\":2}]";
     * List<Map<String, Object>> items = parser.parse(jsonArray, List.class);
     * }</pre>
     *
     * @param <T> the target type parameter
     * @param source the JSON string to parse (may be {@code null} or empty, in which case the target
     *               type's default value, or an empty value, is returned)
     * @param targetType the class of the target object to deserialize into (must not be {@code null})
     * @return an instance of {@code T} parsed from the JSON string; if {@code source} is {@code null} or
     *         empty, the target type's default value (or an empty value) is returned
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws ParsingException if the source contains invalid JSON
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    <T> T parse(String source, Class<? extends T> targetType) throws IllegalArgumentException, ParsingException, UncheckedIOException;

    /**
     * Parses a JSON string into an object of the specified type with custom configuration.
     * The configuration allows control over deserialization behavior such as
     * ignoring unknown properties, handling {@code null} values, and type mappings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true)
     *     .setReadNullToEmpty(true);
     *
     * String json = "{\"name\":\"John\",\"age\":30,\"unknown\":\"value\"}";
     * Person person = parser.parse(json, config, Type.of(Person.class));
     * // "unknown" field will be ignored
     * }</pre>
     *
     * @param <T> the target type parameter
     * @param source the JSON string to parse (may be {@code null} or empty, in which case the target
     *               type's default value, or an empty value, is returned)
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the type of the target object to deserialize into (must not be {@code null})
     * @return an instance of {@code T} parsed from the JSON string; if {@code source} is {@code null} or
     *         empty, the target type's default value (or an empty value) is returned
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws ParsingException if the source contains invalid JSON
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    <T> T parse(String source, JsonDeserConfig config, Type<? extends T> targetType) throws IllegalArgumentException, ParsingException, UncheckedIOException;

    /**
     * Parses a JSON string into an object of the specified type with custom configuration.
     * The configuration allows control over deserialization behavior such as
     * ignoring unknown properties, handling {@code null} values, and type mappings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true)
     *     .setReadNullToEmpty(true);
     *
     * String json = "{\"name\":\"John\",\"age\":30,\"unknown\":\"value\"}";
     * Person person = parser.parse(json, config, Person.class);
     * // "unknown" field will be ignored
     * }</pre>
     *
     * @param <T> the target type parameter
     * @param source the JSON string to parse (may be {@code null} or empty, in which case the target
     *               type's default value, or an empty value, is returned)
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the class of the target object to deserialize into (must not be {@code null})
     * @return an instance of {@code T} parsed from the JSON string; if {@code source} is {@code null} or
     *         empty, the target type's default value (or an empty value) is returned
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws ParsingException if the source contains invalid JSON
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    <T> T parse(String source, JsonDeserConfig config, Class<? extends T> targetType) throws IllegalArgumentException, ParsingException, UncheckedIOException;

    /**
     * Parses a JSON string into an existing array.
     * The array must have room for all retained elements; unused output slots are left unchanged.
     * This method fills the provided array with parsed values from the JSON array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "[1, 2, 3, 4, 5]";
     * Integer[] numbers = new Integer[5];
     * parser.parseInto(json, numbers);
     * // numbers array is now filled with values [1, 2, 3, 4, 5]
     * }</pre>
     *
     * @param source the JSON string to parse (may be {@code null} or empty, in which case the method returns without
     *               modifying {@code output}); accepts an array or the parser's supported unwrapped element sequence
     * @param output the pre-allocated array to populate with parsed values (must not be {@code null})
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws IndexOutOfBoundsException if more parsed elements are retained than the output array can hold
     * @throws ParsingException if the source contains invalid JSON
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    void parseInto(String source, Object[] output) throws IllegalArgumentException, IndexOutOfBoundsException, ParsingException, UncheckedIOException;

    /**
     * Parses a JSON string into an existing array with custom configuration.
     * The array must have room for all retained elements; unused output slots are left unchanged.
     * This method fills the provided array with parsed values from the JSON array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     * String json = "[1, 2, 3]";
     * Integer[] numbers = new Integer[3];
     * parser.parseInto(json, config, numbers);
     * }</pre>
     *
     * @param source the JSON string to parse (may be {@code null} or empty, in which case the method returns without
     *               modifying {@code output}); accepts an array or the parser's supported unwrapped element sequence
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param output the pre-allocated array to populate with parsed values (must not be {@code null})
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws IndexOutOfBoundsException if more parsed elements are retained than the output array can hold
     * @throws ParsingException if the source contains invalid JSON
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    void parseInto(String source, JsonDeserConfig config, Object[] output)
            throws IllegalArgumentException, IndexOutOfBoundsException, ParsingException, UncheckedIOException;

    /**
     * Parses a JSON string into an existing Collection.
     * The parsed elements are added to the collection without clearing existing elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "[\"apple\", \"banana\", \"orange\"]";
     * List<String> fruits = new ArrayList<>();
     * parser.parseInto(json, fruits);
     * // fruits now contains the parsed values added to any existing elements
     * }</pre>
     *
     * @param source the JSON string to parse (may be {@code null} or empty, in which case the method returns without
     *               modifying {@code output}); accepts an array or the parser's supported unwrapped element sequence
     * @param output the Collection to populate with parsed values, must not be {@code null}; existing elements are preserved
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws UnsupportedOperationException if parsing attempts to add an element to a collection that does not support insertion.
     * @throws ParsingException if the source contains invalid JSON
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    void parseInto(String source, Collection<?> output) throws IllegalArgumentException, UnsupportedOperationException, ParsingException, UncheckedIOException;

    /**
     * Parses a JSON string into an existing Collection with custom configuration.
     * The parsed elements are added to the collection without clearing existing elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     * String json = "[\"item1\", \"item2\"]";
     * List<String> items = new ArrayList<>();
     * parser.parseInto(json, config, items);
     * }</pre>
     *
     * @param source the JSON string to parse (may be {@code null} or empty, in which case the method returns without
     *               modifying {@code output}); accepts an array or the parser's supported unwrapped element sequence
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param output the Collection to populate with parsed values, must not be {@code null}; existing elements are preserved
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws UnsupportedOperationException if parsing attempts to add an element to a collection that does not support insertion.
     * @throws ParsingException if the source contains invalid JSON
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    void parseInto(String source, JsonDeserConfig config, Collection<?> output)
            throws IllegalArgumentException, UnsupportedOperationException, ParsingException, UncheckedIOException;

    /**
     * Parses a JSON string into an existing Map.
     * The parsed entries are added to the map without clearing existing entries.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "{\"key1\":\"value1\",\"key2\":\"value2\"}";
     * Map<String, String> map = new HashMap<>();
     * parser.parseInto(json, map);
     * // map now contains the parsed entries added to any existing entries
     * }</pre>
     *
     * @param source the JSON string to parse (may be {@code null} or empty, in which case the method returns
     *               without modifying {@code output}); must contain a JSON object when non-empty
     * @param output the Map to populate with parsed key-value pairs, must not be {@code null}; existing entries with other keys are preserved,
     *        while matching keys are overwritten
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws UnsupportedOperationException if parsing attempts to add an entry to a map that does not support insertion.
     * @throws ParsingException if the source contains invalid JSON
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    void parseInto(String source, Map<?, ?> output) throws IllegalArgumentException, UnsupportedOperationException, ParsingException, UncheckedIOException;

    /**
     * Parses a JSON string into an existing Map with custom configuration.
     * The parsed entries are added to the map without clearing existing entries.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     * String json = "{\"key1\":\"value1\",\"key2\":\"value2\"}";
     * Map<String, String> map = new HashMap<>();
     * parser.parseInto(json, config, map);
     * }</pre>
     *
     * @param source the JSON string to parse (may be {@code null} or empty, in which case the method returns
     *               without modifying {@code output}); must contain a JSON object when non-empty
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param output the Map to populate with parsed key-value pairs, must not be {@code null}; existing entries with other keys are preserved,
     *        while matching keys are overwritten
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws UnsupportedOperationException if parsing attempts to add an entry to a map that does not support insertion.
     * @throws ParsingException if the source contains invalid JSON
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    void parseInto(String source, JsonDeserConfig config, Map<?, ?> output)
            throws IllegalArgumentException, UnsupportedOperationException, ParsingException, UncheckedIOException;

    /**
     * Deserializes a range of a JSON string into an object of the specified type.
     * Useful when the JSON payload is embedded in a larger string. The parser returned by
     * {@link ParserFactory#createJsonParser()} reads structured values without an intermediate substring.
     * Scalar converters receive the selected text as a {@code String}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "prefix{\"name\":\"John\"}suffix";
     * // Deserialize only the JSON object part (indices 6 to 21)
     * Person person = parser.deserialize(json, 6, 21, Type.of(Person.class));
     * }</pre>
     *
     * @param <T> the target type
     * @param source the JSON string containing the data to deserialize (may be {@code null}, treated as length {@code 0} by the default implementation)
     * @param fromIndex the starting index (inclusive) of the JSON content
     * @param toIndex the ending index (exclusive) of the JSON content
     * @param targetType the type of the target object (must not be {@code null})
     * @return an instance of {@code T} deserialized from the JSON string;
     *         an empty value of the target type if the selected range of a non-{@code null} {@code source} is empty; if
     *         {@code source} is {@code null}, the target type's default value, or an empty value when {@code readNullToEmpty} is enabled
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws IndexOutOfBoundsException if the indices are out of bounds or {@code fromIndex > toIndex}
     * @throws ParsingException if the selected range contains invalid JSON
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    <T> T deserialize(String source, int fromIndex, int toIndex, Type<? extends T> targetType)
            throws IllegalArgumentException, IndexOutOfBoundsException, ParsingException, UncheckedIOException;

    /**
     * Deserializes a range of a JSON string into an object of the specified type.
     * Useful when the JSON payload is embedded in a larger string. The parser returned by
     * {@link ParserFactory#createJsonParser()} reads structured values without an intermediate substring.
     * Scalar converters receive the selected text as a {@code String}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "prefix{\"name\":\"John\"}suffix";
     * // Deserialize only the JSON object part (indices 6 to 21)
     * Person person = parser.deserialize(json, 6, 21, Person.class);
     * }</pre>
     *
     * @param <T> the target type
     * @param source the JSON string containing the data to deserialize (may be {@code null}, treated as length {@code 0} by the default implementation)
     * @param fromIndex the starting index (inclusive) of the JSON content
     * @param toIndex the ending index (exclusive) of the JSON content
     * @param targetType the class of the target object (must not be {@code null})
     * @return an instance of {@code T} deserialized from the JSON string;
     *         an empty value of the target type if the selected range of a non-{@code null} {@code source} is empty; if
     *         {@code source} is {@code null}, the target type's default value, or an empty value when {@code readNullToEmpty} is enabled
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws IndexOutOfBoundsException if the indices are out of bounds or {@code fromIndex > toIndex}
     * @throws ParsingException if the selected range contains invalid JSON
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    <T> T deserialize(String source, int fromIndex, int toIndex, Class<? extends T> targetType)
            throws IllegalArgumentException, IndexOutOfBoundsException, ParsingException, UncheckedIOException;

    /**
     * Deserializes a range of a JSON string into an object with custom configuration.
     * Useful when the JSON payload is embedded in a larger string. The parser returned by
     * {@link ParserFactory#createJsonParser()} reads structured values without an intermediate substring.
     * Scalar converters receive the selected text as a {@code String}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     * String json = "prefix{\"name\":\"John\",\"extra\":\"ignored\"}suffix";
     * Person person = parser.deserialize(json, 6, 39, config, Type.of(Person.class));
     * }</pre>
     *
     * @param <T> the target type
     * @param source the JSON string containing the data to deserialize (may be {@code null}, treated as length {@code 0} by the default implementation)
     * @param fromIndex the starting index (inclusive) of the JSON content
     * @param toIndex the ending index (exclusive) of the JSON content
     * @param config the deserialization configuration to control parsing behavior (may be {@code null} for default behavior)
     * @param targetType the type of the target object (must not be {@code null})
     * @return an instance of {@code T} deserialized from the JSON string;
     *         an empty value of the target type if the selected range of a non-{@code null} {@code source} is empty; if
     *         {@code source} is {@code null}, the target type's default value, or an empty value when {@code readNullToEmpty} is enabled
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws IndexOutOfBoundsException if the indices are out of bounds or {@code fromIndex > toIndex}
     * @throws ParsingException if the selected range contains invalid JSON
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    <T> T deserialize(String source, int fromIndex, int toIndex, JsonDeserConfig config, Type<? extends T> targetType)
            throws IllegalArgumentException, IndexOutOfBoundsException, ParsingException, UncheckedIOException;

    /**
     * Deserializes a range of a JSON string into an object with custom configuration.
     * Useful when the JSON payload is embedded in a larger string. The parser returned by
     * {@link ParserFactory#createJsonParser()} reads structured values without an intermediate substring.
     * Scalar converters receive the selected text as a {@code String}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     * String json = "prefix{\"name\":\"John\",\"extra\":\"ignored\"}suffix";
     * Person person = parser.deserialize(json, 6, 39, config, Person.class);
     * }</pre>
     *
     * @param <T> the target type
     * @param source the JSON string containing the data to deserialize (may be {@code null}, treated as length {@code 0} by the default implementation)
     * @param fromIndex the starting index (inclusive) of the JSON content
     * @param toIndex the ending index (exclusive) of the JSON content
     * @param config the deserialization configuration to control parsing behavior (may be {@code null} for default behavior)
     * @param targetType the class of the target object (must not be {@code null})
     * @return an instance of {@code T} deserialized from the JSON string;
     *         an empty value of the target type if the selected range of a non-{@code null} {@code source} is empty; if
     *         {@code source} is {@code null}, the target type's default value, or an empty value when {@code readNullToEmpty} is enabled
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws IndexOutOfBoundsException if the indices are out of bounds or {@code fromIndex > toIndex}
     * @throws ParsingException if the selected range contains invalid JSON
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    <T> T deserialize(String source, int fromIndex, int toIndex, JsonDeserConfig config, Class<? extends T> targetType)
            throws IllegalArgumentException, IndexOutOfBoundsException, ParsingException, UncheckedIOException;

    /**
     * Creates a stream for parsing JSON array elements lazily from a JSON string.
     * The stream should be closed after use to free resources.
     *
     * <p>The bundled parser reads large strings in chunks and parses elements on demand.
     * Closing the stream releases its reference to the source, including after an early exit.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "[{\"id\":1},{\"id\":2},{\"id\":3}]";
     * try (Stream<MyObject> stream = parser.stream(json, Type.of(MyObject.class))) {
     *     stream.filter(obj -> obj.getId() > 1)
     *           .forEach(obj -> processObject(obj));
     * }
     * }</pre>
     *
     * @param <T> the element type parameter
     * @param source the JSON string containing a JSON array (may be {@code null} or empty, in which case
     *               an empty stream is returned)
     * @param elementType the type of array elements. Only Bean/Map/MapEntity/Collection/Array/Dataset/Sheet/EntityId element types are supported.
     * @return a {@code Stream} of parsed elements that must be closed after use; never {@code null}
     * @throws IllegalArgumentException if {@code elementType} is null or unsupported for streaming.
     * @throws ParsingException if the source is an unquoted scalar such as {@code 123} or {@code null} instead of a JSON array (also when other
     *         text follows it without a comma), or invalid text precedes the root array; malformed later elements fail while consuming the
     *         returned stream.
     * @throws UnsupportedOperationException if the root of the source is neither a JSON array nor an unquoted scalar: a JSON object, a quoted
     *         string, unbracketed comma-separated elements such as {@code 1, 2}, or a stray closing bracket, colon or comma
     */
    <T> Stream<T> stream(String source, Type<? extends T> elementType) throws IllegalArgumentException, ParsingException, UnsupportedOperationException;

    /**
     * Creates a stream for parsing JSON array elements lazily with custom configuration from a JSON string.
     * The stream should be closed after use to free resources.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     * String json = "[{\"id\":1,\"extra\":\"data\"},{\"id\":2}]";
     * try (Stream<MyObject> stream = parser.stream(json, config, Type.of(MyObject.class))) {
     *     stream.forEach(obj -> process(obj));
     * }
     * }</pre>
     *
     * @param <T> the element type parameter
     * @param source the JSON string containing a JSON array (may be {@code null} or empty, in which case
     *               an empty stream is returned)
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param elementType the type of array elements. Only Bean/Map/MapEntity/Collection/Array/Dataset/Sheet/EntityId element types are supported.
     * @return a {@code Stream} of parsed elements that must be closed after use; never {@code null}
     * @throws IllegalArgumentException if {@code elementType} is null or unsupported for streaming.
     * @throws ParsingException if the source is an unquoted scalar such as {@code 123} or {@code null} instead of a JSON array (also when other
     *         text follows it without a comma), or invalid text precedes the root array; malformed later elements fail while consuming the
     *         returned stream.
     * @throws UnsupportedOperationException if the root of the source is neither a JSON array nor an unquoted scalar: a JSON object, a quoted
     *         string, unbracketed comma-separated elements such as {@code 1, 2}, or a stray closing bracket, colon or comma
     */
    <T> Stream<T> stream(String source, JsonDeserConfig config, Type<? extends T> elementType)
            throws IllegalArgumentException, ParsingException, UnsupportedOperationException;

    /**
     * Creates a stream for parsing JSON array elements from a file.
     * The stream should be closed after use to free resources and close the underlying file handle.
     *
     * <p>This method is ideal for processing large JSON files containing arrays
     * without loading the entire file into memory. Elements are parsed lazily as consumed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File jsonFile = new File("data.json");
     * try (Stream<Person> stream = parser.stream(jsonFile, Type.of(Person.class))) {
     *     long count = stream.filter(p -> p.getAge() > 21).count();
     *     System.out.println("Adults: " + count);
     * }
     * }</pre>
     *
     * @param <T> the element type parameter
     * @param source the JSON file containing a JSON array, must exist and be readable
     * @param elementType the type of array elements. Only Bean/Map/MapEntity/Collection/Array/Dataset/Sheet/EntityId element types are supported.
     * @return a {@code Stream} of parsed elements that must be closed after use; never {@code null}
     * @throws IllegalArgumentException if {@code source} is null or a directory that cannot be opened, or {@code elementType} is null or unsupported for streaming.
     * @throws UncheckedIOException if opening or initially reading the source fails; later read failures are raised while consuming the returned stream.
     * @throws ParsingException if the source is an unquoted scalar such as {@code 123} or {@code null} instead of a JSON array (also when other
     *         text follows it without a comma), or invalid text precedes the root array; malformed later elements fail while consuming the
     *         returned stream.
     * @throws UnsupportedOperationException if the root of the file content is neither a JSON array nor an unquoted scalar: a JSON object, a quoted
     *         string, unbracketed comma-separated elements such as {@code 1, 2}, or a stray closing bracket, colon or comma
     */
    <T> Stream<T> stream(File source, Type<? extends T> elementType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException;

    /**
     * Creates a stream for parsing JSON array elements from a file with custom configuration.
     * The stream should be closed after use to free resources and close the underlying file handle.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     * File jsonFile = new File("data.json");
     * try (Stream<Person> stream = parser.stream(jsonFile, config, Type.of(Person.class))) {
     *     stream.forEach(person -> process(person));
     * }
     * }</pre>
     *
     * @param <T> the element type parameter
     * @param source the JSON file containing a JSON array, must exist and be readable
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param elementType the type of array elements. Only Bean/Map/MapEntity/Collection/Array/Dataset/Sheet/EntityId element types are supported.
     * @return a {@code Stream} of parsed elements that must be closed after use; never {@code null}
     * @throws IllegalArgumentException if {@code source} is null or a directory that cannot be opened, or {@code elementType} is null or unsupported for streaming.
     * @throws UncheckedIOException if opening or initially reading the source fails; later read failures are raised while consuming the returned stream.
     * @throws ParsingException if the source is an unquoted scalar such as {@code 123} or {@code null} instead of a JSON array (also when other
     *         text follows it without a comma), or invalid text precedes the root array; malformed later elements fail while consuming the
     *         returned stream.
     * @throws UnsupportedOperationException if the root of the file content is neither a JSON array nor an unquoted scalar: a JSON object, a quoted
     *         string, unbracketed comma-separated elements such as {@code 1, 2}, or a stray closing bracket, colon or comma
     */
    <T> Stream<T> stream(File source, JsonDeserConfig config, Type<? extends T> elementType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException;

    /**
     * Creates a stream for parsing JSON array elements from an InputStream.
     * Input is decoded as UTF-8. If {@code closeInputStreamWhenStreamIsClosed} is true, the parser closes
     * the input stream when the returned stream closes or setup fails. Otherwise the caller
     * retains ownership. The parser may read ahead of the last element consumed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("data.json");
     *      Stream<Item> stream = parser.stream(is, false, Type.of(Item.class))) {
     *     stream.limit(100)
     *           .forEach(item -> process(item));
     * }
     * // The try-with-resources block closes both resources.
     * }</pre>
     *
     * @param <T> the element type parameter
     * @param source the input stream containing a JSON array, must not be {@code null}
     * @param closeInputStreamWhenStreamIsClosed if {@code true}, the input stream will be closed when the returned stream is closed
     * @param elementType the type of array elements. Only Bean/Map/MapEntity/Collection/Array/Dataset/Sheet/EntityId element types are supported.
     * @return a {@code Stream} of parsed elements that must be closed after use; never {@code null}
     * @throws IllegalArgumentException if {@code source} is null, or {@code elementType} is null or unsupported for streaming.
     * @throws UncheckedIOException if opening or initially reading the source fails; later read failures are raised
     *         while consuming the returned stream.
     * @throws ParsingException if the source is an unquoted scalar such as {@code 123} or {@code null} instead of a JSON array (also when other
     *         text follows it without a comma), or invalid text precedes the root array; malformed later elements fail while consuming the
     *         returned stream.
     * @throws UnsupportedOperationException if the root of the source content is neither a JSON array nor an unquoted scalar: a JSON object, a quoted
     *         string, unbracketed comma-separated elements such as {@code 1, 2}, or a stray closing bracket, colon or comma
     */
    <T> Stream<T> stream(InputStream source, boolean closeInputStreamWhenStreamIsClosed, Type<? extends T> elementType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException;

    /**
     * Creates a stream for parsing JSON array elements from an InputStream with custom configuration.
     * Input is decoded as UTF-8. If {@code closeInputStreamWhenStreamIsClosed} is true, the parser closes
     * the input stream when the returned stream closes or setup fails. Otherwise the caller
     * retains ownership. The parser may read ahead of the last element consumed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     * try (InputStream is = new FileInputStream("data.json");
     *      Stream<Item> stream = parser.stream(is, false, config, Type.of(Item.class))) {
     *     stream.forEach(item -> process(item));
     * }
     * }</pre>
     *
     * @param <T> the element type parameter
     * @param source the input stream containing a JSON array, must not be {@code null}
     * @param closeInputStreamWhenStreamIsClosed if {@code true}, the input stream will be closed when the returned stream is closed
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param elementType the type of array elements. Only Bean/Map/MapEntity/Collection/Array/Dataset/Sheet/EntityId element types are supported.
     * @return a {@code Stream} of parsed elements that must be closed after use; never {@code null}
     * @throws IllegalArgumentException if {@code source} is null, or {@code elementType} is null or unsupported for streaming.
     * @throws UncheckedIOException if opening or initially reading the source fails; later read failures are raised
     *         while consuming the returned stream.
     * @throws ParsingException if the source is an unquoted scalar such as {@code 123} or {@code null} instead of a JSON array (also when other
     *         text follows it without a comma), or invalid text precedes the root array; malformed later elements fail while consuming the
     *         returned stream.
     * @throws UnsupportedOperationException if the root of the source content is neither a JSON array nor an unquoted scalar: a JSON object, a quoted
     *         string, unbracketed comma-separated elements such as {@code 1, 2}, or a stray closing bracket, colon or comma
     */
    <T> Stream<T> stream(InputStream source, boolean closeInputStreamWhenStreamIsClosed, JsonDeserConfig config, Type<? extends T> elementType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException;

    /**
     * Creates a stream for parsing JSON array elements from a Reader.
     * If {@code closeReaderWhenStreamIsClosed} is true, the parser closes
     * the reader when the returned stream closes or setup fails. Otherwise the caller
     * retains ownership. The parser may read ahead of the last element consumed.
     * Two consecutive zero-length reads fail with {@link ParsingException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("data.json", StandardCharsets.UTF_8);
     *      Stream<Product> stream = parser.stream(reader, false, Type.of(Product.class))) {
     *     Map<String, List<Product>> grouped = stream
     *         .collect(java.util.stream.Collectors.groupingBy(Product::getCategory));
     * }
     * // The try-with-resources block closes both resources.
     * }</pre>
     *
     * @param <T> the element type parameter
     * @param source the reader containing a JSON array, must not be {@code null}
     * @param closeReaderWhenStreamIsClosed if {@code true}, the reader will be closed when the returned stream is closed
     * @param elementType the type of array elements. Only Bean/Map/MapEntity/Collection/Array/Dataset/Sheet/EntityId element types are supported.
     * @return a {@code Stream} of parsed elements that must be closed after use; never {@code null}
     * @throws IllegalArgumentException if {@code source} is null, or {@code elementType} is null or unsupported for streaming.
     * @throws UncheckedIOException if opening or initially reading the source fails; later read failures are raised
     *         while consuming the returned stream.
     * @throws ParsingException if the source is an unquoted scalar such as {@code 123} or {@code null} instead of a JSON array (also when other
     *         text follows it without a comma), or invalid text precedes the root array; malformed later elements fail while consuming the
     *         returned stream.
     * @throws UnsupportedOperationException if the root of the source content is neither a JSON array nor an unquoted scalar: a JSON object, a quoted
     *         string, unbracketed comma-separated elements such as {@code 1, 2}, or a stray closing bracket, colon or comma
     */
    <T> Stream<T> stream(Reader source, boolean closeReaderWhenStreamIsClosed, Type<? extends T> elementType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException;

    /**
     * Creates a stream for parsing JSON array elements from a Reader with custom configuration.
     * If {@code closeReaderWhenStreamIsClosed} is true, the parser closes
     * the reader when the returned stream closes or setup fails. Otherwise the caller
     * retains ownership. The parser may read ahead of the last element consumed.
     * Two consecutive zero-length reads fail with {@link ParsingException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     * try (Reader reader = new FileReader("data.json", StandardCharsets.UTF_8);
     *      Stream<Product> stream = parser.stream(reader, false, config, Type.of(Product.class))) {
     *      stream.forEach(product -> process(product));
     * }
     * }</pre>
     *
     * @param <T> the element type parameter
     * @param source the reader containing a JSON array, must not be {@code null}
     * @param closeReaderWhenStreamIsClosed if {@code true}, the reader will be closed when the returned stream is closed
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param elementType the type of array elements. Only Bean/Map/MapEntity/Collection/Array/Dataset/Sheet/EntityId element types are supported.
     * @return a {@code Stream} of parsed elements that must be closed after use; never {@code null}
     * @throws IllegalArgumentException if {@code source} is null, or {@code elementType} is null or unsupported for streaming.
     * @throws UncheckedIOException if opening or initially reading the source fails; later read failures are raised
     *         while consuming the returned stream.
     * @throws ParsingException if the source is an unquoted scalar such as {@code 123} or {@code null} instead of a JSON array (also when other
     *         text follows it without a comma), or invalid text precedes the root array; malformed later elements fail while consuming the
     *         returned stream.
     * @throws UnsupportedOperationException if the root of the source content is neither a JSON array nor an unquoted scalar: a JSON object, a quoted
     *         string, unbracketed comma-separated elements such as {@code 1, 2}, or a stray closing bracket, colon or comma
     */
    <T> Stream<T> stream(Reader source, boolean closeReaderWhenStreamIsClosed, JsonDeserConfig config, Type<? extends T> elementType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException;
}
