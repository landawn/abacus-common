/*
 * Copyright (C) 2021 HaiYang Li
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
package com.landawn.abacus.util.stream;

import static com.landawn.abacus.util.stream.StreamBase.ERROR_MSG_FOR_NO_SUCH_EX;

import java.lang.reflect.Array;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.function.Predicate;

import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.cs;

/**
 * A dynamically growing append-only buffer that uses a spine-and-chunk layout instead of a single
 * resizable backing array. A positive initial capacity allocates the first chunk immediately. Otherwise the
 * first append allocates the default chunk. Each subsequent chunk is twice the size of the previous one,
 * capped at 65,536 elements. The spine (an array of chunk arrays) doubles its number of slots when full.
 * Growth copies only chunk references. There is no random access by index. Elements are read through
 * {@link #iterator()} or {@link #toArray()}.
 *
 * <p>It implements {@link Consumer} so it can be passed directly as the accumulator for stream
 * collection operations.
 *
 * <p><b>Note:</b> This buffer is append-only — removal operations ({@link #remove(Object)},
 * {@link #removeAll(Collection)}, {@link #retainAll(Collection)}, {@link #removeIf(Predicate)}, and
 * {@link #clear()}) all throw {@link UnsupportedOperationException}.
 *
 * @param <E> the type of elements in this buffer
 */
final class SpinedBuffer<E> extends AbstractCollection<E> implements Consumer<E> {
    private static final int CHUNK_SIZE = 9;
    private static final int MAX_CHUNK_SIZE = 1 << 16;

    /** Initial spine size; the spine doubles when all chunk slots are occupied. */
    private static final int SPINE_SIZE_TO_INCREASE = 8;

    private final int initialCapacity;
    private E[][] spine = null; //NOSONAR
    private E[] curChunk = (E[]) N.EMPTY_OBJECT_ARRAY; //NOSONAR
    private int size = 0; //NOSONAR
    private int chunkIndex;
    private int elementIndex;

    /**
     * Constructs a SpinedBuffer with the default initial capacity.
     * The buffer grows automatically as elements are appended, so no capacity has to be
     * estimated up front.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a buffer with default capacity
     * SpinedBuffer<String> buffer = new SpinedBuffer<>();
     * buffer.add("element1");
     * buffer.add("element2");
     * System.out.println(buffer.size());   // prints 2
     * }</pre>
     *
     */
    public SpinedBuffer() {
        // 0 selects the same default capacity, but defers allocating the first chunk until the first add
        this(0);
    }

    /**
     * Constructs a SpinedBuffer with the specified initial capacity.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a buffer with specific initial capacity
     * SpinedBuffer<Integer> buffer = new SpinedBuffer<>(100);
     * for (int i = 0; i < 150; i++) {
     *     buffer.add(i);   // adds an element, growing beyond initial capacity
     * }
     * System.out.println(buffer.size());   // prints 150
     * }</pre>
     *
     * @param initialCapacity the size of the first chunk; {@code 0} selects the default capacity
     * @throws IllegalArgumentException if the initial capacity is negative.
     */
    public SpinedBuffer(final int initialCapacity) throws IllegalArgumentException {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity); //NOSONAR

        this.initialCapacity = initialCapacity == 0 ? CHUNK_SIZE : initialCapacity;

        if (initialCapacity > 0) {
            curChunk = (E[]) new Object[initialCapacity];
        }
    }

    /**
     * Appends the specified element to this buffer.
     * This method delegates to {@link #add(Object)}.
     *
     * @param t the element to append
     */
    @Override
    public void accept(final E t) {
        this.add(t);
    }

    /**
     * Appends the specified element to this buffer.
     * The buffer grows automatically using the spine-and-chunk structure as needed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SpinedBuffer<String> buffer = new SpinedBuffer<>();
     * buffer.add("hello");
     * buffer.add("world");
     * System.out.println(buffer.size());   // prints 2
     * }</pre>
     *
     * @param e the element to be appended
     * @return {@code true} always
     * @throws OutOfMemoryError if the buffer already contains {@link Integer#MAX_VALUE} elements
     */
    @Override
    public boolean add(final E e) {
        if (size == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Required buffer size too large");
        }

        if (curChunk.length == 0) {
            curChunk = (E[]) new Object[initialCapacity];
        } else if (elementIndex == curChunk.length) {
            if (spine == null) {
                spine = (E[][]) new Object[SPINE_SIZE_TO_INCREASE][];
                spine[0] = curChunk;
            } else if (chunkIndex + 1 == spine.length) {
                spine = N.copyOf(spine, spine.length << 1);
            }

            final int nextChunkSize = curChunk.length >= MAX_CHUNK_SIZE / 2 ? MAX_CHUNK_SIZE : curChunk.length * 2;
            curChunk = (E[]) new Object[nextChunkSize];
            spine[++chunkIndex] = curChunk;
            elementIndex = 0;
        }

        curChunk[elementIndex++] = e;
        size++;
        return true;
    }

    /**
     * This operation is not supported.
     *
     * @param o the element to remove (not used)
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated Unsupported operation.
     */
    @Deprecated
    @Override
    public boolean remove(final Object o) throws UnsupportedOperationException {
        throw new UnsupportedOperationException("SpinedBuffer does not support element removal");
    }

    /**
     * This operation is not supported.
     *
     * @param c the collection of elements to remove (not used)
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated Unsupported operation.
     */
    @Deprecated
    @Override
    public boolean removeAll(final Collection<?> c) throws UnsupportedOperationException {
        throw new UnsupportedOperationException("SpinedBuffer does not support element removal");
    }

    /**
     * This operation is not supported.
     *
     * @param c the collection of elements to retain (not used)
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated Unsupported operation.
     */
    @Deprecated
    @Override
    public boolean retainAll(final Collection<?> c) throws UnsupportedOperationException {
        throw new UnsupportedOperationException("SpinedBuffer does not support element removal");
    }

    /**
     * This operation is not supported.
     *
     * @param filter the predicate for elements to remove (not used)
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated Unsupported operation.
     */
    @Deprecated
    @Override
    public boolean removeIf(final Predicate<? super E> filter) throws UnsupportedOperationException {
        throw new UnsupportedOperationException("SpinedBuffer does not support element removal");
    }

    /**
     * This operation is not supported.
     *
     * @throws UnsupportedOperationException always
     * @deprecated Unsupported operation.
     */
    @Deprecated
    @Override
    public void clear() throws UnsupportedOperationException {
        throw new UnsupportedOperationException("SpinedBuffer does not support element removal");
    }

    /**
     * Returns an iterator over the elements in this buffer in proper sequence.
     * The returned iterator covers the elements present at the time of this call; elements appended
     * afterwards are not visible to it.
     *
     * @return an {@link ObjIteratorEx} over the elements in this buffer
     */
    @Override
    public ObjIteratorEx<E> iterator() {
        if (size == 0) {
            return ObjIteratorEx.empty();
        } else if (spine == null) {
            return ObjIteratorEx.of(curChunk, 0, size);
        } else {
            return new ObjSpineIterator<>(spine, size);
        }
    }

    @Override
    public Object[] toArray() {
        if (size == 0) {
            return N.EMPTY_OBJECT_ARRAY;
        } else if (spine == null) {
            return Arrays.copyOfRange(curChunk, 0, size, Object[].class);
        }

        final Object[] result = new Object[size];
        copyAllTo(result);
        return result;
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T> T[] toArray(final T[] a) {
        N.requireNonNull(a, cs.a);

        if (size == 0) {
            if (a.length > 0) {
                a[0] = null;
            }

            return a;
        }

        if (spine == null) {
            if (a.length < size) {
                return (T[]) Arrays.copyOfRange(curChunk, 0, size, a.getClass());
            }

            System.arraycopy(curChunk, 0, a, 0, size);

            if (a.length > size) {
                a[size] = null;
            }

            return a;
        }

        final T[] result = a.length >= size ? a : (T[]) Array.newInstance(a.getClass().getComponentType(), size);
        copyAllTo(result);

        if (result.length > size) {
            result[size] = null;
        }

        return result;
    }

    private void copyAllTo(final Object[] result) {
        int pos = 0;

        for (int i = 0; i < chunkIndex; i++) {
            final E[] chunk = spine[i];
            System.arraycopy(chunk, 0, result, pos, chunk.length);
            pos += chunk.length;
        }

        System.arraycopy(curChunk, 0, result, pos, elementIndex);
    }

    private static final class ObjSpineIterator<E> extends ObjIteratorEx<E> {
        private E[][] chunks;
        private E[] cur;
        private final int end;
        private int cursor;
        private int chunk;
        private int offset;

        ObjSpineIterator(final E[][] spine, final int size) {
            chunks = spine;
            cur = spine[0];
            end = size;
        }

        @Override
        public boolean hasNext() {
            return cursor < end;
        }

        @Override
        public E next() throws NoSuchElementException {
            if (cursor >= end) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            if (offset == cur.length) {
                cur = chunks[++chunk];
                offset = 0;
            }

            final E ret = cur[offset++];

            if (++cursor == end) {
                chunks = null;
                cur = null;
            }

            return ret;
        }

        @Override
        long remainingForCount() {
            return end - cursor;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long n) {
            if (n <= 0 || cursor >= end) {
                return;
            }

            final int rem = end - cursor;
            if (n >= rem) {
                cursor = end;
                chunks = null;
                cur = null;
                return;
            }

            int toSkip = (int) n;
            cursor += toSkip;

            while (toSkip > 0) {
                if (offset == cur.length) {
                    cur = chunks[++chunk];
                    offset = 0;
                }

                final int avail = cur.length - offset;
                if (toSkip < avail) {
                    offset += toSkip;
                    return;
                }

                toSkip -= avail;
                offset = cur.length;
            }
        }

        @Override
        public long count() {
            final long ret = end - cursor;
            cursor = end;
            chunks = null;
            cur = null;
            return ret;
        }

        @Override
        public Object[] toArray() {
            final int rem = end - cursor;

            if (rem <= 0) {
                return N.EMPTY_OBJECT_ARRAY;
            }

            final Object[] result = new Object[rem];
            copyRemaining(result, rem);
            cursor = end;
            chunks = null;
            cur = null;
            return result;
        }

        @Override
        public <A> A[] toArray(final A[] a) {
            N.requireNonNull(a, cs.a);

            final int rem = end - cursor;
            final A[] result = a.length >= rem ? a : (A[]) Array.newInstance(a.getClass().getComponentType(), rem);

            if (rem > 0) {
                copyRemaining(result, rem);
                cursor = end;
                chunks = null;
                cur = null;
            }

            if (result.length > rem) {
                result[rem] = null;
            }

            return result;
        }

        @Override
        public List<E> toList() {
            final int rem = end - cursor;

            if (rem <= 0) {
                return new ArrayList<>(0);
            }

            // deep review 2026-11-27 G18: fill one presized list straight from the chunks. N.toList(toArray()) copied the
            // remaining elements three times (toArray, Arrays.asList(..).toArray() and the ArrayList constructor's copy).
            final List<E> result = new ArrayList<>(rem);
            int remaining = rem;
            int c = chunk;
            int off = offset;
            E[] active = cur;

            while (remaining > 0) {
                if (off == active.length) {
                    active = chunks[++c];
                    off = 0;
                }

                final int len = Math.min(remaining, active.length - off);

                for (int i = off, to = off + len; i < to; i++) {
                    result.add(active[i]);
                }

                remaining -= len;
                off += len;
            }

            cursor = end;
            chunks = null;
            cur = null;
            return result;
        }

        private void copyRemaining(final Object[] result, final int rem) {
            int pos = 0;
            int remaining = rem;
            int c = chunk;
            int off = offset;
            E[] active = cur;

            while (remaining > 0) {
                if (off == active.length) {
                    active = chunks[++c];
                    off = 0;
                }

                final int len = Math.min(remaining, active.length - off);
                System.arraycopy(active, off, result, pos, len);
                pos += len;
                remaining -= len;
                off += len;
            }
        }
    }

    /**
     * Returns the number of elements in this buffer.
     *
     * @return the number of elements in this buffer
     */
    @Override
    public int size() {
        return size;
    }

    /**
     * A specialized SpinedBuffer for primitive int values.
     * This class avoids boxing overhead by storing primitive ints directly.
     * Similar to the generic SpinedBuffer, it uses a spine-and-chunk structure
     * for efficient memory management.
     */
    static final class OfInt implements IntConsumer {
        private final int initialCapacity;
        private int[][] spine = null;
        private int[] curChunk = N.EMPTY_INT_ARRAY;
        private int size = 0;
        private int chunkIndex;
        private int elementIndex;

        /**
         * Constructs a SpinedBuffer.OfInt with the default initial capacity.
         * The buffer grows automatically as elements are appended, so no capacity has to be
         * estimated up front.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Create an int buffer with default capacity
         * SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt();
         * buffer.add(1);
         * buffer.add(2);
         * buffer.add(3);
         * System.out.println(buffer.size());   // prints 3
         * }</pre>
         *
         */
        public OfInt() {
            // 0 selects the same default capacity, but defers allocating the first chunk until the first add
            this(0);
        }

        /**
         * Constructs a SpinedBuffer.OfInt with the specified initial capacity.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Create an int buffer with specific initial capacity
         * SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt(50);
         * for (int i = 0; i < 100; i++) {
         *     buffer.add(i);   // adds an element, growing beyond initial capacity
         * }
         * System.out.println(buffer.size());   // prints 100
         * }</pre>
         *
         * @param initialCapacity the size of the first chunk; {@code 0} selects the default capacity
         * @throws IllegalArgumentException if the initial capacity is negative.
         */
        public OfInt(final int initialCapacity) throws IllegalArgumentException {
            N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

            this.initialCapacity = initialCapacity == 0 ? CHUNK_SIZE : initialCapacity;

            if (initialCapacity > 0) {
                curChunk = new int[initialCapacity];
            }
        }

        /**
         * Appends the specified int value to this buffer.
         * This method delegates to {@link #add(int)}.
         *
         * @param t the int value to append
         */
        @Override
        public void accept(final int t) {
            this.add(t);
        }

        /**
         * Adds the specified int value to this buffer.
         * The buffer automatically grows as needed using the spine-and-chunk structure.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt();
         * buffer.add(10);
         * buffer.add(20);
         * buffer.add(30);
         *
         * // Use with IntStream operations
         * IntStream.range(0, 10).forEach(buffer::accept);
         * System.out.println(buffer.size());   // prints 13
         * }</pre>
         *
         * @param e the int value to be added
         * @return {@code true} always
         * @throws OutOfMemoryError if the buffer already contains {@link Integer#MAX_VALUE} elements
         */
        @SuppressWarnings("SameReturnValue")
        public boolean add(final int e) {
            if (size == Integer.MAX_VALUE) {
                throw new OutOfMemoryError("Required buffer size too large");
            }

            if (curChunk.length == 0) {
                curChunk = new int[initialCapacity];
            } else if (elementIndex == curChunk.length) {
                if (spine == null) {
                    spine = new int[SPINE_SIZE_TO_INCREASE][];
                    spine[0] = curChunk;
                } else if (chunkIndex + 1 == spine.length) {
                    spine = N.copyOf(spine, spine.length << 1);
                }

                final int nextChunkSize = curChunk.length >= MAX_CHUNK_SIZE / 2 ? MAX_CHUNK_SIZE : curChunk.length * 2;
                curChunk = new int[nextChunkSize];
                spine[++chunkIndex] = curChunk;
                elementIndex = 0;
            }

            curChunk[elementIndex++] = e;
            size++;
            return true;
        }

        /**
         * Returns an iterator over the int values in this buffer in proper sequence.
         * The returned iterator covers the values present at the time of this call; values appended
         * afterwards are not visible to it.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt();
         * buffer.add(100);
         * buffer.add(200);
         * buffer.add(300);
         *
         * // Iterate over int values
         * IntIterator iter = buffer.iterator();
         * while (iter.hasNext()) {
         *     System.out.println(iter.nextInt());
         * }
         * }</pre>
         *
         * @return an {@link IntIteratorEx} over the int values in this buffer
         */
        public IntIteratorEx iterator() {
            if (size == 0) {
                return IntIteratorEx.empty();
            } else if (spine == null) {
                return IntIteratorEx.of(curChunk, 0, size);
            } else {
                return new IntSpineIterator(spine, size);
            }
        }

        private static final class IntSpineIterator extends IntIteratorEx {
            private int[][] chunks;
            private int[] cur;
            private final int end;
            private int cursor;
            private int chunk;
            private int offset;

            IntSpineIterator(final int[][] spine, final int size) {
                chunks = spine;
                cur = spine[0];
                end = size;
            }

            @Override
            public boolean hasNext() {
                return cursor < end;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (cursor >= end) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (offset == cur.length) {
                    cur = chunks[++chunk];
                    offset = 0;
                }

                final int ret = cur[offset++];

                if (++cursor == end) {
                    chunks = null;
                    cur = null;
                }

                return ret;
            }

            @Override
            long remainingForCount() {
                return end - cursor;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || cursor >= end) {
                    return;
                }

                final int rem = end - cursor;
                if (n >= rem) {
                    cursor = end;
                    chunks = null;
                    cur = null;
                    return;
                }

                int toSkip = (int) n;
                cursor += toSkip;

                while (toSkip > 0) {
                    if (offset == cur.length) {
                        cur = chunks[++chunk];
                        offset = 0;
                    }

                    final int avail = cur.length - offset;
                    if (toSkip < avail) {
                        offset += toSkip;
                        return;
                    }

                    toSkip -= avail;
                    offset = cur.length;
                }
            }

            @Override
            public long count() {
                final long ret = end - cursor;
                cursor = end;
                chunks = null;
                cur = null;
                return ret;
            }

            @Override
            public int[] toArray() {
                final int rem = end - cursor;

                if (rem <= 0) {
                    return N.EMPTY_INT_ARRAY;
                }

                final int[] result = new int[rem];
                int pos = 0;
                int remaining = rem;

                while (remaining > 0) {
                    if (offset == cur.length) {
                        cur = chunks[++chunk];
                        offset = 0;
                    }

                    final int len = Math.min(remaining, cur.length - offset);
                    System.arraycopy(cur, offset, result, pos, len);
                    pos += len;
                    remaining -= len;
                    offset += len;
                }

                cursor = end;
                chunks = null;
                cur = null;
                return result;
            }

            @Override
            public IntList toList() {
                if (cursor >= end) {
                    return new IntList();
                }

                return IntList.of(toArray());
            }
        }

        /**
         * Returns the number of int values in this buffer.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt();
         * System.out.println(buffer.size());   // prints 0
         *
         * buffer.add(5);
         * buffer.add(10);
         * System.out.println(buffer.size());   // prints 2
         * }</pre>
         *
         * @return the number of int values in this buffer
         */
        public int size() {
            return size;
        }
    }

    /**
     * A specialized SpinedBuffer for primitive long values.
     * This class avoids boxing overhead by storing primitive longs directly.
     * Similar to the generic SpinedBuffer, it uses a spine-and-chunk structure
     * for efficient memory management.
     */
    static final class OfLong implements LongConsumer {
        private final int initialCapacity;
        private long[][] spine = null;
        private long[] curChunk = N.EMPTY_LONG_ARRAY;
        private int size = 0;
        private int chunkIndex;
        private int elementIndex;

        /**
         * Constructs a SpinedBuffer.OfLong with the default initial capacity.
         * The buffer grows automatically as elements are appended, so no capacity has to be
         * estimated up front.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Create a long buffer with default capacity
         * SpinedBuffer.OfLong buffer = new SpinedBuffer.OfLong();
         * buffer.add(1000L);
         * buffer.add(2000L);
         * buffer.add(3000L);
         * System.out.println(buffer.size());   // prints 3
         * }</pre>
         *
         */
        public OfLong() {
            // 0 selects the same default capacity, but defers allocating the first chunk until the first add
            this(0);
        }

        /**
         * Constructs a SpinedBuffer.OfLong with the specified initial capacity.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Create a long buffer with specific initial capacity
         * SpinedBuffer.OfLong buffer = new SpinedBuffer.OfLong(50);
         * for (long i = 0; i < 100; i++) {
         *     buffer.add(i * 1000L);   // adds an element, growing beyond initial capacity
         * }
         * System.out.println(buffer.size());   // prints 100
         * }</pre>
         *
         * @param initialCapacity the size of the first chunk; {@code 0} selects the default capacity
         * @throws IllegalArgumentException if the initial capacity is negative.
         */
        public OfLong(final int initialCapacity) throws IllegalArgumentException {
            N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

            this.initialCapacity = initialCapacity == 0 ? CHUNK_SIZE : initialCapacity;

            if (initialCapacity > 0) {
                curChunk = new long[initialCapacity];
            }
        }

        /**
         * Appends the specified long value to this buffer.
         * This method delegates to {@link #add(long)}.
         *
         * @param t the long value to append
         */
        @Override
        public void accept(final long t) {
            this.add(t);
        }

        /**
         * Adds the specified long value to this buffer.
         * The buffer automatically grows as needed using the spine-and-chunk structure.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * SpinedBuffer.OfLong buffer = new SpinedBuffer.OfLong();
         * buffer.add(100L);
         * buffer.add(200L);
         * buffer.add(300L);
         *
         * // Use with LongStream operations
         * LongStream.range(0, 10).forEach(buffer::accept);
         * System.out.println(buffer.size());   // prints 13
         * }</pre>
         *
         * @param e the long value to be added
         * @return {@code true} always
         * @throws OutOfMemoryError if the buffer already contains {@link Integer#MAX_VALUE} elements
         */
        @SuppressWarnings("SameReturnValue")
        public boolean add(final long e) {
            if (size == Integer.MAX_VALUE) {
                throw new OutOfMemoryError("Required buffer size too large");
            }

            if (curChunk.length == 0) {
                curChunk = new long[initialCapacity];
            } else if (elementIndex == curChunk.length) {
                if (spine == null) {
                    spine = new long[SPINE_SIZE_TO_INCREASE][];
                    spine[0] = curChunk;
                } else if (chunkIndex + 1 == spine.length) {
                    spine = N.copyOf(spine, spine.length << 1);
                }

                final int nextChunkSize = curChunk.length >= MAX_CHUNK_SIZE / 2 ? MAX_CHUNK_SIZE : curChunk.length * 2;
                curChunk = new long[nextChunkSize];
                spine[++chunkIndex] = curChunk;
                elementIndex = 0;
            }

            curChunk[elementIndex++] = e;
            size++;
            return true;
        }

        /**
         * Returns an iterator over the long values in this buffer in proper sequence.
         * The returned iterator covers the values present at the time of this call; values appended
         * afterwards are not visible to it.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * SpinedBuffer.OfLong buffer = new SpinedBuffer.OfLong();
         * buffer.add(1000L);
         * buffer.add(2000L);
         * buffer.add(3000L);
         *
         * // Iterate over long values
         * LongIterator iter = buffer.iterator();
         * while (iter.hasNext()) {
         *     System.out.println(iter.nextLong());
         * }
         * }</pre>
         *
         * @return a {@link LongIteratorEx} over the long values in this buffer
         */
        public LongIteratorEx iterator() {
            if (size == 0) {
                return LongIteratorEx.empty();
            } else if (spine == null) {
                return LongIteratorEx.of(curChunk, 0, size);
            } else {
                return new LongSpineIterator(spine, size);
            }
        }

        private static final class LongSpineIterator extends LongIteratorEx {
            private long[][] chunks;
            private long[] cur;
            private final int end;
            private int cursor;
            private int chunk;
            private int offset;

            LongSpineIterator(final long[][] spine, final int size) {
                chunks = spine;
                cur = spine[0];
                end = size;
            }

            @Override
            public boolean hasNext() {
                return cursor < end;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (cursor >= end) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (offset == cur.length) {
                    cur = chunks[++chunk];
                    offset = 0;
                }

                final long ret = cur[offset++];

                if (++cursor == end) {
                    chunks = null;
                    cur = null;
                }

                return ret;
            }

            @Override
            long remainingForCount() {
                return end - cursor;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || cursor >= end) {
                    return;
                }

                final int rem = end - cursor;
                if (n >= rem) {
                    cursor = end;
                    chunks = null;
                    cur = null;
                    return;
                }

                int toSkip = (int) n;
                cursor += toSkip;

                while (toSkip > 0) {
                    if (offset == cur.length) {
                        cur = chunks[++chunk];
                        offset = 0;
                    }

                    final int avail = cur.length - offset;
                    if (toSkip < avail) {
                        offset += toSkip;
                        return;
                    }

                    toSkip -= avail;
                    offset = cur.length;
                }
            }

            @Override
            public long count() {
                final long ret = end - cursor;
                cursor = end;
                chunks = null;
                cur = null;
                return ret;
            }

            @Override
            public long[] toArray() {
                final int rem = end - cursor;

                if (rem <= 0) {
                    return N.EMPTY_LONG_ARRAY;
                }

                final long[] result = new long[rem];
                int pos = 0;
                int remaining = rem;

                while (remaining > 0) {
                    if (offset == cur.length) {
                        cur = chunks[++chunk];
                        offset = 0;
                    }

                    final int len = Math.min(remaining, cur.length - offset);
                    System.arraycopy(cur, offset, result, pos, len);
                    pos += len;
                    remaining -= len;
                    offset += len;
                }

                cursor = end;
                chunks = null;
                cur = null;
                return result;
            }

            @Override
            public LongList toList() {
                if (cursor >= end) {
                    return new LongList();
                }

                return LongList.of(toArray());
            }
        }

        /**
         * Returns the number of long values in this buffer.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * SpinedBuffer.OfLong buffer = new SpinedBuffer.OfLong();
         * System.out.println(buffer.size());   // prints 0
         *
         * buffer.add(5000L);
         * buffer.add(10000L);
         * System.out.println(buffer.size());   // prints 2
         * }</pre>
         *
         * @return the number of long values in this buffer
         */
        public int size() {
            return size;
        }
    }

    /**
     * A specialized SpinedBuffer for primitive double values.
     * This class avoids boxing overhead by storing primitive doubles directly.
     * Similar to the generic SpinedBuffer, it uses a spine-and-chunk structure
     * for efficient memory management.
     */
    static final class OfDouble implements DoubleConsumer {
        private final int initialCapacity;
        private double[][] spine = null;
        private double[] curChunk = N.EMPTY_DOUBLE_ARRAY;
        private int size = 0;
        private int chunkIndex;
        private int elementIndex;

        /**
         * Constructs a SpinedBuffer.OfDouble with the default initial capacity.
         * The buffer grows automatically as elements are appended, so no capacity has to be
         * estimated up front.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Create a double buffer with default capacity
         * SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble();
         * buffer.add(1.5);
         * buffer.add(2.5);
         * buffer.add(3.5);
         * System.out.println(buffer.size());   // prints 3
         * }</pre>
         *
         */
        public OfDouble() {
            // 0 selects the same default capacity, but defers allocating the first chunk until the first add
            this(0);
        }

        /**
         * Constructs a SpinedBuffer.OfDouble with the specified initial capacity.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Create a double buffer with specific initial capacity
         * SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble(50);
         * for (int i = 0; i < 100; i++) {
         *     buffer.add(i * 0.5);   // adds an element, growing beyond initial capacity
         * }
         * System.out.println(buffer.size());   // prints 100
         * }</pre>
         *
         * @param initialCapacity the size of the first chunk; {@code 0} selects the default capacity
         * @throws IllegalArgumentException if the initial capacity is negative.
         */
        public OfDouble(final int initialCapacity) throws IllegalArgumentException {
            N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

            this.initialCapacity = initialCapacity == 0 ? CHUNK_SIZE : initialCapacity;

            if (initialCapacity > 0) {
                curChunk = new double[initialCapacity];
            }
        }

        /**
         * Appends the specified double value to this buffer.
         * This method delegates to {@link #add(double)}.
         *
         * @param t the double value to append
         */
        @Override
        public void accept(final double t) {
            this.add(t);
        }

        /**
         * Adds the specified double value to this buffer.
         * The buffer automatically grows as needed using the spine-and-chunk structure.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble();
         * buffer.add(10.5);
         * buffer.add(20.5);
         * buffer.add(30.5);
         *
         * // Use with DoubleStream operations
         * DoubleStream.of(1.1, 2.2, 3.3).forEach(buffer::accept);
         * System.out.println(buffer.size());   // prints 6
         * }</pre>
         *
         * @param e the double value to be added
         * @return {@code true} always
         * @throws OutOfMemoryError if the buffer already contains {@link Integer#MAX_VALUE} elements
         */
        @SuppressWarnings("SameReturnValue")
        public boolean add(final double e) {
            if (size == Integer.MAX_VALUE) {
                throw new OutOfMemoryError("Required buffer size too large");
            }

            if (curChunk.length == 0) {
                curChunk = new double[initialCapacity];
            } else if (elementIndex == curChunk.length) {
                if (spine == null) {
                    spine = new double[SPINE_SIZE_TO_INCREASE][];
                    spine[0] = curChunk;
                } else if (chunkIndex + 1 == spine.length) {
                    spine = N.copyOf(spine, spine.length << 1);
                }

                final int nextChunkSize = curChunk.length >= MAX_CHUNK_SIZE / 2 ? MAX_CHUNK_SIZE : curChunk.length * 2;
                curChunk = new double[nextChunkSize];
                spine[++chunkIndex] = curChunk;
                elementIndex = 0;
            }

            curChunk[elementIndex++] = e;
            size++;
            return true;
        }

        /**
         * Returns an iterator over the double values in this buffer in proper sequence.
         * The returned iterator covers the values present at the time of this call; values appended
         * afterwards are not visible to it.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble();
         * buffer.add(1.1);
         * buffer.add(2.2);
         * buffer.add(3.3);
         *
         * // Iterate over double values
         * DoubleIterator iter = buffer.iterator();
         * while (iter.hasNext()) {
         *     System.out.println(iter.nextDouble());
         * }
         * }</pre>
         *
         * @return a {@link DoubleIteratorEx} over the double values in this buffer
         */
        public DoubleIteratorEx iterator() {
            if (size == 0) {
                return DoubleIteratorEx.empty();
            } else if (spine == null) {
                return DoubleIteratorEx.of(curChunk, 0, size);
            } else {
                return new DoubleSpineIterator(spine, size);
            }
        }

        private static final class DoubleSpineIterator extends DoubleIteratorEx {
            private double[][] chunks;
            private double[] cur;
            private final int end;
            private int cursor;
            private int chunk;
            private int offset;

            DoubleSpineIterator(final double[][] spine, final int size) {
                chunks = spine;
                cur = spine[0];
                end = size;
            }

            @Override
            public boolean hasNext() {
                return cursor < end;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (cursor >= end) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (offset == cur.length) {
                    cur = chunks[++chunk];
                    offset = 0;
                }

                final double ret = cur[offset++];

                if (++cursor == end) {
                    chunks = null;
                    cur = null;
                }

                return ret;
            }

            @Override
            long remainingForCount() {
                return end - cursor;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || cursor >= end) {
                    return;
                }

                final int rem = end - cursor;
                if (n >= rem) {
                    cursor = end;
                    chunks = null;
                    cur = null;
                    return;
                }

                int toSkip = (int) n;
                cursor += toSkip;

                while (toSkip > 0) {
                    if (offset == cur.length) {
                        cur = chunks[++chunk];
                        offset = 0;
                    }

                    final int avail = cur.length - offset;
                    if (toSkip < avail) {
                        offset += toSkip;
                        return;
                    }

                    toSkip -= avail;
                    offset = cur.length;
                }
            }

            @Override
            public long count() {
                final long ret = end - cursor;
                cursor = end;
                chunks = null;
                cur = null;
                return ret;
            }

            @Override
            public double[] toArray() {
                final int rem = end - cursor;

                if (rem <= 0) {
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                final double[] result = new double[rem];
                int pos = 0;
                int remaining = rem;

                while (remaining > 0) {
                    if (offset == cur.length) {
                        cur = chunks[++chunk];
                        offset = 0;
                    }

                    final int len = Math.min(remaining, cur.length - offset);
                    System.arraycopy(cur, offset, result, pos, len);
                    pos += len;
                    remaining -= len;
                    offset += len;
                }

                cursor = end;
                chunks = null;
                cur = null;
                return result;
            }

            @Override
            public DoubleList toList() {
                if (cursor >= end) {
                    return new DoubleList();
                }

                return DoubleList.of(toArray());
            }
        }

        /**
         * Returns the number of double values in this buffer.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble();
         * System.out.println(buffer.size());   // prints 0
         *
         * buffer.add(1.5);
         * buffer.add(2.5);
         * System.out.println(buffer.size());   // prints 2
         * }</pre>
         *
         * @return the number of double values in this buffer
         */
        public int size() {
            return size;
        }
    }

}
