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
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.function.ByteConsumer;
import com.landawn.abacus.util.function.BytePredicate;
import com.landawn.abacus.util.function.ByteUnaryOperator;
import com.landawn.abacus.util.stream.ByteStream;

/**
 * A resizable array of primitive {@code byte} values. Indexed reads and writes
 * take constant time. Appending takes amortized constant time, and inserting or
 * removing an element shifts the following elements.
 *
 * <p>{@link #of(byte...)} and the array constructors share storage with the input
 * until the list replaces its backing array. Use {@link #copyOf(byte[])} for
 * independent storage. {@link #toArray()} and serialization include only the first
 * {@link #size()} elements, excluding unused capacity.</p>
 *
 * <p>Search and sorting use signed byte values. When a byte represents an
 * unsigned quantity such as a payload length, use {@link Byte#toUnsignedInt(byte)}
 * to read it as an integer between 0 and 255.</p>
 *
 * <pre>{@code
 * ByteList packet = ByteList.of((byte) 1, (byte) 3, (byte) 10, (byte) 20, (byte) 30);
 * int length = Byte.toUnsignedInt(packet.get(1));
 * byte[] payload = packet.copy(2, 2 + length).toArray();  // [10, 20, 30]
 * }</pre>
 *
 * <p>{@link #containsAll(ByteList)} ignores duplicate counts.
 * {@link #intersection(ByteList)}, {@link #difference(ByteList)} and
 * {@link #symmetricDifference(ByteList)} match occurrences one for one.</p>
 *
 * <p>This class is unsynchronized. Do not modify the list or a shared array while an
 * iterator or stream is reading it. Iterators do not detect concurrent modifications.</p>
 *
 * @see PrimitiveList
 * @see ByteIterator
 * @see ByteStream
 * @see IntList
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see java.util.List
 * @see java.util.RandomAccess
 * @see java.io.Serializable
 * @see java.nio.ByteBuffer
 */
public final class ByteList extends PrimitiveList<Byte, byte[], ByteList> {

    @Serial
    private static final long serialVersionUID = 6361439693114081075L;

    /** The number of distinct byte values (256); used to size value-indexed lookup and occurrence tables. */
    static final int BOUND = Byte.MAX_VALUE - Byte.MIN_VALUE + 1;

    /**
     * The array buffer into which the elements of the ByteList are stored.
     */
    private byte[] elementData = N.EMPTY_BYTE_ARRAY;

    /**
     * The size of the ByteList (the number of elements it contains).
     */
    private int size = 0;

    /**
     * Constructs an empty list with zero initial capacity. The backing array grows as needed.
     *
     * <pre>{@code
     * ByteList list = new ByteList();
     * list.size();     // returns 0
     * list.isEmpty();  // returns true
     * list.add((byte) 1);
     * list.size();      // returns 1
     * }</pre>
     */
    public ByteList() {
    }

    /**
     * Constructs an empty list with the specified initial capacity.
     * Reserving space in advance can reduce the number of array allocations.
     *
     * <pre>{@code
     * ByteList list = new ByteList(100);
     * list.size();     // returns 0 (capacity does not affect size)
     * list.isEmpty();  // returns true
     *
     * ByteList empty = new ByteList(0);
     * empty.size();       // returns 0
     *
     * new ByteList(-1);   // throws IllegalArgumentException
     * }</pre>
     *
     * @param initialCapacity the number of elements the list can hold before it needs to grow
     * @throws IllegalArgumentException if {@code initialCapacity} is negative
     * @throws OutOfMemoryError if the backing array cannot be allocated
     */
    public ByteList(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        elementData = initialCapacity == 0 ? N.EMPTY_BYTE_ARRAY : new byte[initialCapacity];
    }

    /**
     * Constructs a list backed by {@code a} without copying it. The initial size is {@code a.length}.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(byte[])} for an independent copy.
     *
     * <pre>{@code
     * byte[] arr = {(byte) 1, (byte) 2, (byte) 3};
     * ByteList list = new ByteList(arr);
     * list.size();        // returns 3
     * list.get(0);        // returns (byte) 1
     * arr[0] = (byte) 9;  // backing array shared: list.get(0) is now (byte) 9
     *
     * ByteList empty = new ByteList(new byte[0]);
     * empty.size();                  // returns 0
     *
     * new ByteList((byte[]) null);   // throws IllegalArgumentException
     * }</pre>
     *
     * @param a the backing array
     * @throws IllegalArgumentException if {@code a} is {@code null}
     */
    public ByteList(final byte[] a) throws IllegalArgumentException {
        this(N.checkArgNotNull(a, cs.a), a.length);
    }

    /**
     * Constructs a list backed by {@code a} without copying it. Only the first {@code size}
     * elements belong to the list. The remaining positions are available for future additions.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(byte[])} for an independent copy.
     *
     * <pre>{@code
     * byte[] arr = {(byte) 1, (byte) 2, (byte) 3, (byte) 4};
     * ByteList list = new ByteList(arr, 2);
     * list.size();  // returns 2
     * list.get(1);  // returns (byte) 2 (only first 2 elements are used)
     *
     * ByteList full = new ByteList(arr, 4);
     * full.size();            // returns 4
     *
     * new ByteList(arr, 5);   // throws IndexOutOfBoundsException (5 > a.length)
     * }</pre>
     *
     * @param a the backing array
     * @param size the initial number of elements
     * @throws IllegalArgumentException if {@code a} is {@code null} or {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size > a.length}
     */
    public ByteList(final byte[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);
        N.checkFromIndexSize(0, size, a.length);

        elementData = a;
        this.size = size;
    }

    /**
     * Returns a list backed by the supplied array without copying it.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(byte[])} for an independent copy.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3);
     * list.size();  // returns 3
     * list.get(0);  // returns (byte) 1
     *
     * ByteList empty = ByteList.of();
     * empty.size();   // returns 0
     *
     * ByteList fromNull = ByteList.of((byte[]) null);
     * fromNull.size();   // returns 0 (null treated as empty)
     * }</pre>
     *
     * @param a the elements, or {@code null} for an empty list
     * @return a new list containing the supplied elements in order
     * @see #of(byte[], int)
     */
    public static ByteList of(final byte... a) {
        return new ByteList(N.nullToEmpty(a));
    }

    /**
     * Returns a list backed by the supplied array, with the first {@code size} elements in the list.
     * A {@code null} array has length zero for this operation.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(byte[])} for an independent copy.
     *
     * <pre>{@code
     * byte[] arr = {(byte) 1, (byte) 2, (byte) 3, (byte) 4};
     * ByteList list = ByteList.of(arr, 2);
     * list.size();  // returns 2
     * list.get(1);  // returns (byte) 2
     *
     * ByteList full = ByteList.of(arr, 4);
     * full.size();           // returns 4
     *
     * ByteList.of(arr, 5);   // throws IndexOutOfBoundsException (5 > a.length)
     * }</pre>
     *
     * @param a the backing array, or {@code null} for an empty array
     * @param size the initial number of elements
     * @return a new list containing the first {@code size} elements
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} exceeds the length of the array
     * @see #of(byte...)
     */
    public static ByteList of(final byte[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        return new ByteList(N.nullToEmpty(a), size);
    }

    /**
     * Returns an independent copy of the array elements in their original order.
     * Use {@link #of(byte...)} to share storage with the array.
     *
     * <pre>{@code
     * byte[] arr = {(byte) 1, (byte) 2, (byte) 3};
     * ByteList list = ByteList.copyOf(arr);
     * list.size();        // returns 3
     * arr[0] = (byte) 9;  // defensive copy: list.get(0) is still (byte) 1
     *
     * ByteList fromNull = ByteList.copyOf(null);
     * fromNull.size();   // returns 0 (null treated as empty)
     * }</pre>
     *
     * @param a the array to copy, or {@code null} for an empty list
     * @return a new list containing the copied elements
     * @see #copyOf(byte[], int, int)
     */
    public static ByteList copyOf(final byte[] a) {
        return of(N.clone(a));
    }

    /**
     * Returns an independent copy of the elements in {@code a} from {@code fromIndex}
     * (inclusive) to {@code toIndex} (exclusive). This overload requires a non-null array.
     *
     * <pre>{@code
     * byte[] arr = {(byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5};
     * ByteList list = ByteList.copyOf(arr, 1, 4);
     * list.size();  // returns 3
     * list.get(0);  // returns (byte) 2 (elements at indices 1, 2, 3)
     *
     * ByteList empty = ByteList.copyOf(arr, 2, 2);
     * empty.size();                 // returns 0
     *
     * ByteList.copyOf(arr, 1, 6);   // throws IndexOutOfBoundsException (6 > a.length)
     * }</pre>
     *
     * @param a the array to copy from
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a new list containing the selected elements in order
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > a.length}
     * @see #copyOf(byte[])
     */
    public static ByteList copyOf(final byte[] a, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);

        return of(N.copyOfRange(a, fromIndex, toIndex));
    }

    /**
     * Returns consecutive values from {@code startInclusive} to {@code endExclusive}
     * (exclusive) in steps of one. The result is empty if {@code startInclusive >= endExclusive}.
     *
     * <pre>{@code
     * ByteList list = ByteList.range((byte) 1, (byte) 5);
     * list.toArray();   // returns [1, 2, 3, 4] (end is exclusive)
     *
     * ByteList single = ByteList.range((byte) 3, (byte) 4);
     * single.toArray();   // returns [3]
     *
     * ByteList empty = ByteList.range((byte) 5, (byte) 5);
     * empty.size();   // returns 0 (start == end)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the end value (exclusive)
     * @return a new list containing the values in the sequence
     * @see #rangeClosed(byte, byte)
     */
    public static ByteList range(final byte startInclusive, final byte endExclusive) {
        return of(Array.range(startInclusive, endExclusive));
    }

    /**
     * Returns a sequence starting at {@code startInclusive} and advancing by {@code by}.
     * The sequence stops before reaching or crossing {@code endExclusive}. Equal endpoints
     * or a step pointing away from the endpoint give an empty list.
     *
     * <pre>{@code
     * ByteList up = ByteList.range((byte) 0, (byte) 10, (byte) 2);
     * up.toArray();   // returns [0, 2, 4, 6, 8] (end is exclusive)
     *
     * ByteList down = ByteList.range((byte) 10, (byte) 0, (byte) -3);
     * down.toArray();                                 // returns [10, 7, 4, 1]
     *
     * ByteList.range((byte) 1, (byte) 5, (byte) 0);   // throws IllegalArgumentException (step is zero)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the end value (exclusive)
     * @param by the signed, nonzero step between successive values
     * @return a new list containing the values in the sequence
     * @throws IllegalArgumentException if {@code by} is zero
     * @see #rangeClosed(byte, byte, byte)
     */
    public static ByteList range(final byte startInclusive, final byte endExclusive, final byte by) throws IllegalArgumentException {
        return of(Array.range(startInclusive, endExclusive, by));
    }

    /**
     * Returns consecutive values from {@code startInclusive} to {@code endInclusive}
     * (both inclusive) in steps of one. The result is empty if {@code startInclusive > endInclusive}.
     *
     * <pre>{@code
     * ByteList list = ByteList.rangeClosed((byte) 1, (byte) 5);
     * list.toArray();   // returns [1, 2, 3, 4, 5] (end is inclusive)
     *
     * ByteList single = ByteList.rangeClosed((byte) 3, (byte) 3);
     * single.toArray();   // returns [3]
     *
     * ByteList empty = ByteList.rangeClosed((byte) 5, (byte) 1);
     * empty.size();   // returns 0 (start > end)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the end value (inclusive)
     * @return a new list containing the values in the sequence
     * @see #range(byte, byte)
     */
    public static ByteList rangeClosed(final byte startInclusive, final byte endInclusive) {
        return of(Array.rangeClosed(startInclusive, endInclusive));
    }

    /**
     * Returns a sequence starting at {@code startInclusive} and advancing by {@code by}.
     * The sequence includes {@code endInclusive} only if a step lands on it. Equal endpoints
     * produce a single element. A step pointing away from a different endpoint gives an empty list.
     *
     * <pre>{@code
     * ByteList up = ByteList.rangeClosed((byte) 0, (byte) 10, (byte) 2);
     * up.toArray();   // returns [0, 2, 4, 6, 8, 10] (end is inclusive)
     *
     * ByteList down = ByteList.rangeClosed((byte) 10, (byte) 0, (byte) -5);
     * down.toArray();                                       // returns [10, 5, 0]
     *
     * ByteList.rangeClosed((byte) 1, (byte) 5, (byte) 0);   // throws IllegalArgumentException (step is zero)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the end value (inclusive)
     * @param by the signed, nonzero step between successive values
     * @return a new list containing the values in the sequence
     * @throws IllegalArgumentException if {@code by} is zero
     * @see #range(byte, byte, byte)
     */
    public static ByteList rangeClosed(final byte startInclusive, final byte endInclusive, final byte by) throws IllegalArgumentException {
        return of(Array.rangeClosed(startInclusive, endInclusive, by));
    }

    /**
     * Returns a new list containing {@code length} copies of {@code element}.
     *
     * <pre>{@code
     * ByteList list = ByteList.repeat((byte) 7, 3);
     * list.toArray();   // returns [7, 7, 7]
     *
     * ByteList empty = ByteList.repeat((byte) 7, 0);
     * empty.size();                    // returns 0
     *
     * ByteList.repeat((byte) 7, -1);   // throws IllegalArgumentException
     * }</pre>
     *
     * @param element the value to repeat
     * @param length the number of copies
     * @return a list of the requested length, empty if {@code length} is zero
     * @throws IllegalArgumentException if {@code length} is negative
     */
    public static ByteList repeat(final byte element, final int length) throws IllegalArgumentException {
        return of(Array.repeat(element, length));
    }

    /**
     * Returns a list of random {@code byte} values from {@link Byte#MIN_VALUE} through {@link Byte#MAX_VALUE}.
     *
     * <p>Random values come from {@link ThreadLocalRandom#current()}. For applications
     * that require unpredictable values, use {@link java.security.SecureRandom}.</p>
     *
     * <pre>{@code
     * ByteList list = ByteList.random(5);
     * list.size();   // returns 5 (each value is in [Byte.MIN_VALUE, Byte.MAX_VALUE])
     *
     * ByteList empty = ByteList.random(0);
     * empty.size();          // returns 0
     *
     * ByteList.random(-1);   // throws NegativeArraySizeException
     * }</pre>
     *
     * @param length the number of values to generate
     * @return a new list of {@code length} random values
     * @throws NegativeArraySizeException if {@code length} is negative
     */
    public static ByteList random(final int length) throws NegativeArraySizeException {
        if (length == 0) {
            return new ByteList();
        }

        final byte[] a = new byte[length];
        ThreadLocalRandom.current().nextBytes(a);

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
    public byte[] internalArray() {
        return elementData;
    }

    /**
     * Returns the element at {@code index}.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 10, (byte) 20, (byte) 30);
     * list.get(0);  // returns (byte) 10
     * list.get(2);  // returns (byte) 30
     * list.get(3);  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to read
     * @return the element at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public byte get(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        return elementData[index];
    }

    /**
     * Replaces the element at {@code index} and returns its previous value.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 10, (byte) 20, (byte) 30);
     * byte old = list.set(1, (byte) 99);  // returns (byte) 20 (the old value)
     * list.get(1);                        // returns (byte) 99 (list is now [10, 99, 30])
     *
     * list.set(3, (byte) 5);               // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to replace
     * @param e the new value
     * @return the previous value at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public byte set(final int index, final byte e) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final byte oldValue = elementData[index];

        elementData[index] = e;

        return oldValue;
    }

    /**
     * Appends an element to this list in amortized constant time.
     * If the backing array is full, the list copies its elements into a larger array.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2);
     * list.add((byte) 3);  // list is now [1, 2, 3]
     * list.size();         // returns 3
     *
     * ByteList empty = new ByteList();
     * empty.add((byte) 7);   // empty = [7]
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, byte)
     */
    public void add(final byte e) throws OutOfMemoryError {
        ensureCapacity(size + 1);

        elementData[size++] = e;
    }

    /**
     * Inserts an element at {@code index}, shifting subsequent elements one position to the right.
     * An index of {@code size()} appends the element.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3);
     * list.add(1, (byte) 9);  // list is now [1, 9, 2, 3]
     * list.size();            // returns 4
     *
     * list.add(list.size(), (byte) 5);   // appends at the end: [1, 9, 2, 3, 5]
     *
     * list.add(99, (byte) 0);            // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the insertion index, from zero through {@code size()}
     * @param e the element to insert
     * @throws IndexOutOfBoundsException if {@code index < 0 || index > size()}
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(byte)
     */
    public void add(final int index, final byte e) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2);
     * list.addAll(ByteList.of((byte) 2, (byte) 1));  // list is now [1, 2, 2, 1]
     * }</pre>
     */
    @Override
    public boolean addAll(final ByteList c) throws OutOfMemoryError {
        return addAll(size, c);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2);
     * list.addAll(1, ByteList.of((byte) 2, (byte) 1));  // list is now [1, 2, 1, 2]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final ByteList c) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2);
     * list.addAll(new byte[] {2, 1});  // list is now [1, 2, 2, 1]
     * }</pre>
     */
    @Override
    public boolean addAll(final byte[] a) throws OutOfMemoryError {
        return addAll(size, a);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2);
     * list.addAll(1, new byte[] {2, 1});  // list is now [1, 2, 1, 2]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final byte[] a) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 2);
     * list.remove((byte) 2);  // returns true (list is now [1, 3, 2] - only first match removed)
     * list.remove((byte) 9);  // returns false (value not present, list unchanged)
     *
     * new ByteList().remove((byte) 1);   // returns false (empty list)
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if an occurrence was removed, {@code false} otherwise
     * @see #removeAllOccurrences(byte)
     */
    public boolean remove(final byte e) {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 2, (byte) 3, (byte) 2);
     * list.removeAllOccurrences((byte) 2);  // returns true (list is now [1, 3])
     * list.removeAllOccurrences((byte) 9);  // returns false (value not present, list unchanged)
     *
     * new ByteList().removeAllOccurrences((byte) 1);   // returns false (empty list)
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if any occurrences were removed, {@code false} otherwise
     * @see #remove(byte)
     */
    public boolean removeAllOccurrences(final byte e) {
        int w = indexOf(e);

        if (w < 0) {
            return false;
        }

        for (int i = w + 1; i < size; i++) {
            if (elementData[i] != e) {
                elementData[w++] = elementData[i];
            }
        }

        N.fill(elementData, w, size, (byte) 0);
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 1);
     * list.removeAll(ByteList.of((byte) 1));  // list is now [2]
     * }</pre>
     *
     * @see #difference(ByteList)
     * @see #retainAll(ByteList)
     */
    @Override
    public boolean removeAll(final ByteList c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return batchRemove(c, false) > 0;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 1);
     * list.removeAll(new byte[] {1});  // list is now [2]
     * }</pre>
     *
     * @see #difference(byte[])
     * @see #retainAll(byte[])
     */
    @Override
    public boolean removeAll(final byte[] a) {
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
     * ByteList list = ByteList.of((byte) 1, (byte) -2, (byte) 3, (byte) -4, (byte) 5);
     * list.removeIf(b -> b < 0);   // Removes negative values
     * // list now contains: [1, 3, 5]
     * }</pre>
     *
     * @param p the predicate that selects elements to remove
     * @return {@code true} if any elements were removed, {@code false} otherwise
     * @throws IllegalArgumentException if {@code p} is {@code null}
     * @see #replaceIf(BytePredicate, byte)
     */
    public boolean removeIf(final BytePredicate p) throws IllegalArgumentException {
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

        N.fill(elementData, w, size, (byte) 0);
        size = w;

        return true;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 2, (byte) 1, (byte) 2, (byte) 1);
     * list.removeDuplicates();  // list is now [2, 1]
     * }</pre>
     */
    @Override
    public boolean removeDuplicates() {
        if (size < 2) {
            return false;
        }

        int distinct = 1;

        if (isSorted()) {
            for (int i = 1; i < size; i++) {
                if (elementData[i] != elementData[distinct - 1]) {
                    elementData[distinct++] = elementData[i];
                }
            }
        } else {
            distinct = Bits16.copyDistinct(elementData, 0, size, elementData);
        }

        if (distinct == size) {
            return false;
        }

        N.fill(elementData, distinct, size, (byte) 0);
        size = distinct;
        return true;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 1);
     * list.retainAll(ByteList.of((byte) 1));  // list is now [1, 1]
     * }</pre>
     *
     * @see #intersection(ByteList)
     * @see #removeAll(ByteList)
     */
    @Override
    public boolean retainAll(final ByteList c) {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 1);
     * list.retainAll(new byte[] {1});  // list is now [1, 1]
     * }</pre>
     *
     * @see #intersection(byte[])
     * @see #removeAll(byte[])
     */
    @Override
    public boolean retainAll(final byte[] a) {
        if (N.isEmpty(a)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return retainAll(ByteList.of(a));
    }

    // Check whether the shorter list is a prefix of the longer one. Two views of
    // the same array always qualify because both start at index zero.
    private boolean prefixMatches(final ByteList other) {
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
    private int batchRemove(final ByteList c, final boolean complement) {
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

        final byte[] elementData = this.elementData;//NOSONAR

        int w = 0;

        // Compaction must not change membership when another list wraps the same array.
        if (elementData == c.elementData || needToSet(size(), c.size())) {
            final Bits16 set = Bits16.of(c.elementData, c.size);

            for (int i = 0; i < size; i++) {
                if (set.contains(elementData[i]) == complement) {
                    elementData[w++] = elementData[i];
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
            N.fill(elementData, w, size, (byte) 0);

            size = w;
        }

        return numRemoved;
    }

    /**
     * Removes and returns the element at {@code index}, shifting subsequent elements
     * one position to the left. Use {@link #remove(byte)} to remove an element by value.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 10, (byte) 20, (byte) 30);
     * byte removed = list.removeAt(1);  // returns (byte) 20 (list is now [10, 30])
     * list.size();                      // returns 2
     *
     * list.removeAt(5);                  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to remove
     * @return the removed element
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     * @see #removeAllAt(int...)
     */
    public byte removeAt(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final byte oldValue = elementData[index];

        fastRemove(index);

        return oldValue;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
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
        N.fill(elementData, newSize, size, (byte) 0);
        size = newSize;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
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

        N.fill(elementData, newSize, size, (byte) 0);

        this.size = newSize;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
     * list.replaceRange(1, 3, ByteList.of((byte) 1));  // list is now [1, 1, 4]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final ByteList replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
     * list.replaceRange(1, 3, new byte[] {1});  // list is now [1, 1, 4]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final byte[] replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
        if (N.isEmpty(replacement)) {
            removeRange(fromIndex, toIndex);
            return;
        }

        checkFromToIndex(fromIndex, toIndex);
        replaceRangeInternal(fromIndex, toIndex, replacement, replacement.length);
    }

    private void replaceRangeInternal(final int fromIndex, final int toIndex, final byte[] replacement, final int replacementSize) {
        final int newSize = checkedCapacity((long) size - (toIndex - fromIndex) + replacementSize);
        final byte[] dest = newSize > elementData.length ? new byte[calNewCapacity(newSize, elementData.length)] : elementData;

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
            N.fill(dest, newSize, size, (byte) 0);
        }

        elementData = dest;
        size = newSize;
    }

    /**
     * Replaces every occurrence of {@code oldVal} with {@code newVal}.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 1, (byte) 3, (byte) 1);
     * int count = list.replaceAll((byte) 1, (byte) 9);  // returns 3 (list is now [9, 2, 9, 3, 9])
     * list.replaceAll((byte) 7, (byte) 0);              // returns 0 (no matches, list unchanged)
     *
     * new ByteList().replaceAll((byte) 1, (byte) 2);     // returns 0 (empty list)
     * }</pre>
     *
     * @param oldVal the value to find
     * @param newVal the replacement value
     * @return the number of matches, even if the old and new values compare equal
     * @see #replaceIf(BytePredicate, byte)
     */
    public int replaceAll(final byte oldVal, final byte newVal) {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3);
     * list.replaceAll(b -> (byte)(b * 2));   // Double each value
     * // list now contains: [2, 4, 6]
     * }</pre>
     *
     * @param operator the function applied to each element
     * @throws IllegalArgumentException if {@code operator} is {@code null}
     */
    public void replaceAll(final ByteUnaryOperator operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        for (int i = 0, len = size(); i < len; i++) {
            elementData[i] = operator.applyAsByte(elementData[i]);
        }
    }

    /**
     * Replaces each element that satisfies {@code predicate} with {@code newValue}.
     * Elements are tested and replaced in list order. If the predicate throws, earlier
     * replacements remain in the list.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) -2, (byte) 3, (byte) -4, (byte) 5);
     * list.replaceIf(b -> b < 0, (byte) 0);   // Replace negative values with 0
     * // list now contains: [1, 0, 3, 0, 5]
     * }</pre>
     *
     * @param predicate the predicate that selects elements to replace
     * @param newValue the replacement value
     * @return {@code true} if any element matched, even if its value was already {@code newValue},
     *         {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see #removeIf(BytePredicate)
     * @see #replaceAll(byte, byte)
     */
    public boolean replaceIf(final BytePredicate predicate, final byte newValue) throws IllegalArgumentException {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3);
     * list.fill((byte) 7);   // list is now [7, 7, 7]
     *
     * ByteList empty = new ByteList();
     * empty.fill((byte) 7);   // empty stays [] (no elements to fill)
     * }</pre>
     *
     * @param value the value to store
     * @see #fill(int, int, byte)
     */
    public void fill(final byte value) {
        fill(0, size(), value);
    }

    /**
     * Replaces every element in {@code [fromIndex, toIndex)} with {@code value}.
     * Elements outside the range are unchanged.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
     * list.fill(1, 4, (byte) 0);   // list is now [1, 0, 0, 0, 5]
     *
     * list.fill(2, 2, (byte) 9);   // empty range: list unchanged
     *
     * list.fill(0, 6, (byte) 9);   // throws IndexOutOfBoundsException (6 > size())
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param value the value to store
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #fill(byte)
     */
    public void fill(final int fromIndex, final int toIndex, final byte value) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        N.fill(elementData, fromIndex, toIndex, value);
    }

    /**
     * Returns {@code true} if this list contains {@code valueToFind}.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3);
     * list.contains((byte) 2);  // returns true
     * list.contains((byte) 9);  // returns false
     *
     * new ByteList().contains((byte) 1);   // returns false (empty list)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return {@code true} if the value occurs at least once, {@code false} otherwise
     * @see #indexOf(byte)
     */
    public boolean contains(final byte valueToFind) {
        return indexOf(valueToFind) >= 0;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 1);
     * list.containsAny(ByteList.of((byte) 2, (byte) 1));  // true
     * }</pre>
     *
     * @see #disjoint(ByteList)
     */
    @Override
    public boolean containsAny(final ByteList c) {
        return !disjoint(c);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 1);
     * list.containsAny(new byte[] {2, 1});  // true
     * }</pre>
     *
     * @see #disjoint(byte[])
     */
    @Override
    public boolean containsAny(final byte[] a) {
        return !disjoint(a);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2);
     * list.containsAll(ByteList.of((byte) 1, (byte) 1));  // true
     * }</pre>
     *
     * @see #containsAny(ByteList)
     */
    @Override
    public boolean containsAll(final ByteList c) {
        if (N.isEmpty(c) || (size >= c.size && prefixMatches(c))) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        if (needToSet(size(), c.size())) {
            final Bits16 set = Bits16.of(elementData, size);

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
     * ByteList list = ByteList.of((byte) 1, (byte) 2);
     * list.containsAll(new byte[] {1, 1});  // true
     * }</pre>
     *
     * @see #containsAny(byte[])
     */
    @Override
    public boolean containsAll(final byte[] a) {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 1);
     * list.disjoint(ByteList.of((byte) 2));  // true
     * }</pre>
     *
     * @see #containsAny(ByteList)
     */
    @Override
    public boolean disjoint(final ByteList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return true;
        }

        if (elementData[0] == c.elementData[0]) {
            return false;
        }

        final ByteList small = size <= c.size ? this : c;
        final ByteList large = small == this ? c : this;

        if (needToSet(small.size, large.size)) {
            final Bits16 set = Bits16.of(small.elementData, small.size);
            final byte[] largeData = large.elementData;

            for (int i = 0, len = large.size; i < len; i++) {
                if (set.contains(largeData[i])) {
                    return false;
                }
            }
        } else {
            final byte[] largeData = large.elementData;

            for (int i = 0, len = large.size; i < len; i++) {
                if (small.contains(largeData[i])) {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 1);
     * list.disjoint(new byte[] {2});  // true
     * }</pre>
     *
     * @see #containsAny(byte[])
     */
    @Override
    public boolean disjoint(final byte[] b) {
        if (isEmpty() || N.isEmpty(b)) {
            return true;
        }

        return disjoint(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 1);
     * ByteList result = list.intersection(ByteList.of((byte) 2, (byte) 1));  // [1, 2]
     * }</pre>
     *
     * @see #intersection(byte[])
     * @see #difference(ByteList)
     * @see #symmetricDifference(ByteList)
     * @see N#intersection(byte[], byte[])
     */
    @Override
    public ByteList intersection(final ByteList b) {
        if (isEmpty()) {
            return new ByteList();
        }

        if (N.isEmpty(b)) {
            return new ByteList();
        }

        if (prefixMatches(b)) {
            return copy(0, Math.min(size, b.size));
        }

        final int[] bOccurrences = N.byteCounts(b.elementData, 0, b.size);
        int remainingOccurrences = b.size();

        final ByteList c = new ByteList(N.min(9, size(), b.size()));

        for (int i = 0, len = size(); i < len; i++) {
            final int key = elementData[i] - Byte.MIN_VALUE;

            if (bOccurrences[key] > 0) {
                bOccurrences[key]--;
                c.add(elementData[i]);

                if (--remainingOccurrences == 0) {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 1);
     * ByteList result = list.intersection(new byte[] {2, 1});  // [1, 2]
     * }</pre>
     *
     * @see #intersection(ByteList)
     * @see #difference(byte[])
     * @see #symmetricDifference(byte[])
     * @see N#intersection(byte[], byte[])
     */
    @Override
    public ByteList intersection(final byte[] b) {
        if (isEmpty()) {
            return new ByteList();
        }

        if (N.isEmpty(b)) {
            return new ByteList();
        }

        return intersection(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 1);
     * ByteList result = list.difference(ByteList.of((byte) 1));  // [2, 1]
     * }</pre>
     *
     * @see #difference(byte[])
     * @see #intersection(ByteList)
     * @see #symmetricDifference(ByteList)
     * @see N#difference(byte[], byte[])
     */
    @Override
    public ByteList difference(final ByteList b) {
        return difference(b, false);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 1);
     * ByteList result = list.difference(new byte[] {1});  // [2, 1]
     * }</pre>
     *
     * @see #difference(ByteList)
     * @see #intersection(byte[])
     * @see #symmetricDifference(byte[])
     * @see N#difference(byte[], byte[])
     */
    @Override
    public ByteList difference(final byte[] b) {
        if (isEmpty()) {
            return new ByteList();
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
     * ByteList list = ByteList.of((byte) 1);
     * ByteList result = list.symmetricDifference(ByteList.of((byte) 1, (byte) 2, (byte) 1));  // [1, 2]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(byte[])
     * @see #intersection(ByteList)
     * @see #difference(ByteList)
     * @see N#symmetricDifference(byte[], byte[])
     */
    @Override
    public ByteList symmetricDifference(final ByteList b) {
        return difference(b, true);
    }

    private ByteList difference(final ByteList b, final boolean symmetric) {
        if (N.isEmpty(b)) {
            return copy();
        }

        if (isEmpty()) {
            return symmetric ? b.copy() : new ByteList();
        }

        // Right-side survivors use their earliest positions, so a longer right
        // operand with duplicates cannot simply contribute its tail.
        if ((!symmetric || size >= b.size) && prefixMatches(b)) {
            return size <= b.size ? new ByteList() : copy(b.size, size);
        }

        final int[] counts = N.byteCounts(b.elementData, 0, b.size);
        int first = 0;

        while (first < size && counts[elementData[first] - Byte.MIN_VALUE] == 0) {
            first++;
        }

        // Copy an unmatched prefix in one block, or both inputs when they are disjoint.
        if (first == size) {
            if (!symmetric) {
                return copy();
            }

            final ByteList result = new ByteList(checkedCapacity((long) size + b.size));
            result.addAll(this);
            result.addAll(b);
            return result;
        }

        counts[elementData[first] - Byte.MIN_VALUE]--;
        int remaining = b.size - 1;
        final ByteList result = new ByteList(initialDifferenceCapacity(first, b.size));
        System.arraycopy(elementData, 0, result.elementData, 0, first);
        result.size = first;
        int next = first + 1;

        while (remaining > 0 && next < size) {
            final byte value = elementData[next++];
            final int key = value - Byte.MIN_VALUE;

            if (counts[key] > 0) {
                counts[key]--;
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
                final byte value = b.elementData[i];
                final int key = value - Byte.MIN_VALUE;

                if (counts[key] > 0) {
                    counts[key]--;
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
     * ByteList list = ByteList.of((byte) 1);
     * ByteList result = list.symmetricDifference(new byte[] {1, 2, 1});  // [1, 2]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(ByteList)
     * @see #intersection(byte[])
     * @see #difference(byte[])
     * @see N#symmetricDifference(byte[], byte[])
     */
    @Override
    public ByteList symmetricDifference(final byte[] b) {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 1, (byte) 3, (byte) 1);
     * int count = list.frequency((byte) 1);   // returns 3
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the number of occurrences, or zero if the value is absent
     */
    public int frequency(final byte valueToFind) {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 2);
     * list.indexOf((byte) 2);  // returns 1 (first occurrence)
     * list.indexOf((byte) 9);  // returns -1 (not found)
     *
     * new ByteList().indexOf((byte) 1);   // returns -1 (empty list)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the first matching index, or {@code -1} if the value is absent
     * @see #indexOf(byte, int)
     */
    public int indexOf(final byte valueToFind) {
        return indexOf(valueToFind, 0);
    }

    /**
     * Searches forward for {@code valueToFind} starting at {@code fromIndex} (inclusive).
     * A negative index starts the search at zero. An index at or beyond {@code size()} gives {@code -1}.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 2);
     * list.indexOf((byte) 2, 2);  // returns 3 (first occurrence at or after index 2)
     * list.indexOf((byte) 2, 0);  // returns 1
     * list.indexOf((byte) 2, 4);  // returns -1 (fromIndex >= size)
     *
     * list.indexOf((byte) 1, -5);   // returns 0 (negative fromIndex treated as 0)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param fromIndex the starting index (inclusive)
     * @return the first matching index at or after {@code fromIndex}, or {@code -1} if no match exists
     * @see #indexOf(byte)
     */
    public int indexOf(final byte valueToFind, final int fromIndex) {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 2);
     * list.lastIndexOf((byte) 2);  // returns 3 (last occurrence)
     * list.lastIndexOf((byte) 9);  // returns -1 (not found)
     *
     * new ByteList().lastIndexOf((byte) 1);   // returns -1 (empty list)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the last matching index, or {@code -1} if the value is absent
     * @see #lastIndexOf(byte, int)
     */
    public int lastIndexOf(final byte valueToFind) {
        return lastIndexOf(valueToFind, size - 1);
    }

    /**
     * Searches backward for {@code valueToFind} starting at {@code startIndexFromBack} (inclusive).
     * The starting index is measured from the beginning of the list. An index at or beyond
     * {@code size()} starts at the last element. A negative index gives {@code -1}.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 2);
     * list.lastIndexOf((byte) 2, 2);   // returns 1 (last occurrence at or before index 2)
     * list.lastIndexOf((byte) 2, 3);   // returns 3
     * list.lastIndexOf((byte) 2, 99);  // returns 3 (clamped to size-1)
     *
     * list.lastIndexOf((byte) 2, -1);   // returns -1 (negative start index)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param startIndexFromBack the starting index (inclusive)
     * @return the last matching index at or before {@code startIndexFromBack}, or {@code -1} if no match exists
     * @see #lastIndexOf(byte)
     */
    public int lastIndexOf(final byte valueToFind, final int startIndexFromBack) {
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
     * ByteList list = ByteList.of((byte) 5, (byte) 2, (byte) 8, (byte) 1, (byte) 9);
     * OptionalByte min = list.min();              // returns OptionalByte[1]
     * OptionalByte empty = new ByteList().min();  // returns OptionalByte.empty
     * }</pre>
     *
     * @return the minimum as an {@link OptionalByte}, or an empty optional if the list is empty
     * @see #min(int, int)
     */
    public OptionalByte min() {
        return size() == 0 ? OptionalByte.empty() : OptionalByte.of(N.min(elementData, 0, size));
    }

    /**
     * Returns the minimum of the range {@code [fromIndex, toIndex)}.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 5, (byte) 2, (byte) 8, (byte) 1, (byte) 9);
     * OptionalByte min = list.min(1, 4);  // returns min of [2, 8, 1] = OptionalByte[1]
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the minimum as an {@link OptionalByte}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #min()
     */
    public OptionalByte min(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalByte.empty() : OptionalByte.of(N.min(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the maximum of this list.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 5, (byte) 2, (byte) 8, (byte) 1, (byte) 9);
     * OptionalByte max = list.max();              // returns OptionalByte[9]
     * OptionalByte empty = new ByteList().max();  // returns OptionalByte.empty
     * }</pre>
     *
     * @return the maximum as an {@link OptionalByte}, or an empty optional if the list is empty
     * @see #max(int, int)
     */
    public OptionalByte max() {
        return size() == 0 ? OptionalByte.empty() : OptionalByte.of(N.max(elementData, 0, size));
    }

    /**
     * Returns the maximum of the range {@code [fromIndex, toIndex)}.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 5, (byte) 2, (byte) 8, (byte) 1, (byte) 9);
     * OptionalByte max = list.max(1, 4);  // returns max of [2, 8, 1] = OptionalByte[8]
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the maximum as an {@link OptionalByte}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #max()
     */
    public OptionalByte max(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalByte.empty() : OptionalByte.of(N.max(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the lower median of this list.
     * For an odd number of elements this is the middle value in ascending order.
     * For an even number it is the lower of the two middle values. The list is unchanged.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 4, (byte) 1, (byte) 3, (byte) 2);
     * byte median = list.lowerMedian().getAsByte();  // 2
     * }</pre>
     *
     * @return the lower median as an {@link OptionalByte}, or an empty optional if the list is empty
     * @see #lowerMedian(int, int)
     */
    public OptionalByte lowerMedian() {
        return lowerMedian(0, size);
    }

    /**
     * Returns the lower median of the range {@code [fromIndex, toIndex)}.
     * For an odd number of elements this is the middle value in ascending order.
     * For an even number it is the lower of the two middle values. The list is unchanged.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 4, (byte) 3, (byte) 1, (byte) 2);
     * byte median = list.lowerMedian(1, 3).getAsByte();  // 1
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the lower median as an {@link OptionalByte}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #lowerMedian()
     */
    public OptionalByte lowerMedian(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalByte.empty() : OptionalByte.of(N.lowerMedian(elementData, fromIndex, toIndex));
    }

    /**
     * Performs {@code action} on each element in list order until all elements have been
     * processed or the action throws. The action must not modify this list.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3);
     * int[] sum = {0};
     * list.forEach(b -> sum[0] += b);  // sum[0] is 6
     * }</pre>
     *
     * @param action the action to perform on each element
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @see #forEach(int, int, ByteConsumer)
     */
    public void forEach(final ByteConsumer action) throws IllegalArgumentException {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
     * ByteList forward = new ByteList();
     * list.forEach(1, 3, forward::add);  // forward is [2, 3]
     * ByteList backward = new ByteList();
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
    public void forEach(final int fromIndex, final int toIndex, final ByteConsumer action) throws IndexOutOfBoundsException, IllegalArgumentException {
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
     * Returns the first element as an {@link OptionalByte} without removing it.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2);
     * byte value = list.first().getAsByte();  // 1
     * }</pre>
     *
     * @return the first element, or an empty optional if this list is empty
     * @see #getFirst()
     * @see #last()
     */
    public OptionalByte first() {
        return size() == 0 ? OptionalByte.empty() : OptionalByte.of(elementData[0]);
    }

    /**
     * Returns the last element as an {@link OptionalByte} without removing it.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2);
     * byte value = list.last().getAsByte();  // 2
     * }</pre>
     *
     * @return the last element, or an empty optional if this list is empty
     * @see #getLast()
     * @see #first()
     */
    public OptionalByte last() {
        return size() == 0 ? OptionalByte.empty() : OptionalByte.of(elementData[size() - 1]);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 1, (byte) 2);
     * ByteList result = list.distinct(1, 4);  // [2, 1]
     * }</pre>
     */
    @Override
    public ByteList distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return of(N.distinct(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 1);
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
     * <p>Bytes are compared as signed values.</p>
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 2);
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
     * <p>Bytes are compared as signed values.</p>
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 2, (byte) 1, (byte) 1);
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
     * Bytes are compared as signed values.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 3, (byte) -1, (byte) 4, (byte) 1, (byte) 5);
     * list.parallelSort();   // list now contains [-1, 1, 3, 4, 5]
     *
     * ByteList single = ByteList.of((byte) 7);
     * single.parallelSort();   // single stays [7] (no-op for size <= 1)
     * }</pre>
     *
     * @see N#parallelSort(byte[], int, int)
     */
    public void parallelSort() {
        if (size > 1) {
            N.parallelSort(elementData, 0, size);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>Bytes are compared as signed values.</p>
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 1);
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
     * Bytes are compared as signed values.
     *
     * <p>The insertion point is the index of the first greater element in the list, or
     * {@code size()} if there is none.</p>
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 3, (byte) 5, (byte) 7, (byte) 9);
     * list.binarySearch((byte) 5);  // returns 2
     * list.binarySearch((byte) 6);  // returns -4 (insertion point would be 3)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return a matching index, or {@code -insertionPoint - 1} if the value is absent
     * @see #binarySearch(int, int, byte)
     */
    public int binarySearch(final byte valueToFind) {
        return N.binarySearch(elementData, 0, size(), valueToFind);
    }

    /**
     * Searches the range {@code [fromIndex, toIndex)} for {@code valueToFind} using binary search.
     * The range must be in ascending order as defined by {@link #sort()}. Otherwise the result
     * is undefined. If several elements match, any matching index may be returned.
     * Bytes are compared as signed values.
     *
     * <p>The insertion point is the index of the first greater element in the range, or
     * {@code toIndex} if there is none. A match and the insertion point both use indices
     * in the full list.</p>
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 3, (byte) 5, (byte) 7, (byte) 9);
     * list.binarySearch(1, 4, (byte) 5);  // returns 2 (found at index 2 within range [1, 4))
     * list.binarySearch(1, 4, (byte) 6);  // returns -4 (not found; insertion point would be index 3)
     *
     * list.binarySearch(0, 6, (byte) 5);   // throws IndexOutOfBoundsException (6 > size())
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param valueToFind the value to search for
     * @return a matching index, or {@code -insertionPoint - 1} if the value is absent
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #binarySearch(byte)
     */
    public int binarySearch(final int fromIndex, final int toIndex, final byte valueToFind) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.binarySearch(elementData, fromIndex, toIndex, valueToFind);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
     * list.rotate(1);  // list is now [4, 1, 2, 3]
     * }</pre>
     *
     * @see N#rotate(byte[], int)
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
     * list.swap(0, 3);  // list is now [4, 2, 3, 1]
     * }</pre>
     */
    @Override
    public void swap(final int i, final int j) throws IndexOutOfBoundsException {
        rangeCheck(i);
        rangeCheck(j);

        if (i != j) {
            final byte tmp = elementData[i];
            elementData[i] = elementData[j];
            elementData[j] = tmp;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2);
     * ByteList result = list.copy();  // [1, 2]
     * result.set(0, (byte) 2);  // list remains [1, 2]
     * }</pre>
     */
    @Override
    public ByteList copy() {
        return new ByteList(N.copyOfRange(elementData, 0, size));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
     * ByteList result = list.copy(1, 3);  // [2, 3]
     * }</pre>
     */
    @Override
    public ByteList copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return new ByteList(N.copyOfRange(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
     * ByteList alternate = list.copy(0, list.size(), 2);     // [1, 3]
     * ByteList reversed = list.copy(list.size(), -1, -1);  // [4, 3, 2, 1]
     * }</pre>
     *
     * @see N#copyOfRange(byte[], int, int, int)
     */
    @Override
    public ByteList copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException {
        return new ByteList(N.copyOfRange(elementData, checkedTraversalStart(fromIndex, toIndex), toIndex, step));
    }

    /**
     * {@inheritDoc}
     */
    @Beta
    @Override
    public ByteList trimToSize() {
        if (elementData.length > size) {
            elementData = size == 0 ? N.EMPTY_BYTE_ARRAY : N.copyOfRange(elementData, 0, size);
        }

        return this;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void clear() {
        if (size > 0) {
            N.fill(elementData, 0, size, (byte) 0);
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);
     * List<Byte> values = list.boxed(1, 3);  // [2, 3]
     * }</pre>
     */
    @Override
    public List<Byte> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.toList(elementData, fromIndex, toIndex);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2);
     * byte[] values = list.toArray();
     * values[0] = (byte) 2;  // list remains [1, 2]
     * }</pre>
     */
    @Override
    public byte[] toArray() {
        return N.copyOfRange(elementData, 0, size);
    }

    /**
     * Returns an independent {@link IntList} with the elements converted to {@code int} in list order.
     * The conversion preserves the sign of each {@code byte} value.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) -1);
     * IntList ints = list.toIntList();
     * ints.toArray();                      // returns [1, 2, -1] (sign preserved: byte -1 becomes int -1, not 255)
     *
     * new ByteList().toIntList().size();   // returns 0 (empty list)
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
            a[i] = elementData[i]; //NOSONAR
        }

        return IntList.of(a);
    }

    /**
     * {@inheritDoc}
     *
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <C extends Collection<Byte>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        checkFromToIndex(fromIndex, toIndex);
        return N.toCollection(elementData, fromIndex, toIndex, supplier);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Set<Byte> toSet(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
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
    public Multiset<Byte> toMultiset(final int fromIndex, final int toIndex, final IntFunction<Multiset<Byte>> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException {
        return super.toMultiset(fromIndex, toIndex, supplier);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * ByteIterator it = ByteList.of((byte) 1, (byte) 2).iterator();
     * byte first = it.nextByte();  // 1
     * }</pre>
     *
     * @return a {@link ByteIterator} that reads the elements in list order
     */
    @Override
    public ByteIterator iterator() {
        if (isEmpty()) {
            return ByteIterator.EMPTY;
        }

        return ByteIterator.of(elementData, 0, size);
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
     * int sum = list.stream()
     *     .filter(b -> b > 2)
     *     .map(b -> (byte) (b * 2))
     *     .sum();   // returns 24 (3*2 + 4*2 + 5*2)
     * }</pre>
     *
     * @return a sequential {@link ByteStream} of the list elements
     * @see #stream(int, int)
     */
    public ByteStream stream() {
        return ByteStream.of(elementData, 0, size());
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5, (byte) 6);
     * long count = list.stream(2, 5)
     *     .filter(b -> b % 2 == 0)
     *     .count();   // Counts even numbers in elements [3, 4, 5], result is 1
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a sequential {@link ByteStream} of the selected elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #stream()
     */
    public ByteStream stream(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return ByteStream.of(elementData, fromIndex, toIndex);
    }

    /**
     * Returns the first element without removing it. Use {@link #first()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 10, (byte) 20, (byte) 30);
     * list.getFirst();             // returns (byte) 10
     *
     * new ByteList().getFirst();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the first element
     * @throws NoSuchElementException if this list is empty
     * @see #getLast()
     * @see #removeFirst()
     */
    public byte getFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[0];
    }

    /**
     * Returns the last element without removing it. Use {@link #last()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 10, (byte) 20, (byte) 30);
     * list.getLast();             // returns (byte) 30
     *
     * new ByteList().getLast();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the last element
     * @throws NoSuchElementException if this list is empty
     * @see #getFirst()
     * @see #removeLast()
     */
    public byte getLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[size - 1];
    }

    /**
     * Inserts an element at the beginning of this list, shifting all existing elements
     * one position to the right. This takes linear time.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 2, (byte) 3);
     * list.addFirst((byte) 1);  // list is now [1, 2, 3]
     * list.getFirst();          // returns (byte) 1
     *
     * ByteList empty = new ByteList();
     * empty.addFirst((byte) 9);   // empty = [9]
     * }</pre>
     *
     * @param e the element to insert
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, byte)
     * @see #addLast(byte)
     */
    public void addFirst(final byte e) throws OutOfMemoryError {
        add(0, e);
    }

    /**
     * Appends an element to this list in amortized constant time.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2);
     * list.addLast((byte) 3);  // list is now [1, 2, 3]
     * list.getLast();          // returns (byte) 3
     *
     * ByteList empty = new ByteList();
     * empty.addLast((byte) 9);   // empty = [9]
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(byte)
     * @see #addFirst(byte)
     */
    public void addLast(final byte e) throws OutOfMemoryError {
        add(e);
    }

    /**
     * Removes and returns the first element, shifting all remaining elements
     * one position to the left. This takes linear time.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 10, (byte) 20, (byte) 30);
     * byte removed = list.removeFirst();  // returns (byte) 10 (list is now [20, 30])
     * list.size();                        // returns 2
     *
     * new ByteList().removeFirst();        // throws NoSuchElementException
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeLast()
     * @see #getFirst()
     */
    public byte removeFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return removeAt(0);
    }

    /**
     * Removes and returns the last element in constant time.
     *
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 10, (byte) 20, (byte) 30);
     * byte removed = list.removeLast();  // returns (byte) 30 (list is now [10, 20])
     * list.size();                       // returns 2
     *
     * new ByteList().removeLast();        // throws NoSuchElementException
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeFirst()
     * @see #getLast()
     */
    public byte removeLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        final byte oldValue = elementData[--size];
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
     * Returns {@code true} if {@code obj} is a {@code ByteList} with the same size and equal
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

        if (obj instanceof ByteList other) {
            return size == other.size && N.equals(elementData, 0, other.elementData, 0, size);
        }

        return false;
    }

    /**
     * Returns the elements in list order, enclosed in square brackets and separated
     * by a comma and a space. An empty list is represented by {@code []}.
     *
     * <pre>{@code
     * ByteList.of((byte) 1, (byte) 2, (byte) 1).toString();  // "[1, 2, 1]"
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
            elementData = new byte[Math.max(DEFAULT_CAPACITY, minCapacity)];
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

        if (!(a instanceof byte[] array) || sz < 0 || sz > array.length) {
            throw new InvalidObjectException(
                    "Invalid serialized ByteList: size=" + sz + ", elementData=" + (a == null ? "null" : a.getClass().getSimpleName()));
        }

        elementData = array.length == 0 ? N.EMPTY_BYTE_ARRAY : array;
        size = sz;
    }

}
