/*
 * Copyright (C) 2008 The Guava Authors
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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;

import com.landawn.abacus.util.stream.ObjIteratorEx;

/**
 * Provides static methods for generating permutations of collections.
 * This class offers two main approaches for generating permutations:
 * <ul>
 *   <li>Plain Changes algorithm - generates all permutations in an unspecified (non-sorted) order</li>
 *   <li>Lexicographical algorithm - generates permutations in a specific order based on a comparator</li>
 * </ul>
 *
 * <p>All methods return iterators that generate permutations lazily, making them memory-efficient
 * for large collections. The generated lists are new instances and modifications to them do not
 * affect the original collection.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * List<String> items = Arrays.asList("A", "B", "C");
 * ObjIterator<List<String>> perms = PermutationIterator.of(items);
 * while (perms.hasNext()) {
 *     System.out.println(perms.next());   // Prints each permutation
 * }
 * }</pre>
 *
 * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
 *
 * @author Chris Povirk
 * @author Mike Bostock
 * @author Jared Levy
 */
public final class PermutationIterator {

    private PermutationIterator() {
    }

    /**
     * Returns an iterator over all permutations of the specified collection.
     *
     * <p>This implementation uses the Plain Changes algorithm for permutation generation,
     * described in Knuth's "The Art of Computer Programming", Volume 4, Chapter 7, Section 7.2.1.2.</p>
     *
     * <p>If the input collection contains duplicate elements, some of the generated
     * permutations will be equal. An empty collection has only one permutation: an empty list.</p>
     *
     * <p>The returned iterator generates permutations lazily and does not store all permutations
     * in memory, making it suitable for large collections.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(1, 2, 3);
     * ObjIterator<List<Integer>> perms = PermutationIterator.of(numbers);
     * // Generates all 6 permutations of [1,2,3] in Plain Changes order
     * }</pre>
     *
     * @param <T> the type of elements in the collection
     * @param elements the original collection whose elements have to be permuted
     * @return an iterator that lazily yields every permutation of the original collection,
     *         each as a new {@code List}; for an empty collection it yields a single empty list
     * @throws IllegalArgumentException if {@code elements} is {@code null}.
     * @see #ordered(Collection)
     */
    public static <T> ObjIterator<List<T>> of(final Collection<T> elements) throws IllegalArgumentException {
        N.checkArgNotNull(elements, cs.elements);

        // Snapshot sized by toArray itself; `elements` is never read again, so a collection whose size changes
        // afterwards (or between a size() and a toArray() call) cannot corrupt the permutation state.
        @SuppressWarnings("unchecked")
        final T[] items = (T[]) elements.toArray(new Object[0]);

        if (items.length == 0) {
            return singleEmptyListIterator();
        }

        return new ObjIteratorEx<>() {
            final int[] c = new int[items.length];
            final int[] o = Array.repeat(1, items.length);
            int j = Integer.MAX_VALUE;
            int hasNext = 1; // 0 = read; 1 = yes, -1 = done.

            @Override
            public boolean hasNext() {
                switch (hasNext) {
                    case -1:
                        return false;
                    case 1:
                        return true;
                    default:
                        computeNext();
                }

                return hasNext == 1;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public List<T> next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = 0;
                return N.toList(items);
            }

            private void computeNext() {
                j = items.length - 1;
                int s = 0;

                while (true) {
                    final int q = c[j] + o[j];
                    if (q < 0) {
                        switchDirection();
                        continue;
                    }

                    if (q == j + 1) {
                        if (j == 0) {
                            break;
                        }
                        s++;
                        switchDirection();
                        continue;
                    }

                    N.swap(items, j - c[j] + s, j - q + s);

                    c[j] = q;
                    break;
                }

                if (j == 0) {
                    Arrays.fill(items, null);
                    hasNext = -1;
                } else {
                    hasNext = 1;
                }
            }

            private void switchDirection() {
                o[j] = -o[j];
                j--;
            }
        };
    }

    /**
     * Returns an iterator over all permutations of the specified collection in lexicographical order
     * (with {@code null} elements ordered before non-{@code null} elements).
     * The elements must implement {@link Comparable}.
     *
     * <p>This is an implementation of the algorithm for Lexicographical Permutations Generation,
     * described in Knuth's "The Art of Computer Programming", Volume 4, Chapter 7, Section 7.2.1.2.
     * The iteration order follows the lexicographical order. This means that the first permutation
     * will be in ascending order, and the last will be in descending order.</p>
     *
     * <p>Duplicate elements are considered equal. For example, the list [1, 1] will have only
     * one permutation, instead of two. This is why the elements have to implement {@link Comparable}.</p>
     *
     * <p>An empty collection has only one permutation: an empty list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(3, 1, 2);
     * ObjIterator<List<Integer>> perms = PermutationIterator.ordered(numbers);
     * // Generates: [1,2,3], [1,3,2], [2,1,3], [2,3,1], [3,1,2], [3,2,1]
     * }</pre>
     *
     * @param <T> the type of elements in the collection; must be mutually {@link Comparable}
     * @param elements the original collection whose elements have to be permuted
     * @return an iterator that lazily yields every distinct permutation in lexicographical
     *         order; for an empty collection it yields a single empty list
     * @throws IllegalArgumentException if {@code elements} is {@code null}.
     * @throws ClassCastException if {@code elements} contains elements that are not mutually comparable
     * @see #ordered(Collection, Comparator)
     * @see #of(Collection)
     */
    public static <T extends Comparable<? super T>> ObjIterator<List<T>> ordered(final Collection<T> elements) throws IllegalArgumentException {
        return ordered(elements, Comparators.naturalOrder());
    }

    /**
     * Returns an iterator over all permutations of the specified collection using the specified
     * {@link Comparator} for establishing the lexicographical ordering.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // String permutations in alphabetical order
     * List<String> words = Arrays.asList("b", "c", "a");
     * ObjIterator<List<String>> perms = PermutationIterator.ordered(words, String::compareTo);
     * // Generates: [a,b,c], [a,c,b], [b,a,c], [b,c,a], [c,a,b], [c,b,a]
     *
     * // Handling duplicates
     * List<Integer> numbers = Arrays.asList(1, 2, 2, 1);
     * ObjIterator<List<Integer>> perms2 = PermutationIterator.ordered(numbers, Integer::compare);
     * // Generates: [1,1,2,2], [1,2,1,2], [1,2,2,1], [2,1,1,2], [2,1,2,1], [2,2,1,1]
     * }</pre>
     *
     * <p>This is an implementation of the algorithm for Lexicographical Permutations Generation,
     * described in Knuth's "The Art of Computer Programming", Volume 4, Chapter 7, Section 7.2.1.2.
     * The iteration order follows the lexicographical order defined by the comparator.</p>
     *
     * <p>Elements that compare as equal are considered identical and no new permutations
     * are created by swapping them.</p>
     *
     * <p>The {@code comparator} must not be {@code null}; use {@link #ordered(Collection)}
     * for the natural nulls-first ordering.</p>
     *
     * <p>An empty collection has only one permutation: an empty list.</p>
     *
     * @param <T> the type of elements in the collection
     * @param elements the original collection whose elements have to be permuted
     * @param comparator the comparator that defines lexicographical order; must not be {@code null}
     * @return an iterator that lazily yields every distinct permutation in the lexicographical
     *         order defined by {@code comparator}; for an empty collection it yields a single
     *         empty list
     * @throws IllegalArgumentException if {@code elements} or {@code comparator} is {@code null}.
     * @throws ClassCastException if {@code comparator} cannot compare elements in {@code elements}
     * @throws NullPointerException if {@code elements} contains {@code null} and {@code comparator} does not permit {@code null} arguments
     * @see #ordered(Collection)
     * @see #of(Collection)
     */
    public static <T> ObjIterator<List<T>> ordered(final Collection<T> elements, final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(elements, cs.elements);
        N.checkArgNotNull(comparator, cs.comparator);

        // Snapshot sized by toArray itself; `elements` is never read again, so a collection whose size changes
        // afterwards (or between a size() and a toArray() call) cannot corrupt the permutation state.
        @SuppressWarnings("unchecked")
        final T[] initial = (T[]) elements.toArray(new Object[0]);

        if (initial.length == 0) {
            return singleEmptyListIterator();
        }

        Arrays.sort(initial, comparator);

        return new ObjIteratorEx<>() {
            T[] next = initial;
            int hasNext = 1; // 0 = read; 1 = yes, -1 = done.

            @Override
            public boolean hasNext() {
                switch (hasNext) {
                    case -1:
                        return false;
                    case 1:
                        return true;
                    default:
                        computeNext();
                }

                return hasNext == 1;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public List<T> next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = 0;
                return N.toList(next);
            }

            private void computeNext() {
                if (next == null) {
                    hasNext = -1;
                    return;
                }

                final int j = findNextJ();

                if (j == -1) {
                    next = null;
                    hasNext = -1;
                    return;
                }

                final int l = findNextL(j);
                N.swap(next, j, l);
                final int n = next.length;
                N.reverse(next, j + 1, n);

                hasNext = 1;
            }

            private int findNextJ() {
                for (int k = next.length - 2; k >= 0; k--) {
                    if (comparator.compare(next[k], next[k + 1]) < 0) {
                        return k;
                    }
                }
                return -1;
            }

            private int findNextL(final int j) {
                final T ak = next[j];

                for (int l = next.length - 1; l > j; l--) {
                    if (comparator.compare(ak, next[l]) < 0) {
                        return l;
                    }
                }

                throw new AssertionError("this statement should be unreachable");
            }
        };
    }

    private static <T> ObjIterator<List<T>> singleEmptyListIterator() {
        return new ObjIteratorEx<>() {
            private boolean done = false;

            @Override
            public boolean hasNext() {
                return !done;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public List<T> next() throws NoSuchElementException {
                if (done) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                done = true;

                return new ArrayList<>(0);
            }
        };
    }
}
