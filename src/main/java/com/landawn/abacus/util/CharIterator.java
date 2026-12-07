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
import com.landawn.abacus.util.function.CharPredicate;
import com.landawn.abacus.util.function.CharSupplier;
import com.landawn.abacus.util.stream.CharStream;

/**
 * An iterator specialized for primitive char values, providing better performance
 * than {@code Iterator<Character>} by avoiding boxing/unboxing overhead.
 *
 * <p>This abstract class provides various static factory methods for creating
 * char iterators from arrays, suppliers, and other sources. It also provides
 * transformation methods like {@code skip()}, {@code limit()}, {@code filter()} and
 * {@code indexed()}, and utility methods like {@code toArray()} and {@code stream()}.</p>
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
 * CharIterator iter = CharIterator.of('a', 'b', 'c');
 * while (iter.hasNext()) {
 *     char ch = iter.nextChar();
 *     System.out.println(ch);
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
public abstract class CharIterator extends ImmutableIterator<Character> {

    /**
     * Constructs a new {@code CharIterator}.
     * Intended for use by subclasses only.
     */
    protected CharIterator() {
    }

    /**
     * A singleton empty {@code CharIterator} instance that contains no elements.
     * This iterator's {@code hasNext()} always returns {@code false}, and {@code nextChar()}
     * always throws {@link NoSuchElementException}.
     *
     * @see #empty()
     */
    public static final CharIterator EMPTY = new CharIterator() {
        @Override
        public boolean hasNext() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if this iterator has no remaining element
         */
        @Override
        public char nextChar() throws NoSuchElementException {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        @Override
        public char[] toArray() {
            return N.EMPTY_CHAR_ARRAY;
        }

        @Override
        public long count() {
            return 0;
        }
    };

    /**
     * Returns an empty {@code CharIterator} with no elements.
     *
     * <p>The returned iterator's {@code hasNext()} will always return {@code false},
     * and calling {@code nextChar()} will always throw a {@code NoSuchElementException}.</p>
     *
     * <p>This method always returns the same singleton instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.empty();
     * System.out.println(iter.hasNext());   // prints false
     * }</pre>
     *
     * @return an empty {@code CharIterator}
     */
    @SuppressWarnings("SameReturnValue")
    public static CharIterator empty() {//NOSONAR
        return EMPTY;
    }

    /**
     * Creates a {@code CharIterator} from the specified char array.
     *
     * <p>If the array is {@code null} or empty, returns an empty iterator.
     * The iterator will iterate over all elements in the array from start to end. A non-empty
     * iterator reads values directly from the supplied array; changes made to an element before
     * that element is consumed are visible to the iteration.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.of('a', 'b', 'c');
     * char first = iter.nextChar();   // returns 'a'
     * }</pre>
     *
     * @param a the char array (may be {@code null})
     * @return a new {@code CharIterator} over the array elements, or an empty iterator if the array is {@code null} or empty
     */
    public static CharIterator of(final char... a) {
        return N.isEmpty(a) ? EMPTY : of(a, 0, a.length);
    }

    /**
     * Creates a {@code CharIterator} from a subsequence of the specified char array.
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
     * char[] chars = {'a', 'b', 'c', 'd', 'e'};
     * CharIterator iter = CharIterator.of(chars, 1, 4);
     * // Iterates over 'b', 'c', 'd'
     * }</pre>
     *
     * @param a the char array (may be {@code null})
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return a new {@code CharIterator} over the specified range, or an empty iterator if the array is {@code null} or {@code fromIndex == toIndex}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > (a == null ? 0 : a.length)},
     *         or {@code fromIndex > toIndex}
     */
    public static CharIterator of(final char[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (a == null || fromIndex == toIndex) {
            return EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ArrayIterator extends CharIterator {
            private char[] arr;
            private int cursor;
            private final int endIndex;

            ArrayIterator(final char[] arr, final int startIndex, final int endIndex) {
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
            public char nextChar() throws NoSuchElementException {
                if (cursor >= endIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final char result = arr[cursor++];
                if (cursor >= endIndex) {
                    arr = null;
                }
                return result;
            }

            @Override
            public CharIterator skip(final long n) throws IllegalArgumentException {
                N.checkArgNotNegative(n, cs.n);

                if (n == 0) {
                    return this;
                }

                final ArrayIterator parent = this;

                return new CharIterator() {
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
                    public char nextChar() throws NoSuchElementException {
                        skipRemaining();
                        return parent.nextChar();
                    }

                    @Override
                    public char[] toArray() {
                        skipRemaining();
                        return parent.toArray();
                    }

                    @Override
                    public CharList toList() {
                        skipRemaining();
                        return parent.toList();
                    }

                    @Override
                    public long count() {
                        skipRemaining();
                        return parent.count();
                    }

                    @Override
                    public <E extends Exception> void foreachRemaining(final Throwables.CharConsumer<E> action) throws IllegalArgumentException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachRemaining(action);
                    }

                    @Override
                    public <E extends Exception> void foreachIndexed(final Throwables.IntCharConsumer<E> action)
                            throws IllegalArgumentException, IllegalStateException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachIndexed(action);
                    }
                };
            }

            @Override
            public char[] toArray() {
                if (cursor >= endIndex) {
                    return N.EMPTY_CHAR_ARRAY;
                }

                final char[] ret = N.copyOfRange(arr, cursor, endIndex);
                cursor = endIndex;
                arr = null;
                return ret;
            }

            @Override
            public CharList toList() {
                if (cursor >= endIndex) {
                    return new CharList();
                }

                final CharList ret = CharList.of(N.copyOfRange(arr, cursor, endIndex));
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
     * Returns a {@code CharIterator} instance created lazily using the provided Supplier.
     *
     * <p>The Supplier is invoked only on the first traversal operation (such as {@code hasNext()},
     * {@code nextChar()}, {@code toArray()}, {@code toList()}, or {@code count()}) of the returned iterator.
     * This is useful for deferring expensive iterator creation until it is actually needed, or for scenarios
     * where iterator creation depends on runtime conditions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.defer(() -> CharIterator.of('a', 'b', 'c'));
     * // Iterator is not created yet
     * if (iter.hasNext()) {
     *     char ch = iter.nextChar();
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
     * @param iteratorSupplier a Supplier that provides the CharIterator when needed
     * @return a {@code CharIterator} that is initialized on its first traversal operation
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}.
     */
    public static CharIterator defer(final Supplier<? extends CharIterator> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        // Capture only this clearable holder, not the factory itself in a synthetic final field.
        final Holder<Supplier<? extends CharIterator>> supplierHolder = Holder.of(iteratorSupplier);

        return new CharIterator() {
            private CharIterator iter = null;
            private volatile boolean isInitialized = false;
            private boolean isInitializing = false;
            private Throwable initializationFailure = null;

            @Override
            public boolean hasNext() {
                init();

                return iter.hasNext();
            }

            @Override
            public char nextChar() {
                init();

                return iter.nextChar();
            }

            @Override
            public char[] toArray() {
                init();

                return iter.toArray();
            }

            @Override
            public CharList toList() {
                init();

                return iter.toList();
            }

            @Override
            public long count() {
                init();

                return iter.count();
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.CharConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                init();
                iter.foreachRemaining(action);
            }

            @Override
            public <E extends Exception> void foreachIndexed(final Throwables.IntCharConsumer<E> action)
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
                    throw CharIterator.<RuntimeException> rethrowDeferredFailure(initializationFailure);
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
     * Returns an infinite {@code CharIterator} that generates values using the provided supplier.
     *
     * <p>The returned iterator's {@code hasNext()} method will always return {@code true}.
     * Each call to {@code nextChar()} invokes the supplier to generate the next value.</p>
     *
     * <p><strong>Warning:</strong> This iterator is infinite. Be careful when using methods
     * that consume all elements (like {@code toArray()} or {@code toList()}), as they will
     * never terminate and will eventually cause an {@code OutOfMemoryError}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.generate(() -> 'X');
     * // Infinite iterator that always returns 'X'
     * for (int i = 0; i < 5 && iter.hasNext(); i++) {
     *     System.out.print(iter.nextChar());   // prints: XXXXX
     * }
     * }</pre>
     *
     * @param supplier the supplier function that generates char values
     * @return an infinite {@code CharIterator}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    public static CharIterator generate(final CharSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        return new CharIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public char nextChar() {
                return supplier.getAsChar();
            }
        };
    }

    /**
     * Returns a {@code CharIterator} that generates values using the provided supplier
     * while the {@code hasNext} condition returns {@code true}.
     *
     * <p>The {@code hasNext} supplier is called at most once per element; its result is cached
     * until {@code nextChar()} produces an element. Once {@code hasNext} has returned {@code false} the
     * iterator is permanently exhausted: the condition is never re-evaluated, so the iterator does not
     * resume even if the state it inspects changes later.</p>
     *
     * <p><b>When {@code supplier} throws:</b> the answer of {@code hasNext} is cached until {@code nextChar()} has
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
     * CharIterator iter = CharIterator.generate(
     *     () -> count[0] < 3,
     *     () -> (char)('A' + count[0]++)
     * );
     * // Generates 'A', 'B', 'C'
     * }</pre>
     *
     * @param hasNext the condition that determines if more elements are available
     * @param supplier the supplier function that generates char values
     * @return a conditional {@code CharIterator}
     * @throws IllegalArgumentException if any of {@code hasNext}, {@code supplier} is {@code null}.
     */
    public static CharIterator generate(final BooleanSupplier hasNext, final CharSupplier supplier) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ConditionalGeneratorIterator extends CharIterator {
            private BooleanSupplier hasNextSupplier;
            private CharSupplier valueSupplier;
            private boolean hasNextCached = false;
            private boolean hasNextValue = false;

            ConditionalGeneratorIterator(final BooleanSupplier hasNextSupplier, final CharSupplier valueSupplier) {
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
            public char nextChar() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Clear the cached condition only after the value supplier succeeds so a transient failure
                // does not discard an already-approved element slot or re-invoke a stateful hasNext supplier.
                final char val = valueSupplier.getAsChar();
                hasNextCached = false;
                return val;
            }
        }

        return new ConditionalGeneratorIterator(hasNext, supplier);
    }

    /**
     * Returns the next element as a boxed {@code Character}.
     *
     * <p>This method is provided for compatibility with the standard {@code Iterator<Character>}
     * interface, but incurs boxing overhead. For better performance, use {@link #nextChar()} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.of('a', 'b');
     * Character boxed = iter.next();     // returns 'a' (boxed) — avoid this
     * char primitive = iter.nextChar();  // returns 'b' — prefer this
     * }</pre>
     *
     * @return the next char value as a {@code Character} object
     * @throws NoSuchElementException if the iteration has no more elements
     * @deprecated use {@link #nextChar()} instead to avoid boxing overhead
     */
    @Deprecated
    @Override
    public Character next() throws NoSuchElementException {
        return nextChar();
    }

    /**
     * Returns the next char value in the iteration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.of('a', 'b', 'c');
     * char first = iter.nextChar();   // returns 'a'
     * char second = iter.nextChar();  // returns 'b'
     * }</pre>
     *
     * @return the next char value
     * @throws NoSuchElementException if the iteration has no more elements
     */
    public abstract char nextChar() throws NoSuchElementException;

    /**
     * Returns a new {@code CharIterator} that skips the first {@code n} elements of this iterator.
     *
     * <p>The skip is performed lazily when the returned iterator is first accessed.
     * If {@code n} is greater than the number of remaining elements, all elements are consumed
     * and the returned iterator will be empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.of('a', 'b', 'c', 'd', 'e');
     * CharIterator skipped = iter.skip(2);
     * // skipped will iterate over: 'c', 'd', 'e'
     * }</pre>
     *
     * @param n the number of elements to skip, must be non-negative
     * @return this iterator unchanged if {@code n == 0} or this iterator is {@link #EMPTY}, otherwise a new {@code CharIterator}
     *         with the first {@code n} elements skipped
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public CharIterator skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0 || this == EMPTY) {
            return this;
        }

        final CharIterator iter = this;

        return new CharIterator() {
            private long remaining = n;

            private boolean skipRemaining() {
                while (remaining > 0) {
                    if (!iter.hasNext()) {
                        // Latch the skip once the source runs out (as r148 did): a source that reports more
                        // elements later is not skipped again. Progress made before a throwing next() is kept.
                        remaining = 0;
                        return false;
                    }

                    iter.nextChar();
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
            public char nextChar() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.nextChar();
            }

            @Override
            public char[] toArray() {
                if (!skipRemaining()) {
                    return N.EMPTY_CHAR_ARRAY;
                }

                return iter.toArray();
            }

            @Override
            public CharList toList() {
                if (!skipRemaining()) {
                    return new CharList();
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
            public <E extends Exception> void foreachRemaining(final Throwables.CharConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                if (skipRemaining()) {
                    iter.foreachRemaining(action);
                }
            }

            @Override
            public <E extends Exception> void foreachIndexed(final Throwables.IntCharConsumer<E> action)
                    throws IllegalArgumentException, IllegalStateException, E {
                N.checkArgNotNull(action, cs.action);

                if (skipRemaining()) {
                    iter.foreachIndexed(action);
                }
            }
        };
    }

    /**
     * Returns a new {@code CharIterator} that yields at most {@code count} elements.
     *
     * <p>If {@code count} is 0, returns an empty iterator. If the iterator has fewer
     * than {@code count} elements remaining, all remaining elements are included.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.of('a', 'b', 'c', 'd', 'e');
     * CharIterator limited = iter.limit(3);
     * // limited will iterate over: 'a', 'b', 'c'
     * }</pre>
     *
     * @param count the maximum number of elements to return, must be non-negative
     * @return {@link #EMPTY} if {@code count == 0} or this iterator is {@link #EMPTY}, otherwise a new {@code CharIterator}
     *         limited to at most {@code count} elements
     * @throws IllegalArgumentException if {@code count} is negative.
     */
    public CharIterator limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        if (count == 0 || this == EMPTY) {
            return CharIterator.EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class LimitIterator extends CharIterator {
            private CharIterator iter;
            private long cnt;

            LimitIterator(final CharIterator iter, final long cnt) {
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
            public char nextChar() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final char result = iter.nextChar();
                if (--cnt == 0) {
                    iter = null;
                }
                return result;
            }
        }

        return new LimitIterator(this, count);
    }

    /**
     * Returns a new {@code CharIterator} that includes only elements matching the given predicate.
     *
     * <p>The returned iterator applies the predicate to each element lazily as elements are requested,
     * and only returns those elements for which the predicate returns {@code true}.</p>
     *
     * <p>Exhaustion is latched: once {@code hasNext()} of the returned iterator has returned {@code false},
     * it stays exhausted and this iterator is not polled again, even if this iterator would later yield
     * more elements (for example a wrapped queue-backed iterator that is refilled after it ran dry).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.of('a', 'B', 'c', 'D', 'e');
     * CharIterator lowers = iter.filter(Character::isLowerCase);
     * // lowers will iterate over: 'a', 'c', 'e'
     * }</pre>
     *
     * @param predicate the predicate to test each element
     * @return {@link #EMPTY} if this iterator is {@link #EMPTY}, otherwise a new {@code CharIterator} containing only elements that match the predicate
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public CharIterator filter(final CharPredicate predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (this == EMPTY) {
            return EMPTY;
        }

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class FilterIterator extends CharIterator {
            private CharIterator iter;
            private CharPredicate pred;
            private boolean hasNext = false;
            private boolean exhausted = false;
            private char next = 0;

            FilterIterator(final CharIterator iter, final CharPredicate pred) {
                this.iter = iter;
                this.pred = pred;
            }

            @Override
            public boolean hasNext() {
                if (!hasNext && !exhausted) {
                    while (iter.hasNext()) {
                        next = iter.nextChar();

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
            public char nextChar() throws NoSuchElementException {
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
     * Converts the remaining elements to a char array.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty (hasNext() returns false). If the iterator is already empty,
     * returns an empty array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] array = CharIterator.of('a', 'b', 'c', 'd', 'e').toArray();
     * // array = ['a', 'b', 'c', 'd', 'e']
     *
     * // Empty iterator returns empty array
     * char[] empty = CharIterator.empty().toArray();   // empty.length == 0
     * }</pre>
     *
     * @return a {@code char} array containing all remaining elements; an empty array if there are none
     */
    @SuppressWarnings("deprecation")
    public char[] toArray() {
        return toList().trimToSize().internalArray();
    }

    /**
     * Converts the remaining elements to a CharList.
     *
     * <p>This method consumes the iterator. After calling this method, the iterator
     * will be empty (hasNext() returns false). If the iterator is already empty,
     * returns an empty CharList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharList list = CharIterator.of('a', 'b', 'c', 'd', 'e').toList();
     * // list contains ['a', 'b', 'c', 'd', 'e']
     *
     * // Empty iterator returns empty list
     * CharList empty = CharIterator.empty().toList();   // empty.size() == 0
     * }</pre>
     *
     * @return a {@link CharList} containing all remaining elements; an empty list if there are none
     */
    public CharList toList() {
        final CharList list = new CharList();

        while (hasNext()) {
            list.add(nextChar());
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
     * CharIterator iter = CharIterator.of('a', 'b', 'c');
     * iter.nextChar();                 // skips first element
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
            nextChar();
            count++;
        }

        return count;
    }

    /**
     * Converts this iterator to a {@code CharStream}.
     *
     * <p>The stream shares this iterator's traversal position and consumes elements as needed.
     * Operations that consume all remaining elements exhaust this iterator; short-circuiting
     * operations may leave elements unconsumed. Do not access this iterator independently
     * while the stream is consuming it.</p>
     *
     * <p>The stream is initially sequential and can be converted to parallel execution with its
     * {@code parallel(...)} methods.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.of('a', 'b', 'c');
     * CharStream stream = iter.stream();
     * String result = stream.mapToObj(String::valueOf)
     *                       .collect(Collectors.joining());   // returns "abc"
     * }</pre>
     *
     * @return a {@code CharStream} backed by this iterator
     */
    public CharStream stream() {
        return CharStream.of(this);
    }

    /**
     * Returns an iterator of {@code IndexedChar} elements, where each character is paired with its index.
     *
     * <p>The index starts from 0 and increments by 1 for each element. This is equivalent to
     * calling {@code indexed(0)}.</p>
     *
     * <p>This method is marked as {@code @Beta} and may be subject to change in future versions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.of('a', 'b', 'c');
     * ObjIterator<IndexedChar> indexed = iter.indexed();
     * while (indexed.hasNext()) {
     *     IndexedChar ic = indexed.next();
     *     System.out.println(ic.index() + ": " + ic.value());
     * }
     * // Output: 0: a, 1: b, 2: c
     * }</pre>
     *
     * @return an {@code ObjIterator} of {@code IndexedChar} elements with indices starting from 0
     */
    @Beta
    public ObjIterator<IndexedChar> indexed() {
        return indexed(0);
    }

    /**
     * Returns an iterator of {@code IndexedChar} elements, where each character is paired with its index.
     *
     * <p>The index starts from the specified {@code startIndex} value and increments by 1 for each element.
     * This is useful when you need custom index numbering (e.g., starting from 1 instead of 0, or continuing
     * from a previous count).</p>
     *
     * <p>This method is marked as {@code @Beta} and may be subject to change in future versions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.of('a', 'b', 'c');
     * ObjIterator<IndexedChar> indexed = iter.indexed(10);
     * // Produces IndexedChar with indices: 10, 11, 12
     * }</pre>
     *
     * <p>The returned iterator throws ArithmeticException when traversal would assign an index greater than Long.MAX_VALUE.</p>
     *
     * @param startIndex the starting index value, must not be negative
     * @return an {@code ObjIterator} of {@code IndexedChar} elements with indices starting from {@code startIndex}
     * @throws IllegalArgumentException if {@code startIndex} is negative.
     */
    @Beta
    public ObjIterator<IndexedChar> indexed(final long startIndex) throws IllegalArgumentException {
        N.checkArgNotNegative(startIndex, cs.startIndex);

        if (this == EMPTY) {
            return ObjIterator.empty();
        }

        final CharIterator iter = this;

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
            public IndexedChar next() throws ArithmeticException, NoSuchElementException {
                if (indexOverflow) {
                    if (iter.hasNext()) {
                        throw new ArithmeticException("long overflow");
                    }

                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final char value = iter.nextChar();
                final long currentIndex = idx;

                if (idx == Long.MAX_VALUE) {
                    indexOverflow = true;
                } else {
                    idx++;
                }

                return IndexedChar.of(value, currentIndex);
            }
        };
    }

    /**
     * Performs the given action for each remaining element.
     *
     * <p>This method is provided for compatibility with the standard {@code Iterator<Character>}
     * interface, but incurs boxing overhead for each element. For better performance,
     * use {@link #foreachRemaining(Throwables.CharConsumer)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.of('a', 'b', 'c');
     * iter.forEachRemaining(ch -> System.out.print(ch));   // Boxes each char — avoid this
     * }</pre>
     *
     * @param action the action to perform on each element
     * @throws NullPointerException if {@code action} is {@code null}, as specified by {@link java.util.Iterator#forEachRemaining(java.util.function.Consumer)}.
     * @deprecated use {@link #foreachRemaining(Throwables.CharConsumer)} instead to avoid boxing overhead
     */
    @Deprecated
    @Override
    public void forEachRemaining(final java.util.function.Consumer<? super Character> action) throws NullPointerException {
        N.requireNonNull(action, cs.action);

        super.forEachRemaining(action);
    }

    /**
     * Performs the given action for each remaining element without boxing overhead.
     *
     * <p>This method consumes all remaining elements from the iterator. After calling this method,
     * the iterator will be exhausted.</p>
     *
     * <p>The action is applied to each char value directly without boxing to {@code Character}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.of('a', 'b', 'c');
     * iter.foreachRemaining(ch -> System.out.print(ch));   // prints: abc
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each element
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception during processing
     */
    public <E extends Exception> void foreachRemaining(final Throwables.CharConsumer<E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);//NOSONAR

        while (hasNext()) {
            action.accept(nextChar());
        }
    }

    /**
     * Performs the given action for each remaining element along with its index.
     *
     * <p>The index starts from 0 and increments by 1 for each element. This method consumes
     * all remaining elements from the iterator. After calling this method, the iterator will
     * be exhausted.</p>
     *
     * <p>The action receives two parameters: the index (starting from 0) and the char value
     * without boxing overhead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter = CharIterator.of('a', 'b', 'c');
     * iter.foreachIndexed((index, ch) ->
     *     System.out.println(index + ": " + ch));
     * // Output: 0: a, 1: b, 2: c
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each element and its index
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws IllegalStateException if elements remain after the zero-based index has reached
     *         {@link Integer#MAX_VALUE}, i.e. the index would overflow
     * @throws E if {@code action} throws while processing a remaining element and its index
     */
    public <E extends Exception> void foreachIndexed(final Throwables.IntCharConsumer<E> action) throws IllegalArgumentException, IllegalStateException, E {
        N.checkArgNotNull(action, cs.action);

        int idx = 0;

        while (hasNext()) {
            if (idx < 0) {
                throw new IllegalStateException("Index overflow: iterator has more than Integer.MAX_VALUE elements");
            }

            action.accept(idx, nextChar());

            idx++;
        }
    }
}
