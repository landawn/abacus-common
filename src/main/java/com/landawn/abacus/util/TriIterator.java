/*
 * Copyright (c) 2018, Haiyang Li.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.landawn.abacus.util;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.function.IntObjConsumer;
import com.landawn.abacus.util.function.TriConsumer;
import com.landawn.abacus.util.function.TriFunction;
import com.landawn.abacus.util.function.TriPredicate;
import com.landawn.abacus.util.stream.Stream;

/**
 * An abstract, single-use iterator over triples of values of types {@code A}, {@code B}, and {@code C}.
 * Its position advances as elements are consumed; the iterator is read-only only in the sense that
 * {@link #remove()} is unsupported, not that its iteration state is immutable.
 *
 * <p>Each call to {@link #next()} returns a {@link Triple}{@code <A, B, C>} holding the
 * three values together. The component-wise {@link #forEachRemaining(TriConsumer)} and
 * {@link #foreachRemaining(Throwables.TriConsumer)} variants accept the three components
 * directly, avoiding the creation of intermediate {@code Triple} objects.</p>
 *
 * <p>Static factory methods support creation from arrays, iterables, and generator functions.
 * Transformation methods such as {@link #skip(long)}, {@link #limit(long)}, {@link #filter(TriPredicate)}, and
 * {@link #map(TriFunction)} are provided for common pipeline operations. Materialization
 * methods such as {@link #unzipToLists(Supplier)}, {@link #unzipToSets(Supplier)}, and
 * {@link #unzipToCollections(Supplier, Supplier, Supplier)} consume the remaining triples
 * and split the three components into separate result collections.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * String[] names = {"Alice", "Bob"};
 * Integer[] ages  = {25, 30};
 * Boolean[] active = {true, false};
 *
 * TriIterator<String, Integer, Boolean> iter = TriIterator.zip(names, ages, active);
 * iter.forEachRemaining((name, age, isActive) ->
 *     System.out.println(name + ", " + age + ", " + isActive));
 * }</pre>
 *
 * @param <A> the first type of elements returned by this iterator
 * @param <B> the second type of elements returned by this iterator
 * @param <C> the third type of elements returned by this iterator
 *
 * @see Triple
 * @see BiIterator
 * @see com.landawn.abacus.util.Iterators
 * @see com.landawn.abacus.util.Enumerations
 */
@SuppressWarnings("java:S6548")
public abstract class TriIterator<A, B, C> extends ImmutableIterator<Triple<A, B, C>> {

    // Reused holders are not cleared after each element solely for GC, matching BiIterator and the iterator/stream policy.
    // Generator output is still cleared BEFORE its callback so partially assigned triples cannot retain stale components.

    /**
     * Constructs a new {@code TriIterator}.
     * Intended for use by subclasses only.
     */
    protected TriIterator() {
    }

    /**
     * Resets the reused output holder to three {@code null} values, so that a component the
     * generator does not set is {@code null} rather than a leftover from the previous iteration.
     *
     * @param output the holder to clear
     */
    private static void clearOutput(final Triple<?, ?, ?> output) {
        output.set(null, null, null);
    }

    /**
     * A singleton empty TriIterator instance that contains no elements.
     * This iterator's hasNext() always returns {@code false}, and any attempt to retrieve elements throws NoSuchElementException.
     *
     * @see #empty()
     */
    @SuppressWarnings("rawtypes")
    private static final TriIterator EMPTY = new TriIterator() {
        @Override
        public boolean hasNext() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if this iterator has no remaining element
         */
        @Override
        public Object next() throws NoSuchElementException {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        /**
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws NoSuchElementException if {@code action} is non-null, because this iterator is empty
         */
        @Override
        protected void next(final Throwables.TriConsumer action) throws IllegalArgumentException, NoSuchElementException {
            // Validated before exhaustion is reported, so that a null action is rejected here exactly as the
            // other next(action) implementations in this class reject it - with IllegalArgumentException.
            N.checkArgNotNull(action, cs.action);

            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        /**
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         */
        @Override
        public void forEachRemaining(final TriConsumer action) throws IllegalArgumentException {
            N.checkArgNotNull(action, cs.action);

            // It's empty. Nothing to do.
        }

        /**
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         */
        @Override
        public void foreachRemaining(final Throwables.TriConsumer action) throws IllegalArgumentException {
            N.checkArgNotNull(action, cs.action);

            // It's empty. Nothing to do.
        }

        /**
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         */
        @Override
        public ObjIterator map(final TriFunction mapper) throws IllegalArgumentException {
            N.checkArgNotNull(mapper, cs.mapper);

            return ObjIterator.empty();
        }

        @Override
        public long count() {
            return 0;
        }

        @Override
        public Stream stream() {
            return Stream.empty();
        }

        @Override
        public Triple[] toArray() {
            return Triple.emptyArray();
        }

        @Deprecated
        @Override
        public Object[] toArray(final Object[] a) {
            N.requireNonNull(a, cs.a);

            if (a.length > 0) {
                a[0] = null;
            }

            return a;
        }

        @Override
        public List toList() {
            return new ArrayList<>(0);
        }
    };

    /**
     * Returns an empty TriIterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriIterator<String, Integer, Boolean> iter = TriIterator.empty();
     * boolean has = iter.hasNext();                                 // returns false
     * List<Triple<String, Integer, Boolean>> list = iter.toList();  // returns empty list
     * }</pre>
     *
     * <p>This is a singleton instance that is reused for all empty TriIterator requests,
     * making it efficient for representing empty iterations.</p>
     *
     * @param <A> the first type of elements returned by this iterator
     * @param <B> the second type of elements returned by this iterator
     * @param <C> the third type of elements returned by this iterator
     * @return an empty {@code TriIterator}; {@link #hasNext()} always returns {@code false}
     */
    @SuppressWarnings("unchecked")
    public static <A, B, C> TriIterator<A, B, C> empty() {
        return EMPTY;
    }

    /**
     * Generates an infinite {@code TriIterator} instance with the provided output Consumer.
     * The output Consumer is responsible for producing the next {@code Triple<A, B, C>} on each iteration.
     *
     * <p><strong>Warning:</strong> This method creates an infinite iterator. Always use with
     * {@link #limit(long)} or other terminating operations to avoid infinite loops.</p>
     *
     * <p>The same mutable output holder is reused internally and is cleared to three {@code null}
     * values before every invocation. The consumer must not retain that holder; each returned
     * {@link Triple} is a separate shallow snapshot of the values populated for that iteration.</p>
     *
     * <p>The holder is cleared before calling {@code output}; it is not cleared after consumption.
     * It may retain the most recently generated values, including values written before an exception,
     * until the next call to {@code output} or until the iterator becomes unreachable.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * AtomicInteger counter = new AtomicInteger(0);
     * TriIterator<Integer, Integer, Integer> iter = TriIterator.<Integer, Integer, Integer>generate(triple -> {
     *     int n = counter.getAndIncrement();
     *     triple.setLeft(n);
     *     triple.setMiddle(n * 2);
     *     triple.setRight(n * 3);
     * });
     * // Use with limit to avoid infinite iteration
     * iter.limit(10).forEachRemaining((a, b, c) -> System.out.println(a + ", " + b + ", " + c));
     * }</pre>
     *
     * @param <A> the first type of elements returned by this iterator
     * @param <B> the second type of elements returned by this iterator
     * @param <C> the third type of elements returned by this iterator
     * @param output a {@link java.util.function.Consumer Consumer} that accepts a {@code Triple<A, B, C>} and populates it with the next values on each iteration
     * @return a {@code TriIterator<A, B, C>} that uses the provided {@code output} consumer to generate its elements
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @see #generate(BooleanSupplier, Consumer)
     * @see #generate(int, int, IntObjConsumer)
     */
    public static <A, B, C> TriIterator<A, B, C> generate(final Consumer<Triple<A, B, C>> output) throws IllegalArgumentException {
        N.checkArgNotNull(output, cs.output);

        return generate(com.landawn.abacus.util.function.BooleanSupplier.TRUE, output);
    }

    /**
     * Generates a TriIterator instance with the provided hasNext BooleanSupplier and output Consumer.
     * The hasNext BooleanSupplier is used to determine if the iterator has more elements.
     * The output Consumer is responsible for producing the next {@code Triple<A, B, C>} on each iteration.
     *
     * <p>This method allows creating custom iterators with controlled termination logic.
     * The output consumer should populate the provided Triple object with new values on each call.
     * The holder is reused and cleared to three {@code null} values before each invocation, so an
     * omitted component is {@code null}, never a value left by the previous iteration. The holder
     * must not be retained by the consumer. Once {@code hasNext} returns {@code false}, the iterator
     * is permanently exhausted.</p>
     *
     * <p>Invoking {@code output} consumes the cached positive availability result even if the
     * consumer throws, so the next call asks {@code hasNext} again. Unlike
     * {@link #generate(int, int, IntObjConsumer)}, which retries a failed index, the failed slot is not
     * re-run: {@code output} typically advances a source of its own, as {@link #unzip(Iterator, BiConsumer)}
     * does, so running it again would not reproduce the failed element. External state changes and partial
     * source consumption performed by a failing consumer cannot be rolled back.</p>
     *
     * <p>The holder is cleared before calling {@code output}; it is not cleared after consumption.
     * It may retain the most recently generated values, including values written before an exception,
     * until the next call to {@code output} or until the iterator becomes unreachable.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * AtomicInteger counter = new AtomicInteger(0);
     * TriIterator<Integer, String, Boolean> iter = TriIterator.generate(
     *     () -> counter.get() < 5,
     *     triple -> {
     *         int n = counter.getAndIncrement();
     *         triple.setLeft(n);
     *         triple.setMiddle("Item " + n);
     *         triple.setRight(n % 2 == 0);
     *     }
     * );
     * iter.forEachRemaining((num, str, bool) ->
     *     System.out.println(num + ": " + str + " (even: " + bool + ")"));
     * }</pre>
     *
     * @param <A> the first type of elements returned by this iterator
     * @param <B> the second type of elements returned by this iterator
     * @param <C> the third type of elements returned by this iterator
     * @param hasNext a {@link BooleanSupplier} that returns {@code true} if the iterator has more elements
     * @param output a {@link java.util.function.Consumer Consumer} that accepts a {@code Triple<A, B, C>} and populates it with the next values on each iteration
     * @return a {@code TriIterator<A, B, C>} driven by the provided {@code hasNext} and {@code output}
     * @throws IllegalArgumentException if any of {@code hasNext}, {@code output} is {@code null}.
     */
    public static <A, B, C> TriIterator<A, B, C> generate(final BooleanSupplier hasNext, final Consumer<Triple<A, B, C>> output)
            throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(output, cs.output);

        return new TriIterator<>() {
            private final Triple<A, B, C> tmp = new Triple<>();
            private boolean hasNextFlag = false;
            private boolean exhausted = false;

            @Override
            public boolean hasNext() {
                if (!hasNextFlag && !exhausted) {
                    if (hasNext.getAsBoolean()) {
                        hasNextFlag = true;
                    } else {
                        exhausted = true;
                    }
                }

                return hasNextFlag;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Triple<A, B, C> next() throws NoSuchElementException {
                if (!(hasNextFlag || hasNext())) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextFlag = false; // The available element is handed to the producer.
                clearOutput(tmp);
                output.accept(tmp);

                return Triple.of(tmp.left(), tmp.middle(), tmp.right());
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws NoSuchElementException if no triple remains
             * @throws E if action throws while consuming the next triple
             */
            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);

                if (!(hasNextFlag || hasNext())) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextFlag = false; // The available element is handed to the producer.
                clearOutput(tmp);
                output.accept(tmp);

                action.accept(tmp.left(), tmp.middle(), tmp.right());
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             */
            @Override
            public void forEachRemaining(final TriConsumer<? super A, ? super B, ? super C> action) throws IllegalArgumentException {
                N.checkArgNotNull(action, cs.action);

                while (hasNextFlag || (!exhausted && hasNext.getAsBoolean())) {
                    hasNextFlag = false;
                    clearOutput(tmp);
                    output.accept(tmp);

                    action.accept(tmp.left(), tmp.middle(), tmp.right());
                }

                exhausted = true;
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws E if {@code action} throws while consuming a triple
             */
            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (hasNextFlag || (!exhausted && hasNext.getAsBoolean())) {
                    hasNextFlag = false;
                    clearOutput(tmp);
                    output.accept(tmp);

                    action.accept(tmp.left(), tmp.middle(), tmp.right());
                }

                exhausted = true;
            }

            /**
             * @throws IllegalArgumentException if {@code mapper} is {@code null}.
             */
            @Override
            public <R> ObjIterator<R> map(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) throws IllegalArgumentException {
                N.checkArgNotNull(mapper, cs.mapper);

                return new ObjIterator<>() {
                    @Override
                    public boolean hasNext() {
                        if (!hasNextFlag && !exhausted) {
                            if (hasNext.getAsBoolean()) {
                                hasNextFlag = true;
                            } else {
                                exhausted = true;
                            }
                        }

                        return hasNextFlag;
                    }

                    /**
                     * {@inheritDoc}
                     * @throws NoSuchElementException if this iterator has no remaining element
                     */
                    @Override
                    public R next() throws NoSuchElementException {
                        if (!(hasNextFlag || hasNext())) {
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNextFlag = false; // The available element is handed to the producer.
                        clearOutput(tmp);
                        output.accept(tmp);

                        return mapper.apply(tmp.left(), tmp.middle(), tmp.right());
                    }
                };
            }
        };
    }

    /**
     * Generates a TriIterator instance with the provided fromIndex, toIndex, and output IntObjConsumer.
     * The fromIndex and toIndex define the range and size of the returned iterator.
     * The output IntObjConsumer is responsible for producing the next {@code Triple<A, B, C>} on each iteration,
     * receiving the current index and a Triple to populate.
     *
     * <p>This is useful for generating indexed sequences where each triple depends on its position.</p>
     *
     * <p>The mutable output holder is reused and cleared before every invocation. The cursor advances only
     * after {@code output} returns successfully; if it throws, the exception propagates to the caller, the
     * index is <i>not</i> consumed, and a later call re-invokes {@code output} for the same index. A
     * generator that fails deterministically at some index therefore keeps failing there rather than
     * silently skipping that triple; guard against that in the generator if a failure should be skipped
     * instead of retried. External side effects performed by a failing consumer cannot be rolled back.</p>
     *
     * <p>The holder is cleared before calling {@code output}; it is not cleared after consumption.
     * It may retain the most recently generated values, including values written before an exception,
     * until the next call to {@code output} or until the iterator becomes unreachable.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriIterator<Integer, String, Double> iter = TriIterator.generate(0, 5, (index, triple) -> {
     *     triple.setLeft(index);
     *     triple.setMiddle("Index: " + index);
     *     triple.setRight(Math.sqrt(index));
     * });
     * iter.forEachRemaining((idx, str, sqrt) ->
     *     System.out.println(str + " -> sqrt = " + sqrt));
     * }</pre>
     *
     * @param <A> the first type of elements returned by this iterator
     * @param <B> the second type of elements returned by this iterator
     * @param <C> the third type of elements returned by this iterator
     * @param fromIndex the starting index of the iteration range (inclusive)
     * @param toIndex the ending index of the iteration range (exclusive)
     * @param output an {@link IntObjConsumer} that accepts the current integer index and a {@code Triple<A, B, C>} to populate on each iteration
     * @return a {@code TriIterator<A, B, C>} that iterates over indices {@code [fromIndex, toIndex)} and populates each triple via {@code output}
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative or {@code fromIndex} is greater than {@code toIndex}
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     */
    public static <A, B, C> TriIterator<A, B, C> generate(final int fromIndex, final int toIndex, final IntObjConsumer<Triple<A, B, C>> output)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        // Checked here rather than via N.checkFromToIndex(from, to, Integer.MAX_VALUE): this is an index
        // range, not a view over a container, so the array-oriented "out-of-bounds for length ..." wording
        // that helper produces would be misleading.
        if (fromIndex < 0 || fromIndex > toIndex) {
            throw new IndexOutOfBoundsException(
                    "Invalid index range: fromIndex = " + fromIndex + ", toIndex = " + toIndex + ". Expected: 0 <= fromIndex <= toIndex");
        }

        N.checkArgNotNull(output, cs.output);

        if (fromIndex == toIndex) {
            return empty();
        }

        return new TriIterator<>() {
            private int cursor = fromIndex;
            private final Triple<A, B, C> tmp = new Triple<>();

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Triple<A, B, C> next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                clearOutput(tmp);
                // Advance only AFTER the generator returns: if it throws, the index is not consumed,
                // so a retry re-runs this index rather than silently dropping the triple.
                output.accept(cursor, tmp);
                cursor++;

                return Triple.of(tmp.left(), tmp.middle(), tmp.right());
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws NoSuchElementException if no triple remains
             * @throws E if action throws while consuming the next triple
             */
            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);

                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                clearOutput(tmp);
                // Advance only AFTER the generator returns: if it throws, the index is not consumed,
                // so a retry re-runs this index rather than silently dropping the triple.
                output.accept(cursor, tmp);
                cursor++;

                action.accept(tmp.left(), tmp.middle(), tmp.right());
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             */
            @Override
            public void forEachRemaining(final TriConsumer<? super A, ? super B, ? super C> action) throws IllegalArgumentException {
                N.checkArgNotNull(action, cs.action);

                while (cursor < toIndex) {
                    clearOutput(tmp);
                    output.accept(cursor, tmp);
                    cursor++;

                    action.accept(tmp.left(), tmp.middle(), tmp.right());
                }
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws E if {@code action} throws while consuming a triple
             */
            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (cursor < toIndex) {
                    clearOutput(tmp);
                    output.accept(cursor, tmp);
                    cursor++;

                    action.accept(tmp.left(), tmp.middle(), tmp.right());
                }
            }

            /**
             * @throws IllegalArgumentException if {@code mapper} is {@code null}.
             */
            @Override
            public <R> ObjIterator<R> map(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) throws IllegalArgumentException {
                N.checkArgNotNull(mapper, cs.mapper);

                return new ObjIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return cursor < toIndex;
                    }

                    /**
                     * {@inheritDoc}
                     * @throws NoSuchElementException if this iterator has no remaining element
                     */
                    @Override
                    public R next() throws NoSuchElementException {
                        if (!hasNext()) {
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        clearOutput(tmp);
                        output.accept(cursor, tmp);
                        cursor++;

                        return mapper.apply(tmp.left(), tmp.middle(), tmp.right());
                    }
                };
            }
        };
    }

    /**
     * Zips three arrays into a TriIterator.
     * The resulting TriIterator will iterate over triples of elements from the three arrays.
     * If the arrays have different lengths, the resulting TriIterator will have the length of the shortest array.
     * If any of the arrays is {@code null} or empty, returns an empty TriIterator.
     * Array elements are read lazily as the iterator advances, so changes made to an array before
     * its position is consumed are visible to the iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] names = {"Alice", "Bob", "Charlie"};
     * Integer[] ages = {25, 30, 35};
     * Boolean[] active = {true, false, true};
     * TriIterator<String, Integer, Boolean> iter = TriIterator.zip(names, ages, active);
     * iter.forEachRemaining((name, age, isActive) ->
     *     System.out.println(name + " is " + age + " years old, active: " + isActive));
     * }</pre>
     *
     * @param <A> the type of elements in the first array
     * @param <B> the type of elements in the second array
     * @param <C> the type of elements in the third array
     * @param a the first array, may be {@code null}
     * @param b the second array, may be {@code null}
     * @param c the third array, may be {@code null}
     * @return a TriIterator that combines elements at corresponding positions of the three arrays, or an empty TriIterator if any array is {@code null} or empty
     */
    public static <A, B, C> TriIterator<A, B, C> zip(final A[] a, final B[] b, final C[] c) {
        if (N.isEmpty(a) || N.isEmpty(b) || N.isEmpty(c)) {
            return empty();
        }

        final int len = Math.min(Math.min(a.length, b.length), c.length);

        // Local class avoids synthetic final captures so all three backing arrays can be released on exhaustion.
        final class ArrayZipIterator extends TriIterator<A, B, C> {
            private A[] arrA;
            private B[] arrB;
            private C[] arrC;
            private final int length;
            private int cursor = 0;

            ArrayZipIterator(final A[] arrA, final B[] arrB, final C[] arrC, final int length) {
                this.arrA = arrA;
                this.arrB = arrB;
                this.arrC = arrC;
                this.length = length;
            }

            private void release() {
                arrA = null;
                arrB = null;
                arrC = null;
            }

            @Override
            public boolean hasNext() {
                return cursor < length;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Triple<A, B, C> next() throws NoSuchElementException {
                if (cursor >= length) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int idx = cursor++;
                final A left = arrA[idx];
                final B middle = arrB[idx];
                final C right = arrC[idx];

                if (cursor >= length) {
                    release();
                }

                return Triple.of(left, middle, right);
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws NoSuchElementException if no triple remains
             * @throws E if action throws while consuming the next triple
             */
            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);

                if (cursor >= length) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int idx = cursor++;
                final A left = arrA[idx];
                final B middle = arrB[idx];
                final C right = arrC[idx];

                if (cursor >= length) {
                    release();
                }

                action.accept(left, middle, right);
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             */
            @Override
            public void forEachRemaining(final TriConsumer<? super A, ? super B, ? super C> action) throws IllegalArgumentException {
                N.checkArgNotNull(action, cs.action);

                while (cursor < length) {
                    final int idx = cursor++;
                    final A left = arrA[idx];
                    final B middle = arrB[idx];
                    final C right = arrC[idx];

                    if (cursor >= length) {
                        release();
                    }

                    action.accept(left, middle, right);
                }
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws E if {@code action} throws while consuming a triple
             */
            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (cursor < length) {
                    final int idx = cursor++;
                    final A left = arrA[idx];
                    final B middle = arrB[idx];
                    final C right = arrC[idx];

                    if (cursor >= length) {
                        release();
                    }

                    action.accept(left, middle, right);
                }
            }

            /**
             * @throws IllegalArgumentException if {@code mapper} is {@code null}.
             */
            @Override
            public <R> ObjIterator<R> map(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) throws IllegalArgumentException {
                N.checkArgNotNull(mapper, cs.mapper);

                return new ObjIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return cursor < length;
                    }

                    /**
                     * {@inheritDoc}
                     * @throws NoSuchElementException if this iterator has no remaining element
                     */
                    @Override
                    public R next() throws NoSuchElementException {
                        if (cursor >= length) {
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final int idx = cursor++;
                        final A left = arrA[idx];
                        final B middle = arrB[idx];
                        final C right = arrC[idx];

                        if (cursor >= length) {
                            release();
                        }

                        return mapper.apply(left, middle, right);
                    }
                };
            }

            @Override
            public long count() {
                final int remaining = length - cursor;

                if (remaining <= 0) {
                    return 0;
                }

                cursor = length;
                release();
                return remaining;
            }

            @SuppressWarnings("unchecked")
            @Override
            public Triple<A, B, C>[] toArray() {
                final int remaining = length - cursor;

                if (remaining <= 0) {
                    return Triple.emptyArray();
                }

                final Triple<A, B, C>[] result = new Triple[remaining];
                final A[] localA = arrA;
                final B[] localB = arrB;
                final C[] localC = arrC;
                int i = 0;

                while (cursor < length) {
                    final int idx = cursor++;
                    result[i++] = Triple.of(localA[idx], localB[idx], localC[idx]);
                }

                release();
                return result;
            }

            @Override
            public List<Triple<A, B, C>> toList() {
                final int remaining = length - cursor;

                if (remaining <= 0) {
                    return new ArrayList<>(0);
                }

                final List<Triple<A, B, C>> result = new ArrayList<>(remaining);
                final A[] localA = arrA;
                final B[] localB = arrB;
                final C[] localC = arrC;

                while (cursor < length) {
                    final int idx = cursor++;
                    result.add(Triple.of(localA[idx], localB[idx], localC[idx]));
                }

                release();
                return result;
            }
        }

        return new ArrayZipIterator(a, b, c, len);
    }

    /**
     * Zips three arrays into a TriIterator with specified default values for missing elements.
     * The resulting TriIterator will iterate over triples of elements from the three arrays.
     * If the arrays have different lengths, the resulting TriIterator will continue with the default values
     * for the shorter array until the longest array is exhausted.
     * A {@code null} array is treated as empty; if all three arrays are {@code null} or empty, returns an empty TriIterator.
     * Array elements are read lazily, so changes made before a position is consumed are visible to the iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] names = {"Alice", "Bob"};
     * Integer[] ages = {25, 30, 35};
     * Boolean[] active = {true};
     * TriIterator<String, Integer, Boolean> iter = TriIterator.zip(
     *     names, ages, active, "Unknown", 0, false);
     * iter.forEachRemaining((name, age, isActive) ->
     *     System.out.println(name + ", " + age + ", " + isActive));
     * // Output:
     * // Alice, 25, true
     * // Bob, 30, false     (default for active)
     * // Unknown, 35, false (defaults for name and active)
     * }</pre>
     *
     * @param <A> the type of elements in the first array
     * @param <B> the type of elements in the second array
     * @param <C> the type of elements in the third array
     * @param a the first array, may be {@code null}
     * @param b the second array, may be {@code null}
     * @param c the third array, may be {@code null}
     * @param valueForNoneA the default value for missing elements in the first array
     * @param valueForNoneB the default value for missing elements in the second array
     * @param valueForNoneC the default value for missing elements in the third array
     * @return a TriIterator that combines elements at corresponding positions of the three arrays, using default values for missing elements
     */
    public static <A, B, C> TriIterator<A, B, C> zip(final A[] a, final B[] b, final C[] c, final A valueForNoneA, final B valueForNoneB,
            final C valueForNoneC) {
        if (N.isEmpty(a) && N.isEmpty(b) && N.isEmpty(c)) {
            return empty();
        }

        final int lenA = a == null ? 0 : a.length;
        final int lenB = b == null ? 0 : b.length;
        final int lenC = c == null ? 0 : c.length;
        final int len = Math.max(Math.max(lenA, lenB), lenC);

        // Local class avoids synthetic final captures so shorter arrays are released once passed and all state on exhaustion.
        final class DefaultArrayZipIterator extends TriIterator<A, B, C> {
            private A[] arrA;
            private B[] arrB;
            private C[] arrC;
            private A defaultA;
            private B defaultB;
            private C defaultC;
            private final int lengthA;
            private final int lengthB;
            private final int lengthC;
            private final int length;
            private int cursor = 0;

            DefaultArrayZipIterator(final A[] arrA, final B[] arrB, final C[] arrC, final A defaultA, final B defaultB, final C defaultC, final int lengthA,
                    final int lengthB, final int lengthC, final int length) {
                this.arrA = lengthA > 0 ? arrA : null;
                this.arrB = lengthB > 0 ? arrB : null;
                this.arrC = lengthC > 0 ? arrC : null;
                this.defaultA = defaultA;
                this.defaultB = defaultB;
                this.defaultC = defaultC;
                this.lengthA = lengthA;
                this.lengthB = lengthB;
                this.lengthC = lengthC;
                this.length = length;
            }

            private void releaseAll() {
                arrA = null;
                arrB = null;
                arrC = null;
                defaultA = null;
                defaultB = null;
                defaultC = null;
            }

            private void releaseExhausted() {
                if (cursor >= length) {
                    releaseAll();
                } else {
                    if (cursor >= lengthA) {
                        arrA = null;
                    }
                    if (cursor >= lengthB) {
                        arrB = null;
                    }
                    if (cursor >= lengthC) {
                        arrC = null;
                    }
                }
            }

            @Override
            public boolean hasNext() {
                return cursor < length;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Triple<A, B, C> next() throws NoSuchElementException {
                if (cursor >= length) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int idx = cursor++;
                final A left = idx < lengthA ? arrA[idx] : defaultA;
                final B middle = idx < lengthB ? arrB[idx] : defaultB;
                final C right = idx < lengthC ? arrC[idx] : defaultC;
                releaseExhausted();
                return Triple.of(left, middle, right);
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws NoSuchElementException if no triple remains
             * @throws E if action throws while consuming the next triple
             */
            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);

                if (cursor >= length) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int idx = cursor++;
                final A left = idx < lengthA ? arrA[idx] : defaultA;
                final B middle = idx < lengthB ? arrB[idx] : defaultB;
                final C right = idx < lengthC ? arrC[idx] : defaultC;
                releaseExhausted();
                action.accept(left, middle, right);
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             */
            @Override
            public void forEachRemaining(final TriConsumer<? super A, ? super B, ? super C> action) throws IllegalArgumentException {
                N.checkArgNotNull(action, cs.action);

                while (cursor < length) {
                    final int idx = cursor++;
                    final A left = idx < lengthA ? arrA[idx] : defaultA;
                    final B middle = idx < lengthB ? arrB[idx] : defaultB;
                    final C right = idx < lengthC ? arrC[idx] : defaultC;
                    releaseExhausted();
                    action.accept(left, middle, right);
                }
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws E if {@code action} throws while consuming a triple
             */
            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (cursor < length) {
                    final int idx = cursor++;
                    final A left = idx < lengthA ? arrA[idx] : defaultA;
                    final B middle = idx < lengthB ? arrB[idx] : defaultB;
                    final C right = idx < lengthC ? arrC[idx] : defaultC;
                    releaseExhausted();
                    action.accept(left, middle, right);
                }
            }

            /**
             * @throws IllegalArgumentException if {@code mapper} is {@code null}.
             */
            @Override
            public <R> ObjIterator<R> map(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) throws IllegalArgumentException {
                N.checkArgNotNull(mapper, cs.mapper);

                return new ObjIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return cursor < length;
                    }

                    /**
                     * {@inheritDoc}
                     * @throws NoSuchElementException if this iterator has no remaining element
                     */
                    @Override
                    public R next() throws NoSuchElementException {
                        if (cursor >= length) {
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final int idx = cursor++;
                        final A left = idx < lengthA ? arrA[idx] : defaultA;
                        final B middle = idx < lengthB ? arrB[idx] : defaultB;
                        final C right = idx < lengthC ? arrC[idx] : defaultC;
                        releaseExhausted();
                        return mapper.apply(left, middle, right);
                    }
                };
            }

            @Override
            public long count() {
                final int remaining = length - cursor;

                if (remaining <= 0) {
                    return 0;
                }

                cursor = length;
                releaseAll();
                return remaining;
            }

            @SuppressWarnings("unchecked")
            @Override
            public Triple<A, B, C>[] toArray() {
                final int remaining = length - cursor;

                if (remaining <= 0) {
                    return Triple.emptyArray();
                }

                final Triple<A, B, C>[] result = new Triple[remaining];
                final A[] localA = arrA;
                final B[] localB = arrB;
                final C[] localC = arrC;
                final A defA = defaultA;
                final B defB = defaultB;
                final C defC = defaultC;
                int i = 0;

                while (cursor < length) {
                    final int idx = cursor++;
                    result[i++] = Triple.of(idx < lengthA ? localA[idx] : defA, idx < lengthB ? localB[idx] : defB, idx < lengthC ? localC[idx] : defC);
                }

                releaseAll();
                return result;
            }

            @Override
            public List<Triple<A, B, C>> toList() {
                final int remaining = length - cursor;

                if (remaining <= 0) {
                    return new ArrayList<>(0);
                }

                final List<Triple<A, B, C>> result = new ArrayList<>(remaining);
                final A[] localA = arrA;
                final B[] localB = arrB;
                final C[] localC = arrC;
                final A defA = defaultA;
                final B defB = defaultB;
                final C defC = defaultC;

                while (cursor < length) {
                    final int idx = cursor++;
                    result.add(Triple.of(idx < lengthA ? localA[idx] : defA, idx < lengthB ? localB[idx] : defB, idx < lengthC ? localC[idx] : defC));
                }

                releaseAll();
                return result;
            }
        }

        return new DefaultArrayZipIterator(a, b, c, valueForNoneA, valueForNoneB, valueForNoneC, lenA, lenB, lenC, len);
    }

    /**
     * Zips three iterables into a TriIterator.
     * The resulting TriIterator will iterate over triples of elements from the three iterables.
     * If the iterables have different lengths, the resulting TriIterator will have the length of the shortest iterable.
     * If any of the iterables is {@code null}, returns an empty TriIterator without acquiring iterators from the others.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> names = Arrays.asList("Alice", "Bob", "Charlie");
     * List<Integer> ages = Arrays.asList(25, 30);
     * List<String> cities = Arrays.asList("NYC", "LA", "Chicago");
     * TriIterator<String, Integer, String> iter = TriIterator.zip(names, ages, cities);
     * List<Triple<String, Integer, String>> list = iter.toList(); // stops at shortest: size is 2
     * // list -> [(Alice, 25, NYC), (Bob, 30, LA)]
     *
     * TriIterator<String, Integer, String> none = TriIterator.zip((List<String>) null, ages, cities);
     * boolean has = none.hasNext();                 // returns false (null iterable -> empty)
     * }</pre>
     *
     * @param <A> the type of elements in the first iterable
     * @param <B> the type of elements in the second iterable
     * @param <C> the type of elements in the third iterable
     * @param a the first iterable, may be {@code null}
     * @param b the second iterable, may be {@code null}
     * @param c the third iterable, may be {@code null}
     * @return a TriIterator that combines elements at corresponding positions of the three iterables
     */
    public static <A, B, C> TriIterator<A, B, C> zip(final Iterable<? extends A> a, final Iterable<? extends B> b, final Iterable<? extends C> c) {
        if (a == null || b == null || c == null) {
            return empty();
        }

        return zip(a.iterator(), b.iterator(), c.iterator());
    }

    /**
     * Zips three iterables into a TriIterator with specified default values for missing elements.
     * The resulting TriIterator will iterate over triples of elements from the three iterables.
     * If the iterables have different lengths, the resulting TriIterator will continue with the default values
     * for the shorter iterable until the longest iterable is exhausted.
     * A {@code null} iterable is treated as empty; if all three iterables are {@code null}, returns an empty TriIterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> names = Arrays.asList("Alice", "Bob");
     * List<Integer> ages = Arrays.asList(25, 30, 35);
     * List<Boolean> active = Arrays.asList(true);
     * TriIterator<String, Integer, Boolean> iter = TriIterator.zip(
     *     names, ages, active, "Unknown", 0, false);
     * iter.forEachRemaining((name, age, isActive) ->
     *     System.out.println(name + ", " + age + ", " + isActive));
     * // Output:
     * // Alice, 25, true
     * // Bob, 30, false     (default for active)
     * // Unknown, 35, false (defaults for name and active)
     * }</pre>
     *
     * <p>Inputs are read from left to right. If an input throws, the exception is propagated. Earlier inputs may
     * already have advanced, so subsequent reads may pair elements from different positions.</p>
     *
     * @param <A> the type of elements in the first iterable
     * @param <B> the type of elements in the second iterable
     * @param <C> the type of elements in the third iterable
     * @param a the first iterable, may be {@code null}
     * @param b the second iterable, may be {@code null}
     * @param c the third iterable, may be {@code null}
     * @param valueForNoneA the default value for missing elements in the first iterable
     * @param valueForNoneB the default value for missing elements in the second iterable
     * @param valueForNoneC the default value for missing elements in the third iterable
     * @return a TriIterator that combines elements at corresponding positions of the three iterables, using default values for missing elements
     */
    public static <A, B, C> TriIterator<A, B, C> zip(final Iterable<? extends A> a, final Iterable<? extends B> b, final Iterable<? extends C> c,
            final A valueForNoneA, final B valueForNoneB, final C valueForNoneC) {
        if (a == null && b == null && c == null) {
            return empty();
        }

        return zip(a == null ? null : a.iterator(), b == null ? null : b.iterator(), c == null ? null : c.iterator(), valueForNoneA, valueForNoneB,
                valueForNoneC);
    }

    /**
     * Zips three iterators into a TriIterator.
     * The resulting TriIterator will iterate over triples of elements from the three iterators.
     * If the iterators have different lengths, the resulting TriIterator will have the length of the shortest iterator.
     * If any of the iterators is {@code null}, returns an empty TriIterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> names = Arrays.asList("Alice", "Bob", "Charlie");
     * List<Integer> ages = Arrays.asList(25, 30, 35);
     * List<String> cities = Arrays.asList("NYC", "LA", "Chicago");
     * TriIterator<String, Integer, String> iter = TriIterator.zip(
     *     names.iterator(), ages.iterator(), cities.iterator());
     * iter.forEachRemaining((name, age, city) ->
     *     System.out.println(name + " is " + age + " from " + city));
     * }</pre>
     *
     * <p><b>API Note:</b> the three sources are pulled left-to-right within one step. If pulling the
     * second or third source throws, the elements already taken from the earlier source(s) are lost -
     * the iterators are left out of step and cannot be resynchronised.</p>
     *
     * @param <A> the type of elements in the first iterator
     * @param <B> the type of elements in the second iterator
     * @param <C> the type of elements in the third iterator
     * @param iterA the first iterator, may be {@code null}
     * @param iterB the second iterator, may be {@code null}
     * @param iterC the third iterator, may be {@code null}
     * @return a TriIterator that combines elements at corresponding positions of the three iterators
     */
    public static <A, B, C> TriIterator<A, B, C> zip(final Iterator<? extends A> iterA, final Iterator<? extends B> iterB, final Iterator<? extends C> iterC) {
        if (iterA == null || iterB == null || iterC == null) {
            return empty();
        }

        return new TriIterator<>() {
            private boolean hasNextFlag = false;
            private boolean exhausted = false;

            @Override
            public boolean hasNext() {
                if (!hasNextFlag && !exhausted) {
                    if (iterA.hasNext() && iterB.hasNext() && iterC.hasNext()) {
                        hasNextFlag = true;
                    } else {
                        exhausted = true;
                    }
                }

                return hasNextFlag;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Triple<A, B, C> next() throws NoSuchElementException {
                if (!(hasNextFlag || hasNext())) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextFlag = false; // Reset for the next call

                return Triple.of(iterA.next(), iterB.next(), iterC.next());
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws NoSuchElementException if no triple remains
             * @throws E if action throws while consuming the next triple
             */
            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);

                if (!(hasNextFlag || hasNext())) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextFlag = false; // Reset for the next call

                action.accept(iterA.next(), iterB.next(), iterC.next());
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             */
            @Override
            public void forEachRemaining(final TriConsumer<? super A, ? super B, ? super C> action) throws IllegalArgumentException {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    hasNextFlag = false; // Reset for the next call

                    action.accept(iterA.next(), iterB.next(), iterC.next());
                }
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws E if {@code action} throws while consuming a triple
             */
            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    hasNextFlag = false; // Reset for the next call

                    action.accept(iterA.next(), iterB.next(), iterC.next());
                }
            }

            /**
             * @throws IllegalArgumentException if {@code mapper} is {@code null}.
             */
            @Override
            public <R> ObjIterator<R> map(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) throws IllegalArgumentException {
                N.checkArgNotNull(mapper, cs.mapper);

                return new ObjIterator<>() {
                    @Override
                    public boolean hasNext() {
                        if (!hasNextFlag && !exhausted) {
                            if (iterA.hasNext() && iterB.hasNext() && iterC.hasNext()) {
                                hasNextFlag = true;
                            } else {
                                exhausted = true;
                            }
                        }

                        return hasNextFlag;
                    }

                    /**
                     * {@inheritDoc}
                     * @throws NoSuchElementException if this iterator has no remaining element
                     */
                    @Override
                    public R next() throws NoSuchElementException {
                        if (!(hasNextFlag || hasNext())) {
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNextFlag = false; // Reset for the next call

                        return mapper.apply(iterA.next(), iterB.next(), iterC.next());
                    }
                };
            }
        };
    }

    /**
     * Zips three iterators into a TriIterator with specified default values for missing elements.
     * The resulting TriIterator will iterate over triples of elements from the three iterators.
     * If the iterators have different lengths, the resulting TriIterator will continue with the default values
     * for the shorter iterator until the longest iterator is exhausted.
     * A {@code null} iterator is treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> names = Arrays.asList("Alice", "Bob");
     * List<Integer> ages = Arrays.asList(25, 30, 35);
     * List<String> cities = Arrays.asList("NYC");
     * TriIterator<String, Integer, String> iter = TriIterator.zip(
     *     names.iterator(), ages.iterator(), cities.iterator(),
     *     "Unknown", 0, "N/A");
     * iter.forEachRemaining((name, age, city) ->
     *     System.out.println(name + ", " + age + ", " + city));
     * // Output:
     * // Alice, 25, NYC
     * // Bob, 30, N/A       (default for city)
     * // Unknown, 35, N/A   (defaults for name and city)
     * }</pre>
     *
     * <p>Inputs are read from left to right. If an input throws, the exception is propagated. Earlier inputs may
     * already have advanced, so subsequent reads may pair elements from different positions.</p>
     *
     * @param <A> the type of elements in the first iterator
     * @param <B> the type of elements in the second iterator
     * @param <C> the type of elements in the third iterator
     * @param iterA the first iterator, may be {@code null}
     * @param iterB the second iterator, may be {@code null}
     * @param iterC the third iterator, may be {@code null}
     * @param valueForNoneA the default value for missing elements in the first iterator
     * @param valueForNoneB the default value for missing elements in the second iterator
     * @param valueForNoneC the default value for missing elements in the third iterator
     * @return a TriIterator that combines elements at corresponding positions of the three iterators, using default values for missing elements
     */
    public static <A, B, C> TriIterator<A, B, C> zip(final Iterator<? extends A> iterA, final Iterator<? extends B> iterB, final Iterator<? extends C> iterC,
            final A valueForNoneA, final B valueForNoneB, final C valueForNoneC) {
        if (iterA == null && iterB == null && iterC == null) {
            return empty();
        }

        final Iterator<? extends A> iter1 = iterA == null ? ObjIterator.empty() : iterA;
        final Iterator<? extends B> iter2 = iterB == null ? ObjIterator.empty() : iterB;
        final Iterator<? extends C> iter3 = iterC == null ? ObjIterator.empty() : iterC;

        return new TriIterator<>() {
            private boolean hasNext1 = false;
            // Latch each source independently once it runs dry so shorter iterators are never
            // re-probed on subsequent elements of longer iterators, and each source's hasNext()
            // is called at most once per step.
            private boolean exhausted1 = iterA == null;
            private boolean hasNext2 = false;
            private boolean exhausted2 = iterB == null;
            private boolean hasNext3 = false;
            private boolean exhausted3 = iterC == null;

            private boolean probe1() {
                if (!hasNext1 && !exhausted1) {
                    if (iter1.hasNext()) {
                        hasNext1 = true;
                    } else {
                        exhausted1 = true;
                    }
                }

                return hasNext1;
            }

            private boolean probe2() {
                if (!hasNext2 && !exhausted2) {
                    if (iter2.hasNext()) {
                        hasNext2 = true;
                    } else {
                        exhausted2 = true;
                    }
                }

                return hasNext2;
            }

            private boolean probe3() {
                if (!hasNext3 && !exhausted3) {
                    if (iter3.hasNext()) {
                        hasNext3 = true;
                    } else {
                        exhausted3 = true;
                    }
                }

                return hasNext3;
            }

            private A next1() {
                if (probe1()) {
                    hasNext1 = false;
                    return iter1.next();
                }

                return valueForNoneA;
            }

            private B next2() {
                if (probe2()) {
                    hasNext2 = false;
                    return iter2.next();
                }

                return valueForNoneB;
            }

            private C next3() {
                if (probe3()) {
                    hasNext3 = false;
                    return iter3.next();
                }

                return valueForNoneC;
            }

            @Override
            public boolean hasNext() {
                return probe1() || probe2() || probe3();
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Triple<A, B, C> next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return Triple.of(next1(), next2(), next3());
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws NoSuchElementException if no triple remains
             * @throws E if action throws while consuming the next triple
             */
            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);

                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                action.accept(next1(), next2(), next3());
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             */
            @Override
            public void forEachRemaining(final TriConsumer<? super A, ? super B, ? super C> action) throws IllegalArgumentException {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    action.accept(next1(), next2(), next3());
                }
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws E if {@code action} throws while consuming a triple
             */
            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    action.accept(next1(), next2(), next3());
                }
            }

            /**
             * @throws IllegalArgumentException if {@code mapper} is {@code null}.
             */
            @Override
            public <R> ObjIterator<R> map(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) throws IllegalArgumentException {
                N.checkArgNotNull(mapper, cs.mapper);

                return new ObjIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return probe1() || probe2() || probe3();
                    }

                    /**
                     * {@inheritDoc}
                     * @throws NoSuchElementException if this iterator has no remaining element
                     */
                    @Override
                    public R next() throws NoSuchElementException {
                        if (!hasNext()) {
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        return mapper.apply(next1(), next2(), next3());
                    }
                };
            }
        };
    }

    /**
     * Unzips an iterator of elements into a TriIterator.
     * The resulting TriIterator will iterate over triples of elements produced by the unzip function.
     * If the iterator is {@code null}, an empty TriIterator is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Unzip an iterator of complex objects into three components
     * List<String> data = Arrays.asList("John:Developer:5", "Jane:Manager:8", "Bob:Analyst:3");
     * TriIterator<String, String, Integer> iter = TriIterator.unzip(data.iterator(), (item, triple) -> {
     *     String[] parts = item.split(":");
     *     triple.setLeft(parts[0]);                     // name
     *     triple.setMiddle(parts[1]);                   // role
     *     triple.setRight(Integer.parseInt(parts[2]));  // years
     * });
     * iter.forEachRemaining((name, role, years) ->
     *     System.out.println(name + " works as " + role + " for " + years + " years"));
     * }</pre>
     *
     * @param <T> the type of elements in the input iterator
     * @param <A> the type of elements in the first component of the triple
     * @param <B> the type of elements in the second component of the triple
     * @param <C> the type of elements in the third component of the triple
     * @param iterator the input iterator, may be {@code null}; returns an empty {@code TriIterator} when {@code null}
     * @param unzipFunction a BiConsumer that accepts an element of type T and a {@code Triple<A, B, C>} and populates the triple with the unzipped values
     * @return a TriIterator that iterates over the unzipped elements
     * @throws IllegalArgumentException if {@code unzipFunction} is {@code null}.
     */
    public static <T, A, B, C> TriIterator<A, B, C> unzip(final Iterator<? extends T> iterator, final BiConsumer<? super T, Triple<A, B, C>> unzipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(unzipFunction, cs.unzipFunction);

        if (iterator == null) {
            return TriIterator.empty();
        }

        final BooleanSupplier booleanSupplier = iterator::hasNext;

        final Consumer<Triple<A, B, C>> output = out -> unzipFunction.accept(iterator.next(), out);

        return TriIterator.generate(booleanSupplier, output);
    }

    /**
     * Unzips an iterable of elements into a TriIterator.
     * The resulting TriIterator will iterate over triples of elements produced by the unzip function.
     * If the iterable is {@code null}, an empty TriIterator is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Unzip a list of CSV strings into three separate components
     * List<String> records = Arrays.asList("Alice,25,NYC", "Bob,30,LA", "Charlie,35,Chicago");
     * TriIterator<String, Integer, String> iter = TriIterator.unzip(records, (record, triple) -> {
     *     String[] parts = record.split(",");
     *     triple.setLeft(parts[0]);
     *     triple.setMiddle(Integer.parseInt(parts[1]));
     *     triple.setRight(parts[2]);
     * });
     * iter.forEachRemaining((name, age, city) ->
     *     System.out.println(name + " is " + age + " from " + city));
     * }</pre>
     *
     * @param <T> the type of elements in the input iterable
     * @param <A> the type of elements in the first component of the triple
     * @param <B> the type of elements in the second component of the triple
     * @param <C> the type of elements in the third component of the triple
     * @param iterable the input iterable, may be {@code null}; returns an empty {@code TriIterator} when {@code null}
     * @param unzipFunction a BiConsumer that accepts an element of type T and a {@code Triple<A, B, C>} and populates the triple with the unzipped values
     * @return a TriIterator that iterates over the unzipped elements
     * @throws IllegalArgumentException if {@code unzipFunction} is {@code null}.
     */
    public static <T, A, B, C> TriIterator<A, B, C> unzip(final Iterable<? extends T> iterable, final BiConsumer<? super T, Triple<A, B, C>> unzipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(unzipFunction, cs.unzipFunction);

        if (iterable == null) {
            return TriIterator.empty();
        }

        return unzip(iterable.iterator(), unzipFunction);
    }

    /**
     * Unzips an iterator into three separate collections using the provided unzip function and independent collection suppliers.
     *
     * <p><b>Note:</b> because the iterator's length is unknown, the {@code leftSupplier},
     * {@code middleSupplier}, and {@code rightSupplier} {@code IntFunction}s are always invoked
     * with a size hint of {@code 0}. A pre-allocating supplier such as {@code size -> new ArrayList<>(size)}
     * will therefore be given capacity {@code 0}. Use the {@code Iterable} overload (which extracts
     * the size from a {@code Collection}) when an accurate size hint is required.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> records = Arrays.asList("Alice,25,NYC", "Bob,30,LA").iterator();
     * Triple<Set<String>, List<Integer>, Queue<String>> result = TriIterator.unzip(records, (record, out) -> {
     *     String[] parts = record.split(",");
     *     out.set(parts[0], Integer.parseInt(parts[1]), parts[2]);
     * }, size -> new LinkedHashSet<>(), size -> new ArrayList<>(size), size -> new ArrayDeque<>(size));
     * }</pre>
     *
     * @param <T> the type of elements in the input iterator
     * @param <A> the type of elements in the first output collection
     * @param <B> the type of elements in the second output collection
     * @param <C> the type of elements in the third output collection
     * @param <LC> the type of the first output collection
     * @param <MC> the type of the second output collection
     * @param <RC> the type of the third output collection
     * @param iterator the input iterator, may be {@code null}; returns empty output collections when {@code null}
     * @param unzipFunction a BiConsumer that accepts an element of type T and a {@code Triple<A, B, C>} and populates the triple with the unzipped values
     * @param leftSupplier a function that provides the first output collection; always called with a size hint of {@code 0}
     * @param middleSupplier a function that provides the second output collection; always called with a size hint of {@code 0}
     * @param rightSupplier a function that provides the third output collection; always called with a size hint of {@code 0}
     * @return a {@code Triple} containing the three output collections
     * @throws IllegalArgumentException if any of {@code unzipFunction}, {@code leftSupplier},
     *         {@code middleSupplier}, {@code rightSupplier} is {@code null}, or if any two of the three returned
     *         collections are the same instance.
     * @throws NullPointerException if any of the three suppliers returns {@code null}.
     * @throws UnsupportedOperationException if a triple remains and a supplied output collection does not support adding its component
     */
    public static <T, A, B, C, LC extends Collection<A>, MC extends Collection<B>, RC extends Collection<C>> Triple<LC, MC, RC> unzip(
            final Iterator<? extends T> iterator, final BiConsumer<? super T, Triple<A, B, C>> unzipFunction, final IntFunction<? extends LC> leftSupplier,
            final IntFunction<? extends MC> middleSupplier, final IntFunction<? extends RC> rightSupplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        return unzipToCollections(iterator, unzipFunction, leftSupplier, middleSupplier, rightSupplier, 0);
    }

    /**
     * Unzips an iterable into three separate collections using the provided unzip function and independent collection suppliers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> records = Arrays.asList("Alice,25,NYC", "Bob,30,LA");
     * Triple<Set<String>, List<Integer>, Queue<String>> result = TriIterator.unzip(records, (record, out) -> {
     *     String[] parts = record.split(",");
     *     out.set(parts[0], Integer.parseInt(parts[1]), parts[2]);
     * }, size -> new LinkedHashSet<>(), size -> new ArrayList<>(size), size -> new ArrayDeque<>(size));
     * }</pre>
     *
     * @param <T> the type of elements in the input iterable
     * @param <A> the type of elements in the first output collection
     * @param <B> the type of elements in the second output collection
     * @param <C> the type of elements in the third output collection
     * @param <LC> the type of the first output collection
     * @param <MC> the type of the second output collection
     * @param <RC> the type of the third output collection
     * @param iterable the input iterable, may be {@code null}; returns empty output collections when {@code null}
     * @param unzipFunction a BiConsumer that accepts an element of type T and a {@code Triple<A, B, C>} and populates the triple with the unzipped values
     * @param leftSupplier a function that provides the first output collection
     * @param middleSupplier a function that provides the second output collection
     * @param rightSupplier a function that provides the third output collection
     * @return a {@code Triple} containing the three output collections
     * @throws IllegalArgumentException if any of {@code unzipFunction}, {@code leftSupplier},
     *         {@code middleSupplier}, {@code rightSupplier} is {@code null}, or if any two of the three returned
     *         collections are the same instance.
     * @throws NullPointerException if any of the three suppliers returns {@code null}.
     * @throws UnsupportedOperationException if a triple remains and a supplied output collection does not support adding its component
     */
    public static <T, A, B, C, LC extends Collection<A>, MC extends Collection<B>, RC extends Collection<C>> Triple<LC, MC, RC> unzip(
            final Iterable<? extends T> iterable, final BiConsumer<? super T, Triple<A, B, C>> unzipFunction, final IntFunction<? extends LC> leftSupplier,
            final IntFunction<? extends MC> middleSupplier, final IntFunction<? extends RC> rightSupplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(unzipFunction, cs.unzipFunction);
        N.checkArgNotNull(leftSupplier, cs.leftSupplier);
        N.checkArgNotNull(middleSupplier, cs.middleSupplier);
        N.checkArgNotNull(rightSupplier, cs.rightSupplier);

        final int len = iterable instanceof Collection ? ((Collection<?>) iterable).size() : 0;
        final LC collectionA = N.requireNonNull(leftSupplier.apply(len), "leftSupplier.apply(...)");
        final MC collectionB = N.requireNonNull(middleSupplier.apply(len), "middleSupplier.apply(...)");
        final RC collectionC = N.requireNonNull(rightSupplier.apply(len), "rightSupplier.apply(...)");
        N.checkArgument(collectionA != collectionB && collectionA != collectionC && collectionB != collectionC,
                "Output collections must be distinct instances");

        if (iterable != null) {
            drainUnzipped(iterable.iterator(), unzipFunction, collectionA, collectionB, collectionC);
        }

        return Triple.of(collectionA, collectionB, collectionC);
    }

    private static <T, A, B, C, LC extends Collection<A>, MC extends Collection<B>, RC extends Collection<C>> Triple<LC, MC, RC> unzipToCollections(
            final Iterator<? extends T> iterator, final BiConsumer<? super T, Triple<A, B, C>> unzipFunction, final IntFunction<? extends LC> leftSupplier,
            final IntFunction<? extends MC> middleSupplier, final IntFunction<? extends RC> rightSupplier, final int sizeHint)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(unzipFunction, cs.unzipFunction);
        N.checkArgNotNull(leftSupplier, cs.leftSupplier);
        N.checkArgNotNull(middleSupplier, cs.middleSupplier);
        N.checkArgNotNull(rightSupplier, cs.rightSupplier);

        final LC collectionA = N.requireNonNull(leftSupplier.apply(sizeHint), "leftSupplier.apply(...)");
        final MC collectionB = N.requireNonNull(middleSupplier.apply(sizeHint), "middleSupplier.apply(...)");
        final RC collectionC = N.requireNonNull(rightSupplier.apply(sizeHint), "rightSupplier.apply(...)");
        N.checkArgument(collectionA != collectionB && collectionA != collectionC && collectionB != collectionC,
                "Output collections must be distinct instances");

        if (iterator != null) {
            drainUnzipped(iterator, unzipFunction, collectionA, collectionB, collectionC);
        }

        return Triple.of(collectionA, collectionB, collectionC);
    }

    private static <T, A, B, C> void drainUnzipped(final Iterator<? extends T> iterator, final BiConsumer<? super T, Triple<A, B, C>> unzipFunction,
            final Collection<A> collectionA, final Collection<B> collectionB, final Collection<C> collectionC) {
        if (iterator != null && iterator.hasNext()) {
            final Triple<A, B, C> tmp = new Triple<>();

            do {
                clearOutput(tmp);
                unzipFunction.accept(iterator.next(), tmp);
                collectionA.add(tmp.left());
                collectionB.add(tmp.middle());
                collectionC.add(tmp.right());
            } while (iterator.hasNext());
        }
    }

    /**
     * Retrieves the next triple of elements from this iterator and passes them to the specified action.
     * This is an optimized version of {@link #next()} that avoids creating a Triple object.
     *
     * <p>This protected method is designed for subclass implementations to efficiently process
     * the next triple of elements without the overhead of object creation. The three elements
     * are passed directly to the action consumer.</p>
     *
     * @param <E> the type of exception that the action may throw
     * @param action a TriConsumer that accepts the next three elements from this iterator
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws NoSuchElementException if the iteration has no more elements
     * @throws E if the action throws an exception
     */
    protected abstract <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
            throws IllegalArgumentException, NoSuchElementException, E;

    /**
     * Performs the given action for each remaining element in the iterator until all elements
     * have been processed or the action throws an exception.
     *
     * <p>This overload wraps each triple in a {@link Triple} object before passing it to the action.
     * Prefer {@link #forEachRemaining(TriConsumer)} to avoid creating the unnecessary {@code Triple} objects.</p>
     *
     * @param action the action to be performed for each {@code Triple} element
     * @throws NullPointerException if {@code action} is {@code null}, as specified by {@link java.util.Iterator#forEachRemaining(java.util.function.Consumer)}.
     * @deprecated use {@link #forEachRemaining(TriConsumer)} to avoid creating the unnecessary {@code Triple} objects.
     * @see #forEachRemaining(TriConsumer)
     */
    @Deprecated
    @Override
    public void forEachRemaining(final Consumer<? super Triple<A, B, C>> action) throws NullPointerException {
        N.requireNonNull(action, cs.action);

        super.forEachRemaining(action);
    }

    /**
     * Performs the given action for each remaining element in the iterator until all elements
     * have been processed or the action throws an exception.
     *
     * <p>This is the preferred method for iterating over triples compared to calling {@link #next()}
     * repeatedly, as it avoids the overhead of creating Triple objects. The three elements are passed
     * directly to the action consumer, providing better performance and more convenient access to the
     * individual components.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] names = {"Alice", "Bob", "Charlie"};
     * Integer[] ages = {25, 30, 35};
     * String[] cities = {"NYC", "LA", "Chicago"};
     * TriIterator<String, Integer, String> iter = TriIterator.zip(names, ages, cities);
     * iter.forEachRemaining((name, age, city) ->
     *     System.out.println(name + " (" + age + ") lives in " + city));
     * }</pre>
     *
     * @param action the action to be performed for each remaining triple, must not be {@code null}
     * @throws IllegalArgumentException if {@code action} is {@code null}; the action is validated eagerly,
     *         even when this iterator is already exhausted.
     * @implSpec The default implementation forwards to {@link #foreachRemaining(Throwables.TriConsumer)};
     *           subclasses only need to override it to provide a faster traversal.
     */
    public void forEachRemaining(final TriConsumer<? super A, ? super B, ? super C> action) throws IllegalArgumentException {
        N.checkArgNotNull(action, cs.action);

        foreachRemaining(action);
    }

    /**
     * Performs the given action for each remaining triple in this iterator.
     * This variant supports actions that may throw checked exceptions.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriIterator<String, Integer, String> iter = TriIterator.zip(
     *         List.of("u1", "u2"),
     *         List.of(20, 30),
     *         List.of("A", "B"));
     * iter.foreachRemaining((id, age, level) -> {
     *     System.out.println(id + ": " + age + ", " + level);
     * });
     * }</pre>
     *
     * @param <E> the type of exception that the action may throw
     * @param action the action to be performed for each remaining triple, must not be {@code null}
     * @throws IllegalArgumentException if {@code action} is {@code null}; the action is validated eagerly,
     *         even when this iterator is already exhausted.
     * @throws E if the action throws an exception
     * @implSpec The default implementation repeatedly calls {@link #next(Throwables.TriConsumer)} while
     *           {@link #hasNext()} reports more triples; subclasses only need to override it to provide a
     *           faster traversal.
     */
    public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action) // NOSONAR
            throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        while (hasNext()) {
            next(action);
        }
    }

    private static final Throwables.TriConsumer<Object, Object, Object, RuntimeException> DO_NOTHING = (a, b, c) -> {
        // do nothing;
    };

    /**
     * Returns a new {@code TriIterator} that skips the first {@code n} triples of elements.
     * The resulting iterator will begin iteration after discarding the specified number of elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] nums = {1, 2, 3, 4, 5};
     * String[] strs = {"a", "b", "c", "d", "e"};
     * Boolean[] flags = {true, false, true, false, true};
     * TriIterator<Integer, String, Boolean> iter = TriIterator.zip(nums, strs, flags).skip(2);
     * iter.forEachRemaining((num, str, flag) ->
     *     System.out.println(num + ", " + str + ", " + flag));
     * // Output: (3, c, true), (4, d, false), (5, e, true)
     * }</pre>
     *
     * <p>The triples are skipped lazily, on the first call to {@link #hasNext()}, {@link #next()},
     * or one of the {@code forEachRemaining} variants. Creating a mapped view with {@link #map(TriFunction)}
     * also remains lazy; accessing that view triggers the skip. Calling {@code skip(n)} itself does not consume triples.</p>
     *
     * <p><b>API Note:</b> If producing a skipped element throws, previously completed skips remain
     * recorded and a later operation resumes the remaining skip count. Side effects or partial
     * consumption inside the failing source cannot be rolled back.</p>
     *
     * @param n the number of triples to skip from the beginning, must be non-negative
     * @return a new TriIterator that begins after skipping {@code n} triples, or this iterator if {@code n} is 0
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public TriIterator<A, B, C> skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        // review 2026-11-26 nit I5e: as in BiIterator.skip, skipping the shared empty iterator returns it as is
        // instead of allocating a wrapper that can only ever be empty.
        if (n <= 0 || this == EMPTY) {
            return this;
        }

        final TriIterator<A, B, C> iter = this;

        return new TriIterator<>() {
            private boolean skipped = false;
            private long remaining = n;

            @Override
            public boolean hasNext() {
                if (!skipped) {
                    skip();
                }

                return iter.hasNext();
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Triple<A, B, C> next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.next();
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws NoSuchElementException if no triple remains
             * @throws E if action throws while consuming the next triple
             */
            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);

                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                iter.next(action);
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             */
            @Override
            public void forEachRemaining(final TriConsumer<? super A, ? super B, ? super C> action) throws IllegalArgumentException {
                N.checkArgNotNull(action, cs.action);

                if (!skipped) {
                    skip();
                }

                iter.forEachRemaining(action);
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws E if {@code action} throws while consuming a triple
             */
            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                if (!skipped) {
                    skip();
                }

                iter.foreachRemaining(action);
            }

            @Override
            public long count() {
                if (!skipped) {
                    skip();
                }

                return iter.count();
            }

            @Override
            public Triple<A, B, C>[] toArray() {
                if (!skipped) {
                    skip();
                }

                return iter.toArray();
            }

            @Override
            public List<Triple<A, B, C>> toList() {
                if (!skipped) {
                    skip();
                }

                return iter.toList();
            }

            // No map(..) override: the inherited default routes through this iterator's next(action)
            // and hasNext(), which keeps the pending skip lazy instead of performing it when map() is
            // called. (An override that skipped here would consume `n` source triples at composition time.)

            private void skip() {
                while (remaining > 0 && iter.hasNext()) {
                    iter.next(DO_NOTHING);
                    remaining--;
                }

                skipped = true;
            }
        };
    }

    /**
     * Returns a new TriIterator with a limited number of elements.
     * The resulting TriIterator will contain at most the specified number of elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create an infinite iterator and limit it
     * AtomicInteger counter = new AtomicInteger(0);
     * TriIterator<Integer, Integer, Integer> iter = TriIterator.<Integer, Integer, Integer>generate(triple -> {
     *     int n = counter.getAndIncrement();
     *     triple.set(n, n * 2, n * 3);
     * }).limit(5);
     * iter.forEachRemaining((a, b, c) ->
     *     System.out.println(a + ", " + b + ", " + c));
     * // Output: (0,0,0), (1,2,3), (2,4,6), (3,6,9), (4,8,12)
     * }</pre>
     *
     * <p><b>API Note:</b> the remaining quota is decremented only once the source has actually
     * produced a triple. A source that fails while producing does not consume quota, so a retry can
     * still yield the full {@code count} triples; once a triple has been produced, however, it consumes
     * one slot even if a downstream mapper or action subsequently throws. The quota is shared with every
     * view derived from the returned iterator (notably {@link #map(TriFunction)}), so all of them together
     * yield at most {@code count} triples.</p>
     *
     * @param count the maximum number of triples to include, must be non-negative
     * @return a new TriIterator limited to {@code count} triples, or an empty iterator if {@code count} is 0
     * @throws IllegalArgumentException if {@code count} is negative.
     */
    public TriIterator<A, B, C> limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        // review 2026-11-26 nit I5e: as in BiIterator.limit, limiting the shared empty iterator returns it as is
        // instead of allocating a wrapper that can only ever be empty.
        if (count == 0 || this == EMPTY) {
            return TriIterator.empty();
        }

        final TriIterator<A, B, C> iter = this;

        return new TriIterator<>() {
            private long cnt = count;

            @Override
            public boolean hasNext() {
                return cnt > 0 && iter.hasNext();
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Triple<A, B, C> next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final Triple<A, B, C> result = iter.next();
                cnt--;
                return result;
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws NoSuchElementException if no triple remains
             * @throws E if action throws while consuming the next triple
             */
            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);

                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                iter.next((a, b, c) -> {
                    cnt--;
                    action.accept(a, b, c);
                });
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             */
            @Override
            public void forEachRemaining(final TriConsumer<? super A, ? super B, ? super C> action) throws IllegalArgumentException {
                N.checkArgNotNull(action, cs.action);

                final Throwables.TriConsumer<A, B, C, RuntimeException> counting = (a, b, c) -> {
                    cnt--;
                    action.accept(a, b, c);
                };

                while (hasNext()) {
                    iter.next(counting);
                }
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws E if {@code action} throws while consuming a triple
             */
            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                final Throwables.TriConsumer<A, B, C, E> counting = (a, b, c) -> {
                    cnt--;
                    action.accept(a, b, c);
                };

                while (hasNext()) {
                    iter.next(counting);
                }
            }

            // No map(..) override: the inherited default routes through this iterator's next(action),
            // so the mapped view shares `cnt` instead of getting a second, independent budget.
        };
    }

    /**
     * Returns a new {@code TriIterator} that includes only the triples satisfying the provided predicate.
     * Triples for which the predicate returns {@code false} are skipped during iteration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] nums = {1, 2, 3, 4, 5};
     * String[] strs = {"a", "bb", "ccc", "dddd", "eeeee"};
     * Boolean[] flags = {true, false, true, false, true};
     * TriIterator<Integer, String, Boolean> iter = TriIterator.zip(nums, strs, flags)
     *     .filter((num, str, flag) -> flag && num > 2);
     * iter.forEachRemaining((num, str, flag) ->
     *     System.out.println(num + ", " + str + ", " + flag));
     * // Output: (3, ccc, true), (5, eeeee, true)
     * }</pre>
     *
     * <p><b>API Note:</b> If the predicate throws, the source triple being tested has already been consumed.</p>
     *
     * @param predicate the predicate to apply to each triple of elements
     * @return a new {@code TriIterator} containing only the triples that satisfy the predicate
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public TriIterator<A, B, C> filter(final TriPredicate<? super A, ? super B, ? super C> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        // review 2026-11-26 nit I5e: as in BiIterator.filter, filtering the shared empty iterator returns it as is
        // instead of allocating a wrapper (and its Triple buffer) that can only ever be empty.
        if (this == EMPTY) {
            return empty();
        }

        final TriIterator<A, B, C> iter = this;

        return new TriIterator<>() {
            private final Triple<A, B, C> next = new Triple<>();
            private final Throwables.TriConsumer<A, B, C, RuntimeException> setNext = next::set;

            private boolean hasNextFlag = false;
            private boolean exhausted = false;

            @Override
            public boolean hasNext() {
                if (!hasNextFlag && !exhausted) {
                    while (iter.hasNext()) {
                        iter.next(setNext);

                        if (predicate.test(next.left(), next.middle(), next.right())) {
                            hasNextFlag = true;
                            break;
                        }
                    }

                    if (!hasNextFlag) {
                        exhausted = true;
                    }
                }

                return hasNextFlag;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Triple<A, B, C> next() throws NoSuchElementException {
                if (!hasNextFlag && !hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextFlag = false;
                return next.copy();
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws NoSuchElementException if no triple remains
             * @throws E if action throws while consuming the next triple
             */
            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);

                if (!hasNextFlag && !hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextFlag = false;
                action.accept(next.left(), next.middle(), next.right());
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             */
            @Override
            public void forEachRemaining(final TriConsumer<? super A, ? super B, ? super C> action) throws IllegalArgumentException {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    hasNextFlag = false;
                    action.accept(next.left(), next.middle(), next.right());
                }
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws E if {@code action} throws while consuming a triple
             */
            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    hasNextFlag = false;
                    action.accept(next.left(), next.middle(), next.right());
                }
            }

            // No map(..) override: the inherited default routes through this iterator's next(action),
            // so the mapped view sees exactly the triples that pass the predicate and shares this
            // iterator's look-ahead state.
        };
    }

    /**
     * Transforms the elements of this TriIterator using the given mapper function.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] names = {"Alice", "Bob", "Charlie"};
     * Integer[] ages = {25, 30, 35};
     * String[] cities = {"NYC", "LA", "Chicago"};
     * ObjIterator<String> iter = TriIterator.zip(names, ages, cities)
     *     .map((name, age, city) -> name + " (" + age + ") from " + city);
     * iter.forEachRemaining(System.out::println);
     * // Output:
     * // Alice (25) from NYC
     * // Bob (30) from LA
     * // Charlie (35) from Chicago
     * }</pre>
     *
     * <p><b>API Note:</b> the returned iterator and this iterator share a single consumption cursor:
     * consuming either one advances the other, and any limit imposed on this iterator applies to the
     * two of them together. The mapper is applied lazily, as elements are pulled.</p>
     *
     * @param <R> the type of elements in the resulting ObjIterator
     * @param mapper the function to apply to each triple of elements, must not be {@code null}
     * @return an {@code ObjIterator} containing the elements produced by applying {@code mapper} to each triple
     * @throws IllegalArgumentException if {@code mapper} is {@code null}; the mapper is validated eagerly,
     *         even when this iterator is already exhausted.
     * @implSpec The default implementation pulls through {@link #next(Throwables.TriConsumer)} into a
     *           single reused {@link Triple} holder; subclasses only need to override it to avoid that
     *           holder. An override must keep routing through this iterator so that shared state
     *           (a remaining-limit counter, a pending skip) stays in sync.
     */
    public <R> ObjIterator<R> map(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final TriIterator<A, B, C> iter = this;

        return new ObjIterator<>() {
            private final Triple<A, B, C> tmp = new Triple<>();
            private final Throwables.TriConsumer<A, B, C, RuntimeException> setNext = tmp::set;

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            @Override
            public R next() {
                iter.next(setNext); // throws NoSuchElementException when exhausted
                return mapper.apply(tmp.left(), tmp.middle(), tmp.right());
            }
        };
    }

    /**
     * Returns the number of remaining element triples in this iterator.
     * This method consumes all remaining triples without allocating intermediate {@link Triple} objects.
     *
     * <p><b>Warning:</b> This method consumes the iterator. After calling this method,
     * the iterator will be exhausted and {@link #hasNext()} will return {@code false}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriIterator<String, Integer, Boolean> iter = TriIterator.zip(
     *     new String[] {"a", "b", "c"}, new Integer[] {1, 2, 3}, new Boolean[] {true, false, true});
     * iter.next();   // skips first triple
     * long remaining = iter.count();       // 2
     * boolean more = iter.hasNext();       // false
     * }</pre>
     *
     * @return the number of remaining triples; {@code 0} if the iterator is already exhausted
     */
    @Beta
    @Override
    public long count() {
        final long[] count = { 0 };
        forEachRemaining((a, b, c) -> count[0]++);
        return count[0];
    }

    /**
     * Converts this {@code TriIterator} into a {@link Stream} of {@link Triple}s for further stream processing.
     * The resulting stream will contain all remaining triples from this iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] names = {"Alice", "Bob", "Charlie"};
     * Integer[] ages = {25, 30, 35};
     * String[] cities = {"NYC", "LA", "Chicago"};
     * com.landawn.abacus.util.stream.Stream<Triple<String, Integer, String>> stream =
     *     TriIterator.zip(names, ages, cities).stream();
     * stream.forEach(System.out::println);
     * }</pre>
     *
     * <p><b>API Note:</b> The stream and this iterator share one consumption cursor. Consuming either
     * also consumes the other; closing the stream does not close or otherwise own the original
     * iterators used to create this instance.</p>
     *
     * @return a {@code Stream} containing the remaining triples in this {@code TriIterator}
     * @see #stream(TriFunction)
     */
    public Stream<Triple<A, B, C>> stream() {
        return Stream.of(this);
    }

    /**
     * Returns a {@link Stream} of elements produced by applying the given mapper function to each
     * triple of elements in this {@code TriIterator}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] names = {"Alice", "Bob", "Charlie"};
     * Integer[] ages = {25, 30, 35};
     * String[] cities = {"NYC", "LA", "Chicago"};
     * com.landawn.abacus.util.stream.Stream<String> stream = TriIterator.zip(names, ages, cities)
     *     .stream((name, age, city) -> name + " (" + age + ") - " + city);
     * stream.forEach(System.out::println);
     * // Output:
     * // Alice (25) - NYC
     * // Bob (30) - LA
     * // Charlie (35) - Chicago
     * }</pre>
     *
     * <p><b>API Note:</b> The stream and this iterator share one consumption cursor. Closing the stream
     * does not close the original iterators used to create this instance.</p>
     *
     * @param <R> the type of elements in the resulting Stream
     * @param mapper the function to apply to each triple of elements
     * @return a {@code Stream} containing the elements produced by applying {@code mapper} to each triple
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #stream()
     * @see #map(TriFunction)
     */
    public <R> Stream<R> stream(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        return Stream.of(map(mapper));
    }

    /**
     * Unzips all remaining triples in this {@code TriIterator} into three {@code List}s.
     *
     * <p>This terminal operation consumes the iterator. The returned {@code Triple} holds
     * the first component values in {@link Triple#left()}, the second component values in
     * {@link Triple#middle()}, and the third component values in {@link Triple#right()},
     * preserving the iterator order within each list.</p>
     *
     * <p>This operation is not transactional. If a source callback or {@link Collection#add(Object)}
     * throws, the source and the lists may be partially consumed/populated.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] names = {"Alice", "Bob", "Charlie"};
     * Integer[] ages = {25, 30, 35};
     * Boolean[] active = {true, false, true};
     * Triple<List<String>, List<Integer>, List<Boolean>> result =
     *     TriIterator.zip(names, ages, active).unzipToLists(ArrayList::new);
     * List<String> nameList = result.left();      // returns [Alice, Bob, Charlie]
     * List<Integer> ageList = result.middle();    // returns [25, 30, 35]
     * List<Boolean> activeList = result.right();  // returns [true, false, true]
     * }</pre>
     *
     * <p><b>API Note:</b> one supplier produces all three lists, so its element type cannot be checked
     * against {@code A}, {@code B} and {@code C} - the parameter is deliberately raw. Passing a supplier
     * that returns pre-populated lists of an incompatible type (for example,
     * {@code () -> new ArrayList<>(List.of(1.0))}), externally referenced typed lists, or runtime-checked
     * lists ({@link java.util.Collections#checkedList(List, Class)}) compiles without a warning and can
     * fail with a {@link ClassCastException} when incompatible elements are added or later read. Use
     * {@link #unzipToCollections(Supplier, Supplier, Supplier)}, whose per-component suppliers are fully
     * type-checked, whenever the supplier is anything other than a plain constructor reference such as
     * {@code ArrayList::new}.</p>
     *
     * <p>Output collections must be distinct instances; aliasing is rejected with IllegalArgumentException before consumption.
     * Callers must also avoid distinct wrappers that share mutable backing storage.</p>
     *
     * @param supplier a supplier invoked three times to create the left, middle, and right lists; each call must return a {@code non-null} {@code List}
     * @return a {@code Triple} whose left, middle, and right lists contain all first, second, and third components, respectively
     * @throws IllegalArgumentException if {@code supplier} is {@code null}, or if any two of the three returned lists
     *         are the same instance.
     * @throws NullPointerException if any of the three calls to {@code supplier} returns {@code null}.
     * @throws UnsupportedOperationException if a triple remains and a supplied output collection does not support adding its component
     * @see #unzipToCollections(Supplier, Supplier, Supplier)
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public Triple<List<A>, List<B>, List<C>> unzipToLists(final Supplier<? extends List> supplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(supplier, cs.supplier);

        final List<A> listA = N.requireNonNull(supplier.get(), "supplier.get()");
        final List<B> listB = N.requireNonNull(supplier.get(), "supplier.get()");
        final List<C> listC = N.requireNonNull(supplier.get(), "supplier.get()");
        N.checkArgument(listA != listB && listA != listC && listB != listC, "Output collections must be distinct instances");

        this.foreachRemaining((a, b, c) -> {
            listA.add(a);
            listB.add(b);
            listC.add(c);
        });

        return Triple.of(listA, listB, listC);
    }

    /**
     * Unzips all remaining triples in this {@code TriIterator} into three independently supplied collections.
     *
     * <p>This terminal operation consumes the iterator. Use this overload when the three
     * components should be collected into different collection implementations or when each
     * component needs a separate sizing policy.</p>
     *
     * <p>This operation is not transactional. If source processing or a collection's
     * {@code add} operation throws, the source and output collections may be partially updated.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriIterator<String, Integer, Boolean> iter = TriIterator.zip(
     *     new String[] { "a", "b" }, new Integer[] { 1, 2 }, new Boolean[] { true, false });
     * Triple<Set<String>, List<Integer>, List<Boolean>> result = iter.unzipToCollections(LinkedHashSet::new, ArrayList::new, ArrayList::new);
     * }</pre>
     *
     * <p>Output collections must be distinct instances; aliasing is rejected with IllegalArgumentException before consumption.
     * Callers must also avoid distinct wrappers that share mutable backing storage.</p>
     *
     * @param <LC> the type of the first output collection
     * @param <MC> the type of the second output collection
     * @param <RC> the type of the third output collection
     * @param leftSupplier a supplier that provides the collection for first components; must return a {@code non-null} collection
     * @param middleSupplier a supplier that provides the collection for second components; must return a {@code non-null} collection
     * @param rightSupplier a supplier that provides the collection for third components; must return a {@code non-null} collection
     * @return a {@code Triple} whose left, middle, and right collections contain all first, second, and third components, respectively
     * @throws IllegalArgumentException if any of {@code leftSupplier}, {@code middleSupplier}, {@code rightSupplier} is
     *         {@code null}, or if any two of the three returned collections are the same instance.
     * @throws NullPointerException if any of {@code leftSupplier}, {@code middleSupplier}, {@code rightSupplier} returns
     *         {@code null}.
     * @throws UnsupportedOperationException if a triple remains and a supplied output collection does not support adding its component
     * @see #unzipToLists(Supplier)
     * @see #unzipToSets(Supplier)
     */
    public <LC extends Collection<A>, MC extends Collection<B>, RC extends Collection<C>> Triple<LC, MC, RC> unzipToCollections(
            final Supplier<? extends LC> leftSupplier, final Supplier<? extends MC> middleSupplier, final Supplier<? extends RC> rightSupplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(leftSupplier, cs.leftSupplier);
        N.checkArgNotNull(middleSupplier, cs.middleSupplier);
        N.checkArgNotNull(rightSupplier, cs.rightSupplier);

        final LC collectionA = N.requireNonNull(leftSupplier.get(), "leftSupplier.get()");
        final MC collectionB = N.requireNonNull(middleSupplier.get(), "middleSupplier.get()");
        final RC collectionC = N.requireNonNull(rightSupplier.get(), "rightSupplier.get()");
        N.checkArgument(collectionA != collectionB && collectionA != collectionC && collectionB != collectionC,
                "Output collections must be distinct instances");

        this.foreachRemaining((a, b, c) -> {
            collectionA.add(a);
            collectionB.add(b);
            collectionC.add(c);
        });

        return Triple.of(collectionA, collectionB, collectionC);
    }

    /**
     * Unzips all remaining triples in this {@code TriIterator} into three {@code Set}s.
     *
     * <p>This terminal operation consumes the iterator. Duplicate values are removed
     * independently for each component according to the supplied {@code Set} implementation.</p>
     *
     * <p>This operation is not transactional. If source processing or {@code Set.add} throws,
     * the source and output sets may be partially updated.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] names = {"Alice", "Bob", "Alice"};
     * Integer[] ages = {25, 30, 25};
     * Boolean[] active = {true, false, true};
     * Triple<Set<String>, Set<Integer>, Set<Boolean>> result =
     *     TriIterator.zip(names, ages, active).unzipToSets(LinkedHashSet::new);
     * Set<String> nameSet = result.left();      // returns [Alice, Bob] (duplicates removed, insertion order)
     * Set<Integer> ageSet = result.middle();    // returns [25, 30]
     * Set<Boolean> activeSet = result.right();  // returns [true, false]
     * }</pre>
     *
     * <p><b>API Note:</b> one supplier produces all three sets, so its element type cannot be checked
     * against {@code A}, {@code B} and {@code C} - the parameter is deliberately raw, with the same caveat
     * described on {@link #unzipToLists(Supplier)}. Prefer
     * {@link #unzipToCollections(Supplier, Supplier, Supplier)} when the supplier is anything other than a
     * plain constructor reference such as {@code LinkedHashSet::new}.</p>
     *
     * <p>Output collections must be distinct instances; aliasing is rejected with IllegalArgumentException before consumption.
     * Callers must also avoid distinct wrappers that share mutable backing storage.</p>
     *
     * @param supplier a supplier invoked three times to create the left, middle, and right sets; each call must return a {@code non-null} {@code Set}
     * @return a {@code Triple} whose left, middle, and right sets contain the distinct first, second, and third components, respectively
     * @throws IllegalArgumentException if {@code supplier} is {@code null}, or if any two of the three returned sets
     *         are the same instance.
     * @throws NullPointerException if any of the three calls to {@code supplier} returns {@code null}.
     * @throws UnsupportedOperationException if a triple remains and a supplied output collection does not support adding its component
     * @see #unzipToCollections(Supplier, Supplier, Supplier)
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public Triple<Set<A>, Set<B>, Set<C>> unzipToSets(final Supplier<? extends Set> supplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(supplier, cs.supplier);

        final Set<A> setA = N.requireNonNull(supplier.get(), "supplier.get()");
        final Set<B> setB = N.requireNonNull(supplier.get(), "supplier.get()");
        final Set<C> setC = N.requireNonNull(supplier.get(), "supplier.get()");
        N.checkArgument(setA != setB && setA != setC && setB != setC, "Output collections must be distinct instances");

        this.foreachRemaining((a, b, c) -> {
            setA.add(a);
            setB.add(b);
            setC.add(c);
        });

        return Triple.of(setA, setB, setC);
    }

    /**
     * Converts all remaining triples in this TriIterator to an array of Triple objects.
     * This method consumes the entire iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] names = {"Alice", "Bob", "Charlie"};
     * Integer[] ages = {25, 30, 35};
     * String[] cities = {"NYC", "LA", "Chicago"};
     * Triple<String, Integer, String>[] array = TriIterator.zip(names, ages, cities).toArray();
     * for (Triple<String, Integer, String> triple : array) {
     *     System.out.println(triple.left() + " - " + triple.middle() + " - " + triple.right());
     * }
     * }</pre>
     *
     * @return an array containing all remaining triples from this TriIterator
     */
    @SuppressWarnings("deprecation")
    public Triple<A, B, C>[] toArray() {
        return toArray(Triple.emptyArray());
    }

    /**
     * Converts all remaining triples in this TriIterator to an array of the specified type.
     * This method consumes the entire iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] names = {"Alice", "Bob"};
     * Integer[] ages = {25, 30};
     * String[] cities = {"NYC", "LA"};
     * @SuppressWarnings("deprecation")
     * Object[] arr = TriIterator.zip(names, ages, cities).toArray(new Object[0]); // length is 2
     * // arr[0] -> (Alice, 25, NYC), arr[1] -> (Bob, 30, LA)
     * }</pre>
     *
     * @param <T> the type of the array elements; it should be a super type of {@code Triple}
     * @param a the array into which the elements of this TriIterator are to be stored, if it is big enough;
     *          otherwise, a new array of the same runtime type is allocated for this purpose
     * @return an array containing all remaining triples from this TriIterator
     * @throws NullPointerException if {@code a} is {@code null}; rejected before consuming any elements
     * @throws ArrayStoreException if a remaining triple cannot be stored in the runtime component type of {@code a}
     * @deprecated This method is deprecated. Use {@link #toArray()} or {@link #toList()} instead.
     */
    @Deprecated
    public <T> T[] toArray(final T[] a) throws NullPointerException, ArrayStoreException {
        N.requireNonNull(a, cs.a);
        return toList().toArray(a);
    }

    /**
     * Converts all remaining triples in this TriIterator to a List of Triple objects.
     * This method consumes the entire iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] names = {"Alice", "Bob", "Charlie"};
     * Integer[] ages = {25, 30, 35};
     * String[] cities = {"NYC", "LA", "Chicago"};
     * List<Triple<String, Integer, String>> list = TriIterator.zip(names, ages, cities).toList();
     * list.forEach(triple ->
     *     System.out.println(triple.left() + " is " + triple.middle() + " from " + triple.right()));
     * }</pre>
     *
     * @return a List containing all remaining triples from this TriIterator
     */
    public List<Triple<A, B, C>> toList() {
        return toCollection(Suppliers.ofList());
    }
}
