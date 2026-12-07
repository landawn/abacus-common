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
import java.util.Arrays;
import java.util.BitSet;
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
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.CharSummaryStatistics;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.CharBinaryOperator;
import com.landawn.abacus.util.function.CharConsumer;
import com.landawn.abacus.util.function.CharFunction;
import com.landawn.abacus.util.function.CharPredicate;
import com.landawn.abacus.util.function.CharToIntFunction;
import com.landawn.abacus.util.function.CharUnaryOperator;
import com.landawn.abacus.util.function.ObjCharConsumer;

/**
 * An iterator-based implementation of CharStream that processes char elements sequentially.
 * This class serves as the default sequential stream implementation for char values,
 * wrapping a CharIterator to provide stream operations.
 *
 * <p>This is an internal implementation class. Users should create streams through
 * the public CharStream factory methods rather than instantiating this class directly.
 *
 * @see CharStream
 * @see CharIteratorEx
 */
class IteratorCharStream extends AbstractCharStream {

    // deep review 2026-11-30 G42 (stop-flag standard): a scan loop that runs without emitting (flatmap, flatmapToObj)
    // reads its volatile closeRequested flag once per SCAN_CLOSE_CHECK_MASK + 1 consecutive source pulls.
    // The plain closed flag it reads on every pull may be read only once for the whole loop by the JIT once the source
    // and the callback are inlined, so a close() from another thread (the consumer of a downstream buffered(), say) was
    // never seen by a producer scanning an endless source. Counting in a local keeps the per-element path free of
    // volatile reads. flatMapArray is left with its plain flag: every form of this check slowed its scan loop measurably.
    private static final int SCAN_CLOSE_CHECK_MASK = 1023;
    /** The backing iterator supplying this stream's elements; it is consumed lazily as the stream is traversed. */
    final CharIteratorEx elements;

    //    OptionalChar head;
    //    CharStream tail;

    //    CharStream head2;
    //    OptionalChar tail2;

    /**
     * Constructs an IteratorCharStream from a CharIterator.
     * Creates an unsorted stream with no close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iterator = CharIterator.of('a', 'b', 'c', 'd', 'e');
     * IteratorCharStream stream = new IteratorCharStream(iterator);
     * stream.forEach(System.out::println);   // prints a, b, c, d, e
     * }</pre>
     *
     * @param values the char iterator to wrap as a stream; must not be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorCharStream(final CharIterator values) {
        this(values, null);
    }

    /**
     * Constructs an IteratorCharStream from a CharIterator with close handlers.
     * Creates an unsorted stream that will execute the provided close handlers when closed.
     * The close handlers are invoked in order when the stream's close() method is called,
     * ensuring proper resource cleanup.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iterator = CharIterator.of('a', 'b', 'c', 'd', 'e');
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * IteratorCharStream stream = new IteratorCharStream(iterator, closeHandlers);
     * try {
     *     stream.forEach(System.out::println);
     * } finally {
     *     stream.close();   // invokes all close handlers
     * }
     * }</pre>
     *
     * @param values the char iterator to wrap as a stream; must not be {@code null}
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorCharStream(final CharIterator values, final Collection<LocalRunnable> closeHandlers) {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an IteratorCharStream from a CharIterator with sorting and close handlers.
     * This is the primary constructor that all other constructors delegate to. The sorted flag
     * allows optimization of operations like min(), max(), and distinct() when elements are
     * known to be in natural ascending order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a sorted stream with close handlers
     * CharIterator sortedIterator = CharIterator.of('a', 'b', 'c', 'd', 'e');
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Cleanup complete")));
     *
     * IteratorCharStream stream = new IteratorCharStream(sortedIterator, true, closeHandlers);
     * try {
     *     OptionalChar min = stream.min();          // returns the first element (optimized for sorted input)
     *     System.out.println("Min: " + min.get());  // prints Min: a
     * } finally {
     *     stream.close();
     * }
     * }</pre>
     *
     * @param values the char iterator to wrap as a stream; must not be {@code null}
     * @param sorted {@code true} if the elements are already sorted in natural order, {@code false} otherwise
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorCharStream(final CharIterator values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, closeHandlers);

        checkArgNotNull(values, cs.values);

        elements = CharIteratorEx.of(values);
    }

    /**
     * Returns a stream consisting of elements of this stream that match the given predicate.
     * Lazily iterates the underlying iterator, advancing it only as the returned stream is consumed.
     *
     * @param predicate the non-interfering, stateless predicate to apply to each element
     * @return a new {@code CharStream} containing only matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public CharStream filter(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new CharIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private char next = 0;

            @Override
            public boolean hasNext() {
                if (!hasNext && elements.hasNext()) {
                    next = elements.nextChar();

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
                    next = elements.nextChar();

                    if (predicate.test(next)) {
                        hasNext = true;
                        return true;
                    }

                    if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorCharStream.this.isClosed()) {
                        return false;
                    }
                }

                return false;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

                return next;
            }

            // deep review 2026-11-30 G42: bulk count() with a loop of its own instead of the inherited loop over this
            // iterator's hasNext()/nextChar(), whose call sites are shared by every char iterator. Same source reads and
            // predicate calls in the same order; when the predicate throws, only the failing element has been consumed
            // beyond the ones already counted. (A toList() override was measured too: 1.2-1.5x, not distinguishable from
            // the noise of an unchanged control, so toList()/toArray() keep the inherited loop.)
            @Override
            public long count() {
                long result = 0;

                if (hasNext) {
                    hasNext = false;
                    result++;
                }

                while (elements.hasNext()) {
                    if (predicate.test(elements.nextChar())) {
                        result++;
                    }
                }

                return result;
            }
        }, isSorted());
    }

    /**
     * Returns a stream consisting of elements from this stream while the given predicate holds.
     * Once an element fails the predicate, no further elements are included.
     * Lazily iterates the underlying iterator.
     *
     * @param predicate the non-interfering, stateless predicate to apply to each element
     * @return a new {@code CharStream} of elements from the start while {@code predicate} is satisfied
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public CharStream takeWhile(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new CharIteratorEx() { //NOSONAR
            private boolean hasMore = true;
            private boolean hasNext = false;
            private char next = 0;

            @Override
            public boolean hasNext() {
                if (!hasNext && hasMore && elements.hasNext()) {
                    next = elements.nextChar();

                    if (predicate.test(next)) {
                        hasNext = true;
                    } else {
                        hasMore = false;
                    }
                }

                return hasNext;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

                return next;
            }

            // deep review 2026-11-30 G42: bulk count()/toList() (and toArray(), which is built on toList()) with a loop of
            // their own, as in filter(..) above: the same source reads and predicate calls in the same order, and the
            // element that fails the predicate is consumed as before.
            @Override
            public long count() {
                long result = 0;

                if (hasNext) {
                    hasNext = false;
                    result++;
                }

                while (hasMore && elements.hasNext()) {
                    if (predicate.test(elements.nextChar())) {
                        result++;
                    } else {
                        hasMore = false;
                    }
                }

                return result;
            }

            @Override
            public CharList toList() {
                final CharList result = new CharList();

                if (hasNext) {
                    hasNext = false;
                    result.add(next);
                }

                while (hasMore && elements.hasNext()) {
                    final char e = elements.nextChar();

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
     * Returns a stream that skips elements from the start of this stream while the given predicate holds,
     * then includes all remaining elements. Lazily iterates the underlying iterator.
     *
     * @param predicate the non-interfering, stateless predicate to apply to each element
     * @return a new {@code CharStream} with leading elements dropped while {@code predicate} holds
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public CharStream dropWhile(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new CharIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private char next = 0;
            private boolean dropped = false;

            @Override
            public boolean hasNext() {
                if (!dropped) {
                    int fruitless = 0;

                    while (elements.hasNext()) {
                        next = elements.nextChar();

                        if (!predicate.test(next)) {
                            hasNext = true;
                            break;
                        }

                        // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a
                        // reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else
                        // stops it.
                        if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorCharStream.this.isClosed()) {
                            return false;
                        }
                    }

                    dropped = true;
                    return hasNext;
                }

                return hasNext || elements.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (!dropped && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (hasNext) {
                    hasNext = false;
                    return next;
                }

                return elements.nextChar();
            }

        }, isSorted());
    }

    /**
     * Returns a stream consisting of the results of applying the given function to the elements of this stream.
     * Lazily iterates the underlying iterator.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@code CharStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream map(final CharUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new CharIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                return mapper.applyAsChar(elements.nextChar());
            }

        }, false);
    }

    /**
     * Returns an {@code IntStream} consisting of the results of applying the given function to the elements of this stream.
     * Lazily iterates the underlying iterator.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@code IntStream} of mapped int values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream mapToInt(final CharToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new IntIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return mapper.applyAsInt(elements.nextChar());
            }

        }, false);
    }

    /**
     * Returns a {@code Stream} consisting of the results of applying the given function to the elements of this stream.
     * Lazily iterates the underlying iterator.
     *
     * @param <T> the type of elements of the new stream
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@code Stream<T>} of mapped object values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> mapToObj(final CharFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                return mapper.apply(elements.nextChar());
            }

        }, false, null);
    }

    /**
     * Returns a stream consisting of the results of replacing each element of this stream
     * with the contents of a mapped stream. Lazily iterates the underlying iterator;
     * each mapped stream is closed after its contents are consumed. {@code null} mapped streams are treated as empty.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a {@code CharStream}
     * @return a new {@code CharStream} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream flatMap(final CharFunction<? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final CharIteratorEx iter = new CharIteratorEx() {
            private CharIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G36: set by closeResource() so an iterator obtained before close() stops instead of
            // emitting the rest of the current (already closed) mapped stream, as flatMapArray/flatmap do. A plain field
            // (no per-element volatile read): a close() from another thread is seen on a best-effort basis, and cur stays
            // producer-owned (only hasNext() clears it), as SequentialMappedStreamHolder requires. Only hasNext() checks it:
            // an element hasNext() reported before close() is still returned by nextChar() (pinned by
            // StreamFlatMapCleanupReview20261009Test).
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
                        final CharStream s = mapper.apply(elements.nextChar());

                        // deep review 2026-11-30 (round 8, F-2): as IteratorStream.flatMap (round 5, S-1) and Seq.flatMap. The upstream
                        // itself would be drained and closed by its own flatMap stage (the result silently lost the elements read so far),
                        // and the returned stream itself - the stream whose iterator is this one - would make cur this iterator, so
                        // cur.hasNext() recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage
                        // must not close the stream it is part of.
                        if (s == IteratorCharStream.this || (s instanceof final IteratorCharStream mapped && mapped.elements == this)) {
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
            public char nextChar() throws NoSuchElementException {
                if ((cur == null || !cur.hasNext()) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.nextChar();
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
     * Returns a stream consisting of the results of replacing each element with the contents
     * of a mapped {@code Collection<Character>}. {@code null} or empty collections contribute no elements.
     * A {@code null} {@link Character} element inside a returned collection is emitted as {@code '\0'}.
     * Lazily iterates the underlying iterator.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a collection of chars
     * @return a new {@code CharStream} formed by concatenating the mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream flatmap(final CharFunction<? extends Collection<Character>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final CharIteratorEx iter = new CharIteratorEx() { //NOSONAR
            private Iterator<Character> cur = null;
            private boolean closed = false;
            // deep review 2026-11-30 G42: volatile copy of closed, read by the scan loop of hasNext() only and only once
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
                for (Iterator<Character> curIt = cur; curIt == null || !curIt.hasNext(); curIt = cur) {
                    // Release the exhausted collection even if querying the outer source fails.
                    cur = null;

                    // deep review 2026-11-30 G42 (hint S14): closed is re-checked after elements.hasNext() too (as distinct()
                    // does): an upstream callback may close this stream there, and no element is read after that.
                    if (closed || ((++scanned & SCAN_CLOSE_CHECK_MASK) == 0 && closeRequested) || !elements.hasNext() || closed) {
                        return false;
                    }

                    final char nextElement = elements.nextChar();

                    if (closed) {
                        return false;
                    }

                    final Collection<Character> c = mapper.apply(nextElement);

                    if (closed) {
                        return false;
                    }

                    final boolean nonEmpty = N.notEmpty(c);

                    // deep review 2026-11-30 G42 (hint S14): the mapped collection's isEmpty() and iterator() are user code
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
            public char nextChar() throws NoSuchElementException {
                Iterator<Character> c = cur;

                if (closed || ((c == null || !c.hasNext()) && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                c = cur;

                if (closed || c == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final Character v = c.next();
                return v == null ? (char) 0 : v;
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
     * Returns a stream formed by replacing each element of this stream with the contents
     * of a mapped {@code char[]} array. {@code null} or empty arrays contribute no elements.
     * Lazily iterates the underlying iterator.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a {@code char[]}
     * @return a new {@code CharStream} formed by concatenating the mapped arrays
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream flatMapArray(final CharFunction<char[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final CharIteratorEx iter = new CharIteratorEx() { //NOSONAR
            private char[] cur = null;
            private int len = 0;
            private int idx = 0;
            // Plain field so sequential traversal pays no volatile read per element; nextChar() captures cur locally before bounds checks.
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

                    // deep review 2026-11-30 G42: closed is re-checked after elements.hasNext() too (as distinct() and
                    // Seq.flatMapArray do): an upstream callback may close this stream there, and no element is read after that.
                    if (closed || !elements.hasNext() || closed) {
                        return false;
                    }

                    final char nextElement = elements.nextChar();

                    if (closed) {
                        return false;
                    }

                    final char[] mapped = mapper.apply(nextElement);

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
            public char nextChar() throws NoSuchElementException {
                if (closed || (idx >= len && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final char[] a = cur;
                final int i = idx;

                if (closed || a == null || i >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                idx = i + 1;
                final char ret = a[i];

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
     * Returns an {@code IntStream} formed by replacing each element of this stream with the contents
     * of a mapped {@code IntStream}. Lazily iterates the underlying iterator;
     * each mapped stream is closed after its contents are consumed. {@code null} mapped streams are treated as empty.
     *
     * @param mapper a non-interfering, stateless function mapping each element to an {@code IntStream}
     * @return a new {@code IntStream} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream flatMapToInt(final CharFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new IntIteratorEx() {
            private IntIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G36: stops this iterator after close(), as in flatMap(CharFunction) above.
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
                        final IntStream s = mapper.apply(elements.nextChar());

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
     * Returns a {@code Stream} formed by replacing each element of this stream with the contents
     * of a mapped {@code Stream<T>}. Lazily iterates the underlying iterator;
     * each mapped stream is closed after its contents are consumed. {@code null} mapped streams are treated as empty.
     *
     * @param <T> the type of elements in the resulting stream
     * @param mapper a non-interfering, stateless function mapping each element to a {@code Stream<T>}
     * @return a new {@code Stream<T>} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapToObj(final CharFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new SequentialFlatMapObjIterator<>() {
            private Iterator<? extends T> cur = null;
            private boolean hasMappedStream;

            @Override
            public boolean hasNext() {
                // deep review 2026-11-27 G36: stop after close() instead of emitting the rest of the current (already closed)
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
                        final Stream<? extends T> s = mapper.apply(elements.nextChar());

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
     * Returns a {@code Stream} formed by replacing each element of this stream with the contents
     * of a mapped {@code Collection<T>}. {@code null} or empty collections contribute no elements.
     * Lazily iterates the underlying iterator.
     *
     * @param <T> the type of elements in the resulting stream
     * @param mapper a non-interfering, stateless function mapping each element to a collection of objects
     * @return a new {@code Stream<T>} formed by concatenating the mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatmapToObj(final CharFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private Iterator<? extends T> cur = null;
            private boolean closed = false;
            // deep review 2026-11-30 G42: volatile copy of closed for the scan loop of hasNext() only, as in flatmap above.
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

                    // deep review 2026-11-30 G42 (hint S14): closed is re-checked after elements.hasNext() too (as distinct()
                    // does): an upstream callback may close this stream there, and no element is read after that.
                    if (closed || ((++scanned & SCAN_CLOSE_CHECK_MASK) == 0 && closeRequested) || !elements.hasNext() || closed) {
                        return false;
                    }

                    final char nextElement = elements.nextChar();

                    if (closed) {
                        return false;
                    }

                    final Collection<? extends T> c = mapper.apply(nextElement);

                    if (closed) {
                        return false;
                    }

                    final boolean nonEmpty = N.notEmpty(c);

                    // deep review 2026-11-30 G42 (hint S14): isEmpty()/iterator() of the mapped collection may close this
                    // stream, as in flatmap(CharFunction) above.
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
     * Returns a stream consisting of distinct elements of this stream.
     * If the stream is sorted, adjacent-element comparison is used (efficient O(n));
     * otherwise a bit set indexed by char value is used to track seen elements.
     * Lazily iterates the underlying iterator.
     *
     * @return a new {@code CharStream} containing only distinct elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public CharStream distinct() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            final CharIteratorEx iter = new CharIteratorEx() { //NOSONAR
                private boolean closed = false;
                private boolean hasNext = false;
                // Latched once the source reports no more elements, like the unsorted branch below: a source that
                // yields more elements later is not read again.
                private boolean exhausted = false;
                private char prev = 0;
                private char next = 0;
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

                            next = elements.nextChar();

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
                public char nextChar() throws NoSuchElementException {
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
            // A char has only 65536 possible values: a BitSet (at most 8 KB, grown only up to the largest char seen)
            // replaces a boxed HashSet, which costs a hash lookup and (for a char above 127) a Character allocation per
            // element, plus a node per distinct value.
            final CharIteratorEx iter = new CharIteratorEx() { //NOSONAR
                private BitSet seen;
                private boolean exhausted = false;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis.
                private boolean closed = false;
                private boolean hasNext = false;
                private char next = 0;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        hasNext = false;
                        seen = null;
                        return false;
                    }

                    if (!hasNext && !exhausted) {
                        BitSet s = seen;

                        while (elements.hasNext()) {
                            if (closed) {
                                seen = null;
                                return false;
                            }

                            final char ch = elements.nextChar();

                            if (closed) {
                                seen = null;
                                return false;
                            }

                            if (s == null) {
                                s = new BitSet();
                                seen = s;
                            }

                            if (!s.get(ch)) {
                                s.set(ch);
                                next = ch;

                                if (closed) {
                                    seen = null;
                                    return false;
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
                public char nextChar() throws NoSuchElementException {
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
     * Returns a stream consisting of at most {@code maxSize} elements from the start of this stream.
     * Lazily iterates the underlying iterator and stops after {@code maxSize} elements are pulled.
     *
     * @param maxSize the maximum number of elements the stream should contain; must be &gt;= 0
     * @return a new {@code CharStream} containing at most {@code maxSize} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code maxSize} is negative.
     */
    @Override
    public CharStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (maxSize == 0) {
            return newStream(CharIteratorEx.empty(), isSorted());
        }

        return newStream(new CharIteratorEx() { //NOSONAR
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                return cnt < maxSize && elements.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (cnt >= maxSize) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final char next = elements.nextChar();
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
            // this iterator read element by element, in this class's own loop (hasNext()/nextChar() are bound
            // statically), as super.advance(n) reads it. The loop has the shape of CharIteratorEx.advanceResumably's.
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
                            nextChar();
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

                        nextChar();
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
     * Returns a stream consisting of the remaining elements of this stream after discarding the first {@code n} elements.
     * The underlying iterator is advanced lazily when the returned stream is first consumed.
     *
     * @param n the number of leading elements to skip; must be &gt;= 0
     * @return a {@code CharStream} with the first {@code n} elements skipped (this stream if {@code n} is 0)
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @Override
    public CharStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        //    if (n == 0) {
        //        return newStream(elements, isSorted());
        //    }

        if (n == 0) {
            return this;
        }

        return newStream(new CharIteratorEx() { //NOSONAR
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
                            elements.nextChar();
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

                                if (IteratorCharStream.this.isClosed()) {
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
            public char nextChar() throws NoSuchElementException {
                if (remainingToSkip != 0) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                }

                return elements.nextChar();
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
            public char[] toArray() {
                skipElements();

                return remainingToSkip < 0 ? N.EMPTY_CHAR_ARRAY : elements.toArray();
            }

            @Override
            public CharList toList() {
                skipElements();

                return remainingToSkip < 0 ? new CharList() : elements.toList();
            }
        }, isSorted());
    }

    /**
     * Returns a stream that performs the given action on each element as it is consumed,
     * primarily for debugging purposes. Lazily iterates the underlying iterator.
     *
     * @param action a non-interfering action to perform on each element as it is pulled
     * @return a new {@code CharStream} that applies the action to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public CharStream onEach(final CharConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return newStream(new CharIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                final char next = elements.nextChar();

                action.accept(next);
                return next;
            }
        }, isSorted());
    }

    /**
     * Performs the given action on each element of this stream, in encounter order. Closes the stream.
     *
     * @param <E> the type of exception the action may throw
     * @param action a non-interfering action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws
     */
    @Override
    public <E extends Exception> void forEach(final Throwables.CharConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        try {
            while (elements.hasNext()) {
                action.accept(elements.nextChar());
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns all remaining elements of this stream as a {@code char[]}, optionally closing the stream.
     * This is an internal method used by stream infrastructure.
     *
     * @param closeStream if {@code true}, the stream is closed after the array is collected
     * @return a {@code char[]} containing all remaining elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected char[] toArray(final boolean closeStream) throws IllegalStateException {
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
     * Collects all elements of this stream into a {@code CharList} and closes the stream.
     *
     * @return a {@code CharList} containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public CharList toCharList() throws IllegalStateException {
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
     * Collects all elements of this stream into a {@code List<Character>} and closes the stream.
     *
     * @return a {@code List<Character>} containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public List<Character> toList() throws IllegalStateException {
        assertNotClosed();

        return toCollection(Suppliers.ofList());
    }

    /**
     * Collects all elements of this stream into a {@code Set<Character>} and closes the stream.
     *
     * @return a {@code Set<Character>} containing the distinct elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Set<Character> toSet() throws IllegalStateException {
        assertNotClosed();

        try {
            final Set<Character> result = Suppliers.<Character> ofSet().get();

            if (elements.hasNext()) {
                if (isSorted()) {
                    char prev = elements.nextChar();
                    result.add(prev);

                    while (elements.hasNext()) {
                        final char ch = elements.nextChar();

                        if (ch != prev) {
                            prev = ch;
                            result.add(ch);
                        }
                    }
                } else {
                    final BitSet seen = new BitSet();

                    do {
                        final char ch = elements.nextChar();

                        if (!seen.get(ch)) {
                            seen.set(ch);
                            result.add(ch);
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
     * Collects all elements of this stream into a collection created by the given supplier, then closes the stream.
     *
     * @param <C> the type of the resulting collection
     * @param supplier a function that returns a new, empty collection to populate
     * @return the collection populated with all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     */
    @Override
    public <C extends Collection<Character>> C toCollection(final Supplier<? extends C> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final C result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                result.add(elements.nextChar());
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    private static final int TO_MULTISET_HISTOGRAM_SPILL = 4096;

    /**
     * Collects all elements of this stream into a {@code Multiset<Character>} and closes the stream.
     * Elements with equal values will have their counts incremented accordingly.
     *
     * @return a {@code Multiset<Character>} representing element frequencies in this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Multiset<Character> toMultiset() throws IllegalStateException {
        assertNotClosed();

        try {
            if (!elements.hasNext()) {
                return N.newMultiset();
            }

            final Multiset<Character> result = N.newMultiset();

            if (isSorted()) {
                char runVal = elements.nextChar();
                int runLen = 1;

                while (elements.hasNext()) {
                    final char next = elements.nextChar();

                    if (next == runVal) {
                        if (runLen == Integer.MAX_VALUE) {
                            result.add(runVal, Integer.MAX_VALUE);
                            result.add(runVal);
                        } else {
                            runLen++;
                        }
                    } else {
                        result.add(runVal, runLen);
                        runVal = next;
                        runLen = 1;
                    }
                }

                result.add(runVal, runLen);
                return result;
            }

            for (int i = 0; i < TO_MULTISET_HISTOGRAM_SPILL; i++) {
                result.add(elements.nextChar());

                if (!elements.hasNext()) {
                    return result;
                }
            }

            // Spill remaining elements into a 65536-slot frequency table seeded from the prefix so small inputs avoid the
            // 256 KB array while large inputs avoid per-element boxing and hash lookups, preserving first-occurrence order.
            final char[] prefixKeys = new char[result.countOfDistinctElements()];
            final int[] counts = new int[65536];
            int prefixIdx = 0;

            for (final Multiset.Entry<Character> entry : result.entrySet()) {
                final char ch = entry.element();
                prefixKeys[prefixIdx++] = ch;
                counts[ch] = entry.count();
            }

            char[] firstOccurrenceOrder = new char[64];
            int distinctCount = 0;

            do {
                final char ch = elements.nextChar();

                if (counts[ch] == 0) {
                    if (distinctCount == firstOccurrenceOrder.length) {
                        firstOccurrenceOrder = Arrays.copyOf(firstOccurrenceOrder, Math.min(65536, distinctCount << 1));
                    }

                    firstOccurrenceOrder[distinctCount++] = ch;
                    counts[ch] = 1;
                } else if (counts[ch] == Integer.MAX_VALUE) {
                    result.setCount(ch, Integer.MAX_VALUE);
                    result.add(ch);
                } else {
                    counts[ch]++;
                }
            } while (elements.hasNext());

            for (int i = 0; i < prefixIdx; i++) {
                final char ch = prefixKeys[i];
                result.setCount(ch, counts[ch]);
            }

            for (int i = 0; i < distinctCount; i++) {
                final char ch = firstOccurrenceOrder[i];
                result.add(ch, counts[ch]);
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
     * Collects all elements of this stream into a {@code Multiset<Character>} created by the given supplier,
     * then closes the stream.
     *
     * @param supplier a function that returns a new, empty {@code Multiset} to populate
     * @return the {@code Multiset<Character>} populated with all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     */
    @Override
    public Multiset<Character> toMultiset(final Supplier<? extends Multiset<Character>> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final Multiset<Character> result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                result.add(elements.nextChar());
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
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}, with collision resolution via
     * {@code mergeFunction}. Closes the stream.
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
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.CharFunction<? extends K, E> keyMapper,
            final Throwables.CharFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");
            char next = 0;

            while (elements.hasNext()) {
                next = elements.nextChar();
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
     * Groups elements by {@code keyMapper}, applies a downstream collector to each group, and closes the stream.
     *
     * @param <K> the type of map keys
     * @param <D> the type of downstream reduction result
     * @param <M> the type of the resulting map
     * @param <E> the exception type that {@code keyMapper} may throw
     * @param keyMapper function to classify each element into a group key; a {@code null} key is allowed
     *        when the map created by {@code mapFactory} permits it
     * @param downstream collector for aggregating elements within each group
     * @param mapFactory supplier that creates a new, empty map of the desired type
     * @return a map from group key to downstream collection result
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream} or {@code mapFactory} is {@code null}.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if {@code keyMapper} throws
     */
    @Override
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.CharFunction<? extends K, E> keyMapper,
            final Collector<? super Character, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Character> downstreamAccumulator = (BiConsumer<Object, ? super Character>) downstream.accumulator();
            final boolean identityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = identityFinish ? null : (Function<Object, D>) downstream.finisher();

            final Map<K, Object> intermediate = (Map<K, Object>) result;
            K key = null;
            Object v = null;
            char next = 0;

            while (elements.hasNext()) {
                next = elements.nextChar();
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
     * and an associative accumulation function, and returns the reduced value.
     * Consumes the entire underlying iterator. Closes the stream.
     *
     * @param identity the identity value for the accumulating function
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return the result of the reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public char reduce(final char identity, final CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            char result = identity;

            while (elements.hasNext()) {
                result = accumulator.applyAsChar(result, elements.nextChar());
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
     * Performs a reduction on the elements of this stream using an associative accumulation function,
     * and returns an {@code OptionalChar} describing the reduced value, or empty if the stream is empty.
     * Consumes the entire underlying iterator. Closes the stream.
     *
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return an {@code OptionalChar} containing the result, or empty if the stream has no elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public OptionalChar reduce(final CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (!elements.hasNext()) {
                return OptionalChar.empty();
            }

            char result = elements.nextChar();

            while (elements.hasNext()) {
                result = accumulator.applyAsChar(result, elements.nextChar());
            }

            return OptionalChar.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a mutable reduction on the elements of this stream using the provided supplier,
     * accumulator, and combiner functions, and returns the resulting container.
     * Consumes the entire underlying iterator. Closes the stream.
     *
     * <pre>{@code
     * CharList list = CharStream.of('a', 'b', 'c').collect(CharList::new, CharList::add, CharList::addAll);
     * }</pre>
     *
     * @param <R> the type of the mutable result container
     * @param supplier a function that creates a new result container
     * @param accumulator a function that folds an element into the container
     * @param combiner a function that combines two partial containers (used in parallel; ignored here)
     * @return the populated result container
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, or {@code combiner} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null} (checked once per container, also for an
     *         empty stream; the stream is closed).
     */
    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjCharConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(accumulator, cs.accumulator);
        checkArgNotNull(combiner, cs.combiner);

        try {
            final R result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                accumulator.accept(result, elements.nextChar());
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
     * Returns the minimum element of this stream, or an empty {@code OptionalChar} if the stream is empty.
     * If the stream is sorted, the first element is returned without full iteration;
     * otherwise all elements are scanned. Closes the stream.
     *
     * @return an {@code OptionalChar} containing the minimum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalChar min() throws IllegalStateException {
        assertNotClosed();

        try {
            if (!elements.hasNext()) {
                return OptionalChar.empty();
            } else if (isSorted()) {
                return OptionalChar.of(elements.nextChar());
            }

            char candidate = elements.nextChar();
            char next = 0;

            while (elements.hasNext()) {
                next = elements.nextChar();

                if (next < candidate) {
                    candidate = next;
                }
            }

            return OptionalChar.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the maximum element of this stream, or an empty {@code OptionalChar} if the stream is empty.
     * If the stream is sorted, the entire iterator is consumed to reach the last element;
     * otherwise all elements are scanned. Closes the stream.
     *
     * @return an {@code OptionalChar} containing the maximum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalChar max() throws IllegalStateException {
        assertNotClosed();

        try {
            if (!elements.hasNext()) {
                return OptionalChar.empty();
            } else if (isSorted()) {
                char next = 0;

                while (elements.hasNext()) {
                    next = elements.nextChar();
                }

                return OptionalChar.of(next);
            }

            char candidate = elements.nextChar();
            char next = 0;

            while (elements.hasNext()) {
                next = elements.nextChar();

                if (next > candidate) {
                    candidate = next;
                }
            }

            return OptionalChar.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the k-th largest element of this stream (1-based), or an empty {@code OptionalChar}
     * if the stream contains fewer than {@code k} elements.
     * The underlying iterator is fully consumed. Closes the stream.
     *
     * @param k the 1-based rank of the desired largest element (e.g. 1 = largest, 2 = second largest)
     * @return an {@code OptionalChar} containing the k-th largest element, or empty if there are fewer than {@code k} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is not positive.
     */
    @Override
    public OptionalChar kthLargest(final int k) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(k, cs.k);

        // k == 1 is answered here, so the code below never sees k == 1 (its former k == 1 branch was dead).
        if (k == 1) {
            return max();
        }

        try {
            if (isSorted() && k <= 65536 * Long.BYTES / Character.BYTES) {
                // For sorted ascending, kthLargest = (k-1)th from the end.
                // Use a ring buffer of size k while draining the iterator. The bound keeps the ring (2 bytes per slot) no larger
                // than the 512 KB histogram that a larger k uses below.
                char[] window = null;
                int idx = 0;
                int size = 0;
                while (elements.hasNext()) {
                    final char v = elements.nextChar();
                    if (window == null) {
                        window = new char[Math.min(k, 16)];
                    }
                    if (size < k) {
                        if (size == window.length) {
                            // Same growth clamp as IteratorIntStream.kthLargest (review 2026-11-28).
                            final int newLength = (int) Math.min(Math.min(k, (long) window.length << 1), Integer.MAX_VALUE - 8);

                            if (newLength <= window.length) {
                                throw new OutOfMemoryError("Required array size too large");
                            }

                            window = Arrays.copyOf(window, newLength);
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
                    return OptionalChar.empty();
                }
                return OptionalChar.of(window[idx]);
            }

            if (!elements.hasNext()) {
                return OptionalChar.empty();
            }

            // Primitive min-heap of the k largest values seen so far: the r144 algorithm (a PriorityQueue of the k largest)
            // without boxing, so it is never slower than r144 and allocates O(min(k, n)). Its cost grows with log k, so for
            // k > KTH_LARGEST_HEAP_ONLY_K the first KTH_LARGEST_HISTOGRAM_SPILL elements go through the heap and the rest
            // is counted in a 65536-bin histogram (see kthLargestByHistogram). Thresholds from an A/B benchmark over
            // n = 100..1M and k = 1, 10, 257, 513, 1024, n/2: no measured case slower than r144.
            final char[][] heapHolder = { new char[Math.min(k, 16)] };
            final int size = offerLargest(elements, heapHolder, 0, k, k <= KTH_LARGEST_HEAP_ONLY_K ? Long.MAX_VALUE : KTH_LARGEST_HISTOGRAM_SPILL);

            if (!elements.hasNext()) {
                return size < k ? OptionalChar.empty() : OptionalChar.of(heapHolder[0][0]);
            }

            return kthLargestByHistogram(elements, heapHolder[0], size, k);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Above this {@code k}, {@link #kthLargest(int)} spills its heap to a histogram once
     * {@link #KTH_LARGEST_HISTOGRAM_SPILL} elements have been read; up to it the heap alone is faster.
     */
    private static final int KTH_LARGEST_HEAP_ONLY_K = 512;

    /**
     * Number of elements {@link #kthLargest(int)} offers to its heap before a large {@code k} switches to the
     * 65536-bin histogram (512 KB), so inputs up to this size never allocate the histogram.
     */
    private static final long KTH_LARGEST_HISTOGRAM_SPILL = 4096;

    /**
     * Offers up to {@code limit} further elements of {@code iter} to the min-heap {@code heapHolder[0]}, whose first
     * {@code size} slots hold the {@code k} largest values seen so far, and returns the new size. The heap array may be
     * replaced by a larger one. Kept out of {@link #kthLargest(int)} so this loop is compiled on its own profile.
     */
    private static int offerLargest(final CharIteratorEx iter, final char[][] heapHolder, int size, final int k, long limit) {
        char[] heap = heapHolder[0];
        final int half = k >>> 1;

        while (limit-- > 0 && iter.hasNext()) {
            final char v = iter.nextChar();

            if (size < k) {
                if (size == heap.length) {
                    // Same growth clamp as IteratorIntStream.kthLargest (review 2026-11-28).
                    final int newLength = (int) Math.min(Math.min(k, (long) heap.length << 1), Integer.MAX_VALUE - 8);

                    if (newLength <= heap.length) {
                        throw new OutOfMemoryError("Required array size too large");
                    }

                    heap = Arrays.copyOf(heap, newLength);
                }

                int i = size++;

                while (i > 0) {
                    final int parent = (i - 1) >>> 1;
                    final char pVal = heap[parent];

                    if (v >= pVal) {
                        break;
                    }

                    heap[i] = pVal;
                    i = parent;
                }

                heap[i] = v;
            } else if (v > heap[0]) {
                int i = 0;

                while (i < half) {
                    int child = (i << 1) + 1;
                    char cVal = heap[child];
                    final int right = child + 1;

                    if (right < k && heap[right] < cVal) {
                        child = right;
                        cVal = heap[right];
                    }

                    if (v <= cVal) {
                        break;
                    }

                    heap[i] = cVal;
                    i = child;
                }

                heap[i] = v;
            }
        }

        heapHolder[0] = heap;
        return size;
    }

    /**
     * Returns the {@code k}-th largest of the first {@code size} values of {@code heap} plus every remaining element of
     * {@code iter}, counted in a 65536-bin histogram. The heap holds the {@code k} largest values read so far, and
     * every value it rejected is not greater than any of the {@code k} retained ones (ties are rejected too), so
     * dropping it cannot change the k-th largest value.
     */
    private static OptionalChar kthLargestByHistogram(final CharIteratorEx iter, final char[] heap, final int size, final int k) {
        final long[] counts = new long[65536];

        for (int i = 0; i < size; i++) {
            counts[heap[i]]++;
        }

        while (iter.hasNext()) {
            counts[iter.nextChar()]++;
        }

        long remaining = k;

        for (int slot = counts.length - 1; slot >= 0; slot--) {
            remaining -= counts[slot];

            if (remaining <= 0) {
                return OptionalChar.of((char) slot);
            }
        }

        return OptionalChar.empty();
    }

    /**
     * Returns the sum of the char values (treated as unsigned integers) in this stream.
     * The underlying iterator is fully consumed. Closes the stream.
     *
     * @return the integer sum of all elements in this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the sum overflows an {@code int}
     */
    @Override
    public int sum() throws IllegalStateException, ArithmeticException {
        assertNotClosed();

        try {
            long sum = 0;
            long carry = 0; // number of times 'sum' wrapped, in units of 2^64 (char values are non-negative, so it only increments)

            while (elements.hasNext()) {
                // An iterator-backed stream can hold more than 2^47 elements, so the long accumulator itself can wrap.
                // Math.addExact threw "long overflow" as soon as a PARTIAL sum left the long range,
                // even when the exact total fits the documented int. Same wrap-safe accumulation as average(): detect the
                // wrap with the addExact bit test (no exception, no allocation per element) and count it, so the exact
                // total is carry * 2^64 + sum and the documented ArithmeticException is thrown only for a total outside
                // the int range.
                final char value = elements.nextChar();
                final long r = sum + value;

                if (((sum ^ r) & (value ^ r)) < 0) {
                    carry++;
                }

                sum = r;
            }

            if (carry != 0) {
                // The exact total carry * 2^64 + sum (with sum in the long range) is at least 2^63 in magnitude, so it
                // cannot fit an int; same message as Math.toIntExact below. Reaching this branch takes more than
                // 2^47 elements, which no unit test can afford (see PrimitiveStreamsReview20260925Test).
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
     * 2^47 {@code char} elements). The exact total is then converted to {@code double} and divided by the element count.</p>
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
                final char value = elements.nextChar();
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
     * Returns the number of elements in this stream.
     * The underlying iterator is fully consumed to count elements. Closes the stream.
     *
     * @return the element count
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
     * Returns a {@code CharSummaryStatistics} describing various aggregate values (count, sum, min, max, average)
     * of the elements in this stream. The underlying iterator is fully consumed. Closes the stream.
     *
     * @return a {@code CharSummaryStatistics} for this stream's elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public CharSummaryStatistics summaryStatistics() throws IllegalStateException {
        assertNotClosed();

        try {
            final CharSummaryStatistics result = new CharSummaryStatistics();

            while (elements.hasNext()) {
                result.accept(elements.nextChar());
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
     * Short-circuits as soon as a match is found. Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return {@code true} if any element matches, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextChar())) {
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
     * Returns {@code true} if all elements of this stream match the provided predicate,
     * or if the stream is empty. Short-circuits as soon as a non-matching element is found.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return {@code true} if all elements match (or the stream is empty), {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean allMatch(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (!predicate.test(elements.nextChar())) {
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
     * Returns {@code true} if no elements of this stream match the provided predicate,
     * or if the stream is empty. Short-circuits as soon as a matching element is found.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return {@code true} if no elements match (or the stream is empty), {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextChar())) {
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
     * Returns the first element that matches the given predicate as an {@code OptionalChar},
     * or empty if no element matches. Short-circuits as soon as a matching element is found.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return an {@code OptionalChar} containing the first matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> OptionalChar findFirst(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                final char element = elements.nextChar();

                if (predicate.test(element)) {
                    return OptionalChar.of(element);
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return OptionalChar.empty();
    }

    /**
     * Returns the last element that matches the given predicate as an {@code OptionalChar},
     * or empty if no element matches. The entire underlying iterator is consumed to find the last match.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return an {@code OptionalChar} containing the last matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> OptionalChar findLast(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            boolean hasResult = false;
            char element = 0;
            char result = 0;

            while (elements.hasNext()) {
                element = elements.nextChar();

                if (predicate.test(element)) {
                    result = element;
                    hasResult = true;
                }
            }

            return hasResult ? OptionalChar.of(result) : OptionalChar.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an {@code IntStream} consisting of the {@code int} values of the elements of this stream.
     * Each {@code char} element is widened to an {@code int} without sign-extension.
     * Lazily iterates the underlying iterator.
     *
     * @return an {@code IntStream} with the same elements widened to {@code int}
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
                return elements.nextChar();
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

            // deep review 2026-11-30 G42: widen the source's own bulk toArray() into one exactly sized int[] instead of
            // growing an IntList element by element and trimming it. This stage runs no callback, so the order of the
            // upstream side effects is unchanged.
            @Override
            public int[] toArray() {
                final char[] a = elements.toArray();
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
     * Returns the underlying {@code CharIteratorEx} for this stream.
     * This is an internal method used by stream infrastructure.
     *
     * @return the underlying {@code CharIteratorEx}
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    CharIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return elements;
    }

    /**
     * Returns a stream with the same elements as this stream if it is non-empty; otherwise the supplier is invoked
     * and a stream of the supplied stream's elements is returned.
     * The supplier is not invoked until the stream is consumed. Closes any produced stream on close.
     *
     * @param supplier a supplier of a substitute {@code CharStream} to use when this stream is empty
     * @return a stream of this stream's elements if non-empty, or of the elements of the stream produced by the supplier
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    @Override
    public CharStream appendIfEmpty(final Supplier<? extends CharStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        final MappedStreamHolder holder = new MappedStreamHolder();

        final CharIteratorEx appendIter = new CharIteratorEx() { //NOSONAR
            private CharIteratorEx iter;
            private Throwable initFailure;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis. Only init() asks the holder, which guards adopting the supplied stream.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    iter = CharIteratorEx.empty();
                    return false;
                }

                if (iter == null) {
                    init();
                }

                return !closed && iter.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (closed) {
                    iter = CharIteratorEx.empty();
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    iter = CharIteratorEx.empty();
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.nextChar();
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

                final CharIteratorEx it = iter;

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
                    iter = CharIteratorEx.empty();
                    return 0;
                }

                if (iter == null) {
                    init();
                }

                return closed ? 0 : iter.count();
            }

            @Override
            public char[] toArray() {
                if (closed) {
                    iter = CharIteratorEx.empty();
                    return N.EMPTY_CHAR_ARRAY;
                }

                if (iter == null) {
                    init();
                }

                return closed ? N.EMPTY_CHAR_ARRAY : iter.toArray();
            }

            @Override
            public CharList toList() {
                if (closed) {
                    iter = CharIteratorEx.empty();
                    return new CharList();
                }

                if (iter == null) {
                    init();
                }

                return closed ? new CharList() : iter.toList();
            }

            private void init() {
                if (iter == null) {
                    if (initFailure != null) {
                        throw rethrowCachedFailure(initFailure);
                    }

                    // Check closed state before probing upstream so closing an unconsumed stream never polls closed resources.
                    if (holder.isClosed()) {
                        iter = CharIteratorEx.empty();
                        return;
                    }

                    final boolean nonEmpty = elements.hasNext();

                    // deep review 2026-11-30 G42 (as Seq.appendIfEmpty): an upstream callback may have re-entered this iterator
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
                        iter = CharIteratorEx.empty();
                    } else if (nonEmpty) {
                        iter = elements;
                    } else {
                        // Pre-assign so a supplier that re-enters this iterator sees it empty; the supplier is invoked at most once.
                        iter = CharIteratorEx.empty();
                        @SuppressWarnings("resource")
                        CharStream s = null;
                        final CharIteratorEx suppliedIter;
                        try {
                            s = supplier.get();

                            if (s == null || holder.isClosed()) {
                                suppliedIter = CharIteratorEx.empty(); // a null result appends nothing, like defer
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
     * Executes the given action if this stream is empty, then returns a stream of the same elements.
     * The action is invoked lazily when the returned stream is first iterated.
     *
     * @param action a {@code Runnable} to execute if the stream is empty
     * @return a {@code CharStream} that invokes {@code action} once on iteration if empty, then proceeds normally
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public CharStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        final CharIteratorEx resultIter = new CharIteratorEx() { //NOSONAR
            private CharIteratorEx iter;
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
            public char nextChar() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.nextChar();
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

                final CharIteratorEx it = iter;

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
            public char[] toArray() {
                if (closed) {
                    return N.EMPTY_CHAR_ARRAY;
                }

                if (iter == null) {
                    init();
                }

                return closed ? N.EMPTY_CHAR_ARRAY : iter.toArray();
            }

            @Override
            public CharList toList() {
                if (closed) {
                    return new CharList();
                }

                if (iter == null) {
                    init();
                }

                return closed ? new CharList() : iter.toList();
            }

            private void init() {
                if (iter == null) {
                    if (closed || closeRequested) {
                        closed = true;
                        iter = CharIteratorEx.empty();
                        return;
                    }

                    final boolean empty = !elements.hasNext();

                    if (closed || closeRequested) {
                        closed = true;
                        iter = CharIteratorEx.empty();
                        return;
                    }

                    iter = empty ? CharIteratorEx.empty() : elements;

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
     * Returns a new {@link ParallelIteratorCharStream} that processes this stream's elements
     * in parallel using the specified configuration.
     *
     * @param maxThreadNum the maximum number of threads to use
     * @param splitStrategy the strategy for splitting the work among threads
     * @param asyncExecutor the executor for asynchronous parallel tasks
     * @param cancelUncompletedThreads whether a short-circuiting terminal operation should try to cancel the workers that are
     *        still running
     * @return a parallel {@code CharStream} backed by the same iterator
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected CharStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelIteratorCharStream(elements, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    /**
     * Returns {@code true} if this stream has no more elements to iterate (i.e. the underlying iterator
     * reports {@code hasNext() == false}).
     *
     * @return {@code true} if the stream is empty, {@code false} otherwise
     */
    @Override
    protected boolean isEmpty() {
        return !elements.hasNext();
    }
}
