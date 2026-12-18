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

import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.PrimitiveIterator;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.KahanSummation;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.ObjListIterator;
import com.landawn.abacus.util.cs;

/**
 * An internal stream iterator over primitive {@code double} values. Like {@link DoubleIterator},
 * it has a mutable cursor. {@link #advance(long)} moves that cursor immediately,
 * and {@link #count()} consumes all remaining elements.
 *
 * <p>Traversal is not thread-safe unless an implementation says otherwise.
 * If you own the iterator, call {@link #closeResource()} when finished.
 * If you obtained it from a stream, close the owning stream instead.</p>
 *
 * <p>This {@link Internal} API is subject to change.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * DoubleIteratorEx iter = DoubleIteratorEx.of(1.0, 2.0, 3.0);
 * try {
 *     iter.advance(1);
 *     iter.nextDouble();   // 2.0
 * } finally {
 *     iter.closeResource();
 * }
 * }</pre>
 *
 * @see DoubleIterator
 * @see IteratorEx
 */
@SuppressWarnings("java:S6548")
@Internal
public abstract class DoubleIteratorEx extends DoubleIterator implements IteratorEx<Double> {

    /**
     * Constructs a {@code DoubleIteratorEx} for use by subclasses.
     */
    protected DoubleIteratorEx() {
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalStateException if the known result size exceeds the maximum supported array length
     */
    @Override
    public DoubleList toList() {
        if (!hasNext()) {
            return new DoubleList();
        }

        final int capacity = StreamBase.primitiveCopyCapacity(this, "array");
        final DoubleList result = capacity < 0 ? new DoubleList() : new DoubleList(capacity);
        do {
            result.add(nextDouble());
        } while (hasNext());
        return result;
    }

    /**
     * Returns the remaining size capped at Long.MAX_VALUE, {@link StreamBase#UNBOUNDED_SIZE} for
     * an infinite source, or -1 if counting requires a walk. Only a known size allows advance(n)
     * to replace n reads without bypassing callbacks. Resolving it can consume a pending skip.
     * Once {@code hasNext()} returns true, a successful size query must preserve that next
     * element unless the traversal is cancelled. A flatMap count may read it without another probe.
     */
    long remainingForCount() {
        return -1;
    }

    // Only a direct, callback-free repeat can collapse duplicate values during collection.
    StreamBase.RepeatedPrimitive<Double> repeatedSource() {
        return null;
    }

    /**
     * Adds the remaining values to a new {@link KahanSummation} in encounter order.
     * Contiguous sources can use the same accumulator without a virtual call per element.
     */
    KahanSummation drainSummation() {
        final KahanSummation result = new KahanSummation();
        while (hasNext()) {
            result.add(nextDouble());
        }

        return result;
    }

    // An unbounded terminal count may finish the first round of a cycle to learn its size.
    // A limited count must never request this because it can run callbacks beyond the limit.
    boolean coversPrefixForCount(final long length) {
        return remainingForCount() >= length;
    }

    /** Counts a terminal stream whose iterator will be closed even if its source throws. */
    long countForTerminal() {
        final long result = tryCountCycle(0, Long.MAX_VALUE, false);
        return result < 0 ? count() : result;
    }

    // Cycles and flatMap can count with a pending skip. Return -1 without consuming anything if unsupported.
    // A prefix bounds traversal (limit), while a cap alone only bounds the reported result (takeLast).
    @SuppressWarnings("unused")
    long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
        return -1;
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
     * {@code ObjIteratorEx.advanceResumably(long, long[])}: the caller starts with a non-negative {@code left[0]}. A walk that
     * observes exhaustion sets it to {@code ObjIteratorEx.END_OF_SOURCE}. If this method throws,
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
     * @param left a one-element array reporting exhaustion or the number of elements left after a failure
     */
    // deep review 2026-11-30 (round 8, T-2): ObjIteratorEx.advanceResumably (round 7, step) for double iterators. The walk
    // lives here, so that its call sites are shared only by the double iterator classes that keep this default (map, filter,
    // peek ...), as those of the inherited advance(n) loop are; counted in a local and written to left[0] only on failure or exhaustion.
    // Each try block encloses one element, and a skip of one element (step(2)) takes a path without a loop: with one try
    // block around the whole counted loop, as ObjIteratorEx had it then, map(..).step(2) measured 1.5-1.6x and map(..).step(3)
    // 1.3-1.4x slower than r169's advance(n) in a JVM running only that pipeline (in this shape: step(2) faster than r169,
    // step(3) about 1.1x, step(64) unchanged).
    void advanceResumably(final long n, final long[] left) {
        if (n <= 0) {
            return;
        }

        try {
            if (supportsFailureAtomicAdvance()) {
                advance(n);
                return;
            }
        } catch (final Throwable e) {
            left[0] = n; // Neither a failed capability check nor a failed atomic advance consumes elements.
            throw e;
        }

        if (n == 1) {
            try {
                if (hasNext()) {
                    nextDouble();
                } else {
                    left[0] = ObjIteratorEx.END_OF_SOURCE;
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
                        left[0] = ObjIteratorEx.END_OF_SOURCE;
                        return;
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
     * The shared empty iterator returned by {@link #empty()}.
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
        long remainingForCount() {
            return 0;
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
     * Returns the shared empty iterator.
     * {@link #hasNext()} always returns {@code false}, and {@link #nextDouble()} always
     * throws {@link NoSuchElementException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIteratorEx iter = DoubleIteratorEx.empty();
     * iter.hasNext();   // false
     * }</pre>
     *
     * @return the empty {@code DoubleIteratorEx}
     * @see #EMPTY
     */
    @SuppressWarnings({ "java:S1845", "SameReturnValue" })
    public static DoubleIteratorEx empty() {
        return EMPTY;
    }

    /**
     * Returns an iterator over the array in index order.
     * The iterator reads directly from the array, so changes to unread elements are visible.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] values = {1.0, 2.0, 3.0};
     * DoubleIteratorEx iter = DoubleIteratorEx.of(values);
     * iter.count();   // 3
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @return an iterator over the array, or an empty iterator if {@code a} is {@code null} or empty
     */
    public static DoubleIteratorEx of(final double... a) {
        return N.isEmpty(a) ? EMPTY : of(a, 0, a.length);
    }

    /**
     * Returns an iterator over the array from {@code fromIndex} inclusive to {@code toIndex} exclusive.
     * The iterator reads directly from the array, so changes to unread elements are visible.
     * A {@code null} array has length zero for range checks.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] values = {1.0, 2.0, 3.0};
     * DoubleIteratorEx iter = DoubleIteratorEx.of(values, 1, 3);
     * iter.nextDouble();   // 2.0
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return an iterator over the range, or an empty iterator if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex},
     *         or {@code toIndex} exceeds the array length
     */
    public static DoubleIteratorEx of(final double[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(a));

        if (fromIndex == toIndex) {
            return EMPTY;
        }

        final class ArrayIterator extends DoubleIteratorEx implements StreamBase.ArrayCursor {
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
            KahanSummation drainSummation() {
                final KahanSummation result = new KahanSummation();
                while (cursor < endIndex) {
                    result.add(arr[cursor++]);
                }

                arr = null;
                return result;
            }

            @Override
            long remainingForCount() {
                return hasNext() ? endIndex - cursor : 0;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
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
     * Returns a stream iterator that shares the supplied iterator's cursor.
     * An existing {@code DoubleIteratorEx} is returned unchanged. Otherwise the adapter
     * forwards resource cleanup to the source if it implements {@link IteratorEx}
     * or {@link AutoCloseable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iter = DoubleIterator.of(1.0, 2.0, 3.0);
     * DoubleIteratorEx iterEx = DoubleIteratorEx.of(iter);
     * }</pre>
     *
     * @param iterator the iterator to adapt, which may be {@code null}
     * @return a {@code DoubleIteratorEx} over the same source, or an empty iterator if {@code iterator} is {@code null}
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

        final class View extends DoubleIteratorEx implements StreamBase.ProbeView {
            @Override
            public Iterator<?> probeInput() {
                return iterator;
            }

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
            // re-check; its hasNext()/nextDouble() calls are bound statically (the adapter is final), so the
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

                    if (rest > 0) {
                        left[0] = ObjIteratorEx.END_OF_SOURCE;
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
        }
        return new View();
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
            public DoubleIteratorEx selectedInput() {
                return isInitialized ? iter : null;
            }

            @Override
            public DoubleIteratorEx open(final boolean next, final long n, final long[] left) {
                if (!ready) {
                    // A value reported before stop() may still be fetched by next().
                    // Other operations stop before opening or rethrowing a cached failure.
                    if (!next && stopped) {
                        return null;
                    }
                    if (left != null) {
                        left[0] = n; // A failing initialization has consumed none of the requested prefix.
                    }
                    init();
                }
                return iter;
            }

            private DoubleIteratorEx input(final boolean next, final long n, final long[] left) {
                final DoubleIteratorEx current = open(next, n, left);
                return current instanceof DeferredIterator ? ObjIteratorEx.DeferredInput.resolve(current, next, n, left) : current;
            }

            @Override
            public boolean hasNext() {
                final DoubleIteratorEx current = input(false, 0, null);
                return current != null && current.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                return input(true, 0, null).nextDouble();
            }

            @Override
            long remainingForCount() {
                final DoubleIteratorEx current = input(false, 0, null);
                return current == null ? 0 : current.remainingForCount();
            }

            @Override
            boolean coversPrefixForCount(final long length) {
                final DoubleIteratorEx current = input(false, 0, null);
                return current == null ? length == 0 : current.coversPrefixForCount(length);
            }

            @Override
            long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
                final DoubleIteratorEx current = input(false, 0, null);
                return current == null ? 0 : current.tryCountCycle(skipped, cap, prefix);
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                // deep review 2026-12-04 G20: a stopped iterator skips nothing (see advance(n)), so its skip cannot fail.
                // Checked before init(), as in hasNext(): a stage that asks before it skips (skip(n), step(n) ...) used to
                // invoke the supplier after the stop, or rethrow its cached failure, where hasNext() reports the end.
                final DoubleIteratorEx current = input(false, 0, null);
                return current == null || current.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                final DoubleIteratorEx current = n <= 0 ? null : input(false, 0, null);
                if (current != null) {
                    current.advance(n);
                }
            }

            // deep review 2026-11-30 (round 8, T-2): as advance(n), which hands the skip to the supplied iterator: its
            // resumable skip, or its own advance(n) as before if it has one and no resumable one (see
            // ObjIteratorEx.skipKind), as ObjIteratorEx.deferEx (round 7, step). The volatile `ready` is read once per
            // call (it implies initialized without a failure and not stopped, so init() is needed only before it is set):
            // with the three volatile reads of the object form, step(64) over a deferred int stream measured up to
            // 1.15-1.25x slower than r169 in a JVM running many stream shapes.
            @Override
            void advanceResumably(final long n, final long[] left) {
                final DoubleIteratorEx it = n <= 0 ? null : input(false, n, left);
                if (it == null) {
                    return;
                }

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
                final DoubleIteratorEx current = input(false, 0, null);
                return current == null ? 0 : current.count();
            }

            @Override
            public double[] toArray() {
                final DoubleIteratorEx current = input(false, 0, null);
                return current == null ? N.EMPTY_DOUBLE_ARRAY : current.toArray();
            }

            @Override
            public DoubleList toList() {
                final DoubleIteratorEx current = input(false, 0, null);
                return current == null ? new DoubleList() : current.toList();
            }

            @Override
            public void stop() {
                synchronized (supplierHolder) {
                    stopped = true;
                    ready = false;
                    StreamBase.LazyCursor.STOPS.incrementAndGet();
                }
            }

            @Override
            public void closeResource() {
                final DoubleIteratorEx current = ObjIteratorEx.DeferredInput.claim(this);
                if (current != null) {
                    current.closeResource();
                }
            }

            @Override
            public DoubleIteratorEx takeForClose() {
                // Initialization owns a resource that arrives after this close. Otherwise
                // claim each cursor once before invoking the underlying close outside the lock.
                synchronized (supplierHolder) {
                    if (isInitializing) {
                        closedWhileInitializing = true;
                        return null;
                    }
                    if (!isInitialized || resourceClosed || iter == null) {
                        return null;
                    }
                    resourceClosed = true;
                    return iter;
                }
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
                                if (StreamBase.SelectedInput.circular(this, iter)) {
                                    iter = null; // The caller still owns the circular input.
                                    throw new IllegalStateException("Recursive deferred iterator chain");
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
                                            StreamBase.addSuppressedIfDistinct(e, initializationFailure);
                                        } catch (final Throwable ignored) { //NOSONAR
                                            // Recording context must not replace the fatal error, even if it runs out of memory.
                                        }

                                        initializationFailure = e;
                                    } else {
                                        StreamBase.addSuppressedIfDistinct(initializationFailure, e);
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
                            StreamBase.addSuppressedIfDistinct(closeFailure, initializationFailure);
                        } catch (final Throwable ignored) { //NOSONAR
                            // Recording context must not replace the fatal error, even if it runs out of memory.
                        }

                        throw closeFailure;
                    } catch (final Throwable closeFailure) {
                        StreamBase.addSuppressedIfDistinct(initializationFailure, closeFailure);
                    }
                }

                if (initializationFailure != null) {
                    throw StreamBase.rethrowCachedFailure(initializationFailure);
                }
            }
        };
    }

    /**
     * Returns a stream iterator that unboxes {@link Double} values on demand.
     * The returned iterator shares the source cursor. If the source implements
     * {@link PrimitiveIterator.OfDouble}, the adapter can read primitive values directly.
     *
     * <p>Unboxing a {@code null} element in {@link #nextDouble()}, {@link #toArray()},
     * or {@link #toList()} throws {@link NullPointerException}. The adapter can
     * count or skip a {@code null} element with {@link #count()} or {@link #advance(long)}
     * without unboxing it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Double> iter = List.of(1.0, 2.5, 3.14).iterator();
     * DoubleIteratorEx iterEx = DoubleIteratorEx.from(iter);
     * }</pre>
     *
     * @param iterator the iterator to adapt, which may be {@code null}
     * @return an iterator over the unboxed values, or an empty iterator if {@code iterator} is {@code null}
     * @see #of(DoubleIterator)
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
                void advanceResumably(final long n, final long[] left) {
                    if (iteratorEx == null || ObjIteratorEx.skipKind(iteratorEx) == ObjIteratorEx.SKIP_BY_NEXT) {
                        super.advanceResumably(n, left);
                    } else {
                        ObjIteratorEx.advanceAsBefore(iteratorEx, n, left);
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
            return new Unboxed<>(iteratorEx);
        } else {
            final class View extends DoubleIteratorEx implements StreamBase.ProbeView {
                @Override
                public Iterator<?> probeInput() {
                    return iterator;
                }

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
                void advanceResumably(final long n, final long[] left) {
                    ObjIteratorEx.advanceBoxedResumably(iterator, n, left);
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
            }
            return new View();
        }
    }

    /**
     * Immediately skips up to {@code n} remaining elements. If fewer elements
     * remain, this iterator advances to the end. A nonpositive {@code n} has no effect.
     *
     * <p>The default implementation calls {@link #nextDouble()} repeatedly.
     * Subclasses may skip elements in bulk.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIteratorEx iter = DoubleIteratorEx.of(1.0, 2.0, 3.0);
     * iter.advance(1);
     * iter.nextDouble();   // 2.0
     * iter.advance(10);
     * iter.hasNext();   // false
     * }</pre>
     *
     * @param n the number of elements to skip
     * @see #skip(long)
     * @see #count()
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
     * Counts and consumes the remaining elements. On normal completion, the cursor
     * is at the end of the iteration. The default implementation calls {@link #nextDouble()}
     * repeatedly. Subclasses may count elements in bulk.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIteratorEx iter = DoubleIteratorEx.of(1.0, 2.0, 3.0);
     * iter.nextDouble();
     * iter.count();     // 2
     * iter.hasNext();   // false
     * }</pre>
     *
     * @return the number of remaining elements, or {@code 0} if none remain
     * @see #advance(long)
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
     * Releases resources held by this iterator. The default implementation does nothing.
     * Subclasses that own resources should override this method. Discard the iterator
     * after cleanup, even if it still permits reads.
     *
     * @see IteratorEx#closeResource()
     */
    @Override
    public void closeResource() {
        // Do nothing.
    }

    private static class Unboxed<I extends IteratorEx<Double>> extends DoubleIteratorEx implements StreamBase.ProbeView {
        final I source;

        Unboxed(final I source) {
            this.source = source;
        }

        @Override
        public final Iterator<?> probeInput() {
            return source;
        }

        @Override
        public boolean hasNext() {
            return source.hasNext();
        }

        /**
         * {@inheritDoc}
         *
         * @throws NoSuchElementException if the source iterator is exhausted
         * @throws NullPointerException if the source iterator returns {@code null}
         */
        @Override
        public double nextDouble() throws NoSuchElementException, NullPointerException {
            return source.next();
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return ObjIteratorEx.supportsFailureAtomicAdvance(source);
        }

        @Override
        public void advance(final long n) {
            if (n <= 0) {
                return;
            }

            source.advance(n);
        }

        @Override
        void advanceResumably(final long n, final long[] left) {
            ObjIteratorEx.advanceBoxedResumably(source, n, left);
        }

        @Override
        public long count() {
            return source.count();
        }

        @Override
        public void closeResource() {
            source.closeResource();
        }
    }

    interface Repeated extends StreamBase.RepeatedPrimitive<Double> {
        double repeatedValue();

        @Override
        default Double boxedAt(final long index) {
            return repeatedValue();
        }
    }

    static final class Ordered extends Unboxed<StreamBase.SeriesOrder<Double>> implements StreamBase.PrimitiveOrder {
        Ordered(final StreamBase.SeriesOrder<Double> order) {
            super(order);
        }

        @Override
        public StreamBase.SeriesOrder<Double> order() {
            return source;
        }

        @Override
        public double nextDouble() {
            // The last advance releases the source, so keep it locally for this read.
            final StreamBase.SeriesInput<? extends Double> values = source.values();
            final long index = source.nextIndex();
            return values instanceof Repeated repeat ? repeat.repeatedValue() : values.boxedAt(index);
        }

        @Override
        public double[] toArray() {
            final StreamBase.SeriesInput<? extends Double> values = source.values();
            if (values == null) {
                return N.EMPTY_DOUBLE_ARRAY;
            }

            final double[] result = new double[StreamBase.checkedSeriesSize(this, "array")];
            if (values instanceof Repeated repeat) {
                N.fill(result, repeat.repeatedValue());
            } else {
                for (int i = 0; i < result.length; i++) {
                    result[i] = values.boxedAt(source.remainingIndex(i));
                }
            }
            source.count();
            return result;
        }

        @Override
        public DoubleList toList() {
            return DoubleList.of(toArray());
        }

        @Override
        long remainingForCount() {
            // Inspecting an unused adapter must not detach and close its source.
            return source.loadedRemainingForCount();
        }
    }

    /**
     * The iterator that {@link #deferEx(Supplier)} creates: its creator inside this package can additionally
     * {@link #stop() stop} it.
     */
    // deep review 2026-11-30 (round 6, primitive defer): as ObjIteratorEx.DeferredIterator (round 5, S-12)
    abstract static class DeferredIterator extends DoubleIteratorEx implements ObjIteratorEx.DeferredInput<DoubleIteratorEx> {
        /**
         * Makes this iterator report no further elements from now on - {@link #hasNext()} returns {@code false}, and
         * the bulk reads ({@code advance}, {@code count}, {@code toArray}, {@code toList}) find nothing - whatever the
         * supplied iterator still holds, without invoking the supplier if it has not been invoked yet and without
         * rethrowing a cached failure of the supplier. Nothing is closed, and {@link #nextDouble()} is deliberately not
         * affected: an element that {@code hasNext()} reported before the stop is still returned. The stop may come
         * from another thread than the one that traverses this iterator.
         */
        @Override
        public abstract void stop();
    }

    // Widening cannot reject an element or run a callback. Preserve terminal size and cycle
    // accounting as well as the upstream skip progress, without boxing individual values.
    abstract static class Widened<I extends IteratorEx<?>> extends DoubleIteratorEx implements ObjIteratorEx.Widening {
        final I source;

        Widened(final I source) {
            this.source = source;
        }

        @Override
        public final IteratorEx<?> input() {
            return source;
        }

        @Override
        public final boolean hasNext() {
            return source.hasNext();
        }

        @Override
        public final long count() {
            return source.count();
        }

        @Override
        final long remainingForCount() {
            return ObjIteratorEx.wrappedSize(source);
        }

        @Override
        final boolean coversPrefixForCount(final long length) {
            return ObjIteratorEx.wrappedCoversPrefix(source, length);
        }

        @Override
        final long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
            return ObjIteratorEx.tryCountCycle(source, skipped, cap, prefix);
        }

        @Override
        final boolean supportsFailureAtomicAdvance() {
            return ObjIteratorEx.supportsFailureAtomicAdvance(source);
        }

        @Override
        public final void advance(final long n) {
            source.advance(n);
        }

        @Override
        final void advanceResumably(final long n, final long[] left) {
            ObjIteratorEx.forwardResumableAdvance(source, n, left);
        }

        @Override
        public void closeResource() {
            source.closeResource();
        }
    }
}
