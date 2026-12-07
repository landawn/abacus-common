/*
 * Copyright (C) 2016, 2017, 2018, 2019 HaiYang Li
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

import java.math.BigInteger;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.ByteSummaryStatistics;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.ByteBinaryOperator;
import com.landawn.abacus.util.function.ByteConsumer;
import com.landawn.abacus.util.function.ByteFunction;
import com.landawn.abacus.util.function.BytePredicate;
import com.landawn.abacus.util.function.ByteToIntFunction;
import com.landawn.abacus.util.function.ByteUnaryOperator;
import com.landawn.abacus.util.function.ObjByteConsumer;

/**
 * An iterator-based implementation of ByteStream that processes byte elements sequentially.
 * This class serves as the default sequential stream implementation for byte values,
 * wrapping a ByteIterator to provide stream operations.
 *
 * <p>This is an internal implementation class. Users should create streams through
 * the public ByteStream factory methods rather than instantiating this class directly.
 *
 * @see ByteStream
 * @see ByteIteratorEx
 */
class IteratorByteStream extends AbstractByteStream {

    // deep review 2026-11-30 G45 (stop-flag standard): a scan loop that runs without emitting (flatmap, flatmapToObj)
    // reads its volatile closeRequested flag once per SCAN_CLOSE_CHECK_MASK + 1 consecutive source pulls.
    // The plain closed flag it reads on every pull may be read only once for the whole loop by the JIT once the source
    // and the callback are inlined, so a close() from another thread (the consumer of a downstream buffered(), say) was
    // never seen by a producer scanning an endless source. Counting in a local keeps the per-element path free of
    // volatile reads. flatMapArray is left with its plain flag: every form of this check slowed its scan loop measurably.
    private static final int SCAN_CLOSE_CHECK_MASK = 1023;
    /** The backing iterator supplying this stream's elements; it is consumed lazily as the stream is traversed. */
    final ByteIteratorEx elements;

    //    OptionalByte head;
    //    ByteStream tail;

    //    ByteStream head2;
    //    OptionalByte tail2;

    /**
     * Constructs an IteratorByteStream from a ByteIterator.
     * Creates an unsorted stream with no close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iterator = ByteIterator.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
     * IteratorByteStream stream = new IteratorByteStream(iterator);
     * stream.forEach(System.out::println);   // prints 1, 2, 3, 4, 5
     * }</pre>
     *
     * @param values the byte iterator to wrap as a stream; must not be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorByteStream(final ByteIterator values) {
        this(values, null);
    }

    /**
     * Constructs an IteratorByteStream from a ByteIterator with close handlers.
     * Creates an unsorted stream that will execute the provided close handlers when closed.
     * The close handlers are invoked in order when the stream's close() method is called,
     * ensuring proper resource cleanup.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iterator = ByteIterator.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * IteratorByteStream stream = new IteratorByteStream(iterator, closeHandlers);
     * try {
     *     stream.forEach(System.out::println);
     * } finally {
     *     stream.close();   // invokes all close handlers
     * }
     * }</pre>
     *
     * @param values the byte iterator to wrap as a stream; must not be {@code null}
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorByteStream(final ByteIterator values, final Collection<LocalRunnable> closeHandlers) {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an IteratorByteStream from a ByteIterator with sorting and close handlers.
     * This is the primary constructor that all other constructors delegate to. The sorted flag
     * allows optimization of operations like min(), max(), and distinct() when elements are
     * known to be in natural ascending order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a sorted stream with close handlers
     * ByteIterator sortedIterator = ByteIterator.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Cleanup complete")));
     *
     * IteratorByteStream stream = new IteratorByteStream(sortedIterator, true, closeHandlers);
     * try {
     *     OptionalByte min = stream.min();          // returns the first element (optimized for sorted input)
     *     System.out.println("Min: " + min.get());  // prints Min: 1
     * } finally {
     *     stream.close();
     * }
     * }</pre>
     *
     * @param values the byte iterator to wrap as a stream; must not be {@code null}
     * @param sorted {@code true} if the elements are already sorted in natural order, {@code false} otherwise
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorByteStream(final ByteIterator values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, closeHandlers);

        checkArgNotNull(values, cs.values);

        elements = ByteIteratorEx.of(values);
    }

    /**
     * Returns a stream consisting of elements of this stream that match the given predicate.
     * Lazily iterates the underlying iterator, advancing it only as the returned stream is consumed.
     *
     * @param predicate the non-interfering, stateless predicate to apply to each element
     * @return a new {@code ByteStream} containing only matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public ByteStream filter(final BytePredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new ByteIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private byte next = 0;

            @Override
            public boolean hasNext() {
                if (!hasNext && elements.hasNext()) {
                    next = elements.nextByte();

                    if (predicate.test(next)) {
                        hasNext = true;
                    } else {
                        return scan();
                    }
                }

                return hasNext;
            }

            // The rest of a run of rejected elements. Deep review 2026-11-30 (round 19): stop once the stream is closed
            // - a reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else stops
            // it. The first element is tested in hasNext() itself, without the counter, so that a filter that passes
            // most elements pays nothing for it.
            private boolean scan() {
                int fruitless = 1;

                while (elements.hasNext()) {
                    next = elements.nextByte();

                    if (predicate.test(next)) {
                        hasNext = true;
                        return true;
                    }

                    if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorByteStream.this.isClosed()) {
                        return false;
                    }
                }

                return false;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

                return next;
            }

            // deep review 2026-11-30 G45 (hint S18): bulk count() with a loop of its own instead of the inherited loop over
            // this iterator's hasNext()/nextByte(), whose call sites are shared by every byte iterator. Same source reads
            // and predicate calls in the same order; when the predicate throws, only the failing element has been
            // consumed beyond the ones already counted. No toList() override here (filter standard of this
            // review: one shape for the seven primitive families; in most of them it measured no better than the
            // inherited loop).
            @Override
            public long count() {
                long result = 0;

                if (hasNext) {
                    hasNext = false;
                    result++;
                }

                while (elements.hasNext()) {
                    if (predicate.test(elements.nextByte())) {
                        result++;
                    }
                }

                return result;
            }
        }, isSorted());
    }

    /**
     * Returns a stream of elements taken from this stream as long as the given predicate holds {@code true}.
     * Once an element fails the predicate, the stream terminates immediately. Lazily pulls from
     * the underlying iterator.
     *
     * @param predicate the non-interfering, stateless predicate applied to each element
     * @return a new {@code ByteStream} of the initial matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public ByteStream takeWhile(final BytePredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new ByteIteratorEx() { //NOSONAR
            private boolean hasMore = true;
            private boolean hasNext = false;
            private byte next = 0;

            @Override
            public boolean hasNext() {
                if (!hasNext && hasMore && elements.hasNext()) {
                    next = elements.nextByte();

                    if (predicate.test(next)) {
                        hasNext = true;
                    } else {
                        hasMore = false;
                    }
                }

                return hasNext;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

                return next;
            }

            // deep review 2026-11-30 G45 (hint S18): bulk count()/toList() (and toArray(), which is built on toList()) with
            // a loop of their own, as count() in filter(..) above: the same source reads and predicate calls in the same
            // order, and the element that fails the predicate is consumed as before.
            @Override
            public long count() {
                long result = 0;

                if (hasNext) {
                    hasNext = false;
                    result++;
                }

                while (hasMore && elements.hasNext()) {
                    if (predicate.test(elements.nextByte())) {
                        result++;
                    } else {
                        hasMore = false;
                    }
                }

                return result;
            }

            @Override
            public ByteList toList() {
                final ByteList result = new ByteList();

                if (hasNext) {
                    hasNext = false;
                    result.add(next);
                }

                while (hasMore && elements.hasNext()) {
                    final byte e = elements.nextByte();

                    if (predicate.test(e)) {
                        result.add(e);
                    } else {
                        hasMore = false;
                    }
                }

                return result;
            }

        }, isSorted());
    }

    /**
     * Returns a stream that skips elements as long as the given predicate is {@code true}, then includes
     * all remaining elements. Once the predicate returns {@code false} for the first time, all
     * subsequent elements are included without further predicate evaluation.
     *
     * @param predicate the non-interfering, stateless predicate applied during the drop phase
     * @return a new {@code ByteStream} with the initial matching prefix removed
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public ByteStream dropWhile(final BytePredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new ByteIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private byte next = 0;
            private boolean dropped = false;

            @Override
            public boolean hasNext() {
                if (!dropped) {
                    int fruitless = 0;

                    while (elements.hasNext()) {
                        next = elements.nextByte();

                        if (!predicate.test(next)) {
                            hasNext = true;
                            break;
                        }

                        // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a
                        // reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else
                        // stops it.
                        if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorByteStream.this.isClosed()) {
                            return false;
                        }
                    }

                    dropped = true;
                    return hasNext;
                }

                return hasNext || elements.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (!dropped && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (hasNext) {
                    hasNext = false;
                    return next;
                }

                return elements.nextByte();
            }

        }, isSorted());
    }

    /**
     * Returns a stream consisting of the results of applying the given function to each element.
     * Each byte element consumed from the underlying iterator is transformed by {@code mapper}.
     *
     * @param mapper the non-interfering, stateless function to apply to each element
     * @return a new {@code ByteStream} containing the mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream map(final ByteUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ByteIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                return mapper.applyAsByte(elements.nextByte());
            }

        }, false);
    }

    /**
     * Returns an {@code IntStream} consisting of the results of applying the given
     * {@code byte}-to-{@code int} mapping function to each element of this stream.
     *
     * @param mapper the non-interfering, stateless function to apply to each element
     * @return a new {@code IntStream} containing the mapped int values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream mapToInt(final ByteToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new IntIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return mapper.applyAsInt(elements.nextByte());
            }

        }, false);
    }

    /**
     * Returns an object-valued {@code Stream} consisting of the results of applying the given
     * function to each element of this stream. Each byte element is mapped to a reference type {@code T}.
     *
     * @param <T> the type of the elements of the returned stream
     * @param mapper the non-interfering, stateless function to apply to each element
     * @return a new {@code Stream<T>} containing the mapped object values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> mapToObj(final ByteFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                return mapper.apply(elements.nextByte());
            }

        }, false, null);
    }

    /**
     * Returns a stream formed by replacing each element with the contents of a mapped
     * {@code ByteStream}. Mapped streams are closed after their contents are consumed.
     * {@code null} mapped streams are treated as empty.
     *
     * @param mapper the non-interfering, stateless function returning a {@code ByteStream} for each element
     * @return a new {@code ByteStream} consisting of the concatenated mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream flatMap(final ByteFunction<? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ByteIteratorEx iter = new ByteIteratorEx() {
            private ByteIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G39: set by closeResource() so an iterator obtained before close() stops instead of
            // emitting the rest of the current (already closed) mapped stream, as flatMapArray/flatmap do. A plain field
            // (no per-element volatile read): a close() from another thread is seen on a best-effort basis, and cur stays
            // producer-owned (only hasNext() clears it), as SequentialMappedStreamHolder requires. Only hasNext() reads it: an
            // element hasNext() already reported before close() is still returned by nextByte() (StreamFlatMapCleanupReview20261009Test).
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                if (cur == null || !cur.hasNext()) {
                    return advanceMapped();
                }

                return cur != null;
            }

            private boolean advanceMapped() {
                do {
                    closeMappedStream();

                    if (mappedStream.isClosed()) {
                        break;
                    }

                    if (elements.hasNext()) {
                        final ByteStream s = mapper.apply(elements.nextByte());

                        // deep review 2026-11-30 (round 8, F-2): as IteratorStream.flatMap (round 5, S-1) and Seq.flatMap. The upstream
                        // itself would be drained and closed by its own flatMap stage (the result silently lost the elements read so far),
                        // and the returned stream itself - the stream whose iterator is this one - would make cur this iterator, so
                        // cur.hasNext() recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage
                        // must not close the stream it is part of.
                        if (s == IteratorByteStream.this || (s instanceof final IteratorByteStream mapped && mapped.elements == this)) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        if (s == null) {
                            hasMappedStream = false;
                            cur = null;
                        } else {
                            hasMappedStream = true;

                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) {
                                hasMappedStream = false;
                                mappedStream.releaseOnFailure(e);
                                throw e;
                            }
                        }
                    } else {
                        cur = null;
                        break;
                    }
                } while (cur == null || !cur.hasNext());

                return cur != null;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if ((cur == null || !cur.hasNext()) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.nextByte();
            }

            @Override
            public void closeResource() throws IllegalStateException {
                closed = true;
                mappedStream.close();
            }

            private void closeMappedStream() {
                cur = null;

                if (hasMappedStream) {
                    hasMappedStream = false;
                    mappedStream.release();
                }
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    /**
     * Returns a stream formed by replacing each element with the elements of a mapped
     * {@code Collection<Byte>}. {@code null} or empty collections contribute no elements. A {@code null}
     * {@link Byte} element inside a returned collection is emitted as {@code (byte) 0}.
     *
     * @param mapper the non-interfering, stateless function returning a collection for each element
     * @return a new {@code ByteStream} consisting of the concatenated collection elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream flatmap(final ByteFunction<? extends Collection<Byte>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ByteIteratorEx iter = new ByteIteratorEx() { //NOSONAR
            private Iterator<Byte> cur = null;
            private boolean closed = false;
            // deep review 2026-11-30 G45: volatile copy of closed, read by the scan loop of hasNext() only and only once
            // per SCAN_CLOSE_CHECK_MASK + 1 pulls. closeResource() writes it last, so a reader that sees it also sees closed.
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                int scanned = 0;

                // cur is read once per check: closeResource() may clear it at any time.
                for (Iterator<Byte> curIt = cur; curIt == null || !curIt.hasNext(); curIt = cur) {
                    // Release the exhausted collection even if querying the outer source fails.
                    cur = null;

                    // deep review 2026-11-30 G45 (hint S14): closed is re-checked after elements.hasNext() too (as distinct()
                    // does): an upstream callback may close this stream there, and no element is read after that.
                    if (closed || ((++scanned & SCAN_CLOSE_CHECK_MASK) == 0 && closeRequested) || !elements.hasNext() || closed) {
                        return false;
                    }

                    final byte nextElement = elements.nextByte();

                    if (closed) {
                        return false;
                    }

                    final Collection<Byte> c = mapper.apply(nextElement);

                    if (closed) {
                        return false;
                    }

                    final boolean nonEmpty = N.notEmpty(c);

                    // deep review 2026-11-30 G45 (hint S14): the mapped collection's isEmpty() and iterator() are user code
                    // too and may close this stream: its iterator is then neither obtained nor polled, and a closeResource()
                    // that already cleared cur is not undone by the assignment below.
                    if (closed) {
                        return false;
                    }

                    if (nonEmpty) {
                        cur = c.iterator();

                        if (closed) {
                            cur = null;
                            return false;
                        }
                    }
                }

                // Review 2026-11-28: as Array*Stream.flatmap - the mapped iterator's hasNext() may itself close this stream.
                if (closed) {
                    cur = null;
                    return false;
                }

                return true;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                Iterator<Byte> c = cur;

                if (closed || ((c == null || !c.hasNext()) && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                c = cur;

                if (closed || c == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final Byte v = c.next();
                return v == null ? (byte) 0 : v;
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
                closeRequested = true;
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    /**
     * Returns a stream formed by replacing each element with the elements of a mapped
     * {@code byte[]} array. {@code null} or empty arrays contribute no elements.
     *
     * @param mapper the non-interfering, stateless function returning a {@code byte[]} for each element
     * @return a new {@code ByteStream} consisting of the concatenated array elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream flatMapArray(final ByteFunction<byte[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ByteIteratorEx iter = new ByteIteratorEx() { //NOSONAR
            private byte[] cur = null;
            private int len = 0;
            private int idx = 0;
            // Plain field so sequential traversal pays no volatile read per element; nextByte() captures cur locally before bounds checks.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    idx = 0;
                    len = 0;
                    return false;
                }

                while (idx >= len) {
                    cur = null;
                    idx = 0;
                    len = 0;

                    // deep review 2026-11-30 G45: closed is re-checked after elements.hasNext() too (as distinct() and
                    // Seq.flatMapArray do): an upstream callback may close this stream there, and no element is read after that.
                    if (closed || !elements.hasNext() || closed) {
                        return false;
                    }

                    final byte nextElement = elements.nextByte();

                    if (closed) {
                        return false;
                    }

                    final byte[] mapped = mapper.apply(nextElement);

                    if (closed) {
                        return false;
                    }

                    cur = mapped;
                    len = N.len(mapped);
                    idx = 0;
                }

                return true;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (closed || (idx >= len && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final byte[] a = cur;
                final int i = idx;

                if (closed || a == null || i >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                idx = i + 1;
                final byte ret = a[i];

                if (i + 1 >= a.length) {
                    cur = null;
                    len = 0;
                    idx = 0;
                }

                return ret;
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
                len = 0;
                // idx is left as is: a close() racing with next() must not reset it and make next() re-emit element 0.
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    /**
     * Returns an {@code IntStream} formed by replacing each element with the contents of a mapped
     * {@code IntStream}. Mapped streams are closed after their contents are consumed.
     * {@code null} mapped streams are treated as empty.
     *
     * @param mapper the non-interfering, stateless function returning an {@code IntStream} for each element
     * @return a new {@code IntStream} consisting of the concatenated mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream flatMapToInt(final ByteFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new IntIteratorEx() {
            private IntIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G39: stops this iterator after close(), as in flatMap(ByteFunction) above.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                if (cur == null || !cur.hasNext()) {
                    return advanceMapped();
                }

                return cur != null;
            }

            private boolean advanceMapped() {
                do {
                    closeMappedStream();

                    if (mappedStream.isClosed()) {
                        break;
                    }

                    if (elements.hasNext()) {
                        final IntStream s = mapper.apply(elements.nextByte());

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself - the stream whose iterator is this one - would
                        // make cur this iterator, so cur.hasNext() recursed until StackOverflowError. Checked as in flatMap above; a mapped
                        // stream of another type cannot be the upstream.
                        if (s instanceof final IteratorIntStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        if (s == null) {
                            hasMappedStream = false;
                            cur = null;
                        } else {
                            hasMappedStream = true;

                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) {
                                hasMappedStream = false;
                                mappedStream.releaseOnFailure(e);
                                throw e;
                            }
                        }
                    } else {
                        cur = null;
                        break;
                    }
                } while (cur == null || !cur.hasNext());

                return cur != null;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if ((cur == null || !cur.hasNext()) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.nextInt();
            }

            @Override
            public void closeResource() {
                closed = true;
                mappedStream.close();
            }

            private void closeMappedStream() {
                cur = null;

                if (hasMappedStream) {
                    hasMappedStream = false;
                    mappedStream.release();
                }
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    /**
     * Returns an object-valued {@code Stream<T>} formed by replacing each element with the
     * contents of a mapped {@code Stream<? extends T>}. Mapped streams are closed after
     * their contents are consumed. {@code null} mapped streams are treated as empty.
     *
     * @param <T> the type of elements in the returned stream
     * @param mapper the non-interfering, stateless function returning a {@code Stream} for each element
     * @return a new {@code Stream<T>} consisting of the concatenated mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapToObj(final ByteFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new SequentialFlatMapObjIterator<>() {
            private Iterator<? extends T> cur = null;
            private boolean hasMappedStream;

            @Override
            public boolean hasNext() {
                // deep review 2026-11-27 G39: stop after close() instead of emitting the rest of the current (already closed)
                // mapped stream, as flatmapToObj/flatMapArrayToObj do. closeResource() is final in SequentialFlatMapObjIterator,
                // so its own closed flag is read here; cur stays producer-owned (only this method clears it).
                if (isClosed()) {
                    cur = null;
                    return false;
                }

                if (cur == null || !cur.hasNext()) {
                    return advanceMapped();
                }

                return cur != null;
            }

            private boolean advanceMapped() {
                do {
                    closeMappedStream();

                    if (isClosed()) {
                        break;
                    }

                    if (elements.hasNext()) {
                        final Stream<? extends T> s = mapper.apply(elements.nextByte());

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself - the stream whose iterator is this one - would
                        // make cur this iterator, so cur.hasNext() recursed until StackOverflowError. Checked as in flatMap above; a mapped
                        // stream of another type cannot be the upstream.
                        if (s instanceof final IteratorStream<?> mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        if (s == null) {
                            hasMappedStream = false;
                            cur = null;
                        } else {
                            hasMappedStream = true;

                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) {
                                hasMappedStream = false;
                                releaseOnFailure(e);
                                throw e;
                            }
                        }
                    } else {
                        cur = null;
                        break;
                    }
                } while (cur == null || !cur.hasNext());

                return cur != null;
            }

            @Override
            public T next() throws NoSuchElementException {
                if ((cur == null || !cur.hasNext()) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.next();
            }

            private void closeMappedStream() {
                cur = null;

                if (hasMappedStream) {
                    hasMappedStream = false;
                    release();
                }
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    /**
     * Returns an object-valued {@code Stream<T>} formed by replacing each element with
     * the elements of a mapped {@code Collection<? extends T>}. {@code null} or empty
     * collections contribute no elements.
     *
     * @param <T> the type of elements in the returned stream
     * @param mapper the non-interfering, stateless function returning a collection for each element
     * @return a new {@code Stream<T>} consisting of the concatenated collection elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatmapToObj(final ByteFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private Iterator<? extends T> cur = null;
            private boolean closed = false;
            // deep review 2026-11-30 G45: volatile copy of closed for the scan loop of hasNext() only, as in flatmap above.
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                int scanned = 0;

                // cur is read once per check: closeResource() may clear it at any time.
                for (Iterator<? extends T> curIt = cur; curIt == null || !curIt.hasNext(); curIt = cur) {
                    // Release the exhausted collection even if querying the outer source fails.
                    cur = null;

                    // deep review 2026-11-30 G45 (hint S14): closed is re-checked after elements.hasNext() too (as distinct()
                    // does): an upstream callback may close this stream there, and no element is read after that.
                    if (closed || ((++scanned & SCAN_CLOSE_CHECK_MASK) == 0 && closeRequested) || !elements.hasNext() || closed) {
                        return false;
                    }

                    final byte nextElement = elements.nextByte();

                    if (closed) {
                        return false;
                    }

                    final Collection<? extends T> c = mapper.apply(nextElement);

                    if (closed) {
                        return false;
                    }

                    final boolean nonEmpty = N.notEmpty(c);

                    // deep review 2026-11-30 G45 (hint S14): isEmpty()/iterator() of the mapped collection may close this
                    // stream, as in flatmap(ByteFunction) above.
                    if (closed) {
                        return false;
                    }

                    if (nonEmpty) {
                        cur = c.iterator();

                        if (closed) {
                            cur = null;
                            return false;
                        }
                    }
                }

                // Review 2026-11-28: as Array*Stream.flatmap - the mapped iterator's hasNext() may itself close this stream.
                if (closed) {
                    cur = null;
                    return false;
                }

                return true;
            }

            @Override
            public T next() throws NoSuchElementException {
                Iterator<? extends T> c = cur;

                if (closed || ((c == null || !c.hasNext()) && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                c = cur;

                if (closed || c == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return c.next();
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
                closeRequested = true;
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    /**
     * Returns a stream consisting of the distinct elements of this stream.
     * If the stream is already sorted, an optimized adjacent-check algorithm is used;
     * otherwise a 256-entry presence table (one slot per byte value) tracks the elements already seen.
     *
     * @return a new {@code ByteStream} without duplicate elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public ByteStream distinct() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            final ByteIteratorEx iter = new ByteIteratorEx() { //NOSONAR
                private boolean closed = false;
                private boolean hasNext = false;
                // Latched once the source reports no more elements, like the unsorted branch below: a source that
                // yields more elements later is not read again.
                private boolean exhausted = false;
                private byte prev = 0;
                private byte next = 0;
                private boolean isFirst = true;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        hasNext = false;
                        return false;
                    }

                    if (!hasNext && !exhausted) {
                        while (!closed && elements.hasNext()) {
                            if (closed) {
                                return false;
                            }

                            next = elements.nextByte();

                            if (closed) {
                                return false;
                            }

                            if (isFirst) {
                                isFirst = false;
                                hasNext = true;
                                break;
                            } else if (next != prev) {
                                hasNext = true;
                                break;
                            }
                        }

                        if (!hasNext && !closed) {
                            exhausted = true;
                        }
                    }

                    return hasNext;
                }

                @Override
                public byte nextByte() throws NoSuchElementException {
                    if (closed || (!hasNext && !hasNext())) {
                        hasNext = false;
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    prev = next;

                    return next;
                }

                @Override
                public void closeResource() {
                    closed = true;
                    hasNext = false;
                }
            };

            return newStream(iter, isSorted(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
        } else {
            // A byte has only 256 values: a presence table replaces a HashSet of boxed Bytes.
            final ByteIteratorEx iter = new ByteIteratorEx() { //NOSONAR
                private boolean[] seen;
                private int distinctCount = 0;
                private boolean exhausted = false;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis.
                private boolean closed = false;
                private boolean hasNext = false;
                private byte next = 0;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        hasNext = false;
                        seen = null;
                        return false;
                    }

                    if (!hasNext && !exhausted) {
                        boolean[] s = seen;

                        while (elements.hasNext()) {
                            if (closed) {
                                seen = null;
                                return false;
                            }

                            final byte v = elements.nextByte();

                            if (closed) {
                                seen = null;
                                return false;
                            }

                            if (s == null) {
                                s = new boolean[256];
                                seen = s;
                            }

                            final int slot = v & 0xFF;

                            if (!s[slot]) {
                                s[slot] = true;
                                next = v;

                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                if (++distinctCount == 256) {
                                    // deep review 2026-11-30 (round 2): every byte value has been emitted, so nothing
                                    // the source still holds can be new and it is not read again (it used to be read to
                                    // its end, without end for an endless source). ArrayByteStream.distinct() stops its
                                    // scan the same way.
                                    exhausted = true;
                                    seen = null;
                                }

                                hasNext = true;
                                return true;
                            }
                        }

                        exhausted = true;
                        seen = null;
                    }

                    return hasNext;
                }

                @Override
                public byte nextByte() throws NoSuchElementException {
                    if (closed || (!hasNext && !hasNext())) {
                        hasNext = false;
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;

                    return next;
                }

                @Override
                public void closeResource() {
                    closed = true;
                    hasNext = false;
                    seen = null;
                }
            };

            return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
        }
    }

    /**
     * Returns a stream consisting of no more than {@code maxSize} elements from the start
     * of this stream. Lazily pulls from the underlying iterator, stopping after
     * {@code maxSize} elements have been consumed.
     *
     * @param maxSize the maximum number of elements the returned stream may contain; must be &gt;= 0
     * @return a new {@code ByteStream} truncated to at most {@code maxSize} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code maxSize} is negative.
     */
    @Override
    public ByteStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (maxSize == 0) {
            return newStream(ByteIteratorEx.empty(), isSorted());
        }

        return newStream(new ByteIteratorEx() { //NOSONAR
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                return cnt < maxSize && elements.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (cnt >= maxSize) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final byte next = elements.nextByte();
                cnt++;
                return next;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return cnt >= maxSize || elements.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || cnt >= maxSize) {
                    return;
                }

                if (!elements.supportsFailureAtomicAdvance()) {
                    super.advance(n);
                    return;
                }

                elements.advance(N.min(n, maxSize - cnt));

                cnt = n >= maxSize - cnt ? maxSize : cnt + n;
            }

            // deep review 2026-11-30 (round 8, T-2): exactly advance(n), counted, as IteratorStream.limit (round 7, step):
            // over a failure-atomic upstream its one bulk advance (which consumes nothing if it throws); over any other
            // this iterator read element by element, in this class's own loop (hasNext()/nextByte() are bound
            // statically), as super.advance(n) reads it. The loop has the shape of ByteIteratorEx.advanceResumably's.
            @Override
            void advanceResumably(final long n, final long[] left) {
                if (n <= 0 || cnt >= maxSize) {
                    return;
                }

                if (elements.supportsFailureAtomicAdvance()) {
                    try {
                        advance(n);
                    } catch (final Throwable e) {
                        left[0] = n;
                        throw e;
                    }

                    return;
                }

                if (n == 1) {
                    try {
                        if (hasNext()) {
                            nextByte();
                        }
                    } catch (final Throwable e) {
                        left[0] = 1;
                        throw e;
                    }

                    return;
                }

                long rest = n;

                while (rest > 0) {
                    try {
                        if (!hasNext()) {
                            return;
                        }

                        nextByte();
                    } catch (final Throwable e) {
                        left[0] = rest;
                        throw e;
                    }

                    rest--;
                }
            }
        }, isSorted());
    }

    /**
     * Returns a stream that skips the first {@code n} elements of this stream.
     * If the stream contains fewer than {@code n} elements, an empty stream is returned.
     * The underlying iterator is advanced lazily when the returned stream is first consumed.
     *
     * @param n the number of leading elements to skip; must be &gt;= 0
     * @return a {@code ByteStream} with the first {@code n} elements skipped (this stream if {@code n} is 0)
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @Override
    public ByteStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        //    if (n == 0) {
        //        return newStream(elements, isSorted());
        //    }

        if (n == 0) {
            return this;
        }

        return newStream(new ByteIteratorEx() { //NOSONAR
            private long remainingToSkip = n;

            // deep review 2026-11-30 (round 21): remainingToSkip is -1 once the skip has ended without reaching its
            // count, because the source ended inside it or this stream was closed while it was being read (a reader
            // thread of a downstream buffered() or parallel stage runs this walk, where nothing else stops it: skip(n)
            // with a huge n over an endless source read on for ever after close()). The stream has then ended, and the
            // source is not asked again, as in Stream.skip (round 16). A bulk advance of a failure-atomic source does
            // not tell where it stopped: the source is asked as before after it.
            private void skipElements() {
                if (remainingToSkip > 0) {
                    if (elements.supportsFailureAtomicAdvance()) {
                        elements.advance(remainingToSkip);
                    } else {
                        while (remainingToSkip > 0 && elements.hasNext()) {
                            elements.nextByte();
                            remainingToSkip--;

                            // Re-check every 1024 elements: a source can become failure-atomic part-way (cycled() once its first
                            // round is cached), and the rest is then skipped by one advance() instead of element by element.
                            // Round 21: and whether this stream has been closed.
                            if ((remainingToSkip & 1023) == 0 && remainingToSkip > 0) {
                                if (elements.supportsFailureAtomicAdvance()) {
                                    elements.advance(remainingToSkip);
                                    remainingToSkip = 0;
                                    break;
                                }

                                if (IteratorByteStream.this.isClosed()) {
                                    remainingToSkip = -1;
                                    return;
                                }
                            }
                        }

                        if (remainingToSkip > 0) {
                            remainingToSkip = -1; // the source has ended inside the skip
                            return;
                        }
                    }
                    remainingToSkip = 0;
                }
            }

            @Override
            public boolean hasNext() {
                if (remainingToSkip != 0) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        return false;
                    }
                }

                return elements.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (remainingToSkip != 0) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                }

                return elements.nextByte();
            }

            @Override
            public long count() {
                skipElements();

                return remainingToSkip < 0 ? 0 : elements.count();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return elements.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n2) {
                if (n2 <= 0) {
                    return;
                }

                skipElements();

                if (remainingToSkip < 0) { // round 21: the skip has ended (see skipElements())
                    return;
                }

                elements.advance(n2);
            }

            // deep review 2026-11-30 (round 8, T-2): as advance(n2), as IteratorStream.skip (round 7, step): the rest of the
            // prefix first, then the upstream's own skip - its resumable skip, or its own advance(n) as before if it has
            // one and no resumable one (see ObjIteratorEx.skipKind). upstreamKind: 0 until looked up.
            private int upstreamKind = 0;

            @Override
            void advanceResumably(final long n2, final long[] left) {
                if (n2 <= 0) {
                    return;
                }

                if (remainingToSkip > 0) {
                    left[0] = n2; // a failure while the prefix is skipped skipped nothing of n2
                    skipElements();
                }

                if (remainingToSkip < 0) { // round 21: the skip has ended (see skipElements())
                    return;
                }

                if (upstreamKind == 0) {
                    upstreamKind = ObjIteratorEx.skipKind(elements);
                }

                if (upstreamKind == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                    ObjIteratorEx.advanceAsBefore(elements, n2, left);
                } else {
                    elements.advanceResumably(n2, left);
                }
            }

            @Override
            public byte[] toArray() {
                skipElements();

                return remainingToSkip < 0 ? N.EMPTY_BYTE_ARRAY : elements.toArray();
            }

            @Override
            public ByteList toList() {
                skipElements();

                return remainingToSkip < 0 ? new ByteList() : elements.toList();
            }
        }, isSorted());
    }

    /**
     * Returns a stream consisting of the elements of this stream, additionally performing
     * the provided action on each element as elements are consumed from the resulting stream.
     * This is primarily a debugging aid; the action is applied in encounter order.
     *
     * @param action the non-interfering action to perform on each element as it is consumed
     * @return a new {@code ByteStream} with the side-effect action attached
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public ByteStream onEach(final ByteConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return newStream(new ByteIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                final byte next = elements.nextByte();

                action.accept(next);
                return next;
            }
        }, isSorted());
    }

    /**
     * Performs the given action for each element of this stream in encounter order,
     * then closes the stream. Any exception thrown by the action is propagated to the caller.
     *
     * @param <E> the type of exception the action may throw
     * @param action the non-interfering action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     */
    @Override
    public <E extends Exception> void forEach(final Throwables.ByteConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        try {
            while (elements.hasNext()) {
                action.accept(elements.nextByte());
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Collects all elements from the underlying iterator into a new {@code byte[]}.
     * Optionally closes the stream after collecting.
     *
     * @param closeStream {@code true} to close the stream after the array is collected
     * @return a new {@code byte[]} containing the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected byte[] toArray(final boolean closeStream) throws IllegalStateException {
        assertNotClosed();

        try {
            return elements.toArray();
        } catch (final Throwable e) {
            if (closeStream) {
                closeAfterFailure(e);
            }

            throw e;
        } finally {
            if (closeStream) {
                close();
            }
        }
    }

    /**
     * Collects the elements of this stream into a {@code ByteList} and closes the stream.
     *
     * @return a {@code ByteList} containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public ByteList toByteList() throws IllegalStateException {
        assertNotClosed();

        try {
            return elements.toList();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Collects the elements of this stream into a {@code List<Byte>} and closes the stream.
     *
     * @return a mutable {@code List<Byte>} containing all elements of this stream in encounter order
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public List<Byte> toList() throws IllegalStateException {
        assertNotClosed();

        return toCollection(Suppliers.ofList());
    }

    /**
     * Collects the elements of this stream into a {@code Set<Byte>} and closes the stream.
     * Duplicate elements are silently discarded.
     *
     * @return a mutable {@code Set<Byte>} containing the distinct elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Set<Byte> toSet() throws IllegalStateException {
        assertNotClosed();

        try {
            final Set<Byte> result = Suppliers.<Byte> ofSet().get();

            if (elements.hasNext()) {
                if (isSorted()) {
                    byte prev = elements.nextByte();
                    result.add(prev);

                    while (elements.hasNext()) {
                        final byte b = elements.nextByte();

                        if (b != prev) {
                            prev = b;
                            result.add(b);
                        }
                    }
                } else {
                    final boolean[] seen = new boolean[256];

                    do {
                        final byte b = elements.nextByte();
                        final int slot = b & 0xFF;

                        if (!seen[slot]) {
                            seen[slot] = true;
                            result.add(b);
                        }
                    } while (elements.hasNext());
                }
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Collects the elements of this stream into a collection created by the given supplier,
     * then closes the stream.
     *
     * @param <C> the type of the resulting collection
     * @param supplier a function that returns a new, empty collection into which results are inserted
     * @return the collection populated with all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     */
    @Override
    public <C extends Collection<Byte>> C toCollection(final Supplier<? extends C> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final C result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                result.add(elements.nextByte());
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Collects the elements of this stream into a {@code Multiset<Byte>} and closes the stream.
     *
     * @return a {@code Multiset<Byte>} representing element frequencies in this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Multiset<Byte> toMultiset() throws IllegalStateException {
        assertNotClosed();

        try {
            if (!elements.hasNext()) {
                return N.newMultiset();
            }

            final int[] counts = new int[256];
            final byte[] firstOccurrenceOrder = new byte[256];
            int distinctCount = 0;

            do {
                final byte b = elements.nextByte();
                final int slot = b & 0xFF;

                if (counts[slot] == 0) {
                    firstOccurrenceOrder[distinctCount++] = b;
                    counts[slot] = 1;
                } else if (counts[slot] == Integer.MAX_VALUE) {
                    // Not kept: adding one more occurrence to a count of Integer.MAX_VALUE makes Multiset throw the same
                    // IllegalArgumentException that one add per element would have thrown, instead of silently saturating.
                    final Multiset<Byte> overflow = N.newMultiset(distinctCount);
                    overflow.add(b, Integer.MAX_VALUE);
                    overflow.add(b);
                } else {
                    counts[slot]++;
                }
            } while (elements.hasNext());

            // Default capacity, as before the counting table was added: a table sized to distinctCount alone can be
            // smaller than 128 slots, which reorders byte keys in iteration.
            final Multiset<Byte> result = N.newMultiset();

            for (int i = 0; i < distinctCount; i++) {
                result.add(firstOccurrenceOrder[i], counts[firstOccurrenceOrder[i] & 0xFF]);
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Collects the elements of this stream into a {@code Multiset<Byte>} created by the given
     * supplier, then closes the stream.
     *
     * @param supplier a function that returns a new, empty {@code Multiset} to populate
     * @return the {@code Multiset<Byte>} populated with all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     */
    @Override
    public Multiset<Byte> toMultiset(final Supplier<? extends Multiset<Byte>> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final Multiset<Byte> result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                result.add(elements.nextByte());
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Collects the elements of this stream into a map and closes the stream. Each element is
     * mapped to a key via {@code keyMapper} and a value via {@code valueMapper}. When two
     * elements map to the same key, {@code mergeFunction} resolves the conflict.
     *
     * @param <K> the type of map keys
     * @param <V> the type of map values
     * @param <M> the type of the resulting map
     * @param <E> the exception type that {@code keyMapper} may throw
     * @param <E2> the exception type that {@code valueMapper} may throw
     * @param keyMapper function to derive the map key from each element
     * @param valueMapper function to derive the map value from each element
     * @param mergeFunction function to resolve collisions between values with the same key
     * @param mapFactory supplier that creates a new, empty map of the desired type
     * @return a map containing the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction}, or
     *         {@code mapFactory} is {@code null}.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if {@code keyMapper} throws
     * @throws E2 if {@code valueMapper} throws
     */
    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.ByteFunction<? extends K, E> keyMapper,
            final Throwables.ByteFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");
            byte next = 0;

            while (elements.hasNext()) {
                next = elements.nextByte();
                Collectors.merge(result, keyMapper.apply(next), valueMapper.apply(next), mergeFunction);
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Groups the elements of this stream by a key extracted by {@code keyMapper}, applies a
     * downstream collector to each group, and closes the stream.
     *
     * <p>A {@code null} key is allowed when the map created by {@code mapFactory} permits it.
     *
     * @param <K> the type of map keys
     * @param <D> the type of downstream reduction result
     * @param <M> the type of the resulting map
     * @param <E> the exception type that {@code keyMapper} may throw
     * @param keyMapper function to classify each element into a group key
     * @param downstream collector for aggregating elements within each group
     * @param mapFactory supplier that creates a new, empty map of the desired type
     * @return a map from group key to downstream collection result
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream} or {@code mapFactory} is {@code null}.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if {@code keyMapper} throws
     */
    @Override
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.ByteFunction<? extends K, E> keyMapper,
            final Collector<? super Byte, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Byte> downstreamAccumulator = (BiConsumer<Object, ? super Byte>) downstream.accumulator();
            final boolean identityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = identityFinish ? null : (Function<Object, D>) downstream.finisher();

            final Map<K, Object> intermediate = (Map<K, Object>) result;

            K key = null;
            Object v = null;
            byte next = 0;

            while (elements.hasNext()) {
                next = elements.nextByte();
                // deep review 2026-11-30 (round 12, D1): a null key is an ordinary key, as in Seq.groupTo.
                key = keyMapper.apply(next);

                if ((v = intermediate.get(key)) == null) {
                    v = downstreamSupplier.get();
                    intermediate.put(key, v);
                }

                downstreamAccumulator.accept(v, next);
            }

            // A non-identity collector whose finisher() returned null must fail when applied (NPE), not silently
            // return the raw containers: test the characteristic, not the finisher reference.
            if (!identityFinish) {
                final BiFunction<? super K, Object, Object> function = (k, v1) -> downstreamFinisher.apply(v1);

                Collectors.replaceAll(intermediate, function);
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a reduction on the elements of this stream using the provided identity value
     * and an associative accumulation function, and returns the reduced value. Closes the stream.
     *
     * @param identity the identity value for the accumulating function
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return the result of the reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public byte reduce(final byte identity, final ByteBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            byte result = identity;

            while (elements.hasNext()) {
                result = accumulator.applyAsByte(result, elements.nextByte());
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a reduction on the elements of this stream using an associative accumulation
     * function, returning an {@code OptionalByte} describing the result, or an empty optional
     * if the stream is empty. Closes the stream.
     *
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return an {@code OptionalByte} with the reduction result, or empty if stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public OptionalByte reduce(final ByteBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (!elements.hasNext()) {
                return OptionalByte.empty();
            }

            byte result = elements.nextByte();

            while (elements.hasNext()) {
                result = accumulator.applyAsByte(result, elements.nextByte());
            }

            return OptionalByte.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a mutable reduction on the elements of this stream and closes the stream.
     * The {@code combiner} is provided for API compatibility but is not used in sequential execution.
     *
     * @param <R> the type of the mutable result container
     * @param supplier a function that creates a new result container
     * @param accumulator a function that folds an element into the result container
     * @param combiner a function that combines two result containers (used in parallel)
     * @return the populated result container
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, or {@code combiner} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null} (checked once per container, also for an
     *         empty stream; the stream is closed).
     */
    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjByteConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(accumulator, cs.accumulator);
        checkArgNotNull(combiner, cs.combiner);

        try {
            final R result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                accumulator.accept(result, elements.nextByte());
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the minimum element of this stream, or an empty optional if the stream is empty.
     * If the stream is already sorted, the first element is returned directly; otherwise a
     * linear scan is performed. Closes the stream.
     *
     * @return an {@code OptionalByte} containing the minimum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalByte min() throws IllegalStateException {
        assertNotClosed();

        try {
            if (!elements.hasNext()) {
                return OptionalByte.empty();
            } else if (isSorted()) {
                return OptionalByte.of(elements.nextByte());
            }

            byte candidate = elements.nextByte();
            byte next = 0;

            while (elements.hasNext()) {
                next = elements.nextByte();

                if (next < candidate) {
                    candidate = next;
                }
            }

            return OptionalByte.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the maximum element of this stream, or an empty optional if the stream is empty.
     * If the stream is already sorted, the last element is returned by exhausting the iterator;
     * otherwise a linear scan is performed. Closes the stream.
     *
     * @return an {@code OptionalByte} containing the maximum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalByte max() throws IllegalStateException {
        assertNotClosed();

        try {
            if (!elements.hasNext()) {
                return OptionalByte.empty();
            } else if (isSorted()) {
                byte next = 0;

                while (elements.hasNext()) {
                    next = elements.nextByte();
                }

                return OptionalByte.of(next);
            }

            byte candidate = elements.nextByte();
            byte next = 0;

            while (elements.hasNext()) {
                next = elements.nextByte();

                if (next > candidate) {
                    candidate = next;
                }
            }

            return OptionalByte.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the k-th largest element of this stream, or an empty optional if the stream
     * contains fewer than {@code k} elements. The iterator is fully consumed. Closes the stream.
     *
     * @param k the rank of the desired element (1 = largest); must be positive
     * @return an {@code OptionalByte} containing the k-th largest element, or empty if not enough elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is less than 1.
     */
    @Override
    public OptionalByte kthLargest(final int k) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(k, cs.k);

        if (k == 1) {
            return max();
        }

        try {
            // Above the histogram's payload size, even sorted input needs less storage in the fixed 256-bin path below.
            if (isSorted() && k <= 256 * Long.BYTES) {
                // For sorted ascending, kthLargest = (k-1)th from the end.
                // Use a ring buffer of size k while draining the iterator.
                byte[] window = null;
                int idx = 0;
                int size = 0;
                while (elements.hasNext()) {
                    final byte v = elements.nextByte();
                    if (window == null) {
                        window = new byte[Math.min(k, 16)];
                    }
                    if (size < k) {
                        if (size == window.length) {
                            // deep review 2026-11-30 G45: k <= 2048 on this path (and size < k), so the doubled length neither
                            // overflows nor stalls; the overflow clamp and its OutOfMemoryError branch were unreachable here.
                            window = java.util.Arrays.copyOf(window, Math.min(k, window.length << 1));
                        }

                        window[size++] = v;
                    } else {
                        window[idx] = v;

                        // Wrap with a compare instead of a per-element integer division ('%' by a non-constant k).
                        if (++idx == k) {
                            idx = 0;
                        }
                    }
                }
                if (size < k) {
                    return OptionalByte.empty();
                }
                return OptionalByte.of(window[idx]);
            }

            if (!elements.hasNext()) {
                return OptionalByte.empty();
            }

            // A byte has only 256 values: count each value, then walk down from the largest one.
            // O(n) with no boxing, instead of a boxed priority queue of up to k elements.
            final long[] counts = new long[256];

            do {
                counts[elements.nextByte() - Byte.MIN_VALUE]++;
            } while (elements.hasNext());

            long remaining = k;

            for (int slot = counts.length - 1; slot >= 0; slot--) {
                remaining -= counts[slot];

                if (remaining <= 0) {
                    return OptionalByte.of((byte) (slot + Byte.MIN_VALUE));
                }
            }

            return OptionalByte.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the exact sum of all elements in this stream as an {@code int}, using wrap-safe
     * accumulation so intermediate partial sums outside the {@code int} or {@code long} range do not
     * fail prematurely. Returns 0 if the stream is empty. Closes the stream.
     *
     * @return the sum of all elements
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the final sum overflows an {@code int}
     */
    @Override
    public int sum() throws IllegalStateException, ArithmeticException {
        assertNotClosed();

        try {
            long sum = 0;
            long carry = 0; // number of times 'sum' wrapped, in units of 2^64 (signed)

            while (elements.hasNext()) {
                // An iterator-backed stream can hold more than 2^56 elements, so the long accumulator itself can wrap.
                // Math.addExact threw "long overflow" as soon as a PARTIAL sum left the long range,
                // even when the exact total fits the documented int. Same wrap-safe accumulation as average(): detect the
                // wrap with the addExact bit test (no exception, no allocation per element) and count it, so the exact
                // total is carry * 2^64 + sum and the documented ArithmeticException is thrown only for a total outside
                // the int range.
                final byte value = elements.nextByte();
                final long r = sum + value;

                if (((sum ^ r) & (value ^ r)) < 0) {
                    carry += value < 0 ? -1 : 1;
                }

                sum = r;
            }

            if (carry != 0) {
                // The exact total carry * 2^64 + sum (with sum in the long range) is at least 2^63 in magnitude, so it
                // cannot fit an int; same message as Math.toIntExact below. Reaching this branch takes more than
                // 2^56 elements, which no unit test can afford (see PrimitiveStreamsReview20260925Test).
                throw new ArithmeticException("integer overflow");
            }

            return Numbers.toIntExact(sum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the arithmetic mean of the elements in this stream as an {@code OptionalDouble}, or an empty
     * {@code OptionalDouble} if the stream is empty. The underlying iterator is fully consumed. Closes the stream.
     *
     * <p>The elements are summed exactly: the {@code long} accumulator's wraps are counted, so the total
     * {@code carry * 2^64 + sum} cannot overflow however many elements there are (a wrap needs more than about
     * 2^56 {@code byte} elements). The exact total is then converted to {@code double} and divided by the element count.</p>
     *
     * @return an {@code OptionalDouble} containing the average, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalDouble average() throws IllegalStateException {
        assertNotClosed();

        try {
            if (!elements.hasNext()) {
                return OptionalDouble.empty();
            }

            long sum = 0;
            long carry = 0; // number of times 'sum' wrapped, in units of 2^64 (signed)
            long count = 0;

            do {
                // Detect a long wrap with Math.addExact's bit test (no exception, no allocation per element) and count it,
                // so the exact total is carry * 2^64 + sum. A try/catch around Math.addExact cannot be used: the
                // iterator itself may throw ArithmeticException.
                final byte value = elements.nextByte();
                final long r = sum + value;

                if (((sum ^ r) & (value ^ r)) < 0) {
                    carry += value < 0 ? -1 : 1;
                }

                sum = r;
                count++;
            } while (elements.hasNext());

            // Owner decision 2026-11-27 (do not change): keep this rounding - the exact BigInteger total rounded to double, then
            // divided. Routing this overflow path through StreamBase.exactMean (as IteratorLongStream.average() does) was
            // applied in review and rolled back on 2026-11-28; it changes the last bit of some overflowed results.
            // This method is kept identical in IteratorIntStream, IteratorShortStream, IteratorCharStream and IteratorByteStream.
            if (carry == 0) {
                return OptionalDouble.of(((double) sum) / count);
            }

            return OptionalDouble.of(BigInteger.valueOf(carry).shiftLeft(64).add(BigInteger.valueOf(sum)).doubleValue() / count);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the count of elements in this stream and closes the stream.
     * The underlying iterator is fully consumed to determine the count.
     *
     * @return the number of elements in this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public long count() throws IllegalStateException {
        assertNotClosed();

        try {
            return elements.count();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns a {@code ByteSummaryStatistics} describing various summary data about the
     * elements of this stream (count, sum, min, max, average), then closes the stream.
     *
     * @return a {@code ByteSummaryStatistics} for all elements in this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public ByteSummaryStatistics summaryStatistics() throws IllegalStateException {
        assertNotClosed();

        try {
            final ByteSummaryStatistics result = new ByteSummaryStatistics();

            while (elements.hasNext()) {
                result.accept(elements.nextByte());
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns {@code true} if any element of this stream matches the provided predicate.
     * Short-circuits on the first match. Closes the stream after evaluation.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return {@code true} if at least one element matches, {@code false} otherwise (including empty stream)
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.BytePredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextByte())) {
                    return true;
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return false;
    }

    /**
     * Returns {@code true} if all elements of this stream match the provided predicate.
     * Short-circuits on the first non-match. Returns {@code true} for empty streams.
     * Closes the stream after evaluation.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return {@code true} if all elements match (or the stream is empty), {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean allMatch(final Throwables.BytePredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (!predicate.test(elements.nextByte())) {
                    return false;
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return true;
    }

    /**
     * Returns {@code true} if no element of this stream matches the provided predicate.
     * Short-circuits on the first match. Returns {@code true} for empty streams.
     * Closes the stream after evaluation.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return {@code true} if no elements match (or the stream is empty), {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.BytePredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextByte())) {
                    return false;
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return true;
    }

    /**
     * Returns the first element matching the given predicate as an {@code OptionalByte},
     * or an empty optional if no match is found. Short-circuits on the first match.
     * Closes the stream after evaluation.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return an {@code OptionalByte} with the first matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> OptionalByte findFirst(final Throwables.BytePredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                final byte element = elements.nextByte();

                if (predicate.test(element)) {
                    return OptionalByte.of(element);
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return OptionalByte.empty();
    }

    /**
     * Returns the last element matching the given predicate as an {@code OptionalByte},
     * or an empty optional if no match is found. The entire stream must be consumed to
     * find the last match. Closes the stream after evaluation.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return an {@code OptionalByte} with the last matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> OptionalByte findLast(final Throwables.BytePredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            boolean hasResult = false;
            byte element = 0;
            byte result = 0;

            while (elements.hasNext()) {
                element = elements.nextByte();

                if (predicate.test(element)) {
                    result = element;
                    hasResult = true;
                }
            }

            return hasResult ? OptionalByte.of(result) : OptionalByte.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an {@code IntStream} that contains the same elements as this stream,
     * with each byte value widened to an {@code int}. The resulting stream preserves
     * the sorted order of the original if applicable.
     *
     * @return an {@code IntStream} consisting of the elements of this stream widened to {@code int}
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public IntStream asIntStream() throws IllegalStateException {
        assertNotClosed();

        return newStream(new IntIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return elements.nextByte();
            }

            @Override
            public long count() {
                return elements.count();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return elements.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                elements.advance(n);
            }

            // deep review 2026-11-30 G45: widen the source's own bulk toArray() into one exactly sized int[] instead of
            // growing an IntList element by element and trimming it. This stage runs no callback, so the order of the
            // upstream side effects is unchanged.
            @Override
            public int[] toArray() {
                final byte[] a = elements.toArray();
                final int len = a.length;

                if (len == 0) {
                    return N.EMPTY_INT_ARRAY;
                }

                final int[] ret = new int[len];

                for (int i = 0; i < len; i++) {
                    ret[i] = a[i];
                }

                return ret;
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
            }
        }, isSorted());
    }

    /**
     * Returns the underlying {@code ByteIteratorEx} for this stream. This is an internal
     * method used by the stream implementation to access the wrapped iterator directly.
     *
     * @return the underlying {@code ByteIteratorEx}
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    ByteIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return elements;
    }

    /**
     * Returns a stream with the same elements as this stream if it is non-empty; otherwise the supplier is invoked
     * and a stream of the supplied stream's elements is returned.
     * The supplier is not invoked until the stream is consumed. Closes any produced stream on close.
     *
     * @param supplier a supplier of a substitute {@code ByteStream} to use when this stream is empty
     * @return a stream of this stream's elements if non-empty, or of the elements of the stream produced by the supplier
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    @Override
    public ByteStream appendIfEmpty(final Supplier<? extends ByteStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        final MappedStreamHolder holder = new MappedStreamHolder();

        final ByteIteratorEx appendIter = new ByteIteratorEx() { //NOSONAR
            private ByteIteratorEx iter;
            private Throwable initFailure;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis. Only init() asks the holder, which guards adopting the supplied stream.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    iter = ByteIteratorEx.empty();
                    return false;
                }

                if (iter == null) {
                    init();
                }

                return !closed && iter.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (closed) {
                    iter = ByteIteratorEx.empty();
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    iter = ByteIteratorEx.empty();
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.nextByte();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                if (closed) {
                    return true;
                }

                if (iter == null) {
                    init();
                }

                return closed || iter.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || closed) {
                    return;
                }

                if (iter == null) {
                    init();
                }

                if (!closed) {
                    iter.advance(n);
                }
            }

            // deep review 2026-11-30 (round 8, T-2): as advance(n), as IteratorStream.appendIfEmpty (round 7, step): the
            // skip of the iterator read (the upstream, or the supplied stream's) - its resumable skip, or its own
            // advance(n) as before if it has one and no resumable one (see ObjIteratorEx.skipKind). iterKind: 0 until
            // looked up; iter does not change once it is set (but to the empty iterator after a close, see above).
            private int iterKind = 0;

            @Override
            void advanceResumably(final long n, final long[] left) {
                if (n <= 0 || closed) {
                    return;
                }

                if (iter == null) {
                    left[0] = n; // a failing initialization skipped nothing
                    init();
                }

                if (closed) {
                    return;
                }

                final ByteIteratorEx it = iter;

                if (iterKind == 0) {
                    iterKind = ObjIteratorEx.skipKind(it);
                }

                if (iterKind == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                    ObjIteratorEx.advanceAsBefore(it, n, left);
                } else {
                    it.advanceResumably(n, left);
                }
            }

            @Override
            public long count() {
                if (closed) {
                    iter = ByteIteratorEx.empty();
                    return 0;
                }

                if (iter == null) {
                    init();
                }

                return closed ? 0 : iter.count();
            }

            @Override
            public byte[] toArray() {
                if (closed) {
                    iter = ByteIteratorEx.empty();
                    return N.EMPTY_BYTE_ARRAY;
                }

                if (iter == null) {
                    init();
                }

                return closed ? N.EMPTY_BYTE_ARRAY : iter.toArray();
            }

            @Override
            public ByteList toList() {
                if (closed) {
                    iter = ByteIteratorEx.empty();
                    return new ByteList();
                }

                if (iter == null) {
                    init();
                }

                return closed ? new ByteList() : iter.toList();
            }

            private void init() {
                if (iter == null) {
                    if (initFailure != null) {
                        throw rethrowCachedFailure(initFailure);
                    }

                    // Check closed state before probing upstream so closing an unconsumed stream never polls closed resources.
                    if (holder.isClosed()) {
                        iter = ByteIteratorEx.empty();
                        return;
                    }

                    final boolean nonEmpty = elements.hasNext();

                    // deep review 2026-11-30 G45 (as Seq.appendIfEmpty): an upstream callback may have re-entered this iterator
                    // during that probe and initialized it already. Keep that result, so the supplier is still invoked at
                    // most once and the fallback it supplied is not replaced (and left unclosed) by a second one.
                    if (iter != null) {
                        return;
                    } else if (initFailure != null) {
                        throw rethrowCachedFailure(initFailure);
                    }

                    // The probe may also have closed this stream (as ifEmpty() checks): the supplier is not asked for a
                    // fallback that could only be closed again at once.
                    if (holder.isClosed()) {
                        iter = ByteIteratorEx.empty();
                    } else if (nonEmpty) {
                        iter = elements;
                    } else {
                        // Pre-assign so a supplier that re-enters this iterator sees it empty; the supplier is invoked at most once.
                        iter = ByteIteratorEx.empty();
                        @SuppressWarnings("resource")
                        ByteStream s = null;
                        final ByteIteratorEx suppliedIter;
                        try {
                            s = supplier.get();

                            if (s == null || holder.isClosed()) {
                                suppliedIter = ByteIteratorEx.empty(); // a null result appends nothing, like defer
                            } else {
                                suppliedIter = s.iteratorEx();

                                if (suppliedIter == this) {
                                    s = null;
                                    throw new IllegalStateException("Stream supplier returned the appendIfEmpty stream itself");
                                }
                            }
                        } catch (final Throwable e) {
                            // Cache the failure and rethrow it on every later call, as defer does: keeping the pre-assigned empty
                            // iterator would make a failed append indistinguishable from a successfully empty stream.
                            iter = null;
                            initFailure = e;
                            closeOpenedSource(s, e);
                            throw e;
                        }

                        if (holder.adoptOrClose(s)) {
                            iter = suppliedIter;
                        }
                    }
                }
            }

            @Override
            public void closeResource() {
                closed = true;
            }
        };

        // Child first, as the other appendIfEmpty implementations and flatMap: the supplied stream is closed before the
        // upstream onClose handlers (review 2026-11-27).
        return newStream(appendIter, false, mergeCloseHandlers(() -> {
            appendIter.closeResource();
            holder.close();
        }, closeHandlers(), true));
    }

    /**
     * Executes the given action if this stream is empty, then returns a stream with the same
     * elements as this stream. The action is invoked at most once, lazily when the returned
     * stream is consumed.
     *
     * @param action the action to run if this stream has no elements
     * @return a stream equivalent to this stream, with the side-effect action attached if empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public ByteStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        final ByteIteratorEx resultIter = new ByteIteratorEx() { //NOSONAR
            private ByteIteratorEx iter;
            private boolean closed = false;
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                if (iter == null) {
                    init();
                }

                return !closed && iter.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.nextByte();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                if (closed) {
                    return true;
                }

                if (iter == null) {
                    init();
                }

                return closed || iter.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || closed) {
                    return;
                }

                if (iter == null) {
                    init();
                }

                if (!closed) {
                    iter.advance(n);
                }
            }

            // deep review 2026-11-30 (round 8, T-2): as advance(n), as IteratorStream.ifEmpty (round 7, step): the
            // upstream's own skip - its resumable skip, or its own advance(n) as before if it has one and no resumable one
            // (see ObjIteratorEx.skipKind). iterKind: 0 until looked up.
            private int iterKind = 0;

            @Override
            void advanceResumably(final long n, final long[] left) {
                if (n <= 0 || closed) {
                    return;
                }

                if (iter == null) {
                    left[0] = n; // a failing first look at the upstream skipped nothing
                    init();
                }

                if (closed) {
                    return;
                }

                final ByteIteratorEx it = iter;

                if (iterKind == 0) {
                    iterKind = ObjIteratorEx.skipKind(it);
                }

                if (iterKind == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                    ObjIteratorEx.advanceAsBefore(it, n, left);
                } else {
                    it.advanceResumably(n, left);
                }
            }

            @Override
            public long count() {
                if (closed) {
                    return 0;
                }

                if (iter == null) {
                    init();
                }

                return closed ? 0 : iter.count();
            }

            @Override
            public byte[] toArray() {
                if (closed) {
                    return N.EMPTY_BYTE_ARRAY;
                }

                if (iter == null) {
                    init();
                }

                return closed ? N.EMPTY_BYTE_ARRAY : iter.toArray();
            }

            @Override
            public ByteList toList() {
                if (closed) {
                    return new ByteList();
                }

                if (iter == null) {
                    init();
                }

                return closed ? new ByteList() : iter.toList();
            }

            private void init() {
                if (iter == null) {
                    if (closed || closeRequested) {
                        closed = true;
                        iter = ByteIteratorEx.empty();
                        return;
                    }

                    final boolean empty = !elements.hasNext();

                    if (closed || closeRequested) {
                        closed = true;
                        iter = ByteIteratorEx.empty();
                        return;
                    }

                    iter = empty ? ByteIteratorEx.empty() : elements;

                    if (empty) {
                        action.run();
                    }
                }
            }

            @Override
            public void closeResource() {
                closed = true;
                closeRequested = true;
            }
        };

        return newStream(resultIter, isSorted(), mergeCloseHandlers(resultIter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    /**
     * Creates a parallel version of this stream using the given thread pool configuration.
     * Returns a {@link ParallelIteratorByteStream} wrapping the same iterator.
     *
     * @param maxThreadNum the maximum number of threads to use for parallel execution
     * @param splitStrategy the strategy for splitting work across threads
     * @param asyncExecutor the executor to use for parallel tasks
     * @param cancelUncompletedThreads whether a short-circuiting terminal operation should try to cancel the workers that are
     *        still running
     * @return a parallel {@code ByteStream} wrapping the same iterator
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected ByteStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelIteratorByteStream(elements, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    /**
     * Returns {@code true} if the underlying iterator has no more elements.
     *
     * @return {@code true} if the stream is empty, {@code false} otherwise
     */
    @Override
    protected boolean isEmpty() {
        return !elements.hasNext();
    }
}
