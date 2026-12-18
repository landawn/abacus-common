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
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;

import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.type.Type;

/**
 * Generic interface for object serialization and deserialization parsers.
 *
 * <p>This interface defines the contract for parsers that can convert objects to/from
 * various formats (JSON, XML, etc.). Implementations support concurrent calls when the supplied
 * configurations, their nested values, and the objects being processed are not concurrently mutated.
 * Format-specific implementations can restrict supported input/output forms and override empty-input
 * and resource-ownership behavior; consult their method documentation.</p>
 *
 * <p>When flushing a directly supplied {@link java.io.PrintStream} or {@link java.io.PrintWriter},
 * the built-in parsers check its error flag and throw {@link UncheckedIOException} if it is set.
 * The flag can also reflect an earlier failure. The caller retains ownership of the destination.</p>
 *
 * <p>Configuration is supplied programmatically. Format-specific
 * implementations also honor supported annotations such as {@link JsonXmlField} and
 * {@link com.landawn.abacus.annotation.JsonXmlConfig}.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Parser<JsonSerConfig, JsonDeserConfig> parser = ParserFactory.createJsonParser();
 *
 * // Serialization
 * String json = parser.serialize(myObject);
 * parser.serialize(myObject, new File("output.json"));
 *
 * // Deserialization
 * MyClass obj = parser.deserialize(json, MyClass.class);
 * }</pre>
 *
 * @param <SC> the serialization configuration type
 * @param <DC> the deserialization configuration type
 * @see JsonXmlField
 * @see SerializationConfig
 * @see DeserializationConfig
 */
public interface Parser<SC extends SerializationConfig<?>, DC extends DeserializationConfig<?>> {

    /**
     * Serializes an object to a string representation.
     *
     * <p>This method uses default serialization settings. The object is converted to the
     * parser's target format (JSON, XML, etc.) and returned as a string.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = parser.serialize(myObject);
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null})
     * @return the serialized string representation; behavior for a {@code null} input
     *         is implementation-specific (typically {@code "null"} or an empty string)
     * @throws RuntimeException if the selected parser or a value/property type handler cannot serialize the supplied object.
     */
    String serialize(Object obj) throws RuntimeException;

    /**
     * Serializes an object to a string representation using custom configuration.
     *
     * <p>This method allows fine-grained control over the serialization process through
     * the configuration parameter, such as formatting options and field
     * inclusion/exclusion rules.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonSerConfig config = new JsonSerConfig()
     *     .setPrettyFormat(true);
     * String json = parser.serialize(myObject, config);
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null})
     * @param config the serialization configuration to use (may be {@code null} for default behavior)
     * @return the serialized string representation; behavior for a {@code null} input
     *         is implementation-specific (typically {@code "null"} or an empty string)
     * @throws RuntimeException if the selected parser or a value/property type handler cannot serialize the supplied object.
     */
    String serialize(Object obj, SC config) throws RuntimeException;

    /**
     * Serializes an object to a file.
     *
     * <p>This method uses default serialization settings. The file will be created
     * if it doesn't exist, or overwritten if it does. Missing parent directories
     * are created automatically.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * parser.serialize(myObject, new File("output.json"));
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null})
     * @param output the output file to write to (must not be {@code null} or a directory)
     * @throws IllegalArgumentException if {@code output} is {@code null} or refers to a directory
     * @throws UncheckedIOException if creating or opening the destination file, writing the serialized data, or finishing its output
     *         fails
     * @throws RuntimeException if the selected parser or a value/property type handler cannot serialize the supplied object.
     */
    void serialize(Object obj, File output) throws IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Serializes an object to a file using custom configuration.
     *
     * <p>The file will be created if it doesn't exist, or overwritten if it does.
     * Missing parent directories are created automatically. The configuration
     * parameter controls serialization behavior and output formatting.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonSerConfig config = new JsonSerConfig().setPrettyFormat(true);
     * parser.serialize(myObject, config, new File("output.json"));
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null})
     * @param config the serialization configuration to use (may be {@code null} for default behavior)
     * @param output the output file to write to (must not be {@code null} or a directory)
     * @throws IllegalArgumentException if {@code output} is {@code null} or refers to a directory
     * @throws UncheckedIOException if creating or opening the destination file, writing the serialized data, or finishing its output
     *         fails
     * @throws RuntimeException if the selected parser or a value/property type handler cannot serialize the supplied object.
     */
    void serialize(Object obj, SC config, File output) throws IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Serializes an object to an output stream.
     *
     * <p>This method uses default serialization settings. The stream is not closed
     * after writing, allowing the caller to manage stream lifecycle. The stream will
     * be flushed after serialization.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileOutputStream fos = new FileOutputStream("output.json")) {
     *     parser.serialize(myObject, fos);
     * }
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null})
     * @param output the destination stream (required unless the Avro parser receives a null object)
     * @throws IllegalArgumentException if a required {@code output} is {@code null}
     * @throws UncheckedIOException if writing serialized data to {@code output} or flushing buffered output fails
     * @throws RuntimeException if the selected parser or a value/property type handler cannot serialize the supplied object.
     */
    void serialize(Object obj, OutputStream output) throws IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Serializes an object to an output stream using custom configuration.
     *
     * <p>The stream is not closed after writing, allowing the caller to manage stream
     * lifecycle. The stream will be flushed after serialization. The configuration
     * parameter allows control over serialization behavior, such as formatting and
     * field-filtering options. JSON/XML text output uses UTF-8; binary parsers write their binary format.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonSerConfig config = new JsonSerConfig().setPrettyFormat(true);
     * try (FileOutputStream fos = new FileOutputStream("output.json")) {
     *     parser.serialize(myObject, config, fos);
     * }
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null})
     * @param config the serialization configuration to use (may be {@code null} for default behavior)
     * @param output the destination stream (required unless the Avro parser receives a null object)
     * @throws IllegalArgumentException if a required {@code output} is {@code null}
     * @throws UncheckedIOException if writing serialized data to {@code output} or flushing buffered output fails
     * @throws RuntimeException if the selected parser or a value/property type handler cannot serialize the supplied object.
     */
    void serialize(Object obj, SC config, OutputStream output) throws IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Serializes an object to a writer.
     *
     * <p>This method uses default serialization settings. The writer is not closed
     * after writing, allowing the caller to manage writer lifecycle. The writer will
     * be flushed after serialization.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileWriter writer = new FileWriter("output.json", StandardCharsets.UTF_8)) {
     *     parser.serialize(myObject, writer);
     * }
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null})
     * @param output the writer to write to (must not be {@code null})
     * @throws UnsupportedOperationException if the parser does not support character-stream output (the Avro parser always throws it, before
     *         validating the arguments)
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws UncheckedIOException if writing serialized data to {@code output} or flushing buffered output fails
     * @throws RuntimeException if the selected parser or a value/property type handler cannot serialize the supplied object.
     */
    void serialize(Object obj, Writer output) throws UnsupportedOperationException, IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Serializes an object to a writer using custom configuration.
     *
     * <p>The writer is not closed after writing, allowing the caller to manage writer
     * lifecycle. The writer will be flushed after serialization. The configuration
     * parameter allows control over serialization behavior, such as indentation,
     * formatting, and field filtering.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonSerConfig config = new JsonSerConfig().setIndentation("  ");
     * try (FileWriter writer = new FileWriter("output.json", StandardCharsets.UTF_8)) {
     *     parser.serialize(myObject, config, writer);
     * }
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null})
     * @param config the serialization configuration to use (may be {@code null} for default behavior)
     * @param output the writer to write to (must not be {@code null})
     * @throws UnsupportedOperationException if the parser does not support character-stream output (the Avro parser always throws it, before
     *         validating the arguments)
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws UncheckedIOException if writing serialized data to {@code output} or flushing buffered output fails
     * @throws RuntimeException if the selected parser or a value/property type handler cannot serialize the supplied object.
     */
    void serialize(Object obj, SC config, Writer output) throws UnsupportedOperationException, IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Deserializes an object from a string representation.
     *
     * <p>This method uses default deserialization settings. The input string is parsed
     * according to the parser's format (JSON, XML, etc.) and converted to an instance
     * of the specified target type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyClass obj = parser.deserialize(jsonString, Type.of(MyClass.class));
     * List<String> list = parser.deserialize(jsonArray, Type.of(new com.landawn.abacus.util.TypeReference<List<String>>() {}));
     * }</pre>
     *
     * @param <T> the target type
     * @param source the source string to deserialize from; a {@code null} source typically yields the target type's default value (except on the Avro and Kryo parsers, which reject {@code null})
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or if {@code source} is {@code null} on the Avro or Kryo parser
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(String source, Type<? extends T> targetType) throws IllegalArgumentException, RuntimeException;

    /**
     * Deserializes an object from a string representation.
     *
     * <p>This method uses default deserialization settings. The input string is parsed
     * according to the parser's format (JSON, XML, etc.) and converted to an instance
     * of the specified target class.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyClass obj = parser.deserialize(jsonString, MyClass.class);
     * List<String> list = parser.deserialize(jsonArray, List.class);
     * }</pre>
     *
     * @param <T> the target type
     * @param source the source string to deserialize from; a {@code null} source typically yields the target type's default value (except on the Avro and Kryo parsers, which reject {@code null})
     * @param targetType the class of the object to create (must not be {@code null}, except on the Kryo parser, which reads
     *        class-and-object data for a {@code null} class)
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws IllegalArgumentException if {@code targetType} is {@code null} (except on the Kryo parser, which reads class-and-object data
     *         for a {@code null} class), or if {@code source} is {@code null} on the Avro or Kryo parser
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(String source, Class<? extends T> targetType) throws IllegalArgumentException, RuntimeException;

    /**
     * Deserializes an object from a string representation using custom configuration.
     *
     * <p>This method allows fine-grained control over the deserialization process through
     * the configuration parameter, such as handling unknown properties, type information,
     * custom type converters, and collection element types.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true)
     *     .setElementType(String.class);
     * List<String> list = parser.deserialize(jsonArray, config, Type.of(new com.landawn.abacus.util.TypeReference<List<String>>() {}));
     * }</pre>
     *
     * @param <T> the target type
     * @param source the source string to deserialize from; a {@code null} source typically yields the target type's default value (except on the Avro and Kryo parsers, which reject {@code null})
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or if {@code source} is {@code null} on the Avro or Kryo parser
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(String source, DC config, Type<? extends T> targetType) throws IllegalArgumentException, RuntimeException;

    /**
     * Deserializes an object from a string representation using custom configuration.
     *
     * <p>This method allows fine-grained control over the deserialization process through
     * the configuration parameter, such as handling unknown properties, type information,
     * custom type converters, and collection element types.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true)
     *     .setElementType(String.class);
     * List<String> list = parser.deserialize(jsonArray, config, List.class);
     * }</pre>
     *
     * @param <T> the target type
     * @param source the source string to deserialize from; a {@code null} source typically yields the target type's default value (except on the Avro and Kryo parsers, which reject {@code null})
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the class of the object to create (must not be {@code null}, except on the Kryo parser, which reads
     *        class-and-object data for a {@code null} class)
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws IllegalArgumentException if {@code targetType} is {@code null} (except on the Kryo parser, which reads class-and-object data
     *         for a {@code null} class), or if {@code source} is {@code null} on the Avro or Kryo parser
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(String source, DC config, Class<? extends T> targetType) throws IllegalArgumentException, RuntimeException;

    /**
     * Deserializes an object from a file.
     *
     * <p>This method uses default deserialization settings. The file content is read
     * and parsed according to the parser's format (JSON, XML, etc.) and converted to
     * an instance of the specified target type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyClass obj = parser.deserialize(new File("input.json"), Type.of(MyClass.class));
     * List<String> list = parser.deserialize(new File("input.json"), Type.of(new com.landawn.abacus.util.TypeReference<List<String>>() {}));
     * }</pre>
     *
     * @param <T> the target type
     * @param source the source file to read from (must not be {@code null} or a directory, and must exist)
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws IllegalArgumentException if {@code source} is {@code null} or refers to a directory, or if {@code targetType} is {@code null}
     * @throws UncheckedIOException if opening or reading {@code source} fails, including a missing file, or an implementation cannot
     *         close its owned file resource
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(File source, Type<? extends T> targetType) throws IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Deserializes an object from a file.
     *
     * <p>This method uses default deserialization settings. The file content is read
     * and parsed according to the parser's format (JSON, XML, etc.) and converted to
     * an instance of the specified target class.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyClass obj = parser.deserialize(new File("input.json"), MyClass.class);
     * }</pre>
     *
     * @param <T> the target type
     * @param source the source file to read from (must not be {@code null} or a directory, and must exist)
     * @param targetType the class of the object to create (must not be {@code null}, except on the Kryo parser, which reads
     *        class-and-object data for a {@code null} class)
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws IllegalArgumentException if {@code source} is {@code null} or refers to a directory, or if {@code targetType} is {@code null}
     *         (a {@code null} class is accepted by the Kryo parser, which then reads class-and-object data)
     * @throws UncheckedIOException if opening or reading {@code source} fails, including a missing file, or an implementation cannot
     *         close its owned file resource
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(File source, Class<? extends T> targetType) throws IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Deserializes an object from a file using custom configuration.
     *
     * <p>This method allows fine-grained control over the deserialization process.
     * The configuration parameter can specify type mappings, property handling, {@code null} handling,
     * and other parser-specific options. The source file must exist and be
     * readable, otherwise an {@link UncheckedIOException} will be thrown.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     * MyClass obj = parser.deserialize(new File("input.json"), config, Type.of(MyClass.class));
     * }</pre>
     *
     * @param <T> the target type
     * @param source the source file to read from (must not be {@code null} or a directory, and must exist)
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws IllegalArgumentException if {@code source} is {@code null} or refers to a directory, or if {@code targetType} is {@code null}
     * @throws UncheckedIOException if opening or reading {@code source} fails, including a missing file, or an implementation cannot
     *         close its owned file resource
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(File source, DC config, Type<? extends T> targetType) throws IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Deserializes an object from a file using custom configuration.
     *
     * <p>This method allows fine-grained control over the deserialization process.
     * The configuration parameter can specify type mappings, property handling, {@code null} handling,
     * and other parser-specific options. The source file must exist and be
     * readable, otherwise an {@link UncheckedIOException} will be thrown.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     * MyClass obj = parser.deserialize(new File("input.json"), config, MyClass.class);
     * }</pre>
     *
     * @param <T> the target type
     * @param source the source file to read from (must not be {@code null} or a directory, and must exist)
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the class of the object to create (must not be {@code null}, except on the Kryo parser, which reads
     *        class-and-object data for a {@code null} class)
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws IllegalArgumentException if {@code source} is {@code null} or refers to a directory, or if {@code targetType} is {@code null}
     *         (a {@code null} class is accepted by the Kryo parser, which then reads class-and-object data)
     * @throws UncheckedIOException if opening or reading {@code source} fails, including a missing file, or an implementation cannot
     *         close its owned file resource
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(File source, DC config, Class<? extends T> targetType) throws IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Deserializes an object from an input stream.
     *
     * <p>This method uses default deserialization settings. The stream is normally left open
     * after reading; concrete parser documentation identifies strategies that close it. The stream content
     * is read and parsed according to the parser's format.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileInputStream fis = new FileInputStream("input.json")) {
     *     MyClass obj = parser.deserialize(fis, Type.of(MyClass.class));
     * }
     * }</pre>
     *
     * @param <T> the target type
     * @param source the input stream to read from (must not be {@code null})
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null}
     * @throws UncheckedIOException if reading serialized data from {@code source} fails
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(InputStream source, Type<? extends T> targetType) throws IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Deserializes an object from an input stream.
     *
     * <p>This method uses default deserialization settings. The stream is normally left open
     * after reading; concrete parser documentation identifies strategies that close it. The stream content
     * is read and parsed according to the parser's format.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileInputStream fis = new FileInputStream("input.json")) {
     *     MyClass obj = parser.deserialize(fis, MyClass.class);
     * }
     * }</pre>
     *
     * @param <T> the target type
     * @param source the input stream to read from (must not be {@code null})
     * @param targetType the class of the object to create (must not be {@code null}, except on the Kryo parser, which reads
     *        class-and-object data for a {@code null} class)
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null} (a {@code null} class is accepted by the Kryo parser,
     *         which then reads class-and-object data)
     * @throws UncheckedIOException if reading serialized data from {@code source} fails
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(InputStream source, Class<? extends T> targetType) throws IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Deserializes an object from an input stream using custom configuration.
     *
     * <p>The stream is normally left open after reading; concrete parser documentation identifies
     * strategies that close it. The configuration parameter allows control over deserialization behavior,
     * such as type handling and parser-specific options. JSON bytes use UTF-8; XML parsers detect
     * the XML encoding, and binary parsers decode their binary format.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig().setIgnoreUnmatchedProperty(true);
     * try (FileInputStream fis = new FileInputStream("input.json")) {
     *     MyClass obj = parser.deserialize(fis, config, Type.of(MyClass.class));
     * }
     * }</pre>
     *
     * @param <T> the target type
     * @param source the input stream to read from (must not be {@code null})
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null}
     * @throws UncheckedIOException if reading serialized data from {@code source} fails
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(InputStream source, DC config, Type<? extends T> targetType) throws IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Deserializes an object from an input stream using custom configuration.
     *
     * <p>The stream is normally left open after reading; concrete parser documentation identifies
     * strategies that close it. The configuration parameter allows control over deserialization behavior,
     * such as type handling and parser-specific options. JSON bytes use UTF-8; XML parsers detect
     * the XML encoding, and binary parsers decode their binary format.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig().setIgnoreUnmatchedProperty(true);
     * try (FileInputStream fis = new FileInputStream("input.json")) {
     *     MyClass obj = parser.deserialize(fis, config, MyClass.class);
     * }
     * }</pre>
     *
     * @param <T> the target type
     * @param source the input stream to read from (must not be {@code null})
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the class of the object to create (must not be {@code null}, except on the Kryo parser, which reads
     *        class-and-object data for a {@code null} class)
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null} (a {@code null} class is accepted by the Kryo parser,
     *         which then reads class-and-object data)
     * @throws UncheckedIOException if reading serialized data from {@code source} fails
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(InputStream source, DC config, Class<? extends T> targetType) throws IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Deserializes an object from a reader.
     *
     * <p>This method uses default deserialization settings. The reader is normally left open
     * after reading; concrete parser documentation identifies strategies that close it. The reader content
     * is read and parsed according to the parser's format.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileReader reader = new FileReader("input.json", StandardCharsets.UTF_8)) {
     *     MyClass obj = parser.deserialize(reader, Type.of(MyClass.class));
     * }
     * }</pre>
     *
     * @param <T> the target type
     * @param source the reader to read from (must not be {@code null})
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws UnsupportedOperationException if the parser does not support character-stream input (the Avro parser always throws it, before
     *         validating the arguments)
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null}
     * @throws UncheckedIOException if reading serialized data from {@code source} fails
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(Reader source, Type<? extends T> targetType)
            throws UnsupportedOperationException, IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Deserializes an object from a reader.
     *
     * <p>This method uses default deserialization settings. The reader is normally left open
     * after reading; concrete parser documentation identifies strategies that close it. The reader content
     * is read and parsed according to the parser's format.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileReader reader = new FileReader("input.json", StandardCharsets.UTF_8)) {
     *     MyClass obj = parser.deserialize(reader, MyClass.class);
     * }
     * }</pre>
     *
     * @param <T> the target type
     * @param source the reader to read from (must not be {@code null})
     * @param targetType the class of the object to create (must not be {@code null}, except on the Kryo parser, which reads
     *        class-and-object data for a {@code null} class)
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws UnsupportedOperationException if the parser does not support character-stream input (the Avro parser always throws it, before
     *         validating the arguments)
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null} (a {@code null} class is accepted by the Kryo parser,
     *         which then reads class-and-object data)
     * @throws UncheckedIOException if reading serialized data from {@code source} fails
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(Reader source, Class<? extends T> targetType)
            throws UnsupportedOperationException, IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Deserializes an object from a reader using custom configuration.
     *
     * <p>The reader is normally left open after reading; concrete parser documentation identifies
     * strategies that close it. The configuration parameter allows control over deserialization behavior,
     * such as type mappings for collections and maps, property handling, and parser-specific
     * options.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setMapKeyType(String.class)
     *     .setMapValueType(Integer.class);
     * try (FileReader reader = new FileReader("input.json", StandardCharsets.UTF_8)) {
     *     Map<String, Integer> map = parser.deserialize(reader, config, Type.of(Map.class));
     * }
     * }</pre>
     *
     * @param <T> the target type
     * @param source the reader to read from (must not be {@code null})
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws UnsupportedOperationException if the parser does not support character-stream input (the Avro parser always throws it, before
     *         validating the arguments)
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null}
     * @throws UncheckedIOException if reading serialized data from {@code source} fails
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(Reader source, DC config, Type<? extends T> targetType)
            throws UnsupportedOperationException, IllegalArgumentException, UncheckedIOException, RuntimeException;

    /**
     * Deserializes an object from a reader using custom configuration.
     *
     * <p>The reader is normally left open after reading; concrete parser documentation identifies
     * strategies that close it. The configuration parameter allows control over deserialization behavior,
     * such as type mappings for collections and maps, property handling, and parser-specific
     * options.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setMapKeyType(String.class)
     *     .setMapValueType(Integer.class);
     * try (FileReader reader = new FileReader("input.json", StandardCharsets.UTF_8)) {
     *     Map<String, Integer> map = parser.deserialize(reader, config, Map.class);
     * }
     * }</pre>
     *
     * @param <T> the target type
     * @param source the reader to read from (must not be {@code null})
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the class of the object to create (must not be {@code null}, except on the Kryo parser, which reads
     *        class-and-object data for a {@code null} class)
     * @return the deserialized object instance; empty-input handling is defined by the concrete parser
     * @throws UnsupportedOperationException if the parser does not support character-stream input (the Avro parser always throws it, before
     *         validating the arguments)
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null} (a {@code null} class is accepted by the Kryo parser,
     *         which then reads class-and-object data)
     * @throws UncheckedIOException if reading serialized data from {@code source} fails
     * @throws RuntimeException if the input cannot be decoded as the requested type by the selected parser or its value converters.
     */
    <T> T deserialize(Reader source, DC config, Class<? extends T> targetType)
            throws UnsupportedOperationException, IllegalArgumentException, UncheckedIOException, RuntimeException;
}
