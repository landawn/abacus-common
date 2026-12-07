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
import java.util.function.DoublePredicate;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.stream.DoubleStream;

/**
 * A specialized iterator for primitive double values. Factory-created iterators do not support element removal
 * ({@link #remove()} throws {@link UnsupportedOperationException}); subclasses may override that method.
 * This class provides efficient iteration over double values without boxing overhead.
 *
 * <p>DoubleIterator is particularly useful when working with large collections of primitive
 * double values where performance is critical. It provides various utility methods for
 * transforming, filtering, and processing double values.</p>
 *
 * <p>The iterator is stateful and is consumed as values
 * are read. Transformation methods return wrappers over this same source iterator; consuming a
 * wrapper also advances the source.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create iterator from array
 * double[] values = {1.5, 2.5, 3.5, 4.5};
 * DoubleIterator iter = DoubleIterator.of(values);
 *
 * // Iterate through values
 * while (iter.hasNext()) {
 *     double value = iter.nextDouble();
 *     System.out.println(value);
 * }
 *
 * // Use with filtering
 * DoubleIterator filtered = DoubleIterator.of(values)
 *     .filter(d -> d > 2.0);
 *
 * // Convert to stream
 * DoubleStream stream = DoubleIterator.of(values).stream();
 * }</pre>
 *
 * @see ObjIterator
 * @see BiIterator
 * @see TriIterator
 * @see com.landawn.abacus.util.Iterators
 * @see com.landawn.abacus.util.Enumerations
 */
@SuppressWarnings("java:S6548")
public abstract class DoubleIterator extends ImmutableIterator<Double> {

    /**
     * Constructs a new {@code DoubleIterator}.
     * Intended for use by subclasses only.
     */
    protected DoubleIterator() {
    }

    /**
     * A singleton empty {@code DoubleIterator} instance that contains no elements.
     * This iterator's {@code hasNext()} always returns {@code false}, and {@code nextDouble()}
     * always throws {@link NoSuchElementException}.
     *
     * @see #empty()
     */
    public static final DoubleIterator EMPTY = new DoubleIterator() {
        @Override
        public boolean hasNext() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if this iterator has no remaining element
         */
        @Override
        public double nextDouble() throws NoSuchElementException {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        @Override
        public double[] toArray() {
            return N.EMPTY_DOUBLE_ARRAY;
        }

        @Override
        public long count() {
            return 0;
        }
    };

    /**
     * Returns an empty {@code DoubleIterator} with no elements.
     *
     * <p>The returned iterator's {@code hasNext()} will always return {@code false},
     * and calling {@code nextDouble()} will always throw a {@code NoSuchElementException}.</p>
     *
     * <p>This method always returns the same singleton instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iter = DoubleIterator.empty();
     * System.out.println(iter.hasNext());   // returns false
     * }</pre>
     *
     * @return an empty {@code DoubleIterator}
     */
    @SuppressWarnings("SameReturnValue")
    public static DoubleIterator empty() {//NOSONAR
        return EMPTY;
    }

    /**
     * Creates a {@code DoubleIterator} from the specified double array.
     *
     * <p>If the array is {@code null} or empty, returns an empty iterator.
     * The iterator will iterate over all elements in the array from start to end. A non-empty
     * iterator reads values directly from the supplied array; changes made to an element before
     * that element is consumed are visible to the iteration.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] values = {1.1, 2.2, 3.3};
     * DoubleIterator iter = DoubleIterator.of(values);
     * }</pre>
     *
     * @param a the double array (may be {@code null})
     * @return a new {@code DoubleIterator} over the array elements, or an empty iterator if the array is {@code null} or empty
     */
    public static DoubleIterator of(final double... a) {
        return N.isEmpty(a) ? EMPTY : of(a, 0, a.length);
    }

    /**
     * Creates a {@code DoubleIterator} from a subsequence of the specified double array.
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
     * double[] values = {1.0, 2.0, 3.0, 4.0, 5.0};
     * DoubleIterator iter = DoubleIterator.of(values, 1, 4);   // iterates over 2.0, 3.0, 4.0
     * }</pre>
     *
     * @param a the double array (may be {@code null})
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return a new {@code DoubleIterator} over the specified range, or an empty iterator if
     *         the array is {@code null} or {@code fromIndex == toIndex}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > (a == null ? 0 : a.length)},
     *         or {@code fromIndex > toIndex}
     */
    public static DoubleIterator of(final double[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (a == null || fromIndex == toIndex) {
            return EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ArrayIterator extends DoubleIterator {
            private double[] arr;
            private int cursor;
            private final int endIndex;

            ArrayIterator(final double[] arr, final int startIndex, final int endIndex) {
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
            public double nextDouble() throws NoSuchElementException {
                if (cursor >= endIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final double result = arr[cursor++];
                if (cursor >= endIndex) {
                    arr = null;
                }
                return result;
            }

            @Override
            public DoubleIterator skip(final long n) throws IllegalArgumentException {
                N.checkArgNotNegative(n, cs.n);

                if (n == 0) {
                    return this;
                }

                final ArrayIterator parent = this;

                return new DoubleIterator() {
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
                    public double nextDouble() throws NoSuchElementException {
                        skipRemaining();
                        return parent.nextDouble();
                    }

                    @Override
                    public double[] toArray() {
                        skipRemaining();
                        return parent.toArray();
                    }

                    @Override
                    public DoubleList toList() {
                        skipRemaining();
                        return parent.toList();
                    }

                    @Override
                    public long count() {
                        skipRemaining();
                        return parent.count();
                    }

                    @Override
                    public <E extends Exception> void foreachRemaining(final Throwables.DoubleConsumer<E> action) throws IllegalArgumentException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachRemaining(action);
                    }

                    @Override
                    public <E extends Exception> void foreachIndexed(final Throwables.IntDoubleConsumer<E> action)
                            throws IllegalArgumentException, IllegalStateException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachIndexed(action);
                    }
                };
            }

            @Override
            public double[] toArray() {
                if (cursor >= endIndex) {
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                final double[] ret = N.copyOfRange(arr, cursor, endIndex);
                cursor = endIndex;
                arr = null;
                return ret;
            }

            @Override
            public DoubleList toList() {
                if (cursor >= endIndex) {
                    return new DoubleList();
                }

                final DoubleList ret = DoubleList.of(N.copyOfRange(arr, cursor, endIndex));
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
     * Creates a {@code DoubleIterator} that is initialized lazily using the provided {@link Supplier}.
     * The supplier is invoked at most once, on the first traversal operation (such as {@code hasNext()},
     * {@code nextDouble()}, {@code toArray()}, {@code toList()}, or {@code count()}) of the returned iterator.
     * The supplier must not return {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iter = DoubleIterator.defer(() -> {
     *     // Expensive initialization
     *     double[] data = loadLargeDataset();
     *     return DoubleIterator.of(data);
     * });
     * }</pre>
     *
     * <p>The returned iterator initializes its source on its first traversal operation. Its access methods
     * throw {@link IllegalStateException} if the supplier returns {@code null} or recursively accesses this
     * iterator during initialization. Initialization exceptions and
     * errors, including a checked exception the supplier throws without declaring it, are cached and rethrown as
     * they are on every later access, even if the supplier catches a recursive-access failure.</p>
     *
     * <p>The supplier must return a valid source distinct from this deferred iterator and must not create
     * a cycle through other delegating iterators. Returning this iterator directly throws a cached
     * {@link IllegalStateException}; indirect delegation cycles are not detected.</p>
     *
     * @param iteratorSupplier a {@link Supplier} that provides the {@code DoubleIterator} when needed
     * @return a lazily initialized {@code DoubleIterator}
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}.
     */
    public static DoubleIterator defer(final Supplier<? extends DoubleIterator> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        // Capture only this clearable holder, not the factory itself in a synthetic final field.
        final Holder<Supplier<? extends DoubleIterator>> supplierHolder = Holder.of(iteratorSupplier);

        return new DoubleIterator() {
            private DoubleIterator iter = null;
            private volatile boolean isInitialized = false;
            private boolean isInitializing = false;
            private Throwable initializationFailure = null;

            @Override
            public boolean hasNext() {
                init();

                return iter.hasNext();
            }

            @Override
            public double nextDouble() {
                init();

                return iter.nextDouble();
            }

            @Override
            public double[] toArray() {
                init();

                return iter.toArray();
            }

            @Override
            public DoubleList toList() {
                init();

                return iter.toList();
            }

            @Override
            public long count() {
                init();

                return iter.count();
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.DoubleConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                init();
                iter.foreachRemaining(action);
            }

            @Override
            public <E extends Exception> void foreachIndexed(final Throwables.IntDoubleConsumer<E> action)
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
                    throw DoubleIterator.<RuntimeException> rethrowDeferredFailure(initializationFailure);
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
     * Creates an infinite {@code DoubleIterator} that generates values using the provided supplier.
     * The iterator's {@code hasNext()} always returns {@code true}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate random doubles infinitely
     * DoubleIterator randomIter = DoubleIterator.generate(Math::random);
     *
     * // Must use limit() to avoid infinite iteration
     * randomIter.limit(5).foreachRemaining(System.out::println);
     * }</pre>
     *
     * @param supplier the {@link DoubleSupplier} that generates values
     * @return an infinite {@code DoubleIterator} whose {@code hasNext()} always returns {@code true}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    public static DoubleIterator generate(final DoubleSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        return new DoubleIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public double nextDouble() {
                return supplier.getAsDouble();
            }
        };
    }

    /**
     * Creates a {@code DoubleIterator} that generates values while the {@code hasNext} condition
     * returns {@code true}. The {@code hasNext} supplier is called at most once per element;
     * its result is cached until {@code nextDouble()} produces an element. Once {@code hasNext} has returned
     * {@code false} the iterator is permanently exhausted: the condition is never re-evaluated, so the
     * iterator does not resume even if the state it inspects changes later.
     *
     * <p><b>When {@code supplier} throws:</b> the answer of {@code hasNext} is cached until {@code nextDouble()} has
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
     * DoubleIterator iter = DoubleIterator.generate(
     *     () -> count[0] < 10,
     *     () -> count[0]++ * 1.5
     * );
     * }</pre>
     *
     * @param hasNext the {@link BooleanSupplier} that determines if more elements exist
     * @param supplier the {@link DoubleSupplier} that generates values
     * @return a conditional {@code DoubleIterator}
     * @throws IllegalArgumentException if any of {@code hasNext}, {@code supplier} is {@code null}.
     */
    public static DoubleIterator generate(final BooleanSupplier hasNext, final DoubleSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ConditionalGeneratorIterator extends DoubleIterator {
            private BooleanSupplier hasNextSupplier;
            private DoubleSupplier valueSupplier;
            private boolean hasNextCached = false;
            private boolean hasNextValue = false;

            ConditionalGeneratorIterator(final BooleanSupplier hasNextSupplier, final DoubleSupplier valueSupplier) {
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
            public double nextDouble() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Clear the cached flag only after the supplier produces a value, so a transient failure
                // from supplier.getAsDouble() does not force a stateful hasNext predicate to run twice.
                // (It used to be cleared first, which discarded the approved slot when the supplier threw.)
                final double val = valueSupplier.getAsDouble();
                hasNextCached = false;
                return val;
            }
        }

        return new ConditionalGeneratorIterator(hasNext, supplier);
    }

    /**
     * Returns the next element as a boxed {@link Double}.
     * This method is deprecated; use {@link #nextDouble()} instead for better performance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iter = DoubleIterator.of(1.0, 2.0);
     * Double boxed = iter.next();            // returns 1.0 (boxed) — avoid this
     * double primitive = iter.nextDouble();  // returns 2.0 — prefer this
     * }</pre>
     *
     * @return the next double value as a {@code Double} object
     * @throws NoSuchElementException if the iteration has no more elements
     * @deprecated use {@link #nextDouble()} instead to avoid boxing overhead
     */
    @Deprecated
    @Override
    public Double next() throws NoSuchElementException {
        return nextDouble();
    }

    /**
     * Returns the next double value in the iteration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iter = DoubleIterator.of(1.0, 2.0, 3.0);
     * double first = iter.nextDouble();   // returns 1.0
     * double second = iter.nextDouble();  // returns 2.0
     * }</pre>
     *
     * @return the next double value
     * @throws NoSuchElementException if the iteration has no more elements
     */
    public abstract double nextDouble() throws NoSuchElementException;

    /**
     * Returns a new {@code DoubleIterator} that skips the first {@code n} elements.
     * If {@code n} is greater than the number of remaining elements, all elements are skipped.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] values = {1.0, 2.0, 3.0, 4.0, 5.0};
     * DoubleIterator iter = DoubleIterator.of(values).skip(2);
     * // iter will start from 3.0
     * }</pre>
     *
     * @param n the number of elements to skip; must be non-negative
     * @return this iterator unchanged if {@code n == 0} or this iterator is {@link #EMPTY}, otherwise a new {@code DoubleIterator}
     *         with the first {@code n} elements skipped
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public DoubleIterator skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0 || this == EMPTY) {
            return this;
        }

        final DoubleIterator iter = this;

        return new DoubleIterator() {
            private long remaining = n;

            private boolean skipRemaining() {
                while (remaining > 0) {
                    if (!iter.hasNext()) {
                        // Latch the skip once the source runs out (as r148 did): a source that reports more
                        // elements later is not skipped again. Progress made before a throwing next() is kept.
                        remaining = 0;
                        return false;
                    }

                    iter.nextDouble();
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
            public double nextDouble() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.nextDouble();
            }

            @Override
            public double[] toArray() {
                if (!skipRemaining()) {
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                return iter.toArray();
            }

            @Override
            public DoubleList toList() {
                if (!skipRemaining()) {
                    return new DoubleList();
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
            public <E extends Exception> void foreachRemaining(final Throwables.DoubleConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                if (skipRemaining()) {
                    iter.foreachRemaining(action);
                }
            }

            @Override
            public <E extends Exception> void foreachIndexed(final Throwables.IntDoubleConsumer<E> action)
                    throws IllegalArgumentException, IllegalStateException, E {
                N.checkArgNotNull(action, cs.action);

                if (skipRemaining()) {
                    iter.foreachIndexed(action);
                }
            }
        };
    }

    /**
     * Returns a new {@code DoubleIterator} that will iterate over at most {@code count} elements.
     * If {@code count} is 0, an empty iterator is returned. If {@code count} exceeds the number
     * of remaining elements, all remaining elements are included.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] values = {1.0, 2.0, 3.0, 4.0, 5.0};
     * DoubleIterator iter = DoubleIterator.of(values).limit(3);
     * // iter will only return 1.0, 2.0, 3.0
     * }</pre>
     *
     * @param count the maximum number of elements to iterate; must be non-negative
     * @return {@link #EMPTY} if {@code count == 0} or this iterator is {@link #EMPTY}, otherwise a new {@code DoubleIterator}
     *         limited to at most {@code count} elements
     * @throws IllegalArgumentException if {@code count} is negative.
     */
    public DoubleIterator limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        if (count == 0 || this == EMPTY) {
            return DoubleIterator.EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class LimitIterator extends DoubleIterator {
            private DoubleIterator iter;
            private long cnt;

            LimitIterator(final DoubleIterator iter, final long cnt) {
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
            public double nextDouble() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final double result = iter.nextDouble();
                if (--cnt == 0) {
                    iter = null;
                }
                return result;
            }
        }

        return new LimitIterator(this, count);
    }

    /**
     * Returns a new {@code DoubleIterator} that only includes elements satisfying the given predicate.
     * Elements that do not match the predicate are skipped.
     *
     * <p>Exhaustion is latched: once {@code hasNext()} of the returned iterator has returned {@code false},
     * it stays exhausted and this iterator is not polled again, even if this iterator would later yield
     * more elements (for example a wrapped queue-backed iterator that is refilled after it ran dry).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] values = {1.5, 2.5, 3.5, 4.5};
     * DoubleIterator iter = DoubleIterator.of(values)
     *     .filter(d -> d > 2.5);
     * // iter will only return 3.5, 4.5
     * }</pre>
     *
     * @param predicate the predicate to test each element
     * @return {@link #EMPTY} if this iterator is {@link #EMPTY}, otherwise a new {@code DoubleIterator} containing only elements that satisfy the predicate
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public DoubleIterator filter(final DoublePredicate predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (this == EMPTY) {
            return EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class FilterIterator extends DoubleIterator {
            private DoubleIterator iter;
            private DoublePredicate pred;
            private boolean hasNextValue = false;
            private boolean exhausted = false;
            private double next = 0;

            FilterIterator(final DoubleIterator iter, final DoublePredicate pred) {
                this.iter = iter;
                this.pred = pred;
            }

            @Override
            public boolean hasNext() {
                if (!hasNextValue && !exhausted) {
                    while (iter.hasNext()) {
                        next = iter.nextDouble();

                        if (pred.test(next)) {
                            hasNextValue = true;
                            break;
                        }
                    }

                    // Latch exhaustion and release upstream references once the source runs dry.
                    if (!hasNextValue) {
                        exhausted = true;
                        iter = null;
                        pred = null;
                    }
                }

                return hasNextValue;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public double nextDouble() throws NoSuchElementException {
                if (!hasNextValue && !hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextValue = false;

                return next;
            }
        }

        return new FilterIterator(this, predicate);
    }

    /**
     * Converts the remaining elements to a {@code double} array.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty ({@code hasNext()} returns {@code false}). If the iterator is already
     * empty, returns an empty array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] array = DoubleIterator.of(1.0, 2.0, 3.0, 4.0, 5.0).toArray();
     * // array = [1.0, 2.0, 3.0, 4.0, 5.0]
     *
     * // Empty iterator returns empty array
     * double[] empty = DoubleIterator.empty().toArray();   // empty.length == 0
     * }</pre>
     *
     * @return a {@code double} array containing all remaining elements; an empty array if there are none
     */
    @SuppressWarnings("deprecation")
    public double[] toArray() {
        return toList().trimToSize().internalArray();
    }

    /**
     * Converts the remaining elements to a {@link DoubleList}.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty ({@code hasNext()} returns {@code false}). If the iterator is already
     * empty, returns an empty {@link DoubleList}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleIterator.of(1.0, 2.0, 3.0, 4.0, 5.0).toList();
     * // list contains [1.0, 2.0, 3.0, 4.0, 5.0]
     *
     * // Empty iterator returns empty list
     * DoubleList empty = DoubleIterator.empty().toList();   // empty.size() == 0
     * }</pre>
     *
     * @return a {@link DoubleList} containing all remaining elements; an empty list if there are none
     */
    public DoubleList toList() {
        final DoubleList list = new DoubleList();

        while (hasNext()) {
            list.add(nextDouble());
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
     * DoubleIterator iter = DoubleIterator.of(1.5, 2.5, 3.5);
     * iter.nextDouble();               // skips first element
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
            nextDouble();
            result++;
        }

        return result;
    }

    /**
     * Converts this iterator to a {@link DoubleStream}.
     *
     * <p>The stream shares this iterator's traversal position and consumes elements as needed.
     * Operations that consume all remaining elements exhaust this iterator; short-circuiting
     * operations may leave elements unconsumed. Do not access this iterator independently
     * while the stream is consuming it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double sum = DoubleIterator.of(1.5, 2.5, 3.5)
     *     .stream()
     *     .sum();
     * // sum is 7.5
     * }</pre>
     *
     * @return a {@link DoubleStream} backed by this iterator
     */
    public DoubleStream stream() {
        return DoubleStream.of(this);
    }

    /**
     * Returns an iterator that pairs each remaining element with its zero-based index.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator.of(10.5, 20.5, 30.5)
     *     .indexed()
     *     .foreachRemaining(indexed ->
     *         System.out.println("Index: " + indexed.index() + ", Value: " + indexed.value()));
     * }</pre>
     *
     * @return an {@link ObjIterator} of {@link IndexedDouble} objects with indices starting at 0
     */
    @Beta
    public ObjIterator<IndexedDouble> indexed() {
        return indexed(0);
    }

    /**
     * Returns an iterator that pairs each remaining element with its index,
     * with indices starting from the specified {@code startIndex}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator.of(10.5, 20.5, 30.5)
     *     .indexed(100)
     *     .foreachRemaining(indexed ->
     *         System.out.println("Index: " + indexed.index() + ", Value: " + indexed.value()));
     * // Prints indices 100, 101, 102 with corresponding values
     * }</pre>
     *
     * <p>The returned iterator throws {@link ArithmeticException} when traversal would assign an index greater than {@link Long#MAX_VALUE}.</p>
     *
     * @param startIndex the starting index value; must be non-negative
     * @return an {@link ObjIterator} of {@link IndexedDouble} objects with indices starting at {@code startIndex}
     * @throws IllegalArgumentException if {@code startIndex} is negative.
     */
    @Beta
    public ObjIterator<IndexedDouble> indexed(final long startIndex) throws IllegalArgumentException {
        N.checkArgNotNegative(startIndex, cs.startIndex);

        if (this == EMPTY) {
            return ObjIterator.empty();
        }

        final DoubleIterator iter = this;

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
            public IndexedDouble next() throws ArithmeticException, NoSuchElementException {
                if (indexOverflow) {
                    if (iter.hasNext()) {
                        throw new ArithmeticException("long overflow");
                    }

                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final double value = iter.nextDouble();
                final long currentIndex = idx;

                if (idx == Long.MAX_VALUE) {
                    indexOverflow = true;
                } else {
                    idx++;
                }

                return IndexedDouble.of(value, currentIndex);
            }
        };
    }

    /**
     * Performs the given action for each remaining element, boxing each {@code double} to a {@link Double}.
     * This method is deprecated; use {@link #foreachRemaining(Throwables.DoubleConsumer)} instead
     * to avoid boxing overhead.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iter = DoubleIterator.of(1.0, 2.0, 3.0);
     * iter.forEachRemaining(value -> System.out.println(value));   // Boxes each double — avoid this
     * }</pre>
     *
     * @param action the action to perform on each element
     * @throws NullPointerException if {@code action} is {@code null}, as specified by {@link java.util.Iterator#forEachRemaining(java.util.function.Consumer)}.
     * @deprecated use {@link #foreachRemaining(Throwables.DoubleConsumer)} instead to avoid boxing overhead
     */
    @Deprecated
    @Override
    public void forEachRemaining(final java.util.function.Consumer<? super Double> action) throws NullPointerException {
        N.requireNonNull(action, cs.action);

        super.forEachRemaining(action);
    }

    /**
     * Performs the given action for each remaining {@code double} element without boxing overhead.
     * This method consumes the iterator; after it returns, {@code hasNext()} will return {@code false}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator.of(1.5, 2.5, 3.5)
     *     .foreachRemaining(d -> System.out.println(d * 2));
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each element
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     */
    public <E extends Exception> void foreachRemaining(final Throwables.DoubleConsumer<E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);//NOSONAR

        while (hasNext()) {
            action.accept(nextDouble());
        }
    }

    /**
     * Performs the given action for each remaining element along with its zero-based index.
     * This method consumes the iterator; after it returns, {@code hasNext()} will return {@code false}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator.of(10.5, 20.5, 30.5)
     *     .foreachIndexed((index, value) ->
     *         System.out.println("Position " + index + ": " + value));
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each (index, value) pair
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws IllegalStateException if elements remain after the zero-based index has reached
     *         {@link Integer#MAX_VALUE}, i.e. the index would overflow
     * @throws E if {@code action} throws while processing a remaining element and its index
     */
    public <E extends Exception> void foreachIndexed(final Throwables.IntDoubleConsumer<E> action) throws IllegalArgumentException, IllegalStateException, E {
        N.checkArgNotNull(action, cs.action);

        int idx = 0;

        while (hasNext()) {
            if (idx < 0) {
                throw new IllegalStateException("Index overflow: iterator has more than Integer.MAX_VALUE elements");
            }

            action.accept(idx, nextDouble());

            idx++;
        }
    }
}
