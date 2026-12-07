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
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.function.BooleanPredicate;
import com.landawn.abacus.util.stream.Stream;

/**
 * A specialized Iterator for primitive boolean values.
 * This abstract class provides an efficient iteration mechanism for boolean values
 * without the overhead of boxing/unboxing.
 *
 * <p>This class provides various utility methods for transformation, filtering, and conversion
 * operations. Factory-created iterators reject {@link #remove()} with
 * {@link UnsupportedOperationException}; subclasses may override that method. The traversal position itself is mutable and is consumed as values are read,
 * so instances are neither reusable nor safe for concurrent consumption. Transformation methods
 * return wrappers over this same source iterator; consuming a wrapper also advances the source.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * boolean[] values = {true, false, true, true, false};
 * BooleanIterator iter = BooleanIterator.of(values);
 *
 * while (iter.hasNext()) {
 *     boolean value = iter.nextBoolean();
 *     System.out.println(value);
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
public abstract class BooleanIterator extends ImmutableIterator<Boolean> {

    /**
     * Constructs a new {@code BooleanIterator}.
     * Intended for use by subclasses only.
     */
    protected BooleanIterator() {
    }

    /**
     * A singleton empty {@code BooleanIterator} instance that contains no elements.
     * This iterator's {@code hasNext()} always returns {@code false}, and {@code nextBoolean()}
     * always throws {@link NoSuchElementException}.
     *
     * @see #empty()
     */
    public static final BooleanIterator EMPTY = new BooleanIterator() {
        @Override
        public boolean hasNext() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if this iterator has no remaining element
         */
        @Override
        public boolean nextBoolean() throws NoSuchElementException {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        @Override
        public boolean[] toArray() {
            return N.EMPTY_BOOLEAN_ARRAY;
        }

        @Override
        public long count() {
            return 0;
        }
    };

    /**
     * Returns an empty {@code BooleanIterator} with no elements.
     *
     * <p>The returned iterator's {@code hasNext()} will always return {@code false},
     * and calling {@code nextBoolean()} will always throw a {@code NoSuchElementException}.</p>
     *
     * <p>This method always returns the same singleton instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter = BooleanIterator.empty();
     * System.out.println(iter.hasNext());   // returns false
     * }</pre>
     *
     * @return an empty {@code BooleanIterator}
     */
    @SuppressWarnings("SameReturnValue")
    public static BooleanIterator empty() {//NOSONAR
        return EMPTY;
    }

    /**
     * Creates a {@code BooleanIterator} from the specified boolean array.
     *
     * <p>If the array is {@code null} or empty, returns an empty iterator.
     * The iterator will iterate over all elements in the array from start to end. A non-empty
     * iterator reads values directly from the supplied array; changes made to an element before
     * that element is consumed are visible to the iteration.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter = BooleanIterator.of(true, false, true);
     * // Iterates over three boolean values
     * }</pre>
     *
     * @param a the boolean array (may be {@code null})
     * @return a new {@code BooleanIterator} over the array elements, or an empty iterator if the array is {@code null} or empty
     */
    public static BooleanIterator of(final boolean... a) {
        return N.isEmpty(a) ? EMPTY : of(a, 0, a.length);
    }

    /**
     * Creates a {@code BooleanIterator} from a subsequence of the specified boolean array.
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
     * boolean[] array = {true, false, true, false, true};
     * BooleanIterator iter = BooleanIterator.of(array, 1, 4);
     * // Iterates over elements at indices 1, 2, and 3 (false, true, false)
     * }</pre>
     *
     * @param a the boolean array (may be {@code null})
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return a new {@code BooleanIterator} over the specified range, or an empty iterator if the array is {@code null} or {@code fromIndex == toIndex}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > (a == null ? 0 : a.length)}, or {@code fromIndex > toIndex}
     */
    public static BooleanIterator of(final boolean[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (a == null || fromIndex == toIndex) {
            return EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ArrayIterator extends BooleanIterator {
            private boolean[] arr;
            private int cursor;
            private final int endIndex;

            ArrayIterator(final boolean[] arr, final int startIndex, final int endIndex) {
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
            public boolean nextBoolean() throws NoSuchElementException {
                if (cursor >= endIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final boolean result = arr[cursor++];
                if (cursor >= endIndex) {
                    arr = null;
                }
                return result;
            }

            @Override
            public BooleanIterator skip(final long n) throws IllegalArgumentException {
                N.checkArgNotNegative(n, cs.n);

                if (n == 0) {
                    return this;
                }

                final ArrayIterator parent = this;

                return new BooleanIterator() {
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
                    public boolean nextBoolean() throws NoSuchElementException {
                        skipRemaining();
                        return parent.nextBoolean();
                    }

                    @Override
                    public boolean[] toArray() {
                        skipRemaining();
                        return parent.toArray();
                    }

                    @Override
                    public BooleanList toList() {
                        skipRemaining();
                        return parent.toList();
                    }

                    @Override
                    public long count() {
                        skipRemaining();
                        return parent.count();
                    }

                    @Override
                    public <E extends Exception> void foreachRemaining(final Throwables.BooleanConsumer<E> action) throws IllegalArgumentException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachRemaining(action);
                    }

                    @Override
                    public <E extends Exception> void foreachIndexed(final Throwables.IntBooleanConsumer<E> action)
                            throws IllegalArgumentException, IllegalStateException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachIndexed(action);
                    }
                };
            }

            @Override
            public boolean[] toArray() {
                if (cursor >= endIndex) {
                    return N.EMPTY_BOOLEAN_ARRAY;
                }

                final boolean[] ret = N.copyOfRange(arr, cursor, endIndex);
                cursor = endIndex;
                arr = null;
                return ret;
            }

            @Override
            public BooleanList toList() {
                if (cursor >= endIndex) {
                    return new BooleanList();
                }

                final BooleanList ret = BooleanList.of(N.copyOfRange(arr, cursor, endIndex));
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
     * Returns a BooleanIterator instance created lazily using the provided Supplier.
     * The Supplier produces the BooleanIterator instance on the first traversal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter = BooleanIterator.defer(() -> BooleanIterator.of(true, false, true));
     * // Iterator is not created until first use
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
     * @param iteratorSupplier a Supplier that provides the {@code BooleanIterator} when needed
     * @return a {@code BooleanIterator} that is initialized on its first traversal operation
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}.
     */
    public static BooleanIterator defer(final Supplier<? extends BooleanIterator> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        // Capture only this clearable holder, not the factory itself in a synthetic final field.
        final Holder<Supplier<? extends BooleanIterator>> supplierHolder = Holder.of(iteratorSupplier);

        return new BooleanIterator() {
            private BooleanIterator iter = null;
            private volatile boolean isInitialized = false;
            private boolean isInitializing = false;
            private Throwable initializationFailure = null;

            @Override
            public boolean hasNext() {
                init();

                return iter.hasNext();
            }

            @Override
            public boolean nextBoolean() {
                init();

                return iter.nextBoolean();
            }

            @Override
            public boolean[] toArray() {
                init();

                return iter.toArray();
            }

            @Override
            public BooleanList toList() {
                init();

                return iter.toList();
            }

            @Override
            public long count() {
                init();

                return iter.count();
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.BooleanConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                init();
                iter.foreachRemaining(action);
            }

            @Override
            public <E extends Exception> void foreachIndexed(final Throwables.IntBooleanConsumer<E> action)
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
                    throw BooleanIterator.<RuntimeException> rethrowDeferredFailure(initializationFailure);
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
     * Returns an infinite {@code BooleanIterator} that generates values using the provided supplier.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Random random = new Random();
     * BooleanIterator randomBools = BooleanIterator.generate(random::nextBoolean);
     * // Generates infinite random boolean values
     * }</pre>
     *
     * @param supplier the supplier function to generate boolean values
     * @return an infinite {@code BooleanIterator} whose {@code hasNext()} always returns {@code true}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    public static BooleanIterator generate(final BooleanSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        return new BooleanIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public boolean nextBoolean() {
                return supplier.getAsBoolean();
            }
        };
    }

    /**
     * Returns a {@code BooleanIterator} that generates values while a condition is {@code true}.
     * The {@code hasNext} supplier is called at most once per element; its result is cached
     * until {@code nextBoolean()} produces an element. Once {@code hasNext} has returned {@code false} the
     * iterator is permanently exhausted: the condition is never re-evaluated, so the iterator does not
     * resume even if the state it inspects changes later.
     *
     * <p><b>When {@code supplier} throws:</b> the answer of {@code hasNext} is cached until {@code nextBoolean()} has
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
     * AtomicInteger counter = new AtomicInteger(0);
     * BooleanIterator iter = BooleanIterator.generate(
     *     () -> counter.get() < 5,
     *     () -> counter.incrementAndGet() % 2 == 0
     * );
     * // Generates 5 boolean values based on even/odd counter
     * }</pre>
     *
     * <p><b>API Note:</b> unlike the other primitive siblings, both parameters here have the same type
     * ({@code BooleanSupplier}), because the value supplier for {@code boolean} is a {@code BooleanSupplier}
     * too. Transposing the two arguments therefore compiles silently and produces a wrong iterator - the
     * <i>first</i> argument is always the continuation condition, the <i>second</i> always produces the
     * values.</p>
     *
     * @param hasNext the {@link BooleanSupplier} that determines if there are more elements; it is
     *                <i>not</i> the value supplier
     * @param supplier the supplier function to generate boolean values
     * @return a conditional {@code BooleanIterator}
     * @throws IllegalArgumentException if any of {@code hasNext}, {@code supplier} is {@code null}.
     */
    public static BooleanIterator generate(final BooleanSupplier hasNext, final BooleanSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ConditionalGeneratorIterator extends BooleanIterator {
            private BooleanSupplier hasNextSupplier;
            private BooleanSupplier valueSupplier;
            private boolean hasNextCached = false;
            private boolean hasNextValue = false;

            ConditionalGeneratorIterator(final BooleanSupplier hasNextSupplier, final BooleanSupplier valueSupplier) {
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
            public boolean nextBoolean() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Clear the cached condition only after the value supplier succeeds so a transient failure
                // does not discard an already-approved element slot or re-invoke a stateful hasNext supplier.
                final boolean val = valueSupplier.getAsBoolean();
                hasNextCached = false;
                return val;
            }
        }

        return new ConditionalGeneratorIterator(hasNext, supplier);
    }

    /**
     * Returns the next boolean value in the iteration as a boxed Boolean.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter = BooleanIterator.of(true, false);
     * Boolean boxed = iter.next();             // returns true (boxed) — avoid this
     * boolean primitive = iter.nextBoolean();  // returns false — prefer this
     * }</pre>
     *
     * @return the next boolean value as a boxed {@link Boolean} object
     * @throws NoSuchElementException if the iteration has no more elements
     * @deprecated use {@link #nextBoolean()} instead to avoid boxing overhead
     */
    @Deprecated
    @Override
    public Boolean next() throws NoSuchElementException {
        return nextBoolean();
    }

    /**
     * Returns the next boolean value in the iteration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter = BooleanIterator.of(true, false);
     * boolean first = iter.nextBoolean();   // returns true
     * boolean second = iter.nextBoolean();  // returns false
     * }</pre>
     *
     * @return the next boolean value
     * @throws NoSuchElementException if the iteration has no more elements
     */
    public abstract boolean nextBoolean() throws NoSuchElementException;

    /**
     * Returns a new {@code BooleanIterator} that skips the first {@code n} elements.
     * Skipping is performed lazily on the first traversal operation of the returned iterator.
     * If {@code n} is greater than the number of remaining elements, all elements are skipped.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter = BooleanIterator.of(true, false, true, false);
     * BooleanIterator skipped = iter.skip(2);
     * boolean value = skipped.nextBoolean();   // returns true (third element)
     * }</pre>
     *
     * @param n the number of elements to skip; must be non-negative
     * @return this iterator unchanged if {@code n == 0} or this iterator is {@link #EMPTY}, otherwise a new {@code BooleanIterator}
     *         with the first {@code n} elements skipped
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public BooleanIterator skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0 || this == EMPTY) {
            return this;
        }

        final BooleanIterator iter = this;

        return new BooleanIterator() {
            private long remaining = n;

            private boolean skipRemaining() {
                while (remaining > 0) {
                    if (!iter.hasNext()) {
                        // Latch the skip once the source runs out (as r148 did): a source that reports more
                        // elements later is not skipped again. Progress made before a throwing next() is kept.
                        remaining = 0;
                        return false;
                    }

                    iter.nextBoolean();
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
            public boolean nextBoolean() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.nextBoolean();
            }

            @Override
            public boolean[] toArray() {
                if (!skipRemaining()) {
                    return N.EMPTY_BOOLEAN_ARRAY;
                }

                return iter.toArray();
            }

            @Override
            public BooleanList toList() {
                if (!skipRemaining()) {
                    return new BooleanList();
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
            public <E extends Exception> void foreachRemaining(final Throwables.BooleanConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                if (skipRemaining()) {
                    iter.foreachRemaining(action);
                }
            }

            @Override
            public <E extends Exception> void foreachIndexed(final Throwables.IntBooleanConsumer<E> action)
                    throws IllegalArgumentException, IllegalStateException, E {
                N.checkArgNotNull(action, cs.action);

                if (skipRemaining()) {
                    iter.foreachIndexed(action);
                }
            }
        };
    }

    /**
     * Returns a new {@code BooleanIterator} that will iterate over at most {@code count} elements.
     * If {@code count} is 0, an empty iterator is returned. If {@code count} exceeds the number
     * of remaining elements, all remaining elements are included.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter = BooleanIterator.of(true, false, true, false);
     * BooleanIterator limited = iter.limit(2);
     * // Will only return the first two elements: true, false
     * }</pre>
     *
     * @param count the maximum number of elements to return; must be non-negative
     * @return {@link #EMPTY} if {@code count == 0} or this iterator is {@link #EMPTY}, otherwise a new {@code BooleanIterator}
     *         limited to at most {@code count} elements
     * @throws IllegalArgumentException if {@code count} is negative.
     */
    public BooleanIterator limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        if (count == 0 || this == EMPTY) {
            return BooleanIterator.EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class LimitIterator extends BooleanIterator {
            private BooleanIterator iter;
            private long cnt;

            LimitIterator(final BooleanIterator iter, final long cnt) {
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
            public boolean nextBoolean() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final boolean result = iter.nextBoolean();
                if (--cnt == 0) {
                    iter = null;
                }
                return result;
            }
        }

        return new LimitIterator(this, count);
    }

    /**
     * Returns a new {@code BooleanIterator} containing only elements that satisfy the given predicate.
     * Elements that do not match the predicate are skipped.
     *
     * <p>Exhaustion is latched: once {@code hasNext()} of the returned iterator has returned {@code false},
     * it stays exhausted and this iterator is not polled again, even if this iterator would later yield
     * more elements (for example a wrapped queue-backed iterator that is refilled after it ran dry).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter = BooleanIterator.of(true, false, true, false);
     * BooleanIterator filtered = iter.filter(b -> b);
     * // Will only return true values
     * }</pre>
     *
     * @param predicate the predicate to test each element
     * @return {@link #EMPTY} if this iterator is {@link #EMPTY}, otherwise a new {@code BooleanIterator} containing only elements that satisfy the predicate
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public BooleanIterator filter(final BooleanPredicate predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (this == EMPTY) {
            return EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class FilterIterator extends BooleanIterator {
            private BooleanIterator iter;
            private BooleanPredicate pred;
            private boolean hasNext = false;
            private boolean exhausted = false;
            private boolean next = false;

            FilterIterator(final BooleanIterator iter, final BooleanPredicate pred) {
                this.iter = iter;
                this.pred = pred;
            }

            @Override
            public boolean hasNext() {
                if (!hasNext && !exhausted) {
                    while (iter.hasNext()) {
                        next = iter.nextBoolean();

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
            public boolean nextBoolean() throws NoSuchElementException {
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
     * Converts the remaining elements to a boolean array.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty ({@code hasNext()} returns {@code false}). If the iterator is already empty,
     * returns an empty array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] array = BooleanIterator.of(true, false, true).toArray();
     * // array = [true, false, true]
     *
     * // Empty iterator returns empty array
     * boolean[] empty = BooleanIterator.empty().toArray();   // empty.length == 0
     * }</pre>
     *
     * @return a {@code boolean} array containing all remaining elements; an empty array if there are none
     */
    @SuppressWarnings("deprecation")
    public boolean[] toArray() {
        return toList().trimToSize().internalArray();
    }

    /**
     * Converts the remaining elements to a {@link BooleanList}.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty ({@code hasNext()} returns {@code false}). If the iterator is already empty,
     * returns an empty {@link BooleanList}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanIterator.of(true, false, true).toList();
     * // list contains [true, false, true]
     *
     * // Empty iterator returns empty list
     * BooleanList empty = BooleanIterator.empty().toList();   // empty.size() == 0
     * }</pre>
     *
     * @return a {@link BooleanList} containing all remaining elements; an empty list if there are none
     */
    public BooleanList toList() {
        final BooleanList list = new BooleanList();

        while (hasNext()) {
            list.add(nextBoolean());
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
     * BooleanIterator iter = BooleanIterator.of(true, false, true);
     * iter.nextBoolean();              // skips first element
     * long remaining = iter.count();   // 2
     * }</pre>
     *
     * @return the number of remaining elements; {@code 0} if the iterator is already exhausted
     */
    @Beta
    @Override
    public long count() {
        long count = 0;

        while (hasNext()) {
            nextBoolean();
            count++;
        }

        return count;
    }

    /**
     * Converts this iterator to a boxed {@link Stream}{@code <Boolean>}.
     * Note: unlike the primitive-specific iterator types, {@code BooleanIterator} does not
     * have a corresponding primitive stream type, so this method returns a boxed stream.
     *
     * <p>The stream shares this iterator's traversal position and consumes elements as needed.
     * Operations that consume all remaining elements exhaust this iterator; short-circuiting
     * operations may leave elements unconsumed. Do not access this iterator independently
     * while the stream is consuming it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter = BooleanIterator.of(true, false, true);
     * long trueCount = iter.stream()
     *     .filter(b -> b)
     *     .count();   // returns 2
     * }</pre>
     *
     * @return a {@link Stream}{@code <Boolean>} backed by this iterator
     */
    public Stream<Boolean> stream() {
        return Stream.of(this);
    }

    /**
     * Returns an iterator that pairs each remaining element with its zero-based index.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter = BooleanIterator.of(true, false);
     * ObjIterator<IndexedBoolean> indexed = iter.indexed();
     * // Produces: [0]=true, [1]=false
     * }</pre>
     *
     * @return an {@link ObjIterator} of {@link IndexedBoolean} elements with indices starting at 0
     */
    @Beta
    public ObjIterator<IndexedBoolean> indexed() {
        return indexed(0);
    }

    /**
     * Returns an iterator that pairs each remaining element with its index,
     * with indices starting from the specified {@code startIndex}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter = BooleanIterator.of(true, false);
     * ObjIterator<IndexedBoolean> indexed = iter.indexed(10);
     * // Produces: [10]=true, [11]=false
     * }</pre>
     *
     * <p>The returned iterator throws {@link ArithmeticException} when traversal would assign an index greater than {@link Long#MAX_VALUE}.</p>
     *
     * @param startIndex the starting index value; must be non-negative
     * @return an {@link ObjIterator} of {@link IndexedBoolean} elements with indices starting at {@code startIndex}
     * @throws IllegalArgumentException if {@code startIndex} is negative.
     */
    @Beta
    public ObjIterator<IndexedBoolean> indexed(final long startIndex) throws IllegalArgumentException {
        N.checkArgNotNegative(startIndex, cs.startIndex);

        if (this == EMPTY) {
            return ObjIterator.empty();
        }

        final BooleanIterator iter = this;

        return new ObjIterator<>() {
            private long idx = startIndex;
            private boolean indexOverflow;

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            /**
             * {@inheritDoc}
             * @throws ArithmeticException if an element remains after index {@link Long#MAX_VALUE} has already been assigned
             * @throws NoSuchElementException if the source iterator has no remaining element
             */
            @Override
            public IndexedBoolean next() throws ArithmeticException, NoSuchElementException {
                if (indexOverflow) {
                    if (iter.hasNext()) {
                        throw new ArithmeticException("long overflow");
                    }

                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final boolean value = iter.nextBoolean();
                final long currentIndex = idx;

                if (idx == Long.MAX_VALUE) {
                    indexOverflow = true;
                } else {
                    idx++;
                }

                return IndexedBoolean.of(value, currentIndex);
            }
        };
    }

    /**
     * Performs the given action for each remaining element, boxing each {@code boolean} to a {@link Boolean}.
     * This method is deprecated because it causes boxing overhead.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter = BooleanIterator.of(true, false, true);
     * iter.forEachRemaining(value -> System.out.println(value));   // Boxes each boolean — avoid this
     * }</pre>
     *
     * @param action the action to be performed for each element
     * @throws NullPointerException if {@code action} is {@code null}, as specified by {@link java.util.Iterator#forEachRemaining(java.util.function.Consumer)}.
     * @deprecated use {@link #foreachRemaining(Throwables.BooleanConsumer)} instead to avoid boxing overhead
     */
    @Deprecated
    @Override
    public void forEachRemaining(final java.util.function.Consumer<? super Boolean> action) throws NullPointerException {
        N.requireNonNull(action, cs.action);

        super.forEachRemaining(action);
    }

    /**
     * Performs the given action for each remaining element without boxing overhead.
     * This method consumes the iterator; after it returns, {@code hasNext()} will return {@code false}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter = BooleanIterator.of(true, false, true);
     * iter.foreachRemaining(System.out::println);
     * // Prints each boolean value
     * }</pre>
     *
     * @param <E> the type of exception that the action may throw
     * @param action the action to be performed for each element
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     */
    public <E extends Exception> void foreachRemaining(final Throwables.BooleanConsumer<E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);//NOSONAR

        while (hasNext()) {
            action.accept(nextBoolean());
        }
    }

    /**
     * Performs the given action for each remaining element along with its zero-based index.
     * This method consumes the iterator; after it returns, {@code hasNext()} will return {@code false}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter = BooleanIterator.of(true, false, true);
     * iter.foreachIndexed((index, value) ->
     *     System.out.println("Index " + index + ": " + value));
     * }</pre>
     *
     * @param <E> the type of exception that the action may throw
     * @param action the action to be performed for each (index, value) pair
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws IllegalStateException if elements remain after the zero-based index has reached
     *         {@link Integer#MAX_VALUE}, i.e. the index would overflow
     * @throws E if {@code action} throws while processing a remaining element and its index
     */
    public <E extends Exception> void foreachIndexed(final Throwables.IntBooleanConsumer<E> action) throws IllegalArgumentException, IllegalStateException, E {
        N.checkArgNotNull(action, cs.action);

        int idx = 0;

        while (hasNext()) {
            if (idx < 0) {
                throw new IllegalStateException("Index overflow: iterator has more than Integer.MAX_VALUE elements");
            }

            action.accept(idx, nextBoolean());

            idx++;
        }
    }
}
