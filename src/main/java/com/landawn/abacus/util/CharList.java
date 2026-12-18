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
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.function.CharConsumer;
import com.landawn.abacus.util.function.CharPredicate;
import com.landawn.abacus.util.function.CharUnaryOperator;
import com.landawn.abacus.util.stream.CharStream;

/**
 * A resizable array of primitive {@code char} values. Indexed reads and writes
 * take constant time. Appending takes amortized constant time, and inserting or
 * removing an element shifts the following elements.
 *
 * <p>{@link #of(char...)} and the array constructors share storage with the input
 * until the list replaces its backing array. Use {@link #copyOf(char[])} for
 * independent storage. {@link #toArray()} and serialization include only the first
 * {@link #size()} elements, excluding unused capacity.</p>
 *
 * <p>Each element represents one UTF-16 code unit. Supplementary characters occupy
 * two entries. Operations such as reversing or sorting can separate surrogate pairs.
 * To obtain the text, pass {@link #toArray()} to the {@link String#String(char[])} constructor. The list's
 * {@link #toString()} includes brackets and separators.</p>
 *
 * <pre>{@code
 * CharList letters = CharList.of("ab1a".toCharArray());
 * letters.removeIf(ch -> !Character.isLetter(ch));
 * String text = new String(letters.toArray());  // "aba"
 * }</pre>
 *
 * <p>{@link #containsAll(CharList)} ignores duplicate counts.
 * {@link #intersection(CharList)}, {@link #difference(CharList)} and
 * {@link #symmetricDifference(CharList)} match occurrences one for one.</p>
 *
 * <p>This class is unsynchronized. Do not modify the list or a shared array while an
 * iterator or stream is reading it. Iterators do not detect concurrent modifications.</p>
 *
 * @see PrimitiveList
 * @see CharIterator
 * @see CharStream
 * @see String
 * @see StringBuilder
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see java.util.List
 * @see java.util.RandomAccess
 * @see java.io.Serializable
 */
public final class CharList extends PrimitiveList<Character, char[], CharList> {

    @Serial
    private static final long serialVersionUID = 7293826835233022514L;

    /** The number of distinct char values; used to map a non-negative random int to the full char range. */
    static final int BOUND = Character.MAX_VALUE + 1;

    /**
     * Use a membership bitmap of up to 8 KiB when the set side exceeds this threshold or
     * the probed side exceeds four times the threshold. Smaller operands use a direct
     * scan or an unboxed integer set.
     */
    private static final int BIT_SET_THRESHOLD = 64;

    /**
     * The array buffer into which the elements of the CharList are stored.
     */
    private char[] elementData = N.EMPTY_CHAR_ARRAY;

    /**
     * The size of the CharList (the number of elements it contains).
     */
    private int size = 0;

    /**
     * Constructs an empty list with zero initial capacity. The backing array grows as needed.
     *
     * <pre>{@code
     * CharList list = new CharList();
     * list.size();     // returns 0
     * list.isEmpty();  // returns true
     * list.add('a');   // list is now [a]
     * }</pre>
     */
    public CharList() {
    }

    /**
     * Constructs an empty list with the specified initial capacity.
     * Reserving space in advance can reduce the number of array allocations.
     *
     * <pre>{@code
     * CharList list = new CharList(100);  // capacity for 100 chars, but still empty
     * list.size();                        // returns 0
     * new CharList(-1);                   // throws IllegalArgumentException
     * }</pre>
     *
     * @param initialCapacity the number of elements the list can hold before it needs to grow
     * @throws IllegalArgumentException if {@code initialCapacity} is negative
     * @throws OutOfMemoryError if the backing array cannot be allocated
     */
    public CharList(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        elementData = initialCapacity == 0 ? N.EMPTY_CHAR_ARRAY : new char[initialCapacity];
    }

    /**
     * Constructs a list backed by {@code a} without copying it. The initial size is {@code a.length}.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(char[])} for an independent copy.
     *
     * <pre>{@code
     * char[] arr = {'a', 'b', 'c'};
     * CharList list = new CharList(arr);  // list is [a, b, c], backed by arr
     * arr[0] = 'x';                       // list is now [x, b, c] (shares array)
     * new CharList((char[]) null);        // throws IllegalArgumentException
     * }</pre>
     *
     * @param a the backing array
     * @throws IllegalArgumentException if {@code a} is {@code null}
     */
    public CharList(final char[] a) throws IllegalArgumentException {
        this(N.checkArgNotNull(a, cs.a), a.length);
    }

    /**
     * Constructs a list backed by {@code a} without copying it. Only the first {@code size}
     * elements belong to the list. The remaining positions are available for future additions.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(char[])} for an independent copy.
     *
     * <pre>{@code
     * char[] arr = {'a', 'b', 'c', 'd'};
     * CharList list = new CharList(arr, 2);  // list is [a, b] (only first 2 used)
     * list.size();                           // returns 2
     * new CharList(arr, 5);                  // throws IndexOutOfBoundsException (5 > arr.length)
     * }</pre>
     *
     * @param a the backing array
     * @param size the initial number of elements
     * @throws IllegalArgumentException if {@code a} is {@code null} or {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size > a.length}
     */
    public CharList(final char[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);
        N.checkFromIndexSize(0, size, a.length);

        elementData = a;
        this.size = size;
    }

    /**
     * Returns a list backed by the supplied array without copying it.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(char[])} for an independent copy.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');          // list is [a, b, c]
     * CharList empty = CharList.of();                      // empty = [] (empty)
     * CharList fromArr = CharList.of("hi".toCharArray());  // fromArr = [h, i]
     * }</pre>
     *
     * @param a the elements, or {@code null} for an empty list
     * @return a new list containing the supplied elements in order
     * @see #of(char[], int)
     */
    public static CharList of(final char... a) {
        return new CharList(N.nullToEmpty(a));
    }

    /**
     * Returns a list backed by the supplied array, with the first {@code size} elements in the list.
     * A {@code null} array has length zero for this operation.
     * The list and array share storage until the list replaces its backing array.
     * Use {@link #copyOf(char[])} for an independent copy.
     *
     * <pre>{@code
     * char[] arr = {'a', 'b', 'c'};
     * CharList list = CharList.of(arr, 2);  // list is [a, b]
     * CharList all = CharList.of(arr, 3);   // all = [a, b, c]
     * CharList.of(arr, 4);                  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param a the backing array, or {@code null} for an empty array
     * @param size the initial number of elements
     * @return a new list containing the first {@code size} elements
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} exceeds the length of the array
     * @see #of(char...)
     */
    public static CharList of(final char[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        return new CharList(N.nullToEmpty(a), size);
    }

    /**
     * Returns an independent copy of the array elements in their original order.
     * Use {@link #of(char...)} to share storage with the array.
     *
     * <pre>{@code
     * char[] arr = {'a', 'b', 'c'};
     * CharList list = CharList.copyOf(arr);    // list is [a, b, c]
     * arr[0] = 'x';                            // list is still [a, b, c] (defensive copy)
     * CharList empty = CharList.copyOf(null);  // empty = [] (empty)
     * }</pre>
     *
     * @param a the array to copy, or {@code null} for an empty list
     * @return a new list containing the copied elements
     * @see #copyOf(char[], int, int)
     */
    public static CharList copyOf(final char[] a) {
        return of(N.clone(a));
    }

    /**
     * Returns an independent copy of the elements in {@code a} from {@code fromIndex}
     * (inclusive) to {@code toIndex} (exclusive). This overload requires a non-null array.
     *
     * <pre>{@code
     * char[] arr = {'a', 'b', 'c', 'd'};
     * CharList list = CharList.copyOf(arr, 1, 3);   // list is [b, c]
     * CharList empty = CharList.copyOf(arr, 2, 2);  // empty = [] (empty range)
     * CharList.copyOf(arr, 0, 5);                   // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param a the array to copy from
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a new list containing the selected elements in order
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > a.length}
     * @see #copyOf(char[])
     */
    public static CharList copyOf(final char[] a, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);

        return of(N.copyOfRange(a, fromIndex, toIndex));
    }

    /**
     * Returns consecutive values from {@code startInclusive} to {@code endExclusive}
     * (exclusive) in steps of one. The result is empty if {@code startInclusive >= endExclusive}.
     *
     * <pre>{@code
     * CharList list = CharList.range('a', 'd');   // returns [a, b, c]
     * CharList one = CharList.range('a', 'b');    // returns [a]
     * CharList empty = CharList.range('a', 'a');  // returns [] (empty)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the end value (exclusive)
     * @return a new list containing the UTF-16 code units in the sequence
     * @see #rangeClosed(char, char)
     */
    public static CharList range(final char startInclusive, final char endExclusive) {
        return of(Array.range(startInclusive, endExclusive));
    }

    /**
     * Returns a sequence starting at {@code startInclusive} and advancing by {@code by}.
     * The sequence stops before reaching or crossing {@code endExclusive}. Equal endpoints
     * or a step pointing away from the endpoint give an empty list.
     *
     * <pre>{@code
     * CharList list = CharList.range('a', 'g', 2);   // returns [a, c, e]
     * CharList one = CharList.range('a', 'c', 5);    // returns [a]
     * CharList empty = CharList.range('a', 'a', 2);  // returns [] (empty)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the end value (exclusive)
     * @param by the signed, nonzero step between successive values
     * @return a new list containing the UTF-16 code units in the sequence
     * @throws IllegalArgumentException if {@code by} is zero
     * @see #rangeClosed(char, char, int)
     */
    public static CharList range(final char startInclusive, final char endExclusive, final int by) throws IllegalArgumentException {
        return of(Array.range(startInclusive, endExclusive, by));
    }

    /**
     * Returns consecutive values from {@code startInclusive} to {@code endInclusive}
     * (both inclusive) in steps of one. The result is empty if {@code startInclusive > endInclusive}.
     *
     * <pre>{@code
     * CharList list = CharList.rangeClosed('a', 'd');    // returns [a, b, c, d]
     * CharList one = CharList.rangeClosed('a', 'a');     // returns [a]
     * CharList digits = CharList.rangeClosed('0', '9');  // returns [0, 1, ..., 9]
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the end value (inclusive)
     * @return a new list containing the UTF-16 code units in the sequence
     * @see #range(char, char)
     */
    public static CharList rangeClosed(final char startInclusive, final char endInclusive) {
        return of(Array.rangeClosed(startInclusive, endInclusive));
    }

    /**
     * Returns a sequence starting at {@code startInclusive} and advancing by {@code by}.
     * The sequence includes {@code endInclusive} only if a step lands on it. Equal endpoints
     * produce a single element. A step pointing away from a different endpoint gives an empty list.
     *
     * <pre>{@code
     * CharList list = CharList.rangeClosed('a', 'g', 2);  // returns [a, c, e, g]
     * CharList one = CharList.rangeClosed('a', 'a', 2);   // returns [a]
     * CharList two = CharList.rangeClosed('a', 'd', 3);   // returns [a, d]
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the end value (inclusive)
     * @param by the signed, nonzero step between successive values
     * @return a new list containing the UTF-16 code units in the sequence
     * @throws IllegalArgumentException if {@code by} is zero
     * @see #range(char, char, int)
     */
    public static CharList rangeClosed(final char startInclusive, final char endInclusive, final int by) throws IllegalArgumentException {
        return of(Array.rangeClosed(startInclusive, endInclusive, by));
    }

    /**
     * Returns a new list containing {@code length} copies of {@code element}.
     *
     * <pre>{@code
     * CharList list = CharList.repeat('a', 3);   // returns [a, a, a]
     * CharList empty = CharList.repeat('a', 0);  // returns [] (empty)
     * CharList one = CharList.repeat('z', 1);    // returns [z]
     * }</pre>
     *
     * @param element the value to repeat
     * @param length the number of copies
     * @return a list of the requested length, empty if {@code length} is zero
     * @throws IllegalArgumentException if {@code length} is negative
     */
    public static CharList repeat(final char element, final int length) throws IllegalArgumentException {
        return of(Array.repeat(element, length));
    }

    /**
     * Returns a list of random {@code char} values across the full range of UTF-16 code units.
     *
     * <p>Random values come from {@link ThreadLocalRandom#current()}. For applications
     * that require unpredictable values, use {@link java.security.SecureRandom}.</p>
     *
     * <pre>{@code
     * CharList list = CharList.random(5);   // returns a list of 5 random chars, e.g. size() == 5
     * CharList empty = CharList.random(0);  // returns [] (empty)
     * CharList.random(-1);                  // throws NegativeArraySizeException
     * }</pre>
     *
     * @param length the number of values to generate
     * @return a new list of {@code length} random values
     * @throws NegativeArraySizeException if {@code length} is negative
     * @see #random(char, char, int)
     */
    public static CharList random(final int length) throws NegativeArraySizeException {
        if (length == 0) {
            return new CharList();
        }

        final char[] a = new char[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();

        for (int i = 0; i < length; i++) {
            a[i] = (char) random.nextInt(BOUND);
        }

        return of(a);
    }

    /**
     * Returns a list of random values drawn uniformly from {@code [startInclusive, endExclusive)}.
     * The bounds are checked even when {@code length} is zero.
     *
     * <p>Random values come from {@link ThreadLocalRandom#current()}. For applications
     * that require unpredictable values, use {@link java.security.SecureRandom}.</p>
     *
     * <pre>{@code
     * CharList list = CharList.random('a', 'z', 4);   // returns 4 random chars in ['a', 'z'), e.g. size() == 4
     * CharList empty = CharList.random('a', 'z', 0);  // returns [] (empty)
     * CharList.random('z', 'a', 3);                   // throws IllegalArgumentException (start >= end)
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
    public static CharList random(final char startInclusive, final char endExclusive, final int length)
            throws IllegalArgumentException, NegativeArraySizeException {
        if (startInclusive >= endExclusive) {
            throw new IllegalArgumentException("'startInclusive' (" + startInclusive + ") must be less than 'endExclusive' (" + endExclusive + ")");
        }

        if (length == 0) {
            return new CharList();
        }

        final char[] a = new char[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();
        final int mod = endExclusive - startInclusive;

        for (int i = 0; i < length; i++) {
            a[i] = (char) (random.nextInt(mod) + startInclusive);
        }

        return of(a);
    }

    /**
     * Returns a list of characters sampled from {@code candidates} with replacement.
     * Each position is equally likely, so repeating a character increases its probability.
     *
     * <p>Random values come from {@link ThreadLocalRandom#current()}. For applications
     * that require unpredictable values, use {@link java.security.SecureRandom}.</p>
     *
     * <pre>{@code
     * char[] candidates = {'a', 'b', 'c'};
     * CharList list = CharList.random(candidates, 5);   // returns 5 chars, each one of 'a'/'b'/'c'
     * CharList empty = CharList.random(candidates, 0);  // returns [] (empty)
     * CharList.random(new char[0], 3);                  // throws IllegalArgumentException (empty candidates)
     * }</pre>
     *
     * @param candidates the characters to sample
     * @param length the number of values to generate
     * @return a new list of {@code length} random values
     * @throws IllegalArgumentException if {@code candidates} is {@code null}, is empty,
     *         or has length {@code Integer.MAX_VALUE}
     * @throws NegativeArraySizeException if {@code length} is negative
     * @see #random(int)
     */
    public static CharList random(final char[] candidates, final int length) throws IllegalArgumentException, NegativeArraySizeException {
        if (N.isEmpty(candidates)) {
            throw new IllegalArgumentException("'candidates' cannot be null or empty");
        } else if (candidates.length == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("'candidates' cannot have exactly Integer.MAX_VALUE elements");
        } else if (candidates.length == 1) {
            // Validate len BEFORE the shortcut: Array.repeat rejects a negative length with
            // IllegalArgumentException, so without this the exception type depended on how many candidates
            // were supplied - one candidate gave IllegalArgumentException, two or more the documented
            // NegativeArraySizeException that the random(int) and random(char, char, int) siblings throw.
            if (length < 0) {
                throw new NegativeArraySizeException(String.valueOf(length));
            }

            return repeat(candidates[0], length);
        }

        if (length == 0) {
            return new CharList();
        }

        final int n = candidates.length;
        final char[] a = new char[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();

        for (int i = 0; i < length; i++) {
            a[i] = candidates[random.nextInt(n)];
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
    public char[] internalArray() {
        return elementData;
    }

    /**
     * Returns the element at {@code index}.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');
     * char c = list.get(0);  // returns 'a'
     * char d = list.get(2);  // returns 'c'
     * list.get(3);           // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to read
     * @return the element at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public char get(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        return elementData[index];
    }

    /**
     * Replaces the element at {@code index} and returns its previous value.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');
     * char old = list.set(1, 'x');  // returns 'b', list is now [a, x, c]
     * list.set(3, 'z');             // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to replace
     * @param e the new value
     * @return the previous value at the specified index
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public char set(final int index, final char e) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final char oldValue = elementData[index];

        elementData[index] = e;

        return oldValue;
    }

    /**
     * Appends an element to this list in amortized constant time.
     * If the backing array is full, the list copies its elements into a larger array.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b');
     * list.add('c');  // list is now [a, b, c]
     * list.add('d');  // list is now [a, b, c, d]
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, char)
     */
    public void add(final char e) throws OutOfMemoryError {
        ensureCapacity(size + 1);

        elementData[size++] = e;
    }

    /**
     * Inserts an element at {@code index}, shifting subsequent elements one position to the right.
     * An index of {@code size()} appends the element.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'c');
     * list.add(1, 'b');   // list is now [a, b, c]
     * list.add(0, 'x');   // list is now [x, a, b, c]
     * list.add(10, 'z');  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the insertion index, from zero through {@code size()}
     * @param e the element to insert
     * @throws IndexOutOfBoundsException if {@code index < 0 || index > size()}
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(char)
     */
    public void add(final int index, final char e) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * CharList list = CharList.of('a', 'b');
     * list.addAll(CharList.of('b', 'a'));  // list is now [a, b, b, a]
     * }</pre>
     */
    @Override
    public boolean addAll(final CharList c) throws OutOfMemoryError {
        return addAll(size, c);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b');
     * list.addAll(1, CharList.of('b', 'a'));  // list is now [a, b, a, b]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final CharList c) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * CharList list = CharList.of('a', 'b');
     * list.addAll(new char[] {'b', 'a'});  // list is now [a, b, b, a]
     * }</pre>
     */
    @Override
    public boolean addAll(final char[] a) throws OutOfMemoryError {
        return addAll(size, a);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b');
     * list.addAll(1, new char[] {'b', 'a'});  // list is now [a, b, a, b]
     * }</pre>
     */
    @Override
    public boolean addAll(final int index, final char[] a) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * CharList list = CharList.of('a', 'b', 'a', 'c');
     * boolean removed = list.remove('a');   // returns true, list is now [b, a, c]
     * boolean notFound = list.remove('z');  // returns false, list unchanged
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if an occurrence was removed, {@code false} otherwise
     * @see #removeAllOccurrences(char)
     */
    public boolean remove(final char e) {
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
     * CharList list = CharList.of('a', 'b', 'a', 'c', 'a');
     * boolean removed = list.removeAllOccurrences('a');   // returns true, list is now [b, c]
     * boolean notFound = list.removeAllOccurrences('z');  // returns false, list unchanged
     * }</pre>
     *
     * @param e the value to remove
     * @return {@code true} if any occurrences were removed, {@code false} otherwise
     * @see #remove(char)
     */
    public boolean removeAllOccurrences(final char e) {
        int w = indexOf(e);

        if (w < 0) {
            return false;
        }

        for (int i = w + 1; i < size; i++) {
            if (elementData[i] != e) {
                elementData[w++] = elementData[i];
            }
        }

        N.fill(elementData, w, size, (char) 0);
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
     * CharList list = CharList.of('a', 'b', 'a');
     * list.removeAll(CharList.of('a'));  // list is now [b]
     * }</pre>
     *
     * @see #difference(CharList)
     * @see #retainAll(CharList)
     */
    @Override
    public boolean removeAll(final CharList c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return batchRemove(c, false) > 0;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'a');
     * list.removeAll(new char[] {'a'});  // list is now [b]
     * }</pre>
     *
     * @see #difference(char[])
     * @see #retainAll(char[])
     */
    @Override
    public boolean removeAll(final char[] a) {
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
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * boolean removed = list.removeIf(c -> c > 'b');   // returns true, list is now [a, b]
     * boolean noChange = list.removeIf(c -> c > 'z');  // returns false, list unchanged
     * }</pre>
     *
     * @param p the predicate that selects elements to remove
     * @return {@code true} if any elements were removed, {@code false} otherwise
     * @throws IllegalArgumentException if {@code p} is {@code null}
     * @see #replaceIf(CharPredicate, char)
     */
    public boolean removeIf(final CharPredicate p) throws IllegalArgumentException {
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

        N.fill(elementData, w, size, (char) 0);
        size = w;

        return true;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('b', 'a', 'b', 'a');
     * list.removeDuplicates();  // list is now [b, a]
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
                final char ch = elementData[i];
                int j = 0;

                while (j <= idx && elementData[j] != ch) {
                    j++;
                }

                if (j > idx) {
                    elementData[++idx] = ch;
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
            N.fill(elementData, idx + 1, size, (char) 0);

            size = idx + 1;
            return true;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'a');
     * list.retainAll(CharList.of('a'));  // list is now [a, a]
     * }</pre>
     *
     * @see #intersection(CharList)
     * @see #removeAll(CharList)
     */
    @Override
    public boolean retainAll(final CharList c) {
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
     * CharList list = CharList.of('a', 'b', 'a');
     * list.retainAll(new char[] {'a'});  // list is now [a, a]
     * }</pre>
     *
     * @see #intersection(char[])
     * @see #removeAll(char[])
     */
    @Override
    public boolean retainAll(final char[] a) {
        if (N.isEmpty(a)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return retainAll(CharList.of(a));
    }

    // Check whether the shorter list is a prefix of the longer one. Two views of
    // the same array always qualify because both start at index zero.
    private boolean prefixMatches(final CharList other) {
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
    private int batchRemove(final CharList c, final boolean complement) {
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

        final char[] elementData = this.elementData;//NOSONAR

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
            N.fill(elementData, w, size, (char) 0);

            size = w;
        }

        return numRemoved;
    }

    /**
     * Removes and returns the element at {@code index}, shifting subsequent elements
     * one position to the left. Use {@link #remove(char)} to remove an element by value.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');
     * char removed = list.removeAt(1);  // returns 'b', list is now [a, c]
     * list.removeAt(5);                 // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to remove
     * @return the removed element
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     * @see #removeAllAt(int...)
     */
    public char removeAt(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final char oldValue = elementData[index];

        fastRemove(index);

        return oldValue;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * list.removeAllAt(3, 1, 1);  // list is now [a, c]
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
        N.fill(elementData, newSize, size, (char) 0);
        size = newSize;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * list.removeRange(1, 3);  // list is now [a, d]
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

        N.fill(elementData, newSize, size, (char) 0);

        this.size = newSize;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * list.moveRange(0, 2, 2);  // list is now [c, d, a, b]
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
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * list.replaceRange(1, 3, CharList.of('a'));  // list is now [a, a, d]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final CharList replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * list.replaceRange(1, 3, new char[] {'a'});  // list is now [a, a, d]
     * }</pre>
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final char[] replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
        if (N.isEmpty(replacement)) {
            removeRange(fromIndex, toIndex);
            return;
        }

        checkFromToIndex(fromIndex, toIndex);
        replaceRangeInternal(fromIndex, toIndex, replacement, replacement.length);
    }

    private void replaceRangeInternal(final int fromIndex, final int toIndex, final char[] replacement, final int replacementSize) {
        final int newSize = checkedCapacity((long) size - (toIndex - fromIndex) + replacementSize);
        final char[] dest = newSize > elementData.length ? new char[calNewCapacity(newSize, elementData.length)] : elementData;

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
            N.fill(dest, newSize, size, (char) 0);
        }

        elementData = dest;
        size = newSize;
    }

    /**
     * Replaces every occurrence of {@code oldVal} with {@code newVal}.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'a', 'c');
     * int count = list.replaceAll('a', 'x');  // returns 2, list is now [x, b, x, c]
     * int none = list.replaceAll('z', 'y');   // returns 0, list unchanged
     * }</pre>
     *
     * @param oldVal the value to find
     * @param newVal the replacement value
     * @return the number of matches, even if the old and new values compare equal
     * @see #replaceIf(CharPredicate, char)
     */
    public int replaceAll(final char oldVal, final char newVal) {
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
     * CharList list = CharList.of('a', 'b', 'c');
     * list.replaceAll(c -> Character.toUpperCase(c));  // list is now [A, B, C]
     * new CharList().replaceAll(c -> c);               // empty list unchanged
     * }</pre>
     *
     * @param operator the function applied to each element
     * @throws IllegalArgumentException if {@code operator} is {@code null}
     */
    public void replaceAll(final CharUnaryOperator operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        for (int i = 0, len = size(); i < len; i++) {
            elementData[i] = operator.applyAsChar(elementData[i]);
        }
    }

    /**
     * Replaces each element that satisfies {@code predicate} with {@code newValue}.
     * Elements are tested and replaced in list order. If the predicate throws, earlier
     * replacements remain in the list.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * boolean replaced = list.replaceIf(c -> c > 'b', 'z');  // returns true, list is now [a, b, z, z]
     * boolean noChange = list.replaceIf(c -> c > 'z', 'x');  // returns false, list unchanged
     * }</pre>
     *
     * @param predicate the predicate that selects elements to replace
     * @param newValue the replacement value
     * @return {@code true} if any element matched, even if its value was already {@code newValue},
     *         {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see #removeIf(CharPredicate)
     * @see #replaceAll(char, char)
     */
    public boolean replaceIf(final CharPredicate predicate, final char newValue) throws IllegalArgumentException {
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
     * CharList list = CharList.of('a', 'b', 'c');
     * list.fill('x');            // list is now [x, x, x]
     * new CharList().fill('x');  // empty list unchanged
     * }</pre>
     *
     * @param value the value to store
     * @see #fill(int, int, char)
     */
    public void fill(final char value) {
        fill(0, size(), value);
    }

    /**
     * Replaces every element in {@code [fromIndex, toIndex)} with {@code value}.
     * Elements outside the range are unchanged.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * list.fill(1, 3, 'x');  // list is now [a, x, x, d]
     * list.fill(0, 5, 'z');  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param value the value to store
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #fill(char)
     */
    public void fill(final int fromIndex, final int toIndex, final char value) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        N.fill(elementData, fromIndex, toIndex, value);
    }

    /**
     * Returns {@code true} if this list contains {@code valueToFind}.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');
     * boolean has = list.contains('b');      // returns true
     * boolean missing = list.contains('z');  // returns false
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return {@code true} if the value occurs at least once, {@code false} otherwise
     * @see #indexOf(char)
     */
    public boolean contains(final char valueToFind) {
        return indexOf(valueToFind) >= 0;
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'a');
     * list.containsAny(CharList.of('b', 'a'));  // true
     * }</pre>
     *
     * @see #disjoint(CharList)
     */
    @Override
    public boolean containsAny(final CharList c) {
        return !disjoint(c);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'a');
     * list.containsAny(new char[] {'b', 'a'});  // true
     * }</pre>
     *
     * @see #disjoint(char[])
     */
    @Override
    public boolean containsAny(final char[] a) {
        return !disjoint(a);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b');
     * list.containsAll(CharList.of('a', 'a'));  // true
     * }</pre>
     *
     * @see #containsAny(CharList)
     */
    @Override
    public boolean containsAll(final CharList c) {
        if (N.isEmpty(c) || (size >= c.size && prefixMatches(c))) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        if (needToSet(size(), c.size())) {
            // Match batchRemove/disjoint: also use the unboxed presence bit set when the probed side is large.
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
     * CharList list = CharList.of('a', 'b');
     * list.containsAll(new char[] {'a', 'a'});  // true
     * }</pre>
     *
     * @see #containsAny(char[])
     */
    @Override
    public boolean containsAll(final char[] a) {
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
     * CharList list = CharList.of('a', 'a');
     * list.disjoint(CharList.of('b'));  // true
     * }</pre>
     *
     * @see #containsAny(CharList)
     */
    @Override
    public boolean disjoint(final CharList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return true;
        }

        if (elementData[0] == c.elementData[0]) {
            return false;
        }

        final CharList smaller = size <= c.size() ? this : c;
        final CharList larger = smaller == this ? c : this;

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
     * CharList list = CharList.of('a', 'a');
     * list.disjoint(new char[] {'b'});  // true
     * }</pre>
     *
     * @see #containsAny(char[])
     */
    @Override
    public boolean disjoint(final char[] b) {
        if (isEmpty() || N.isEmpty(b)) {
            return true;
        }

        return disjoint(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'a');
     * CharList result = list.intersection(CharList.of('b', 'a'));  // [a, b]
     * }</pre>
     *
     * @see #intersection(char[])
     * @see #difference(CharList)
     * @see #symmetricDifference(CharList)
     * @see N#intersection(char[], char[])
     */
    @Override
    public CharList intersection(final CharList b) {
        if (isEmpty() || N.isEmpty(b)) {
            return new CharList();
        }

        if (prefixMatches(b)) {
            return copy(0, Math.min(size, b.size));
        }

        if (size < b.size / 4) {
            return selectOccurrences(b, true);
        }

        final Counts16 counts = b.countOccurrences(0, b.size, size);
        int remaining = b.size;
        final CharList result = new CharList(N.min(9, size, b.size));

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
     * CharList list = CharList.of('a', 'b', 'a');
     * CharList result = list.intersection(new char[] {'b', 'a'});  // [a, b]
     * }</pre>
     *
     * @see #intersection(CharList)
     * @see #difference(char[])
     * @see #symmetricDifference(char[])
     * @see N#intersection(char[], char[])
     */
    @Override
    public CharList intersection(final char[] b) {
        if (isEmpty()) {
            return new CharList();
        }

        if (N.isEmpty(b)) {
            return new CharList();
        }

        return intersection(of(b));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'a');
     * CharList result = list.difference(CharList.of('a'));  // [b, a]
     * }</pre>
     *
     * @see #difference(char[])
     * @see #intersection(CharList)
     * @see #symmetricDifference(CharList)
     * @see N#difference(char[], char[])
     */
    @Override
    public CharList difference(final CharList b) {
        return difference(b, false);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'a');
     * CharList result = list.difference(new char[] {'a'});  // [b, a]
     * }</pre>
     *
     * @see #difference(CharList)
     * @see #intersection(char[])
     * @see #symmetricDifference(char[])
     * @see N#difference(char[], char[])
     */
    @Override
    public CharList difference(final char[] b) {
        if (isEmpty()) {
            return new CharList();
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
     * CharList list = CharList.of('a');
     * CharList result = list.symmetricDifference(CharList.of('a', 'b', 'a'));  // [a, b]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(char[])
     * @see #intersection(CharList)
     * @see #difference(CharList)
     * @see N#symmetricDifference(char[], char[])
     */
    @Override
    public CharList symmetricDifference(final CharList b) {
        return difference(b, true);
    }

    private CharList difference(final CharList b, final boolean symmetric) {
        if (N.isEmpty(b)) {
            return copy();
        }

        if (isEmpty()) {
            return symmetric ? b.copy() : new CharList();
        }

        // On the right, unmatched copies come from the earliest positions, so a
        // longer right operand with duplicates cannot simply contribute its tail.
        if ((!symmetric || size >= b.size) && prefixMatches(b)) {
            return size <= b.size ? new CharList() : copy(b.size, size);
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

            final CharList result = new CharList(checkedCapacity((long) size + b.size));
            result.addAll(this);
            result.addAll(b);
            return result;
        }

        int remaining = b.size - 1;
        final CharList result = new CharList(initialDifferenceCapacity(first, b.size));
        System.arraycopy(elementData, 0, result.elementData, 0, first);
        result.size = first;
        int next = first + 1;

        while (remaining > 0 && next < size) {
            final char value = elementData[next++];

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
                final char value = b.elementData[i];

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
    private CharList selectOccurrences(final CharList b, final boolean keepMatches) {
        final Counts16 counts = countOccurrences(0, size, b.size);
        int unmatched = size;

        for (int i = 0; i < b.size; i++) {
            if (counts.take(b.elementData[i]) && --unmatched == 0) {
                return keepMatches ? copy() : new CharList();
            }
        }

        if (unmatched == size) {
            return keepMatches ? new CharList() : copy();
        }

        final char[] result = new char[keepMatches ? size - unmatched : unmatched];

        for (int i = size, write = result.length; write > 0;) {
            final char value = elementData[--i];

            if (counts.take(value) != keepMatches) {
                result[--write] = value;
            }
        }

        return of(result);
    }

    private Counts16 countOccurrences(final int fromIndex, final int toIndex, final int probes) {
        final char[] values = elementData;
        final int length = toIndex - fromIndex;
        int min = values[fromIndex];
        int max = min;

        // If the ends already span most of the domain, skip the range scan.
        if (length > Counts16.BATCH_THRESHOLD && Math.abs(min - values[toIndex - 1]) >= BOUND / 2) {
            min = Character.MIN_VALUE;
            max = Character.MAX_VALUE;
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
     * CharList list = CharList.of('a');
     * CharList result = list.symmetricDifference(new char[] {'a', 'b', 'a'});  // [a, b]
     * }</pre>
     *
     * @throws OutOfMemoryError {@inheritDoc}
     * @see #symmetricDifference(CharList)
     * @see #intersection(char[])
     * @see #difference(char[])
     * @see N#symmetricDifference(char[], char[])
     */
    @Override
    public CharList symmetricDifference(final char[] b) {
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
     * CharList list = CharList.of('a', 'b', 'a', 'c', 'a');
     * int count = list.frequency('a');  // returns 3
     * int none = list.frequency('z');   // returns 0
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the number of occurrences, or zero if the value is absent
     */
    public int frequency(final char valueToFind) {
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
     * CharList list = CharList.of('a', 'b', 'c', 'b');
     * int idx = list.indexOf('b');      // returns 1
     * int missing = list.indexOf('z');  // returns -1
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the first matching index, or {@code -1} if the value is absent
     * @see #indexOf(char, int)
     */
    public int indexOf(final char valueToFind) {
        return indexOf(valueToFind, 0);
    }

    /**
     * Searches forward for {@code valueToFind} starting at {@code fromIndex} (inclusive).
     * A negative index starts the search at zero. An index at or beyond {@code size()} gives {@code -1}.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c', 'b');
     * int idx = list.indexOf('b', 2);      // returns 3 (search starts at index 2)
     * int missing = list.indexOf('a', 1);  // returns -1 (no 'a' at or after index 1)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param fromIndex the starting index (inclusive)
     * @return the first matching index at or after {@code fromIndex}, or {@code -1} if no match exists
     * @see #indexOf(char)
     */
    public int indexOf(final char valueToFind, final int fromIndex) {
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
     * CharList list = CharList.of('a', 'b', 'c', 'b');
     * int idx = list.lastIndexOf('b');      // returns 3
     * int missing = list.lastIndexOf('z');  // returns -1
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the last matching index, or {@code -1} if the value is absent
     * @see #lastIndexOf(char, int)
     */
    public int lastIndexOf(final char valueToFind) {
        return lastIndexOf(valueToFind, size - 1);
    }

    /**
     * Searches backward for {@code valueToFind} starting at {@code startIndexFromBack} (inclusive).
     * The starting index is measured from the beginning of the list. An index at or beyond
     * {@code size()} starts at the last element. A negative index gives {@code -1}.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c', 'b');
     * int idx = list.lastIndexOf('b', 2);      // returns 1 (searching back from index 2)
     * int missing = list.lastIndexOf('c', 1);  // returns -1 (no 'c' at or before index 1)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param startIndexFromBack the starting index (inclusive)
     * @return the last matching index at or before {@code startIndexFromBack}, or {@code -1} if no match exists
     * @see #lastIndexOf(char)
     */
    public int lastIndexOf(final char valueToFind, final int startIndexFromBack) {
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
     * Values are compared by UTF-16 code unit.
     *
     * <pre>{@code
     * CharList list = CharList.of('e', 'b', 'h', 'a', 'i');
     * OptionalChar min = list.min();              // returns OptionalChar['a']
     * OptionalChar empty = new CharList().min();  // returns OptionalChar.empty
     * }</pre>
     *
     * @return the minimum as an {@link OptionalChar}, or an empty optional if the list is empty
     * @see #min(int, int)
     */
    public OptionalChar min() {
        return size() == 0 ? OptionalChar.empty() : OptionalChar.of(N.min(elementData, 0, size));
    }

    /**
     * Returns the minimum of the range {@code [fromIndex, toIndex)}.
     * Values are compared by UTF-16 code unit.
     *
     * <pre>{@code
     * CharList list = CharList.of('e', 'b', 'h', 'a', 'i');
     * OptionalChar min = list.min(1, 4);  // returns min of [b, h, a] = OptionalChar['a']
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the minimum as an {@link OptionalChar}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #min()
     */
    public OptionalChar min(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalChar.empty() : OptionalChar.of(N.min(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the maximum of this list.
     * Values are compared by UTF-16 code unit.
     *
     * <pre>{@code
     * CharList list = CharList.of('e', 'b', 'h', 'a', 'i');
     * OptionalChar max = list.max();              // returns OptionalChar['i']
     * OptionalChar empty = new CharList().max();  // returns OptionalChar.empty
     * }</pre>
     *
     * @return the maximum as an {@link OptionalChar}, or an empty optional if the list is empty
     * @see #max(int, int)
     */
    public OptionalChar max() {
        return size() == 0 ? OptionalChar.empty() : OptionalChar.of(N.max(elementData, 0, size));
    }

    /**
     * Returns the maximum of the range {@code [fromIndex, toIndex)}.
     * Values are compared by UTF-16 code unit.
     *
     * <pre>{@code
     * CharList list = CharList.of('e', 'b', 'h', 'a', 'i');
     * OptionalChar max = list.max(1, 4);  // returns max of [b, h, a] = OptionalChar['h']
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the maximum as an {@link OptionalChar}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #max()
     */
    public OptionalChar max(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalChar.empty() : OptionalChar.of(N.max(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the lower median of this list.
     * For an odd number of elements this is the middle value in ascending order.
     * For an even number it is the lower of the two middle values. The list is unchanged.
     * Values are compared by UTF-16 code unit.
     *
     * <pre>{@code
     * CharList list = CharList.of('d', 'a', 'c', 'b');
     * char median = list.lowerMedian().getAsChar();  // 'b'
     * }</pre>
     *
     * @return the lower median as an {@link OptionalChar}, or an empty optional if the list is empty
     * @see #lowerMedian(int, int)
     */
    public OptionalChar lowerMedian() {
        return size() == 0 ? OptionalChar.empty() : OptionalChar.of(N.lowerMedian(elementData, 0, size));
    }

    /**
     * Returns the lower median of the range {@code [fromIndex, toIndex)}.
     * For an odd number of elements this is the middle value in ascending order.
     * For an even number it is the lower of the two middle values. The list is unchanged.
     * Values are compared by UTF-16 code unit.
     *
     * <pre>{@code
     * CharList list = CharList.of('d', 'c', 'a', 'b');
     * char median = list.lowerMedian(1, 3).getAsChar();  // 'a'
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return the lower median as an {@link OptionalChar}, or an empty optional if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #lowerMedian()
     */
    public OptionalChar lowerMedian(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalChar.empty() : OptionalChar.of(N.lowerMedian(elementData, fromIndex, toIndex));
    }

    /**
     * Performs {@code action} on each element in list order until all elements have been
     * processed or the action throws. The action must not modify this list.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');
     * StringBuilder sb = new StringBuilder();
     * list.forEach(sb::append);   // sb is now "abc"
     * }</pre>
     *
     * @param action the action to perform on each element
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @see #forEach(int, int, CharConsumer)
     */
    public void forEach(final CharConsumer action) throws IllegalArgumentException {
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
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * CharList forward = new CharList();
     * list.forEach(1, 3, forward::add);  // forward is [b, c]
     * CharList backward = new CharList();
     * list.forEach(list.size(), -1, backward::add);  // backward is [d, c, b, a]
     * }</pre>
     *
     * @param fromIndex the inclusive starting index, from zero through {@code size()}
     * @param toIndex the exclusive end, from {@code -1} through {@code size()}
     * @param action the action to perform on each element
     * @throws IndexOutOfBoundsException if either endpoint is outside its allowed range
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @see #copy(int, int, int)
     */
    public void forEach(final int fromIndex, final int toIndex, final CharConsumer action) throws IndexOutOfBoundsException, IllegalArgumentException {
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
     * Returns the first element as an {@link OptionalChar} without removing it.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');
     * char f = list.first().getAsChar();                   // returns 'a'
     * boolean empty = new CharList().first().isPresent();  // returns false
     * }</pre>
     *
     * @return the first element, or an empty optional if this list is empty
     * @see #getFirst()
     * @see #last()
     */
    public OptionalChar first() {
        return size() == 0 ? OptionalChar.empty() : OptionalChar.of(elementData[0]);
    }

    /**
     * Returns the last element as an {@link OptionalChar} without removing it.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');
     * char l = list.last().getAsChar();                    // returns 'c'
     * boolean empty = new CharList().last().isPresent();  // returns false
     * }</pre>
     *
     * @return the last element, or an empty optional if this list is empty
     * @see #getLast()
     * @see #first()
     */
    public OptionalChar last() {
        return size() == 0 ? OptionalChar.empty() : OptionalChar.of(elementData[size() - 1]);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'a', 'b');
     * CharList result = list.distinct(1, 4);  // [b, a]
     * }</pre>
     */
    @Override
    public CharList distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return of(N.distinct(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'a');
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
     * <p>Elements are ordered by UTF-16 code unit.</p>
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'b');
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
     * <p>Elements are ordered by UTF-16 code unit.</p>
     *
     * <pre>{@code
     * CharList list = CharList.of('b', 'a', 'a');
     * list.sort();  // list is now [a, a, b]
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
     * Elements are ordered by UTF-16 code unit.
     *
     * <pre>{@code
     * CharList list = CharList.of('c', 'a', 'b');
     * list.parallelSort();   // list is now [a, b, c]
     * }</pre>
     *
     * @see N#parallelSort(char[], int, int)
     */
    public void parallelSort() {
        if (size > 1) {
            N.parallelSort(elementData, 0, size);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>Elements are ordered by descending UTF-16 code unit.</p>
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'a');
     * list.reverseSort();  // list is now [b, a, a]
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
     * Elements are ordered by UTF-16 code unit.
     *
     * <p>The insertion point is the index of the first greater element in the list, or
     * {@code size()} if there is none.</p>
     *
     * <pre>{@code
     * CharList sorted = CharList.of('a', 'c', 'e', 'g');
     * int found = sorted.binarySearch('e');     // returns 2
     * int notFound = sorted.binarySearch('b');  // returns -2 (would insert at index 1)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return a matching index, or {@code -insertionPoint - 1} if the value is absent
     * @see #binarySearch(int, int, char)
     */
    public int binarySearch(final char valueToFind) {
        return N.binarySearch(elementData, 0, size(), valueToFind);
    }

    /**
     * Searches the range {@code [fromIndex, toIndex)} for {@code valueToFind} using binary search.
     * The range must be in ascending order as defined by {@link #sort()}. Otherwise the result
     * is undefined. If several elements match, any matching index may be returned.
     * Elements are ordered by UTF-16 code unit.
     *
     * <p>The insertion point is the index of the first greater element in the range, or
     * {@code toIndex} if there is none. A match and the insertion point both use indices
     * in the full list.</p>
     *
     * <pre>{@code
     * CharList sorted = CharList.of('a', 'c', 'e', 'g');
     * int found = sorted.binarySearch(0, 4, 'e');     // returns 2
     * int notFound = sorted.binarySearch(0, 4, 'b');  // returns -2 (would insert at index 1)
     * int inRange = sorted.binarySearch(2, 4, 'b');   // returns -3 (insertion point 2)
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @param valueToFind the value to search for
     * @return a matching index, or {@code -insertionPoint - 1} if the value is absent
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #binarySearch(char)
     */
    public int binarySearch(final int fromIndex, final int toIndex, final char valueToFind) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.binarySearch(elementData, fromIndex, toIndex, valueToFind);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * list.reverse();  // list is now [d, c, b, a]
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
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * list.reverse(1, 3);  // list is now [a, c, b, d]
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
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * list.rotate(1);  // list is now [d, a, b, c]
     * }</pre>
     *
     * @see N#rotate(char[], int)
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
     * CharList list = CharList.of('a', 'b', 'c', 'd');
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
     * CharList list = CharList.of('a', 'b', 'c', 'd');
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
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * list.swap(0, 3);  // list is now [d, b, c, a]
     * }</pre>
     */
    @Override
    public void swap(final int i, final int j) throws IndexOutOfBoundsException {
        rangeCheck(i);
        rangeCheck(j);

        if (i != j) {
            final char tmp = elementData[i];
            elementData[i] = elementData[j];
            elementData[j] = tmp;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b');
     * CharList result = list.copy();  // [a, b]
     * result.set(0, 'b');  // list remains [a, b]
     * }</pre>
     */
    @Override
    public CharList copy() {
        return new CharList(N.copyOfRange(elementData, 0, size));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * CharList result = list.copy(1, 3);  // [b, c]
     * }</pre>
     */
    @Override
    public CharList copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return new CharList(N.copyOfRange(elementData, fromIndex, toIndex));
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * CharList alternate = list.copy(0, list.size(), 2);     // [a, c]
     * CharList reversed = list.copy(list.size(), -1, -1);  // [d, c, b, a]
     * }</pre>
     *
     * @see N#copyOfRange(char[], int, int, int)
     */
    @Override
    public CharList copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException {
        return new CharList(N.copyOfRange(elementData, checkedTraversalStart(fromIndex, toIndex), toIndex, step));
    }

    /**
     * {@inheritDoc}
     */
    @Beta
    @Override
    public CharList trimToSize() {
        if (elementData.length > size) {
            elementData = size == 0 ? N.EMPTY_CHAR_ARRAY : N.copyOfRange(elementData, 0, size);
        }

        return this;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void clear() {
        if (size > 0) {
            N.fill(elementData, 0, size, (char) 0);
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
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * List<Character> values = list.boxed(1, 3);  // [b, c]
     * }</pre>
     */
    @Override
    public List<Character> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.toList(elementData, fromIndex, toIndex);
    }

    /**
     * {@inheritDoc}
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b');
     * char[] values = list.toArray();
     * values[0] = 'b';  // list remains [a, b]
     * }</pre>
     */
    @Override
    public char[] toArray() {
        return N.copyOfRange(elementData, 0, size);
    }

    /**
     * Returns an independent {@link IntList} with the elements converted to {@code int} in list order.
     * Each element becomes the numeric value of one UTF-16 code unit.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');
     * IntList ints = list.toIntList();   // returns [97, 98, 99] (UTF-16 code-unit values)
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
    public <C extends Collection<Character>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        checkFromToIndex(fromIndex, toIndex);
        return N.toCollection(elementData, fromIndex, toIndex, supplier);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Set<Character> toSet(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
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
    public Multiset<Character> toMultiset(final int fromIndex, final int toIndex, final IntFunction<Multiset<Character>> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException {
        checkFromToIndex(fromIndex, toIndex);
        final int len = toIndex - fromIndex;

        if (len <= Counts16.BATCH_THRESHOLD || !isDefaultMultisetSupplier(supplier)) {
            return super.toMultiset(fromIndex, toIndex, supplier);
        }

        final Counts16 counts = countOccurrences(fromIndex, toIndex, len);
        final Multiset<Character> multiset = supplier.apply(counts.capacityHint);
        int remaining = len;

        // The first visit to each value transfers its entire count and clears the slot.
        for (int i = fromIndex; i < toIndex && remaining > 0; i++) {
            final char value = elementData[i];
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
     * CharIterator it = CharList.of('a', 'b').iterator();
     * char first = it.nextChar();  // 'a'
     * }</pre>
     *
     * @return a {@link CharIterator} that reads the elements in list order
     */
    @Override
    public CharIterator iterator() {
        if (isEmpty()) {
            return CharIterator.EMPTY;
        }

        return CharIterator.of(elementData, 0, size);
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
     * CharList list = CharList.of('a', '1', 'b');
     * list.stream()
     *     .filter(ch -> Character.isLetter(ch))
     *     .map(ch -> Character.toUpperCase(ch))
     *     .forEach(System.out::print);   // prints "AB"
     * }</pre>
     *
     * @return a sequential {@link CharStream} of the list elements
     * @see #stream(int, int)
     */
    public CharStream stream() {
        return CharStream.of(elementData, 0, size());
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
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * long count = list.stream(1, 3).count();   // returns 2 (elements at indices 1,2)
     * }</pre>
     *
     * @param fromIndex the start index (inclusive)
     * @param toIndex the end index (exclusive)
     * @return a sequential {@link CharStream} of the selected elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @see #stream()
     */
    public CharStream stream(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return CharStream.of(elementData, fromIndex, toIndex);
    }

    /**
     * Returns the first element without removing it. Use {@link #first()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');
     * char first = list.getFirst();  // returns 'a'
     * new CharList().getFirst();     // throws NoSuchElementException
     * }</pre>
     *
     * @return the first element
     * @throws NoSuchElementException if this list is empty
     * @see #getLast()
     * @see #removeFirst()
     */
    public char getFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[0];
    }

    /**
     * Returns the last element without removing it. Use {@link #last()} to receive
     * an empty optional when this list is empty.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');
     * char last = list.getLast();  // returns 'c'
     * new CharList().getLast();    // throws NoSuchElementException
     * }</pre>
     *
     * @return the last element
     * @throws NoSuchElementException if this list is empty
     * @see #getFirst()
     * @see #removeLast()
     */
    public char getLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[size - 1];
    }

    /**
     * Inserts an element at the beginning of this list, shifting all existing elements
     * one position to the right. This takes linear time.
     *
     * <pre>{@code
     * CharList list = CharList.of('b', 'c');
     * list.addFirst('a');   // list is now [a, b, c]
     * }</pre>
     *
     * @param e the element to insert
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(int, char)
     * @see #addLast(char)
     */
    public void addFirst(final char e) throws OutOfMemoryError {
        add(0, e);
    }

    /**
     * Appends an element to this list in amortized constant time.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b');
     * list.addLast('c');   // list is now [a, b, c]
     * }</pre>
     *
     * @param e the element to append
     * @throws OutOfMemoryError if the resulting size exceeds the maximum supported array size or the backing array cannot grow
     * @see #add(char)
     * @see #addFirst(char)
     */
    public void addLast(final char e) throws OutOfMemoryError {
        add(e);
    }

    /**
     * Removes and returns the first element, shifting all remaining elements
     * one position to the left. This takes linear time.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');
     * char removed = list.removeFirst();  // returns 'a', list is now [b, c]
     * new CharList().removeFirst();       // throws NoSuchElementException
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeLast()
     * @see #getFirst()
     */
    public char removeFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return removeAt(0);
    }

    /**
     * Removes and returns the last element in constant time.
     *
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');
     * char removed = list.removeLast();  // returns 'c', list is now [a, b]
     * new CharList().removeLast();       // throws NoSuchElementException
     * }</pre>
     *
     * @return the removed element
     * @throws NoSuchElementException if this list is empty
     * @see #removeFirst()
     * @see #getLast()
     */
    public char removeLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        final char oldValue = elementData[--size];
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
     * Returns {@code true} if {@code obj} is a {@code CharList} with the same size and equal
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

        if (obj instanceof CharList other) {
            return size == other.size && N.equals(elementData, 0, other.elementData, 0, size);
        }

        return false;
    }

    /**
     * Returns the elements in list order, enclosed in square brackets and separated
     * by a comma and a space. An empty list is represented by {@code []}.
     * Use {@code new String(toArray())} to obtain the characters without separators.
     *
     * <pre>{@code
     * CharList.of('a', 'b', 'a').toString();  // "[a, b, a]"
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
            elementData = new char[Math.max(DEFAULT_CAPACITY, minCapacity)];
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

        if (!(a instanceof char[] array) || sz < 0 || sz > array.length) {
            throw new InvalidObjectException(
                    "Invalid serialized CharList: size=" + sz + ", elementData=" + (a == null ? "null" : a.getClass().getSimpleName()));
        }

        elementData = array.length == 0 ? N.EMPTY_CHAR_ARRAY : array;
        size = sz;
    }

    // Include the probe range when deciding whether the compact mask is safe.
    private Bits16 presenceBits(final CharList probes) {
        return Bits16.of(elementData, size, probes.elementData, probes.size);
    }
}
