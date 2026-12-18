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

package com.landawn.abacus.util;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.exception.UncheckedIOException;

/**
 * A factory class for creating and recycling commonly used objects to reduce memory allocation overhead.
 * This class maintains object pools for various data structures and buffers, allowing for efficient
 * reuse of objects in performance-critical applications.
 *
 * <p>The Objectory pattern helps to:</p>
 * <ul>
 *   <li>Reduce garbage collection pressure by reusing objects</li>
 *   <li>Improve performance in scenarios with frequent object creation/destruction</li>
 *   <li>Provide pre-sized buffers for common I/O operations</li>
 * </ul>
 *
 * <p><b>Important:</b> Recycle only objects obtained from the matching {@code create*} method,
 * recycle each object at most once, and do not access it after recycling because another caller
 * may immediately acquire the same instance. Callers remain responsible for closing the
 * underlying streams they supply.</p>
 *
 * <p>Recycling an open writer flushes pending output. If a destination write or flush has
 * already failed, recycling does not retry that operation. A write may have transferred
 * part of its input before failing, so discard the failed output or check it before retrying.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create and use a StringBuilder
 * StringBuilder sb = Objectory.createStringBuilder();
 * try {
 *     sb.append("Hello").append(" ").append("World");
 *     String result = sb.toString();
 * } finally {
 *     Objectory.recycle(sb);   // returns sb to the pool for reuse
 * }
 * }</pre>
 *
 * <p><b>Note:</b> This is an internal utility class ({@link Internal @Internal},
 * {@link Beta @Beta}) and is not intended for use outside this library. Several
 * {@code create*}/{@code recycle} methods are marked {@code @deprecated} solely
 * to discourage external use.</p>
 *
 * @see java.io.BufferedWriter
 * @see java.io.BufferedReader
 */
@Internal
@Beta
public final class Objectory {

    /** Number of bytes in one kibibyte, used to express the buffer sizes below. */
    static final int KB = 1024;

    /**
     * The default buffer size used by the {@code char[]}, {@code byte[]}, {@link StringBuilder} and
     * {@link ByteArrayOutputStream} factories. Only {@code char[]} and {@code byte[]} buffers of exactly this
     * length are eligible for pooling; builders and output streams may have smaller capacities.
     *
     * <p><b>Units.</b> The expression below is {@code clamp(IOUtil.MAX_MEMORY_IN_MB, 16 * KB, 128 * KB)}:
     * {@link IOUtil#MAX_MEMORY_IN_MB} is a megabyte count, but it is used here as a raw scaling number
     * rather than as a byte count, so the result is one byte of buffer per megabyte of maximum heap. In
     * practice the 16 KB floor binds for every heap up to and including 16 GB; above that the value scales
     * linearly (a 32 GB heap gives 32 KB, a 64 GB heap gives 64 KB) and it saturates at the 128 KB ceiling
     * from 128 GB up.</p>
     *
     * <p>The expression is kept as it is deliberately. Multiplying the heap figure by {@code KB} to "repair"
     * the units would pin the value at the 128 KB ceiling on every machine with a heap of 128 MB or more,
     * raising the buffers retained by the four pools sized from this constant ({@code POOL_SIZE_FOR_BUFFER}
     * entries each) from roughly 6 MB to roughly 48 MB, and moving the flush threshold of every
     * {@link BufferedWriter} and the fast-path cutoff of every {@link BufferedReader} with it. A different
     * default buffer size should be chosen and measured on its own merits, not derived from this note.</p>
     */
    static final int BUFFER_SIZE = Math.clamp(IOUtil.RuntimeInfo.MAX_MEMORY_IN_MB, 16 * KB, 128 * KB);

    private static final int POOL_SIZE_FOR_COLLECTION = 256;

    private static final int POOL_SIZE_FOR_BUFFER = 64;

    private static final int POOLABLE_SIZE = 8192;

    // Allow ordinary ArrayList growth past the size limit, but discard disproportionate reservations.
    private static final int MAX_POOLED_LIST_CAPACITY = 2 * POOLABLE_SIZE;

    private static final int POOLABLE_ARRAY_LENGTH = 128;

    private static final int MAX_ARRAY_POOL_SIZE = IOUtil.RuntimeInfo.IS_PLATFORM_ANDROID ? 8 : 64;

    private static final int MAX_ARRAY_LENGTH = IOUtil.RuntimeInfo.IS_PLATFORM_ANDROID ? 128 : 1024;

    @SuppressWarnings("unchecked")
    private static final Queue<Object[]>[] objectArrayPool = new Queue[POOLABLE_ARRAY_LENGTH + 1]; // indexed by array length, capped at POOLABLE_ARRAY_LENGTH

    private static final VarHandle OBJECT_ARRAY_POOL_HANDLE = MethodHandles.arrayElementVarHandle(Queue[].class);

    private static final Queue<List<?>> listPool = new ArrayBlockingQueue<>(POOL_SIZE_FOR_COLLECTION);

    private static final Queue<StringBuilder> stringBuilderPool = new ArrayBlockingQueue<>(POOL_SIZE_FOR_BUFFER);

    private static final Queue<char[]> charArrayBufferPool = new ArrayBlockingQueue<>(POOL_SIZE_FOR_BUFFER);

    private static final Queue<byte[]> byteArrayBufferPool = new ArrayBlockingQueue<>(POOL_SIZE_FOR_BUFFER);

    private static final Queue<ByteArrayOutputStream> byteArrayOutputStreamPool = new ArrayBlockingQueue<>(POOL_SIZE_FOR_BUFFER);

    private static final Queue<BufferedWriter> bufferedWriterPool = new ArrayBlockingQueue<>(POOL_SIZE_FOR_BUFFER);

    private static final Queue<BufferedXmlWriter> bufferedXmlWriterPool = new ArrayBlockingQueue<>(POOL_SIZE_FOR_BUFFER);

    private static final Queue<BufferedJsonWriter> bufferedJsonWriterPool = new ArrayBlockingQueue<>(POOL_SIZE_FOR_BUFFER);

    private static final Queue<BufferedCsvWriter> bufferedCsvWriterPool = new ArrayBlockingQueue<>(POOL_SIZE_FOR_BUFFER);
    private static final Queue<BufferedCsvWriter> backSlashBufferedCsvWriterPool = new ArrayBlockingQueue<>(POOL_SIZE_FOR_BUFFER);

    private static final Queue<BufferedReader> bufferedReaderPool = new ArrayBlockingQueue<>(POOL_SIZE_FOR_BUFFER);

    /**
     * Private constructor to prevent instantiation of this utility class.
     */
    private Objectory() {
        // Utility class - private constructor to prevent instantiation
    }

    /**
     * Creates or retrieves a List from the object pool.
     * The returned list is empty and ready for use.
     *
     * <p>After use, the list should be recycled using {@link #recycle(List)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Objectory.createList();
     * try {
     *     list.add("a");
     * } finally {
     *     Objectory.recycle(list);
     * }
     * }</pre>
     *
     * @param <T> the type of elements in the list
     * @return an empty {@link ArrayList} obtained from the pool, or a new
     *         instance if the pool is empty
     * @deprecated for internal use only
     * @see #recycle(List)
     */
    @Deprecated
    @SuppressWarnings("unchecked")
    public static <T> List<T> createList() {
        final List<T> list = (List<T>) listPool.poll();

        return (list == null) ? new ArrayList<>() : list;
    }

    /**
     * Creates a new Set.
     * The returned set is empty and ready for use.
     *
     * <p>After use, the set should be recycled using {@link #recycle(Set)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<String> set = Objectory.createSet();
     * try {
     *     set.add("a");
     * } finally {
     *     Objectory.recycle(set);
     * }
     * }</pre>
     *
     * @param <T> the type of elements in the set
     * @return a new empty {@link java.util.HashSet}; hash collections are not pooled
     *         because their retained capacity cannot be bounded from their size
     * @deprecated for internal use only
     * @see #recycle(Set)
     */
    @Deprecated
    public static <T> Set<T> createSet() {
        return N.newHashSet();
    }

    /**
     * Creates a new LinkedHashSet.
     * The returned set is empty and ready for use, maintaining insertion order.
     *
     * <p>After use, the set should be recycled using {@link #recycle(Set)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<String> set = Objectory.createLinkedHashSet();
     * try {
     *     set.add("a");
     * } finally {
     *     Objectory.recycle(set);
     * }
     * }</pre>
     *
     * @param <T> the type of elements in the set
     * @return a new empty {@link LinkedHashSet}; hash collections are not pooled
     *         because their retained capacity cannot be bounded from their size
     * @deprecated for internal use only
     * @see #recycle(Set)
     */
    @Deprecated
    public static <T> Set<T> createLinkedHashSet() {
        return N.newLinkedHashSet();
    }

    /**
     * Creates a new Map.
     * The returned map is empty and ready for use.
     *
     * <p>After use, the map should be recycled using {@link #recycle(Map)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> map = Objectory.createMap();
     * try {
     *     map.put("k", "v");
     * } finally {
     *     Objectory.recycle(map);
     * }
     * }</pre>
     *
     * @param <K> the type of keys in the map
     * @param <V> the type of values in the map
     * @return a new empty {@link java.util.HashMap}; hash collections are not pooled
     *         because their retained capacity cannot be bounded from their size
     * @deprecated for internal use only
     * @see #recycle(Map)
     */
    @Deprecated
    public static <K, V> Map<K, V> createMap() {
        return N.newHashMap();
    }

    /**
     * Creates a new LinkedHashMap.
     * The returned map is empty and ready for use, maintaining insertion order.
     *
     * <p>After use, the map should be recycled using {@link #recycle(Map)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> map = Objectory.createLinkedHashMap();
     * try {
     *     map.put("k", "v");
     * } finally {
     *     Objectory.recycle(map);
     * }
     * }</pre>
     *
     * @param <K> the type of keys in the map
     * @param <V> the type of values in the map
     * @return a new empty {@link LinkedHashMap}; hash collections are not pooled
     *         because their retained capacity cannot be bounded from their size
     * @deprecated for internal use only
     * @see #recycle(Map)
     */
    @Deprecated
    public static <K, V> Map<K, V> createLinkedHashMap() {
        return N.newLinkedHashMap();
    }

    /**
     * Creates or retrieves an {@code Object[]} of the default poolable length
     * ({@code 128}).
     *
     * <p>After use, the array should be recycled using {@link #recycle(Object[])}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object[] array = Objectory.createObjectArray();
     * try {
     *     array[0] = "Hello";
     *     array[1] = 42;
     * } finally {
     *     Objectory.recycle(array);
     * }
     * }</pre>
     *
     * @return an {@code Object[]} of length {@code 128} obtained from the pool,
     *         or a new instance if the pool is empty
     * @see #createObjectArray(int)
     */
    public static Object[] createObjectArray() {
        return createObjectArray(POOLABLE_ARRAY_LENGTH);
    }

    /**
     * Creates or retrieves an {@code Object[]} of the specified size.
     * Arrays with size greater than {@code 128} are always newly allocated and
     * are not pooled.
     *
     * <p>After use, the array should be recycled using {@link #recycle(Object[])}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object[] array = Objectory.createObjectArray(10);
     * try {
     *     // Use the array
     *     array[0] = "Hello";
     *     array[1] = 42;
     * } finally {
     *     Objectory.recycle(array);
     * }
     * }</pre>
     *
     * @param size the desired size of the array
     * @return an {@code Object[]} of the specified size
     * @throws IllegalArgumentException if {@code size} is negative.
     */
    public static Object[] createObjectArray(final int size) throws IllegalArgumentException {
        if (size < 0) {
            throw new IllegalArgumentException("The specified array size cannot be negative: " + size);
        }

        if (size == 0 || size > POOLABLE_ARRAY_LENGTH) {
            return new Object[size];
        }

        @SuppressWarnings("unchecked")
        final Queue<Object[]> arrayQueue = (Queue<Object[]>) OBJECT_ARRAY_POOL_HANDLE.getAcquire(objectArrayPool, size);

        if (arrayQueue != null) {
            final Object[] objArray = arrayQueue.poll();

            if (objArray != null) {
                return objArray;
            }
        }

        return new Object[size];
    }

    /**
     * Creates or retrieves a {@code char[]} buffer of the default buffer size.
     * The returned buffer's length is the internal default buffer size.
     *
     * <p>After use, the buffer should be recycled using {@link #recycle(char[])}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] buffer = Objectory.createCharArrayBuffer();
     * try (Reader reader = new FileReader("file.txt")) {
     *     int charsRead = reader.read(buffer);
     * } finally {
     *     Objectory.recycle(buffer);
     * }
     * }</pre>
     *
     * @return a {@code char[]} buffer obtained from the pool, or a new instance
     *         if the pool is empty
     * @see #createCharArrayBuffer(int)
     */
    public static char[] createCharArrayBuffer() {
        final char[] cached = charArrayBufferPool.poll();
        return cached != null ? cached : new char[BUFFER_SIZE];
    }

    /**
     * Creates or retrieves a {@code char[]} buffer of at least the specified
     * capacity. If {@code capacity} exceeds the internal default buffer size, a
     * new array of exactly {@code capacity} is allocated (and is not pooled).
     * Otherwise a pooled buffer is returned whose length is the default buffer
     * size, which may be <i>larger</i> than the requested {@code capacity}.
     *
     * <p>This is useful for character-based I/O operations where a temporary buffer is needed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] buffer = Objectory.createCharArrayBuffer(1024);
     * try (Reader reader = new FileReader("file.txt")) {
     *     int charsRead = reader.read(buffer);
     *     // Process the characters
     * } finally {
     *     Objectory.recycle(buffer);
     * }
     * }</pre>
     *
     * @param capacity the minimum desired capacity of the buffer
     * @return a {@code char[]} buffer at least {@code capacity} long
     * @throws IllegalArgumentException if {@code capacity} is negative.
     */
    public static char[] createCharArrayBuffer(final int capacity) throws IllegalArgumentException {
        N.checkArgNotNegative(capacity, cs.capacity);

        return capacity > BUFFER_SIZE ? new char[capacity] : createCharArrayBuffer();
    }

    /**
     * Creates or retrieves a {@code byte[]} buffer of the default buffer size.
     * The returned buffer's length is the internal default buffer size.
     *
     * <p>After use, the buffer should be recycled using {@link #recycle(byte[])}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] buffer = Objectory.createByteArrayBuffer();
     * try (InputStream input = new FileInputStream("file.bin")) {
     *     int bytesRead = input.read(buffer);
     * } finally {
     *     Objectory.recycle(buffer);
     * }
     * }</pre>
     *
     * @return a {@code byte[]} buffer obtained from the pool, or a new instance
     *         if the pool is empty
     * @see #createByteArrayBuffer(int)
     */
    public static byte[] createByteArrayBuffer() {
        final byte[] cached = byteArrayBufferPool.poll();
        return cached != null ? cached : new byte[BUFFER_SIZE];
    }

    /**
     * Creates or retrieves a {@code byte[]} buffer of at least the specified
     * capacity. If {@code capacity} exceeds the internal default buffer size, a
     * new array of exactly {@code capacity} is allocated (and is not pooled).
     * Otherwise a pooled buffer is returned whose length is the default buffer
     * size, which may be <i>larger</i> than the requested {@code capacity}.
     *
     * <p>This is useful for binary I/O operations where a temporary buffer is needed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] buffer = Objectory.createByteArrayBuffer(4096);
     * try (InputStream input = new FileInputStream("file.bin")) {
     *     int bytesRead = input.read(buffer);
     *     // Process the bytes
     * } finally {
     *     Objectory.recycle(buffer);
     * }
     * }</pre>
     *
     * @param capacity the minimum desired capacity of the buffer
     * @return a {@code byte[]} buffer at least {@code capacity} long
     * @throws IllegalArgumentException if {@code capacity} is negative.
     */
    public static byte[] createByteArrayBuffer(final int capacity) throws IllegalArgumentException {
        N.checkArgNotNegative(capacity, cs.capacity);

        return capacity > BUFFER_SIZE ? new byte[capacity] : createByteArrayBuffer();
    }

    /**
     * Creates or retrieves a {@link StringBuilder} with the default initial
     * capacity (the internal default buffer size).
     *
     * <p>After use, the {@code StringBuilder} should be recycled using
     * {@link #recycle(StringBuilder)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * StringBuilder sb = Objectory.createStringBuilder();
     * try {
     *     sb.append("Hello").append(" ").append("World");
     *     String result = sb.toString();
     * } finally {
     *     Objectory.recycle(sb);
     * }
     * }</pre>
     *
     * @return a {@code StringBuilder} obtained from the pool, or a new instance
     *         if the pool is empty
     * @see #createStringBuilder(int)
     */
    public static StringBuilder createStringBuilder() {
        final StringBuilder cached = stringBuilderPool.poll();
        return cached != null ? cached : new StringBuilder(BUFFER_SIZE);
    }

    /**
     * Creates or retrieves a {@link StringBuilder} suitable for the specified
     * initial capacity. If {@code initialCapacity} exceeds the internal default
     * buffer size, a new {@code StringBuilder} of that capacity is allocated
     * (and is not pooled). Otherwise a pooled {@code StringBuilder} is returned,
     * whose capacity is typically the default buffer size but may be smaller if
     * a smaller builder was recycled into the pool (it grows automatically as
     * needed).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * StringBuilder sb = Objectory.createStringBuilder(100);
     * try {
     *     sb.append("Hello");
     *     sb.append(" ");
     *     sb.append("World");
     *     String result = sb.toString();
     * } finally {
     *     Objectory.recycle(sb);
     * }
     * }</pre>
     *
     * @param initialCapacity the desired initial capacity
     * @return an empty {@code StringBuilder}; freshly allocated with capacity
     *         {@code initialCapacity} when that exceeds the default buffer size,
     *         otherwise obtained from the pool
     * @throws IllegalArgumentException if {@code initialCapacity} is negative.
     */
    public static StringBuilder createStringBuilder(final int initialCapacity) throws IllegalArgumentException {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        return initialCapacity > BUFFER_SIZE ? new StringBuilder(initialCapacity) : createStringBuilder();
    }

    /**
     * Creates or retrieves a {@link ByteArrayOutputStream} with the default
     * initial capacity (the internal default buffer size).
     *
     * <p>After use, the stream should be recycled using {@link #recycle(ByteArrayOutputStream)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * com.landawn.abacus.util.ByteArrayOutputStream baos = Objectory.createByteArrayOutputStream();
     * try {
     *     baos.write("Hello".getBytes());
     *     byte[] result = baos.toByteArray();
     * } finally {
     *     Objectory.recycle(baos);
     * }
     * }</pre>
     *
     * @return a {@code ByteArrayOutputStream} obtained from the pool, or a new
     *         instance if the pool is empty
     * @see #createByteArrayOutputStream(int)
     */
    public static ByteArrayOutputStream createByteArrayOutputStream() {
        final ByteArrayOutputStream cached = byteArrayOutputStreamPool.poll();
        return cached != null ? cached : new ByteArrayOutputStream(BUFFER_SIZE);
    }

    /**
     * Creates or retrieves a {@link ByteArrayOutputStream} suitable for the
     * specified initial capacity. If {@code initialCapacity} exceeds the internal
     * default buffer size, a new stream of that capacity is allocated (and is
     * not pooled). Otherwise a pooled stream is returned, whose capacity is
     * typically the default buffer size (it grows automatically as needed).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * com.landawn.abacus.util.ByteArrayOutputStream baos = Objectory.createByteArrayOutputStream(4096);
     * try {
     *     baos.write("Hello".getBytes());
     *     byte[] result = baos.toByteArray();
     * } finally {
     *     Objectory.recycle(baos);
     * }
     * }</pre>
     *
     * @param initialCapacity the desired initial capacity
     * @return an empty {@code ByteArrayOutputStream}; freshly allocated with capacity
     *         {@code initialCapacity} when that exceeds the default buffer size,
     *         otherwise obtained from the pool
     * @throws IllegalArgumentException if {@code initialCapacity} is negative.
     */
    public static ByteArrayOutputStream createByteArrayOutputStream(final int initialCapacity) throws IllegalArgumentException {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        return initialCapacity > BUFFER_SIZE ? new ByteArrayOutputStream(initialCapacity) : createByteArrayOutputStream();
    }

    /**
     * Creates or retrieves a {@link java.io.BufferedWriter} in internal buffer mode
     * (no underlying target writer). Written content is accumulated in memory
     * and can be retrieved via {@code toString()}.
     *
     * <p>After use, the writer should be recycled using {@link #recycle(java.io.BufferedWriter)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.io.BufferedWriter bw = Objectory.createBufferedWriter();
     * try {
     *     bw.write("Hello World");
     *     String result = bw.toString();
     * } finally {
     *     Objectory.recycle(bw);
     * }
     * }</pre>
     *
     * @return a {@code BufferedWriter} obtained from the pool, or a new instance
     *         if the pool is empty
     */
    public static java.io.BufferedWriter createBufferedWriter() {
        final BufferedWriter cached = bufferedWriterPool.poll();
        if (cached == null) {
            return new BufferedWriter();
        }

        cached.reinit();
        return cached;
    }

    /**
     * Creates or retrieves a {@link java.io.BufferedWriter} that writes to the specified
     * {@link OutputStream}.
     *
     * <p>After use, the writer should be recycled using {@link #recycle(java.io.BufferedWriter)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (OutputStream os = new FileOutputStream("output.txt")) {
     *     java.io.BufferedWriter bw = Objectory.createBufferedWriter(os);
     *     try {
     *         bw.write("Hello World");
     *         bw.newLine();
     *     } finally {
     *         Objectory.recycle(bw);
     *     }
     * }
     * }</pre>
     *
     * @param os the {@code OutputStream} to write to
     * @return a {@code BufferedWriter} writing to the specified stream
     * @throws IllegalArgumentException if {@code os} is {@code null}
     */
    public static java.io.BufferedWriter createBufferedWriter(final OutputStream os) throws IllegalArgumentException {
        N.checkArgNotNull(os, cs.os);

        final BufferedWriter cached = bufferedWriterPool.poll();
        if (cached == null) {
            return new BufferedWriter(os);
        }

        cached.reinit(os);
        return cached;
    }

    /**
     * Creates or retrieves a {@link java.io.BufferedWriter} that writes to the specified
     * {@link Writer}. If {@code writer} is already a
     * {@link java.io.BufferedWriter}, it is returned as-is, including when it is one of this class's own
     * pooled writers (anything obtained from {@link #createBufferedWriter()},
     * {@link #createBufferedJsonWriter()}, {@link #createBufferedXmlWriter()},
     * {@link #createBufferedCsvWriter()} or any of their {@code OutputStream}/{@code Writer} overloads,
     * including this method).
     *
     * <p><b>Ownership.</b> If the returned writer is the argument itself, the original owner
     * remains responsible for it. Recycle only a newly created wrapper. Returning a borrowed
     * writer detaches it from the original destination and allows another caller to reuse it
     * immediately. A stale reference cannot distinguish the next caller's use from its own.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Writer fileWriter = new FileWriter("output.txt")) {
     *     java.io.BufferedWriter bw = Objectory.createBufferedWriter(fileWriter);
     *     try {
     *         bw.write("Hello World");
     *         bw.newLine();
     *     } finally {
     *         Objectory.recycle(bw);
     *     }
     * }
     * }</pre>
     *
     * @param writer the {@code Writer} to write to
     * @return a {@code BufferedWriter} writing to the specified writer
     * @throws IllegalArgumentException if {@code writer} is {@code null}
     */
    public static java.io.BufferedWriter createBufferedWriter(final Writer writer) throws IllegalArgumentException {
        N.checkArgNotNull(writer, cs.writer);

        if (writer instanceof java.io.BufferedWriter) {
            return (java.io.BufferedWriter) writer;
        }

        final BufferedWriter cached = bufferedWriterPool.poll();
        if (cached == null) {
            return new BufferedWriter(writer);
        }

        cached.reinit(writer);
        return cached;
    }

    /**
     * Creates or retrieves a {@link BufferedXmlWriter} in internal buffer mode
     * (no underlying target writer). Written content is accumulated in memory
     * and can be retrieved via {@code toString()}.
     *
     * <p>After use, the writer should be recycled using {@link #recycle(BufferedXmlWriter)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedXmlWriter writer = Objectory.createBufferedXmlWriter();
     * try {
     *     writer.write("<root>");
     *     writer.writeCharacter("Hello");
     *     writer.write("</root>");
     *     String xml = writer.toString();
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @return a {@code BufferedXmlWriter} obtained from the pool, or a new
     *         instance if the pool is empty
     */
    public static BufferedXmlWriter createBufferedXmlWriter() {
        final BufferedXmlWriter cached = bufferedXmlWriterPool.poll();
        if (cached == null) {
            return new BufferedXmlWriter();
        }

        cached.reinit();
        return cached;
    }

    /**
     * Creates or retrieves a {@link BufferedXmlWriter} that writes to the
     * specified {@link OutputStream}.
     *
     * <p>After use, the writer should be recycled using {@link #recycle(BufferedXmlWriter)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.io.ByteArrayOutputStream outputStream = new java.io.ByteArrayOutputStream();
     * BufferedXmlWriter writer = Objectory.createBufferedXmlWriter(outputStream);
     * try {
     *     writer.write("Hello");
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @param os the {@code OutputStream} to write to
     * @return a {@code BufferedXmlWriter} writing to the specified stream
     * @throws IllegalArgumentException if {@code os} is {@code null}
     */
    public static BufferedXmlWriter createBufferedXmlWriter(final OutputStream os) throws IllegalArgumentException {
        N.checkArgNotNull(os, cs.os);

        final BufferedXmlWriter cached = bufferedXmlWriterPool.poll();
        if (cached == null) {
            return new BufferedXmlWriter(os);
        }

        cached.reinit(os);
        return cached;
    }

    /**
     * Creates or retrieves a {@link BufferedXmlWriter} that writes to the
     * specified {@link Writer}.
     *
     * <p>After use, the writer should be recycled using {@link #recycle(BufferedXmlWriter)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Writer fileWriter = new FileWriter("output.xml")) {
     *     BufferedXmlWriter writer = Objectory.createBufferedXmlWriter(fileWriter);
     *     try {
     *         writer.write("Hello");
     *     } finally {
     *         Objectory.recycle(writer);
     *     }
     * }
     * }</pre>
     *
     * @param writer the {@code Writer} to write to
     * @return a {@code BufferedXmlWriter} writing to the specified writer
     * @throws IllegalArgumentException if {@code writer} is {@code null}
     */
    public static BufferedXmlWriter createBufferedXmlWriter(final Writer writer) throws IllegalArgumentException {
        N.checkArgNotNull(writer, cs.writer);

        final BufferedXmlWriter cached = bufferedXmlWriterPool.poll();
        if (cached == null) {
            return new BufferedXmlWriter(writer);
        }

        cached.reinit(writer);
        return cached;
    }

    /**
     * Creates or retrieves a {@link BufferedJsonWriter} in internal buffer mode
     * (no underlying target writer). Written content is accumulated in memory
     * and can be retrieved via {@code toString()}.
     *
     * <p>After use, the writer should be recycled using {@link #recycle(BufferedJsonWriter)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
     * try {
     *     writer.write("{\"name\": \"Hello\"}");
     *     String json = writer.toString();
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @return a {@code BufferedJsonWriter} obtained from the pool, or a new
     *         instance if the pool is empty
     */
    public static BufferedJsonWriter createBufferedJsonWriter() {
        final BufferedJsonWriter cached = bufferedJsonWriterPool.poll();
        if (cached == null) {
            return new BufferedJsonWriter();
        }

        cached.reinit();
        return cached;
    }

    /**
     * Creates or retrieves a {@link BufferedJsonWriter} that writes to the
     * specified {@link OutputStream}.
     *
     * <p>After use, the writer should be recycled using {@link #recycle(BufferedJsonWriter)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.io.ByteArrayOutputStream outputStream = new java.io.ByteArrayOutputStream();
     * BufferedJsonWriter writer = Objectory.createBufferedJsonWriter(outputStream);
     * try {
     *     writer.write("Hello");
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @param os the {@code OutputStream} to write to
     * @return a {@code BufferedJsonWriter} writing to the specified stream
     * @throws IllegalArgumentException if {@code os} is {@code null}
     */
    public static BufferedJsonWriter createBufferedJsonWriter(final OutputStream os) throws IllegalArgumentException {
        N.checkArgNotNull(os, cs.os);

        final BufferedJsonWriter cached = bufferedJsonWriterPool.poll();
        if (cached == null) {
            return new BufferedJsonWriter(os);
        }

        cached.reinit(os);
        return cached;
    }

    /**
     * Creates or retrieves a {@link BufferedJsonWriter} that writes to the
     * specified {@link Writer}.
     *
     * <p>After use, the writer should be recycled using {@link #recycle(BufferedJsonWriter)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Writer fileWriter = new FileWriter("output.json")) {
     *     BufferedJsonWriter writer = Objectory.createBufferedJsonWriter(fileWriter);
     *     try {
     *         writer.write("Hello");
     *     } finally {
     *         Objectory.recycle(writer);
     *     }
     * }
     * }</pre>
     *
     * @param writer the {@code Writer} to write to
     * @return a {@code BufferedJsonWriter} writing to the specified writer
     * @throws IllegalArgumentException if {@code writer} is {@code null}
     */
    public static BufferedJsonWriter createBufferedJsonWriter(final Writer writer) throws IllegalArgumentException {
        N.checkArgNotNull(writer, cs.writer);

        final BufferedJsonWriter cached = bufferedJsonWriterPool.poll();
        if (cached == null) {
            return new BufferedJsonWriter(writer);
        }

        cached.reinit(writer);
        return cached;
    }

    /**
     * Creates or retrieves a {@link BufferedCsvWriter} in internal buffer mode
     * (no underlying target writer). Written content is accumulated in memory
     * and can be retrieved via {@code toString()}. The pooled instance is drawn
     * from either the backslash-escape pool or the default pool depending on
     * the current {@code CsvUtil} backslash-escape setting.
     *
     * <p>After use, the writer should be recycled using {@link #recycle(BufferedCsvWriter)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedCsvWriter writer = Objectory.createBufferedCsvWriter();
     * try {
     *     writer.write("Hello");
     *     String csv = writer.toString();
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @return a {@code BufferedCsvWriter} obtained from the pool, or a new
     *         instance if the pool is empty
     */
    public static BufferedCsvWriter createBufferedCsvWriter() {
        final BufferedCsvWriter cached = pollCsvWriter();
        if (cached == null) {
            return new BufferedCsvWriter();
        }

        cached.reinit();
        return cached;
    }

    /**
     * Creates or retrieves a {@link BufferedCsvWriter} that writes to the
     * specified {@link OutputStream}.
     *
     * <p>After use, the writer should be recycled using {@link #recycle(BufferedCsvWriter)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.io.ByteArrayOutputStream outputStream = new java.io.ByteArrayOutputStream();
     * BufferedCsvWriter writer = Objectory.createBufferedCsvWriter(outputStream);
     * try {
     *     writer.write("Hello");
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @param os the {@code OutputStream} to write to
     * @return a {@code BufferedCsvWriter} writing to the specified stream
     * @throws IllegalArgumentException if {@code os} is {@code null}
     */
    public static BufferedCsvWriter createBufferedCsvWriter(final OutputStream os) throws IllegalArgumentException {
        N.checkArgNotNull(os, cs.os);

        final BufferedCsvWriter cached = pollCsvWriter();
        if (cached == null) {
            return new BufferedCsvWriter(os);
        }

        cached.reinit(os);
        return cached;
    }

    /**
     * Creates or retrieves a {@link BufferedCsvWriter} that writes to the
     * specified {@link Writer}.
     *
     * <p>After use, the writer should be recycled using {@link #recycle(BufferedCsvWriter)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Writer fileWriter = new FileWriter("output.csv")) {
     *     BufferedCsvWriter writer = Objectory.createBufferedCsvWriter(fileWriter);
     *     try {
     *         writer.write("Hello");
     *     } finally {
     *         Objectory.recycle(writer);
     *     }
     * }
     * }</pre>
     *
     * @param writer the {@code Writer} to write to
     * @return a {@code BufferedCsvWriter} writing to the specified writer
     * @throws IllegalArgumentException if {@code writer} is {@code null}
     */
    public static BufferedCsvWriter createBufferedCsvWriter(final Writer writer) throws IllegalArgumentException {
        N.checkArgNotNull(writer, cs.writer);

        final BufferedCsvWriter cached = pollCsvWriter();
        if (cached == null) {
            return new BufferedCsvWriter(writer);
        }

        cached.reinit(writer);
        return cached;
    }

    private static BufferedCsvWriter pollCsvWriter() {
        return (CsvUtil.isBackSlashEscapeCharForWrite() ? backSlashBufferedCsvWriterPool : bufferedCsvWriterPool).poll();
    }

    /**
     * Creates or retrieves a {@link java.io.BufferedReader} that reads directly from the
     * specified {@code String}.
     *
     * <p>After use, the reader should be recycled using {@link #recycle(java.io.BufferedReader)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String text = "Line 1\nLine 2\nLine 3";
     * java.io.BufferedReader reader = Objectory.createBufferedReader(text);
     * try {
     *     String line;
     *     while ((line = reader.readLine()) != null) {
     *         System.out.println(line);
     *     }
     * } finally {
     *     Objectory.recycle(reader);
     * }
     * }</pre>
     *
     * @param str the {@code String} to read from
     * @return a {@code BufferedReader} reading from the specified string
     * @throws IllegalArgumentException if {@code str} is {@code null}
     */
    public static java.io.BufferedReader createBufferedReader(final String str) throws IllegalArgumentException {
        N.checkArgNotNull(str, cs.str);

        final BufferedReader cached = bufferedReaderPool.poll();
        if (cached == null) {
            return new BufferedReader(str);
        }

        cached.reinit(str);
        return cached;
    }

    /**
     * Creates or retrieves a {@link java.io.BufferedReader} that reads from the
     * specified {@link InputStream}.
     *
     * <p>After use, the reader should be recycled using {@link #recycle(java.io.BufferedReader)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("input.txt")) {
     *     java.io.BufferedReader reader = Objectory.createBufferedReader(is);
     *     try {
     *         String line;
     *         while ((line = reader.readLine()) != null) {
     *             System.out.println(line);
     *         }
     *     } finally {
     *         Objectory.recycle(reader);
     *     }
     * }
     * }</pre>
     *
     * @param is the {@code InputStream} to read from
     * @return a {@code BufferedReader} reading from the specified stream
     * @throws IllegalArgumentException if {@code is} is {@code null}
     */
    public static java.io.BufferedReader createBufferedReader(final InputStream is) throws IllegalArgumentException {
        N.checkArgNotNull(is, cs.is);

        final BufferedReader cached = bufferedReaderPool.poll();
        if (cached == null) {
            return new BufferedReader(is);
        }

        cached.reinit(is);
        return cached;
    }

    /**
     * Creates or retrieves a {@link java.io.BufferedReader} that reads from the
     * specified {@link Reader}. If {@code reader} is already a
     * {@link java.io.BufferedReader}, it is returned as-is, including when it is one of this class's own
     * pooled readers (anything obtained from {@link #createBufferedReader(String)},
     * {@link #createBufferedReader(InputStream)} or this method).
     *
     * <p><b>Ownership.</b> If the returned reader is the argument itself, the original owner
     * remains responsible for it. Recycle only a newly created wrapper. Returning a borrowed
     * reader detaches it from the original source and allows another caller to reuse it
     * immediately. A stale reference cannot distinguish the next caller's use from its own.</p>
     *
     * <p>If the source closes a newly created wrapper while supplying input, its internal
     * buffer stays reserved until the source returns. Recursive reads, skips or readiness
     * checks on that wrapper from a source callback throw {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader fileReader = new FileReader("input.txt")) {
     *     java.io.BufferedReader br = Objectory.createBufferedReader(fileReader);
     *     try {
     *         String line = br.readLine();
     *         // Process line
     *     } finally {
     *         Objectory.recycle(br);
     *     }
     * }
     * }</pre>
     *
     * @param reader the {@code Reader} to read from
     * @return a {@code BufferedReader} reading from the specified reader
     * @throws IllegalArgumentException if {@code reader} is {@code null}
     */
    public static java.io.BufferedReader createBufferedReader(final Reader reader) throws IllegalArgumentException {
        N.checkArgNotNull(reader, cs.reader);

        if (reader instanceof java.io.BufferedReader) {
            return (java.io.BufferedReader) reader;
        }

        final BufferedReader cached = bufferedReaderPool.poll();
        if (cached == null) {
            return new BufferedReader(reader);
        }

        cached.reinit(reader);
        return cached;
    }

    /**
     * Returns a {@code List} to the object pool for reuse.
     * The list is cleared before reuse. An already empty list releases its backing array.
     * Nonempty lists normally keep their capacity. When the runtime permits the library to
     * inspect the backing array, the pool also releases unusually large reservations left
     * by a previous growth or a call to {@link ArrayList#ensureCapacity(int)}.
     *
     * <p>A null list, one above the poolable size limit or one offered to a full pool is ignored.
     * Only an exact {@link ArrayList} instance, as produced by {@link #createList()},
     * is eligible. Other {@code List} implementations are left unchanged.</p>
     *
     * <p>This method should be called in a {@code finally} block to ensure
     * proper recycling:</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Objectory.createList();
     * try {
     *     // Use the list
     * } finally {
     *     Objectory.recycle(list);
     * }
     * }</pre>
     *
     * @param list the list to recycle; may be {@code null}
     * @deprecated for internal use only
     * @see #createList()
     */
    @Deprecated
    public static void recycle(final List<?> list) {
        if ((list == null) || (list.getClass() != ArrayList.class) || (list.size() > POOLABLE_SIZE)) {
            return;
        }

        if (listPool.size() < POOL_SIZE_FOR_COLLECTION) {
            boolean trim = list.isEmpty();
            if (!trim) {
                final Object[] storage = InternalUtil.getInternalArray(list);
                trim = storage != null && storage.length > MAX_POOLED_LIST_CAPACITY;
                list.clear();
            }

            // Trimming after clear only drops the old array. Trimming a populated list
            // would first copy every element, even though we are discarding them all.
            if (trim) {
                ((ArrayList<?>) list).trimToSize();
            }

            listPool.offer(list);
        }
    }

    /**
     * Clears an eligible {@code Set} without retaining it in a pool.
     * A {@code null} set or a set whose size exceeds the internal poolable-size limit is ignored.
     * Only exact {@link HashSet} and {@link LinkedHashSet} instances are cleared;
     * other implementations are left unchanged. Hash collections are no longer pooled because
     * clearing them does not release their backing tables and their capacity is not exposed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<String> set = Objectory.createSet();
     * try {
     *     set.add("hello");
     * } finally {
     *     Objectory.recycle(set);
     * }
     * }</pre>
     *
     * @param set the set to recycle; may be {@code null}
     * @deprecated for internal use only
     * @see #createSet()
     * @see #createLinkedHashSet()
     */
    @Deprecated
    public static void recycle(final Set<?> set) {
        if ((set == null) || (set.getClass() != HashSet.class && set.getClass() != LinkedHashSet.class) || (set.size() > POOLABLE_SIZE)) {
            return;
        }

        set.clear();
    }

    /**
     * Clears an eligible {@code Map} without retaining it in a pool.
     * A {@code null} map or a map whose size exceeds the internal poolable-size limit is ignored.
     * Only exact {@link HashMap} and {@link LinkedHashMap} instances are cleared;
     * other implementations are left unchanged. Hash collections are no longer pooled because
     * clearing them does not release their backing tables and their capacity is not exposed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> map = Objectory.createMap();
     * try {
     *     map.put("k1", "v1");
     *     map.put("k2", "v2");
     * } finally {
     *     Objectory.recycle(map);
     * }
     * }</pre>
     *
     * @param map the map to recycle; may be {@code null}
     * @deprecated for internal use only
     * @see #createMap()
     * @see #createLinkedHashMap()
     */
    @Deprecated
    public static void recycle(final Map<?, ?> map) {
        if ((map == null) || (map.getClass() != HashMap.class && map.getClass() != LinkedHashMap.class) || (map.size() > POOLABLE_SIZE)) {
            return;
        }

        map.clear();
    }

    /**
     * Returns an {@code Object[]} to the object pool for reuse.
     * The array is cleared (all elements set to {@code null}) before being
     * added to the pool. A {@code null} array, an empty array, an array longer
     * than the maximum poolable length ({@code 128}), or a covariant array such as
     * {@code String[]} is ignored. An eligible array is cleared even if its queue is full.
     * Arrays are pooled in separate queues keyed by their exact length.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object[] array = Objectory.createObjectArray(10);
     * try {
     *     // Use the array
     * } finally {
     *     Objectory.recycle(array);
     * }
     * }</pre>
     *
     * @param objArray the array to recycle; may be {@code null}
     * @see #createObjectArray(int)
     */
    public static void recycle(final Object[] objArray) {
        if ((objArray == null) || (objArray.getClass() != Object[].class) || (objArray.length == 0) || (objArray.length > POOLABLE_ARRAY_LENGTH)) {
            return;
        }

        final int length = objArray.length;
        @SuppressWarnings("unchecked")
        Queue<Object[]> arrayQueue = (Queue<Object[]>) OBJECT_ARRAY_POOL_HANDLE.getAcquire(objectArrayPool, length);

        if (arrayQueue == null) {
            synchronized (objectArrayPool) {
                arrayQueue = objectArrayPool[length];

                if (arrayQueue == null) {
                    final int poolSize = Math.min(MAX_ARRAY_POOL_SIZE, MAX_ARRAY_LENGTH / length);
                    arrayQueue = new ArrayBlockingQueue<>(poolSize);
                    OBJECT_ARRAY_POOL_HANDLE.setRelease(objectArrayPool, length, arrayQueue);
                }
            }
        }

        Arrays.fill(objArray, null);
        arrayQueue.offer(objArray);
    }

    /**
     * Returns a {@code char[]} buffer to the object pool for reuse.
     * Only arrays whose length is exactly the internal default buffer size are
     * pooled; a {@code null} array or any other length is silently ignored. An
     * eligible buffer is filled with {@code '\0'} before it is offered to the pool,
     * whether or not the pool has room to accept it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] buffer = Objectory.createCharArrayBuffer();
     * try {
     *     // Use the buffer
     * } finally {
     *     Objectory.recycle(buffer);
     * }
     * }</pre>
     *
     * @param cbuf the char array to recycle; may be {@code null}
     * @see #createCharArrayBuffer(int)
     */
    public static void recycle(final char[] cbuf) {
        // Only pool arrays of exactly BUFFER_SIZE — createCharArrayBuffer(int) promises a buffer
        // at least as large as the requested capacity, so a smaller pooled array would silently
        // violate that contract on a subsequent allocation. Larger-than-BUFFER_SIZE arrays from
        // createCharArrayBuffer(capacity>BUFFER_SIZE) are always freshly allocated and were never
        // pooled to begin with.
        if (cbuf == null || cbuf.length != BUFFER_SIZE) {
            return;
        }

        Arrays.fill(cbuf, (char) 0);
        charArrayBufferPool.offer(cbuf);
    }

    /**
     * Returns a {@code byte[]} buffer to the object pool for reuse.
     * Only arrays whose length is exactly the internal default buffer size are
     * pooled; a {@code null} array or any other length is silently ignored. An
     * eligible buffer is zero-filled before it is offered to the pool, whether or
     * not the pool has room to accept it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] buffer = Objectory.createByteArrayBuffer();
     * try {
     *     // Use the buffer
     * } finally {
     *     Objectory.recycle(buffer);
     * }
     * }</pre>
     *
     * @param bbuf the byte array to recycle; may be {@code null}
     * @see #createByteArrayBuffer(int)
     */
    public static void recycle(final byte[] bbuf) {
        // See recycle(char[]) for the rationale on the exact-length check.
        if (bbuf == null || bbuf.length != BUFFER_SIZE) {
            return;
        }

        Arrays.fill(bbuf, (byte) 0);
        byteArrayBufferPool.offer(bbuf);
    }

    /**
     * Returns a {@link StringBuilder} to the object pool for reuse.
     * An eligible {@code StringBuilder} is reset to zero length before being offered to
     * the pool, whether or not the pool has room to accept it. A {@code null} builder,
     * a builder whose capacity exceeds the internal default buffer size, or a builder
     * offered when the pool is already full is not pooled.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * StringBuilder sb = Objectory.createStringBuilder();
     * try {
     *     sb.append("Hello World");
     *     String result = sb.toString();
     * } finally {
     *     Objectory.recycle(sb);
     * }
     * }</pre>
     *
     * @param sb the StringBuilder to recycle; may be {@code null}
     * @see #createStringBuilder(int)
     */
    public static void recycle(final StringBuilder sb) {
        if ((sb == null) || (sb.capacity() > BUFFER_SIZE)) {
            return;
        }

        sb.setLength(0);
        stringBuilderPool.offer(sb);
    }

    /**
     * Returns a {@link ByteArrayOutputStream} to the object pool for reuse.
     * The stream's whole backing array is zeroed and the stream is reset before it is added to the pool. A {@code null}
     * stream, a stream whose capacity exceeds the internal default buffer size,
     * or a stream offered when the pool is already full is silently ignored
     * (not pooled).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * com.landawn.abacus.util.ByteArrayOutputStream baos = Objectory.createByteArrayOutputStream();
     * try {
     *     baos.write("data".getBytes());
     *     byte[] result = baos.toByteArray();
     * } finally {
     *     Objectory.recycle(baos);
     * }
     * }</pre>
     *
     * @param os the ByteArrayOutputStream to recycle; may be {@code null}
     * @see #createByteArrayOutputStream(int)
     */
    public static void recycle(final ByteArrayOutputStream os) {
        if ((os == null) || (os.capacity() > BUFFER_SIZE)) {
            return;
        }

        if (byteArrayOutputStreamPool.size() < POOL_SIZE_FOR_BUFFER) {
            // ByteArrayOutputStream.array() exposes the whole backing storage, so the next borrower can read
            // past size(). size() is not an upper bound on what this borrower wrote: reset() zeroes only the
            // count, and array() hands out the buffer for direct writes. Clearing just [0, size()) therefore
            // leaves a payload behind whenever either happened (write 1 KB, reset(), write 10, recycle ->
            // 990 bytes survive). Wipe the whole array (capacity() <= BUFFER_SIZE on this path) before pooling.
            Arrays.fill(os.array(), (byte) 0);
            os.reset();
            byteArrayOutputStreamPool.offer(os);
        }
    }

    /**
     * Flushes an open {@link BufferedXmlWriter} to its destination and returns it to the pool.
     * The writer is reset even if flushing fails. Closed writers and {@code null} are ignored.
     * A recursive recycle from the destination's write, flush or close method is ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.io.ByteArrayOutputStream outputStream = new java.io.ByteArrayOutputStream();
     * BufferedXmlWriter writer = Objectory.createBufferedXmlWriter(outputStream);
     * try {
     *     writer.write("<root>Hello</root>");
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @param bw the BufferedXmlWriter to recycle; may be {@code null}
     * @throws UncheckedIOException if flushing buffered characters to the underlying writer before recycling fails
     * @see #createBufferedXmlWriter()
     */
    public static void recycle(final BufferedXmlWriter bw) throws UncheckedIOException {
        recycleWriter(bw, true);
    }

    /**
     * Flushes an open {@link BufferedJsonWriter} to its destination and returns it to the pool.
     * The writer is reset even if flushing fails. Closed writers and {@code null} are ignored.
     * A recursive recycle from the destination's write, flush or close method is ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.io.ByteArrayOutputStream outputStream = new java.io.ByteArrayOutputStream();
     * BufferedJsonWriter writer = Objectory.createBufferedJsonWriter(outputStream);
     * try {
     *     writer.write("{\"name\": \"value\"}");
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @param bw the BufferedJsonWriter to recycle; may be {@code null}
     * @throws UncheckedIOException if flushing buffered characters to the underlying writer before recycling fails
     * @see #createBufferedJsonWriter()
     */
    public static void recycle(final BufferedJsonWriter bw) throws UncheckedIOException {
        recycleWriter(bw, true);
    }

    /**
     * Returns a {@link BufferedCsvWriter} to the object pool for reuse.
     * The writer's buffer is flushed to its underlying target and the writer is
     * reset and returned to the pool (even if flushing fails). Writers using a backslash escape
     * character are pooled separately. Closed writers and {@code null} are ignored.
     * A recursive recycle from the destination's write, flush or close method is ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.io.ByteArrayOutputStream outputStream = new java.io.ByteArrayOutputStream();
     * BufferedCsvWriter writer = Objectory.createBufferedCsvWriter(outputStream);
     * try {
     *     writer.write("Hello");
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @param bw the BufferedCsvWriter to recycle; may be {@code null}
     * @throws UncheckedIOException if flushing buffered characters to the underlying writer before recycling fails
     * @see #createBufferedCsvWriter()
     */
    public static void recycle(final BufferedCsvWriter bw) throws UncheckedIOException {
        recycleWriter(bw, true);
    }

    /**
     * Returns a {@link java.io.BufferedWriter} to the object pool for reuse.
     * The writer's buffer is flushed to its underlying target and the writer is
     * reset and returned to the pool (even if flushing fails). This method dispatches to the
     * appropriate pool based on the concrete writer type (the library's JSON,
     * XML, CSV, or plain buffered writer). A {@code null} or closed writer, or any writer
     * that is not one of these library types (for example a plain
     * {@link java.io.BufferedWriter} instance not created by this class), is
     * silently ignored.
     * A recursive recycle from the destination's write, flush or close method is ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.io.ByteArrayOutputStream outputStream = new java.io.ByteArrayOutputStream();
     * java.io.BufferedWriter writer = Objectory.createBufferedWriter(outputStream);
     * try {
     *     writer.write("Some text");
     *     writer.flush();
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @param writer the {@code BufferedWriter} to recycle; may be {@code null}
     * @throws UncheckedIOException if flushing buffered characters to the underlying writer before recycling fails
     * @see #createBufferedWriter()
     */
    public static void recycle(final java.io.BufferedWriter writer) throws UncheckedIOException {
        recycleWriter(writer, true);
    }

    /**
     * Releases a borrowed writer after its caller has already handled output. A successful
     * export has flushed or drained the buffer. After a failure, retrying could duplicate
     * partially written output or hide the original exception.
     */
    static void recycleWithoutFlush(final Writer writer) {
        recycleWriter(writer, false);
    }

    private static void recycleWriter(final Writer writer, final boolean flush) {
        // Reserve the writer before flushing. A callback must not be able to pool it twice.
        if (!(writer instanceof BufferedWriter bw) || !bw.beginRecycle()) {
            return;
        }

        try {
            if (flush) {
                bw.flushBufferToDestination();
            }
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            bw._reset();

            if (bw instanceof BufferedJsonWriter json) {
                bufferedJsonWriterPool.offer(json);
            } else if (bw instanceof BufferedXmlWriter xml) {
                bufferedXmlWriterPool.offer(xml);
            } else if (bw instanceof BufferedCsvWriter csv) {
                (csv.isBackSlash() ? backSlashBufferedCsvWriterPool : bufferedCsvWriterPool).offer(csv);
            } else {
                bufferedWriterPool.offer(bw);
            }
        }
    }

    /**
     * Returns a {@link java.io.BufferedReader} to the object pool for reuse.
     * The reader is reset before being added to the pool. Only instances of the
     * library's internal {@code BufferedReader} are pooled. Closed readers, {@code null},
     * readers still inside a source callback and other {@link java.io.BufferedReader}
     * implementations are ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.io.ByteArrayInputStream inputStream = new java.io.ByteArrayInputStream("Some text".getBytes(java.nio.charset.StandardCharsets.UTF_8));
     * java.io.BufferedReader reader = Objectory.createBufferedReader(inputStream);
     * try {
     *     String line = reader.readLine();
     *     // Process line
     * } finally {
     *     Objectory.recycle(reader);
     * }
     * }</pre>
     *
     * @param reader the {@code BufferedReader} to recycle; may be {@code null}
     * @see #createBufferedReader(InputStream)
     * @see #createBufferedReader(Reader)
     */
    public static void recycle(final java.io.BufferedReader reader) {
        if (reader instanceof BufferedReader br && br.canRecycle()) {
            br._reset();
            bufferedReaderPool.offer(br);
        }
    }
}
