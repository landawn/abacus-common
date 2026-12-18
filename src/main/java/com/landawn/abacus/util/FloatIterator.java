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
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.function.FloatPredicate;
import com.landawn.abacus.util.function.FloatSupplier;
import com.landawn.abacus.util.stream.FloatStream;

/**
 * An iterator over primitive {@code float} values. Use {@link #nextFloat()} to read
 * a value without boxing. {@link #next()} returns the corresponding boxed value.
 *
 * <p>The cursor is mutable. Traversal is not thread-safe unless an implementation says otherwise.
 * Lazy views such as {@link #skip(long)}, {@link #limit(long)}, and {@link #filter(FloatPredicate)}
 * share this iterator's cursor. Traversing a view also advances its source.</p>
 *
 * <p>The factory methods in this class return iterators whose {@link #remove()} method throws
 * {@link UnsupportedOperationException}. Subclasses can override {@code remove()}.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
 * while (iter.hasNext()) {
 *     float value = iter.nextFloat();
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
public abstract class FloatIterator extends ImmutableIterator<Float> {

    /**
     * Constructs a {@code FloatIterator} for use by subclasses.
     */
    protected FloatIterator() {
    }

    /**
     * The shared empty iterator returned by {@link #empty()}.
     */
    public static final FloatIterator EMPTY = new FloatIterator() {
        @Override
        public boolean hasNext() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if this iterator has no remaining element
         */
        @Override
        public float nextFloat() throws NoSuchElementException {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        @Override
        public float[] toArray() {
            return N.EMPTY_FLOAT_ARRAY;
        }

        @Override
        public long count() {
            return 0;
        }
    };

    /**
     * Returns the shared empty iterator.
     * {@link #hasNext()} always returns {@code false}, and {@link #nextFloat()} always
     * throws {@link NoSuchElementException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.empty();
     * iter.hasNext();   // false
     * }</pre>
     *
     * @return the empty {@code FloatIterator}
     * @see #EMPTY
     */
    @SuppressWarnings("SameReturnValue")
    public static FloatIterator empty() { //NOSONAR
        return EMPTY;
    }

    /**
     * Returns an iterator over the array in index order.
     * The iterator reads directly from the array, so changes to unread elements are visible.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] values = {1.0f, 2.0f, 3.0f};
     * FloatIterator iter = FloatIterator.of(values);
     * iter.count();   // 3
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @return an iterator over the array, or an empty iterator if {@code a} is {@code null} or empty
     */
    public static FloatIterator of(final float... a) {
        return N.isEmpty(a) ? EMPTY : of(a, 0, a.length);
    }

    /**
     * Returns an iterator over the array from {@code fromIndex} inclusive to {@code toIndex} exclusive.
     * The iterator reads directly from the array, so changes to unread elements are visible.
     * A {@code null} array has length zero for range checks.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] values = {1.0f, 2.0f, 3.0f};
     * FloatIterator iter = FloatIterator.of(values, 1, 3);
     * iter.nextFloat();   // 2.0f
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return an iterator over the range, or an empty iterator if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex},
     *         or {@code toIndex} exceeds the array length
     */
    public static FloatIterator of(final float[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (a == null || fromIndex == toIndex) {
            return EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ArrayIterator extends FloatIterator {
            private float[] arr;
            private int cursor;
            private final int endIndex;

            ArrayIterator(final float[] arr, final int startIndex, final int endIndex) {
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
            public float nextFloat() throws NoSuchElementException {
                if (cursor >= endIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final float result = arr[cursor++];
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
            public float[] toArray() {
                if (cursor >= endIndex) {
                    return N.EMPTY_FLOAT_ARRAY;
                }

                final float[] ret = N.copyOfRange(arr, cursor, endIndex);
                cursor = endIndex;
                arr = null;
                return ret;
            }

            @Override
            public FloatList toList() {
                if (cursor >= endIndex) {
                    return new FloatList();
                }

                final FloatList ret = FloatList.of(N.copyOfRange(arr, cursor, endIndex));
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
     * {@link #hasNext()}, {@link #nextFloat()}, or {@link #count()}. The supplier is called at most once.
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
     * FloatIterator iter = FloatIterator.defer(() -> FloatIterator.of(1.0f, 2.0f, 3.0f));
     * iter.hasNext();   // invokes the supplier and returns true
     * iter.nextFloat();   // 1.0
     * }</pre>
     *
     * @param iteratorSupplier the supplier of the source iterator
     * @return a lazily initialized {@code FloatIterator}
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}
     */
    public static FloatIterator defer(final Supplier<? extends FloatIterator> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        return new DeferredIterator(iteratorSupplier);
    }

    private static final class DeferredIterator extends FloatIterator implements Forwarding {
        private final DeferredSource<FloatIterator> deferred;

        DeferredIterator(final Supplier<? extends FloatIterator> supplier) {
            deferred = new DeferredSource<>(supplier);
        }

        @Override
        DeferredSource<?> deferredSource() {
            return deferred;
        }

        @Override
        public FloatIterator input() {
            return deferred.peek();
        }

        @Override
        public FloatIterator prepareInput() {
            return deferred.resolve(this);
        }

        @Override
        public boolean hasNext() {
            return deferred.resolve(this).hasNext();
        }

        @Override
        public float nextFloat() {
            return deferred.resolve(this).nextFloat();
        }

        @Override
        public float[] toArray() {
            return deferred.resolve(this).toArray();
        }

        @Override
        public FloatList toList() {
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
        public <E extends Exception> void foreachRemaining(final Throwables.FloatConsumer<E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);
            deferred.resolve(this).foreachRemaining(action);
        }

        @Override
        public <E extends Exception> void foreachIndexed(final Throwables.IntFloatConsumer<E> action)
                throws IllegalArgumentException, IllegalStateException, E {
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
     * FloatIterator iter = FloatIterator.generate(() -> 1.0f);
     * iter.limit(3).toList();   // [1.0, 1.0, 1.0]
     * }</pre>
     *
     * @param supplier the supplier of each element
     * @return an infinite {@code FloatIterator}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}
     * @see #generate(BooleanSupplier, FloatSupplier)
     */
    public static FloatIterator generate(final FloatSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        return new FloatIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public float nextFloat() {
                return supplier.getAsFloat();
            }
        };
    }

    /**
     * Returns an iterator that generates elements while {@code hasNext} returns {@code true}.
     * The iterator caches a positive result until {@link #nextFloat()} produces an element.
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
     * int[] counter = {0};
     * FloatIterator limited = FloatIterator.generate(
     *     () -> counter[0] < 10,
     *     () -> counter[0]++ * 1.5f
     * );
     * // Generates: 0.0, 1.5, 3.0, 4.5, 6.0, 7.5, 9.0, 10.5, 12.0, 13.5
     * }</pre>
     *
     * @param hasNext the condition for generating another element
     * @param supplier the supplier of each element
     * @return an iterator that generates elements on demand
     * @throws IllegalArgumentException if {@code hasNext} or {@code supplier} is {@code null}
     */
    public static FloatIterator generate(final BooleanSupplier hasNext, final FloatSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ConditionalGeneratorIterator extends FloatIterator {
            private BooleanSupplier hasNextSupplier;
            private FloatSupplier valueSupplier;
            private boolean ready;
            private boolean active;

            ConditionalGeneratorIterator(final BooleanSupplier hasNextSupplier, final FloatSupplier valueSupplier) {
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
            public float nextFloat() throws NoSuchElementException {
                if (!ready && !hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                checkSelection(active);
                return produce();
            }

            private float produce() {
                // Preserve the approval if the value supplier fails and the caller retries.
                active = true;
                try {
                    final float value = valueSupplier.getAsFloat();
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
     * Returns the next {@code float} value boxed as a {@link Float}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f);
     * Float boxed = iter.next();           // returns 1.0f (boxed)
     * float primitive = iter.nextFloat();  // returns 2.0f
     * }</pre>
     *
     * @return the next boxed value
     * @throws NoSuchElementException if no elements remain
     * @deprecated Use {@link #nextFloat()} to avoid boxing.
     */
    @Deprecated
    @Override
    public Float next() throws NoSuchElementException {
        return nextFloat();
    }

    /**
     * Returns the next {@code float} value and advances the cursor.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * float first = iter.nextFloat();   // returns 1.0f
     * float second = iter.nextFloat();  // returns 2.0f
     * }</pre>
     *
     * @return the next {@code float} value
     * @throws NoSuchElementException if no elements remain
     */
    public abstract float nextFloat() throws NoSuchElementException;

    @Override
    long advanceBatch(final long limit) {
        if (!hasNext()) {
            return 0;
        }

        nextFloat();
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
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * FloatIterator skipped = iter.skip(1);
     * skipped.nextFloat();   // 2.0
     * iter.nextFloat();   // 3.0
     * }</pre>
     *
     * @param n the number of elements to skip
     * @return this iterator if {@code n == 0} or this iterator is {@link #EMPTY}, otherwise a view
     *         that skips the requested elements
     * @throws IllegalArgumentException if {@code n} is negative
     * @see #limit(long)
     */
    public FloatIterator skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0 || this == EMPTY) {
            return this;
        }

        return new SkippedIterator(this, n);
    }

    private static final class SkippedIterator extends FloatIterator implements Skip {
        private FloatIterator iter;
        private long offset;

        SkippedIterator(final FloatIterator iter, final long offset) {
            this.iter = iter;
            this.offset = offset;
        }

        @Override
        public FloatIterator input() {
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
        public float nextFloat() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return iter.nextFloat();
        }

        @Override
        public float[] toArray() {
            if (!skipRemaining()) {
                return N.EMPTY_FLOAT_ARRAY;
            }

            return iter.toArray();
        }

        @Override
        public FloatList toList() {
            if (!skipRemaining()) {
                return new FloatList();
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
        public <E extends Exception> void foreachRemaining(final Throwables.FloatConsumer<E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (skipRemaining()) {
                iter.foreachRemaining(action);
            }
        }

        @Override
        public <E extends Exception> void foreachIndexed(final Throwables.IntFloatConsumer<E> action)
                throws IllegalArgumentException, IllegalStateException, E {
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
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * iter.limit(2).toList();   // [1.0, 2.0]
     * iter.nextFloat();   // 3.0
     * }</pre>
     *
     * @param count the maximum number of elements to return
     * @return a view of at most {@code count} elements, or an empty iterator if {@code count == 0}
     * @throws IllegalArgumentException if {@code count} is negative
     * @see #skip(long)
     */
    public FloatIterator limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        return count == 0 || this == EMPTY ? EMPTY : new LimitedIterator(this, count);
    }

    private static final class LimitedIterator extends FloatIterator implements Limit<FloatIterator> {
        private FloatIterator iter;
        private long offset;
        private long remaining;

        LimitedIterator(final FloatIterator iter, final long remaining) {
            this.iter = iter;
            offset = Skip.initialOffset(iter);
            this.remaining = remaining;
        }

        @Override
        public FloatIterator input() {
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
        public float nextFloat() {
            final FloatIterator source = requireRead(true);
            boolean delivered = false;
            try {
                final float result = source.nextFloat();
                delivered = true;
                return result;
            } finally {
                finishRead(delivered ? 1 : 0);
            }
        }

        @Override
        public FloatList toList() {
            // Check remaining == 0 and reserve up to 'remaining' slots while resolving any deferred factory, consistent with countLimited().
            if (currentInput(remaining) == null) {
                return new FloatList();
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
     * FloatIterator iter = FloatIterator.of(1.0f, 2.5f, 3.0f, 4.5f, 5.0f);
     * FloatIterator filtered = iter.filter(x -> x > 2.5f);
     * // filtered will iterate over: 3.0f, 4.5f, 5.0f
     * }</pre>
     *
     * @param predicate the condition to test for each element
     * @return a view of the matching elements
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     */
    public FloatIterator filter(final FloatPredicate predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (this == EMPTY) {
            return EMPTY;
        }

        return new FilterIterator(this, predicate);
    }

    // Static nested class avoids a synthetic this$0 reference to the enclosing iterator,
    // allowing cleared iter/pred fields to release upstream iterators for GC on exhaustion.
    private static final class FilterIterator extends FloatIterator implements FilterStage {
        private final byte depth;
        private FloatIterator iter;
        private FloatPredicate pred;
        private byte state;
        private float next;

        FilterIterator(final FloatIterator iter, final FloatPredicate pred) {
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
                    final float value = iter.nextFloat();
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
        public float nextFloat() throws NoSuchElementException {
            if (state != BUFFERED && !hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            state = UNBUFFERED;

            return next;
        }
    }

    /**
     * Consumes the remaining elements and returns them in iteration order
     * as a {@code float[]}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * iter.nextFloat();   // 1.0
     * float[] rest = iter.toArray();   // [2.0, 3.0]
     * }</pre>
     *
     * @return an array of the remaining elements, or an empty array if none remain
     * @throws ArithmeticException if the known result size exceeds the maximum supported array length
     * @see #toList()
     */
    @SuppressWarnings("deprecation")
    public float[] toArray() {
        return toList().trimToSize().internalArray();
    }

    /**
     * Consumes the remaining elements and collects them into a mutable {@link FloatList}
     * in iteration order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * FloatList values = iter.toList();   // [1.0, 2.0, 3.0]
     * iter.hasNext();   // false
     * }</pre>
     *
     * @return a mutable list of the remaining elements, or an empty list if none remain
     * @throws ArithmeticException if the known result size exceeds the maximum supported array length
     * @see #toArray()
     */
    public FloatList toList() {
        if (!hasNext()) {
            return new FloatList();
        }

        final long remaining = remainingForCopy();
        final FloatList list = remaining < 0 ? new FloatList() : new FloatList(N.checkedResultSize(remaining));

        do {
            list.add(nextFloat());
        } while (hasNext());

        return list;
    }

    /**
     * Counts and consumes the remaining elements without boxing them.
     * On normal completion, the cursor is at the end of the iteration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * iter.nextFloat();   // 1.0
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
            nextFloat();
            result++;
        }

        return result;
    }

    /**
     * Returns a {@link FloatStream} over the remaining elements.
     *
     * <p>The stream shares this iterator's cursor and reads elements as needed.
     * A short-circuiting operation may leave elements unconsumed. Avoid using this
     * iterator independently while traversing the stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f, 4.0f);
     * double sum = iter.stream()
     *     .filter(x -> x > 2.0f)
     *     .sum();
     * }</pre>
     *
     * @return a stream backed by this iterator
     */
    public FloatStream stream() {
        return FloatStream.of(this);
    }

    /**
     * Returns a lazy view that pairs each remaining element with a zero-based index.
     * Equivalent to {@link #indexed(long) indexed(0)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * ObjIterator<IndexedFloat> indexed = iter.indexed();
     * indexed.next().index();   // 0
     * }</pre>
     *
     * @return an {@link ObjIterator} of {@link IndexedFloat} values starting at index zero
     * @see #indexed(long)
     */
    @Beta
    public ObjIterator<IndexedFloat> indexed() {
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
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * ObjIterator<IndexedFloat> indexed = iter.indexed(10);
     * indexed.next().index();   // 10
     * }</pre>
     *
     * @param startIndex the index of the first remaining element
     * @return an {@link ObjIterator} of {@link IndexedFloat} values starting at {@code startIndex}
     * @throws IllegalArgumentException if {@code startIndex} is negative
     * @see #indexed()
     */
    @Beta
    public ObjIterator<IndexedFloat> indexed(final long startIndex) throws IllegalArgumentException {
        N.checkArgNotNegative(startIndex, cs.startIndex);

        if (this == EMPTY) {
            return ObjIterator.empty();
        }

        return new Iterators.IndexedIterator<>(this, startIndex) {
            @Override
            IndexedFloat readIndexed() {
                return IndexedFloat.of(source.nextFloat(), claimIndex());
            }
        };
    }

    /**
     * Applies {@code action} to each remaining element, boxing each {@code float} value
     * as a {@link Float}. Traversal stops when the iterator is exhausted or the action throws.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * iter.forEachRemaining(System.out::println);   // boxes each value
     * }</pre>
     *
     * @param action the action to perform on each remaining element
     * @throws NullPointerException if {@code action} is {@code null}
     * @deprecated Use {@link #foreachRemaining(Throwables.FloatConsumer)} to avoid boxing.
     */
    @Deprecated
    @Override
    public void forEachRemaining(final java.util.function.Consumer<? super Float> action) throws NullPointerException {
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
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * iter.foreachRemaining(System.out::println);
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each remaining element
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws E if the action throws an exception
     * @see #foreachIndexed(Throwables.IntFloatConsumer)
     */
    public <E extends Exception> void foreachRemaining(final Throwables.FloatConsumer<E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action); //NOSONAR

        while (hasNext()) {
            action.accept(nextFloat());
        }
    }

    /**
     * Applies {@code action} to the index and value of each remaining element.
     * The first remaining element has index zero, even if earlier elements have been consumed.
     * Traversal stops when the iterator is exhausted or the action throws.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * iter.nextFloat();   // 1.0
     * iter.foreachIndexed((index, value) -> System.out.println(index + "=" + value));
     * // Prints 0=2.0 and 1=3.0 on separate lines.
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each index and value
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws IllegalStateException if a remaining element would require an index greater than {@link Integer#MAX_VALUE}
     * @throws E if the action throws an exception
     * @see #foreachRemaining(Throwables.FloatConsumer)
     */
    public <E extends Exception> void foreachIndexed(final Throwables.IntFloatConsumer<E> action) throws IllegalArgumentException, IllegalStateException, E {
        N.checkArgNotNull(action, cs.action);

        int idx = 0;

        while (hasNext()) {
            if (idx < 0) {
                throw new IllegalStateException("Index overflow: iterator has more than Integer.MAX_VALUE elements");
            }

            action.accept(idx, nextFloat());

            idx++;
        }
    }
}
