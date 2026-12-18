/*
 * Copyright (c) 2026, Haiyang Li.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.landawn.abacus.util;

import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.MayReturnNull;

/**
 * Selects a value from individual arguments, arrays, iterables or iterators. All methods return
 * {@code null} for a missing or empty source.
 *
 * <p>{@link #firstNonNull(Iterator)} and {@link #lastNonNull(Iterator)} skip {@code null} elements.
 * Their counterparts in {@link N} return a {@link com.landawn.abacus.util.u.Optional} that explicitly
 * represents absence. Positional methods such as {@link #lastElement(Iterator)} preserve a selected
 * {@code null}. Use {@link N#lastElement(Iterator)} to distinguish that value from an empty source.</p>
 *
 * <p>A single traversal suffices, including for single-use sources. Selecting a non-null value from
 * {@link java.util.Collections#nCopies(int, Object)} takes constant time. A {@link Multiset} is
 * searched by distinct entry. Both optimizations also apply to plain
 * {@link ImmutableCollection#wrap(java.util.Collection)} views.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Nulls.firstNonNull(null, "b", "c");                  // returns "b"
 * Nulls.lastNonNull("a", "b", null);                   // returns "b"
 * Nulls.firstNonNull(Arrays.asList(null, null, "x"));  // returns "x"
 * Nulls.firstElement(Arrays.asList(null, "x"));        // returns null (position 0 holds null)
 * }</pre>
 *
 * @see N
 * @see Iterables
 * @see com.landawn.abacus.util.u.Optional
 */
@Beta
public final class Nulls {
    private Nulls() {
        // utility class
    }

    /**
     * Returns the first {@code non-null} element from the provided two elements.
     * If both are {@code null}, it returns {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String result = Nulls.firstNonNull("hello", "world");  // returns "hello"
     * String result2 = Nulls.firstNonNull(null, "world");    // returns "world"
     * String result3 = Nulls.firstNonNull(null, null);       // returns null
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the first element to evaluate.
     * @param b the second element to evaluate.
     * @return the first {@code non-null} element, or {@code null} if both are {@code null}.
     * @see N#firstNonNull(Object, Object) N.firstNonNull(Object, Object)
     */
    @MayReturnNull
    @Beta
    public static <T> T firstNonNull(final T a, final T b) {
        return a != null ? a : b;
    }

    /**
     * Returns the first {@code non-null} element from the provided three elements.
     * If all are {@code null}, it returns {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String result = Nulls.firstNonNull("hello", "world", "test");  // returns "hello"
     * String result2 = Nulls.firstNonNull(null, "world", "test");    // returns "world"
     * String result3 = Nulls.firstNonNull(null, null, "test");       // returns "test"
     * String result4 = Nulls.firstNonNull(null, null, null);         // returns null
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the first element to evaluate.
     * @param b the second element to evaluate.
     * @param c the third element to evaluate.
     * @return the first {@code non-null} element, or {@code null} if all are {@code null}.
     * @see N#firstNonNull(Object, Object, Object) N.firstNonNull(Object, Object, Object)
     */
    @MayReturnNull
    @Beta
    public static <T> T firstNonNull(final T a, final T b, final T c) {
        return a != null ? a : (b != null ? b : c);
    }

    /**
     * Returns the first {@code non-null} element from the provided array of elements.
     * If the array is {@code null} or empty, or all elements are {@code null}, it returns {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String result = Nulls.firstNonNull("a", "b", "c", "d");          // returns "a"
     * String result2 = Nulls.firstNonNull(null, null, "c", "d");       // returns "c"
     * String result3 = Nulls.firstNonNull(new String[] {null, null});  // returns null
     * String result4 = Nulls.firstNonNull(new String[0]);              // returns null
     * }</pre>
     *
     * <p>Calls with two or three arguments select the fixed-arity
     * {@link #firstNonNull(Object, Object)} / {@link #firstNonNull(Object, Object, Object)} overloads.
     * To invoke this overload, pass four or more arguments or an explicit array.</p>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @return the first {@code non-null} element, or {@code null} if the array is {@code null}, empty, or contains only {@code null} elements.
     * @see N#firstNonNull(Object[]) N.firstNonNull(Object[])
     */
    @MayReturnNull
    @Beta
    @SafeVarargs
    public static <T> T firstNonNull(final T... a) {
        if (a == null) {
            return null;
        }

        for (final T e : a) {
            if (e != null) {
                return e;
            }
        }

        return null;
    }

    /**
     * Returns the first {@code non-null} element from the provided iterable.
     * If the iterable is {@code null} or empty, or all elements are {@code null}, it returns {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList(null, null, "first", "second");
     * String result = Nulls.firstNonNull(list);
     * // result => "first"
     *
     * List<Integer> allNulls = Arrays.asList(null, null, null);
     * Integer result2 = Nulls.firstNonNull(allNulls);
     * // result2 => null
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @return the first {@code non-null} element, or {@code null} if the iterable is {@code null}, empty, or contains only {@code null} elements.
     * @see N#firstNonNull(Iterable) N.firstNonNull(Iterable)
     * @see N#firstNonNullOrDefault(Iterable, Object) N.firstNonNullOrDefault(Iterable, Object)
     */
    @MayReturnNull
    @Beta
    public static <T> T firstNonNull(final Iterable<? extends T> c) {
        // Null check only: N.isEmpty would call c.iterator() for non-Collection iterables, and the
        // loop below would then call it a second time, breaking single-use iterables (stream::iterator).
        if (c == null) {
            return null;
        } else if (c instanceof List<? extends T> list && CommonUtil.isCopiesList(list)) {
            return list.isEmpty() ? null : list.getFirst();
        }

        // Preserve the iterator semantics of lists such as CopyOnWriteArrayList and user subclasses.
        if (c instanceof List<? extends T> list && InternalUtil.isIndexReadable(c)) {
            for (int i = 0, size = list.size(); i < size; i++) {
                final T e = list.get(i);

                if (e != null) {
                    return e;
                }
            }

            return null;
        }

        return firstNonNull(selectionIterator(c));
    }

    // Repetition cannot affect first/last selection. Plain immutable views preserve the run order.
    static <T> Iterator<T> selectionIterator(final Iterable<T> c) {
        final Iterable<T> source = CommonUtil.occurrenceSource(c);
        if (source instanceof Multiset<T> counts) {
            return counts.distinctIterator();
        } else if (source instanceof List<T> list && CommonUtil.isCopiesList(list)) {
            return list.isEmpty() ? ObjIterator.empty() : ObjIterator.just(list.getFirst());
        }

        return source.iterator();
    }

    /**
     * Returns the first {@code non-null} element from the provided iterator.
     * If the iterator is {@code null} or empty, or all elements are {@code null}, it returns {@code null}.
     *
     * <p>Consumes the iterator through the first non-null value, leaving subsequent elements unread.
     * Exhausts the iterator if all elements are null.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList(null, "first", "second");
     * String result = Nulls.firstNonNull(list.iterator());   // returns "first"
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate.
     * @return the first {@code non-null} element, or {@code null} if the iterator is {@code null}, empty, or yields only {@code null} elements.
     * @see N#firstNonNull(Iterator) N.firstNonNull(Iterator)
     * @see N#firstNonNullOrDefault(Iterator, Object) N.firstNonNullOrDefault(Iterator, Object)
     */
    @MayReturnNull
    @Beta
    public static <T> T firstNonNull(final Iterator<? extends T> iterator) {
        if (iterator == null) {
            return null;
        }

        while (iterator.hasNext()) {
            final long copies = iterator instanceof ImmutableIterator<?> cursor ? cursor.repeatedPrefixSize() : -1;
            final T e = iterator.next();
            if (e != null) {
                return e;
            }

            // Only skip the rest of this run after proving it contains nulls.
            if (copies > 1) {
                Iterators.advance(iterator, copies - 1);
            }
        }

        return null;
    }

    /**
     * Returns the last {@code non-null} element from the provided two elements.
     * If both are {@code null}, it returns {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String result = Nulls.lastNonNull("hello", "world");  // returns "world"
     * String result2 = Nulls.lastNonNull("hello", null);    // returns "hello"
     * String result3 = Nulls.lastNonNull(null, null);       // returns null
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the first element to evaluate.
     * @param b the second element to evaluate.
     * @return the last {@code non-null} element, or {@code null} if both are {@code null}.
     * @see N#lastNonNull(Object, Object) N.lastNonNull(Object, Object)
     */
    @MayReturnNull
    @Beta
    public static <T> T lastNonNull(final T a, final T b) {
        return b != null ? b : a;
    }

    /**
     * Returns the last {@code non-null} element from the provided three elements.
     * If all are {@code null}, it returns {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String result = Nulls.lastNonNull("hello", "world", "test");  // returns "test"
     * String result2 = Nulls.lastNonNull("hello", "world", null);   // returns "world"
     * String result3 = Nulls.lastNonNull("hello", null, null);      // returns "hello"
     * String result4 = Nulls.lastNonNull(null, null, null);         // returns null
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the first element to evaluate.
     * @param b the second element to evaluate.
     * @param c the third element to evaluate.
     * @return the last {@code non-null} element, or {@code null} if all are {@code null}.
     * @see N#lastNonNull(Object, Object, Object) N.lastNonNull(Object, Object, Object)
     */
    @MayReturnNull
    @Beta
    public static <T> T lastNonNull(final T a, final T b, final T c) {
        return c != null ? c : (b != null ? b : a);
    }

    /**
     * Returns the last {@code non-null} element from the provided array of elements.
     * If the array is {@code null} or empty, or all elements are {@code null}, it returns {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String result = Nulls.lastNonNull("a", "b", "c", "d");          // returns "d"
     * String result2 = Nulls.lastNonNull("a", "b", "c", null);        // returns "c"
     * String result3 = Nulls.lastNonNull(new String[] {null, null});  // returns null
     * String result4 = Nulls.lastNonNull(new String[0]);              // returns null
     * }</pre>
     *
     * <p>Calls with two or three arguments select the fixed-arity
     * {@link #lastNonNull(Object, Object)} / {@link #lastNonNull(Object, Object, Object)} overloads.
     * To invoke this overload, pass four or more arguments or an explicit array.</p>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @return the last {@code non-null} element, or {@code null} if the array is {@code null}, empty, or contains only {@code null} elements.
     * @see N#lastNonNull(Object[]) N.lastNonNull(Object[])
     */
    @MayReturnNull
    @Beta
    @SafeVarargs
    public static <T> T lastNonNull(final T... a) {
        if (a == null) {
            return null;
        }

        for (int i = a.length - 1; i >= 0; i--) {
            final T e = a[i];
            if (e != null) {
                return e;
            }
        }

        return null;
    }

    /**
     * Returns the last {@code non-null} element from the provided iterable.
     * If the iterable is {@code null} or empty, or all elements are {@code null}, it returns {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("first", "second", null);
     * String result = Nulls.lastNonNull(list);   // returns "second"
     * List<Integer> allNulls = Arrays.asList(null, null, null);
     * Integer result2 = Nulls.lastNonNull(allNulls);   // returns null
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @return the last {@code non-null} element, or {@code null} if the iterable is {@code null}, empty, or contains only {@code null} elements.
     * @see N#lastNonNull(Iterable) N.lastNonNull(Iterable)
     * @see N#lastNonNullOrDefault(Iterable, Object) N.lastNonNullOrDefault(Iterable, Object)
     */
    @MayReturnNull
    @Beta
    public static <T> T lastNonNull(final Iterable<? extends T> c) {
        return lastOrDefault(c, null, true);
    }

    /**
     * Returns the last {@code non-null} element from the provided iterator.
     * If the iterator is {@code null} or empty, or all elements are {@code null}, it returns {@code null}.
     *
     * <p>Consumes the iterator fully, including any trailing nulls.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("first", "second", null);
     * String result = Nulls.lastNonNull(list.iterator());   // returns "second"
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate.
     * @return the last {@code non-null} element, or {@code null} if the iterator is {@code null}, empty, or yields only {@code null} elements.
     * @see N#lastNonNull(Iterator) N.lastNonNull(Iterator)
     * @see N#lastNonNullOrDefault(Iterator, Object) N.lastNonNullOrDefault(Iterator, Object)
     */
    @MayReturnNull
    @Beta
    public static <T> T lastNonNull(final Iterator<? extends T> iterator) {
        return lastOrDefault(iterator, null, true);
    }

    /**
     * Returns the first element of the provided array.
     *
     * A leading {@code null} and an empty or missing array all yield {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Nulls.firstElement(new String[] {"a", "b"});   // returns "a"
     * Nulls.firstElement(new String[] {null, "b"});  // returns null (index 0 holds null)
     * Nulls.firstElement(new String[0]);             // returns null (empty)
     * Nulls.firstElement((String[]) null);           // returns null
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array to read.
     * @return the first element, which may itself be {@code null}, or {@code null} if the array is {@code null} or empty.
     * @see #firstNonNull(Object[])
     * @see N#firstOrNullIfEmpty(Object[]) N.firstOrNullIfEmpty(Object[])
     */
    @MayReturnNull
    @Beta
    public static <T> T firstElement(final T[] a) {
        return a == null || a.length == 0 ? null : a[0];
    }

    /**
     * Returns the first element of the provided iterable.
     *
     * A leading {@code null} and an empty or missing iterable all yield {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Nulls.firstElement(Arrays.asList("a", "b"));   // returns "a"
     * Nulls.firstElement(Arrays.asList(null, "b"));  // returns null (first element is null)
     * Nulls.firstElement(Collections.emptyList());   // returns null (empty)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable to read.
     * @return the first element, which may itself be {@code null}, or {@code null} if the iterable is {@code null} or empty.
     * @see #firstNonNull(Iterable)
     * @see N#firstOrNullIfEmpty(Iterable) N.firstOrNullIfEmpty(Iterable)
     */
    @MayReturnNull
    @Beta
    public static <T> T firstElement(final Iterable<? extends T> c) {
        if (c == null) {
            return null;
        }

        if (c instanceof List<? extends T> list && InternalUtil.isIndexReadable(c)) {
            return list.isEmpty() ? null : list.get(0);
        }

        return firstElement(c.iterator());
    }

    /**
     * Returns the first element of the provided iterator.
     *
     * Consumes at most one element. A leading {@code null} and an empty or missing iterator all yield {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Nulls.firstElement(Arrays.asList("a", "b").iterator());   // returns "a"
     * Nulls.firstElement(Arrays.asList(null, "b").iterator());  // returns null (first element is null)
     * Nulls.firstElement(Collections.emptyIterator());          // returns null (empty)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator to read.
     * @return the first element, which may itself be {@code null}, or {@code null} if the iterator is {@code null} or empty.
     * @see #firstNonNull(Iterator)
     * @see N#firstOrNullIfEmpty(Iterator) N.firstOrNullIfEmpty(Iterator)
     */
    @MayReturnNull
    @Beta
    public static <T> T firstElement(final Iterator<? extends T> iterator) {
        return iterator != null && iterator.hasNext() ? iterator.next() : null;
    }

    /**
     * Returns the last element of the provided array.
     *
     * A trailing {@code null} and an empty or missing array all yield {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Nulls.lastElement(new String[] {"a", "b"});   // returns "b"
     * Nulls.lastElement(new String[] {"a", null});  // returns null (last index holds null)
     * Nulls.lastElement(new String[0]);             // returns null (empty)
     * Nulls.lastElement((String[]) null);           // returns null
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array to read.
     * @return the last element, which may itself be {@code null}, or {@code null} if the array is {@code null} or empty.
     * @see #lastNonNull(Object[])
     * @see N#lastOrNullIfEmpty(Object[]) N.lastOrNullIfEmpty(Object[])
     */
    @MayReturnNull
    @Beta
    public static <T> T lastElement(final T[] a) {
        return a == null || a.length == 0 ? null : a[a.length - 1];
    }

    /**
     * Returns the last element of the provided iterable.
     *
     * A trailing {@code null} and an empty or missing iterable all yield {@code null}.
     * Uses the tail of a list, a descending iterator or a reversed view when available.
     * Otherwise traverses the iterable once in encounter order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Nulls.lastElement(Arrays.asList("a", "b"));   // returns "b"
     * Nulls.lastElement(Arrays.asList("a", null));  // returns null (last element is null)
     * Nulls.lastElement(Collections.emptyList());   // returns null (empty)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable to read.
     * @return the last element, which may itself be {@code null}, or {@code null} if the iterable is {@code null} or empty.
     * @see #lastNonNull(Iterable)
     * @see N#lastOrNullIfEmpty(Iterable) N.lastOrNullIfEmpty(Iterable)
     */
    @MayReturnNull
    @Beta
    public static <T> T lastElement(final Iterable<? extends T> c) {
        return lastOrDefault(c, null, false);
    }

    @MayReturnNull
    static <T> T lastOrDefault(final Iterable<? extends T> c, final T defaultValue, final boolean skipNulls) {
        if (c == null) {
            return defaultValue;
        }

        final Iterable<? extends T> source = CommonUtil.occurrenceSource(c);
        if (source instanceof List<? extends T> list) {
            if (CommonUtil.isCopiesList(list)) {
                final T e = list.isEmpty() ? defaultValue : list.getFirst();
                return skipNulls && e == null ? defaultValue : e;
            }

            if (!skipNulls && list.getClass() == LinkedList.class) {
                return list.isEmpty() ? defaultValue : list.getLast();
            }

            if (InternalUtil.isIndexReadable(list)) {
                for (int i = list.size() - 1; i >= 0; i--) {
                    final T e = list.get(i);
                    if (!skipNulls || e != null) {
                        return e;
                    }
                }

                return defaultValue;
            }
        }

        final Iterator<T> descending = CommonUtil.getDescendingIteratorIfPossible(source);
        if (descending != null) {
            if (!skipNulls) {
                return descending.hasNext() ? descending.next() : defaultValue;
            }

            final T e = firstNonNull(descending);
            return e == null ? defaultValue : e;
        }

        return lastByTraversal(source, defaultValue, skipNulls);
    }

    @MayReturnNull
    private static <T> T lastByTraversal(final Iterable<? extends T> source, final T defaultValue, final boolean skipNulls) {
        if (source instanceof List<? extends T> list) {
            final ListIterator<? extends T> iter = CommonUtil.reverseCursor(list, list.size(), true);

            if (iter != null) {
                while (iter.hasPrevious()) {
                    final T e = iter.previous();
                    if (!skipNulls || e != null) {
                        return e;
                    }
                }

                return defaultValue;
            }
        }

        return lastOrDefault(selectionIterator(source), defaultValue, skipNulls);
    }

    /**
     * Returns the last element of the provided iterator.
     *
     * Consumes the iterator fully. A trailing {@code null} and an empty or missing iterator all yield {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Nulls.lastElement(Arrays.asList("a", "b").iterator());   // returns "b"
     * Nulls.lastElement(Arrays.asList("a", null).iterator());  // returns null (last element is null)
     * Nulls.lastElement(Collections.emptyIterator());          // returns null (empty)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator to read.
     * @return the last element, which may itself be {@code null}, or {@code null} if the iterator is {@code null} or empty.
     * @see #lastNonNull(Iterator)
     * @see N#lastOrNullIfEmpty(Iterator) N.lastOrNullIfEmpty(Iterator)
     */
    @MayReturnNull
    @Beta
    public static <T> T lastElement(final Iterator<? extends T> iterator) {
        return lastOrDefault(iterator, null, false);
    }

    @MayReturnNull
    static <T> T lastOrDefault(final Iterator<? extends T> iterator, final T defaultValue, final boolean skipNulls) {
        if (iterator == null) {
            return defaultValue;
        }

        if (iterator instanceof ImmutableIterator<? extends T> cursor) {
            return lastFromBatches(cursor, defaultValue, skipNulls);
        }

        T result = defaultValue;
        while (iterator.hasNext()) {
            final T e = iterator.next();
            if (!skipNulls || e != null) {
                result = e;
            }
        }

        return result;
    }

    @MayReturnNull
    private static <T> T lastFromBatches(final ImmutableIterator<? extends T> iterator, final T defaultValue, final boolean skipNulls) {
        if (!iterator.hasNext()) {
            return defaultValue;
        }

        final boolean batched = Iterators.hasTailBatches(iterator);
        if (batched && !skipNulls) {
            final long fixed = iterator.fixedBatchSize();
            if (fixed > 1) {
                iterator.advanceBatch(fixed - 1);
                return iterator.next();
            }
        }

        T result = defaultValue;
        do {
            // A positional lookup can discard everything before the tail of a known cycle.
            // A non-null lookup must also consider earlier values when that tail is null.
            if (batched) {
                final long count = skipNulls ? iterator.repeatedPrefixSize() : Iterators.tailPrefix(iterator, 1, 0);
                if (count > 1) {
                    Iterators.advance(iterator, count - 1);
                }
            }

            final T e = iterator.next();
            if (!skipNulls || e != null) {
                result = e;
            }
        } while (iterator.hasNext());

        return result;
    }

}
