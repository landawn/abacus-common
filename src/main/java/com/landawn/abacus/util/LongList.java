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
import java.util.function.IntFunction;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;
import java.util.function.LongUnaryOperator;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.stream.LongStream;

/**
 * A resizable array of primitive {@code long} values. Indexed reads and writes
 * take constant time. Appending takes amortized constant time, and inserting or
 * removing an element shifts the following elements.
 *
 * <p>{@link #of(long...)} and the array constructors share storage with the input
 * until the list replaces its backing array. Use {@link #copyOf(long[])} for
 * independent storage. {@link #toArray()} and serialization include only the first
 * {@link #size()} elements, excluding unused capacity.</p>
 *
 * <p>Use {@link #range(long, long)} for a half-open range or
 * {@link #rangeClosed(long, long)} for an inclusive end. Each range must fit in a
 * Java array. {@link LongStream#sum()} wraps on overflow.</p>
 *
 * <pre>{@code
 * LongList times = LongList.of(1_000L, 1_025L, 1_025L, 1_060L);
 * LongList gaps = new LongList(times.size() - 1);
 * for (int i = 1; i < times.size(); i++) {
 *     gaps.add(times.get(i) - times.get(i - 1));
 * }
 * long medianGap = gaps.lowerMedian().getAsLong();  // 25
 * }</pre>
 *
 * <p>{@link #containsAll(LongList)} ignores duplicate counts.
 * {@link #intersection(LongList)}, {@link #difference(LongList)} and
 * {@link #symmetricDifference(LongList)} match occurrences one for one.</p>
 *
 * <p>This class is unsynchronized. Do not modify the list or a shared array while an
 * iterator or stream is reading it. Iterators do not detect concurrent modifications.</p>
 *
 * @see PrimitiveList
 * @see LongIterator
 * @see LongStream
 * @see IntList
 * @see DoubleList
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see java.util.List
 * @see java.util.RandomAccess
 * @see java.io.Serializable
 */
public final class LongList extends PrimitiveList<Long, long[], LongList> {

    @Serial
    private static final long serialVersionUID = -7764836427712181163L;

    /**
     * The array buffer into which the elements of the LongList are stored.
     */
    private long[] elementData = N.EMPTY_LONG_ARRAY;

    /**
     * The size of the LongList (the number of elements it contains).
     */
    private int size = 0;

    /**
     * Constructs an empty list with zero initial capacity. The backing array grows as needed.
     *
     * <pre>{@code
     * LongList list = new LongList();
     * list.size();     // returns 0
     * list.isEmpty();  // returns true
     * list.add(1L);    // list is now [1]
     * }</pre>
     */
    public LongList() {
    }

    /**
     * Constructs an empty list with the specified initial capacity.
     * Reserving space in advance can reduce the number of array allocations.
     *
     * <pre>{@code
     * LongList list = new LongList(100);
     * list.size();       // returns 0 (capacity does not affect size)
     * list.isEmpty();    // returns true
     * new LongList(-1);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param initialCapacity the number of elements the list can hold before it needs to grow
     * @throws IllegalArgumentException if {@code initialCapacity} is negative
     * @throws OutOfMemoryError if the backing array cannot be allocated
     */
    public LongList(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        elementData = initialCapacity == 0 ? N.EMPTY_LONG_ARRAY : new long[initialCapacity];
    }

    /**
     * Constructs a list backed by {@code a} without copying it. The initial size is {@code a.length}.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(long[])} for an independent copy.
     *
     * <pre>{@code
     * long[] a = {1L, 2L, 3L};
     * LongList list = new LongList(a);
     * list.size();         // returns 3
     * list.get(0);         // returns 1
     * a[0] = 99L;          // backing array is shared
     * list.get(0);         // returns 99
     * new LongList(null);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param a the backing array
     * @throws IllegalArgumentException if {@code a} is {@code null}
     */
    public LongList(final long[] a) throws IllegalArgumentException {
        this(N.checkArgNotNull(a, cs.a), a.length);
    }

    /**
     * Constructs a list backed by {@code a} without copying it. Only the first {@code size}
     * elements belong to the list. The remaining positions are available for future additions.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(long[])} for an independent copy.
     *
     * <pre>{@code
     * long[] a = {1L, 2L, 3L, 4L};
     * LongList list = new LongList(a, 2);  // uses only the first 2 elements
     * list.size();                         // returns 2
     * list.get(1);                         // returns 2
     * new LongList(a, 5);                  // throws IndexOutOfBoundsException (size > a.length)
     * }</pre>
     *
     * @param a the backing array
     * @param size the initial number of elements
     * @throws IllegalArgumentException if {@code a} is {@code null} or {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size > a.length}
     */
    public LongList(final long[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);
        N.checkFromIndexSize(0, size, a.length);

        elementData = a;
        this.size = size;
    }

    /**
     * Returns a list backed by the supplied array without copying it.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(long[])} for an independent copy.
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * list.size();                                     // returns 3
     * list.get(2);                                     // returns 3
     * LongList empty = LongList.of();                  // returns []
     * LongList fromNull = LongList.of((long[]) null);  // returns []
     * }</pre>
     *
     * @param a the elements, or {@code null} for an empty list
     * @return a new list containing the supplied elements in order
     * @see #of(long[], int)
     */
    public static LongList of(final long... a) {
        return new LongList(N.nullToEmpty(a));
    }

    /**
     * Returns a list backed by the supplied array, with the first {@code size} elements in the list.
     * A {@code null} array has length zero for this operation.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(long[])} for an independent copy.
     *
     * <pre>{@code
     * long[] a = {1L, 2L, 3L, 4L};
     * LongList list = LongList.of(a, 2);  // returns [1, 2]
     * list.size();                        // returns 2
     * LongList.of(a, 5);                  // throws IndexOutOfBoundsException (size > a.length)
     * }</pre>
     *
     * @param a the backing array, or {@code null} for an empty array
     * @param size the initial number of elements
     * @return a new list containing the first {@code size} elements
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} exceeds the length of the array
     * @see #of(long...)
     */
    public static LongList of(final long[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        return new LongList(N.nullToEmpty(a), size);
    }

    /**
     * Returns an independent copy of the array elements in their original order.
     * Use {@link #of(long...)} to share storage with the array.
     *
     * <pre>{@code
     * long[] a = {1L, 2L, 3L};
     * LongList list = LongList.copyOf(a);
     * a[0] = 99L;                                 // does NOT affect the list (defensive copy)
     * list.get(0);                                // returns 1
     * LongList fromNull = LongList.copyOf(null);  // returns []
     * }</pre>
     *
     * @param a the array to copy, or {@code null} for an empty list
     * @return a new list containing the copied elements
     * @see #copyOf(long[], int, int)
     */
    public static LongList copyOf(final long[] a) {
        return of(N.clone(a));
    }

    /**
     * Returns an independent copy of the elements in {@code a} from {@code fromIndex}
     * (inclusive) to {@code toIndex} (exclusive). This overload requires a non-null array.
     *
     * <pre>{@code
     * long[] a = {10L, 20L, 30L, 40L, 50L};
     * LongList list = LongList.copyOf(a, 1, 4);  // returns [20, 30, 40]
     * list.size();                               // returns 3
     * LongList.copyOf(a, 1, 6);                  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param a the array to copy from
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a new list containing the selected elements in order
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > a.length}
     * @see #copyOf(long[])
     */
    public static LongList copyOf(final long[] a, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);

        return of(N.copyOfRange(a, fromIndex, toIndex));
    }

    /**
     * Returns consecutive values from {@code startInclusive} to {@code endExclusive}
     * (exclusive) in steps of one. The result is empty if {@code startInclusive >= endExclusive}.
     *
     * <pre>{@code
     * LongList.range(1, 5);  // returns [1, 2, 3, 4]
     * LongList.range(5, 1);  // returns []  (startInclusive >= endExclusive)
     * LongList.range(3, 3);  // returns []
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the end value (exclusive)
     * @return a new list containing the values in the sequence
     * @throws IllegalArgumentException if the range contains more than {@code Integer.MAX_VALUE} elements
     * @see #rangeClosed(long, long)
     */
    public static LongList range(final long startInclusive, final long endExclusive) throws IllegalArgumentException {
        return of(Array.range(startInclusive, endExclusive));
    }

    /**
     * Returns a sequence starting at {@code startInclusive} and advancing by {@code by}.
     * The sequence stops before reaching or crossing {@code endExclusive}. Equal endpoints
     * or a step pointing away from the endpoint give an empty list.
     *
     * <pre>{@code
     * LongList.range(0, 10, 2);   // returns [0, 2, 4, 6, 8]
     * LongList.range(10, 0, -2);  // returns [10, 8, 6, 4, 2]
     * LongList.range(1, 10, 3);   // returns [1, 4, 7]
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the end value (exclusive)
     * @param by the signed, nonzero step between successive values
     * @return a new list containing the values in the sequence
     * @throws IllegalArgumentException if {@code by} is zero or the range contains more than {@code Integer.MAX_VALUE} elements
     * @see #rangeClosed(long, long, long)
     */
    public static LongList range(final long startInclusive, final long endExclusive, final long by) throws IllegalArgumentException {
        return of(Array.range(startInclusive, endExclusive, by));
    }

    /**
     * Returns consecutive values from {@code startInclusive} to {@code endInclusive}
     * (both inclusive) in steps of one. The result is empty if {@code startInclusive > endInclusive}.
     *
     * <pre>{@code
     * LongList.rangeClosed(1, 4);  // returns [1, 2, 3, 4]
     * LongList.rangeClosed(4, 1);  // returns []  (startInclusive > endInclusive)
     * LongList.rangeClosed(3, 3);  // returns [3]
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the end value (inclusive)
     * @return a new list containing the values in the sequence
     * @throws IllegalArgumentException if the range contains more than {@code Integer.MAX_VALUE} elements
     * @see #range(long, long)
     */
    public static LongList rangeClosed(final long startInclusive, final long endInclusive) throws IllegalArgumentException {
        return of(Array.rangeClosed(startInclusive, endInclusive));
    }

    /**
     * Returns a sequence starting at {@code startInclusive} and advancing by {@code by}.
     * The sequence includes {@code endInclusive} only if a step lands on it. Equal endpoints
     * produce a single element. A step pointing away from a different endpoint gives an empty list.
     *
     * <pre>{@code
     * LongList.rangeClosed(0, 10, 2);   // returns [0, 2, 4, 6, 8, 10]
     * LongList.rangeClosed(10, 0, -2);  // returns [10, 8, 6, 4, 2, 0]
     * LongList.rangeClosed(1, 10, 3);   // returns [1, 4, 7, 10]
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the end value (inclusive)
     * @param by the signed, nonzero step between successive values
     * @return a new list containing the values in the sequence
     * @throws IllegalArgumentException if {@code by} is zero or the range contains more than {@code Integer.MAX_VALUE} elements
     * @see #range(long, long, long)
     */
    public static LongList rangeClosed(final long startInclusive, final long endInclusive, final long by) throws IllegalArgumentException {
        return of(Array.rangeClosed(startInclusive, endInclusive, by));
    }

    /**
     * Returns a new list containing {@code length} copies of {@code element}.
     *
     * <pre>{@code
     * LongList.repeat(5, 3);  // returns [5, 5, 5]
     * LongList.repeat(0, 0);  // returns []
     * LongList.repeat(7, 1);  // returns [7]
     * }</pre>
     *
     * @param element the value to repeat
     * @param length the number of copies
     * @return a list of the requested length, empty if {@code length} is zero
     * @throws IllegalArgumentException if {@code length} is negative
     */
    public static LongList repeat(final long element, final int length) throws IllegalArgumentException {
        return of(Array.repeat(element, length));
    }

    /**
     * Returns a list of random {@code long} values from {@link Long#MIN_VALUE} through {@link Long#MAX_VALUE}.
     *
     * <p>Random values come from {@link ThreadLocalRandom#current()}. For applications
     * that require unpredictable values, use {@link java.security.SecureRandom}.</p>
     *
     * <pre>{@code
     * LongList list = LongList.random(5);
     * list.size();          // returns 5 (values cover the long range)
     * LongList.random(0);   // returns []
     * LongList.random(-1);  // throws NegativeArraySizeException
     * }</pre>
     *
     * @param length the number of values to generate
     * @return a new list of {@code length} random values
     * @throws NegativeArraySizeException if {@code length} is negative
     */
    public static LongList random(final int length) throws NegativeArraySizeException {
        if (length == 0) {
            return new LongList();
        }

        final long[] a = new long[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();

        for (int i = 0; i < length; i++) {
            a[i] = random.nextLong();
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
    public long[] internalArray() {
        return elementData;
    }

    /**
     * Returns the element at {@code index}.
     *
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L);
     * list.get(0);  // returns 10
     * list.get(2);  // returns 30
     * list.get(3);  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to read
     * @return the element at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public long get(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        return elementData[index];
    }

    /**
     * Replaces the element at {@code index} and returns its previous value.
     *
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L);
     * long old = list.set(1, 99L);  // returns 20; list is now [10, 99, 30]
     * list.get(1);                  // returns 99
     * list.set(3, 5L);              // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to replace
     * @param e the new value
     * @return the previous value at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public long set(final int index, final long e) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final long oldValue = elementData[index];

        elementData[index] = e;

        return oldValue;
    }

    /**
     * Appends an element to this list in amortized constant time.
     * If the backing array is full, the list copies its elements into a larger array.
     *
     * <pre>{@code
     * LongList list = new LongList();
     * list.add(1L);  // list is now [1]
     * list.add(2L);  // list is now [1, 2]
     * list.size();   // returns 2
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, long)
     */
    public void add(final long e) throws OutOfMemoryError {
        ensureCapacity(size + 1);

        elementData[size++] = e;
    }

    /**
     * Inserts an element at {@code index}, shifting subsequent elements one position to the right.
     * An index of {@code size()} appends the element.
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * list.add(1, 99L);  // list is now [1, 99, 2, 3]
     * list.add(0, 0L);   // list is now [0, 1, 99, 2, 3]
     * list.add(5, 5L);   // list is now [0, 1, 99, 2, 3, 5] (insert at end)
     * list.add(7, 7L);   // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the insertion index, from zero through {@code size()}
     * @param e the element to insert
     * @throws IndexOutOfBoundsException if {@code index < 0 || index > size()}
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(long)
     */
    public void add(final int index, final long e) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * LongList list = LongList.of(1L, 2L);
     * list.addAll(LongList.of(2L, 1L));  // list is now [1, 2, 2, 1]
     * }</pre>
     */
    @Override
    public boolean addAll(final LongList c) throws OutOfMemoryError {
        return addAll(size, c);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L);
     * list.addAll(1, LongList.of(2L, 1L));  // list is now [1, 2, 1, 2]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final LongList c) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * LongList list = LongList.of(1L, 2L);
     * list.addAll(new long[] {2L, 1L});  // list is now [1, 2, 2, 1]
     * }</pre>
     */
    @Override
    public boolean addAll(final long[] a) throws OutOfMemoryError {
        return addAll(size, a);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L);
     * list.addAll(1, new long[] {2L, 1L});  // list is now [1, 2, 1, 2]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final long[] a) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * LongList numbers = LongList.of(1L, 2L, 3L, 2L, 4L);
     * boolean removed = numbers.remove(2L);    // returns true, numbers = [1, 3, 2, 4]
     * boolean notFound = numbers.remove(99L);  // returns false, numbers unchanged
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if an occurrence was removed, {@code false} otherwise
     * @see #removeAllOccurrences(long)
     */
    public boolean remove(final long e) {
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
     * LongList numbers = LongList.of(1L, 2L, 3L, 2L, 4L, 2L, 5L);
     * boolean removed = numbers.removeAllOccurrences(2L);   // returns true, numbers = [1, 3, 4, 5]
     * boolean notFound = numbers.removeAllOccurrences(9L);  // returns false, numbers unchanged
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if any occurrences were removed, {@code false} otherwise
     * @see #remove(long)
     */
    public boolean removeAllOccurrences(final long e) {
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

        elementData[--size] = 0; // clear the now-unused slot
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 1L);
     * list.removeAll(LongList.of(1L));  // list is now [2]
     * }</pre>
     *
     * @see #difference(LongList)
     * @see #retainAll(LongList)
     */
    @Override
    public boolean removeAll(final LongList c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return batchRemove(c, false) > 0;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 1L);
     * list.removeAll(new long[] {1L});  // list is now [2]
     * }</pre>
     *
     * @see #difference(long[])
     * @see #retainAll(long[])
     */
    @Override
    public boolean removeAll(final long[] a) {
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
     * LongList list = LongList.of(1L, -2L, 3L, -4L, 5L);
     * boolean changed = list.removeIf(i -> i < 0);    // returns true; list is now [1, 3, 5]
     * boolean noChange = list.removeIf(i -> i > 99);  // returns false; list unchanged
     * }</pre>
     *
     * @param p the predicate that selects elements to remove
     * @return {@code true} if any elements were removed, {@code false} otherwise
     * @throws IllegalArgumentException if {@code p} is {@code null}
     * @see #replaceIf(LongPredicate, long)
     */
    public boolean removeIf(final LongPredicate p) throws IllegalArgumentException {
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
     * LongList list = LongList.of(2L, 1L, 2L, 1L);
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
     * LongList list = LongList.of(1L, 2L, 1L);
     * list.retainAll(LongList.of(1L));  // list is now [1, 1]
     * }</pre>
     *
     * @see #intersection(LongList)
     * @see #removeAll(LongList)
     */
    @Override
    public boolean retainAll(final LongList c) {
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
     * LongList list = LongList.of(1L, 2L, 1L);
     * list.retainAll(new long[] {1L});  // list is now [1, 1]
     * }</pre>
     *
     * @see #intersection(long[])
     * @see #removeAll(long[])
     */
    @Override
    public boolean retainAll(final long[] a) {
        if (N.isEmpty(a)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return retainAll(LongList.of(a));
    }

    // Check whether the shorter list is a prefix of the longer one. Two views of
    // the same array always qualify because both start at index zero.
    private boolean prefixMatches(final LongList other) {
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
    private int batchRemove(final LongList c, final boolean complement) {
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

        final long[] elementData = this.elementData;//NOSONAR

        int w = 0;

        // Compaction must not change membership when another list wraps the same array.
        if (elementData == c.elementData || needToSet(size(), c.size())) {
            if (size < c.size) {
                // Hash the smaller list (this) and tick off hits while reading c before mutating elementData.
                final N.LongKeySet unmatched = new N.LongKeySet(Math.min(64, size));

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
                final N.LongKeySet set = new N.LongKeySet(Math.min(64, c.size));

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
     * one position to the left. Use {@link #remove(long)} to remove an element by value.
     *
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L, 40L);
     * long removed = list.removeAt(1);  // returns 20; list is now [10, 30, 40]
     * list.removeAt(0);                 // returns 10; list is now [30, 40]
     * list.removeAt(5);                 // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to remove
     * @return the removed element
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     * @see #removeAllAt(int...)
     */
    public long removeAt(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final long oldValue = elementData[index];

        fastRemove(index);

        return oldValue;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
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
        N.fill(elementData, newSize, size, 0L);
        size = newSize;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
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
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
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
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
     * list.replaceRange(1, 3, LongList.of(1L));  // list is now [1, 1, 4]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final LongList replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
     * list.replaceRange(1, 3, new long[] {1L});  // list is now [1, 1, 4]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final long[] replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
        if (N.isEmpty(replacement)) {
            removeRange(fromIndex, toIndex);
            return;
        }

        checkFromToIndex(fromIndex, toIndex);
        replaceRangeInternal(fromIndex, toIndex, replacement, replacement.length);
    }

    private void replaceRangeInternal(final int fromIndex, final int toIndex, final long[] replacement, final int replacementSize) {
        final int newSize = checkedCapacity((long) size - (toIndex - fromIndex) + replacementSize);
        final long[] dest = newSize > elementData.length ? new long[calNewCapacity(newSize, elementData.length)] : elementData;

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
            N.fill(dest, newSize, size, 0L);
        }

        elementData = dest;
        size = newSize;
    }

    /**
     * Replaces every occurrence of {@code oldVal} with {@code newVal}.
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 1L, 3L, 1L);
     * int count = list.replaceAll(1L, 9L);  // returns 3; list is now [9, 2, 9, 3, 9]
     * int none = list.replaceAll(7L, 0L);   // returns 0; list unchanged
     * }</pre>
     *
     * @param oldVal the value to find
     * @param newVal the replacement value
     * @return the number of matches, even if the old and new values compare equal
     * @see #replaceIf(LongPredicate, long)
     */
    public int replaceAll(final long oldVal, final long newVal) {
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
     * LongList list = LongList.of(1L, 2L, 3L);
     * list.replaceAll(x -> x * 10L);  // list is now [10, 20, 30]
     * list.replaceAll(x -> x + 1L);   // list is now [11, 21, 31]
     * }</pre>
     *
     * @param operator the function applied to each element
     * @throws IllegalArgumentException if {@code operator} is {@code null}
     */
    public void replaceAll(final LongUnaryOperator operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        for (int i = 0, len = size(); i < len; i++) {
            elementData[i] = operator.applyAsLong(elementData[i]);
        }
    }

    /**
     * Replaces each element that satisfies {@code predicate} with {@code newValue}.
     * Elements are tested and replaced in list order. If the predicate throws, earlier
     * replacements remain in the list.
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, -2L, 3L, -4L);
     * boolean changed = list.replaceIf(x -> x < 0, 0L);    // returns true; list is now [1, 0, 3, 0]
     * boolean noChange = list.replaceIf(x -> x > 99, 1L);  // returns false; list unchanged
     * }</pre>
     *
     * @param predicate the predicate that selects elements to replace
     * @param newValue the replacement value
     * @return {@code true} if any element matched, even if its value was already {@code newValue},
     *         {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see #removeIf(LongPredicate)
     * @see #replaceAll(long, long)
     */
    public boolean replaceIf(final LongPredicate predicate, final long newValue) throws IllegalArgumentException {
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
     * LongList list = LongList.of(1L, 2L, 3L);
     * list.fill(0L);  // list is now [0, 0, 0]
     * list.size();    // returns 3 (size unchanged)
     * }</pre>
     *
     * @param value the value to store
     * @see #fill(int, int, long)
     */
    public void fill(final long value) {
        fill(0, size(), value);
    }

    /**
     * Replaces every element in {@code [fromIndex, toIndex)} with {@code value}.
     * Elements outside the range are unchanged.
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L, 4L, 5L);
     * list.fill(1, 4, 0L);  // list is now [1, 0, 0, 0, 5]
     * list.fill(0, 6, 9L);  // throws IndexOutOfBoundsException (toIndex > size)
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param value the value to store
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #fill(long)
     */
    public void fill(final int fromIndex, final int toIndex, final long value) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        N.fill(elementData, fromIndex, toIndex, value);
    }

    /**
     * Returns {@code true} if this list contains {@code valueToFind}.
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * list.contains(2L);  // returns true
     * list.contains(9L);  // returns false
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return {@code true} if the value occurs at least once, {@code false} otherwise
     * @see #indexOf(long)
     */
    public boolean contains(final long valueToFind) {
        return indexOf(valueToFind) >= 0;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 1L);
     * list.containsAny(LongList.of(2L, 1L));  // true
     * }</pre>
     *
     * @see #disjoint(LongList)
     */
    @Override
    public boolean containsAny(final LongList c) {
        return !disjoint(c);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 1L);
     * list.containsAny(new long[] {2L, 1L});  // true
     * }</pre>
     *
     * @see #disjoint(long[])
     */
    @Override
    public boolean containsAny(final long[] a) {
        return !disjoint(a);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L);
     * list.containsAll(LongList.of(1L, 1L));  // true
     * }</pre>
     *
     * @see #containsAny(LongList)
     */
    @Override
    public boolean containsAll(final LongList c) {
        if (N.isEmpty(c) || (size >= c.size && prefixMatches(c))) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        if (needToSet(size(), c.size())) {
            if (size > c.size()) {
                // Hash the smaller argument and tick its values off while scanning this list once.
                final N.LongKeySet remaining = new N.LongKeySet(Math.min(64, c.size));

                for (int i = 0, len = c.size; i < len; i++) {
                    remaining.add(c.elementData[i]);
                }

                for (int i = 0; i < size; i++) {
                    if (remaining.remove(elementData[i]) && remaining.isEmpty()) {
                        return true;
                    }
                }

                return false;
            }

            final N.LongKeySet set = new N.LongKeySet(Math.min(64, size));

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
     * LongList list = LongList.of(1L, 2L);
     * list.containsAll(new long[] {1L, 1L});  // true
     * }</pre>
     *
     * @see #containsAny(long[])
     */
    @Override
    public boolean containsAll(final long[] a) {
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
     * LongList list = LongList.of(1L, 1L);
     * list.disjoint(LongList.of(2L));  // true
     * }</pre>
     *
     * @see #containsAny(LongList)
     */
    @Override
    public boolean disjoint(final LongList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return true;
        }

        if (elementData[0] == c.elementData[0]) {
            return false;
        }

        final LongList smaller = size <= c.size() ? this : c;
        final LongList larger = smaller == this ? c : this;

        if (needToSet(smaller.size, larger.size)) {
            final N.LongKeySet set = new N.LongKeySet(Math.min(64, smaller.size));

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
     * LongList list = LongList.of(1L, 1L);
     * list.disjoint(new long[] {2L});  // true
     * }</pre>
     *
     * @see #containsAny(long[])
     */
    @Override
    public boolean disjoint(final long[] b) {
        if (isEmpty() || N.isEmpty(b)) {
            return true;
        }

        return disjoint(of(b));
    }

    // When this list is smaller, count only its elements. The counts left after scanning b
    // belong to the LAST occurrences of each value because matches consume the earliest ones.
    // Filling from the end preserves encounter order without a second map of matched counts.
    private LongList selectOccurrences(final LongList b, final boolean keepMatches) {
        final LongCountMap remaining = new LongCountMap(Math.min(64, size));

        for (int i = 0; i < size; i++) {
            remaining.increment(elementData[i]);
        }

        for (int i = 0, len = b.size; i < len; i++) {
            if (remaining.decrementIfPositive(b.elementData[i]) && remaining.totalCount() == 0) {
                return keepMatches ? copy() : new LongList();
            }
        }

        final int unmatched = (int) remaining.totalCount();

        if (unmatched == size) {
            return keepMatches ? new LongList() : copy();
        }

        final long[] result = new long[keepMatches ? size - unmatched : unmatched];
        int write = result.length;

        for (int i = size; write > 0;) {
            if (write == i) {
                // Every element left in the prefix belongs to the result.
                System.arraycopy(elementData, 0, result, 0, i);
                break;
            }

            final long value = elementData[--i];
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
     * LongList list = LongList.of(1L, 2L, 1L);
     * LongList result = list.intersection(LongList.of(2L, 1L));  // [1, 2]
     * }</pre>
     *
     * @see #intersection(long[])
     * @see #difference(LongList)
     * @see #symmetricDifference(LongList)
     * @see N#intersection(long[], long[])
     */
    @Override
    public LongList intersection(final LongList b) {
        if (isEmpty() || N.isEmpty(b)) {
            return new LongList();
        }

        if (prefixMatches(b)) {
            return copy(0, Math.min(size, b.size));
        }

        if (size < b.size) {
            return selectOccurrences(b, true);
        }

        final LongCountMap bOccurrences = new LongCountMap(Math.min(64, b.size));

        for (int i = 0, len = b.size; i < len; i++) {
            bOccurrences.increment(b.elementData[i]);
        }

        final LongList c = new LongList(N.min(9, size(), b.size()));

        for (int i = 0, len = size(); i < len; i++) {
            final long v = elementData[i];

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
     * LongList list = LongList.of(1L, 2L, 1L);
     * LongList result = list.intersection(new long[] {2L, 1L});  // [1, 2]
     * }</pre>
     *
     * @see #intersection(LongList)
     * @see #difference(long[])
     * @see #symmetricDifference(long[])
     * @see N#intersection(long[], long[])
     */
    @Override
    public LongList intersection(final long[] b) {
        if (isEmpty()) {
            return new LongList();
        }

        if (N.isEmpty(b)) {
            return new LongList();
        }

        return intersection(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 1L);
     * LongList result = list.difference(LongList.of(1L));  // [2, 1]
     * }</pre>
     *
     * @see #difference(long[])
     * @see #intersection(LongList)
     * @see #symmetricDifference(LongList)
     * @see N#difference(long[], long[])
     */
    @Override
    public LongList difference(final LongList b) {
        return difference(b, false);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 1L);
     * LongList result = list.difference(new long[] {1L});  // [2, 1]
     * }</pre>
     *
     * @see #difference(LongList)
     * @see #intersection(long[])
     * @see #symmetricDifference(long[])
     * @see N#difference(long[], long[])
     */
    @Override
    public LongList difference(final long[] b) {
        if (isEmpty()) {
            return new LongList();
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
     * LongList list = LongList.of(1L);
     * LongList result = list.symmetricDifference(LongList.of(1L, 2L, 1L));  // [1, 2]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(long[])
     * @see #intersection(LongList)
     * @see #difference(LongList)
     * @see N#symmetricDifference(long[], long[])
     */
    @Override
    public LongList symmetricDifference(final LongList b) {
        return difference(b, true);
    }

    private LongList difference(final LongList b, final boolean symmetric) {
        if (N.isEmpty(b)) {
            return copy();
        }

        if (isEmpty()) {
            return symmetric ? b.copy() : new LongList();
        }

        // Right-side survivors use their earliest positions, so a longer right
        // operand with duplicates cannot simply contribute its tail.
        if ((!symmetric || size >= b.size) && prefixMatches(b)) {
            return size <= b.size ? new LongList() : copy(b.size, size);
        }

        final boolean indexLeft = size < b.size;

        if (indexLeft && !symmetric) {
            return selectOccurrences(b, false);
        }

        // Index only keys from the smaller operand. When indexing the left, a right-side key
        // absent from the table survives unconditionally, even when it occurs more than once.
        final LongCountMap counts = new LongCountMap(Math.min(64, Math.min(size, b.size)));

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

            final LongList result = new LongList(checkedCapacity((long) size + b.size));
            result.addAll(this);
            result.addAll(b);
            return result;
        }

        int remaining = b.size - 1;
        final LongList result = new LongList(initialDifferenceCapacity(first, b.size));
        System.arraycopy(elementData, 0, result.elementData, 0, first);
        result.size = first;
        int next = first + 1;

        while (remaining > 0 && next < size) {
            final long value = elementData[next++];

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
                final long value = b.elementData[i];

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
     * LongList list = LongList.of(1L);
     * LongList result = list.symmetricDifference(new long[] {1L, 2L, 1L});  // [1, 2]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(LongList)
     * @see #intersection(long[])
     * @see #difference(long[])
     * @see N#symmetricDifference(long[], long[])
     */
    @Override
    public LongList symmetricDifference(final long[] b) {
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
     * LongList list = LongList.of(1L, 2L, 2L, 3L, 2L);
     * list.frequency(2L);  // returns 3
     * list.frequency(9L);  // returns 0
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the number of occurrences, or zero if the value is absent
     */
    public int frequency(final long valueToFind) {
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
     * LongList list = LongList.of(10L, 20L, 30L, 20L);
     * list.indexOf(20L);  // returns 1 (first occurrence)
     * list.indexOf(99L);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the first matching index, or {@code -1} if the value is absent
     * @see #indexOf(long, int)
     */
    public int indexOf(final long valueToFind) {
        return indexOf(valueToFind, 0);
    }

    /**
     * Searches forward for {@code valueToFind} starting at {@code fromIndex} (inclusive).
     * A negative index starts the search at zero. An index at or beyond {@code size()} gives {@code -1}.
     *
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L, 20L);
     * list.indexOf(20L, 2);  // returns 3 (first occurrence at or after index 2)
     * list.indexOf(10L, 1);  // returns -1 (10 only exists before index 1)
     * list.indexOf(20L, 5);  // returns -1 (fromIndex >= size)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param fromIndex the starting index (inclusive)
     * @return the first matching index at or after {@code fromIndex}, or {@code -1} if no match exists
     * @see #indexOf(long)
     */
    public int indexOf(final long valueToFind, final int fromIndex) {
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
     * LongList list = LongList.of(10L, 20L, 30L, 20L);
     * list.lastIndexOf(20L);  // returns 3 (last occurrence)
     * list.lastIndexOf(99L);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the last matching index, or {@code -1} if the value is absent
     * @see #lastIndexOf(long, int)
     */
    public int lastIndexOf(final long valueToFind) {
        return lastIndexOf(valueToFind, size - 1);
    }

    /**
     * Searches backward for {@code valueToFind} starting at {@code startIndexFromBack} (inclusive).
     * The starting index is measured from the beginning of the list. An index at or beyond
     * {@code size()} starts at the last element. A negative index gives {@code -1}.
     *
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L, 20L);
     * list.lastIndexOf(20L, 2);   // returns 1 (last occurrence at or before index 2)
     * list.lastIndexOf(30L, 1);   // returns -1 (30 only exists after index 1)
     * list.lastIndexOf(20L, -1);  // returns -1 (negative start index)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param startIndexFromBack the starting index (inclusive)
     * @return the last matching index at or before {@code startIndexFromBack}, or {@code -1} if no match exists
     * @see #lastIndexOf(long)
     */
    public int lastIndexOf(final long valueToFind, final int startIndexFromBack) {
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
     * LongList list = LongList.of(5L, 2L, 8L, 1L, 9L);
     * OptionalLong min = list.min();              // returns OptionalLong[1]
     * OptionalLong empty = new LongList().min();  // returns OptionalLong.empty
     * }</pre>
     *
     * @return the minimum as an {@link OptionalLong}, or an empty optional if the list is empty
     * @see #min(int, int)
     */
    public OptionalLong min() {
        return size() == 0 ? OptionalLong.empty() : OptionalLong.of(N.min(elementData, 0, size));
    }

    /**
     * Returns the minimum of the range {@code [fromIndex, toIndex)}.
     *
     * <pre>{@code
     * LongList list = LongList.of(5L, 2L, 8L, 1L, 9L);
     * OptionalLong min = list.min(1, 4);  // returns min of [2L, 8L, 1L] = OptionalLong[1]
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the minimum as an {@link OptionalLong}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #min()
     */
    public OptionalLong min(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalLong.empty() : OptionalLong.of(N.min(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the maximum of this list.
     *
     * <pre>{@code
     * LongList list = LongList.of(5L, 2L, 8L, 1L, 9L);
     * OptionalLong max = list.max();              // returns OptionalLong[9]
     * OptionalLong empty = new LongList().max();  // returns OptionalLong.empty
     * }</pre>
     *
     * @return the maximum as an {@link OptionalLong}, or an empty optional if the list is empty
     * @see #max(int, int)
     */
    public OptionalLong max() {
        return size() == 0 ? OptionalLong.empty() : OptionalLong.of(N.max(elementData, 0, size));
    }

    /**
     * Returns the maximum of the range {@code [fromIndex, toIndex)}.
     *
     * <pre>{@code
     * LongList list = LongList.of(5L, 2L, 8L, 1L, 9L);
     * OptionalLong max = list.max(1, 4);  // returns max of [2L, 8L, 1L] = OptionalLong[8]
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the maximum as an {@link OptionalLong}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #max()
     */
    public OptionalLong max(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalLong.empty() : OptionalLong.of(N.max(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the lower median of this list.
     * For an odd number of elements this is the middle value in ascending order.
     * For an even number it is the lower of the two middle values. The list is unchanged.
     *
     * <pre>{@code
     * LongList list = LongList.of(4L, 1L, 3L, 2L);
     * long median = list.lowerMedian().getAsLong();  // 2
     * }</pre>
     *
     * @return the lower median as an {@link OptionalLong}, or an empty optional if the list is empty
     * @see #lowerMedian(int, int)
     */
    public OptionalLong lowerMedian() {
        return size() == 0 ? OptionalLong.empty() : OptionalLong.of(N.lowerMedian(elementData, 0, size));
    }

    /**
     * Returns the lower median of the range {@code [fromIndex, toIndex)}.
     * For an odd number of elements this is the middle value in ascending order.
     * For an even number it is the lower of the two middle values. The list is unchanged.
     *
     * <pre>{@code
     * LongList list = LongList.of(4L, 3L, 1L, 2L);
     * long median = list.lowerMedian(1, 3).getAsLong();  // 1
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the lower median as an {@link OptionalLong}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #lowerMedian()
     */
    public OptionalLong lowerMedian(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalLong.empty() : OptionalLong.of(N.lowerMedian(elementData, fromIndex, toIndex));
    }

    /**
     * Performs {@code action} on each element in list order until all elements have been
     * processed or the action throws. The action must not modify this list.
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * long[] sum = {0L};
     * list.forEach(x -> sum[0] += x);         // sum[0] is now 6
     * new LongList().forEach(x -> sum[0]++);  // no-op on empty list
     * }</pre>
     *
     * @param action the action to perform on each element
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @see #forEach(int, int, LongConsumer)
     */
    public void forEach(final LongConsumer action) throws IllegalArgumentException {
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
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
     * LongList forward = new LongList();
     * list.forEach(1, 3, forward::add);  // forward is [2, 3]
     * LongList backward = new LongList();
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
    public void forEach(final int fromIndex, final int toIndex, final LongConsumer action) throws IndexOutOfBoundsException, IllegalArgumentException {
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
     * Returns the first element as an {@link OptionalLong} without removing it.
     *
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L);
     * list.first().getAsLong();  // returns 10
     * new LongList().first();    // returns OptionalLong.empty
     * }</pre>
     *
     * @return the first element, or an empty optional if this list is empty
     * @see #getFirst()
     * @see #last()
     */
    public OptionalLong first() {
        return size() == 0 ? OptionalLong.empty() : OptionalLong.of(elementData[0]);
    }

    /**
     * Returns the last element as an {@link OptionalLong} without removing it.
     *
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L);
     * list.last().getAsLong();  // returns 30
     * new LongList().last();    // returns OptionalLong.empty
     * }</pre>
     *
     * @return the last element, or an empty optional if this list is empty
     * @see #getLast()
     * @see #first()
     */
    public OptionalLong last() {
        return size() == 0 ? OptionalLong.empty() : OptionalLong.of(elementData[size() - 1]);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 1L, 2L);
     * LongList result = list.distinct(1, 4);  // [2, 1]
     * }</pre>
     */
    @Override
    public LongList distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return of(N.distinct(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 1L);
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
     * LongList list = LongList.of(1L, 2L, 2L);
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
     * LongList list = LongList.of(2L, 1L, 1L);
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
     * LongList list = LongList.of(3L, 1L, 4L, 1L, 5L);
     * list.parallelSort();   // list is now [1, 1, 3, 4, 5]
     * }</pre>
     *
     * @see N#parallelSort(long[], int, int)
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
     * LongList list = LongList.of(1L, 2L, 1L);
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
     * LongList list = LongList.of(1L, 2L, 3L, 4L, 5L);  // must be sorted
     * list.binarySearch(3L);                            // returns 2
     * list.binarySearch(6L);                            // returns -6 (insertion point 5: -(5)-1)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return a matching index, or {@code -insertionPoint - 1} if the value is absent
     * @see #binarySearch(int, int, long)
     */
    public int binarySearch(final long valueToFind) {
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
     * LongList list = LongList.of(1L, 2L, 3L, 4L, 5L);  // range must be sorted
     * list.binarySearch(0, 3, 2L);                      // returns 1 (searches [1, 2, 3])
     * list.binarySearch(0, 3, 5L);                      // returns -4 (5 not in range; insertion point 3)
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param valueToFind the value to search for
     * @return a matching index, or {@code -insertionPoint - 1} if the value is absent
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #binarySearch(long)
     */
    public int binarySearch(final int fromIndex, final int toIndex, final long valueToFind) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.binarySearch(elementData, fromIndex, toIndex, valueToFind);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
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
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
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
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
     * list.rotate(1);  // list is now [4, 1, 2, 3]
     * }</pre>
     *
     * @see N#rotate(long[], int)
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
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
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
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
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
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
     * list.swap(0, 3);  // list is now [4, 2, 3, 1]
     * }</pre>
     */
    @Override
    public void swap(final int i, final int j) throws IndexOutOfBoundsException {
        rangeCheck(i);
        rangeCheck(j);

        if (i != j) {
            final long tmp = elementData[i];
            elementData[i] = elementData[j];
            elementData[j] = tmp;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L);
     * LongList result = list.copy();  // [1, 2]
     * result.set(0, 2L);  // list remains [1, 2]
     * }</pre>
     */
    @Override
    public LongList copy() {
        return new LongList(N.copyOfRange(elementData, 0, size));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
     * LongList result = list.copy(1, 3);  // [2, 3]
     * }</pre>
     */
    @Override
    public LongList copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return new LongList(N.copyOfRange(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
     * LongList alternate = list.copy(0, list.size(), 2);     // [1, 3]
     * LongList reversed = list.copy(list.size(), -1, -1);  // [4, 3, 2, 1]
     * }</pre>
     *
     * @see N#copyOfRange(long[], int, int, int)
     */
    @Override
    public LongList copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException {
        return new LongList(N.copyOfRange(elementData, checkedTraversalStart(fromIndex, toIndex), toIndex, step));
    }

    /**
     * {@inheritDoc}
     */
    @Beta
    @Override
    public LongList trimToSize() {
        if (elementData.length > size) {
            elementData = size == 0 ? N.EMPTY_LONG_ARRAY : N.copyOfRange(elementData, 0, size);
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
     * LongList list = LongList.of(1L, 2L, 3L, 4L);
     * List<Long> values = list.boxed(1, 3);  // [2, 3]
     * }</pre>
     */
    @Override
    public List<Long> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.toList(elementData, fromIndex, toIndex);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L);
     * long[] values = list.toArray();
     * values[0] = 2L;  // list remains [1, 2]
     * }</pre>
     */
    @Override
    public long[] toArray() {
        return N.copyOfRange(elementData, 0, size);
    }

    /**
     * Returns an independent {@link FloatList} with the elements converted to {@code float} in list order.
     * Large {@code long} values may lose precision when converted to {@code float}.
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * FloatList floats = list.toFloatList();  // returns [1.0, 2.0, 3.0]
     * floats.size();                          // returns 3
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
     * Large {@code long} values may lose precision when converted to {@code double}.
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * DoubleList doubles = list.toDoubleList();  // returns [1.0, 2.0, 3.0]
     * doubles.size();                            // returns 3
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
    public <C extends Collection<Long>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        checkFromToIndex(fromIndex, toIndex);
        return N.toCollection(elementData, fromIndex, toIndex, supplier);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * LongIterator it = LongList.of(1L, 2L).iterator();
     * long first = it.nextLong();  // 1
     * }</pre>
     *
     * @return a {@link LongIterator} that reads the elements in list order
     */
    @Override
    public LongIterator iterator() {
        if (isEmpty()) {
            return LongIterator.EMPTY;
        }

        return LongIterator.of(elementData, 0, size);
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
     * LongList list = LongList.of(1L, 2L, 3L, 4L, 5L);
     * long sum = list.stream().filter(x -> x > 2).sum();   // returns 12 (accumulated in a long; silently
     *                                                      // wraps if the total exceeds Long.MAX_VALUE)
     * long count = list.stream().count();                  // returns 5
     * }</pre>
     *
     * @return a sequential {@link LongStream} of the list elements
     * @see #stream(int, int)
     */
    public LongStream stream() {
        return LongStream.of(elementData, 0, size());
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
     * LongList list = LongList.of(1L, 2L, 3L, 4L, 5L, 6L);
     * long sum = list.stream(2, 5).sum();   // returns 12 (sums [3, 4, 5]; accumulated in a long, so it
     *                                       // silently wraps if the total exceeds Long.MAX_VALUE)
     * list.stream(0, 7);                    // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a sequential {@link LongStream} of the selected elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #stream()
     */
    public LongStream stream(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return LongStream.of(elementData, fromIndex, toIndex);
    }

    /**
     * Returns the first element without removing it. Use {@link #first()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L);
     * list.getFirst();            // returns 10
     * new LongList().getFirst();  // throws NoSuchElementException
     * }</pre>
     *
     * @return the first element
     * @throws NoSuchElementException if this list is empty
     * @see #getLast()
     * @see #removeFirst()
     */
    public long getFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[0];
    }

    /**
     * Returns the last element without removing it. Use {@link #last()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L);
     * list.getLast();            // returns 30
     * new LongList().getLast();  // throws NoSuchElementException
     * }</pre>
     *
     * @return the last element
     * @throws NoSuchElementException if this list is empty
     * @see #getFirst()
     * @see #removeLast()
     */
    public long getLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[size - 1];
    }

    /**
     * Inserts an element at the beginning of this list, shifting all existing elements
     * one position to the right. This takes linear time.
     *
     * <pre>{@code
     * LongList list = LongList.of(2L, 3L, 4L);
     * list.addFirst(1L);  // list is now [1, 2, 3, 4]
     * list.getFirst();    // returns 1
     * }</pre>
     *
     * @param e the element to insert
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, long)
     * @see #addLast(long)
     */
    public void addFirst(final long e) throws OutOfMemoryError {
        add(0, e);
    }

    /**
     * Appends an element to this list in amortized constant time.
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * list.addLast(4L);  // list is now [1, 2, 3, 4]
     * list.getLast();    // returns 4
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(long)
     * @see #addFirst(long)
     */
    public void addLast(final long e) throws OutOfMemoryError {
        add(e);
    }

    /**
     * Removes and returns the first element, shifting all remaining elements
     * one position to the left. This takes linear time.
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * long first = list.removeFirst();  // returns 1; list is now [2, 3]
     * new LongList().removeFirst();     // throws NoSuchElementException
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeLast()
     * @see #getFirst()
     */
    public long removeFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return removeAt(0);
    }

    /**
     * Removes and returns the last element in constant time.
     *
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * long last = list.removeLast();  // returns 3; list is now [1, 2]
     * new LongList().removeLast();    // throws NoSuchElementException
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeFirst()
     * @see #getLast()
     */
    public long removeLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        final long oldValue = elementData[--size];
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
     * Returns {@code true} if {@code obj} is a {@code LongList} with the same size and equal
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

        if (obj instanceof LongList other) {
            return size == other.size && N.equals(elementData, 0, other.elementData, 0, size);
        }

        return false;
    }

    /**
     * Returns the elements in list order, enclosed in square brackets and separated
     * by a comma and a space. An empty list is represented by {@code []}.
     *
     * <pre>{@code
     * LongList.of(1L, 2L, 1L).toString();  // "[1, 2, 1]"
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
            elementData = new long[Math.max(DEFAULT_CAPACITY, minCapacity)];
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

        if (!(a instanceof long[] array) || sz < 0 || sz > array.length) {
            throw new InvalidObjectException(
                    "Invalid serialized LongList: size=" + sz + ", elementData=" + (a == null ? "null" : a.getClass().getSimpleName()));
        }

        elementData = array.length == 0 ? N.EMPTY_LONG_ARRAY : array;
        size = sz;
    }

    /**
     * Open-addressing (linear-probing) {@code long -> int} occurrence map, shared with {@link DoubleList}.
     * Falls back to a boxed {@link java.util.Map} if probe chains exceed the linear budget or table size exceeds {@code 1 << 30}.
     */
    static final class LongCountMap {
        private static final int MAX_BITS = 30;
        private static final int FREE_PROBES = 64;
        private static final int PROBE_SLACK = 1024;

        private long[] keys;
        // Zero marks an unused slot. Store count + 1 so an exhausted key remains present
        // for symmetric difference without needing a separate occupancy array.
        private int[] encodedCounts;
        private int shift;
        private int size;
        private long totalCount;
        private int chargedProbes;
        private java.util.Map<Long, int[]> boxed;

        LongCountMap(final int expectedSize) {
            allocate(Math.min(MAX_BITS, 33 - Integer.numberOfLeadingZeros(Math.max(expectedSize, 2) - 1)));
        }

        private void allocate(final int bits) {
            final int cap = 1 << bits;
            keys = new long[cap];
            encodedCounts = new int[cap];
            shift = 64 - bits;
        }

        int distinctSize() {
            return boxed != null ? boxed.size() : size;
        }

        long totalCount() {
            return totalCount;
        }

        int getCount(final long key) {
            final int slot = slotFor(key);

            if (slot < 0) {
                final int[] holder = boxed.get(key);
                return holder == null ? 0 : holder[0];
            }

            return encodedCounts[slot] == 0 ? 0 : encodedCounts[slot] - 1;
        }

        void increment(final long key) {
            increment(key, true);
        }

        void incrementIfPresent(final long key) {
            increment(key, false);
        }

        private void increment(final long key, final boolean create) {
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

        void putZeroIfAbsent(final long key) {
            final int slot = slotFor(key);

            if (slot < 0) {
                boxed.computeIfAbsent(key, k -> new int[1]);
            } else if (encodedCounts[slot] == 0) {
                insert(slot, key, 0);
            }
        }

        private void insert(final int slot, final long key, final int count) {
            keys[slot] = key;
            encodedCounts[slot] = count + 1;

            if (++size > (keys.length >>> 1)) {
                grow();
            }
        }

        boolean decrementIfPositive(final long key) {
            return totalCount != 0 && decrement(key, false);
        }

        boolean decrementOrAbsent(final long key) {
            // In a symmetric difference an untracked key survives, but an exhausted one does not.
            return decrement(key, true);
        }

        private boolean decrement(final long key, final boolean acceptAbsent) {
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
        private int slotFor(final long key) {
            if (boxed != null) {
                return -1;
            }

            final int slot = probe(key);
            if (slot < 0) {
                moveToBoxed(keys, encodedCounts);
            }

            return slot;
        }

        private int probe(final long key) {
            final int mask = keys.length - 1;
            int slot = (int) ((key * 0x9E3779B97F4A7C15L) >>> shift);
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
            final long[] oldKeys = keys;
            final int[] oldCounts = encodedCounts;
            final int bits = 65 - shift;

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

        private void moveToBoxed(final long[] oldKeys, final int[] oldCounts) {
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
