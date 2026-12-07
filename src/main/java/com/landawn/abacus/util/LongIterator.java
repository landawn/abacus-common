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

import java.util.Arrays;
import java.util.NoSuchElementException;
import java.util.function.BooleanSupplier;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.stream.LongStream;

/**
 * A specialized iterator for primitive long values. This class provides an efficient way to iterate over
 * long values without the overhead of boxing/unboxing that comes with using Iterator&lt;Long&gt;.
 *
 * <p>Factory-created iterators reject {@link #remove()} with {@link UnsupportedOperationException};
 * subclasses may override that method. The traversal position itself is mutable and is consumed as values are read, so
 * instances are neither reusable nor safe for concurrent consumption. Transformation methods such as
 * {@code skip()}, {@code limit()} and {@code filter()} return wrappers over this same source iterator;
 * consuming a wrapper also advances the source.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * LongIterator iter = LongIterator.of(1L, 2L, 3L, 4L, 5L);
 * while (iter.hasNext()) {
 *     System.out.println(iter.nextLong());
 * }
 * }</pre>
 *
 * @see ObjIterator
 * @see BiIterator
 * @see TriIterator
 * @see com.landawn.abacus.util.Iterators
 * @see com.landawn.abacus.util.Enumerations
 */
@SuppressWarnings("java:S6548")
public abstract class LongIterator extends ImmutableIterator<Long> {

    /**
     * Constructs a new {@code LongIterator}.
     * Intended for use by subclasses only.
     */
    protected LongIterator() {
    }

    /**
     * A singleton empty {@code LongIterator} instance that contains no elements.
     * This iterator's {@code hasNext()} always returns {@code false}, and {@code nextLong()}
     * always throws {@link NoSuchElementException}.
     *
     * @see #empty()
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
     * Returns an empty {@code LongIterator} with no elements.
     *
     * <p>The returned iterator's {@code hasNext()} will always return {@code false},
     * and calling {@code nextLong()} will always throw a {@code NoSuchElementException}.</p>
     *
     * <p>This method always returns the same singleton instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.empty();
     * System.out.println(iter.hasNext());   // returns false
     * }</pre>
     *
     * @return an empty {@code LongIterator}
     */
    @SuppressWarnings("SameReturnValue")
    public static LongIterator empty() {//NOSONAR
        return EMPTY;
    }

    /**
     * Creates a {@code LongIterator} from the specified long array.
     *
     * <p>If the array is {@code null} or empty, returns an empty iterator.
     * The iterator will iterate over all elements in the array from start to end. A non-empty
     * iterator reads values directly from the supplied array; changes made to an element before
     * that element is consumed are visible to the iteration.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(10L, 20L, 30L);
     * // Will iterate over: 10, 20, 30
     * }</pre>
     *
     * @param a the long array (may be {@code null})
     * @return a new {@code LongIterator} over the array elements, or an empty iterator if the array is {@code null} or empty
     */
    public static LongIterator of(final long... a) {
        return N.isEmpty(a) ? EMPTY : of(a, 0, a.length);
    }

    /**
     * Creates a {@code LongIterator} from a subsequence of the specified long array.
     *
     * <p>The iterator will iterate over elements from {@code fromIndex} (inclusive) to
     * {@code toIndex} (exclusive). If {@code fromIndex} equals {@code toIndex}, an empty
     * iterator is returned. A {@code null} array is treated as length 0 for range validation,
     * so only {@code fromIndex == toIndex == 0} is valid. A non-empty iterator reads values
     * directly from the supplied array; changes made to an element before that element is
     * consumed are visible to the iteration.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] array = {1L, 2L, 3L, 4L, 5L};
     * LongIterator iter = LongIterator.of(array, 1, 4);
     * // Will iterate over: 2, 3, 4
     * }</pre>
     *
     * @param a the long array (may be {@code null})
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return a new {@code LongIterator} over the specified range, or an empty iterator if the validated range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > (a == null ? 0 : a.length)}, or {@code fromIndex > toIndex}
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
            public LongIterator skip(final long n) throws IllegalArgumentException {
                N.checkArgNotNegative(n, cs.n);

                if (n == 0) {
                    return this;
                }

                final ArrayIterator parent = this;

                return new LongIterator() {
                    private long remaining = n;

                    private void skipRemaining() {
                        if (remaining > 0) {
                            final int avail = parent.endIndex - parent.cursor;

                            if (avail > 0) {
                                final int toSkip = (int) Math.min(remaining, avail);
                                parent.cursor += toSkip;
                                remaining -= toSkip;

                                if (parent.cursor >= parent.endIndex) {
                                    parent.arr = null;
                                }
                            }
                        }
                    }

                    @Override
                    public boolean hasNext() {
                        skipRemaining();
                        return parent.hasNext();
                    }

                    @Override
                    public long nextLong() throws NoSuchElementException {
                        skipRemaining();
                        return parent.nextLong();
                    }

                    @Override
                    public long[] toArray() {
                        skipRemaining();
                        return parent.toArray();
                    }

                    @Override
                    public LongList toList() {
                        skipRemaining();
                        return parent.toList();
                    }

                    @Override
                    public long count() {
                        skipRemaining();
                        return parent.count();
                    }

                    @Override
                    public <E extends Exception> void foreachRemaining(final Throwables.LongConsumer<E> action) throws IllegalArgumentException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachRemaining(action);
                    }

                    @Override
                    public <E extends Exception> void foreachIndexed(final Throwables.IntLongConsumer<E> action)
                            throws IllegalArgumentException, IllegalStateException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachIndexed(action);
                    }
                };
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
     * Creates a {@code LongIterator} that is initialized lazily using the provided {@link Supplier}.
     * The actual iterator is not created until the first traversal operation (such as {@code hasNext()},
     * {@code nextLong()}, {@code toArray()}, {@code toList()}, or {@code count()}).
     * This is useful for deferring expensive iterator creation until it is actually needed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.defer(() -> LongIterator.of(1L, 2L, 3L));
     * // The supplier is not invoked until iter.hasNext() or iter.nextLong() is called
     * }</pre>
     *
     * <p>The returned iterator initializes its source on its first traversal operation. Its access methods
     * throw {@link IllegalStateException} if the supplier returns {@code null} or recursively accesses this
     * iterator during initialization. The supplier is invoked at most once. Initialization exceptions and
     * errors, including a checked exception the supplier throws without declaring it, are cached and rethrown as
     * they are on every later access, even if the supplier catches a recursive-access failure.</p>
     *
     * <p>The supplier must return a valid source distinct from this deferred iterator and must not create
     * a cycle through other delegating iterators. Returning this iterator directly throws a cached
     * {@link IllegalStateException}; indirect delegation cycles are not detected.</p>
     *
     * @param iteratorSupplier a {@link Supplier} that provides the {@code LongIterator} when needed
     * @return a lazily initialized {@code LongIterator} that delegates to the iterator provided by the supplier
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}.
     */
    public static LongIterator defer(final Supplier<? extends LongIterator> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        // Capture only this clearable holder, not the factory itself in a synthetic final field.
        final Holder<Supplier<? extends LongIterator>> supplierHolder = Holder.of(iteratorSupplier);

        return new LongIterator() {
            private LongIterator iter = null;
            private volatile boolean isInitialized = false;
            private boolean isInitializing = false;
            private Throwable initializationFailure = null;

            @Override
            public boolean hasNext() {
                init();

                return iter.hasNext();
            }

            @Override
            public long nextLong() {
                init();

                return iter.nextLong();
            }

            @Override
            public long[] toArray() {
                init();

                return iter.toArray();
            }

            @Override
            public LongList toList() {
                init();

                return iter.toList();
            }

            @Override
            public long count() {
                init();

                return iter.count();
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.LongConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                init();
                iter.foreachRemaining(action);
            }

            @Override
            public <E extends Exception> void foreachIndexed(final Throwables.IntLongConsumer<E> action)
                    throws IllegalArgumentException, IllegalStateException, E {
                N.checkArgNotNull(action, cs.action);
                init();
                iter.foreachIndexed(action);
            }

            /**
             * @throws IllegalStateException if initialization of the deferred iterator returns {@code null} or recursively accesses this iterator
             */
            @SuppressWarnings("removal") // ThreadDeath: a fatal error, as VirtualMachineError
            private void init() throws IllegalStateException {
                if (!isInitialized) {
                    synchronized (this) {
                        if (!isInitialized) {
                            if (isInitializing) {
                                if (initializationFailure == null) {
                                    initializationFailure = new IllegalStateException("Recursive initialization of deferred iterator");
                                }

                                throw (IllegalStateException) initializationFailure;
                            }

                            isInitializing = true;

                            try {
                                iter = supplierHolder.value().get();

                                if (iter == this) {
                                    throw new IllegalStateException("Iterator supplier returned the deferred iterator itself");
                                }

                                if (iter == null) {
                                    throw new IllegalStateException("Iterator supplier returned null");
                                }
                            } catch (final Throwable e) { // review 2026-11-26: also cache a sneaky checked exception; catching only RuntimeException|Error left iter == null with no cached failure, so a 2nd call threw NPE
                                if (initializationFailure == null) {
                                    initializationFailure = e;
                                } else if (e != initializationFailure) {
                                    // The supplier caught the recursive-access failure and then failed otherwise (review
                                    // 2026-11-27): the first failure stays the cached one, with the later one suppressed on
                                    // it - except a fatal error, which is never buried: it is cached and thrown instead, with
                                    // the earlier failure suppressed on it.
                                    if (e instanceof VirtualMachineError || e instanceof ThreadDeath) {
                                        try {
                                            e.addSuppressed(initializationFailure);
                                        } catch (final Throwable ignored) { //NOSONAR
                                            // Recording context must not replace the fatal error, even if it runs out of memory.
                                        }

                                        initializationFailure = e;
                                    } else if (!Arrays.asList(initializationFailure.getSuppressed()).contains(e)) {
                                        initializationFailure.addSuppressed(e);
                                    }
                                }
                            } finally {
                                // A supplier can catch recursive-access failure and return a source.
                                // Failed initialization never uses that source, so release its backing data.
                                if (initializationFailure != null) {
                                    iter = null;
                                }

                                supplierHolder.setValue(null);
                                isInitializing = false;
                                isInitialized = true;
                            }
                        }
                    }
                }

                if (initializationFailure != null) {
                    // review 2026-11-26: rethrow the cached failure as it is, including a sneaky checked exception.
                    throw LongIterator.<RuntimeException> rethrowDeferredFailure(initializationFailure);
                }
            }
        };
    }

    /**
     * Rethrows a failure cached by a {@link #defer(Supplier)} iterator as it is: the same {@code RuntimeException},
     * {@code Error} or checked exception (one the supplier threw without declaring it) instance.
     *
     * <p>The declared {@code RuntimeException} return only lets call sites write {@code throw rethrowDeferredFailure(t);};
     * this method never returns normally.</p>
     *
     * @param <X> the type the caller pretends {@code failure} has; erased, so nothing is checked at run time
     * @param failure the cached failure; must not be {@code null}
     * @return never returns
     * @throws X always - {@code failure} itself
     */
    @SuppressWarnings("unchecked")
    private static <X extends Throwable> RuntimeException rethrowDeferredFailure(final Throwable failure) throws X {
        // review 2026-11-26: same as StreamBase.rethrowCachedFailure (package-private in util.stream, so not reachable here).
        throw (X) failure;
    }

    /**
     * Creates an infinite {@code LongIterator} that generates values using the provided {@link LongSupplier}.
     * The iterator's {@code hasNext()} always returns {@code true} and values are generated on demand.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator randomLongs = LongIterator.generate(() -> ThreadLocalRandom.current().nextLong());
     * // Generates random long values infinitely
     * }</pre>
     *
     * @param supplier the {@link LongSupplier} used to generate values
     * @return an infinite {@code LongIterator} that generates values using the supplier
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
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
     * Creates a {@code LongIterator} that generates values using the provided {@link LongSupplier}
     * while the {@link BooleanSupplier} returns {@code true}.
     * This allows for creating finite iterators with dynamic termination conditions.
     *
     * <p>The {@code hasNext} supplier is called at most once per element; its result is cached
     * until {@code nextLong()} produces an element. Once {@code hasNext} has returned {@code false} the
     * iterator is permanently exhausted: the condition is never re-evaluated, so the iterator does not
     * resume even if the state it inspects changes later.</p>
     *
     * <p><b>When {@code supplier} throws:</b> the answer of {@code hasNext} is cached until {@code nextLong()} has
     * produced an element, so the next call asks {@code supplier} again for the same slot without consulting
     * {@code hasNext} again. That suits a stateful {@code hasNext} combined with a supplier that fails transiently.
     * It also means that a supplier which advances a source of its own and then throws leaves {@code hasNext()}
     * reporting {@code true} although that source may be exhausted, and a caller that swallows the exception and
     * loops on {@code hasNext()} may never terminate: the failure of such a supplier should not be retried. This
     * differs from {@link BiIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer)} and
     * {@link TriIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer)}, where a failing
     * call consumes the slot and {@code hasNext} is asked again.</p>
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
     * @param hasNext a {@link BooleanSupplier} that determines if more elements are available
     * @param supplier the {@link LongSupplier} used to generate values
     * @return a {@code LongIterator} that generates values while {@code hasNext} returns {@code true}
     * @throws IllegalArgumentException if any of {@code hasNext}, {@code supplier} is {@code null}.
     */
    public static LongIterator generate(final BooleanSupplier hasNext, final LongSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ConditionalGeneratorIterator extends LongIterator {
            private BooleanSupplier hasNextSupplier;
            private LongSupplier valueSupplier;
            private boolean hasNextCached = false;
            private boolean hasNextValue = false;

            ConditionalGeneratorIterator(final BooleanSupplier hasNextSupplier, final LongSupplier valueSupplier) {
                this.hasNextSupplier = hasNextSupplier;
                this.valueSupplier = valueSupplier;
            }

            @Override
            public boolean hasNext() {
                if (!hasNextCached) {
                    hasNextValue = hasNextSupplier.getAsBoolean();
                    hasNextCached = true;

                    if (!hasNextValue) {
                        hasNextSupplier = null;
                        valueSupplier = null;
                    }
                }
                return hasNextValue;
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

                // Clear the cached flag only after the supplier produces a value, so a transient failure
                // from supplier.getAsLong() does not force a stateful hasNext predicate to run twice.
                // (It used to be cleared first, which discarded the approved slot when the supplier threw.)
                final long val = valueSupplier.getAsLong();
                hasNextCached = false;
                return val;
            }
        }

        return new ConditionalGeneratorIterator(hasNext, supplier);
    }

    /**
     * Returns the next element as a boxed {@link Long}. This method is provided for compatibility
     * with the {@link java.util.Iterator} interface but should be avoided in favor of
     * {@link #nextLong()} for better performance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L);
     * Long boxed = iter.next();          // returns 1L (boxed) — avoid this
     * long primitive = iter.nextLong();  // returns 2L — prefer this
     * }</pre>
     *
     * @return the next long value as a boxed {@link Long}
     * @throws NoSuchElementException if the iteration has no more elements
     * @deprecated use {@link #nextLong()} instead to avoid boxing overhead
     */
    @Deprecated
    @Override
    public Long next() throws NoSuchElementException {
        return nextLong();
    }

    /**
     * Returns the next long value in the iteration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L);
     * long first = iter.nextLong();   // returns 1
     * long second = iter.nextLong();  // returns 2
     * }</pre>
     *
     * @return the next long value
     * @throws NoSuchElementException if the iteration has no more elements
     */
    public abstract long nextLong() throws NoSuchElementException;

    /**
     * Returns a new {@code LongIterator} that skips the first {@code n} elements.
     * If {@code n} is greater than the number of remaining elements, all elements are skipped.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L, 4L, 5L).skip(2);
     * // Will iterate over: 3, 4, 5
     * }</pre>
     *
     * @param n the number of elements to skip; must be non-negative
     * @return this iterator unchanged if {@code n == 0} or this iterator is {@link #EMPTY}, otherwise a new {@code LongIterator}
     *         with the first {@code n} elements skipped
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public LongIterator skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0 || this == EMPTY) {
            return this;
        }

        final LongIterator iter = this;

        return new LongIterator() {
            private long remaining = n;

            private boolean skipRemaining() {
                while (remaining > 0) {
                    if (!iter.hasNext()) {
                        // Latch the skip once the source runs out (as r148 did): a source that reports more
                        // elements later is not skipped again. Progress made before a throwing next() is kept.
                        remaining = 0;
                        return false;
                    }

                    iter.nextLong();
                    remaining--;
                }

                return true;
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
            public <E extends Exception> void foreachIndexed(final Throwables.IntLongConsumer<E> action)
                    throws IllegalArgumentException, IllegalStateException, E {
                N.checkArgNotNull(action, cs.action);

                if (skipRemaining()) {
                    iter.foreachIndexed(action);
                }
            }
        };
    }

    /**
     * Returns a new {@code LongIterator} that will iterate over at most {@code count} elements.
     * If {@code count} is 0, an empty iterator is returned. If {@code count} is greater than the
     * number of remaining elements, all remaining elements are included.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L, 4L, 5L).limit(3);
     * // Will iterate over: 1, 2, 3
     * }</pre>
     *
     * @param count the maximum number of elements to iterate over; must be non-negative
     * @return {@link #EMPTY} if {@code count == 0} or this iterator is {@link #EMPTY}, otherwise a new {@code LongIterator}
     *         limited to at most {@code count} elements
     * @throws IllegalArgumentException if {@code count} is negative.
     */
    public LongIterator limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        if (count == 0 || this == EMPTY) {
            return LongIterator.EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class LimitIterator extends LongIterator {
            private LongIterator iter;
            private long cnt;

            LimitIterator(final LongIterator iter, final long cnt) {
                this.iter = iter;
                this.cnt = cnt;
            }

            @Override
            public boolean hasNext() {
                return cnt > 0 && iter.hasNext();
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

                final long result = iter.nextLong();
                if (--cnt == 0) {
                    iter = null;
                }
                return result;
            }
        }

        return new LimitIterator(this, count);
    }

    /**
     * Returns a new {@code LongIterator} that only includes elements satisfying the given predicate.
     * Elements that do not match the predicate are skipped.
     *
     * <p>Exhaustion is latched: once {@code hasNext()} of the returned iterator has returned {@code false},
     * it stays exhausted and this iterator is not polled again, even if this iterator would later yield
     * more elements (for example a wrapped queue-backed iterator that is refilled after it ran dry).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L, 4L, 5L)
     *     .filter(x -> x % 2 == 0);
     * // Will iterate over: 2, 4
     * }</pre>
     *
     * @param predicate the predicate used to test each element
     * @return {@link #EMPTY} if this iterator is {@link #EMPTY}, otherwise a new {@code LongIterator} containing only elements that satisfy the predicate
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public LongIterator filter(final LongPredicate predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (this == EMPTY) {
            return EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class FilterIterator extends LongIterator {
            private LongIterator iter;
            private LongPredicate pred;
            private boolean hasNext = false;
            private boolean exhausted = false;
            private long next = 0;

            FilterIterator(final LongIterator iter, final LongPredicate pred) {
                this.iter = iter;
                this.pred = pred;
            }

            @Override
            public boolean hasNext() {
                if (!hasNext && !exhausted) {
                    while (iter.hasNext()) {
                        next = iter.nextLong();

                        if (pred.test(next)) {
                            hasNext = true;
                            break;
                        }
                    }

                    // Latch exhaustion and release upstream references once the source runs dry.
                    if (!hasNext) {
                        exhausted = true;
                        iter = null;
                        pred = null;
                    }
                }

                return hasNext;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public long nextLong() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

                return next;
            }
        }

        return new FilterIterator(this, predicate);
    }

    /**
     * Converts the remaining elements to a {@code long} array.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty ({@code hasNext()} returns {@code false}). If the iterator is already
     * empty, returns an empty array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] array = LongIterator.of(1L, 2L, 3L, 4L, 5L).toArray();
     * // array = [1, 2, 3, 4, 5]
     *
     * // Empty iterator returns empty array
     * long[] empty = LongIterator.empty().toArray();   // empty.length == 0
     * }</pre>
     *
     * @return a {@code long} array containing all remaining elements; an empty array if there are none
     */
    @SuppressWarnings("deprecation")
    public long[] toArray() {
        return toList().trimToSize().internalArray();
    }

    /**
     * Converts the remaining elements to a {@link LongList}.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty ({@code hasNext()} returns {@code false}). If the iterator is already
     * empty, returns an empty {@link LongList}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongIterator.of(1L, 2L, 3L, 4L, 5L).toList();
     * // list contains [1, 2, 3, 4, 5]
     *
     * // Empty iterator returns empty list
     * LongList empty = LongIterator.empty().toList();   // empty.size() == 0
     * }</pre>
     *
     * @return a {@link LongList} containing all remaining elements; an empty list if there are none
     */
    public LongList toList() {
        final LongList list = new LongList();

        while (hasNext()) {
            list.add(nextLong());
        }

        return list;
    }

    /**
     * Returns the number of remaining elements in this iterator.
     * This method consumes all remaining elements without boxing overhead.
     *
     * <p><b>Warning:</b> This method consumes the iterator. After calling this method,
     * the iterator will be exhausted and {@link #hasNext()} will return {@code false}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L);
     * iter.nextLong();                 // skips first element
     * long remaining = iter.count();   // 2
     * }</pre>
     *
     * @return the number of remaining elements; {@code 0} if the iterator is already exhausted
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
     * Converts this iterator to a {@link LongStream}.
     * The stream is sequential and consumes elements from this iterator as needed.
     *
     * <p>The stream shares this iterator's traversal position and consumes elements as needed.
     * Operations that consume all remaining elements exhaust this iterator; short-circuiting
     * operations may leave elements unconsumed. Do not access this iterator independently
     * while the stream is consuming it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long sum = LongIterator.of(1L, 2L, 3L).stream().sum();
     * // sum is 6
     * }</pre>
     *
     * @return a {@link LongStream} backed by this iterator
     */
    public LongStream stream() {
        return LongStream.of(this);
    }

    /**
     * Returns an iterator that pairs each remaining element with its zero-based index.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<IndexedLong> iter = LongIterator.of(10L, 20L, 30L).indexed();
     * // Produces: [0]=10, [1]=20, [2]=30
     * }</pre>
     *
     * @return an {@link ObjIterator} of {@link IndexedLong} objects with indices starting at 0
     */
    @Beta
    public ObjIterator<IndexedLong> indexed() {
        return indexed(0);
    }

    /**
     * Returns an iterator that pairs each remaining element with its index,
     * with indices starting from the specified {@code startIndex}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<IndexedLong> iter = LongIterator.of(10L, 20L, 30L).indexed(5);
     * // Produces: [5]=10, [6]=20, [7]=30
     * }</pre>
     *
     * <p>The returned iterator throws {@link ArithmeticException} when traversal would assign an index greater than {@link Long#MAX_VALUE}.</p>
     *
     * @param startIndex the starting index value; must be non-negative
     * @return an {@link ObjIterator} of {@link IndexedLong} objects with indices starting at {@code startIndex}
     * @throws IllegalArgumentException if {@code startIndex} is negative.
     */
    @Beta
    public ObjIterator<IndexedLong> indexed(final long startIndex) throws IllegalArgumentException {
        N.checkArgNotNegative(startIndex, cs.startIndex);

        if (this == EMPTY) {
            return ObjIterator.empty();
        }

        final LongIterator iter = this;

        return new ObjIterator<>() {
            private long idx = startIndex;
            private boolean indexOverflow;

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if the source iterator has no remaining element
             * @throws ArithmeticException if an element remains after index {@link Long#MAX_VALUE} has already been assigned
             */
            @Override
            public IndexedLong next() throws NoSuchElementException, ArithmeticException {
                if (indexOverflow) {
                    if (!iter.hasNext()) {
                        throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    throw new ArithmeticException("long overflow");
                }

                final long value = iter.nextLong();
                final long currentIndex = idx;

                if (idx == Long.MAX_VALUE) {
                    indexOverflow = true;
                } else {
                    idx++;
                }

                return IndexedLong.of(value, currentIndex);
            }
        };
    }

    /**
     * Performs the given action for each remaining element, boxing each {@code long} to a {@link Long}.
     * This method is provided for compatibility with the {@link java.util.Iterator} interface but
     * should be avoided in favor of {@link #foreachRemaining(Throwables.LongConsumer)} for better performance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter = LongIterator.of(1L, 2L, 3L);
     * iter.forEachRemaining(value -> System.out.println(value));   // Boxes each long — avoid this
     * }</pre>
     *
     * @param action the action to be performed for each element
     * @throws NullPointerException if {@code action} is {@code null}, as specified by {@link java.util.Iterator#forEachRemaining(java.util.function.Consumer)}.
     * @deprecated use {@link #foreachRemaining(Throwables.LongConsumer)} instead to avoid boxing overhead
     */
    @Deprecated
    @Override
    public void forEachRemaining(final java.util.function.Consumer<? super Long> action) throws NullPointerException {
        N.requireNonNull(action, cs.action);

        super.forEachRemaining(action);
    }

    /**
     * Performs the given action for each remaining element without boxing overhead.
     * The action is performed in the order of iteration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator.of(1L, 2L, 3L).foreachRemaining(System.out::println);
     * // Prints: 1, 2, 3
     * }</pre>
     *
     * @param <E> the type of exception that the action may throw
     * @param action the action to be performed for each element
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     */
    public <E extends Exception> void foreachRemaining(final Throwables.LongConsumer<E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);//NOSONAR

        while (hasNext()) {
            action.accept(nextLong());
        }
    }

    /**
     * Performs the given action for each remaining element, providing both the element's index
     * and value. The index starts from 0 and increments for each element.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty ({@code hasNext()} returns {@code false}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator.of(10L, 20L, 30L).foreachIndexed((index, value) ->
     *     System.out.println("Index: " + index + ", Value: " + value));
     * // Prints:
     * // Index: 0, Value: 10
     * // Index: 1, Value: 20
     * // Index: 2, Value: 30
     * }</pre>
     *
     * @param <E> the type of exception that the action may throw
     * @param action the action to be performed for each element, accepting index and value
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws IllegalStateException if elements remain after the zero-based index has reached
     *         {@link Integer#MAX_VALUE}, i.e. the index would overflow
     * @throws E if {@code action} throws while processing a remaining element and its index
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
