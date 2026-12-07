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
import com.landawn.abacus.util.function.FloatPredicate;
import com.landawn.abacus.util.function.FloatSupplier;
import com.landawn.abacus.util.stream.FloatStream;

/**
 * A specialized iterator for primitive float values that avoids the overhead of boxing.
 * This abstract class provides a base implementation for iterating over float values
 * with additional functional operations like filtering, limiting, and skipping.
 *
 * <p>Factory-created iterators reject {@link #remove()} with
 * {@link UnsupportedOperationException}; subclasses may override that method. The iterator is stateful and is consumed as values are
 * read. Transformation methods return wrappers over this same source iterator; consuming a wrapper
 * also advances the source. Primitive-specific methods are provided to avoid autoboxing.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * FloatIterator iter = FloatIterator.of(1.0f, 2.5f, 3.7f, 4.2f);
 *
 * // Skip first element and take next two
 * FloatIterator filtered = iter.skip(1).limit(2);
 *
 * // Convert to array
 * float[] array = filtered.toArray();   // returns [2.5f, 3.7f]
 * }</pre>
 *
 * @see ObjIterator
 * @see BiIterator
 * @see TriIterator
 * @see com.landawn.abacus.util.Iterators
 * @see com.landawn.abacus.util.Enumerations
 */
@SuppressWarnings("java:S6548")
public abstract class FloatIterator extends ImmutableIterator<Float> {

    /**
     * Constructs a new {@code FloatIterator}.
     * Intended for use by subclasses only.
     */
    protected FloatIterator() {
    }

    /**
     * A singleton empty {@code FloatIterator} instance that contains no elements.
     * This iterator's {@code hasNext()} always returns {@code false}, and {@code nextFloat()}
     * always throws {@link NoSuchElementException}.
     *
     * @see #empty()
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
     * Returns an empty {@code FloatIterator} with no elements.
     *
     * <p>The returned iterator's {@code hasNext()} will always return {@code false},
     * and calling {@code nextFloat()} will always throw a {@code NoSuchElementException}.</p>
     *
     * <p>This method always returns the same singleton instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator empty = FloatIterator.empty();
     * empty.hasNext();   // returns false
     * }</pre>
     *
     * @return an empty {@code FloatIterator}
     */
    @SuppressWarnings("SameReturnValue")
    public static FloatIterator empty() { //NOSONAR
        return EMPTY;
    }

    /**
     * Creates a {@code FloatIterator} from the specified float array.
     *
     * <p>If the array is {@code null} or empty, returns an empty iterator.
     * The iterator will iterate over all elements in the array from start to end. A non-empty
     * iterator reads values directly from the supplied array; changes made to an element before
     * that element is consumed are visible to the iteration.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] values = {1.0f, 2.0f, 3.0f};
     * FloatIterator iter = FloatIterator.of(values);
     * while (iter.hasNext()) {
     *     System.out.println(iter.nextFloat());
     * }
     * }</pre>
     *
     * @param a the float array (may be {@code null})
     * @return a new {@code FloatIterator} over the array elements, or an empty iterator if the array is {@code null} or empty
     */
    public static FloatIterator of(final float... a) {
        return N.isEmpty(a) ? EMPTY : of(a, 0, a.length);
    }

    /**
     * Creates a {@code FloatIterator} from a subsequence of the specified float array.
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
     * float[] values = {1.0f, 2.0f, 3.0f, 4.0f, 5.0f};
     * FloatIterator iter = FloatIterator.of(values, 1, 4);
     * // Will iterate over: 2.0f, 3.0f, 4.0f
     * }</pre>
     *
     * @param a the float array (may be {@code null})
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return a new {@code FloatIterator} over the specified range, or an empty iterator if the array is {@code null} or {@code fromIndex == toIndex}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > (a == null ? 0 : a.length)}, or {@code fromIndex > toIndex}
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
            public FloatIterator skip(final long n) throws IllegalArgumentException {
                N.checkArgNotNegative(n, cs.n);

                if (n == 0) {
                    return this;
                }

                final ArrayIterator parent = this;

                return new FloatIterator() {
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
                    public float nextFloat() throws NoSuchElementException {
                        skipRemaining();
                        return parent.nextFloat();
                    }

                    @Override
                    public float[] toArray() {
                        skipRemaining();
                        return parent.toArray();
                    }

                    @Override
                    public FloatList toList() {
                        skipRemaining();
                        return parent.toList();
                    }

                    @Override
                    public long count() {
                        skipRemaining();
                        return parent.count();
                    }

                    @Override
                    public <E extends Exception> void foreachRemaining(final Throwables.FloatConsumer<E> action) throws IllegalArgumentException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachRemaining(action);
                    }

                    @Override
                    public <E extends Exception> void foreachIndexed(final Throwables.IntFloatConsumer<E> action)
                            throws IllegalArgumentException, IllegalStateException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachIndexed(action);
                    }
                };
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
     * Returns a {@code FloatIterator} whose underlying iterator is created lazily using the provided supplier.
     * The supplier is invoked at most once, on the first traversal operation (such as {@code hasNext()},
     * {@code nextFloat()}, {@code toArray()}, {@code toList()}, or {@code count()}) of the returned iterator.
     * The supplier must not return {@code null}.
     * This allows for deferred and potentially expensive initialization of the iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator lazy = FloatIterator.defer(() -> FloatIterator.of(1.5f, 2.5f, 3.5f));
     * // Iterator is not created until first use
     * if (lazy.hasNext()) {
     *     float value = lazy.nextFloat();
     * }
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
     * @param iteratorSupplier a supplier that provides the {@code FloatIterator} when first needed
     * @return a {@code FloatIterator} that is initialized on first use
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}.
     */
    public static FloatIterator defer(final Supplier<? extends FloatIterator> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        // Capture only this clearable holder, not the factory itself in a synthetic final field.
        final Holder<Supplier<? extends FloatIterator>> supplierHolder = Holder.of(iteratorSupplier);

        return new FloatIterator() {
            private FloatIterator iter = null;
            private volatile boolean isInitialized = false;
            private boolean isInitializing = false;
            private Throwable initializationFailure = null;

            @Override
            public boolean hasNext() {
                init();

                return iter.hasNext();
            }

            @Override
            public float nextFloat() {
                init();

                return iter.nextFloat();
            }

            @Override
            public float[] toArray() {
                init();

                return iter.toArray();
            }

            @Override
            public FloatList toList() {
                init();

                return iter.toList();
            }

            @Override
            public long count() {
                init();

                return iter.count();
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.FloatConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                init();
                iter.foreachRemaining(action);
            }

            @Override
            public <E extends Exception> void foreachIndexed(final Throwables.IntFloatConsumer<E> action)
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
                    throw FloatIterator.<RuntimeException> rethrowDeferredFailure(initializationFailure);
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
     * Returns an infinite {@code FloatIterator} that generates values using the provided supplier.
     * The supplier is called each time {@link #nextFloat()} is invoked.
     * The returned iterator's {@link #hasNext()} always returns {@code true}.
     * Use {@link #limit(long)} to bound the number of elements consumed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Random random = new Random();
     * FloatIterator randomFloats = FloatIterator.generate(() -> random.nextFloat());
     *
     * // Take first 5 random values
     * float[] fiveRandoms = randomFloats.limit(5).toArray();
     * }</pre>
     *
     * @param supplier the supplier function to generate float values
     * @return an infinite {@code FloatIterator} backed by the given supplier
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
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
     * Returns a {@code FloatIterator} that generates values while the {@code hasNext} condition
     * returns {@code true}. This allows for creating finite iterators with dynamic termination
     * conditions. {@link #nextFloat()} throws {@link NoSuchElementException} when {@code hasNext}
     * returns {@code false}.
     *
     * <p>The {@code hasNext} supplier is called at most once per element; its result is cached
     * until {@code nextFloat()} produces an element. Once {@code hasNext} has returned {@code false} the
     * iterator is permanently exhausted: the condition is never re-evaluated, so the iterator does not
     * resume even if the state it inspects changes later.</p>
     *
     * <p><b>When {@code supplier} throws:</b> the answer of {@code hasNext} is cached until {@code nextFloat()} has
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
     * FloatIterator limited = FloatIterator.generate(
     *     () -> counter[0] < 10,
     *     () -> counter[0]++ * 1.5f
     * );
     * // Generates: 0.0, 1.5, 3.0, 4.5, 6.0, 7.5, 9.0, 10.5, 12.0, 13.5
     * }</pre>
     *
     * @param hasNext a {@code BooleanSupplier} that determines if more elements are available
     * @param supplier the supplier function to generate float values
     * @return a {@code FloatIterator} that terminates when {@code hasNext} returns {@code false}
     * @throws IllegalArgumentException if any of {@code hasNext}, {@code supplier} is {@code null}.
     */
    public static FloatIterator generate(final BooleanSupplier hasNext, final FloatSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ConditionalGeneratorIterator extends FloatIterator {
            private BooleanSupplier hasNextSupplier;
            private FloatSupplier valueSupplier;
            private boolean hasNextCached = false;
            private boolean hasNextValue = false;

            ConditionalGeneratorIterator(final BooleanSupplier hasNextSupplier, final FloatSupplier valueSupplier) {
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
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Clear the cached flag only after the supplier produces a value, so a transient failure
                // from supplier.getAsFloat() does not force a stateful hasNext predicate to run twice.
                // (It used to be cleared first, which discarded the approved slot when the supplier threw.)
                final float val = valueSupplier.getAsFloat();
                hasNextCached = false;
                return val;
            }
        }

        return new ConditionalGeneratorIterator(hasNext, supplier);
    }

    /**
     * Returns the next element as a boxed {@link Float}.
     * This method provides compatibility with the {@code Iterator<Float>} interface but involves
     * autoboxing overhead. Prefer {@link #nextFloat()} which returns the primitive {@code float} directly.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f);
     * Float boxed = iter.next();           // returns 1.0f (boxed) — avoid this
     * float primitive = iter.nextFloat();  // returns 2.0f — prefer this
     * }</pre>
     *
     * @return the next element as a {@link Float} object
     * @throws NoSuchElementException if the iteration has no more elements
     * @deprecated use {@link #nextFloat()} instead to avoid boxing overhead
     */
    @Deprecated
    @Override
    public Float next() throws NoSuchElementException {
        return nextFloat();
    }

    /**
     * Returns the next float value in the iteration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * float first = iter.nextFloat();   // returns 1.0f
     * float second = iter.nextFloat();  // returns 2.0f
     * }</pre>
     *
     * @return the next float value
     * @throws NoSuchElementException if the iteration has no more elements
     */
    public abstract float nextFloat() throws NoSuchElementException;

    /**
     * Returns a new {@code FloatIterator} that skips the first {@code n} elements of this iterator.
     * If {@code n} is greater than the number of remaining elements, all elements are skipped
     * and the returned iterator will be empty.
     * The skipping is performed lazily when the returned iterator is first accessed.
     * If {@code n} is zero or this iterator is {@link #EMPTY}, this iterator is returned unchanged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f);
     * FloatIterator skipped = iter.skip(2);
     * // skipped will iterate over: 3.0f, 4.0f, 5.0f
     * }</pre>
     *
     * @param n the number of elements to skip; must be non-negative
     * @return this iterator unchanged if {@code n == 0} or this iterator is {@link #EMPTY}, otherwise a new {@code FloatIterator}
     *         with the first {@code n} elements skipped
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public FloatIterator skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0 || this == EMPTY) {
            return this;
        }

        final FloatIterator iter = this;

        return new FloatIterator() {
            private long remaining = n;

            private boolean skipRemaining() {
                while (remaining > 0) {
                    if (!iter.hasNext()) {
                        // Latch the skip once the source runs out (as r148 did): a source that reports more
                        // elements later is not skipped again. Progress made before a throwing next() is kept.
                        remaining = 0;
                        return false;
                    }

                    iter.nextFloat();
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
        };
    }

    /**
     * Returns a new {@code FloatIterator} that yields at most {@code count} elements from this iterator.
     * If the iterator contains fewer elements than {@code count}, all elements are included.
     * If {@code count} is zero, an empty iterator is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f);
     * FloatIterator limited = iter.limit(3);
     * // limited will iterate over: 1.0f, 2.0f, 3.0f
     * }</pre>
     *
     * @param count the maximum number of elements to iterate; must be non-negative
     * @return {@link #EMPTY} if {@code count == 0} or this iterator is {@link #EMPTY}, otherwise a new {@code FloatIterator}
     *         limited to at most {@code count} elements
     * @throws IllegalArgumentException if {@code count} is negative.
     */
    public FloatIterator limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        if (count == 0 || this == EMPTY) {
            return FloatIterator.EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class LimitIterator extends FloatIterator {
            private FloatIterator iter;
            private long cnt;

            LimitIterator(final FloatIterator iter, final long cnt) {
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
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final float result = iter.nextFloat();
                if (--cnt == 0) {
                    iter = null;
                }
                return result;
            }
        }

        return new LimitIterator(this, count);
    }

    /**
     * Returns a new {@code FloatIterator} that only yields elements for which the given predicate
     * returns {@code true}. The filtering is performed lazily as elements are requested.
     *
     * <p>Exhaustion is latched: once {@code hasNext()} of the returned iterator has returned {@code false},
     * it stays exhausted and this iterator is not polled again, even if this iterator would later yield
     * more elements (for example a wrapped queue-backed iterator that is refilled after it ran dry).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.5f, 3.0f, 4.5f, 5.0f);
     * FloatIterator filtered = iter.filter(x -> x > 2.5f);
     * // filtered will iterate over: 3.0f, 4.5f, 5.0f
     * }</pre>
     *
     * @param predicate the predicate used to test elements
     * @return {@link #EMPTY} if this iterator is {@link #EMPTY}, otherwise a new {@code FloatIterator} containing only elements that match the predicate
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public FloatIterator filter(final FloatPredicate predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (this == EMPTY) {
            return EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class FilterIterator extends FloatIterator {
            private FloatIterator iter;
            private FloatPredicate pred;
            private boolean hasNextValue = false;
            private boolean exhausted = false;
            private float next = 0;

            FilterIterator(final FloatIterator iter, final FloatPredicate pred) {
                this.iter = iter;
                this.pred = pred;
            }

            @Override
            public boolean hasNext() {
                if (!hasNextValue && !exhausted) {
                    while (iter.hasNext()) {
                        next = iter.nextFloat();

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
            public float nextFloat() throws NoSuchElementException {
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
     * Converts the remaining elements to a {@code float} array.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty ({@code hasNext()} returns {@code false}). If the iterator is already empty,
     * returns an empty array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] array = FloatIterator.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f).toArray();
     * // array = [1.0, 2.0, 3.0, 4.0, 5.0]
     *
     * // Empty iterator returns empty array
     * float[] empty = FloatIterator.empty().toArray();   // empty.length == 0
     * }</pre>
     *
     * @return a {@code float} array containing all remaining elements; an empty array if there are none
     */
    @SuppressWarnings("deprecation")
    public float[] toArray() {
        return toList().trimToSize().internalArray();
    }

    /**
     * Converts the remaining elements to a {@link FloatList}.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty ({@code hasNext()} returns {@code false}). If the iterator is already empty,
     * returns an empty {@link FloatList}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatIterator.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f).toList();
     * // list contains [1.0, 2.0, 3.0, 4.0, 5.0]
     *
     * // Empty iterator returns empty list
     * FloatList empty = FloatIterator.empty().toList();   // empty.size() == 0
     * }</pre>
     *
     * @return a {@link FloatList} containing all remaining elements; an empty list if there are none
     */
    public FloatList toList() {
        final FloatList list = new FloatList();

        while (hasNext()) {
            list.add(nextFloat());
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
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * iter.nextFloat();                // skips first element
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
            nextFloat();
            result++;
        }

        return result;
    }

    /**
     * Converts this iterator to a {@link FloatStream} for use with the Stream API.
     *
     * <p>The stream shares this iterator's traversal position and consumes elements as needed.
     * Operations that consume all remaining elements exhaust this iterator; short-circuiting
     * operations may leave elements unconsumed. Do not access this iterator independently
     * while the stream is consuming it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f, 4.0f);
     * double sum = iter.stream()
     *     .filter(x -> x > 2.0f)
     *     .sum();
     * }</pre>
     *
     * @return a new {@link FloatStream} backed by this iterator
     */
    public FloatStream stream() {
        return FloatStream.of(this);
    }

    /**
     * Returns an {@code ObjIterator} that pairs each remaining element with its zero-based index.
     * Equivalent to {@link #indexed(long) indexed(0)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.5f, 2.5f, 3.5f);
     * iter.indexed().foreachRemaining(indexed ->
     *     System.out.println("Index: " + indexed.index() + ", Value: " + indexed.value()));
     * }</pre>
     *
     * @return an {@code ObjIterator} of {@link IndexedFloat} objects with indices starting at 0
     */
    @Beta
    public ObjIterator<IndexedFloat> indexed() {
        return indexed(0);
    }

    /**
     * Returns an {@code ObjIterator} that pairs each remaining element with its index,
     * starting from the specified {@code startIndex}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.5f, 2.5f, 3.5f);
     * iter.indexed(10).foreachRemaining(indexed ->
     *     System.out.println("Index: " + indexed.index() + ", Value: " + indexed.value()));
     * // Prints indices starting from 10, 11, 12...
     * }</pre>
     *
     * <p>The returned iterator throws {@link ArithmeticException} when traversal would assign an index greater than {@link Long#MAX_VALUE}.</p>
     *
     * @param startIndex the starting index value; must be non-negative
     * @return an {@code ObjIterator} of {@link IndexedFloat} objects with indices beginning at {@code startIndex}
     * @throws IllegalArgumentException if {@code startIndex} is negative.
     */
    @Beta
    public ObjIterator<IndexedFloat> indexed(final long startIndex) throws IllegalArgumentException {
        N.checkArgNotNegative(startIndex, cs.startIndex);

        if (this == EMPTY) {
            return ObjIterator.empty();
        }

        final FloatIterator iter = this;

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
            public IndexedFloat next() throws ArithmeticException, NoSuchElementException {
                if (indexOverflow) {
                    if (iter.hasNext()) {
                        throw new ArithmeticException("long overflow");
                    }

                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final float value = iter.nextFloat();
                final long currentIndex = idx;

                if (idx == Long.MAX_VALUE) {
                    indexOverflow = true;
                } else {
                    idx++;
                }

                return IndexedFloat.of(value, currentIndex);
            }
        };
    }

    /**
     * Performs the given action for each remaining element until all elements
     * have been processed or the action throws an exception.
     * This method boxes each float value which may impact performance.
     * For better performance with primitive values, use {@link #foreachRemaining(Throwables.FloatConsumer)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * iter.forEachRemaining(value -> System.out.println(value));   // Boxes each float — avoid this
     * }</pre>
     *
     * @param action the action to be performed for each element
     * @throws NullPointerException if {@code action} is {@code null}, as specified by {@link java.util.Iterator#forEachRemaining(java.util.function.Consumer)}.
     * @deprecated use {@link #foreachRemaining(Throwables.FloatConsumer)} instead to avoid boxing
     */
    @Deprecated
    @Override
    public void forEachRemaining(final java.util.function.Consumer<? super Float> action) throws NullPointerException {
        N.requireNonNull(action, cs.action);

        super.forEachRemaining(action);
    }

    /**
     * Performs the given action for each remaining element without boxing overhead.
     * This method uses a primitive float consumer to avoid boxing overhead,
     * making it more efficient than {@link #forEachRemaining(java.util.function.Consumer)}.
     * The action is applied to each remaining element until all elements have been processed
     * or the action throws an exception.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * iter.foreachRemaining(value -> System.out.println(value));
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to be performed for each element
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     */
    public <E extends Exception> void foreachRemaining(final Throwables.FloatConsumer<E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action); //NOSONAR

        while (hasNext()) {
            action.accept(nextFloat());
        }
    }

    /**
     * Performs the given action for each remaining element along with its zero-based index.
     * The index starts at 0 and increments by 1 for each element processed.
     * The action receives both the current index (as {@code int}) and the float value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * iter.foreachIndexed((index, value) ->
     *     System.out.println("Index: " + index + ", Value: " + value));
     * // Output: Index: 0, Value: 1.0
     * //         Index: 1, Value: 2.0
     * //         Index: 2, Value: 3.0
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to be performed for each element with its index
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws IllegalStateException if elements remain after the zero-based index has reached
     *         {@link Integer#MAX_VALUE}, i.e. the index would overflow
     * @throws E if {@code action} throws while processing a remaining element and its index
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
