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
import com.landawn.abacus.util.u.OptionalShort;
import com.landawn.abacus.util.function.ShortConsumer;
import com.landawn.abacus.util.function.ShortPredicate;
import com.landawn.abacus.util.function.ShortUnaryOperator;
import com.landawn.abacus.util.stream.ShortStream;

/**
 * A resizable array of primitive {@code short} values. Indexed reads and writes
 * take constant time. Appending takes amortized constant time, and inserting or
 * removing an element shifts the following elements.
 *
 * <p>{@link #of(short...)} and the array constructors share storage with the input
 * until the list replaces its backing array. Use {@link #copyOf(short[])} for
 * independent storage. {@link #toArray()} and serialization include only the first
 * {@link #size()} elements, excluding unused capacity.</p>
 *
 * <p>Use {@link #toIntList()} for a wider copy of the samples, or
 * {@link ShortStream#asIntStream()} to widen values during traversal.
 * Arithmetic on two {@code short} operands produces an {@code int}.</p>
 *
 * <pre>{@code
 * ShortList samples = ShortList.of(Short.MIN_VALUE, (short) 0, Short.MAX_VALUE);
 * int span = samples.getLast() - samples.getFirst();  // 65535
 * samples.replaceAll(value -> (short) (value / 2));   // [-16384, 0, 16383]
 * }</pre>
 *
 * <p>{@link #containsAll(ShortList)} ignores duplicate counts.
 * {@link #intersection(ShortList)}, {@link #difference(ShortList)} and
 * {@link #symmetricDifference(ShortList)} match occurrences one for one.</p>
 *
 * <p>This class is unsynchronized. Do not modify the list or a shared array while an
 * iterator or stream is reading it. Iterators do not detect concurrent modifications.</p>
 *
 * @see PrimitiveList
 * @see ShortIterator
 * @see ShortStream
 * @see IntList
 * @see ByteList
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see java.util.List
 * @see java.util.RandomAccess
 * @see java.io.Serializable
 */
public final class ShortList extends PrimitiveList<Short, short[], ShortList> {

    @Serial
    private static final long serialVersionUID = 25682021483156507L;

    /** The number of distinct short values; used to map a non-negative random int to the full short range. */
    static final int BOUND = Short.MAX_VALUE - Short.MIN_VALUE + 1;

    /**
     * Use a membership bitmap of up to 8 KiB when the set side exceeds this threshold or
     * the probed side exceeds four times the threshold. Smaller operands use a direct
     * scan or an unboxed integer set.
     */
    private static final int BIT_SET_THRESHOLD = 64;

    /**
     * The array buffer into which the elements of the ShortList are stored.
     */
    private short[] elementData = N.EMPTY_SHORT_ARRAY;

    /**
     * The size of the ShortList (the number of elements it contains).
     */
    private int size = 0;

    /**
     * Constructs an empty list with zero initial capacity. The backing array grows as needed.
     *
     * <pre>{@code
     * ShortList list = new ShortList();
     * list.size();     // returns 0
     * list.isEmpty();  // returns true
     * list.add((short) 7);
     * list.size();      // returns 1
     * }</pre>
     */
    public ShortList() {
    }

    /**
     * Constructs an empty list with the specified initial capacity.
     * Reserving space in advance can reduce the number of array allocations.
     *
     * <pre>{@code
     * ShortList list = new ShortList(100);
     * list.size();        // returns 0 (capacity does not affect size)
     * list.isEmpty();     // returns true
     * new ShortList(0);   // returns an empty list backed by a shared empty array
     * new ShortList(-1);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param initialCapacity the number of elements the list can hold before it needs to grow
     * @throws IllegalArgumentException if {@code initialCapacity} is negative
     * @throws OutOfMemoryError if the backing array cannot be allocated
     */
    public ShortList(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        elementData = initialCapacity == 0 ? N.EMPTY_SHORT_ARRAY : new short[initialCapacity];
    }

    /**
     * Constructs a list backed by {@code a} without copying it. The initial size is {@code a.length}.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(short[])} for an independent copy.
     *
     * <pre>{@code
     * short[] a = { (short) 1, (short) 2, (short) 3 };
     * ShortList list = new ShortList(a);
     * list.size();          // returns 3
     * list.set(0, (short) 9);
     * short first = a[0];             // 9 (backing array is shared, not copied)
     * new ShortList((short[]) null);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param a the backing array
     * @throws IllegalArgumentException if {@code a} is {@code null}
     */
    public ShortList(final short[] a) throws IllegalArgumentException {
        this(N.checkArgNotNull(a, cs.a), a.length);
    }

    /**
     * Constructs a list backed by {@code a} without copying it. Only the first {@code size}
     * elements belong to the list. The remaining positions are available for future additions.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(short[])} for an independent copy.
     *
     * <pre>{@code
     * short[] a = { (short) 1, (short) 2, (short) 3, (short) 4 };
     * ShortList list = new ShortList(a, 2);
     * list.size();          // returns 2
     * list.toArray();       // returns [1, 2] (only first 2 elements)
     * new ShortList(a, 5);  // throws IndexOutOfBoundsException (5 > a.length)
     * }</pre>
     *
     * @param a the backing array
     * @param size the initial number of elements
     * @throws IllegalArgumentException if {@code a} is {@code null} or {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size > a.length}
     */
    public ShortList(final short[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);
        N.checkFromIndexSize(0, size, a.length);

        elementData = a;
        this.size = size;
    }

    /**
     * Returns a list backed by the supplied array without copying it.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(short[])} for an independent copy.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * list.size();                   // returns 3
     * ShortList.of().size();         // returns 0 (no arguments -> empty list)
     * ShortList.of((short[]) null);  // returns an empty list (null is treated as empty)
     * }</pre>
     *
     * @param a the elements, or {@code null} for an empty list
     * @return a new list containing the supplied elements in order
     * @see #of(short[], int)
     */
    public static ShortList of(final short... a) {
        return new ShortList(N.nullToEmpty(a));
    }

    /**
     * Returns a list backed by the supplied array, with the first {@code size} elements in the list.
     * A {@code null} array has length zero for this operation.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(short[])} for an independent copy.
     *
     * <pre>{@code
     * short[] a = { (short) 1, (short) 2, (short) 3, (short) 4 };
     * ShortList list = ShortList.of(a, 3);
     * list.toArray();             // returns [1, 2, 3] (only first 3 elements)
     * ShortList.of(a, 0).size();  // returns 0
     * ShortList.of(a, 5);         // throws IndexOutOfBoundsException (5 > a.length)
     * }</pre>
     *
     * @param a the backing array, or {@code null} for an empty array
     * @param size the initial number of elements
     * @return a new list containing the first {@code size} elements
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} exceeds the length of the array
     * @see #of(short...)
     */
    public static ShortList of(final short[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        return new ShortList(N.nullToEmpty(a), size);
    }

    /**
     * Returns an independent copy of the array elements in their original order.
     * Use {@link #of(short...)} to share storage with the array.
     *
     * <pre>{@code
     * short[] a = { (short) 1, (short) 2, (short) 3 };
     * ShortList list = ShortList.copyOf(a);
     * list.set(0, (short) 9);
     * short first = a[0];             // 1 (defensive copy; original is unaffected)
     * ShortList.copyOf(null).size();  // returns 0
     * }</pre>
     *
     * @param a the array to copy, or {@code null} for an empty list
     * @return a new list containing the copied elements
     * @see #copyOf(short[], int, int)
     */
    public static ShortList copyOf(final short[] a) {
        return of(N.clone(a));
    }

    /**
     * Returns an independent copy of the elements in {@code a} from {@code fromIndex}
     * (inclusive) to {@code toIndex} (exclusive). This overload requires a non-null array.
     *
     * <pre>{@code
     * short[] a = { (short) 1, (short) 2, (short) 3, (short) 4, (short) 5 };
     * ShortList list = ShortList.copyOf(a, 1, 4);
     * list.toArray();                    // returns [2, 3, 4]
     * ShortList.copyOf(a, 2, 2).size();  // returns 0 (empty range)
     * ShortList.copyOf(a, 0, 6);         // throws IndexOutOfBoundsException (6 > a.length)
     * }</pre>
     *
     * @param a the array to copy from
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a new list containing the selected elements in order
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > a.length}
     * @see #copyOf(short[])
     */
    public static ShortList copyOf(final short[] a, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);

        return of(N.copyOfRange(a, fromIndex, toIndex));
    }

    /**
     * Returns consecutive values from {@code startInclusive} to {@code endExclusive}
     * (exclusive) in steps of one. The result is empty if {@code startInclusive >= endExclusive}.
     *
     * <pre>{@code
     * ShortList.range((short) 1, (short) 5).toArray();  // returns [1, 2, 3, 4]
     * ShortList.range((short) 0, (short) 1).toArray();  // returns [0]
     * ShortList.range((short) 5, (short) 5).size();     // returns 0 (start == end)
     * ShortList.range((short) 5, (short) 1).size();     // returns 0 (start > end)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the end value (exclusive)
     * @return a new list containing the values in the sequence
     * @see #rangeClosed(short, short)
     */
    public static ShortList range(final short startInclusive, final short endExclusive) {
        return of(Array.range(startInclusive, endExclusive));
    }

    /**
     * Returns a sequence starting at {@code startInclusive} and advancing by {@code by}.
     * The sequence stops before reaching or crossing {@code endExclusive}. Equal endpoints
     * or a step pointing away from the endpoint give an empty list.
     *
     * <pre>{@code
     * ShortList.range((short) 0, (short) 10, (short) 2).toArray();   // returns [0, 2, 4, 6, 8]
     * ShortList.range((short) 10, (short) 0, (short) -3).toArray();  // returns [10, 7, 4, 1]
     * ShortList.range((short) 5, (short) 5, (short) 1).size();       // returns 0 (start == end)
     * ShortList.range((short) 0, (short) 5, (short) 0);              // throws IllegalArgumentException (by == 0)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the end value (exclusive)
     * @param by the signed, nonzero step between successive values
     * @return a new list containing the values in the sequence
     * @throws IllegalArgumentException if {@code by} is zero
     * @see #rangeClosed(short, short, short)
     */
    public static ShortList range(final short startInclusive, final short endExclusive, final short by) throws IllegalArgumentException {
        return of(Array.range(startInclusive, endExclusive, by));
    }

    /**
     * Returns consecutive values from {@code startInclusive} to {@code endInclusive}
     * (both inclusive) in steps of one. The result is empty if {@code startInclusive > endInclusive}.
     *
     * <pre>{@code
     * ShortList.rangeClosed((short) 1, (short) 5).toArray();  // returns [1, 2, 3, 4, 5]
     * ShortList.rangeClosed((short) 3, (short) 3).toArray();  // returns [3] (single element)
     * ShortList.rangeClosed((short) 5, (short) 1).size();     // returns 0 (start > end)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the end value (inclusive)
     * @return a new list containing the values in the sequence
     * @see #range(short, short)
     */
    public static ShortList rangeClosed(final short startInclusive, final short endInclusive) {
        return of(Array.rangeClosed(startInclusive, endInclusive));
    }

    /**
     * Returns a sequence starting at {@code startInclusive} and advancing by {@code by}.
     * The sequence includes {@code endInclusive} only if a step lands on it. Equal endpoints
     * produce a single element. A step pointing away from a different endpoint gives an empty list.
     *
     * <pre>{@code
     * ShortList.rangeClosed((short) 0, (short) 10, (short) 2).toArray();   // returns [0, 2, 4, 6, 8, 10]
     * ShortList.rangeClosed((short) 10, (short) 0, (short) -5).toArray();  // returns [10, 5, 0]
     * ShortList.rangeClosed((short) 3, (short) 3, (short) 1).toArray();    // returns [3] (single element)
     * ShortList.rangeClosed((short) 0, (short) 5, (short) 0);              // throws IllegalArgumentException (by == 0)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the end value (inclusive)
     * @param by the signed, nonzero step between successive values
     * @return a new list containing the values in the sequence
     * @throws IllegalArgumentException if {@code by} is zero
     * @see #range(short, short, short)
     */
    public static ShortList rangeClosed(final short startInclusive, final short endInclusive, final short by) throws IllegalArgumentException {
        return of(Array.rangeClosed(startInclusive, endInclusive, by));
    }

    /**
     * Returns a new list containing {@code length} copies of {@code element}.
     *
     * <pre>{@code
     * ShortList.repeat((short) 7, 3).toArray();  // returns [7, 7, 7]
     * ShortList.repeat((short) 0, 0).size();     // returns 0 (empty list)
     * ShortList.repeat((short) 5, -1);           // throws IllegalArgumentException (length < 0)
     * }</pre>
     *
     * @param element the value to repeat
     * @param length the number of copies
     * @return a list of the requested length, empty if {@code length} is zero
     * @throws IllegalArgumentException if {@code length} is negative
     */
    public static ShortList repeat(final short element, final int length) throws IllegalArgumentException {
        return of(Array.repeat(element, length));
    }

    /**
     * Returns a list of random {@code short} values from {@link Short#MIN_VALUE} through {@link Short#MAX_VALUE}.
     *
     * <p>Random values come from {@link ThreadLocalRandom#current()}. For applications
     * that require unpredictable values, use {@link java.security.SecureRandom}.</p>
     *
     * <pre>{@code
     * ShortList list = ShortList.random(5);
     * list.size();                 // returns 5 (each element is a random short)
     * ShortList.random(0).size();  // returns 0 (empty list)
     * ShortList.random(-1);        // throws NegativeArraySizeException (length < 0)
     * }</pre>
     *
     * @param length the number of values to generate
     * @return a new list of {@code length} random values
     * @throws NegativeArraySizeException if {@code length} is negative
     */
    public static ShortList random(final int length) throws NegativeArraySizeException {
        if (length == 0) {
            return new ShortList();
        }

        final short[] a = new short[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();

        for (int i = 0; i < length; i++) {
            a[i] = (short) (random.nextInt(BOUND) + Short.MIN_VALUE);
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
    public short[] internalArray() {
        return elementData;
    }

    /**
     * Returns the element at {@code index}.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * list.get(0);   // returns 10
     * list.get(2);   // returns 30
     * list.get(3);   // throws IndexOutOfBoundsException (index >= size)
     * list.get(-1);  // throws IndexOutOfBoundsException (index < 0)
     * }</pre>
     *
     * @param index the index of the element to read
     * @return the element at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public short get(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        return elementData[index];
    }

    /**
     * Replaces the element at {@code index} and returns its previous value.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * short old = list.set(1, (short) 99);  // returns 20 (the previous value)
     * list.get(1);                          // returns 99 (list is now [10, 99, 30])
     * list.set(3, (short) 5);               // throws IndexOutOfBoundsException (index >= size)
     * }</pre>
     *
     * @param index the index of the element to replace
     * @param e the new value
     * @return the previous value at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public short set(final int index, final short e) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final short oldValue = elementData[index];

        elementData[index] = e;

        return oldValue;
    }

    /**
     * Appends an element to this list in amortized constant time.
     * If the backing array is full, the list copies its elements into a larger array.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2);
     * list.add((short) 3);  // list is now [1, 2, 3]
     * list.add((short) 4);  // list is now [1, 2, 3, 4]
     * list.size();          // returns 4
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, short)
     */
    public void add(final short e) throws OutOfMemoryError {
        ensureCapacity(size + 1);

        elementData[size++] = e;
    }

    /**
     * Inserts an element at {@code index}, shifting subsequent elements one position to the right.
     * An index of {@code size()} appends the element.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * list.add(1, (short) 9);  // list is now [1, 9, 2, 3]
     * list.add(0, (short) 7);  // list is now [7, 1, 9, 2, 3] (inserted at the front)
     * list.add(5, (short) 5);  // list is now [7, 1, 9, 2, 3, 5] (appended at the end)
     * list.add(7, (short) 0);  // throws IndexOutOfBoundsException (index > size)
     * }</pre>
     *
     * @param index the insertion index, from zero through {@code size()}
     * @param e the element to insert
     * @throws IndexOutOfBoundsException if {@code index < 0 || index > size()}
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(short)
     */
    public void add(final int index, final short e) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * ShortList list = ShortList.of((short) 1, (short) 2);
     * list.addAll(ShortList.of((short) 2, (short) 1));  // list is now [1, 2, 2, 1]
     * }</pre>
     */
    @Override
    public boolean addAll(final ShortList c) throws OutOfMemoryError {
        return addAll(size, c);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2);
     * list.addAll(1, ShortList.of((short) 2, (short) 1));  // list is now [1, 2, 1, 2]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final ShortList c) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * ShortList list = ShortList.of((short) 1, (short) 2);
     * list.addAll(new short[] {2, 1});  // list is now [1, 2, 2, 1]
     * }</pre>
     */
    @Override
    public boolean addAll(final short[] a) throws OutOfMemoryError {
        return addAll(size, a);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2);
     * list.addAll(1, new short[] {2, 1});  // list is now [1, 2, 1, 2]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final short[] a) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 2, (short) 3);
     * list.remove((short) 2);  // returns true; list is now [1, 2, 3] (only first occurrence removed)
     * list.remove((short) 9);  // returns false; list is unchanged
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if an occurrence was removed, {@code false} otherwise
     * @see #removeAllOccurrences(short)
     */
    public boolean remove(final short e) {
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 2, (short) 3, (short) 2);
     * list.removeAllOccurrences((short) 2);  // returns true; list is now [1, 3]
     * list.removeAllOccurrences((short) 9);  // returns false; list is unchanged
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if any occurrences were removed, {@code false} otherwise
     * @see #remove(short)
     */
    public boolean removeAllOccurrences(final short e) {
        int w = indexOf(e);

        if (w < 0) {
            return false;
        }

        for (int i = w + 1; i < size; i++) {
            if (elementData[i] != e) {
                elementData[w++] = elementData[i];
            }
        }

        N.fill(elementData, w, size, (short) 0);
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

        elementData[--size] = 0; // Keep unused backing-array slots in their default state.
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 1);
     * list.removeAll(ShortList.of((short) 1));  // list is now [2]
     * }</pre>
     *
     * @see #difference(ShortList)
     * @see #retainAll(ShortList)
     */
    @Override
    public boolean removeAll(final ShortList c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return batchRemove(c, false) > 0;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 1);
     * list.removeAll(new short[] {1});  // list is now [2]
     * }</pre>
     *
     * @see #difference(short[])
     * @see #retainAll(short[])
     */
    @Override
    public boolean removeAll(final short[] a) {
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
     * ShortList list = ShortList.of((short) 1, (short) -2, (short) 3, (short) -4, (short) 5);
     * list.removeIf(s -> s < 0);   // Removes negative values
     * // list now contains: [1, 3, 5]
     * }</pre>
     *
     * @param p the predicate that selects elements to remove
     * @return {@code true} if any elements were removed, {@code false} otherwise
     * @throws IllegalArgumentException if {@code p} is {@code null}
     * @see #replaceIf(ShortPredicate, short)
     */
    public boolean removeIf(final ShortPredicate p) throws IllegalArgumentException {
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

        N.fill(elementData, w, size, (short) 0);
        size = w;

        return true;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 2, (short) 1, (short) 2, (short) 1);
     * list.removeDuplicates();  // list is now [2, 1]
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
                if (elementData[i] != elementData[idx]) {
                    elementData[++idx] = elementData[i];
                }
            }

        } else if (size <= BIT_SET_THRESHOLD) {
            // At most BIT_SET_THRESHOLD elements: scanning the kept prefix [0, idx] is cheaper than boxing every
            // element into a hash set, and allocates nothing. The first occurrence of each value is kept, in order.
            for (int i = 1; i < size; i++) {
                final short e = elementData[i];
                int j = 0;

                while (j <= idx && elementData[j] != e) {
                    j++;
                }

                if (j > idx) {
                    elementData[++idx] = e;
                }
            }
        } else {
            // Use the smaller mask only when every original key fits the same window.
            final Bits16 seen = new Bits16(elementData, 0, size);
            seen.add(elementData[0]);

            for (int i = 1; i < size; i++) {
                if (seen.add(elementData[i])) {
                    elementData[++idx] = elementData[i];

                    if (idx == seen.capacity() - 1) {
                        break;
                    }
                }
            }
        }

        if (idx == size - 1) {
            return false;
        } else {
            N.fill(elementData, idx + 1, size, (short) 0);

            size = idx + 1;
            return true;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 1);
     * list.retainAll(ShortList.of((short) 1));  // list is now [1, 1]
     * }</pre>
     *
     * @see #intersection(ShortList)
     * @see #removeAll(ShortList)
     */
    @Override
    public boolean retainAll(final ShortList c) {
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 1);
     * list.retainAll(new short[] {1});  // list is now [1, 1]
     * }</pre>
     *
     * @see #intersection(short[])
     * @see #removeAll(short[])
     */
    @Override
    public boolean retainAll(final short[] a) {
        if (N.isEmpty(a)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return retainAll(ShortList.of(a));
    }

    // Check whether the shorter list is a prefix of the longer one. Two views of
    // the same array always qualify because both start at index zero.
    private boolean prefixMatches(final ShortList other) {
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
    private int batchRemove(final ShortList c, final boolean complement) {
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

        final short[] elementData = this.elementData;//NOSONAR

        int w = 0;

        // Compaction must not change membership when another list wraps the same array.
        if (elementData == c.elementData || needToSet(size(), c.size())) {
            // Every element of this list is probed, so the bit set also pays off for a small c once this list is large.
            if (c.size() > BIT_SET_THRESHOLD || size > 4 * BIT_SET_THRESHOLD) {
                // Built completely before compaction starts, like the hash set below.
                final Bits16 bits = c.presenceBits(this);

                for (int i = 0; i < size; i++) {
                    if (bits.contains(elementData[i]) == complement) {
                        elementData[w++] = elementData[i];
                    }
                }
            } else {
                final N.IntKeySet set = new N.IntKeySet(c.size());

                for (int i = 0, len = c.size(); i < len; i++) {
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
            N.fill(elementData, w, size, (short) 0);

            size = w;
        }

        return numRemoved;
    }

    /**
     * Removes and returns the element at {@code index}, shifting subsequent elements
     * one position to the left. Use {@link #remove(short)} to remove an element by value.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * short removed = list.removeAt(1);  // returns 20; list is now [10, 30]
     * list.removeAt(0);                  // returns 10; list is now [30]
     * list.removeAt(5);                  // throws IndexOutOfBoundsException (index >= size)
     * }</pre>
     *
     * @param index the index of the element to remove
     * @return the removed element
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     * @see #removeAllAt(int...)
     */
    public short removeAt(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final short oldValue = elementData[index];

        fastRemove(index);

        return oldValue;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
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
        N.fill(elementData, newSize, size, (short) 0);
        size = newSize;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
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

        N.fill(elementData, newSize, size, (short) 0);

        this.size = newSize;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
     * list.replaceRange(1, 3, ShortList.of((short) 1));  // list is now [1, 1, 4]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final ShortList replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
     * list.replaceRange(1, 3, new short[] {1});  // list is now [1, 1, 4]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final short[] replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
        if (N.isEmpty(replacement)) {
            removeRange(fromIndex, toIndex);
            return;
        }

        checkFromToIndex(fromIndex, toIndex);
        replaceRangeInternal(fromIndex, toIndex, replacement, replacement.length);
    }

    private void replaceRangeInternal(final int fromIndex, final int toIndex, final short[] replacement, final int replacementSize) {
        final int newSize = checkedCapacity((long) size - (toIndex - fromIndex) + replacementSize);
        final short[] dest = newSize > elementData.length ? new short[calNewCapacity(newSize, elementData.length)] : elementData;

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
            N.fill(dest, newSize, size, (short) 0);
        }

        elementData = dest;
        size = newSize;
    }

    /**
     * Replaces every occurrence of {@code oldVal} with {@code newVal}.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 1, (short) 3);
     * int count = list.replaceAll((short) 1, (short) 9);  // returns 2; list is now [9, 2, 9, 3]
     * list.replaceAll((short) 7, (short) 0);              // returns 0; list is unchanged
     * }</pre>
     *
     * @param oldVal the value to find
     * @param newVal the replacement value
     * @return the number of matches, even if the old and new values compare equal
     * @see #replaceIf(ShortPredicate, short)
     */
    public int replaceAll(final short oldVal, final short newVal) {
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * list.replaceAll(e -> (short) (e * 2));  // list is now [2, 4, 6]
     * list.replaceAll(e -> (short) (e + 1));  // list is now [3, 5, 7]
     * }</pre>
     *
     * @param operator the function applied to each element
     * @throws IllegalArgumentException if {@code operator} is {@code null}
     */
    public void replaceAll(final ShortUnaryOperator operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        for (int i = 0, len = size(); i < len; i++) {
            elementData[i] = operator.applyAsShort(elementData[i]);
        }
    }

    /**
     * Replaces each element that satisfies {@code predicate} with {@code newValue}.
     * Elements are tested and replaced in list order. If the predicate throws, earlier
     * replacements remain in the list.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) -2, (short) 3, (short) -4);
     * boolean changed = list.replaceIf(e -> e < 0, (short) 0);  // returns true; list is now [1, 0, 3, 0]
     * list.replaceIf(e -> e > 100, (short) 0);                  // returns false; list is unchanged
     * }</pre>
     *
     * @param predicate the predicate that selects elements to replace
     * @param newValue the replacement value
     * @return {@code true} if any element matched, even if its value was already {@code newValue},
     *         {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see #removeIf(ShortPredicate)
     * @see #replaceAll(short, short)
     */
    public boolean replaceIf(final ShortPredicate predicate, final short newValue) throws IllegalArgumentException {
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * list.fill((short) 0);  // list is now [0, 0, 0]
     * list.size();           // returns 3 (size is unchanged)
     * }</pre>
     *
     * @param value the value to store
     * @see #fill(int, int, short)
     */
    public void fill(final short value) {
        fill(0, size(), value);
    }

    /**
     * Replaces every element in {@code [fromIndex, toIndex)} with {@code value}.
     * Elements outside the range are unchanged.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5);
     * list.fill(1, 4, (short) 0);  // list is now [1, 0, 0, 0, 5]
     * list.fill(0, 0, (short) 9);  // empty range; list is unchanged
     * list.fill(0, 6, (short) 7);  // throws IndexOutOfBoundsException (toIndex > size())
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param value the value to store
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #fill(short)
     */
    public void fill(final int fromIndex, final int toIndex, final short value) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        N.fill(elementData, fromIndex, toIndex, value);
    }

    /**
     * Returns {@code true} if this list contains {@code valueToFind}.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * list.contains((short) 2);             // returns true
     * list.contains((short) 9);             // returns false
     * new ShortList().contains((short) 1);  // returns false (empty list)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return {@code true} if the value occurs at least once, {@code false} otherwise
     * @see #indexOf(short)
     */
    public boolean contains(final short valueToFind) {
        return indexOf(valueToFind) >= 0;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 1);
     * list.containsAny(ShortList.of((short) 2, (short) 1));  // true
     * }</pre>
     *
     * @see #disjoint(ShortList)
     */
    @Override
    public boolean containsAny(final ShortList c) {
        return !disjoint(c);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 1);
     * list.containsAny(new short[] {2, 1});  // true
     * }</pre>
     *
     * @see #disjoint(short[])
     */
    @Override
    public boolean containsAny(final short[] a) {
        return !disjoint(a);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2);
     * list.containsAll(ShortList.of((short) 1, (short) 1));  // true
     * }</pre>
     *
     * @see #containsAny(ShortList)
     */
    @Override
    public boolean containsAll(final ShortList c) {
        if (N.isEmpty(c) || (size >= c.size && prefixMatches(c))) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        if (needToSet(size(), c.size())) {
            // Match batchRemove/disjoint and CharList.containsAll: also use the unboxed presence bit set when the probed side is large.
            if (size > BIT_SET_THRESHOLD || c.size() > 4 * BIT_SET_THRESHOLD) {
                final Bits16 bits = presenceBits(c);

                for (int i = 0, len = c.size(); i < len; i++) {
                    if (!bits.contains(c.elementData[i])) {
                        return false;
                    }
                }
            } else {
                final N.IntKeySet set = new N.IntKeySet(size);

                for (int i = 0; i < size; i++) {
                    set.add(elementData[i]);
                }

                for (int i = 0, len = c.size(); i < len; i++) {
                    if (!set.contains(c.elementData[i])) {
                        return false;
                    }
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
     * ShortList list = ShortList.of((short) 1, (short) 2);
     * list.containsAll(new short[] {1, 1});  // true
     * }</pre>
     *
     * @see #containsAny(short[])
     */
    @Override
    public boolean containsAll(final short[] a) {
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
     * ShortList list = ShortList.of((short) 1, (short) 1);
     * list.disjoint(ShortList.of((short) 2));  // true
     * }</pre>
     *
     * @see #containsAny(ShortList)
     */
    @Override
    public boolean disjoint(final ShortList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return true;
        }

        if (elementData[0] == c.elementData[0]) {
            return false;
        }

        final ShortList smaller = size <= c.size() ? this : c;
        final ShortList larger = smaller == this ? c : this;

        if (needToSet(smaller.size, larger.size)) {
            // The table side alone used to decide this, which sent "large list vs 4..64-element list" to the
            // IntKeySet hash-set path below for every element of the large list. Like removeAll/retainAll, also take the
            // primitive bit set once the probed side is large; the result is the same on either path.
            if (smaller.size > BIT_SET_THRESHOLD || larger.size > 4 * BIT_SET_THRESHOLD) {
                final Bits16 bits = smaller.presenceBits(larger);

                for (int i = 0, len = larger.size; i < len; i++) {
                    if (bits.contains(larger.elementData[i])) {
                        return false;
                    }
                }
            } else {
                final N.IntKeySet set = new N.IntKeySet(smaller.size);

                for (int i = 0, len = smaller.size; i < len; i++) {
                    set.add(smaller.elementData[i]);
                }

                for (int i = 0, len = larger.size; i < len; i++) {
                    if (set.contains(larger.elementData[i])) {
                        return false;
                    }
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
     * ShortList list = ShortList.of((short) 1, (short) 1);
     * list.disjoint(new short[] {2});  // true
     * }</pre>
     *
     * @see #containsAny(short[])
     */
    @Override
    public boolean disjoint(final short[] b) {
        if (isEmpty() || N.isEmpty(b)) {
            return true;
        }

        return disjoint(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 1);
     * ShortList result = list.intersection(ShortList.of((short) 2, (short) 1));  // [1, 2]
     * }</pre>
     *
     * @see #intersection(short[])
     * @see #difference(ShortList)
     * @see #symmetricDifference(ShortList)
     * @see N#intersection(short[], short[])
     */
    @Override
    public ShortList intersection(final ShortList b) {
        if (isEmpty() || N.isEmpty(b)) {
            return new ShortList();
        }

        if (prefixMatches(b)) {
            return copy(0, Math.min(size, b.size));
        }

        if (size < b.size / 4) {
            return selectOccurrences(b, true);
        }

        final Counts16 counts = b.countOccurrences(0, b.size, size);
        int remaining = b.size;
        final ShortList result = new ShortList(N.min(9, size, b.size));

        for (int i = 0; i < size; i++) {
            if (counts.take(elementData[i])) {
                result.add(elementData[i]);

                if (--remaining == 0) {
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 1);
     * ShortList result = list.intersection(new short[] {2, 1});  // [1, 2]
     * }</pre>
     *
     * @see #intersection(ShortList)
     * @see #difference(short[])
     * @see #symmetricDifference(short[])
     * @see N#intersection(short[], short[])
     */
    @Override
    public ShortList intersection(final short[] b) {
        if (isEmpty()) {
            return new ShortList();
        }

        if (N.isEmpty(b)) {
            return new ShortList();
        }

        return intersection(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 1);
     * ShortList result = list.difference(ShortList.of((short) 1));  // [2, 1]
     * }</pre>
     *
     * @see #difference(short[])
     * @see #intersection(ShortList)
     * @see #symmetricDifference(ShortList)
     * @see N#difference(short[], short[])
     */
    @Override
    public ShortList difference(final ShortList b) {
        return difference(b, false);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 1);
     * ShortList result = list.difference(new short[] {1});  // [2, 1]
     * }</pre>
     *
     * @see #difference(ShortList)
     * @see #intersection(short[])
     * @see #symmetricDifference(short[])
     * @see N#difference(short[], short[])
     */
    @Override
    public ShortList difference(final short[] b) {
        if (isEmpty()) {
            return new ShortList();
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
     * ShortList list = ShortList.of((short) 1);
     * ShortList result = list.symmetricDifference(ShortList.of((short) 1, (short) 2, (short) 1));  // [1, 2]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(short[])
     * @see #intersection(ShortList)
     * @see #difference(ShortList)
     * @see N#symmetricDifference(short[], short[])
     */
    @Override
    public ShortList symmetricDifference(final ShortList b) {
        return difference(b, true);
    }

    private ShortList difference(final ShortList b, final boolean symmetric) {
        if (N.isEmpty(b)) {
            return copy();
        }

        if (isEmpty()) {
            return symmetric ? b.copy() : new ShortList();
        }

        // On the right, unmatched copies come from the earliest positions, so a
        // longer right operand with duplicates cannot simply contribute its tail.
        if ((!symmetric || size >= b.size) && prefixMatches(b)) {
            return size <= b.size ? new ShortList() : copy(b.size, size);
        }

        if (!symmetric && size < b.size / 4) {
            return selectOccurrences(b, false);
        }

        final Counts16 counts = b.countOccurrences(0, b.size, size);
        int first = 0;

        while (first < size && !counts.take(elementData[first])) {
            first++;
        }

        // A disjoint pair can be copied in bulk, with no speculative result growth.
        if (first == size) {
            if (!symmetric) {
                return copy();
            }

            final ShortList result = new ShortList(checkedCapacity((long) size + b.size));
            result.addAll(this);
            result.addAll(b);
            return result;
        }

        int remaining = b.size - 1;
        final ShortList result = new ShortList(initialDifferenceCapacity(first, b.size));
        System.arraycopy(elementData, 0, result.elementData, 0, first);
        result.size = first;
        int next = first + 1;

        while (remaining > 0 && next < size) {
            final short value = elementData[next++];

            if (counts.take(value)) {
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
                final short value = b.elementData[i];

                if (counts.take(value)) {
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

    // On a much smaller receiver, count only its values. Matches consume the earliest
    // occurrences, so the counts left over belong to the last ones. Fill from the end.
    private ShortList selectOccurrences(final ShortList b, final boolean keepMatches) {
        final Counts16 counts = countOccurrences(0, size, b.size);
        int unmatched = size;

        for (int i = 0; i < b.size; i++) {
            if (counts.take(b.elementData[i]) && --unmatched == 0) {
                return keepMatches ? copy() : new ShortList();
            }
        }

        if (unmatched == size) {
            return keepMatches ? new ShortList() : copy();
        }

        final short[] result = new short[keepMatches ? size - unmatched : unmatched];

        for (int i = size, write = result.length; write > 0;) {
            final short value = elementData[--i];

            if (counts.take(value) != keepMatches) {
                result[--write] = value;
            }
        }

        return of(result);
    }

    private Counts16 countOccurrences(final int fromIndex, final int toIndex, final int probes) {
        final short[] values = elementData;
        final int length = toIndex - fromIndex;
        int min = values[fromIndex];
        int max = min;

        // If the ends already span most of the domain, skip the range scan.
        if (length > Counts16.BATCH_THRESHOLD && Math.abs(min - values[toIndex - 1]) >= BOUND / 2) {
            min = Short.MIN_VALUE;
            max = Short.MAX_VALUE;
        } else {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                final int value = values[i];

                if (value < min) {
                    min = value;
                } else if (value > max) {
                    max = value;
                }
            }
        }

        final boolean wraps = max - min > BOUND - Bits16.WINDOW && Bits16.fits(values, fromIndex, toIndex, min - Bits16.WINDOW / 2);
        final Counts16 counts = new Counts16(min, max, length, probes, wraps);

        if (min != max) {
            for (int i = fromIndex; i < toIndex; i++) {
                counts.increment(values[i]);
            }
        }

        return counts;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1);
     * ShortList result = list.symmetricDifference(new short[] {1, 2, 1});  // [1, 2]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(ShortList)
     * @see #intersection(short[])
     * @see #difference(short[])
     * @see N#symmetricDifference(short[], short[])
     */
    @Override
    public ShortList symmetricDifference(final short[] b) {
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 2, (short) 3, (short) 2);
     * list.frequency((short) 2);  // returns 3
     * list.frequency((short) 1);  // returns 1
     * list.frequency((short) 9);  // returns 0 (value not present)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the number of occurrences, or zero if the value is absent
     */
    public int frequency(final short valueToFind) {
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
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30, (short) 20);
     * list.indexOf((short) 20);  // returns 1 (first occurrence)
     * list.indexOf((short) 30);  // returns 2
     * list.indexOf((short) 99);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the first matching index, or {@code -1} if the value is absent
     * @see #indexOf(short, int)
     */
    public int indexOf(final short valueToFind) {
        return indexOf(valueToFind, 0);
    }

    /**
     * Searches forward for {@code valueToFind} starting at {@code fromIndex} (inclusive).
     * A negative index starts the search at zero. An index at or beyond {@code size()} gives {@code -1}.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 20, (short) 10, (short) 20, (short) 30);
     * list.indexOf((short) 20, 1);  // returns 2 (first occurrence at or after index 1)
     * list.indexOf((short) 20, 0);  // returns 0
     * list.indexOf((short) 20, 3);  // returns -1 (no occurrence at or after index 3)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param fromIndex the starting index (inclusive)
     * @return the first matching index at or after {@code fromIndex}, or {@code -1} if no match exists
     * @see #indexOf(short)
     */
    public int indexOf(final short valueToFind, final int fromIndex) {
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
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30, (short) 20);
     * list.lastIndexOf((short) 20);  // returns 3 (last occurrence)
     * list.lastIndexOf((short) 10);  // returns 0
     * list.lastIndexOf((short) 99);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the last matching index, or {@code -1} if the value is absent
     * @see #lastIndexOf(short, int)
     */
    public int lastIndexOf(final short valueToFind) {
        return lastIndexOf(valueToFind, size - 1);
    }

    /**
     * Searches backward for {@code valueToFind} starting at {@code startIndexFromBack} (inclusive).
     * The starting index is measured from the beginning of the list. An index at or beyond
     * {@code size()} starts at the last element. A negative index gives {@code -1}.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30, (short) 20);
     * list.lastIndexOf((short) 20, 3);  // returns 3 (searching back from index 3)
     * list.lastIndexOf((short) 20, 2);  // returns 1 (searching back from index 2)
     * list.lastIndexOf((short) 20, 0);  // returns -1 (only index 0, which holds 10)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param startIndexFromBack the starting index (inclusive)
     * @return the last matching index at or before {@code startIndexFromBack}, or {@code -1} if no match exists
     * @see #lastIndexOf(short)
     */
    public int lastIndexOf(final short valueToFind, final int startIndexFromBack) {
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
     * ShortList list = ShortList.of((short) 5, (short) 2, (short) 8, (short) 1, (short) 9);
     * OptionalShort min = list.min();               // returns OptionalShort[1]
     * OptionalShort empty = new ShortList().min();  // returns OptionalShort.empty
     * }</pre>
     *
     * @return the minimum as an {@link OptionalShort}, or an empty optional if the list is empty
     * @see #min(int, int)
     */
    public OptionalShort min() {
        return size() == 0 ? OptionalShort.empty() : OptionalShort.of(N.min(elementData, 0, size));
    }

    /**
     * Returns the minimum of the range {@code [fromIndex, toIndex)}.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 5, (short) 2, (short) 8, (short) 1, (short) 9);
     * OptionalShort min = list.min(1, 4);  // returns min of [2, 8, 1] = OptionalShort[1]
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the minimum as an {@link OptionalShort}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #min()
     */
    public OptionalShort min(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalShort.empty() : OptionalShort.of(N.min(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the maximum of this list.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 5, (short) 2, (short) 8, (short) 1, (short) 9);
     * OptionalShort max = list.max();               // returns OptionalShort[9]
     * OptionalShort empty = new ShortList().max();  // returns OptionalShort.empty
     * }</pre>
     *
     * @return the maximum as an {@link OptionalShort}, or an empty optional if the list is empty
     * @see #max(int, int)
     */
    public OptionalShort max() {
        return size() == 0 ? OptionalShort.empty() : OptionalShort.of(N.max(elementData, 0, size));
    }

    /**
     * Returns the maximum of the range {@code [fromIndex, toIndex)}.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 5, (short) 2, (short) 8, (short) 1, (short) 9);
     * OptionalShort max = list.max(1, 4);  // returns max of [2, 8, 1] = OptionalShort[8]
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the maximum as an {@link OptionalShort}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #max()
     */
    public OptionalShort max(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalShort.empty() : OptionalShort.of(N.max(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the lower median of this list.
     * For an odd number of elements this is the middle value in ascending order.
     * For an even number it is the lower of the two middle values. The list is unchanged.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 4, (short) 1, (short) 3, (short) 2);
     * short median = list.lowerMedian().getAsShort();  // 2
     * }</pre>
     *
     * @return the lower median as an {@link OptionalShort}, or an empty optional if the list is empty
     * @see #lowerMedian(int, int)
     */
    public OptionalShort lowerMedian() {
        return size() == 0 ? OptionalShort.empty() : OptionalShort.of(N.lowerMedian(elementData, 0, size));
    }

    /**
     * Returns the lower median of the range {@code [fromIndex, toIndex)}.
     * For an odd number of elements this is the middle value in ascending order.
     * For an even number it is the lower of the two middle values. The list is unchanged.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 4, (short) 3, (short) 1, (short) 2);
     * short median = list.lowerMedian(1, 3).getAsShort();  // 1
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the lower median as an {@link OptionalShort}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #lowerMedian()
     */
    public OptionalShort lowerMedian(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalShort.empty() : OptionalShort.of(N.lowerMedian(elementData, fromIndex, toIndex));
    }

    /**
     * Performs {@code action} on each element in list order until all elements have been
     * processed or the action throws. The action must not modify this list.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * int[] sum = { 0 };
     * list.forEach(e -> sum[0] += e);          // sum[0] is now 6
     * new ShortList().forEach(e -> sum[0]++);  // no-op on empty list; sum[0] stays 6
     * }</pre>
     *
     * @param action the action to perform on each element
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @see #forEach(int, int, ShortConsumer)
     */
    public void forEach(final ShortConsumer action) throws IllegalArgumentException {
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
     * ShortList forward = new ShortList();
     * list.forEach(1, 3, forward::add);  // forward is [2, 3]
     * ShortList backward = new ShortList();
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
    public void forEach(final int fromIndex, final int toIndex, final ShortConsumer action) throws IndexOutOfBoundsException, IllegalArgumentException {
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
     * Returns the first element as an {@link OptionalShort} without removing it.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * list.first().getAsShort();            // returns 10
     * new ShortList().first().isPresent();  // returns false (empty list)
     * }</pre>
     *
     * @return the first element, or an empty optional if this list is empty
     * @see #getFirst()
     * @see #last()
     */
    public OptionalShort first() {
        return size() == 0 ? OptionalShort.empty() : OptionalShort.of(elementData[0]);
    }

    /**
     * Returns the last element as an {@link OptionalShort} without removing it.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * list.last().getAsShort();            // returns 30
     * new ShortList().last().isPresent();  // returns false (empty list)
     * }</pre>
     *
     * @return the last element, or an empty optional if this list is empty
     * @see #getLast()
     * @see #first()
     */
    public OptionalShort last() {
        return size() == 0 ? OptionalShort.empty() : OptionalShort.of(elementData[size() - 1]);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 1, (short) 2);
     * ShortList result = list.distinct(1, 4);  // [2, 1]
     * }</pre>
     */
    @Override
    public ShortList distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return of(N.distinct(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 1);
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 2);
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
     * ShortList list = ShortList.of((short) 2, (short) 1, (short) 1);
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
     * ShortList list = ShortList.of((short) 5, (short) 2, (short) 8, (short) 1);
     * list.parallelSort();  // list is now [1, 2, 5, 8]
     * list.isSorted();      // returns true
     * }</pre>
     *
     * @see N#parallelSort(short[], int, int)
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 1);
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
     * ShortList list = ShortList.of((short) 1, (short) 3, (short) 5, (short) 7);
     * list.binarySearch((short) 5);  // returns 2 (found at index 2)
     * list.binarySearch((short) 4);  // returns -3 (not found; -(insertion point 2) - 1)
     * list.binarySearch((short) 9);  // returns -5 (not found; -(insertion point 4) - 1)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return a matching index, or {@code -insertionPoint - 1} if the value is absent
     * @see #binarySearch(int, int, short)
     */
    public int binarySearch(final short valueToFind) {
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
     * ShortList list = ShortList.of((short) 1, (short) 3, (short) 5, (short) 7, (short) 9);
     * list.binarySearch(1, 4, (short) 5);  // returns 2 (found at index 2 within [1, 4))
     * list.binarySearch(1, 4, (short) 4);  // returns -3 (not found; -(insertion point 2) - 1)
     * list.binarySearch(1, 4, (short) 0);  // returns -2 (insertion point 1 is an index into the whole list, not an offset from fromIndex)
     * list.binarySearch(0, 6, (short) 1);  // throws IndexOutOfBoundsException (toIndex > size())
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param valueToFind the value to search for
     * @return a matching index, or {@code -insertionPoint - 1} if the value is absent
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #binarySearch(short)
     */
    public int binarySearch(final int fromIndex, final int toIndex, final short valueToFind) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.binarySearch(elementData, fromIndex, toIndex, valueToFind);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
     * list.rotate(1);  // list is now [4, 1, 2, 3]
     * }</pre>
     *
     * @see N#rotate(short[], int)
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
     * list.swap(0, 3);  // list is now [4, 2, 3, 1]
     * }</pre>
     */
    @Override
    public void swap(final int i, final int j) throws IndexOutOfBoundsException {
        rangeCheck(i);
        rangeCheck(j);

        if (i != j) {
            final short tmp = elementData[i];
            elementData[i] = elementData[j];
            elementData[j] = tmp;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2);
     * ShortList result = list.copy();  // [1, 2]
     * result.set(0, (short) 2);  // list remains [1, 2]
     * }</pre>
     */
    @Override
    public ShortList copy() {
        return new ShortList(N.copyOfRange(elementData, 0, size));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
     * ShortList result = list.copy(1, 3);  // [2, 3]
     * }</pre>
     */
    @Override
    public ShortList copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return new ShortList(N.copyOfRange(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
     * ShortList alternate = list.copy(0, list.size(), 2);     // [1, 3]
     * ShortList reversed = list.copy(list.size(), -1, -1);  // [4, 3, 2, 1]
     * }</pre>
     *
     * @see N#copyOfRange(short[], int, int, int)
     */
    @Override
    public ShortList copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException {
        return new ShortList(N.copyOfRange(elementData, checkedTraversalStart(fromIndex, toIndex), toIndex, step));
    }

    /**
     * {@inheritDoc}
     */
    @Beta
    @Override
    public ShortList trimToSize() {
        if (elementData.length > size) {
            elementData = size == 0 ? N.EMPTY_SHORT_ARRAY : N.copyOfRange(elementData, 0, size);
        }

        return this;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void clear() {
        if (size > 0) {
            N.fill(elementData, 0, size, (short) 0);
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4);
     * List<Short> values = list.boxed(1, 3);  // [2, 3]
     * }</pre>
     */
    @Override
    public List<Short> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.toList(elementData, fromIndex, toIndex);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2);
     * short[] values = list.toArray();
     * values[0] = (short) 2;  // list remains [1, 2]
     * }</pre>
     */
    @Override
    public short[] toArray() {
        return N.copyOfRange(elementData, 0, size);
    }

    /**
     * Returns an independent {@link IntList} with the elements converted to {@code int} in list order.
     * The conversion preserves the sign of each {@code short} value.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) -2, (short) 300);
     * IntList ints = list.toIntList();
     * ints.toArray();                      // returns [1, -2, 300]
     * new ShortList().toIntList().size();  // returns 0 (empty list)
     * }</pre>
     *
     * @return a new list of the converted values
     */
    public IntList toIntList() {
        if (size == 0) {
            return new IntList();
        }

        final int[] a = new int[size];

        for (int i = 0; i < size; i++) {
            a[i] = elementData[i];//NOSONAR
        }

        return IntList.of(a);
    }

    /**
     * {@inheritDoc}
     *
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <C extends Collection<Short>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        checkFromToIndex(fromIndex, toIndex);
        return N.toCollection(elementData, fromIndex, toIndex, supplier);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Set<Short> toSet(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return super.toSet(fromIndex, toIndex);
    }

    /**
     * {@inheritDoc}
     *
     * <p>The default factory batches counts for large ranges.</p>
     *
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Multiset<Short> toMultiset(final int fromIndex, final int toIndex, final IntFunction<Multiset<Short>> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException {
        checkFromToIndex(fromIndex, toIndex);
        final int len = toIndex - fromIndex;

        if (len <= Counts16.BATCH_THRESHOLD || !isDefaultMultisetSupplier(supplier)) {
            return super.toMultiset(fromIndex, toIndex, supplier);
        }

        final Counts16 counts = countOccurrences(fromIndex, toIndex, len);
        final Multiset<Short> multiset = supplier.apply(counts.capacityHint);
        int remaining = len;

        // The first visit to each value transfers its entire count and clears the slot.
        for (int i = fromIndex; i < toIndex && remaining > 0; i++) {
            final short value = elementData[i];
            final int count = counts.takeAll(value);

            if (count > 0) {
                multiset.add(value, count);
                remaining -= count;
            }
        }

        return multiset;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ShortIterator it = ShortList.of((short) 1, (short) 2).iterator();
     * short first = it.nextShort();  // 1
     * }</pre>
     *
     * @return a {@link ShortIterator} that reads the elements in list order
     */
    @Override
    public ShortIterator iterator() {
        if (isEmpty()) {
            return ShortIterator.EMPTY;
        }

        return ShortIterator.of(elementData, 0, size);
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * list.stream().count();             // returns 3
     * list.stream().sum();               // returns 6
     * new ShortList().stream().count();  // returns 0 (empty list)
     * }</pre>
     *
     * @return a sequential {@link ShortStream} of the list elements
     * @see #stream(int, int)
     */
    public ShortStream stream() {
        return ShortStream.of(elementData, 0, size());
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5);
     * list.stream(1, 4).sum();    // returns 9 (elements [2, 3, 4])
     * list.stream(2, 2).count();  // returns 0 (empty range)
     * list.stream(0, 6);          // throws IndexOutOfBoundsException (toIndex > size())
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a sequential {@link ShortStream} of the selected elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #stream()
     */
    public ShortStream stream(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return ShortStream.of(elementData, fromIndex, toIndex);
    }

    /**
     * Returns the first element without removing it. Use {@link #first()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * list.getFirst();             // returns 10
     * new ShortList().getFirst();  // throws NoSuchElementException (empty list)
     * }</pre>
     *
     * @return the first element
     * @throws NoSuchElementException if this list is empty
     * @see #getLast()
     * @see #removeFirst()
     */
    public short getFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[0];
    }

    /**
     * Returns the last element without removing it. Use {@link #last()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * list.getLast();             // returns 30
     * new ShortList().getLast();  // throws NoSuchElementException (empty list)
     * }</pre>
     *
     * @return the last element
     * @throws NoSuchElementException if this list is empty
     * @see #getFirst()
     * @see #removeLast()
     */
    public short getLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[size - 1];
    }

    /**
     * Inserts an element at the beginning of this list, shifting all existing elements
     * one position to the right. This takes linear time.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 2, (short) 3);
     * list.addFirst((short) 1);  // list is now [1, 2, 3]
     * list.addFirst((short) 0);  // list is now [0, 1, 2, 3]
     * }</pre>
     *
     * @param e the element to insert
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, short)
     * @see #addLast(short)
     */
    public void addFirst(final short e) throws OutOfMemoryError {
        add(0, e);
    }

    /**
     * Appends an element to this list in amortized constant time.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2);
     * list.addLast((short) 3);  // list is now [1, 2, 3]
     * list.addLast((short) 4);  // list is now [1, 2, 3, 4]
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(short)
     * @see #addFirst(short)
     */
    public void addLast(final short e) throws OutOfMemoryError {
        add(e);
    }

    /**
     * Removes and returns the first element, shifting all remaining elements
     * one position to the left. This takes linear time.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * list.removeFirst();             // returns 10; list is now [20, 30]
     * new ShortList().removeFirst();  // throws NoSuchElementException (empty list)
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeLast()
     * @see #getFirst()
     */
    public short removeFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return removeAt(0);
    }

    /**
     * Removes and returns the last element in constant time.
     *
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * list.removeLast();             // returns 30; list is now [10, 20]
     * new ShortList().removeLast();  // throws NoSuchElementException (empty list)
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeFirst()
     * @see #getLast()
     */
    public short removeLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        final short oldValue = elementData[--size];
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
     * Returns {@code true} if {@code obj} is a {@code ShortList} with the same size and equal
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

        if (obj instanceof ShortList other) {
            return size == other.size && N.equals(elementData, 0, other.elementData, 0, size);
        }

        return false;
    }

    /**
     * Returns the elements in list order, enclosed in square brackets and separated
     * by a comma and a space. An empty list is represented by {@code []}.
     *
     * <pre>{@code
     * ShortList.of((short) 1, (short) 2, (short) 1).toString();  // "[1, 2, 1]"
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
            elementData = new short[Math.max(DEFAULT_CAPACITY, minCapacity)];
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

        if (!(a instanceof short[] array) || sz < 0 || sz > array.length) {
            throw new InvalidObjectException(
                    "Invalid serialized ShortList: size=" + sz + ", elementData=" + (a == null ? "null" : a.getClass().getSimpleName()));
        }

        elementData = array.length == 0 ? N.EMPTY_SHORT_ARRAY : array;
        size = sz;
    }

    // Include the probe range when deciding whether the compact mask is safe.
    private Bits16 presenceBits(final ShortList probes) {
        return Bits16.of(elementData, size, probes.elementData, probes.size);
    }
}
