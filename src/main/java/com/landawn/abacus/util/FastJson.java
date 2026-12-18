/*
 * Copyright (C) 2025 HaiYang Li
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
package com.landawn.abacus.util;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONException;
import com.alibaba.fastjson2.JSONFactory;
import com.alibaba.fastjson2.JSONReader;
import com.alibaba.fastjson2.JSONWriter;
import com.alibaba.fastjson2.TypeReference;
import com.alibaba.fastjson2.reader.ObjectReader;
import com.alibaba.fastjson2.reader.ObjectReaderProvider;
import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.UncheckedIOException;

/**
 * A utility class that provides convenient wrapper methods for JSON serialization and deserialization
 * operations using Alibaba's FastJSON2 library. This class serves as a simplified facade for common
 * JSON operations, offering various serialization formats and deserialization options.
 *
 * <p>This utility class supports:</p>
 * <ul>
 * <li>Object to JSON string conversion with optional pretty formatting</li>
 * <li>JSON serialization to files, streams, and writers</li>
 * <li>JSON deserialization from strings, byte arrays, and readers</li>
 * <li>Type-safe deserialization using Class, Type, and TypeReference</li>
 * <li>Customization through JSONWriter and JSONReader features and contexts</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * String json = FastJson.toJson(myObject);
 * MyClass obj = FastJson.fromJson(json, MyClass.class);
 * }</pre>
 *
 * <p>Caller-supplied readers, writers and output streams remain open. Callers are responsible for
 * flushing their outputs and checking any {@link java.io.PrintWriter} or {@link java.io.PrintStream}
 * for suppressed errors. The {@code File} output overloads open and close their own stream.</p>
 *
 * <p>Deserialization reads from a {@code String}, a {@code byte[]} (optionally a range of one) or a
 * {@code Reader}; there is no {@code File} or {@code InputStream} source overload. To read a file, wrap it
 * in a {@code Reader} (for example {@code new FileReader(f, StandardCharsets.UTF_8)}) and close it yourself.
 * A reader that returns zero for a positive-length request is retried once. A second consecutive
 * zero is reported as a read failure.</p>
 *
 * <p><b>Argument validation:</b> every method rejects a {@code null} {@code targetType},
 * {@code typeReference}, {@code context}, {@code features} array or {@code output} target with an
 * {@link IllegalArgumentException}; the {@code Reader} and byte-array-range overloads reject a
 * {@code null} source the same way. A {@code null} JSON {@code String} or un-ranged {@code byte[]} is a legal input
 * and yields {@code null}. Individual methods also document their argument-validation exceptions.</p>
 *
 * <p><b>Parse failures:</b> a {@code fromJson} method normally throws
 * {@link com.alibaba.fastjson2.JSONException} (an unchecked exception) when the input is not well-formed
 * JSON, or when a well-formed document cannot be bound to the requested type. The standard
 * {@code Double}, {@code double}, {@code Float} and {@code float} bindings accept top-level
 * quoted numbers using the corresponding Java floating-point syntax. This includes the quoted
 * {@code "NaN"}, {@code "Infinity"} and {@code "-Infinity"} written by {@link JsonMappers}.
 * An exponent in a top-level floating-point number must contain at least one digit, even when
 * trailing content is allowed. A custom reader registered for the target type controls its own conversion.</p>
 *
 * <p><b>Unknown properties are ignored.</b> A JSON property with no matching target field is silently
 * discarded. This is the opposite of {@link JsonMappers} / {@link XmlMappers}, which enable Jackson's
 * {@code FAIL_ON_UNKNOWN_PROPERTIES} by default and reject such input.</p>
 *
 * <p><b>Empty and blank input:</b> an empty {@code String}, an empty {@code byte[]}, a zero-length byte range
 * and an empty {@code Reader} all deserialize to {@code null}, as does the JSON literal {@code null}. Input
 * consisting only of whitespace is <i>not</i> empty and fails with a {@code JSONException}, except through
 * the {@code Reader} overloads that take no {@code JSONReader.Context}: they return {@code null} for it. Note that
 * {@link JsonMappers} does not share this convention: it rejects empty input instead of returning
 * {@code null}.</p>
 *
 * <p><b>Dates are written without a UTC offset.</b> {@link java.util.Date}, {@link java.sql.Timestamp} and
 * {@link java.util.Calendar} use FastJSON2's default format - a local wall-clock string such as
 * {@code "2021-01-01 09:00:00"} carrying no offset. The text is rendered in, and read back in, the JVM's
 * default time zone, so a document written in one zone and read in another silently denotes a <i>different
 * instant</i>: written in {@code Asia/Tokyo} and read in {@code UTC} it shifts by nine hours, with no
 * exception. Pass {@link com.alibaba.fastjson2.JSONWriter.Feature#WriterUtilDateAsMillis} to any
 * {@code toJson} overload that accepts features - the output is then byte-identical to what
 * {@link JsonMappers} writes - or set {@code setDateFormat("iso8601")} on a {@code JSONWriter.Context} to
 * get an explicit offset. Note that {@code WriterUtilDateAsMillis} covers {@code java.util.Date} only and
 * leaves {@code Timestamp} textual, and that {@code Context.setZoneId} does <i>not</i> fix this - it
 * stabilises the writer but the text still carries no offset. {@code Instant} and {@code OffsetDateTime}
 * are written as ISO-8601 with their own offset and are unaffected. A {@code ZonedDateTime} in a region zone
 * is written as its local date-time plus the region id and <i>no</i> offset - for example
 * {@code "2021-01-01T09:00:00[Asia/Tokyo]"}, which {@code ZonedDateTime.parse} rejects - and is read back
 * with the earlier offset of a daylight-saving overlap, so a value written with the later offset comes back
 * as a different instant. The offsetless form is a property of the <i>format</i>, not of this class:
 * {@link JsonUtil}'s reader drifts on the same text.</p>
 *
 * <p><b>Non-finite values are silently lost.</b> {@code NaN}, {@code Infinity} and {@code -Infinity} are
 * serialized as JSON {@code null} - JSON itself cannot represent them - and become indistinguishable from
 * each other and from a genuine {@code null}. Reading such a document back gives {@code 0.0} where the
 * target is a primitive {@code double}/{@code float} (including {@code double[]}), and {@code null}
 * everywhere else: a boxed {@link Double} property, a {@code Map} value, a {@code List} element or a bare
 * top-level {@link Double}. No exception is raised on either side. Pass
 * {@link com.alibaba.fastjson2.JSONWriter.Feature#WriteFloatSpecialAsString} to any {@code toJson} overload
 * that accepts features to get a lossless document instead - its output is identical to what
 * {@link JsonMappers} writes by default and reads back unchanged. For comparison: {@code JsonMappers} writes
 * the quoted strings {@code "NaN"}/{@code "Infinity"}, {@link XmlMappers} writes bare {@code NaN}/
 * {@code Infinity} text, and {@link JsonUtil} rejects non-finite values with a {@code JSONException}.</p>
 *
 * <p><b>Number types when the target is {@code Map} or {@code Object}.</b> A JSON decimal is bound to a
 * {@link java.math.BigDecimal} here, not a {@link Double} - so {@code 1.5} comes back as
 * {@code BigDecimal}, and {@code -0.0} comes back as {@code BigDecimal 0.0} with its sign lost.
 * {@link JsonMappers} binds the same input to {@link Double} and preserves the sign. Integers agree across
 * both ({@code int}-range to {@link Integer}, wider to {@link Long}, beyond {@code long} to
 * {@link java.math.BigInteger}). Code that casts the result of {@code fromJson(json, Map.class).get(key)}
 * to a concrete numeric type is therefore not portable between the two facades; deserialize into a typed
 * bean when the numeric type matters.</p>
 *
 * <p><b>File failures:</b> a directory target is rejected with an {@link IllegalArgumentException}
 * by {@code IOUtil}'s argument check. Other failures opening or closing the file surface as this
 * library's {@link com.landawn.abacus.exception.UncheckedIOException}; failures writing JSON are
 * wrapped by FastJSON2 in a {@link com.alibaba.fastjson2.JSONException}.</p>
 *
 * <p><b>Byte input must be UTF-8 without a byte-order mark.</b> The {@code byte[]} overloads assume UTF-8:
 * a document carrying a BOM (UTF-8 or UTF-16) fails with a
 * {@link com.alibaba.fastjson2.JSONException}, but a UTF-16 document <i>without</i> a BOM is not reliably
 * rejected: FastJSON2 skips the zero bytes between tokens, so a small one such as {@code {"a":"bc"}} parses
 * without an exception into a key and a value that contain NUL ({@code U+0000}) characters, or into a bean
 * whose properties all keep their defaults. {@link JsonMappers} does not share this restriction - Jackson
 * auto-detects the encoding and skips a BOM - so a file that {@code JsonMappers} reads may still be rejected
 * here. Strip the BOM, or decode to a {@code String} yourself, before calling.</p>
 *
 * <p><b>File output:</b> the {@code toJson(..., File, ...)} overloads create any missing parent directories
 * of the target file and truncate an existing file. {@link JsonMappers} requires the parent directory to
 * already exist. Truncation happens before serialization runs, so a call that throws part-way leaves the
 * target empty or partially written and its previous content gone. Serialize to a {@code String} first
 * to avoid truncating the destination on a serialization failure; this does not protect against an
 * I/O failure while writing the resulting text.</p>
 *
 * <p><b>Security:</b> This class does not enable automatic type resolution. Enabling
 * {@link JSONReader.Feature#SupportAutoType} allows JSON input to influence the Java type being
 * instantiated; do not enable it for untrusted input without an appropriately restrictive type policy.</p>
 *
 * @see com.alibaba.fastjson2.JSON
 * @see com.alibaba.fastjson2.JSONWriter.Feature
 * @see com.alibaba.fastjson2.JSONReader.Feature
 */
public final class FastJson {

    /**
     * Private constructor to prevent instantiation of this utility class.
     */
    private FastJson() {
        // Utility class - prevent instantiation
    }

    /**
     * Validates a byte-array range before passing it to FastJSON2.
     *
     * @throws IllegalArgumentException if {@code json} is {@code null} or {@code length} is negative
     * @throws IndexOutOfBoundsException if {@code offset} is negative or the requested range exceeds {@code json.length}
     */
    private static void checkByteRange(final byte[] json, final int offset, final int length) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(json, cs.json);
        N.checkFromIndexSize(offset, length, json.length);
    }

    /**
     * Converts the specified object to its JSON string representation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Person person = new Person("John", 30);
     * String json = FastJson.toJson(person);
     * // Result: {"age":30,"name":"John"}
     * }</pre>
     *
     * @param obj the object to be converted to JSON string
     * @return the JSON string representation of the object, or the literal string {@code "null"} if the object is {@code null}
     * @throws JSONException if FastJSON2 cannot serialize {@code obj} using the selected configuration
     */
    public static String toJson(final Object obj) throws JSONException {
        return JSON.toJSONString(obj);
    }

    /**
     * Converts the specified object to its JSON string representation with optional pretty formatting.
     * When pretty formatting is enabled, the JSON output will be formatted with proper indentation
     * and line breaks for improved readability.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Person person = new Person("John", 30);
     * String json = FastJson.toJson(person, true);
     * // Result (pretty formatted; FastJSON2 indents with tabs and puts no space after the colon):
     * // {
     * //     "age":30,
     * //     "name":"John"
     * // }
     * }</pre>
     *
     * @param obj the object to be converted to JSON string
     * @param prettyFormat {@code true} to enable pretty formatting with indentation and line breaks, {@code false} for compact output
     * @return the pretty-formatted or compact JSON string representation of the object,
     *         or the literal string {@code "null"} if {@code obj} is {@code null}
     * @throws JSONException if FastJSON2 cannot serialize {@code obj} using the selected configuration
     */
    public static String toJson(final Object obj, final boolean prettyFormat) throws JSONException {
        return prettyFormat ? JSON.toJSONString(obj, JSONWriter.Feature.PrettyFormat) : JSON.toJSONString(obj);
    }

    /**
     * Converts the specified object to its JSON string representation using the specified JSONWriter features.
     * This method allows fine-grained control over the JSON serialization process by specifying various
     * writer features such as pretty formatting, {@code null} value handling, date formatting, etc.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Person person = new Person("John", 30);
     * String json = FastJson.toJson(person, JSONWriter.Feature.PrettyFormat, JSONWriter.Feature.WriteNulls);
     * }</pre>
     *
     * @param obj the object to be converted to JSON string
     * @param features variable number of JSONWriter features to control serialization behavior
     * @return the JSON string representation of the object with the specified features applied,
     *         or the literal string {@code "null"} if {@code obj} is {@code null}
     * @throws IllegalArgumentException if {@code features} is {@code null} or contains a {@code null} element
     * @throws JSONException if FastJSON2 cannot serialize {@code obj} using the selected configuration
     */
    public static String toJson(final Object obj, final JSONWriter.Feature... features) throws IllegalArgumentException, JSONException {
        checkFeatures(features);

        return JSON.toJSONString(obj, features);
    }

    /**
     * Converts the specified object to its JSON string representation using the specified JSONWriter context.
     * The context provides comprehensive control over serialization behavior including custom serializers,
     * date formats, filters, and other serialization settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JSONWriter.Context context = new JSONWriter.Context();
     * context.setDateFormat("yyyy-MM-dd");
     * String json = FastJson.toJson(person, context);
     * }</pre>
     *
     * @param obj the object to be converted to JSON string
     * @param context the JSONWriter context containing serialization configuration
     * @return the JSON string representation of the object using the specified context,
     *         or the literal string {@code "null"} if {@code obj} is {@code null}
     * @throws IllegalArgumentException if {@code context} is {@code null}
     * @throws JSONException if FastJSON2 cannot serialize {@code obj} using the selected configuration
     */
    public static String toJson(final Object obj, final JSONWriter.Context context) throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(context, cs.context);

        return JSON.toJSONString(obj, context);
    }

    /**
     * Serializes the specified object to JSON and writes it to the specified file.
     * This method creates or overwrites the target file with the JSON representation of the object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Person person = new Person("John", 30);
     * FastJson.toJson(person, new File("person.json"));
     * }</pre>
     *
     * @param obj the object to be serialized to JSON
     * @param output the file where the JSON will be written
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if {@code output} is a directory
     * @throws UncheckedIOException if opening or closing the output file fails
     * @throws JSONException if FastJSON2 cannot serialize {@code obj} using the selected configuration,
     *         or writing the JSON to the file fails
     */
    public static void toJson(final Object obj, final File output) throws IllegalArgumentException, UncheckedIOException, JSONException {
        N.checkArgNotNull(output, cs.output);

        try (OutputStream out = IOUtil.newFileOutputStream(output)) {
            JSON.writeTo(out, obj);
        } catch (final IOException e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Serializes the specified object to JSON and writes it to the specified file using the given JSONWriter features.
     * This method provides control over the serialization format while writing directly to a file.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Person person = new Person("John", 30);
     * FastJson.toJson(person, new File("person.json"), JSONWriter.Feature.PrettyFormat);
     * }</pre>
     *
     * @param obj the object to be serialized to JSON
     * @param output the file where the JSON will be written
     * @param features variable number of JSONWriter features to control serialization behavior
     * @throws IllegalArgumentException if {@code output} or {@code features} is {@code null}, {@code features} contains a {@code null} element, or {@code output} is a directory
     * @throws UncheckedIOException if opening or closing the output file fails
     * @throws JSONException if FastJSON2 cannot serialize {@code obj} using the selected configuration,
     *         or writing the JSON to the file fails
     */
    public static void toJson(final Object obj, final File output, final JSONWriter.Feature... features)
            throws IllegalArgumentException, UncheckedIOException, JSONException {
        N.checkArgNotNull(output, cs.output);
        checkFeatures(features);

        try (OutputStream out = IOUtil.newFileOutputStream(output)) {
            JSON.writeTo(out, obj, features);
        } catch (final IOException e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Serializes the specified object to JSON and writes it to the specified file using the given JSONWriter context.
     * This method provides comprehensive control over the serialization process while writing directly to a file.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JSONWriter.Context context = new JSONWriter.Context();
     * context.setDateFormat("yyyy-MM-dd");
     * FastJson.toJson(person, new File("person.json"), context);
     * }</pre>
     *
     * @param obj the object to be serialized to JSON
     * @param output the file where the JSON will be written
     * @param context the JSONWriter context containing serialization configuration
     * @throws IllegalArgumentException if {@code output} or {@code context} is {@code null}, or if {@code output} is a directory
     * @throws UncheckedIOException if opening or closing the output file fails
     * @throws JSONException if FastJSON2 cannot serialize {@code obj} using the selected configuration,
     *         or writing the JSON to the file fails
     */
    public static void toJson(final Object obj, final File output, final JSONWriter.Context context)
            throws IllegalArgumentException, UncheckedIOException, JSONException {
        N.checkArgNotNull(output, cs.output);
        N.checkArgNotNull(context, cs.context);

        try (OutputStream out = IOUtil.newFileOutputStream(output)) {
            JSON.writeTo(out, obj, context);
        } catch (final IOException e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Serializes the specified object to JSON and writes it to the specified OutputStream.
     * The caller is responsible for managing the OutputStream lifecycle (opening and closing).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Person person = new Person("John", 30);
     * try (OutputStream output = new java.io.FileOutputStream("person.json")) {
     *     FastJson.toJson(person, output);
     * }
     * }</pre>
     *
     * @param obj the object to be serialized to JSON
     * @param output the OutputStream where the JSON will be written
     * @throws IllegalArgumentException if {@code output} is {@code null}
     * @throws JSONException if FastJSON2 cannot serialize {@code obj} using the selected configuration
     *         or writing JSON to {@code output} fails
     */
    public static void toJson(final Object obj, final OutputStream output) throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(output, cs.output);

        JSON.writeTo(output, obj);
    }

    /**
     * Serializes the specified object to JSON and writes it to the specified OutputStream using the given JSONWriter features.
     * The caller is responsible for managing the OutputStream lifecycle.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Person person = new Person("John", 30);
     * FastJson.toJson(person, outputStream, JSONWriter.Feature.PrettyFormat);
     * }</pre>
     *
     * @param obj the object to be serialized to JSON
     * @param output the OutputStream where the JSON will be written
     * @param features variable number of JSONWriter features to control serialization behavior
     * @throws IllegalArgumentException if {@code output} or {@code features} is {@code null}, or {@code features} contains a {@code null} element
     * @throws JSONException if FastJSON2 cannot serialize {@code obj} using the selected configuration
     *         or writing JSON to {@code output} fails
     */
    public static void toJson(final Object obj, final OutputStream output, final JSONWriter.Feature... features)
            throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(output, cs.output);
        checkFeatures(features);

        JSON.writeTo(output, obj, features);
    }

    /**
     * Serializes the specified object to JSON and writes it to the specified OutputStream using the given JSONWriter context.
     * The caller is responsible for managing the OutputStream lifecycle.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JSONWriter.Context context = new JSONWriter.Context();
     * FastJson.toJson(person, outputStream, context);
     * }</pre>
     *
     * @param obj the object to be serialized to JSON
     * @param output the OutputStream where the JSON will be written
     * @param context the JSONWriter context containing serialization configuration
     * @throws IllegalArgumentException if {@code output} or {@code context} is {@code null}
     * @throws JSONException if FastJSON2 cannot serialize {@code obj} using the selected configuration
     *         or writing JSON to {@code output} fails
     */
    public static void toJson(final Object obj, final OutputStream output, final JSONWriter.Context context) throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(output, cs.output);
        N.checkArgNotNull(context, cs.context);

        JSON.writeTo(output, obj, context);
    }

    /**
     * Serializes the specified object to JSON and writes it to the specified Writer.
     * The JSON string is first generated in memory and then written to the Writer.
     * The caller is responsible for managing the Writer lifecycle.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Person person = new Person("John", 30);
     * try (Writer output = new java.io.FileWriter("person.json")) {
     *     FastJson.toJson(person, output);
     * }
     * }</pre>
     *
     * @param obj the object to be serialized to JSON
     * @param output the Writer where the JSON will be written
     * @throws IllegalArgumentException if {@code output} is {@code null}
     * @throws JSONException if FastJSON2 cannot serialize {@code obj} using the selected configuration
     * @throws UncheckedIOException if writing the serialized JSON to {@code output} fails
     */
    public static void toJson(final Object obj, final Writer output) throws IllegalArgumentException, UncheckedIOException, JSONException {
        N.checkArgNotNull(output, cs.output);

        writeJson(output, JSON.toJSONString(obj));
    }

    /**
     * Serializes the specified object to JSON and writes it to the specified Writer using the given JSONWriter features.
     * The JSON string is generated with the specified features and then written to the Writer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Person person = new Person("John", 30);
     * FastJson.toJson(person, writer, JSONWriter.Feature.PrettyFormat);
     * }</pre>
     *
     * @param obj the object to be serialized to JSON
     * @param output the Writer where the JSON will be written
     * @param features variable number of JSONWriter features to control serialization behavior
     * @throws IllegalArgumentException if {@code output} or {@code features} is {@code null}, or {@code features} contains a {@code null} element
     * @throws JSONException if FastJSON2 cannot serialize {@code obj} using the selected configuration
     * @throws UncheckedIOException if writing the serialized JSON to {@code output} fails
     */
    public static void toJson(final Object obj, final Writer output, final JSONWriter.Feature... features)
            throws IllegalArgumentException, UncheckedIOException, JSONException {
        N.checkArgNotNull(output, cs.output);
        checkFeatures(features);

        writeJson(output, JSON.toJSONString(obj, features));
    }

    /**
     * Serializes the specified object to JSON and writes it to the specified Writer using the given JSONWriter context.
     * The JSON string is generated with the specified context and then written to the Writer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JSONWriter.Context context = new JSONWriter.Context();
     * FastJson.toJson(person, writer, context);
     * }</pre>
     *
     * @param obj the object to be serialized to JSON
     * @param output the Writer where the JSON will be written
     * @param context the JSONWriter context containing serialization configuration
     * @throws IllegalArgumentException if {@code output} or {@code context} is {@code null}
     * @throws JSONException if FastJSON2 cannot serialize {@code obj} using the selected configuration
     * @throws UncheckedIOException if writing the serialized JSON to {@code output} fails
     */
    public static void toJson(final Object obj, final Writer output, final JSONWriter.Context context)
            throws IllegalArgumentException, UncheckedIOException, JSONException {
        N.checkArgNotNull(output, cs.output);
        N.checkArgNotNull(context, cs.context);

        writeJson(output, JSON.toJSONString(obj, context));
    }

    private static void writeJson(final Writer output, final String json) {
        try {
            output.write(json);
        } catch (final IOException e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Deserializes JSON from a byte array into an object of the specified target type.
     * This method is useful when working with JSON data received as byte arrays, such as
     * from network communications or binary storage.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] jsonBytes = "{\"name\":\"John\",\"age\":30}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
     * Person person = FastJson.fromJson(jsonBytes, Person.class);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the UTF-8 byte array containing JSON data; may be {@code null}
     * @param targetType the Class object representing the target type
     * @return the deserialized object of type T, or {@code null} if {@code json} is {@code null}, empty, or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code targetType} is {@code null}
     * @throws JSONException if the JSON is malformed or cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final byte[] json, final Class<? extends T> targetType) throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(targetType, cs.targetType);

        if (isFloatingPoint(targetType) && json != null && json.length > 0) {
            return readFloatingPoint(JSONReader.of(json), targetType, false);
        }

        return JSON.parseObject(json, targetType);
    }

    /**
     * Deserializes JSON from a byte array segment into an object of the specified target type.
     * This method allows parsing JSON from a specific portion of a byte array, which is useful
     * when the JSON data is embedded within a larger byte array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] buffer = "prefix{\"name\":\"John\",\"age\":30}suffix".getBytes(java.nio.charset.StandardCharsets.UTF_8);
     * Person person = FastJson.fromJson(buffer, 6, 24, Person.class);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the UTF-8 byte array containing JSON data
     * @param offset the starting position in the byte array
     * @param length the number of bytes to read from the starting position
     * @param targetType the Class object representing the target type
     * @return the deserialized object of type T, or {@code null} if {@code length} is {@code 0} or the JSON segment represents {@code null}
     * @throws IllegalArgumentException if {@code json} or {@code targetType} is {@code null}, or {@code length} is negative
     * @throws IndexOutOfBoundsException if {@code offset} is negative, or if {@code offset + length}
     *         is greater than {@code json.length}
     * @throws JSONException if the JSON is malformed or cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final byte[] json, final int offset, final int length, final Class<? extends T> targetType)
            throws IllegalArgumentException, IndexOutOfBoundsException, JSONException {
        checkByteRange(json, offset, length);
        N.checkArgNotNull(targetType, cs.targetType);

        if (isFloatingPoint(targetType) && length > 0) {
            return readFloatingPoint(JSONReader.of(json, offset, length), targetType, false);
        }

        return JSON.parseObject(json, offset, length, targetType);
    }

    /**
     * Deserializes JSON from a string into an object of the specified target type.
     * This is the most commonly used deserialization method for simple object types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "{\"name\":\"John\",\"age\":30}";
     * Person person = FastJson.fromJson(json, Person.class);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the JSON string to be deserialized; may be {@code null}
     * @param targetType the Class object representing the target type
     * @return the deserialized object of type T, or {@code null} if {@code json} is {@code null}, empty, or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code targetType} is {@code null}
     * @throws JSONException if the JSON is malformed or cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final String json, final Class<? extends T> targetType) throws IllegalArgumentException, JSONException {
        return fromJson(json, (Type) targetType);
    }

    /**
     * Deserializes JSON from a string into an object of the specified target type using the given JSONReader features.
     * This method allows customization of the deserialization process through various reader features.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "{\"name\":\"John\",\"age\":30}";
     * Person person = FastJson.fromJson(json, Person.class, JSONReader.Feature.SupportSmartMatch);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the JSON string to be deserialized; may be {@code null}
     * @param targetType the Class object representing the target type
     * @param features variable number of JSONReader features to control deserialization behavior
     * @return the deserialized object of type T, or {@code null} if {@code json} is {@code null}, empty, or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code targetType} or {@code features} is {@code null}, or {@code features} contains a {@code null} element
     * @throws JSONException if the JSON is malformed or cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final String json, final Class<? extends T> targetType, final JSONReader.Feature... features)
            throws IllegalArgumentException, JSONException {
        return fromJson(json, (Type) targetType, features);
    }

    /**
     * Deserializes JSON from a string into an object of the specified target type using the given JSONReader context.
     * The context provides comprehensive control over deserialization behavior including custom deserializers,
     * date formats, and other parsing settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JSONReader.Context context = new JSONReader.Context();
     * Person person = FastJson.fromJson(json, Person.class, context);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the JSON string to be deserialized; may be {@code null}
     * @param targetType the Class object representing the target type
     * @param context the JSONReader context containing deserialization configuration
     * @return the deserialized object of type T, or {@code null} if {@code json} is {@code null}, empty, or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code targetType} or {@code context} is {@code null}
     * @throws JSONException if the JSON is malformed or cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final String json, final Class<? extends T> targetType, final JSONReader.Context context)
            throws IllegalArgumentException, JSONException {
        return fromJson(json, (Type) targetType, context);
    }

    /**
     * Deserializes JSON from a string into an object of the specified target Type.
     * This method is useful for deserializing generic types or complex type structures
     * where Class objects are insufficient.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "[{\"name\":\"John\"},{\"name\":\"Jane\"}]";
     * Type listType = new TypeReference<List<Person>>(){}.getType();
     * List<Person> people = FastJson.fromJson(json, listType);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the JSON string to be deserialized; may be {@code null}
     * @param targetType the Type object representing the target type
     * @return the deserialized object of type T, or {@code null} if {@code json} is {@code null}, empty, or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code targetType} is {@code null}
     * @throws JSONException if the JSON is malformed or cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final String json, final Type targetType) throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(targetType, cs.targetType);

        if (isFloatingPoint(targetType) && json != null && !json.isEmpty()) {
            return readFloatingPoint(JSONReader.of(json), targetType, false);
        }

        return JSON.parseObject(json, targetType);
    }

    /**
     * Deserializes JSON from a string into an object of the specified target Type using the given JSONReader features.
     * This method combines the flexibility of Type-based deserialization with customizable reader features.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type listType = new TypeReference<List<Person>>(){}.getType();
     * List<Person> people = FastJson.fromJson(json, listType, JSONReader.Feature.SupportSmartMatch);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the JSON string to be deserialized; may be {@code null}
     * @param targetType the Type object representing the target type
     * @param features variable number of JSONReader features to control deserialization behavior
     * @return the deserialized object of type T, or {@code null} if {@code json} is {@code null}, empty, or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code targetType} or {@code features} is {@code null}, or {@code features} contains a {@code null} element
     * @throws JSONException if the JSON is malformed or cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final String json, final Type targetType, final JSONReader.Feature... features)
            throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(targetType, cs.targetType);
        checkFeatures(features);

        if (isFloatingPoint(targetType) && json != null && !json.isEmpty()) {
            return readFloatingPoint(JSONReader.of(json, JSONFactory.createReadContext(features)), targetType, false);
        }

        return JSON.parseObject(json, targetType, features);
    }

    /**
     * Deserializes JSON from a string into an object of the specified target Type using the given JSONReader context.
     * This method provides the most comprehensive control over Type-based deserialization.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JSONReader.Context context = new JSONReader.Context();
     * Type listType = new TypeReference<List<Person>>(){}.getType();
     * List<Person> people = FastJson.fromJson(json, listType, context);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the JSON string to be deserialized; may be {@code null}
     * @param targetType the Type object representing the target type
     * @param context the JSONReader context containing deserialization configuration
     * @return the deserialized object of type T, or {@code null} if {@code json} is {@code null}, empty, or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code targetType} or {@code context} is {@code null}
     * @throws JSONException if the JSON is malformed or cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final String json, final Type targetType, final JSONReader.Context context) throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(targetType, cs.targetType);
        N.checkArgNotNull(context, cs.context);

        if (isFloatingPoint(targetType) && json != null && !json.isEmpty()) {
            return readFloatingPoint(JSONReader.of(json, context), targetType, false);
        }

        return JSON.parseObject(json, targetType, context);
    }

    /**
     * Deserializes JSON from a string into an object of the type specified by the TypeReference.
     * TypeReference is particularly useful for preserving generic type information that would
     * otherwise be lost due to type erasure.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "[{\"name\":\"John\"},{\"name\":\"Jane\"}]";
     * List<Person> people = FastJson.fromJson(json, new TypeReference<List<Person>>(){});
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the JSON string to be deserialized; may be {@code null}
     * @param typeReference the TypeReference object containing type information
     * @return the deserialized object of type T, or {@code null} if {@code json} is {@code null}, empty, or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code typeReference} is {@code null}
     * @throws JSONException if the JSON is malformed or cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final String json, final TypeReference<T> typeReference) throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(typeReference, cs.typeReference);

        return fromJson(json, typeReference.getType());
    }

    /**
     * Deserializes JSON from a string into an object of the type specified by the TypeReference using the given JSONReader features.
     * This method combines the type safety of TypeReference with customizable reader features.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "[{\"name\":\"John\"},{\"name\":\"Jane\"}]";
     * List<Person> people = FastJson.fromJson(json, new TypeReference<List<Person>>(){}, JSONReader.Feature.SupportSmartMatch);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the JSON string to be deserialized; may be {@code null}
     * @param typeReference the TypeReference object containing type information
     * @param features variable number of JSONReader features to control deserialization behavior
     * @return the deserialized object of type T, or {@code null} if {@code json} is {@code null}, empty, or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code typeReference} or {@code features} is {@code null}, or {@code features} contains a {@code null} element
     * @throws JSONException if the JSON is malformed or cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final String json, final TypeReference<T> typeReference, final JSONReader.Feature... features)
            throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(typeReference, cs.typeReference);

        return fromJson(json, typeReference.getType(), features);
    }

    /**
     * Deserializes JSON from a string into an object of the type specified by the TypeReference using the given JSONReader context.
     * This method provides comprehensive control over TypeReference-based deserialization.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JSONReader.Context context = new JSONReader.Context();
     * List<Person> people = FastJson.fromJson(json, new TypeReference<List<Person>>(){}, context);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the JSON string to be deserialized; may be {@code null}
     * @param typeReference the TypeReference object containing type information
     * @param context the JSONReader context containing deserialization configuration
     * @return the deserialized object of type T, or {@code null} if {@code json} is {@code null}, empty, or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code typeReference} or {@code context} is {@code null}
     * @throws JSONException if the JSON is malformed or cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final String json, final TypeReference<T> typeReference, final JSONReader.Context context)
            throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(typeReference, cs.typeReference);

        return fromJson(json, typeReference.getType(), context);
    }

    /**
     * Deserializes JSON from a Reader into an object of the specified target type.
     * This method is useful when reading JSON from various input sources such as files,
     * network streams, or other character-based input sources.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new java.io.FileReader("person.json")) {
     *     Person person = FastJson.fromJson(reader, Person.class);
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the caller-owned Reader containing JSON data; this method never closes it
     * @param targetType the Class object representing the target type
     * @return the deserialized object of type T, or {@code null} if {@code json} is empty or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code json} or {@code targetType} is {@code null}
     * @throws JSONException if reading {@code json} fails, the JSON is malformed, or it cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final Reader json, final Class<? extends T> targetType) throws IllegalArgumentException, JSONException {
        return fromJson(json, (Type) targetType);
    }

    /**
     * Deserializes JSON from a Reader into an object of the specified target type using the given JSONReader features.
     * This method allows customization of the deserialization process when reading from character-based sources.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new java.io.FileReader("person.json")) {
     *     Person person = FastJson.fromJson(reader, Person.class, JSONReader.Feature.SupportSmartMatch);
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the caller-owned Reader containing JSON data; this method never closes it
     * @param targetType the Class object representing the target type
     * @param features variable number of JSONReader features to control deserialization behavior
     * @return the deserialized object of type T, or {@code null} if {@code json} is empty or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code json}, {@code targetType}, or {@code features} is {@code null}, or {@code features} contains a {@code null} element
     * @throws JSONException if reading {@code json} fails, the JSON is malformed, or it cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final Reader json, final Class<? extends T> targetType, final JSONReader.Feature... features)
            throws IllegalArgumentException, JSONException {
        return fromJson(json, (Type) targetType, features);
    }

    /**
     * Deserializes JSON from a Reader into an object of the specified target type using the given JSONReader context.
     * This method reads the entire content of the Reader into a string first, then parses it with the
     * specified context. The caller is responsible for closing the Reader.
     *
     * <p><b>Note:</b> This method is marked {@link Beta} because it buffers the full Reader content
     * into memory before parsing, which may be unsuitable for very large inputs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JSONReader.Context context = new JSONReader.Context();
     * Person person = FastJson.fromJson(reader, Person.class, context);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the caller-owned Reader containing JSON data; this method never closes it; its full content is read into memory
     * @param targetType the Class object representing the target type
     * @param context the JSONReader context containing deserialization configuration
     * @return the deserialized object of type T, or {@code null} if {@code json} is empty or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code json}, {@code targetType}, or {@code context} is {@code null}
     * @throws UncheckedIOException if reading the JSON text from {@code json} fails
     * @throws JSONException if the buffered JSON is malformed or cannot be bound to the requested type
     */
    @MayReturnNull
    @Beta
    public static <T> T fromJson(final Reader json, final Class<? extends T> targetType, final JSONReader.Context context)
            throws IllegalArgumentException, UncheckedIOException, JSONException {
        return fromJson(json, (Type) targetType, context);
    }

    /**
     * Deserializes JSON from a Reader into an object of the specified target Type.
     * This method is useful for deserializing generic types or complex type structures
     * from character-based input sources.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new java.io.FileReader("people.json")) {
     *     Type listType = new TypeReference<List<Person>>(){}.getType();
     *     List<Person> people = FastJson.fromJson(reader, listType);
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the caller-owned Reader containing JSON data; this method never closes it
     * @param targetType the Type object representing the target type
     * @return the deserialized object of type T, or {@code null} if {@code json} is empty or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code json} or {@code targetType} is {@code null}
     * @throws JSONException if reading {@code json} fails, the JSON is malformed, or it cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final Reader json, final Type targetType) throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(json, cs.json);
        N.checkArgNotNull(targetType, cs.targetType);

        if (isFloatingPoint(targetType)) {
            return readFloatingPoint(JSONReader.of(InternalUtil.checkedInput(json, false)), targetType, true);
        }

        return JSON.parseObject(InternalUtil.checkedInput(json, false), targetType);
    }

    /**
     * Deserializes JSON from a Reader into an object of the specified target Type using the given JSONReader features.
     * This method combines the flexibility of Type-based deserialization with customizable reader features
     * for character-based input sources.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new java.io.FileReader("people.json")) {
     *     Type listType = new TypeReference<List<Person>>(){}.getType();
     *     List<Person> people = FastJson.fromJson(reader, listType, JSONReader.Feature.SupportSmartMatch);
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the caller-owned Reader containing JSON data; this method never closes it
     * @param targetType the Type object representing the target type
     * @param features variable number of JSONReader features to control deserialization behavior
     * @return the deserialized object of type T, or {@code null} if {@code json} is empty or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code json}, {@code targetType}, or {@code features} is {@code null}, or {@code features} contains a {@code null} element
     * @throws JSONException if reading {@code json} fails, the JSON is malformed, or it cannot be bound to the requested type
     */
    @MayReturnNull
    public static <T> T fromJson(final Reader json, final Type targetType, final JSONReader.Feature... features)
            throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(json, cs.json);
        N.checkArgNotNull(targetType, cs.targetType);
        checkFeatures(features);

        if (isFloatingPoint(targetType)) {
            return readFloatingPoint(JSONReader.of(InternalUtil.checkedInput(json, false), JSONFactory.createReadContext(features)), targetType, true);
        }

        return JSON.parseObject(InternalUtil.checkedInput(json, false), targetType, features);
    }

    private static void checkFeatures(final Object[] features) throws IllegalArgumentException {
        N.checkArgNotNull(features, cs.features);

        for (int i = 0; i < features.length; i++) {
            if (features[i] == null) {
                throw new IllegalArgumentException("features[" + i + "] cannot be null");
            }
        }
    }

    /**
     * Deserializes JSON from a Reader into an object of the specified target Type using the given JSONReader context.
     * This method reads the entire content of the Reader into a string first, then parses it with the
     * specified context. The caller is responsible for closing the Reader.
     *
     * <p><b>Note:</b> This method is marked {@link Beta} because it buffers the full Reader content
     * into memory before parsing, which may be unsuitable for very large inputs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JSONReader.Context context = new JSONReader.Context();
     * Type listType = new TypeReference<List<Person>>(){}.getType();
     * List<Person> people = FastJson.fromJson(reader, listType, context);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param json the caller-owned Reader containing JSON data; this method never closes it; its full content is read into memory
     * @param targetType the Type object representing the target type
     * @param context the JSONReader context containing deserialization configuration
     * @return the deserialized object of type T, or {@code null} if {@code json} is empty or represents JSON {@code null}
     * @throws IllegalArgumentException if {@code json}, {@code targetType}, or {@code context} is {@code null}
     * @throws UncheckedIOException if reading the JSON text from {@code json} fails
     * @throws JSONException if the buffered JSON is malformed or cannot be bound to the requested type
     */
    @MayReturnNull
    @Beta
    public static <T> T fromJson(final Reader json, final Type targetType, final JSONReader.Context context)
            throws IllegalArgumentException, UncheckedIOException, JSONException {
        N.checkArgNotNull(json, cs.json);
        N.checkArgNotNull(targetType, cs.targetType);
        N.checkArgNotNull(context, cs.context);

        return fromJson(IOUtil.readAllToString(InternalUtil.checkedInput(json, false)), targetType, context);
    }

    private static boolean isFloatingPoint(final Type type) {
        return type == Double.class || type == double.class || type == Float.class || type == float.class;
    }

    // FastJSON2's built-in floating-point readers can scan past a top-level closing quote,
    // even into the suffix of a byte range. Decode the token once, within the reader's bounds.
    @SuppressWarnings("unchecked")
    private static <T> T readFloatingPoint(final JSONReader reader, final Type targetType, final boolean allowBlank) {
        try (reader) {
            if (allowBlank && reader.isEnd()) {
                return null;
            }

            final ObjectReader<?> objectReader = reader.getObjectReader(targetType);
            final boolean builtIn = FloatingPointReaders.isBuiltIn(objectReader);
            final T result;

            if (reader.isString() && builtIn) {
                result = (T) parseFloatingPoint(reader, targetType);
            } else {
                if ((reader.isNumber() || reader.current() == '.') && builtIn) {
                    checkExponent(reader);
                }

                // Invoke the resolved ObjectReader with targetType as fieldType to match JSON.parseObject;
                // JSONReader.read(Type) passes null for fieldType and would perform a redundant lookup.
                result = (T) objectReader.readObject(reader, targetType, null, 0L);
            }

            if (!reader.isEnd() && !reader.isEnabled(JSONReader.Feature.IgnoreCheckClose)) {
                throw new JSONException(reader.info("Unexpected content after floating-point number"));
            }

            return result;
        }
    }

    // An incomplete exponent makes FastJSON2 read the byte beyond a slice, or a stale character
    // in a pooled Reader buffer. Peek within the declared input and let FastJSON2 do the conversion.
    private static void checkExponent(final JSONReader reader) {
        final JSONReader.SavePoint start = reader.mark();

        try {
            boolean seenDot = reader.current() == '.';
            int offset;
            char ch;

            while (true) {
                offset = reader.getOffset();
                // Use nextWithoutComment() so a trailing '/' (e.g. "1/2" under IgnoreCheckClose)
                // does not trigger FastJSON2 comment parsing before the number reader runs.
                reader.nextWithoutComment();
                ch = reader.current();

                if (reader.getOffset() != offset + 1) {
                    return; // The token ended or was followed by whitespace.
                }

                if (ch >= '0' && ch <= '9') {
                    continue;
                }

                // FastJSON2's floating-point readers consume at most one decimal point before an exponent.
                if (ch == '.' && !seenDot) {
                    seenDot = true;
                    continue;
                }

                break;
            }

            if (ch == 'e' || ch == 'E') {
                offset = reader.getOffset();
                reader.nextWithoutComment();

                if (reader.current() == '+' || reader.current() == '-') {
                    offset++;
                    reader.nextWithoutComment();
                }

                if (reader.getOffset() != offset + 1 || reader.current() < '0' || reader.current() > '9') {
                    throw new JSONException("Missing exponent digits in floating-point number");
                }
            }
        } finally {
            reader.reset(start);
        }
    }

    private static Number parseFloatingPoint(final JSONReader reader, final Type targetType) {
        final String value = reader.readString();

        if (value == null || value.isEmpty()) {
            return null;
        }

        if ("null".equals(value)) {
            if (reader.isEnabled(JSONReader.Feature.ErrorOnNullForPrimitives)) {
                throw new JSONException(reader.info("Cannot parse null as a floating-point number"));
            }

            return null;
        }

        try {
            if (targetType == Float.class || targetType == float.class) {
                return Float.valueOf(value);
            }

            return Double.valueOf(value);
        } catch (final NumberFormatException e) {
            throw new JSONException(reader.info("Invalid floating-point number"), e);
        }
    }

    private static final class FloatingPointReaders {
        private static final ObjectReader<?> DOUBLE;
        private static final ObjectReader<?> FLOAT;

        static {
            // A fresh provider identifies the standard singletons even if the global provider has been customized.
            final ObjectReaderProvider defaults = new ObjectReaderProvider();
            DOUBLE = defaults.getObjectReader(Double.class);
            FLOAT = defaults.getObjectReader(Float.class);
        }

        private static boolean isBuiltIn(final ObjectReader<?> reader) {
            return reader == DOUBLE || reader == FLOAT;
        }
    }
}
