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

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URL;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Date;
import java.sql.NClob;
import java.sql.RowId;
import java.sql.SQLXML;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Deque;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.Stack;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.Vector;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingDeque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.DelayQueue;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.LinkedBlockingQueue;

import javax.xml.datatype.XMLGregorianCalendar;

import com.esotericsoftware.kryo.DefaultSerializer;
import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.KryoCopyable;
import com.esotericsoftware.kryo.KryoException;
import com.esotericsoftware.kryo.Registration;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import com.esotericsoftware.kryo.serializers.DefaultSerializers;
import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.BiMap;
import com.landawn.abacus.util.BooleanList;
import com.landawn.abacus.util.ByteArrayOutputStream;
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Dataset;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.ExceptionUtil;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.Fraction;
import com.landawn.abacus.util.HBaseColumn;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.MutableByte;
import com.landawn.abacus.util.MutableChar;
import com.landawn.abacus.util.MutableDouble;
import com.landawn.abacus.util.MutableFloat;
import com.landawn.abacus.util.MutableInt;
import com.landawn.abacus.util.MutableLong;
import com.landawn.abacus.util.MutableShort;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Range;
import com.landawn.abacus.util.RowDataset;
import com.landawn.abacus.util.RowDatasetKryoSerializer;
import com.landawn.abacus.util.SetMultimap;
import com.landawn.abacus.util.Sheet;
import com.landawn.abacus.util.SheetKryoSerializer;
import com.landawn.abacus.util.ShortList;
import com.landawn.abacus.util.Strings;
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
import com.landawn.abacus.util.u.OptionalBoolean;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.u.OptionalShort;

/**
 * High-performance binary serialization parser using the Kryo framework.
 *
 * <p>This parser provides fast and efficient object graph serialization with support for:</p>
 * <ul>
 *   <li>Automatic deep and shallow copying of objects</li>
 *   <li>Binary serialization with optional Base64 encoding</li>
 *   <li>Class registration for improved performance and smaller output</li>
 *   <li>Custom serializers for specific types</li>
 *   <li>Object pooling for better performance</li>
 * </ul>
 *
 * <p><b>Encoding behavior:</b></p>
 * <ul>
 *   <li>String/Writer output: Content is Base64 encoded</li>
 *   <li>File/OutputStream output: Content is NOT Base64 encoded (raw binary)</li>
 *   <li>String/Reader input: Content must be Base64 encoded</li>
 *   <li>File/InputStream input: Content must NOT be Base64 encoded (raw binary)</li>
 * </ul>
 *
 * <p>The parser automatically registers many common Java types for optimal performance.
 * Additional types can be registered using the {@link #register} methods or globally
 * via {@link ParserFactory#registerKryo}.</p>
 *
 * <p><b>Registration IDs:</b> every {@code Kryo} instance of a parser registers the built-in types first, then the
 * global registrations made through {@link ParserFactory#registerKryo}, then the parser's own registrations made
 * through {@link #register}. Each of the two user scopes is applied in a fixed order of kinds: the registrations made
 * with {@code register(Class)}, then those with {@code register(Class, int)}, then {@code register(Class, Serializer)},
 * then {@code register(Class, Serializer, int)}, each kind in the order of its calls; a class registered again (through
 * the same or another overload) takes the position of its latest call. A class registered without an explicit ID
 * receives the next free ID when it is applied (a class already registered globally keeps its global ID, and a
 * built-in type its built-in ID unless an explicit ID takes it; see {@link #register(Class, int)}), so that ID depends
 * on the whole registration sequence: two parsers, in this or another JVM, are guaranteed to assign the same such IDs
 * only when they make the same registration calls in the same order with the same library version. Only explicit IDs
 * stay stable across different registration sequences and library versions; use them for data that is persisted or
 * exchanged between processes. An explicit ID must not be an ID that a registration applied before it received
 * without an explicit ID (for example {@code register(A); register(B, id)} with the ID that {@code A} received); such
 * a conflict is reported with {@code IllegalArgumentException} when the parser next creates a {@code Kryo}
 * instance.</p>
 *
 * <p>A primitive type and its wrapper (for example {@code int} and {@code Integer}) share one Kryo registration, so
 * when both are registered in one scope, the one applied last in this order decides the serializer and the ID.</p>
 *
 * <p>Deserialization mode is explicit: a non-null target class reads object-only data produced
 * with the default serialization configuration. A null {@code Class} target reads class-and-object
 * data produced with {@code setWriteClass(true)}, including serialized nulls. Payload bytes cannot
 * safely identify the mode: typed zero/false and class-and-object null can have identical encodings.
 * Callers previously relying on automatic format detection must select the matching target mode.</p>
 *
 * <p><b>Object graphs:</b> serialization ({@code serialize}, {@link #encode(Object)}) does not track object
 * references, which is Kryo's default and part of the wire format. This parser configures Kryo to
 * reject reads and writes deeper than 256 levels with {@link KryoException}, including cycles through
 * containers. Each occurrence of a shared object is written separately and decoded as a distinct copy.
 * {@link #deepCopy(Object)} tracks references
 * to preserve cycles and shared identity in the copied graph. {@link #shallowCopy(Object)} copies only
 * the root, retaining its references to the original nested objects.
 * Custom serializers define how they copy their own values. A serializer instance may be
 * shared by concurrent calls and must release any references to pooled Kryo objects and buffers
 * when it returns.</p>
 *
 * <p>Serialization of a {@link RowDataset} slice, including a page, captures only its selected cells
 * and metadata. Deserialization restores an independent frozen dataset with the same cursor and
 * missing-property policy. A shallow copy has independent table storage and shares its cells.</p>
 *
 * <p><b>Instantiation:</b> Kryo creates every deserialized or copied object through an accessible no-arg
 * constructor (or a registered {@code Serializer} that does its own instantiation). Classes without one cannot
 * be deserialized or deep-copied unless a custom serializer is registered through {@link #register(Class, Serializer)}:
 * this includes the JDK's {@code Collections.unmodifiable*} wrappers, {@code EnumMap}, the comparator
 * singletons such as {@code Comparator.reverseOrder()} (so a {@code TreeMap} carrying one can be copied but not
 * serialized - unless {@code java.base/java.util} is opened to Kryo with {@code --add-opens}, which makes their
 * private constructors accessible), and the {@code ImmutableList}/{@code ImmutableSet}/{@code ImmutableMap} types
 * of this library; such an object fails with {@code KryoException} ("Class cannot be created (missing no-arg
 * constructor)").
 * {@code List.of}/{@code Set.of}/{@code Map.of}, {@code Arrays.asList}, {@code Collections.empty*}/{@code singleton*},
 * records, enums, arrays and the common JDK collections are supported.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * KryoParser parser = ParserFactory.createKryoParser();
 *
 * // Serialize to Base64 string
 * MyObject obj = new MyObject();
 * String serialized = parser.serialize(obj);
 *
 * // Deserialize from Base64 string
 * MyObject restored = parser.deserialize(serialized, null, MyObject.class);
 *
 * // Binary serialization to file (not Base64 encoded)
 * parser.serialize(obj, null, new File("data.kryo"));
 *
 * // Register custom types for better performance
 * parser.register(MyCustomType.class);
 * parser.register(MyCustomType.class, 100);   // uses ID 100
 *
 * // Deep copy
 * MyObject copy = parser.deepCopy(obj);
 *
 * // Shallow copy
 * MyObject shallowCopy = parser.shallowCopy(obj);
 * }</pre>
 *
 * @see ParserFactory#createKryoParser()
 * @see KryoSerConfig
 * @see KryoDeserConfig
 */
public final class KryoParser extends AbstractParser<KryoSerConfig, KryoDeserConfig> {

    private static final int BUFFER_SIZE = 8192;
    private static final int MAX_DEPTH = 256;

    private static final List<NonClosingOutput> outputPool = new ArrayList<>();

    private static final List<BorrowedInput> inputPool = new ArrayList<>();

    // Stream inputs own their bounded buffer; byte-array inputs borrow caller payloads and use
    // the separate pool above so recycling must continue to detach those payloads.
    private static final List<StreamingInput> streamingInputPool = new ArrayList<>();

    private static final class BorrowedInput extends Input {
        private boolean pooled;

        BorrowedInput() {
            // Every user of this pool immediately installs its own byte array.
            super();
        }

        void releaseLargeScratchBuffer() {
            if (chars != null && chars.length > BUFFER_SIZE) {
                chars = new char[32];
            }
        }
    }

    private static final class StreamingInput extends Input {
        private final byte[] ownedBuffer;
        private IOException readFailure;
        private InputStream exhaustedSource;

        StreamingInput() {
            super(BUFFER_SIZE);
            ownedBuffer = getBuffer();
        }

        @Override
        public void close() {
            // Deserialization never closes the caller-owned source, even through a serializer.
        }

        private void releaseLargeScratchBuffer() {
            // Kryo grows this separate character scratch array when decoding long strings.
            // Bounded byte input alone must not admit an arbitrarily large char[] to the pool.
            if (chars != null && chars.length > BUFFER_SIZE) {
                chars = new char[32];
            }
        }

        @Override
        protected int fill(final byte[] bytes, final int offset, final int count) {
            final InputStream source = inputStream;
            if (source == null || source == exhaustedSource) {
                return -1;
            }
            try {
                final int read = InternalUtil.readWithProgress(source, bytes, offset, count);
                if (read < 0) {
                    // Kryo may try another fill before reporting a truncated payload. Remember
                    // which source ended, since a custom serializer can replace the input stream.
                    exhaustedSource = source;
                }
                return read;
            } catch (final IOException e) {
                readFailure = e;
                throw new KryoException(e);
            }
        }
    }

    private static final class NonClosingOutput extends Output {
        private final byte[] ownedBuffer;
        private boolean pooled;

        NonClosingOutput(final int bufferSize) {
            super(bufferSize);
            ownedBuffer = getBuffer();
        }

        @Override
        public void close() {
            // Serialization never closes the caller-owned OutputStream, even if a custom serializer closes Output.
            flush();
        }
    }

    // These maps and the replay order form one snapshot guarded by kryoPool.
    private final Set<Class<?>> kryoClassSet = new HashSet<>();
    private final Map<Class<?>, Integer> kryoClassIdMap = new HashMap<>();
    private final Map<Class<?>, Serializer<?>> kryoClassSerializerMap = new HashMap<>();
    private final Map<Class<?>, Tuple2<Serializer<?>, Integer>> kryoClassSerializerIdMap = new HashMap<>();

    /**
     * Every class registered with this parser, in the order of its latest {@code register} call, whichever overload
     * made it. The four collections above hold what each class is registered with; {@link #createKryo()} replays them
     * by walking this order once per kind of registration, because a class without an explicit ID receives the next
     * free ID when it is replayed, and iterating the identity-hashed collections instead would assign different IDs in
     * two JVMs that make the same calls. Guarded by {@code kryoPool}.
     */
    private final Set<Class<?>> kryoRegistrationOrder = new LinkedHashSet<>();

    // Checked out instances of the current registration version only.
    private final Map<Kryo, Kryo> xPool = new IdentityHashMap<>();

    private final List<Kryo> kryoPool = new ArrayList<>();

    private long globalKryoRegistrationVersion = -1;

    /**
     * Whether {@link #checkMergedKryoRegistrationIds()} has passed for the current registration state.
     * Local changes and a new global version invalidate the result. A failed check leaves it
     * {@code false}, so the conflict is reported again on every later call. Guarded by {@code kryoPool}.
     */
    private boolean mergedKryoRegistrationIdsChecked = false;

    /**
     * Package-private constructor. Use {@link ParserFactory#createKryoParser()} to obtain instances.
     */
    KryoParser() {
    }

    /**
     * Serializes an object to a Base64 encoded string representation.
     *
     * <p>This method converts the object to binary format using Kryo serialization,
     * then encodes the result as a Base64 string suitable for text-based transmission.
     * Object references are not tracked: graphs nested deeper than 256 levels (including cycles through
     * beans or containers) fail with {@code KryoException} and shared references are duplicated (see the class documentation).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * KryoParser parser = ParserFactory.createKryoParser();
     * String encoded = parser.serialize("Hello", KryoSerConfig.create());
     * String decoded = parser.deserialize(encoded, null, String.class); // "Hello"
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null})
     * @param config the serialization configuration to use (may be {@code null} for default behavior)
     * @return the Base64 encoded string representation of the serialized object
     * @throws IllegalArgumentException if the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws UncheckedIOException if a configured serializer reports an I/O cause while encoding the object graph
     * @throws KryoException if a serializer cannot encode the object graph, or if nesting exceeds 256 levels (including cyclic graphs)
     */
    @Override
    public String serialize(final Object obj, final KryoSerConfig config) throws IllegalArgumentException, UncheckedIOException, KryoException {
        final ByteArrayOutputStream os = Objectory.createByteArrayOutputStream();

        try {
            write(obj, config, os);

            return BinaryParserSupport.encodeBase64(os);
        } finally {
            Objectory.recycle(os);
        }
    }

    /**
     * Serializes an object to a file with raw binary content (NOT Base64 encoded).
     *
     * <p>The file will be created if it doesn't exist, or overwritten if it does.
     * Missing parent directories are created automatically. The content
     * is written in raw binary format without Base64 encoding for optimal performance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyObject obj = new MyObject();
     * File file = new File("data.kryo");
     * parser.serialize(obj, null, file);
     * // File contains raw binary data
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null})
     * @param config the serialization configuration to use (may be {@code null} for default behavior)
     * @param output the output file to write to (must not be {@code null})
     * @throws IllegalArgumentException if {@code output} is null, or {@code output} is a directory,
     *         or the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws UncheckedIOException if creating, opening, writing, flushing or closing {@code output} fails, including an I/O cause
     *         wrapped by Kryo
     * @throws KryoException if a serializer cannot encode the object graph, or if nesting exceeds 256 levels (including cyclic graphs)
     */
    @Override
    public void serialize(final Object obj, final KryoSerConfig config, final File output)
            throws IllegalArgumentException, UncheckedIOException, KryoException {
        N.checkArgNotNull(output, cs.output);
        N.checkArgument(!output.isDirectory(), "output must not be a directory: %s", output);

        // Validate merged Kryo registrations and acquire a Kryo instance BEFORE creating/truncating output.
        final Kryo kryo = createKryo();

        try {
            try (OutputStream os = IOUtil.newFileOutputStream(output)) {
                write(obj, config, os, kryo);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
        } finally {
            recycle(kryo);
        }
    }

    /**
     * Serializes an object to an output stream with raw binary content (NOT Base64 encoded).
     *
     * <p>The stream is not closed after writing, allowing the caller to manage stream
     * lifecycle. The stream will be flushed after serialization. The content is written
     * in raw binary format without Base64 encoding for optimal performance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileOutputStream fos = new FileOutputStream("data.kryo")) {
     *     parser.serialize(myObject, null, fos);
     * }
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null})
     * @param config the serialization configuration to use (may be {@code null} for default behavior)
     * @param output the output stream to write to (must not be {@code null})
     * @throws IllegalArgumentException if {@code output} is null,
     *         or the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws UncheckedIOException if writing Kryo bytes to {@code output} or flushing it fails, including an I/O cause wrapped by Kryo
     * @throws KryoException if a serializer cannot encode the object graph, or if nesting exceeds 256 levels (including cyclic graphs)
     */
    @Override
    public void serialize(final Object obj, final KryoSerConfig config, final OutputStream output)
            throws IllegalArgumentException, UncheckedIOException, KryoException {
        write(obj, config, InternalUtil.checkedOutput(output));
    }

    /**
     * Serializes an object to a writer with Base64 encoded content.
     *
     * <p>The writer is not closed after writing, allowing the caller to manage writer
     * lifecycle. The writer will be flushed after serialization. The content is Base64
     * encoded to make it suitable for text-based storage and transmission.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * StringWriter sw = new StringWriter();
     * parser.serialize(myObject, null, sw);
     * String base64 = sw.toString();
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null})
     * @param config the serialization configuration to use (may be {@code null} for default behavior)
     * @param output the writer to write to (must not be {@code null})
     * @throws IllegalArgumentException if {@code output} is null,
     *         or the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws UncheckedIOException if writing the Base64-encoded Kryo bytes to {@code output} or flushing it fails, including an I/O cause wrapped by Kryo
     * @throws KryoException if a serializer cannot encode the object graph, or if nesting exceeds 256 levels (including cyclic graphs)
     */
    @Override
    public void serialize(final Object obj, final KryoSerConfig config, final Writer output)
            throws IllegalArgumentException, UncheckedIOException, KryoException {
        N.checkArgNotNull(output, cs.output);

        final ByteArrayOutputStream os = Objectory.createByteArrayOutputStream();

        try {
            write(obj, config, os);

            BinaryParserSupport.writeBase64(os, output);

            InternalUtil.checkedOutput(output).flush();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            Objectory.recycle(os);
        }
    }

    /**
     * Writes an object to an output stream using Kryo serialization.
     * This is the core serialization method that handles binary output.
     * The method creates and manages a Kryo {@code Output} instance from the pool.
     *
     * <p><b>Note:</b> This is a private method intended for internal use.
     * External callers should use the public {@link #serialize} methods instead.</p>
     *
     * <p><b>Usage Examples (internal):</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * write(myObject, null, baos);
     * byte[] serialized = baos.toByteArray();
     * }</pre>
     *
     * @param obj the object to write (may be {@code null})
     * @param config the serialization configuration (may be {@code null} for defaults)
     * @param output the output stream to write to
     * @throws IllegalArgumentException if {@code output} is null,
     *         or the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws UncheckedIOException if writing to or flushing {@code output} fails
     * @throws KryoException if a serializer cannot encode the object graph, or if nesting exceeds 256 levels (including cyclic graphs)
     */
    private void write(final Object obj, final KryoSerConfig config, final OutputStream output)
            throws IllegalArgumentException, UncheckedIOException, KryoException {
        N.checkArgNotNull(output, cs.output);

        final Kryo kryo = createKryo();

        try {
            write(obj, config, output, kryo);
        } finally {
            recycle(kryo);
        }
    }

    private void write(final Object obj, final KryoSerConfig config, final OutputStream output, final Kryo kryo)
            throws IllegalArgumentException, UncheckedIOException, KryoException {
        final Output kryoOutput = createOutput();

        try {
            kryoOutput.setOutputStream(output);

            writeWithKryo(obj, config, kryoOutput, kryo);
        } catch (final KryoException e) {
            // Kryo's Output wraps the stream's IOException (from require() mid-write or from flush()) in a
            // KryoException, sometimes behind a "Serialization trace" wrapper; the serialize contracts
            // promise UncheckedIOException for a failing stream, like the Writer and deserialize overloads.
            final IOException ioe = ExceptionUtil.findCause(e, IOException.class).orElseNull();

            if (ioe != null) {
                throw new UncheckedIOException(ioe);
            }

            throw e;
        } finally {
            recycle(kryoOutput);
        }
    }

    private static void writeWithKryo(final Object obj, final KryoSerConfig config, final Output output, final Kryo kryo) throws KryoException {
        if (obj == null || (config != null && config.isWriteClass())) {
            // writeClassAndObject handles null safely; writeObject does NOT allow null and
            // throws NullPointerException when obj is null.
            kryo.writeClassAndObject(output, obj);
        } else {
            kryo.writeObject(output, obj);
        }

        output.flush();
    }

    /**
     * Deserializes an object from a Base64 encoded string representation.
     *
     * <p>This method decodes the Base64 string and uses Kryo deserialization to convert
     * the binary data back to an object. The input string must be Base64 encoded Kryo binary data.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String base64Data = parser.serialize(myObject);
     * MyObject obj = parser.deserialize(base64Data, null, Type.of(MyObject.class));
     * }</pre>
     *
     * @param <T> the target type
     * @param source the Base64 encoded string to deserialize from (must not be {@code null}); an empty string
     *        is not a valid Kryo payload and fails with {@code KryoException}
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is null, or the source text is not valid Base64,
     *         or the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws KryoException if the decoded bytes are empty, truncated, incompatible with the target class, or cannot be materialized
     *         by the configured Kryo serializers
     */
    @Override
    public <T> T deserialize(String source, KryoDeserConfig config, Type<? extends T> targetType) throws IllegalArgumentException, KryoException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetType, cs.targetType);

        return deserialize(source, config, targetType.javaType());
    }

    /**
     * Deserializes an object from a Base64 encoded string representation.
     *
     * <p>This method decodes the Base64 string and uses Kryo deserialization to convert
     * the binary data back to an object. The input string must be Base64 encoded Kryo binary data.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String base64Data = parser.serialize(myObject);
     * MyObject obj = parser.deserialize(base64Data, null, MyObject.class);
     * }</pre>
     *
     * @param <T> the target type
     * @param source the Base64 encoded string to deserialize from (must not be {@code null}); an empty string
     *        is not a valid Kryo payload and fails with {@code KryoException}
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetClass the class for object-only data, or {@code null} for class-and-object data (including serialized nulls)
     * @return the deserialized object instance, or {@code null} if the serialized value was {@code null}
     * @throws IllegalArgumentException if {@code source} is null, or the source text is not valid Base64,
     *         or the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws KryoException if the decoded bytes are empty, truncated, incompatible with the target class, or cannot be materialized
     *         by the configured Kryo serializers
     */
    @Override
    public <T> T deserialize(final String source, final KryoDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, KryoException {
        N.checkArgNotNull(source, cs.source);

        final Input input = createInput();

        try {
            input.setBuffer(Strings.base64Decode(source));

            return read(input, targetClass);
        } finally {
            recycle(input);
        }
    }

    /**
     * Deserializes an object from a file containing raw binary data (NOT Base64 encoded).
     *
     * <p>This method reads binary Kryo data from the specified file and deserializes it
     * to an object instance. The file should contain raw binary Kryo data (not Base64 encoded).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File file = new File("data.kryo");
     * MyObject obj = parser.deserialize(file, null, Type.of(MyObject.class));
     * }</pre>
     *
     * @param <T> the target type
     * @param source the source file to read from (must not be {@code null} and must exist)
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is null, or {@code source} is a directory,
     *         or the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws UncheckedIOException if opening, reading or closing {@code source} fails, including a missing file (source I/O failures are translated; an I/O cause from a custom serializer remains a {@code KryoException})
     * @throws KryoException if the decoded bytes are empty, truncated, incompatible with the target class, or cannot be materialized
     *         by the configured Kryo serializers
     */
    @Override
    public <T> T deserialize(File source, KryoDeserConfig config, Type<? extends T> targetType)
            throws IllegalArgumentException, UncheckedIOException, KryoException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(!source.isDirectory(), "source must not be a directory: %s", source);
        N.checkArgNotNull(targetType, cs.targetType);

        return deserialize(source, config, targetType.javaType());
    }

    /**
     * Deserializes an object from a file containing raw binary data (NOT Base64 encoded).
     *
     * <p>This method reads binary Kryo data from the specified file and deserializes it
     * to an object instance. The file should contain raw binary Kryo data (not Base64 encoded).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File file = new File("data.kryo");
     * MyObject obj = parser.deserialize(file, null, MyObject.class);
     * }</pre>
     *
     * @param <T> the target type
     * @param source the source file to read from (must not be {@code null} and must exist)
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetClass the class for object-only data, or {@code null} for class-and-object data (including serialized nulls)
     * @return the deserialized object instance, or {@code null} if the serialized value was {@code null}
     * @throws IllegalArgumentException if {@code source} is null, or {@code source} is a directory,
     *         or the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws UncheckedIOException if opening, reading or closing {@code source} fails, including a missing file (source I/O failures are translated; an I/O cause from a custom serializer remains a {@code KryoException})
     * @throws KryoException if the decoded bytes are empty, truncated, incompatible with the target class, or cannot be materialized
     *         by the configured Kryo serializers
     */
    @Override
    public <T> T deserialize(final File source, final KryoDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, UncheckedIOException, KryoException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(!source.isDirectory(), "source must not be a directory: %s", source);

        try (InputStream is = IOUtil.newFileInputStream(source)) {
            return deserialize(is, config, targetClass);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Deserializes an object from an input stream containing raw binary data (NOT Base64 encoded).
     *
     * <p>The stream is not closed after reading, allowing the caller to manage stream lifecycle.
     * The stream should contain raw binary Kryo data (not Base64 encoded).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileInputStream fis = new FileInputStream("data.kryo")) {
     *     MyObject obj = parser.deserialize(fis, null, Type.of(MyObject.class));
     * }
     * }</pre>
     *
     * @param <T> the target type
     * @param source the input stream to read from (must not be {@code null}); an empty stream is not a valid
     *        Kryo payload and fails with {@code KryoException}
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is null,
     *         or the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws UncheckedIOException if reading the binary Kryo bytes from {@code source} fails, while decoding or while the
     *         remaining bytes are consumed after decoding; if decoding had already failed, that failure is attached as a
     *         suppressed exception
     * @throws KryoException if the decoded bytes are empty, truncated, incompatible with the target class, or cannot be materialized
     *         by the configured Kryo serializers
     */
    @Override
    public <T> T deserialize(InputStream source, KryoDeserConfig config, Type<? extends T> targetType)
            throws IllegalArgumentException, UncheckedIOException, KryoException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetType, cs.targetType);

        return deserialize(source, config, targetType.javaType());
    }

    /**
     * Deserializes an object from an input stream containing raw binary data (NOT Base64 encoded).
     *
     * <p>The stream is not closed after reading, allowing the caller to manage stream lifecycle.
     * The stream should contain raw binary Kryo data (not Base64 encoded).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileInputStream fis = new FileInputStream("data.kryo")) {
     *     MyObject obj = parser.deserialize(fis, null, MyObject.class);
     * }
     * }</pre>
     *
     * @param <T> the target type
     * @param source the input stream to read from (must not be {@code null}); an empty stream is not a valid
     *        Kryo payload and fails with {@code KryoException}
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetClass the class for object-only data, or {@code null} for class-and-object data (including serialized nulls)
     * @return the deserialized object instance, or {@code null} if the serialized value was {@code null}
     * @throws IllegalArgumentException if {@code source} is null,
     *         or the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws UncheckedIOException if reading the binary Kryo bytes from {@code source} fails, while decoding or while the
     *         remaining bytes are consumed after decoding; if decoding had already failed, that failure is attached as a
     *         suppressed exception
     * @throws KryoException if the decoded bytes are empty, truncated, incompatible with the target class, or cannot be materialized
     *         by the configured Kryo serializers
     */
    @Override
    public <T> T deserialize(final InputStream source, final KryoDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, UncheckedIOException, KryoException {
        N.checkArgNotNull(source, cs.source);

        return read(source, targetClass);
    }

    /**
     * Deserializes an object from a reader containing Base64 encoded content.
     *
     * <p>The reader is not closed after reading, allowing the caller to manage reader lifecycle.
     * The reader should contain Base64 encoded Kryo binary data.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * StringReader sr = new StringReader(base64String);
     * MyObject obj = parser.deserialize(sr, null, Type.of(MyObject.class));
     * }</pre>
     *
     * @param <T> the target type
     * @param source the reader to read from (must not be {@code null}); an empty reader is not a valid Kryo
     *        payload and fails with {@code KryoException}
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is null, or the source text is not valid Base64,
     *         or the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws UncheckedIOException if reading the Base64-encoded Kryo text from {@code source} fails
     * @throws KryoException if the decoded bytes are empty, truncated, incompatible with the target class, or cannot be materialized
     *         by the configured Kryo serializers
     */
    @Override
    public <T> T deserialize(Reader source, KryoDeserConfig config, Type<? extends T> targetType)
            throws IllegalArgumentException, UncheckedIOException, KryoException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetType, cs.targetType);

        return deserialize(source, config, targetType.javaType());
    }

    /**
     * Deserializes an object from a reader containing Base64 encoded content.
     *
     * <p>The reader is not closed after reading, allowing the caller to manage reader lifecycle.
     * The reader should contain Base64 encoded Kryo binary data.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * StringReader sr = new StringReader(base64String);
     * MyObject obj = parser.deserialize(sr, null, MyObject.class);
     * }</pre>
     *
     * @param <T> the target type
     * @param source the reader to read from (must not be {@code null}); an empty reader is not a valid Kryo
     *        payload and fails with {@code KryoException}
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetClass the class for object-only data, or {@code null} for class-and-object data (including serialized nulls)
     * @return the deserialized object instance, or {@code null} if the serialized value was {@code null}
     * @throws IllegalArgumentException if {@code source} is null, or the source text is not valid Base64,
     *         or the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws UncheckedIOException if reading the Base64-encoded Kryo text from {@code source} fails
     * @throws KryoException if the decoded bytes are empty, truncated, incompatible with the target class, or cannot be materialized
     *         by the configured Kryo serializers
     */
    @Override
    public <T> T deserialize(final Reader source, final KryoDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, UncheckedIOException, KryoException {
        N.checkArgNotNull(source, cs.source);

        return deserialize(IOUtil.readAllToString(source), config, targetClass);
    }

    /**
     * Reads an object from an input stream using Kryo deserialization.
     * This is the core deserialization method that handles binary input.
     * The method creates and manages a Kryo {@code Input} instance from the pool.
     *
     * <p><b>Note:</b> This is a private method intended for internal use.
     * External callers should use the public {@link #deserialize} methods instead.</p>
     *
     * <p><b>Usage Examples (internal):</b></p>
     * <pre>{@code
     * ByteArrayInputStream bais = new ByteArrayInputStream(serializedData);
     * MyObject obj = read(bais, MyObject.class);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the input stream to read from
     * @param targetClass the target class to deserialize to (may be {@code null} if class info is in stream)
     * @return the deserialized object
     * @throws UncheckedIOException if reading from {@code source} fails, while decoding or while the remaining bytes are
     *         consumed after decoding; if decoding had already failed, that failure is attached as a suppressed exception
     * @throws IllegalArgumentException if the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws KryoException if the bytes are empty, truncated, incompatible with {@code targetClass}, or cannot be materialized by the configured
     *         Kryo serializers
     */
    private <T> T read(final InputStream source, final Class<? extends T> targetClass) throws UncheckedIOException, IllegalArgumentException, KryoException {
        // Validate merged Kryo registrations and acquire the Kryo instance BEFORE attaching or draining
        // the caller's InputStream, so a registration conflict never consumes bytes from source.
        final Kryo kryo = createKryo();

        try {
            final StreamingInput input;
            synchronized (streamingInputPool) {
                input = streamingInputPool.isEmpty() ? new StreamingInput() : streamingInputPool.remove(streamingInputPool.size() - 1);
            }

            try {
                input.setInputStream(source);
                // The failure already propagating out of decoding, if any. A drain failure thrown from the finally
                // block below would otherwise discard it, along with the only explanation of why decoding stopped.
                Throwable decodingFailure = null;
                try {
                    final T result = targetClass == null ? (T) kryo.readClassAndObject(input) : kryo.readObject(input, targetClass);
                    if (input.readFailure != null) {
                        throw new UncheckedIOException(input.readFailure);
                    }
                    return result;
                } catch (final KryoException e) {
                    if (input.readFailure != null) {
                        throw new UncheckedIOException(input.readFailure);
                    }
                    decodingFailure = e;
                    throw e;
                } catch (final RuntimeException | Error e) {
                    decodingFailure = e;
                    throw e;
                } finally {
                    // Preserve the InputStream overload's complete-consumption contract, including
                    // trailing bytes and malformed payloads, without closing the caller's stream.
                    if (input.readFailure == null && input.exhaustedSource != source) {
                        try {
                            // A partial final block already observed EOF. Reading again could consume
                            // the next segment of a caller-owned stream.
                            while (InternalUtil.fillBytes(source, input.ownedBuffer) == input.ownedBuffer.length) {
                                // Drain using the same owned buffer after decoding has finished.
                            }
                        } catch (final IOException e) {
                            // A source read failure stays an UncheckedIOException, as when the whole stream was read
                            // before decoding; the decoding failure travels with it instead of being lost.
                            final UncheckedIOException drainFailure = new UncheckedIOException(e);
                            if (decodingFailure != null) {
                                drainFailure.addSuppressed(decodingFailure);
                            }
                            throw drainFailure;
                        }
                    }
                }
            } finally {
                input.setInputStream(null);
                input.setVariableLengthEncoding(true);
                input.setMaxArraySize(Integer.MAX_VALUE);
                input.readFailure = null;
                input.exhaustedSource = null;
                synchronized (streamingInputPool) {
                    if (streamingInputPool.size() < POOL_SIZE && input.getBuffer() == input.ownedBuffer) {
                        input.releaseLargeScratchBuffer();
                        streamingInputPool.add(input);
                    }
                }
            }
        } finally {
            recycle(kryo);
        }
    }

    /**
     * Reads an object using Kryo input.
     * This method performs the actual Kryo deserialization. If {@code targetClass} is {@code null},
     * it reads both class and object information from the stream; otherwise it reads
     * just the object data and instantiates the specified class.
     *
     * <p><b>Note:</b> This is a private method intended for internal use.
     * External callers should use the public {@link #deserialize} methods instead.</p>
     *
     * <p><b>Usage Examples (internal):</b></p>
     * <pre>{@code
     * Input in = new Input(new ByteArrayInputStream(data));
     * MyObject obj = read(in, MyObject.class);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the Kryo input to read from
     * @param targetClass the target class to deserialize to (may be {@code null} to read class from stream)
     * @return the deserialized object
     * @throws IllegalArgumentException if the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws KryoException if the bytes are empty, truncated, incompatible with {@code targetClass}, or cannot be materialized by the configured
     *         Kryo serializers
     */
    @SuppressWarnings("unchecked")
    private <T> T read(final Input source, final Class<? extends T> targetClass) throws IllegalArgumentException, KryoException {
        final Kryo kryo = createKryo();

        try {
            if (targetClass == null) {
                return (T) kryo.readClassAndObject(source);
            }

            // A typed zero/false can have exactly the same bytes as class-and-object null.
            // The caller's target selects the format; probing the payload cannot distinguish them.
            return kryo.readObject(source, targetClass);
        } finally {
            recycle(kryo);
        }
    }

    /**
     * Creates a shallow copy of the source object.
     * A {@link RowDataset} copy has its own columns and property map. Its cell objects and
     * property values still refer to the originals. Other types follow their serializers.
     *
     * <p>The copy is created through the class's no-arg constructor (or a registered serializer), so a
     * class without one, such as a {@code Collections.unmodifiable*} wrapper, {@code EnumMap} or this
     * library's {@code ImmutableList}/{@code ImmutableSet}/{@code ImmutableMap}, fails with
     * {@code KryoException}; see the class documentation for the supported shapes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyObject original = new MyObject();
     * original.setName("Test");
     * original.setList(new ArrayList<>(List.of("a", "b")));
     *
     * MyObject copy = parser.shallowCopy(original);
     * // copy.getName() equals "Test"
     * // copy.getList() == original.getList() (same reference)
     * }</pre>
     *
     * @param <T> the type of the object
     * @param source the object to shallow copy (may be {@code null})
     * @return a shallow copy of the source object, or {@code null} if {@code source} is {@code null}
     * @throws IllegalArgumentException if the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws KryoException if a copied object cannot be instantiated or copied by its registered serializer
     */
    public <T> T shallowCopy(final T source) throws IllegalArgumentException, KryoException {
        final Kryo kryo = createKryo();
        boolean copied = false;

        try {
            final T result = kryo.copyShallow(source);
            copied = true;
            return result;
        } finally {
            if (copied) {
                recycle(kryo);
            } else {
                discardKryo(kryo);
            }
        }
    }

    /**
     * Checks whether a custom copy hook or serializer could override the usual constructor requirement.
     * Used by the bean copier only after a failed shallow copy.
     *
     * @param type the root class being copied
     * @return whether a custom copy could be attempted
     * @throws IllegalArgumentException if {@code type} is null
     */
    @Internal
    public boolean hasCustomCopy(final Class<?> type) {
        N.checkArgNotNull(type, cs.type);

        if (KryoCopyable.class.isAssignableFrom(type) || type.isAnnotationPresent(DefaultSerializer.class)) {
            return true;
        }

        // Keep the same lock order as createKryo. A local default can override a global serializer.
        synchronized (kryoPool) {
            if (kryoRegistrationOrder.contains(type)) {
                return kryoClassSerializerMap.containsKey(type) || kryoClassSerializerIdMap.containsKey(type);
            }

            synchronized (ParserFactory._kryoRegistrationLock) {
                return ParserFactory._kryoClassSerializerMap.containsKey(type) || ParserFactory._kryoClassSerializerIdMap.containsKey(type);
            }
        }
    }

    /**
     * Creates a deep copy of the source object.
     * The object and its referenced objects are copied recursively according to their serializers;
     * immutable values may be reused. Unlike {@code serialize} and
     * {@link #encode(Object)}, copying tracks references: cycles are preserved and an object referenced
     * from several places is copied once and shared in the copy.
     *
     * <p>Objects that require new instances are created through their class's no-arg constructor (or a registered
     * serializer), so a graph that contains a class without one, such as a {@code Collections.unmodifiable*}
     * wrapper, {@code EnumMap} or this library's {@code ImmutableList}/{@code ImmutableSet}/{@code ImmutableMap},
     * fails with {@code KryoException} unless a serializer is registered through
     * {@link #register(Class, Serializer)}; see the class documentation for the supported shapes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyObject original = new MyObject();
     * original.setName("Test");
     * original.setList(new ArrayList<>(List.of("a", "b")));
     *
     * MyObject copy = parser.deepCopy(original);
     * // copy.getName() equals "Test"
     * // copy.getList() != original.getList() (different reference)
     * // copy.getList().equals(original.getList()) (same content)
     * }</pre>
     *
     * @param <T> the type of the object
     * @param source the object to deep copy (may be {@code null})
     * @return a deep copy of the source object, or {@code null} if {@code source} is {@code null}
     * @throws IllegalArgumentException if the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws KryoException if a copied object cannot be instantiated or copied by its registered serializer
     */
    public <T> T deepCopy(final T source) throws IllegalArgumentException, KryoException {
        final Kryo kryo = createKryo();
        boolean copied = false;

        try {
            final T result = kryo.copy(source);
            copied = true;
            return result;
        } finally {
            if (copied) {
                recycle(kryo);
            } else {
                discardKryo(kryo);
            }
        }
    }

    private void discardKryo(final Kryo kryo) {
        // Kryo 5.x can retain the failed copy's source in needsCopyReference even after reset().
        // Remove ownership as well as skipping the idle pool so retained state can be collected.
        synchronized (kryoPool) {
            xPool.remove(kryo);
        }
    }

    /**
     * Encodes an object to a byte array.
     * The byte array includes class information and can be decoded without specifying the target class.
     * Object references are not tracked (graphs nested deeper than 256 levels, including cycles through
     * beans or containers, fail with {@code KryoException}; shared references are duplicated) and every class in the graph needs a no-arg
     * constructor or a registered serializer to be decoded again; see the class documentation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyObject obj = new MyObject();
     * byte[] encoded = parser.encode(obj);
     * // Store or transmit the byte array
     * }</pre>
     *
     * @param source the object to encode (may be {@code null})
     * @return the encoded byte array
     * @throws IllegalArgumentException if the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws KryoException if a serializer cannot encode the object graph, or if nesting exceeds 256 levels (including cyclic graphs)
     */
    public byte[] encode(final Object source) throws IllegalArgumentException, KryoException {
        final ByteArrayOutputStream os = Objectory.createByteArrayOutputStream();
        final Output output = createOutput();
        Kryo kryo = null;

        try {
            // Registration validation may fail before serialization starts; still return both borrowed buffers.
            kryo = createKryo();
            output.setOutputStream(os);
            kryo.writeClassAndObject(output, source);

            if (os.size() == 0) {
                return output.toBytes();
            }

            output.flush();

            return os.toByteArray();
        } finally {
            Objectory.recycle(os);
            recycle(output);
            recycle(kryo);
        }
    }

    /**
     * Decodes an object from a byte array.
     * The byte array must have been created with {@link #encode(Object)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] encoded = parser.encode(myObject);
     * MyObject decoded = parser.decode(encoded);
     * }</pre>
     *
     * @param <T> the type of the decoded object
     * @param source the byte array to decode (must not be {@code null}); an empty array is not a valid Kryo
     *        payload and fails with {@code KryoException}
     * @return the decoded object, or {@code null} if the encoded object was {@code null}
     * @throws IllegalArgumentException if {@code source} is null,
     *         or the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     * @throws KryoException if the encoded bytes are empty, truncated or cannot be materialized by the configured Kryo serializers
     */
    @SuppressWarnings("unchecked")
    public <T> T decode(final byte[] source) throws IllegalArgumentException, KryoException {
        N.checkArgNotNull(source, cs.source);

        final Input input = createInput();
        Kryo kryo = null;

        try {
            kryo = createKryo();
            input.setBuffer(source);

            return (T) kryo.readClassAndObject(input);
        } finally {
            recycle(input);
            recycle(kryo);
        }
    }

    /**
     * Registers a class with this parser instance for improved performance.
     * Registration allows Kryo to serialize the class more efficiently.
     * If the class was registered previously through another overload, this call replaces that
     * registration; the most recent call is authoritative.
     * A parser-local registration uses the default serializer even when the same class has a global
     * custom serializer. A global or built-in registration ID is retained; otherwise the class receives the next
     * free ID when it is applied (after the built-in types, all global registrations and this parser's earlier
     * {@code register(Class)} calls; see the class documentation), so the ID is guaranteed to be the same in another
     * JVM only if that JVM makes the same registration calls in the same order with the same library version. Use
     * {@link #register(Class, int)} for an ID that stays stable across different registration sequences and library
     * versions.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * parser.register(MyDomainObject.class);
     * parser.register(MyValueObject.class);
     * // Now these classes will serialize more efficiently
     * }</pre>
     *
     * @param type the class to register
     * @throws IllegalArgumentException if type is {@code null}.
     */
    public void register(final Class<?> type) throws IllegalArgumentException {
        N.checkArgNotNull(type, cs.type);

        synchronized (kryoPool) {
            clearKryoRegistration(type);
            kryoClassSet.add(type);
            kryoRegistrationOrder.add(type);

            xPool.clear();
            kryoPool.clear();
        }
    }

    /**
     * Registers a class with a specific ID for this parser instance.
     * Using fixed IDs ensures compatibility across different JVM instances: unlike the ID of a class registered
     * without one, an explicit ID does not depend on the order of the registration calls.
     * Any earlier registration of the same class through another overload is replaced.
     * The default serializer is used even when the class has a global custom serializer.
     *
     * <p>An ID that Kryo assigns to one of its built-in types may be reused; the built-in type then falls
     * back to a name-based registration, unless a registration of the built-in type itself is applied after this one
     * (see the class documentation), which gives it the next free ID. If the ID is one of the primitive slots (0 for
     * {@code int} and 2-8 for {@code float}, {@code boolean}, {@code byte}, {@code char}, {@code short}, {@code long}
     * and {@code double}), the displaced primitive and its wrapper are re-registered with their original serializer at
     * the next free implicit ID instead, so they stay serializable. That implicit ID follows the order in which the
     * registrations are applied (see the class documentation), so two JVMs exchanging payloads that contain the
     * displaced type must perform the same registrations in the same order.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * parser.register(User.class, 100);
     * parser.register(Order.class, 101);
     * parser.register(Product.class, 102);
     * }</pre>
     *
     * @param type the class to register
     * @param id the non-negative unique ID for this class
     * @throws IllegalArgumentException if type is {@code null}, {@code id} is negative, or {@code id} is
     *         already assigned to another class.
     */
    public void register(final Class<?> type, final int id) throws IllegalArgumentException {
        N.checkArgNotNull(type, cs.type);
        N.checkArgNotNegative(id, cs.id);

        synchronized (kryoPool) {
            synchronized (ParserFactory._kryoRegistrationLock) {
                checkKryoRegistrationIdAvailable(type, id);
                clearKryoRegistration(type);
                kryoClassIdMap.put(type, id);
                kryoRegistrationOrder.add(type);

                xPool.clear();
                kryoPool.clear();
            }
        }
    }

    /**
     * Registers a class with a custom serializer for this parser instance.
     * Custom serializers can handle special serialization requirements.
     * Any earlier registration of the same class through another overload is replaced.
     * The class has no explicit ID: a global or built-in registration ID is retained, otherwise the class receives
     * the next free ID when it is applied: after all global registrations, this parser's {@code register(Class)} and
     * {@code register(Class, int)} registrations and its earlier {@code register(Class, Serializer)} calls (see the
     * class documentation).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * parser.register(DateTime.class, new DateTimeSerializer());
     * parser.register(Money.class, new MoneySerializer());
     * }</pre>
     *
     * @param type the class to register
     * @param serializer the custom serializer for this class
     * @throws IllegalArgumentException if type or serializer is {@code null}.
     */
    public void register(final Class<?> type, final Serializer<?> serializer) throws IllegalArgumentException {
        N.checkArgNotNull(type, cs.type);
        N.checkArgNotNull(serializer, cs.serializer);

        synchronized (kryoPool) {
            clearKryoRegistration(type);
            kryoClassSerializerMap.put(type, serializer);
            kryoRegistrationOrder.add(type);

            xPool.clear();
            kryoPool.clear();
        }
    }

    /**
     * Registers a class with a custom serializer and specific ID for this parser instance.
     * Combines the benefits of custom serialization and fixed IDs.
     * Any earlier registration of the same class through another overload is replaced.
     * The ID rules, including the relocation of a displaced primitive, are those of {@link #register(Class, int)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * parser.register(BigDecimal.class, new BigDecimalSerializer(), 200);
     * parser.register(UUID.class, new UUIDSerializer(), 201);
     * }</pre>
     *
     * @param type the class to register
     * @param serializer the custom serializer for this class
     * @param id the non-negative unique ID for this class
     * @throws IllegalArgumentException if type or serializer is {@code null}, {@code id} is negative, or
     *         {@code id} is already assigned to another class.
     */
    public void register(final Class<?> type, final Serializer<?> serializer, final int id) throws IllegalArgumentException {
        N.checkArgNotNull(type, cs.type);
        N.checkArgNotNull(serializer, cs.serializer);
        N.checkArgNotNegative(id, cs.id);

        synchronized (kryoPool) {
            synchronized (ParserFactory._kryoRegistrationLock) {
                checkKryoRegistrationIdAvailable(type, id);
                clearKryoRegistration(type);
                kryoClassSerializerIdMap.put(type, Tuple.of(serializer, id));
                kryoRegistrationOrder.add(type);

                xPool.clear();
                kryoPool.clear();
            }
        }
    }

    /**
     * @throws IllegalArgumentException if the registration ID is already assigned to a different class
     */
    private void checkKryoRegistrationIdAvailable(final Class<?> type, final int id) throws IllegalArgumentException {
        for (final Map.Entry<Class<?>, Integer> entry : kryoClassIdMap.entrySet()) {
            if (entry.getValue().intValue() == id && !ParserFactory.sameKryoRegistrationTarget(entry.getKey(), type)) {
                throw new IllegalArgumentException("Kryo registration ID " + id + " is already assigned to " + entry.getKey().getName());
            }
        }

        for (final Map.Entry<Class<?>, Tuple2<Serializer<?>, Integer>> entry : kryoClassSerializerIdMap.entrySet()) {
            if (entry.getValue()._2.intValue() == id && !ParserFactory.sameKryoRegistrationTarget(entry.getKey(), type)) {
                throw new IllegalArgumentException("Kryo registration ID " + id + " is already assigned to " + entry.getKey().getName());
            }
        }

        ParserFactory.checkKryoRegistrationIdAvailable(type, id);
    }

    private void checkMergedKryoRegistrationIds() {
        // Each scope already enforces uniqueness when registering. Global IDs may have
        // changed since the local check. Index them once so refreshing the pool takes
        // linear time, and never retain the index beyond this locked snapshot.
        if ((kryoClassIdMap.isEmpty() && kryoClassSerializerIdMap.isEmpty())
                || (ParserFactory._kryoClassIdMap.isEmpty() && ParserFactory._kryoClassSerializerIdMap.isEmpty())) {
            return;
        }

        final Map<Integer, Class<?>> globalIds = HashMap.newHashMap(ParserFactory._kryoClassIdMap.size() + ParserFactory._kryoClassSerializerIdMap.size());
        ParserFactory._kryoClassIdMap.forEach((type, id) -> globalIds.put(id, type));
        ParserFactory._kryoClassSerializerIdMap.forEach((type, registration) -> globalIds.put(registration._2, type));

        kryoClassIdMap.forEach((type, id) -> checkGlobalRegistration(globalIds, type, id));
        kryoClassSerializerIdMap.forEach((type, registration) -> checkGlobalRegistration(globalIds, type, registration._2));
    }

    private static void checkGlobalRegistration(final Map<Integer, Class<?>> globalIds, final Class<?> type, final Integer id) {
        final Class<?> globalType = globalIds.get(id);
        if (globalType != null && !ParserFactory.sameKryoRegistrationTarget(globalType, type)) {
            throw new IllegalArgumentException("Kryo registration ID " + id + " is already assigned to " + globalType.getName());
        }
    }

    /**
     * Clears all earlier registration variants for {@code type}, making the most recent
     * {@code register(...)} call authoritative. Without this, stale entries in the maps below
     * were all replayed and the hard-coded replay order, rather than call order, chose the winner.
     * The class also leaves the replay order, so the caller's registration is appended at the position
     * of the latest call.
     */
    private void clearKryoRegistration(final Class<?> type) {
        mergedKryoRegistrationIdsChecked = false;
        kryoClassSet.remove(type);
        kryoClassIdMap.remove(type);
        kryoClassSerializerMap.remove(type);
        kryoClassSerializerIdMap.remove(type);
        kryoRegistrationOrder.remove(type);
    }

    private static final Set<Class<?>> builtInClassesToRegister = new LinkedHashSet<>();

    static {
        builtInClassesToRegister.add(boolean.class);
        builtInClassesToRegister.add(char.class);
        builtInClassesToRegister.add(byte.class);
        builtInClassesToRegister.add(short.class);
        builtInClassesToRegister.add(int.class);
        builtInClassesToRegister.add(long.class);
        builtInClassesToRegister.add(float.class);
        builtInClassesToRegister.add(double.class);

        builtInClassesToRegister.add(Boolean.class);
        builtInClassesToRegister.add(Character.class);
        builtInClassesToRegister.add(Byte.class);
        builtInClassesToRegister.add(Short.class);
        builtInClassesToRegister.add(Integer.class);
        builtInClassesToRegister.add(Long.class);
        builtInClassesToRegister.add(Float.class);
        builtInClassesToRegister.add(Double.class);

        builtInClassesToRegister.add(String.class);

        builtInClassesToRegister.add(Enum.class);
        builtInClassesToRegister.add(Class.class);
        builtInClassesToRegister.add(Object.class);

        builtInClassesToRegister.add(BigInteger.class);
        builtInClassesToRegister.add(BigDecimal.class);

        builtInClassesToRegister.add(java.util.Date.class);
        builtInClassesToRegister.add(Calendar.class);
        builtInClassesToRegister.add(GregorianCalendar.class);
        builtInClassesToRegister.add(XMLGregorianCalendar.class);

        builtInClassesToRegister.add(Collection.class);
        builtInClassesToRegister.add(List.class);
        builtInClassesToRegister.add(ArrayList.class);
        builtInClassesToRegister.add(LinkedList.class);
        builtInClassesToRegister.add(Stack.class);
        builtInClassesToRegister.add(Vector.class);
        builtInClassesToRegister.add(Set.class);
        builtInClassesToRegister.add(HashSet.class);
        builtInClassesToRegister.add(LinkedHashSet.class);
        builtInClassesToRegister.add(SortedSet.class);
        builtInClassesToRegister.add(NavigableSet.class);
        builtInClassesToRegister.add(TreeSet.class);
        builtInClassesToRegister.add(Queue.class);
        builtInClassesToRegister.add(Deque.class);
        builtInClassesToRegister.add(BlockingDeque.class);
        builtInClassesToRegister.add(ArrayDeque.class);
        builtInClassesToRegister.add(ArrayBlockingQueue.class);
        builtInClassesToRegister.add(LinkedBlockingQueue.class);
        builtInClassesToRegister.add(ConcurrentLinkedQueue.class);
        builtInClassesToRegister.add(LinkedBlockingDeque.class);
        builtInClassesToRegister.add(ConcurrentLinkedDeque.class);
        builtInClassesToRegister.add(PriorityQueue.class);
        builtInClassesToRegister.add(DelayQueue.class);
        builtInClassesToRegister.add(Map.class);
        builtInClassesToRegister.add(HashMap.class);
        builtInClassesToRegister.add(LinkedHashMap.class);
        builtInClassesToRegister.add(IdentityHashMap.class);
        builtInClassesToRegister.add(ConcurrentMap.class);
        builtInClassesToRegister.add(ConcurrentHashMap.class);
        builtInClassesToRegister.add(SortedMap.class);
        builtInClassesToRegister.add(NavigableMap.class);
        builtInClassesToRegister.add(TreeMap.class);
        builtInClassesToRegister.add(Iterator.class);

        builtInClassesToRegister.add(File.class);
        builtInClassesToRegister.add(InputStream.class);
        builtInClassesToRegister.add(ByteArrayInputStream.class);
        builtInClassesToRegister.add(FileInputStream.class);
        builtInClassesToRegister.add(OutputStream.class);
        builtInClassesToRegister.add(ByteArrayOutputStream.class);
        builtInClassesToRegister.add(FileOutputStream.class);
        builtInClassesToRegister.add(Reader.class);
        builtInClassesToRegister.add(StringReader.class);
        builtInClassesToRegister.add(FileReader.class);
        builtInClassesToRegister.add(InputStreamReader.class);
        builtInClassesToRegister.add(Writer.class);
        builtInClassesToRegister.add(StringWriter.class);
        builtInClassesToRegister.add(FileWriter.class);
        builtInClassesToRegister.add(OutputStreamWriter.class);

        builtInClassesToRegister.add(Date.class);
        builtInClassesToRegister.add(Time.class);
        builtInClassesToRegister.add(Timestamp.class);

        builtInClassesToRegister.add(Blob.class);
        builtInClassesToRegister.add(Clob.class);
        builtInClassesToRegister.add(NClob.class);
        builtInClassesToRegister.add(SQLXML.class);
        builtInClassesToRegister.add(RowId.class);

        builtInClassesToRegister.add(URL.class);

        builtInClassesToRegister.add(BooleanList.class);
        builtInClassesToRegister.add(CharList.class);
        builtInClassesToRegister.add(ByteList.class);
        builtInClassesToRegister.add(ShortList.class);
        builtInClassesToRegister.add(IntList.class);
        builtInClassesToRegister.add(LongList.class);
        builtInClassesToRegister.add(FloatList.class);
        builtInClassesToRegister.add(DoubleList.class);

        builtInClassesToRegister.add(MutableBoolean.class);
        builtInClassesToRegister.add(MutableChar.class);
        builtInClassesToRegister.add(MutableByte.class);
        builtInClassesToRegister.add(MutableShort.class);
        builtInClassesToRegister.add(MutableInt.class);
        builtInClassesToRegister.add(MutableLong.class);
        builtInClassesToRegister.add(MutableFloat.class);
        builtInClassesToRegister.add(MutableDouble.class);

        builtInClassesToRegister.add(OptionalBoolean.class);
        builtInClassesToRegister.add(OptionalChar.class);
        builtInClassesToRegister.add(OptionalByte.class);
        builtInClassesToRegister.add(OptionalShort.class);
        builtInClassesToRegister.add(OptionalInt.class);
        builtInClassesToRegister.add(OptionalLong.class);
        builtInClassesToRegister.add(OptionalFloat.class);
        builtInClassesToRegister.add(OptionalDouble.class);
        builtInClassesToRegister.add(Optional.class);
        builtInClassesToRegister.add(Nullable.class);
        builtInClassesToRegister.add(Holder.class);

        builtInClassesToRegister.add(Fraction.class);
        builtInClassesToRegister.add(Range.class);
        builtInClassesToRegister.add(Duration.class);
        builtInClassesToRegister.add(Pair.class);
        builtInClassesToRegister.add(Triple.class);
        builtInClassesToRegister.add(Tuple.class);
        builtInClassesToRegister.add(Tuple1.class);
        builtInClassesToRegister.add(Tuple2.class);
        builtInClassesToRegister.add(Tuple3.class);
        builtInClassesToRegister.add(Tuple4.class);
        builtInClassesToRegister.add(Tuple5.class);
        builtInClassesToRegister.add(Tuple6.class);
        builtInClassesToRegister.add(Tuple7.class);
        builtInClassesToRegister.add(Tuple8.class);
        builtInClassesToRegister.add(Tuple9.class);

        builtInClassesToRegister.add(BiMap.class);
        builtInClassesToRegister.add(Multimap.class);
        builtInClassesToRegister.add(ListMultimap.class);
        builtInClassesToRegister.add(SetMultimap.class);
        builtInClassesToRegister.add(Multiset.class);
        builtInClassesToRegister.add(HBaseColumn.class);

        builtInClassesToRegister.add(Type.class);
        builtInClassesToRegister.add(Dataset.class);
        builtInClassesToRegister.add(RowDataset.class);
        builtInClassesToRegister.add(Sheet.class);

        builtInClassesToRegister.add(Map.Entry.class);

        builtInClassesToRegister.add(java.time.Duration.class);
        builtInClassesToRegister.add(Instant.class);
        builtInClassesToRegister.add(LocalDate.class);
        builtInClassesToRegister.add(LocalDateTime.class);
        builtInClassesToRegister.add(LocalTime.class);
        builtInClassesToRegister.add(OffsetDateTime.class);
        builtInClassesToRegister.add(OffsetTime.class);
        builtInClassesToRegister.add(ZonedDateTime.class);
        builtInClassesToRegister.add(Year.class);
        builtInClassesToRegister.add(YearMonth.class);

        final List<Class<?>> classes = new ArrayList<>(builtInClassesToRegister);
        for (final Class<?> cls : classes) {
            Class<?> arrayClass = cls;

            for (int i = 0; i < 3; i++) {
                arrayClass = arrayClass.arrayType();

                builtInClassesToRegister.add(arrayClass);
            }
        }
    }

    private static final Map<Integer, Class<?>> builtInRegistrationIdMap = createBuiltInRegistrationIdMap();

    private static Map<Integer, Class<?>> createBuiltInRegistrationIdMap() {
        final Kryo kryo = new Kryo();
        kryo.setRegistrationRequired(false);

        for (final Class<?> cls : builtInClassesToRegister) {
            kryo.register(cls);
        }

        final Map<Integer, Class<?>> result = new HashMap<>();

        for (int id = 0, max = kryo.getNextRegistrationId(); id < max; id++) {
            final Registration registration = kryo.getRegistration(id);

            if (registration != null) {
                result.put(id, registration.getType());
            }
        }

        return java.util.Collections.unmodifiableMap(result);
    }

    /**
     * Creates and configures a new Kryo instance with all registered types.
     * This method retrieves a Kryo instance from the pool if available, or creates a new one
     * configured with all built-in types, globally registered types, and instance-specific types.
     * The Kryo instance is configured with registration not required, allowing serialization
     * of unregistered classes (though registered classes perform better).
     *
     * <p>The Kryo instance includes registrations from (in order):</p>
     * <ul>
     *   <li>Built-in types (primitives, collections, common Java types, etc.)</li>
     *   <li>Globally registered types via {@link ParserFactory}, kind by kind, each kind in the order of the
     *       {@code registerKryo} calls (see the class documentation)</li>
     *   <li>Instance-specific registered types via {@link #register} methods, in the same way</li>
     * </ul>
     * <p>A class registered without an explicit ID receives the next free ID in this order (see the class
     * documentation).</p>
     *
     * <p><b>Note:</b> This method is package-scoped (the class is final) and not part of the public API.</p>
     *
     * <p><b>Usage Examples (internal):</b></p>
     * <pre>{@code
     * Kryo kryo = parser.createKryo();
     * try {
     *     // Use kryo for serialization
     * } finally {
     *     parser.recycle(kryo);
     * }
     * }</pre>
     *
     * @return a configured Kryo instance ready for use
     * @throws IllegalArgumentException if the merged global and per-parser Kryo registrations assign one registration ID to two different classes
     */
    Kryo createKryo() throws IllegalArgumentException {
        synchronized (kryoPool) {
            synchronized (ParserFactory._kryoRegistrationLock) {
                refreshRegistrations();

                // Keep the global lock through the pooled-instance decision. Otherwise a global
                // registration could complete after the version check but before this removal,
                // allowing one stale pooled Kryo to escape after the new registration is visible.
                if (!kryoPool.isEmpty()) {
                    final Kryo pooled = kryoPool.removeLast();
                    xPool.put(pooled, pooled);
                    return pooled;
                }
            }
        }

        // Build the base Kryo instance and register the ~560 immutable built-in types outside both locks
        // so pool misses do not stall concurrent KryoParser operations across the JVM.
        final Kryo kryo = new Kryo();

        kryo.setRegistrationRequired(false);
        // Reference tracking changes the wire format. Bound nesting instead so a self-containing
        // list or array fails in Kryo before it exhausts the thread's stack.
        kryo.setMaxDepth(MAX_DEPTH);
        // Kryo's constructor registers String with StringSerializer but declares no default serializer for it, so
        // re-registering String at an explicit ID, or its name-based fallback once ID 1 is reused, would get FieldSerializer,
        // which reflects into String internals (needs --add-opens java.lang) and writes the JVM's own string layout.
        kryo.addDefaultSerializer(String.class, DefaultSerializers.StringSerializer.class);
        kryo.addDefaultSerializer(RowDataset.class, new RowDatasetKryoSerializer());
        kryo.addDefaultSerializer(Sheet.class, new SheetKryoSerializer(kryo));

        final Map<Class<?>, Serializer<?>> primitiveSerializers = HashMap.newHashMap(16);

        for (final Class<?> cls : builtInClassesToRegister) {
            final Registration registration = kryo.register(cls);

            if (cls.isPrimitive()) {
                // Kryo registers these serializers directly, without default factories for primitives or wrappers.
                // Retain the originals before global registrations can replace their shared registration.
                primitiveSerializers.put(cls, registration.getSerializer());
                primitiveSerializers.put(ClassUtil.wrap(cls), registration.getSerializer());
            }
        }

        synchronized (kryoPool) {
            synchronized (ParserFactory._kryoRegistrationLock) {
                refreshRegistrations();

                // Keep the registry lock until the fully configured instance is published/returned.
                // This makes creation linearizable with global register calls: a registration either
                // precedes this instance and is replayed here, or follows this return and invalidates it
                // before it can subsequently be obtained from the pool.
                replayGlobalKryoRegistrations(kryo);
                replayKryoRegistrations(kryo, primitiveSerializers);

                xPool.put(kryo, kryo);

                return kryo;
            }
        }
    }

    // Called under both locks before taking a pooled instance and again after a
    // pool miss. Building the built-in registrations deliberately releases the locks.
    private void refreshRegistrations() {
        final long currentVersion = ParserFactory._kryoRegistrationVersion.get();
        if (globalKryoRegistrationVersion != currentVersion) {
            xPool.clear();
            kryoPool.clear();
            globalKryoRegistrationVersion = currentVersion;
            mergedKryoRegistrationIdsChecked = false;
        }

        if (!mergedKryoRegistrationIdsChecked) {
            checkMergedKryoRegistrationIds();
            mergedKryoRegistrationIdsChecked = true;
        }
    }

    // Each scope (global, then this parser) is replayed kind by kind - class-only, ID-only, serializer-only, serializer+ID,
    // the order of the former collection-by-collection replay - but each kind by walking the call-ordered log instead of
    // its collection. The collections hash their Class keys by identity, so their order differs between JVMs, and a class
    // without an explicit ID receives the next free ID when it is replayed. Keeping the kind order keeps every ID that did
    // not depend on that hash order unchanged; only the order within a kind is now fixed, to the order of the latest calls.

    private static void replayGlobalKryoRegistrations(final Kryo kryo) {
        final Set<Class<?>> order = ParserFactory._kryoRegistrationOrder;

        for (final Class<?> cls : order) {
            if (ParserFactory._kryoClassSet.contains(cls)) {
                kryo.register(cls);
            }
        }

        for (final Class<?> cls : order) {
            final Integer id = ParserFactory._kryoClassIdMap.get(cls);

            if (id != null) {
                registerKryo(kryo, cls, id);
            }
        }

        for (final Class<?> cls : order) {
            final Serializer<?> serializer = ParserFactory._kryoClassSerializerMap.get(cls);

            if (serializer != null) {
                kryo.register(cls, serializer);
            }
        }

        for (final Class<?> cls : order) {
            final Tuple2<Serializer<?>, Integer> serializerAndId = ParserFactory._kryoClassSerializerIdMap.get(cls);

            if (serializerAndId != null) {
                registerKryo(kryo, cls, serializerAndId._1, serializerAndId._2);
            }
        }
    }

    private void replayKryoRegistrations(final Kryo kryo, final Map<Class<?>, Serializer<?>> primitiveSerializers) {
        for (final Class<?> cls : kryoRegistrationOrder) {
            if (kryoClassSet.contains(cls)) {
                // register(Class) leaves an existing global serializer unchanged. The serializer overload
                // makes this local default authoritative while retaining the registration's assigned ID.
                final Serializer<?> primitiveSerializer = primitiveSerializers.get(cls);
                kryo.register(cls, primitiveSerializer == null ? kryo.getDefaultSerializer(cls) : primitiveSerializer);
            }
        }

        for (final Class<?> cls : kryoRegistrationOrder) {
            final Integer id = kryoClassIdMap.get(cls);

            if (id != null) {
                // A local ID-only registration requests the default serializer, just like register(Class).
                // The current primitive registration may already carry a global custom serializer, so use
                // the original captured before global registrations rather than preserving that override.
                final Serializer<?> primitiveSerializer = primitiveSerializers.get(cls);
                registerKryo(kryo, cls, primitiveSerializer == null ? kryo.getDefaultSerializer(cls) : primitiveSerializer, id);
            }
        }

        for (final Class<?> cls : kryoRegistrationOrder) {
            final Serializer<?> serializer = kryoClassSerializerMap.get(cls);

            if (serializer != null) {
                kryo.register(cls, serializer);
            }
        }

        for (final Class<?> cls : kryoRegistrationOrder) {
            final Tuple2<Serializer<?>, Integer> serializerAndId = kryoClassSerializerIdMap.get(cls);

            if (serializerAndId != null) {
                registerKryo(kryo, cls, serializerAndId._1, serializerAndId._2);
            }
        }
    }

    private static void registerKryo(final Kryo kryo, final Class<?> type, final int id) {
        final Registration registration = kryo.getClassResolver().getRegistration(type);
        final Serializer<?> serializer = registration != null && ClassUtil.isPrimitiveType(registration.getType())
                && ClassUtil.wrap(registration.getType()) == ClassUtil.wrap(type) ? registration.getSerializer() : kryo.getDefaultSerializer(type);
        registerKryo(kryo, type, serializer, id);
    }

    private static void registerKryo(final Kryo kryo, final Class<?> type, final Serializer<?> serializer, final int id) {
        checkKryoRegistrationIdAvailable(kryo, type, id);
        final Registration displacedPrimitive = displacedPrimitiveRegistration(kryo, type, id);
        final Registration previous = kryo.getClassResolver().getRegistration(type);
        // Primitive and wrapper classes share one registration. Registering only the wrapper after
        // removing that entry strands the primitive, for which Kryo cannot create a FieldSerializer.
        final Class<?> registrationType = previous != null && ClassUtil.isPrimitiveType(previous.getType()) ? previous.getType() : type;
        unregisterKryoRegistrationAtDifferentId(kryo, type, id);
        // Kryo.register(Class, int) returns an existing name-based registration unchanged.
        // Use the serializer overload so an explicit ID can replace an earlier implicit
        // registration for the same class. Primitive and wrapper classes share Kryo's
        // primitive registration, whose specialized serializer must survive relocation.
        kryo.register(registrationType, serializer, id);

        if (displacedPrimitive != null) {
            // Kryo drops the displaced primitive together with its wrapper alias, and the wrapper then falls
            // back to FieldSerializer, which cannot instantiate Integer/Long/... Re-register the PRIMITIVE
            // class (registering the wrapper would leave int.class itself unregistered) with its original
            // serializer at the next free ID, after the user registration so the two cannot collide.
            kryo.register(displacedPrimitive.getType(), displacedPrimitive.getSerializer(), kryo.getNextRegistrationId());
        }
    }

    /**
     * Returns Kryo's registration for a value primitive type that {@code type} is about to displace from {@code id},
     * or {@code null} when the slot is free, holds a non-primitive (or {@code void.class}), or holds the primitive
     * counterpart of {@code type} (a wrapper re-registered at its own slot keeps the shared registration).
     */
    private static Registration displacedPrimitiveRegistration(final Kryo kryo, final Class<?> type, final int id) {
        final Registration occupant = kryo.getRegistration(id);

        return occupant != null && ClassUtil.isPrimitiveType(occupant.getType()) && !ParserFactory.sameKryoRegistrationTarget(occupant.getType(), type)
                ? occupant
                : null;
    }

    /**
     * @throws IllegalArgumentException if the registration ID belongs to a different non-primitive class and is not a replaceable built-in registration
     */
    private static void checkKryoRegistrationIdAvailable(final Kryo kryo, final Class<?> type, final int id) throws IllegalArgumentException {
        final Registration registration = kryo.getRegistration(id);

        // A value primitive occupant is always displaceable (it is relocated, see registerKryo), including one that
        // an earlier displacement already moved to an implicit ID outside builtInRegistrationIdMap.
        // Use ClassUtil.isPrimitiveType so void.class is not treated as a displaceable built-in primitive.
        if (registration != null && !ParserFactory.sameKryoRegistrationTarget(registration.getType(), type)
                && !ClassUtil.isPrimitiveType(registration.getType()) && builtInRegistrationIdMap.get(id) != registration.getType()) {
            throw new IllegalArgumentException("Kryo registration ID " + id + " is already assigned to " + registration.getType().getName());
        }
    }

    private static void unregisterKryoRegistrationAtDifferentId(final Kryo kryo, final Class<?> type, final int id) {
        // Kryo.getRegistration(Class) creates an implicit registration when registration is
        // optional. Query the resolver directly so merely preparing an explicit registration
        // does not create a name-based (-1) entry that Kryo.register(Class, int) would retain.
        final Registration registration = kryo.getClassResolver().getRegistration(type);

        if (registration != null && registration.getId() >= 0 && registration.getId() != id) {
            kryo.getClassResolver().unregister(registration.getId());
        }
    }

    /**
     * Recycles a Kryo instance back to the pool for reuse.
     * This method returns the Kryo instance to the object pool if it was originally
     * created by this parser instance and if the pool is not at maximum capacity.
     * Recycling Kryo instances improves performance by avoiding repeated initialization.
     *
     * <p>The Kryo instance will not be recycled if:</p>
     * <ul>
     *   <li>The kryo instance is {@code null}</li>
     *   <li>The Kryo instance is not checked out from the current registration version</li>
     *   <li>A serializer installed a reference resolver, changed the class loader or required registrations</li>
     *   <li>The pool is already at maximum capacity</li>
     * </ul>
     *
     * <p><b>Note:</b> This method is package-private and not part of the public API.</p>
     *
     * <p><b>Usage Examples (internal):</b></p>
     * <pre>{@code
     * Kryo kryo = parser.createKryo();
     * try {
     *     // Use kryo for serialization
     * } finally {
     *     parser.recycle(kryo);
     * }
     * }</pre>
     *
     * @param kryo the Kryo instance to recycle (may be {@code null})
     */
    void recycle(final Kryo kryo) {
        if (kryo == null) {
            return;
        }

        // Kryo.reset() clears graph data only. A custom serializer can leave reference tracking enabled,
        // changing the next payload's wire format. Disabling it still retains the installed resolver.
        if (kryo.getReferenceResolver() != null || kryo.isRegistrationRequired() || kryo.getClassLoader() != Kryo.class.getClassLoader()) {
            discardKryo(kryo);
            return;
        }

        kryo.setMaxDepth(MAX_DEPTH);
        kryo.setCopyReferences(true);
        kryo.setAutoReset(true);
        kryo.reset();

        synchronized (kryoPool) {
            if (xPool.remove(kryo) != null && kryoPool.size() < POOL_SIZE) {
                kryoPool.add(kryo);
            }
        }
    }

    /**
     * Creates a new {@code Output} instance from the pool or creates a new one if the pool is empty.
     * This method uses object pooling to reduce allocation overhead and improve performance.
     * The returned {@code Output} instance is configured with the default buffer size.
     *
     * <p><b>Note:</b> This method is package-private and not part of the public API.</p>
     *
     * <p><b>Usage Examples (internal):</b></p>
     * <pre>{@code
     * Output out = KryoParser.createOutput();
     * try {
     *     java.io.ByteArrayOutputStream target = new java.io.ByteArrayOutputStream();
     *     out.setOutputStream(target);
     *     out.writeString("value");
     *     out.flush();
     * } finally {
     *     KryoParser.recycle(out);
     * }
     * }</pre>
     *
     * @return a Kryo {@code Output} instance ready for use
     */
    static Output createOutput() {
        synchronized (outputPool) {
            if (!outputPool.isEmpty()) {
                final NonClosingOutput output = outputPool.removeLast();
                output.pooled = false;
                return output;
            }
            return new NonClosingOutput(BUFFER_SIZE);
        }
    }

    /**
     * Recycles an {@code Output} instance back to the pool for reuse.
     * This method returns the {@code Output} to the object pool if it meets size constraints,
     * allowing it to be reused by future operations. The output's stream is set to {@code null}
     * and variable-length encoding is reset to {@code true} before pooling to prevent resource
     * leaks and cross-call configuration bleed.
     *
     * <p>The output will not be recycled if:</p>
     * <ul>
     *   <li>The output is {@code null}</li>
     *   <li>The output is foreign or no longer uses its original fixed-capacity buffer</li>
     *   <li>The pool is already at maximum capacity</li>
     * </ul>
     *
     * <p><b>Note:</b> This method is package-private and not part of the public API.</p>
     *
     * <p><b>Usage Examples (internal):</b></p>
     * <pre>{@code
     * Output out = KryoParser.createOutput();
     * try {
     *     out.writeInt(42);
     * } finally {
     *     KryoParser.recycle(out);
     * }
     * }</pre>
     *
     * @param output the {@code Output} instance to recycle (may be {@code null})
     */
    static void recycle(final Output output) {
        if (!(output instanceof NonClosingOutput owned)) {
            return;
        }

        owned.setOutputStream(null);
        owned.setVariableLengthEncoding(true);

        // A custom serializer can install caller storage even at the standard size. Reusing
        // it would let the next serialization overwrite data still owned by the caller.
        if (owned.getBuffer() != owned.ownedBuffer || owned.getMaxCapacity() != BUFFER_SIZE) {
            return;
        }

        synchronized (outputPool) {
            if (!owned.pooled && outputPool.size() < POOL_SIZE) {
                owned.pooled = true;
                outputPool.add(owned);
            }
        }
    }

    /**
     * Creates a new {@code Input} instance from the pool or creates a new one if the pool is empty.
     * This method uses object pooling to reduce allocation overhead and improve performance.
     * No payload buffer is allocated by this method. Install the data to read with {@code setBuffer} before use.
     *
     * <p><b>Note:</b> This method is package-private and not part of the public API.</p>
     *
     * <p><b>Usage Examples (internal):</b></p>
     * <pre>{@code
     * Input in = KryoParser.createInput();
     * try {
     *     in.setBuffer(new byte[] { 42 });
     *     int value = in.readByteUnsigned();   // returns 42
     * } finally {
     *     KryoParser.recycle(in);
     * }
     * }</pre>
     *
     * @return a Kryo {@code Input} instance ready for use
     */
    static Input createInput() {
        synchronized (inputPool) {
            if (!inputPool.isEmpty()) {
                final BorrowedInput input = inputPool.removeLast();
                input.pooled = false;
                return input;
            }
            return new BorrowedInput();
        }
    }

    /**
     * Recycles an {@code Input} instance back to the pool for reuse.
     * This method returns the {@code Input} to the object pool if it meets size constraints,
     * allowing it to be reused by future operations. The input's stream is set to {@code null} and its
     * buffer is replaced by an empty array before pooling, so the pool neither leaks a stream nor retains the last payload.
     * Inputs created by {@link #createInput()} borrow their payload; its size does not prevent reuse. Their
     * owned character scratch buffer is reduced after unusually large strings.
     *
     * <p>The input will not be recycled if:</p>
     * <ul>
     *   <li>The input is {@code null}</li>
     *   <li>The input was not created by {@code createInput()}</li>
     *   <li>The pool is already at maximum capacity</li>
     * </ul>
     *
     * <p><b>Note:</b> This method is package-private and not part of the public API.</p>
     *
     * <p><b>Usage Examples (internal):</b></p>
     * <pre>{@code
     * Input in = KryoParser.createInput();
     * try {
     *     in.setBuffer(new byte[] { 42 });
     *     int value = in.readByteUnsigned();   // returns 42
     * } finally {
     *     KryoParser.recycle(in);
     * }
     * }</pre>
     *
     * @param input the {@code Input} instance to recycle (may be {@code null})
     */
    static void recycle(final Input input) {
        if (!(input instanceof BorrowedInput borrowed)) {
            return;
        }

        borrowed.setVariableLengthEncoding(true);
        borrowed.setMaxArraySize(Integer.MAX_VALUE);
        // The payload belongs to the caller. Detach even if the pool is full.
        borrowed.setBuffer(N.EMPTY_BYTE_ARRAY);
        borrowed.releaseLargeScratchBuffer();

        synchronized (inputPool) {
            if (!borrowed.pooled && inputPool.size() < POOL_SIZE) {
                borrowed.pooled = true;
                inputPool.add(borrowed);
            }
        }
    }
}
