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

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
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
 * <p>Each iterator takes a shallow snapshot and uses at most linear working space.
 * Calling {@code next()} creates a separate, mutable list. Changing it does not affect
 * the input or subsequent permutations. Collecting all permutations can require factorial space.</p>
 *
 * <p>A list from {@link Collections#nCopies(int, Object)} or a multiset with one distinct
 * element can stay compact during skips and counts. Ordered permutations use this shortcut
 * for built-in scalar values under natural or reverse order. If a single permutation is too
 * large for an array-backed list, {@code next()} throws {@link ArithmeticException} before
 * consuming it.</p>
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
     * <p>Skips and counts use positions directly, without creating any skipped lists.
     * If the remaining count exceeds {@link Long#MAX_VALUE}, {@code count()} throws
     * {@link ArithmeticException} without consuming the remaining permutations.
     * Copies to lists or arrays reject a known oversized result before creating any permutations.
     * Use {@link ObjIterator#limit(long)} to collect a smaller prefix.</p>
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

        final List<T> copies = repetitions(elements, null);
        return copies == null ? new PlainIterator<>(snapshot(elements)) : new RepeatedIterator<>(copies, false);
    }

    // A null comparator requests positional permutations. Only bypass sorting if comparisons
    // have no user callbacks. In particular, even a repeated reference may have a custom compareTo.
    static <T> List<T> repetitions(final Collection<T> elements, final Comparator<? super T> comparator) {
        final Collection<T> source = N.occurrenceSource(elements);
        final List<T> copies;
        if (source instanceof List<T> list && N.isCopiesList(list)) {
            copies = list;
        } else if (source instanceof Multiset<T> counts && counts.countOfDistinctElements() == 1) {
            final Multiset.Entry<T> entry = counts.entrySet().iterator().next();
            copies = Collections.nCopies(entry.count(), entry.element());
        } else {
            return null;
        }

        if (comparator == null || copies.size() < 2) {
            return copies;
        }

        final T value = copies.getFirst();
        if (N.isBuiltinScalar(value) && (comparator == N.NATURAL_COMPARATOR || comparator == N.REVERSED_COMPARATOR || comparator == Comparator.naturalOrder()
                || comparator == Comparator.reverseOrder())) {
            // Retain the JDK comparators' rejection of null.
            comparator.compare(value, value);
            return copies;
        }

        N.checkedResultSize(copies.size());
        return null;
    }

    @SuppressWarnings("unchecked")
    private static <T> T[] snapshot(final Collection<T> elements) {
        // toArray determines the snapshot length. A separate size probe can disagree.
        return (T[]) elements.toArray(new Object[0]);
    }

    private abstract static class CountedIterator<T> extends ObjIteratorEx<List<T>> {
        abstract void finish();

        @Override
        abstract long fixedBatchSize();

        @Override
        abstract long advanceBatch(long limit);

        @Override
        long sizeForCopy() {
            // Here -1 always means overflow. A smaller enclosing limit can still fit.
            final long size = fixedBatchSize();
            return size < 0 ? Long.MAX_VALUE : size;
        }

        @Override
        public long count() {
            return countForTerminal(0, Long.MAX_VALUE);
        }

        @Override
        protected long countForTerminal(final long skipped, final long cap) {
            advance(skipped);
            final long remaining = fixedBatchSize();

            if (remaining < 0 && cap == Long.MAX_VALUE) {
                throw new ArithmeticException("Permutation count exceeds Long.MAX_VALUE");
            }

            finish();
            return remaining < 0 ? cap : Math.min(cap, remaining);
        }

        @Override
        protected boolean preservesCallbacksOnCount() {
            return true;
        }

        @Override
        protected boolean countFitsInLong() {
            return fixedBatchSize() >= 0;
        }

        @Override
        protected long tryCountCyclePrefix(final long skipped, final long limit) {
            advance(skipped);
            return advanceBatch(limit);
        }

        @Override
        protected boolean canSeekWithoutTraversal() {
            return true;
        }

        @Override
        public void advance(final long n) {
            advanceBatch(n);
        }
    }

    // A permutation of n identical references always has the same contents. Keep the position
    // but allocate neither the n-element work array nor the n mixed-radix digits.
    private static final class RepeatedIterator<T> extends CountedIterator<T> {
        private List<T> copies;
        private long remaining;
        private int factors;
        private BigInteger lowerBound;
        private BigInteger consumed;

        RepeatedIterator(final List<T> copies, final boolean ordered) {
            this.copies = copies;
            if (ordered || copies.size() <= 20) {
                remaining = ordered ? 1 : Numbers.factorialExactToLong(copies.size());
            } else {
                remaining = -1;
                factors = 21;
                lowerBound = Numbers.factorialToBigInteger(factors);
                consumed = BigInteger.ZERO;
            }
        }

        @Override
        public boolean hasNext() {
            return remaining != 0;
        }

        @Override
        public List<T> next() {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final List<T> result = N.copyListContents(copies);
            advanceBatch(1);
            return result;
        }

        @Override
        void finish() {
            copies = null;
            lowerBound = null;
            consumed = null;
            remaining = 0;
        }

        @Override
        long fixedBatchSize() {
            return remaining;
        }

        @Override
        long advanceBatch(final long limit) {
            if (limit <= 0 || remaining == 0) {
                return 0;
            }
            if (remaining > 0) {
                final long skipped = Math.min(remaining, limit);
                remaining -= skipped;
                if (remaining == 0) {
                    finish();
                }
                return skipped;
            }

            // Computing n! itself can be impossible. Keep a factorial lower bound more than
            // Long.MAX_VALUE ahead of the cursor. Each extra factor adds at least 21!, enough
            // for another full skip. Once the true remainder fits, resume ordinary counting.
            consumed = consumed.add(BigInteger.valueOf(limit));
            final BigInteger left = lowerBound.subtract(consumed);
            if (left.bitLength() < Long.SIZE) {
                if (factors == copies.size()) {
                    remaining = left.longValueExact();
                    lowerBound = null;
                    consumed = null;
                } else {
                    lowerBound = lowerBound.multiply(BigInteger.valueOf(++factors));
                }
            }
            return limit;
        }
    }

    private static final class PlainIterator<T> extends CountedIterator<T> {
        private T[] items;
        private int[] steps;

        PlainIterator(final T[] items) {
            this.items = items;
            steps = new int[items.length];
        }

        @Override
        public boolean hasNext() {
            return items != null;
        }

        @Override
        public List<T> next() {
            if (items == null) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final List<T> result = N.toList(items);
            moveOne();
            return result;
        }

        // Level j inserts input element j into a permutation of its j predecessors. It
        // walks from right to left, then from left to right on the next sweep. Store
        // the number of moves as d on a leftward sweep and ~d on a rightward sweep.
        private void moveOne() {
            int shift = 0;

            for (int j = items.length - 1; j > 0; j--) {
                final int step = steps[j];

                if (step == j) {
                    steps[j] = -1;
                    shift++; // This element stays to the left of every smaller level.
                } else if (step == ~j) {
                    steps[j] = 0;
                } else {
                    final int pos = shift + (step < 0 ? ~step : j - step);
                    final int direction = step < 0 ? 1 : -1;
                    N.swap(items, pos, pos + direction);
                    steps[j] -= direction;
                    return;
                }
            }

            finish();
        }

        @Override
        void finish() {
            items = null;
            steps = null;
        }

        @Override
        long fixedBatchSize() {
            if (items == null) {
                return 0;
            }

            // The sweep distances are mixed-radix digits. Read their complements to
            // count the remaining transitions directly, even when n! exceeds a long.
            long transitions = 0;

            for (int j = 1; j < steps.length; j++) {
                final int left = j - (steps[j] < 0 ? ~steps[j] : steps[j]);

                if (transitions > (Long.MAX_VALUE - left) / (j + 1)) {
                    return -1;
                }

                transitions = transitions * (j + 1) + left;
            }

            return transitions == Long.MAX_VALUE ? -1 : transitions + 1;
        }

        @Override
        long advanceBatch(final long limit) {
            if (items == null || limit <= 0) {
                return 0;
            }

            // For short skips adjacent swaps avoid shifting a long array twice.
            if (limit <= 16) {
                int moved = 0;

                while (moved < limit && items != null) {
                    moveOne();
                    moved++;
                }

                return moved;
            }

            final long available = fixedBatchSize();

            if (available >= 0 && limit >= available) {
                finish();
                return available;
            }

            seek(limit);
            return limit;
        }

        // Add the offset from the fastest-changing level upward. Remove each affected
        // element to its own array slot, then insert it back at the new position in
        // reverse order. This works by position, even when values are equal or null.
        private void seek(long offset) {
            int level = items.length;

            while (offset != 0) {
                final int j = --level;
                final int step = steps[j];
                final int digit = step < 0 ? ~step : step;
                final int pos = step < 0 ? digit : j - digit;
                final T item = items[pos];

                System.arraycopy(items, pos + 1, items, pos, j - pos);
                items[j] = item;

                // Divide first so a Long.MAX_VALUE skip plus a nonzero digit cannot overflow.
                final int radix = j + 1;
                long next = digit + offset % radix;
                offset /= radix;

                if (next >= radix) {
                    next -= radix;
                    offset++;
                }

                // Each carry reverses the direction of this level's sweep.
                steps[j] = (step < 0) ^ ((offset & 1) != 0) ? ~(int) next : (int) next;
            }

            for (int j = level; j < items.length; j++) {
                final int pos = steps[j] < 0 ? ~steps[j] : j - steps[j];
                final T item = items[j];
                System.arraycopy(items, pos, items, pos + 1, j - pos);
                items[pos] = item;
            }
        }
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
     * <p>Elements that compare as equal in the natural ordering are treated as duplicates,
     * even when their {@link Object#equals(Object) equals} methods distinguish them.
     * For example, the list [1, 1] has only one permutation.</p>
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
     * @throws ArithmeticException if repeated elements require sorting and exceed the array length limit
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
     * are created by swapping them. While the iterator is advancing, a comparator that
     * recursively probes or reads it triggers {@link IllegalStateException}. A failed
     * comparison leaves the next permutation pending for a retry.</p>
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
     * @throws ArithmeticException if repeated elements require sorting and exceed the array length limit
     * @throws ClassCastException if {@code comparator} cannot compare elements in {@code elements}
     * @throws NullPointerException if {@code elements} contains {@code null} and {@code comparator} does not permit {@code null} arguments
     * @see #ordered(Collection)
     * @see #of(Collection)
     */
    public static <T> ObjIterator<List<T>> ordered(final Collection<T> elements, final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(elements, cs.elements);
        N.checkArgNotNull(comparator, cs.comparator);

        final List<T> copies = repetitions(elements, comparator);
        if (copies != null) {
            return new RepeatedIterator<>(copies, true);
        }

        final T[] initial = snapshot(elements);

        if (initial.length < 2) {
            return new PlainIterator<>(initial);
        }

        Arrays.sort(initial, comparator);

        return new OrderedIterator<>(initial, comparator);
    }

    // An anonymous iterator initializing a field from a local array also captures the array in
    // a synthetic field. Explicit ownership lets exhaustion release both the array and the comparator.
    private static final class OrderedIterator<T> extends ObjIteratorEx<List<T>> {
        private T[] items;
        private Comparator<? super T> comparator;
        private boolean advancePending;
        private boolean advancing;

        OrderedIterator(final T[] sorted, final Comparator<? super T> comparator) {
            items = sorted;
            this.comparator = comparator;
        }

        @Override
        public boolean hasNext() {
            if (advancePending) {
                // A nested probe could otherwise advance the same array while the outer
                // comparison is still choosing a pivot. Leave the pending step intact on failure.
                ImmutableIterator.checkSelection(advancing);
                advancing = true;
                try {
                    computeNext();
                    advancePending = false;
                } finally {
                    advancing = false;
                }
            }

            return items != null;
        }

        @Override
        public List<T> next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final List<T> result = N.toList(items);
            advancePending = true;
            return result;
        }

        // A comparison can throw. Commit one successful permutation at a time so
        // a retry through skip or limit resumes at the failed comparison.
        @Override
        long advanceBatch(final long limit) {
            if (limit <= 0 || !hasNext()) {
                return 0;
            }

            advancePending = true;
            return 1;
        }

        @Override
        public long count() {
            long count = 0;

            while (hasNext()) {
                count = Math.incrementExact(count);
                advancePending = true;
            }

            return count;
        }

        private void computeNext() {
            // The longest non-increasing suffix is already at its last permutation.
            int pivot = items.length - 2;

            while (pivot >= 0 && comparator.compare(items[pivot], items[pivot + 1]) >= 0) {
                pivot--;
            }

            if (pivot < 0) {
                items = null;
                comparator = null;
                return;
            }

            // The scan above already established that items[pivot + 1] is a valid successor.
            int successor = items.length - 1;
            while (successor > pivot + 1 && comparator.compare(items[pivot], items[successor]) >= 0) {
                successor--;
            }

            N.swap(items, pivot, successor);
            N.reverse(items, pivot + 1, items.length);
        }
    }
}
