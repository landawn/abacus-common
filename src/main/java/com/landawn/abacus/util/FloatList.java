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

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.function.FloatConsumer;
import com.landawn.abacus.util.function.FloatPredicate;
import com.landawn.abacus.util.function.FloatUnaryOperator;
import com.landawn.abacus.util.stream.FloatStream;

/**
 * A resizable array of primitive {@code float} values. Indexed reads and writes
 * take constant time. Appending takes amortized constant time, and inserting or
 * removing an element shifts the following elements.
 *
 * <p>{@link #of(float...)} and the array constructors share storage with the input
 * until the list replaces its backing array. Use {@link #copyOf(float[])} for
 * independent storage. {@link #toArray()} and serialization include only the first
 * {@link #size()} elements, excluding unused capacity.</p>
 *
 * <p>Search, equality and sorting follow {@link Float#compare(float, float)}.
 * All NaNs compare equal and negative zero precedes positive zero. {@link #min()}
 * and {@link #max()} propagate NaN. {@link #lowerMedian()} orders NaNs last.</p>
 *
 * <pre>{@code
 * FloatList values = FloatList.of(3f, 1f, Float.NaN, 2f);
 * values.removeIf(Float::isNaN);
 * float median = values.lowerMedian().getAsFloat();  // 2.0
 * }</pre>
 *
 * <p>{@link #containsAll(FloatList)} ignores duplicate counts.
 * {@link #intersection(FloatList)}, {@link #difference(FloatList)} and
 * {@link #symmetricDifference(FloatList)} match occurrences one for one.</p>
 *
 * <p>This class is unsynchronized. Do not modify the list or a shared array while an
 * iterator or stream is reading it. Iterators do not detect concurrent modifications.</p>
 *
 * @see PrimitiveList
 * @see FloatIterator
 * @see FloatStream
 * @see DoubleList
 * @see IntList
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see java.util.List
 * @see java.util.RandomAccess
 * @see java.io.Serializable
 */
public final class FloatList extends PrimitiveList<Float, float[], FloatList> {

    @Serial
    private static final long serialVersionUID = 6459013170687883950L;

    /**
     * The array buffer into which the elements of the FloatList are stored.
     */
    private float[] elementData = N.EMPTY_FLOAT_ARRAY;

    /**
     * The size of the FloatList (the number of elements it contains).
     */
    private int size = 0;

    /**
     * Constructs an empty list with zero initial capacity. The backing array grows as needed.
     *
     * <pre>{@code
     * FloatList list = new FloatList();
     * list.size();     // returns 0
     * list.isEmpty();  // returns true
     * list.add(1.5f);  // list is now [1.5]
     * }</pre>
     */
    public FloatList() {
    }

    /**
     * Constructs an empty list with the specified initial capacity.
     * Reserving space in advance can reduce the number of array allocations.
     *
     * <pre>{@code
     * FloatList list = new FloatList(100);
     * list.size();     // returns 0 (capacity is not size)
     * list.isEmpty();  // returns true
     * FloatList empty = new FloatList(0);
     * empty.size();       // returns 0
     * new FloatList(-1);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param initialCapacity the number of elements the list can hold before it needs to grow
     * @throws IllegalArgumentException if {@code initialCapacity} is negative
     * @throws OutOfMemoryError if the backing array cannot be allocated
     */
    public FloatList(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        elementData = initialCapacity == 0 ? N.EMPTY_FLOAT_ARRAY : new float[initialCapacity];
    }

    /**
     * Constructs a list backed by {@code a} without copying it. The initial size is {@code a.length}.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(float[])} for an independent copy.
     *
     * <pre>{@code
     * float[] arr = {1f, 2f, 3f};
     * FloatList list = new FloatList(arr);
     * list.size();  // returns 3
     * list.get(0);  // returns 1.0
     * arr[0] = 9f;  // backing array is shared
     * list.get(0);  // returns 9.0
     * }</pre>
     *
     * @param a the backing array
     * @throws IllegalArgumentException if {@code a} is {@code null}
     */
    public FloatList(final float[] a) throws IllegalArgumentException {
        this(N.checkArgNotNull(a, cs.a), a.length);
    }

    /**
     * Constructs a list backed by {@code a} without copying it. Only the first {@code size}
     * elements belong to the list. The remaining positions are available for future additions.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(float[])} for an independent copy.
     *
     * <pre>{@code
     * float[] arr = {1f, 2f, 3f, 4f, 5f};
     * FloatList list = new FloatList(arr, 3);
     * list.size();            // returns 3
     * list.toString();        // returns "[1.0, 2.0, 3.0]"
     * new FloatList(arr, 6);  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param a the backing array
     * @param size the initial number of elements
     * @throws IllegalArgumentException if {@code a} is {@code null} or {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size > a.length}
     */
    public FloatList(final float[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);
        N.checkFromIndexSize(0, size, a.length);

        elementData = a;
        this.size = size;
    }

    /**
     * Returns a list backed by the supplied array without copying it.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(float[])} for an independent copy.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1.5f, 2.5f, 3.5f);
     * list.size();  // returns 3
     * list.get(1);  // returns 2.5
     * FloatList empty = FloatList.of();
     * empty.isEmpty();              // returns true
     * FloatList fromNull = FloatList.of((float[]) null);
     * fromNull.isEmpty();           // returns true
     * }</pre>
     *
     * @param a the elements, or {@code null} for an empty list
     * @return a new list containing the supplied elements in order
     * @see #of(float[], int)
     */
    public static FloatList of(final float... a) {
        return new FloatList(N.nullToEmpty(a));
    }

    /**
     * Returns a list backed by the supplied array, with the first {@code size} elements in the list.
     * A {@code null} array has length zero for this operation.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(float[])} for an independent copy.
     *
     * <pre>{@code
     * float[] arr = {1f, 2f, 3f, 4f};
     * FloatList list = FloatList.of(arr, 2);
     * list.toString();              // returns "[1.0, 2.0]"
     * FloatList full = FloatList.of(arr, 4);
     * full.size();           // returns 4
     * FloatList.of(arr, 5);  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param a the backing array, or {@code null} for an empty array
     * @param size the initial number of elements
     * @return a new list containing the first {@code size} elements
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} exceeds the length of the array
     * @see #of(float...)
     */
    public static FloatList of(final float[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        return new FloatList(N.nullToEmpty(a), size);
    }

    /**
     * Returns an independent copy of the array elements in their original order.
     * Use {@link #of(float...)} to share storage with the array.
     *
     * <pre>{@code
     * float[] arr = {1f, 2f, 3f};
     * FloatList list = FloatList.copyOf(arr);
     * list.toString();                   // returns "[1.0, 2.0, 3.0]"
     * arr[0] = 9f;                       // does NOT affect the list (defensive copy)
     * list.get(0);                       // returns 1.0
     * FloatList.copyOf(null).isEmpty();  // returns true
     * }</pre>
     *
     * @param a the array to copy, or {@code null} for an empty list
     * @return a new list containing the copied elements
     * @see #copyOf(float[], int, int)
     */
    public static FloatList copyOf(final float[] a) {
        return of(N.clone(a));
    }

    /**
     * Returns an independent copy of the elements in {@code a} from {@code fromIndex}
     * (inclusive) to {@code toIndex} (exclusive). This overload requires a non-null array.
     *
     * <pre>{@code
     * float[] arr = {1f, 2f, 3f, 4f, 5f};
     * FloatList list = FloatList.copyOf(arr, 1, 4);
     * list.toString();                        // returns "[2.0, 3.0, 4.0]"
     * FloatList.copyOf(arr, 2, 2).isEmpty();  // returns true (empty range)
     * FloatList.copyOf(arr, 0, 6);            // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param a the array to copy from
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a new list containing the selected elements in order
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > a.length}
     * @see #copyOf(float[])
     */
    public static FloatList copyOf(final float[] a, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);

        return of(N.copyOfRange(a, fromIndex, toIndex));
    }

    /**
     * Returns a new list containing {@code length} copies of {@code element}.
     *
     * <pre>{@code
     * FloatList list = FloatList.repeat(2.5f, 3);
     * list.toString();              // returns "[2.5, 2.5, 2.5]"
     * FloatList one = FloatList.repeat(0f, 1);
     * one.toString();                     // returns "[0.0]"
     * FloatList.repeat(1f, 0).isEmpty();  // returns true
     * }</pre>
     *
     * @param element the value to repeat
     * @param length the number of copies
     * @return a list of the requested length, empty if {@code length} is zero
     * @throws IllegalArgumentException if {@code length} is negative
     */
    public static FloatList repeat(final float element, final int length) throws IllegalArgumentException {
        return of(Array.repeat(element, length));
    }

    /**
     * Returns a list of random {@code float} values in {@code [0.0, 1.0)}.
     *
     * <p>Random values come from {@link ThreadLocalRandom#current()}. For applications
     * that require unpredictable values, use {@link java.security.SecureRandom}.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.random(5);
     * list.size();                    // returns 5
     * list.min().getAsFloat();        // returns a value >= 0.0
     * list.max().getAsFloat();        // returns a value < 1.0
     * FloatList.random(0).isEmpty();  // returns true
     * }</pre>
     *
     * @param length the number of values to generate
     * @return a new list of {@code length} random values
     * @throws NegativeArraySizeException if {@code length} is negative
     */
    public static FloatList random(final int length) throws NegativeArraySizeException {
        if (length == 0) {
            return new FloatList();
        }

        final float[] a = new float[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();

        for (int i = 0; i < length; i++) {
            a[i] = random.nextFloat();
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
    public float[] internalArray() {
        return elementData;
    }

    /**
     * Returns the element at {@code index}.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1.5f, 2.5f, 3.5f);
     * list.get(0);   // returns 1.5
     * list.get(2);   // returns 3.5
     * list.get(3);   // throws IndexOutOfBoundsException
     * list.get(-1);  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to read
     * @return the element at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public float get(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        return elementData[index];
    }

    /**
     * Replaces the element at {@code index} and returns its previous value.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1.5f, 2.5f, 3.5f);
     * float old = list.set(1, 9.5f);  // returns 2.5, list is now [1.5, 9.5, 3.5]
     * list.set(0, Float.NaN);         // returns 1.5, list is now [NaN, 9.5, 3.5]
     * list.set(3, 0f);                // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to replace
     * @param e the new value
     * @return the previous value at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public float set(final int index, final float e) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final float oldValue = elementData[index];

        elementData[index] = e;

        return oldValue;
    }

    /**
     * Appends an element to this list in amortized constant time.
     * If the backing array is full, the list copies its elements into a larger array.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f);
     * list.add(3f);         // list is now [1.0, 2.0, 3.0]
     * list.add(Float.NaN);  // list is now [1.0, 2.0, 3.0, NaN]
     * FloatList empty = new FloatList();
     * empty.add(5f);                    // empty = [5.0]
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, float)
     */
    public void add(final float e) throws OutOfMemoryError {
        ensureCapacity(size + 1);

        elementData[size++] = e;
    }

    /**
     * Inserts an element at {@code index}, shifting subsequent elements one position to the right.
     * An index of {@code size()} appends the element.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.add(1, 9f);            // list is now [1.0, 9.0, 2.0, 3.0]
     * list.add(0, 0f);            // list is now [0.0, 1.0, 9.0, 2.0, 3.0]
     * list.add(list.size(), 7f);  // appends at end: [..., 3.0, 7.0]
     * list.add(99, 1f);           // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the insertion index, from zero through {@code size()}
     * @param e the element to insert
     * @throws IndexOutOfBoundsException if {@code index < 0 || index > size()}
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(float)
     */
    public void add(final int index, final float e) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * FloatList list = FloatList.of(1f, 2f);
     * list.addAll(FloatList.of(2f, 1f));  // list is now [1.0, 2.0, 2.0, 1.0]
     * }</pre>
     */
    @Override
    public boolean addAll(final FloatList c) throws OutOfMemoryError {
        return addAll(size, c);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f);
     * list.addAll(1, FloatList.of(2f, 1f));  // list is now [1.0, 2.0, 1.0, 2.0]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final FloatList c) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * FloatList list = FloatList.of(1f, 2f);
     * list.addAll(new float[] {2f, 1f});  // list is now [1.0, 2.0, 2.0, 1.0]
     * }</pre>
     */
    @Override
    public boolean addAll(final float[] a) throws OutOfMemoryError {
        return addAll(size, a);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f);
     * list.addAll(1, new float[] {2f, 1f});  // list is now [1.0, 2.0, 1.0, 2.0]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final float[] a) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * {@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 2f, 4f);
     * list.remove(2f);   // returns true, list is now [1.0, 3.0, 2.0, 4.0]
     * list.remove(99f);  // returns false, list unchanged
     * FloatList nans = FloatList.of(Float.NaN, 1f);
     * nans.remove(Float.NaN);          // returns true, nans = [1.0]
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if an occurrence was removed, {@code false} otherwise
     * @see #removeAllOccurrences(float)
     */
    public boolean remove(final float e) {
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
     * {@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 2f, 4f, 2f);
     * list.removeAllOccurrences(2f);  // returns true, list is now [1.0, 3.0, 4.0]
     * list.removeAllOccurrences(9f);  // returns false, list unchanged
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if any occurrences were removed, {@code false} otherwise
     * @see #remove(float)
     */
    public boolean removeAllOccurrences(final float e) {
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
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 1f);
     * list.removeAll(FloatList.of(1f));  // list is now [2.0]
     * }</pre>
     *
     * @see #difference(FloatList)
     * @see #retainAll(FloatList)
     */
    @Override
    public boolean removeAll(final FloatList c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return batchRemove(c, false) > 0;
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 1f);
     * list.removeAll(new float[] {1f});  // list is now [2.0]
     * }</pre>
     *
     * @see #difference(float[])
     * @see #retainAll(float[])
     */
    @Override
    public boolean removeAll(final float[] a) {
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
     * FloatList list = FloatList.of(1f, -2f, 3f, -4f, 5f);
     * list.removeIf(x -> x < 0);    // returns true, list is now [1.0, 3.0, 5.0]
     * list.removeIf(x -> x > 100);  // returns false, list unchanged
     * }</pre>
     *
     * @param p the predicate that selects elements to remove
     * @return {@code true} if any elements were removed, {@code false} otherwise
     * @throws IllegalArgumentException if {@code p} is {@code null}
     * @see #replaceIf(FloatPredicate, float)
     */
    public boolean removeIf(final FloatPredicate p) throws IllegalArgumentException {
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

        N.fill(elementData, w, size, 0f);
        size = w;

        return true;
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(Float.NaN, -0.0f, Float.NaN, 0.0f);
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
                if (Float.compare(elementData[i], elementData[idx]) != 0) { // NOSONAR
                    elementData[++idx] = elementData[i];
                }
            }

        } else {
            // floatToIntBits matches Float.compare == 0 (canonical NaN, -0.0f != +0.0f) without boxing.
            final N.IntKeySet set = new N.IntKeySet(Math.min(64, size));
            set.add(Float.floatToIntBits(elementData[0]));

            for (int i = 1; i < size; i++) {
                if (set.add(Float.floatToIntBits(elementData[i]))) {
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
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 1f);
     * list.retainAll(FloatList.of(1f));  // list is now [1.0, 1.0]
     * }</pre>
     *
     * @see #intersection(FloatList)
     * @see #removeAll(FloatList)
     */
    @Override
    public boolean retainAll(final FloatList c) {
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
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 1f);
     * list.retainAll(new float[] {1f});  // list is now [1.0, 1.0]
     * }</pre>
     *
     * @see #intersection(float[])
     * @see #removeAll(float[])
     */
    @Override
    public boolean retainAll(final float[] a) {
        if (N.isEmpty(a)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return retainAll(FloatList.of(a));
    }

    // Check whether the shorter list is a prefix of the longer one. Two views of
    // the same array always qualify because both start at index zero.
    private boolean prefixMatches(final FloatList other) {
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
    private int batchRemove(final FloatList c, final boolean complement) {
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

        final float[] elementData = this.elementData;//NOSONAR

        int w = 0;

        // Compaction must not change membership when another list wraps the same array.
        if (elementData == c.elementData || needToSet(size(), c.size())) {
            if (size < c.size) {
                // Hash the smaller list (this) and tick off hits while reading c before mutating elementData.
                final N.IntKeySet unmatched = new N.IntKeySet(Math.min(64, size));

                for (int i = 0; i < size; i++) {
                    unmatched.add(Float.floatToIntBits(elementData[i]));
                }

                boolean anyMatched = false;

                for (int i = 0, len = c.size; i < len; i++) {
                    if (unmatched.remove(Float.floatToIntBits(c.elementData[i]))) {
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
                    if (unmatched.contains(Float.floatToIntBits(elementData[i])) != complement) {
                        elementData[w++] = elementData[i];
                    }
                }
            } else {
                final N.IntKeySet set = new N.IntKeySet(Math.min(64, c.size));

                for (int i = 0, len = c.size; i < len; i++) {
                    set.add(Float.floatToIntBits(c.elementData[i]));
                }

                for (int i = 0; i < size; i++) {
                    if (set.contains(Float.floatToIntBits(elementData[i])) == complement) {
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
     * one position to the left. Use {@link #remove(float)} to remove an element by value.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
     * float removed = list.removeAt(1);  // returns 2.0, list is now [1.0, 3.0, 4.0]
     * list.removeAt(0);                  // returns 1.0, list is now [3.0, 4.0]
     * list.removeAt(5);                  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to remove
     * @return the removed element
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     * @see #removeAllAt(int...)
     */
    public float removeAt(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final float oldValue = elementData[index];

        fastRemove(index);

        return oldValue;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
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
        N.fill(elementData, newSize, size, 0f);
        size = newSize;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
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
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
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
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
     * list.replaceRange(1, 3, FloatList.of(1f));  // list is now [1.0, 1.0, 4.0]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final FloatList replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
     * list.replaceRange(1, 3, new float[] {1f});  // list is now [1.0, 1.0, 4.0]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final float[] replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
        if (N.isEmpty(replacement)) {
            removeRange(fromIndex, toIndex);
            return;
        }

        checkFromToIndex(fromIndex, toIndex);
        replaceRangeInternal(fromIndex, toIndex, replacement, replacement.length);
    }

    private void replaceRangeInternal(final int fromIndex, final int toIndex, final float[] replacement, final int replacementSize) {
        final int newSize = checkedCapacity((long) size - (toIndex - fromIndex) + replacementSize);
        final float[] dest = newSize > elementData.length ? new float[calNewCapacity(newSize, elementData.length)] : elementData;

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
            N.fill(dest, newSize, size, 0f);
        }

        elementData = dest;
        size = newSize;
    }

    /**
     * Replaces every occurrence of {@code oldVal} with {@code newVal}.
     * {@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 2f);
     * int count = list.replaceAll(2f, 9f);  // returns 2, list is now [1.0, 9.0, 3.0, 9.0]
     * list.replaceAll(99f, 0f);             // returns 0, list unchanged
     * }</pre>
     *
     * @param oldVal the value to find
     * @param newVal the replacement value
     * @return the number of matches, even if the old and new values compare equal
     * @see #replaceIf(FloatPredicate, float)
     */
    public int replaceAll(final float oldVal, final float newVal) {
        if (size() == 0) {
            return 0;
        }

        // Require !isNaN and raw-bit identity so replaceAll(-0.0f, +0.0f) still replaces -0.0f with +0.0f
        // and replaceAll(NaN, NaN) still overwrites non-canonical NaN bit payloads with newVal.
        if (!Float.isNaN(oldVal) && Float.floatToRawIntBits(oldVal) == Float.floatToRawIntBits(newVal)) {
            return frequency(oldVal);
        }

        int result = 0;

        for (int i = 0, len = size(); i < len; i++) {
            if (Float.compare(elementData[i], oldVal) == 0) {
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
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.replaceAll(x -> x * 2f);  // list is now [2.0, 4.0, 6.0]
     * list.replaceAll(x -> x + 1f);  // list is now [3.0, 5.0, 7.0]
     * }</pre>
     *
     * @param operator the function applied to each element
     * @throws IllegalArgumentException if {@code operator} is {@code null}
     */
    public void replaceAll(final FloatUnaryOperator operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        for (int i = 0, len = size(); i < len; i++) {
            elementData[i] = operator.applyAsFloat(elementData[i]);
        }
    }

    /**
     * Replaces each element that satisfies {@code predicate} with {@code newValue}.
     * Elements are tested and replaced in list order. If the predicate throws, earlier
     * replacements remain in the list.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, -2f, 3f, -4f);
     * boolean changed = list.replaceIf(x -> x < 0, 0f);  // returns true, list is now [1.0, 0.0, 3.0, 0.0]
     * list.replaceIf(x -> x > 100, 0f);                  // returns false, list unchanged
     * }</pre>
     *
     * @param predicate the predicate that selects elements to replace
     * @param newValue the replacement value
     * @return {@code true} if any element matched, even if its value was already {@code newValue},
     *         {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see #removeIf(FloatPredicate)
     * @see #replaceAll(float, float)
     */
    public boolean replaceIf(final FloatPredicate predicate, final float newValue) throws IllegalArgumentException {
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
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.fill(7f);                    // list is now [7.0, 7.0, 7.0]
     * FloatList empty = new FloatList();
     * empty.fill(5f);                   // empty is still [] (no elements to fill)
     * }</pre>
     *
     * @param value the value to store
     * @see #fill(int, int, float)
     */
    public void fill(final float value) {
        fill(0, size(), value);
    }

    /**
     * Replaces every element in {@code [fromIndex, toIndex)} with {@code value}.
     * Elements outside the range are unchanged.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f, 5f);
     * list.fill(1, 4, 0f);   // list is now [1.0, 0.0, 0.0, 0.0, 5.0]
     * list.fill(0, 0, 9f);   // empty range: list unchanged
     * list.fill(0, 99, 1f);  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param value the value to store
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #fill(float)
     */
    public void fill(final int fromIndex, final int toIndex, final float value) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        N.fill(elementData, fromIndex, toIndex, value);
    }

    /**
     * Returns {@code true} if this list contains {@code valueToFind}.
     * {@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.contains(2f);  // returns true
     * list.contains(9f);  // returns false
     * FloatList nans = FloatList.of(Float.NaN);
     * nans.contains(Float.NaN);        // returns true (NaN-aware comparison)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return {@code true} if the value occurs at least once, {@code false} otherwise
     * @see #indexOf(float)
     */
    public boolean contains(final float valueToFind) {
        return indexOf(valueToFind) >= 0;
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 1f);
     * list.containsAny(FloatList.of(2f, 1f));  // true
     * }</pre>
     *
     * @see #disjoint(FloatList)
     */
    @Override
    public boolean containsAny(final FloatList c) {
        return !disjoint(c);
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 1f);
     * list.containsAny(new float[] {2f, 1f});  // true
     * }</pre>
     *
     * @see #disjoint(float[])
     */
    @Override
    public boolean containsAny(final float[] a) {
        return !disjoint(a);
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f);
     * list.containsAll(FloatList.of(1f, 1f));  // true
     * }</pre>
     *
     * @see #containsAny(FloatList)
     */
    @Override
    public boolean containsAll(final FloatList c) {
        if (N.isEmpty(c) || (size >= c.size && prefixMatches(c))) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        if (needToSet(size(), c.size())) {
            if (size > c.size()) {
                // Hash the smaller argument and tick its values off while scanning this list once.
                final N.IntKeySet remaining = new N.IntKeySet(Math.min(64, c.size));

                for (int i = 0, len = c.size; i < len; i++) {
                    remaining.add(Float.floatToIntBits(c.elementData[i]));
                }

                for (int i = 0; i < size; i++) {
                    if (remaining.remove(Float.floatToIntBits(elementData[i])) && remaining.isEmpty()) {
                        return true;
                    }
                }

                return false;
            }

            final N.IntKeySet set = new N.IntKeySet(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                set.add(Float.floatToIntBits(elementData[i]));
            }

            for (int i = 0, len = c.size(); i < len; i++) {
                if (!set.contains(Float.floatToIntBits(c.elementData[i]))) {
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
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f);
     * list.containsAll(new float[] {1f, 1f});  // true
     * }</pre>
     *
     * @see #containsAny(float[])
     */
    @Override
    public boolean containsAll(final float[] a) {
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
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 1f);
     * list.disjoint(FloatList.of(2f));  // true
     * }</pre>
     *
     * @see #containsAny(FloatList)
     */
    @Override
    public boolean disjoint(final FloatList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return true;
        }

        if (Float.compare(elementData[0], c.elementData[0]) == 0) {
            return false;
        }

        final FloatList smaller = size <= c.size() ? this : c;
        final FloatList larger = smaller == this ? c : this;

        if (needToSet(smaller.size, larger.size)) {
            // Hash the smaller list and probe it with the larger one.
            final N.IntKeySet set = new N.IntKeySet(Math.min(64, smaller.size));

            for (int i = 0, len = smaller.size; i < len; i++) {
                set.add(Float.floatToIntBits(smaller.elementData[i]));
            }

            for (int i = 0, len = larger.size; i < len; i++) {
                if (set.contains(Float.floatToIntBits(larger.elementData[i]))) {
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
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 1f);
     * list.disjoint(new float[] {2f});  // true
     * }</pre>
     *
     * @see #containsAny(float[])
     */
    @Override
    public boolean disjoint(final float[] b) {
        if (isEmpty() || N.isEmpty(b)) {
            return true;
        }

        return disjoint(of(b));
    }

    // When this list is smaller, count only its elements. The counts left after scanning b
    // belong to the LAST occurrences of each value because matches consume the earliest ones.
    // Filling from the end preserves encounter order without a second map of matched counts.
    private FloatList selectOccurrences(final FloatList b, final boolean keepMatches) {
        final IntList.IntCountMap remaining = new IntList.IntCountMap(Math.min(64, size));

        for (int i = 0; i < size; i++) {
            remaining.increment(Float.floatToIntBits(elementData[i]));
        }

        for (int i = 0, len = b.size; i < len; i++) {
            if (remaining.decrementIfPositive(Float.floatToIntBits(b.elementData[i])) && remaining.totalCount() == 0) {
                return keepMatches ? copy() : new FloatList();
            }
        }

        final int unmatched = (int) remaining.totalCount();

        if (unmatched == size) {
            return keepMatches ? new FloatList() : copy();
        }

        final float[] result = new float[keepMatches ? size - unmatched : unmatched];
        int write = result.length;

        for (int i = size; write > 0;) {
            if (write == i) {
                // Every element left in the prefix belongs to the result.
                System.arraycopy(elementData, 0, result, 0, i);
                break;
            }

            final float value = elementData[--i];
            final boolean isUnmatched = remaining.decrementIfPositive(Float.floatToIntBits(value));

            if (isUnmatched != keepMatches) {
                result[--write] = value;
            }
        }

        return of(result);
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 1f);
     * FloatList result = list.intersection(FloatList.of(2f, 1f));  // [1.0, 2.0]
     * }</pre>
     *
     * @see #intersection(float[])
     * @see #difference(FloatList)
     * @see #symmetricDifference(FloatList)
     * @see N#intersection(float[], float[])
     */
    @Override
    public FloatList intersection(final FloatList b) {
        if (isEmpty() || N.isEmpty(b)) {
            return new FloatList();
        }

        if (prefixMatches(b)) {
            return copy(0, Math.min(size, b.size));
        }

        if (size < b.size) {
            return selectOccurrences(b, true);
        }

        final IntList.IntCountMap bOccurrences = new IntList.IntCountMap(Math.min(64, b.size));

        for (int i = 0, len = b.size; i < len; i++) {
            bOccurrences.increment(Float.floatToIntBits(b.elementData[i]));
        }

        final FloatList c = new FloatList(N.min(9, size(), b.size()));

        for (int i = 0, len = size(); i < len; i++) {
            final float v = elementData[i];

            if (bOccurrences.decrementIfPositive(Float.floatToIntBits(v))) {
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
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 1f);
     * FloatList result = list.intersection(new float[] {2f, 1f});  // [1.0, 2.0]
     * }</pre>
     *
     * @see #intersection(FloatList)
     * @see #difference(float[])
     * @see #symmetricDifference(float[])
     * @see N#intersection(float[], float[])
     */
    @Override
    public FloatList intersection(final float[] b) {
        if (isEmpty()) {
            return new FloatList();
        }

        if (N.isEmpty(b)) {
            return new FloatList();
        }

        return intersection(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 1f);
     * FloatList result = list.difference(FloatList.of(1f));  // [2.0, 1.0]
     * }</pre>
     *
     * @see #difference(float[])
     * @see #intersection(FloatList)
     * @see #symmetricDifference(FloatList)
     * @see N#difference(float[], float[])
     */
    @Override
    public FloatList difference(final FloatList b) {
        return difference(b, false);
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 1f);
     * FloatList result = list.difference(new float[] {1f});  // [2.0, 1.0]
     * }</pre>
     *
     * @see #difference(FloatList)
     * @see #intersection(float[])
     * @see #symmetricDifference(float[])
     * @see N#difference(float[], float[])
     */
    @Override
    public FloatList difference(final float[] b) {
        if (isEmpty()) {
            return new FloatList();
        }

        if (N.isEmpty(b)) {
            return copy();
        }

        return difference(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f);
     * FloatList result = list.symmetricDifference(FloatList.of(1f, 2f, 1f));  // [1.0, 2.0]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(float[])
     * @see #intersection(FloatList)
     * @see #difference(FloatList)
     * @see N#symmetricDifference(float[], float[])
     */
    @Override
    public FloatList symmetricDifference(final FloatList b) {
        return difference(b, true);
    }

    private FloatList difference(final FloatList b, final boolean symmetric) {
        if (N.isEmpty(b)) {
            return copy();
        }

        if (isEmpty()) {
            return symmetric ? b.copy() : new FloatList();
        }

        // Right-side survivors use their earliest positions, so a longer right
        // operand with duplicates cannot simply contribute its tail.
        if ((!symmetric || size >= b.size) && prefixMatches(b)) {
            return size <= b.size ? new FloatList() : copy(b.size, size);
        }

        final boolean indexLeft = size < b.size;

        if (indexLeft && !symmetric) {
            return selectOccurrences(b, false);
        }

        // Index only keys from the smaller operand. When indexing the left, a right-side key
        // absent from the table survives unconditionally, even when it occurs more than once.
        final IntList.IntCountMap counts = new IntList.IntCountMap(Math.min(64, Math.min(size, b.size)));

        if (indexLeft) {
            for (int i = 0; i < size; i++) {
                counts.putZeroIfAbsent(Float.floatToIntBits(elementData[i]));
            }

            for (int i = 0; i < b.size; i++) {
                counts.incrementIfPresent(Float.floatToIntBits(b.elementData[i]));
            }
        } else {
            for (int i = 0; i < b.size; i++) {
                counts.increment(Float.floatToIntBits(b.elementData[i]));
            }
        }

        int first = counts.totalCount() == 0 ? size : 0;

        while (first < size && !counts.decrementIfPositive(Float.floatToIntBits(elementData[first]))) {
            first++;
        }

        // Copy an unmatched prefix in one block, or both inputs when they are disjoint.
        if (first == size) {
            if (!symmetric) {
                return copy();
            }

            final FloatList result = new FloatList(checkedCapacity((long) size + b.size));
            result.addAll(this);
            result.addAll(b);
            return result;
        }

        int remaining = b.size - 1;
        final FloatList result = new FloatList(initialDifferenceCapacity(first, b.size));
        System.arraycopy(elementData, 0, result.elementData, 0, first);
        result.size = first;
        int next = first + 1;

        while (remaining > 0 && next < size) {
            final float value = elementData[next++];

            if (counts.decrementIfPositive(Float.floatToIntBits(value))) {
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
                final float value = b.elementData[i];
                final int key = Float.floatToIntBits(value);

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
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f);
     * FloatList result = list.symmetricDifference(new float[] {1f, 2f, 1f});  // [1.0, 2.0]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(FloatList)
     * @see #intersection(float[])
     * @see #difference(float[])
     * @see N#symmetricDifference(float[], float[])
     */
    @Override
    public FloatList symmetricDifference(final float[] b) {
        if (N.isEmpty(b)) {
            return copy();
        } else if (isEmpty()) {
            return of(N.copyOfRange(b, 0, b.length));
        }

        return symmetricDifference(of(b));
    }

    /**
     * Counts the occurrences of {@code valueToFind} in this list.
     * {@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 2f, 3f, 2f);
     * list.frequency(2f);  // returns 3
     * list.frequency(1f);  // returns 1
     * list.frequency(9f);  // returns 0
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the number of occurrences, or zero if the value is absent
     */
    public int frequency(final float valueToFind) {
        if (size == 0) {
            return 0;
        }

        int occurrences = 0;

        for (int i = 0; i < size; i++) {
            if (Float.compare(elementData[i], valueToFind) == 0) {
                occurrences++;
            }
        }

        return occurrences;
    }

    /**
     * Returns the index of the first occurrence of {@code valueToFind} in this list.
     * {@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 2f);
     * list.indexOf(2f);  // returns 1 (first occurrence)
     * list.indexOf(3f);  // returns 2
     * list.indexOf(9f);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the first matching index, or {@code -1} if the value is absent
     * @see #indexOf(float, int)
     */
    public int indexOf(final float valueToFind) {
        return indexOf(valueToFind, 0);
    }

    /**
     * Searches forward for {@code valueToFind} starting at {@code fromIndex} (inclusive).
     * A negative index starts the search at zero. An index at or beyond {@code size()} gives {@code -1}.
     * {@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 2f);
     * list.indexOf(2f, 2);  // returns 3 (first 2 at or after index 2)
     * list.indexOf(2f, 0);  // returns 1
     * list.indexOf(2f, 4);  // returns -1 (fromIndex past end)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param fromIndex the starting index (inclusive)
     * @return the first matching index at or after {@code fromIndex}, or {@code -1} if no match exists
     * @see #indexOf(float)
     */
    public int indexOf(final float valueToFind, final int fromIndex) {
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
     * {@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 2f);
     * list.lastIndexOf(2f);  // returns 3 (last occurrence)
     * list.lastIndexOf(1f);  // returns 0
     * list.lastIndexOf(9f);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the last matching index, or {@code -1} if the value is absent
     * @see #lastIndexOf(float, int)
     */
    public int lastIndexOf(final float valueToFind) {
        return lastIndexOf(valueToFind, size - 1);
    }

    /**
     * Searches backward for {@code valueToFind} starting at {@code startIndexFromBack} (inclusive).
     * The starting index is measured from the beginning of the list. An index at or beyond
     * {@code size()} starts at the last element. A negative index gives {@code -1}.
     * {@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 2f);
     * list.lastIndexOf(2f, 2);   // returns 1 (last 2 at or before index 2)
     * list.lastIndexOf(2f, 3);   // returns 3
     * list.lastIndexOf(2f, -1);  // returns -1 (negative start index)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param startIndexFromBack the starting index (inclusive)
     * @return the last matching index at or before {@code startIndexFromBack}, or {@code -1} if no match exists
     * @see #lastIndexOf(float)
     */
    public int lastIndexOf(final float valueToFind, final int startIndexFromBack) {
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
     * Signed zeros follow {@link Math#min(float, float)}.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(3f, 1f, 2f);
     * list.min().getAsFloat();          // returns 1.0
     * FloatList empty = new FloatList();
     * empty.min().isPresent();          // returns false
     * }</pre>
     *
     * @return the minimum as an {@link OptionalFloat}, or an empty optional if the list is empty
     * @see #min(int, int)
     */
    public OptionalFloat min() {
        return size() == 0 ? OptionalFloat.empty() : OptionalFloat.of(N.min(elementData, 0, size));
    }

    /**
     * Returns the minimum of the range {@code [fromIndex, toIndex)}.
     * If any element in the range is {@code NaN}, the result contains {@code NaN}.
     * Signed zeros follow {@link Math#min(float, float)}.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(5f, 3f, 1f, 4f, 2f);
     * list.min(1, 4).getAsFloat();  // returns 1.0 (min of [3, 1, 4])
     * list.min(2, 2).isPresent();   // returns false (empty range)
     * list.min(0, 99);              // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the minimum as an {@link OptionalFloat}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #min()
     */
    public OptionalFloat min(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalFloat.empty() : OptionalFloat.of(N.min(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the maximum of this list.
     * If any element in the list is {@code NaN}, the result contains {@code NaN}.
     * Signed zeros follow {@link Math#max(float, float)}.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(3f, 1f, 2f);
     * list.max().getAsFloat();          // returns 3.0
     * FloatList empty = new FloatList();
     * empty.max().isPresent();          // returns false
     * }</pre>
     *
     * @return the maximum as an {@link OptionalFloat}, or an empty optional if the list is empty
     * @see #max(int, int)
     */
    public OptionalFloat max() {
        return size() == 0 ? OptionalFloat.empty() : OptionalFloat.of(N.max(elementData, 0, size));
    }

    /**
     * Returns the maximum of the range {@code [fromIndex, toIndex)}.
     * If any element in the range is {@code NaN}, the result contains {@code NaN}.
     * Signed zeros follow {@link Math#max(float, float)}.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(5f, 3f, 1f, 4f, 2f);
     * list.max(1, 4).getAsFloat();  // returns 4.0 (max of [3, 1, 4])
     * list.max(2, 2).isPresent();   // returns false (empty range)
     * list.max(0, 99);              // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the maximum as an {@link OptionalFloat}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #max()
     */
    public OptionalFloat max(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalFloat.empty() : OptionalFloat.of(N.max(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the lower median of this list.
     * For an odd number of elements this is the middle value in ascending order.
     * For an even number it is the lower of the two middle values. The list is unchanged.
     * {@link Float#compare(float, float)} places negative zero before positive zero and NaNs last.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(4f, 1f, 3f, 2f);
     * float median = list.lowerMedian().getAsFloat();  // 2.0
     * }</pre>
     *
     * @return the lower median as an {@link OptionalFloat}, or an empty optional if the list is empty
     * @see #lowerMedian(int, int)
     */
    public OptionalFloat lowerMedian() {
        return size() == 0 ? OptionalFloat.empty() : OptionalFloat.of(N.lowerMedian(elementData, 0, size));
    }

    /**
     * Returns the lower median of the range {@code [fromIndex, toIndex)}.
     * For an odd number of elements this is the middle value in ascending order.
     * For an even number it is the lower of the two middle values. The list is unchanged.
     * {@link Float#compare(float, float)} places negative zero before positive zero and NaNs last.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(4f, 3f, 1f, 2f);
     * float median = list.lowerMedian(1, 3).getAsFloat();  // 1.0
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the lower median as an {@link OptionalFloat}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #lowerMedian()
     */
    public OptionalFloat lowerMedian(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalFloat.empty() : OptionalFloat.of(N.lowerMedian(elementData, fromIndex, toIndex));
    }

    /**
     * Performs {@code action} on each element in list order until all elements have been
     * processed or the action throws. The action must not modify this list.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * float[] sum = {0f};
     * list.forEach(x -> sum[0] += x);   // sum[0] is now 6.0
     * FloatList empty = new FloatList();
     * empty.forEach(x -> sum[0] += x);  // action never invoked; sum[0] unchanged
     * }</pre>
     *
     * @param action the action to perform on each element
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @see #forEach(int, int, FloatConsumer)
     */
    public void forEach(final FloatConsumer action) throws IllegalArgumentException {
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
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
     * FloatList forward = new FloatList();
     * list.forEach(1, 3, forward::add);  // forward is [2.0, 3.0]
     * FloatList backward = new FloatList();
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
    public void forEach(final int fromIndex, final int toIndex, final FloatConsumer action) throws IndexOutOfBoundsException, IllegalArgumentException {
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
     * Returns the first element as an {@link OptionalFloat} without removing it.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.first().getAsFloat();        // returns 1.0
     * FloatList empty = new FloatList();
     * empty.first().isPresent();        // returns false
     * }</pre>
     *
     * @return the first element, or an empty optional if this list is empty
     * @see #getFirst()
     * @see #last()
     */
    public OptionalFloat first() {
        return size() == 0 ? OptionalFloat.empty() : OptionalFloat.of(elementData[0]);
    }

    /**
     * Returns the last element as an {@link OptionalFloat} without removing it.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.last().getAsFloat();         // returns 3.0
     * FloatList empty = new FloatList();
     * empty.last().isPresent();         // returns false
     * }</pre>
     *
     * @return the last element, or an empty optional if this list is empty
     * @see #getLast()
     * @see #first()
     */
    public OptionalFloat last() {
        return size() == 0 ? OptionalFloat.empty() : OptionalFloat.of(elementData[size() - 1]);
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 1f, 2f);
     * FloatList result = list.distinct(1, 4);  // [2.0, 1.0]
     * }</pre>
     */
    @Override
    public FloatList distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return of(N.distinct(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 1f);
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
     * <p>{@link Float#compare(float, float)} places negative zero before positive zero and NaNs last.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 2f);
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
     * <p>{@link Float#compare(float, float)} places negative zero before positive zero and NaNs last.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(0.0f, Float.NaN, -0.0f);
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
     * {@link Float#compare(float, float)} places negative zero before positive zero and NaNs last.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(3f, 1f, 2f);
     * list.parallelSort();              // list is now [1.0, 2.0, 3.0]
     * FloatList withNan = FloatList.of(2f, Float.NaN, 1f);
     * withNan.parallelSort();           // withNan = [1.0, 2.0, NaN]
     * }</pre>
     *
     * @see N#parallelSort(float[], int, int)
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
     * FloatList list = FloatList.of(1f, 2f, 1f);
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
     * {@link Float#compare(float, float)} places negative zero before positive zero and NaNs last.
     *
     * <p>The insertion point is the index of the first greater element in the list, or
     * {@code size()} if there is none.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 3f, 5f, 7f);  // must be sorted
     * list.binarySearch(5f);                          // returns 2
     * list.binarySearch(1f);                          // returns 0
     * list.binarySearch(4f);                          // returns -3 (not found; insertion point is 2)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return a matching index, or {@code -insertionPoint - 1} if the value is absent
     * @see #binarySearch(int, int, float)
     */
    public int binarySearch(final float valueToFind) {
        return N.binarySearch(elementData, 0, size(), valueToFind);
    }

    /**
     * Searches the range {@code [fromIndex, toIndex)} for {@code valueToFind} using binary search.
     * The range must be in ascending order as defined by {@link #sort()}. Otherwise the result
     * is undefined. If several elements match, any matching index may be returned.
     * {@link Float#compare(float, float)} places negative zero before positive zero and NaNs last.
     *
     * <p>The insertion point is the index of the first greater element in the range, or
     * {@code toIndex} if there is none. A match and the insertion point both use indices
     * in the full list.</p>
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 3f, 5f, 7f, 9f);  // must be sorted
     * list.binarySearch(1, 4, 5f);                        // returns 2 (5f found within [3, 5, 7])
     * list.binarySearch(1, 4, 6f);                        // returns -4 (insertion point 3)
     * list.binarySearch(0, 99, 5f);                       // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param valueToFind the value to search for
     * @return a matching index, or {@code -insertionPoint - 1} if the value is absent
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #binarySearch(float)
     */
    public int binarySearch(final int fromIndex, final int toIndex, final float valueToFind) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.binarySearch(elementData, fromIndex, toIndex, valueToFind);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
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
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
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
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
     * list.rotate(1);  // list is now [4.0, 1.0, 2.0, 3.0]
     * }</pre>
     *
     * @see N#rotate(float[], int)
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
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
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
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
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
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
     * list.swap(0, 3);  // list is now [4.0, 2.0, 3.0, 1.0]
     * }</pre>
     */
    @Override
    public void swap(final int i, final int j) throws IndexOutOfBoundsException {
        rangeCheck(i);
        rangeCheck(j);

        if (i != j) {
            final float tmp = elementData[i];
            elementData[i] = elementData[j];
            elementData[j] = tmp;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f);
     * FloatList result = list.copy();  // [1.0, 2.0]
     * result.set(0, 2f);  // list remains [1.0, 2.0]
     * }</pre>
     */
    @Override
    public FloatList copy() {
        return new FloatList(N.copyOfRange(elementData, 0, size));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
     * FloatList result = list.copy(1, 3);  // [2.0, 3.0]
     * }</pre>
     */
    @Override
    public FloatList copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return new FloatList(N.copyOfRange(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
     * FloatList alternate = list.copy(0, list.size(), 2);     // [1.0, 3.0]
     * FloatList reversed = list.copy(list.size(), -1, -1);  // [4.0, 3.0, 2.0, 1.0]
     * }</pre>
     *
     * @see N#copyOfRange(float[], int, int, int)
     */
    @Override
    public FloatList copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException {
        return new FloatList(N.copyOfRange(elementData, checkedTraversalStart(fromIndex, toIndex), toIndex, step));
    }

    /**
     * {@inheritDoc}
     */
    @Beta
    @Override
    public FloatList trimToSize() {
        if (elementData.length > size) {
            elementData = size == 0 ? N.EMPTY_FLOAT_ARRAY : N.copyOfRange(elementData, 0, size);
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
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
     * List<Float> values = list.boxed(1, 3);  // [2.0, 3.0]
     * }</pre>
     */
    @Override
    public List<Float> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.toList(elementData, fromIndex, toIndex);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f);
     * float[] values = list.toArray();
     * values[0] = 2f;  // list remains [1.0, 2.0]
     * }</pre>
     */
    @Override
    public float[] toArray() {
        return N.copyOfRange(elementData, 0, size);
    }

    /**
     * Returns an independent {@link DoubleList} with the elements converted to {@code double} in list order.
     * Each finite {@code float} value is exactly representable as a {@code double}.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1.5f, 2.5f);
     * DoubleList doubles = list.toDoubleList();
     * doubles.get(0);                            // returns 1.5 (as double)
     * doubles.size();                            // returns 2
     * new FloatList().toDoubleList().isEmpty();  // returns true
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
    public <C extends Collection<Float>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        checkFromToIndex(fromIndex, toIndex);
        return N.toCollection(elementData, fromIndex, toIndex, supplier);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * FloatIterator it = FloatList.of(1f, 2f).iterator();
     * float first = it.nextFloat();  // 1.0
     * }</pre>
     *
     * @return a {@link FloatIterator} that reads the elements in list order
     */
    @Override
    public FloatIterator iterator() {
        if (isEmpty()) {
            return FloatIterator.EMPTY;
        }

        return FloatIterator.of(elementData, 0, size);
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
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * double total = list.stream().sum();  // returns 6.0
     * long count = list.stream().count();  // returns 3
     * new FloatList().stream().count();    // returns 0
     * }</pre>
     *
     * @return a sequential {@link FloatStream} of the list elements
     * @see #stream(int, int)
     */
    public FloatStream stream() {
        return FloatStream.of(elementData, 0, size());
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
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f, 5f);
     * double total = list.stream(1, 4).sum();  // returns 9.0 (2 + 3 + 4)
     * long count = list.stream(0, 2).count();  // returns 2
     * list.stream(0, 99);                      // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a sequential {@link FloatStream} of the selected elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #stream()
     */
    public FloatStream stream(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return FloatStream.of(elementData, fromIndex, toIndex);
    }

    /**
     * Returns the first element without removing it. Use {@link #first()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.getFirst();             // returns 1.0
     * new FloatList().getFirst();  // throws NoSuchElementException
     * }</pre>
     *
     * @return the first element
     * @throws NoSuchElementException if this list is empty
     * @see #getLast()
     * @see #removeFirst()
     */
    public float getFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[0];
    }

    /**
     * Returns the last element without removing it. Use {@link #last()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.getLast();             // returns 3.0
     * new FloatList().getLast();  // throws NoSuchElementException
     * }</pre>
     *
     * @return the last element
     * @throws NoSuchElementException if this list is empty
     * @see #getFirst()
     * @see #removeLast()
     */
    public float getLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[size - 1];
    }

    /**
     * Inserts an element at the beginning of this list, shifting all existing elements
     * one position to the right. This takes linear time.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(2f, 3f);
     * list.addFirst(1f);                // list is now [1.0, 2.0, 3.0]
     * FloatList empty = new FloatList();
     * empty.addFirst(5f);               // empty = [5.0]
     * }</pre>
     *
     * @param e the element to insert
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, float)
     * @see #addLast(float)
     */
    public void addFirst(final float e) throws OutOfMemoryError {
        add(0, e);
    }

    /**
     * Appends an element to this list in amortized constant time.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f);
     * list.addLast(3f);                 // list is now [1.0, 2.0, 3.0]
     * FloatList empty = new FloatList();
     * empty.addLast(5f);                // empty = [5.0]
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(float)
     * @see #addFirst(float)
     */
    public void addLast(final float e) throws OutOfMemoryError {
        add(e);
    }

    /**
     * Removes and returns the first element, shifting all remaining elements
     * one position to the left. This takes linear time.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.removeFirst();             // returns 1.0, list is now [2.0, 3.0]
     * new FloatList().removeFirst();  // throws NoSuchElementException
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeLast()
     * @see #getFirst()
     */
    public float removeFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return removeAt(0);
    }

    /**
     * Removes and returns the last element in constant time.
     *
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.removeLast();             // returns 3.0, list is now [1.0, 2.0]
     * new FloatList().removeLast();  // throws NoSuchElementException
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeFirst()
     * @see #getLast()
     */
    public float removeLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        final float oldValue = elementData[--size];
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
     * Returns {@code true} if {@code obj} is a {@code FloatList} with the same size and equal
     * elements at every corresponding index.
     * {@link Float#compare(float, float)} treats all NaNs as equal and distinguishes the two signed zeros.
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

        if (obj instanceof FloatList other) {
            return size == other.size && N.equals(elementData, 0, other.elementData, 0, size);
        }

        return false;
    }

    /**
     * Returns the elements in list order, enclosed in square brackets and separated
     * by a comma and a space. An empty list is represented by {@code []}.
     *
     * <pre>{@code
     * FloatList.of(1f, 2f, 1f).toString();  // "[1.0, 2.0, 1.0]"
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
            elementData = new float[Math.max(DEFAULT_CAPACITY, minCapacity)];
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

        if (!(a instanceof float[] array) || sz < 0 || sz > array.length) {
            throw new InvalidObjectException(
                    "Invalid serialized FloatList: size=" + sz + ", elementData=" + (a == null ? "null" : a.getClass().getSimpleName()));
        }

        elementData = array.length == 0 ? N.EMPTY_FLOAT_ARRAY : array;
        size = sz;
    }
}
