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
 * An iterator over triples. Each call to {@link #next()} returns a {@link Triple}.
 * Use {@link #forEachRemaining(TriConsumer)} or {@link #foreachRemaining(Throwables.TriConsumer)}
 * to receive the three components directly without creating an intermediate {@code Triple}.
 *
 * <p>{@link #unzipToLists(Supplier)}, {@link #unzipToSets(Supplier)}, and
 * {@link #unzipToCollections(Supplier, Supplier, Supplier)} consume the remaining triples
 * and collect each component separately.</p>
 *
 * <p>The cursor is mutable. Traversal is not thread-safe unless an implementation says otherwise.
 * Lazy views such as {@link #skip(long)}, {@link #limit(long)}, and {@link #filter(TriPredicate)}
 * share this iterator's cursor. Traversing a view also advances its source.</p>
 *
 * <p>The factory methods in this class return iterators whose {@link #remove()} method throws
 * {@link UnsupportedOperationException}. Subclasses can override {@code remove()}.</p>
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
 * @param <A> the first component type
 * @param <B> the second component type
 * @param <C> the third component type
 * @see Triple
 * @see BiIterator
 * @see ObjIterator
 * @see Iterators
 * @see Enumerations
 */
@SuppressWarnings("java:S6548")
public abstract class TriIterator<A, B, C> extends ImmutableIterator<Triple<A, B, C>> {

    // Reused holders are not cleared after each element solely for GC, matching BiIterator and the iterator/stream policy.
    // Generator output is still cleared BEFORE its callback so partially assigned triples cannot retain stale components.

    /**
     * Constructs a {@code TriIterator} for use by subclasses.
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
     * The shared empty iterator returned by {@link #empty()}.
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
     * Returns the shared empty iterator.
     * {@link #hasNext()} always returns {@code false}, and {@link #next()} always
     * throws {@link NoSuchElementException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriIterator<String, Integer, Boolean> iter = TriIterator.empty();
     * iter.hasNext();   // false
     * }</pre>
     *
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @return the empty {@code TriIterator}
     */
    @SuppressWarnings("unchecked")
    public static <A, B, C> TriIterator<A, B, C> empty() {
        return EMPTY;
    }

    /**
     * Generates an infinite sequence of triples. Use {@link #limit(long)} or another terminating
     * operation to bound the iteration.
     *
     * <p>{@code output} fills a reusable {@link Triple} whose components start as {@code null} on every call.
     * The consumer must not retain the holder. The iterator clears partial results on failure and may keep
     * a successful result until the next call. Each {@code next()} returns a separate shallow snapshot.</p>
     *
     * <p>From {@code output}, {@code hasNext()} returns {@code true}, but a recursive read such as
     * {@code next()} throws {@link IllegalStateException} to protect the shared holder. A downstream
     * action may read subsequent values.</p>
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
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @param output the callback that fills the reusable {@code Triple}
     * @return an infinite iterator of triples
     * @throws IllegalArgumentException if {@code output} is {@code null}
     * @see #generate(BooleanSupplier, Consumer)
     */
    public static <A, B, C> TriIterator<A, B, C> generate(final Consumer<Triple<A, B, C>> output) throws IllegalArgumentException {
        return generate(com.landawn.abacus.util.function.BooleanSupplier.TRUE, output);
    }

    /**
     * Generates triples while the availability test returns {@code true}. The iterator caches a positive
     * result until {@code output} is invoked. A negative result permanently exhausts the iterator
     * and releases its callbacks and buffered values.
     *
     * <p>{@code output} fills a reusable {@link Triple} whose components start as {@code null} on every call.
     * The consumer must not retain the holder. The iterator clears partial results on failure and may keep
     * a successful result until the next call. Each {@code next()} returns a separate shallow snapshot.</p>
     *
     * <p>Calling {@code output} consumes the cached result even if the consumer throws.
     * The next read uses a fresh availability result. For retries at the same index, use
     * {@link #generate(int, int, IntObjConsumer)}.
     * The consumer may have already advanced an external source, as in {@link #unzip(Iterator, BiConsumer)}.</p>
     *
     * <p>Recursively probing or reading the iterator from the availability test throws
     * {@link IllegalStateException}. From {@code output}, {@code hasNext()} may test availability for
     * the following triple, but a recursive read such as {@code next()} throws {@code IllegalStateException}
     * to protect the shared holder. A downstream action may read subsequent values.</p>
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
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @param hasNext the condition for generating another triple
     * @param output the callback that fills the reusable {@code Triple}
     * @return an iterator that generates triples on demand
     * @throws IllegalArgumentException if {@code hasNext} or {@code output} is {@code null}
     */
    public static <A, B, C> TriIterator<A, B, C> generate(final BooleanSupplier hasNext, final Consumer<Triple<A, B, C>> output)
            throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(output, cs.output);

        return new GeneratedIterator<>(hasNext, output);
    }

    // Producing and filtering share one delivery path. Only next() exposes a copy of the mutable holder.
    private abstract static class BufferedIterator<A, B, C> extends TriIterator<A, B, C> {
        abstract Triple<A, B, C> read();

        private Triple<A, B, C> requireNext() {
            final Triple<A, B, C> value = read();

            if (value == null) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return value;
        }

        @Override
        public Triple<A, B, C> next() {
            return requireNext().copy();
        }

        @Override
        protected <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action) throws E {
            N.checkArgNotNull(action, cs.action);
            final Triple<A, B, C> value = requireNext();
            action.accept(value.left(), value.middle(), value.right());
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action) throws E {
            N.checkArgNotNull(action, cs.action);
            Triple<A, B, C> value;

            while ((value = read()) != null) {
                action.accept(value.left(), value.middle(), value.right());
            }
        }

        @Override
        public <R> ObjIterator<R> map(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) {
            N.checkArgNotNull(mapper, cs.mapper);

            return new ObjIterator<>() {
                @Override
                public boolean hasNext() {
                    return BufferedIterator.this.hasNext();
                }

                @Override
                public R next() {
                    final Triple<A, B, C> value = requireNext();
                    return mapper.apply(value.left(), value.middle(), value.right());
                }
            };
        }
    }

    private static final class GeneratedIterator<A, B, C> extends BufferedIterator<A, B, C> {
        private BooleanSupplier available;
        private Consumer<Triple<A, B, C>> output;
        private Triple<A, B, C> holder = new Triple<>();
        private byte state;
        private boolean producing;

        GeneratedIterator(final BooleanSupplier available, final Consumer<Triple<A, B, C>> output) {
            this.available = available;
            this.output = output;
        }

        @Override
        public boolean hasNext() {
            if (state == BUFFERED || available == null) {
                return state == BUFFERED;
            }

            checkSelection(state == SELECTING);
            state = SELECTING;
            try {
                if (available.getAsBoolean()) {
                    state = BUFFERED;
                    return true;
                }
            } catch (final Throwable failure) {
                state = UNBUFFERED;
                throw failure;
            }

            state = UNBUFFERED;
            available = null;
            output = null;
            holder = null;
            return false;
        }

        @Override
        Triple<A, B, C> read() {
            checkSelection(producing);
            if (!hasNext()) {
                return null;
            }

            final Triple<A, B, C> value = holder;
            produce(value, output);
            return value;
        }

        private void produce(final Triple<A, B, C> value, final Consumer<Triple<A, B, C>> producer) {
            // A producer may have advanced its own source even if it throws.
            state = UNBUFFERED;
            clearOutput(value);
            producing = true;

            try {
                producer.accept(value);
            } catch (final Throwable e) {
                clearOutput(value);
                throw e;
            } finally {
                producing = false;
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action) throws E {
            N.checkArgNotNull(action, cs.action);
            checkSelection(producing);

            final Triple<A, B, C> value = holder;
            final Consumer<Triple<A, B, C>> producer = output;

            while (hasNext()) {
                produce(value, producer);
                action.accept(value.left(), value.middle(), value.right());
            }
        }
    }

    /**
     * Generates a triple for each index from {@code fromIndex} inclusive to {@code toIndex} exclusive.
     *
     * <p>{@code output} fills a reusable {@link Triple} whose components start as {@code null} on every call.
     * The consumer must not retain the holder. The iterator clears partial results on failure and may keep
     * a successful result until the next call. Each {@code next()} returns a separate shallow snapshot.</p>
     *
     * <p>The cursor advances only when {@code output} returns normally. If the consumer throws, the
     * exception propagates and the next read retries the same index. External side effects persist,
     * so a consumer that always fails at a given index will keep failing there. Producing the final
     * triple releases the holder and consumer.</p>
     *
     * <p>From {@code output}, {@code hasNext()} still sees the current index and returns {@code true}.
     * A recursive read such as {@code next()} throws {@link IllegalStateException} to protect the shared
     * holder. A downstream action may read subsequent values.</p>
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
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @param output the callback that receives the index and fills the reusable {@code Triple}
     * @return an iterator that generates one triple per index
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0} or {@code fromIndex > toIndex}
     * @throws IllegalArgumentException if {@code output} is {@code null}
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

        return new IndexedIterator<>(fromIndex, toIndex, output);
    }

    private static final class IndexedIterator<A, B, C> extends BufferedIterator<A, B, C> {
        private int cursor;
        private final int toIndex;
        private IntObjConsumer<Triple<A, B, C>> output;
        private Triple<A, B, C> holder = new Triple<>();
        private boolean producing;

        IndexedIterator(final int fromIndex, final int toIndex, final IntObjConsumer<Triple<A, B, C>> output) {
            cursor = fromIndex;
            this.toIndex = toIndex;
            this.output = output;
        }

        @Override
        public boolean hasNext() {
            return cursor < toIndex;
        }

        @Override
        Triple<A, B, C> read() {
            checkSelection(producing);
            if (cursor >= toIndex) {
                return null;
            }

            final Triple<A, B, C> value = holder;
            produce(value, output);
            releaseIfExhausted();
            return value;
        }

        private void produce(final Triple<A, B, C> value, final IntObjConsumer<Triple<A, B, C>> producer) {
            clearOutput(value);
            producing = true;

            try {
                producer.accept(cursor, value);
            } catch (final Throwable e) {
                clearOutput(value);
                throw e;
            } finally {
                producing = false;
            }

            // A failed producer leaves the same index available. A failing action sees a committed index.
            cursor++;
        }

        private void releaseIfExhausted() {
            if (cursor >= toIndex) {
                holder = null;
                output = null;
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action) throws E {
            N.checkArgNotNull(action, cs.action);
            checkSelection(producing);

            final Triple<A, B, C> value = holder;
            final IntObjConsumer<Triple<A, B, C>> producer = output;

            try {
                while (cursor < toIndex) {
                    produce(value, producer);
                    action.accept(value.left(), value.middle(), value.right());
                }
            } finally {
                releaseIfExhausted();
            }
        }
    }

    // Both zip variants advance before invoking user code. A mapped concat
    // can read a row directly without allocating a tuple or a mapper per input.
    abstract static class ArrayZip<A, B, C> extends TriIterator<A, B, C> {
        final int length;
        int cursor;

        ArrayZip(final int length) {
            this.length = length;
        }

        @Override
        public final boolean hasNext() {
            return cursor < length;
        }

        final int nextIndex() {
            if (cursor >= length) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return cursor++;
        }

        @Override
        public final Triple<A, B, C> next() throws NoSuchElementException {
            return nextMapped(Triple::of);
        }

        abstract <R> R nextMapped(TriFunction<? super A, ? super B, ? super C, ? extends R> mapper);

        abstract void releaseExhausted();

        @Override
        public final <R> ObjIterator<R> map(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) throws IllegalArgumentException {
            N.checkArgNotNull(mapper, cs.mapper);

            return new Iterators.ArrayZipMapping<TriFunction<? super A, ? super B, ? super C, ? extends R>, R>(mapper) {
                @Override
                public boolean hasNext() {
                    return hasNext(cursor, length);
                }

                @Override
                public R next() throws NoSuchElementException {
                    return nextMapped(mapperForNext(cursor, length));
                }
            };
        }

        @Override
        final long fixedBatchSize() {
            return length - cursor;
        }

        @Override
        final long advanceBatch(final long limit) {
            final int advanced = (int) Math.min(limit, length - cursor);
            cursor += advanced;
            releaseExhausted();
            return advanced;
        }

        @Override
        public final long count() {
            return advanceBatch(Long.MAX_VALUE);
        }
    }

    /**
     * Combines elements at corresponding positions in three arrays into triples.
     * Iteration stops as soon as any input is exhausted. A {@code null} input gives
     * an empty iterator.
     * Array elements are read on demand, so changes to unread positions are visible.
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
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @param a the first array, which may be {@code null}
     * @param b the second array, which may be {@code null}
     * @param c the third array, which may be {@code null}
     * @return an iterator of triples up to the length of the shortest input
     */
    public static <A, B, C> TriIterator<A, B, C> zip(final A[] a, final B[] b, final C[] c) {
        if (N.isEmpty(a) || N.isEmpty(b) || N.isEmpty(c)) {
            return empty();
        }

        final int len = Math.min(Math.min(a.length, b.length), c.length);

        // Local class avoids synthetic final captures so all three backing arrays can be released on exhaustion.
        final class ArrayZipIterator extends ArrayZip<A, B, C> {
            private A[] arrA;
            private B[] arrB;
            private C[] arrC;

            ArrayZipIterator(final A[] arrA, final B[] arrB, final C[] arrC, final int length) {
                super(length);
                this.arrA = arrA;
                this.arrB = arrB;
                this.arrC = arrC;
            }

            private void release() {
                arrA = null;
                arrB = null;
                arrC = null;
            }

            @Override
            void releaseExhausted() {
                if (cursor >= length) {
                    release();
                }
            }

            @Override
            <R> R nextMapped(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) {
                final int idx = nextIndex();
                final A left = arrA[idx];
                final B middle = arrB[idx];
                final C right = arrC[idx];
                releaseExhausted();
                return mapper.apply(left, middle, right);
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

                final int idx = nextIndex();
                final A left = arrA[idx];
                final B middle = arrB[idx];
                final C right = arrC[idx];
                releaseExhausted();
                action.accept(left, middle, right);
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
                    releaseExhausted();
                    action.accept(left, middle, right);
                }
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
     * Combines elements at corresponding positions in three arrays into triples.
     * Iteration continues until all inputs are exhausted. Each exhausted input contributes
     * its default value. A {@code null} input is treated as empty.
     * Array elements are read on demand, so changes to unread positions are visible.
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
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @param a the first array, which may be {@code null}
     * @param b the second array, which may be {@code null}
     * @param c the third array, which may be {@code null}
     * @param valueForNoneA the default value for the first array
     * @param valueForNoneB the default value for the second array
     * @param valueForNoneC the default value for the third array
     * @return an iterator of triples up to the length of the longest input
     */
    public static <A, B, C> TriIterator<A, B, C> zip(final A[] a, final B[] b, final C[] c, final A valueForNoneA, final B valueForNoneB,
            final C valueForNoneC) {
        if (N.isEmpty(a) && N.isEmpty(b) && N.isEmpty(c)) {
            return empty();
        }

        final int lenA = a == null ? 0 : a.length;
        final int lenB = b == null ? 0 : b.length;
        final int lenC = c == null ? 0 : c.length;
        if (lenA == lenB && lenB == lenC) {
            return zip(a, b, c);
        }

        final int len = Math.max(Math.max(lenA, lenB), lenC);

        // Local class avoids synthetic final captures so shorter arrays are released once passed and all state on exhaustion.
        final class DefaultArrayZipIterator extends ArrayZip<A, B, C> {
            private A[] arrA;
            private B[] arrB;
            private C[] arrC;
            private A defaultA;
            private B defaultB;
            private C defaultC;
            private final int lengthA;
            private final int lengthB;
            private final int lengthC;

            DefaultArrayZipIterator(final A[] arrA, final B[] arrB, final C[] arrC, final A defaultA, final B defaultB, final C defaultC, final int lengthA,
                    final int lengthB, final int lengthC, final int length) {
                super(length);
                this.arrA = lengthA > 0 ? arrA : null;
                this.arrB = lengthB > 0 ? arrB : null;
                this.arrC = lengthC > 0 ? arrC : null;
                this.defaultA = lengthA < length ? defaultA : null;
                this.defaultB = lengthB < length ? defaultB : null;
                this.defaultC = lengthC < length ? defaultC : null;
                this.lengthA = lengthA;
                this.lengthB = lengthB;
                this.lengthC = lengthC;
            }

            private void releaseAll() {
                arrA = null;
                arrB = null;
                arrC = null;
                defaultA = null;
                defaultB = null;
                defaultC = null;
            }

            @Override
            void releaseExhausted() {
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
            <R> R nextMapped(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) {
                final int idx = nextIndex();
                final A left = idx < lengthA ? arrA[idx] : defaultA;
                final B middle = idx < lengthB ? arrB[idx] : defaultB;
                final C right = idx < lengthC ? arrC[idx] : defaultC;
                releaseExhausted();
                return mapper.apply(left, middle, right);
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

                final int idx = nextIndex();
                final A left = idx < lengthA ? arrA[idx] : defaultA;
                final B middle = idx < lengthB ? arrB[idx] : defaultB;
                final C right = idx < lengthC ? arrC[idx] : defaultC;
                releaseExhausted();
                action.accept(left, middle, right);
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
     * Combines elements at corresponding positions in three iterables into triples.
     * Iteration stops as soon as any input is exhausted. A {@code null} input gives
     * an empty iterator without requesting iterators from the other inputs.
     *
     * <p>The input iterators must advance independently. Reusing a collection is safe
     * when it supplies a separate iterator for each position. For inputs created by
     * {@link java.util.Collections#nCopies(int, Object)}, skipping and counting can
     * advance across repeated values in one step.</p>
     *
     * <p>Inputs are read from left to right. If an input throws, a retry reuses values
     * already read from earlier inputs. Any movement of the failing input is permanent.
     * A completed triple is consumed even if its mapper or consumer throws.</p>
     *
     * <p>Calling back into this view from an input's {@code hasNext()} or {@code next()}
     * during selection throws {@link IllegalStateException}. Mappers and downstream
     * actions may read subsequent triples.</p>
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
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @param a the first iterable, which may be {@code null}
     * @param b the second iterable, which may be {@code null}
     * @param c the third iterable, which may be {@code null}
     * @return an iterator of triples up to the length of the shortest input
     */
    public static <A, B, C> TriIterator<A, B, C> zip(final Iterable<? extends A> a, final Iterable<? extends B> b, final Iterable<? extends C> c) {
        if (a == null || b == null || c == null) {
            return empty();
        }

        return zip(Iterators.FixedZip.input(a), Iterators.FixedZip.input(b), Iterators.FixedZip.input(c));
    }

    /**
     * Combines elements at corresponding positions in three iterables into triples.
     * Iteration continues until all inputs are exhausted. Each exhausted input contributes
     * its default value. A {@code null} input is treated as empty.
     *
     * <p>The input iterators must advance independently. Reusing a collection is safe
     * when it supplies a separate iterator for each position. For inputs created by
     * {@link java.util.Collections#nCopies(int, Object)}, skipping and counting can
     * advance across repeated values in one step.</p>
     *
     * <p>Inputs are read from left to right. If an input throws, a retry reuses values
     * already read from earlier inputs. Any movement of the failing input is permanent.
     * A completed triple is consumed even if its mapper or consumer throws.</p>
     *
     * <p>Calling back into this view from an input's {@code hasNext()} or {@code next()}
     * during selection throws {@link IllegalStateException}. Mappers and downstream
     * actions may read subsequent triples.</p>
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
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @param a the first iterable, which may be {@code null}
     * @param b the second iterable, which may be {@code null}
     * @param c the third iterable, which may be {@code null}
     * @param valueForNoneA the default value for the first iterable
     * @param valueForNoneB the default value for the second iterable
     * @param valueForNoneC the default value for the third iterable
     * @return an iterator of triples up to the length of the longest input
     */
    public static <A, B, C> TriIterator<A, B, C> zip(final Iterable<? extends A> a, final Iterable<? extends B> b, final Iterable<? extends C> c,
            final A valueForNoneA, final B valueForNoneB, final C valueForNoneC) {
        if (a == null && b == null && c == null) {
            return empty();
        }

        return zip(Iterators.FixedZip.input(a), Iterators.FixedZip.input(b), Iterators.FixedZip.input(c), valueForNoneA, valueForNoneB, valueForNoneC);
    }

    /**
     * Combines elements at corresponding positions in three iterators into triples.
     * Iteration stops as soon as any input is exhausted. A {@code null} input gives
     * an empty iterator.
     *
     * <p>The input iterators must advance independently. When using the same collection
     * more than once, obtain a separate iterator for each position.</p>
     *
     * <p>Inputs are read from left to right. If an input throws, a retry reuses values
     * already read from earlier inputs. Any movement of the failing input is permanent.
     * A completed triple is consumed even if its mapper or consumer throws.</p>
     *
     * <p>Calling back into this view from an input's {@code hasNext()} or {@code next()}
     * during selection throws {@link IllegalStateException}. Mappers and downstream
     * actions may read subsequent triples.</p>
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
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @param iterA the first iterator, which may be {@code null}
     * @param iterB the second iterator, which may be {@code null}
     * @param iterC the third iterator, which may be {@code null}
     * @return an iterator of triples up to the length of the shortest input
     */
    public static <A, B, C> TriIterator<A, B, C> zip(final Iterator<? extends A> iterA, final Iterator<? extends B> iterB, final Iterator<? extends C> iterC) {
        if (iterA == null || iterB == null || iterC == null) {
            return empty();
        }

        return zipIterators(iterA, iterB, iterC, null, null, null, false);
    }

    /**
     * Combines elements at corresponding positions in three iterators into triples.
     * Iteration continues until all inputs are exhausted. Each exhausted input contributes
     * its default value. A {@code null} input is treated as empty.
     *
     * <p>The input iterators must advance independently. When using the same collection
     * more than once, obtain a separate iterator for each position.</p>
     *
     * <p>Inputs are read from left to right. If an input throws, a retry reuses values
     * already read from earlier inputs. Any movement of the failing input is permanent.
     * A completed triple is consumed even if its mapper or consumer throws.</p>
     *
     * <p>Calling back into this view from an input's {@code hasNext()} or {@code next()}
     * during selection throws {@link IllegalStateException}. Mappers and downstream
     * actions may read subsequent triples.</p>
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
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @param iterA the first iterator, which may be {@code null}
     * @param iterB the second iterator, which may be {@code null}
     * @param iterC the third iterator, which may be {@code null}
     * @param valueForNoneA the default value for the first iterator
     * @param valueForNoneB the default value for the second iterator
     * @param valueForNoneC the default value for the third iterator
     * @return an iterator of triples up to the length of the longest input
     */
    public static <A, B, C> TriIterator<A, B, C> zip(final Iterator<? extends A> iterA, final Iterator<? extends B> iterB, final Iterator<? extends C> iterC,
            final A valueForNoneA, final B valueForNoneB, final C valueForNoneC) {
        if (iterA == null && iterB == null && iterC == null) {
            return empty();
        }

        return zipIterators(iterA, iterB, iterC, valueForNoneA, valueForNoneB, valueForNoneC, true);
    }

    private static <A, B, C> TriIterator<A, B, C> zipIterators(final Iterator<? extends A> iterA, final Iterator<? extends B> iterB,
            final Iterator<? extends C> iterC, final A valueForNoneA, final B valueForNoneB, final C valueForNoneC, final boolean padded) {
        // Keep the inputs in clearable fields. Capturing the method arguments would retain exhausted sources.
        final class ZippedIterator extends TriIterator<A, B, C> implements Iterators.FixedZip {
            private Iterator<? extends A> iterA;
            private Iterator<? extends B> iterB;
            private Iterator<? extends C> iterC;
            private A valueForNoneA;
            private B valueForNoneB;
            private C valueForNoneC;
            private boolean hasNext1;
            private boolean hasNext2;
            private boolean hasNext3;
            private boolean reading;

            // A pending value may itself be null. Only a completed read can set the corresponding flag.
            private boolean pending1;
            private A value1;
            private boolean pending2;
            private B value2;

            ZippedIterator(final Iterator<? extends A> iterA, final Iterator<? extends B> iterB, final Iterator<? extends C> iterC, final A valueForNoneA,
                    final B valueForNoneB, final C valueForNoneC) {
                this.iterA = iterA;
                this.iterB = iterB;
                this.iterC = iterC;
                this.valueForNoneA = valueForNoneA;
                this.valueForNoneB = valueForNoneB;
                this.valueForNoneC = valueForNoneC;
            }

            private boolean probe1() {
                if (pending1) {
                    return true;
                }

                if (!hasNext1 && iterA != null) {
                    hasNext1 = iterA.hasNext();

                    if (!hasNext1) {
                        iterA = null;
                    }
                }

                return hasNext1;
            }

            private boolean probe2() {
                if (pending2) {
                    return true;
                }

                if (!hasNext2 && iterB != null) {
                    hasNext2 = iterB.hasNext();

                    if (!hasNext2) {
                        iterB = null;
                    }
                }

                return hasNext2;
            }

            private boolean probe3() {
                if (!hasNext3 && iterC != null) {
                    hasNext3 = iterC.hasNext();

                    if (!hasNext3) {
                        iterC = null;
                    }
                }

                return hasNext3;
            }

            private boolean available() {
                // Even the first input may call back after moving its cursor. Reading the
                // zip then would combine values from different positions.
                checkSelection(reading);
                reading = true;
                try {
                    final boolean first = (padded || iterB != null && iterC != null) && probe1();
                    if (padded ? first || probe2() || probe3() : first && probe2() && probe3()) {
                        return true;
                    }
                } finally {
                    reading = false;
                }

                // A shorter input may end during a failed read. Never emit the incomplete tuple on retry.
                release();
                return false;
            }

            private void release() {
                clearPending();
                iterA = null;
                iterB = null;
                iterC = null;
                valueForNoneA = null;
                valueForNoneB = null;
                valueForNoneC = null;
            }

            private void clearPending() {
                value1 = null;
                pending1 = false;
                value2 = null;
                pending2 = false;
            }

            // Keep ordinary reads in locals. Only a failing input needs a buffer for earlier
            // values. Padding never creates a pending item of its own, so a failed last read
            // cannot produce an extra tuple consisting entirely of defaults.
            private A next1() {
                if (pending1) {
                    final A result = value1;
                    pending1 = false;
                    value1 = null;
                    return result;
                }

                // available() always checks the first input, including when padding is enabled.
                if (!hasNext1) {
                    return valueForNoneA;
                }

                hasNext1 = false;
                reading = true;
                try {
                    return iterA.next();
                } finally {
                    reading = false;
                }
            }

            private B next2(final A a) {
                if (pending2) {
                    final B result = value2;
                    pending2 = false;
                    value2 = null;
                    return result;
                }

                reading = true;
                try {
                    if (!probe2()) {
                        return valueForNoneB;
                    }

                    hasNext2 = false;
                    return iterB.next();
                } catch (final Throwable failure) {
                    pending1 = iterA != null;
                    value1 = a;
                    throw failure;
                } finally {
                    reading = false;
                }
            }

            private C next3(final A a, final B b) {
                reading = true;
                try {
                    if (!probe3()) {
                        return valueForNoneC;
                    }

                    hasNext3 = false;
                    return iterC.next();
                } catch (final Throwable failure) {
                    pending1 = iterA != null;
                    value1 = a;
                    pending2 = iterB != null;
                    value2 = b;
                    throw failure;
                } finally {
                    reading = false;
                }
            }

            @Override
            public boolean hasNext() {
                return available();
            }

            @Override
            long fixedBatchSize() {
                if (reading || pending1 || pending2) {
                    return -1;
                }
                final long a = Iterators.FixedZip.size(iterA);
                final long b = Iterators.FixedZip.size(iterB);
                final long c = Iterators.FixedZip.size(iterC);
                if (a < 0 || b < 0 || c < 0) {
                    return -1;
                }
                return padded ? Math.max(a, Math.max(b, c)) : Math.min(a, Math.min(b, c));
            }

            @Override
            public long advanceFixed(final long limit) {
                final long size = fixedBatchSize();
                if (size < 0) {
                    return -1;
                }
                final long rows = Math.min(size, limit);
                if (rows > 0) {
                    iterA = Iterators.FixedZip.advance(iterA, rows);
                    iterB = Iterators.FixedZip.advance(iterB, rows);
                    iterC = Iterators.FixedZip.advance(iterC, rows);
                }
                hasNext1 = false;
                hasNext2 = false;
                hasNext3 = false;
                if (rows == size) {
                    release();
                }
                return rows;
            }

            @Override
            public long count() {
                long count = 0;

                while (true) {
                    final long batch = advanceFixed(Long.MAX_VALUE);
                    if (batch >= 0) {
                        return Math.addExact(count, batch);
                    }

                    // Preserve read order and pending values. Once a shorter input
                    // ends, the remaining padded suffix can become a fixed batch.
                    final Iterator<?> aInput = iterA;
                    final Iterator<?> bInput = iterB;
                    final Iterator<?> cInput = iterC;
                    do {
                        if (!available()) {
                            return count;
                        }
                        final A a = next1();
                        final B b = next2(a);
                        next3(a, b);
                        count++;
                    } while (aInput == iterA && bInput == iterB && cInput == iterC);
                }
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

                final A a = next1();
                final B b = next2(a);
                return Triple.of(a, b, next3(a, b));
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

                final A a = next1();
                final B b = next2(a);
                action.accept(a, b, next3(a, b));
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
                    final A a = next1();
                    final B b = next2(a);
                    action.accept(a, b, next3(a, b));
                }
            }

            /**
             * @throws IllegalArgumentException if {@code mapper} is {@code null}.
             */
            @Override
            public <R> ObjIterator<R> map(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) throws IllegalArgumentException {
                N.checkArgNotNull(mapper, cs.mapper);

                final class MappedIterator extends ObjIterator<R> {
                    private TriFunction<? super A, ? super B, ? super C, ? extends R> fn;

                    MappedIterator(final TriFunction<? super A, ? super B, ? super C, ? extends R> fn) {
                        this.fn = fn;
                    }

                    @Override
                    public boolean hasNext() {
                        if (fn != null && available()) {
                            return true;
                        }

                        fn = null;
                        return false;
                    }

                    @Override
                    public R next() {
                        if (!hasNext()) {
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final A a = next1();
                        final B b = next2(a);
                        return fn.apply(a, b, next3(a, b));
                    }

                    @Override
                    public void forEachRemaining(final Consumer<? super R> action) {
                        N.requireNonNull(action, cs.action);

                        while (hasNext()) {
                            final A a = next1();
                            final B b = next2(a);
                            action.accept(fn.apply(a, b, next3(a, b)));
                        }
                    }

                    @Override
                    public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super R, E> action) throws E {
                        N.checkArgNotNull(action, cs.action);

                        while (hasNext()) {
                            final A a = next1();
                            final B b = next2(a);
                            action.accept(fn.apply(a, b, next3(a, b)));
                        }
                    }
                }

                return new MappedIterator(mapper);
            }
        }

        return new ZippedIterator(iterA, iterB, iterC, valueForNoneA, valueForNoneB, valueForNoneC);
    }

    /**
     * Returns a lazy view that splits each element of the input iterator into a triple.
     * The input element has already been consumed if {@code unzipFunction} throws.
     *
     * <p>The callback fills a reusable {@link Triple} whose components start as {@code null}
     * on each call. The callback must not retain this holder. Each call to {@link #next()}
     * returns a separate shallow snapshot.</p>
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
     * @param <T> the input element type
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @param iterator the input iterator, which may be {@code null}
     * @param unzipFunction the callback that splits each element into its components
     * @return an iterator of triples, or an empty iterator if {@code iterator} is {@code null}
     * @throws IllegalArgumentException if {@code unzipFunction} is {@code null}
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
     * Returns a lazy view that splits each element of the input iterable into a triple.
     * The input element has already been consumed if {@code unzipFunction} throws.
     * The source iterator is obtained when this method is called.
     *
     * <p>The callback fills a reusable {@link Triple} whose components start as {@code null}
     * on each call. The callback must not retain this holder. Each call to {@link #next()}
     * returns a separate shallow snapshot.</p>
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
     * @param <T> the input element type
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @param iterable the input iterable, which may be {@code null}
     * @param unzipFunction the callback that splits each element into its components
     * @return an iterator of triples, or an empty iterator if {@code iterable} is {@code null}
     * @throws IllegalArgumentException if {@code unzipFunction} is {@code null}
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
     * Consumes the input iterator and collects each of the three components separately.
     * Each collection factory receives a size hint of zero. A {@code null} input adds no elements.
     *
     * <p>Use distinct collections with independent backing storage. The method rejects
     * duplicate collection instances before consuming input. If a callback or an addition
     * fails, input may have been consumed and some collections may have been updated.</p>
     *
     * <p>The callback fills a reusable {@link Triple} whose components start as {@code null}
     * on each call. The callback must not retain this holder.</p>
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
     * @param <T> the input element type
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @param <LC> the first output collection type
     * @param <MC> the second output collection type
     * @param <RC> the third output collection type
     * @param iterator the input iterator, which may be {@code null}
     * @param unzipFunction the callback that splits each element into its components
     * @param leftSupplier the factory for the first output collection
     * @param middleSupplier the factory for the second output collection
     * @param rightSupplier the factory for the third output collection
     * @return a {@code Triple} containing the three output collections
     * @throws IllegalArgumentException if the callback or a supplier is {@code null} or two output collections are the same instance
     * @throws NullPointerException if a supplier returns {@code null}
     * @throws UnsupportedOperationException if a destination does not support adding a remaining component
     */
    public static <T, A, B, C, LC extends Collection<A>, MC extends Collection<B>, RC extends Collection<C>> Triple<LC, MC, RC> unzip(
            final Iterator<? extends T> iterator, final BiConsumer<? super T, Triple<A, B, C>> unzipFunction, final IntFunction<? extends LC> leftSupplier,
            final IntFunction<? extends MC> middleSupplier, final IntFunction<? extends RC> rightSupplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        return unzipToCollections(iterator, null, unzipFunction, leftSupplier, middleSupplier, rightSupplier);
    }

    /**
     * Consumes the input iterable and collects each of the three components separately.
     * Each collection factory receives the size of the input if it is a {@link Collection},
     * or zero otherwise. A {@code null} input adds no elements.
     *
     * <p>Use distinct collections with independent backing storage. The method rejects
     * duplicate collection instances before consuming input. If a callback or an addition
     * fails, input may have been consumed and some collections may have been updated.</p>
     *
     * <p>The callback fills a reusable {@link Triple} whose components start as {@code null}
     * on each call. The callback must not retain this holder.</p>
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
     * @param <T> the input element type
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @param <LC> the first output collection type
     * @param <MC> the second output collection type
     * @param <RC> the third output collection type
     * @param iterable the input iterable, which may be {@code null}
     * @param unzipFunction the callback that splits each element into its components
     * @param leftSupplier the factory for the first output collection
     * @param middleSupplier the factory for the second output collection
     * @param rightSupplier the factory for the third output collection
     * @return a {@code Triple} containing the three output collections
     * @throws IllegalArgumentException if the callback or a supplier is {@code null} or two output collections are the same instance
     * @throws NullPointerException if a supplier returns {@code null}
     * @throws UnsupportedOperationException if a destination does not support adding a remaining component
     */
    public static <T, A, B, C, LC extends Collection<A>, MC extends Collection<B>, RC extends Collection<C>> Triple<LC, MC, RC> unzip(
            final Iterable<? extends T> iterable, final BiConsumer<? super T, Triple<A, B, C>> unzipFunction, final IntFunction<? extends LC> leftSupplier,
            final IntFunction<? extends MC> middleSupplier, final IntFunction<? extends RC> rightSupplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        return unzipToCollections(null, iterable, unzipFunction, leftSupplier, middleSupplier, rightSupplier);
    }

    private static <T, A, B, C, LC extends Collection<A>, MC extends Collection<B>, RC extends Collection<C>> Triple<LC, MC, RC> unzipToCollections(
            final Iterator<? extends T> iterator, final Iterable<? extends T> iterable, final BiConsumer<? super T, Triple<A, B, C>> unzipFunction,
            final IntFunction<? extends LC> leftSupplier, final IntFunction<? extends MC> middleSupplier, final IntFunction<? extends RC> rightSupplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(unzipFunction, cs.unzipFunction);
        N.checkArgNotNull(leftSupplier, cs.leftSupplier);
        N.checkArgNotNull(middleSupplier, cs.middleSupplier);
        N.checkArgNotNull(rightSupplier, cs.rightSupplier);

        final int sizeHint = iterable instanceof Collection<?> c ? c.size() : 0;
        final LC collectionA = N.requireNonNull(leftSupplier.apply(sizeHint), "leftSupplier.apply(...)");
        final MC collectionB = N.requireNonNull(middleSupplier.apply(sizeHint), "middleSupplier.apply(...)");
        final RC collectionC = N.requireNonNull(rightSupplier.apply(sizeHint), "rightSupplier.apply(...)");
        N.checkArgument(collectionA != collectionB && collectionA != collectionC && collectionB != collectionC,
                "Output collections must be distinct instances");

        // Create all destinations before acquiring a potentially single-use iterator.
        // Only the shared default factory produces lists with deferred capacity.
        final int capacity = leftSupplier == middleSupplier && leftSupplier == rightSupplier ? N.deferredCapacity(leftSupplier, sizeHint) : 0;
        drainUnzipped(iterable == null ? iterator : iterable.iterator(), unzipFunction, collectionA, collectionB, collectionC, capacity);

        return Triple.of(collectionA, collectionB, collectionC);
    }

    private static <T, A, B, C> void drainUnzipped(final Iterator<? extends T> iterator, final BiConsumer<? super T, Triple<A, B, C>> unzipFunction,
            final Collection<A> collectionA, final Collection<B> collectionB, final Collection<C> collectionC, final int capacity) {
        if (iterator != null && iterator.hasNext()) {
            final Triple<A, B, C> tmp = new Triple<>();

            do {
                clearOutput(tmp);
                unzipFunction.accept(iterator.next(), tmp);
                collectionA.add(tmp.left());
                collectionB.add(tmp.middle());
                collectionC.add(tmp.right());
                N.reserveResult(collectionA, capacity);
                N.reserveResult(collectionB, capacity);
                N.reserveResult(collectionC, capacity);
            } while (iterator.hasNext());
        }
    }

    /**
     * Consumes the next triple and passes its three components directly to {@code action}
     * without creating an intermediate {@link Triple}.
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on the next triple
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws NoSuchElementException if no triples remain
     * @throws E if the action throws an exception
     */
    protected abstract <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
            throws IllegalArgumentException, NoSuchElementException, E;

    /**
     * Applies {@code action} to each remaining triple as a {@link Triple}.
     * Traversal stops when the iterator is exhausted or the action throws.
     *
     * @param action the action to perform on each remaining triple
     * @throws NullPointerException if {@code action} is {@code null}
     * @deprecated Use {@link #forEachRemaining(TriConsumer)} to receive the components directly.
     */
    @Deprecated
    @Override
    public void forEachRemaining(final Consumer<? super Triple<A, B, C>> action) throws NullPointerException {
        N.requireNonNull(action, cs.action);

        super.forEachRemaining(action);
    }

    /**
     * Applies {@code action} to the three components of each remaining triple.
     * Traversal stops when the iterator is exhausted or the action throws.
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
     * @param action the action to perform on each remaining triple
     * @throws IllegalArgumentException if {@code action} is {@code null}, even if no triples remain
     * @implSpec The default implementation delegates to {@link #foreachRemaining(Throwables.TriConsumer)}.
     */
    public void forEachRemaining(final TriConsumer<? super A, ? super B, ? super C> action) throws IllegalArgumentException {
        N.checkArgNotNull(action, cs.action);

        foreachRemaining(action);
    }

    /**
     * Applies {@code action} to the three components of each remaining triple.
     * Traversal stops when the iterator is exhausted or the action throws.
     * The action may throw a checked exception.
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
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each remaining triple
     * @throws IllegalArgumentException if {@code action} is {@code null}, even if no triples remain
     * @throws E if the action throws an exception
     * @implSpec The default implementation calls {@link #next(Throwables.TriConsumer)} while
     *           {@link #hasNext()} reports more triples.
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
     * Returns a lazy view that skips up to {@code n} remaining triples.
     * The skip starts on the first traversal of the view, including a call to {@link #hasNext()}.
     * If fewer than {@code n} triples remain, the skip consumes them all.
     *
     * <p>If a source read fails, the next traversal resumes the unfinished skip. Completed
     * skips and any side effects of the failed read are preserved. Traversing the view
     * recursively during the skip throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] nums = {1, 2, 3, 4, 5};
     * String[] strs = {"a", "b", "c", "d", "e"};
     * Boolean[] flags = {true, false, true, false, true};
     * TriIterator<Integer, String, Boolean> iter = TriIterator.zip(nums, strs, flags).skip(2);
     * iter.forEachRemaining((num, str, flag) ->
     *     System.out.println(num + ", " + str + ", " + flag));
     * // Remaining values: (3, c, true), (4, d, false), (5, e, true)
     * }</pre>
     *
     * @param n the number of triples to skip
     * @return this iterator if {@code n == 0} or this iterator is {@link #empty()}, otherwise a view
     *         that skips the requested triples
     * @throws IllegalArgumentException if {@code n} is negative
     * @see #limit(long)
     */
    public TriIterator<A, B, C> skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        return n == 0 || this == EMPTY ? this : new SkippedIterator<>(this, n);
    }

    @Override
    long advanceBatch(final long limit) {
        if (limit <= 0) {
            return 0;
        }
        if (this instanceof Iterators.FixedZip zip) {
            final long batch = zip.advanceFixed(limit);
            if (batch >= 0) {
                return batch;
            }
        }
        if (!hasNext()) {
            return 0;
        }

        next(DO_NOTHING);
        return 1;
    }

    private static final class SkippedIterator<A, B, C> extends TriIterator<A, B, C> implements Skip {
        private TriIterator<A, B, C> iter;
        private long offset;

        SkippedIterator(final TriIterator<A, B, C> iter, final long offset) {
            this.iter = iter;
            this.offset = offset;
        }

        @Override
        public TriIterator<A, B, C> input() {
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

        @Override
        public Triple<A, B, C> next() {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return iter.next();
        }

        @Override
        protected <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action) throws E {
            N.checkArgNotNull(action, cs.action);

            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            iter.next(action);
        }

        @Override
        public void forEachRemaining(final TriConsumer<? super A, ? super B, ? super C> action) {
            N.checkArgNotNull(action, cs.action);

            if (skipRemaining()) {
                iter.forEachRemaining(action);
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action) throws E {
            N.checkArgNotNull(action, cs.action);

            if (skipRemaining()) {
                iter.foreachRemaining(action);
            }
        }

        @Override
        public long count() {
            return skipRemaining() ? iter.count() : 0;
        }

        @Override
        public Triple<A, B, C>[] toArray() {
            return skipRemaining() ? iter.toArray() : TriIterator.<A, B, C> empty().toArray();
        }

        @Override
        public List<Triple<A, B, C>> toList() {
            return skipRemaining() ? iter.toList() : new ArrayList<>();
        }
    }

    /**
     * Returns a lazy view of at most the next {@code count} triples.
     * If fewer triples remain, the view yields all of them.
     * A limit of zero returns an empty iterator without reading the source.
     *
     * <p>Each read reserves a position before calling the source. A bulk read may reserve
     * a whole batch. Unused positions become available again even if the read fails.
     * A delivered triple counts toward the limit even if a downstream action or mapper
     * throws. Derived views share the remaining allowance.</p>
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
     * // Remaining values: (0,0,0), (1,2,3), (2,4,6), (3,6,9), (4,8,12)
     * }</pre>
     *
     * @param count the maximum number of triples to return
     * @return a view of at most {@code count} triples, or an empty iterator if {@code count == 0}
     * @throws IllegalArgumentException if {@code count} is negative
     * @see #skip(long)
     */
    public TriIterator<A, B, C> limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        return count == 0 || this == EMPTY ? empty() : new LimitedIterator<>(this, count);
    }

    private static final class LimitedIterator<A, B, C> extends TriIterator<A, B, C> implements Limit<TriIterator<A, B, C>> {
        private TriIterator<A, B, C> iter;
        private long offset;
        private long remaining;

        LimitedIterator(final TriIterator<A, B, C> iter, final long remaining) {
            this.iter = iter;
            offset = Skip.initialOffset(iter);
            this.remaining = remaining;
        }

        @Override
        public TriIterator<A, B, C> input() {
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
        public LimitedIterator<A, B, C> parentLimit() {
            return iter instanceof LimitedIterator<A, B, C> parent ? parent : null;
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
        public Triple<A, B, C> next() {
            final TriIterator<A, B, C> source = requireRead(true);
            boolean delivered = false;
            try {
                final Triple<A, B, C> result = source.next();
                delivered = true;
                return result;
            } finally {
                finishRead(delivered ? 1 : 0);
            }
        }

        @Override
        protected <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action) throws E {
            N.checkArgNotNull(action, cs.action);

            // A failed source read leaves the quota intact. A delivered triple counts even if the action throws.
            read(requireRead(true), (a, b, c) -> {
                finishRead(1);
                action.accept(a, b, c);
            });
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action) throws E {
            N.checkArgNotNull(action, cs.action);

            final Throwables.TriConsumer<A, B, C, E> counting = (a, b, c) -> {
                finishRead(1);
                action.accept(a, b, c);
            };

            drain(counting);
        }

        private <E extends Exception> void drain(final Throwables.TriConsumer<A, B, C, E> counting) throws E {
            TriIterator<A, B, C> source;

            while ((source = beginRead(true)) != null) {
                read(source, counting);
            }
        }

        private <E extends Exception> void read(final TriIterator<A, B, C> source, final Throwables.TriConsumer<A, B, C, E> counting) throws E {
            final long reservation = offset;
            try {
                source.next(counting);
            } finally {
                // The counting callback releases the reservation before invoking user code.
                // Only an unsuccessful source read still owns the reservation here.
                if (offset == reservation) {
                    finishRead(0);
                }
            }
        }
    }

    /**
     * Returns a lazy view of the remaining triples that satisfy {@code predicate}.
     * Calling {@link #hasNext()} on the view can advance the source and buffer the next match.
     * If the predicate throws, the triple being tested has already been consumed.
     *
     * <p>Once the view reports no more triples, it stays exhausted even if the source
     * later has more triples.</p>
     *
     * <p>Chained filters test each candidate in order. Each view buffers its own match,
     * and the traversal stack stays bounded even for long chains. Reading the view
     * recursively during selection throws {@link IllegalStateException}.</p>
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
     * // Remaining values: (3, ccc, true), (5, eeeee, true)
     * }</pre>
     *
     * @param predicate the condition to test for each triple
     * @return a view of the matching triples
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     */
    public TriIterator<A, B, C> filter(final TriPredicate<? super A, ? super B, ? super C> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return this == EMPTY ? empty() : new FilteredIterator<>(this, predicate);
    }

    private static final class FilteredIterator<A, B, C> extends BufferedIterator<A, B, C> implements FilterStage {
        private final byte depth;
        private TriIterator<A, B, C> source;
        private TriPredicate<? super A, ? super B, ? super C> predicate;
        private final Triple<A, B, C> holder = new Triple<>();
        private final Throwables.TriConsumer<A, B, C, RuntimeException> setNext;
        private boolean ready;
        private boolean selecting;

        FilteredIterator(final TriIterator<A, B, C> source, final TriPredicate<? super A, ? super B, ? super C> predicate) {
            depth = FilterStage.depthAfter(source);
            this.source = source;
            this.predicate = predicate;
            setNext = source instanceof FilteredIterator<A, B, C> ? null : holder::set;
        }

        @Override
        public boolean hasNext() {
            if (ready || source == null) {
                return ready;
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
                while (single || source.hasNext()) {
                    if (source instanceof FilteredIterator<A, B, C> previous) {
                        // The previous stage has already buffered this value. Copy it before
                        // the predicate can advance that stage through another reference.
                        holder.set(previous.holder.left(), previous.holder.middle(), previous.holder.right());
                        previous.ready = false;
                    } else {
                        source.next(setNext);
                    }

                    if (predicate.test(holder.left(), holder.middle(), holder.right())) {
                        ready = true;
                        return true;
                    }

                    if (single) {
                        return false;
                    }
                }

                source = null;
                predicate = null;
                return false;
            } finally {
                selecting = false;
                if (!ready) {
                    clearOutput(holder);
                }
            }
        }

        @Override
        public byte depth() {
            return depth;
        }

        @Override
        public Iterator<?> beginSelection() {
            if (ready) {
                return this;
            }

            checkSelection(selecting);
            selecting = true;
            return source;
        }

        @Override
        public void cancelSelection(final boolean exhausted) {
            if (exhausted) {
                source = null;
                predicate = null;
            }
            if (!ready) {
                clearOutput(holder);
            }
            selecting = false;
        }

        @Override
        Triple<A, B, C> read() {
            if (!ready && !hasNext()) {
                return null;
            }

            ready = false;
            return holder;
        }
    }

    /**
     * Returns a lazy view that applies {@code mapper} to each remaining triple.
     * The view and this iterator share a cursor and any limit on this iterator.
     * If the mapper throws, the triple passed to it has already been consumed.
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
     * @param <R> the result type
     * @param mapper the function to apply to each triple
     * @return an {@link ObjIterator} of the mapped results
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @implSpec The default implementation calls {@link #next(Throwables.TriConsumer)} with a
     *           reusable {@link Triple}. Overrides may avoid the holder but must preserve
     *           this iterator's pending skips and remaining limit.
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
                final A left;
                final B middle;
                final C right;

                try {
                    iter.next(setNext);
                    left = tmp.left();
                    middle = tmp.middle();
                    right = tmp.right();
                } finally {
                    // A source may fail after it has already supplied the values.
                    clearOutput(tmp);
                }
                return mapper.apply(left, middle, right);
            }
        };
    }

    /**
     * Counts and consumes the remaining triples. The default implementation
     * processes the components directly to avoid creating intermediate {@link Triple} objects.
     * On normal completion, the cursor is at the end of the iteration.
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
     * @return the number of remaining triples, or {@code 0} if none remain
     */
    @Beta
    @Override
    public long count() {
        final long[] count = { 0 };
        forEachRemaining((a, b, c) -> count[0]++);
        return count[0];
    }

    /**
     * Returns a {@link Stream} over the remaining triples.
     *
     * <p>The stream shares this iterator's cursor and reads triples as needed.
     * A short-circuiting operation may leave triples unconsumed. Avoid using this
     * iterator independently while traversing the stream.
     * Closing the stream does not close the original input iterators.</p>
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
     * @return a stream backed by this iterator
     * @see #stream(TriFunction)
     */
    public Stream<Triple<A, B, C>> stream() {
        return Stream.of(this);
    }

    /**
     * Returns a {@link Stream} that applies {@code mapper} to each remaining triple on demand.
     *
     * <p>The stream shares this iterator's cursor and reads triples as needed.
     * A short-circuiting operation may leave triples unconsumed. Avoid using this
     * iterator independently while traversing the stream.
     * Closing the stream does not close the original input iterators.</p>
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
     * @param <R> the result type
     * @param mapper the function to apply to each triple
     * @return a stream of the mapped results
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #stream()
     * @see #map(TriFunction)
     */
    public <R> Stream<R> stream(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        return Stream.of(map(mapper));
    }

    /**
     * Consumes the remaining triples and collects each component into a separate list.
     * Each list preserves iteration order and duplicates.
     *
     * <p>Use distinct collections with independent backing storage. The method rejects
     * duplicate collection instances before consuming input. If a callback or an addition
     * fails, input may have been consumed and some collections may have been updated.</p>
     *
     * <p>The same supplier creates all three lists, so the compiler cannot check each
     * list's element type. A prepopulated, externally shared, or runtime-checked list
     * can cause heap pollution or a {@link ClassCastException}. Use a constructor reference
     * such as {@code ArrayList::new} or pass separate, type-checked suppliers to
     * {@link #unzipToCollections(Supplier, Supplier, Supplier)}.</p>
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
     * @param supplier the factory called once per component to create the three lists
     * @return a {@code Triple} containing the lists in component order
     * @throws IllegalArgumentException if a supplier is {@code null} or two output collections are the same instance
     * @throws NullPointerException if a supplier returns {@code null}
     * @throws UnsupportedOperationException if a destination does not support adding a remaining component
     * @see #unzipToSets(Supplier)
     * @see #unzipToCollections(Supplier, Supplier, Supplier)
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public Triple<List<A>, List<B>, List<C>> unzipToLists(final Supplier<? extends List> supplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(supplier, cs.supplier);

        final List<A> listA = N.requireNonNull(supplier.get(), "supplier.get()");
        final List<B> listB = N.requireNonNull(supplier.get(), "supplier.get()");
        final List<C> listC = N.requireNonNull(supplier.get(), "supplier.get()");
        return collectRemaining(listA, listB, listC);
    }

    /**
     * Consumes the remaining triples and collects each component into a separate collection.
     * Each supplier can choose a different collection implementation.
     *
     * <p>Use distinct collections with independent backing storage. The method rejects
     * duplicate collection instances before consuming input. If a callback or an addition
     * fails, input may have been consumed and some collections may have been updated.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriIterator<String, Integer, Boolean> iter = TriIterator.zip(
     *     new String[] { "a", "b" }, new Integer[] { 1, 2 }, new Boolean[] { true, false });
     * Triple<Set<String>, List<Integer>, List<Boolean>> result = iter.unzipToCollections(LinkedHashSet::new, ArrayList::new, ArrayList::new);
     * }</pre>
     *
     * @param <LC> the first output collection type
     * @param <MC> the second output collection type
     * @param <RC> the third output collection type
     * @param leftSupplier the factory for the first output collection
     * @param middleSupplier the factory for the second output collection
     * @param rightSupplier the factory for the third output collection
     * @return a {@code Triple} containing the collections in component order
     * @throws IllegalArgumentException if a supplier is {@code null} or two output collections are the same instance
     * @throws NullPointerException if a supplier returns {@code null}
     * @throws UnsupportedOperationException if a destination does not support adding a remaining component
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
        return collectRemaining(collectionA, collectionB, collectionC);
    }

    private <LC extends Collection<A>, MC extends Collection<B>, RC extends Collection<C>> Triple<LC, MC, RC> collectRemaining(final LC collectionA,
            final MC collectionB, final RC collectionC) {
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
     * Consumes the remaining triples and collects each component into a separate set.
     * Each set removes duplicates independently according to its own equality rules.
     *
     * <p>Use distinct collections with independent backing storage. The method rejects
     * duplicate collection instances before consuming input. If a callback or an addition
     * fails, input may have been consumed and some collections may have been updated.</p>
     *
     * <p>The same supplier creates all three sets, so the compiler cannot check each
     * set's element type. A prepopulated, externally shared, or runtime-checked set
     * can cause heap pollution or a {@link ClassCastException}. Use a constructor reference
     * such as {@code LinkedHashSet::new} or pass separate, type-checked suppliers to
     * {@link #unzipToCollections(Supplier, Supplier, Supplier)}.</p>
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
     * @param supplier the factory called once per component to create the three sets
     * @return a {@code Triple} containing the sets in component order
     * @throws IllegalArgumentException if a supplier is {@code null} or two output collections are the same instance
     * @throws NullPointerException if a supplier returns {@code null}
     * @throws UnsupportedOperationException if a destination does not support adding a remaining component
     * @see #unzipToLists(Supplier)
     * @see #unzipToCollections(Supplier, Supplier, Supplier)
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public Triple<Set<A>, Set<B>, Set<C>> unzipToSets(final Supplier<? extends Set> supplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(supplier, cs.supplier);

        final Set<A> setA = N.requireNonNull(supplier.get(), "supplier.get()");
        final Set<B> setB = N.requireNonNull(supplier.get(), "supplier.get()");
        final Set<C> setC = N.requireNonNull(supplier.get(), "supplier.get()");
        return collectRemaining(setA, setB, setC);
    }

    /**
     * Consumes the remaining triples and returns them in iteration order
     * as a {@code Triple[]}.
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
     * @return an array of the remaining triples, or an empty array if none remain
     * @throws ArithmeticException if a known result or repeated run exceeds the maximum supported array length
     * @see #toList()
     */
    @SuppressWarnings("deprecation")
    public Triple<A, B, C>[] toArray() {
        return toArray(Triple.emptyArray());
    }

    /**
     * Consumes the remaining triples and stores them in iteration order.
     * If {@code a} is large enough, the method reuses it and sets the first unused
     * position to {@code null} if one exists. Otherwise, it allocates an array of the
     * same runtime type as {@code a}.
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
     * @param <T> the array component type
     * @param a the destination array
     * @return {@code a} if it fits all remaining triples, otherwise a new array
     * @throws NullPointerException if {@code a} is {@code null}, before consuming any triples
     * @throws ArrayStoreException if a remaining triple cannot be stored in the runtime component type of {@code a}
     * @throws ArithmeticException if a known result or repeated run exceeds the maximum supported array length
     * @deprecated Use {@link #toArray()} or {@link #toList()} instead.
     */
    @Deprecated
    public <T> T[] toArray(final T[] a) throws NullPointerException, ArrayStoreException {
        N.requireNonNull(a, cs.a);
        return toList().toArray(a);
    }

    /**
     * Consumes the remaining triples and collects them into a mutable {@link List}
     * in iteration order.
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
     * @return a mutable list of the remaining triples, or an empty list if none remain
     * @throws ArithmeticException if a known result or repeated run exceeds the maximum supported array length
     * @see #toArray()
     */
    public List<Triple<A, B, C>> toList() {
        return toCollection(Suppliers.ofList());
    }
}
