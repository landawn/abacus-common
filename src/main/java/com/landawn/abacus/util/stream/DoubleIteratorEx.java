/*
 * Copyright (C) 2016, 2017, 2018, 2019 HaiYang Li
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

package com.landawn.abacus.util.stream;

import static com.landawn.abacus.util.stream.StreamBase.ERROR_MSG_FOR_NO_SUCH_EX;

import java.util.Arrays;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.PrimitiveIterator;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.ObjListIterator;
import com.landawn.abacus.util.cs;

/**
 * An extended iterator over primitive double values with additional functionality.
 * This class extends {@link DoubleIterator} and implements {@link IteratorEx} to provide
 * advanced iteration capabilities such as skipping elements, counting remaining elements,
 * and converting to arrays/lists.
 *
 * <p>This is an internal API marked with {@link Internal} annotation and is subject to change.
 * It provides factory methods for creating iterators from arrays and other iterators.
 *
 * @see DoubleIterator
 * @see IteratorEx
 */
@SuppressWarnings("java:S6548")
@Internal
public abstract class DoubleIteratorEx extends DoubleIterator implements IteratorEx<Double> {

    /**
     * Constructs a new DoubleIteratorEx.
     * This constructor is protected to allow subclassing.
     */
    protected DoubleIteratorEx() {
    }

    /**
     * Internal opt-in for bulk advancement that consumes no logical elements if it throws.
     * This describes failure recovery only; it does not imply thread safety.
     * Checking this capability may initialize a deferred iterator, without consuming logical elements.
     * Unmarked iterators are advanced element by element when exact skip progress is required.
     */
    boolean supportsFailureAtomicAdvance() {
        return false;
    }

    /**
     * Internal: skips up to {@code n} elements, as {@link #advance(long)} does, for a caller that resumes the skip after a
     * failure ({@code step}, for the gap between two selected elements), with the contract of
     * {@code ObjIteratorEx.advanceResumably(long, long[])}: a normal return means that the skip is complete (or that the
     * source ended), and {@code left[0]} is then meaningless (it need not be written); if this method throws,
     * {@code left[0]} holds how many of the {@code n} elements are still to be skipped (an element whose read failed
     * counts as not consumed). Callers use it only on an iterator whose {@code ObjIteratorEx.skipKind(Iterator)} is not
     * {@code SKIP_BY_OWN_ADVANCE}; an override reads exactly the elements that the {@code advance(n)} of its class reads.
     *
     * <p>This default serves the iterators whose {@code advance(n)} is the inherited {@code nextDouble()} loop: a
     * failure-atomic one (see {@link #supportsFailureAtomicAdvance()}) is advanced in one call, which consumed nothing if
     * it throws; any other is read element by element through {@link #hasNext()}/{@link #nextDouble()}, as that loop reads
     * it, the elements counted down; every time the rest is a positive multiple of 1024 the capability is checked again
     * and, once the iterator has become failure-atomic, the rest is skipped by one {@code advance}. (The algorithm and
     * the loop shape of {@code ObjIteratorEx.advanceResumably}.)
     *
     * @param n the number of elements to skip; nothing is skipped if it is zero or negative
     * @param left a one-element array that receives, if this method throws, the number of elements still to be skipped
     */
    // deep review 2026-11-30 (round 8, T-2): ObjIteratorEx.advanceResumably (round 7, step) for double iterators. The walk
    // lives here, so that its call sites are shared only by the double iterator classes that keep this default (map, filter,
    // peek ...), as those of the inherited advance(n) loop are; counted in a local and written to left[0] only on a failure.
    // Each try block encloses one element, and a skip of one element (step(2)) takes a path without a loop: with one try
    // block around the whole counted loop, as ObjIteratorEx had it then, map(..).step(2) measured 1.5-1.6x and map(..).step(3)
    // 1.3-1.4x slower than r169's advance(n) in a JVM running only that pipeline (in this shape: step(2) faster than r169,
    // step(3) about 1.1x, step(64) unchanged).
    void advanceResumably(final long n, final long[] left) {
        if (n <= 0) {
            return;
        }

        if (supportsFailureAtomicAdvance()) {
            try {
                advance(n);
            } catch (final Throwable e) {
                left[0] = n; // a failed failure-atomic advance consumed nothing
                throw e;
            }

            return;
        }

        if (n == 1) {
            try {
                if (hasNext()) {
                    nextDouble();
                }
            } catch (final Throwable e) {
                left[0] = 1;
                throw e;
            }

            return;
        }

        long rest = n;

        while (rest > 0) {
            final long recheckAt = (rest - 1) & ~1023L; // the largest multiple of 1024 below rest

            while (rest > recheckAt) {
                try {
                    if (!hasNext()) {
                        return; // the source ended inside the skip
                    }

                    nextDouble();
                } catch (final Throwable e) {
                    left[0] = rest;
                    throw e;
                }

                rest--;
            }

            if (rest > 0) {
                try {
                    if (supportsFailureAtomicAdvance()) {
                        advance(rest); // consumes nothing if it throws: rest is still to be skipped
                        return;
                    }
                } catch (final Throwable e) {
                    left[0] = rest;
                    throw e;
                }
            }
        }
    }

    /**
     * An empty DoubleIteratorEx instance that contains no elements.
     * Calling {@code hasNext()} always returns {@code false}, and calling {@code nextDouble()}
     * throws a {@link NoSuchElementException}.
     */
    @SuppressWarnings("java:S1845")
    public static final DoubleIteratorEx EMPTY = new DoubleIteratorEx() {
        @Override
        public boolean hasNext() {
            return false;
        }

        @Override
        public double nextDouble() throws NoSuchElementException {
            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long n) {
            // Do nothing.
        }

        @Override
        public long count() {
            return 0;
        }

        @Override
        public double[] toArray() {
            return N.EMPTY_DOUBLE_ARRAY;
        }

    };

    /**
     * Returns an empty DoubleIteratorEx with no elements.
     * This iterator's hasNext() will always return {@code false} and nextDouble() will throw NoSuchElementException.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIteratorEx iter = DoubleIteratorEx.empty();
     * assertFalse(iter.hasNext());
     * }</pre>
     *
     * @return an empty DoubleIteratorEx instance
     */
    @SuppressWarnings({ "java:S1845", "SameReturnValue" })
    public static DoubleIteratorEx empty() {
        return EMPTY;
    }

    /**
     * Creates a DoubleIteratorEx from the given double array.
     * Returns an empty iterator if the array is {@code null} or empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIteratorEx iter = DoubleIteratorEx.of(1.0, 2.5, 3.14);
     * assertEquals(1.0, iter.nextDouble(), 0.0);
     * }</pre>
     *
     * @param a the double array to iterate over (can be {@code null} or empty)
     * @return a DoubleIteratorEx for the given array, or empty iterator if array is null/empty
     */
    public static DoubleIteratorEx of(final double... a) {
        return N.isEmpty(a) ? EMPTY : of(a, 0, a.length);
    }

    /**
     * Creates a DoubleIteratorEx from a portion of the given double array.
     * The iterator will include elements from fromIndex (inclusive) to toIndex (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] arr = {1.0, 2.0, 3.0, 4.0, 5.0};
     * DoubleIteratorEx iter = DoubleIteratorEx.of(arr, 1, 4);
     * assertEquals(2.0, iter.nextDouble(), 0.0);   // starts at index 1
     * }</pre>
     *
     * @param a the double array to iterate over
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return a DoubleIteratorEx for the specified array range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > a.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    public static DoubleIteratorEx of(final double[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(a));

        if (fromIndex == toIndex) {
            return EMPTY;
        }

        final class ArrayIterator extends DoubleIteratorEx {
            private double[] arr;
            private int cursor;
            private final int endIndex;

            ArrayIterator(final double[] array, final int startIndex, final int endIndex) {
                arr = array;
                cursor = startIndex;
                this.endIndex = endIndex;
            }

            @Override
            public boolean hasNext() {
                if (cursor < endIndex) {
                    return true;
                }

                // Release the array once exhaustion is observed here rather than with a check on every element in
                // next(): this iterator backs every array-backed stream, so the per-element check was a hot-path cost.
                // (The bulk operations below release it themselves.)
                arr = null;
                return false;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (cursor >= endIndex) {
                    arr = null;
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return arr[cursor++];
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || cursor >= endIndex) {
                    return;
                }

                cursor = n < endIndex - cursor ? cursor + (int) n : endIndex;

                if (cursor == endIndex) {
                    arr = null;
                }
            }

            // deep review 2026-11-30 (round 8, T-2): advance(n) is a cursor move that cannot fail; called directly, without
            // the capability check of the default (as ObjIteratorEx's array iterator, round 7).
            @Override
            void advanceResumably(final long n, final long[] left) {
                advance(n);
            }

            @Override
            public long count() {
                final long ret = endIndex - cursor;
                cursor = endIndex;
                arr = null;
                return ret;
            }

            @Override
            public double[] toArray() {
                if (cursor >= endIndex) {
                    arr = null; // exhausted by next() alone: release the array here too, as count() does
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
                    arr = null;
                    return new DoubleList();
                }

                final DoubleList ret = DoubleList.of(N.copyOfRange(arr, cursor, endIndex));
                cursor = endIndex;
                arr = null;
                return ret;
            }
        }

        return new ArrayIterator(a, fromIndex, toIndex);
    }

    /**
     * Wraps a DoubleIterator as a DoubleIteratorEx.
     * If the iterator is already a DoubleIteratorEx, it is returned as-is.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iter = DoubleIterator.of(1.0, 2.0, 3.0);
     * DoubleIteratorEx iterEx = DoubleIteratorEx.of(iter);
     * }</pre>
     *
     * @param iterator the DoubleIterator to wrap (can be null)
     * @return the same instance if {@code iterator} is already a DoubleIteratorEx, a DoubleIteratorEx wrapping the given iterator, or an empty iterator if {@code iterator} is null
     */
    public static DoubleIteratorEx of(final DoubleIterator iterator) {
        if (iterator == null || iterator == DoubleIterator.EMPTY) {
            return empty();
        } else if (iterator instanceof DoubleIteratorEx) {
            return ((DoubleIteratorEx) iterator);
        }

        final IteratorEx<?> iteratorEx = iterator instanceof IteratorEx<?> ? (IteratorEx<?>) iterator : null;
        // deep review 2026-11-30 (round 8, T-2): see advanceResumably below (looked up here, once, and only for an IteratorEx)
        final boolean iterExSkipsByNext = iteratorEx != null && ObjIteratorEx.skipKind(iteratorEx) == ObjIteratorEx.SKIP_BY_NEXT;

        return new DoubleIteratorEx() {
            @Override
            public boolean hasNext() {
                return iterator.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                return iterator.nextDouble();
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                if (iteratorEx != null) {
                    iteratorEx.advance(n);
                } else {
                    super.advance(n);
                }
            }

            // deep review 2026-11-30 (round 8, T-2): as the of(Iterator) wrapper of ObjIteratorEx (round 7, step): a plain
            // DoubleIterator is never failure-atomic, so the skipped elements are counted in this wrapper's own loop, with no
            // re-check; its hasNext()/nextDouble() calls are bound statically (this anonymous class has no subclass), so the
            // loop sees only the wrapped iterator classes. A wrapped IteratorEx whose advance(n) is the next() loop takes
            // the default (the same reads); one with an advance(n) of its own is skipped by it, as before. (Unlike the
            // default walk, this loop keeps the round-7 shape: with the default's shape, step(64) over a plain source
            // measured 2.1-2.3x slower in a JVM running many stream shapes.)
            @Override
            void advanceResumably(final long n, final long[] left) {
                if (iteratorEx != null) {
                    if (iterExSkipsByNext) {
                        super.advanceResumably(n, left);
                    } else {
                        ObjIteratorEx.advanceAsBefore(this, n, left);
                    }

                    return;
                }

                long rest = n;

                try {
                    while (rest > 0 && hasNext()) {
                        nextDouble();
                        rest--;
                    }
                } catch (final Throwable e) {
                    left[0] = rest;
                    throw e;
                }
            }

            @Override
            public long count() {
                return iterator.count();
            }

            @Override
            public double[] toArray() {
                return iterator.toArray();
            }

            @Override
            public DoubleList toList() {
                return iterator.toList();
            }

            @Override
            public void closeResource() {
                ObjIteratorEx.closeResource(iterator);
            }
        };
    }

    /**
     * Creates a deferred DoubleIteratorEx, the primitive counterpart of {@link ObjIteratorEx#defer(Supplier)} (used, for
     * example, by {@code DoubleStream.defer}). The supplier is called once, on the first traversal or capability check, but not by
     * {@code advance(n)} with {@code n <= 0}, by {@code closeResource()}, which is a no-op before initialization, or, except
     * by {@code nextDouble()}, once this iterator is {@link DeferredIterator#stop() stopped}. An initialization failure is
     * cached and rethrown as it is on every later access, once this iterator is stopped only by {@code nextDouble()}. A
     * supplier that returns {@code null} or this iterator, or that accesses this iterator during initialization, fails
     * with {@link IllegalStateException}; an iterator the supplier still returns after catching that recursive-access
     * failure is closed. A {@code closeResource()} that arrives while the supplier is running is handed to the
     * initializing call: the supplied iterator is closed once the supplier returns (a failure of that close propagates
     * from that call) and this iterator then reports no elements. The supplied iterator is closed at most once.
     *
     * @param iteratorSupplier the supplier of the iterator to delegate to
     * @return a DoubleIteratorEx that initializes the supplied iterator on first use
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}
     */
    // deep review 2026-11-30 (round 6, primitive defer): typed as DeferredIterator, as ObjIteratorEx.deferEx (round 5,
    // S-12), so that its creator can stop it: DoubleStream.defer does when the deferred stream is closed.
    static DeferredIterator deferEx(final Supplier<? extends DoubleIteratorEx> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        final Holder<Supplier<? extends DoubleIteratorEx>> supplierHolder = Holder.of(iteratorSupplier);

        return new DeferredIterator() {
            private DoubleIteratorEx iter = null;
            private volatile boolean isInitialized = false;
            // deep review 2026-11-30 (round 6, primitive defer): true only while this iterator is initialized without a
            // failure and not stopped, so that hasNext() - the per-element path - needs this one volatile read for all
            // three conditions (it used to read isInitialized and the cached failure through init()). Written under
            // supplierHolder, as `stopped` is; `stopped` is read only after `ready`, so a read of `ready` that follows
            // stop()'s volatile write also sees `stopped`.
            private volatile boolean ready = false;
            private boolean stopped = false;
            private boolean isInitializing = false;
            private boolean closedWhileInitializing = false;
            private boolean resourceClosed = false;
            private Throwable initializationFailure = null;
            // deep review 2026-11-30 (round 8, T-2): for advanceResumably - 0 until it first runs, then the skipKind of the
            // supplied iterator.
            private int suppliedKind = 0;

            @Override
            public boolean hasNext() {
                if (!ready) {
                    // deep review 2026-11-30 (round 6, primitive defer): no further element once the creator has stopped
                    // this iterator (DoubleStream.defer does when the deferred stream is closed), as ObjIteratorEx.deferEx.
                    // The check comes before init(), so that an iterator first asked after the stop does not invoke the
                    // supplier and a cached supplier failure is not rethrown any more: the close wins. nextDouble()
                    // deliberately does not check it: an element that hasNext() reported before the stop is still
                    // returned.
                    if (stopped) {
                        return false;
                    }

                    init(); // initializes, or rethrows the cached failure
                }

                return iter.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                init();
                return iter.nextDouble();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                // deep review 2026-12-04 G20: a stopped iterator skips nothing (see advance(n)), so its skip cannot fail.
                // Checked before init(), as in hasNext(): a stage that asks before it skips (skip(n), step(n) ...) used to
                // invoke the supplier after the stop, or rethrow its cached failure, where hasNext() reports the end.
                if (isStopped()) {
                    return true;
                }

                init();
                return iter.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || isStopped()) { // see hasNext(); the same for the bulk reads below
                    return;
                }

                init();
                iter.advance(n);
            }

            // deep review 2026-11-30 (round 8, T-2): as advance(n), which hands the skip to the supplied iterator: its
            // resumable skip, or its own advance(n) as before if it has one and no resumable one (see
            // ObjIteratorEx.skipKind), as ObjIteratorEx.deferEx (round 7, step). The volatile `ready` is read once per
            // call (it implies initialized without a failure and not stopped, so init() is needed only before it is set):
            // with the three volatile reads of the object form, step(64) over a deferred int stream measured up to
            // 1.15-1.25x slower than r169 in a JVM running many stream shapes.
            @Override
            void advanceResumably(final long n, final long[] left) {
                if (n <= 0) {
                    return;
                }

                if (!ready) {
                    if (stopped) { // see advance(n)
                        return;
                    }

                    left[0] = n; // a failing (or failed) initialization skipped nothing
                    init();
                }

                final DoubleIteratorEx it = iter;

                if (suppliedKind == 0) {
                    suppliedKind = ObjIteratorEx.skipKind(it); // looked up once
                }

                if (suppliedKind == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                    ObjIteratorEx.advanceAsBefore(it, n, left);
                } else {
                    it.advanceResumably(n, left);
                }
            }

            @Override
            public long count() {
                if (isStopped()) {
                    return 0;
                }

                init();
                return iter.count();
            }

            @Override
            public double[] toArray() {
                if (isStopped()) {
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                init();
                return iter.toArray();
            }

            @Override
            public DoubleList toList() {
                if (isStopped()) {
                    return new DoubleList();
                }

                init();
                return iter.toList();
            }

            @Override
            void stop() {
                synchronized (supplierHolder) {
                    stopped = true;
                    ready = false;
                }
            }

            private boolean isStopped() {
                return !ready && stopped;
            }

            @Override
            public void closeResource() {
                final DoubleIteratorEx toClose;

                synchronized (supplierHolder) {
                    if (isInitializing) {
                        closedWhileInitializing = true;
                        return;
                    }
                    if (!isInitialized || resourceClosed || iter == null) {
                        return;
                    }
                    resourceClosed = true;
                    toClose = iter;
                }

                toClose.closeResource();
            }

            @SuppressWarnings("removal")
            private void init() {
                DoubleIteratorEx rejected = null;
                DoubleIteratorEx closeAfterInit = null;

                if (!isInitialized) {
                    synchronized (this) {
                        if (!isInitialized) {
                            if (isInitializing) {
                                if (initializationFailure == null) {
                                    initializationFailure = new IllegalStateException("Recursive initialization of deferred iterator");
                                }

                                throw (IllegalStateException) initializationFailure;
                            }

                            synchronized (supplierHolder) {
                                isInitializing = true;
                            }

                            try {
                                iter = supplierHolder.value().get();

                                if (iter == null) {
                                    throw new IllegalStateException("Iterator supplier returned null");
                                }

                                if (iter == this) {
                                    throw new IllegalStateException("Iterator supplier returned the deferred iterator itself");
                                }
                            } catch (final Throwable e) {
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
                                supplierHolder.setValue(null);

                                synchronized (supplierHolder) {
                                    if (initializationFailure != null) {
                                        // Detach ownership before publishing failure. Only this initializing call closes
                                        // the rejected resource; reentrant or concurrent calls must not close it again.
                                        rejected = iter;
                                        iter = null;
                                    } else if (closedWhileInitializing) {
                                        resourceClosed = true;
                                        closeAfterInit = iter;
                                        iter = EMPTY;
                                    }

                                    isInitializing = false;
                                    isInitialized = true;
                                    ready = initializationFailure == null && !stopped;
                                }
                            }
                        }
                    }
                }

                if (closeAfterInit != null) {
                    closeAfterInit.closeResource();
                }

                if (rejected != null && rejected != this) {
                    // A close callback may wait for another thread to access this iterator. Publish the failed state
                    // and release the initialization lock first, so that access can finish without waiting for cleanup.
                    try {
                        rejected.closeResource();
                    } catch (final ThreadDeath | VirtualMachineError closeFailure) {
                        // A rejected iterator exists only after the recursive-access IllegalStateException,
                        // so this fatal error is never the cached failure itself.
                        try {
                            closeFailure.addSuppressed(initializationFailure);
                        } catch (final Throwable ignored) { //NOSONAR
                            // Recording context must not replace the fatal error, even if it runs out of memory.
                        }

                        throw closeFailure;
                    } catch (final Throwable closeFailure) {
                        if (closeFailure != initializationFailure) {
                            initializationFailure.addSuppressed(closeFailure);
                        }
                    }
                }

                if (initializationFailure != null) {
                    throw StreamBase.rethrowCachedFailure(initializationFailure);
                }
            }
        };
    }

    /**
     * Creates a DoubleIteratorEx from an Iterator of Double objects.
     * Automatically unwraps Double objects to primitive doubles.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Double> iter = List.of(1.0, 2.5, 3.14).iterator();
     * DoubleIteratorEx iterEx = DoubleIteratorEx.from(iter);
     * }</pre>
     *
     * <p>The returned iterator throws {@link NullPointerException} when a {@code null} element
     * is unboxed by its next method (and so by {@code toArray()} and {@code toList()}). {@link #count()} and
     * {@link #advance(long)} do not unbox the elements they consume, so they count or skip a {@code null} element.</p>
     *
     * @param iterator the Iterator of Double objects (can be null)
     * @return a DoubleIteratorEx unwrapping the given iterator, or empty iterator if {@code iterator} is {@code null}
     */
    public static DoubleIteratorEx from(final Iterator<Double> iterator) {
        if (iterator == null || iterator == ObjIterator.<Double> empty() || iterator == ObjListIterator.<Double> empty()
                || iterator == ObjIteratorEx.<Double> empty()) {
            return empty();
        } else if (iterator instanceof DoubleIterator doubleIterator) {
            return of(doubleIterator);
        } else if (iterator instanceof PrimitiveIterator.OfDouble ofDouble) {
            final IteratorEx<?> iteratorEx = ofDouble instanceof IteratorEx<?> ? (IteratorEx<?>) ofDouble : null;

            return new DoubleIteratorEx() {
                @Override
                public boolean hasNext() {
                    return ofDouble.hasNext();
                }

                @Override
                public double nextDouble() throws NoSuchElementException {
                    return ofDouble.nextDouble();
                }

                @Override
                boolean supportsFailureAtomicAdvance() {
                    return iteratorEx != null && ObjIteratorEx.supportsFailureAtomicAdvance(iteratorEx);
                }

                @Override
                public void advance(final long n) {
                    if (n <= 0) {
                        return;
                    }

                    if (iteratorEx != null) {
                        iteratorEx.advance(n);
                    } else {
                        super.advance(n);
                    }
                }

                @Override
                public long count() {
                    if (iteratorEx != null) {
                        return iteratorEx.count();
                    }

                    return super.count();
                }

                @Override
                public void closeResource() {
                    ObjIteratorEx.closeResource(ofDouble);
                }
            };
        } else if (iterator instanceof IteratorEx<Double> iteratorEx) {

            return new DoubleIteratorEx() {
                @Override
                public boolean hasNext() {
                    return iteratorEx.hasNext();
                }

                /**
                 * {@inheritDoc}
                 *
                 * @throws NoSuchElementException if the source iterator is exhausted
                 * @throws NullPointerException if the source iterator returns {@code null}
                 */
                @Override
                public double nextDouble() throws NoSuchElementException, NullPointerException {
                    return iteratorEx.next();
                }

                @Override
                boolean supportsFailureAtomicAdvance() {
                    return ObjIteratorEx.supportsFailureAtomicAdvance(iteratorEx);
                }

                @Override
                public void advance(final long n) {
                    if (n <= 0) {
                        return;
                    }

                    iteratorEx.advance(n);
                }

                @Override
                public long count() {
                    return iteratorEx.count();
                }

                @Override
                public void closeResource() {
                    iteratorEx.closeResource();
                }
            };
        } else {
            return new DoubleIteratorEx() {
                @Override
                public boolean hasNext() {
                    return iterator.hasNext();
                }

                /**
                 * {@inheritDoc}
                 *
                 * @throws NoSuchElementException if the source iterator is exhausted
                 * @throws NullPointerException if the source iterator returns {@code null}
                 */
                @Override
                public double nextDouble() throws NoSuchElementException, NullPointerException {
                    return iterator.next();
                }

                @Override
                public void advance(long n) {
                    if (n <= 0) {
                        return;
                    }

                    while (n > 0 && iterator.hasNext()) {
                        iterator.next();
                        n--;
                    }
                }

                @Override
                public long count() {
                    if (iterator instanceof ObjIterator<?> objIter) {
                        return objIter.count();
                    } else if (iterator instanceof ObjListIterator<?> objListIter) {
                        return objListIter.count();
                    }

                    long result = 0;

                    while (iterator.hasNext()) {
                        iterator.next();
                        result++;
                    }

                    return result;
                }

                @Override
                public void closeResource() {
                    ObjIteratorEx.closeResource(iterator);
                }
            };
        }
    }

    /**
     * Advances the iterator by skipping up to {@code n} elements.
     * This default implementation calls {@link #nextDouble()} repeatedly.
     * Subclasses may override for a more efficient implementation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIteratorEx iter = DoubleIteratorEx.of(1.0, 2.0, 3.0, 4.0, 5.0);
     * iter.advance(3);
     * assertEquals(4.0, iter.nextDouble(), 0.0);
     *
     * // Non-positive values are ignored
     * DoubleIteratorEx iter2 = DoubleIteratorEx.of(1.0, 2.0);
     * iter2.advance(0);
     * assertEquals(1.0, iter2.nextDouble(), 0.0);
     *
     * // Advancing beyond available elements exhausts the iterator
     * DoubleIteratorEx iter3 = DoubleIteratorEx.of(1.0, 2.0);
     * iter3.advance(100);
     * assertFalse(iter3.hasNext());
     * }</pre>
     *
     * @param n the number of elements to skip; non-positive values are ignored
     */
    @Override
    public void advance(long n) {
        if (n <= 0) {
            return;
        }

        while (n > 0 && hasNext()) {
            nextDouble();
            n--;
        }
    }

    /**
     * Counts the remaining elements by consuming them all.
     * After this call the iterator is exhausted.
     * This default implementation calls {@link #nextDouble()} repeatedly.
     * Subclasses may override for a more efficient implementation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIteratorEx iter = DoubleIteratorEx.of(1.0, 2.0, 3.0);
     * assertEquals(3, iter.count());
     * assertFalse(iter.hasNext()); // iterator is exhausted after count()
     *
     * // Empty iterator returns 0
     * DoubleIteratorEx empty = DoubleIteratorEx.empty();
     * assertEquals(0, empty.count());
     * }</pre>
     *
     * @return the number of elements that remained before this call
     */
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
     * Closes this iterator and releases any resources it holds.
     * The default implementation is a no-op. Subclasses that hold
     * resources should override this method.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIteratorEx iter = DoubleIteratorEx.of(1.0, 2.0);
     * iter.closeResource();        // releases resources (a no-op for this implementation)
     * assertTrue(iter.hasNext());  // closeResource() does not consume elements
     *
     * // Safe to call closeResource() multiple times
     * DoubleIteratorEx iter2 = DoubleIteratorEx.of(3.0, 4.0);
     * iter2.closeResource();
     * iter2.closeResource(); // leaves the iterator unchanged
     * }</pre>
     *
     */
    @Override
    public void closeResource() {
        // Do nothing.
    }

    /**
     * The iterator that {@link #deferEx(Supplier)} creates: its creator inside this package can additionally
     * {@link #stop() stop} it.
     */
    // deep review 2026-11-30 (round 6, primitive defer): as ObjIteratorEx.DeferredIterator (round 5, S-12)
    abstract static class DeferredIterator extends DoubleIteratorEx {
        /**
         * Makes this iterator report no further elements from now on - {@link #hasNext()} returns {@code false}, and
         * the bulk reads ({@code advance}, {@code count}, {@code toArray}, {@code toList}) find nothing - whatever the
         * supplied iterator still holds, without invoking the supplier if it has not been invoked yet and without
         * rethrowing a cached failure of the supplier. Nothing is closed, and {@link #nextDouble()} is deliberately not
         * affected: an element that {@code hasNext()} reported before the stop is still returned. The stop may come
         * from another thread than the one that traverses this iterator.
         */
        abstract void stop();
    }
}
