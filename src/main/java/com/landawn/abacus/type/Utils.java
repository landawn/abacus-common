/*
 * Copyright (C) 2018 HaiYang Li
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
import java.io.Closeable;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.Writer;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayDeque;
import java.util.Calendar;
import java.util.Deque;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Objects;

import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.parser.JsonDeserConfig;
import com.landawn.abacus.parser.JsonParser;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.parser.XmlParser;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.Dates;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Strings;

/**
 * Shared conversions for type handlers. Parser state is initialized separately on first use,
 * so a timestamp conversion or a direct JDBC stream read does not construct a parser or probe for XML support.
 */
final class Utils {
    // Timestamp stores a whole-second base in milliseconds. Rounding Long.MIN_VALUE down
    // to that base would overflow even though getTime() can appear to round-trip the input.
    private static final long FIRST_TIMESTAMP_MILLIS = Long.MIN_VALUE / 1000 * 1000;

    // Resolving JSON defaults must not probe XML availability. Callers treat the shared
    // configurations as read-only and create their own copies for per-call changes.
    static final class Json {
        static final JsonParser PARSER = ParserFactory.createJsonParser();
        static final JsonSerConfig CONFIG = JsonSerConfig.create();
        static final JsonDeserConfig READ_CONFIG = JsonDeserConfig.create();
        // The conversion writer accepts raw slots (e.g. a List<String> being converted into
        // List<Base64Encoded>). Ordinary typed writers still require the declared Java type.
        static final JsonSerConfig CONVERSION_CONFIG = JsonSerConfig.create();

        private Json() {
        }
    }

    static final class Xml {
        // XML types can be resolved even when the runtime has no XML parser.
        static final XmlParser PARSER = ParserFactory.isXmlParserAvailable() ? ParserFactory.createXmlParser() : null;

        private Xml() {
        }
    }

    @SuppressWarnings("unchecked")
    static String conversionText(final Type<?> declared, final Object value) {
        if (!declared.javaType().isInstance(value)) {
            return N.stringOf(value);
        }

        // A Pair is also a Map.Entry. Matching roots use the target shape even when a
        // more specific runtime type would turn a one-entry object into a JSON array.
        final Type<Object> handler = (Type<Object>) TypeFactory.effectiveHandler(declared);
        if (!TypeFactory.isBuiltInHandler(handler)) {
            return handler.stringOf(value);
        }
        if (handler instanceof SingleValueType<?> wrapper && wrapper.valueUsesArguments) {
            return wrapper.conversionText(value);
        }
        if (handler.isMap() || handler.isCollection() || handler.isObjectArray()) {
            return serializeNamedContainer(handler, value, Json.CONVERSION_CONFIG);
        }
        if (TypeFactory.isTupleHandler(handler)) {
            return serializeTuple(handler, value, Json.CONVERSION_CONFIG);
        }
        return handler.stringOf(value);
    }

    static String serializeNamedContainer(final Type<?> type, final Object value, final boolean xml) {
        return serializeNamedContainer(type, value, xml ? null : Json.CONFIG);
    }

    private static String serializeNamedContainer(final Type<?> type, final Object value, final JsonSerConfig jsonConfig) {
        // Each embedded document starts a new parser path. A reference back to the
        // containing map could otherwise check out hundreds of writers before the
        // parser reaches its nesting limit, or exhaust a small thread stack first.
        AbstractTupleType.enterMutableContainer(value, null);
        try {
            return jsonConfig == null ? ParserUtil.serializeContainer(Xml.PARSER, value, type)
                    : ParserUtil.serializeContainer(Json.PARSER, value, type, jsonConfig);
        } finally {
            AbstractTupleType.exitMutableContainer(value);
        }
    }

    /**
     * Parses each tuple slot directly from its original JSON token with the declared type.
     * An Object[] first pass would already have rounded decimal tokens before their types were known.
     *
     * @throws IllegalArgumentException if {@code source} is blank, is not enclosed in {@code '['} and {@code ']'}, has
     *         unbalanced brackets or an unterminated quoted value, does not hold exactly {@code types.size()} elements,
     *         or has an empty element.
     * @throws ParsingException if a slot has invalid JSON syntax
     * @throws RuntimeException if a declared handler rejects a value
     */
    static Object[] parseTupleElements(final String source, final String typeName, final List<Type<?>> types) throws IllegalArgumentException {
        int from = 0;
        int end = source.length();

        while (from < end && Character.isWhitespace(source.charAt(from))) {
            from++;
        }

        while (end > from && Character.isWhitespace(source.charAt(end - 1))) {
            end--;
        }

        final int arity = types.size();

        if (end == from) {
            throw malformedTuple(typeName, "the value is blank");
        }

        if (end - from < 2 || source.charAt(from) != '[' || source.charAt(end - 1) != ']') {
            throw malformedTuple(typeName, "not an array: the value must start with '[' and end with ']'");
        }

        final int[] ends = new int[arity];
        Deque<Character> nesting = null;
        int count = 0;
        char quote = 0;
        boolean escaped = false;

        // Locate slots without interpreting their numbers, escaped strings, or nested containers.
        for (int i = from + 1; i < end - 1; i++) {
            final char ch = source.charAt(i);

            if (quote != 0) {
                if (escaped) {
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == quote) {
                    quote = 0;
                }
            } else if (ch == '"' || ch == '\'') {
                quote = ch;
            } else if (ch == '[' || ch == '{') {
                if (nesting == null) {
                    nesting = new ArrayDeque<>();
                }
                nesting.push(ch);
            } else if (ch == ']' || ch == '}') {
                final char opener = ch == ']' ? '[' : '{';

                if (nesting == null || nesting.isEmpty()) {
                    throw malformedTuple(typeName, "unbalanced brackets: '" + ch + "' at index " + i + " has no matching '" + opener + "'");
                }

                final char opened = nesting.pop();

                if (opened != opener) {
                    throw malformedTuple(typeName, "unbalanced brackets: '" + ch + "' at index " + i + " does not close the enclosing '" + opened + "'");
                }
            } else if (ch == ',' && (nesting == null || nesting.isEmpty())) {
                // Keep counting past the arity so the element-count message below can report how many were found.
                if (count < arity) {
                    ends[count] = i;
                }

                count++;
            }
        }

        if (quote != 0) {
            throw malformedTuple(typeName, "unterminated quoted value: no closing " + quote);
        }

        if (nesting != null && !nesting.isEmpty()) {
            throw malformedTuple(typeName, "unbalanced brackets: unclosed '" + nesting.peek() + "'");
        }

        // "[]" and "[  ]" hold no element at all; every other input has one more slot than separators.
        final int found = count == 0 && isBlankRange(source, from + 1, end - 1) ? 0 : count + 1;

        if (found != arity) {
            throw malformedTuple(typeName, "expected exactly " + arity + (arity == 1 ? " element" : " elements") + " but found " + found);
        }

        if (arity == 0) {
            return N.EMPTY_OBJECT_ARRAY;
        }

        ends[count] = end - 1;
        final Object[] values = new Object[arity];

        for (int i = 0; i < values.length; i++) {
            int start = i == 0 ? from + 1 : ends[i - 1] + 1;
            int stop = ends[i];
            while (start < stop && Character.isWhitespace(source.charAt(start))) {
                start++;
            }

            while (stop > start && Character.isWhitespace(source.charAt(stop - 1))) {
                stop--;
            }

            if (start == stop) {
                throw malformedTuple(typeName, "empty element at index " + i);
            }

            // Decode the original range with its exact handler. A synthetic List<slot> can
            // collide with a registered alias. Preserve null even for primitive and optional slots.
            if (stop - start != 4 || !source.startsWith("null", start)) {
                values[i] = ParserUtil.readJsonValue(source, start, stop, types.get(i));
            }
        }

        return values;
    }

    private static boolean isBlankRange(final String source, final int from, final int to) {
        for (int i = from; i < to; i++) {
            if (!Character.isWhitespace(source.charAt(i))) {
                return false;
            }
        }

        return true;
    }

    // Each rejection names the condition that actually failed: one shared "wrong element count" message
    // reported an unterminated quote or an unbalanced bracket as an arity problem.
    private static IllegalArgumentException malformedTuple(final String typeName, final String reason) {
        return new IllegalArgumentException("Invalid " + typeName + " format: " + reason);
    }

    // The standard JSON writer escapes double quotes. Single-quoted JSON also needs
    // apostrophes escaped; keep XML escaping and the usual double-quoted path intact.
    /**
     * @throws IOException if writing the escaped string content to {@code writer} fails
     */
    static void writeStringContent(final CharacterWriter writer, final String value, final char quotation) throws IOException {
        if (quotation != '\'' || !(writer instanceof BufferedJsonWriter) || value == null || value.indexOf('\'') < 0) {
            writer.writeCharacter(value);
            return;
        }

        int start = 0;

        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) == '\'') {
                writer.writeCharacter(value, start, i - start);
                writer.write("\\'");
                start = i + 1;
            }
        }

        writer.writeCharacter(value, start, value.length() - start);
    }

    /**
     * Writes a slice of the reader's buffer without allocating an intermediate string.
     * Null buffer handling is delegated to the supplied writer.
     *
     * @throws IOException if writing the escaped string content to {@code writer} fails
     * @throws NullPointerException if {@code writer} is {@code null} or disallows a supplied null buffer
     * @throws IndexOutOfBoundsException if the requested slice lies outside {@code value}
     */
    static void writeStringContent(final CharacterWriter writer, final char[] value, final int offset, final int length, final char quotation)
            throws IOException {
        if (quotation != '\'' || !(writer instanceof BufferedJsonWriter) || value == null) {
            writer.writeCharacter(value, offset, length);
            return;
        }

        Objects.checkFromIndexSize(offset, length, value.length);

        int start = offset;
        final int end = offset + length;

        for (int i = offset; i < end; i++) {
            if (value[i] == '\'') {
                writer.writeCharacter(value, start, i - start);
                writer.write("\\'");
                start = i + 1;
            }
        }

        writer.writeCharacter(value, start, end - start);
    }

    /**
     * Reads and releases a character locator. Keep the read failure primary when both reading
     * and releasing fail, including drivers that throw the same unchecked exception twice.
     *
     * @param clob the locator whose ownership is transferred to this method
     * @param lobType the JDBC type name for diagnostics
     * @return its text, or an empty string for an empty locator
     * @throws UncheckedSQLException if the driver cannot read or release the locator
     * @throws UnsupportedOperationException if the text would exceed the maximum string length
     */
    static String readClob(final Clob clob, final String lobType) {
        Throwable failure = null;

        try {
            final long length = clob.length();
            if (length < 0) {
                throw new SQLException("Negative " + lobType + " length: " + length);
            }
            if (length > Integer.MAX_VALUE) {
                throw new UnsupportedOperationException(lobType + " too large to convert to String: " + length + " characters");
            }
            // An empty locator has no position 1. Some drivers reject getSubString(1, 0).
            return length == 0 ? Strings.EMPTY : clob.getSubString(1, (int) length);
        } catch (final SQLException e) {
            final UncheckedSQLException wrapped = new UncheckedSQLException(e);
            failure = wrapped;
            throw wrapped;
        } catch (final RuntimeException | Error e) {
            failure = e;
            throw e;
        } finally {
            JdbcSource.freeAfterRead(clob, failure);
        }
    }

    /**
     * Opens a binary stream and transfers ownership of the supplied {@link Blob} locator
     * to the returned stream. Closing the stream closes the delegate and releases the locator.
     * If opening fails, the locator is freed before the failure propagates.
     *
     * @param blob the {@link Blob} whose binary stream to open; may be {@code null}
     * @return an owning {@link InputStream} over the Blob's content, or {@code null} if {@code blob}
     *         is {@code null} or exposes no binary stream (in which case the locator is freed)
     * @throws SQLException if the binary stream cannot be obtained
     */
    static InputStream openBinaryStream(final Blob blob) throws SQLException {
        if (blob == null) {
            return null;
        }

        final InputStream stream;

        try {
            stream = blob.getBinaryStream();
        } catch (final SQLException | RuntimeException | Error e) {
            freeAfterFailure(blob, e);
            throw e;
        }

        if (stream == null) {
            blob.free();
            return null;
        }

        return new LobInputStream(stream, blob::free, "Blob");
    }

    /**
     * Opens an ASCII stream and transfers ownership of the supplied {@link Clob} locator
     * to the returned stream. Closing the stream closes the delegate and releases the locator.
     * If opening fails, the locator is freed before the failure propagates.
     *
     * @param clob the {@link Clob} whose ASCII stream to open; may be {@code null}
     * @return an owning {@link InputStream} over the Clob's content, or {@code null} if {@code clob}
     *         is {@code null} or exposes no ASCII stream (in which case the locator is freed)
     * @throws SQLException if the ASCII stream cannot be obtained
     */
    static InputStream openAsciiStream(final Clob clob) throws SQLException {
        if (clob == null) {
            return null;
        }

        final InputStream stream;

        try {
            stream = clob.getAsciiStream();
        } catch (final SQLException | RuntimeException | Error e) {
            freeAfterFailure(clob, e);
            throw e;
        }

        if (stream == null) {
            clob.free();
            return null;
        }

        return new LobInputStream(stream, clob::free, "Clob");
    }

    /**
     * Opens a character stream and transfers ownership of the supplied {@link Clob} locator
     * to the returned reader. Closing the reader closes the delegate and releases the locator.
     * If opening fails, the locator is freed before the failure propagates.
     *
     * @param clob the {@link Clob} whose character stream to open; may be {@code null}
     * @return an owning {@link Reader} over the Clob's content, or {@code null} if {@code clob}
     *         is {@code null} or exposes no character stream (in which case the locator is freed)
     * @throws SQLException if the character stream cannot be obtained
     */
    static Reader openCharacterStream(final Clob clob) throws SQLException {
        if (clob == null) {
            return null;
        }

        final Reader reader;

        try {
            reader = clob.getCharacterStream();
        } catch (final SQLException | RuntimeException | Error e) {
            freeAfterFailure(clob, e);
            throw e;
        }

        if (reader == null) {
            clob.free();
            return null;
        }

        return new LobReader(reader, clob::free);
    }

    // Recycle only a borrowed buffer. Its final drain also flushes the destination.
    // For PrintWriter, checkError performs that flush and exposes suppressed I/O failures.
    static BufferedWriter appendWriter(final Writer destination) {
        return destination instanceof BufferedWriter buffered ? buffered : Objectory.createBufferedWriter(InternalUtil.checkedOutput(destination));
    }

    /**
     * Flushes and recycles a temporary buffered writer without masking a failure from the write operation.
     * A checked I/O cause is rethrown as {@link IOException} on success or suppressed on an existing
     * {@code primaryFailure}.
     *
     * @param writer the temporary buffered writer to recycle
     * @param primaryFailure the failure already raised by the write operation, or {@code null} if the
     *                       write succeeded
     * @throws IOException if recycling fails with an underlying checked I/O cause and
     *                     {@code primaryFailure} is {@code null}
     */
    static void recycle(final BufferedWriter writer, final Throwable primaryFailure) throws IOException {
        try {
            Objectory.recycle(writer);
        } catch (final UncheckedIOException e) {
            final Throwable recycleFailure = e.getCause() == null ? e : e.getCause();

            if (primaryFailure == null) {
                if (recycleFailure instanceof IOException ioException) {
                    throw ioException;
                }

                throw e;
            } else if (primaryFailure != recycleFailure) {
                primaryFailure.addSuppressed(recycleFailure);
            }
        } catch (final RuntimeException | Error e) {
            if (primaryFailure == null) {
                throw e;
            } else if (primaryFailure != e) {
                primaryFailure.addSuppressed(e);
            }
        }
    }

    /**
     * Produces the JSON text of a tuple, pair, triple, indexed or timed value.
     *
     * @param <T> the container type
     * @param type the handler with the declared slot types
     * @param value the non-null value to serialize
     * @return the compact JSON array
     * @throws UncheckedIOException if the handler fails while writing a slot
     */
    static <T> String serializeTuple(final Type<T> type, final T value) {
        return serializeTuple(type, value, Json.CONFIG);
    }

    private static <T> String serializeTuple(final Type<T> type, final T value, final JsonSerConfig config) {
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        Throwable failure = null;

        try {
            // The declared handler controls each slot, including named conversions such as
            // BooleanInt. Serializing an Object[] would replace them with runtime handlers.
            type.serializeTo(writer, value, config);
            return writer.toString();
        } catch (final IOException e) {
            final UncheckedIOException unchecked = new UncheckedIOException(e);
            failure = unchecked;
            throw unchecked;
        } catch (final RuntimeException | Error e) {
            failure = e;
            throw e;
        } finally {
            recycle(writer, failure);
        }
    }

    /**
     * Recycles an in-memory JSON writer without masking a failure from serialization.
     * A cleanup failure is rethrown when it is the only failure, or suppressed on the
     * serialization failure otherwise.
     *
     * @param writer the in-memory JSON writer to recycle
     * @param primaryFailure the failure already raised by serialization, or {@code null} if
     *                       serialization succeeded
     */
    static void recycle(final BufferedJsonWriter writer, final Throwable primaryFailure) {
        try {
            Objectory.recycle(writer);
        } catch (final RuntimeException | Error e) {
            if (primaryFailure == null) {
                throw e;
            } else if (primaryFailure != e) {
                primaryFailure.addSuppressed(e);
            }
        }
    }

    // A driver can return an ordinary stream or one that also owns a locator.
    interface JdbcSource extends Closeable {
        /**
         * Releases the stream and its locator without attaching the primary failure back to itself.
         *
         * @param primary the failure already in flight, or null for an ordinary close
         * @throws IOException if closing or releasing the locator fails
         */
        void close(Throwable primary) throws IOException;

        /**
         * Closes an acquired stream after a copy or a failed conversion.
         *
         * @throws UncheckedIOException if closing fails after a successful copy
         */
        static void closeAfterCopy(final Closeable source, final Throwable primary) {
            if (primary != null) {
                // A driver may rethrow the same exception on read, close and free. A try-with-resources
                // statement would replace the read failure with a self-suppression error.
                IOUtil.closeSuppressing(source instanceof JdbcSource lob ? () -> lob.close(primary) : source, primary);
                return;
            }

            try {
                source.close();
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /**
         * Releases a locator after a direct read, keeping a read failure primary.
         *
         * @throws UncheckedSQLException if the driver cannot release the locator after a successful read
         */
        static void freeAfterRead(final Object locator, final Throwable primary) {
            try {
                freeLocator(locator);
            } catch (final SQLException e) {
                final UncheckedSQLException wrapped = new UncheckedSQLException(e);
                if (primary == null) {
                    throw wrapped;
                }
                primary.addSuppressed(wrapped);
            } catch (final RuntimeException | Error e) {
                if (primary == null) {
                    throw e;
                } else if (primary != e) {
                    primary.addSuppressed(e);
                }
            }
        }

        private static void freeLocator(final Object value) throws SQLException {
            if (value instanceof Blob blob) {
                blob.free();
            } else if (value instanceof Clob clob) {
                clob.free();
            } else if (value instanceof java.sql.Array array) {
                array.free();
            } else if (value instanceof java.sql.SQLXML xml) {
                xml.free();
            }
        }
    }

    /**
     * @throws IOException if closing the resource throws IOException, or releasing its JDBC locator throws SQLException after a successful close
     */
    private static void closeAndFree(final Closeable delegate, final FreeAction freeAction, final String lobType, final Throwable primary) throws IOException {
        Throwable failure = null;

        try {
            delegate.close();
        } catch (final IOException | RuntimeException | Error e) {
            failure = e;
        }

        try {
            freeAction.free();
        } catch (final SQLException | RuntimeException | Error e) {
            // Ignore a repeated primary before wrapping or suppressing it. Otherwise even an
            // identity check by the caller would miss the cycle through the cleanup failure.
            if (e != primary && e != failure) {
                if (failure == null) {
                    failure = e instanceof SQLException ? new IOException("Failed to release " + lobType + " resources", e) : e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }

        if (failure instanceof IOException e) {
            throw e;
        } else if (failure instanceof RuntimeException e) {
            throw e;
        } else if (failure instanceof Error e) {
            throw e;
        }
    }

    // Anonymous stream and LOB implementations have no simple name. Their binary name
    // is still usable for diagnostics and for the handler's type metadata.
    static String resourceTypeName(final Class<?> target) {
        final String simple = ClassUtil.getSimpleClassName(target);
        return simple.isEmpty() ? target.getName() : simple;
    }

    // Formatting can consume SQLXML, dereference a Ref, or release a Clob nested in the result.
    static boolean isJdbcTextSource(final Object value) {
        return value instanceof Clob || value instanceof java.sql.SQLXML || value instanceof java.sql.Ref || value instanceof java.sql.Array
                || value instanceof java.sql.Struct;
    }

    // A valueOf argument belongs to its caller, including after rejection. Never render
    // it as text or free it as we do for a mismatched ResultSet value in jdbcValue.
    static <T> T jdbcArgument(final Class<T> target, final Object value, final String kind) {
        if (value == null || target.isInstance(value)) {
            return target.cast(value);
        }

        throw new UnsupportedOperationException(kind + " cannot be created from " + value.getClass().getName());
    }

    // JDBC returns interface types. A caller requesting a driver-specific class would otherwise
    // fail at the implicit cast after get() returns, with no way to release the rejected locator.
    static <T> T jdbcValue(final Class<T> target, final Object value) {
        try {
            return target.cast(value);
        } catch (final ClassCastException mismatch) {
            freeAfterFailure(value, mismatch);
            throw mismatch;
        }
    }

    /**
     * Checks a newly read wrapper element for SQL NULL, including primitive getter defaults.
     * If the check fails or discards the value, releases the built-in handler's JDBC resources
     * because the wrapper cannot transfer ownership to a caller.
     *
     * @throws SQLException if the driver cannot report the null status or a discarded resource cannot be released
     */
    static boolean isJdbcNull(final ResultSet rs, final Type<?> type, final Object value) throws SQLException {
        if (value == null) {
            return true;
        }

        try {
            if (!rs.wasNull()) {
                return false;
            }
        } catch (final SQLException | RuntimeException | Error failure) {
            discardJdbcValueAfterFailure(type, value, failure);
            throw failure;
        }

        discardJdbcValue(type, value);
        return true;
    }

    static void discardJdbcValueAfterFailure(final Type<?> type, final Object value, final Throwable failure) {
        try {
            releaseJdbcValue(type, value, failure);
        } catch (final SQLException | IOException | RuntimeException | Error cleanup) {
            if (cleanup != failure) {
                failure.addSuppressed(cleanup);
            }
        }
    }

    static void discardJdbcValue(final Type<?> type, final Object value) throws SQLException {
        try {
            releaseJdbcValue(type, value, null);
        } catch (final IOException e) {
            throw new SQLException("Failed to close discarded JDBC stream", e);
        }
    }

    private static void releaseJdbcValue(Type<?> type, Object value, final Throwable primary) throws SQLException, IOException {
        // Follow only the built-in handlers that just acquired the resource. A custom handler can
        // return a shared stream or an existing wrapper whose contents belong to somebody else.
        while (value != null && value != EMPTY_WRAPPER) {
            type = TypeFactory.effectiveHandler(type);
            final Class<?> handler = type.getClass();
            if (handler == HolderType.class || handler == OptionalType.class || handler == JdkOptionalType.class || handler == NullableType.class) {
                type = type.elementType();
                value = unwrapValue(value);
                continue;
            }

            if (handler == BlobType.class || handler == ClobType.class || handler == NClobType.class || handler == SQLArrayType.class
                    || handler == SQLXMLType.class) {
                JdbcSource.freeLocator(value);
            } else if (handler == InputStreamType.class || handler == BinaryStreamType.class || handler == AsciiStreamType.class
                    || handler == BlobInputStreamType.class || handler == ClobAsciiStreamType.class || handler == ReaderType.class
                    || handler == CharacterStreamType.class || handler == NCharacterStreamType.class || handler == ClobReaderType.class
                    || handler == NClobReaderType.class) {
                if (value instanceof JdbcSource lob) {
                    lob.close(primary);
                } else {
                    ((Closeable) value).close();
                }
            }
            return;
        }
    }

    private static void freeAfterFailure(final Object locator, final Throwable failure) {
        try {
            JdbcSource.freeLocator(locator);
        } catch (final SQLException | RuntimeException | Error e) {
            if (failure != e) {
                failure.addSuppressed(e);
            }
        }
    }

    // Closed sentinels keep inherited methods from reaching the old delegate, even if the driver
    // ignores close(). The JDK's empty streams perform no I/O when closed.
    private static <T extends Closeable> T closed(final T stream) {
        try {
            stream.close();
            return stream;
        } catch (final IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static final class LobInputStream extends FilterInputStream implements JdbcSource {
        private static final InputStream CLOSED = closed(InputStream.nullInputStream());

        private final String lobType;
        private FreeAction release;

        LobInputStream(final InputStream stream, final FreeAction release, final String lobType) {
            super(stream);
            this.release = release;
            this.lobType = lobType;
        }

        @Override
        public void close() throws IOException {
            close(null);
        }

        @Override
        public void close(final Throwable primary) throws IOException {
            final FreeAction free;
            final InputStream delegate;

            // Detach before calling the driver. A reentrant or concurrent close must not release
            // the locator twice, and the wrapper must not keep either resource after a failure.
            synchronized (this) {
                if (release == null) {
                    return;
                }
                free = release;
                release = null;
                delegate = in;
                in = CLOSED;
            }

            closeAndFree(delegate, free, lobType, primary);
        }
    }

    // FilterReader stores its delegate in Reader.lock and has a non-volatile input field.
    // Use a single volatile reference so close can detach a reader without waiting on a blocked read.
    private static final class LobReader extends Reader implements JdbcSource {
        private static final Reader CLOSED = closed(Reader.nullReader());

        private volatile Reader in;
        private FreeAction release;

        LobReader(final Reader reader, final FreeAction release) {
            in = reader;
            this.release = release;
        }

        @Override
        public int read() throws IOException {
            return in.read();
        }

        @Override
        public int read(final char[] buffer, final int offset, final int length) throws IOException {
            return in.read(buffer, offset, length);
        }

        @Override
        public boolean ready() throws IOException {
            return in.ready();
        }

        @Override
        public long skip(final long n) throws IOException {
            return in.skip(n);
        }

        @Override
        public boolean markSupported() {
            return in.markSupported();
        }

        @Override
        public void mark(final int limit) throws IOException {
            in.mark(limit);
        }

        @Override
        public void reset() throws IOException {
            in.reset();
        }

        @Override
        public void close() throws IOException {
            close(null);
        }

        @Override
        public void close(final Throwable primary) throws IOException {
            final FreeAction free;
            final Reader delegate;

            synchronized (this) {
                if (release == null) {
                    return;
                }
                free = release;
                release = null;
                delegate = in;
                in = CLOSED;
            }

            closeAndFree(delegate, free, "Clob", primary);
        }
    }

    @FunctionalInterface
    private interface FreeAction {
        /**
         * @throws SQLException if the JDBC driver cannot release the large object's locator resources
         */
        void free() throws SQLException;
    }

    /** Returned by {@link #unwrapValue(Object)} for an object that is not one of the supported wrappers. */
    private static final Object NOT_A_WRAPPER = new Object();

    /** Returned by {@link #unwrapValue(Object)} for an empty {@code Optional} or an empty (absent) {@code Nullable}. */
    static final Object EMPTY_WRAPPER = new Object();

    // A List<Integer>[] has the same raw array class as List<String>[]. A match on that
    // class alone cannot skip element conversion, even though the array is not parameterized.
    static boolean canReuseElement(final Type<?> type) {
        return !type.isParameterizedType() && type.reflectType() instanceof Class<?>;
    }

    private static boolean isCommonScalar(final Object value) {
        return value instanceof String || value instanceof Number || value instanceof Boolean || value instanceof Character;
    }

    /**
     * Opens one wrapper for an object conversion, keeping absence distinct from a present null.
     * For example, {@code Optional<Object>} opens a {@code Nullable}, while {@code Optional<Nullable<String>>} retains it.
     *
     * @param source the value to convert, possibly null
     * @param unwrap whether the source can be opened at this wrapper level
     * @return the element, or {@link #EMPTY_WRAPPER} for a null source or an absent element
     */
    static Object wrapperElement(final Object source, final boolean unwrap) {
        if (source == null) {
            return EMPTY_WRAPPER;
        }
        if (!unwrap || isCommonScalar(source)) {
            return source;
        }

        final Object value = unwrapValue(source);
        return value == NOT_A_WRAPPER ? source : value;
    }

    /**
     * Opens nested containers for scalar targets. Parameterized targets and JDBC cleanup
     * still use {@link #unwrapValue(Object)} to preserve each declared wrapper layer.
     *
     * @param value the non-null source
     * @return the innermost value, or {@code null} for an empty or present-null wrapper
     * @throws ParsingException if a holder creates a cycle
     */
    static Object unwrapScalar(Object value) {
        // Converting an inner wrapper to text changes the conversion rules. For example, an integer
        // 5 is a UTF-16 code unit, while the string "5" denotes the digit.
        Object checkpoint = value;

        for (long depth = 1;; depth++) {
            // Common scalar leaves need no further wrapper checks.
            if (value == null || isCommonScalar(value)) {
                return value;
            }

            final Object next = unwrapValue(value);

            if (next == NOT_A_WRAPPER) {
                return value;
            } else if (next == null || next == EMPTY_WRAPPER) {
                return null;
            } else if (next == checkpoint) {
                throw new ParsingException("Cyclic wrapper value");
            }

            // Brent's cycle detection compares identities at doubling intervals. This keeps
            // the walk iterative without a visited set or a second read of every Holder.
            if ((depth & (depth - 1)) == 0) {
                checkpoint = next;
            }
            value = next;
        }
    }

    /**
     * Opens any of the wrappers the wrapper type handlers convert between: {@link com.landawn.abacus.util.u.Optional},
     * {@link java.util.Optional}, {@link com.landawn.abacus.util.u.Nullable}, {@link com.landawn.abacus.util.Holder},
     * and the Abacus and JDK primitive optional types ({@code OptionalBoolean..OptionalDouble}, {@code java.util.OptionalInt/Long/Double}).
     * The Optional, Nullable and Holder handlers all use it, so each of them unwraps every wrapper kind instead of only
     * its own; before, {@code Optional<Object>.valueOf(Nullable.of(42))} kept the {@code Nullable} as the element.
     *
     * @param obj the object to open; must not be {@code null}
     * @return the wrapped value ({@code null} for a present-null {@code Nullable} or a {@code Holder} of {@code null}),
     *         {@link #EMPTY_WRAPPER} for an empty {@code Optional} or {@code Nullable}, or {@link #NOT_A_WRAPPER} if
     *         {@code obj} is not one of the supported wrappers
     */
    static Object unwrapValue(final Object obj) {
        if (obj instanceof com.landawn.abacus.util.u.Optional<?> opt) {
            return opt.isPresent() ? opt.get() : EMPTY_WRAPPER;
        } else if (obj instanceof java.util.Optional<?> jdkOpt) {
            return jdkOpt.isPresent() ? jdkOpt.get() : EMPTY_WRAPPER;
        } else if (obj instanceof com.landawn.abacus.util.u.Nullable<?> nullable) {
            return nullable.isPresent() ? nullable.orElseNull() : EMPTY_WRAPPER;
        } else if (obj instanceof com.landawn.abacus.util.Holder<?> holder) {
            return holder.value();
        } else if (obj instanceof com.landawn.abacus.util.u.OptionalBoolean opt) {
            return opt.isPresent() ? opt.get() : EMPTY_WRAPPER;
        } else if (obj instanceof com.landawn.abacus.util.u.OptionalChar opt) {
            return opt.isPresent() ? opt.get() : EMPTY_WRAPPER;
        } else if (obj instanceof com.landawn.abacus.util.u.OptionalByte opt) {
            return opt.isPresent() ? opt.get() : EMPTY_WRAPPER;
        } else if (obj instanceof com.landawn.abacus.util.u.OptionalShort opt) {
            return opt.isPresent() ? opt.get() : EMPTY_WRAPPER;
        } else if (obj instanceof com.landawn.abacus.util.u.OptionalInt opt) {
            return opt.isPresent() ? opt.get() : EMPTY_WRAPPER;
        } else if (obj instanceof com.landawn.abacus.util.u.OptionalLong opt) {
            return opt.isPresent() ? opt.get() : EMPTY_WRAPPER;
        } else if (obj instanceof com.landawn.abacus.util.u.OptionalFloat opt) {
            return opt.isPresent() ? opt.get() : EMPTY_WRAPPER;
        } else if (obj instanceof com.landawn.abacus.util.u.OptionalDouble opt) {
            return opt.isPresent() ? opt.get() : EMPTY_WRAPPER;
        } else if (obj instanceof java.util.OptionalInt opt) {
            return opt.isPresent() ? opt.getAsInt() : EMPTY_WRAPPER;
        } else if (obj instanceof java.util.OptionalLong opt) {
            return opt.isPresent() ? opt.getAsLong() : EMPTY_WRAPPER;
        } else if (obj instanceof java.util.OptionalDouble opt) {
            return opt.isPresent() ? opt.getAsDouble() : EMPTY_WRAPPER;
        }

        return NOT_A_WRAPPER;
    }

    /**
     * Tells whether {@code cls} is one of the wrapper classes {@link #unwrapValue(Object)} opens. A wrapper handler whose
     * element type is itself a wrapper treats another kind of wrapper as the element instead of opening it, so
     * {@code Optional<Nullable<String>>.valueOf(Nullable.empty())} still holds the empty {@code Nullable}.
     *
     * @param cls the (boxed) element class of a wrapper handler
     * @return {@code true} if {@code cls} is one of the supported generic or primitive optional/holder wrapper classes
     */
    static boolean isWrapperClass(final Class<?> cls) {
        return cls == com.landawn.abacus.util.u.Optional.class || cls == java.util.Optional.class || cls == com.landawn.abacus.util.u.Nullable.class
                || com.landawn.abacus.util.Holder.class.isAssignableFrom(cls) || cls == com.landawn.abacus.util.u.OptionalBoolean.class
                || cls == com.landawn.abacus.util.u.OptionalChar.class || cls == com.landawn.abacus.util.u.OptionalByte.class
                || cls == com.landawn.abacus.util.u.OptionalShort.class || cls == com.landawn.abacus.util.u.OptionalInt.class
                || cls == com.landawn.abacus.util.u.OptionalLong.class || cls == com.landawn.abacus.util.u.OptionalFloat.class
                || cls == com.landawn.abacus.util.u.OptionalDouble.class || cls == java.util.OptionalInt.class || cls == java.util.OptionalLong.class
                || cls == java.util.OptionalDouble.class;
    }

    // A null pattern preserves each legacy type's distinct default (UTC, zoned or XML lexical).
    static String datePattern(final DateTimeFormat format) {
        return switch (format) {
            case ISO_8601_DATE_TIME -> Dates.ISO_8601_DATE_TIME_FORMAT;
            case ISO_8601_TIMESTAMP -> Dates.ISO_8601_TIMESTAMP_FORMAT;
            case LONG -> null;
            case null -> null;
        };
    }

    static long toEpochMilli(final Instant instant, final Object original) throws IllegalArgumentException {
        try {
            return instant.toEpochMilli();
        } catch (final ArithmeticException e) {
            throw new IllegalArgumentException("Instant is outside the epoch-millisecond range: " + original, e);
        }
    }

    // Apply the same range check when writing BIGINT and when constructing a Timestamp.
    // Fractional milliseconds in the last second can also wrap getTime() into the rejected range.
    static long checkedTimestampMillis(final long millis) throws IllegalArgumentException {
        if (millis < FIRST_TIMESTAMP_MILLIS) {
            throw new IllegalArgumentException("No whole-second base for JDBC timestamp: " + millis);
        }

        return millis;
    }

    static Timestamp toTimestamp(final long millis) throws IllegalArgumentException {
        return new Timestamp(checkedTimestampMillis(millis));
    }

    static Timestamp toTimestamp(final Instant instant) throws IllegalArgumentException {
        // Timestamp.from checks the whole seconds only. Adding the fractional milliseconds in getTime()
        // can still wrap from Long.MAX_VALUE to Long.MIN_VALUE in the last representable second.
        final Timestamp result = toTimestamp(toEpochMilli(instant, instant));
        result.setNanos(instant.getNano());
        return result;
    }

    static Timestamp toTimestamp(final LocalDateTime local) throws ArithmeticException {
        final Timestamp timestamp = localTimestamp(local);
        if (timestamp.getTime() < FIRST_TIMESTAMP_MILLIS) {
            throw new ArithmeticException("No whole-second base for JDBC timestamp: " + local);
        }

        return timestamp;
    }

    static long toEpochMilli(final LocalDateTime local) throws ArithmeticException {
        // A long can represent the first partial second even though a JDBC Timestamp cannot.
        return localTimestamp(local).getTime();
    }

    static Date toSqlDate(final LocalDate local) throws ArithmeticException {
        final Date date = Date.valueOf(local);
        checkJdbcYear(local.getYear(), date);
        return date;
    }

    static Time toSqlTime(final LocalTime local) {
        // Time.valueOf discards fractions, although the JDBC value can retain milliseconds.
        final Time result = Time.valueOf(local);
        result.setTime(result.getTime() + local.getNano() / 1_000_000);
        return result;
    }

    private static Timestamp localTimestamp(final LocalDateTime local) throws ArithmeticException {
        final Timestamp timestamp = Timestamp.valueOf(local);
        checkJdbcYear(local.getYear(), timestamp);
        return timestamp;
    }

    private static void checkJdbcYear(final int localYear, final java.util.Date value) throws ArithmeticException {
        // Date.valueOf and Timestamp.valueOf silently wrap extreme years. Check the resulting year using the same hybrid
        // Julian/Gregorian calendar, preserving the default-zone DST rules for ordinary local timestamps.
        // Even 290 million years of 366 days each fit in a long, so only extreme inputs need this check.
        if (Math.abs(localYear) > 290_000_000) {
            final GregorianCalendar calendar = new GregorianCalendar();
            calendar.setTimeInMillis(value.getTime());
            final int year = calendar.get(Calendar.YEAR);
            final int signedYear = calendar.get(Calendar.ERA) == GregorianCalendar.BC ? 1 - year : year;

            if (signedYear != localYear) {
                throw new ArithmeticException("Local year is outside the epoch-millisecond range: " + localYear);
            }
        }
    }

    private Utils() {
        // Utility class - prevent instantiation
    }
}
