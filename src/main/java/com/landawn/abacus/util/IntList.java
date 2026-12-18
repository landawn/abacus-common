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
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.stream.IntStream;

/**
 * A resizable array of primitive {@code int} values. Indexed reads and writes
 * take constant time. Appending takes amortized constant time, and inserting or
 * removing an element shifts the following elements.
 *
 * <p>{@link #of(int...)} and the array constructors share storage with the input
 * until the list replaces its backing array. Use {@link #copyOf(int[])} for
 * independent storage. {@link #toArray()} and serialization include only the first
 * {@link #size()} elements, excluding unused capacity.</p>
 *
 * <p>Use {@link #range(int, int)} for a half-open range or {@link #rangeClosed(int, int)}
 * for an inclusive end. To sum values that may exceed the range of an {@code int},
 * convert to a long stream before summing.</p>
 *
 * <pre>{@code
 * IntList values = IntList.range(0, 5);
 * values.removeIf(i -> i % 2 == 0);     // [1, 3]
 * long sum = values.stream().mapToLong(i -> i).sum();
 * }</pre>
 *
 * <p>{@link #containsAll(IntList)} ignores duplicate counts.
 * {@link #intersection(IntList)}, {@link #difference(IntList)} and
 * {@link #symmetricDifference(IntList)} match occurrences one for one.</p>
 *
 * <p>This class is unsynchronized. Do not modify the list or a shared array while an
 * iterator or stream is reading it. Iterators do not detect concurrent modifications.</p>
 *
 * @see PrimitiveList
 * @see IntIterator
 * @see IntStream
 * @see LongList
 * @see DoubleList
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see java.util.List
 * @see java.util.RandomAccess
 * @see java.io.Serializable
 */
public final class IntList extends PrimitiveList<Integer, int[], IntList> {

    @Serial
    private static final long serialVersionUID = 8661773953226671696L;

    /**
     * The array buffer into which the elements of the IntList are stored.
     */
    private int[] elementData = N.EMPTY_INT_ARRAY;

    /**
     * The size of the IntList (the number of elements it contains).
     */
    private int size = 0;

    /**
     * Constructs an empty list with zero initial capacity. The backing array grows as needed.
     *
     * <pre>{@code
     * IntList a = new IntList();  // a is [], size() is 0, isEmpty() is true
     * a.add(1);                   // a is now [1]
     * a.add(2);                   // a is now [1, 2]
     * }</pre>
     */
    public IntList() {
    }

    /**
     * Constructs an empty list with the specified initial capacity.
     * Reserving space in advance can reduce the number of array allocations.
     *
     * <pre>{@code
     * IntList a = new IntList(10);  // empty list with capacity 10, size() is 0
     * a.add(1);                     // a is now [1]
     * new IntList(-1);              // throws IllegalArgumentException (negative capacity)
     * }</pre>
     *
     * @param initialCapacity the number of elements the list can hold before it needs to grow
     * @throws IllegalArgumentException if {@code initialCapacity} is negative
     * @throws OutOfMemoryError if the backing array cannot be allocated
     */
    public IntList(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        elementData = initialCapacity == 0 ? N.EMPTY_INT_ARRAY : new int[initialCapacity];
    }

    /**
     * Constructs a list backed by {@code a} without copying it. The initial size is {@code a.length}.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(int[])} for an independent copy.
     *
     * <pre>{@code
     * int[] src = {1, 2, 3};
     * IntList a = new IntList(src);  // a is [1, 2, 3], size 3
     * src[0] = 99;                   // a is now [99, 2, 3] (array used directly)
     * new IntList((int[]) null);     // throws IllegalArgumentException
     * }</pre>
     *
     * @param a the backing array
     * @throws IllegalArgumentException if {@code a} is {@code null}
     */
    public IntList(final int[] a) throws IllegalArgumentException {
        this(N.checkArgNotNull(a, cs.a), a.length);
    }

    /**
     * Constructs a list backed by {@code a} without copying it. Only the first {@code size}
     * elements belong to the list. The remaining positions are available for future additions.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(int[])} for an independent copy.
     *
     * <pre>{@code
     * int[] src = {1, 2, 3, 4, 5};
     * IntList a = new IntList(src, 3);  // a is [1, 2, 3] (first 3 elements)
     * IntList b = new IntList(src, 0);  // b is [] (empty list)
     * new IntList(src, 6);              // throws IndexOutOfBoundsException (size > length)
     * }</pre>
     *
     * @param a the backing array
     * @param size the initial number of elements
     * @throws IllegalArgumentException if {@code a} is {@code null} or {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size > a.length}
     */
    public IntList(final int[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);
        N.checkFromIndexSize(0, size, a.length);

        elementData = a;
        this.size = size;
    }

    /**
     * Returns a list backed by the supplied array without copying it.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(int[])} for an independent copy.
     *
     * <pre>{@code
     * IntList a = IntList.of(1, 2, 3);       // a is [1, 2, 3]
     * IntList b = IntList.of();              // b is [] (empty list)
     * IntList c = IntList.of((int[]) null);  // c is [] (null treated as empty)
     * }</pre>
     *
     * @param a the elements, or {@code null} for an empty list
     * @return a new list containing the supplied elements in order
     * @see #of(int[], int)
     */
    public static IntList of(final int... a) {
        return new IntList(N.nullToEmpty(a));
    }

    /**
     * Returns a list backed by the supplied array, with the first {@code size} elements in the list.
     * A {@code null} array has length zero for this operation.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(int[])} for an independent copy.
     *
     * <pre>{@code
     * int[] src = {1, 2, 3, 4, 5};
     * IntList a = IntList.of(src, 3);  // a is [1, 2, 3] (first 3 elements)
     * IntList b = IntList.of(src, 0);  // b is [] (empty list)
     * IntList.of(src, 6);              // throws IndexOutOfBoundsException (size > length)
     * }</pre>
     *
     * @param a the backing array, or {@code null} for an empty array
     * @param size the initial number of elements
     * @return a new list containing the first {@code size} elements
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} exceeds the length of the array
     * @see #of(int...)
     */
    public static IntList of(final int[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        return new IntList(N.nullToEmpty(a), size);
    }

    /**
     * Returns an independent copy of the array elements in their original order.
     * Use {@link #of(int...)} to share storage with the array.
     *
     * <pre>{@code
     * int[] src = {1, 2, 3};
     * IntList a = IntList.copyOf(src);   // a is [1, 2, 3]
     * src[0] = 99;                       // a is still [1, 2, 3] (defensive copy)
     * IntList b = IntList.copyOf(null);  // b is [] (empty list)
     * }</pre>
     *
     * @param a the array to copy, or {@code null} for an empty list
     * @return a new list containing the copied elements
     * @see #copyOf(int[], int, int)
     */
    public static IntList copyOf(final int[] a) {
        return of(N.clone(a));
    }

    /**
     * Returns an independent copy of the elements in {@code a} from {@code fromIndex}
     * (inclusive) to {@code toIndex} (exclusive). This overload requires a non-null array.
     *
     * <pre>{@code
     * int[] src = {1, 2, 3, 4, 5};
     * IntList a = IntList.copyOf(src, 1, 4);  // a is [2, 3, 4]
     * IntList b = IntList.copyOf(src, 2, 2);  // b is [] (empty range)
     * IntList.copyOf(src, 0, 10);             // throws IndexOutOfBoundsException (toIndex > length)
     * }</pre>
     *
     * @param a the array to copy from
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a new list containing the selected elements in order
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > a.length}
     * @see #copyOf(int[])
     */
    public static IntList copyOf(final int[] a, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);

        return of(N.copyOfRange(a, fromIndex, toIndex));
    }

    /**
     * Returns consecutive values from {@code startInclusive} to {@code endExclusive}
     * (exclusive) in steps of one. The result is empty if {@code startInclusive >= endExclusive}.
     *
     * <pre>{@code
     * IntList a = IntList.range(1, 5);  // a is [1, 2, 3, 4]
     * IntList b = IntList.range(0, 1);  // b is [0] (single element)
     * IntList c = IntList.range(5, 5);  // c is [] (start == end)
     * IntList d = IntList.range(5, 1);  // d is [] (start > end)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the end value (exclusive)
     * @return a new list containing the values in the sequence
     * @throws IllegalArgumentException if the range contains more than {@code Integer.MAX_VALUE} elements
     * @see #rangeClosed(int, int)
     */
    public static IntList range(final int startInclusive, final int endExclusive) throws IllegalArgumentException {
        return of(Array.range(startInclusive, endExclusive));
    }

    /**
     * Returns a sequence starting at {@code startInclusive} and advancing by {@code by}.
     * The sequence stops before reaching or crossing {@code endExclusive}. Equal endpoints
     * or a step pointing away from the endpoint give an empty list.
     *
     * <pre>{@code
     * IntList a = IntList.range(0, 10, 2);   // a is [0, 2, 4, 6, 8]
     * IntList b = IntList.range(10, 0, -2);  // b is [10, 8, 6, 4, 2]
     * IntList c = IntList.range(0, 0, 1);    // c is [] (start == end)
     * IntList.range(1, 5, 0);                // throws IllegalArgumentException (by is 0)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the end value (exclusive)
     * @param by the signed, nonzero step between successive values
     * @return a new list containing the values in the sequence
     * @throws IllegalArgumentException if {@code by} is zero or the range contains more than {@code Integer.MAX_VALUE} elements
     * @see #rangeClosed(int, int, int)
     */
    public static IntList range(final int startInclusive, final int endExclusive, final int by) throws IllegalArgumentException {
        return of(Array.range(startInclusive, endExclusive, by));
    }

    /**
     * Returns consecutive values from {@code startInclusive} to {@code endInclusive}
     * (both inclusive) in steps of one. The result is empty if {@code startInclusive > endInclusive}.
     *
     * <pre>{@code
     * IntList a = IntList.rangeClosed(1, 4);  // a is [1, 2, 3, 4]
     * IntList b = IntList.rangeClosed(5, 5);  // b is [5] (single element)
     * IntList c = IntList.rangeClosed(4, 1);  // c is [] (start > end)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the end value (inclusive)
     * @return a new list containing the values in the sequence
     * @throws IllegalArgumentException if the range contains more than {@code Integer.MAX_VALUE} elements
     * @see #range(int, int)
     */
    public static IntList rangeClosed(final int startInclusive, final int endInclusive) throws IllegalArgumentException {
        return of(Array.rangeClosed(startInclusive, endInclusive));
    }

    /**
     * Returns a sequence starting at {@code startInclusive} and advancing by {@code by}.
     * The sequence includes {@code endInclusive} only if a step lands on it. Equal endpoints
     * produce a single element. A step pointing away from a different endpoint gives an empty list.
     *
     * <pre>{@code
     * IntList a = IntList.rangeClosed(0, 10, 2);   // a is [0, 2, 4, 6, 8, 10]
     * IntList b = IntList.rangeClosed(10, 0, -2);  // b is [10, 8, 6, 4, 2, 0]
     * IntList c = IntList.rangeClosed(3, 3, 1);    // c is [3] (single element)
     * IntList.rangeClosed(1, 5, 0);                // throws IllegalArgumentException (by is 0)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the end value (inclusive)
     * @param by the signed, nonzero step between successive values
     * @return a new list containing the values in the sequence
     * @throws IllegalArgumentException if {@code by} is zero or the range contains more than {@code Integer.MAX_VALUE} elements
     * @see #range(int, int, int)
     */
    public static IntList rangeClosed(final int startInclusive, final int endInclusive, final int by) throws IllegalArgumentException {
        return of(Array.rangeClosed(startInclusive, endInclusive, by));
    }

    /**
     * Returns a new list containing {@code length} copies of {@code element}.
     *
     * <pre>{@code
     * IntList a = IntList.repeat(5, 3);  // a is [5, 5, 5]
     * IntList b = IntList.repeat(7, 0);  // b is [] (empty list)
     * IntList.repeat(1, -1);             // throws IllegalArgumentException (negative len)
     * }</pre>
     *
     * @param element the value to repeat
     * @param length the number of copies
     * @return a list of the requested length, empty if {@code length} is zero
     * @throws IllegalArgumentException if {@code length} is negative
     */
    public static IntList repeat(final int element, final int length) throws IllegalArgumentException {
        return of(Array.repeat(element, length));
    }

    /**
     * Returns a list of random {@code int} values from {@link Integer#MIN_VALUE} through {@link Integer#MAX_VALUE}.
     *
     * <p>Random values come from {@link ThreadLocalRandom#current()}. For applications
     * that require unpredictable values, use {@link java.security.SecureRandom}.</p>
     *
     * <pre>{@code
     * IntList a = IntList.random(5);  // size 5, each element a random int
     * IntList b = IntList.random(0);  // empty list (length is 0)
     * }</pre>
     *
     * @param length the number of values to generate
     * @return a new list of {@code length} random values
     * @throws NegativeArraySizeException if {@code length} is negative
     * @see #random(int, int, int)
     */
    public static IntList random(final int length) throws NegativeArraySizeException {
        return length == 0 ? new IntList() : of(Array.randomInts(length));
    }

    /**
     * Returns a list of random values drawn uniformly from {@code [startInclusive, endExclusive)}.
     * The bounds are checked even when {@code length} is zero.
     *
     * <p>Random values come from {@link ThreadLocalRandom#current()}. For applications
     * that require unpredictable values, use {@link java.security.SecureRandom}.</p>
     *
     * <pre>{@code
     * IntList a = IntList.random(0, 10, 5);  // size 5, each element in [0, 10)
     * IntList b = IntList.random(0, 10, 0);  // empty list (length is 0)
     * IntList.random(5, 5, 3);               // throws IllegalArgumentException (start >= end)
     * }</pre>
     *
     * @param startInclusive the lower bound (inclusive)
     * @param endExclusive the upper bound (exclusive)
     * @param length the number of values to generate
     * @return a new list of {@code length} random values
     * @throws IllegalArgumentException if {@code startInclusive >= endExclusive}
     * @throws NegativeArraySizeException if {@code length} is negative
     * @see #random(int)
     */
    public static IntList random(final int startInclusive, final int endExclusive, final int length)
            throws IllegalArgumentException, NegativeArraySizeException {
        if (startInclusive >= endExclusive) {
            throw new IllegalArgumentException("'startInclusive' (" + startInclusive + ") must be less than 'endExclusive' (" + endExclusive + ")");
        }

        return length == 0 ? new IntList() : of(Array.randomInts(startInclusive, endExclusive, length));
    }

    /**
     * {@inheritDoc}
     *
     * @deprecated Use {@link #toArray()} for an independent copy of the elements.
     */
    @Beta
    @Deprecated
    @Override
    public int[] internalArray() {
        return elementData;
    }

    /**
     * Returns the element at {@code index}.
     *
     * <pre>{@code
     * IntList a = IntList.of(10, 20, 30);
     * a.get(0);  // returns 10
     * a.get(2);  // returns 30
     * a.get(5);  // throws IndexOutOfBoundsException (index >= size)
     * }</pre>
     *
     * @param index the index of the element to read
     * @return the element at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public int get(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        return elementData[index];
    }

    /**
     * Replaces the element at {@code index} and returns its previous value.
     *
     * <pre>{@code
     * IntList a = IntList.of(1, 2, 3);
     * a.set(1, 9);  // returns 2 (old value), a is now [1, 9, 3]
     * a.set(0, 8);  // returns 1 (old value), a is now [8, 9, 3]
     * a.set(5, 0);  // throws IndexOutOfBoundsException (index >= size)
     * }</pre>
     *
     * @param index the index of the element to replace
     * @param e the new value
     * @return the previous value at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public int set(final int index, final int e) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final int oldValue = elementData[index];

        elementData[index] = e;

        return oldValue;
    }

    /**
     * Appends an element to this list in amortized constant time.
     * If the backing array is full, the list copies its elements into a larger array.
     *
     * <pre>{@code
     * IntList a = IntList.of(1, 2, 3);
     * a.add(4);   // a is now [1, 2, 3, 4]
     *
     * IntList b = new IntList();
     * b.add(7);   // b is now [7]
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, int)
     */
    public void add(final int e) throws OutOfMemoryError {
        ensureCapacity(size + 1);

        elementData[size++] = e;
    }

    /**
     * Inserts an element at {@code index}, shifting subsequent elements one position to the right.
     * An index of {@code size()} appends the element.
     *
     * <pre>{@code
     * IntList a = IntList.of(1, 2, 3);
     * a.add(1, 9);   // a is now [1, 9, 2, 3]
     * a.add(0, 8);   // a is now [8, 1, 9, 2, 3]
     * a.add(5, 7);   // a is now [8, 1, 9, 2, 3, 7] (append at end)
     * a.add(99, 0);  // throws IndexOutOfBoundsException (index > size)
     * }</pre>
     *
     * @param index the insertion index, from zero through {@code size()}
     * @param e the element to insert
     * @throws IndexOutOfBoundsException if {@code index < 0 || index > size()}
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int)
     */
    public void add(final int index, final int e) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * IntList list = IntList.of(1, 2);
     * list.addAll(IntList.of(2, 1));  // list is now [1, 2, 2, 1]
     * }</pre>
     */
    @Override
    public boolean addAll(final IntList c) throws OutOfMemoryError {
        return addAll(size, c);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2);
     * list.addAll(1, IntList.of(2, 1));  // list is now [1, 2, 1, 2]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final IntList c) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * IntList list = IntList.of(1, 2);
     * list.addAll(new int[] {2, 1});  // list is now [1, 2, 2, 1]
     * }</pre>
     */
    @Override
    public boolean addAll(final int[] a) throws OutOfMemoryError {
        return addAll(size, a);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2);
     * list.addAll(1, new int[] {2, 1});  // list is now [1, 2, 1, 2]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final int[] a) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * IntList numbers = IntList.of(1, 2, 3, 2, 4);
     * boolean removed = numbers.remove(2);    // returns true, numbers = [1, 3, 2, 4]
     * boolean notFound = numbers.remove(99);  // returns false, numbers unchanged
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if an occurrence was removed, {@code false} otherwise
     * @see #removeAllOccurrences(int)
     */
    public boolean remove(final int e) {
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
     * IntList numbers = IntList.of(1, 2, 3, 2, 4, 2, 5);
     * numbers.removeAllOccurrences(2);   // returns true, numbers = [1, 3, 4, 5]
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if any occurrences were removed, {@code false} otherwise
     * @see #remove(int)
     */
    public boolean removeAllOccurrences(final int e) {
        int w = indexOf(e);

        if (w < 0) {
            return false;
        }

        for (int i = w + 1; i < size; i++) {
            if (elementData[i] != e) {
                elementData[w++] = elementData[i];
            }
        }

        N.fill(elementData, w, size, 0);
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

        elementData[--size] = 0; // keep the unused tail deterministic; it is reachable via internalArray()
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 1);
     * list.removeAll(IntList.of(1));  // list is now [2]
     * }</pre>
     *
     * @see #difference(IntList)
     * @see #retainAll(IntList)
     */
    @Override
    public boolean removeAll(final IntList c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return batchRemove(c, false) > 0;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 1);
     * list.removeAll(new int[] {1});  // list is now [2]
     * }</pre>
     *
     * @see #difference(int[])
     * @see #retainAll(int[])
     */
    @Override
    public boolean removeAll(final int[] a) {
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
     * IntList list = IntList.of(1, -2, 3, -4, 5);
     * list.removeIf(i -> i < 0);   // Removes negative values
     * // list now contains: [1, 3, 5]
     * }</pre>
     *
     * @param p the predicate that selects elements to remove
     * @return {@code true} if any elements were removed, {@code false} otherwise
     * @throws IllegalArgumentException if {@code p} is {@code null}
     * @see #replaceIf(IntPredicate, int)
     */
    public boolean removeIf(final IntPredicate p) throws IllegalArgumentException {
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

        N.fill(elementData, w, size, 0);
        size = w;

        return true;
    }

    /**
     * {@inheritDoc}
     *
     * <p>For unsorted input, a bitmap or a primitive hash set tracks the values already seen.</p>
     *
     * <pre>{@code
     * IntList list = IntList.of(2, 1, 2, 1);
     * list.removeDuplicates();  // list is now [2, 1]
     * }</pre>
     */
    @Override
    public boolean removeDuplicates() {
        if (size < 2) {
            return false;
        }

        final int kept;
        if (isSorted()) {
            int write = 1;
            for (int i = 1; i < size; i++) {
                if (elementData[i] != elementData[write - 1]) {
                    elementData[write++] = elementData[i];
                }
            }

            kept = write;
        } else {
            kept = N.compactDistinct(elementData, size);
        }

        if (kept == size) {
            return false;
        }

        N.fill(elementData, kept, size, 0);
        size = kept;
        return true;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 1);
     * list.retainAll(IntList.of(1));  // list is now [1, 1]
     * }</pre>
     *
     * @see #intersection(IntList)
     * @see #removeAll(IntList)
     */
    @Override
    public boolean retainAll(final IntList c) {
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
     * IntList list = IntList.of(1, 2, 1);
     * list.retainAll(new int[] {1});  // list is now [1, 1]
     * }</pre>
     *
     * @see #intersection(int[])
     * @see #removeAll(int[])
     */
    @Override
    public boolean retainAll(final int[] a) {
        if (N.isEmpty(a)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return retainAll(IntList.of(a));
    }

    // Check whether the shorter list is a prefix of the longer one. Two views of
    // the same array always qualify because both start at index zero.
    private boolean prefixMatches(final IntList other) {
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
    private int batchRemove(final IntList c, final boolean complement) {
        if (size == 0) {
            return 0;
        }

        if (size <= c.size && prefixMatches(c)) {
            if (complement) {
                return 0;
            }

            final int removed = size;
            clear();
            return removed;
        }

        final int[] elementData = this.elementData;//NOSONAR

        int w = 0;

        // Compaction must not change membership when another list wraps the same array.
        if (elementData == c.elementData || needToSet(size(), c.size())) {
            if (size < c.size) {
                // Hash the smaller list (this) and tick off hits while reading c before mutating elementData.
                final N.IntKeySet unmatched = new N.IntKeySet(Math.min(64, size));

                for (int i = 0; i < size; i++) {
                    unmatched.add(elementData[i]);
                }

                boolean anyMatched = false;

                for (int i = 0, len = c.size; i < len; i++) {
                    if (unmatched.remove(c.elementData[i])) {
                        anyMatched = true;

                        if (unmatched.isEmpty()) {
                            break;
                        }
                    }
                }

                if (!anyMatched) {
                    if (!complement) {
                        return 0;
                    }

                    final int removed = size;
                    clear();
                    return removed;
                }

                if (unmatched.isEmpty()) {
                    if (complement) {
                        return 0;
                    }

                    final int removed = size;
                    clear();
                    return removed;
                }

                for (int i = 0; i < size; i++) {
                    if (unmatched.contains(elementData[i]) != complement) {
                        elementData[w++] = elementData[i];
                    }
                }
            } else {
                final N.IntKeySet set = new N.IntKeySet(Math.min(64, c.size));

                for (int i = 0, len = c.size; i < len; i++) {
                    set.add(c.elementData[i]);
                }

                for (int i = 0; i < size; i++) {
                    if (set.contains(elementData[i]) == complement) {
                        elementData[w++] = elementData[i];
                    }
                }
            }
        } else {
            for (int i = 0; i < size; i++) {
                if (c.contains(elementData[i]) == complement) {
                    elementData[w++] = elementData[i];
                }
            }
        }

        final int numRemoved = size - w;

        if (numRemoved > 0) {
            N.fill(elementData, w, size, 0);

            size = w;
        }

        return numRemoved;
    }

    /**
     * Removes and returns the element at {@code index}, shifting subsequent elements
     * one position to the left. Use {@link #remove(int)} to remove an element by value.
     *
     * <pre>{@code
     * IntList a = IntList.of(10, 20, 30);
     * a.removeAt(1);  // returns 20, a is now [10, 30]
     * a.removeAt(0);  // returns 10, a is now [30]
     * a.removeAt(5);  // throws IndexOutOfBoundsException (index >= size)
     * }</pre>
     *
     * @param index the index of the element to remove
     * @return the removed element
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     * @see #removeAllAt(int...)
     */
    public int removeAt(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final int oldValue = elementData[index];

        fastRemove(index);

        return oldValue;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3, 4);
     * list.removeAllAt(3, 1, 1);  // list is now [1, 3]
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
        N.fill(elementData, newSize, size, 0);
        size = newSize;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3, 4);
     * list.removeRange(1, 3);  // list is now [1, 4]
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

        N.fill(elementData, newSize, size, 0);

        this.size = newSize;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3, 4);
     * list.moveRange(0, 2, 2);  // list is now [3, 4, 1, 2]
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
     * IntList list = IntList.of(1, 2, 3, 4);
     * list.replaceRange(1, 3, IntList.of(1));  // list is now [1, 1, 4]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final IntList replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * IntList list = IntList.of(1, 2, 3, 4);
     * list.replaceRange(1, 3, new int[] {1});  // list is now [1, 1, 4]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final int[] replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
        if (N.isEmpty(replacement)) {
            removeRange(fromIndex, toIndex);
            return;
        }

        checkFromToIndex(fromIndex, toIndex);
        replaceRangeInternal(fromIndex, toIndex, replacement, replacement.length);
    }

    private void replaceRangeInternal(final int fromIndex, final int toIndex, final int[] replacement, final int replacementSize) {
        final int newSize = checkedCapacity((long) size - (toIndex - fromIndex) + replacementSize);
        final int[] dest = newSize > elementData.length ? new int[calNewCapacity(newSize, elementData.length)] : elementData;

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
            N.fill(dest, newSize, size, 0);
        }

        elementData = dest;
        size = newSize;
    }

    /**
     * Replaces every occurrence of {@code oldVal} with {@code newVal}.
     *
     * <pre>{@code
     * IntList a = IntList.of(1, 2, 2, 3, 2);
     * a.replaceAll(2, 9);    // returns 3, a is now [1, 9, 9, 3, 9]
     *
     * IntList b = IntList.of(1, 2, 3);
     * b.replaceAll(99, 0);   // returns 0, b unchanged [1, 2, 3]
     * }</pre>
     *
     * @param oldVal the value to find
     * @param newVal the replacement value
     * @return the number of matches, even if the old and new values compare equal
     * @see #replaceIf(IntPredicate, int)
     */
    public int replaceAll(final int oldVal, final int newVal) {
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
     * IntList a = IntList.of(1, 2, 3);
     * a.replaceAll(e -> e * 10);              // a is now [10, 20, 30]
     *
     * new IntList().replaceAll(e -> e + 1);   // empty list remains empty
     * }</pre>
     *
     * @param operator the function applied to each element
     * @throws IllegalArgumentException if {@code operator} is {@code null}
     */
    public void replaceAll(final IntUnaryOperator operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        for (int i = 0, len = size(); i < len; i++) {
            elementData[i] = operator.applyAsInt(elementData[i]);
        }
    }

    /**
     * Replaces each element that satisfies {@code predicate} with {@code newValue}.
     * Elements are tested and replaced in list order. If the predicate throws, earlier
     * replacements remain in the list.
     *
     * <pre>{@code
     * IntList a = IntList.of(1, 2, 3, 4, 5);
     * a.replaceIf(e -> e % 2 == 0, 0);   // returns true, a is now [1, 0, 3, 0, 5]
     *
     * IntList b = IntList.of(1, 3, 5);
     * b.replaceIf(e -> e > 10, -1);      // returns false, b unchanged [1, 3, 5]
     * }</pre>
     *
     * @param predicate the predicate that selects elements to replace
     * @param newValue the replacement value
     * @return {@code true} if any element matched, even if its value was already {@code newValue},
     *         {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see #removeIf(IntPredicate)
     * @see #replaceAll(int, int)
     */
    public boolean replaceIf(final IntPredicate predicate, final int newValue) throws IllegalArgumentException {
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
     * IntList a = IntList.of(1, 2, 3);
     * a.fill(0);               // a is now [0, 0, 0]
     *
     * new IntList().fill(9);   // empty list remains empty
     * }</pre>
     *
     * @param value the value to store
     * @see #fill(int, int, int)
     */
    public void fill(final int value) {
        fill(0, size(), value);
    }

    /**
     * Replaces every element in {@code [fromIndex, toIndex)} with {@code value}.
     * Elements outside the range are unchanged.
     *
     * <pre>{@code
     * IntList a = IntList.of(1, 2, 3, 4, 5);
     * a.fill(1, 4, 0);   // a is now [1, 0, 0, 0, 5]
     *
     * IntList b = IntList.of(1, 2, 3);
     * b.fill(1, 1, 9);  // b is now [1, 2, 3] (empty range, unchanged)
     * b.fill(0, 5, 7);  // throws IndexOutOfBoundsException (toIndex > size)
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param value the value to store
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #fill(int)
     */
    public void fill(final int fromIndex, final int toIndex, final int value) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        N.fill(elementData, fromIndex, toIndex, value);
    }

    /**
     * Returns {@code true} if this list contains {@code valueToFind}.
     *
     * <pre>{@code
     * IntList a = IntList.of(1, 2, 3);
     * a.contains(2);              // returns true
     * a.contains(99);             // returns false
     * new IntList().contains(1);  // returns false (empty list)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return {@code true} if the value occurs at least once, {@code false} otherwise
     * @see #indexOf(int)
     */
    public boolean contains(final int valueToFind) {
        return indexOf(valueToFind) >= 0;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 1);
     * list.containsAny(IntList.of(2, 1));  // true
     * }</pre>
     *
     * @see #disjoint(IntList)
     */
    @Override
    public boolean containsAny(final IntList c) {
        return !disjoint(c);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 1);
     * list.containsAny(new int[] {2, 1});  // true
     * }</pre>
     *
     * @see #disjoint(int[])
     */
    @Override
    public boolean containsAny(final int[] a) {
        return !disjoint(a);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2);
     * list.containsAll(IntList.of(1, 1));  // true
     * }</pre>
     *
     * @see #containsAny(IntList)
     */
    @Override
    public boolean containsAll(final IntList c) {
        if (N.isEmpty(c) || (size >= c.size && prefixMatches(c))) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        if (needToSet(size(), c.size())) {
            if (size() > c.size()) {
                // Hash the smaller operand: tick off c's distinct values during one scan of this list.
                final N.IntKeySet set = new N.IntKeySet(Math.min(64, c.size));

                for (int i = 0, len = c.size; i < len; i++) {
                    set.add(c.elementData[i]);
                }

                for (int i = 0; i < size; i++) {
                    if (set.remove(elementData[i]) && set.isEmpty()) {
                        return true;
                    }
                }

                return false;
            }

            final N.IntKeySet set = new N.IntKeySet(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                set.add(elementData[i]);
            }

            for (int i = 0, len = c.size(); i < len; i++) {
                if (!set.contains(c.elementData[i])) {
                    return false;
                }
            }
        } else {
            for (int i = 0, len = c.size(); i < len; i++) {
                if (!contains(c.elementData[i])) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2);
     * list.containsAll(new int[] {1, 1});  // true
     * }</pre>
     *
     * @see #containsAny(int[])
     */
    @Override
    public boolean containsAll(final int[] a) {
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
     * IntList list = IntList.of(1, 1);
     * list.disjoint(IntList.of(2));  // true
     * }</pre>
     *
     * @see #containsAny(IntList)
     */
    @Override
    public boolean disjoint(final IntList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return true;
        }

        if (elementData[0] == c.elementData[0]) {
            return false;
        }

        final IntList smaller = size <= c.size() ? this : c;
        final IntList larger = smaller == this ? c : this;

        if (needToSet(smaller.size, larger.size)) {
            final N.IntKeySet set = new N.IntKeySet(Math.min(64, smaller.size));

            for (int i = 0, len = smaller.size; i < len; i++) {
                set.add(smaller.elementData[i]);
            }

            for (int i = 0, len = larger.size; i < len; i++) {
                if (set.contains(larger.elementData[i])) {
                    return false;
                }
            }
        } else {
            for (int i = 0, len = larger.size; i < len; i++) {
                if (smaller.contains(larger.elementData[i])) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 1);
     * list.disjoint(new int[] {2});  // true
     * }</pre>
     *
     * @see #containsAny(int[])
     */
    @Override
    public boolean disjoint(final int[] b) {
        if (isEmpty() || N.isEmpty(b)) {
            return true;
        }

        return disjoint(of(b));
    }

    // When this list is smaller, count only its elements. The counts left after scanning b
    // belong to the LAST occurrences of each value because matches consume the earliest ones.
    // Filling from the end preserves encounter order without a second map of matched counts.
    private IntList selectOccurrences(final IntList b, final boolean keepMatches) {
        final IntCountMap remaining = new IntCountMap(Math.min(64, size));

        for (int i = 0; i < size; i++) {
            remaining.increment(elementData[i]);
        }

        for (int i = 0, len = b.size; i < len; i++) {
            if (remaining.decrementIfPositive(b.elementData[i]) && remaining.totalCount() == 0) {
                return keepMatches ? copy() : new IntList();
            }
        }

        final int unmatched = (int) remaining.totalCount();

        if (unmatched == size) {
            return keepMatches ? new IntList() : copy();
        }

        final int[] result = new int[keepMatches ? size - unmatched : unmatched];
        int write = result.length;

        for (int i = size; write > 0;) {
            if (write == i) {
                // Every element left in the prefix belongs to the result.
                System.arraycopy(elementData, 0, result, 0, i);
                break;
            }

            final int value = elementData[--i];
            final boolean isUnmatched = remaining.decrementIfPositive(value);

            if (isUnmatched != keepMatches) {
                result[--write] = value;
            }
        }

        return of(result);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 1);
     * IntList result = list.intersection(IntList.of(2, 1));  // [1, 2]
     * }</pre>
     *
     * @see #intersection(int[])
     * @see #difference(IntList)
     * @see #symmetricDifference(IntList)
     * @see N#intersection(int[], int[])
     */
    @Override
    public IntList intersection(final IntList b) {
        if (isEmpty() || N.isEmpty(b)) {
            return new IntList();
        }

        if (prefixMatches(b)) {
            return copy(0, Math.min(size, b.size));
        }

        if (size < b.size) {
            return selectOccurrences(b, true);
        }

        final IntCountMap bOccurrences = new IntCountMap(Math.min(64, b.size));

        for (int i = 0, len = b.size; i < len; i++) {
            bOccurrences.increment(b.elementData[i]);
        }

        final IntList c = new IntList(N.min(9, size(), b.size()));

        for (int i = 0, len = size(); i < len; i++) {
            final int v = elementData[i];

            if (bOccurrences.decrementIfPositive(v)) {
                c.add(v);

                if (bOccurrences.totalCount() == 0) {
                    break;
                }
            }
        }

        return c;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 1);
     * IntList result = list.intersection(new int[] {2, 1});  // [1, 2]
     * }</pre>
     *
     * @see #intersection(IntList)
     * @see #difference(int[])
     * @see #symmetricDifference(int[])
     * @see N#intersection(int[], int[])
     */
    @Override
    public IntList intersection(final int[] b) {
        if (isEmpty()) {
            return new IntList();
        }

        if (N.isEmpty(b)) {
            return new IntList();
        }

        return intersection(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 1);
     * IntList result = list.difference(IntList.of(1));  // [2, 1]
     * }</pre>
     *
     * @see #difference(int[])
     * @see #intersection(IntList)
     * @see #symmetricDifference(IntList)
     * @see N#difference(int[], int[])
     */
    @Override
    public IntList difference(final IntList b) {
        return difference(b, false);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 1);
     * IntList result = list.difference(new int[] {1});  // [2, 1]
     * }</pre>
     *
     * @see #difference(IntList)
     * @see #intersection(int[])
     * @see #symmetricDifference(int[])
     * @see N#difference(int[], int[])
     */
    @Override
    public IntList difference(final int[] b) {
        if (isEmpty()) {
            return new IntList();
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
     * IntList list = IntList.of(1);
     * IntList result = list.symmetricDifference(IntList.of(1, 2, 1));  // [1, 2]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(int[])
     * @see #intersection(IntList)
     * @see #difference(IntList)
     * @see N#symmetricDifference(int[], int[])
     */
    @Override
    public IntList symmetricDifference(final IntList b) {
        return difference(b, true);
    }

    private IntList difference(final IntList b, final boolean symmetric) {
        if (N.isEmpty(b)) {
            return copy();
        }

        if (isEmpty()) {
            return symmetric ? b.copy() : new IntList();
        }

        // Right-side survivors use their earliest positions, so a longer right
        // operand with duplicates cannot simply contribute its tail.
        if ((!symmetric || size >= b.size) && prefixMatches(b)) {
            return size <= b.size ? new IntList() : copy(b.size, size);
        }

        final boolean indexLeft = size < b.size;

        if (indexLeft && !symmetric) {
            return selectOccurrences(b, false);
        }

        // Index only keys from the smaller operand. When indexing the left, a right-side key
        // absent from the table survives unconditionally, even when it occurs more than once.
        final IntCountMap counts = new IntCountMap(Math.min(64, Math.min(size, b.size)));

        if (indexLeft) {
            for (int i = 0; i < size; i++) {
                counts.putZeroIfAbsent(elementData[i]);
            }

            for (int i = 0; i < b.size; i++) {
                counts.incrementIfPresent(b.elementData[i]);
            }
        } else {
            for (int i = 0; i < b.size; i++) {
                counts.increment(b.elementData[i]);
            }
        }

        int first = counts.totalCount() == 0 ? size : 0;

        while (first < size && !counts.decrementIfPositive(elementData[first])) {
            first++;
        }

        // Copy an unmatched prefix in one block, or both inputs when they are disjoint.
        if (first == size) {
            if (!symmetric) {
                return copy();
            }

            final IntList result = new IntList(checkedCapacity((long) size + b.size));
            result.addAll(this);
            result.addAll(b);
            return result;
        }

        int remaining = b.size - 1;
        final IntList result = new IntList(initialDifferenceCapacity(first, b.size));
        System.arraycopy(elementData, 0, result.elementData, 0, first);
        result.size = first;
        int next = first + 1;

        while (remaining > 0 && next < size) {
            final int value = elementData[next++];

            if (counts.decrementIfPositive(value)) {
                remaining--;
            } else {
                result.add(value);
            }
        }

        if (next < size) {
            final int tail = size - next;
            result.ensureCapacity(result.size + tail);
            System.arraycopy(elementData, next, result.elementData, result.size, tail);
            result.size += tail;
        }

        if (symmetric && remaining > 0) {
            result.ensureCapacity(checkedCapacity((long) result.size + remaining));
            int cancelled = b.size - remaining;

            // Emit the earliest surviving copies. Once all cancellations are accounted
            // for, the entire remaining suffix survives in its original order.
            for (int i = 0; remaining > 0; i++) {
                final int value = b.elementData[i];

                if (indexLeft ? counts.decrementOrAbsent(value) : counts.decrementIfPositive(value)) {
                    result.elementData[result.size++] = value;
                    remaining--;
                } else if (--cancelled == 0) {
                    System.arraycopy(b.elementData, i + 1, result.elementData, result.size, remaining);
                    result.size += remaining;
                    break;
                }
            }
        }

        return result;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1);
     * IntList result = list.symmetricDifference(new int[] {1, 2, 1});  // [1, 2]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(IntList)
     * @see #intersection(int[])
     * @see #difference(int[])
     * @see N#symmetricDifference(int[], int[])
     */
    @Override
    public IntList symmetricDifference(final int[] b) {
        if (N.isEmpty(b)) {
            return copy();
        } else if (isEmpty()) {
            return of(N.copyOfRange(b, 0, b.length));
        }

        return symmetricDifference(of(b));
    }

    /**
     * Counts the occurrences of {@code valueToFind} in this list.
     *
     * <pre>{@code
     * IntList a = IntList.of(1, 2, 2, 3, 2);
     * a.frequency(2);              // returns 3
     * a.frequency(1);              // returns 1
     * a.frequency(99);             // returns 0 (not present)
     * new IntList().frequency(1);  // returns 0 (empty list)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the number of occurrences, or zero if the value is absent
     */
    public int frequency(final int valueToFind) {
        if (size == 0) {
            return 0;
        }

        int occurrences = 0;

        for (int i = 0; i < size; i++) {
            if (elementData[i] == valueToFind) {
                occurrences++;
            }
        }

        return occurrences;
    }

    /**
     * Returns the index of the first occurrence of {@code valueToFind} in this list.
     *
     * <pre>{@code
     * IntList a = IntList.of(1, 2, 3, 2, 1);
     * a.indexOf(2);              // returns 1 (first occurrence)
     * a.indexOf(3);              // returns 2
     * a.indexOf(99);             // returns -1 (not found)
     * new IntList().indexOf(1);  // returns -1 (empty list)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the first matching index, or {@code -1} if the value is absent
     * @see #indexOf(int, int)
     */
    public int indexOf(final int valueToFind) {
        return indexOf(valueToFind, 0);
    }

    /**
     * Searches forward for {@code valueToFind} starting at {@code fromIndex} (inclusive).
     * A negative index starts the search at zero. An index at or beyond {@code size()} gives {@code -1}.
     *
     * <pre>{@code
     * IntList a = IntList.of(1, 2, 3, 2, 1);
     * a.indexOf(2, 0);  // returns 1
     * a.indexOf(2, 2);  // returns 3 (first 2 at index 1 is skipped)
     * a.indexOf(1, 1);  // returns 4
     * a.indexOf(2, 5);  // returns -1 (fromIndex >= size)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param fromIndex the starting index (inclusive)
     * @return the first matching index at or after {@code fromIndex}, or {@code -1} if no match exists
     * @see #indexOf(int)
     */
    public int indexOf(final int valueToFind, final int fromIndex) {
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
     * IntList a = IntList.of(1, 2, 3, 2, 1);
     * a.lastIndexOf(2);              // returns 3
     * a.lastIndexOf(1);              // returns 4
     * a.lastIndexOf(99);             // returns -1 (not found)
     * new IntList().lastIndexOf(1);  // returns -1 (empty list)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the last matching index, or {@code -1} if the value is absent
     * @see #lastIndexOf(int, int)
     */
    public int lastIndexOf(final int valueToFind) {
        return lastIndexOf(valueToFind, size - 1);
    }

    /**
     * Searches backward for {@code valueToFind} starting at {@code startIndexFromBack} (inclusive).
     * The starting index is measured from the beginning of the list. An index at or beyond
     * {@code size()} starts at the last element. A negative index gives {@code -1}.
     *
     * <pre>{@code
     * IntList a = IntList.of(1, 2, 3, 2, 1);
     * a.lastIndexOf(2, 3);   // returns 3 (searches backward from index 3)
     * a.lastIndexOf(2, 2);   // returns 1 (index 3 is skipped)
     * a.lastIndexOf(3, 1);   // returns -1 (3 is at index 2, beyond the start)
     * a.lastIndexOf(1, -1);  // returns -1 (negative start index)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param startIndexFromBack the starting index (inclusive)
     * @return the last matching index at or before {@code startIndexFromBack}, or {@code -1} if no match exists
     * @see #lastIndexOf(int)
     */
    public int lastIndexOf(final int valueToFind, final int startIndexFromBack) {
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
     * Returns the minimum of this list.
     *
     * <pre>{@code
     * IntList list = IntList.of(5, 2, 8, 1, 9);
     * OptionalInt min = list.min();             // returns OptionalInt[1]
     * OptionalInt empty = new IntList().min();  // returns OptionalInt.empty
     * }</pre>
     *
     * @return the minimum as an {@link OptionalInt}, or an empty optional if the list is empty
     * @see #min(int, int)
     */
    public OptionalInt min() {
        return size() == 0 ? OptionalInt.empty() : OptionalInt.of(N.min(elementData, 0, size));
    }

    /**
     * Returns the minimum of the range {@code [fromIndex, toIndex)}.
     *
     * <pre>{@code
     * IntList list = IntList.of(5, 2, 8, 1, 9);
     * OptionalInt min = list.min(1, 4);  // returns min of [2, 8, 1] = OptionalInt[1]
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the minimum as an {@link OptionalInt}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #min()
     */
    public OptionalInt min(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalInt.empty() : OptionalInt.of(N.min(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the maximum of this list.
     *
     * <pre>{@code
     * IntList list = IntList.of(5, 2, 8, 1, 9);
     * OptionalInt max = list.max();             // returns OptionalInt[9]
     * OptionalInt empty = new IntList().max();  // returns OptionalInt.empty
     * }</pre>
     *
     * @return the maximum as an {@link OptionalInt}, or an empty optional if the list is empty
     * @see #max(int, int)
     */
    public OptionalInt max() {
        return size() == 0 ? OptionalInt.empty() : OptionalInt.of(N.max(elementData, 0, size));
    }

    /**
     * Returns the maximum of the range {@code [fromIndex, toIndex)}.
     *
     * <pre>{@code
     * IntList list = IntList.of(5, 2, 8, 1, 9);
     * OptionalInt max = list.max(1, 4);  // returns max of [2, 8, 1] = OptionalInt[8]
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the maximum as an {@link OptionalInt}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #max()
     */
    public OptionalInt max(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalInt.empty() : OptionalInt.of(N.max(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the lower median of this list.
     * For an odd number of elements this is the middle value in ascending order.
     * For an even number it is the lower of the two middle values. The list is unchanged.
     *
     * <pre>{@code
     * IntList list = IntList.of(4, 1, 3, 2);
     * int median = list.lowerMedian().getAsInt();  // 2
     * }</pre>
     *
     * @return the lower median as an {@link OptionalInt}, or an empty optional if the list is empty
     * @see #lowerMedian(int, int)
     */
    public OptionalInt lowerMedian() {
        return size() == 0 ? OptionalInt.empty() : OptionalInt.of(N.lowerMedian(elementData, 0, size));
    }

    /**
     * Returns the lower median of the range {@code [fromIndex, toIndex)}.
     * For an odd number of elements this is the middle value in ascending order.
     * For an even number it is the lower of the two middle values. The list is unchanged.
     *
     * <pre>{@code
     * IntList list = IntList.of(4, 3, 1, 2);
     * int median = list.lowerMedian(1, 3).getAsInt();  // 1
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the lower median as an {@link OptionalInt}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #lowerMedian()
     */
    public OptionalInt lowerMedian(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalInt.empty() : OptionalInt.of(N.lowerMedian(elementData, fromIndex, toIndex));
    }

    /**
     * Performs {@code action} on each element in list order until all elements have been
     * processed or the action throws. The action must not modify this list.
     *
     * <pre>{@code
     * IntList a = IntList.of(1, 2, 3);
     * int[] sum = {0};
     * a.forEach(e -> sum[0] += e);            // sum[0] is now 6
     *
     * new IntList().forEach(e -> sum[0]++);   // action never invoked, sum[0] unchanged
     * }</pre>
     *
     * @param action the action to perform on each element
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @see #forEach(int, int, IntConsumer)
     */
    public void forEach(final IntConsumer action) throws IllegalArgumentException {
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
     * IntList list = IntList.of(1, 2, 3, 4);
     * IntList forward = new IntList();
     * list.forEach(1, 3, forward::add);  // forward is [2, 3]
     * IntList backward = new IntList();
     * list.forEach(list.size(), -1, backward::add);  // backward is [4, 3, 2, 1]
     * }</pre>
     *
     * @param fromIndex the inclusive starting index, from zero through {@code size()}
     * @param toIndex the exclusive end, from {@code -1} through {@code size()}
     * @param action the action to perform on each element
     * @throws IndexOutOfBoundsException if either endpoint is outside its allowed range
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @see #copy(int, int, int)
     */
    public void forEach(final int fromIndex, final int toIndex, final IntConsumer action) throws IndexOutOfBoundsException, IllegalArgumentException {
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
     * Returns the first element as an {@link OptionalInt} without removing it.
     *
     * <pre>{@code
     * IntList list = IntList.of(10, 20, 30);
     * OptionalInt first = list.first();  // returns OptionalInt[10]
     * }</pre>
     *
     * @return the first element, or an empty optional if this list is empty
     * @see #getFirst()
     * @see #last()
     */
    public OptionalInt first() {
        return size() == 0 ? OptionalInt.empty() : OptionalInt.of(elementData[0]);
    }

    /**
     * Returns the last element as an {@link OptionalInt} without removing it.
     *
     * <pre>{@code
     * IntList list = IntList.of(10, 20, 30);
     * OptionalInt last = list.last();  // returns OptionalInt[30]
     * }</pre>
     *
     * @return the last element, or an empty optional if this list is empty
     * @see #getLast()
     * @see #first()
     */
    public OptionalInt last() {
        return size() == 0 ? OptionalInt.empty() : OptionalInt.of(elementData[size() - 1]);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 1, 2);
     * IntList result = list.distinct(1, 4);  // [2, 1]
     * }</pre>
     */
    @Override
    public IntList distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return of(N.distinct(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 1);
     * list.containsDuplicates();  // true
     * }</pre>
     */
    @Override
    public boolean containsDuplicates() {
        return N.containsDuplicates(elementData, 0, size, false);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 2);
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
     * <pre>{@code
     * IntList list = IntList.of(2, 1, 1);
     * list.sort();  // list is now [1, 1, 2]
     * }</pre>
     */
    @Override
    public void sort() {
        if (size > 1) {
            N.sort(elementData, 0, size);
        }
    }

    /**
     * Sorts this list in place in the same ascending order as {@link #sort()}.
     * The implementation may sort sequentially, depending on the element type,
     * the list size and the available parallelism.
     *
     * <pre>{@code
     * IntList list = IntList.of(3, 1, 4, 1, 5);
     * list.parallelSort();  // list is now [1, 1, 3, 4, 5]
     * }</pre>
     *
     * @see N#parallelSort(int[], int, int)
     */
    public void parallelSort() {
        if (size > 1) {
            N.parallelSort(elementData, 0, size);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 1);
     * list.reverseSort();  // list is now [2, 1, 1]
     * }</pre>
     */
    @Override
    public void reverseSort() {
        if (size > 1) {
            sort();
            reverse();
        }
    }

    /**
     * Searches this list for {@code valueToFind} using binary search.
     * The list must be in ascending order as defined by {@link #sort()}. Otherwise the result
     * is undefined. If several elements match, any matching index may be returned.
     *
     * <p>The insertion point is the index of the first greater element in the list, or
     * {@code size()} if there is none.</p>
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3, 4, 5);
     * int idx = list.binarySearch(3);       // returns 2
     * int notFound = list.binarySearch(6);  // returns -6
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return a matching index, or {@code -insertionPoint - 1} if the value is absent
     * @see #binarySearch(int, int, int)
     */
    public int binarySearch(final int valueToFind) {
        return N.binarySearch(elementData, 0, size(), valueToFind);
    }

    /**
     * Searches the range {@code [fromIndex, toIndex)} for {@code valueToFind} using binary search.
     * The range must be in ascending order as defined by {@link #sort()}. Otherwise the result
     * is undefined. If several elements match, any matching index may be returned.
     *
     * <p>The insertion point is the index of the first greater element in the range, or
     * {@code toIndex} if there is none. A match and the insertion point both use indices
     * in the full list.</p>
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3, 4, 5);
     * int idx = list.binarySearch(0, 3, 2);  // searches [1, 2, 3], returns 1
     * list.binarySearch(2, 4, 1);            // returns -3 (searches [3, 4]; insertion point 2 is an index into the whole list)
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param valueToFind the value to search for
     * @return a matching index, or {@code -insertionPoint - 1} if the value is absent
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #binarySearch(int)
     */
    public int binarySearch(final int fromIndex, final int toIndex, final int valueToFind) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.binarySearch(elementData, fromIndex, toIndex, valueToFind);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3, 4);
     * list.reverse();  // list is now [4, 3, 2, 1]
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
     * IntList list = IntList.of(1, 2, 3, 4);
     * list.reverse(1, 3);  // list is now [1, 3, 2, 4]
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
     * IntList list = IntList.of(1, 2, 3, 4);
     * list.rotate(1);  // list is now [4, 1, 2, 3]
     * }</pre>
     *
     * @see N#rotate(int[], int)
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
     * IntList list = IntList.of(1, 2, 3, 4);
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
     * IntList list = IntList.of(1, 2, 3, 4);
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
     * IntList list = IntList.of(1, 2, 3, 4);
     * list.swap(0, 3);  // list is now [4, 2, 3, 1]
     * }</pre>
     */
    @Override
    public void swap(final int i, final int j) throws IndexOutOfBoundsException {
        rangeCheck(i);
        rangeCheck(j);

        if (i != j) {
            final int tmp = elementData[i];
            elementData[i] = elementData[j];
            elementData[j] = tmp;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2);
     * IntList result = list.copy();  // [1, 2]
     * result.set(0, 2);  // list remains [1, 2]
     * }</pre>
     */
    @Override
    public IntList copy() {
        return new IntList(N.copyOfRange(elementData, 0, size));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3, 4);
     * IntList result = list.copy(1, 3);  // [2, 3]
     * }</pre>
     */
    @Override
    public IntList copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return new IntList(N.copyOfRange(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3, 4);
     * IntList alternate = list.copy(0, list.size(), 2);     // [1, 3]
     * IntList reversed = list.copy(list.size(), -1, -1);  // [4, 3, 2, 1]
     * }</pre>
     *
     * @see N#copyOfRange(int[], int, int, int)
     */
    @Override
    public IntList copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException {
        return new IntList(N.copyOfRange(elementData, checkedTraversalStart(fromIndex, toIndex), toIndex, step));
    }

    /**
     * {@inheritDoc}
     */
    @Beta
    @Override
    public IntList trimToSize() {
        if (elementData.length > size) {
            elementData = size == 0 ? N.EMPTY_INT_ARRAY : N.copyOfRange(elementData, 0, size);
        }

        return this;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void clear() {
        if (size > 0) {
            N.fill(elementData, 0, size, 0);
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
     * IntList list = IntList.of(1, 2, 3, 4);
     * List<Integer> values = list.boxed(1, 3);  // [2, 3]
     * }</pre>
     */
    @Override
    public List<Integer> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.toList(elementData, fromIndex, toIndex);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2);
     * int[] values = list.toArray();
     * values[0] = 2;  // list remains [1, 2]
     * }</pre>
     */
    @Override
    public int[] toArray() {
        return N.copyOfRange(elementData, 0, size);
    }

    /**
     * Returns an independent {@link LongList} with the elements converted to {@code long} in list order.
     * Every {@code int} value is exactly representable as a {@code long}.
     *
     * <pre>{@code
     * IntList ints = IntList.of(1, 2, 3);
     * LongList longs = ints.toLongList();  // returns [1, 2, 3]
     * }</pre>
     *
     * @return a new list of the converted values
     */
    public LongList toLongList() {
        if (size == 0) {
            return new LongList();
        }

        final long[] a = new long[size];

        for (int i = 0; i < size; i++) {
            a[i] = elementData[i];//NOSONAR
        }

        return LongList.of(a);
    }

    /**
     * Returns an independent {@link FloatList} with the elements converted to {@code float} in list order.
     * Large {@code int} values may lose precision when converted to {@code float}.
     *
     * <pre>{@code
     * IntList ints = IntList.of(1, 2, 3);
     * FloatList floats = ints.toFloatList();  // returns [1.0, 2.0, 3.0]
     * }</pre>
     *
     * @return a new list of the converted values
     */
    public FloatList toFloatList() {
        if (size == 0) {
            return new FloatList();
        }

        final float[] a = new float[size];

        for (int i = 0; i < size; i++) {
            a[i] = elementData[i];//NOSONAR
        }

        return FloatList.of(a);
    }

    /**
     * Returns an independent {@link DoubleList} with the elements converted to {@code double} in list order.
     * Every {@code int} value is exactly representable as a {@code double}.
     *
     * <pre>{@code
     * IntList ints = IntList.of(1, 2, 3);
     * DoubleList doubles = ints.toDoubleList();  // returns [1.0, 2.0, 3.0]
     * }</pre>
     *
     * @return a new list of the converted values
     */
    public DoubleList toDoubleList() {
        if (size == 0) {
            return new DoubleList();
        }

        final double[] a = new double[size];

        for (int i = 0; i < size; i++) {
            a[i] = elementData[i];//NOSONAR
        }

        return DoubleList.of(a);
    }

    /**
     * {@inheritDoc}
     *
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <C extends Collection<Integer>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        checkFromToIndex(fromIndex, toIndex);
        return N.toCollection(elementData, fromIndex, toIndex, supplier);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * IntIterator it = IntList.of(1, 2).iterator();
     * int first = it.nextInt();  // 1
     * }</pre>
     *
     * @return a {@link IntIterator} that reads the elements in list order
     */
    @Override
    public IntIterator iterator() {
        if (isEmpty()) {
            return IntIterator.EMPTY;
        }

        return IntIterator.of(elementData, 0, size);
    }

    /**
     * Returns a sequential stream over this list in list order.
     *
     * <p>The stream captures the backing array and the range at creation. Later writes to
     * that array can affect unread elements. Appending elements does not extend the range,
     * and replacing the array leaves the stream reading the original array. Do not modify
     * the list or the array during traversal.</p>
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3, 4, 5);
     * int sum = list.stream().filter(x -> x > 2).sum();  // returns 12
     * }</pre>
     *
     * @return a sequential {@link IntStream} of the list elements
     * @see #stream(int, int)
     */
    public IntStream stream() {
        return IntStream.of(elementData, 0, size());
    }

    /**
     * Returns a sequential stream over the range {@code [fromIndex, toIndex)} in list order.
     *
     * <p>The stream captures the backing array and the range at creation. Later writes to
     * that array can affect unread elements. Appending elements does not extend the range,
     * and replacing the array leaves the stream reading the original array. Do not modify
     * the list or the array during traversal.</p>
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3, 4, 5, 6);
     * long count = list.stream(2, 5).filter(x -> x % 2 == 0).count();  // returns 1
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a sequential {@link IntStream} of the selected elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #stream()
     */
    public IntStream stream(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return IntStream.of(elementData, fromIndex, toIndex);
    }

    /**
     * Returns the first element without removing it. Use {@link #first()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * IntList list = IntList.of(10, 20, 30);
     * int first = list.getFirst();  // returns 10
     * }</pre>
     *
     * @return the first element
     * @throws NoSuchElementException if this list is empty
     * @see #getLast()
     * @see #removeFirst()
     */
    public int getFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[0];
    }

    /**
     * Returns the last element without removing it. Use {@link #last()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * IntList list = IntList.of(10, 20, 30);
     * int last = list.getLast();  // returns 30
     * }</pre>
     *
     * @return the last element
     * @throws NoSuchElementException if this list is empty
     * @see #getFirst()
     * @see #removeLast()
     */
    public int getLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[size - 1];
    }

    /**
     * Inserts an element at the beginning of this list, shifting all existing elements
     * one position to the right. This takes linear time.
     *
     * <pre>{@code
     * IntList list = IntList.of(2, 3, 4);
     * list.addFirst(1);  // list is now [1, 2, 3, 4]
     * }</pre>
     *
     * @param e the element to insert
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, int)
     * @see #addLast(int)
     */
    public void addFirst(final int e) throws OutOfMemoryError {
        add(0, e);
    }

    /**
     * Appends an element to this list in amortized constant time.
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3);
     * list.addLast(4);  // list is now [1, 2, 3, 4]
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int)
     * @see #addFirst(int)
     */
    public void addLast(final int e) throws OutOfMemoryError {
        add(e);
    }

    /**
     * Removes and returns the first element, shifting all remaining elements
     * one position to the left. This takes linear time.
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3);
     * int first = list.removeFirst();  // returns 1; list is now [2, 3]
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeLast()
     * @see #getFirst()
     */
    public int removeFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return removeAt(0);
    }

    /**
     * Removes and returns the last element in constant time.
     *
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3);
     * int last = list.removeLast();  // returns 3; list is now [1, 2]
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeFirst()
     * @see #getLast()
     */
    public int removeLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        final int oldValue = elementData[--size];
        elementData[size] = 0;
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
     * Returns {@code true} if {@code obj} is an {@code IntList} with the same size and equal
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

        if (obj instanceof IntList other) {
            return size == other.size && N.equals(elementData, 0, other.elementData, 0, size);
        }

        return false;
    }

    /**
     * Returns the elements in list order, enclosed in square brackets and separated
     * by a comma and a space. An empty list is represented by {@code []}.
     *
     * <pre>{@code
     * IntList.of(1, 2, 1).toString();  // "[1, 2, 1]"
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
            elementData = new int[Math.max(DEFAULT_CAPACITY, minCapacity)];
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

        if (!(a instanceof int[] array) || sz < 0 || sz > array.length) {
            throw new InvalidObjectException("Invalid serialized IntList: size=" + sz + ", elementData=" + (a == null ? "null" : a.getClass().getSimpleName()));
        }

        elementData = array.length == 0 ? N.EMPTY_INT_ARRAY : array;
        size = sz;
    }

    /**
     * Open-addressing (linear-probing) {@code int -> int} occurrence map, shared with {@link FloatList}
     * and the sparse representation of {@link PrimitiveList.Counts16}.
     * Falls back to a boxed {@link java.util.Map} if probe chains exceed the linear budget or table size exceeds {@code 1 << 30}.
     */
    static final class IntCountMap {
        private static final int MAX_BITS = 30;
        private static final int FREE_PROBES = 64;
        private static final int PROBE_SLACK = 1024;

        private int[] keys;
        // Zero marks an unused slot. Store count + 1 so an exhausted key remains present
        // for symmetric difference without needing a separate occupancy array.
        private int[] encodedCounts;
        private int shift;
        private int size;
        private long totalCount;
        private int chargedProbes;
        private java.util.Map<Integer, int[]> boxed;

        IntCountMap(final int expectedSize) {
            allocate(Math.min(MAX_BITS, 33 - Integer.numberOfLeadingZeros(Math.max(expectedSize, 2) - 1)));
        }

        private void allocate(final int bits) {
            final int cap = 1 << bits;
            keys = new int[cap];
            encodedCounts = new int[cap];
            shift = 32 - bits;
        }

        int distinctSize() {
            return boxed != null ? boxed.size() : size;
        }

        long totalCount() {
            return totalCount;
        }

        void increment(final int key) {
            increment(key, true);
        }

        void incrementIfPresent(final int key) {
            increment(key, false);
        }

        private void increment(final int key, final boolean create) {
            final int slot = slotFor(key);

            if (slot < 0) {
                final int[] holder = boxed.get(key);

                if (holder != null) {
                    holder[0]++;
                } else if (create) {
                    boxed.put(key, new int[] { 1 });
                } else {
                    return;
                }
            } else if (encodedCounts[slot] != 0) {
                encodedCounts[slot]++;
            } else if (create) {
                insert(slot, key, 1);
            } else {
                return;
            }

            totalCount++;
        }

        void putZeroIfAbsent(final int key) {
            final int slot = slotFor(key);

            if (slot < 0) {
                boxed.computeIfAbsent(key, k -> new int[1]);
            } else if (encodedCounts[slot] == 0) {
                insert(slot, key, 0);
            }
        }

        private void insert(final int slot, final int key, final int count) {
            keys[slot] = key;
            encodedCounts[slot] = count + 1;

            if (++size > (keys.length >>> 1)) {
                grow();
            }
        }

        boolean decrementIfPositive(final int key) {
            return totalCount != 0 && decrement(key, false);
        }

        boolean decrementOrAbsent(final int key) {
            // In a symmetric difference an untracked key survives, but an exhausted one does not.
            return decrement(key, true);
        }

        private boolean decrement(final int key, final boolean acceptAbsent) {
            final int slot = slotFor(key);

            if (slot < 0) {
                final int[] holder = boxed.get(key);

                if (holder == null) {
                    return acceptAbsent;
                } else if (holder[0] == 0) {
                    return false;
                }

                holder[0]--;
            } else if (encodedCounts[slot] == 0) {
                return acceptAbsent;
            } else if (encodedCounts[slot] == 1) {
                return false;
            } else {
                encodedCounts[slot]--;
            }

            totalCount--;
            return true;
        }

        // A negative result delegates this operation and all later ones to the boxed map.
        private int slotFor(final int key) {
            if (boxed != null) {
                return -1;
            }

            final int slot = probe(key);
            if (slot < 0) {
                moveToBoxed(keys, encodedCounts);
            }

            return slot;
        }

        private int probe(final int key) {
            final int mask = keys.length - 1;
            int slot = (key * 0x9E3779B9) >>> shift;
            int probes = 0;

            while (encodedCounts[slot] != 0 && keys[slot] != key) {
                if (++probes > FREE_PROBES && ++chargedProbes > size + PROBE_SLACK) {
                    return -1;
                }

                slot = (slot + 1) & mask;
            }

            return slot;
        }

        private void grow() {
            final int[] oldKeys = keys;
            final int[] oldCounts = encodedCounts;
            final int bits = 33 - shift;

            if (bits > MAX_BITS) {
                moveToBoxed(oldKeys, oldCounts);
                return;
            }

            allocate(bits);

            for (int i = 0; i < oldKeys.length; i++) {
                if (oldCounts[i] != 0) {
                    final int slot = probe(oldKeys[i]);

                    if (slot < 0) {
                        // Only the original arrays still contain every key at this point.
                        moveToBoxed(oldKeys, oldCounts);
                        return;
                    }

                    keys[slot] = oldKeys[i];
                    encodedCounts[slot] = oldCounts[i];
                }
            }
        }

        private void moveToBoxed(final int[] oldKeys, final int[] oldCounts) {
            boxed = N.newHashMap(size);

            for (int i = 0; i < oldKeys.length; i++) {
                if (oldCounts[i] != 0) {
                    boxed.put(oldKeys[i], new int[] { oldCounts[i] - 1 });
                }
            }

            keys = null;
            encodedCounts = null;
        }
    }
}
