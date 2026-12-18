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
import com.landawn.abacus.util.function.BytePredicate;
import com.landawn.abacus.util.function.ByteSupplier;
import com.landawn.abacus.util.stream.ByteStream;

/**
 * An iterator over primitive {@code byte} values. Use {@link #nextByte()} to read
 * a value without boxing. {@link #next()} returns the corresponding boxed value.
 *
 * <p>The cursor is mutable. Traversal is not thread-safe unless an implementation says otherwise.
 * Lazy views such as {@link #skip(long)}, {@link #limit(long)}, and {@link #filter(BytePredicate)}
 * share this iterator's cursor. Traversing a view also advances its source.</p>
 *
 * <p>The factory methods in this class return iterators whose {@link #remove()} method throws
 * {@link UnsupportedOperationException}. Subclasses can override {@code remove()}.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * ByteIterator iter = ByteIterator.of((byte) 1, (byte) 2, (byte) 3);
 * while (iter.hasNext()) {
 *     byte value = iter.nextByte();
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
public abstract class ByteIterator extends ImmutableIterator<Byte> {

    /**
     * Constructs a {@code ByteIterator} for use by subclasses.
     */
    protected ByteIterator() {
    }

    /**
     * The shared empty iterator returned by {@link #empty()}.
     */
    public static final ByteIterator EMPTY = new ByteIterator() {
        @Override
        public boolean hasNext() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if this iterator has no remaining element
         */
        @Override
        public byte nextByte() throws NoSuchElementException {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        @Override
        public byte[] toArray() {
            return N.EMPTY_BYTE_ARRAY;
        }

        @Override
        public long count() {
            return 0;
        }
    };

    /**
     * Returns the shared empty iterator.
     * {@link #hasNext()} always returns {@code false}, and {@link #nextByte()} always
     * throws {@link NoSuchElementException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.empty();
     * iter.hasNext();   // false
     * }</pre>
     *
     * @return the empty {@code ByteIterator}
     * @see #EMPTY
     */
    @SuppressWarnings("SameReturnValue")
    public static ByteIterator empty() {//NOSONAR
        return EMPTY;
    }

    /**
     * Returns an iterator over the array in index order.
     * The iterator reads directly from the array, so changes to unread elements are visible.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] values = {1, 2, 3};
     * ByteIterator iter = ByteIterator.of(values);
     * iter.count();   // 3
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @return an iterator over the array, or an empty iterator if {@code a} is {@code null} or empty
     */
    public static ByteIterator of(final byte... a) {
        return N.isEmpty(a) ? EMPTY : of(a, 0, a.length);
    }

    /**
     * Returns an iterator over the array from {@code fromIndex} inclusive to {@code toIndex} exclusive.
     * The iterator reads directly from the array, so changes to unread elements are visible.
     * A {@code null} array has length zero for range checks.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] values = {1, 2, 3};
     * ByteIterator iter = ByteIterator.of(values, 1, 3);
     * iter.nextByte();   // 2
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return an iterator over the range, or an empty iterator if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex},
     *         or {@code toIndex} exceeds the array length
     */
    public static ByteIterator of(final byte[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (a == null || fromIndex == toIndex) {
            return EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ArrayIterator extends ByteIterator {
            private byte[] arr;
            private int cursor;
            private final int endIndex;

            ArrayIterator(final byte[] arr, final int startIndex, final int endIndex) {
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
            public byte nextByte() throws NoSuchElementException {
                if (cursor >= endIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final byte result = arr[cursor++];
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
            public byte[] toArray() {
                if (cursor >= endIndex) {
                    return N.EMPTY_BYTE_ARRAY;
                }

                final byte[] ret = N.copyOfRange(arr, cursor, endIndex);
                cursor = endIndex;
                arr = null;
                return ret;
            }

            @Override
            public ByteList toList() {
                if (cursor >= endIndex) {
                    return new ByteList();
                }

                final ByteList ret = ByteList.of(N.copyOfRange(arr, cursor, endIndex));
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
     * {@link #hasNext()}, {@link #nextByte()}, or {@link #count()}. The supplier is called at most once.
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
     * ByteIterator iter = ByteIterator.defer(() -> ByteIterator.of((byte) 1, (byte) 2, (byte) 3));
     * iter.hasNext();   // invokes the supplier and returns true
     * iter.nextByte();   // 1
     * }</pre>
     *
     * @param iteratorSupplier the supplier of the source iterator
     * @return a lazily initialized {@code ByteIterator}
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}
     */
    public static ByteIterator defer(final Supplier<? extends ByteIterator> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        return new DeferredIterator(iteratorSupplier);
    }

    private static final class DeferredIterator extends ByteIterator implements Forwarding {
        private final DeferredSource<ByteIterator> deferred;

        DeferredIterator(final Supplier<? extends ByteIterator> supplier) {
            deferred = new DeferredSource<>(supplier);
        }

        @Override
        DeferredSource<?> deferredSource() {
            return deferred;
        }

        @Override
        public ByteIterator input() {
            return deferred.peek();
        }

        @Override
        public ByteIterator prepareInput() {
            return deferred.resolve(this);
        }

        @Override
        public boolean hasNext() {
            return deferred.resolve(this).hasNext();
        }

        @Override
        public byte nextByte() {
            return deferred.resolve(this).nextByte();
        }

        @Override
        public byte[] toArray() {
            return deferred.resolve(this).toArray();
        }

        @Override
        public ByteList toList() {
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
        public <E extends Exception> void foreachRemaining(final Throwables.ByteConsumer<E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);
            deferred.resolve(this).foreachRemaining(action);
        }

        @Override
        public <E extends Exception> void foreachIndexed(final Throwables.IntByteConsumer<E> action) throws IllegalArgumentException, IllegalStateException, E {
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
     * ByteIterator iter = ByteIterator.generate(() -> (byte) 1);
     * iter.limit(3).toList();   // [1, 1, 1]
     * }</pre>
     *
     * @param supplier the supplier of each element
     * @return an infinite {@code ByteIterator}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}
     * @see #generate(BooleanSupplier, ByteSupplier)
     */
    public static ByteIterator generate(final ByteSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        return new ByteIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public byte nextByte() {
                return supplier.getAsByte();
            }
        };
    }

    /**
     * Returns an iterator that generates elements while {@code hasNext} returns {@code true}.
     * The iterator caches a positive result until {@link #nextByte()} produces an element.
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
     * ByteIterator iter = ByteIterator.generate(
     *     () -> count[0] < 3,
     *     () -> (byte)(count[0]++)
     * );
     * // Generates 0, 1, 2
     * }</pre>
     *
     * @param hasNext the condition for generating another element
     * @param supplier the supplier of each element
     * @return an iterator that generates elements on demand
     * @throws IllegalArgumentException if {@code hasNext} or {@code supplier} is {@code null}
     */
    public static ByteIterator generate(final BooleanSupplier hasNext, final ByteSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ConditionalGeneratorIterator extends ByteIterator {
            private BooleanSupplier hasNextSupplier;
            private ByteSupplier valueSupplier;
            private boolean ready;
            private boolean active;

            ConditionalGeneratorIterator(final BooleanSupplier hasNextSupplier, final ByteSupplier valueSupplier) {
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
            public byte nextByte() throws NoSuchElementException {
                if (!ready && !hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                checkSelection(active);
                return produce();
            }

            private byte produce() {
                // Preserve the approval if the value supplier fails and the caller retries.
                active = true;
                try {
                    final byte value = valueSupplier.getAsByte();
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
     * Returns the next {@code byte} value boxed as a {@link Byte}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2);
     * Byte boxed = iter.next();          // returns Byte.valueOf((byte)1)
     * byte primitive = iter.nextByte();  // returns (byte)2
     * }</pre>
     *
     * @return the next boxed value
     * @throws NoSuchElementException if no elements remain
     * @deprecated Use {@link #nextByte()} to avoid boxing.
     */
    @Deprecated
    @Override
    public Byte next() throws NoSuchElementException {
        return nextByte();
    }

    /**
     * Returns the next {@code byte} value and advances the cursor.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2, (byte)3);
     * byte first = iter.nextByte();   // returns 1
     * byte second = iter.nextByte();  // returns 2
     * }</pre>
     *
     * @return the next {@code byte} value
     * @throws NoSuchElementException if no elements remain
     */
    public abstract byte nextByte() throws NoSuchElementException;

    @Override
    long advanceBatch(final long limit) {
        if (!hasNext()) {
            return 0;
        }

        nextByte();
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
     * ByteIterator iter = ByteIterator.of((byte) 1, (byte) 2, (byte) 3);
     * ByteIterator skipped = iter.skip(1);
     * skipped.nextByte();   // 2
     * iter.nextByte();   // 3
     * }</pre>
     *
     * @param n the number of elements to skip
     * @return this iterator if {@code n == 0} or this iterator is {@link #EMPTY}, otherwise a view
     *         that skips the requested elements
     * @throws IllegalArgumentException if {@code n} is negative
     * @see #limit(long)
     */
    public ByteIterator skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0 || this == EMPTY) {
            return this;
        }

        return new SkippedIterator(this, n);
    }

    private static final class SkippedIterator extends ByteIterator implements Skip {
        private ByteIterator iter;
        private long offset;

        SkippedIterator(final ByteIterator iter, final long offset) {
            this.iter = iter;
            this.offset = offset;
        }

        @Override
        public ByteIterator input() {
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
        public byte nextByte() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return iter.nextByte();
        }

        @Override
        public byte[] toArray() {
            if (!skipRemaining()) {
                return N.EMPTY_BYTE_ARRAY;
            }

            return iter.toArray();
        }

        @Override
        public ByteList toList() {
            if (!skipRemaining()) {
                return new ByteList();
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
        public <E extends Exception> void foreachRemaining(final Throwables.ByteConsumer<E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (skipRemaining()) {
                iter.foreachRemaining(action);
            }
        }

        @Override
        public <E extends Exception> void foreachIndexed(final Throwables.IntByteConsumer<E> action) throws IllegalArgumentException, IllegalStateException, E {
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
     * ByteIterator iter = ByteIterator.of((byte) 1, (byte) 2, (byte) 3);
     * iter.limit(2).toList();   // [1, 2]
     * iter.nextByte();   // 3
     * }</pre>
     *
     * @param count the maximum number of elements to return
     * @return a view of at most {@code count} elements, or an empty iterator if {@code count == 0}
     * @throws IllegalArgumentException if {@code count} is negative
     * @see #skip(long)
     */
    public ByteIterator limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        return count == 0 || this == EMPTY ? EMPTY : new LimitedIterator(this, count);
    }

    private static final class LimitedIterator extends ByteIterator implements Limit<ByteIterator> {
        private ByteIterator iter;
        private long offset;
        private long remaining;

        LimitedIterator(final ByteIterator iter, final long remaining) {
            this.iter = iter;
            offset = Skip.initialOffset(iter);
            this.remaining = remaining;
        }

        @Override
        public ByteIterator input() {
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
        public byte nextByte() {
            final ByteIterator source = requireRead(true);
            boolean delivered = false;
            try {
                final byte result = source.nextByte();
                delivered = true;
                return result;
            } finally {
                finishRead(delivered ? 1 : 0);
            }
        }

        @Override
        public ByteList toList() {
            // Check remaining == 0 and reserve up to 'remaining' slots while resolving any deferred factory, consistent with countLimited().
            if (currentInput(remaining) == null) {
                return new ByteList();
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
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2, (byte)3, (byte)4, (byte)5);
     * ByteIterator evens = iter.filter(b -> b % 2 == 0);
     * byte[] result = evens.toArray();   // returns [2, 4]
     * }</pre>
     *
     * @param predicate the condition to test for each element
     * @return a view of the matching elements
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     */
    public ByteIterator filter(final BytePredicate predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (this == EMPTY) {
            return EMPTY;
        }

        return new FilterIterator(this, predicate);
    }

    // Static nested class avoids a synthetic this$0 reference to the enclosing iterator,
    // allowing cleared iter/pred fields to release upstream iterators for GC on exhaustion.
    private static final class FilterIterator extends ByteIterator implements FilterStage {
        private final byte depth;
        private ByteIterator iter;
        private BytePredicate pred;
        private byte state;
        private byte next;

        FilterIterator(final ByteIterator iter, final BytePredicate pred) {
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
                    final byte value = iter.nextByte();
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
        public byte nextByte() throws NoSuchElementException {
            if (state != BUFFERED && !hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            state = UNBUFFERED;

            return next;
        }
    }

    /**
     * Consumes the remaining elements and returns them in iteration order
     * as a {@code byte[]}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte) 1, (byte) 2, (byte) 3);
     * iter.nextByte();   // 1
     * byte[] rest = iter.toArray();   // [2, 3]
     * }</pre>
     *
     * @return an array of the remaining elements, or an empty array if none remain
     * @throws ArithmeticException if the known result size exceeds the maximum supported array length
     * @see #toList()
     */
    @SuppressWarnings("deprecation")
    public byte[] toArray() {
        return toList().trimToSize().internalArray();
    }

    /**
     * Consumes the remaining elements and collects them into a mutable {@link ByteList}
     * in iteration order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte) 1, (byte) 2, (byte) 3);
     * ByteList values = iter.toList();   // [1, 2, 3]
     * iter.hasNext();   // false
     * }</pre>
     *
     * @return a mutable list of the remaining elements, or an empty list if none remain
     * @throws ArithmeticException if the known result size exceeds the maximum supported array length
     * @see #toArray()
     */
    public ByteList toList() {
        if (!hasNext()) {
            return new ByteList();
        }

        final long remaining = remainingForCopy();
        final ByteList list = remaining < 0 ? new ByteList() : new ByteList(N.checkedResultSize(remaining));

        do {
            list.add(nextByte());
        } while (hasNext());

        return list;
    }

    /**
     * Counts and consumes the remaining elements without boxing them.
     * On normal completion, the cursor is at the end of the iteration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte) 1, (byte) 2, (byte) 3);
     * iter.nextByte();   // 1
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
            nextByte();
            result++;
        }

        return result;
    }

    /**
     * Returns a {@link ByteStream} over the remaining elements.
     *
     * <p>The stream shares this iterator's cursor and reads elements as needed.
     * A short-circuiting operation may leave elements unconsumed. Avoid using this
     * iterator independently while traversing the stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2, (byte)3);
     * ByteStream stream = iter.stream();
     * int sum = stream.sum();   // returns 6
     * }</pre>
     *
     * @return a stream backed by this iterator
     */
    public ByteStream stream() {
        return ByteStream.of(this);
    }

    /**
     * Returns a lazy view that pairs each remaining element with a zero-based index.
     * Equivalent to {@link #indexed(long) indexed(0)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte) 1, (byte) 2, (byte) 3);
     * ObjIterator<IndexedByte> indexed = iter.indexed();
     * indexed.next().index();   // 0
     * }</pre>
     *
     * @return an {@link ObjIterator} of {@link IndexedByte} values starting at index zero
     * @see #indexed(long)
     */
    @Beta
    public ObjIterator<IndexedByte> indexed() {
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
     * ByteIterator iter = ByteIterator.of((byte) 1, (byte) 2, (byte) 3);
     * ObjIterator<IndexedByte> indexed = iter.indexed(10);
     * indexed.next().index();   // 10
     * }</pre>
     *
     * @param startIndex the index of the first remaining element
     * @return an {@link ObjIterator} of {@link IndexedByte} values starting at {@code startIndex}
     * @throws IllegalArgumentException if {@code startIndex} is negative
     * @see #indexed()
     */
    @Beta
    public ObjIterator<IndexedByte> indexed(final long startIndex) throws IllegalArgumentException {
        N.checkArgNotNegative(startIndex, cs.startIndex);

        if (this == EMPTY) {
            return ObjIterator.empty();
        }

        return new Iterators.IndexedIterator<>(this, startIndex) {
            @Override
            IndexedByte readIndexed() {
                return IndexedByte.of(source.nextByte(), claimIndex());
            }
        };
    }

    /**
     * Applies {@code action} to each remaining element, boxing each {@code byte} value
     * as a {@link Byte}. Traversal stops when the iterator is exhausted or the action throws.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte) 1, (byte) 2, (byte) 3);
     * iter.forEachRemaining(System.out::println);   // boxes each value
     * }</pre>
     *
     * @param action the action to perform on each remaining element
     * @throws NullPointerException if {@code action} is {@code null}
     * @deprecated Use {@link #foreachRemaining(Throwables.ByteConsumer)} to avoid boxing.
     */
    @Deprecated
    @Override
    public void forEachRemaining(final java.util.function.Consumer<? super Byte> action) throws NullPointerException {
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
     * ByteIterator iter = ByteIterator.of((byte) 1, (byte) 2, (byte) 3);
     * iter.foreachRemaining(System.out::println);
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each remaining element
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws E if the action throws an exception
     * @see #foreachIndexed(Throwables.IntByteConsumer)
     */
    public <E extends Exception> void foreachRemaining(final Throwables.ByteConsumer<E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);//NOSONAR

        while (hasNext()) {
            action.accept(nextByte());
        }
    }

    /**
     * Applies {@code action} to the index and value of each remaining element.
     * The first remaining element has index zero, even if earlier elements have been consumed.
     * Traversal stops when the iterator is exhausted or the action throws.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte) 1, (byte) 2, (byte) 3);
     * iter.nextByte();   // 1
     * iter.foreachIndexed((index, value) -> System.out.println(index + "=" + value));
     * // Prints 0=2 and 1=3 on separate lines.
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each index and value
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws IllegalStateException if a remaining element would require an index greater than {@link Integer#MAX_VALUE}
     * @throws E if the action throws an exception
     * @see #foreachRemaining(Throwables.ByteConsumer)
     */
    public <E extends Exception> void foreachIndexed(final Throwables.IntByteConsumer<E> action) throws IllegalArgumentException, IllegalStateException, E {
        N.checkArgNotNull(action, cs.action);

        int idx = 0;

        while (hasNext()) {
            if (idx < 0) {
                throw new IllegalStateException("Index overflow: iterator has more than Integer.MAX_VALUE elements");
            }

            action.accept(idx, nextByte());

            idx++;
        }
    }
}
