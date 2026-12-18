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
import java.util.function.DoubleConsumer;
import java.util.function.DoublePredicate;
import java.util.function.DoubleUnaryOperator;
import java.util.function.IntFunction;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.stream.DoubleStream;

/**
 * A resizable array of primitive {@code double} values. Indexed reads and writes
 * take constant time. Appending takes amortized constant time, and inserting or
 * removing an element shifts the following elements.
 *
 * <p>{@link #of(double...)} and the array constructors share storage with the input
 * until the list replaces its backing array. Use {@link #copyOf(double[])} for
 * independent storage. {@link #toArray()} and serialization include only the first
 * {@link #size()} elements, excluding unused capacity.</p>
 *
 * <p>Search, equality and sorting follow {@link Double#compare(double, double)}.
 * All NaNs compare equal and negative zero precedes positive zero. {@link #min()}
 * and {@link #max()} propagate NaN. {@link #lowerMedian()} orders NaNs last.</p>
 *
 * <pre>{@code
 * DoubleList values = DoubleList.of(3d, 1d, Double.NaN, 2d);
 * values.removeIf(Double::isNaN);
 * double median = values.lowerMedian().getAsDouble();  // 2.0
 * }</pre>
 *
 * <p>{@link #containsAll(DoubleList)} ignores duplicate counts.
 * {@link #intersection(DoubleList)}, {@link #difference(DoubleList)} and
 * {@link #symmetricDifference(DoubleList)} match occurrences one for one.</p>
 *
 * <p>This class is unsynchronized. Do not modify the list or a shared array while an
 * iterator or stream is reading it. Iterators do not detect concurrent modifications.</p>
 *
 * @see PrimitiveList
 * @see DoubleIterator
 * @see DoubleStream
 * @see FloatList
 * @see LongList
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see java.util.List
 * @see java.util.RandomAccess
 * @see java.io.Serializable
 */
public final class DoubleList extends PrimitiveList<Double, double[], DoubleList> {

    @Serial
    private static final long serialVersionUID = 766157472430159621L;

    /**
     * The array buffer into which the elements of the DoubleList are stored.
     */
    private double[] elementData = N.EMPTY_DOUBLE_ARRAY;

    /**
     * The size of the DoubleList (the number of elements it contains).
     */
    private int size = 0;

    /**
     * Constructs an empty list with zero initial capacity. The backing array grows as needed.
     *
     * <pre>{@code
     * DoubleList list = new DoubleList();
     * list.size();     // returns 0
     * list.isEmpty();  // returns true
     * list.add(1.0);   // list is now [1.0]
     * }</pre>
     */
    public DoubleList() {
    }

    /**
     * Constructs an empty list with the specified initial capacity.
     * Reserving space in advance can reduce the number of array allocations.
     *
     * <pre>{@code
     * DoubleList list = new DoubleList(100);
     * list.size();     // returns 0 (capacity is pre-allocated, but no elements yet)
     * list.isEmpty();  // returns true
     *
     * new DoubleList(-1);   // throws IllegalArgumentException
     * }</pre>
     *
     * @param initialCapacity the number of elements the list can hold before it needs to grow
     * @throws IllegalArgumentException if {@code initialCapacity} is negative
     * @throws OutOfMemoryError if the backing array cannot be allocated
     */
    public DoubleList(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        elementData = initialCapacity == 0 ? N.EMPTY_DOUBLE_ARRAY : new double[initialCapacity];
    }

    /**
     * Constructs a list backed by {@code a} without copying it. The initial size is {@code a.length}.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(double[])} for an independent copy.
     *
     * <pre>{@code
     * double[] data = {1.0, 2.0, 3.0};
     * DoubleList list = new DoubleList(data);
     * list.size();       // returns 3
     * list.get(0);       // returns 1.0
     * list.set(0, 9.0);  // data[0] is now 9.0 too (backing array is shared)
     * }</pre>
     *
     * @param a the backing array
     * @throws IllegalArgumentException if {@code a} is {@code null}
     */
    public DoubleList(final double[] a) throws IllegalArgumentException {
        this(N.checkArgNotNull(a, cs.a), a.length);
    }

    /**
     * Constructs a list backed by {@code a} without copying it. Only the first {@code size}
     * elements belong to the list. The remaining positions are available for future additions.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(double[])} for an independent copy.
     *
     * <pre>{@code
     * double[] data = {1.0, 2.0, 3.0, 0.0, 0.0};
     * DoubleList list = new DoubleList(data, 3);
     * list.size();  // returns 3
     * list.get(2);  // returns 3.0
     *
     * new DoubleList(data, 6);   // throws IndexOutOfBoundsException (6 > data.length)
     * }</pre>
     *
     * @param a the backing array
     * @param size the initial number of elements
     * @throws IllegalArgumentException if {@code a} is {@code null} or {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size > a.length}
     */
    public DoubleList(final double[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);
        N.checkFromIndexSize(0, size, a.length);

        elementData = a;
        this.size = size;
    }

    /**
     * Returns a list backed by the supplied array without copying it.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(double[])} for an independent copy.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);        // returns [1.0, 2.0, 3.0]
     * DoubleList single = DoubleList.of(5.0);                // returns [5.0]
     * DoubleList empty = DoubleList.of();                    // returns [] (empty)
     * DoubleList fromNull = DoubleList.of((double[]) null);  // returns [] (empty)
     * }</pre>
     *
     * @param a the elements, or {@code null} for an empty list
     * @return a new list containing the supplied elements in order
     * @see #of(double[], int)
     */
    public static DoubleList of(final double... a) {
        return new DoubleList(N.nullToEmpty(a));
    }

    /**
     * Returns a list backed by the supplied array, with the first {@code size} elements in the list.
     * A {@code null} array has length zero for this operation.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(double[])} for an independent copy.
     *
     * <pre>{@code
     * double[] data = {1.0, 2.0, 3.0, 4.0};
     * DoubleList list = DoubleList.of(data, 2);  // returns [1.0, 2.0]
     * list.size();                               // returns 2
     *
     * DoubleList.of(data, 5);                     // throws IndexOutOfBoundsException (5 > data.length)
     * }</pre>
     *
     * @param a the backing array, or {@code null} for an empty array
     * @param size the initial number of elements
     * @return a new list containing the first {@code size} elements
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} exceeds the length of the array
     * @see #of(double...)
     */
    public static DoubleList of(final double[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        return new DoubleList(N.nullToEmpty(a), size);
    }

    /**
     * Returns an independent copy of the array elements in their original order.
     * Use {@link #of(double...)} to share storage with the array.
     *
     * <pre>{@code
     * double[] data = {1.0, 2.0, 3.0};
     * DoubleList list = DoubleList.copyOf(data);  // returns [1.0, 2.0, 3.0]
     * list.set(0, 9.0);                           // data[0] is still 1.0 (defensive copy)
     *
     * DoubleList empty = DoubleList.copyOf(null);   // returns [] (empty)
     * }</pre>
     *
     * @param a the array to copy, or {@code null} for an empty list
     * @return a new list containing the copied elements
     * @see #copyOf(double[], int, int)
     */
    public static DoubleList copyOf(final double[] a) {
        return of(N.clone(a));
    }

    /**
     * Returns an independent copy of the elements in {@code a} from {@code fromIndex}
     * (inclusive) to {@code toIndex} (exclusive). This overload requires a non-null array.
     *
     * <pre>{@code
     * double[] data = {1.0, 2.0, 3.0, 4.0, 5.0};
     * DoubleList list = DoubleList.copyOf(data, 1, 4);   // returns [2.0, 3.0, 4.0]
     * DoubleList empty = DoubleList.copyOf(data, 2, 2);  // returns [] (empty range)
     *
     * DoubleList.copyOf(data, 0, 6);                      // throws IndexOutOfBoundsException (6 > data.length)
     * }</pre>
     *
     * @param a the array to copy from
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a new list containing the selected elements in order
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > a.length}
     * @see #copyOf(double[])
     */
    public static DoubleList copyOf(final double[] a, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);

        return of(N.copyOfRange(a, fromIndex, toIndex));
    }

    /**
     * Returns a new list containing {@code length} copies of {@code element}.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.repeat(7.5, 3);   // returns [7.5, 7.5, 7.5]
     * DoubleList empty = DoubleList.repeat(7.5, 0);  // returns [] (empty)
     *
     * DoubleList.repeat(1.0, -1);                     // throws IllegalArgumentException
     * }</pre>
     *
     * @param element the value to repeat
     * @param length the number of copies
     * @return a list of the requested length, empty if {@code length} is zero
     * @throws IllegalArgumentException if {@code length} is negative
     */
    public static DoubleList repeat(final double element, final int length) throws IllegalArgumentException {
        return of(Array.repeat(element, length));
    }

    /**
     * Returns a list of random {@code double} values in {@code [0.0, 1.0)}.
     *
     * <p>Random values come from {@link ThreadLocalRandom#current()}. For applications
     * that require unpredictable values, use {@link java.security.SecureRandom}.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.random(5);   // returns 5 random doubles, e.g. [0.13, 0.87, ...]
     * list.size();                              // returns 5
     * DoubleList empty = DoubleList.random(0);  // returns [] (empty)
     * }</pre>
     *
     * @param length the number of values to generate
     * @return a new list of {@code length} random values
     * @throws NegativeArraySizeException if {@code length} is negative
     */
    public static DoubleList random(final int length) throws NegativeArraySizeException {
        if (length == 0) {
            return new DoubleList();
        }

        final double[] a = new double[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();

        for (int i = 0; i < length; i++) {
            a[i] = random.nextDouble();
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
    public double[] internalArray() {
        return elementData;
    }

    /**
     * Returns the element at {@code index}.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.get(0);  // returns 1.0
     * list.get(2);  // returns 3.0
     *
     * list.get(3);   // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to read
     * @return the element at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public double get(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        return elementData[index];
    }

    /**
     * Replaces the element at {@code index} and returns its previous value.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * double old = list.set(1, 9.0);  // returns 2.0, list is now [1.0, 9.0, 3.0]
     * list.set(0, 5.0);               // returns 1.0, list is now [5.0, 9.0, 3.0]
     *
     * list.set(3, 0.0);                // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to replace
     * @param e the new value
     * @return the previous value at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public double set(final int index, final double e) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final double oldValue = elementData[index];

        elementData[index] = e;

        return oldValue;
    }

    /**
     * Appends an element to this list in amortized constant time.
     * If the backing array is full, the list copies its elements into a larger array.
     *
     * <pre>{@code
     * DoubleList list = new DoubleList();
     * list.add(1.0);         // list is now [1.0]
     * list.add(2.0);         // list is now [1.0, 2.0]
     * list.add(Double.NaN);  // list is now [1.0, 2.0, NaN]
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, double)
     */
    public void add(final double e) throws OutOfMemoryError {
        ensureCapacity(size + 1);

        elementData[size++] = e;
    }

    /**
     * Inserts an element at {@code index}, shifting subsequent elements one position to the right.
     * An index of {@code size()} appends the element.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.add(1, 9.0);  // list is now [1.0, 9.0, 2.0, 3.0]
     * list.add(0, 5.0);  // list is now [5.0, 1.0, 9.0, 2.0, 3.0]
     * list.add(5, 7.0);  // list is now [5.0, 1.0, 9.0, 2.0, 3.0, 7.0] (append at end)
     *
     * list.add(99, 0.0);   // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the insertion index, from zero through {@code size()}
     * @param e the element to insert
     * @throws IndexOutOfBoundsException if {@code index < 0 || index > size()}
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(double)
     */
    public void add(final int index, final double e) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * DoubleList list = DoubleList.of(1d, 2d);
     * list.addAll(DoubleList.of(2d, 1d));  // list is now [1.0, 2.0, 2.0, 1.0]
     * }</pre>
     */
    @Override
    public boolean addAll(final DoubleList c) throws OutOfMemoryError {
        return addAll(size, c);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d);
     * list.addAll(1, DoubleList.of(2d, 1d));  // list is now [1.0, 2.0, 1.0, 2.0]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final DoubleList c) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * DoubleList list = DoubleList.of(1d, 2d);
     * list.addAll(new double[] {2d, 1d});  // list is now [1.0, 2.0, 2.0, 1.0]
     * }</pre>
     */
    @Override
    public boolean addAll(final double[] a) throws OutOfMemoryError {
        return addAll(size, a);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d);
     * list.addAll(1, new double[] {2d, 1d});  // list is now [1.0, 2.0, 1.0, 2.0]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final double[] a) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * {@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 2.0);
     * boolean removed = list.remove(2.0);    // returns true, list is now [1.0, 3.0, 2.0]
     * boolean notFound = list.remove(99.0);  // returns false, list unchanged
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if an occurrence was removed, {@code false} otherwise
     * @see #removeAllOccurrences(double)
     */
    public boolean remove(final double e) {
        for (int i = 0; i < size; i++) {
            if (N.equals(elementData[i], e)) {

                fastRemove(i);

                return true;
            }
        }

        return false;
    }

    /**
     * Removes every occurrence of {@code e}, preserving the order of the remaining elements.
     * {@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 2.0, 4.0, 2.0);
     * boolean removed = list.removeAllOccurrences(2.0);   // returns true, list is now [1.0, 3.0, 4.0]
     * boolean notFound = list.removeAllOccurrences(9.0);  // returns false, list unchanged
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if any occurrences were removed, {@code false} otherwise
     * @see #remove(double)
     */
    public boolean removeAllOccurrences(final double e) {
        int w = indexOf(e);

        if (w < 0) {
            return false;
        }

        for (int i = w + 1; i < size; i++) {
            if (!N.equals(elementData[i], e)) {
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

        elementData[--size] = 0; // clear the vacated slot
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 1d);
     * list.removeAll(DoubleList.of(1d));  // list is now [2.0]
     * }</pre>
     *
     * @see #difference(DoubleList)
     * @see #retainAll(DoubleList)
     */
    @Override
    public boolean removeAll(final DoubleList c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return batchRemove(c, false) > 0;
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 1d);
     * list.removeAll(new double[] {1d});  // list is now [2.0]
     * }</pre>
     *
     * @see #difference(double[])
     * @see #retainAll(double[])
     */
    @Override
    public boolean removeAll(final double[] a) {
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
     * DoubleList list = DoubleList.of(1.0, -2.0, 3.0, -4.0, 5.0);
     * boolean removed = list.removeIf(d -> d < 0);   // returns true, list is now [1.0, 3.0, 5.0]
     *
     * DoubleList list2 = DoubleList.of(1.0, 2.0, 3.0);
     * boolean none = list2.removeIf(d -> d > 100);   // returns false, list2 unchanged
     * }</pre>
     *
     * @param p the predicate that selects elements to remove
     * @return {@code true} if any elements were removed, {@code false} otherwise
     * @throws IllegalArgumentException if {@code p} is {@code null}
     * @see #replaceIf(DoublePredicate, double)
     */
    public boolean removeIf(final DoublePredicate p) throws IllegalArgumentException {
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

        N.fill(elementData, w, size, 0d);
        size = w;

        return true;
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(Double.NaN, -0.0d, Double.NaN, 0.0d);
     * list.removeDuplicates();  // list is now [NaN, -0.0, 0.0]
     * }</pre>
     */
    @Override
    public boolean removeDuplicates() {
        if (size < 2) {
            return false;
        }

        final boolean isSorted = isSorted();
        int idx = 0;

        if (isSorted) {
            for (int i = 1; i < size; i++) {
                if (Double.compare(elementData[i], elementData[idx]) != 0) { // NOSONAR
                    elementData[++idx] = elementData[i];
                }
            }

        } else {
            // doubleToLongBits matches Double.compare == 0 (canonical NaN, -0.0 != +0.0) without boxing.
            final N.LongKeySet set = new N.LongKeySet(Math.min(64, size));
            set.add(Double.doubleToLongBits(elementData[0]));

            for (int i = 1; i < size; i++) {
                if (set.add(Double.doubleToLongBits(elementData[i]))) {
                    elementData[++idx] = elementData[i];
                }
            }
        }

        if (idx == size - 1) {
            return false;
        } else {
            N.fill(elementData, idx + 1, size, 0);

            size = idx + 1;
            return true;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 1d);
     * list.retainAll(DoubleList.of(1d));  // list is now [1.0, 1.0]
     * }</pre>
     *
     * @see #intersection(DoubleList)
     * @see #removeAll(DoubleList)
     */
    @Override
    public boolean retainAll(final DoubleList c) {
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
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 1d);
     * list.retainAll(new double[] {1d});  // list is now [1.0, 1.0]
     * }</pre>
     *
     * @see #intersection(double[])
     * @see #removeAll(double[])
     */
    @Override
    public boolean retainAll(final double[] a) {
        if (N.isEmpty(a)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return retainAll(DoubleList.of(a));
    }

    // Check whether the shorter list is a prefix of the longer one. Two views of
    // the same array always qualify because both start at index zero.
    private boolean prefixMatches(final DoubleList other) {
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
    private int batchRemove(final DoubleList c, final boolean complement) {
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

        final double[] elementData = this.elementData;//NOSONAR

        int w = 0;

        // Compaction must not change membership when another list wraps the same array.
        if (elementData == c.elementData || needToSet(size(), c.size())) {
            if (size < c.size) {
                // Hash the smaller list (this) and tick off hits while reading c before mutating elementData.
                final N.LongKeySet unmatched = new N.LongKeySet(Math.min(64, size));

                for (int i = 0; i < size; i++) {
                    unmatched.add(Double.doubleToLongBits(elementData[i]));
                }

                boolean anyMatched = false;

                for (int i = 0, len = c.size; i < len; i++) {
                    if (unmatched.remove(Double.doubleToLongBits(c.elementData[i]))) {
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
                    if (unmatched.contains(Double.doubleToLongBits(elementData[i])) != complement) {
                        elementData[w++] = elementData[i];
                    }
                }
            } else {
                final N.LongKeySet set = new N.LongKeySet(Math.min(64, c.size));

                for (int i = 0, len = c.size; i < len; i++) {
                    set.add(Double.doubleToLongBits(c.elementData[i]));
                }

                for (int i = 0; i < size; i++) {
                    if (set.contains(Double.doubleToLongBits(elementData[i])) == complement) {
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
     * one position to the left. Use {@link #remove(double)} to remove an element by value.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * double removed = list.removeAt(1);  // returns 2.0, list is now [1.0, 3.0]
     * double first = list.removeAt(0);    // returns 1.0, list is now [3.0]
     *
     * list.removeAt(5);                    // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to remove
     * @return the removed element
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     * @see #removeAllAt(int...)
     */
    public double removeAt(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final double oldValue = elementData[index];

        fastRemove(index);

        return oldValue;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
     * list.removeAllAt(3, 1, 1);  // list is now [1.0, 3.0]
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
        N.fill(elementData, newSize, size, 0d);
        size = newSize;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
     * list.removeRange(1, 3);  // list is now [1.0, 4.0]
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
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
     * list.moveRange(0, 2, 2);  // list is now [3.0, 4.0, 1.0, 2.0]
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
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
     * list.replaceRange(1, 3, DoubleList.of(1d));  // list is now [1.0, 1.0, 4.0]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final DoubleList replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
     * list.replaceRange(1, 3, new double[] {1d});  // list is now [1.0, 1.0, 4.0]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final double[] replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
        if (N.isEmpty(replacement)) {
            removeRange(fromIndex, toIndex);
            return;
        }

        checkFromToIndex(fromIndex, toIndex);
        replaceRangeInternal(fromIndex, toIndex, replacement, replacement.length);
    }

    private void replaceRangeInternal(final int fromIndex, final int toIndex, final double[] replacement, final int replacementSize) {
        final int newSize = checkedCapacity((long) size - (toIndex - fromIndex) + replacementSize);
        final double[] dest = newSize > elementData.length ? new double[calNewCapacity(newSize, elementData.length)] : elementData;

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
            N.fill(dest, newSize, size, 0d);
        }

        elementData = dest;
        size = newSize;
    }

    /**
     * Replaces every occurrence of {@code oldVal} with {@code newVal}.
     * {@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 1.0, 3.0, 1.0);
     * int count = list.replaceAll(1.0, 9.0);   // returns 3, list is now [9.0, 2.0, 9.0, 3.0, 9.0]
     *
     * DoubleList list2 = DoubleList.of(1.0, 2.0, 3.0);
     * int none = list2.replaceAll(99.0, 0.0);  // returns 0, list2 unchanged
     * }</pre>
     *
     * @param oldVal the value to find
     * @param newVal the replacement value
     * @return the number of matches, even if the old and new values compare equal
     * @see #replaceIf(DoublePredicate, double)
     */
    public int replaceAll(final double oldVal, final double newVal) {
        if (size() == 0) {
            return 0;
        }

        // Require !isNaN and raw-bit identity so replaceAll(-0.0, +0.0) still replaces -0.0 with +0.0
        // and replaceAll(NaN, NaN) still overwrites non-canonical NaN bit payloads with newVal.
        if (!Double.isNaN(oldVal) && Double.doubleToRawLongBits(oldVal) == Double.doubleToRawLongBits(newVal)) {
            return frequency(oldVal);
        }

        int result = 0;

        for (int i = 0, len = size(); i < len; i++) {
            if (Double.compare(elementData[i], oldVal) == 0) {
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
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.replaceAll(d -> d * 2);  // list is now [2.0, 4.0, 6.0]
     * list.replaceAll(d -> d + 1);  // list is now [3.0, 5.0, 7.0]
     * }</pre>
     *
     * @param operator the function applied to each element
     * @throws IllegalArgumentException if {@code operator} is {@code null}
     */
    public void replaceAll(final DoubleUnaryOperator operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        for (int i = 0, len = size(); i < len; i++) {
            elementData[i] = operator.applyAsDouble(elementData[i]);
        }
    }

    /**
     * Replaces each element that satisfies {@code predicate} with {@code newValue}.
     * Elements are tested and replaced in list order. If the predicate throws, earlier
     * replacements remain in the list.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, -2.0, 3.0, -4.0);
     * boolean changed = list.replaceIf(d -> d < 0, 0.0);   // returns true, list is now [1.0, 0.0, 3.0, 0.0]
     *
     * DoubleList list2 = DoubleList.of(1.0, 2.0, 3.0);
     * boolean none = list2.replaceIf(d -> d > 100, 0.0);   // returns false, list2 unchanged
     * }</pre>
     *
     * @param predicate the predicate that selects elements to replace
     * @param newValue the replacement value
     * @return {@code true} if any element matched, even if its value was already {@code newValue},
     *         {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see #removeIf(DoublePredicate)
     * @see #replaceAll(double, double)
     */
    public boolean replaceIf(final DoublePredicate predicate, final double newValue) throws IllegalArgumentException {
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
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.fill(0.0);   // list is now [0.0, 0.0, 0.0]
     *
     * DoubleList empty = new DoubleList();
     * empty.fill(5.0);  // empty stays [] (no elements to fill)
     * }</pre>
     *
     * @param value the value to store
     * @see #fill(int, int, double)
     */
    public void fill(final double value) {
        fill(0, size(), value);
    }

    /**
     * Replaces every element in {@code [fromIndex, toIndex)} with {@code value}.
     * Elements outside the range are unchanged.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 4.0, 5.0);
     * list.fill(1, 4, 0.0);    // list is now [1.0, 0.0, 0.0, 0.0, 5.0]
     *
     * list.fill(0, 10, 9.0);   // throws IndexOutOfBoundsException (10 > size())
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param value the value to store
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #fill(double)
     */
    public void fill(final int fromIndex, final int toIndex, final double value) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        N.fill(elementData, fromIndex, toIndex, value);
    }

    /**
     * Returns {@code true} if this list contains {@code valueToFind}.
     * {@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.contains(2.0);  // returns true
     * list.contains(9.0);  // returns false
     *
     * DoubleList withNaN = DoubleList.of(1.0, Double.NaN);
     * withNaN.contains(Double.NaN);   // returns true (Double.compare treats NaN as equal to NaN)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return {@code true} if the value occurs at least once, {@code false} otherwise
     * @see #indexOf(double)
     */
    public boolean contains(final double valueToFind) {
        return indexOf(valueToFind) >= 0;
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 1d);
     * list.containsAny(DoubleList.of(2d, 1d));  // true
     * }</pre>
     *
     * @see #disjoint(DoubleList)
     */
    @Override
    public boolean containsAny(final DoubleList c) {
        return !disjoint(c);
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 1d);
     * list.containsAny(new double[] {2d, 1d});  // true
     * }</pre>
     *
     * @see #disjoint(double[])
     */
    @Override
    public boolean containsAny(final double[] a) {
        return !disjoint(a);
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d);
     * list.containsAll(DoubleList.of(1d, 1d));  // true
     * }</pre>
     *
     * @see #containsAny(DoubleList)
     */
    @Override
    public boolean containsAll(final DoubleList c) {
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
                    remaining.add(Double.doubleToLongBits(c.elementData[i]));
                }

                for (int i = 0; i < size; i++) {
                    if (remaining.remove(Double.doubleToLongBits(elementData[i])) && remaining.isEmpty()) {
                        return true;
                    }
                }

                return false;
            }

            final N.LongKeySet set = new N.LongKeySet(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                set.add(Double.doubleToLongBits(elementData[i]));
            }

            for (int i = 0, len = c.size(); i < len; i++) {
                if (!set.contains(Double.doubleToLongBits(c.elementData[i]))) {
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
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d);
     * list.containsAll(new double[] {1d, 1d});  // true
     * }</pre>
     *
     * @see #containsAny(double[])
     */
    @Override
    public boolean containsAll(final double[] a) {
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
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 1d);
     * list.disjoint(DoubleList.of(2d));  // true
     * }</pre>
     *
     * @see #containsAny(DoubleList)
     */
    @Override
    public boolean disjoint(final DoubleList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return true;
        }

        if (Double.compare(elementData[0], c.elementData[0]) == 0) {
            return false;
        }

        final DoubleList smaller = size <= c.size() ? this : c;
        final DoubleList larger = smaller == this ? c : this;

        if (needToSet(smaller.size, larger.size)) {
            // Hash the smaller list and probe it with the larger one.
            final N.LongKeySet set = new N.LongKeySet(Math.min(64, smaller.size));

            for (int i = 0, len = smaller.size; i < len; i++) {
                set.add(Double.doubleToLongBits(smaller.elementData[i]));
            }

            for (int i = 0, len = larger.size; i < len; i++) {
                if (set.contains(Double.doubleToLongBits(larger.elementData[i]))) {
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
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 1d);
     * list.disjoint(new double[] {2d});  // true
     * }</pre>
     *
     * @see #containsAny(double[])
     */
    @Override
    public boolean disjoint(final double[] b) {
        if (isEmpty() || N.isEmpty(b)) {
            return true;
        }

        return disjoint(of(b));
    }

    // When this list is smaller, count only its elements. The counts left after scanning b
    // belong to the LAST occurrences of each value because matches consume the earliest ones.
    // Filling from the end preserves encounter order without a second map of matched counts.
    private DoubleList selectOccurrences(final DoubleList b, final boolean keepMatches) {
        final LongList.LongCountMap remaining = new LongList.LongCountMap(Math.min(64, size));

        for (int i = 0; i < size; i++) {
            remaining.increment(Double.doubleToLongBits(elementData[i]));
        }

        for (int i = 0, len = b.size; i < len; i++) {
            if (remaining.decrementIfPositive(Double.doubleToLongBits(b.elementData[i])) && remaining.totalCount() == 0) {
                return keepMatches ? copy() : new DoubleList();
            }
        }

        final int unmatched = (int) remaining.totalCount();

        if (unmatched == size) {
            return keepMatches ? new DoubleList() : copy();
        }

        final double[] result = new double[keepMatches ? size - unmatched : unmatched];
        int write = result.length;

        for (int i = size; write > 0;) {
            if (write == i) {
                // Every element left in the prefix belongs to the result.
                System.arraycopy(elementData, 0, result, 0, i);
                break;
            }

            final double value = elementData[--i];
            final boolean isUnmatched = remaining.decrementIfPositive(Double.doubleToLongBits(value));

            if (isUnmatched != keepMatches) {
                result[--write] = value;
            }
        }

        return of(result);
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 1d);
     * DoubleList result = list.intersection(DoubleList.of(2d, 1d));  // [1.0, 2.0]
     * }</pre>
     *
     * @see #intersection(double[])
     * @see #difference(DoubleList)
     * @see #symmetricDifference(DoubleList)
     * @see N#intersection(double[], double[])
     */
    @Override
    public DoubleList intersection(final DoubleList b) {
        if (isEmpty() || N.isEmpty(b)) {
            return new DoubleList();
        }

        if (prefixMatches(b)) {
            return copy(0, Math.min(size, b.size));
        }

        if (size < b.size) {
            return selectOccurrences(b, true);
        }

        final LongList.LongCountMap bOccurrences = new LongList.LongCountMap(Math.min(64, b.size));

        for (int i = 0, len = b.size; i < len; i++) {
            bOccurrences.increment(Double.doubleToLongBits(b.elementData[i]));
        }

        final DoubleList c = new DoubleList(N.min(9, size(), b.size()));

        for (int i = 0, len = size(); i < len; i++) {
            final double v = elementData[i];

            if (bOccurrences.decrementIfPositive(Double.doubleToLongBits(v))) {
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
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 1d);
     * DoubleList result = list.intersection(new double[] {2d, 1d});  // [1.0, 2.0]
     * }</pre>
     *
     * @see #intersection(DoubleList)
     * @see #difference(double[])
     * @see #symmetricDifference(double[])
     * @see N#intersection(double[], double[])
     */
    @Override
    public DoubleList intersection(final double[] b) {
        if (isEmpty()) {
            return new DoubleList();
        }

        if (N.isEmpty(b)) {
            return new DoubleList();
        }

        return intersection(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 1d);
     * DoubleList result = list.difference(DoubleList.of(1d));  // [2.0, 1.0]
     * }</pre>
     *
     * @see #difference(double[])
     * @see #intersection(DoubleList)
     * @see #symmetricDifference(DoubleList)
     * @see N#difference(double[], double[])
     */
    @Override
    public DoubleList difference(final DoubleList b) {
        return difference(b, false);
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 1d);
     * DoubleList result = list.difference(new double[] {1d});  // [2.0, 1.0]
     * }</pre>
     *
     * @see #difference(DoubleList)
     * @see #intersection(double[])
     * @see #symmetricDifference(double[])
     * @see N#difference(double[], double[])
     */
    @Override
    public DoubleList difference(final double[] b) {
        if (isEmpty()) {
            return new DoubleList();
        }

        if (N.isEmpty(b)) {
            return copy();
        }

        return difference(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d);
     * DoubleList result = list.symmetricDifference(DoubleList.of(1d, 2d, 1d));  // [1.0, 2.0]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(double[])
     * @see #intersection(DoubleList)
     * @see #difference(DoubleList)
     * @see N#symmetricDifference(double[], double[])
     */
    @Override
    public DoubleList symmetricDifference(final DoubleList b) {
        return difference(b, true);
    }

    private DoubleList difference(final DoubleList b, final boolean symmetric) {
        if (N.isEmpty(b)) {
            return copy();
        }

        if (isEmpty()) {
            return symmetric ? b.copy() : new DoubleList();
        }

        // Right-side survivors use their earliest positions, so a longer right
        // operand with duplicates cannot simply contribute its tail.
        if ((!symmetric || size >= b.size) && prefixMatches(b)) {
            return size <= b.size ? new DoubleList() : copy(b.size, size);
        }

        final boolean indexLeft = size < b.size;

        if (indexLeft && !symmetric) {
            return selectOccurrences(b, false);
        }

        // Index only keys from the smaller operand. When indexing the left, a right-side key
        // absent from the table survives unconditionally, even when it occurs more than once.
        final LongList.LongCountMap counts = new LongList.LongCountMap(Math.min(64, Math.min(size, b.size)));

        if (indexLeft) {
            for (int i = 0; i < size; i++) {
                counts.putZeroIfAbsent(Double.doubleToLongBits(elementData[i]));
            }

            for (int i = 0; i < b.size; i++) {
                counts.incrementIfPresent(Double.doubleToLongBits(b.elementData[i]));
            }
        } else {
            for (int i = 0; i < b.size; i++) {
                counts.increment(Double.doubleToLongBits(b.elementData[i]));
            }
        }

        int first = counts.totalCount() == 0 ? size : 0;

        while (first < size && !counts.decrementIfPositive(Double.doubleToLongBits(elementData[first]))) {
            first++;
        }

        // Copy an unmatched prefix in one block, or both inputs when they are disjoint.
        if (first == size) {
            if (!symmetric) {
                return copy();
            }

            final DoubleList result = new DoubleList(checkedCapacity((long) size + b.size));
            result.addAll(this);
            result.addAll(b);
            return result;
        }

        int remaining = b.size - 1;
        final DoubleList result = new DoubleList(initialDifferenceCapacity(first, b.size));
        System.arraycopy(elementData, 0, result.elementData, 0, first);
        result.size = first;
        int next = first + 1;

        while (remaining > 0 && next < size) {
            final double value = elementData[next++];

            if (counts.decrementIfPositive(Double.doubleToLongBits(value))) {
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
                final double value = b.elementData[i];
                final long key = Double.doubleToLongBits(value);

                if (indexLeft ? counts.decrementOrAbsent(key) : counts.decrementIfPositive(key)) {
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
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d);
     * DoubleList result = list.symmetricDifference(new double[] {1d, 2d, 1d});  // [1.0, 2.0]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(DoubleList)
     * @see #intersection(double[])
     * @see #difference(double[])
     * @see N#symmetricDifference(double[], double[])
     */
    @Override
    public DoubleList symmetricDifference(final double[] b) {
        if (N.isEmpty(b)) {
            return copy();
        } else if (isEmpty()) {
            return of(N.copyOfRange(b, 0, b.length));
        }

        return symmetricDifference(of(b));
    }

    /**
     * Counts the occurrences of {@code valueToFind} in this list.
     * {@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 2.0, 3.0, 2.0);
     * list.frequency(2.0);  // returns 3
     * list.frequency(1.0);  // returns 1
     * list.frequency(9.0);  // returns 0
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the number of occurrences, or zero if the value is absent
     */
    public int frequency(final double valueToFind) {
        if (size == 0) {
            return 0;
        }

        int occurrences = 0;

        for (int i = 0; i < size; i++) {
            if (Double.compare(elementData[i], valueToFind) == 0) {
                occurrences++;
            }
        }

        return occurrences;
    }

    /**
     * Returns the index of the first occurrence of {@code valueToFind} in this list.
     * {@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 2.0);
     * list.indexOf(2.0);  // returns 1 (first occurrence)
     * list.indexOf(9.0);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the first matching index, or {@code -1} if the value is absent
     * @see #indexOf(double, int)
     */
    public int indexOf(final double valueToFind) {
        return indexOf(valueToFind, 0);
    }

    /**
     * Searches forward for {@code valueToFind} starting at {@code fromIndex} (inclusive).
     * A negative index starts the search at zero. An index at or beyond {@code size()} gives {@code -1}.
     * {@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 2.0);
     * list.indexOf(2.0, 2);  // returns 3 (first occurrence at or after index 2)
     * list.indexOf(1.0, 1);  // returns -1 (1.0 only appears before index 1)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param fromIndex the starting index (inclusive)
     * @return the first matching index at or after {@code fromIndex}, or {@code -1} if no match exists
     * @see #indexOf(double)
     */
    public int indexOf(final double valueToFind, final int fromIndex) {
        if (fromIndex >= size) {
            return N.INDEX_NOT_FOUND;
        }

        for (int i = N.max(fromIndex, 0); i < size; i++) {
            if (N.equals(elementData[i], valueToFind)) {
                return i;
            }
        }

        return N.INDEX_NOT_FOUND;
    }

    /**
     * Returns the index of the last occurrence of {@code valueToFind} in this list.
     * {@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 2.0);
     * list.lastIndexOf(2.0);  // returns 3 (last occurrence)
     * list.lastIndexOf(9.0);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the last matching index, or {@code -1} if the value is absent
     * @see #lastIndexOf(double, int)
     */
    public int lastIndexOf(final double valueToFind) {
        return lastIndexOf(valueToFind, size - 1);
    }

    /**
     * Searches backward for {@code valueToFind} starting at {@code startIndexFromBack} (inclusive).
     * The starting index is measured from the beginning of the list. An index at or beyond
     * {@code size()} starts at the last element. A negative index gives {@code -1}.
     * {@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 2.0);
     * list.lastIndexOf(2.0, 2);   // returns 1 (last occurrence at or before index 2)
     * list.lastIndexOf(2.0, -1);  // returns -1 (negative start index)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param startIndexFromBack the starting index (inclusive)
     * @return the last matching index at or before {@code startIndexFromBack}, or {@code -1} if no match exists
     * @see #lastIndexOf(double)
     */
    public int lastIndexOf(final double valueToFind, final int startIndexFromBack) {
        if (startIndexFromBack < 0 || size == 0) {
            return N.INDEX_NOT_FOUND;
        }

        for (int i = N.min(startIndexFromBack, size - 1); i >= 0; i--) {
            if (N.equals(elementData[i], valueToFind)) {
                return i;
            }
        }

        return N.INDEX_NOT_FOUND;
    }

    /**
     * Returns the minimum of this list.
     * If any element in the list is {@code NaN}, the result contains {@code NaN}.
     * Signed zeros follow {@link Math#min(double, double)}.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(5.0, 2.0, 8.0, 1.0, 9.0);
     * OptionalDouble min = list.min();                // returns OptionalDouble[1.0]
     * OptionalDouble empty = new DoubleList().min();  // returns OptionalDouble.empty
     * }</pre>
     *
     * @return the minimum as an {@link OptionalDouble}, or an empty optional if the list is empty
     * @see #min(int, int)
     */
    public OptionalDouble min() {
        return size() == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.min(elementData, 0, size));
    }

    /**
     * Returns the minimum of the range {@code [fromIndex, toIndex)}.
     * If any element in the range is {@code NaN}, the result contains {@code NaN}.
     * Signed zeros follow {@link Math#min(double, double)}.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(5.0, 2.0, 8.0, 1.0, 9.0);
     * OptionalDouble min = list.min(1, 4);  // returns min of [2.0, 8.0, 1.0] = OptionalDouble[1.0]
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the minimum as an {@link OptionalDouble}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #min()
     */
    public OptionalDouble min(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalDouble.empty() : OptionalDouble.of(N.min(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the maximum of this list.
     * If any element in the list is {@code NaN}, the result contains {@code NaN}.
     * Signed zeros follow {@link Math#max(double, double)}.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(5.0, 2.0, 8.0, 1.0, 9.0);
     * OptionalDouble max = list.max();                // returns OptionalDouble[9.0]
     * OptionalDouble empty = new DoubleList().max();  // returns OptionalDouble.empty
     * }</pre>
     *
     * @return the maximum as an {@link OptionalDouble}, or an empty optional if the list is empty
     * @see #max(int, int)
     */
    public OptionalDouble max() {
        return size() == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.max(elementData, 0, size));
    }

    /**
     * Returns the maximum of the range {@code [fromIndex, toIndex)}.
     * If any element in the range is {@code NaN}, the result contains {@code NaN}.
     * Signed zeros follow {@link Math#max(double, double)}.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(5.0, 2.0, 8.0, 1.0, 9.0);
     * OptionalDouble max = list.max(1, 4);  // returns max of [2.0, 8.0, 1.0] = OptionalDouble[8.0]
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the maximum as an {@link OptionalDouble}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #max()
     */
    public OptionalDouble max(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalDouble.empty() : OptionalDouble.of(N.max(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the lower median of this list.
     * For an odd number of elements this is the middle value in ascending order.
     * For an even number it is the lower of the two middle values. The list is unchanged.
     * {@link Double#compare(double, double)} places negative zero before positive zero and NaNs last.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(4d, 1d, 3d, 2d);
     * double median = list.lowerMedian().getAsDouble();  // 2.0
     * }</pre>
     *
     * @return the lower median as an {@link OptionalDouble}, or an empty optional if the list is empty
     * @see #lowerMedian(int, int)
     */
    public OptionalDouble lowerMedian() {
        return size() == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.lowerMedian(elementData, 0, size));
    }

    /**
     * Returns the lower median of the range {@code [fromIndex, toIndex)}.
     * For an odd number of elements this is the middle value in ascending order.
     * For an even number it is the lower of the two middle values. The list is unchanged.
     * {@link Double#compare(double, double)} places negative zero before positive zero and NaNs last.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(4d, 3d, 1d, 2d);
     * double median = list.lowerMedian(1, 3).getAsDouble();  // 1.0
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the lower median as an {@link OptionalDouble}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #lowerMedian()
     */
    public OptionalDouble lowerMedian(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalDouble.empty() : OptionalDouble.of(N.lowerMedian(elementData, fromIndex, toIndex));
    }

    /**
     * Performs {@code action} on each element in list order until all elements have been
     * processed or the action throws. The action must not modify this list.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * double[] sum = {0.0};
     * list.forEach(d -> sum[0] += d);               // sum[0] is now 6.0
     *
     * new DoubleList().forEach(d -> sum[0] += d);   // no-op on empty list, sum[0] still 6.0
     * }</pre>
     *
     * @param action the action to perform on each element
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @see #forEach(int, int, DoubleConsumer)
     */
    public void forEach(final DoubleConsumer action) throws IllegalArgumentException {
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
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
     * DoubleList forward = new DoubleList();
     * list.forEach(1, 3, forward::add);  // forward is [2.0, 3.0]
     * DoubleList backward = new DoubleList();
     * list.forEach(list.size(), -1, backward::add);  // backward is [4.0, 3.0, 2.0, 1.0]
     * }</pre>
     *
     * @param fromIndex the inclusive starting index, from zero through {@code size()}
     * @param toIndex the exclusive end, from {@code -1} through {@code size()}
     * @param action the action to perform on each element
     * @throws IndexOutOfBoundsException if either endpoint is outside its allowed range
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @see #copy(int, int, int)
     */
    public void forEach(final int fromIndex, final int toIndex, final DoubleConsumer action) throws IndexOutOfBoundsException, IllegalArgumentException {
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
     * Returns the first element as an {@link OptionalDouble} without removing it.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.first().getAsDouble();             // returns 1.0
     *
     * new DoubleList().first().isPresent();   // returns false
     * }</pre>
     *
     * @return the first element, or an empty optional if this list is empty
     * @see #getFirst()
     * @see #last()
     */
    public OptionalDouble first() {
        return size() == 0 ? OptionalDouble.empty() : OptionalDouble.of(elementData[0]);
    }

    /**
     * Returns the last element as an {@link OptionalDouble} without removing it.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.last().getAsDouble();             // returns 3.0
     *
     * new DoubleList().last().isPresent();   // returns false
     * }</pre>
     *
     * @return the last element, or an empty optional if this list is empty
     * @see #getLast()
     * @see #first()
     */
    public OptionalDouble last() {
        return size() == 0 ? OptionalDouble.empty() : OptionalDouble.of(elementData[size() - 1]);
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 1d, 2d);
     * DoubleList result = list.distinct(1, 4);  // [2.0, 1.0]
     * }</pre>
     */
    @Override
    public DoubleList distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return of(N.distinct(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 1d);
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
     * <p>{@link Double#compare(double, double)} places negative zero before positive zero and NaNs last.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 2d);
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
     * <p>{@link Double#compare(double, double)} places negative zero before positive zero and NaNs last.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(0.0d, Double.NaN, -0.0d);
     * list.sort();  // list is now [-0.0, 0.0, NaN]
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
     * {@link Double#compare(double, double)} places negative zero before positive zero and NaNs last.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(5.0, 2.0, 8.0, 1.0, 9.0);
     * list.parallelSort();   // list is now [1.0, 2.0, 5.0, 8.0, 9.0]
     *
     * DoubleList single = DoubleList.of(1.0);
     * single.parallelSort(); // single stays [1.0] (fewer than 2 elements)
     * }</pre>
     *
     * @see N#parallelSort(double[], int, int)
     */
    public void parallelSort() {
        if (size > 1) {
            N.parallelSort(elementData, 0, size);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>NaNs come first, and positive zero precedes negative zero.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 1d);
     * list.reverseSort();  // list is now [2.0, 1.0, 1.0]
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
     * {@link Double#compare(double, double)} places negative zero before positive zero and NaNs last.
     *
     * <p>The insertion point is the index of the first greater element in the list, or
     * {@code size()} if there is none.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 3.0, 5.0, 7.0);  // must be sorted
     * list.binarySearch(5.0);                               // returns 2 (found at index 2)
     * list.binarySearch(4.0);                               // returns -3 (-(insertion point 2) - 1)
     * list.binarySearch(9.0);                               // returns -5 (-(insertion point 4) - 1)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return a matching index, or {@code -insertionPoint - 1} if the value is absent
     * @see #binarySearch(int, int, double)
     */
    public int binarySearch(final double valueToFind) {
        return N.binarySearch(elementData, 0, size(), valueToFind);
    }

    /**
     * Searches the range {@code [fromIndex, toIndex)} for {@code valueToFind} using binary search.
     * The range must be in ascending order as defined by {@link #sort()}. Otherwise the result
     * is undefined. If several elements match, any matching index may be returned.
     * {@link Double#compare(double, double)} places negative zero before positive zero and NaNs last.
     *
     * <p>The insertion point is the index of the first greater element in the range, or
     * {@code toIndex} if there is none. A match and the insertion point both use indices
     * in the full list.</p>
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 3.0, 5.0, 7.0, 9.0);  // must be sorted
     * list.binarySearch(1, 4, 5.0);                              // returns 2 (found within range [3.0, 5.0, 7.0])
     * list.binarySearch(1, 4, 4.0);                              // returns -3 (-(insertion point 2) - 1)
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param valueToFind the value to search for
     * @return a matching index, or {@code -insertionPoint - 1} if the value is absent
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #binarySearch(double)
     */
    public int binarySearch(final int fromIndex, final int toIndex, final double valueToFind) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.binarySearch(elementData, fromIndex, toIndex, valueToFind);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
     * list.reverse();  // list is now [4.0, 3.0, 2.0, 1.0]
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
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
     * list.reverse(1, 3);  // list is now [1.0, 3.0, 2.0, 4.0]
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
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
     * list.rotate(1);  // list is now [4.0, 1.0, 2.0, 3.0]
     * }</pre>
     *
     * @see N#rotate(double[], int)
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
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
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
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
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
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
     * list.swap(0, 3);  // list is now [4.0, 2.0, 3.0, 1.0]
     * }</pre>
     */
    @Override
    public void swap(final int i, final int j) throws IndexOutOfBoundsException {
        rangeCheck(i);
        rangeCheck(j);

        if (i != j) {
            final double tmp = elementData[i];
            elementData[i] = elementData[j];
            elementData[j] = tmp;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d);
     * DoubleList result = list.copy();  // [1.0, 2.0]
     * result.set(0, 2d);  // list remains [1.0, 2.0]
     * }</pre>
     */
    @Override
    public DoubleList copy() {
        return new DoubleList(N.copyOfRange(elementData, 0, size));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
     * DoubleList result = list.copy(1, 3);  // [2.0, 3.0]
     * }</pre>
     */
    @Override
    public DoubleList copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return new DoubleList(N.copyOfRange(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
     * DoubleList alternate = list.copy(0, list.size(), 2);     // [1.0, 3.0]
     * DoubleList reversed = list.copy(list.size(), -1, -1);  // [4.0, 3.0, 2.0, 1.0]
     * }</pre>
     *
     * @see N#copyOfRange(double[], int, int, int)
     */
    @Override
    public DoubleList copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException {
        return new DoubleList(N.copyOfRange(elementData, checkedTraversalStart(fromIndex, toIndex), toIndex, step));
    }

    /**
     * {@inheritDoc}
     */
    @Beta
    @Override
    public DoubleList trimToSize() {
        if (elementData.length > size) {
            elementData = size == 0 ? N.EMPTY_DOUBLE_ARRAY : N.copyOfRange(elementData, 0, size);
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
     * DoubleList list = DoubleList.of(1d, 2d, 3d, 4d);
     * List<Double> values = list.boxed(1, 3);  // [2.0, 3.0]
     * }</pre>
     */
    @Override
    public List<Double> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.toList(elementData, fromIndex, toIndex);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1d, 2d);
     * double[] values = list.toArray();
     * values[0] = 2d;  // list remains [1.0, 2.0]
     * }</pre>
     */
    @Override
    public double[] toArray() {
        return N.copyOfRange(elementData, 0, size);
    }

    /**
     * {@inheritDoc}
     *
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <C extends Collection<Double>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        checkFromToIndex(fromIndex, toIndex);
        return N.toCollection(elementData, fromIndex, toIndex, supplier);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * DoubleIterator it = DoubleList.of(1d, 2d).iterator();
     * double first = it.nextDouble();  // 1.0
     * }</pre>
     *
     * @return a {@link DoubleIterator} that reads the elements in list order
     */
    @Override
    public DoubleIterator iterator() {
        if (isEmpty()) {
            return DoubleIterator.EMPTY;
        }

        return DoubleIterator.of(elementData, 0, size);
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
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * double sum = list.stream().sum();                       // returns 6.0
     * long count = list.stream().filter(d -> d > 1).count();  // returns 2
     * }</pre>
     *
     * @return a sequential {@link DoubleStream} of the list elements
     * @see #stream(int, int)
     */
    public DoubleStream stream() {
        return DoubleStream.of(elementData, 0, size());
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
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 4.0, 5.0);
     * double sum = list.stream(1, 4).sum();   // returns 9.0 (2.0 + 3.0 + 4.0)
     *
     * list.stream(0, 10);                     // throws IndexOutOfBoundsException (10 > size())
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a sequential {@link DoubleStream} of the selected elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #stream()
     */
    public DoubleStream stream(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return DoubleStream.of(elementData, fromIndex, toIndex);
    }

    /**
     * Returns the first element without removing it. Use {@link #first()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.getFirst();               // returns 1.0
     *
     * new DoubleList().getFirst();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the first element
     * @throws NoSuchElementException if this list is empty
     * @see #getLast()
     * @see #removeFirst()
     */
    public double getFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[0];
    }

    /**
     * Returns the last element without removing it. Use {@link #last()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.getLast();               // returns 3.0
     *
     * new DoubleList().getLast();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the last element
     * @throws NoSuchElementException if this list is empty
     * @see #getFirst()
     * @see #removeLast()
     */
    public double getLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[size - 1];
    }

    /**
     * Inserts an element at the beginning of this list, shifting all existing elements
     * one position to the right. This takes linear time.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(2.0, 3.0);
     * list.addFirst(1.0);   // list is now [1.0, 2.0, 3.0]
     *
     * DoubleList empty = new DoubleList();
     * empty.addFirst(5.0);  // empty = [5.0]
     * }</pre>
     *
     * @param e the element to insert
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, double)
     * @see #addLast(double)
     */
    public void addFirst(final double e) throws OutOfMemoryError {
        add(0, e);
    }

    /**
     * Appends an element to this list in amortized constant time.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0);
     * list.addLast(3.0);   // list is now [1.0, 2.0, 3.0]
     *
     * DoubleList empty = new DoubleList();
     * empty.addLast(5.0);  // empty = [5.0]
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(double)
     * @see #addFirst(double)
     */
    public void addLast(final double e) throws OutOfMemoryError {
        add(e);
    }

    /**
     * Removes and returns the first element, shifting all remaining elements
     * one position to the left. This takes linear time.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * double removed = list.removeFirst();   // returns 1.0, list is now [2.0, 3.0]
     *
     * new DoubleList().removeFirst();        // throws NoSuchElementException
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeLast()
     * @see #getFirst()
     */
    public double removeFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return removeAt(0);
    }

    /**
     * Removes and returns the last element in constant time.
     *
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * double removed = list.removeLast();   // returns 3.0, list is now [1.0, 2.0]
     *
     * new DoubleList().removeLast();        // throws NoSuchElementException
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeFirst()
     * @see #getLast()
     */
    public double removeLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        final double oldValue = elementData[--size];
        elementData[size] = 0;
        return oldValue;
    }

    /**
     * Returns a hash code based on the elements and their order, excluding unused capacity.
     * The result is equivalent to {@code Arrays.hashCode(toArray())}.
     * All NaNs have the same element hash. Positive and negative zero have different element hashes.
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
     * Returns {@code true} if {@code obj} is a {@code DoubleList} with the same size and equal
     * elements at every corresponding index.
     * {@link Double#compare(double, double)} treats all NaNs as equal and distinguishes the two signed zeros.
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

        if (obj instanceof DoubleList other) {
            return size == other.size && N.equals(elementData, 0, other.elementData, 0, size);
        }

        return false;
    }

    /**
     * Returns the elements in list order, enclosed in square brackets and separated
     * by a comma and a space. An empty list is represented by {@code []}.
     *
     * <pre>{@code
     * DoubleList.of(1d, 2d, 1d).toString();  // "[1.0, 2.0, 1.0]"
     * }</pre>
     *
     * @return the string representation of this list
     */
    @Override
    public String toString() {
        return size == 0 ? Strings.STR_FOR_EMPTY_ARRAY : N.toString(elementData, 0, size);
    }

    // Keep spare capacity until the next append would require a copy.
    void reserveIfFull(final int capacity) {
        if (size == elementData.length && capacity > size) {
            elementData = Arrays.copyOf(elementData, capacity);
        }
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
            elementData = new double[Math.max(DEFAULT_CAPACITY, minCapacity)];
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

        if (!(a instanceof double[] array) || sz < 0 || sz > array.length) {
            throw new InvalidObjectException(
                    "Invalid serialized DoubleList: size=" + sz + ", elementData=" + (a == null ? "null" : a.getClass().getSimpleName()));
        }

        elementData = array.length == 0 ? N.EMPTY_DOUBLE_ARRAY : array;
        size = sz;
    }
}
