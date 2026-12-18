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
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.function.IntObjConsumer;
import com.landawn.abacus.util.stream.EntryStream;
import com.landawn.abacus.util.stream.Stream;

/**
 * An iterator over pairs. Each call to {@link #next()} returns a {@link Pair}.
 * Use {@link #forEachRemaining(BiConsumer)} or {@link #foreachRemaining(Throwables.BiConsumer)}
 * to receive the two components directly without creating an intermediate {@code Pair}.
 *
 * <p>{@link #unzipToLists(Supplier)}, {@link #unzipToSets(Supplier)}, and
 * {@link #unzipToCollections(Supplier, Supplier)} consume the remaining pairs
 * and collect each component separately.</p>
 *
 * <p>The cursor is mutable. Traversal is not thread-safe unless an implementation says otherwise.
 * Lazy views such as {@link #skip(long)}, {@link #limit(long)}, and {@link #filter(BiPredicate)}
 * share this iterator's cursor. Traversing a view also advances its source.</p>
 *
 * <p>The factory methods in this class return iterators whose {@link #remove()} method throws
 * {@link UnsupportedOperationException}. Subclasses can override {@code remove()}.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * String[] names = {"Alice", "Bob"};
 * Integer[] ages = {25, 30};
 * BiIterator<String, Integer> iter = BiIterator.zip(names, ages);
 * iter.forEachRemaining((name, age) -> System.out.println(name + ", " + age));
 * }</pre>
 *
 * @param <A> the first component type
 * @param <B> the second component type
 * @see Pair
 * @see TriIterator
 * @see ObjIterator
 * @see Iterators
 * @see Enumerations
 */
@SuppressWarnings("java:S6548")
public abstract class BiIterator<A, B> extends ImmutableIterator<Pair<A, B>> {

    // Reused holders are not cleared after each element solely for GC, matching TriIterator and the iterator/stream policy.
    // Generator output is still cleared BEFORE its callback so partially assigned pairs cannot retain stale components.

    /**
     * Constructs a {@code BiIterator} for use by subclasses.
     */
    protected BiIterator() {
    }

    /**
     * Resets the reused output holder to two {@code null} values, so that a component the
     * generator does not set is {@code null} rather than a leftover from the previous iteration.
     *
     * @param output the holder to clear
     */
    private static void clearOutput(final Pair<?, ?> output) {
        output.set(null, null);
    }

    /**
     * The shared empty iterator returned by {@link #empty()}.
     */
    @SuppressWarnings("rawtypes")
    private static final BiIterator EMPTY = new BiIterator() {
        /**
         * Always returns {@code false} because this iterator is empty.
         *
         * @return {@code false}
         */
        @Override
        public boolean hasNext() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if no pair or source entry remains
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
        protected void next(final Throwables.BiConsumer action) throws IllegalArgumentException, NoSuchElementException {
            // Validated before exhaustion is reported, so that a null action is rejected here exactly as the
            // other next(action) implementations in this class reject it - with IllegalArgumentException.
            N.checkArgNotNull(action, cs.action);

            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        /**
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         */
        @Override
        public void forEachRemaining(final BiConsumer action) throws IllegalArgumentException {
            N.checkArgNotNull(action, cs.action);

            // It's empty. Nothing to do.
        }

        /**
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         */
        @Override
        public void foreachRemaining(final Throwables.BiConsumer action) throws IllegalArgumentException {
            N.checkArgNotNull(action, cs.action);

            // It's empty. Nothing to do.
        }

        /**
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         */
        @Override
        public ObjIterator map(final BiFunction mapper) throws IllegalArgumentException {
            N.checkArgNotNull(mapper, cs.mapper);

            return ObjIterator.empty();
        }

        @Override
        public long count() {
            return 0;
        }

        @Override
        public EntryStream stream() {
            return EntryStream.empty();
        }

        @Override
        public Pair[] toArray() {
            return EMPTY_PAIR_ARRAY;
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

    private static final Throwables.BiConsumer<Object, Object, RuntimeException> DO_NOTHING = (a, b) -> {
        // do nothing;
    };

    @SuppressWarnings("rawtypes")
    private static final Pair[] EMPTY_PAIR_ARRAY = new Pair[0];

    /**
     * Returns the shared empty iterator.
     * {@link #hasNext()} always returns {@code false}, and {@link #next()} always
     * throws {@link NoSuchElementException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.empty();
     * iter.hasNext();   // false
     * }</pre>
     *
     * @param <A> the first component type
     * @param <B> the second component type
     * @return the empty {@code BiIterator}
     */
    @SuppressWarnings("unchecked")
    public static <A, B> BiIterator<A, B> empty() {
        return EMPTY;
    }

    /**
     * Returns an iterator over the key-value pairs of {@code map} in entry set order.
     * The map determines the order. For example, a {@link java.util.HashMap} makes no order
     * guarantees and a {@link java.util.LinkedHashMap} uses insertion order by default.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = Map.of("a", 1, "b", 2);
     * BiIterator<String, Integer> iter = BiIterator.of(map);
     * iter.forEachRemaining((key, value) -> System.out.println(key + "=" + value));
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param map the source map, which may be {@code null}
     * @return an iterator over the entries, or an empty iterator if {@code map} is {@code null} or empty
     * @see #of(Iterator)
     */
    public static <K, V> BiIterator<K, V> of(final Map<? extends K, ? extends V> map) {
        if (N.isEmpty(map)) {
            return empty();
        }

        return of(map.entrySet().iterator());
    }

    /**
     * Returns an iterator that reads key-value pairs from the supplied entry iterator.
     * The two iterators share a cursor. Traversal propagates exceptions from the source,
     * including {@link NoSuchElementException} on exhaustion. Keys and values may be
     * {@code null}. Reading a {@code null} entry throws {@link NullPointerException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = Map.of("a", 1, "b", 2);
     * Iterator<Map.Entry<String, Integer>> entryIter = map.entrySet().iterator();
     * BiIterator<String, Integer> iter = BiIterator.of(entryIter);
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param iterator the entry iterator, which may be {@code null}
     * @return an iterator over the entries, or an empty iterator if {@code iterator} is {@code null}
     * @see #of(Map)
     */
    public static <K, V> BiIterator<K, V> of(final Iterator<? extends Map.Entry<? extends K, ? extends V>> iterator) {
        if (iterator == null) {
            return empty();
        }

        return new BiIterator<>() {

            @Override
            public boolean hasNext() {
                return iterator.hasNext();
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if no pair or source entry remains
             * @throws NullPointerException if the source iterator returns a {@code null} map entry.
             */
            @Override
            public Pair<K, V> next() throws NoSuchElementException, NullPointerException {
                // Not Pair.from(entry): it rejects a null entry with IllegalArgumentException, while a null
                // entry from the source is not an argument and every other traversal path here throws NPE.
                final Map.Entry<? extends K, ? extends V> entry = iterator.next();

                return Pair.of(entry.getKey(), entry.getValue());
            }

            /**
             * {@inheritDoc}
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws NoSuchElementException if no pair or source entry remains
             * @throws NullPointerException if the source iterator returns a null entry
             * @throws E if {@code action} throws while processing the next pair
             */
            @Override
            protected <E extends Exception> void next(final Throwables.BiConsumer<? super K, ? super V, E> action)
                    throws IllegalArgumentException, NoSuchElementException, NullPointerException, E {
                N.checkArgNotNull(action, cs.action);

                final Map.Entry<? extends K, ? extends V> entry = iterator.next();

                action.accept(entry.getKey(), entry.getValue());
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws NullPointerException if the source iterator returns a null entry
             */
            @Override
            public void forEachRemaining(final BiConsumer<? super K, ? super V> action) throws IllegalArgumentException, NullPointerException {
                N.checkArgNotNull(action, cs.action);

                while (iterator.hasNext()) {
                    final Map.Entry<? extends K, ? extends V> entry = iterator.next();
                    action.accept(entry.getKey(), entry.getValue());
                }
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws NullPointerException if the source iterator returns a null entry
             * @throws E if {@code action} throws while processing a remaining entry
             */
            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.BiConsumer<? super K, ? super V, E> action)
                    throws IllegalArgumentException, NullPointerException, E {
                N.checkArgNotNull(action, cs.action);

                while (iterator.hasNext()) {
                    final Map.Entry<? extends K, ? extends V> entry = iterator.next();
                    action.accept(entry.getKey(), entry.getValue());
                }
            }

            /**
             * @throws IllegalArgumentException if {@code mapper} is {@code null}.
             */
            @Override
            public <R> ObjIterator<R> map(final BiFunction<? super K, ? super V, ? extends R> mapper) throws IllegalArgumentException {
                N.checkArgNotNull(mapper, cs.mapper);

                return new ObjIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return iterator.hasNext();
                    }

                    /**
                     * {@inheritDoc}
                     * @throws NoSuchElementException if no pair or source entry remains
                     * @throws NullPointerException if the source iterator returns a null entry
                     */
                    @Override
                    public R next() throws NoSuchElementException, NullPointerException {
                        final Map.Entry<? extends K, ? extends V> entry = iterator.next();

                        return mapper.apply(entry.getKey(), entry.getValue());
                    }
                };
            }
        };
    }

    /**
     * Generates an infinite sequence of pairs. Use {@link #limit(long)} or another terminating
     * operation to bound the iteration.
     *
     * <p>{@code output} fills a reusable {@link Pair} whose components start as {@code null} on every call.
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
     * // The explicit type witness is required: chaining limit(..) removes the target type that
     * // would otherwise let <A, B> be inferred from the assignment.
     * BiIterator<Integer, String> iter = BiIterator.<Integer, String> generate(pair -> {
     *     int n = counter.incrementAndGet();
     *     pair.set(n, "value" + n);
     * }).limit(5);
     * }</pre>
     *
     * @param <A> the first component type
     * @param <B> the second component type
     * @param output the callback that fills the reusable {@code Pair}
     * @return an infinite iterator of pairs
     * @throws IllegalArgumentException if {@code output} is {@code null}
     * @see #generate(BooleanSupplier, Consumer)
     */
    public static <A, B> BiIterator<A, B> generate(final Consumer<Pair<A, B>> output) throws IllegalArgumentException {
        return generate(com.landawn.abacus.util.function.BooleanSupplier.TRUE, output);
    }

    /**
     * Generates pairs while the availability test returns {@code true}. The iterator caches a positive
     * result until {@code output} is invoked. A negative result permanently exhausts the iterator
     * and releases its callbacks and buffered values.
     *
     * <p>{@code output} fills a reusable {@link Pair} whose components start as {@code null} on every call.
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
     * the following pair, but a recursive read such as {@code next()} throws {@code IllegalStateException}
     * to protect the shared holder. A downstream action may read subsequent values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * AtomicInteger counter = new AtomicInteger(0);
     * BiIterator<Integer, String> iter = BiIterator.generate(
     *     () -> counter.get() < 5,
     *     pair -> {
     *         int n = counter.incrementAndGet();
     *         pair.set(n, "value" + n);
     *     }
     * );
     * }</pre>
     *
     * @param <A> the first component type
     * @param <B> the second component type
     * @param hasNext the condition for generating another pair
     * @param output the callback that fills the reusable {@code Pair}
     * @return an iterator that generates pairs on demand
     * @throws IllegalArgumentException if {@code hasNext} or {@code output} is {@code null}
     */
    public static <A, B> BiIterator<A, B> generate(final BooleanSupplier hasNext, final Consumer<Pair<A, B>> output) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(output, cs.output);

        return new GeneratedIterator<>(hasNext, output);
    }

    // Producing and filtering share one delivery path. Only next() exposes a copy of the mutable holder.
    private abstract static class BufferedIterator<A, B> extends BiIterator<A, B> {
        abstract Pair<A, B> read();

        private Pair<A, B> requireNext() {
            final Pair<A, B> value = read();

            if (value == null) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return value;
        }

        @Override
        public Pair<A, B> next() {
            return requireNext().copy();
        }

        @Override
        protected <E extends Exception> void next(final Throwables.BiConsumer<? super A, ? super B, E> action) throws E {
            N.checkArgNotNull(action, cs.action);
            final Pair<A, B> value = requireNext();
            action.accept(value.left(), value.right());
        }

        @Override
        public void forEachRemaining(final BiConsumer<? super A, ? super B> action) {
            N.checkArgNotNull(action, cs.action);
            Pair<A, B> value;

            while ((value = read()) != null) {
                action.accept(value.left(), value.right());
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.BiConsumer<? super A, ? super B, E> action) throws E {
            N.checkArgNotNull(action, cs.action);
            Pair<A, B> value;

            while ((value = read()) != null) {
                action.accept(value.left(), value.right());
            }
        }

        @Override
        public <R> ObjIterator<R> map(final BiFunction<? super A, ? super B, ? extends R> mapper) {
            N.checkArgNotNull(mapper, cs.mapper);

            return new ObjIterator<>() {
                @Override
                public boolean hasNext() {
                    return BufferedIterator.this.hasNext();
                }

                @Override
                public R next() {
                    final Pair<A, B> value = requireNext();
                    return mapper.apply(value.left(), value.right());
                }
            };
        }
    }

    private static final class GeneratedIterator<A, B> extends BufferedIterator<A, B> {
        private BooleanSupplier available;
        private Consumer<Pair<A, B>> output;
        private Pair<A, B> holder = new Pair<>();
        private byte state;
        private boolean producing;

        GeneratedIterator(final BooleanSupplier available, final Consumer<Pair<A, B>> output) {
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
        Pair<A, B> read() {
            checkSelection(producing);
            if (!hasNext()) {
                return null;
            }

            final Pair<A, B> value = holder;
            produce(value, output);
            return value;
        }

        private void produce(final Pair<A, B> value, final Consumer<Pair<A, B>> producer) {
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
        public void forEachRemaining(final BiConsumer<? super A, ? super B> action) {
            N.checkArgNotNull(action, cs.action);
            checkSelection(producing);

            final Pair<A, B> value = holder;
            final Consumer<Pair<A, B>> producer = output;

            while (hasNext()) {
                produce(value, producer);
                action.accept(value.left(), value.right());
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.BiConsumer<? super A, ? super B, E> action) throws E {
            N.checkArgNotNull(action, cs.action);
            checkSelection(producing);

            final Pair<A, B> value = holder;
            final Consumer<Pair<A, B>> producer = output;

            while (hasNext()) {
                produce(value, producer);
                action.accept(value.left(), value.right());
            }
        }
    }

    /**
     * Generates a pair for each index from {@code fromIndex} inclusive to {@code toIndex} exclusive.
     *
     * <p>{@code output} fills a reusable {@link Pair} whose components start as {@code null} on every call.
     * The consumer must not retain the holder. The iterator clears partial results on failure and may keep
     * a successful result until the next call. Each {@code next()} returns a separate shallow snapshot.</p>
     *
     * <p>The cursor advances only when {@code output} returns normally. If the consumer throws, the
     * exception propagates and the next read retries the same index. External side effects persist,
     * so a consumer that always fails at a given index will keep failing there. Producing the final
     * pair releases the holder and consumer.</p>
     *
     * <p>From {@code output}, {@code hasNext()} still sees the current index and returns {@code true}.
     * A recursive read such as {@code next()} throws {@link IllegalStateException} to protect the shared
     * holder. A downstream action may read subsequent values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate pairs of (index, square of index)
     * BiIterator<Integer, Integer> iter = BiIterator.generate(0, 5, (i, pair) -> {
     *     pair.set(i, i * i);
     * });
     * // Produces: (0,0), (1,1), (2,4), (3,9), (4,16)
     * }</pre>
     *
     * @param <A> the first component type
     * @param <B> the second component type
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @param output the callback that receives the index and fills the reusable {@code Pair}
     * @return an iterator that generates one pair per index
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0} or {@code fromIndex > toIndex}
     * @throws IllegalArgumentException if {@code output} is {@code null}
     */
    public static <A, B> BiIterator<A, B> generate(final int fromIndex, final int toIndex, final IntObjConsumer<Pair<A, B>> output)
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

    private static final class IndexedIterator<A, B> extends BufferedIterator<A, B> {
        private int cursor;
        private final int toIndex;
        private IntObjConsumer<Pair<A, B>> output;
        private Pair<A, B> holder = new Pair<>();
        private boolean producing;

        IndexedIterator(final int fromIndex, final int toIndex, final IntObjConsumer<Pair<A, B>> output) {
            cursor = fromIndex;
            this.toIndex = toIndex;
            this.output = output;
        }

        @Override
        public boolean hasNext() {
            return cursor < toIndex;
        }

        @Override
        Pair<A, B> read() {
            checkSelection(producing);
            if (cursor >= toIndex) {
                return null;
            }

            final Pair<A, B> value = holder;
            produce(value, output);
            releaseIfExhausted();
            return value;
        }

        private void produce(final Pair<A, B> value, final IntObjConsumer<Pair<A, B>> producer) {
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
        public void forEachRemaining(final BiConsumer<? super A, ? super B> action) {
            N.checkArgNotNull(action, cs.action);
            checkSelection(producing);

            final Pair<A, B> value = holder;
            final IntObjConsumer<Pair<A, B>> producer = output;

            try {
                while (cursor < toIndex) {
                    produce(value, producer);
                    action.accept(value.left(), value.right());
                }
            } finally {
                releaseIfExhausted();
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.BiConsumer<? super A, ? super B, E> action) throws E {
            N.checkArgNotNull(action, cs.action);
            checkSelection(producing);

            final Pair<A, B> value = holder;
            final IntObjConsumer<Pair<A, B>> producer = output;

            try {
                while (cursor < toIndex) {
                    produce(value, producer);
                    action.accept(value.left(), value.right());
                }
            } finally {
                releaseIfExhausted();
            }
        }
    }

    // Both zip variants advance before invoking user code. A mapped concat
    // can read a row directly without allocating a tuple or a mapper per input.
    abstract static class ArrayZip<A, B> extends BiIterator<A, B> {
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
        public final Pair<A, B> next() throws NoSuchElementException {
            return nextMapped(Pair::of);
        }

        abstract <R> R nextMapped(BiFunction<? super A, ? super B, ? extends R> mapper);

        abstract void releaseExhausted();

        @Override
        public final <R> ObjIterator<R> map(final BiFunction<? super A, ? super B, ? extends R> mapper) throws IllegalArgumentException {
            N.checkArgNotNull(mapper, cs.mapper);

            return new Iterators.ArrayZipMapping<BiFunction<? super A, ? super B, ? extends R>, R>(mapper) {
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
     * Combines elements at corresponding positions in two arrays into pairs.
     * Iteration stops as soon as any input is exhausted. A {@code null} input gives
     * an empty iterator.
     * Array elements are read on demand, so changes to unread positions are visible.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] names = {"Alice", "Bob", "Charlie"};
     * Integer[] ages = {25, 30, 35};
     * BiIterator<String, Integer> iter = BiIterator.zip(names, ages);
     * iter.forEachRemaining((name, age) -> System.out.println(name + ": " + age));
     * // Output:
     * // Alice: 25
     * // Bob: 30
     * // Charlie: 35
     * }</pre>
     *
     * @param <A> the first component type
     * @param <B> the second component type
     * @param a the first array, which may be {@code null}
     * @param b the second array, which may be {@code null}
     * @return an iterator of pairs up to the length of the shortest input
     */
    public static <A, B> BiIterator<A, B> zip(final A[] a, final B[] b) {
        if (N.isEmpty(a) || N.isEmpty(b)) {
            return empty();
        }

        final int len = Math.min(a.length, b.length);

        final class ArrayZipBiIterator extends ArrayZip<A, B> {
            private A[] arrA;
            private B[] arrB;

            ArrayZipBiIterator(final A[] arrA, final B[] arrB, final int length) {
                super(length);
                this.arrA = arrA;
                this.arrB = arrB;
            }

            @Override
            void releaseExhausted() {
                if (cursor >= length) {
                    arrA = null;
                    arrB = null;
                }
            }

            @Override
            <R> R nextMapped(final BiFunction<? super A, ? super B, ? extends R> mapper) {
                final int idx = nextIndex();
                final A left = arrA[idx];
                final B right = arrB[idx];
                releaseExhausted();
                return mapper.apply(left, right);
            }

            /**
             * {@inheritDoc}
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws NoSuchElementException if no pair or source entry remains
             * @throws E if {@code action} throws while processing the next pair
             */
            @Override
            protected <E extends Exception> void next(final Throwables.BiConsumer<? super A, ? super B, E> action)
                    throws IllegalArgumentException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);

                final int idx = nextIndex();
                final A left = arrA[idx];
                final B right = arrB[idx];
                releaseExhausted();
                action.accept(left, right);
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             */
            @Override
            public void forEachRemaining(final BiConsumer<? super A, ? super B> action) throws IllegalArgumentException {
                N.checkArgNotNull(action, cs.action);

                while (cursor < length - 1) {
                    final int idx = cursor++;
                    action.accept(arrA[idx], arrB[idx]);
                }
                if (cursor < length) {
                    final int idx = cursor++;
                    final A left = arrA[idx];
                    final B right = arrB[idx];
                    releaseExhausted();
                    action.accept(left, right);
                }
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws E if {@code action} throws while processing a remaining pair
             */
            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.BiConsumer<? super A, ? super B, E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (cursor < length - 1) {
                    final int idx = cursor++;
                    action.accept(arrA[idx], arrB[idx]);
                }
                if (cursor < length) {
                    final int idx = cursor++;
                    final A left = arrA[idx];
                    final B right = arrB[idx];
                    releaseExhausted();
                    action.accept(left, right);
                }
            }

            @SuppressWarnings("unchecked")
            @Override
            public Pair<A, B>[] toArray() {
                final int remaining = length - cursor;

                if (remaining <= 0) {
                    return EMPTY_PAIR_ARRAY;
                }

                final Pair<A, B>[] result = new Pair[remaining];

                for (int i = 0; i < remaining; i++) {
                    final int idx = cursor++;
                    result[i] = Pair.of(arrA[idx], arrB[idx]);
                }

                arrA = null;
                arrB = null;
                return result;
            }

            @Override
            public List<Pair<A, B>> toList() {
                final int remaining = length - cursor;

                if (remaining <= 0) {
                    return new ArrayList<>(0);
                }

                final List<Pair<A, B>> result = new ArrayList<>(remaining);

                while (cursor < length) {
                    final int idx = cursor++;
                    result.add(Pair.of(arrA[idx], arrB[idx]));
                }

                arrA = null;
                arrB = null;
                return result;
            }
        }

        return new ArrayZipBiIterator(a, b, len);
    }

    /**
     * Combines elements at corresponding positions in two arrays into pairs.
     * Iteration continues until all inputs are exhausted. Each exhausted input contributes
     * its default value. A {@code null} input is treated as empty.
     * Array elements are read on demand, so changes to unread positions are visible.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] names = {"Alice", "Bob"};
     * Integer[] ages = {25, 30, 35, 40};
     * BiIterator<String, Integer> iter = BiIterator.zip(names, ages, "Unknown", 0);
     * // Produces: (Alice,25), (Bob,30), (Unknown,35), (Unknown,40)
     * }</pre>
     *
     * @param <A> the first component type
     * @param <B> the second component type
     * @param a the first array, which may be {@code null}
     * @param b the second array, which may be {@code null}
     * @param valueForNoneA the default value for the first array
     * @param valueForNoneB the default value for the second array
     * @return an iterator of pairs up to the length of the longest input
     */
    public static <A, B> BiIterator<A, B> zip(final A[] a, final B[] b, final A valueForNoneA, final B valueForNoneB) {
        if (N.isEmpty(a) && N.isEmpty(b)) {
            return empty();
        }

        final int lenA = a == null ? 0 : a.length;
        final int lenB = b == null ? 0 : b.length;
        if (lenA == lenB) {
            return zip(a, b);
        }

        final int len = Math.max(lenA, lenB);

        final class PaddedArrayZipBiIterator extends ArrayZip<A, B> {
            private A[] arrA;
            private B[] arrB;
            private A defaultA;
            private B defaultB;
            private final int lengthA;
            private final int lengthB;

            PaddedArrayZipBiIterator(final A[] arrA, final B[] arrB, final A defaultA, final B defaultB, final int lengthA, final int lengthB,
                    final int length) {
                super(length);
                this.arrA = lengthA > 0 ? arrA : null;
                this.arrB = lengthB > 0 ? arrB : null;
                this.defaultA = lengthA < length ? defaultA : null;
                this.defaultB = lengthB < length ? defaultB : null;
                this.lengthA = lengthA;
                this.lengthB = lengthB;
            }

            @Override
            void releaseExhausted() {
                if (cursor >= lengthA) {
                    arrA = null;
                }

                if (cursor >= lengthB) {
                    arrB = null;
                }

                if (cursor >= length) {
                    defaultA = null;
                    defaultB = null;
                }
            }

            @Override
            <R> R nextMapped(final BiFunction<? super A, ? super B, ? extends R> mapper) {
                final int idx = nextIndex();
                final A left = idx < lengthA ? arrA[idx] : defaultA;
                final B right = idx < lengthB ? arrB[idx] : defaultB;
                releaseExhausted();
                return mapper.apply(left, right);
            }

            /**
             * {@inheritDoc}
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws NoSuchElementException if no pair or source entry remains
             * @throws E if {@code action} throws while processing the next pair
             */
            @Override
            protected <E extends Exception> void next(final Throwables.BiConsumer<? super A, ? super B, E> action)
                    throws IllegalArgumentException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);

                final int idx = nextIndex();
                final A left = idx < lengthA ? arrA[idx] : defaultA;
                final B right = idx < lengthB ? arrB[idx] : defaultB;
                releaseExhausted();
                action.accept(left, right);
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             */
            @Override
            public void forEachRemaining(final BiConsumer<? super A, ? super B> action) throws IllegalArgumentException {
                N.checkArgNotNull(action, cs.action);

                final int shorter = Math.min(lengthA, lengthB);
                while (cursor < length) {
                    // Stop at each input boundary. A callback can move the shared cursor
                    // independently, including past the end of the shorter input.
                    final int end = cursor < shorter ? shorter : length;
                    while (cursor < end - 1) {
                        final int idx = cursor++;
                        action.accept(idx < lengthA ? arrA[idx] : defaultA, idx < lengthB ? arrB[idx] : defaultB);
                    }
                    if (cursor < end) {
                        final int idx = cursor++;
                        final A left = idx < lengthA ? arrA[idx] : defaultA;
                        final B right = idx < lengthB ? arrB[idx] : defaultB;
                        releaseExhausted();
                        action.accept(left, right);
                    }
                }
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws E if {@code action} throws while processing a remaining pair
             */
            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.BiConsumer<? super A, ? super B, E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                final int shorter = Math.min(lengthA, lengthB);
                while (cursor < length) {
                    // Stop at each input boundary. A callback can move the shared cursor
                    // independently, including past the end of the shorter input.
                    final int end = cursor < shorter ? shorter : length;
                    while (cursor < end - 1) {
                        final int idx = cursor++;
                        action.accept(idx < lengthA ? arrA[idx] : defaultA, idx < lengthB ? arrB[idx] : defaultB);
                    }
                    if (cursor < end) {
                        final int idx = cursor++;
                        final A left = idx < lengthA ? arrA[idx] : defaultA;
                        final B right = idx < lengthB ? arrB[idx] : defaultB;
                        releaseExhausted();
                        action.accept(left, right);
                    }
                }
            }

            @SuppressWarnings("unchecked")
            @Override
            public Pair<A, B>[] toArray() {
                final int remaining = length - cursor;

                if (remaining <= 0) {
                    return EMPTY_PAIR_ARRAY;
                }

                final Pair<A, B>[] result = new Pair[remaining];

                for (int i = 0; i < remaining; i++) {
                    final int idx = cursor++;
                    result[i] = Pair.of(idx < lengthA ? arrA[idx] : defaultA, idx < lengthB ? arrB[idx] : defaultB);
                }

                arrA = null;
                arrB = null;
                defaultA = null;
                defaultB = null;
                return result;
            }

            @Override
            public List<Pair<A, B>> toList() {
                final int remaining = length - cursor;

                if (remaining <= 0) {
                    return new ArrayList<>(0);
                }

                final List<Pair<A, B>> result = new ArrayList<>(remaining);

                while (cursor < length) {
                    final int idx = cursor++;
                    result.add(Pair.of(idx < lengthA ? arrA[idx] : defaultA, idx < lengthB ? arrB[idx] : defaultB));
                }

                arrA = null;
                arrB = null;
                defaultA = null;
                defaultB = null;
                return result;
            }
        }

        return new PaddedArrayZipBiIterator(a, b, valueForNoneA, valueForNoneB, lenA, lenB, len);
    }

    /**
     * Combines elements at corresponding positions in two iterables into pairs.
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
     * A completed pair is consumed even if its mapper or consumer throws.</p>
     *
     * <p>Calling back into this view from an input's {@code hasNext()} or {@code next()}
     * during selection throws {@link IllegalStateException}. Mappers and downstream
     * actions may read subsequent pairs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> names = List.of("Alice", "Bob", "Charlie");
     * List<Integer> ages = List.of(25, 30, 35);
     * BiIterator<String, Integer> iter = BiIterator.zip(names, ages);
     * iter.forEachRemaining((name, age) -> System.out.println(name + ": " + age));
     * // Output:
     * // Alice: 25
     * // Bob: 30
     * // Charlie: 35
     * }</pre>
     *
     * @param <A> the first component type
     * @param <B> the second component type
     * @param a the first iterable, which may be {@code null}
     * @param b the second iterable, which may be {@code null}
     * @return an iterator of pairs up to the length of the shortest input
     */
    public static <A, B> BiIterator<A, B> zip(final Iterable<? extends A> a, final Iterable<? extends B> b) {
        if (a == null || b == null) {
            return empty();
        }

        return zip(Iterators.FixedZip.input(a), Iterators.FixedZip.input(b));
    }

    /**
     * Combines elements at corresponding positions in two iterables into pairs.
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
     * A completed pair is consumed even if its mapper or consumer throws.</p>
     *
     * <p>Calling back into this view from an input's {@code hasNext()} or {@code next()}
     * during selection throws {@link IllegalStateException}. Mappers and downstream
     * actions may read subsequent pairs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> names = List.of("Alice", "Bob");
     * List<Integer> ages = List.of(25, 30, 35, 40);
     * BiIterator<String, Integer> iter = BiIterator.zip(names, ages, "Unknown", 0);
     * iter.forEachRemaining((name, age) -> System.out.println(name + ": " + age));
     * // Output:
     * // Alice: 25
     * // Bob: 30
     * // Unknown: 35
     * // Unknown: 40
     * }</pre>
     *
     * @param <A> the first component type
     * @param <B> the second component type
     * @param a the first iterable, which may be {@code null}
     * @param b the second iterable, which may be {@code null}
     * @param valueForNoneA the default value for the first iterable
     * @param valueForNoneB the default value for the second iterable
     * @return an iterator of pairs up to the length of the longest input
     */
    public static <A, B> BiIterator<A, B> zip(final Iterable<? extends A> a, final Iterable<? extends B> b, final A valueForNoneA, final B valueForNoneB) {
        if (a == null && b == null) {
            return empty();
        }

        return zip(Iterators.FixedZip.input(a), Iterators.FixedZip.input(b), valueForNoneA, valueForNoneB);
    }

    /**
     * Combines elements at corresponding positions in two iterators into pairs.
     * Iteration stops as soon as any input is exhausted. A {@code null} input gives
     * an empty iterator.
     *
     * <p>The input iterators must advance independently. When using the same collection
     * more than once, obtain a separate iterator for each position.</p>
     *
     * <p>Inputs are read from left to right. If an input throws, a retry reuses values
     * already read from earlier inputs. Any movement of the failing input is permanent.
     * A completed pair is consumed even if its mapper or consumer throws.</p>
     *
     * <p>Calling back into this view from an input's {@code hasNext()} or {@code next()}
     * during selection throws {@link IllegalStateException}. Mappers and downstream
     * actions may read subsequent pairs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> names = List.of("Alice", "Bob").iterator();
     * Iterator<Integer> ages = List.of(25, 30, 35).iterator();
     * BiIterator<String, Integer> iter = BiIterator.zip(names, ages);
     * // Produces: (Alice,25), (Bob,30) - third age is ignored
     * }</pre>
     *
     * @param <A> the first component type
     * @param <B> the second component type
     * @param iterA the first iterator, which may be {@code null}
     * @param iterB the second iterator, which may be {@code null}
     * @return an iterator of pairs up to the length of the shortest input
     */
    public static <A, B> BiIterator<A, B> zip(final Iterator<? extends A> iterA, final Iterator<? extends B> iterB) {
        if (iterA == null || iterB == null) {
            return empty();
        }

        return zipIterators(iterA, iterB, null, null, false);
    }

    /**
     * Combines elements at corresponding positions in two iterators into pairs.
     * Iteration continues until all inputs are exhausted. Each exhausted input contributes
     * its default value. A {@code null} input is treated as empty.
     *
     * <p>The input iterators must advance independently. When using the same collection
     * more than once, obtain a separate iterator for each position.</p>
     *
     * <p>Inputs are read from left to right. If an input throws, a retry reuses values
     * already read from earlier inputs. Any movement of the failing input is permanent.
     * A completed pair is consumed even if its mapper or consumer throws.</p>
     *
     * <p>Calling back into this view from an input's {@code hasNext()} or {@code next()}
     * during selection throws {@link IllegalStateException}. Mappers and downstream
     * actions may read subsequent pairs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> names = List.of("Alice", "Bob").iterator();
     * Iterator<Integer> ages = List.of(25, 30, 35).iterator();
     * BiIterator<String, Integer> iter = BiIterator.zip(names, ages, "Unknown", 0);
     * // Produces: (Alice,25), (Bob,30), (Unknown,35)
     * }</pre>
     *
     * @param <A> the first component type
     * @param <B> the second component type
     * @param iterA the first iterator, which may be {@code null}
     * @param iterB the second iterator, which may be {@code null}
     * @param valueForNoneA the default value for the first iterator
     * @param valueForNoneB the default value for the second iterator
     * @return an iterator of pairs up to the length of the longest input
     */
    public static <A, B> BiIterator<A, B> zip(final Iterator<? extends A> iterA, final Iterator<? extends B> iterB, final A valueForNoneA,
            final B valueForNoneB) {
        if (iterA == null && iterB == null) {
            return empty();
        }

        return zipIterators(iterA, iterB, valueForNoneA, valueForNoneB, true);
    }

    private static <A, B> BiIterator<A, B> zipIterators(final Iterator<? extends A> iterA, final Iterator<? extends B> iterB, final A valueForNoneA,
            final B valueForNoneB, final boolean padded) {
        // Keep the inputs in clearable fields. Capturing the method arguments would retain exhausted sources.
        final class ZippedIterator extends BiIterator<A, B> implements Iterators.FixedZip {
            private Iterator<? extends A> iterA;
            private Iterator<? extends B> iterB;
            private A valueForNoneA;
            private B valueForNoneB;
            private boolean hasNext1;
            private boolean hasNext2;
            private boolean reading;

            // A pending value may itself be null. Only a completed read can set the corresponding flag.
            private boolean pending1;
            private A value1;

            ZippedIterator(final Iterator<? extends A> iterA, final Iterator<? extends B> iterB, final A valueForNoneA, final B valueForNoneB) {
                this.iterA = iterA;
                this.iterB = iterB;
                this.valueForNoneA = valueForNoneA;
                this.valueForNoneB = valueForNoneB;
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
                if (!hasNext2 && iterB != null) {
                    hasNext2 = iterB.hasNext();

                    if (!hasNext2) {
                        iterB = null;
                    }
                }

                return hasNext2;
            }

            private boolean available() {
                // Even the first input may call back after moving its cursor. Reading the
                // zip then would combine values from different positions.
                checkSelection(reading);
                reading = true;
                try {
                    final boolean first = (padded || iterB != null) && probe1();
                    if (padded ? first || probe2() : first && probe2()) {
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
                valueForNoneA = null;
                valueForNoneB = null;
            }

            private void clearPending() {
                value1 = null;
                pending1 = false;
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

            @Override
            public boolean hasNext() {
                return available();
            }

            @Override
            long fixedBatchSize() {
                if (reading || pending1) {
                    return -1;
                }
                final long a = Iterators.FixedZip.size(iterA);
                final long b = Iterators.FixedZip.size(iterB);
                if (a < 0 || b < 0) {
                    return -1;
                }
                return padded ? Math.max(a, b) : Math.min(a, b);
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
                }
                hasNext1 = false;
                hasNext2 = false;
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
                    do {
                        if (!available()) {
                            return count;
                        }
                        next2(next1());
                        count++;
                    } while (aInput == iterA && bInput == iterB);
                }
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if no pair or source entry remains
             */
            @Override
            public Pair<A, B> next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final A a = next1();
                return Pair.of(a, next2(a));
            }

            /**
             * {@inheritDoc}
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws NoSuchElementException if no pair or source entry remains
             * @throws E if {@code action} throws while processing the next pair
             */
            @Override
            protected <E extends Exception> void next(final Throwables.BiConsumer<? super A, ? super B, E> action)
                    throws IllegalArgumentException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);

                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final A a = next1();
                action.accept(a, next2(a));
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             */
            @Override
            public void forEachRemaining(final BiConsumer<? super A, ? super B> action) throws IllegalArgumentException {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    final A a = next1();
                    action.accept(a, next2(a));
                }
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws E if {@code action} throws while processing a remaining pair
             */
            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.BiConsumer<? super A, ? super B, E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    final A a = next1();
                    action.accept(a, next2(a));
                }
            }

            /**
             * @throws IllegalArgumentException if {@code mapper} is {@code null}.
             */
            @Override
            public <R> ObjIterator<R> map(final BiFunction<? super A, ? super B, ? extends R> mapper) throws IllegalArgumentException {
                N.checkArgNotNull(mapper, cs.mapper);

                final class MappedIterator extends ObjIterator<R> {
                    private BiFunction<? super A, ? super B, ? extends R> fn;

                    MappedIterator(final BiFunction<? super A, ? super B, ? extends R> fn) {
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
                        return fn.apply(a, next2(a));
                    }

                    @Override
                    public void forEachRemaining(final Consumer<? super R> action) {
                        N.requireNonNull(action, cs.action);

                        while (hasNext()) {
                            final A a = next1();
                            action.accept(fn.apply(a, next2(a)));
                        }
                    }

                    @Override
                    public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super R, E> action) throws E {
                        N.checkArgNotNull(action, cs.action);

                        while (hasNext()) {
                            final A a = next1();
                            action.accept(fn.apply(a, next2(a)));
                        }
                    }
                }

                return new MappedIterator(mapper);
            }
        }

        return new ZippedIterator(iterA, iterB, valueForNoneA, valueForNoneB);
    }

    /**
     * Returns a lazy view that splits each element of the input iterator into a pair.
     * The input element has already been consumed if {@code unzipFunction} throws.
     *
     * <p>The callback fills a reusable {@link Pair} whose components start as {@code null}
     * on each call. The callback must not retain this holder. Each call to {@link #next()}
     * returns a separate shallow snapshot.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> data = List.of("Alice:25", "Bob:30", "Charlie:35");
     * BiIterator<String, Integer> iter = BiIterator.unzip(data.iterator(), (s, pair) -> {
     *     String[] parts = s.split(":");
     *     pair.set(parts[0], Integer.parseInt(parts[1]));
     * });
     * iter.forEachRemaining((name, age) -> System.out.println(name + ": " + age));
     * // Output:
     * // Alice: 25
     * // Bob: 30
     * // Charlie: 35
     * }</pre>
     *
     * @param <T> the input element type
     * @param <A> the first component type
     * @param <B> the second component type
     * @param iterator the input iterator, which may be {@code null}
     * @param unzipFunction the callback that splits each element into its components
     * @return an iterator of pairs, or an empty iterator if {@code iterator} is {@code null}
     * @throws IllegalArgumentException if {@code unzipFunction} is {@code null}
     */
    public static <T, A, B> BiIterator<A, B> unzip(final Iterator<? extends T> iterator, final BiConsumer<? super T, Pair<A, B>> unzipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(unzipFunction, cs.unzipFunction);

        if (iterator == null) {
            return BiIterator.empty();
        }

        final BooleanSupplier booleanSupplier = iterator::hasNext;

        final Consumer<Pair<A, B>> output = out -> unzipFunction.accept(iterator.next(), out);

        return BiIterator.generate(booleanSupplier, output);
    }

    /**
     * Returns a lazy view that splits each element of the input iterable into a pair.
     * The input element has already been consumed if {@code unzipFunction} throws.
     * The source iterator is obtained when this method is called.
     *
     * <p>The callback fills a reusable {@link Pair} whose components start as {@code null}
     * on each call. The callback must not retain this holder. Each call to {@link #next()}
     * returns a separate shallow snapshot.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> data = List.of("Alice:25", "Bob:30");
     * BiIterator<String, Integer> iter = BiIterator.unzip(data, (s, pair) -> {
     *     String[] parts = s.split(":");
     *     pair.set(parts[0], Integer.parseInt(parts[1]));
     * });
     * // Produces: (Alice,25), (Bob,30)
     * }</pre>
     *
     * @param <T> the input element type
     * @param <A> the first component type
     * @param <B> the second component type
     * @param iterable the input iterable, which may be {@code null}
     * @param unzipFunction the callback that splits each element into its components
     * @return an iterator of pairs, or an empty iterator if {@code iterable} is {@code null}
     * @throws IllegalArgumentException if {@code unzipFunction} is {@code null}
     */
    public static <T, A, B> BiIterator<A, B> unzip(final Iterable<? extends T> iterable, final BiConsumer<? super T, Pair<A, B>> unzipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(unzipFunction, cs.unzipFunction);

        if (iterable == null) {
            return BiIterator.empty();
        }

        return unzip(iterable.iterator(), unzipFunction);
    }

    /**
     * Consumes the input iterator and collects each of the two components separately.
     * Each collection factory receives a size hint of zero. A {@code null} input adds no elements.
     *
     * <p>Use distinct collections with independent backing storage. The method rejects
     * duplicate collection instances before consuming input. If a callback or an addition
     * fails, input may have been consumed and some collections may have been updated.</p>
     *
     * <p>The callback fills a reusable {@link Pair} whose components start as {@code null}
     * on each call. The callback must not retain this holder.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a=1", "b=2", "a=3").iterator();
     * Pair<Set<String>, List<Integer>> result = BiIterator.unzip(iter, (s, out) -> {
     *     String[] parts = s.split("=");
     *     out.set(parts[0], Integer.parseInt(parts[1]));
     * }, size -> new LinkedHashSet<>(), size -> new ArrayList<>(size));
     * // result.left() is [a, b], result.right() is [1, 2, 3]
     * }</pre>
     *
     * @param <T> the input element type
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <LC> the first output collection type
     * @param <RC> the second output collection type
     * @param iterator the input iterator, which may be {@code null}
     * @param unzipFunction the callback that splits each element into its components
     * @param leftSupplier the factory for the first output collection
     * @param rightSupplier the factory for the second output collection
     * @return a {@code Pair} containing the two output collections
     * @throws IllegalArgumentException if the callback or a supplier is {@code null} or two output collections are the same instance
     * @throws NullPointerException if a supplier returns {@code null}
     * @throws UnsupportedOperationException if a destination does not support adding a remaining component
     */
    public static <T, A, B, LC extends Collection<A>, RC extends Collection<B>> Pair<LC, RC> unzip(final Iterator<? extends T> iterator,
            final BiConsumer<? super T, Pair<A, B>> unzipFunction, final IntFunction<? extends LC> leftSupplier, final IntFunction<? extends RC> rightSupplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        return unzipToCollections(iterator, null, unzipFunction, leftSupplier, rightSupplier);
    }

    /**
     * Consumes the input iterable and collects each of the two components separately.
     * Each collection factory receives the size of the input if it is a {@link Collection},
     * or zero otherwise. A {@code null} input adds no elements.
     *
     * <p>Use distinct collections with independent backing storage. The method rejects
     * duplicate collection instances before consuming input. If a callback or an addition
     * fails, input may have been consumed and some collections may have been updated.</p>
     *
     * <p>The callback fills a reusable {@link Pair} whose components start as {@code null}
     * on each call. The callback must not retain this holder.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> data = Arrays.asList("a=1", "b=2", "a=3");
     * Pair<Set<String>, List<Integer>> result = BiIterator.unzip(data, (s, out) -> {
     *     String[] parts = s.split("=");
     *     out.set(parts[0], Integer.parseInt(parts[1]));
     * }, size -> new LinkedHashSet<>(), size -> new ArrayList<>(size));
     * // result.left() is [a, b], result.right() is [1, 2, 3]
     * }</pre>
     *
     * @param <T> the input element type
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <LC> the first output collection type
     * @param <RC> the second output collection type
     * @param iterable the input iterable, which may be {@code null}
     * @param unzipFunction the callback that splits each element into its components
     * @param leftSupplier the factory for the first output collection
     * @param rightSupplier the factory for the second output collection
     * @return a {@code Pair} containing the two output collections
     * @throws IllegalArgumentException if the callback or a supplier is {@code null} or two output collections are the same instance
     * @throws NullPointerException if a supplier returns {@code null}
     * @throws UnsupportedOperationException if a destination does not support adding a remaining component
     */
    public static <T, A, B, LC extends Collection<A>, RC extends Collection<B>> Pair<LC, RC> unzip(final Iterable<? extends T> iterable,
            final BiConsumer<? super T, Pair<A, B>> unzipFunction, final IntFunction<? extends LC> leftSupplier, final IntFunction<? extends RC> rightSupplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        return unzipToCollections(null, iterable, unzipFunction, leftSupplier, rightSupplier);
    }

    private static <T, A, B, LC extends Collection<A>, RC extends Collection<B>> Pair<LC, RC> unzipToCollections(final Iterator<? extends T> iterator,
            final Iterable<? extends T> iterable, final BiConsumer<? super T, Pair<A, B>> unzipFunction, final IntFunction<? extends LC> leftSupplier,
            final IntFunction<? extends RC> rightSupplier) throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(unzipFunction, cs.unzipFunction);
        N.checkArgNotNull(leftSupplier, cs.leftSupplier);
        N.checkArgNotNull(rightSupplier, cs.rightSupplier);

        final int sizeHint = iterable instanceof Collection<?> c ? c.size() : 0;
        final LC collectionA = N.requireNonNull(leftSupplier.apply(sizeHint), "leftSupplier.apply(...)");
        final RC collectionB = N.requireNonNull(rightSupplier.apply(sizeHint), "rightSupplier.apply(...)");
        N.checkArgument(collectionA != collectionB, "Output collections must be distinct instances");

        // Validate both destinations before acquiring a potentially single-use iterator.
        final int capacity = leftSupplier == rightSupplier ? N.deferredCapacity(leftSupplier, sizeHint) : 0;
        drainUnzipped(iterable == null ? iterator : iterable.iterator(), unzipFunction, collectionA, collectionB, capacity);

        return Pair.of(collectionA, collectionB);
    }

    private static <T, A, B> void drainUnzipped(final Iterator<? extends T> iterator, final BiConsumer<? super T, Pair<A, B>> unzipFunction,
            final Collection<A> collectionA, final Collection<B> collectionB, final int capacity) {
        if (iterator != null && iterator.hasNext()) {
            final Pair<A, B> tmp = new Pair<>();

            do {
                clearOutput(tmp);
                unzipFunction.accept(iterator.next(), tmp);
                collectionA.add(tmp.left());
                collectionB.add(tmp.right());
                N.reserveResult(collectionA, capacity);
                N.reserveResult(collectionB, capacity);
            } while (iterator.hasNext());
        }
    }

    /**
     * Consumes the next pair and passes its two components directly to {@code action}
     * without creating an intermediate {@link Pair}.
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on the next pair
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws NoSuchElementException if no pairs remain
     * @throws E if the action throws an exception
     */
    protected abstract <E extends Exception> void next(final Throwables.BiConsumer<? super A, ? super B, E> action)
            throws IllegalArgumentException, NoSuchElementException, E;

    /**
     * Applies {@code action} to each remaining pair as a {@link Pair}.
     * Traversal stops when the iterator is exhausted or the action throws.
     *
     * @param action the action to perform on each remaining pair
     * @throws NullPointerException if {@code action} is {@code null}
     * @deprecated Use {@link #forEachRemaining(BiConsumer)} to receive the components directly.
     */
    @Deprecated
    @Override
    public void forEachRemaining(final Consumer<? super Pair<A, B>> action) throws NullPointerException {
        N.requireNonNull(action, cs.action);

        super.forEachRemaining(action);
    }

    /**
     * Applies {@code action} to the two components of each remaining pair.
     * Traversal stops when the iterator is exhausted or the action throws.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.of(Map.of("a", 1, "b", 2));
     * iter.forEachRemaining((key, value) -> System.out.println(key + "=" + value));
     * }</pre>
     *
     * @param action the action to perform on each remaining pair
     * @throws IllegalArgumentException if {@code action} is {@code null}, even if no pairs remain
     * @implSpec The default implementation delegates to {@link #foreachRemaining(Throwables.BiConsumer)}.
     */
    public void forEachRemaining(final BiConsumer<? super A, ? super B> action) throws IllegalArgumentException {
        N.checkArgNotNull(action, cs.action);

        foreachRemaining((Throwables.BiConsumer<A, B, RuntimeException>) action::accept);
    }

    /**
     * Applies {@code action} to the two components of each remaining pair.
     * Traversal stops when the iterator is exhausted or the action throws.
     * The action may throw a checked exception.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.of(Map.of("a", 1, "b", 2));
     * java.io.Writer out = new java.io.StringWriter();
     * iter.foreachRemaining((key, value) -> out.write(key + "=" + value + System.lineSeparator()));
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each remaining pair
     * @throws IllegalArgumentException if {@code action} is {@code null}, even if no pairs remain
     * @throws E if the action throws an exception
     * @implSpec The default implementation calls {@link #next(Throwables.BiConsumer)} while
     *           {@link #hasNext()} reports more pairs.
     */
    public <E extends Exception> void foreachRemaining(final Throwables.BiConsumer<? super A, ? super B, E> action) // NOSONAR
            throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        while (hasNext()) {
            next(action);
        }
    }

    /**
     * Returns a lazy view that skips up to {@code n} remaining pairs.
     * The skip starts on the first traversal of the view, including a call to {@link #hasNext()}.
     * If fewer than {@code n} pairs remain, the skip consumes them all.
     *
     * <p>If a source read fails, the next traversal resumes the unfinished skip. Completed
     * skips and any side effects of the failed read are preserved. Traversing the view
     * recursively during the skip throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.of(Map.of("a", 1, "b", 2, "c", 3));
     * BiIterator<String, Integer> skipped = iter.skip(1);
     * // Skips first pair, iterates over remaining pairs
     * }</pre>
     *
     * @param n the number of pairs to skip
     * @return this iterator if {@code n == 0} or this iterator is {@link #empty()}, otherwise a view
     *         that skips the requested pairs
     * @throws IllegalArgumentException if {@code n} is negative
     * @see #limit(long)
     */
    public BiIterator<A, B> skip(final long n) throws IllegalArgumentException {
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

    private static final class SkippedIterator<A, B> extends BiIterator<A, B> implements Skip {
        private BiIterator<A, B> iter;
        private long offset;

        SkippedIterator(final BiIterator<A, B> iter, final long offset) {
            this.iter = iter;
            this.offset = offset;
        }

        @Override
        public BiIterator<A, B> input() {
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
        public Pair<A, B> next() {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return iter.next();
        }

        @Override
        protected <E extends Exception> void next(final Throwables.BiConsumer<? super A, ? super B, E> action) throws E {
            N.checkArgNotNull(action, cs.action);

            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            iter.next(action);
        }

        @Override
        public void forEachRemaining(final BiConsumer<? super A, ? super B> action) {
            N.checkArgNotNull(action, cs.action);

            if (skipRemaining()) {
                iter.forEachRemaining(action);
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.BiConsumer<? super A, ? super B, E> action) throws E {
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
        public Pair<A, B>[] toArray() {
            return skipRemaining() ? iter.toArray() : BiIterator.<A, B> empty().toArray();
        }

        @Override
        public List<Pair<A, B>> toList() {
            return skipRemaining() ? iter.toList() : new ArrayList<>();
        }
    }

    /**
     * Returns a lazy view of at most the next {@code count} pairs.
     * If fewer pairs remain, the view yields all of them.
     * A limit of zero returns an empty iterator without reading the source.
     *
     * <p>Each read reserves a position before calling the source. A bulk read may reserve
     * a whole batch. Unused positions become available again even if the read fails.
     * A delivered pair counts toward the limit even if a downstream action or mapper
     * throws. Derived views share the remaining allowance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<Integer, Integer> infinite = BiIterator.generate(pair -> pair.set(1, 2));
     * BiIterator<Integer, Integer> limited = infinite.limit(5);
     * // Produces exactly 5 pairs
     * }</pre>
     *
     * @param count the maximum number of pairs to return
     * @return a view of at most {@code count} pairs, or an empty iterator if {@code count == 0}
     * @throws IllegalArgumentException if {@code count} is negative
     * @see #skip(long)
     */
    public BiIterator<A, B> limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        return count == 0 || this == EMPTY ? empty() : new LimitedIterator<>(this, count);
    }

    private static final class LimitedIterator<A, B> extends BiIterator<A, B> implements Limit<BiIterator<A, B>> {
        private BiIterator<A, B> iter;
        private long offset;
        private long remaining;

        LimitedIterator(final BiIterator<A, B> iter, final long remaining) {
            this.iter = iter;
            offset = Skip.initialOffset(iter);
            this.remaining = remaining;
        }

        @Override
        public BiIterator<A, B> input() {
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
        public LimitedIterator<A, B> parentLimit() {
            return iter instanceof LimitedIterator<A, B> parent ? parent : null;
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
        public Pair<A, B> next() {
            final BiIterator<A, B> source = requireRead(true);
            boolean delivered = false;
            try {
                final Pair<A, B> result = source.next();
                delivered = true;
                return result;
            } finally {
                finishRead(delivered ? 1 : 0);
            }
        }

        @Override
        protected <E extends Exception> void next(final Throwables.BiConsumer<? super A, ? super B, E> action) throws E {
            N.checkArgNotNull(action, cs.action);

            // A failed source read leaves the quota intact. A delivered pair counts even if the action throws.
            read(requireRead(true), (a, b) -> {
                finishRead(1);
                action.accept(a, b);
            });
        }

        @Override
        public void forEachRemaining(final BiConsumer<? super A, ? super B> action) {
            N.checkArgNotNull(action, cs.action);

            final Throwables.BiConsumer<A, B, RuntimeException> counting = (a, b) -> {
                finishRead(1);
                action.accept(a, b);
            };

            drain(counting);
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.BiConsumer<? super A, ? super B, E> action) throws E {
            N.checkArgNotNull(action, cs.action);

            final Throwables.BiConsumer<A, B, E> counting = (a, b) -> {
                finishRead(1);
                action.accept(a, b);
            };

            drain(counting);
        }

        private <E extends Exception> void drain(final Throwables.BiConsumer<A, B, E> counting) throws E {
            BiIterator<A, B> source;

            while ((source = beginRead(true)) != null) {
                read(source, counting);
            }
        }

        private <E extends Exception> void read(final BiIterator<A, B> source, final Throwables.BiConsumer<A, B, E> counting) throws E {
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
     * Returns a lazy view of the remaining pairs that satisfy {@code predicate}.
     * Calling {@link #hasNext()} on the view can advance the source and buffer the next match.
     * If the predicate throws, the pair being tested has already been consumed.
     *
     * <p>Once the view reports no more pairs, it stays exhausted even if the source
     * later has more pairs.</p>
     *
     * <p>Chained filters test each candidate in order. Each view buffers its own match,
     * and the traversal stack stays bounded even for long chains. Reading the view
     * recursively during selection throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.of(Map.of("a", 1, "b", 2, "c", 3));
     * BiIterator<String, Integer> filtered = iter.filter((k, v) -> v > 1);
     * // Produces only pairs where value > 1: (b,2), (c,3) (order may vary; Map.of iteration order is unspecified)
     * }</pre>
     *
     * @param predicate the condition to test for each pair
     * @return a view of the matching pairs
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     */
    public BiIterator<A, B> filter(final BiPredicate<? super A, ? super B> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return this == EMPTY ? empty() : new FilteredIterator<>(this, predicate);
    }

    private static final class FilteredIterator<A, B> extends BufferedIterator<A, B> implements FilterStage {
        private final byte depth;
        private BiIterator<A, B> source;
        private BiPredicate<? super A, ? super B> predicate;
        private final Pair<A, B> holder = new Pair<>();
        private final Throwables.BiConsumer<A, B, RuntimeException> setNext;
        private boolean ready;
        private boolean selecting;

        FilteredIterator(final BiIterator<A, B> source, final BiPredicate<? super A, ? super B> predicate) {
            depth = FilterStage.depthAfter(source);
            this.source = source;
            this.predicate = predicate;
            setNext = source instanceof FilteredIterator<A, B> ? null : holder::set;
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
                    if (source instanceof FilteredIterator<A, B> previous) {
                        // The previous stage has already buffered this value. Copy it before
                        // the predicate can advance that stage through another reference.
                        holder.set(previous.holder.left(), previous.holder.right());
                        previous.ready = false;
                    } else {
                        source.next(setNext);
                    }

                    if (predicate.test(holder.left(), holder.right())) {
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
        Pair<A, B> read() {
            if (!ready && !hasNext()) {
                return null;
            }

            ready = false;
            return holder;
        }
    }

    /**
     * Returns a lazy view that applies {@code mapper} to each remaining pair.
     * The view and this iterator share a cursor and any limit on this iterator.
     * If the mapper throws, the pair passed to it has already been consumed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.of(Map.of("a", 1, "b", 2));
     * ObjIterator<String> mapped = iter.map((k, v) -> k + "=" + v);
     * // Produces: "a=1", "b=2" (order may vary; Map.of iteration order is unspecified)
     * }</pre>
     *
     * @param <R> the result type
     * @param mapper the function to apply to each pair
     * @return an {@link ObjIterator} of the mapped results
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @implSpec The default implementation calls {@link #next(Throwables.BiConsumer)} with a
     *           reusable {@link Pair}. Overrides may avoid the holder but must preserve
     *           this iterator's pending skips and remaining limit.
     */
    public <R> ObjIterator<R> map(final BiFunction<? super A, ? super B, ? extends R> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiIterator<A, B> iter = this;

        return new ObjIterator<>() {
            private final Pair<A, B> tmp = new Pair<>();
            private final Throwables.BiConsumer<A, B, RuntimeException> setNext = tmp::set;

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if no pair or source entry remains
             */
            @Override
            public R next() throws NoSuchElementException {
                final A left;
                final B right;

                try {
                    iter.next(setNext);
                    left = tmp.left();
                    right = tmp.right();
                } finally {
                    // A source may fail after it has already supplied the values.
                    clearOutput(tmp);
                }
                return mapper.apply(left, right);
            }
        };
    }

    /**
     * Returns an {@link EntryStream} over the remaining pairs.
     * Each pair supplies a key and its corresponding value.
     *
     * <p>The stream shares this iterator's cursor and reads pairs as needed.
     * A short-circuiting operation may leave pairs unconsumed. Avoid using this
     * iterator independently while traversing the stream.
     * Closing the stream does not close the original input iterators.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.of(Map.of("a", 1, "b", 2));
     * EntryStream<String, Integer> stream = iter.stream();
     * Map<String, Integer> result = stream.toMap();
     * }</pre>
     *
     * @return a stream backed by this iterator
     * @see #stream(BiFunction)
     */
    public EntryStream<A, B> stream() {
        return EntryStream.of(this);
    }

    /**
     * Returns a {@link Stream} that applies {@code mapper} to each remaining pair on demand.
     *
     * <p>The stream shares this iterator's cursor and reads pairs as needed.
     * A short-circuiting operation may leave pairs unconsumed. Avoid using this
     * iterator independently while traversing the stream.
     * Closing the stream does not close the original input iterators.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.of(Map.of("a", 1, "b", 2));
     * Stream<String> stream = iter.stream((k, v) -> k + "=" + v);
     * }</pre>
     *
     * @param <R> the result type
     * @param mapper the function to apply to each pair
     * @return a stream of the mapped results
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #stream()
     * @see #map(BiFunction)
     */
    public <R> Stream<R> stream(final BiFunction<? super A, ? super B, ? extends R> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        return Stream.of(map(mapper));
    }

    /**
     * Consumes the remaining pairs and collects each component into a separate list.
     * Each list preserves iteration order and duplicates.
     *
     * <p>Use distinct collections with independent backing storage. The method rejects
     * duplicate collection instances before consuming input. If a callback or an addition
     * fails, input may have been consumed and some collections may have been updated.</p>
     *
     * <p>The same supplier creates all two lists, so the compiler cannot check each
     * list's element type. A prepopulated, externally shared, or runtime-checked list
     * can cause heap pollution or a {@link ClassCastException}. Use a constructor reference
     * such as {@code ArrayList::new} or pass separate, type-checked suppliers to
     * {@link #unzipToCollections(Supplier, Supplier)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.zip(new String[] { "a", "b" }, new Integer[] { 1, 2 });
     * Pair<List<String>, List<Integer>> lists = iter.unzipToLists(ArrayList::new);
     * // lists.left() is ["a", "b"], lists.right() is [1, 2]
     * }</pre>
     *
     * @param supplier the factory called once per component to create the two lists
     * @return a {@code Pair} containing the lists in component order
     * @throws IllegalArgumentException if a supplier is {@code null} or two output collections are the same instance
     * @throws NullPointerException if a supplier returns {@code null}
     * @throws UnsupportedOperationException if a destination does not support adding a remaining component
     * @see #unzipToSets(Supplier)
     * @see #unzipToCollections(Supplier, Supplier)
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public Pair<List<A>, List<B>> unzipToLists(final Supplier<? extends List> supplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(supplier, cs.supplier);

        final List<A> listA = N.requireNonNull(supplier.get(), "supplier.get()");
        final List<B> listB = N.requireNonNull(supplier.get(), "supplier.get()");
        return collectRemaining(listA, listB);
    }

    /**
     * Consumes the remaining pairs and collects each component into a separate collection.
     * Each supplier can choose a different collection implementation.
     *
     * <p>Use distinct collections with independent backing storage. The method rejects
     * duplicate collection instances before consuming input. If a callback or an addition
     * fails, input may have been consumed and some collections may have been updated.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.unzip(Arrays.asList("a=1", "b=2"), (s, out) -> {
     *     String[] parts = s.split("=");
     *     out.set(parts[0], Integer.parseInt(parts[1]));
     * });
     * Pair<Set<String>, List<Integer>> result = iter.unzipToCollections(LinkedHashSet::new, ArrayList::new);
     * }</pre>
     *
     * @param <LC> the first output collection type
     * @param <RC> the second output collection type
     * @param leftSupplier the factory for the first output collection
     * @param rightSupplier the factory for the second output collection
     * @return a {@code Pair} containing the collections in component order
     * @throws IllegalArgumentException if a supplier is {@code null} or two output collections are the same instance
     * @throws NullPointerException if a supplier returns {@code null}
     * @throws UnsupportedOperationException if a destination does not support adding a remaining component
     * @see #unzipToLists(Supplier)
     * @see #unzipToSets(Supplier)
     */
    public <LC extends Collection<A>, RC extends Collection<B>> Pair<LC, RC> unzipToCollections(final Supplier<? extends LC> leftSupplier,
            final Supplier<? extends RC> rightSupplier) throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(leftSupplier, cs.leftSupplier);
        N.checkArgNotNull(rightSupplier, cs.rightSupplier);

        final LC collectionA = N.requireNonNull(leftSupplier.get(), "leftSupplier.get()");
        final RC collectionB = N.requireNonNull(rightSupplier.get(), "rightSupplier.get()");
        return collectRemaining(collectionA, collectionB);
    }

    private <LC extends Collection<A>, RC extends Collection<B>> Pair<LC, RC> collectRemaining(final LC collectionA, final RC collectionB) {
        N.checkArgument(collectionA != collectionB, "Output collections must be distinct instances");

        this.foreachRemaining((a, b) -> {
            collectionA.add(a);
            collectionB.add(b);
        });

        return Pair.of(collectionA, collectionB);
    }

    /**
     * Consumes the remaining pairs and collects each component into a separate set.
     * Each set removes duplicates independently according to its own equality rules.
     *
     * <p>Use distinct collections with independent backing storage. The method rejects
     * duplicate collection instances before consuming input. If a callback or an addition
     * fails, input may have been consumed and some collections may have been updated.</p>
     *
     * <p>The same supplier creates all two sets, so the compiler cannot check each
     * set's element type. A prepopulated, externally shared, or runtime-checked set
     * can cause heap pollution or a {@link ClassCastException}. Use a constructor reference
     * such as {@code LinkedHashSet::new} or pass separate, type-checked suppliers to
     * {@link #unzipToCollections(Supplier, Supplier)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.zip(new String[] { "a", "b", "a" }, new Integer[] { 1, 2, 1 });
     * Pair<Set<String>, Set<Integer>> sets = iter.unzipToSets(LinkedHashSet::new);
     * }</pre>
     *
     * @param supplier the factory called once per component to create the two sets
     * @return a {@code Pair} containing the sets in component order
     * @throws IllegalArgumentException if a supplier is {@code null} or two output collections are the same instance
     * @throws NullPointerException if a supplier returns {@code null}
     * @throws UnsupportedOperationException if a destination does not support adding a remaining component
     * @see #unzipToLists(Supplier)
     * @see #unzipToCollections(Supplier, Supplier)
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public Pair<Set<A>, Set<B>> unzipToSets(final Supplier<? extends Set> supplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(supplier, cs.supplier);

        final Set<A> setA = N.requireNonNull(supplier.get(), "supplier.get()");
        final Set<B> setB = N.requireNonNull(supplier.get(), "supplier.get()");
        return collectRemaining(setA, setB);
    }

    /**
     * Consumes the remaining pairs and returns them in iteration order
     * as a {@code Pair[]}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.of(Map.of("a", 1, "b", 2));
     * Pair<String, Integer>[] array = iter.toArray();
     * System.out.println("Array length: " + array.length); // prints: Array length: 2
     * }</pre>
     *
     * @return an array of the remaining pairs, or an empty array if none remain
     * @throws ArithmeticException if a known result or repeated run exceeds the maximum supported array length
     * @see #toList()
     */
    @SuppressWarnings({ "deprecation", "unchecked" })
    public Pair<A, B>[] toArray() {
        return toArray(EMPTY_PAIR_ARRAY);
    }

    /**
     * Consumes the remaining pairs and stores them in iteration order.
     * If {@code a} is large enough, the method reuses it and sets the first unused
     * position to {@code null} if one exists. Otherwise, it allocates an array of the
     * same runtime type as {@code a}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.of(Map.of("a", 1, "b", 2));
     * Object[] result = iter.toArray(new Object[0]);   // length 2
     * }</pre>
     *
     * @param <T> the array component type
     * @param a the destination array
     * @return {@code a} if it fits all remaining pairs, otherwise a new array
     * @throws NullPointerException if {@code a} is {@code null}, before consuming any pairs
     * @throws ArrayStoreException if a remaining pair cannot be stored in the runtime component type of {@code a}
     * @throws ArithmeticException if a known result or repeated run exceeds the maximum supported array length
     * @deprecated Use {@link #toArray()} or {@link #toList()} instead.
     */
    @Deprecated
    public <T> T[] toArray(final T[] a) throws NullPointerException, ArrayStoreException {
        N.requireNonNull(a, cs.a);
        return toList().toArray(a);
    }

    /**
     * Counts and consumes the remaining pairs. The default implementation
     * processes the components directly to avoid creating intermediate {@link Pair} objects.
     * On normal completion, the cursor is at the end of the iteration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.zip(new String[] {"a", "b", "c"}, new Integer[] {1, 2, 3});
     * iter.next();   // skips first pair
     * long remaining = iter.count();       // 2
     * boolean more = iter.hasNext();       // false
     * }</pre>
     *
     * @return the number of remaining pairs, or {@code 0} if none remain
     */
    @Beta
    @Override
    public long count() {
        final long[] count = { 0 };
        forEachRemaining((a, b) -> count[0]++);
        return count[0];
    }

    /**
     * Consumes the remaining pairs and collects them into a mutable {@link List}
     * in iteration order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter = BiIterator.of(Map.of("a", 1, "b", 2));
     * List<Pair<String, Integer>> list = iter.toList();
     * list.forEach(pair -> System.out.println(pair.left() + "=" + pair.right()));
     * }</pre>
     *
     * @return a mutable list of the remaining pairs, or an empty list if none remain
     * @throws ArithmeticException if a known result or repeated run exceeds the maximum supported array length
     * @see #toArray()
     */
    public List<Pair<A, B>> toList() {
        return toCollection(Suppliers.ofList());
    }
}
