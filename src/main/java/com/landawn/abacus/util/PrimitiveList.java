/*
 * Copyright (c) 2015, Haiyang Li.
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

import java.io.Serial;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.RandomAccess;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.IntToLongFunction;

import com.landawn.abacus.annotation.Beta;

/**
 * Base class for mutable, resizable lists backed by primitive arrays. The built-in
 * lists provide primitive accessors and iterators. Indexed access and removal from
 * the end take constant time. Appending takes amortized constant time. Insertion
 * and removal elsewhere shift the following elements.
 *
 * <p>The array constructors and {@code of} factories of the built-in lists share
 * storage with the input until the list replaces its backing array. Use {@code copyOf}
 * for independent storage. {@link #toArray()} and serialization include only the first
 * {@link #size()} elements. Use {@link #boxed()} for a mutable list of boxed values
 * and {@link #trimToSize()} to release unused capacity.</p>
 *
 * <pre>{@code
 * IntList values = IntList.of(1, 2, 1);
 * IntList other = IntList.of(1, 1, 1);
 * values.containsAll(other);          // true
 * values.intersection(other);         // [1, 1]
 * values.difference(other);           // [2]
 * values.symmetricDifference(other);  // [2, 1]
 * List<Integer> boxed = values.boxed();
 * int[] copy = values.toArray();
 *
 * IntList numbers = IntList.range(0, 5);
 * numbers.moveRange(1, 3, 3);           // [0, 3, 4, 1, 2]
 * numbers.copy(numbers.size(), -1, -2); // [2, 4, 0]
 * }</pre>
 *
 * <p>Membership checks ignore duplicate counts. Intersection, difference and symmetric
 * difference match occurrences one for one. Floating-point equality and ordering follow
 * {@link Float#compare(float, float)} and {@link Double#compare(double, double)}.
 * All NaNs compare equal, and negative zero precedes positive zero. For booleans,
 * {@code false} precedes {@code true}.</p>
 *
 * <p>Indices are zero-based. Ranges include the start and exclude the end.
 * {@link #copy(int, int, int)} and the range overloads of {@code forEach} also support
 * reverse traversal. On an empty list, {@code first()} and {@code last()} return
 * empty primitive optionals, while {@code getFirst()} and {@code getLast()} throw
 * {@link NoSuchElementException}.</p>
 *
 * <p>These lists are unsynchronized. Publish them safely to concurrent readers and
 * coordinate access externally when a thread can modify the list or its backing array.
 * Iterators do not detect concurrent modifications.</p>
 *
 * <p>All eight built-in implementations are final. Custom implementations can extend this
 * class directly. The default conversions use {@link #createSetSupplier()} and
 * {@link #createMultisetSupplier()}. Subclasses can also use {@link #createListSupplier()},
 * {@link #createMapSupplier()} and {@link #needToSet(int, int)}.</p>
 *
 * @param <B> the boxed element type, such as {@link Integer}
 * @param <A> the primitive array type, such as {@code int[]}
 * @param <L> the concrete list type, such as {@link IntList}
 * @see BooleanList
 * @see ByteList
 * @see CharList
 * @see ShortList
 * @see IntList
 * @see LongList
 * @see FloatList
 * @see DoubleList
 * @see java.util.List
 * @see RandomAccess
 * @see java.io.Serializable
 */
// Deliberately NOT Iterable<B>. Two reasons, both load-bearing:
//   1. a for-each loop over Iterable<B> boxes every element, which is exactly what this hierarchy exists
//      to avoid — iterator() and stream() already give primitive-typed traversal;
//   2. Iterable's default forEach(Consumer<? super B>) would become ambiguous with the primitive
//      forEach(<Type>Consumer) that every subclass declares, so `list.forEach(x -> ...)` would stop
//      compiling at every existing call site.
public abstract class PrimitiveList<B, A, L extends PrimitiveList<B, A, L>> implements RandomAccess, java.io.Serializable {

    /**
     * Protected constructor for subclasses.
     */
    protected PrimitiveList() {
    }

    @Serial
    private static final long serialVersionUID = 1504784980113045443L;

    /**
     * Minimum allocation used when an empty backing array first needs to grow.
     */
    static final int DEFAULT_CAPACITY = 10;

    /**
     * Largest backing-array length a primitive list may allocate; requests beyond it raise
     * {@link OutOfMemoryError}. Mirrors {@code N.MAX_ARRAY_SIZE}.
     */
    static final int MAX_ARRAY_SIZE = N.MAX_ARRAY_SIZE;

    /**
     * Returns the backing array without copying it. Only indices in {@code [0, size())}
     * hold list elements. Writes to those positions affect the list while it uses this array.
     * Growing the list or calling {@link #trimToSize()} can replace the array.
     *
     * @return the current backing array, which may have unused capacity
     * @deprecated Use {@link #toArray()} for an independent copy of the elements.
     */
    @Deprecated
    @Beta
    public abstract A internalArray();

    /**
     * Appends all elements of the specified list in their original order.
     * A {@code null} or empty list leaves this list unchanged.
     *
     * @param other the list to append, or {@code null} for an empty list
     * @return {@code true} if this list changed, {@code false} otherwise
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     */
    public abstract boolean addAll(L other);

    /**
     * Inserts all elements of the specified list at {@code index} in their original order,
     * shifting subsequent elements to the right. An index of {@code size()} appends the elements.
     * The index is checked even when the input is {@code null} or empty.
     *
     * @param index the insertion index, from zero through {@code size()}
     * @param other the list to insert, or {@code null} for an empty list
     * @return {@code true} if this list changed, {@code false} otherwise
     * @throws IndexOutOfBoundsException if {@code index < 0 || index > size()}
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     */
    public abstract boolean addAll(int index, L other) throws IndexOutOfBoundsException;

    /**
     * Appends all elements of the specified array in their original order.
     * A {@code null} or empty array leaves this list unchanged.
     *
     * @param values the array to append, or {@code null} for an empty array
     * @return {@code true} if this list changed, {@code false} otherwise
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     */
    public abstract boolean addAll(A values);

    /**
     * Inserts all elements of the specified array at {@code index} in their original order,
     * shifting subsequent elements to the right. An index of {@code size()} appends the elements.
     * The index is checked even when the input is {@code null} or empty.
     *
     * @param index the insertion index, from zero through {@code size()}
     * @param values the array to insert, or {@code null} for an empty array
     * @return {@code true} if this list changed, {@code false} otherwise
     * @throws IndexOutOfBoundsException if {@code index < 0 || index > size()}
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     */
    public abstract boolean addAll(int index, A values) throws IndexOutOfBoundsException;

    /**
     * Removes every occurrence of each value in the specified list, preserving the order
     * of the remaining elements. A {@code null} or empty list leaves this list unchanged.
     *
     * @param other the list of values to remove
     * @return {@code true} if this list changed, {@code false} otherwise
     */
    public abstract boolean removeAll(L other);

    /**
     * Removes every occurrence of each value in the specified array, preserving the order
     * of the remaining elements. A {@code null} or empty array leaves this list unchanged.
     *
     * @param values the array of values to remove
     * @return {@code true} if this list changed, {@code false} otherwise
     */
    public abstract boolean removeAll(A values);

    /**
     * Removes duplicates in place, keeping the first occurrences in their original order.
     * For sorted input, the built-in lists take linear time and constant extra space.
     * Use {@link #distinct()} to get a new list and leave this list unchanged.
     *
     * @return {@code true} if any duplicates were removed, {@code false} otherwise
     */
    public abstract boolean removeDuplicates();

    /**
     * Keeps all elements of this list whose values occur in the specified list.
     * Retained elements keep their original order and multiplicity.
     * A {@code null} or empty list clears this list.
     *
     * @param other the list of values to keep
     * @return {@code true} if this list changed, {@code false} otherwise
     */
    public abstract boolean retainAll(L other);

    /**
     * Keeps all elements of this list whose values occur in the specified array.
     * Retained elements keep their original order and multiplicity.
     * A {@code null} or empty array clears this list.
     *
     * @param values the array of values to keep
     * @return {@code true} if this list changed, {@code false} otherwise
     */
    public abstract boolean retainAll(A values);

    /**
     * Removes the elements at the specified indices in the original list. Indices may appear
     * in any order. Repeated indices remove an element only once. All indices are checked
     * before any removal, and the remaining elements keep their original order.
     *
     * @param indices the indices to remove, or {@code null} or an empty array to leave this list unchanged
     * @throws IndexOutOfBoundsException if any index is outside {@code [0, size())}
     */
    public abstract void removeAllAt(int... indices) throws IndexOutOfBoundsException;

    /**
     * Removes the elements in {@code [fromIndex, toIndex)} and shifts subsequent elements
     * to the left. An empty range leaves this list unchanged.
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public abstract void removeRange(int fromIndex, int toIndex) throws IndexOutOfBoundsException;

    /**
     * Moves the elements in {@code [fromIndex, toIndex)} as a block within this list.
     * The destination is the index of the first moved element in the resulting list.
     * The other elements shift to fill the gap and keep their relative order.
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param newPositionAfterMove the start index of the block after the move
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, {@code toIndex > size()},
     *         or {@code newPositionAfterMove < 0 || newPositionAfterMove > size() - (toIndex - fromIndex)}
     */
    public abstract void moveRange(int fromIndex, int toIndex, int newPositionAfterMove) throws IndexOutOfBoundsException;

    /**
     * Replaces the elements in {@code [fromIndex, toIndex)} with the contents of the specified list
     * in order. The list grows or shrinks to fit. An empty range inserts the replacement at
     * {@code fromIndex}. A {@code null} or empty replacement deletes the range.
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param replacement the list of replacement elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     */
    public abstract void replaceRange(int fromIndex, int toIndex, L replacement) throws IndexOutOfBoundsException, OutOfMemoryError;

    /**
     * Replaces the elements in {@code [fromIndex, toIndex)} with the contents of the specified array
     * in order. The list grows or shrinks to fit. An empty range inserts the replacement at
     * {@code fromIndex}. A {@code null} or empty replacement deletes the range.
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param replacement the array of replacement elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     */
    public abstract void replaceRange(int fromIndex, int toIndex, A replacement) throws IndexOutOfBoundsException, OutOfMemoryError;

    /**
     * Returns {@code true} if this list and the specified list have at least one value in common.
     *
     * @param other the list of values to check, or {@code null} for an empty list
     * @return {@code true} if the inputs share a value, {@code false} if either is empty or they share none
     */
    public abstract boolean containsAny(L other);

    /**
     * Returns {@code true} if this list and the specified array have at least one value in common.
     *
     * @param values the array of values to check, or {@code null} for an empty array
     * @return {@code true} if the inputs share a value, {@code false} if either is empty or they share none
     */
    public abstract boolean containsAny(A values);

    /**
     * Returns {@code true} if this list contains every distinct value in the specified list.
     * Order and duplicate counts do not matter. A single occurrence in this list satisfies
     * any number of occurrences in the specified list.
     *
     * @param other the list of values to check, or {@code null} for an empty list
     * @return {@code true} if all values are present or the specified list is {@code null} or empty, {@code false} otherwise
     */
    public abstract boolean containsAll(L other);

    /**
     * Returns {@code true} if this list contains every distinct value in the specified array.
     * Order and duplicate counts do not matter. A single occurrence in this list satisfies
     * any number of occurrences in the specified array.
     *
     * @param values the array of values to check, or {@code null} for an empty array
     * @return {@code true} if all values are present or the specified array is {@code null} or empty, {@code false} otherwise
     */
    public abstract boolean containsAll(A values);

    /**
     * Returns {@code true} if this list and the specified list have no values in common.
     *
     * @param other the list of values to check, or {@code null} for an empty list
     * @return {@code true} if either input is empty or they share no values, {@code false} otherwise
     */
    public abstract boolean disjoint(L other);

    /**
     * Returns {@code true} if this list and the specified array have no values in common.
     *
     * @param values the array of values to check, or {@code null} for an empty array
     * @return {@code true} if either input is empty or they share no values, {@code false} otherwise
     */
    public abstract boolean disjoint(A values);

    /**
     * Returns a new list of the occurrences shared by this list and the specified list.
     * For each value, the result contains the smaller of the two counts. It takes the earliest
     * matching occurrences from this list in their original order. Neither input changes.
     *
     * @param other the list to compare with this list, or {@code null} for an empty list
     * @return the intersection, empty if either input is empty
     * @see IntList#intersection(IntList)
     * @see N#intersection(int[], int[])
     */
    public abstract L intersection(final L other);

    /**
     * Returns a new list of the occurrences shared by this list and the specified array.
     * For each value, the result contains the smaller of the two counts. It takes the earliest
     * matching occurrences from this list in their original order. Neither input changes.
     *
     * @param otherValues the array to compare with this list, or {@code null} for an empty array
     * @return the intersection, empty if either input is empty
     * @see IntList#intersection(int[])
     * @see N#intersection(int[], int[])
     */
    public abstract L intersection(final A otherValues);

    /**
     * Returns a new list of the occurrences left after subtracting the specified list.
     * Each occurrence in the specified list cancels the earliest remaining match in this list.
     * Surviving elements keep their original order. Neither input changes.
     *
     * @param other the list to compare with this list, or {@code null} for an empty list
     * @return the difference, or a copy of this list if the specified list is {@code null} or empty
     * @see IntList#difference(IntList)
     * @see N#difference(int[], int[])
     */
    public abstract L difference(final L other);

    /**
     * Returns a new list of the occurrences left after subtracting the specified array.
     * Each occurrence in the specified array cancels the earliest remaining match in this list.
     * Surviving elements keep their original order. Neither input changes.
     *
     * @param otherValues the array to compare with this list, or {@code null} for an empty array
     * @return the difference, or a copy of this list if the specified array is {@code null} or empty
     * @see IntList#difference(int[])
     * @see N#difference(int[], int[])
     */
    public abstract L difference(final A otherValues);

    /**
     * Returns the multiset symmetric difference of this list and the specified list.
     * Each value appears as many times as the absolute difference between its two counts.
     * Neither input changes.
     *
     * <p>First, cancel the earliest matches in this list and keep the remaining elements
     * in order, as in {@code difference}. Then append the extra occurrences from the specified
     * list in index order, taking the earliest copies of each value. For example,
     * {@code [x]} combined with {@code [x, y, x]} gives {@code [x, y]}. Subtracting
     * {@code [x]} from {@code [x, y, x]} separately would leave {@code [y, x]}.</p>
     *
     * @param other the list to compare with this list, or {@code null} for an empty list
     * @return a new list of unmatched occurrences. If either input is empty, the result is a copy of the other
     * @throws OutOfMemoryError if the result exceeds the maximum supported array size
     * @see IntList#symmetricDifference(IntList)
     * @see N#symmetricDifference(int[], int[])
     */
    public abstract L symmetricDifference(final L other);

    /**
     * Returns the multiset symmetric difference of this list and the specified array.
     * Each value appears as many times as the absolute difference between its two counts.
     * Neither input changes.
     *
     * <p>First, cancel the earliest matches in this list and keep the remaining elements
     * in order, as in {@code difference}. Then append the extra occurrences from the specified
     * array in index order, taking the earliest copies of each value. For example,
     * {@code [x]} combined with {@code [x, y, x]} gives {@code [x, y]}. Subtracting
     * {@code [x]} from {@code [x, y, x]} separately would leave {@code [y, x]}.</p>
     *
     * @param otherValues the array to compare with this list, or {@code null} for an empty array
     * @return a new list of unmatched occurrences. If either input is empty, the result is a copy of the other
     * @throws OutOfMemoryError if the result exceeds the maximum supported array size
     * @see IntList#symmetricDifference(int[])
     * @see N#symmetricDifference(int[], int[])
     */
    public abstract L symmetricDifference(final A otherValues);

    /**
     * Returns {@code true} if any value occurs more than once in this list.
     *
     * @return {@code true} if this list contains a duplicate, {@code false} otherwise
     * @see #distinct()
     * @see #removeDuplicates()
     */
    public abstract boolean containsDuplicates();

    /**
     * Returns a new list containing the first occurrence of each value in this list,
     * preserving encounter order. Use {@link #removeDuplicates()} to modify this list in place.
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 2, 3, 1, 4, 3);
     * IntList result = list.distinct();   // returns [1, 2, 3, 4]
     * }</pre>
     *
     * @return an independent list of the distinct values
     */
    public L distinct() {
        return distinct(0, size());
    }

    /**
     * Returns a new list containing the first occurrence of each value in the range
     * {@code [fromIndex, toIndex)},
     * preserving encounter order. This list is unchanged.
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return an independent list of the distinct values
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public abstract L distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException;

    /**
     * Returns {@code true} if the elements are in ascending order, allowing adjacent equal values.
     * Empty lists and lists with one element are sorted. The order is the one used by {@link #sort()}.
     *
     * @return {@code true} if the elements are in nondecreasing order, {@code false} otherwise
     */
    public abstract boolean isSorted();

    /**
     * Sorts this list in place in ascending order.
     *
     * @see #isSorted()
     * @see #reverseSort()
     */
    public abstract void sort();

    /**
     * Sorts this list in place in descending order. The result is equivalent to calling
     * {@link #sort()} followed by {@link #reverse()}.
     */
    public abstract void reverseSort();

    /**
     * Reverses this list in place.
     *
     * @see #reverse(int, int)
     */
    public abstract void reverse();

    /**
     * Reverses the elements in {@code [fromIndex, toIndex)} in place. Elements outside
     * the range keep their positions.
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public abstract void reverse(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException;

    /**
     * Rotates this list in place, moving elements to the right for positive distances and
     * to the left for negative distances. In a nonempty list, the element at index {@code i}
     * moves to {@code Math.floorMod((long) i + distance, size())}.
     *
     * @param distance the signed number of positions to rotate, which may exceed the list size
     */
    public abstract void rotate(int distance);

    /**
     * Shuffles this list in place using the Fisher-Yates algorithm and
     * {@link java.util.concurrent.ThreadLocalRandom#current()}. To supply a seeded generator,
     * use {@link #shuffle(Random)}. Pass a {@link java.security.SecureRandom} to that overload
     * when the permutation must be unpredictable.
     */
    public abstract void shuffle();

    /**
     * Shuffles this list in place using the supplied random number generator.
     * The Fisher-Yates algorithm calls {@link Random#nextInt(int)} once for each remaining
     * prefix of length two or more. Independent uniform draws give all permutations of
     * the positions equal probability.
     *
     * @param random the source of randomness
     * @throws IllegalArgumentException if {@code random} is {@code null}
     */
    public abstract void shuffle(final Random random) throws IllegalArgumentException;

    /**
     * Exchanges the elements at indices {@code i} and {@code j} in place.
     * Equal indices leave the list unchanged.
     *
     * @param i the first index
     * @param j the second index
     * @throws IndexOutOfBoundsException if either index is outside {@code [0, size())}
     */
    public abstract void swap(int i, int j) throws IndexOutOfBoundsException;

    /**
     * Returns an independent copy of this list in its original order.
     * This is equivalent to {@code copy(0, size())}.
     *
     * @return a new list containing all elements of this list
     * @see #copy(int, int)
     */
    public abstract L copy();

    /**
     * Returns an independent copy of the elements in {@code [fromIndex, toIndex)}
     * in their original order.
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a new list containing the selected elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #copy(int, int, int)
     */
    public abstract L copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException;

    /**
     * Copies elements starting at {@code fromIndex}, advancing by {@code step} and stopping
     * before reaching or crossing {@code toIndex}. Equal endpoints and steps pointing away from
     * the end produce an empty list.
     *
     * <p>When stepping backwards, {@code fromIndex == size()} starts at the last element.
     * Use {@code toIndex == -1} to include index zero when the step lands there. An empty list
     * accepts {@code copy(0, -1, -1)}.</p>
     *
     * @param fromIndex the inclusive starting index, from zero through {@code size()}
     * @param toIndex the exclusive end, from {@code -1} through {@code size()}
     * @param step a positive stride for forward traversal or a negative stride for reverse traversal
     * @return an independent list of the selected elements
     * @throws IndexOutOfBoundsException if either endpoint is outside its allowed range
     * @throws IllegalArgumentException if {@code step} is zero
     */
    public abstract L copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException;

    final int checkedTraversalStart(final int fromIndex, final int toIndex) {
        final int size = size();

        if (fromIndex < 0 || fromIndex > size || toIndex < -1 || toIndex > size) {
            throw new IndexOutOfBoundsException("fromIndex: " + fromIndex + ", toIndex: " + toIndex + ", size: " + size);
        }

        // A reverse start at size must skip the first unused slot even if the backing array is longer.
        // On an empty list this translates (0, -1) to the empty array range (-1, -1).
        return fromIndex == size && fromIndex > toIndex ? size - 1 : fromIndex;
    }

    /**
     * Splits this list into consecutive, independent copies.
     * Each chunk contains {@code chunkSize} elements except the last, which may be shorter.
     * An empty list produces no chunks.
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3, 4, 5, 6, 7);
     * List<IntList> chunks = list.split(3);
     * // [[1, 2, 3], [4, 5, 6], [7]]
     * }</pre>
     *
     * @param chunkSize the maximum number of elements per chunk
     * @return the chunks in list order
     * @throws IllegalArgumentException if {@code chunkSize <= 0}
     */
    public List<L> split(final int chunkSize) throws IllegalArgumentException {
        return split(0, size(), chunkSize);
    }

    /**
     * Splits the range {@code [fromIndex, toIndex)} into consecutive, independent copies.
     * Each chunk contains {@code chunkSize} elements except the last, which may be shorter.
     * An empty range produces no chunks.
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3, 4, 5, 6, 7, 8, 9);
     * List<IntList> chunks = list.split(2, 8, 3);
     * // [[3, 4, 5], [6, 7, 8]]
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param chunkSize the maximum number of elements per chunk
     * @return the chunks in list order
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code chunkSize <= 0}
     */
    public List<L> split(final int fromIndex, final int toIndex, final int chunkSize) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgPositive(chunkSize, cs.chunkSize);

        if (fromIndex == toIndex) {
            return new ArrayList<>();
        }

        final List<L> result = new ArrayList<>(Math.ceilDiv(toIndex - fromIndex, chunkSize));

        for (int start = fromIndex; start < toIndex;) {
            // Bound the increment before adding it, since even a small range accepts Integer.MAX_VALUE.
            final int end = start + Math.min(chunkSize, toIndex - start);
            result.add(copy(start, end));
            start = end;
        }

        return result;
    }

    /**
     * Reduces the capacity of this list to {@link #size()} without changing its elements.
     * If the backing array has unused capacity, this operation replaces it.
     * An array shared with the caller then stops reflecting changes to the list.
     *
     * @return this list
     */
    @Beta
    public abstract L trimToSize();

    /**
     * Removes all elements from this list. The built-in lists reset the occupied array positions to the
     * default value for the element type and retain their capacity.
     * Call {@link #trimToSize()} after clearing to release unused storage.
     */
    public abstract void clear();

    /**
     * Returns {@code true} if this list contains no elements.
     *
     * @return {@code true} if this list is empty, {@code false} otherwise
     */
    public abstract boolean isEmpty();

    /**
     * Returns the number of elements in this list, excluding unused capacity.
     *
     * @return the number of elements in this list
     */
    public abstract int size();

    /**
     * Returns an independent copy of the elements in list order. The array length is
     * {@link #size()}, even when the backing array has unused capacity.
     *
     * @return a primitive array containing the elements of this list
     */
    public abstract A toArray();

    /**
     * Copies the elements of this list into a new {@link ArrayList}
     * of boxed values in list order.
     *
     * <pre>{@code
     * IntList primitiveList = IntList.of(1, 2, 3);
     * List<Integer> boxedList = primitiveList.boxed();
     * // boxedList contains [Integer.valueOf(1), Integer.valueOf(2), Integer.valueOf(3)]
     * }</pre>
     *
     * @return an independent, mutable list of boxed values
     */
    public List<B> boxed() {
        return boxed(0, size());
    }

    /**
     * Copies the elements of the range {@code [fromIndex, toIndex)} into a new {@link ArrayList}
     * of boxed values in list order.
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return an independent, mutable list of boxed values
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public abstract List<B> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException;

    /**
     * Copies the elements of this list into a new {@link ArrayList}
     * of boxed values in list order.
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3);
     * List<Integer> boxed = list.toList();   // returns [1, 2, 3] as a List<Integer>
     * }</pre>
     *
     * @return an independent, mutable list of boxed values
     * @deprecated Use {@link #boxed()} instead.
     */
    @Deprecated
    public List<B> toList() {
        return boxed();
    }

    /**
     * Copies the elements of the range {@code [fromIndex, toIndex)} into a new {@link ArrayList}
     * of boxed values in list order.
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3, 4, 5);
     * List<Integer> boxed = list.toList(1, 4);  // returns [2, 3, 4] as a List<Integer>
     * list.toList(1, 10);                       // throws IndexOutOfBoundsException (toIndex > size)
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return an independent, mutable list of boxed values
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @deprecated Use {@link #boxed(int, int)} instead.
     */
    @Deprecated
    public List<B> toList(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return boxed(fromIndex, toIndex);
    }

    /**
     * Returns an independent set of the distinct boxed values in this list.
     * The iteration order depends on the set implementation.
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 2, 3, 1);
     * Set<Integer> set = list.toSet();
     * // set contains [1, 2, 3] (order may vary depending on Set implementation)
     * }</pre>
     *
     * @return a new set containing each distinct value once
     */
    public Set<B> toSet() {
        return toSet(0, size());
    }

    /**
     * Returns an independent set of the distinct boxed values in {@code [fromIndex, toIndex)}.
     * The iteration order depends on the set implementation.
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a new set containing each distinct value once
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public Set<B> toSet(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return toCollection(fromIndex, toIndex, this.<B> createSetSupplier());
    }

    /**
     * Adds the boxed elements of this list to a new collection in list order.
     * A custom supplier receives the list size as a capacity hint. The collection determines
     * its iteration order and how it handles duplicates.
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3);
     * LinkedList<Integer> linkedList = list.toCollection(size -> new LinkedList<>());
     * TreeSet<Integer> treeSet = list.toCollection(size -> new TreeSet<>());
     * }</pre>
     *
     * @param <C> the type of collection to create
     * @param supplier a function that creates a new, empty collection
     * @return the supplied collection populated with the selected elements
     * @throws IllegalArgumentException if {@code supplier} is {@code null} or returns a nonempty collection
     * @throws NullPointerException if {@code supplier} returns {@code null}
     * @throws UnsupportedOperationException if the list is nonempty and the collection does not support addition
     * @throws RuntimeException if the supplier throws a runtime exception
     * @see #toCollection(int, int, IntFunction)
     */
    public <C extends Collection<B>> C toCollection(final IntFunction<? extends C> supplier)
            throws IllegalArgumentException, NullPointerException, RuntimeException, UnsupportedOperationException {
        N.checkArgNotNull(supplier, cs.supplier);

        return toCollection(0, size(), supplier);
    }

    /**
     * Adds the boxed elements of the range {@code [fromIndex, toIndex)} to a new collection in list order.
     * A custom supplier receives the range length as a capacity hint. The collection determines
     * its iteration order and how it handles duplicates.
     *
     * <pre>{@code
     * var copy = list.toCollection(0, list.size(), ArrayList::new);
     * }</pre>
     *
     * @param <C> the type of collection to create
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param supplier a function that creates a new, empty collection
     * @return the supplied collection populated with the selected elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code supplier} is {@code null} or returns a nonempty collection
     * @throws NullPointerException if {@code supplier} returns {@code null}
     * @throws UnsupportedOperationException if the range is nonempty and the collection does not support addition
     * @throws RuntimeException if the supplier throws a runtime exception
     */
    public abstract <C extends Collection<B>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, RuntimeException, UnsupportedOperationException;

    /**
     * Counts the occurrences of each boxed value in this list.
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 2, 3, 1);
     * Multiset<Integer> ms = list.toMultiset();
     * ms.getCount(1);  // returns 2
     * ms.getCount(2);  // returns 2
     * ms.getCount(3);  // returns 1
     * }</pre>
     *
     * @return a new multiset containing the occurrence counts
     */
    public Multiset<B> toMultiset() {
        return toMultiset(0, size());
    }

    /**
     * Counts the occurrences of each boxed value in the range {@code [fromIndex, toIndex)}.
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 2, 3, 1);
     * Multiset<Integer> ms = list.toMultiset(1, 4);  // covers elements [2, 2, 3]
     * ms.getCount(2);                                // returns 2
     * ms.getCount(3);                                // returns 1
     * ms.getCount(1);                                // returns 0 (outside the range)
     * list.toMultiset(1, 10);                        // throws IndexOutOfBoundsException (toIndex > size)
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a new multiset containing the occurrence counts
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public Multiset<B> toMultiset(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return toMultiset(fromIndex, toIndex, createMultisetSupplier());
    }

    /**
     * Counts the occurrences of each boxed value in this list.
     * A custom supplier receives the list size as a capacity hint. Each occurrence
     * is added to the supplied multiset in list order.
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 2, 3);
     * Multiset<Integer> ms = list.toMultiset(size -> new Multiset<>());
     * ms.getCount(1);  // returns 1
     * ms.getCount(2);  // returns 2
     * ms.getCount(3);  // returns 1
     * }</pre>
     *
     * @param supplier a function that creates a new, empty multiset
     * @return a new multiset containing the occurrence counts
     * @throws IllegalArgumentException if {@code supplier} is {@code null} or returns a nonempty multiset
     * @throws NullPointerException if {@code supplier} returns {@code null}
     * @throws RuntimeException if the supplier throws a runtime exception
     */
    public Multiset<B> toMultiset(final IntFunction<Multiset<B>> supplier) throws IllegalArgumentException, NullPointerException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        return toMultiset(0, size(), supplier);
    }

    /**
     * Counts the occurrences of each boxed value in the range {@code [fromIndex, toIndex)}.
     * A custom supplier receives the range length as a capacity hint. Each occurrence
     * is added to the supplied multiset in list order.
     *
     * <pre>{@code
     * var counts = list.toMultiset(0, list.size(), size -> new Multiset<>());
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param supplier a function that creates a new, empty multiset
     * @return a new multiset containing the occurrence counts
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code supplier} is {@code null} or returns a nonempty multiset
     * @throws NullPointerException if {@code supplier} returns {@code null}
     * @throws RuntimeException if the supplier throws a runtime exception
     */
    public Multiset<B> toMultiset(final int fromIndex, final int toIndex, final IntFunction<Multiset<B>> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, RuntimeException {
        return toCollection(fromIndex, toIndex, supplier);
    }

    // Only the library factory can batch counts. Custom maps can distinguish boxed identities
    // or reorder keys on every access, including a repeated occurrence of the same key.
    static boolean isDefaultMultisetSupplier(final IntFunction<?> supplier) {
        return supplier == IntFunctions.ofMultiset();
    }

    // Reserve only the first operand's guaranteed survivors. For symmetric difference
    // the right contribution is known exactly after matching and can be reserved once.
    final int initialDifferenceCapacity(final int unmatchedPrefix, final int otherSize) {
        final int size = size();
        final int minimum = Math.max(unmatchedPrefix, size - otherSize);
        return Math.min(size, Math.max(9, minimum));
    }

    /**
     * Returns an iterator over the elements in list order. Calling {@link Iterator#next()}
     * boxes each value. Use the concrete iterator's primitive accessor to avoid boxing.
     *
     * <p>The built-in iterators read the backing array over the range captured at creation.
     * They do not support {@link Iterator#remove()} or detect concurrent modifications.
     * Do not modify the list or its backing array during iteration.</p>
     *
     * @return an iterator over the elements of this list
     */
    public abstract Iterator<B> iterator();

    /**
     * Checks that {@code [fromIndex, toIndex)} is a valid range in this list.
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    protected void checkFromToIndex(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, size());
    }

    /**
     * Checks that {@code index} refers to an element in this list.
     *
     * @param index the index to check
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    protected void rangeCheck(final int index) throws IndexOutOfBoundsException {
        final int size = size();

        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
    }

    // An insertion at size appends to the list.
    final void rangeCheckForAdd(final int index) throws IndexOutOfBoundsException {
        final int size = size();

        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
    }

    /**
     * Compacts a primitive backing array in place by removing the specified logical indices.
     * Duplicate and unsorted indices are supported. All indices are validated before the array
     * is modified, so an invalid request leaves the list unchanged.
     *
     * @param elementData a backing array
     * @param size the logical number of elements in the array
     * @param indices the logical indices to remove
     * @return the new logical size
     * @throws IllegalArgumentException if {@code elementData} or {@code indices} is {@code null},
     *         {@code elementData} is not an array, or {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} exceeds {@code elementData}'s length,
     *         or if any index is outside {@code [0, size)}
     */
    protected static int compactAfterRemovingIndices(final Object elementData, final int size, final int[] indices)
            throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(elementData, cs.elementData);
        N.checkArgNotNull(indices, cs.indices);
        N.checkFromIndexSize(0, size, java.lang.reflect.Array.getLength(elementData));

        if (indices.length == 0) {
            return size;
        }

        if (indices.length == 1) {
            final int index = N.checkElementIndex(indices[0], size);
            final int numMoved = size - index - 1;

            if (numMoved > 0) {
                System.arraycopy(elementData, index + 1, elementData, index, numMoved);
            }

            return size - 1;
        }

        final int[] sortedIndices;
        if (elementData != indices && N.isSorted(indices)) {
            sortedIndices = indices;
        } else if (indices.length >= 64 && indices.length > (size >>> 5)) {
            // A bit per list element takes less space than copying a dense set of int indices.
            // Record every deletion before moving data, since indices may be the backing array.
            final BitSet removed = new BitSet(size);
            for (final int index : indices) {
                removed.set(N.checkElementIndex(index, size));
            }

            int write = removed.nextSetBit(0);
            int read = removed.nextClearBit(write);
            while (read < size) {
                final int next = removed.nextSetBit(read);
                final int count = (next < 0 ? size : next) - read;
                System.arraycopy(elementData, read, elementData, write, count);
                write += count;
                if (next < 0) {
                    break;
                }
                read = removed.nextClearBit(next);
            }
            return write;
        } else {
            sortedIndices = indices.clone();
            Arrays.sort(sortedIndices);
        }
        N.checkElementIndex(sortedIndices[0], size);
        N.checkElementIndex(sortedIndices[sortedIndices.length - 1], size);

        int sourceStart = 0;
        int destinationStart = 0;
        int previousIndex = -1;

        for (final int index : sortedIndices) {
            if (index == previousIndex) {
                continue;
            }

            final int length = index - sourceStart;

            if (length > 0) {
                if (sourceStart != destinationStart) {
                    System.arraycopy(elementData, sourceStart, elementData, destinationStart, length);
                }

                destinationStart += length;
            }

            sourceStart = index + 1;
            previousIndex = index;
        }

        if (sourceStart < size) {
            final int length = size - sourceStart;
            System.arraycopy(elementData, sourceStart, elementData, destinationStart, length);
            destinationStart += length;
        }

        return destinationStart;
    }

    // Validate combined lengths before narrowing them. A negative int request can indicate overflow on append.
    static int checkedCapacity(final long capacity) {
        if (capacity < 0 || capacity > MAX_ARRAY_SIZE) {
            throw new OutOfMemoryError("Required capacity is too large: " + (capacity < 0 ? "it overflowed the int range" : capacity + " > " + MAX_ARRAY_SIZE));
        }

        return (int) capacity;
    }

    /**
     * Calculates a new capacity for the internal array when it needs to grow.
     * Empty storage ({@code curLen == 0}) grows to at least {@code DEFAULT_CAPACITY} when a positive
     * capacity is requested. Non-empty storage grows to 1.75 times the current length, capped at
     * {@code MAX_ARRAY_SIZE}, or {@code minCapacity} when larger.
     *
     * @param minCapacity the minimum capacity required (a negative value indicates {@code int} capacity overflow)
     * @param curLen the current non-negative length of the internal array
     * @return the new capacity to use, in {@code [minCapacity, MAX_ARRAY_SIZE]}
     * @throws IllegalArgumentException if {@code curLen} is negative
     * @throws OutOfMemoryError if {@code minCapacity} is negative or exceeds {@code MAX_ARRAY_SIZE}
     */
    protected int calNewCapacity(final int minCapacity, final int curLen) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(curLen, "curLen");

        checkedCapacity(minCapacity);

        if (curLen == 0) {
            return minCapacity == 0 ? 0 : Math.max(DEFAULT_CAPACITY, minCapacity);
        }

        int newCapacity = (int) (curLen * 1.75);

        if (newCapacity > MAX_ARRAY_SIZE) {
            newCapacity = MAX_ARRAY_SIZE;
        }

        if (newCapacity < minCapacity) {
            newCapacity = minCapacity;
        }

        return newCapacity;
    }

    /**
     * Returns a factory for lists that accepts an initial capacity hint.
     * Subclasses can use this factory in their own conversions.
     *
     * @param <T> the element type
     * @return a function that creates a new, empty list
     */
    protected <T> IntFunction<List<T>> createListSupplier() {
        return IntFunctions.ofList();
    }

    /**
     * Returns a factory for sets that accepts an initial capacity hint.
     * The default implementation of {@link #toSet(int, int)} uses this factory.
     *
     * @param <T> the element type
     * @return a function that creates a new, empty set
     */
    protected <T> IntFunction<Set<T>> createSetSupplier() {
        return IntFunctions.ofSet();
    }

    /**
     * Returns a factory for maps that accepts an initial capacity hint.
     * Subclasses can use this factory in their own conversions.
     *
     * @param <K> the key type
     * @param <V> the value type
     * @return a function that creates a new, empty map
     */
    protected <K, V> IntFunction<Map<K, V>> createMapSupplier() {
        return IntFunctions.ofMap();
    }

    /**
     * Returns a factory for multisets that accepts an initial capacity hint.
     * The default implementation of {@link #toMultiset(int, int)} uses this factory.
     *
     * @param <T> the element type
     * @return a function that creates a new, empty multiset
     */
    protected <T> IntFunction<Multiset<T>> createMultisetSupplier() {
        return IntFunctions.ofMultiset();
    }

    /**
     * Presence bits for bytes, shorts and chars. Four words cover every byte value.
     * For shorts and chars a 512-value interval has distinct low nine bits, even across a
     * wrap at 16 bits. Check keys and probes against the same interval centered on the first
     * key. For larger operands skip the scan and use all 16 bits.
     */
    static final class Bits16 {
        static final int WINDOW = 512;
        private static final int SCAN_LIMIT = 4096;
        private final long[] words;

        private Bits16(final int capacity) {
            words = new long[capacity >>> 6];
        }

        private Bits16(final boolean compact) {
            this(compact ? WINDOW : Character.MAX_VALUE + 1);
        }

        static Bits16 forBytes() {
            return new Bits16(ByteList.BOUND);
        }

        static Bits16 of(final byte[] keys, final int size) {
            final Bits16 bits = forBytes();

            if (size <= ByteList.BOUND) {
                for (int i = 0; i < size; i++) {
                    bits.mark(keys[i]);
                }
            } else {
                int distinct = 0;

                for (int i = 0; i < size; i++) {
                    if (bits.add(keys[i]) && ++distinct == ByteList.BOUND) {
                        break;
                    }
                }
            }

            return bits;
        }

        // Writing from index zero also permits in-place compaction. The write index never passes the read index.
        static int copyDistinct(final byte[] values, final int from, final int to, final byte[] dest) {
            final Bits16 seen = forBytes();
            int distinct = 0;

            for (int i = from; i < to && distinct < ByteList.BOUND; i++) {
                if (seen.add(values[i])) {
                    dest[distinct++] = values[i];
                }
            }

            return distinct;
        }

        static Bits16 forSet(final IntToLongFunction keyAt, final int from, final int to) {
            final int length = to - from;
            if (length <= SCAN_LIMIT && fits(keyAt, from, to, (int) keyAt.applyAsLong(from) - WINDOW / 2)) {
                return new Bits16(true);
            }

            // A short, scattered range can be inserted directly for less than an 8 KiB table.
            return length <= WINDOW ? null : new Bits16(false);
        }

        private static boolean fits(final IntToLongFunction keyAt, final int from, final int to, final int start) {
            for (int i = from; i < to; i++) {
                if ((((int) keyAt.applyAsLong(i) - start) & 0xFFFF) >= WINDOW) {
                    return false;
                }
            }
            return true;
        }

        Bits16(final char[] values, final int from, final int to) {
            this(to - from <= SCAN_LIMIT && fits(values, from, to, values[from] - WINDOW / 2));
        }

        static boolean fits(final char[] values, final int from, final int to, final int start) {
            for (int i = from; i < to; i++) {
                if (((values[i] - start) & 0xFFFF) >= WINDOW) {
                    return false;
                }
            }
            return true;
        }

        static Bits16 of(final char[] keys, final int size, final char[] probes, final int count) {
            final int start = keys[0] - WINDOW / 2;
            final Bits16 bits = new Bits16(size <= SCAN_LIMIT - count && fits(keys, 0, size, start) && fits(probes, 0, count, start));
            for (int i = 0; i < size; i++) {
                bits.mark(keys[i]);
            }
            return bits;
        }

        Bits16(final short[] values, final int from, final int to) {
            this(to - from <= SCAN_LIMIT && fits(values, from, to, values[from] - WINDOW / 2));
        }

        static boolean fits(final short[] values, final int from, final int to, final int start) {
            for (int i = from; i < to; i++) {
                if (((values[i] - start) & 0xFFFF) >= WINDOW) {
                    return false;
                }
            }
            return true;
        }

        static Bits16 of(final short[] keys, final int size, final short[] probes, final int count) {
            final int start = keys[0] - WINDOW / 2;
            final Bits16 bits = new Bits16(size <= SCAN_LIMIT - count && fits(keys, 0, size, start) && fits(probes, 0, count, start));
            for (int i = 0; i < size; i++) {
                bits.mark(keys[i]);
            }
            return bits;
        }

        private void mark(final int value) {
            words[(value >>> 6) & (words.length - 1)] |= 1L << value;
        }

        boolean add(final int value) {
            final int index = (value >>> 6) & (words.length - 1);
            final long bit = 1L << value;
            if ((words[index] & bit) != 0) {
                return false;
            }

            words[index] |= bit;
            return true;
        }

        boolean remove(final int value) {
            final int index = (value >>> 6) & (words.length - 1);
            final long bit = 1L << value;
            if ((words[index] & bit) == 0) {
                return false;
            }

            words[index] &= ~bit;
            return true;
        }

        int bit(final int value) {
            return (int) ((words[(value >>> 6) & (words.length - 1)] >>> value) & 1L);
        }

        boolean contains(final int value) {
            return bit(value) != 0;
        }

        int capacity() {
            return words.length << 6;
        }
    }

    /**
     * Counts short or char values without boxing. Use a flat table for the occupied interval,
     * and an unboxed hash map if a small, scattered operand would require a much larger table.
     */
    static final class Counts16 {
        static final int BATCH_THRESHOLD = 1024;

        private final int offset;
        private final int[] table;
        private final IntList.IntCountMap sparse;
        final int capacityHint;

        Counts16(final int min, final int max, final int length, final int probes, final boolean wraps) {
            // Keep the previous capacity hint for this path to minimize changes to the multiset's unspecified iteration order.
            capacityHint = Math.min(length, max - min + 1);

            // A narrow interval crossing the signed or unsigned boundary is contiguous modulo 2^16.
            // Use all 16 bits when indexing so probes outside the interval never alias stored keys.
            offset = wraps ? min - Bits16.WINDOW / 2 : min;
            final int span = wraps ? Bits16.WINDOW : max - min + 1;

            // A long probe loop benefits from direct indexing even when few keys are present.
            if (length <= BATCH_THRESHOLD && probes < 65536 && span > 8 * length) {
                sparse = new IntList.IntCountMap(length);
                table = null;
            } else {
                sparse = null;
                table = new int[span];

                if (span == 1) {
                    // Every value equals min. The caller can skip its second pass over this range.
                    table[0] = length;
                }
            }
        }

        void increment(final int key) {
            if (table != null) {
                table[(key - offset) & 0xFFFF]++;
            } else {
                sparse.increment(key);
            }
        }

        boolean take(final int key) {
            return table == null ? sparse.decrementIfPositive(key) : take(table, (key - offset) & 0xFFFF);
        }

        private static boolean take(final int[] table, final int index) {
            if (index >= table.length || table[index] == 0) {
                return false;
            }

            table[index]--;
            return true;
        }

        // Used only when batching a large range, with a key read from that same range.
        int takeAll(final int key) {
            final int index = (key - offset) & 0xFFFF;
            final int count = table[index];
            table[index] = 0;
            return count;
        }
    }

    /**
     * Estimates whether to use a set for membership checks between two inputs.
     * The default implementation selects a set when the smaller size exceeds 3
     * and the larger size exceeds 9.
     *
     * @param lenA the size of the first input
     * @param lenB the size of the second input
     * @return {@code true} if the size thresholds favor a set, {@code false} otherwise
     */
    protected boolean needToSet(final int lenA, final int lenB) {
        return Math.min(lenA, lenB) > 3 && Math.max(lenA, lenB) > 9;
    }

    /**
     * Checks that this list contains at least one element.
     *
     * @throws NoSuchElementException if this list is empty
     */
    protected void throwNoSuchElementExceptionIfEmpty() throws NoSuchElementException {
        if (size() == 0) {
            throw new NoSuchElementException(this.getClass().getSimpleName() + " is empty");
        }
    }
}
