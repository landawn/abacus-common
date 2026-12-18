/*
 * Copyright (C) 2016 HaiYang Li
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

import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.function.BooleanSupplier;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.stream.LongStream;

/**
 * An iterator over primitive {@code long} values. Use {@link #nextLong()} to read
 * a value without boxing. {@link #next()} returns the corresponding boxed value.
 *
 * <p>The cursor is mutable. Traversal is not thread-safe unless an implementation says otherwise.
 * Lazy views such as {@link #skip(long)}, {@link #limit(long)}, and {@link #filter(LongPredicate)}
 * share this iterator's cursor. Traversing a view also advances its source.</p>
 *
 * <p>The factory methods in this class return iterators whose {@link #remove()} method throws
 * {@link UnsupportedOperationException}. Subclasses can override {@code remove()}.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * LongIterator iter = LongIterator.of(1L, 2L, 3L);
 * while (iter.hasNext()) {
 *     long value = iter.nextLong();
 *     System.out.println(value);
 * }
 * }</pre>
 *
 * @see ObjIterator
 * @see BiIterator
 * @see TriIterator
 * @see Iterators
 * @see Enumerations
 */
@SuppressWarnings("java:S6548")
public abstract class LongIterator extends ImmutableIterator<Long> {

    /**
     * Constructs a {@code LongIterator} for use by subclasses.
     */
    protected LongIterator() {
    }

    /**
     * The shared empty iterator returned by {@link #empty()}.
     */
    public static final LongIterator EMPTY = new LongIterator() {
        @Override
        public boolean hasNext() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if this iterator has no remaining element
         */
        @Override
        public long nextLong() throws NoSuchElementException {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        @Override
        public long[] toArray() {
            return N.EMPTY_LONG_ARRAY;
        }

        @Override
        public long count() {
            return 0;
        }
    };

    /**
     * Returns the shared empty iterator.
     * {@link #hasNext()} always returns {@code false}, and {@link #nextLong()} always
     * throws {@link NoSuchElementException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.empty();
     * iter.hasNext();   // false
     * }</pre>
     *
     * @return the empty {@code LongIterator}
     * @see #EMPTY
     */
    @SuppressWarnings("SameReturnValue")
    public static LongIterator empty() {//NOSONAR
        return EMPTY;
    }

    /**
     * Returns an iterator over the array in index order.
     * The iterator reads directly from the array, so changes to unread elements are visible.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] values = {1L, 2L, 3L};
     * LongIterator iter = LongIterator.of(values);
     * iter.count();   // 3
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @return an iterator over the array, or an empty iterator if {@code a} is {@code null} or empty
     */
    public static LongIterator of(final long... a) {
        return N.isEmpty(a) ? EMPTY : of(a, 0, a.length);
    }

    /**
     * Returns an iterator over the array from {@code fromIndex} inclusive to {@code toIndex} exclusive.
     * The iterator reads directly from the array, so changes to unread elements are visible.
     * A {@code null} array has length zero for range checks.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] values = {1L, 2L, 3L};
     * LongIterator iter = LongIterator.of(values, 1, 3);
     * iter.nextLong();   // 2L
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return an iterator over the range, or an empty iterator if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex},
     *         or {@code toIndex} exceeds the array length
     */
    public static LongIterator of(final long[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (N.isEmpty(a) || fromIndex == toIndex) {
            return EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ArrayIterator extends LongIterator {
            private long[] arr;
            private int cursor;
            private final int endIndex;

            ArrayIterator(final long[] arr, final int startIndex, final int endIndex) {
                this.arr = arr;
                this.cursor = startIndex;
                this.endIndex = endIndex;
            }

            @Override
            public boolean hasNext() {
                return cursor < endIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public long nextLong() throws NoSuchElementException {
                if (cursor >= endIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final long result = arr[cursor++];
                if (cursor >= endIndex) {
                    arr = null;
                }
                return result;
            }

            @Override
            long fixedBatchSize() {
                return endIndex - cursor;
            }

            @Override
            long advanceBatch(final long limit) {
                final int skipped = (int) Math.min(limit, endIndex - cursor);
                cursor += skipped;

                if (cursor == endIndex) {
                    arr = null;
                }

                return skipped;
            }

            @Override
            public long[] toArray() {
                if (cursor >= endIndex) {
                    return N.EMPTY_LONG_ARRAY;
                }

                final long[] ret = N.copyOfRange(arr, cursor, endIndex);
                cursor = endIndex;
                arr = null;
                return ret;
            }

            @Override
            public LongList toList() {
                if (cursor >= endIndex) {
                    return new LongList();
                }

                final LongList ret = LongList.of(N.copyOfRange(arr, cursor, endIndex));
                cursor = endIndex;
                arr = null;
                return ret;
            }

            @Override
            public long count() {
                final int ret = endIndex - cursor;
                cursor = endIndex;
                arr = null;
                return ret;
            }
        }

        return new ArrayIterator(a, fromIndex, toIndex);
    }

    /**
     * Defers creation of the source iterator until the first traversal, such as
     * {@link #hasNext()}, {@link #nextLong()}, or {@link #count()}. The supplier is called at most once.
     * If the supplier returns {@code null}, traversal throws {@link IllegalStateException}.
     *
     * <p>Recursive access during initialization fails with {@link IllegalStateException},
     * even if the supplier catches the exception. Later traversals rethrow the original
     * initialization failure, including a checked exception or error. Only initialization
     * is thread-safe.</p>
     *
     * <p>Chains of deferred iterators are resolved iteratively. A cycle through these
     * iterators throws {@link IllegalStateException}. Cycles through arbitrary
     * user iterators are unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.defer(() -> LongIterator.of(1L, 2L, 3L));
     * iter.hasNext();   // invokes the supplier and returns true
     * iter.nextLong();   // 1
     * }</pre>
     *
     * @param iteratorSupplier the supplier of the source iterator
     * @return a lazily initialized {@code LongIterator}
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}
     */
    public static LongIterator defer(final Supplier<? extends LongIterator> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        return new DeferredIterator(iteratorSupplier);
    }

    private static final class DeferredIterator extends LongIterator implements Forwarding {
        private final DeferredSource<LongIterator> deferred;

        DeferredIterator(final Supplier<? extends LongIterator> supplier) {
            deferred = new DeferredSource<>(supplier);
        }

        @Override
        DeferredSource<?> deferredSource() {
            return deferred;
        }

        @Override
        public LongIterator input() {
            return deferred.peek();
        }

        @Override
        public LongIterator prepareInput() {
            return deferred.resolve(this);
        }

        @Override
        public boolean hasNext() {
            return deferred.resolve(this).hasNext();
        }

        @Override
        public long nextLong() {
            return deferred.resolve(this).nextLong();
        }

        @Override
        public long[] toArray() {
            return deferred.resolve(this).toArray();
        }

        @Override
        public LongList toList() {
            return deferred.resolve(this).toList();
        }

        @Override
        public long count() {
            return deferred.resolve(this).count();
        }

        @Override
        long advanceBatch(final long limit) {
            return Iterators.advanceBatch(deferred.resolve(this), limit);
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.LongConsumer<E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);
            deferred.resolve(this).foreachRemaining(action);
        }

        @Override
        public <E extends Exception> void foreachIndexed(final Throwables.IntLongConsumer<E> action) throws IllegalArgumentException, IllegalStateException, E {
            N.checkArgNotNull(action, cs.action);
            deferred.resolve(this).foreachIndexed(action);
        }
    }

    /**
     * Returns an infinite iterator that calls {@code supplier} for each element.
     * {@link #hasNext()} always returns {@code true}. Use {@link #limit(long)} before
     * an operation such as {@link #toList()} that consumes all remaining elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.generate(() -> 1L);
     * iter.limit(3).toList();   // [1, 1, 1]
     * }</pre>
     *
     * @param supplier the supplier of each element
     * @return an infinite {@code LongIterator}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}
     * @see #generate(BooleanSupplier, LongSupplier)
     */
    public static LongIterator generate(final LongSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        return new LongIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public long nextLong() {
                return supplier.getAsLong();
            }
        };
    }

    /**
     * Returns an iterator that generates elements while {@code hasNext} returns {@code true}.
     * The iterator caches a positive result until {@link #nextLong()} produces an element.
     * A negative result permanently exhausts the iterator.
     *
     * <p>If {@code supplier} throws, the next read retries it without repeating the
     * availability test. Retry only if the supplier can safely run again. If it advanced
     * its own source before failing, a loop that ignores the failure may never terminate.
     * The corresponding {@link BiIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer) BiIterator}
     * and {@link TriIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer) TriIterator}
     * generators repeat the test after a failed output callback.</p>
     *
     * <p>Reading the iterator from its availability test throws {@link IllegalStateException}.
     * The element supplier may call {@link #hasNext()} but a recursive read of the element
     * throws {@code IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] count = {0};
     * LongIterator iter = LongIterator.generate(
     *     () -> count[0] < 5,
     *     () -> count[0]++
     * );
     * // Will generate: 0, 1, 2, 3, 4
     * }</pre>
     *
     * @param hasNext the condition for generating another element
     * @param supplier the supplier of each element
     * @return an iterator that generates elements on demand
     * @throws IllegalArgumentException if {@code hasNext} or {@code supplier} is {@code null}
     */
    public static LongIterator generate(final BooleanSupplier hasNext, final LongSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ConditionalGeneratorIterator extends LongIterator {
            private BooleanSupplier hasNextSupplier;
            private LongSupplier valueSupplier;
            private boolean ready;
            private boolean active;

            ConditionalGeneratorIterator(final BooleanSupplier hasNextSupplier, final LongSupplier valueSupplier) {
                this.hasNextSupplier = hasNextSupplier;
                this.valueSupplier = valueSupplier;
            }

            @Override
            public boolean hasNext() {
                if (ready || hasNextSupplier == null) {
                    return ready;
                }

                checkSelection(active);
                return probe();
            }

            private boolean probe() {
                active = true;
                try {
                    ready = hasNextSupplier.getAsBoolean();
                    if (!ready) {
                        hasNextSupplier = null;
                        valueSupplier = null;
                    }
                    return ready;
                } finally {
                    active = false;
                }
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (!ready && !hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                checkSelection(active);
                return produce();
            }

            private long produce() {
                // Preserve the approval if the value supplier fails and the caller retries.
                active = true;
                try {
                    final long value = valueSupplier.getAsLong();
                    ready = false;
                    return value;
                } finally {
                    active = false;
                }
            }
        }

        return new ConditionalGeneratorIterator(hasNext, supplier);
    }

    /**
     * Returns the next {@code long} value boxed as a {@link Long}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L);
     * Long boxed = iter.next();          // returns 1L (boxed)
     * long primitive = iter.nextLong();  // returns 2L
     * }</pre>
     *
     * @return the next boxed value
     * @throws NoSuchElementException if no elements remain
     * @deprecated Use {@link #nextLong()} to avoid boxing.
     */
    @Deprecated
    @Override
    public Long next() throws NoSuchElementException {
        return nextLong();
    }

    /**
     * Returns the next {@code long} value and advances the cursor.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L);
     * long first = iter.nextLong();   // returns 1
     * long second = iter.nextLong();  // returns 2
     * }</pre>
     *
     * @return the next {@code long} value
     * @throws NoSuchElementException if no elements remain
     */
    public abstract long nextLong() throws NoSuchElementException;

    @Override
    long advanceBatch(final long limit) {
        if (!hasNext()) {
            return 0;
        }

        nextLong();
        return 1;
    }

    /**
     * Returns a lazy view that skips up to {@code n} remaining elements.
     * The skip starts on the first traversal of the view, including a call to {@link #hasNext()}.
     * If fewer than {@code n} elements remain, the skip consumes them all.
     *
     * <p>If a source read fails, the next traversal resumes the unfinished skip. Completed
     * skips and any side effects of the failed read are preserved. Traversing the view
     * recursively during the skip throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L);
     * LongIterator skipped = iter.skip(1);
     * skipped.nextLong();   // 2
     * iter.nextLong();   // 3
     * }</pre>
     *
     * @param n the number of elements to skip
     * @return this iterator if {@code n == 0} or this iterator is {@link #EMPTY}, otherwise a view
     *         that skips the requested elements
     * @throws IllegalArgumentException if {@code n} is negative
     * @see #limit(long)
     */
    public LongIterator skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0 || this == EMPTY) {
            return this;
        }

        return new SkippedIterator(this, n);
    }

    private static final class SkippedIterator extends LongIterator implements Skip {
        private LongIterator iter;
        private long offset;

        SkippedIterator(final LongIterator iter, final long offset) {
            this.iter = iter;
            this.offset = offset;
        }

        @Override
        public LongIterator input() {
            return iter;
        }

        @Override
        public long offset() {
            return offset;
        }

        @Override
        public void updateOffset(final long offset) {
            this.offset = offset;
            iter = Skip.afterOffset(iter, offset);
        }

        @Override
        long advanceBatch(final long limit) {
            return skipRemaining() ? Iterators.advanceBatch(iter, limit) : 0;
        }

        @Override
        public boolean hasNext() {
            return skipRemaining() && iter.hasNext();
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if this iterator has no remaining element
         */
        @Override
        public long nextLong() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return iter.nextLong();
        }

        @Override
        public long[] toArray() {
            if (!skipRemaining()) {
                return N.EMPTY_LONG_ARRAY;
            }

            return iter.toArray();
        }

        @Override
        public LongList toList() {
            if (!skipRemaining()) {
                return new LongList();
            }

            return iter.toList();
        }

        @Override
        public long count() {
            if (!skipRemaining()) {
                return 0;
            }

            return iter.count();
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.LongConsumer<E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (skipRemaining()) {
                iter.foreachRemaining(action);
            }
        }

        @Override
        public <E extends Exception> void foreachIndexed(final Throwables.IntLongConsumer<E> action) throws IllegalArgumentException, IllegalStateException, E {
            N.checkArgNotNull(action, cs.action);

            if (skipRemaining()) {
                iter.foreachIndexed(action);
            }
        }
    }

    /**
     * Returns a lazy view of at most the next {@code count} elements.
     * If fewer elements remain, the view yields all of them.
     * A limit of zero returns an empty iterator without reading the source.
     *
     * <p>Each read reserves a position before calling the source. A bulk read may reserve
     * a whole batch. Unused positions become available again even if the read fails.
     * A delivered element counts toward the limit even if a downstream action or mapper
     * throws. Derived views share the remaining allowance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L);
     * iter.limit(2).toList();   // [1, 2]
     * iter.nextLong();   // 3
     * }</pre>
     *
     * @param count the maximum number of elements to return
     * @return a view of at most {@code count} elements, or an empty iterator if {@code count == 0}
     * @throws IllegalArgumentException if {@code count} is negative
     * @see #skip(long)
     */
    public LongIterator limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        return count == 0 || this == EMPTY ? EMPTY : new LimitedIterator(this, count);
    }

    private static final class LimitedIterator extends LongIterator implements Limit<LongIterator> {
        private LongIterator iter;
        private long offset;
        private long remaining;

        LimitedIterator(final LongIterator iter, final long remaining) {
            this.iter = iter;
            offset = Skip.initialOffset(iter);
            this.remaining = remaining;
        }

        @Override
        public LongIterator input() {
            return iter;
        }

        @Override
        public long offset() {
            return offset;
        }

        @Override
        public void updateOffset(final long offset) {
            this.offset = offset;
            iter = Skip.afterOffset(iter, offset);
        }

        @Override
        public LimitedIterator parentLimit() {
            return iter instanceof LimitedIterator parent ? parent : null;
        }

        @Override
        public long remaining() {
            return remaining;
        }

        @Override
        public void adjust(final long count, final int reservations) {
            offset -= reservations;
            remaining -= count;

            if (remaining == 0 && offset == READY) {
                iter = null;
            }
        }

        @Override
        long advanceBatch(final long limit) {
            return advanceLimited(limit);
        }

        @Override
        public long count() {
            return countLimited();
        }

        @Override
        public boolean hasNext() {
            return hasNextLimited();
        }

        @Override
        public long nextLong() {
            final LongIterator source = requireRead(true);
            boolean delivered = false;
            try {
                final long result = source.nextLong();
                delivered = true;
                return result;
            } finally {
                finishRead(delivered ? 1 : 0);
            }
        }

        @Override
        public LongList toList() {
            // Check remaining == 0 and reserve up to 'remaining' slots while resolving any deferred factory, consistent with countLimited().
            if (currentInput(remaining) == null) {
                return new LongList();
            }

            return super.toList();
        }
    }

    /**
     * Returns a lazy view of the remaining elements that satisfy {@code predicate}.
     * Calling {@link #hasNext()} on the view can advance the source and buffer the next match.
     * If the predicate throws, the element being tested has already been consumed.
     *
     * <p>Once the view reports no more elements, it stays exhausted even if the source
     * later has more elements.</p>
     *
     * <p>Chained filters test each candidate in order. Each view buffers its own match,
     * and the traversal stack stays bounded even for long chains. Reading the view
     * recursively during selection throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L, 4L, 5L)
     *     .filter(x -> x % 2 == 0);
     * // Will iterate over: 2, 4
     * }</pre>
     *
     * @param predicate the condition to test for each element
     * @return a view of the matching elements
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     */
    public LongIterator filter(final LongPredicate predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (this == EMPTY) {
            return EMPTY;
        }

        return new FilterIterator(this, predicate);
    }

    // Static nested class avoids a synthetic this$0 reference to the enclosing iterator,
    // allowing cleared iter/pred fields to release upstream iterators for GC on exhaustion.
    private static final class FilterIterator extends LongIterator implements FilterStage {
        private final byte depth;
        private LongIterator iter;
        private LongPredicate pred;
        private byte state;
        private long next;

        FilterIterator(final LongIterator iter, final LongPredicate pred) {
            depth = FilterStage.depthAfter(iter);
            this.iter = iter;
            this.pred = pred;
        }

        @Override
        public boolean hasNext() {
            if (state == BUFFERED || iter == null) {
                return state == BUFFERED;
            }

            if (depth > MAX_DIRECT_DEPTH) {
                return seekFiltered(this);
            }

            beginSelection();
            return select(false);
        }

        @Override
        public boolean select(final boolean single) {
            try {
                while (single || iter.hasNext()) {
                    final long value = iter.nextLong();
                    if (pred.test(value)) {
                        next = value;
                        state = BUFFERED;
                        return true;
                    }

                    if (single) {
                        state = UNBUFFERED;
                        return false;
                    }
                }

                iter = null;
                pred = null;
                state = UNBUFFERED;
                return false;
            } catch (final Throwable failure) {
                state = UNBUFFERED;
                throw failure;
            }
        }

        @Override
        public byte depth() {
            return depth;
        }

        @Override
        public Iterator<?> beginSelection() {
            if (state == BUFFERED) {
                return this;
            }

            checkSelection(state == SELECTING);
            state = SELECTING;
            return iter;
        }

        @Override
        public void cancelSelection(final boolean exhausted) {
            if (exhausted) {
                iter = null;
                pred = null;
            }
            state = UNBUFFERED;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if this iterator has no remaining element
         */
        @Override
        public long nextLong() throws NoSuchElementException {
            if (state != BUFFERED && !hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            state = UNBUFFERED;

            return next;
        }
    }

    /**
     * Consumes the remaining elements and returns them in iteration order
     * as a {@code long[]}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L);
     * iter.nextLong();   // 1
     * long[] rest = iter.toArray();   // [2, 3]
     * }</pre>
     *
     * @return an array of the remaining elements, or an empty array if none remain
     * @throws ArithmeticException if the known result size exceeds the maximum supported array length
     * @see #toList()
     */
    @SuppressWarnings("deprecation")
    public long[] toArray() {
        return toList().trimToSize().internalArray();
    }

    /**
     * Consumes the remaining elements and collects them into a mutable {@link LongList}
     * in iteration order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L);
     * LongList values = iter.toList();   // [1, 2, 3]
     * iter.hasNext();   // false
     * }</pre>
     *
     * @return a mutable list of the remaining elements, or an empty list if none remain
     * @throws ArithmeticException if the known result size exceeds the maximum supported array length
     * @see #toArray()
     */
    public LongList toList() {
        if (!hasNext()) {
            return new LongList();
        }

        final long remaining = remainingForCopy();
        final LongList list = remaining < 0 ? new LongList() : new LongList(N.checkedResultSize(remaining));

        do {
            list.add(nextLong());
        } while (hasNext());

        return list;
    }

    /**
     * Counts and consumes the remaining elements without boxing them.
     * On normal completion, the cursor is at the end of the iteration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L);
     * iter.nextLong();   // 1
     * iter.count();     // 2
     * iter.hasNext();   // false
     * }</pre>
     *
     * @return the number of remaining elements, or {@code 0} if none remain
     */
    @Beta
    @Override
    public long count() {
        long result = 0;

        while (hasNext()) {
            nextLong();
            result++;
        }

        return result;
    }

    /**
     * Returns a {@link LongStream} over the remaining elements.
     *
     * <p>The stream shares this iterator's cursor and reads elements as needed.
     * A short-circuiting operation may leave elements unconsumed. Avoid using this
     * iterator independently while traversing the stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long sum = LongIterator.of(1L, 2L, 3L).stream().sum();
     * // sum is 6
     * }</pre>
     *
     * @return a stream backed by this iterator
     */
    public LongStream stream() {
        return LongStream.of(this);
    }

    /**
     * Returns a lazy view that pairs each remaining element with a zero-based index.
     * Equivalent to {@link #indexed(long) indexed(0)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L);
     * ObjIterator<IndexedLong> indexed = iter.indexed();
     * indexed.next().index();   // 0
     * }</pre>
     *
     * @return an {@link ObjIterator} of {@link IndexedLong} values starting at index zero
     * @see #indexed(long)
     */
    @Beta
    public ObjIterator<IndexedLong> indexed() {
        return indexed(0);
    }

    /**
     * Returns a lazy view that pairs each remaining element with its index.
     * The first index is {@code startIndex}. Each subsequent index increases by one.
     *
     * <p>Skipping and counting advance the index without creating discarded pairs.
     * Traversal throws {@link ArithmeticException} if another element would require
     * an index greater than {@link Long#MAX_VALUE}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L);
     * ObjIterator<IndexedLong> indexed = iter.indexed(10);
     * indexed.next().index();   // 10
     * }</pre>
     *
     * @param startIndex the index of the first remaining element
     * @return an {@link ObjIterator} of {@link IndexedLong} values starting at {@code startIndex}
     * @throws IllegalArgumentException if {@code startIndex} is negative
     * @see #indexed()
     */
    @Beta
    public ObjIterator<IndexedLong> indexed(final long startIndex) throws IllegalArgumentException {
        N.checkArgNotNegative(startIndex, cs.startIndex);

        if (this == EMPTY) {
            return ObjIterator.empty();
        }

        return new Iterators.IndexedIterator<>(this, startIndex) {
            @Override
            IndexedLong readIndexed() {
                return IndexedLong.of(source.nextLong(), claimIndex());
            }
        };
    }

    /**
     * Applies {@code action} to each remaining element, boxing each {@code long} value
     * as a {@link Long}. Traversal stops when the iterator is exhausted or the action throws.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L);
     * iter.forEachRemaining(System.out::println);   // boxes each value
     * }</pre>
     *
     * @param action the action to perform on each remaining element
     * @throws NullPointerException if {@code action} is {@code null}
     * @deprecated Use {@link #foreachRemaining(Throwables.LongConsumer)} to avoid boxing.
     */
    @Deprecated
    @Override
    public void forEachRemaining(final java.util.function.Consumer<? super Long> action) throws NullPointerException {
        N.requireNonNull(action, cs.action);

        super.forEachRemaining(action);
    }

    /**
     * Applies {@code action} to each remaining element without boxing it.
     * Traversal stops when the iterator is exhausted or the action throws. If the action
     * throws, the element passed to it has already been consumed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L);
     * iter.foreachRemaining(System.out::println);
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each remaining element
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws E if the action throws an exception
     * @see #foreachIndexed(Throwables.IntLongConsumer)
     */
    public <E extends Exception> void foreachRemaining(final Throwables.LongConsumer<E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);//NOSONAR

        while (hasNext()) {
            action.accept(nextLong());
        }
    }

    /**
     * Applies {@code action} to the index and value of each remaining element.
     * The first remaining element has index zero, even if earlier elements have been consumed.
     * Traversal stops when the iterator is exhausted or the action throws.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L);
     * iter.nextLong();   // 1
     * iter.foreachIndexed((index, value) -> System.out.println(index + "=" + value));
     * // Prints 0=2 and 1=3 on separate lines.
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each index and value
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws IllegalStateException if a remaining element would require an index greater than {@link Integer#MAX_VALUE}
     * @throws E if the action throws an exception
     * @see #foreachRemaining(Throwables.LongConsumer)
     */
    public <E extends Exception> void foreachIndexed(final Throwables.IntLongConsumer<E> action) throws IllegalArgumentException, IllegalStateException, E {
        N.checkArgNotNull(action, cs.action);

        int idx = 0;

        while (hasNext()) {
            if (idx < 0) {
                throw new IllegalStateException("Index overflow: iterator has more than Integer.MAX_VALUE elements");
            }

            action.accept(idx, nextLong());

            idx++;
        }
    }
}
