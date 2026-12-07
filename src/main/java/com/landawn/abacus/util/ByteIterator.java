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
import com.landawn.abacus.util.function.BytePredicate;
import com.landawn.abacus.util.function.ByteSupplier;
import com.landawn.abacus.util.stream.ByteStream;

/**
 * An iterator specialized for primitive byte values, providing better performance
 * than {@code Iterator<Byte>} by avoiding boxing/unboxing overhead.
 *
 * <p>This abstract class provides various static factory methods for creating
 * byte iterators from arrays, suppliers, and other sources. It also provides
 * transformation methods like {@code skip()}, {@code limit()}, {@code filter()},
 * and utility methods like {@code toArray()} and {@code stream()}.</p>
 *
 * <p>Instances are mutable traversal cursors and are not safe for concurrent consumption unless a
 * particular implementation explicitly documents stronger guarantees. Transformation methods return
 * wrappers over this same source iterator; consuming a wrapper also advances the source.
 * Factory-created iterators reject {@link #remove()} with {@link UnsupportedOperationException};
 * subclasses may override that method.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * ByteIterator iter = ByteIterator.of((byte)1, (byte)2, (byte)3);
 * while (iter.hasNext()) {
 *     byte b = iter.nextByte();
 *     System.out.println(b);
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
public abstract class ByteIterator extends ImmutableIterator<Byte> {

    /**
     * Constructs a new {@code ByteIterator}.
     * Intended for use by subclasses only.
     */
    protected ByteIterator() {
    }

    /**
     * A singleton empty {@code ByteIterator} instance that contains no elements.
     * This iterator's {@code hasNext()} always returns {@code false}, and {@code nextByte()}
     * always throws {@link NoSuchElementException}.
     *
     * @see #empty()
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
     * Returns an empty {@code ByteIterator} with no elements.
     *
     * <p>The returned iterator's {@code hasNext()} will always return {@code false},
     * and calling {@code nextByte()} will always throw a {@code NoSuchElementException}.</p>
     *
     * <p>This method always returns the same singleton instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.empty();
     * System.out.println(iter.hasNext());   // returns false
     * }</pre>
     *
     * @return an empty {@code ByteIterator}
     */
    @SuppressWarnings("SameReturnValue")
    public static ByteIterator empty() {//NOSONAR
        return EMPTY;
    }

    /**
     * Creates a {@code ByteIterator} from the specified byte array.
     *
     * <p>If the array is {@code null} or empty, returns an empty iterator.
     * The iterator will iterate over all elements in the array from start to end. A non-empty
     * iterator reads values directly from the supplied array; changes made to an element before
     * that element is consumed are visible to the iteration.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2, (byte)3);
     * byte first = iter.nextByte();   // returns 1
     * }</pre>
     *
     * @param a the byte array (may be {@code null})
     * @return a new {@code ByteIterator} over the array elements, or an empty iterator if the array is {@code null} or empty
     */
    public static ByteIterator of(final byte... a) {
        return N.isEmpty(a) ? EMPTY : of(a, 0, a.length);
    }

    /**
     * Creates a {@code ByteIterator} from a subsequence of the specified byte array.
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
     * byte[] bytes = {1, 2, 3, 4, 5};
     * ByteIterator iter = ByteIterator.of(bytes, 1, 4);
     * // Iterates over 2, 3, 4
     * }</pre>
     *
     * @param a the byte array (may be {@code null})
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return a new {@code ByteIterator} over the specified range, or an empty iterator if the array is {@code null} or {@code fromIndex == toIndex}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > (a == null ? 0 : a.length)}, or {@code fromIndex > toIndex}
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
            public ByteIterator skip(final long n) throws IllegalArgumentException {
                N.checkArgNotNegative(n, cs.n);

                if (n == 0) {
                    return this;
                }

                final ArrayIterator parent = this;

                return new ByteIterator() {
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
                    public byte nextByte() throws NoSuchElementException {
                        skipRemaining();
                        return parent.nextByte();
                    }

                    @Override
                    public byte[] toArray() {
                        skipRemaining();
                        return parent.toArray();
                    }

                    @Override
                    public ByteList toList() {
                        skipRemaining();
                        return parent.toList();
                    }

                    @Override
                    public long count() {
                        skipRemaining();
                        return parent.count();
                    }

                    @Override
                    public <E extends Exception> void foreachRemaining(final Throwables.ByteConsumer<E> action) throws IllegalArgumentException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachRemaining(action);
                    }

                    @Override
                    public <E extends Exception> void foreachIndexed(final Throwables.IntByteConsumer<E> action)
                            throws IllegalArgumentException, IllegalStateException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachIndexed(action);
                    }
                };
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
     * Returns a ByteIterator instance created lazily using the provided Supplier.
     * The Supplier is invoked only on the first traversal operation of the returned iterator.
     *
     * <p>This is useful for deferring expensive iterator creation until actually needed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.defer(() -> ByteIterator.of((byte)1, (byte)2, (byte)3));
     * // Iterator is not created yet
     * if (iter.hasNext()) {
     *     byte b = iter.nextByte();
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
     * @param iteratorSupplier A Supplier that provides the ByteIterator when needed
     * @return A ByteIterator that is initialized on first use
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}.
     */
    public static ByteIterator defer(final Supplier<? extends ByteIterator> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        // Capture only this clearable holder, not the factory itself in a synthetic final field.
        final Holder<Supplier<? extends ByteIterator>> supplierHolder = Holder.of(iteratorSupplier);

        return new ByteIterator() {
            private ByteIterator iter = null;
            private volatile boolean isInitialized = false;
            private boolean isInitializing = false;
            private Throwable initializationFailure = null;

            @Override
            public boolean hasNext() {
                init();

                return iter.hasNext();
            }

            @Override
            public byte nextByte() {
                init();

                return iter.nextByte();
            }

            @Override
            public byte[] toArray() {
                init();

                return iter.toArray();
            }

            @Override
            public ByteList toList() {
                init();

                return iter.toList();
            }

            @Override
            public long count() {
                init();

                return iter.count();
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.ByteConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                init();
                iter.foreachRemaining(action);
            }

            @Override
            public <E extends Exception> void foreachIndexed(final Throwables.IntByteConsumer<E> action)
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
                    throw ByteIterator.<RuntimeException> rethrowDeferredFailure(initializationFailure);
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
     * Returns an infinite {@code ByteIterator} that generates values using the provided supplier.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.generate(() -> (byte)42);
     * // Infinite iterator that always returns 42
     * for (int i = 0; i < 5 && iter.hasNext(); i++) {
     *     System.out.print(iter.nextByte() + " ");   // prints: 42 42 42 42 42
     * }
     * }</pre>
     *
     * @param supplier the supplier function that generates byte values
     * @return an infinite {@code ByteIterator}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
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
     * Returns a {@code ByteIterator} that generates values using the provided supplier
     * while the hasNext condition returns {@code true}.
     * The {@code hasNext} supplier is called at most once per element; its result is cached
     * until {@code nextByte()} produces an element. Once {@code hasNext} has returned {@code false} the
     * iterator is permanently exhausted: the condition is never re-evaluated, so the iterator does not
     * resume even if the state it inspects changes later.
     *
     * <p><b>When {@code supplier} throws:</b> the answer of {@code hasNext} is cached until {@code nextByte()} has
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
     * ByteIterator iter = ByteIterator.generate(
     *     () -> count[0] < 3,
     *     () -> (byte)(count[0]++)
     * );
     * // Generates 0, 1, 2
     * }</pre>
     *
     * @param hasNext the condition that determines if more elements are available
     * @param supplier the supplier function that generates byte values
     * @return a conditional {@code ByteIterator}
     * @throws IllegalArgumentException if any of {@code hasNext}, {@code supplier} is {@code null}.
     */
    public static ByteIterator generate(final BooleanSupplier hasNext, final ByteSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ConditionalGeneratorIterator extends ByteIterator {
            private BooleanSupplier hasNextSupplier;
            private ByteSupplier valueSupplier;
            private boolean hasNextCached = false;
            private boolean hasNextValue = false;

            ConditionalGeneratorIterator(final BooleanSupplier hasNextSupplier, final ByteSupplier valueSupplier) {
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
            public byte nextByte() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Clear the cached flag only after the supplier produces a value, so a transient failure
                // from supplier.getAsByte() does not force a stateful hasNext predicate to run twice.
                final byte val = valueSupplier.getAsByte();
                hasNextCached = false;
                return val;
            }
        }

        return new ConditionalGeneratorIterator(hasNext, supplier);
    }

    /**
     * Returns the next element as a Byte (boxed).
     *
     * <p>This method boxes the primitive byte value into a Byte object, which incurs
     * performance overhead. It is provided for compatibility with the Iterator interface
     * but should generally be avoided in favor of {@link #nextByte()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2);
     * Byte boxed = iter.next();          // returns Byte.valueOf((byte)1) — avoid this
     * byte primitive = iter.nextByte();  // returns (byte)2 — prefer this
     * }</pre>
     *
     * @return the next byte value as a Byte object
     * @throws NoSuchElementException if no more elements are available
     * @deprecated use {@link #nextByte()} instead to avoid boxing overhead
     */
    @Deprecated
    @Override
    public Byte next() throws NoSuchElementException {
        return nextByte();
    }

    /**
     * Returns the next byte value in the iteration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2, (byte)3);
     * byte first = iter.nextByte();   // returns 1
     * byte second = iter.nextByte();  // returns 2
     * }</pre>
     *
     * @return the next byte value
     * @throws NoSuchElementException if the iteration has no more elements
     */
    public abstract byte nextByte() throws NoSuchElementException;

    /**
     * Returns a new {@code ByteIterator} that skips the first {@code n} elements of this iterator.
     *
     * <p>The skip operation is performed lazily - elements are not skipped until
     * the first traversal operation on the returned iterator. If {@code n == 0} or
     * this iterator is {@link #EMPTY}, this iterator is returned unchanged. If {@code n} is greater
     * than the number of remaining elements, all elements are consumed and the
     * returned iterator will be empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2, (byte)3, (byte)4, (byte)5);
     * ByteIterator skipped = iter.skip(2);
     * // skipped will iterate over 3, 4, 5
     * byte first = skipped.nextByte();   // returns 3
     * }</pre>
     *
     * @param n the number of elements to skip; must be non-negative
     * @return this iterator unchanged if {@code n == 0} or this iterator is {@link #EMPTY}, otherwise a new {@code ByteIterator}
     *         with the first {@code n} elements skipped
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public ByteIterator skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0 || this == EMPTY) {
            return this;
        }

        final ByteIterator iter = this;

        return new ByteIterator() {
            private long remaining = n;

            private boolean skipRemaining() {
                while (remaining > 0) {
                    if (!iter.hasNext()) {
                        // Latch the skip once the source runs out (as r148 did): a source that reports more
                        // elements later is not skipped again. Progress made before a throwing next() is kept.
                        remaining = 0;
                        return false;
                    }

                    iter.nextByte();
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
            public <E extends Exception> void foreachIndexed(final Throwables.IntByteConsumer<E> action)
                    throws IllegalArgumentException, IllegalStateException, E {
                N.checkArgNotNull(action, cs.action);

                if (skipRemaining()) {
                    iter.foreachIndexed(action);
                }
            }
        };
    }

    /**
     * Returns a new {@code ByteIterator} that will iterate over at most {@code count} elements.
     *
     * <p>The returned iterator will produce at most {@code count} elements from this iterator.
     * If this iterator has fewer than {@code count} elements remaining, all remaining elements
     * will be included. If count is 0, an empty iterator is returned immediately.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2, (byte)3, (byte)4, (byte)5);
     * ByteIterator limited = iter.limit(3);
     * byte[] result = limited.toArray();   // returns [1, 2, 3]
     * }</pre>
     *
     * @param count the maximum number of elements to iterate; must be non-negative
     * @return {@link #EMPTY} if {@code count == 0} or this iterator is {@link #EMPTY}, otherwise a new {@code ByteIterator}
     *         limited to at most {@code count} elements
     * @throws IllegalArgumentException if {@code count} is negative.
     */
    public ByteIterator limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        if (count == 0 || this == EMPTY) {
            return ByteIterator.EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class LimitIterator extends ByteIterator {
            private ByteIterator iter;
            private long cnt;

            LimitIterator(final ByteIterator iter, final long cnt) {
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
            public byte nextByte() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final byte result = iter.nextByte();
                if (--cnt == 0) {
                    iter = null;
                }
                return result;
            }
        }

        return new LimitIterator(this, count);
    }

    /**
     * Returns a new {@code ByteIterator} containing only elements that satisfy the given predicate.
     *
     * <p>The returned iterator applies the predicate to each element of this iterator
     * and only returns elements for which the predicate returns {@code true}. Elements
     * are tested lazily as the returned iterator is consumed.</p>
     *
     * <p>Exhaustion is latched: once {@code hasNext()} of the returned iterator has returned {@code false},
     * it stays exhausted and this iterator is not polled again, even if this iterator would later yield
     * more elements (for example a wrapped queue-backed iterator that is refilled after it ran dry).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2, (byte)3, (byte)4, (byte)5);
     * ByteIterator evens = iter.filter(b -> b % 2 == 0);
     * byte[] result = evens.toArray();   // returns [2, 4]
     * }</pre>
     *
     * @param predicate the predicate to test each element
     * @return {@link #EMPTY} if this iterator is {@link #EMPTY}, otherwise a new {@code ByteIterator} containing only elements that match the predicate
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public ByteIterator filter(final BytePredicate predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (this == EMPTY) {
            return EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class FilterIterator extends ByteIterator {
            private ByteIterator iter;
            private BytePredicate pred;
            private boolean hasNext = false;
            private boolean exhausted = false;
            private byte next = 0;

            FilterIterator(final ByteIterator iter, final BytePredicate pred) {
                this.iter = iter;
                this.pred = pred;
            }

            @Override
            public boolean hasNext() {
                if (!hasNext && !exhausted) {
                    while (iter.hasNext()) {
                        next = iter.nextByte();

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
            public byte nextByte() throws NoSuchElementException {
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
     * Converts the remaining elements to a byte array.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty (hasNext() returns false). If the iterator is already empty,
     * returns an empty array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] array = ByteIterator.of((byte)1, (byte)2, (byte)3, (byte)4, (byte)5).toArray();
     * // array = [1, 2, 3, 4, 5]
     *
     * // Empty iterator returns empty array
     * byte[] empty = ByteIterator.empty().toArray();   // empty.length == 0
     * }</pre>
     *
     * @return a {@code byte} array containing all remaining elements; an empty array if there are none
     */
    @SuppressWarnings("deprecation")
    public byte[] toArray() {
        return toList().trimToSize().internalArray();
    }

    /**
     * Converts the remaining elements to a ByteList.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty (hasNext() returns false). If the iterator is already empty,
     * returns an empty ByteList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteIterator.of((byte)1, (byte)2, (byte)3, (byte)4, (byte)5).toList();
     * // list contains [1, 2, 3, 4, 5]
     *
     * // Empty iterator returns empty list
     * ByteList empty = ByteIterator.empty().toList();   // empty.size() == 0
     * }</pre>
     *
     * @return a {@link ByteList} containing all remaining elements; an empty list if there are none
     */
    public ByteList toList() {
        final ByteList list = new ByteList();

        while (hasNext()) {
            list.add(nextByte());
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
     * ByteIterator iter = ByteIterator.of((byte) 1, (byte) 2, (byte) 3);
     * iter.nextByte();                 // skips first element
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
            nextByte();
            result++;
        }

        return result;
    }

    /**
     * Converts this iterator to a ByteStream for functional-style operations.
     *
     * <p>This method creates a sequential ByteStream backed by this iterator. The returned
     * stream can be used to perform various functional operations like filtering, mapping,
     * and reducing. The stream consumes elements from this iterator as needed.</p>
     *
     * <p>The stream shares this iterator's traversal position and consumes elements as needed.
     * Operations that consume all remaining elements exhaust this iterator; short-circuiting
     * operations may leave elements unconsumed. Do not access this iterator independently
     * while the stream is consuming it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2, (byte)3);
     * ByteStream stream = iter.stream();
     * int sum = stream.sum();   // returns 6
     * }</pre>
     *
     * @return a sequential ByteStream backed by this iterator
     */
    public ByteStream stream() {
        return ByteStream.of(this);
    }

    /**
     * Returns an iterator of IndexedByte elements, where each byte is paired with its index.
     *
     * <p>This method creates an iterator that wraps each byte value with its position in the
     * iteration sequence. The index starts from 0 and increments by 1 for each element. This
     * is equivalent to calling {@link #indexed(long) indexed(0)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)10, (byte)20, (byte)30);
     * ObjIterator<IndexedByte> indexed = iter.indexed();
     * while (indexed.hasNext()) {
     *     IndexedByte ib = indexed.next();
     *     System.out.println(ib.index() + ": " + ib.value());
     * }
     * // Output: 0: 10, 1: 20, 2: 30
     * }</pre>
     *
     * @return an ObjIterator of IndexedByte elements with 0-based indexing
     */
    @Beta
    public ObjIterator<IndexedByte> indexed() {
        return indexed(0);
    }

    /**
     * Returns an iterator of IndexedByte elements, where each byte is paired with its index
     * starting from the specified value.
     *
     * <p>This method creates an iterator that wraps each byte value with its position in the
     * iteration sequence. The index starts from {@code startIndex} and increments by 1 for
     * each subsequent element. This is useful when you need custom index numbering, such as
     * when processing a subset of a larger sequence.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)10, (byte)20, (byte)30);
     * ObjIterator<IndexedByte> indexed = iter.indexed(100);
     * IndexedByte first = indexed.next();
     * // first.index() = 100, first.value() = 10
     * IndexedByte second = indexed.next();
     * // second.index() = 101, second.value() = 20
     * }</pre>
     *
     * <p>The returned iterator throws {@link ArithmeticException} when traversal would assign an index greater than {@link Long#MAX_VALUE}.</p>
     *
     * @param startIndex the starting index value (must be non-negative)
     * @return an ObjIterator of IndexedByte elements with custom starting index
     * @throws IllegalArgumentException if {@code startIndex} is negative.
     */
    @Beta
    public ObjIterator<IndexedByte> indexed(final long startIndex) throws IllegalArgumentException {
        N.checkArgNotNegative(startIndex, cs.startIndex);

        if (this == EMPTY) {
            return ObjIterator.empty();
        }

        final ByteIterator iter = this;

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
            public IndexedByte next() throws ArithmeticException, NoSuchElementException {
                if (indexOverflow) {
                    if (iter.hasNext()) {
                        throw new ArithmeticException("long overflow");
                    }

                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final byte value = iter.nextByte();
                final long currentIndex = idx;

                if (idx == Long.MAX_VALUE) {
                    indexOverflow = true;
                } else {
                    idx++;
                }

                return IndexedByte.of(value, currentIndex);
            }
        };
    }

    /**
     * Performs the given action for each remaining element, with boxing overhead.
     *
     * <p>This method boxes each primitive byte value into a Byte object before passing it
     * to the action, which incurs performance overhead. It is provided for compatibility
     * with the standard Iterator interface. For better performance, use
     * {@link #foreachRemaining(Throwables.ByteConsumer)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2);
     * iter.forEachRemaining((Byte b) -> System.out.print(b + " "));   // Boxes each byte — avoid this
     * }</pre>
     *
     * @param action the action to perform on each boxed element
     * @throws NullPointerException if {@code action} is {@code null}, as specified by {@link java.util.Iterator#forEachRemaining(java.util.function.Consumer)}.
     * @deprecated use {@link #foreachRemaining(Throwables.ByteConsumer)} instead to avoid boxing
     */
    @Deprecated
    @Override
    public void forEachRemaining(final java.util.function.Consumer<? super Byte> action) throws NullPointerException {
        N.requireNonNull(action, cs.action);

        super.forEachRemaining(action);
    }

    /**
     * Performs the given action for each remaining element without boxing overhead.
     *
     * <p>This method consumes all remaining elements from this iterator and applies the
     * specified action to each element. The action receives primitive byte values directly,
     * avoiding the performance overhead of boxing. After calling this method, the iterator
     * is exhausted (hasNext() will return false).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2, (byte)3);
     * iter.foreachRemaining(b -> System.out.print(b + " "));   // Output: 1 2 3
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each element
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     */
    public <E extends Exception> void foreachRemaining(final Throwables.ByteConsumer<E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);//NOSONAR

        while (hasNext()) {
            action.accept(nextByte());
        }
    }

    /**
     * Performs the given action for each remaining element along with its 0-based index.
     *
     * <p>This method consumes all remaining elements from this iterator and applies the
     * specified action to each element along with its position in the sequence. The index
     * starts from 0 and increments by 1 for each element. After calling this method, the
     * iterator is exhausted (hasNext() will return false).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)10, (byte)20, (byte)30);
     * iter.foreachIndexed((index, b) ->
     *     System.out.println("Position " + index + ": " + b));
     * // Output:
     * // Position 0: 10
     * // Position 1: 20
     * // Position 2: 30
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each element and its index
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws IllegalStateException if elements remain after the zero-based index has reached
     *         {@link Integer#MAX_VALUE}, i.e. the index would overflow
     * @throws E if {@code action} throws while processing a remaining element and its index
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
