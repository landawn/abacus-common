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
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.stream.IntStream;

/**
 * A specialized iterator for primitive int values, providing better performance than Iterator&lt;Integer&gt;
 * by avoiding boxing/unboxing overhead. This abstract class provides various utility methods for
 * creating, transforming, and consuming int iterators.
 *
 * <p>Element removal is not supported: every iterator returned by this class's factory methods throws
 * {@link UnsupportedOperationException} from {@link #remove()}. Because the class is extensible (the
 * constructor is {@code protected}), a subclass may override {@code remove()}, so a guaranteed read-only
 * iterator cannot be assumed from the declared type alone.</p>
 *
 * <p>Instances are mutable traversal cursors and are not safe for concurrent consumption unless a
 * particular implementation explicitly documents stronger guarantees. Transformation methods return
 * wrappers over this same source iterator; consuming a wrapper also advances the source.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * IntIterator iter = IntIterator.of(1, 2, 3, 4, 5);
 * while (iter.hasNext()) {
 *     System.out.println(iter.nextInt());
 * }
 *
 * // Using functional operations
 * int sum = IntIterator.of(1, 2, 3, 4, 5)
 *     .filter(x -> x % 2 == 0)
 *     .stream()
 *     .sum();
 * }</pre>
 *
 * @see ObjIterator
 * @see BiIterator
 * @see TriIterator
 * @see com.landawn.abacus.util.Iterators
 * @see com.landawn.abacus.util.Enumerations
 */
@SuppressWarnings("java:S6548")
public abstract class IntIterator extends ImmutableIterator<Integer> {

    /**
     * Constructs a new {@code IntIterator}.
     * Intended for use by subclasses only.
     */
    protected IntIterator() {
    }

    /**
     * A singleton empty {@code IntIterator} instance that contains no elements.
     * This iterator's {@code hasNext()} always returns {@code false}, and {@code nextInt()}
     * always throws {@link NoSuchElementException}.
     *
     * @see #empty()
     */
    public static final IntIterator EMPTY = new IntIterator() {
        @Override
        public boolean hasNext() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if this iterator has no remaining element
         */
        @Override
        public int nextInt() throws NoSuchElementException {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        @Override
        public int[] toArray() {
            return N.EMPTY_INT_ARRAY;
        }

        @Override
        public long count() {
            return 0;
        }
    };

    /**
     * Returns an empty {@code IntIterator} with no elements.
     *
     * <p>The returned iterator's {@code hasNext()} will always return {@code false},
     * and calling {@code nextInt()} will always throw a {@code NoSuchElementException}.</p>
     *
     * <p>This method always returns the same singleton instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator empty = IntIterator.empty();
     * empty.hasNext();   // returns false
     * }</pre>
     *
     * @return an empty {@code IntIterator}
     */
    @SuppressWarnings("SameReturnValue")
    public static IntIterator empty() {//NOSONAR
        return EMPTY;
    }

    /**
     * Creates an {@code IntIterator} from the specified int array.
     *
     * <p>If the array is {@code null} or empty, returns an empty iterator.
     * The iterator will iterate over all elements in the array from start to end. A non-empty
     * iterator reads values directly from the supplied array; changes made to an element before
     * that element is consumed are visible to the iteration.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator iter = IntIterator.of(1, 2, 3, 4, 5);
     * IntList list = iter.toList();   // returns [1, 2, 3, 4, 5]
     * }</pre>
     *
     * @param a the int array (may be {@code null})
     * @return a new {@code IntIterator} over the array elements, or an empty iterator if the array is {@code null} or empty
     */
    public static IntIterator of(final int... a) {
        return N.isEmpty(a) ? EMPTY : of(a, 0, a.length);
    }

    /**
     * Creates an {@code IntIterator} from a subsequence of the specified int array.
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
     * int[] array = {1, 2, 3, 4, 5};
     * IntIterator iter = IntIterator.of(array, 1, 4);   // iterates over 2, 3, 4
     * }</pre>
     *
     * @param a the int array (may be {@code null})
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return a new {@code IntIterator} over the specified range, or an empty iterator if the validated range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0},
     *         {@code toIndex > (a == null ? 0 : a.length)}, or {@code fromIndex > toIndex}
     */
    public static IntIterator of(final int[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (N.isEmpty(a) || fromIndex == toIndex) {
            return EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ArrayIterator extends IntIterator {
            private int[] arr;
            private int cursor;
            private final int endIndex;

            ArrayIterator(final int[] arr, final int startIndex, final int endIndex) {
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
            public int nextInt() throws NoSuchElementException {
                if (cursor >= endIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int result = arr[cursor++];
                if (cursor >= endIndex) {
                    arr = null;
                }
                return result;
            }

            @Override
            public IntIterator skip(final long n) throws IllegalArgumentException {
                N.checkArgNotNegative(n, cs.n);

                if (n == 0) {
                    return this;
                }

                final ArrayIterator parent = this;

                return new IntIterator() {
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
                    public int nextInt() throws NoSuchElementException {
                        skipRemaining();
                        return parent.nextInt();
                    }

                    @Override
                    public int[] toArray() {
                        skipRemaining();
                        return parent.toArray();
                    }

                    @Override
                    public IntList toList() {
                        skipRemaining();
                        return parent.toList();
                    }

                    @Override
                    public long count() {
                        skipRemaining();
                        return parent.count();
                    }

                    @Override
                    public <E extends Exception> void foreachRemaining(final Throwables.IntConsumer<E> action) throws IllegalArgumentException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachRemaining(action);
                    }

                    @Override
                    public <E extends Exception> void foreachIndexed(final Throwables.IntIntConsumer<E> action)
                            throws IllegalArgumentException, IllegalStateException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachIndexed(action);
                    }
                };
            }

            @Override
            public int[] toArray() {
                if (cursor >= endIndex) {
                    return N.EMPTY_INT_ARRAY;
                }

                final int[] ret = N.copyOfRange(arr, cursor, endIndex);
                cursor = endIndex;
                arr = null;
                return ret;
            }

            @Override
            public IntList toList() {
                if (cursor >= endIndex) {
                    return new IntList();
                }

                final IntList ret = IntList.of(N.copyOfRange(arr, cursor, endIndex));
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
     * Creates a deferred IntIterator that is initialized lazily using the provided Supplier.
     * The Supplier is called only on the first traversal operation of the iterator
     * (such as {@code hasNext()}, {@code nextInt()}, {@code toArray()}, {@code toList()}, or {@code count()}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator iter = IntIterator.defer(() -> IntIterator.of(1, 2, 3));
     * // The supplier is invoked only when iter is first used
     * if (condition) {
     *     iter.hasNext();   // Triggers computation
     * }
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
     * @param iteratorSupplier a {@code Supplier} that provides the {@code IntIterator} when needed
     * @return a lazily initialized {@code IntIterator}
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}.
     */
    public static IntIterator defer(final Supplier<? extends IntIterator> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        // Capture only this clearable holder, not the factory itself in a synthetic final field.
        final Holder<Supplier<? extends IntIterator>> supplierHolder = Holder.of(iteratorSupplier);

        return new IntIterator() {
            private IntIterator iter = null;
            private volatile boolean isInitialized = false;
            private boolean isInitializing = false;
            private Throwable initializationFailure = null;

            @Override
            public boolean hasNext() {
                init();

                return iter.hasNext();
            }

            @Override
            public int nextInt() {
                init();

                return iter.nextInt();
            }

            @Override
            public int[] toArray() {
                init();

                return iter.toArray();
            }

            @Override
            public IntList toList() {
                init();

                return iter.toList();
            }

            @Override
            public long count() {
                init();

                return iter.count();
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.IntConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                init();
                iter.foreachRemaining(action);
            }

            @Override
            public <E extends Exception> void foreachIndexed(final Throwables.IntIntConsumer<E> action)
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
                    throw IntIterator.<RuntimeException> rethrowDeferredFailure(initializationFailure);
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
     * Creates an infinite IntIterator that generates values using the provided IntSupplier.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Random rand = new Random();
     * IntIterator randomInts = IntIterator.generate(rand::nextInt);
     * // Generates infinite random integers
     *
     * IntIterator constants = IntIterator.generate(() -> 42);
     * // Generates infinite stream of 42
     * }</pre>
     *
     * @param supplier the {@code IntSupplier} used to generate each value
     * @return an infinite {@code IntIterator} whose {@code hasNext()} always returns {@code true}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    public static IntIterator generate(final IntSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        return new IntIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                return supplier.getAsInt();
            }
        };
    }

    /**
     * Creates an IntIterator that generates values while a condition is {@code true}.
     * The {@code hasNext} supplier is called at most once per element; its result is cached
     * until {@code nextInt()} produces an element. Once {@code hasNext} has returned {@code false} the
     * iterator is permanently exhausted: the condition is never re-evaluated, so the iterator does not
     * resume even if the state it inspects changes later.
     *
     * <p><b>When {@code supplier} throws:</b> the answer of {@code hasNext} is cached until {@code nextInt()} has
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
     * int[] counter = {0};
     * IntIterator iter = IntIterator.generate(
     *     () -> counter[0] < 5,
     *     () -> counter[0]++
     * );
     * // Generates: 0, 1, 2, 3, 4
     * }</pre>
     *
     * @param hasNext the {@code BooleanSupplier} that determines whether more elements exist
     * @param supplier the {@code IntSupplier} used to generate each value
     * @return an {@code IntIterator} that generates values while {@code hasNext} returns {@code true}
     * @throws IllegalArgumentException if any of {@code hasNext}, {@code supplier} is {@code null}.
     */
    public static IntIterator generate(final BooleanSupplier hasNext, final IntSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ConditionalGeneratorIterator extends IntIterator {
            private BooleanSupplier hasNextSupplier;
            private IntSupplier valueSupplier;
            private boolean hasNextCached = false;
            private boolean hasNextValue = false;

            ConditionalGeneratorIterator(final BooleanSupplier hasNextSupplier, final IntSupplier valueSupplier) {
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
            public int nextInt() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Clear the cached flag only after the supplier produces a value, so a transient failure
                // from supplier.getAsInt() does not force a stateful hasNext predicate to run twice.
                // (It used to be cleared first, which discarded the approved slot when the supplier threw.)
                final int val = valueSupplier.getAsInt();
                hasNextCached = false;
                return val;
            }
        }

        return new ConditionalGeneratorIterator(hasNext, supplier);
    }

    /**
     * Returns the next element in the iteration as a boxed Integer.
     *
     * <p><b>Note:</b> This method is deprecated because it causes unnecessary boxing overhead.
     * Use {@link #nextInt()} instead for better performance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator iter = IntIterator.of(1, 2);
     * Integer boxed = iter.next();     // returns 1 (boxed) — avoid this
     * int primitive = iter.nextInt();  // returns 2 — prefer this
     * }</pre>
     *
     * @return the next element in the iteration as a boxed Integer
     * @throws NoSuchElementException if the iteration has no more elements
     * @deprecated use {@link #nextInt()} instead to avoid boxing overhead
     */
    @Deprecated
    @Override
    public Integer next() throws NoSuchElementException {
        return nextInt();
    }

    /**
     * Returns the next int value in the iteration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator iter = IntIterator.of(1, 2, 3);
     * int first = iter.nextInt();   // returns 1
     * int second = iter.nextInt();  // returns 2
     * }</pre>
     *
     * @return the next int value
     * @throws NoSuchElementException if the iteration has no more elements
     */
    public abstract int nextInt() throws NoSuchElementException;

    /**
     * Returns a new {@code IntIterator} that skips the first {@code n} elements.
     * If {@code n} is greater than the number of remaining elements, all elements are skipped.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator iter = IntIterator.of(1, 2, 3, 4, 5);
     * IntIterator skipped = iter.skip(2);  // Skips 1 and 2
     * skipped.nextInt();                   // returns 3
     *
     * // Skip more than available
     * IntIterator iter2 = IntIterator.of(1, 2);
     * iter2.skip(10).hasNext();   // returns false
     * }</pre>
     *
     * @param n the number of elements to skip; must be non-negative
     * @return this iterator unchanged if {@code n == 0} or this iterator is {@link #EMPTY}, otherwise a new {@code IntIterator}
     *         with the first {@code n} elements skipped
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public IntIterator skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0 || this == EMPTY) {
            return this;
        }

        final IntIterator iter = this;

        return new IntIterator() {
            private long remaining = n;

            private boolean skipRemaining() {
                while (remaining > 0) {
                    if (!iter.hasNext()) {
                        // Latch the skip once the source runs out (as r148 did): a source that reports more
                        // elements later is not skipped again. Progress made before a throwing next() is kept.
                        remaining = 0;
                        return false;
                    }

                    iter.nextInt();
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
            public int nextInt() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.nextInt();
            }

            @Override
            public int[] toArray() {
                if (!skipRemaining()) {
                    return N.EMPTY_INT_ARRAY;
                }

                return iter.toArray();
            }

            @Override
            public IntList toList() {
                if (!skipRemaining()) {
                    return new IntList();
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
            public <E extends Exception> void foreachRemaining(final Throwables.IntConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                if (skipRemaining()) {
                    iter.foreachRemaining(action);
                }
            }

            @Override
            public <E extends Exception> void foreachIndexed(final Throwables.IntIntConsumer<E> action)
                    throws IllegalArgumentException, IllegalStateException, E {
                N.checkArgNotNull(action, cs.action);

                if (skipRemaining()) {
                    iter.foreachIndexed(action);
                }
            }
        };
    }

    /**
     * Returns a new {@code IntIterator} that will iterate over at most {@code count} elements.
     * If {@code count} is 0, an empty iterator is returned. If {@code count} exceeds the number
     * of remaining elements, all remaining elements are included.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Limit infinite iterator
     * IntIterator iter = IntIterator.generate(() -> 1);
     * IntIterator limited = iter.limit(3);
     * limited.toArray();   // returns [1, 1, 1]
     *
     * // Limit to 0 returns empty
     * IntIterator.of(1, 2, 3).limit(0).hasNext();   // returns false
     * }</pre>
     *
     * @param count the maximum number of elements to return; must be non-negative
     * @return {@link #EMPTY} if {@code count == 0} or this iterator is {@link #EMPTY}, otherwise a new {@code IntIterator}
     *         limited to at most {@code count} elements
     * @throws IllegalArgumentException if {@code count} is negative.
     */
    public IntIterator limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        if (count == 0 || this == EMPTY) {
            return IntIterator.EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class LimitIterator extends IntIterator {
            private IntIterator iter;
            private long cnt;

            LimitIterator(final IntIterator iter, final long cnt) {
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
            public int nextInt() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int result = iter.nextInt();
                if (--cnt == 0) {
                    iter = null;
                }
                return result;
            }
        }

        return new LimitIterator(this, count);
    }

    /**
     * Returns a new IntIterator containing only elements that satisfy the given predicate.
     * Elements that do not match the predicate are skipped.
     *
     * <p>Exhaustion is latched: once {@code hasNext()} of the returned iterator has returned {@code false},
     * it stays exhausted and this iterator is not polled again, even if this iterator would later yield
     * more elements (for example a wrapped queue-backed iterator that is refilled after it ran dry).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator iter = IntIterator.of(1, 2, 3, 4, 5);
     * IntIterator evens = iter.filter(x -> x % 2 == 0);
     * evens.toArray();   // returns [2, 4]
     * }</pre>
     *
     * @param predicate the predicate to test each element
     * @return {@link #EMPTY} if this iterator is {@link #EMPTY}, otherwise a new {@code IntIterator} containing only elements that match the predicate
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public IntIterator filter(final IntPredicate predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (this == EMPTY) {
            return EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class FilterIterator extends IntIterator {
            private IntIterator iter;
            private IntPredicate pred;
            private boolean hasNext = false;
            private boolean exhausted = false;
            private int next = 0;

            FilterIterator(final IntIterator iter, final IntPredicate pred) {
                this.iter = iter;
                this.pred = pred;
            }

            @Override
            public boolean hasNext() {
                if (!hasNext && !exhausted) {
                    while (iter.hasNext()) {
                        next = iter.nextInt();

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
            public int nextInt() throws NoSuchElementException {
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
     * Converts the remaining elements to an int array.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty ({@code hasNext()} returns {@code false}). If the iterator is already
     * empty, returns an empty array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] array = IntIterator.of(1, 2, 3, 4, 5).toArray();
     * // array = [1, 2, 3, 4, 5]
     *
     * // Empty iterator returns empty array
     * int[] empty = IntIterator.empty().toArray();   // empty.length == 0
     * }</pre>
     *
     * @return an {@code int} array containing all remaining elements; an empty array if there are none
     */
    @SuppressWarnings("deprecation")
    public int[] toArray() {
        return toList().trimToSize().internalArray();
    }

    /**
     * Converts the remaining elements to an {@link IntList}.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty ({@code hasNext()} returns {@code false}). If the iterator is already
     * empty, returns an empty {@link IntList}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntList list = IntIterator.of(1, 2, 3).toList();
     * // list contains [1, 2, 3]
     *
     * // Empty iterator returns empty list
     * IntList empty = IntIterator.empty().toList();   // empty.size() == 0
     * }</pre>
     *
     * @return an {@link IntList} containing all remaining elements; an empty list if there are none
     */
    public IntList toList() {
        final IntList list = new IntList();

        while (hasNext()) {
            list.add(nextInt());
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
     * IntIterator iter = IntIterator.of(1, 2, 3);
     * iter.nextInt();                  // skips first element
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
            nextInt();
            result++;
        }

        return result;
    }

    /**
     * Converts this iterator to an IntStream for further processing.
     *
     * <p>The stream shares this iterator's traversal position and consumes elements as needed.
     * Operations that consume all remaining elements exhaust this iterator; short-circuiting
     * operations may leave elements unconsumed. Do not access this iterator independently
     * while the stream is consuming it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int sum = IntIterator.of(1, 2, 3, 4, 5)
     *     .stream()
     *     .filter(x -> x > 2)
     *     .sum();   // returns 12
     * }</pre>
     *
     * @return an IntStream backed by this iterator
     */
    public IntStream stream() {
        return IntStream.of(this);
    }

    /**
     * Returns an iterator that pairs each remaining element with its zero-based index.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator.of(10, 20, 30)
     *     .indexed()
     *     .foreachRemaining(idx -> System.out.println(idx.index() + ": " + idx.value()));
     * // Prints: 0: 10, 1: 20, 2: 30
     * }</pre>
     *
     * @return an {@link ObjIterator} of {@link IndexedInt} elements with indices starting at 0
     */
    @Beta
    public ObjIterator<IndexedInt> indexed() {
        return indexed(0);
    }

    /**
     * Returns an iterator that pairs each remaining element with its index,
     * with indices starting from the specified {@code startIndex}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator.of(10, 20, 30)
     *     .indexed(100)
     *     .foreachRemaining(idx -> System.out.println(idx.index() + ": " + idx.value()));
     * // Prints: 100: 10, 101: 20, 102: 30
     * }</pre>
     *
     * <p>The returned iterator throws {@link ArithmeticException} when traversal would assign an index greater than {@link Long#MAX_VALUE}.</p>
     *
     * @param startIndex the starting index value; must be non-negative
     * @return an {@link ObjIterator} of {@link IndexedInt} elements with indices starting at {@code startIndex}
     * @throws IllegalArgumentException if {@code startIndex} is negative.
     */
    @Beta
    public ObjIterator<IndexedInt> indexed(final long startIndex) throws IllegalArgumentException {
        N.checkArgNotNegative(startIndex, cs.startIndex);

        if (this == EMPTY) {
            return ObjIterator.empty();
        }

        final IntIterator iter = this;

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
            public IndexedInt next() throws NoSuchElementException, ArithmeticException {
                if (indexOverflow) {
                    if (!iter.hasNext()) {
                        throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    throw new ArithmeticException("long overflow");
                }

                final int value = iter.nextInt();
                final long currentIndex = idx;

                if (idx == Long.MAX_VALUE) {
                    indexOverflow = true;
                } else {
                    idx++;
                }

                return IndexedInt.of(value, currentIndex);
            }
        };
    }

    /**
     * Performs the given action for each remaining element, boxing each {@code int} to an {@link Integer}.
     *
     * <p><b>Note:</b> This method is deprecated because it causes unnecessary boxing overhead.
     * Use {@link #foreachRemaining(Throwables.IntConsumer)} instead for better performance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator iter = IntIterator.of(1, 2, 3);
     * iter.forEachRemaining(value -> System.out.println(value));   // Boxes each int — avoid this
     * }</pre>
     *
     * @param action the action to perform on each remaining element
     * @throws NullPointerException if {@code action} is {@code null}, as specified by {@link java.util.Iterator#forEachRemaining(java.util.function.Consumer)}.
     * @deprecated use {@link #foreachRemaining(Throwables.IntConsumer)} instead to avoid boxing overhead
     */
    @Deprecated
    @Override
    public void forEachRemaining(final java.util.function.Consumer<? super Integer> action) throws NullPointerException {
        N.requireNonNull(action, cs.action);

        super.forEachRemaining(action);
    }

    /**
     * Performs the given action for each remaining element without boxing overhead.
     * This method consumes the iterator; after it returns, {@code hasNext()} will return {@code false}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator.of(1, 2, 3, 4, 5)
     *     .foreachRemaining(System.out::println);
     * // Prints each number on a new line
     *
     * // With custom action
     * IntList result = new IntList();
     * IntIterator.of(1, 2, 3).foreachRemaining(result::add);
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each element
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     */
    public <E extends Exception> void foreachRemaining(final Throwables.IntConsumer<E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);//NOSONAR

        while (hasNext()) {
            action.accept(nextInt());
        }
    }

    /**
     * Performs the given action for each remaining element along with its index.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty ({@code hasNext()} returns {@code false}). The index starts at 0 for the first
     * remaining element.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator.of(10, 20, 30)
     *     .foreachIndexed((index, value) -> System.out.println(index + ": " + value));
     * // Prints: 0: 10, 1: 20, 2: 30
     *
     * // Process with index
     * IntIterator.of(5, 15, 25)
     *     .foreachIndexed((i, v) -> System.out.println("Element " + i + " is " + v));
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each index-value pair
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws IllegalStateException if elements remain after the zero-based index has reached
     *         {@link Integer#MAX_VALUE}, i.e. the index would overflow
     * @throws E if {@code action} throws while processing a remaining element and its index
     */
    public <E extends Exception> void foreachIndexed(final Throwables.IntIntConsumer<E> action) throws IllegalArgumentException, IllegalStateException, E {
        N.checkArgNotNull(action, cs.action);

        int idx = 0;

        while (hasNext()) {
            if (idx < 0) {
                throw new IllegalStateException("Index overflow: iterator has more than Integer.MAX_VALUE elements");
            }

            action.accept(idx, nextInt());

            idx++;
        }
    }
}
