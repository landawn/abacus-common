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

import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serial;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntFunction;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.u.OptionalBoolean;
import com.landawn.abacus.util.function.BooleanConsumer;
import com.landawn.abacus.util.function.BooleanPredicate;
import com.landawn.abacus.util.function.BooleanUnaryOperator;
import com.landawn.abacus.util.stream.Stream;

/**
 * A resizable array of primitive {@code boolean} values. Indexed reads and writes
 * take constant time. Appending takes amortized constant time, and inserting or
 * removing an element shifts the following elements.
 *
 * <p>{@link #of(boolean...)} and the array constructors share storage with the input
 * until the list replaces its backing array. Use {@link #copyOf(boolean[])} for
 * independent storage. {@link #toArray()} and serialization include only the first
 * {@link #size()} elements, excluding unused capacity.</p>
 *
 * <p>{@link #sort()} places {@code false} values first. Use {@link #frequency(boolean)} to
 * count either value directly. {@link #stream()} produces boxed booleans.</p>
 *
 * <pre>{@code
 * BooleanList flags = BooleanList.of(true, false, true, true);
 * int enabled = flags.frequency(true);                  // 3
 * BooleanList selected = flags.intersection(BooleanList.of(false, true));  // [true, false]
 * }</pre>
 *
 * <p>{@link #containsAll(BooleanList)} ignores duplicate counts.
 * {@link #intersection(BooleanList)}, {@link #difference(BooleanList)} and
 * {@link #symmetricDifference(BooleanList)} match occurrences one for one.</p>
 *
 * <p>This class is unsynchronized. Do not modify the list or a shared array while an
 * iterator or stream is reading it. Iterators do not detect concurrent modifications.</p>
 *
 * @see PrimitiveList
 * @see BooleanIterator
 * @see Stream
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see java.util.List
 * @see java.util.RandomAccess
 * @see java.io.Serializable
 * @see java.util.BitSet
 */
public final class BooleanList extends PrimitiveList<Boolean, boolean[], BooleanList> {

    @Serial
    private static final long serialVersionUID = -1194435277403867258L;

    /**
     * The array buffer into which the elements of the BooleanList are stored.
     */
    private boolean[] elementData = N.EMPTY_BOOLEAN_ARRAY;

    /**
     * The size of the BooleanList (the number of elements it contains).
     */
    private int size = 0;

    /**
     * Constructs an empty list with zero initial capacity. The backing array grows as needed.
     *
     * <pre>{@code
     * BooleanList list = new BooleanList();
     * list.size();     // returns 0
     * list.isEmpty();  // returns true
     * }</pre>
     */
    public BooleanList() {
    }

    /**
     * Constructs an empty list with the specified initial capacity.
     * Reserving space in advance can reduce the number of array allocations.
     *
     * <pre>{@code
     * BooleanList list = new BooleanList(100);
     * list.size();     // returns 0 (capacity does not affect size)
     * list.isEmpty();  // returns true
     *
     * new BooleanList(-1);   // throws IllegalArgumentException
     * }</pre>
     *
     * @param initialCapacity the number of elements the list can hold before it needs to grow
     * @throws IllegalArgumentException if {@code initialCapacity} is negative
     * @throws OutOfMemoryError if the backing array cannot be allocated
     */
    public BooleanList(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        elementData = initialCapacity == 0 ? N.EMPTY_BOOLEAN_ARRAY : new boolean[initialCapacity];
    }

    /**
     * Constructs a list backed by {@code a} without copying it. The initial size is {@code a.length}.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(boolean[])} for an independent copy.
     *
     * <pre>{@code
     * boolean[] arr = {true, false, true};
     * BooleanList list = new BooleanList(arr);
     * list.size();  // returns 3
     * list.get(0);  // returns true
     * }</pre>
     *
     * @param a the backing array
     * @throws IllegalArgumentException if {@code a} is {@code null}
     */
    public BooleanList(final boolean[] a) throws IllegalArgumentException {
        this(N.checkArgNotNull(a, cs.a), a.length);
    }

    /**
     * Constructs a list backed by {@code a} without copying it. Only the first {@code size}
     * elements belong to the list. The remaining positions are available for future additions.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(boolean[])} for an independent copy.
     *
     * <pre>{@code
     * boolean[] arr = {true, false, true, false};
     * BooleanList list = new BooleanList(arr, 2);
     * list.size();  // returns 2
     * list.get(1);  // returns false
     *
     * new BooleanList(arr, 5);   // throws IndexOutOfBoundsException (size > array length)
     * }</pre>
     *
     * @param a the backing array
     * @param size the initial number of elements
     * @throws IllegalArgumentException if {@code a} is {@code null} or {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size > a.length}
     */
    public BooleanList(final boolean[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);
        N.checkFromIndexSize(0, size, a.length);

        elementData = a;
        this.size = size;
    }

    /**
     * Returns a list backed by the supplied array without copying it.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(boolean[])} for an independent copy.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.size();  // returns 3
     * list.get(0);  // returns true
     *
     * BooleanList empty = BooleanList.of();                     // returns []
     * BooleanList nullList = BooleanList.of((boolean[]) null);  // returns [] (null treated as empty)
     * }</pre>
     *
     * @param a the elements, or {@code null} for an empty list
     * @return a new list containing the supplied elements in order
     * @see #of(boolean[], int)
     */
    public static BooleanList of(final boolean... a) {
        return new BooleanList(N.nullToEmpty(a));
    }

    /**
     * Returns a list backed by the supplied array, with the first {@code size} elements in the list.
     * A {@code null} array has length zero for this operation.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(boolean[])} for an independent copy.
     *
     * <pre>{@code
     * boolean[] arr = {true, false, true, false};
     * BooleanList list = BooleanList.of(arr, 3);
     * list.size();  // returns 3
     * list.get(2);  // returns true
     *
     * BooleanList.of(arr, 5);   // throws IndexOutOfBoundsException (size > array length)
     * }</pre>
     *
     * @param a the backing array, or {@code null} for an empty array
     * @param size the initial number of elements
     * @return a new list containing the first {@code size} elements
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} exceeds the length of the array
     * @see #of(boolean...)
     */
    public static BooleanList of(final boolean[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        return new BooleanList(N.nullToEmpty(a), size);
    }

    /**
     * Returns an independent copy of the array elements in their original order.
     * Use {@link #of(boolean...)} to share storage with the array.
     *
     * <pre>{@code
     * boolean[] arr = {true, false, true};
     * BooleanList list = BooleanList.copyOf(arr);
     * list.size();   // returns 3
     * arr[0] = false;
     * list.get(0);                // returns true (list is independent of arr)
     *
     * BooleanList.copyOf(null);   // returns []
     * }</pre>
     *
     * @param a the array to copy, or {@code null} for an empty list
     * @return a new list containing the copied elements
     * @see #copyOf(boolean[], int, int)
     */
    public static BooleanList copyOf(final boolean[] a) {
        return of(N.clone(a));
    }

    /**
     * Returns an independent copy of the elements in {@code a} from {@code fromIndex}
     * (inclusive) to {@code toIndex} (exclusive). This overload requires a non-null array.
     *
     * <pre>{@code
     * boolean[] arr = {true, false, true, false, true};
     * BooleanList list = BooleanList.copyOf(arr, 1, 4);
     * list.size();  // returns 3
     * list.get(0);  // returns false
     *
     * BooleanList.copyOf(arr, 0, 10);   // throws IndexOutOfBoundsException (toIndex > array length)
     * }</pre>
     *
     * @param a the array to copy from
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a new list containing the selected elements in order
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > a.length}
     * @see #copyOf(boolean[])
     */
    public static BooleanList copyOf(final boolean[] a, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);

        return of(N.copyOfRange(a, fromIndex, toIndex));
    }

    /**
     * Returns a new list containing {@code length} copies of {@code element}.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.repeat(true, 5);   // returns [true, true, true, true, true]
     * }</pre>
     *
     * @param element the value to repeat
     * @param length the number of copies
     * @return a list of the requested length, empty if {@code length} is zero
     * @throws IllegalArgumentException if {@code length} is negative
     */
    public static BooleanList repeat(final boolean element, final int length) throws IllegalArgumentException {
        return of(Array.repeat(element, length));
    }

    /**
     * Returns a list of random {@code boolean} values with equal probability for {@code true} and {@code false}.
     *
     * <p>Random values come from {@link ThreadLocalRandom#current()}. For applications
     * that require unpredictable values, use {@link java.security.SecureRandom}.</p>
     *
     * <pre>{@code
     * BooleanList randomList = BooleanList.random(10);   // returns list with 10 random boolean values
     * }</pre>
     *
     * @param length the number of values to generate
     * @return a new list of {@code length} random values
     * @throws NegativeArraySizeException if {@code length} is negative
     */
    public static BooleanList random(final int length) throws NegativeArraySizeException {
        if (length == 0) {
            return new BooleanList();
        }

        final boolean[] a = new boolean[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();

        for (int i = 0; i < length;) {
            long bits = random.nextLong();
            final int chunk = Math.min(length - i, 64);

            for (int b = 0; b < chunk; b++) {
                a[i++] = (bits & 1L) != 0;
                bits >>>= 1;
            }
        }

        return of(a);
    }

    /**
     * {@inheritDoc}
     *
     * @deprecated Use {@link #toArray()} for an independent copy of the elements.
     */
    @Beta
    @Deprecated
    @Override
    public boolean[] internalArray() {
        return elementData;
    }

    /**
     * Returns the element at {@code index}.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.get(0);  // returns true
     * list.get(1);  // returns false
     *
     * list.get(3);   // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to read
     * @return the element at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public boolean get(final int index) throws IndexOutOfBoundsException { // NOSONAR
        rangeCheck(index);

        return elementData[index];
    }

    /**
     * Replaces the element at {@code index} and returns its previous value.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * boolean old = list.set(1, true);  // returns false (the previous value); list is now [true, true, true]
     * list.set(0, false);               // returns true (the previous value); list is now [false, true, true]
     *
     * list.set(5, true);   // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to replace
     * @param e the new value
     * @return the previous value at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public boolean set(final int index, final boolean e) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final boolean oldValue = elementData[index];

        elementData[index] = e;

        return oldValue;
    }

    /**
     * Appends an element to this list in amortized constant time.
     * If the backing array is full, the list copies its elements into a larger array.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false);
     * list.add(true);   // list is now [true, false, true]
     * list.add(false);  // list is now [true, false, true, false]
     *
     * BooleanList empty = new BooleanList();
     * empty.add(true);   // empty = [true]
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, boolean)
     */
    public void add(final boolean e) throws OutOfMemoryError {
        ensureCapacity(size + 1);

        elementData[size++] = e;
    }

    /**
     * Inserts an element at {@code index}, shifting subsequent elements one position to the right.
     * An index of {@code size()} appends the element.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.add(1, false);  // list is now [true, false, false, true]
     * list.add(0, true);   // list is now [true, true, false, false, true]
     * list.add(5, false);  // appends at the end; list is now [true, true, false, false, true, false]
     *
     * list.add(100, true);   // throws IndexOutOfBoundsException (index > size)
     * }</pre>
     *
     * @param index the insertion index, from zero through {@code size()}
     * @param e the element to insert
     * @throws IndexOutOfBoundsException if {@code index < 0 || index > size()}
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(boolean)
     */
    public void add(final int index, final boolean e) throws IndexOutOfBoundsException, OutOfMemoryError {
        rangeCheckForAdd(index);

        ensureCapacity(size + 1);

        final int numMoved = size - index;

        if (numMoved > 0) {
            N.copy(elementData, index, elementData, index + 1, numMoved);
        }

        elementData[index] = e;

        size++;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true);
     * list.addAll(BooleanList.of(true, false));  // list is now [false, true, true, false]
     * }</pre>
     */
    @Override
    public boolean addAll(final BooleanList c) throws OutOfMemoryError {
        return addAll(size, c);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true);
     * list.addAll(1, BooleanList.of(true, false));  // list is now [false, true, false, true]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final BooleanList c) throws IndexOutOfBoundsException, OutOfMemoryError {
        rangeCheckForAdd(index);

        if (N.isEmpty(c)) {
            return false;
        }

        replaceRangeInternal(index, index, c.elementData, c.size);
        return true;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true);
     * list.addAll(new boolean[] {true, false});  // list is now [false, true, true, false]
     * }</pre>
     */
    @Override
    public boolean addAll(final boolean[] a) throws OutOfMemoryError {
        return addAll(size, a);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true);
     * list.addAll(1, new boolean[] {true, false});  // list is now [false, true, false, true]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final boolean[] a) throws IndexOutOfBoundsException, OutOfMemoryError {
        rangeCheckForAdd(index);

        if (N.isEmpty(a)) {
            return false;
        }

        replaceRangeInternal(index, index, a, a.length);
        return true;
    }

    /**
     * Removes the first occurrence of {@code e}, if present. Use {@link #removeAt(int)}
     * to remove an element by index.
     *
     * <pre>{@code
     * BooleanList flags = BooleanList.of(true, false, true, false);
     * boolean removed = flags.remove(true);       // returns true, flags = [false, true, false]
     * boolean removedAgain = flags.remove(true);  // returns true, flags = [false, false]
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if an occurrence was removed, {@code false} otherwise
     * @see #removeAllOccurrences(boolean)
     */
    public boolean remove(final boolean e) {
        for (int i = 0; i < size; i++) {
            if (elementData[i] == e) {

                fastRemove(i);

                return true;
            }
        }

        return false;
    }

    /**
     * Removes every occurrence of {@code e}, preserving the order of the remaining elements.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false, true);
     * list.removeAllOccurrences(true);   // list is now [false, false]
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if any occurrences were removed, {@code false} otherwise
     * @see #remove(boolean)
     */
    public boolean removeAllOccurrences(final boolean e) {
        int w = indexOf(e);

        if (w < 0) {
            return false;
        }

        final boolean keep = !e;

        for (int i = w + 1; i < size; i++) {
            if (elementData[i] == keep) {
                elementData[w++] = keep;
            }
        }

        N.fill(elementData, w, size, false);
        size = w;

        return true;
    }

    /**
     * Removes the element at the specified index without bounds checking.
     *
     * @param index the index of the element to remove
     */
    private void fastRemove(final int index) {
        final int numMoved = size - index - 1;

        if (numMoved > 0) {
            N.copy(elementData, index + 1, elementData, index, numMoved);
        }

        elementData[--size] = false; // keep the unused tail deterministic; it is reachable via internalArray()
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false);
     * list.removeAll(BooleanList.of(false));  // list is now [true]
     * }</pre>
     *
     * @see #difference(BooleanList)
     * @see #retainAll(BooleanList)
     */
    @Override
    public boolean removeAll(final BooleanList c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return batchRemove(c, false) > 0;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false);
     * list.removeAll(new boolean[] {false});  // list is now [true]
     * }</pre>
     *
     * @see #difference(boolean[])
     * @see #retainAll(boolean[])
     */
    @Override
    public boolean removeAll(final boolean[] a) {
        if (N.isEmpty(a)) {
            return false;
        }

        return removeAll(of(a));
    }

    /**
     * Removes all elements that satisfy {@code p}, preserving the order of the remaining elements.
     * The predicate runs once per element in list order before any elements are moved.
     * If it throws, this method leaves the list unchanged.
     *
     * <p>The predicate must not modify the list. This method allocates a temporary bitmap
     * only when more than 64 elements follow the first match.</p>
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * list.removeIf(b -> b);   // removes all true values, list is now [false, false]
     * }</pre>
     *
     * @param p the predicate that selects elements to remove
     * @return {@code true} if any elements were removed, {@code false} otherwise
     * @throws IllegalArgumentException if {@code p} is {@code null}
     * @see #replaceIf(BooleanPredicate, boolean)
     */
    public boolean removeIf(final BooleanPredicate p) throws IllegalArgumentException {
        N.checkArgNotNull(p, cs.p);

        int first = 0;

        while (first < size && !p.test(elementData[first])) {
            first++;
        }

        if (first == size) {
            return false;
        }

        // The first match is already known. Only the suffix needs to be marked before compaction.
        final int start = first + 1;
        final int remaining = size - start;
        int w = first;

        if (remaining <= Long.SIZE) {
            long kept = 0;

            for (int i = 0; i < remaining; i++) {
                if (!p.test(elementData[start + i])) {
                    kept |= 1L << i;
                }
            }

            // Visit set bits in encounter order. The write cursor stays behind every unread element.
            while (kept != 0) {
                elementData[w++] = elementData[start + Long.numberOfTrailingZeros(kept)];
                kept &= kept - 1;
            }
        } else {
            final long[] removed = new long[((remaining - 1) >>> 6) + 1];

            for (int i = 0; i < remaining; i++) {
                if (p.test(elementData[start + i])) {
                    removed[i >>> 6] |= 1L << i;
                }
            }

            for (int i = 0; i < remaining; i++) {
                if ((removed[i >>> 6] & (1L << i)) == 0) {
                    elementData[w++] = elementData[start + i];
                }
            }
        }

        N.fill(elementData, w, size, false);
        size = w;

        return true;
    }

    /**
     * {@inheritDoc}
     *
     * <p>At most two elements remain.</p>
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * list.removeDuplicates();  // list is now [true, false]
     * }</pre>
     */
    @Override
    public boolean removeDuplicates() {
        if (size < 2) {
            return false;
        } else if (size == 2) {
            if (elementData[0] == elementData[1]) {
                elementData[1] = false;
                size = 1;
                return true;
            } else {
                return false;
            }
        } else {
            for (int i = 1; i < size; i++) {
                if (elementData[i] != elementData[0]) {
                    elementData[1] = elementData[i];

                    N.fill(elementData, 2, size, false);
                    size = 2;
                    return true;
                }
            }

            N.fill(elementData, 1, size, false);
            size = 1;
            return true;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false);
     * list.retainAll(BooleanList.of(false));  // list is now [false, false]
     * }</pre>
     *
     * @see #intersection(BooleanList)
     * @see #removeAll(BooleanList)
     */
    @Override
    public boolean retainAll(final BooleanList c) {
        if (N.isEmpty(c)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return batchRemove(c, true) > 0;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false);
     * list.retainAll(new boolean[] {false});  // list is now [false, false]
     * }</pre>
     *
     * @see #intersection(boolean[])
     * @see #removeAll(boolean[])
     */
    @Override
    public boolean retainAll(final boolean[] a) {
        if (N.isEmpty(a)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return retainAll(BooleanList.of(a));
    }

    // Check whether the shorter list is a prefix of the longer one. Two views of
    // the same array always qualify because both start at index zero.
    private boolean prefixMatches(final BooleanList other) {
        final int length = Math.min(size, other.size);
        return elementData == other.elementData || Arrays.equals(elementData, 0, length, other.elementData, 0, length);
    }

    /**
     * Filters this list in place using membership in {@code c}, preserving the order of the retained elements.
     *
     * @param c the list of values to test for membership
     * @param complement {@code true} to keep matches, {@code false} to remove matches
     * @return the number of elements removed
     */
    private int batchRemove(final BooleanList c, final boolean complement) {
        if (size == 0) {
            return 0;
        }

        // Avoid prefixMatches(c) here: an Arrays.equals scan would degrade O(1)-expected mixed
        // boolean checks to O(n). Shared backing arrays always match on [0, size) from index 0.
        if (size <= c.size && elementData == c.elementData) {
            if (complement) {
                return 0;
            }

            final int removed = size;
            clear();
            return removed;
        }

        // A non-empty boolean list already contains c.elementData[0], so only the opposite value needs a scan.
        // Membership in c is resolved before any element is moved, keeping self-aliasing and shared arrays safe.
        final boolean first = c.elementData[0];

        if (c.indexOf(!first, 1) >= 0) {
            if (complement) {
                return 0;
            }

            final int removed = size;
            clear();
            return removed;
        }

        final int oldSize = size;
        removeAllOccurrences(complement ? !first : first);
        return oldSize - size;
    }

    /**
     * Removes and returns the element at {@code index}, shifting subsequent elements
     * one position to the left. Use {@link #remove(boolean)} to remove an element by value.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * boolean removed = list.removeAt(1);  // returns false; list is now [true, true, false]
     * list.removeAt(0);                    // returns true; list is now [true, false]
     *
     * list.removeAt(5);                     // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to remove
     * @return the removed element
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     * @see #removeAllAt(int...)
     */
    public boolean removeAt(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final boolean oldValue = elementData[index];

        fastRemove(index);

        return oldValue;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false, true);
     * list.removeAllAt(3, 1, 1);  // list is now [false, false]
     * }</pre>
     *
     * @see #removeAt(int)
     */
    @Override
    public void removeAllAt(final int... indices) throws IndexOutOfBoundsException {
        if (N.isEmpty(indices)) {
            return;
        }

        final int newSize = compactAfterRemovingIndices(elementData, size, indices);
        N.fill(elementData, newSize, size, false);
        size = newSize;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false, true);
     * list.removeRange(1, 3);  // list is now [false, true]
     * }</pre>
     */
    @Override
    public void removeRange(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, size());

        if (fromIndex == toIndex) {
            return;
        }

        final int size = size();//NOSONAR
        final int newSize = size - (toIndex - fromIndex);

        if (toIndex < size) {
            System.arraycopy(elementData, toIndex, elementData, fromIndex, size - toIndex);
        }

        N.fill(elementData, newSize, size, false);

        this.size = newSize;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, false, true, true);
     * list.moveRange(0, 2, 2);  // list is now [true, true, false, false]
     * }</pre>
     */
    @Override
    public void moveRange(final int fromIndex, final int toIndex, final int newPositionAfterMove) throws IndexOutOfBoundsException {
        N.checkIndexAndStartPositionForMoveRange(fromIndex, toIndex, newPositionAfterMove, size);

        N.moveRange(elementData, fromIndex, toIndex, newPositionAfterMove);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false, true);
     * list.replaceRange(1, 3, BooleanList.of(false));  // list is now [false, false, true]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final BooleanList replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
        if (N.isEmpty(replacement)) {
            removeRange(fromIndex, toIndex);
            return;
        }

        checkFromToIndex(fromIndex, toIndex);
        replaceRangeInternal(fromIndex, toIndex, replacement.elementData, replacement.size);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false, true);
     * list.replaceRange(1, 3, new boolean[] {false});  // list is now [false, false, true]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final boolean[] replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
        if (N.isEmpty(replacement)) {
            removeRange(fromIndex, toIndex);
            return;
        }

        checkFromToIndex(fromIndex, toIndex);
        replaceRangeInternal(fromIndex, toIndex, replacement, replacement.length);
    }

    private void replaceRangeInternal(final int fromIndex, final int toIndex, final boolean[] replacement, final int replacementSize) {
        final int newSize = checkedCapacity((long) size - (toIndex - fromIndex) + replacementSize);
        final boolean[] dest = newSize > elementData.length ? new boolean[calNewCapacity(newSize, elementData.length)] : elementData;

        if (dest != elementData && fromIndex > 0) {
            System.arraycopy(elementData, 0, dest, 0, fromIndex);
        }

        // Move the suffix first. Its destination starts beyond the replacement's source prefix
        // even for a self-insertion or another list sharing this array.
        if (toIndex < size && (dest != elementData || newSize != size)) {
            System.arraycopy(elementData, toIndex, dest, fromIndex + replacementSize, size - toIndex);
        }

        System.arraycopy(replacement, 0, dest, fromIndex, replacementSize);

        if (newSize < size) {
            N.fill(dest, newSize, size, false);
        }

        elementData = dest;
        size = newSize;
    }

    /**
     * Replaces every occurrence of {@code oldVal} with {@code newVal}.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * int count = list.replaceAll(true, false);   // returns 2
     * // list is now [false, false, false, false]
     * }</pre>
     *
     * @param oldVal the value to find
     * @param newVal the replacement value
     * @return the number of matches, even if the old and new values compare equal
     * @see #replaceIf(BooleanPredicate, boolean)
     */
    public int replaceAll(final boolean oldVal, final boolean newVal) {
        if (size() == 0) {
            return 0;
        }

        if (oldVal == newVal) {
            return frequency(oldVal);
        }

        int result = 0;

        for (int i = 0, len = size(); i < len; i++) {
            if (elementData[i] == oldVal) {
                elementData[i] = newVal;

                result++;
            }
        }

        return result;
    }

    /**
     * Replaces each element with the result of applying {@code operator} to it in list order.
     * If the operator throws, earlier replacements remain in the list.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * list.replaceAll(b -> !b);   // negates all values
     * // list is now [false, true, false, true]
     * }</pre>
     *
     * @param operator the function applied to each element
     * @throws IllegalArgumentException if {@code operator} is {@code null}
     */
    public void replaceAll(final BooleanUnaryOperator operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        for (int i = 0, len = size(); i < len; i++) {
            elementData[i] = operator.applyAsBoolean(elementData[i]);
        }
    }

    /**
     * Replaces each element that satisfies {@code predicate} with {@code newValue}.
     * Elements are tested and replaced in list order. If the predicate throws, earlier
     * replacements remain in the list.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * boolean modified = list.replaceIf(b -> b, false);   // replace all true with false
     * // list is now [false, false, false, false], modified is true
     * }</pre>
     *
     * @param predicate the predicate that selects elements to replace
     * @param newValue the replacement value
     * @return {@code true} if any element matched, even if its value was already {@code newValue},
     *         {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see #removeIf(BooleanPredicate)
     * @see #replaceAll(boolean, boolean)
     */
    public boolean replaceIf(final BooleanPredicate predicate, final boolean newValue) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        boolean result = false;

        for (int i = 0, len = size(); i < len; i++) {
            if (predicate.test(elementData[i])) {
                elementData[i] = newValue;

                result = true;
            }
        }

        return result;
    }

    /**
     * Replaces every element in this list with {@code value} without changing the size.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.fill(false);  // list is now [false, false, false]
     * list.fill(true);   // list is now [true, true, true]
     *
     * BooleanList empty = new BooleanList();
     * empty.fill(true);   // empty is still [] (no elements to fill)
     * }</pre>
     *
     * @param value the value to store
     * @see #fill(int, int, boolean)
     */
    public void fill(final boolean value) {
        fill(0, size(), value);
    }

    /**
     * Replaces every element in {@code [fromIndex, toIndex)} with {@code value}.
     * Elements outside the range are unchanged.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, true, true, true, true);
     * list.fill(1, 4, false);
     * // list is now [true, false, false, false, true]
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param value the value to store
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #fill(boolean)
     */
    public void fill(final int fromIndex, final int toIndex, final boolean value) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        N.fill(elementData, fromIndex, toIndex, value);
    }

    /**
     * Returns {@code true} if this list contains {@code valueToFind}.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, true, true);
     * list.contains(true);   // returns true
     * list.contains(false);  // returns false
     *
     * BooleanList empty = new BooleanList();
     * empty.contains(true);   // returns false
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return {@code true} if the value occurs at least once, {@code false} otherwise
     * @see #indexOf(boolean)
     */
    public boolean contains(final boolean valueToFind) {
        return indexOf(valueToFind) >= 0;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, false);
     * list.containsAny(BooleanList.of(true, false));  // true
     * }</pre>
     *
     * @see #disjoint(BooleanList)
     */
    @Override
    public boolean containsAny(final BooleanList c) {
        return !disjoint(c);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, false);
     * list.containsAny(new boolean[] {true, false});  // true
     * }</pre>
     *
     * @see #disjoint(boolean[])
     */
    @Override
    public boolean containsAny(final boolean[] a) {
        return !disjoint(a);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true);
     * list.containsAll(BooleanList.of(false, false));  // true
     * }</pre>
     *
     * @see #containsAny(BooleanList)
     */
    @Override
    public boolean containsAll(final BooleanList c) {
        // Avoid prefixMatches(c) here: an Arrays.equals scan would degrade O(1)-expected mixed
        // boolean membership checks to O(n).
        if (N.isEmpty(c) || (size >= c.size && elementData == c.elementData)) {
            return true;
        } else if (isEmpty()) {
            return false;
        } else if (size <= c.size) {
            // A mixed receiver contains every possible value, even for a much larger argument.
            final boolean first = elementData[0];
            return indexOf(!first, 1) >= 0 || c.indexOf(!first) < 0;
        }

        final boolean first = c.elementData[0];
        return contains(first) && (c.indexOf(!first, 1) < 0 || contains(!first));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true);
     * list.containsAll(new boolean[] {false, false});  // true
     * }</pre>
     *
     * @see #containsAny(boolean[])
     */
    @Override
    public boolean containsAll(final boolean[] a) {
        if (N.isEmpty(a)) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        return containsAll(of(a));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, false);
     * list.disjoint(BooleanList.of(true));  // true
     * }</pre>
     *
     * @see #containsAny(BooleanList)
     */
    @Override
    public boolean disjoint(final BooleanList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return true;
        }

        final boolean aFirst = elementData[0];
        final boolean bFirst = c.elementData[0];

        if (aFirst == bFirst) {
            return false;
        }

        // The first values differ. A change in either list proves an overlap.
        if (size <= c.size) {
            return indexOf(bFirst, 1) < 0 && c.indexOf(aFirst, 1) < 0;
        }

        return c.indexOf(aFirst, 1) < 0 && indexOf(bFirst, 1) < 0;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, false);
     * list.disjoint(new boolean[] {true});  // true
     * }</pre>
     *
     * @see #containsAny(boolean[])
     */
    @Override
    public boolean disjoint(final boolean[] b) {
        if (isEmpty() || N.isEmpty(b)) {
            return true;
        }

        return disjoint(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false);
     * BooleanList result = list.intersection(BooleanList.of(true, false));  // [false, true]
     * }</pre>
     *
     * @see #intersection(boolean[])
     * @see #difference(BooleanList)
     * @see #symmetricDifference(BooleanList)
     * @see N#intersection(boolean[], boolean[])
     */
    @Override
    public BooleanList intersection(final BooleanList b) {
        if (isEmpty() || N.isEmpty(b)) {
            return new BooleanList();
        } else if (prefixMatches(b)) {
            return copy(0, Math.min(size, b.size));
        }

        final int aTrue = frequency(true);
        final int aFalse = size - aTrue;
        final int bTrue = b.frequency(true);
        final int bFalse = b.size - bTrue;

        return selectOccurrences(Math.min(aFalse, bFalse), Math.min(aTrue, bTrue), true);
    }

    BooleanList selectOccurrences(final int falseCount, final int trueCount, final boolean earliest) {
        final int len = falseCount + trueCount;

        if (len == 0) {
            return new BooleanList();
        } else if (len == size) {
            return copy();
        }

        // Intersection and right-side survivors keep the first matches. Subtraction cancels
        // the first matches, leaving the last occurrences in their original order.
        final int step = earliest ? 1 : -1;
        int remainingFalse = falseCount;
        int remainingTrue = trueCount;

        for (int i = earliest ? 0 : size - 1; remainingFalse > 0 && remainingTrue > 0; i += step) {
            if (elementData[i]) {
                remainingTrue--;
            } else {
                remainingFalse--;
            }
        }

        // Until one count runs out, every value is retained. The rest is a single run.
        final boolean[] result = new boolean[len];
        final int copied = len - remainingFalse - remainingTrue;

        if (copied > 0) {
            System.arraycopy(elementData, earliest ? 0 : size - copied, result, earliest ? 0 : len - copied, copied);
        }

        if (remainingTrue > 0) {
            Arrays.fill(result, earliest ? copied : 0, earliest ? len : remainingTrue, true);
        }

        return of(result);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false);
     * BooleanList result = list.intersection(new boolean[] {true, false});  // [false, true]
     * }</pre>
     *
     * @see #intersection(BooleanList)
     * @see #difference(boolean[])
     * @see #symmetricDifference(boolean[])
     * @see N#intersection(boolean[], boolean[])
     */
    @Override
    public BooleanList intersection(final boolean[] b) {
        return isEmpty() || N.isEmpty(b) ? new BooleanList() : intersection(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false);
     * BooleanList result = list.difference(BooleanList.of(false));  // [true, false]
     * }</pre>
     *
     * @see #difference(boolean[])
     * @see #intersection(BooleanList)
     * @see #symmetricDifference(BooleanList)
     * @see N#difference(boolean[], boolean[])
     */
    @Override
    public BooleanList difference(final BooleanList b) {
        if (isEmpty()) {
            return new BooleanList();
        }

        if (N.isEmpty(b)) {
            return copy();
        }

        if (prefixMatches(b)) {
            return size <= b.size ? new BooleanList() : copy(b.size, size);
        }

        final int aTrue = frequency(true);
        final int aFalse = size - aTrue;
        final int bTrue = b.frequency(true);
        final int bFalse = b.size - bTrue;

        return selectOccurrences(Math.max(0, aFalse - bFalse), Math.max(0, aTrue - bTrue), false);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false);
     * BooleanList result = list.difference(new boolean[] {false});  // [true, false]
     * }</pre>
     *
     * @see #difference(BooleanList)
     * @see #intersection(boolean[])
     * @see #symmetricDifference(boolean[])
     * @see N#difference(boolean[], boolean[])
     */
    @Override
    public BooleanList difference(final boolean[] b) {
        if (isEmpty()) {
            return new BooleanList();
        }

        if (N.isEmpty(b)) {
            return copy();
        }

        return difference(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false);
     * BooleanList result = list.symmetricDifference(BooleanList.of(false, true, false));  // [false, true]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(boolean[])
     * @see #intersection(BooleanList)
     * @see #difference(BooleanList)
     * @see N#symmetricDifference(boolean[], boolean[])
     */
    @Override
    public BooleanList symmetricDifference(final BooleanList b) {
        if (N.isEmpty(b)) {
            return this.copy();
        } else if (isEmpty()) {
            return b.copy();
        }

        // Only a longer left operand can contribute its tail directly. Right-side
        // survivors are taken from their earliest positions, including duplicates.
        if (size >= b.size && prefixMatches(b)) {
            return size == b.size ? new BooleanList() : copy(b.size, size);
        }

        final int aTrue = frequency(true);
        final int aFalse = size - aTrue;
        final int bTrue = b.frequency(true);
        final int bFalse = b.size - bTrue;
        final int resLen = checkSymmetricDifferenceLength(aFalse, aTrue, bFalse, bTrue);
        final int extraFalse = aFalse - bFalse;
        final int extraTrue = aTrue - bTrue;

        if (extraFalse >= 0 && extraTrue >= 0) {
            return selectOccurrences(extraFalse, extraTrue, false);
        } else if (extraFalse <= 0 && extraTrue <= 0) {
            return b.selectOccurrences(-extraFalse, -extraTrue, true);
        }

        // When both operands contribute, each contributes only one of the two values.
        final boolean[] result = new boolean[resLen];

        if (extraTrue > 0) {
            Arrays.fill(result, 0, extraTrue, true);
        } else {
            Arrays.fill(result, extraFalse, resLen, true);
        }

        return of(result);
    }

    // Widen to long before adding: each term can be up to MAX_ARRAY_SIZE, so 32-bit int addition could wrap negative.
    static int checkSymmetricDifferenceLength(final int aFalse, final int aTrue, final int bFalse, final int bTrue) {
        return checkedCapacity(Math.abs((long) aFalse - bFalse) + Math.abs((long) aTrue - bTrue));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false);
     * BooleanList result = list.symmetricDifference(new boolean[] {false, true, false});  // [false, true]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(BooleanList)
     * @see #intersection(boolean[])
     * @see #difference(boolean[])
     * @see N#symmetricDifference(boolean[], boolean[])
     */
    @Override
    public BooleanList symmetricDifference(final boolean[] b) {
        if (N.isEmpty(b)) {
            return copy();
        } else if (isEmpty()) {
            return copyOf(b);
        }

        return symmetricDifference(of(b));
    }

    /**
     * Counts the occurrences of {@code valueToFind} in this list.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false, true);
     * int count = list.frequency(true);   // returns 3
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the number of occurrences, or zero if the value is absent
     */
    public int frequency(final boolean valueToFind) {
        final int trueCount = N.countTrue(elementData, 0, size);
        return valueToFind ? trueCount : size - trueCount;
    }

    /**
     * Returns the index of the first occurrence of {@code valueToFind} in this list.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * list.indexOf(false);  // returns 1
     * list.indexOf(true);   // returns 0
     *
     * BooleanList allTrue = BooleanList.of(true, true);
     * allTrue.indexOf(false);   // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the first matching index, or {@code -1} if the value is absent
     * @see #indexOf(boolean, int)
     */
    public int indexOf(final boolean valueToFind) {
        return indexOf(valueToFind, 0);
    }

    /**
     * Searches forward for {@code valueToFind} starting at {@code fromIndex} (inclusive).
     * A negative index starts the search at zero. An index at or beyond {@code size()} gives {@code -1}.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * list.indexOf(true, 1);   // returns 2 (first true at or after index 1)
     * list.indexOf(false, 2);  // returns 3
     *
     * list.indexOf(true, -5);  // returns 0 (negative fromIndex treated as 0)
     * list.indexOf(true, 10);  // returns -1 (fromIndex >= size)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param fromIndex the starting index (inclusive)
     * @return the first matching index at or after {@code fromIndex}, or {@code -1} if no match exists
     * @see #indexOf(boolean)
     */
    public int indexOf(final boolean valueToFind, final int fromIndex) {
        if (fromIndex >= size) {
            return N.INDEX_NOT_FOUND;
        }

        for (int i = N.max(fromIndex, 0); i < size; i++) {
            if (elementData[i] == valueToFind) {
                return i;
            }
        }

        return N.INDEX_NOT_FOUND;
    }

    /**
     * Returns the index of the last occurrence of {@code valueToFind} in this list.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * list.lastIndexOf(true);   // returns 2
     * list.lastIndexOf(false);  // returns 3
     *
     * BooleanList allTrue = BooleanList.of(true, true);
     * allTrue.lastIndexOf(false);   // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the last matching index, or {@code -1} if the value is absent
     * @see #lastIndexOf(boolean, int)
     */
    public int lastIndexOf(final boolean valueToFind) {
        return lastIndexOf(valueToFind, size - 1);
    }

    /**
     * Searches backward for {@code valueToFind} starting at {@code startIndexFromBack} (inclusive).
     * The starting index is measured from the beginning of the list. An index at or beyond
     * {@code size()} starts at the last element. A negative index gives {@code -1}.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * list.lastIndexOf(true, 1);   // returns 0 (last true at or before index 1)
     * list.lastIndexOf(false, 2);  // returns 1
     *
     * list.lastIndexOf(true, 10);  // returns 2 (startIndexFromBack >= size: search from last element)
     * list.lastIndexOf(true, -1);  // returns -1 (negative startIndexFromBack)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param startIndexFromBack the starting index (inclusive)
     * @return the last matching index at or before {@code startIndexFromBack}, or {@code -1} if no match exists
     * @see #lastIndexOf(boolean)
     */
    public int lastIndexOf(final boolean valueToFind, final int startIndexFromBack) {
        if (startIndexFromBack < 0 || size == 0) {
            return N.INDEX_NOT_FOUND;
        }

        for (int i = N.min(startIndexFromBack, size - 1); i >= 0; i--) {
            if (elementData[i] == valueToFind) {
                return i;
            }
        }

        return N.INDEX_NOT_FOUND;
    }

    /**
     * Performs {@code action} on each element in list order until all elements have been
     * processed or the action throws. The action must not modify this list.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * int[] trueCount = {0};
     * list.forEach(b -> { if (b) trueCount[0]++; });   // trueCount[0] is now 2
     *
     * BooleanList empty = new BooleanList();
     * empty.forEach(b -> trueCount[0]++);   // action not invoked; trueCount[0] unchanged
     * }</pre>
     *
     * @param action the action to perform on each element
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @see #forEach(int, int, BooleanConsumer)
     */
    public void forEach(final BooleanConsumer action) throws IllegalArgumentException {
        forEach(0, size, action);
    }

    /**
     * Performs {@code action} starting at {@code fromIndex} and stopping before {@code toIndex}.
     * Traversal proceeds forward if the start is smaller and backward if it is larger.
     * Equal endpoints select no elements. The action must not modify this list.
     *
     * <p>For backward traversal, {@code fromIndex == size()} starts at the last element.
     * Use {@code toIndex == -1} to include index zero. On an empty list,
     * {@code forEach(0, -1, action)} performs no calls.</p>
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, false, true, false);
     * BooleanList forward = new BooleanList();
     * list.forEach(1, 3, forward::add);  // forward is [false, true]
     * BooleanList backward = new BooleanList();
     * list.forEach(list.size(), -1, backward::add);  // backward is [false, true, false, false]
     * }</pre>
     *
     * @param fromIndex the inclusive starting index, from zero through {@code size()}
     * @param toIndex the exclusive end, from {@code -1} through {@code size()}
     * @param action the action to perform on each element
     * @throws IndexOutOfBoundsException if either endpoint is outside its allowed range
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @see #copy(int, int, int)
     */
    public void forEach(final int fromIndex, final int toIndex, final BooleanConsumer action) throws IndexOutOfBoundsException, IllegalArgumentException {
        final int start = checkedTraversalStart(fromIndex, toIndex);
        N.checkArgNotNull(action, cs.action);

        if (start <= toIndex) {
            for (int i = start; i < toIndex; i++) {
                action.accept(elementData[i]);
            }
        } else {
            for (int i = start; i > toIndex; i--) {
                action.accept(elementData[i]);
            }
        }
    }

    /**
     * Returns the first element as an {@link OptionalBoolean} without removing it.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.first().isPresent();  // returns true
     * list.first().get();        // returns true
     *
     * BooleanList empty = new BooleanList();
     * empty.first().isPresent();   // returns false
     * }</pre>
     *
     * @return the first element, or an empty optional if this list is empty
     * @see #getFirst()
     * @see #last()
     */
    public OptionalBoolean first() {
        return size() == 0 ? OptionalBoolean.empty() : OptionalBoolean.of(elementData[0]);
    }

    /**
     * Returns the last element as an {@link OptionalBoolean} without removing it.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.last().isPresent();  // returns true
     * list.last().get();        // returns true
     *
     * BooleanList empty = new BooleanList();
     * empty.last().isPresent();   // returns false
     * }</pre>
     *
     * @return the last element, or an empty optional if this list is empty
     * @see #getLast()
     * @see #first()
     */
    public OptionalBoolean last() {
        return size() == 0 ? OptionalBoolean.empty() : OptionalBoolean.of(elementData[size() - 1]);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false, true);
     * BooleanList result = list.distinct(1, 4);  // [true, false]
     * }</pre>
     */
    @Override
    public BooleanList distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return of(N.distinct(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false);
     * list.containsDuplicates();  // true
     * }</pre>
     */
    @Override
    public boolean containsDuplicates() {
        if (size < 2) {
            return false;
        } else if (size == 2) {
            return elementData[0] == elementData[1];
        } else {
            return true;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>The value {@code false} precedes {@code true}.</p>
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, true);
     * list.isSorted();  // true
     * }</pre>
     */
    @Override
    public boolean isSorted() {
        return N.isSorted(elementData, 0, size);
    }

    /**
     * {@inheritDoc}
     *
     * <p>The value {@code false} precedes {@code true}.</p>
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, false);
     * list.sort();  // list is now [false, false, true]
     * }</pre>
     */
    @Override
    public void sort() {
        N.sort(elementData, 0, size);
    }

    /**
     * {@inheritDoc}
     *
     * <p>The value {@code true} precedes {@code false}.</p>
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false);
     * list.reverseSort();  // list is now [true, false, false]
     * }</pre>
     */
    @Override
    public void reverseSort() {
        N.reverseSort(elementData, 0, size);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false, true);
     * list.reverse();  // list is now [true, false, true, false]
     * }</pre>
     */
    @Override
    public void reverse() {
        if (size > 1) {
            N.reverse(elementData, 0, size);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false, true);
     * list.reverse(1, 3);  // list is now [false, false, true, true]
     * }</pre>
     */
    @Override
    public void reverse(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        if (toIndex - fromIndex > 1) {
            N.reverse(elementData, fromIndex, toIndex);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false, true);
     * list.rotate(1);  // list is now [true, false, true, false]
     * }</pre>
     *
     * @see N#rotate(boolean[], int)
     */
    @Override
    public void rotate(final int distance) {
        if (size > 1) {
            N.rotate(elementData, 0, size, distance);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false, true);
     * list.shuffle();
     * }</pre>
     */
    @Override
    public void shuffle() {
        if (size() > 1) {
            N.shuffle(elementData, 0, size);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false, true);
     * list.shuffle(new Random(42));
     * }</pre>
     */
    @Override
    public void shuffle(final Random random) throws IllegalArgumentException {
        N.checkArgNotNull(random, cs.random);

        if (size() > 1) {
            N.shuffle(elementData, 0, size, random);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false, true);
     * list.swap(0, 3);  // list is now [true, true, false, false]
     * }</pre>
     */
    @Override
    public void swap(final int i, final int j) throws IndexOutOfBoundsException {
        rangeCheck(i);
        rangeCheck(j);

        if (i != j) {
            final boolean tmp = elementData[i];
            elementData[i] = elementData[j];
            elementData[j] = tmp;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true);
     * BooleanList result = list.copy();  // [false, true]
     * result.set(0, true);  // list remains [false, true]
     * }</pre>
     */
    @Override
    public BooleanList copy() {
        return new BooleanList(N.copyOfRange(elementData, 0, size));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false, true);
     * BooleanList result = list.copy(1, 3);  // [true, false]
     * }</pre>
     */
    @Override
    public BooleanList copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return new BooleanList(N.copyOfRange(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false, true);
     * BooleanList alternate = list.copy(0, list.size(), 2);     // [false, false]
     * BooleanList reversed = list.copy(list.size(), -1, -1);  // [true, false, true, false]
     * }</pre>
     *
     * @see N#copyOfRange(boolean[], int, int, int)
     */
    @Override
    public BooleanList copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException {
        return new BooleanList(N.copyOfRange(elementData, checkedTraversalStart(fromIndex, toIndex), toIndex, step));
    }

    /**
     * {@inheritDoc}
     */
    @Beta
    @Override
    public BooleanList trimToSize() {
        if (elementData.length > size) {
            elementData = size == 0 ? N.EMPTY_BOOLEAN_ARRAY : N.copyOfRange(elementData, 0, size);
        }

        return this;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void clear() {
        if (size > 0) {
            N.fill(elementData, 0, size, false);
        }

        size = 0;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean isEmpty() {
        return size == 0;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public int size() {
        return size;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true, false, true);
     * List<Boolean> values = list.boxed(1, 3);  // [true, false]
     * }</pre>
     */
    @Override
    public List<Boolean> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.toList(elementData, fromIndex, toIndex);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(false, true);
     * boolean[] values = list.toArray();
     * values[0] = true;  // list remains [false, true]
     * }</pre>
     */
    @Override
    public boolean[] toArray() {
        return N.copyOfRange(elementData, 0, size);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Set<Boolean> toSet(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.toSet(elementData, fromIndex, toIndex);
    }

    /**
     * {@inheritDoc}
     *
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <C extends Collection<Boolean>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        checkFromToIndex(fromIndex, toIndex);
        return N.toCollection(elementData, fromIndex, toIndex, supplier);
    }

    /**
     * {@inheritDoc}
     *
     * <p>The default factory counts both values in one pass and stores at most two entries.</p>
     *
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Multiset<Boolean> toMultiset(final int fromIndex, final int toIndex, final IntFunction<Multiset<Boolean>> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException {
        return super.toMultiset(fromIndex, toIndex, supplier);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * BooleanIterator it = BooleanList.of(false, true).iterator();
     * boolean first = it.nextBoolean();  // false
     * }</pre>
     *
     * @return a {@link BooleanIterator} that reads the elements in list order
     */
    @Override
    public BooleanIterator iterator() {
        if (isEmpty()) {
            return BooleanIterator.EMPTY;
        }

        return BooleanIterator.of(elementData, 0, size);
    }

    /**
     * Returns a sequential stream over this list in list order.
     * The stream boxes each {@code boolean} as a {@link Boolean}.
     *
     * <p>The stream captures the backing array and the range at creation. Later writes to
     * that array can affect unread elements. Appending elements does not extend the range,
     * and replacing the array leaves the stream reading the original array. Do not modify
     * the list or the array during traversal.</p>
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * long trueCount = list.stream().filter(b -> b).count();   // returns 2
     *
     * BooleanList empty = new BooleanList();
     * empty.stream().count();   // returns 0
     * }</pre>
     *
     * @return a sequential {@link Stream} of the list elements
     * @see #stream(int, int)
     */
    public Stream<Boolean> stream() {
        return Stream.of(elementData, 0, size());
    }

    /**
     * Returns a sequential stream over the range {@code [fromIndex, toIndex)} in list order.
     * The stream boxes each {@code boolean} as a {@link Boolean}.
     *
     * <p>The stream captures the backing array and the range at creation. Later writes to
     * that array can affect unread elements. Appending elements does not extend the range,
     * and replacing the array leaves the stream reading the original array. Do not modify
     * the list or the array during traversal.</p>
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false, true);
     * long trueCount = list.stream(1, 4).filter(b -> b).count();  // returns 1 (index 2 is the only true in [1,4))
     * list.stream(0, 5).count();                                  // returns 5
     *
     * list.stream(0, 10);                                          // throws IndexOutOfBoundsException (toIndex > size)
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a sequential {@link Stream} of the selected elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #stream()
     */
    public Stream<Boolean> stream(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return Stream.of(elementData, fromIndex, toIndex);
    }

    /**
     * Returns the first element without removing it. Use {@link #first()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.getFirst();   // returns true
     *
     * BooleanList empty = new BooleanList();
     * empty.getFirst();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the first element
     * @throws NoSuchElementException if this list is empty
     * @see #getLast()
     * @see #removeFirst()
     */
    public boolean getFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[0];
    }

    /**
     * Returns the last element without removing it. Use {@link #last()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.getLast();   // returns true
     *
     * BooleanList single = BooleanList.of(false);
     * single.getLast();   // returns false
     *
     * BooleanList empty = new BooleanList();
     * empty.getLast();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the last element
     * @throws NoSuchElementException if this list is empty
     * @see #getFirst()
     * @see #removeLast()
     */
    public boolean getLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[size - 1];
    }

    /**
     * Inserts an element at the beginning of this list, shifting all existing elements
     * one position to the right. This takes linear time.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false);
     * list.addFirst(true);   // list is now [true, true, false]
     *
     * BooleanList empty = new BooleanList();
     * empty.addFirst(false);   // empty = [false]
     * }</pre>
     *
     * @param e the element to insert
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, boolean)
     * @see #addLast(boolean)
     */
    public void addFirst(final boolean e) throws OutOfMemoryError {
        add(0, e);
    }

    /**
     * Appends an element to this list in amortized constant time.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false);
     * list.addLast(true);   // list is now [true, false, true]
     *
     * BooleanList empty = new BooleanList();
     * empty.addLast(false);   // empty = [false]
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(boolean)
     * @see #addFirst(boolean)
     */
    public void addLast(final boolean e) throws OutOfMemoryError {
        add(e);
    }

    /**
     * Removes and returns the first element, shifting all remaining elements
     * one position to the left. This takes linear time.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * boolean first = list.removeFirst();   // returns true; list is now [false, true]
     *
     * BooleanList empty = new BooleanList();
     * empty.removeFirst();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeLast()
     * @see #getFirst()
     */
    public boolean removeFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return removeAt(0);
    }

    /**
     * Removes and returns the last element in constant time.
     *
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * boolean last = list.removeLast();   // returns true; list is now [true, false]
     *
     * BooleanList empty = new BooleanList();
     * empty.removeLast();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeFirst()
     * @see #getLast()
     */
    public boolean removeLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        final boolean oldValue = elementData[--size];
        elementData[size] = false;
        return oldValue;
    }

    /**
     * Returns a hash code based on the elements and their order, excluding unused capacity.
     * The result is equivalent to {@code Arrays.hashCode(toArray())}.
     * Avoid modifying this list while it is a key in a hash map or an element of a hash set.
     *
     * @return the hash code of this list
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return N.hashCode(elementData, 0, size);
    }

    /**
     * Returns {@code true} if {@code obj} is a {@code BooleanList} with the same size and equal
     * elements at every corresponding index.
     *
     * @param obj the object to compare with this list
     * @return {@code true} if the lists are equal, {@code false} otherwise
     * @see #hashCode()
     */
    @SuppressFBWarnings
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (obj instanceof BooleanList other) {
            return size == other.size && N.equals(elementData, 0, other.elementData, 0, size);
        }

        return false;
    }

    /**
     * Returns the elements in list order, enclosed in square brackets and separated
     * by a comma and a space. An empty list is represented by {@code []}.
     *
     * <pre>{@code
     * BooleanList.of(false, true, false).toString();  // "[false, true, false]"
     * }</pre>
     *
     * @return the string representation of this list
     */
    @Override
    public String toString() {
        return size == 0 ? Strings.STR_FOR_EMPTY_ARRAY : N.toString(elementData, 0, size);
    }

    /**
     * Ensures that the backing array can hold at least {@code minCapacity} elements.
     *
     * @param minCapacity the required capacity
     * @throws OutOfMemoryError if {@code minCapacity} is negative, exceeds the maximum supported
     *         array size, or requires an array that cannot be allocated
     */
    private void ensureCapacity(final int minCapacity) throws OutOfMemoryError {
        checkedCapacity(minCapacity);

        if (elementData.length == 0) {
            elementData = new boolean[Math.max(DEFAULT_CAPACITY, minCapacity)];
        } else if (minCapacity > elementData.length) {
            elementData = Arrays.copyOf(elementData, calNewCapacity(minCapacity, elementData.length));
        }
    }

    /**
     * Writes the elements in {@code [0, size())} to the stream. Excluding unused capacity
     * keeps values beyond the logical end of a shared array out of the serialized form.
     * The field names and types are unchanged so older streams remain readable.
     *
     * @param os the stream to write to
     * @throws IOException if writing the list fields fails
     */
    @Serial
    private void writeObject(final ObjectOutputStream os) throws IOException {
        final ObjectOutputStream.PutField fields = os.putFields();

        fields.put("elementData", size == elementData.length ? elementData : N.copyOfRange(elementData, 0, size));
        fields.put("size", size);

        os.writeFields();
    }

    /**
     * Restores the list after verifying that the stored size fits the backing array.
     *
     * @param is the stream to read from
     * @throws IOException if reading the fields fails, the stored array is {@code null} or has the wrong type,
     *         or the stored size is negative or exceeds the array length
     * @throws ClassNotFoundException if a class needed to restore a field cannot be resolved
     */
    @Serial
    private void readObject(final ObjectInputStream is) throws IOException, ClassNotFoundException {
        final ObjectInputStream.GetField fields = is.readFields();
        final Object a = fields.get("elementData", null);
        final int sz = fields.get("size", 0);

        if (!(a instanceof boolean[] array) || sz < 0 || sz > array.length) {
            throw new InvalidObjectException(
                    "Invalid serialized BooleanList: size=" + sz + ", elementData=" + (a == null ? "null" : a.getClass().getSimpleName()));
        }

        elementData = array.length == 0 ? N.EMPTY_BOOLEAN_ARRAY : array;
        size = sz;
    }

}
