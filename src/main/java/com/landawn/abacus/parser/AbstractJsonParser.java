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
import com.landawn.abacus.type.TypeFactory;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.stream.Stream;

/**
 * Abstract base class providing common functionality for JSON parser implementations.
 * This class extends {@link AbstractParser} and implements the {@link JsonParser} interface,
 * serving as the foundation for concrete JSON parsing implementations.
 *
 * <p>This class provides:</p>
 * <ul>
 *   <li>Common constants for JSON syntax characters (braces, brackets, quotation marks)</li>
 *   <li>Default type definitions for objects, strings, and booleans</li>
 *   <li>Default serialization and deserialization configurations</li>
 *   <li>Implementation of {@link JsonParser} methods with configuration support</li>
 * </ul>
 *
 * <p>Subclasses should focus on the specific parsing algorithms while leveraging
 * these common utilities and configurations for consistent JSON processing behavior.</p>
 *
 * @see JsonParser
 * @see AbstractParser
 * @see JsonSerConfig
 * @see JsonDeserConfig
 */
abstract class AbstractJsonParser extends AbstractParser<JsonSerConfig, JsonDeserConfig> implements JsonParser {

    /** Opening brace <code>&#123;</code>, which starts a JSON object. */
    protected static final char _BRACE_L = SK._BRACE_L;

    /** Closing brace <code>&#125;</code>, which ends a JSON object. */
    protected static final char _BRACE_R = SK._BRACE_R;

    /** Opening bracket {@code [}, which starts a JSON array. */
    protected static final char _BRACKET_L = SK._BRACKET_L;

    /** Closing bracket {@code ]}, which ends a JSON array. */
    protected static final char _BRACKET_R = SK._BRACKET_R;

    /** Double quote, the string quotation character mandated by the JSON specification. */
    protected static final char _DOUBLE_QUOTE = SK._DOUBLE_QUOTE;

    /** Single quote, accepted on input as a non-standard string delimiter. */
    protected static final char _SINGLE_QUOTE = SK._SINGLE_QUOTE;

    /** Cached {@code Object} type, used when no more specific type is known. */
    protected static final Type<Object> objType = TypeFactory.getType(Object.class);

    /** Cached {@code String} type. */
    protected static final Type<String> strType = TypeFactory.getType(String.class);

    /** Cached {@code Boolean} type. */
    protected static final Type<Boolean> boolType = TypeFactory.getType(Boolean.class);

    /** Key type assumed for map entries when the configuration specifies none ({@code Object}). */
    protected static final Type<?> defaultKeyType = objType;

    /** Value type assumed for map entries and elements when the configuration specifies none ({@code Object}). */
    protected static final Type<?> defaultValueType = objType;

    /** The fallback serialization configuration used when a per-call {@code config} argument is {@code null}. */
    protected final JsonSerConfig defaultJsonSerConfig;

    /** The fallback deserialization configuration used when a per-call {@code config} argument is {@code null}. */
    protected final JsonDeserConfig defaultJsonDeserConfig;

    /**
     * Constructs an {@code AbstractJsonParser} with default serialization and deserialization configurations.
     */
    protected AbstractJsonParser() {
        this(null, null);
    }

    /**
     * Constructs an {@code AbstractJsonParser} with the given serialization and deserialization configurations.
     * When either argument is {@code null}, a new default configuration is used in its place.
     *
     * @param jsonSerConfig the JSON serialization configuration, or {@code null} to use a new default configuration
     * @param jsonDeserConfig the JSON deserialization configuration, or {@code null} to use a new default configuration
     */
    protected AbstractJsonParser(final JsonSerConfig jsonSerConfig, final JsonDeserConfig jsonDeserConfig) {
        defaultJsonSerConfig = jsonSerConfig != null ? jsonSerConfig : new JsonSerConfig();
        defaultJsonDeserConfig = jsonDeserConfig != null ? jsonDeserConfig : new JsonDeserConfig();
    }

    /**
     * Deserializes a JSON string into an object of the specified target type using default deserialization configuration.
     * This method provides a convenient way to parse JSON without specifying custom configuration options.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = parser.parse("{\"name\":\"John\",\"age\":30}", Type.of(User.class));
     * List<String> names = parser.parse("[\"Alice\",\"Bob\"]", Type.of(List.class));
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the JSON string to deserialize; may be {@code null} or empty
     * @param targetType the type of the target object to deserialize into; must not be {@code null}
     * @return an instance of the target type populated with data from the JSON string; if the source is
     *         {@code null} or empty the target type's default value (or an empty value) is returned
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
    public <T> T parse(final String source, final Type<? extends T> targetType) throws IllegalArgumentException, ParsingException, UncheckedIOException {
        return parse(source, null, targetType);
    }

    /**
     * Deserializes a JSON string into an object of the specified target class using default deserialization configuration.
     * This method provides a convenient way to parse JSON without specifying custom configuration options.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = parser.parse("{\"name\":\"John\",\"age\":30}", User.class);
     * List<String> names = parser.parse("[\"Alice\",\"Bob\"]", List.class);
     * }</pre>
     *
     * @param <T> the type of the target class
     * @param source the JSON string to deserialize; may be {@code null} or empty
     * @param targetType the class of the target object to deserialize into; must not be {@code null}
     * @return an instance of the target class populated with data from the JSON string; if the source is
     *         {@code null} or empty the target type's default value (or an empty value) is returned
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target class
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public <T> T parse(final String source, final Class<? extends T> targetType) throws IllegalArgumentException, ParsingException, UncheckedIOException {
        return parse(source, null, targetType);
    }

    /**
     * Deserializes a JSON string into an object of the specified target class using custom deserialization configuration.
     *
     * @param <T> the type of the target class
     * @param source the JSON string to deserialize; may be {@code null} or empty
     * @param config the deserialization configuration to use, or {@code null} to use default configuration
     * @param targetType the class of the target object to deserialize into; must not be {@code null}
     * @return an instance of the target class populated with data from the JSON string; if the source is
     *         {@code null} or empty the target type's default value (or an empty value) is returned
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target class
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public <T> T parse(final String source, final JsonDeserConfig config, final Class<? extends T> targetType)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(targetType, cs.targetType);

        return parse(source, config, Type.of(targetType));
    }

    /**
     * Deserializes a JSON array string and populates the provided object array with the deserialized elements.
     * This method uses default deserialization configuration and directly populates the output array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object[] output = new Object[3];
     * parser.parseInto("[\"Alice\",\"Bob\",\"Charlie\"]", output);
     * }</pre>
     *
     * @param source the JSON array string to deserialize; may be {@code null} or empty (in which case no action is taken)
     * @param output the array to populate with deserialized elements; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws IndexOutOfBoundsException if more parsed elements are retained than the output array can hold
     * @throws ParsingException if the source cannot be parsed as an element sequence
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     * @throws UnsupportedOperationException if the selected overload is not implemented by the concrete parser.
     */
    @Override
    public void parseInto(final String source, final Object[] output)
            throws IllegalArgumentException, IndexOutOfBoundsException, ParsingException, UncheckedIOException, UnsupportedOperationException {
        parseInto(source, null, output);
    }

    /**
     * Deserializes a JSON array string and populates the provided object array using custom deserialization configuration.
     *
     * <p>This base-class implementation always throws {@link UnsupportedOperationException}. Concrete
     * subclasses must override this method to provide parsing behavior.
     * See {@link JsonParser#parseInto(String, JsonDeserConfig, Object[])} for the public contract and usage.</p>
     *
     * @param source the JSON array string to deserialize; may be {@code null} or empty
     * @param config the deserialization configuration to use, or {@code null} to use default configuration
     * @param output the array to populate with deserialized elements; must not be {@code null}
     * @throws UnsupportedOperationException always thrown by this base-class implementation
     */
    @Override
    public void parseInto(final String source, final JsonDeserConfig config, final Object[] output) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Deserializes a JSON array string and populates the provided collection with the deserialized elements.
     * This method uses default deserialization configuration and adds elements to the output collection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> output = new ArrayList<>();
     * parser.parseInto("[\"Alice\",\"Bob\"]", output);
     * }</pre>
     *
     * @param source the JSON array string to deserialize; may be {@code null} or empty (in which case no action is taken)
     * @param output the collection to populate with deserialized elements; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws UnsupportedOperationException if parsing attempts to insert into an output container that does not support insertion, or the concrete
     *         parser does not implement this overload.
     * @throws ParsingException if the source cannot be parsed as an element sequence
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public void parseInto(final String source, final Collection<?> output)
            throws IllegalArgumentException, UnsupportedOperationException, ParsingException, UncheckedIOException {
        parseInto(source, null, output);
    }

    /**
     * Deserializes a JSON array string and populates the provided collection using custom deserialization configuration.
     *
     * <p>This base-class implementation always throws {@link UnsupportedOperationException}. Concrete
     * subclasses must override this method to provide parsing behavior.
     * See {@link JsonParser#parseInto(String, JsonDeserConfig, Collection)} for the public contract and usage.</p>
     *
     * @param source the JSON array string to deserialize; may be {@code null} or empty
     * @param config the deserialization configuration to use, or {@code null} to use default configuration
     * @param output the collection to populate with deserialized elements; must not be {@code null}
     * @throws UnsupportedOperationException always thrown by this base-class implementation
     */
    @Override
    public void parseInto(final String source, final JsonDeserConfig config, final Collection<?> output) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Deserializes a JSON object string and populates the provided map with the deserialized key-value pairs.
     * This method uses default deserialization configuration and adds entries to the output map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> output = new HashMap<>();
     * parser.parseInto("{\"name\":\"John\",\"age\":30}", output);
     * }</pre>
     *
     * @param source the JSON object string to deserialize; may be {@code null} or empty (in which case no action is taken)
     * @param output the map to populate with deserialized key-value pairs; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws UnsupportedOperationException if parsing attempts to insert into an output container that does not support insertion, or the concrete
     *         parser does not implement this overload.
     * @throws ParsingException if the JSON structure is invalid or not an object
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public void parseInto(final String source, final Map<?, ?> output)
            throws IllegalArgumentException, UnsupportedOperationException, ParsingException, UncheckedIOException {
        parseInto(source, null, output);
    }

    /**
     * Deserializes a JSON object string and populates the provided map using custom deserialization configuration.
     *
     * <p>This base-class implementation always throws {@link UnsupportedOperationException}. Concrete
     * subclasses must override this method to provide parsing behavior.
     * See {@link JsonParser#parseInto(String, JsonDeserConfig, Map)} for the public contract and usage.</p>
     *
     * @param source the JSON object string to deserialize; may be {@code null} or empty
     * @param config the deserialization configuration to use, or {@code null} to use default configuration
     * @param output the map to populate with deserialized key-value pairs; must not be {@code null}
     * @throws UnsupportedOperationException always thrown by this base-class implementation
     */
    @Override
    public void parseInto(final String source, final JsonDeserConfig config, final Map<?, ?> output) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Deserializes a range of a JSON string into an object of the specified target type using default configuration.
     * Useful when the JSON payload is embedded in a larger string. Concrete parsers may parse the range
     * without allocating an intermediate {@code String} copy.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "{\"users\":[{\"name\":\"John\"}]}";
     * User user = parser.deserialize(json, 10, 25, Type.of(User.class));
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the JSON string containing the range to deserialize (may be {@code null}, treated as length {@code 0})
     * @param fromIndex the beginning index of the range, inclusive
     * @param toIndex the ending index of the range, exclusive
     * @param targetType the type of the target object to deserialize into; must not be {@code null}
     * @return an instance of the target type populated with data from the JSON range;
     *         an empty value of the target type if the selected range of a non-{@code null} {@code source} is empty; if
     *         {@code source} is {@code null}, the target type's default value, or an empty value when {@code readNullToEmpty} is enabled
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws IndexOutOfBoundsException if the requested range is outside the source or {@code fromIndex > toIndex}.
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target type
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public <T> T deserialize(final String source, final int fromIndex, final int toIndex, final Type<? extends T> targetType)
            throws IllegalArgumentException, IndexOutOfBoundsException, ParsingException, UncheckedIOException {
        return deserialize(source, fromIndex, toIndex, null, targetType);
    }

    /**
     * Deserializes a range of a JSON string into an object of the specified target class using default configuration.
     * Useful when the JSON payload is embedded in a larger string. Concrete parsers may parse the range
     * without allocating an intermediate {@code String} copy.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "{\"users\":[{\"name\":\"John\"}]}";
     * User user = parser.deserialize(json, 10, 25, User.class);
     * }</pre>
     *
     * @param <T> the type of the target class
     * @param source the JSON string containing the range to deserialize (may be {@code null}, treated as length {@code 0})
     * @param fromIndex the beginning index of the range, inclusive
     * @param toIndex the ending index of the range, exclusive
     * @param targetType the class of the target object to deserialize into; must not be {@code null}
     * @return an instance of the target class populated with data from the JSON range;
     *         an empty value of the target type if the selected range of a non-{@code null} {@code source} is empty; if
     *         {@code source} is {@code null}, the target type's default value, or an empty value when {@code readNullToEmpty} is enabled
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws IndexOutOfBoundsException if the requested range is outside the source or {@code fromIndex > toIndex}.
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target class
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public <T> T deserialize(final String source, final int fromIndex, final int toIndex, final Class<? extends T> targetType)
            throws IllegalArgumentException, IndexOutOfBoundsException, ParsingException, UncheckedIOException {
        return deserialize(source, fromIndex, toIndex, null, targetType);
    }

    /**
     * Deserializes a range of a JSON string into an object using custom deserialization configuration.
     *
     * <p>This base-class implementation extracts the range with {@link String#substring(int, int)}
     * and then deserializes. {@link JsonParserImpl} overrides this path to parse the range without
     * allocating an intermediate string copy.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "{\"users\":[{\"name\":\"John\"}]}";
     * JsonDeserConfig config = new JsonDeserConfig();
     * User user = parser.deserialize(json, 10, 25, config, Type.of(User.class));
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the JSON string containing the range to deserialize (may be {@code null}, treated as length {@code 0})
     * @param fromIndex the beginning index of the range, inclusive
     * @param toIndex the ending index of the range, exclusive
     * @param config the deserialization configuration to use, or {@code null} to use default configuration
     * @param targetType the type of the target object to deserialize into; must not be {@code null}
     * @return an instance of the target type populated with data from the JSON range;
     *         an empty value of the target type if the selected range of a non-{@code null} {@code source} is empty; if
     *         {@code source} is {@code null}, the target type's default value, or an empty value when {@code readNullToEmpty} is enabled
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws IndexOutOfBoundsException if the requested range is outside the source or {@code fromIndex > toIndex}.
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target type
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public <T> T deserialize(final String source, final int fromIndex, final int toIndex, final JsonDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, IndexOutOfBoundsException, ParsingException, UncheckedIOException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(source));
        N.checkArgNotNull(targetType, cs.targetType);

        return deserialize(source == null ? null : source.substring(fromIndex, toIndex), config, targetType);
    }

    /**
     * Deserializes a range of a JSON string into an object using custom deserialization configuration.
     *
     * <p>This base-class implementation extracts the range with {@link String#substring(int, int)}
     * and then deserializes. {@link JsonParserImpl} overrides this path to parse the range without
     * allocating an intermediate string copy.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "{\"users\":[{\"name\":\"John\"}]}";
     * JsonDeserConfig config = new JsonDeserConfig();
     * User user = parser.deserialize(json, 10, 25, config, User.class);
     * }</pre>
     *
     * @param <T> the type of the target class
     * @param source the JSON string containing the range to deserialize (may be {@code null}, treated as length {@code 0})
     * @param fromIndex the beginning index of the range, inclusive
     * @param toIndex the ending index of the range, exclusive
     * @param config the deserialization configuration to use, or {@code null} to use default configuration
     * @param targetType the class of the target object to deserialize into; must not be {@code null}
     * @return an instance of the target class populated with data from the JSON range;
     *         an empty value of the target type if the selected range of a non-{@code null} {@code source} is empty; if
     *         {@code source} is {@code null}, the target type's default value, or an empty value when {@code readNullToEmpty} is enabled
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or a collection or map class to be instantiated for
     *         the result cannot be constructed (constructor failures are unwrapped and converted to runtime exceptions)
     * @throws UnsupportedOperationException if a bean class to be instantiated for the result cannot be: it is abstract without a
     *         builder, has no usable no-argument constructor and no builder or constructor taking all its properties, or its
     *         constructor fails
     * @throws IndexOutOfBoundsException if the requested range is outside the source or {@code fromIndex > toIndex}.
     * @throws ParsingException if the JSON structure is invalid or doesn't match the target class
     * @throws UncheckedIOException if a delegated value reader or converter reports an I/O failure while materializing values from the
     *         JSON text
     */
    @Override
    public <T> T deserialize(final String source, final int fromIndex, final int toIndex, final JsonDeserConfig config, final Class<? extends T> targetType)
            throws IllegalArgumentException, IndexOutOfBoundsException, ParsingException, UncheckedIOException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(source));
        N.checkArgNotNull(targetType, cs.targetType);

        return deserialize(source == null ? null : source.substring(fromIndex, toIndex), config, targetType);
    }

    /**
     * Creates a stream that lazily deserializes elements from a JSON array string.
     * This method provides efficient streaming of large JSON arrays without loading all elements into memory at once.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stream<User> userStream = parser.stream("[{\"name\":\"John\"},{\"name\":\"Jane\"}]", Type.of(User.class));
     * userStream.forEach(System.out::println);
     * }</pre>
     *
     * @param <T> the type of elements in the stream
     * @param source the JSON array string to stream; may be {@code null} or empty (in which case an empty stream is returned)
     * @param elementType the type of elements to deserialize; must not be {@code null}
     * @return a Stream of deserialized elements; never {@code null}
     * @throws IllegalArgumentException if {@code elementType} is null or unsupported for streaming.
     * @throws ParsingException if the root token is malformed or an unquoted scalar; malformed later elements fail while consuming the returned stream.
     * @throws UnsupportedOperationException if the root of the source is a JSON object, a quoted string, or an unbracketed sequence
     */
    @Override
    public <T> Stream<T> stream(final String source, final Type<? extends T> elementType)
            throws IllegalArgumentException, ParsingException, UnsupportedOperationException {
        return stream(source, null, elementType);
    }

    /**
     * Creates a stream that lazily deserializes elements from a JSON array file.
     * This method provides efficient streaming of large JSON files without loading the entire file into memory.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File jsonFile = new File("users.json");
     * try (Stream<User> userStream = parser.stream(jsonFile, Type.of(User.class))) {
     *     userStream.forEach(System.out::println);
     * }
     * }</pre>
     *
     * @param <T> the type of elements in the stream
     * @param source the file containing the JSON array to stream; must not be {@code null}
     * @param elementType the type of elements to deserialize; must not be {@code null}
     * @return a Stream of deserialized elements; never {@code null}
     * @throws IllegalArgumentException if the source is null or a directory, or {@code elementType} is null or
     *         unsupported for streaming.
     * @throws UncheckedIOException if opening or initially reading the source fails; later read failures occur while
     *         consuming the returned stream.
     * @throws ParsingException if the root token is malformed or an unquoted scalar; malformed later elements fail while consuming the returned stream.
     * @throws UnsupportedOperationException if the root of the file content is a JSON object, a quoted string, or an unbracketed sequence
     */
    @Override
    public <T> Stream<T> stream(final File source, final Type<? extends T> elementType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException {
        return stream(source, null, elementType);
    }

    /**
     * Creates a stream that lazily deserializes elements from a JSON array input stream.
     * This method provides efficient streaming from input streams with optional automatic resource management.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("users.json");
     *      Stream<User> userStream = parser.stream(is, true, Type.of(User.class))) {
     *     userStream.forEach(System.out::println);
     * }
     * }</pre>
     *
     * @param <T> the type of elements in the stream
     * @param source the input stream containing the JSON array to stream; must not be {@code null}
     * @param closeInputStreamWhenStreamIsClosed whether to close the input stream when the stream is closed
     * @param elementType the type of elements to deserialize; must not be {@code null}
     * @return a Stream of deserialized elements; never {@code null}
     * @throws IllegalArgumentException if the source is null, or {@code elementType} is null or unsupported for streaming.
     * @throws UncheckedIOException if opening or initially reading the source fails; later read failures occur while
     *         consuming the returned stream.
     * @throws ParsingException if the root token is malformed or an unquoted scalar; malformed later elements fail while consuming the returned stream.
     * @throws UnsupportedOperationException if the root of the source content is a JSON object, a quoted string, or an unbracketed sequence
     */
    @Override
    public <T> Stream<T> stream(final InputStream source, final boolean closeInputStreamWhenStreamIsClosed, final Type<? extends T> elementType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException {
        return stream(source, closeInputStreamWhenStreamIsClosed, null, elementType);
    }

    /**
     * Creates a stream that lazily deserializes elements from a JSON array reader.
     * This method provides efficient streaming from readers with optional automatic resource management.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("users.json");
     *      Stream<User> userStream = parser.stream(reader, true, Type.of(User.class))) {
     *     userStream.forEach(System.out::println);
     * }
     * }</pre>
     *
     * @param <T> the type of elements in the stream
     * @param reader the reader containing the JSON array to stream; must not be {@code null}
     * @param closeReaderWhenStreamIsClosed whether to close the reader when the stream is closed
     * @param elementType the type of elements to deserialize; must not be {@code null}
     * @return a Stream of deserialized elements; never {@code null}
     * @throws IllegalArgumentException if {@code reader} is null, or {@code elementType} is null or unsupported for streaming.
     * @throws UncheckedIOException if opening or initially reading {@code reader} fails; later read failures occur while
     *         consuming the returned stream.
     * @throws ParsingException if the root token is malformed or an unquoted scalar; malformed later elements fail while consuming the returned stream.
     * @throws UnsupportedOperationException if the root of the reader content is a JSON object, a quoted string, or an unbracketed sequence
     */
    @Override
    public <T> Stream<T> stream(final Reader reader, final boolean closeReaderWhenStreamIsClosed, final Type<? extends T> elementType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException {
        return stream(reader, closeReaderWhenStreamIsClosed, null, elementType);
    }

    /**
     * Returns the effective serialization configuration, falling back to the default configuration
     * supplied at construction time when {@code config} is {@code null}.
     *
     * @param config the requested serialization configuration, possibly {@code null}
     * @return {@code config} if non-{@code null}, otherwise the parser's default JSON serialization configuration
     */
    protected JsonSerConfig check(JsonSerConfig config) {
        return config == null ? defaultJsonSerConfig : config;
    }

    /**
     * Returns the effective deserialization configuration, falling back to the default configuration
     * supplied at construction time when {@code config} is {@code null}.
     *
     * @param config the requested deserialization configuration, possibly {@code null}
     * @return {@code config} if non-{@code null}, otherwise the parser's default JSON deserialization configuration
     */
    protected JsonDeserConfig check(JsonDeserConfig config) {
        return config == null ? defaultJsonDeserConfig : config;
    }
}
