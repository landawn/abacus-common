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

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.ImmutableCollection;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.ObjListIterator;
import com.landawn.abacus.util.cs;

/**
 * An extended iterator over objects with additional functionality.
 * This class extends {@link ObjIterator} and implements {@link IteratorEx} to provide
 * advanced iteration capabilities such as skipping elements, counting remaining elements,
 * and converting to arrays/lists.
 *
 * <p>This is an internal API marked with {@link Internal} annotation and is subject to change.
 * It provides factory methods for creating iterators from arrays, collections, and other sources,
 * as well as support for deferred initialization.
 *
 * @param <T> the type of elements returned by this iterator
 * @see ObjIterator
 * @see IteratorEx
 */
@SuppressWarnings("java:S6548")
@Internal
public abstract class ObjIteratorEx<T> extends ObjIterator<T> implements IteratorEx<T> {

    /**
     * Constructs a new ObjIteratorEx.
     * This constructor is protected to allow subclassing.
     */
    protected ObjIteratorEx() {
    }

    /** Counts a terminal stream whose iterator will be closed even if its source throws. */
    long countForTerminal() {
        return count();
    }

    /** Counts the remaining elements after a skipped prefix. A cycle can apply the skip before its total would overflow. */
    long countForTerminal(final long skipped) {
        final long total = countForTerminal();
        return total <= skipped ? 0 : total - skipped;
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

    static boolean supportsFailureAtomicAdvance(final Iterator<?> iterator) {
        if (iterator instanceof final ObjIteratorEx<?> iter) {
            return iter.supportsFailureAtomicAdvance();
        } else if (iterator instanceof final CharIteratorEx iter) {
            return iter.supportsFailureAtomicAdvance();
        } else if (iterator instanceof final ByteIteratorEx iter) {
            return iter.supportsFailureAtomicAdvance();
        } else if (iterator instanceof final ShortIteratorEx iter) {
            return iter.supportsFailureAtomicAdvance();
        } else if (iterator instanceof final IntIteratorEx iter) {
            return iter.supportsFailureAtomicAdvance();
        } else if (iterator instanceof final LongIteratorEx iter) {
            return iter.supportsFailureAtomicAdvance();
        } else if (iterator instanceof final FloatIteratorEx iter) {
            return iter.supportsFailureAtomicAdvance();
        } else if (iterator instanceof final DoubleIteratorEx iter) {
            return iter.supportsFailureAtomicAdvance();
        }
        return false;
    }

    /**
     * Internal: skips up to {@code n} elements, as {@link #advance(long)} does, for a caller that resumes the skip after a
     * failure ({@code Stream.step}, for the gap between two selected elements). A normal return means that the skip is
     * complete (or that the source ended), and {@code left[0]} is then meaningless (it need not be written). If this
     * method throws, {@code left[0]} holds how many of the {@code n} elements are still to be skipped: the number of
     * elements not consumed (an element whose read failed counts as not consumed, as in {@code Seq.step}).
     *
     * <p>Callers use this method only on an iterator whose {@link #skipKind(Iterator)} is {@link #SKIP_BY_NEXT} or
     * {@link #SKIP_RESUMABLY}; an iterator with an {@code advance(n)} of its own and no override of this method
     * ({@link #SKIP_BY_OWN_ADVANCE}) is skipped by that {@code advance(n)}, as before (see
     * {@link #advanceAsBefore(IteratorEx, long, long[])}). An override reads exactly the elements that the
     * {@code advance(n)} of its class reads, only counted: it never runs a callback on an element that
     * {@code advance(n)} passes over without one.
     *
     * <p>This default serves the iterators whose {@code advance(n)} is the inherited {@code next()} loop: a
     * failure-atomic one (see {@link #supportsFailureAtomicAdvance()}) is advanced in one call, which consumed nothing
     * if it throws, so all {@code n} elements are then left; any other is read element by element through
     * {@link #hasNext()}/{@link #next()}, as that loop reads it, the elements counted down; every time the rest is a
     * positive multiple of 1024 the capability is checked again and, once the iterator has become failure-atomic, the
     * rest is skipped by one {@code advance}, as {@code skip(n)} does.
     *
     * @param n the number of elements to skip; nothing is skipped if it is zero or negative
     * @param left a one-element array that receives, if this method throws, the number of elements still to be skipped
     */
    // deep review 2026-11-30 (round 7, step): the walk lives here, so that its call sites are shared only by the iterator
    // classes that keep this default (map, filter, peek ...), as those of the inherited IteratorEx.advance() loop are.
    // Counted in a local, in runs up to the next re-check point, and written to left[0] only on a failure: a field
    // written per element measured ~4x slower for step(64) over a plain iterator (round 5), and even one write of
    // left[0] per gap (read back by step) ~25% slower for step(2) over an in-memory source in a JVM running only that.
    // The kind of the iterator is not tested here: a per-gap class test measured 5-7x slower for map(..).step(2) in a
    // JVM that runs only that pipeline; the callers test their upstream once instead.
    // deep review 2026-11-30 (round 10, P18): the shape of round 8's primitive port (IntIteratorEx.advanceResumably ...):
    // each try block encloses one element, and a skip of exactly one element (step(2)) takes a path without a loop. With
    // one try block around the whole counted loop, object map(..).step(2) measured about 1.5x slower than before round 7
    // in a JVM running only that pipeline. The same elements are read, in the same order, with the same re-checks. In
    // this shape (2,000,000 elements, a JVM running only that pipeline): filter(..).step(3) 30.7 -> 4.8 ms, map(..).step(64)
    // 2.6 -> 1.8 ms, map(..).step(2) 9.6 -> 9.3 ms. (IteratorStream.limit keeps its own loop: see there.)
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
                    next();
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

                    next();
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
     * Internal: skips up to {@code n} elements exactly as {@link #advance(long)} does, and tells whether this iterator
     * reported its end inside the skip, for a caller that must not ask an iterator again once it has reported its end
     * there ({@code forEachPair}/{@code forEachTriple}, for the gap between two windows).
     *
     * <p>This default is {@code advance(n)}, which does not tell: it returns {@code false}, and the caller asks
     * {@link #hasNext()} as before. The wrapper of {@link #of(Iterator)} over a plain iterator, whose {@code advance(n)}
     * is a {@code hasNext()}/{@code next()} loop, tells; so do the stages that pass a skip on to their upstream
     * ({@code mapFirst}, {@code limit}, {@code skip}, {@code skipRange}, {@code appendIfEmpty}, {@code ifEmpty}, the tail
     * of {@code splitAt(Predicate)}, {@code defer}): they tell what their upstream tells (round 15). An iterator whose
     * {@code advance(n)} is the inherited {@code next()} loop ({@link #SKIP_BY_NEXT}) is skipped by
     * {@link #walkReportingEnd(long)} instead: see {@link #skipReportingEnd(ObjIteratorEx, long, int)}.
     *
     * @param n the number of elements to skip; nothing is skipped if it is zero or negative
     * @return {@code true} if this iterator reported its end inside the skip; {@code false} if the skip is complete or
     *         if that is not known
     */
    // deep review 2026-11-30 (round 14, H5); round 16: protected, so that an iterator of abacus-core outside this package
    // (the bridge of Seq.stream()) can tell it too. Not for use outside abacus-core.
    @Internal
    protected boolean advanceReportingEnd(final long n) {
        advance(n);
        return false;
    }

    /**
     * Internal: skips up to {@code n} elements by the {@code hasNext()}/{@code next()} loop of the inherited
     * {@link #advance(long)}, i.e. exactly as {@code advance(n)} of an iterator of kind {@link #SKIP_BY_NEXT} does, and
     * tells whether this iterator reported its end inside the skip. Only for such iterators: see
     * {@link #advanceReportingEnd(long)}.
     *
     * @param n the number of elements to skip; nothing is skipped if it is zero or negative
     * @return {@code true} if this iterator reported its end inside the skip
     */
    // deep review 2026-11-30 (round 14, H5): a method of the iterator, as the inherited loop is, rather than a loop in each
    // caller (the chunked gap skip of the parallel forEachPair/forEachTriple), so that the skip keeps call sites of its
    // own, apart from those that read the windows. The sequential forms walk in a loop of their own (measured faster
    // there).
    final boolean walkReportingEnd(final long n) {
        long rest = n;

        while (rest > 0 && hasNext()) {
            next();
            rest--;
        }

        return rest > 0;
    }

    /**
     * Internal: skips up to {@code n} elements of {@code upstream} exactly as {@code upstream.advance(n)} does, and tells
     * whether the upstream reported its end inside the skip: an upstream of kind {@link #SKIP_BY_NEXT} (whose
     * {@code advance(n)} is the inherited {@code next()} loop) by {@link #walkReportingEnd(long)}, the same calls counted,
     * any other by its {@link #advanceReportingEnd(long)}. For the stages that pass a skip on to their upstream.
     *
     * @param upstream the iterator to skip
     * @param n the number of elements to skip; nothing is skipped if it is zero or negative
     * @param upstreamKind {@code skipKind(upstream)}, looked up once by the caller
     * @return {@code true} if the upstream reported its end inside the skip; {@code false} if the skip is complete or if
     *         that is not known
     */
    // deep review 2026-11-30 (round 15)
    static boolean skipReportingEnd(final ObjIteratorEx<?> upstream, final long n, final int upstreamKind) {
        return upstreamKind == SKIP_BY_NEXT ? upstream.walkReportingEnd(n) : upstream.advanceReportingEnd(n);
    }

    /**
     * {@link #skipKind(Iterator)}: no class of the iterator below its {@code IteratorEx} base class ({@code ObjIteratorEx}
     * or one of the primitive {@code IntIteratorEx} ... {@code ByteIteratorEx}, if it has one) declares
     * {@code advance(long)}, so its {@code advance(n)} is the inherited {@code next()} loop; the default
     * {@code advanceResumably(long, long[])} of its base class reads the same elements.
     */
    static final int SKIP_BY_NEXT = 1;

    /**
     * {@link #skipKind(Iterator)}: the nearest class of the iterator that declares {@code advance(long)} or
     * {@code advanceResumably(long, long[])} declares {@code advanceResumably} (in this package, below
     * {@code ObjIteratorEx} or a primitive {@code IteratorEx} base class).
     */
    static final int SKIP_RESUMABLY = 2;

    /**
     * {@link #skipKind(Iterator)}: the iterator has an {@code advance(n)} of its own and no resumable one - in this package
     * (split, sliding, splitAt, cycled, combinations, the array-backed mapFirst/mapLast, indexed, boxed, a range, the
     * primitive conversions such as {@code asLongStream()} ...) or outside it (Dataset, Sheet, {@code Seq.stream()}, a
     * user's class). It is skipped by its own {@code advance(n)}, as before.
     */
    static final int SKIP_BY_OWN_ADVANCE = 3;

    // deep review 2026-11-30 (round 8, T-2): the IteratorEx base classes of this package, the object one and the seven
    // primitive ones. Each has the next() loop as its advance(n) (ObjIteratorEx inherits it from IteratorEx, the primitive
    // ones declare it) and the counted default of advanceResumably: the walk of SKIP_KINDS stops at them, and only their
    // subclasses (in this package) can skip resumably.
    private static final Class<?>[] ITERATOR_EX_BASES = { ObjIteratorEx.class, IntIteratorEx.class, LongIteratorEx.class, DoubleIteratorEx.class,
            FloatIteratorEx.class, ShortIteratorEx.class, CharIteratorEx.class, ByteIteratorEx.class };

    // deep review 2026-11-30 (round 7, step): see skipKind(Iterator). Computed once per class, by reflection.
    // deep review 2026-11-30 (round 8, T-2): one rule for the object and the primitive iterators (see ITERATOR_EX_BASES).
    private static final ClassValue<Integer> SKIP_KINDS = new ClassValue<>() {
        @Override
        protected Integer computeValue(final Class<?> type) {
            try {
                return classify(type);
            } catch (final LinkageError | SecurityException e) {
                // getDeclaredMethods() resolves the types in the signatures of every method of the class: a class that
                // cannot be inspected keeps its own advance(n), i.e. the behaviour before round 7.
                return SKIP_BY_OWN_ADVANCE;
            }
        }

        private Integer classify(final Class<?> type) {
            final String packageName = ObjIteratorEx.class.getPackageName();

            for (Class<?> cls = type; cls != null && !isIteratorExBase(cls) && cls != Object.class; cls = cls.getSuperclass()) {
                boolean declaresAdvance = false;
                boolean declaresResumable = false;

                for (final Method method : cls.getDeclaredMethods()) {
                    if (method.isSynthetic() || Modifier.isStatic(method.getModifiers())) {
                        continue;
                    }

                    final Class<?>[] params = method.getParameterTypes();

                    if ("advance".equals(method.getName()) && params.length == 1 && params[0] == long.class) {
                        declaresAdvance = true;
                    } else if ("advanceResumably".equals(method.getName()) && params.length == 2 && params[0] == long.class && params[1] == long[].class
                            && extendsIteratorExBase(cls) && packageName.equals(cls.getPackageName())) {
                        declaresResumable = true;
                    }
                }

                if (declaresResumable) {
                    return SKIP_RESUMABLY;
                } else if (declaresAdvance) {
                    return SKIP_BY_OWN_ADVANCE;
                }
            }

            return SKIP_BY_NEXT;
        }

        private boolean isIteratorExBase(final Class<?> cls) {
            for (final Class<?> base : ITERATOR_EX_BASES) {
                if (cls == base) {
                    return true;
                }
            }

            return false;
        }

        private boolean extendsIteratorExBase(final Class<?> cls) {
            for (final Class<?> base : ITERATOR_EX_BASES) {
                if (base.isAssignableFrom(cls)) {
                    return true;
                }
            }

            return false;
        }
    };

    /**
     * Returns how an iterator is skipped by a caller that resumes an interrupted skip ({@code step} of the object and the
     * primitive streams, and the stages that pass a skip on to their upstream): {@link #SKIP_BY_NEXT},
     * {@link #SKIP_RESUMABLY} or {@link #SKIP_BY_OWN_ADVANCE}. Decided by the class of the iterator (cached per class), by
     * one rule for the object and the primitive iterators; failure-atomicity stays the runtime capability
     * {@link #supportsFailureAtomicAdvance()}. Too slow for a per-gap path: a caller asks once and keeps the result.
     *
     * @param iterator the iterator to classify
     * @return the kind of skip
     */
    // deep review 2026-11-30 (round 7, step)
    static int skipKind(final Iterator<?> iterator) {
        return SKIP_KINDS.get(iterator.getClass());
    }

    /**
     * Skips {@code n} elements of an iterator of kind {@link #SKIP_BY_OWN_ADVANCE} as {@code Stream.step} did before
     * round 7: one call of its own {@code advance(n)}; if that throws, all {@code n} elements are left when the iterator
     * reported a failure-atomic advance, none otherwise (an interrupted skip counts as done).
     *
     * @param iterator the iterator to skip
     * @param n the number of elements to skip
     * @param left a one-element array that receives, if this method throws, the number of elements still to be skipped
     */
    // deep review 2026-11-30 (round 7, step)
    static void advanceAsBefore(final IteratorEx<?> iterator, final long n, final long[] left) {
        final boolean failureAtomic = supportsFailureAtomicAdvance(iterator);

        try {
            iterator.advance(n);
        } catch (final Throwable e) {
            left[0] = failureAtomic ? n : 0;
            throw e;
        }
    }

    /**
     * Returns an empty ObjIteratorEx with no elements.
     * This iterator's hasNext() will always return {@code false} and next() will throw NoSuchElementException.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIteratorEx<String> iter = ObjIteratorEx.empty();
     * assertFalse(iter.hasNext());
     * }</pre>
     *
     * @param <T> the type of elements
     * @return an empty ObjIteratorEx instance
     */
    @SuppressWarnings({ "java:S1845", "SameReturnValue" })
    public static <T> ObjIteratorEx<T> empty() {
        return BufferedIterator.EMPTY;
    }

    /**
     * Creates an ObjIteratorEx from the given array.
     * Returns an empty iterator if the array is {@code null} or empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIteratorEx<String> iter = ObjIteratorEx.of("a", "b", "c");
     * assertEquals("a", iter.next());
     * }</pre>
     *
     * @param <T> the type of elements
     * @param a the array to iterate over (can be {@code null} or empty)
     * @return an ObjIteratorEx for the given array, or empty iterator if array is null/empty
     */
    @SafeVarargs
    public static <T> ObjIteratorEx<T> of(final T... a) {
        return a == null ? empty() : of(a, 0, a.length);
    }

    /**
     * Creates an ObjIteratorEx from a portion of the given array.
     * The iterator will include elements from fromIndex (inclusive) to toIndex (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] arr = {"a", "b", "c", "d", "e"};
     * ObjIteratorEx<String> iter = ObjIteratorEx.of(arr, 1, 4);
     * assertEquals("b", iter.next());   // starts at index 1
     * }</pre>
     *
     * @param <T> the type of elements
     * @param a the array to iterate over
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return an ObjIteratorEx for the specified array range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > a.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    public static <T> ObjIteratorEx<T> of(final T[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(a));

        if (fromIndex == toIndex) {
            return empty();
        }

        final class ArrayBufferedIterator extends BufferedIterator<T> {
            private T[] arr;
            private int cursor;
            private final int endIndex;

            ArrayBufferedIterator(final T[] array, final int startIndex, final int endIndex) {
                super(endIndex - startIndex);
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
            public T next() throws NoSuchElementException {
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

            // deep review 2026-11-30 (round 7, step): advance(n) is a cursor move that cannot fail; called directly, without
            // the capability check of the default (one virtual call per gap less for step(n) over an array).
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
            public Object[] toArray() {
                if (cursor >= endIndex) {
                    arr = null; // exhausted by next() alone: release the array here too, as count() does
                    return N.EMPTY_OBJECT_ARRAY;
                }

                final Object[] ret = Arrays.copyOfRange(arr, cursor, endIndex, Object[].class);
                cursor = endIndex;
                arr = null;
                return ret;
            }

            /**
             * {@inheritDoc}
             *
             * @throws NullPointerException if {@code a} is {@code null}
             * @throws ArrayStoreException if an element cannot be stored in the component type of {@code a}
             */
            @Override
            public <A> A[] toArray(final A[] a) throws NullPointerException, ArrayStoreException {
                N.requireNonNull(a, cs.a);

                final int len = endIndex - cursor;

                if (len <= 0) {
                    arr = null;

                    if (a.length > 0) {
                        a[0] = null;
                    }

                    return a;
                }

                final A[] ret;

                if (a.length < len) {
                    ret = Arrays.copyOfRange(arr, cursor, endIndex, (Class<? extends A[]>) a.getClass());
                } else {
                    N.copy(arr, cursor, a, 0, len);

                    if (a.length > len) {
                        a[len] = null;
                    }

                    ret = a;
                }

                cursor = endIndex;
                arr = null;

                return ret;
            }

            @Override
            public List<T> toList() {
                if (cursor >= endIndex) {
                    arr = null;
                    return new ArrayList<>(0);
                }

                final List<T> ret = N.toList(arr, cursor, endIndex);
                cursor = endIndex;
                arr = null;
                return ret;
            }
        }

        return new ArrayBufferedIterator(a, fromIndex, toIndex);
    }

    /**
     * Creates an ObjIteratorEx from a Collection.
     * Returns an empty iterator if the collection is {@code null} or empty. Otherwise the collection's iterator is
     * obtained by this call; the collection's {@code size()} is not called until a bulk operation
     * ({@link #toArray()}, {@link #toList()}, ...) or {@link BufferedIterator#max()} needs a size hint, because it is not a
     * constant-time operation for every collection. The collection must not change before the returned iterator is used.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "b", "c");
     * ObjIteratorEx<String> iter = ObjIteratorEx.of(list);
     * long count = iter.count();   // count is 3
     * }</pre>
     *
     * @param <T> the type of elements
     * @param c the collection to iterate over (can be {@code null})
     * @return an ObjIteratorEx over the collection, or an empty iterator if {@code c} is {@code null} or empty
     */
    public static <T> ObjIteratorEx<T> of(final Collection<? extends T> c) {
        // An empty collection allocates neither its iterator nor the wrapper below (review 2026-11-27); the collection must
        // not change before the returned iterator is used.
        if (N.isEmpty(c)) {
            return empty();
        }

        final Iterator<? extends T> iter = c.iterator();

        if (iter == ObjIterator.empty() || iter == ObjListIterator.empty() || iter == BufferedIterator.EMPTY) {
            return empty();
        }

        final boolean exactSizeHint = c instanceof ArrayList || c instanceof ImmutableCollection;

        return new CollectionBufferedIterator<>(c, iter, exactSizeHint);
    }

    private static final class CollectionBufferedIterator<T> extends BufferedIterator<T> {
        private static final int UNRESOLVED = -1;
        private static final Class<?> ARRAYS_AS_LIST_CLASS = Arrays.asList().getClass();

        private Iterator<? extends T> iter;
        // The collection's iterator when it holds a resource (IteratorEx or AutoCloseable). `iter` is released as soon as it
        // is exhausted, so closeResource() closes this reference instead: an exhausted resource iterator is still closed,
        // as in r156 (review 2026-11-27).
        private Iterator<? extends T> closeable;
        // deep review 2026-11-30 G19: the collection's size is only a hint (for max() and for the capacity of the list that
        // toArray()/toList() drain into), so size() is called when the hint is first needed instead of when this iterator
        // is created. size() is O(n) for ConcurrentLinkedQueue/Deque, ConcurrentSkipListSet, the sub-views of a
        // TreeSet/TreeMap and filtered views: taking it up front made Stream.of(c).first() or Stream.of(c).limit(k) linear in
        // the size of c (and ran a filtered view's predicate over every element before the first one was delivered).
        // The collection is released together with `iter`; `consumed` then stands in for a hint that was never asked for.
        private Collection<? extends T> source;
        private int sizeHint = UNRESOLVED;
        private int consumed; // the number of elements taken from `iter` so far (saturating)
        private final boolean exactSizeHint;
        // deep review 2026-12-04 G19: while no element has been taken from the source, toArray()/toArray(A[]) of a
        // java.util.ArrayList or an Arrays.asList(..) list, and toList() of an ArrayList, copy it with its own toArray()
        // (one array copy; new ArrayList<>(arrayList) keeps that array) instead of draining its iterator element by element
        // into a list that toArray() then copies again: Stream.of(list).toList()/toArray()/sorted() 3-11x faster, toArray()
        // allocating half. Exactly those classes, so that no subclass's iterator() or toArray() is bypassed. Not toList()
        // of an Arrays.asList(..) list: new ArrayList<>(it) copies twice, which allocates more than the drain for up to
        // 1024 elements.
        private final boolean arrayCopyable;
        private final boolean listCopyable;

        CollectionBufferedIterator(final Collection<? extends T> source, final Iterator<? extends T> iter, final boolean exactSizeHint) {
            super(0); // max() is overridden: it reports the lazily taken size hint
            this.source = source;
            this.iter = iter;
            this.closeable = iter instanceof IteratorEx<?> || iter instanceof AutoCloseable ? iter : null;
            this.exactSizeHint = exactSizeHint;
            this.listCopyable = source.getClass() == ArrayList.class;
            this.arrayCopyable = listCopyable || source.getClass() == ARRAYS_AS_LIST_CLASS;
        }

        // Also takes the first step of the element-by-element drain through `iter` (the element is dropped: the copy holds
        // it), so that an ArrayList modified since its iterator was created fails with ConcurrentModificationException,
        // or reads as empty once its iterator reports no element, exactly as the drain does (then the drain is used).
        private boolean copyWhole(final boolean copyable, final Iterator<? extends T> it) {
            if (copyable && consumed == 0 && it.hasNext()) {
                it.next();
                return true;
            }

            return false;
        }

        /**
         * Returns the size of the source collection, taken when this method (or a bulk operation that sizes its result
         * from it) is first called. If the iterator was exhausted or closed before that, it is the number of elements
         * this iterator delivered.
         *
         * @return the source-size hint; not decremented as the iterator is consumed
         */
        @Override
        public int max() {
            return sizeHint();
        }

        private int sizeHint() {
            int hint = sizeHint;

            if (hint == UNRESOLVED) {
                final Collection<? extends T> c = source;
                hint = c == null ? consumed : Math.max(0, c.size());
                sizeHint = hint;
            }

            return hint;
        }

        private int remainingHint() {
            return Math.max(0, sizeHint() - consumed);
        }

        private void addConsumed(final long n) {
            consumed = (int) Math.min(Integer.MAX_VALUE, consumed + n);
        }

        private void release() {
            iter = null;
            source = null;
        }

        @Override
        public boolean hasNext() {
            final Iterator<? extends T> it = iter;
            if (it == null) {
                return false;
            }

            if (it.hasNext()) {
                return true;
            }

            release();
            return false;
        }

        @Override
        public T next() throws NoSuchElementException {
            final Iterator<? extends T> it = iter;
            if (it == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            try {
                final T next = it.next();
                if (consumed != Integer.MAX_VALUE) {
                    consumed++;
                }
                return next;
            } catch (final NoSuchElementException e) {
                release();
                throw e;
            }
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            final Iterator<? extends T> it = iter;
            return it == null || ObjIteratorEx.supportsFailureAtomicAdvance(it);
        }

        @Override
        public void advance(long n) {
            if (n <= 0) {
                return;
            }

            final Iterator<? extends T> it = iter;
            if (it == null) {
                return;
            }

            if (it instanceof final IteratorEx<?> iterEx) {
                final long skipped = Math.min(n, remainingHint());
                iterEx.advance(n);
                addConsumed(skipped);
            } else {
                while (n > 0 && it.hasNext()) {
                    it.next();
                    if (consumed != Integer.MAX_VALUE) {
                        consumed++;
                    }
                    n--;
                }

                if (n > 0) {
                    release();
                }
            }
        }

        // deep review 2026-11-30 (round 7, step): as advance(n) over the collection's plain iterator (never failure-atomic),
        // with the skipped elements counted, in this class's own loop (see the of(Iterator) wrapper). An IteratorEx of
        // the collection (rare: its kind is looked up per call) is read by next() if that is what its advance(n) does,
        // and otherwise skipped by advance(n), as before.
        @Override
        void advanceResumably(final long n, final long[] left) {
            final Iterator<? extends T> it = iter;

            if (it == null) {
                return;
            } else if (it instanceof final IteratorEx<?> iterEx) {
                if (skipKind(iterEx) == SKIP_BY_NEXT) {
                    super.advanceResumably(n, left);
                } else {
                    advanceAsBefore(this, n, left);
                }

                return;
            }

            long rest = n;

            try {
                while (rest > 0 && it.hasNext()) {
                    it.next();
                    if (consumed != Integer.MAX_VALUE) {
                        consumed++;
                    }
                    rest--;
                }
            } catch (final Throwable e) {
                left[0] = rest;
                throw e;
            }

            if (rest > 0) {
                release(); // the source ended inside the skip
            }
        }

        @Override
        public long count() {
            final Iterator<? extends T> it = iter;
            if (it == null) {
                return 0;
            }

            final long result;
            if (it instanceof final IteratorEx<?> iterEx) {
                result = iterEx.count();
            } else if (it instanceof final ObjIterator<?> objIter) {
                result = objIter.count();
            } else if (it instanceof final ObjListIterator<?> objListIter) {
                result = objListIter.count();
            } else {
                long cnt = 0;
                while (it.hasNext()) {
                    it.next();
                    cnt++;
                }
                result = cnt;
            }

            addConsumed(result);
            release();
            return result;
        }

        @Override
        public Object[] toArray() {
            final Iterator<? extends T> it = iter;
            if (it == null) {
                return N.EMPTY_OBJECT_ARRAY;
            }

            final Object[] result;
            if (copyWhole(arrayCopyable, it)) {
                result = source.toArray();
            } else if (it instanceof final ObjIterator<?> objIter) {
                result = objIter.toArray();
            } else if (it instanceof final ObjListIterator<?> objListIter) {
                result = objListIter.toArray();
            } else {
                result = drainToList(it).toArray();
            }

            addConsumed(result.length);
            release();
            return result;
        }

        @Override
        public <A> A[] toArray(final A[] a) {
            N.requireNonNull(a, cs.a);

            final Iterator<? extends T> it = iter;
            if (it == null) {
                if (a.length > 0) {
                    a[0] = null;
                }

                return a;
            }

            final A[] result;
            if (copyWhole(arrayCopyable, it)) {
                final Collection<? extends T> c = source;
                sizeHint(); // the number of elements copied into `a` is not known afterwards
                release(); // first, as on the drain path below: a copy that fails (ArrayStoreException) has used up the source
                return c.toArray(a);
            } else if (it instanceof final ObjIterator<?> objIter) {
                sizeHint(); // the number of elements copied into `a` is not known afterwards
                result = objIter.toArray(a);
            } else if (it instanceof final ObjListIterator<?> objListIter) {
                sizeHint();
                result = objListIter.toArray(a);
            } else {
                final List<T> list = drainToList(it);
                addConsumed(list.size());
                release();
                return list.toArray(a);
            }

            release();
            return result;
        }

        @Override
        public List<T> toList() {
            final Iterator<? extends T> it = iter;
            if (it == null) {
                return new ArrayList<>(0);
            }

            final List<T> result;
            if (copyWhole(listCopyable, it)) {
                result = new ArrayList<>(source);
            } else if (it instanceof final ObjIterator<? extends T> objIter) {
                result = (List<T>) objIter.toList();
            } else if (it instanceof final ObjListIterator<? extends T> objListIter) {
                result = (List<T>) objListIter.toList();
            } else {
                result = drainToList(it);
            }

            addConsumed(result.size());
            release();
            return result;
        }

        private List<T> drainToList(final Iterator<? extends T> it) {
            final int remainingHint = remainingHint();
            final int initialCapacity = exactSizeHint ? remainingHint : Math.min(remainingHint, 1024);
            final List<T> list = new ArrayList<>(initialCapacity);

            while (it.hasNext()) {
                list.add(it.next());
            }

            return list;
        }

        @Override
        public void closeResource() {
            final Iterator<? extends T> it = closeable;

            if (it != null) {
                closeable = null;
                release();
                ObjIteratorEx.closeResource(it);
            }
        }
    }

    /**
     * Wraps an Iterator as an ObjIteratorEx.
     * If the iterator is already an ObjIteratorEx, it is returned as-is.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a", "b", "c").iterator();
     * ObjIteratorEx<String> iterEx = ObjIteratorEx.of(iter);
     * }</pre>
     *
     * @param <T> the type of elements
     * @param iterator the Iterator to wrap (can be {@code null})
     * @return the same instance if {@code iterator} is already an ObjIteratorEx, an ObjIteratorEx wrapping the given iterator, or an empty iterator if {@code iterator} is null
     */
    public static <T> ObjIteratorEx<T> of(final Iterator<? extends T> iterator) {
        if (iterator == null || iterator == ObjIterator.empty() || iterator == ObjListIterator.empty()) {
            return empty();
        } else if (iterator instanceof ObjIteratorEx) {
            return ((ObjIteratorEx<T>) iterator);
        }

        final IteratorEx<? extends T> iterEx = iterator instanceof IteratorEx ? (IteratorEx<? extends T>) iterator : null;
        // deep review 2026-11-30 (round 7, step): see advanceResumably below (looked up here, once, and only for an IteratorEx)
        final boolean iterExSkipsByNext = iterEx != null && skipKind(iterEx) == SKIP_BY_NEXT;
        final ObjIterator<? extends T> objIter = iterator instanceof ObjIterator ? (ObjIterator<? extends T>) iterator : null;
        final ObjListIterator<? extends T> objListIter = iterator instanceof ObjListIterator ? (ObjListIterator<? extends T>) iterator : null;

        return new ObjIteratorEx<>() {
            @Override
            public boolean hasNext() {
                return iterator.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                return iterator.next();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return ObjIteratorEx.supportsFailureAtomicAdvance(iterator);
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                if (iterEx != null) {
                    iterEx.advance(n);
                } else {
                    // deep review 2026-11-30 (round 7, step): the loop of the inherited IteratorEx.advance(n), in this class
                    // (hasNext()/next() bound statically): with the shared default reached through super.advance(n),
                    // split(100).step(10) over a plain iterator (which skips through this method) measured 2-2.8x slower
                    // in a JVM running many stream shapes once step(..) stopped calling it for map/filter/plain upstreams.
                    skipPlain(n);
                }
            }

            // deep review 2026-11-30 (round 14, H5): the loop of advance(n) over a plain iterator, shared with
            // advanceReportingEnd(n): it returns how many of the n elements it could not skip. With a second copy of the
            // loop in advanceReportingEnd(n), forEachPair(3000, ..) over Stream.of(iterator) measured 1.65x slower than
            // r169; with this one about as fast (0.97x), and skip(n)/step(n)/split(..).step(n) are unchanged.
            private long skipPlain(final long n) {
                long rest = n;

                while (rest > 0 && hasNext()) {
                    next();
                    rest--;
                }

                return rest;
            }

            // deep review 2026-11-30 (round 7, step): a plain iterator is never failure-atomic, so the skipped elements are
            // counted in this wrapper's own loop, with no re-check: its hasNext()/next() calls are bound statically (this
            // anonymous class has no subclass), so the loop sees only the wrapped iterator classes, as advance(n) does
            // (the shared default walk costs two megamorphic calls per element; a loop over iterator.hasNext()/next()
            // directly measured 2-3x slower than this one for step(64) in a JVM running many stream shapes). A wrapped
            // IteratorEx whose advance(n) is the next() loop takes the default (the same reads); one with an advance(n)
            // of its own (an array-backed primitive iterator, a user's class) is skipped by it, as before.
            @Override
            void advanceResumably(final long n, final long[] left) {
                if (iterEx != null) {
                    if (iterExSkipsByNext) {
                        super.advanceResumably(n, left);
                    } else {
                        advanceAsBefore(this, n, left);
                    }

                    return;
                }

                long rest = n;

                try {
                    while (rest > 0 && hasNext()) {
                        next();
                        rest--;
                    }
                } catch (final Throwable e) {
                    left[0] = rest;
                    throw e;
                }
            }

            // deep review 2026-11-30 (round 14, H5): exactly advance(n) (the same loop over a plain iterator, the wrapped
            // IteratorEx's own advance(n) otherwise), telling whether the plain iterator reported its end inside it.
            @Override
            protected boolean advanceReportingEnd(final long n) {
                if (iterEx != null) {
                    advance(n);
                    return false;
                }

                return n > 0 && skipPlain(n) > 0;
            }

            @Override
            public long count() {
                if (iterEx != null) {
                    return iterEx.count();
                } else if (objIter != null) {
                    return objIter.count();
                } else if (objListIter != null) {
                    return objListIter.count();
                } else {
                    return super.count();
                }
            }

            @Override
            public Object[] toArray() {
                if (objIter != null) {
                    return objIter.toArray();
                } else if (objListIter != null) {
                    return objListIter.toArray();
                }

                return super.toArray();
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                if (objIter != null) {
                    return objIter.toArray(a);
                } else if (objListIter != null) {
                    return objListIter.toArray(a);
                }

                return super.toArray(a);
            }

            @Override
            public List<T> toList() {
                if (objIter != null) {
                    return (List<T>) objIter.toList();
                } else if (objListIter != null) {
                    return (List<T>) objListIter.toList();
                }

                return super.toList();
            }

            @Override
            public void closeResource() {
                ObjIteratorEx.closeResource(iterator);
            }
        };
    }

    /**
     * Creates an ObjIteratorEx from an Iterable.
     * Returns an empty iterator if the iterable is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterable<String> iterable = Arrays.asList("a", "b", "c");
     * ObjIteratorEx<String> iter = ObjIteratorEx.of(iterable);
     * iter.toList();
     * }</pre>
     *
     * @param <T> the type of elements
     * @param iterable the Iterable to iterate over (can be {@code null})
     * @return an ObjIteratorEx over the iterable, or an empty iterator if {@code iterable} is {@code null}
     */
    public static <T> ObjIteratorEx<T> of(final Iterable<? extends T> iterable) {
        return iterable == null ? ObjIteratorEx.empty() : of(iterable.iterator());
    }

    /**
     * Creates a deferred ObjIteratorEx that initializes the underlying iterator lazily.
     * The iterator is created only when traversal or capability inspection is first requested
     * (for example by {@link #hasNext()}, {@link #next()}, {@link #toList()}, {@link #toArray()},
     * a positive {@link #advance(long)}, or {@link #count()}); calling {@code advance(0)} or
     * {@link #closeResource()} before initialization does not invoke the supplier.
     * This is useful for expensive initialization operations that should only occur when actually needed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // The file is read only when iteration starts. Files.readAllLines closes the file itself.
     * ObjIteratorEx<String> iter = ObjIteratorEx.defer(() -> {
     *     try {
     *         return Files.readAllLines(Paths.get("data.txt")).iterator();
     *     } catch (IOException e) {
     *         throw new UncheckedIOException(e);
     *     }
     * });
     * // File is not opened yet, no I/O has occurred
     *
     * // Later, when iteration begins:
     * boolean shouldRead = true;
     * if (shouldRead) {
     *     iter.hasNext();   // reads the file and creates the iterator here
     *     while (iter.hasNext()) {
     *         System.out.println(iter.next());
     *     }
     * }
     * // If shouldRead is false, the file is never read.
     * }</pre>
     *
     * <p>Note: {@code closeResource()} closes the supplied iterator only when that iterator implements
     * {@link IteratorEx} or {@link AutoCloseable}. A plain {@code java.util.stream.Stream.iterator()} is neither;
     * retain and close the stream itself instead of passing such an iterator to this method.</p>
     *
     * <p>Calling {@link #closeResource()} before any traversal request is a no-op and does not invoke the supplier.</p>
     *
     * <p>A {@link #closeResource()} that arrives while the supplier is running (for example from inside the supplier)
     * is handed to the initializing call: once the supplier returns, the iterator it returned is closed and this deferred
     * iterator reports no elements. A failure of that close propagates from the traversal call that ran the supplier.
     * The supplied iterator is closed at most once by this deferred iterator.</p>
     *
     * <p>On first traversal, the returned iterator throws {@link IllegalStateException} if the
     * supplier returns {@code null} or this deferred iterator itself, or accesses this iterator while it
     * is being initialized. An exception or error from initialization (including a checked exception the supplier
     * throws without declaring it) is cached and rethrown as it is on each subsequent traversal attempt; a recursive-access failure is kept even if the
     * supplier catches it. If the supplier catches it and then fails otherwise, the recursive-access failure is thrown
     * with that later failure suppressed on it, except that a {@link VirtualMachineError} or {@link ThreadDeath} is cached
     * and thrown itself, with the recursive-access failure suppressed on it. These failures do not occur when this
     * factory creates the deferred iterator.</p>
     *
     * <p>If the supplier catches a recursive-access failure and returns a different iterator, that rejected iterator is
     * released and closed once if it implements {@link IteratorEx} or {@link AutoCloseable}. The cached failure is published
     * before cleanup, and cleanup runs outside the initialization lock, so cleanup callbacks can access the failed deferred
     * iterator. Other callers may observe the cached failure while cleanup is still running. A cleanup failure is suppressed
     * on the cached initialization failure, except that {@link ThreadDeath} and {@link VirtualMachineError} propagate from
     * the initializing call with the initialization failure suppressed on them. Subsequent traversal attempts still throw
     * the original cached initialization failure.</p>
     *
     * @param <T> the type of elements
     * @param iteratorSupplier the supplier that provides the iterator
     * @return a deferred ObjIteratorEx
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}.
     */
    public static <T> ObjIteratorEx<T> defer(final Supplier<? extends Iterator<? extends T>> iteratorSupplier) throws IllegalArgumentException {
        return deferEx(iteratorSupplier);
    }

    /**
     * Creates the deferred iterator of {@link #defer(Supplier)}, typed as {@link DeferredIterator} so that its creator
     * can {@link DeferredIterator#stop() stop} it, as {@code Stream.defer} does when the deferred stream is closed.
     *
     * @param <T> the type of elements
     * @param iteratorSupplier the supplier that provides the iterator
     * @return a deferred iterator
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}.
     */
    // deep review 2026-11-30 (round 5, S-12)
    static <T> DeferredIterator<T> deferEx(final Supplier<? extends Iterator<? extends T>> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        // Capture only this clearable holder, not the factory itself in a synthetic final field.
        final Holder<Supplier<? extends Iterator<? extends T>>> supplierHolder = Holder.of(iteratorSupplier);

        return new DeferredIterator<>() {
            private Iterator<? extends T> iter = null;
            private IteratorEx<? extends T> iterEx = null;
            private volatile boolean isInitialized = false;
            // deep review 2026-11-30 (round 5, S-12): true only while this iterator is initialized without a failure and
            // not stopped, so that hasNext() - the per-element path - needs this one volatile read for all three
            // conditions (it used to read isInitialized and the cached failure through init()). Written under
            // supplierHolder, as `stopped` is; `stopped` is read only after `ready`, so a read of `ready` that follows
            // stop()'s volatile write also sees `stopped`.
            private volatile boolean ready = false;
            private boolean stopped = false;
            private boolean isInitializing = false;
            private boolean closedWhileInitializing = false;
            private boolean resourceClosed = false;
            private Throwable initializationFailure = null;
            // deep review 2026-11-30 (round 7, step): for advanceResumably - 0 until it first runs, then the skipKind of the
            // supplied IteratorEx.
            private int suppliedKind = 0;

            @Override
            public boolean hasNext() {
                if (!ready) {
                    // deep review 2026-11-30 (round 5, S-12): no further element once the creator has stopped this
                    // iterator (Stream.defer does when the deferred stream is closed), as Seq.defer. The check comes
                    // before init(), so that an iterator first asked after the stop does not invoke the supplier and a
                    // cached supplier failure is not rethrown any more: the close wins. next() deliberately does not
                    // check it: an element that hasNext() reported before the stop is still returned.
                    if (stopped) {
                        return false;
                    }

                    init(); // initializes, or rethrows the cached failure
                }

                return iter.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                init();

                return iter.next();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                // deep review 2026-12-04 G19 (CROSS from G20): a stopped iterator skips nothing (see advance(n)), so its skip
                // cannot fail. Checked before init(), as in hasNext(): a stage that asks before it skips (skip(n), step(n)
                // ...) invoked the supplier after the stop, or rethrew its cached failure, where hasNext() reports the end.
                if (isStopped()) {
                    return true;
                }

                init();
                return ObjIteratorEx.supportsFailureAtomicAdvance(iterEx);
            }

            @Override
            public void advance(long n) {
                if (n <= 0 || isStopped()) { // see hasNext(); the same for the bulk reads below
                    return;
                }

                init();

                if (iterEx != null) {
                    iterEx.advance(n);
                } else {
                    while (n > 0 && iter.hasNext()) {
                        iter.next();
                        n--;
                    }
                }
            }

            // deep review 2026-11-30 (round 15): as advance(n), telling whether the supplied iterator reported its end inside
            // the skip: a supplied ObjIteratorEx tells what its own skip tells (see skipReportingEnd), a plain iterator is
            // read by the same loop, counted; any other IteratorEx is skipped by its own advance(n), which does not tell.
            @Override
            protected boolean advanceReportingEnd(final long n) {
                if (n <= 0 || isStopped()) {
                    return false;
                }

                init();

                if (iterEx == null) {
                    final Iterator<? extends T> it = iter;
                    long rest = n;

                    while (rest > 0 && it.hasNext()) {
                        it.next();
                        rest--;
                    }

                    return rest > 0;
                } else if (iterEx instanceof final ObjIteratorEx<?> objIterEx) {
                    if (suppliedKind == 0) {
                        suppliedKind = skipKind(iterEx); // as advanceResumably looks it up for an ObjIteratorEx
                    }

                    return skipReportingEnd(objIterEx, n, suppliedKind);
                }

                iterEx.advance(n);
                return false;
            }

            // deep review 2026-11-30 (round 7, step): as advance(n), which hands the skip to the supplied iterator: the
            // resumable skip of a supplied ObjIteratorEx (Stream.defer supplies a stream's iterator), a counting loop in
            // this class over a plain iterator, and the own advance(n) of an IteratorEx that has one and no resumable one,
            // as before (see advanceResumably).
            @Override
            void advanceResumably(final long n, final long[] left) {
                if (n <= 0 || isStopped()) { // see advance(n)
                    return;
                }

                if (!ready) {
                    left[0] = n; // a failing (or failed) initialization skipped nothing; once ready, init() cannot fail
                }

                init();

                final Iterator<? extends T> it = iter;

                if (iterEx != null) {
                    if (suppliedKind == 0) {
                        suppliedKind = skipKind(iterEx); // looked up once

                        if (suppliedKind == SKIP_RESUMABLY && !(iterEx instanceof ObjIteratorEx)) {
                            // deep review 2026-11-30 (round 8, T-2): a primitive IteratorEx with a resumable skip of its own
                            // (since round 8) is skipped by its own advance(n), as before: its resumable skip cannot be
                            // called from here, and the default walk below would read what its advance(n) may skip.
                            suppliedKind = SKIP_BY_OWN_ADVANCE;
                        }
                    }

                    if (suppliedKind == SKIP_BY_OWN_ADVANCE) {
                        advanceAsBefore(iterEx, n, left);
                    } else if (it instanceof final ObjIteratorEx<?> objIterEx) {
                        objIterEx.advanceResumably(n, left);
                    } else {
                        super.advanceResumably(n, left);
                    }
                } else {
                    long rest = n;

                    try {
                        while (rest > 0 && it.hasNext()) {
                            it.next();
                            rest--;
                        }
                    } catch (final Throwable e) {
                        left[0] = rest;
                        throw e;
                    }
                }
            }

            @Override
            public long count() {
                if (isStopped()) {
                    return 0;
                }

                init();

                if (iterEx != null) {
                    return iterEx.count();
                } else if (iter instanceof ObjIterator<?> objIter) {
                    return objIter.count();
                } else if (iter instanceof final ObjListIterator<?> objListIter) {
                    return objListIter.count();
                } else {
                    long ret = 0;

                    while (iter.hasNext()) {
                        iter.next();
                        ret++;
                    }

                    return ret;
                }
            }

            @Override
            public Object[] toArray() {
                if (isStopped()) {
                    return new Object[0];
                }

                init();

                if (iter instanceof ObjIterator<?> objIter) {
                    return objIter.toArray();
                } else if (iter instanceof final ObjListIterator<?> objListIter) {
                    return objListIter.toArray();
                }

                return drain().toArray();
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);

                if (isStopped()) {
                    return new ArrayList<T>(0).toArray(a);
                }

                init();

                if (iter instanceof ObjIterator<?> objIter) {
                    return objIter.toArray(a);
                } else if (iter instanceof final ObjListIterator<?> objListIter) {
                    return objListIter.toArray(a);
                }

                return drain().toArray(a);
            }

            @Override
            public List<T> toList() {
                if (isStopped()) {
                    return new ArrayList<>();
                }

                init();

                if (iter instanceof ObjIterator<? extends T> objIter) {
                    return (List<T>) objIter.toList();
                } else if (iter instanceof final ObjListIterator<? extends T> objListIter) {
                    return (List<T>) objListIter.toList();
                }

                return drain();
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

            // deep review 2026-11-30 G19: one copy of the loop that toArray(), toArray(A[]) and toList() each repeated.
            private List<T> drain() {
                final List<T> list = new ArrayList<>();

                while (iter.hasNext()) {
                    list.add(iter.next());
                }

                return list;
            }

            @Override
            public void closeResource() {
                // Don't force init() here. Closing a deferred iterator that was never iterated
                // should be a no-op; otherwise we'd open a resource (file/cursor/connection)
                // just to immediately close it, defeating the lazy-on-first-use contract.
                // Synchronize on supplierHolder (never held across supplier.get()) so a closeResource() racing
                // with an in-flight init() hands off closing to init() instead of leaking the opened resource.
                final Iterator<? extends T> toClose;
                final IteratorEx<? extends T> toCloseEx;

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
                    toCloseEx = iterEx;
                }

                if (toCloseEx != null) {
                    toCloseEx.closeResource();
                } else if (toClose instanceof AutoCloseable) {
                    ObjIteratorEx.closeResource(toClose);
                }
            }

            /**
             * Initializes the supplied iterator once and rethrows a cached initialization failure.
             *
             * @throws IllegalStateException if the iterator supplier returned {@code null} or this iterator, or accessed this
             *         iterator during initialization
             * @throws RuntimeException if the supplier throws during initialization; the cached failure is rethrown (a
             *         checked exception the supplier threw without declaring it is cached and rethrown as it is)
             * @throws Error if initialization cached an error, or closing a rejected iterator throws {@link ThreadDeath}
             *         or {@link VirtualMachineError}
             */
            @SuppressWarnings("removal")
            private void init() throws IllegalStateException, RuntimeException, Error {
                Iterator<? extends T> rejected = null;
                Iterator<? extends T> closeAfterInit = null;

                if (!isInitialized) {
                    synchronized (this) {
                        if (!isInitialized) {
                            // Same guards as ObjIterator.defer: a supplier that uses this iterator (re-enters init on the
                            // same thread - the lock is reentrant) or returns it recursed until StackOverflowError.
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

                                iterEx = iter instanceof IteratorEx ? (IteratorEx<T>) iter : null;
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
                                supplierHolder.setValue(null);

                                synchronized (supplierHolder) {
                                    if (initializationFailure != null) {
                                        // Detach ownership before publishing failure. Only this initializing call closes
                                        // the rejected resource; reentrant or concurrent calls must not close it again.
                                        rejected = iter;
                                        iter = null;
                                        iterEx = null;
                                    } else if (closedWhileInitializing) {
                                        resourceClosed = true;
                                        closeAfterInit = iter;
                                        // BufferedIterator.EMPTY, not a field of this class: a static EMPTY here initialized from
                                        // BufferedIterator.EMPTY would read null when BufferedIterator is initialized first.
                                        iter = BufferedIterator.EMPTY;
                                        iterEx = BufferedIterator.EMPTY;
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
                    ObjIteratorEx.closeResource(closeAfterInit);
                }

                if (rejected != null && rejected != this) {
                    // A close callback may wait for another thread to access this iterator. Publish the failed state
                    // and release the initialization lock first, so that access can finish without waiting for cleanup.
                    try {
                        ObjIteratorEx.closeResource(rejected);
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
                    // review 2026-11-26: rethrow the cached failure as it is, including a sneaky checked exception.
                    throw StreamBase.rethrowCachedFailure(initializationFailure);
                }
            }
        };
    }

    /**
     * Releases the resources held by the given object, if it is closeable.
     * If {@code iterator} implements {@link IteratorEx}, its {@link IteratorEx#closeResource()} method is
     * invoked; otherwise, if it implements {@link AutoCloseable}, its {@code close()} method is invoked.
     * Anything else (including {@code null}) is ignored.
     *
     * @param iterator the object whose resources should be released; may be {@code null}
     * @throws RuntimeException if the iterator's close operation fails; checked exceptions from
     *         {@link AutoCloseable#close()} are converted to unchecked exceptions
     */
    static void closeResource(final Object iterator) throws RuntimeException {
        if (iterator instanceof IteratorEx) {
            ((IteratorEx<?>) iterator).closeResource();
        } else if (iterator instanceof AutoCloseable) {
            try {
                ((AutoCloseable) iterator).close();
            } catch (Exception e) {
                throw StreamBase.toRuntimeException(e);
            }
        }
    }

    /**
     * Releases any resources attached to this iterator (see {@link IteratorEx#closeResource()}: the iterator is
     * not necessarily exhausted by it, but should not be used afterwards).
     * The default implementation is a no-op. Subclasses that hold
     * resources should override this method.
     */
    @Override
    public void closeResource() {
        // Do nothing.
    }

    /**
     * The iterator that {@link #defer(Supplier)} creates, as its creator inside this package gets it from
     * {@link #deferEx(Supplier)}: it can additionally be {@link #stop() stopped}.
     *
     * @param <T> the type of elements returned by this iterator
     */
    // deep review 2026-11-30 (round 5, S-12)
    abstract static class DeferredIterator<T> extends ObjIteratorEx<T> {
        /**
         * Makes this iterator report no further elements from now on - {@link #hasNext()} returns {@code false}, and
         * the bulk reads ({@code advance}, {@code count}, {@code toArray}, {@code toList}) find nothing - whatever the
         * supplied iterator still holds, without invoking the supplier if it has not been invoked yet and without
         * rethrowing a cached failure of the supplier (neither does the internal check whether this iterator skips
         * failure-atomically: a stopped iterator skips nothing). Nothing is closed, and {@link #next()} is deliberately not
         * affected: an element that {@code hasNext()} reported before the stop is still returned. The stop may come
         * from another thread than the one that traverses this iterator.
         */
        abstract void stop();
    }

    /**
     * An {@link ObjIteratorEx} backed by an in-memory source (such as an array or collection) or a
     * read-ahead buffer, used for example by {@code Stream.buffered(Iterator)} to avoid wrapping an
     * already-buffered iterator in an extra background queue.
     *
     * <p>The {@link #max()} value records the configured buffer capacity or initial source-size hint;
     * it is not a strict upper bound on total elements yielded, because queue-backed or concurrently
     * modified sources may yield more or fewer elements than {@link #max()}.
     *
     * @param <T> the type of elements returned by this iterator
     */
    abstract static class BufferedIterator<T> extends ObjIteratorEx<T> {
        /**
         * A shared empty {@link BufferedIterator} instance whose {@link #max()} reports {@code 0}.
         * {@link #hasNext()} always returns {@code false} and {@link #next()} throws
         * {@link NoSuchElementException}.
         */
        @SuppressWarnings({ "java:S1845", "rawtypes" })
        public static final BufferedIterator EMPTY = new BufferedIterator<>(0) {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public Object next() throws NoSuchElementException {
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
            public Object[] toArray() {
                return N.EMPTY_OBJECT_ARRAY;
            }

            @Override
            public <A> A[] toArray(final A[] a) throws NullPointerException {
                N.requireNonNull(a, cs.a);

                if (a.length > 0) {
                    a[0] = null;
                }

                return a;
            }

            @Override
            public List<Object> toList() {
                return new ArrayList<>(0);
            }
        };

        private final int bufferSize;

        /**
         * Constructs a BufferedIterator with the given buffer capacity or initial source-size hint.
         *
         * @param bufferSize the configured buffer capacity or initial source-size hint (see {@link #max()})
         */
        BufferedIterator(final int bufferSize) {
            this.bufferSize = bufferSize;
        }

        /**
         * Returns an empty BufferedIterator instance with no elements.
         * This iterator has no elements and all terminal operations return immediately.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * BufferedIterator<String> iter = BufferedIterator.empty();
         * iter.hasNext();   // false
         * }</pre>
         *
         * @param <T> the type of elements
         * @return an empty BufferedIterator
         */
        @SuppressWarnings({ "java:S1845", "SameReturnValue" })
        public static <T> BufferedIterator<T> empty() {
            return EMPTY;
        }

        /**
         * Returns the buffer capacity or initial source-size hint supplied at construction time. An iterator over a
         * collection overrides this method to take the hint from the collection's {@code size()} when it is first asked,
         * because {@code size()} is not a constant-time operation for every collection.
         * This value is not a strict upper bound on total elements yielded, because queue-backed or
         * concurrently modified iterators may yield more or fewer elements.
         *
         * @return the configured buffer capacity or initial source-size hint; this value is not decremented
         *         as the iterator is consumed
         */
        public int max() {
            return bufferSize;
        }
    }
}
