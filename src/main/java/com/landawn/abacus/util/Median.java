/*
 * Copyright (c) 2017, Haiyang Li.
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

import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;

import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.u.OptionalShort;

/**
 * Finds the median element (or the two middle elements) of an array, a collection, or a range of either, without
 * modifying the input. Ranges of four or more elements use a defensive copy with O(n) auxiliary space.
 * The int, long, float and double overloads select in expected O(n) time, with an O(n log n) worst-case sorting
 * fallback; the other overloads sort the copy. Shorter ranges use specialized paths (see <b>Algorithm</b> below).
 *
 * <p><b>What is returned.</b> A {@link Pair}. For an odd number of elements, {@code left} is the single median and
 * {@code right} is empty. For an even number, {@code left} is the lower median and {@code right} the upper - which may
 * compare equal to it. Primitive overloads pair a boxed {@code left} with a primitive optional {@code right}
 * ({@link OptionalInt}, {@link OptionalDouble}, ...), so only the lower median is ever boxed.</p>
 *
 * <p><b>This is not the statistical median of a numeric input.</b> This class reports the two middle <i>elements</i>;
 * for the conventional arithmetic mean of them, as a {@code double}, use {@link N#median(int[])} and its siblings
 * rather than averaging the pair by hand. For the lower median alone, unwrapped, use {@link N#lowerMedian(int[])}.</p>
 *
 * <p><b>An empty {@code right} means odd length, including inputs with {@code null} elements.</b> The
 * {@code left} component is a bare value and is {@code null} when the lower median element is; a {@code null}
 * <i>upper</i> median is represented by a present {@link Nullable}, even when its value is null.
 * The right component is empty exactly when the selected input has odd size, so parity remains unambiguous.</p>
 *
 * <p><b>Empty and null inputs are rejected</b> with {@link IllegalArgumentException}; a range outside the input raises
 * {@link IndexOutOfBoundsException}, which is checked before the emptiness check. A {@code null} comparator is always
 * rejected after the input and any requested range have been validated. How {@code null} <i>elements</i> are
 * ordered is entirely the comparator's business - the natural-order overloads use a null-first comparator, so a
 * {@code null} element sorts below every other value.</p>
 *
 * <p><b>Floating point.</b> {@code float} and {@code double} inputs are ordered by {@link Float#compare(float, float)}
 * / {@link Double#compare(double, double)}: {@code NaN} sorts above every other value including positive infinity, and
 * {@code 0.0} sorts above {@code -0.0}. No arithmetic is performed on the input, so nothing overflows and no precision
 * is lost.</p>
 *
 * <p><b>Algorithm.</b> The int, long, float and double overloads select the upper middle on their copy and, for
 * even lengths, find the lower middle by scanning the lower partition. Selection has a bounded work budget and
 * falls back to sorting; floating-point arrays containing NaN or negative zero are fully sorted to preserve
 * their exact ordering and NaN payload selection. Other overloads sort their copy and read the middle position(s).
 * Shorter ranges (one to three elements) have specialized paths that select directly by comparison without allocating
 * a working array or heap. Collection overloads always copy first, so the result never depends on a {@code size()}
 * the iterator disagrees with. The collection copy is then used for selection; array overloads may read an element
 * more than once. Result pairs and present optional components still require objects.</p>
 *
 * <p><b>Tie handling.</b> When several elements compare equal at a median position, <i>which</i> of those equal
 * elements is returned is unspecified. Object array and collection overloads return the element a stable sort would
 * place there across all sizes.</p>
 *
 * <p>All methods are static and hold no shared state, so they are safe to call concurrently - provided the caller does
 * not mutate the input meanwhile and any shared comparator is itself thread-safe.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Even length: both middle elements
 * int[] numbers = {5, 2, 8, 1, 9, 3};
 * Pair<Integer, OptionalInt> result = Median.of(numbers);
 * result.left();         // 3
 * result.right().get();  // 5
 *
 * // Odd length: right is empty
 * Median.of(numbers, 1, 4);   // (2, OptionalInt.empty) - considers indices 1..3
 *
 * // Collections, natural order
 * List<String> words = Arrays.asList("zebra", "apple", "banana", "cherry");
 * Median.of(words).left();   // "banana"
 *
 * // Custom ordering
 * Median.of(words, Comparator.comparing(String::length));
 *
 * // The conventional statistical median of a numeric input
 * double[] data = {23.1, 45.7, 12.3, 67.8};
 * double middle = N.median(data);
 * }</pre>
 *
 * @see Pair
 * @see OptionalInt
 * @see OptionalLong
 * @see OptionalDouble
 * @see OptionalChar
 * @see OptionalByte
 * @see OptionalShort
 * @see OptionalFloat
 * @see Nullable
 * @see Comparator
 * @see Collection
 * @see N#median(int[])
 * @see N#lowerMedian(int[])
 */
public final class Median {

    /**
     * Private constructor to prevent instantiation of this utility class.
     * This class is designed to be used only through its static methods.
     */
    private Median() {
        // no instance.
    }

    /**
     * Finds the median value(s) from an array of characters using natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. Arrays of four or more elements are copied and the
     * copy is sorted in O(n log n) time; shorter arrays are selected directly. The input is not modified.</p>
     *
     * <p>For arrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For arrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Pair<Character, OptionalChar> median = Median.of('z', 'a', 'm');
     * char medianValue = median.left();  // returns 'm'
     * }</pre>
     *
     * @param source the array of characters to find the median from. Must not be {@code null} or empty.
     * @return a {@code Pair} containing the median value(s). For odd-length arrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length arrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty.
     * @see #of(char[], int, int)
     * @see Pair
     * @see OptionalChar
     * @see N#lowerMedian(char[])
     */
    public static Pair<Character, OptionalChar> of(final char... source) throws IllegalArgumentException {
        N.checkArgNotEmpty(source, "The specified array 'source' cannot be null or empty"); //NOSONAR

        return of(source, 0, source.length);
    }

    /**
     * Finds the median value(s) from a subarray of characters defined by the specified range using natural ordering.
     *
     * <p>The median represents the middle value(s) when the subarray elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. This method operates on a contiguous subarray defined
     * by the range [fromIndex, toIndex). Ranges of four or more elements are copied and the copy is sorted;
     * shorter ranges are selected directly. The input is not modified.</p>
     *
     * <p>For subarrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For subarrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] chars = {'z', 'a', 'm', 'x'};
     * Pair<Character, OptionalChar> median = Median.of(chars, 1, 3);
     * // Considers only 'a' and 'm', returns ['a', OptionalChar.of('m')]
     * }</pre>
     *
     * @param source the array of characters to find the median from. Must not be {@code null} or empty.
     * @param fromIndex the starting index (inclusive) of the range within the array to consider.
     *                  Must be non-negative and less than toIndex.
     * @param toIndex the ending index (exclusive) of the range within the array to consider.
     *                Must be greater than fromIndex and not exceed array length.
     * @return a {@code Pair} containing the median value(s). For odd-length subarrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length subarrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than the
     *                                   length of the array, or {@code fromIndex > toIndex}. The range is
     *                                   validated first, so an out-of-range index always raises this rather
     *                                   than {@code IllegalArgumentException}.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty, or if the (in-range)
     *         {@code toIndex - fromIndex} is less than 1.
     * @see #of(char...)
     * @see N#lowerMedian(char[], int, int)
     */
    public static Pair<Character, OptionalChar> of(final char[] source, final int fromIndex, final int toIndex)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(source));

        if (N.isEmpty(source) || fromIndex >= toIndex) {
            throw new IllegalArgumentException("Source array is null/empty, or the range is empty: toIndex - fromIndex must be >= 1"); //NOSONAR
        }

        final int len = toIndex - fromIndex;

        if (len == 1) {
            return Pair.of(source[fromIndex], OptionalChar.empty());
        } else if (len == 2) {
            return source[fromIndex] <= source[fromIndex + 1] ? Pair.of(source[fromIndex], OptionalChar.of(source[fromIndex + 1]))
                    : Pair.of(source[fromIndex + 1], OptionalChar.of(source[fromIndex]));
        } else if (len == 3) {
            return Pair.of(N.median(source[fromIndex], source[fromIndex + 1], source[fromIndex + 2]), OptionalChar.empty());
        } else {
            // Copy and sort rather than retain a bounded min-heap of len/2+1 *boxed* values: sorting a
            // primitive copy allocates less, runs faster, and orders by the same total ordering.
            final char[] copy = N.copyOfRange(source, fromIndex, toIndex);
            N.sort(copy);

            return len % 2 == 0 ? Pair.of(copy[len / 2 - 1], OptionalChar.of(copy[len / 2])) : Pair.of(copy[len / 2], OptionalChar.empty());
        }
    }

    /**
     * Finds the median value(s) from an array of bytes using natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. Arrays of four or more elements are copied and the
     * copy is sorted in O(n log n) time; shorter arrays are selected directly. The input is not modified.</p>
     *
     * <p>For arrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For arrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Pair<Byte, OptionalByte> median = Median.of((byte)10, (byte)5, (byte)15);
     * byte medianValue = median.left();  // returns 10
     * }</pre>
     *
     * @param source the array of bytes to find the median from. Must not be {@code null} or empty.
     * @return a {@code Pair} containing the median value(s). For odd-length arrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length arrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty.
     * @see #of(byte[], int, int)
     * @see Pair
     * @see OptionalByte
     * @see N#lowerMedian(byte[])
     */
    public static Pair<Byte, OptionalByte> of(final byte... source) throws IllegalArgumentException {
        N.checkArgNotEmpty(source, "The specified array 'source' cannot be null or empty");

        return of(source, 0, source.length);
    }

    /**
     * Finds the median value(s) from a subarray of bytes defined by the specified range using natural ordering.
     *
     * <p>The median represents the middle value(s) when the subarray elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. This method operates on a contiguous subarray defined
     * by the range [fromIndex, toIndex). Ranges of four or more elements are copied and the copy is sorted;
     * shorter ranges are selected directly. The input is not modified.</p>
     *
     * <p>For subarrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For subarrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] bytes = {30, 10, 20, 40};
     * Pair<Byte, OptionalByte> median = Median.of(bytes, 1, 3);
     * // Considers only bytes[1] and bytes[2]: 10, 20. Returns [10, OptionalByte.of(20)]
     * }</pre>
     *
     * @param source the array of bytes to find the median from. Must not be {@code null} or empty.
     * @param fromIndex the starting index (inclusive) of the range within the array to consider.
     *                  Must be non-negative and less than toIndex.
     * @param toIndex the ending index (exclusive) of the range within the array to consider.
     *                Must be greater than fromIndex and not exceed array length.
     * @return a {@code Pair} containing the median value(s). For odd-length subarrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length subarrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than the
     *                                   length of the array, or {@code fromIndex > toIndex}. The range is
     *                                   validated first, so an out-of-range index always raises this rather
     *                                   than {@code IllegalArgumentException}.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty, or if the (in-range)
     *         {@code toIndex - fromIndex} is less than 1.
     * @see #of(byte...)
     * @see N#lowerMedian(byte[], int, int)
     */
    public static Pair<Byte, OptionalByte> of(final byte[] source, final int fromIndex, final int toIndex)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(source));

        if (N.isEmpty(source) || fromIndex >= toIndex) {
            throw new IllegalArgumentException("Source array is null/empty, or the range is empty: toIndex - fromIndex must be >= 1");
        }

        final int len = toIndex - fromIndex;

        if (len == 1) {
            return Pair.of(source[fromIndex], OptionalByte.empty());
        } else if (len == 2) {
            return source[fromIndex] <= source[fromIndex + 1] ? Pair.of(source[fromIndex], OptionalByte.of(source[fromIndex + 1]))
                    : Pair.of(source[fromIndex + 1], OptionalByte.of(source[fromIndex]));
        } else if (len == 3) {
            return Pair.of(N.median(source[fromIndex], source[fromIndex + 1], source[fromIndex + 2]), OptionalByte.empty());
        } else {
            // Copy and sort rather than retain a bounded min-heap of len/2+1 *boxed* values: sorting a
            // primitive copy allocates less, runs faster, and orders by the same total ordering.
            final byte[] copy = N.copyOfRange(source, fromIndex, toIndex);
            N.sort(copy);

            return len % 2 == 0 ? Pair.of(copy[len / 2 - 1], OptionalByte.of(copy[len / 2])) : Pair.of(copy[len / 2], OptionalByte.empty());
        }
    }

    /**
     * Finds the median value(s) from an array of short integers using natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. Arrays of four or more elements are copied and the
     * copy is sorted in O(n log n) time; shorter arrays are selected directly. The input is not modified.</p>
     *
     * <p>For arrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For arrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Pair<Short, OptionalShort> median = Median.of((short)100, (short)50, (short)200);
     * short medianValue = median.left();  // returns 100
     * }</pre>
     *
     * @param source the array of short integers to find the median from. Must not be {@code null} or empty.
     * @return a {@code Pair} containing the median value(s). For odd-length arrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length arrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty.
     * @see #of(short[], int, int)
     * @see Pair
     * @see OptionalShort
     * @see N#lowerMedian(short[])
     */
    public static Pair<Short, OptionalShort> of(final short... source) throws IllegalArgumentException {
        N.checkArgNotEmpty(source, "The specified array 'source' cannot be null or empty");

        return of(source, 0, source.length);
    }

    /**
     * Finds the median value(s) from a subarray of short integers defined by the specified range using natural ordering.
     *
     * <p>The median represents the middle value(s) when the subarray elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. This method operates on a contiguous subarray defined
     * by the range [fromIndex, toIndex). Ranges of four or more elements are copied and the copy is sorted;
     * shorter ranges are selected directly. The input is not modified.</p>
     *
     * <p>For subarrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For subarrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] values = {300, 100, 200, 400};
     * Pair<Short, OptionalShort> median = Median.of(values, 1, 3);
     * // Considers only values[1] and values[2]: 100, 200. Returns [100, OptionalShort.of(200)]
     * }</pre>
     *
     * @param source the array of short integers to find the median from. Must not be {@code null} or empty.
     * @param fromIndex the starting index (inclusive) of the range within the array to consider.
     *                  Must be non-negative and less than toIndex.
     * @param toIndex the ending index (exclusive) of the range within the array to consider.
     *                Must be greater than fromIndex and not exceed array length.
     * @return a {@code Pair} containing the median value(s). For odd-length subarrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length subarrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than the
     *                                   length of the array, or {@code fromIndex > toIndex}. The range is
     *                                   validated first, so an out-of-range index always raises this rather
     *                                   than {@code IllegalArgumentException}.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty, or if the (in-range)
     *         {@code toIndex - fromIndex} is less than 1.
     * @see #of(short...)
     * @see N#lowerMedian(short[], int, int)
     */
    public static Pair<Short, OptionalShort> of(final short[] source, final int fromIndex, final int toIndex)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(source));

        if (N.isEmpty(source) || fromIndex >= toIndex) {
            throw new IllegalArgumentException("Source array is null/empty, or the range is empty: toIndex - fromIndex must be >= 1");
        }

        final int len = toIndex - fromIndex;

        if (len == 1) {
            return Pair.of(source[fromIndex], OptionalShort.empty());
        } else if (len == 2) {
            return source[fromIndex] <= source[fromIndex + 1] ? Pair.of(source[fromIndex], OptionalShort.of(source[fromIndex + 1]))
                    : Pair.of(source[fromIndex + 1], OptionalShort.of(source[fromIndex]));
        } else if (len == 3) {
            return Pair.of(N.median(source[fromIndex], source[fromIndex + 1], source[fromIndex + 2]), OptionalShort.empty());
        } else {
            // Copy and sort rather than retain a bounded min-heap of len/2+1 *boxed* values: sorting a
            // primitive copy allocates less, runs faster, and orders by the same total ordering.
            final short[] copy = N.copyOfRange(source, fromIndex, toIndex);
            N.sort(copy);

            return len % 2 == 0 ? Pair.of(copy[len / 2 - 1], OptionalShort.of(copy[len / 2])) : Pair.of(copy[len / 2], OptionalShort.empty());
        }
    }

    /**
     * Finds the median value(s) from an array of integers using natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. Arrays of four or more elements are copied and the
     * copy is selected in expected O(n) time (O(n log n) worst case); shorter arrays are selected directly. The input is not modified.</p>
     *
     * <p>For arrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For arrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Pair<Integer, OptionalInt> median = Median.of(10, 5, 20, 15);
     * int lowerMedian = median.left();         // returns 10
     * int upperMedian = median.right().get();  // returns 15
     * }</pre>
     *
     * @param source the array of integers to find the median from. Must not be {@code null} or empty.
     * @return a {@code Pair} containing the median value(s). For odd-length arrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length arrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty.
     * @see #of(int[], int, int)
     * @see Pair
     * @see OptionalInt
     * @see N#lowerMedian(int[])
     */
    public static Pair<Integer, OptionalInt> of(final int... source) throws IllegalArgumentException {
        N.checkArgNotEmpty(source, "The specified array 'source' cannot be null or empty");

        return of(source, 0, source.length);
    }

    /**
     * Finds the median value(s) from a subarray of integers defined by the specified range using natural ordering.
     *
     * <p>The median represents the middle value(s) when the subarray elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. This method operates on a contiguous subarray defined
     * by the range [fromIndex, toIndex). Ranges of four or more elements are copied and selected in expected O(n) time (O(n log n) worst case);
     * shorter ranges are selected directly. The input is not modified.</p>
     *
     * <p>For subarrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For subarrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] numbers = {100, 50, 75, 25, 90};
     * Pair<Integer, OptionalInt> median = Median.of(numbers, 1, 4);
     * // Considers only numbers[1], numbers[2], numbers[3]: 50, 75, 25. Returns [50, OptionalInt.empty()]
     * }</pre>
     *
     * @param source the array of integers to find the median from. Must not be {@code null} or empty.
     * @param fromIndex the starting index (inclusive) of the range within the array to consider.
     *                  Must be non-negative and less than toIndex.
     * @param toIndex the ending index (exclusive) of the range within the array to consider.
     *                Must be greater than fromIndex and not exceed array length.
     * @return a {@code Pair} containing the median value(s). For odd-length subarrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length subarrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than the
     *                                   length of the array, or {@code fromIndex > toIndex}. The range is
     *                                   validated first, so an out-of-range index always raises this rather
     *                                   than {@code IllegalArgumentException}.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty, or if the (in-range)
     *         {@code toIndex - fromIndex} is less than 1.
     * @see #of(int...)
     * @see N#lowerMedian(int[], int, int)
     */
    public static Pair<Integer, OptionalInt> of(final int[] source, final int fromIndex, final int toIndex)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(source));

        if (N.isEmpty(source) || fromIndex >= toIndex) {
            throw new IllegalArgumentException("Source array is null/empty, or the range is empty: toIndex - fromIndex must be >= 1");
        }

        final int len = toIndex - fromIndex;

        if (len == 1) {
            return Pair.of(source[fromIndex], OptionalInt.empty());
        } else if (len == 2) {
            return source[fromIndex] <= source[fromIndex + 1] ? Pair.of(source[fromIndex], OptionalInt.of(source[fromIndex + 1]))
                    : Pair.of(source[fromIndex + 1], OptionalInt.of(source[fromIndex]));
        } else if (len == 3) {
            return Pair.of(N.median(source[fromIndex], source[fromIndex + 1], source[fromIndex + 2]), OptionalInt.empty());
        } else {
            final int[] copy = N.copyOfRange(source, fromIndex, toIndex);
            final int middle = len / 2;
            N.selectInPlace(copy, middle);

            if (len % 2 != 0) {
                return Pair.of(copy[middle], OptionalInt.empty());
            }

            // The lower partition holds the middle smallest values, so the lower median is its maximum.
            int lower = copy[0];
            for (int i = 1; i < middle; i++) {
                if (copy[i] >= lower) {
                    lower = copy[i];
                }
            }

            return Pair.of(lower, OptionalInt.of(copy[middle]));
        }
    }

    /**
     * Finds the median value(s) from an array of long integers using natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. Arrays of four or more elements are copied and the
     * copy is selected in expected O(n) time (O(n log n) worst case); shorter arrays are selected directly. The input is not modified.</p>
     *
     * <p>For arrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For arrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Pair<Long, OptionalLong> median = Median.of(1000L, 500L, 1500L, 750L);
     * long lowerMedian = median.left();         // returns 750
     * long upperMedian = median.right().get();  // returns 1000
     * }</pre>
     *
     * @param source the array of long integers to find the median from. Must not be {@code null} or empty.
     * @return a {@code Pair} containing the median value(s). For odd-length arrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length arrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty.
     * @see #of(long[], int, int)
     * @see Pair
     * @see OptionalLong
     * @see N#lowerMedian(long[])
     */
    public static Pair<Long, OptionalLong> of(final long... source) throws IllegalArgumentException {
        N.checkArgNotEmpty(source, "The specified array 'source' cannot be null or empty");

        return of(source, 0, source.length);
    }

    /**
     * Finds the median value(s) from a subarray of long integers defined by the specified range using natural ordering.
     *
     * <p>The median represents the middle value(s) when the subarray elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. This method operates on a contiguous subarray defined
     * by the range [fromIndex, toIndex). Ranges of four or more elements are copied and selected in expected O(n) time (O(n log n) worst case);
     * shorter ranges are selected directly. The input is not modified.</p>
     *
     * <p>For subarrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For subarrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] values = {3000L, 1000L, 2000L, 4000L, 1500L};
     * Pair<Long, OptionalLong> median = Median.of(values, 1, 4);
     * // Considers values[1], values[2], values[3]: 1000, 2000, 4000. Returns [2000, OptionalLong.empty()]
     * }</pre>
     *
     * @param source the array of long integers to find the median from. Must not be {@code null} or empty.
     * @param fromIndex the starting index (inclusive) of the range within the array to consider.
     *                  Must be non-negative and less than toIndex.
     * @param toIndex the ending index (exclusive) of the range within the array to consider.
     *                Must be greater than fromIndex and not exceed array length.
     * @return a {@code Pair} containing the median value(s). For odd-length subarrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length subarrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than the
     *                                   length of the array, or {@code fromIndex > toIndex}. The range is
     *                                   validated first, so an out-of-range index always raises this rather
     *                                   than {@code IllegalArgumentException}.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty, or if the (in-range)
     *         {@code toIndex - fromIndex} is less than 1.
     * @see #of(long...)
     * @see N#lowerMedian(long[], int, int)
     */
    public static Pair<Long, OptionalLong> of(final long[] source, final int fromIndex, final int toIndex)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(source));

        if (N.isEmpty(source) || fromIndex >= toIndex) {
            throw new IllegalArgumentException("Source array is null/empty, or the range is empty: toIndex - fromIndex must be >= 1");
        }

        final int len = toIndex - fromIndex;

        if (len == 1) {
            return Pair.of(source[fromIndex], OptionalLong.empty());
        } else if (len == 2) {
            return source[fromIndex] <= source[fromIndex + 1] ? Pair.of(source[fromIndex], OptionalLong.of(source[fromIndex + 1]))
                    : Pair.of(source[fromIndex + 1], OptionalLong.of(source[fromIndex]));
        } else if (len == 3) {
            return Pair.of(N.median(source[fromIndex], source[fromIndex + 1], source[fromIndex + 2]), OptionalLong.empty());
        } else {
            final long[] copy = N.copyOfRange(source, fromIndex, toIndex);
            final int middle = len / 2;
            N.selectInPlace(copy, middle);

            if (len % 2 != 0) {
                return Pair.of(copy[middle], OptionalLong.empty());
            }

            // The lower partition holds the middle smallest values, so the lower median is its maximum.
            long lower = copy[0];
            for (int i = 1; i < middle; i++) {
                if (copy[i] >= lower) {
                    lower = copy[i];
                }
            }

            return Pair.of(lower, OptionalLong.of(copy[middle]));
        }
    }

    /**
     * Finds the median value(s) from an array of float values using natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. Arrays of four or more elements are copied and the
     * copy is selected in expected O(n) time (O(n log n) worst case); shorter arrays are selected directly. The input is not modified.
     * Elements are compared using {@link Float#compare(float, float)}, which imposes a total ordering in which
     * {@code NaN} is considered greater than all other values and {@code 0.0f} is considered greater than {@code -0.0f}.</p>
     *
     * <p>For arrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For arrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Pair<Float, OptionalFloat> median = Median.of(10.5f, 5.2f, 20.8f);
     * float medianValue = median.left();  // returns 10.5f
     * }</pre>
     *
     * @param source the array of float values to find the median from. Must not be {@code null} or empty.
     * @return a {@code Pair} containing the median value(s). For odd-length arrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length arrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty.
     * @see #of(float[], int, int)
     * @see Pair
     * @see OptionalFloat
     * @see N#lowerMedian(float[])
     */
    public static Pair<Float, OptionalFloat> of(final float... source) throws IllegalArgumentException {
        N.checkArgNotEmpty(source, "The specified array 'source' cannot be null or empty");

        return of(source, 0, source.length);
    }

    /**
     * Finds the median value(s) from a subarray of float values defined by the specified range using natural ordering.
     *
     * <p>The median represents the middle value(s) when the subarray elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. This method operates on a contiguous subarray defined
     * by the range [fromIndex, toIndex). Ranges of four or more elements are copied and selected in expected O(n) time (O(n log n) worst case);
     * shorter ranges are selected directly. The input is not modified.
     * Elements are compared using {@link Float#compare(float, float)}, which imposes a total ordering in which
     * {@code NaN} is considered greater than all other values and {@code 0.0f} is considered greater than {@code -0.0f}.</p>
     *
     * <p>For subarrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For subarrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] values = {30.5f, 10.2f, 20.8f, 40.1f};
     * Pair<Float, OptionalFloat> median = Median.of(values, 1, 3);
     * // Considers values[1] and values[2]: 10.2f, 20.8f. Returns [10.2f, OptionalFloat.of(20.8f)]
     * }</pre>
     *
     * @param source the array of float values to find the median from. Must not be {@code null} or empty.
     * @param fromIndex the starting index (inclusive) of the range within the array to consider.
     *                  Must be non-negative and less than toIndex.
     * @param toIndex the ending index (exclusive) of the range within the array to consider.
     *                Must be greater than fromIndex and not exceed array length.
     * @return a {@code Pair} containing the median value(s). For odd-length subarrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length subarrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than the
     *                                   length of the array, or {@code fromIndex > toIndex}. The range is
     *                                   validated first, so an out-of-range index always raises this rather
     *                                   than {@code IllegalArgumentException}.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty, or if the (in-range)
     *         {@code toIndex - fromIndex} is less than 1.
     * @see #of(float...)
     * @see N#lowerMedian(float[], int, int)
     */
    public static Pair<Float, OptionalFloat> of(final float[] source, final int fromIndex, final int toIndex)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(source));

        if (N.isEmpty(source) || fromIndex >= toIndex) {
            throw new IllegalArgumentException("Source array is null/empty, or the range is empty: toIndex - fromIndex must be >= 1");
        }

        final int len = toIndex - fromIndex;

        if (len == 1) {
            return Pair.of(source[fromIndex], OptionalFloat.empty());
        } else if (len == 2) {
            return Float.compare(source[fromIndex], source[fromIndex + 1]) <= 0 ? Pair.of(source[fromIndex], OptionalFloat.of(source[fromIndex + 1]))
                    : Pair.of(source[fromIndex + 1], OptionalFloat.of(source[fromIndex]));
        } else if (len == 3) {
            return Pair.of(N.median(source[fromIndex], source[fromIndex + 1], source[fromIndex + 2]), OptionalFloat.empty());
        } else {
            final float[] copy = N.copyOfRange(source, fromIndex, toIndex);
            final int middle = len / 2;
            N.selectInPlace(copy, middle);

            if (len % 2 != 0) {
                return Pair.of(copy[middle], OptionalFloat.empty());
            }

            // The lower partition contains the middle smallest values. Keep the last maximum
            // so the full-sort fallback also preserves floating-point NaN payload selection.
            float lower = copy[0];
            for (int i = 1; i < middle; i++) {
                if (Float.compare(copy[i], lower) >= 0) {
                    lower = copy[i];
                }
            }

            return Pair.of(lower, OptionalFloat.of(copy[middle]));
        }
    }

    /**
     * Finds the median value(s) from an array of double values using natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. Arrays of four or more elements are copied and the
     * copy is selected in expected O(n) time (O(n log n) worst case); shorter arrays are selected directly. The input is not modified.
     * Elements are compared using {@link Double#compare(double, double)}, which imposes a total ordering in which
     * {@code NaN} is considered greater than all other values (including positive infinity) and {@code 0.0d} is
     * considered greater than {@code -0.0d}.</p>
     *
     * <p>For arrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For arrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Pair<Double, OptionalDouble> median = Median.of(10.5, 5.2, 20.8, 15.1);
     * double lowerMedian = median.left();         // returns 10.5
     * double upperMedian = median.right().get();  // returns 15.1
     * }</pre>
     *
     * @param source the array of double values to find the median from. Must not be {@code null} or empty.
     * @return a {@code Pair} containing the median value(s). For odd-length arrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length arrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty.
     * @see #of(double[], int, int)
     * @see Pair
     * @see OptionalDouble
     * @see N#lowerMedian(double[])
     */
    public static Pair<Double, OptionalDouble> of(final double... source) throws IllegalArgumentException {
        N.checkArgNotEmpty(source, "The specified array 'source' cannot be null or empty");

        return of(source, 0, source.length);
    }

    /**
     * Finds the median value(s) from a subarray of double values defined by the specified range using natural ordering.
     *
     * <p>The median represents the middle value(s) when the subarray elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. This method operates on a contiguous subarray defined
     * by the range [fromIndex, toIndex). Ranges of four or more elements are copied and selected in expected O(n) time (O(n log n) worst case);
     * shorter ranges are selected directly. The input is not modified.
     * Elements are compared using {@link Double#compare(double, double)}, which imposes a total ordering in which
     * {@code NaN} is considered greater than all other values (including positive infinity) and {@code 0.0d} is
     * considered greater than {@code -0.0d}.</p>
     *
     * <p>For subarrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For subarrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] values = {30.5, 10.2, 20.8, 40.1, 15.3};
     * Pair<Double, OptionalDouble> median = Median.of(values, 1, 4);
     * // Considers values[1], values[2], values[3]: 10.2, 20.8, 40.1. Returns [20.8, OptionalDouble.empty()]
     * }</pre>
     *
     * @param source the array of double values to find the median from. Must not be {@code null} or empty.
     * @param fromIndex the starting index (inclusive) of the range within the array to consider.
     *                  Must be non-negative and less than toIndex.
     * @param toIndex the ending index (exclusive) of the range within the array to consider.
     *                Must be greater than fromIndex and not exceed array length.
     * @return a {@code Pair} containing the median value(s). For odd-length subarrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length subarrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than the
     *                                   length of the array, or {@code fromIndex > toIndex}. The range is
     *                                   validated first, so an out-of-range index always raises this rather
     *                                   than {@code IllegalArgumentException}.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty, or if the (in-range)
     *         {@code toIndex - fromIndex} is less than 1.
     * @see #of(double...)
     * @see N#lowerMedian(double[], int, int)
     */
    public static Pair<Double, OptionalDouble> of(final double[] source, final int fromIndex, final int toIndex)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(source));

        if (N.isEmpty(source) || fromIndex >= toIndex) {
            throw new IllegalArgumentException("Source array is null/empty, or the range is empty: toIndex - fromIndex must be >= 1");
        }

        final int len = toIndex - fromIndex;

        if (len == 1) {
            return Pair.of(source[fromIndex], OptionalDouble.empty());
        } else if (len == 2) {
            return Double.compare(source[fromIndex], source[fromIndex + 1]) <= 0 ? Pair.of(source[fromIndex], OptionalDouble.of(source[fromIndex + 1]))
                    : Pair.of(source[fromIndex + 1], OptionalDouble.of(source[fromIndex]));
        } else if (len == 3) {
            return Pair.of(N.median(source[fromIndex], source[fromIndex + 1], source[fromIndex + 2]), OptionalDouble.empty());
        } else {
            final double[] copy = N.copyOfRange(source, fromIndex, toIndex);
            final int middle = len / 2;
            N.selectInPlace(copy, middle);

            if (len % 2 != 0) {
                return Pair.of(copy[middle], OptionalDouble.empty());
            }

            // The lower partition contains the middle smallest values. Keep the last maximum
            // so the full-sort fallback also preserves floating-point NaN payload selection.
            double lower = copy[0];
            for (int i = 1; i < middle; i++) {
                if (Double.compare(copy[i], lower) >= 0) {
                    lower = copy[i];
                }
            }

            return Pair.of(lower, OptionalDouble.of(copy[middle]));
        }
    }

    /**
     * Finds the median value(s) from an array of Comparable objects using their natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order
     * according to their natural comparison method ({@code compareTo}), with {@code null} elements ordered
     * before all non-null elements. The input array does not need to be pre-sorted.
     * Arrays of four or more elements are copied and the copy is sorted; shorter inputs are selected
     * directly by comparison. The input array is not modified.</p>
     *
     * <p>For arrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For arrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] words = {"apple", "banana", "cherry"};
     * Pair<String, Nullable<String>> median = Median.of(words);
     * String medianWord = median.left();  // returns "banana"
     * }</pre>
     *
     * @param <T> the type of elements in the array, which must implement {@code Comparable}.
     * @param source the array of Comparable objects to find the median from. Must not be {@code null} or empty.
     * @return a {@code Pair} containing the median value(s). For odd-length arrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length arrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty.
     * @throws ClassCastException if the selected elements cannot be compared with each other by the chosen ordering
     * @see #of(Comparable[], int, int)
     * @see #of(Object[], Comparator)
     * @see N#lowerMedian(Comparable[])
     */
    public static <T extends Comparable<? super T>> Pair<T, Nullable<T>> of(final T[] source) throws IllegalArgumentException, ClassCastException {
        N.checkArgNotEmpty(source, "The specified array 'source' cannot be null or empty");

        return of(source, 0, source.length);
    }

    /**
     * Finds the median value(s) from a subarray of Comparable objects defined by the specified range using their natural ordering.
     *
     * <p>The median represents the middle value(s) when the subarray elements are arranged in sorted order
     * according to their natural comparison method ({@code compareTo}), with {@code null} elements ordered
     * before all non-null elements. The input array does not need to be pre-sorted.
     * This method operates on a contiguous subarray defined by the range [fromIndex, toIndex) and delegates
     * to the comparator-based version using a null-first natural order comparator.</p>
     *
     * <p>For subarrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For subarrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] words = {"zebra", "apple", "banana", "cherry"};
     * Pair<String, Nullable<String>> median = Median.of(words, 1, 4);
     * // Considers words[1], words[2], words[3]: "apple", "banana", "cherry". Returns ["banana", Nullable.empty()]
     * }</pre>
     *
     * @param <T> the type of elements in the array, which must implement {@code Comparable}.
     * @param source the array of Comparable objects to find the median from. Must not be {@code null} or empty.
     * @param fromIndex the starting index (inclusive) of the range within the array to consider.
     *                  Must be non-negative and less than toIndex.
     * @param toIndex the ending index (exclusive) of the range within the array to consider.
     *                Must be greater than fromIndex and not exceed array length.
     * @return a {@code Pair} containing the median value(s). For odd-length subarrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length subarrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than the
     *                                   length of the array, or {@code fromIndex > toIndex}. The range is
     *                                   validated first, so an out-of-range index always raises this rather
     *                                   than {@code IllegalArgumentException}.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty, or if the (in-range)
     *         {@code toIndex - fromIndex} is less than 1.
     * @throws ClassCastException if the selected elements cannot be compared with each other by the chosen ordering
     * @see #of(Comparable[])
     * @see #of(Object[], int, int, Comparator)
     * @see N#lowerMedian(Comparable[], int, int)
     */
    public static <T extends Comparable<? super T>> Pair<T, Nullable<T>> of(final T[] source, final int fromIndex, final int toIndex)
            throws IndexOutOfBoundsException, IllegalArgumentException, ClassCastException {
        return of(source, fromIndex, toIndex, Comparators.naturalOrder());
    }

    /**
     * Finds the median value(s) from an array of objects using a custom comparator for ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order
     * according to the provided comparator. The input array does not need to be pre-sorted. This method
     * uses the supplied comparator, allowing median calculation on objects that may not implement Comparable
     * or when a different ordering is desired. Arrays of four or more elements are copied and sorted;
     * shorter inputs use the selection paths described in the class documentation.</p>
     *
     * <p><strong>Note:</strong> {@code comparator} must not be {@code null}; an {@code IllegalArgumentException} is thrown if it is.
     * A custom comparator that does not handle nulls may throw {@code NullPointerException} when the input
     * contains {@code null} elements.</p>
     *
     * <p>For arrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For arrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] words = {"apple", "pie", "banana"};
     * Pair<String, Nullable<String>> median = Median.of(words, Comparator.comparing(String::length));
     * String medianWord = median.left();  // returns "apple" (middle length)
     * }</pre>
     *
     * @param <T> the type of elements in the array.
     * @param source the array of objects to find the median from. Must not be {@code null} or empty.
     * @param comparator the comparator used for ordering elements; must not be {@code null}.
     * @return a {@code Pair} containing the median value(s). For odd-length arrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length arrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty, or if {@code comparator} is
     *         {@code null}.
     * @throws ClassCastException if the selected elements cannot be compared with each other by the chosen ordering
     * @throws NullPointerException if the comparator is invoked for a selected null element and does not accept nulls
     * @see #of(Object[], int, int, Comparator)
     * @see #of(Comparable[])
     * @see N#lowerMedian(Object[], Comparator)
     */
    public static <T> Pair<T, Nullable<T>> of(final T[] source, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException, NullPointerException {
        N.checkArgNotEmpty(source, "The specified array 'source' cannot be null or empty");
        N.checkArgNotNull(comparator, cs.comparator);

        return of(source, 0, source.length, comparator);
    }

    /**
     * Finds the median value(s) from a subarray of objects defined by the specified range using a custom comparator for ordering.
     *
     * <p>The median represents the middle value(s) when the subarray elements are arranged in sorted order
     * according to the provided comparator. The input array does not need to be pre-sorted. This method
     * operates on the contiguous range [fromIndex, toIndex), leaving the input array unmodified. Ranges of
     * one to three elements are compared directly; larger ranges are copied and the copy is sorted.</p>
     *
     * <p><strong>Note:</strong> {@code comparator} must not be {@code null}; an {@code IllegalArgumentException} is thrown if it is.
     * A custom comparator that does not handle nulls may throw {@code NullPointerException} when the input
     * contains {@code null} elements.</p>
     *
     * <p>For subarrays with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For subarrays with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] words = {"elephant", "ant", "bee", "tiger"};
     * Pair<String, Nullable<String>> median = Median.of(words, 1, 4, Comparator.comparing(String::length));
     * // Considers words[1], words[2], words[3]: "ant", "bee", "tiger". Returns ["bee", Nullable.empty()]
     * }</pre>
     *
     * @param <T> the type of elements in the array.
     * @param source the array of objects to find the median from. Must not be {@code null} or empty.
     * @param fromIndex the starting index (inclusive) of the range within the array to consider.
     *                  Must be non-negative and less than toIndex.
     * @param toIndex the ending index (exclusive) of the range within the array to consider.
     *                Must be greater than fromIndex and not exceed array length.
     * @param comparator the comparator used for ordering elements; must not be {@code null}.
     * @return a {@code Pair} containing the median value(s). For odd-length subarrays, the {@code left}
     *         contains the median and {@code right} is empty. For even-length subarrays, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than the
     *                                   length of the array, or {@code fromIndex > toIndex}. The range is
     *                                   validated before the emptiness check, so an out-of-range index raises
     *                                   this rather than the empty-input {@code IllegalArgumentException}.
     * @throws IllegalArgumentException if the specified array is {@code null} or empty, if the (in-range)
     *         {@code toIndex - fromIndex} is less than 1, or if {@code comparator} is {@code null}.
     * @throws ClassCastException if the selected elements cannot be compared with each other by the chosen ordering
     * @throws NullPointerException if the comparator is invoked for a selected null element and does not accept nulls
     * @see #of(Object[], Comparator)
     * @see #of(Comparable[], int, int)
     * @see N#lowerMedian(Object[], int, int, Comparator)
     */
    public static <T> Pair<T, Nullable<T>> of(final T[] source, final int fromIndex, final int toIndex, final Comparator<? super T> comparator)
            throws IndexOutOfBoundsException, IllegalArgumentException, ClassCastException, NullPointerException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(source));

        if (N.isEmpty(source) || fromIndex >= toIndex) {
            throw new IllegalArgumentException("Source array is null/empty, or the range is empty: toIndex - fromIndex must be >= 1");
        }

        N.checkArgNotNull(comparator, cs.comparator);

        final int len = toIndex - fromIndex;

        if (len == 1) {
            // Nullable preserves a present null upper median separately from an absent odd-size counterpart.
            return Pair.of(source[fromIndex], Nullable.empty());
        } else if (len == 2) {
            return comparator.compare(source[fromIndex], source[fromIndex + 1]) <= 0 ? Pair.of(source[fromIndex], Nullable.of(source[fromIndex + 1]))
                    : Pair.of(source[fromIndex + 1], Nullable.of(source[fromIndex]));
        } else if (len == 3) {
            return Pair.of(median3(source[fromIndex], source[fromIndex + 1], source[fromIndex + 2], comparator), Nullable.empty());
        } else {
            // Sort a copy to preserve the source and allow null-tolerant comparators. The stable sort
            // also preserves encounter order among values that the comparator considers equal.
            final T[] copy = N.copyOfRange(source, fromIndex, toIndex);
            N.sort(copy, comparator);

            return len % 2 == 0 ? Pair.of(copy[len / 2 - 1], Nullable.of(copy[len / 2])) : Pair.of(copy[len / 2], Nullable.empty());
        }
    }

    /**
     * Finds the median value(s) from a collection of Comparable objects using their natural ordering.
     *
     * <p>The median represents the middle value(s) when the collection elements are arranged in sorted order
     * according to their natural comparison method ({@code compareTo}), with {@code null} elements ordered
     * before all non-null elements. The input collection does not need to be sorted.
     * The collection is copied before selection. Copies of four or more elements are sorted; shorter copies
     * are selected directly by comparison. The input collection is not modified.</p>
     *
     * <p>For collections with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For collections with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(10, 5, 20, 15, 25);
     * Pair<Integer, Nullable<Integer>> median = Median.of(numbers);
     * int medianValue = median.left();  // returns 15
     * }</pre>
     *
     * @param <T> the type of elements in the collection, which must implement Comparable.
     * @param source the collection of Comparable objects to find the median from. Must not be {@code null} or empty.
     * @return a {@code Pair} containing the median value(s). For odd-size collections, the {@code left}
     *         contains the median and {@code right} is empty. For even-size collections, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IllegalArgumentException if the specified collection is {@code null} or empty.
     * @throws ClassCastException if the selected elements cannot be compared with each other by the chosen ordering
     * @see #of(Collection, Comparator)
     * @see #of(Collection, int, int)
     * @see N#lowerMedian(Collection)
     * @see Iterables#lowerMedian(Collection)
     */
    public static <T extends Comparable<? super T>> Pair<T, Nullable<T>> of(final Collection<? extends T> source)
            throws IllegalArgumentException, ClassCastException {
        return of(source, Comparators.naturalOrder());
    }

    /**
     * Finds the median value(s) from a collection of objects using a custom comparator for ordering.
     *
     * <p>The median represents the middle value(s) when the collection elements are arranged in sorted order
     * according to the provided comparator. The input collection does not need to be sorted. This method
     * copies the collection and uses the supplied comparator for selection, providing flexibility for objects
     * that may not implement Comparable or when a different ordering than natural order is desired.</p>
     *
     * <p>Copies of four or more elements are sorted; shorter copies use the selection paths described
     * in the class documentation. The input collection is not modified.</p>
     *
     * <p><strong>Note:</strong> {@code comparator} must not be {@code null}; an {@code IllegalArgumentException} is thrown if it is.
     * A custom comparator that does not handle nulls may throw {@code NullPointerException} when the input
     * contains {@code null} elements.</p>
     *
     * <p>For collections with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For collections with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<String> words = new HashSet<>(Arrays.asList("apple", "pie", "banana"));
     * Pair<String, Nullable<String>> median = Median.of(words, Comparator.comparing(String::length));
     * String medianWord = median.left();  // the word with the median length
     * }</pre>
     *
     * @param <T> the type of elements in the collection.
     * @param source the collection of objects to find the median from. Must not be {@code null} or empty.
     * @param comparator the comparator used for ordering elements; must not be {@code null}.
     * @return a {@code Pair} containing the median value(s). For odd-size collections, the {@code left}
     *         contains the median and {@code right} is empty. For even-size collections, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IllegalArgumentException if the specified collection is {@code null} or empty, or if {@code comparator} is
     *         {@code null}.
     * @throws ClassCastException if the selected elements cannot be compared with each other by the chosen ordering
     * @throws NullPointerException if the comparator is invoked for a selected null element and does not accept nulls
     * @see #of(Collection)
     * @see #of(Collection, int, int, Comparator)
     * @see N#lowerMedian(Collection, Comparator)
     * @see Iterables#lowerMedian(Collection, Comparator)
     */
    public static <T> Pair<T, Nullable<T>> of(final Collection<? extends T> source, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException, NullPointerException {
        if (N.isEmpty(source)) {
            throw new IllegalArgumentException("Source collection is null or empty");
        }

        N.checkArgNotNull(comparator, cs.comparator);

        @SuppressWarnings("unchecked")
        final T[] copy = (T[]) source.toArray();
        final int len = copy.length;

        if (len == 0) {
            // Reached only when the collection reported a non-zero size above but yielded no elements while
            // being copied - a concurrently shrinking collection, or one whose size() disagrees with its iterator.
            throw new IllegalArgumentException("Source collection yielded no elements while being copied");
        } else if (len == 1) {
            return Pair.of(copy[0], Nullable.empty());
        } else if (len == 2) {
            return comparator.compare(copy[0], copy[1]) <= 0 ? Pair.of(copy[0], Nullable.of(copy[1])) : Pair.of(copy[1], Nullable.of(copy[0]));
        } else if (len == 3) {
            return Pair.of(median3(copy[0], copy[1], copy[2], comparator), Nullable.empty());
        } else {
            N.sort(copy, comparator);

            return len % 2 == 0 ? Pair.of(copy[len / 2 - 1], Nullable.of(copy[len / 2])) : Pair.of(copy[len / 2], Nullable.empty());
        }
    }

    /**
     * Finds the median value(s) from a subcollection of Comparable objects defined by the specified range using their natural ordering.
     *
     * <p>The median represents the middle value(s) when the subcollection elements are arranged in sorted order
     * according to their natural comparison method ({@code compareTo}), with {@code null} elements ordered
     * before all non-null elements. The input collection does not need to be sorted.
     * This method extracts a slice of the collection defined by the range [fromIndex, toIndex) and delegates
     * to the comparator-based version using a null-first natural order comparator.</p>
     *
     * <p>The method validates the range bounds and copies only the elements within {@code [fromIndex, toIndex)}
     * for median selection, so elements outside the target range are not stored.</p>
     *
     * <p>For subcollections with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For subcollections with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(100, 50, 75, 25, 90);
     * Pair<Integer, Nullable<Integer>> median = Median.of(numbers, 1, 4);
     * // Considers elements at indices 1, 2, 3: 50, 75, 25. Returns [50, Nullable.empty()]
     * }</pre>
     *
     * @param <T> the type of elements in the collection, which must implement Comparable.
     * @param source the collection of Comparable objects to find the median from. Must not be {@code null} or empty.
     * @param fromIndex the starting index (inclusive) of the range within the collection to consider.
     *                  Must be non-negative and less than toIndex.
     * @param toIndex the ending index (exclusive) of the range within the collection to consider.
     *                Must be greater than fromIndex and not exceed collection size.
     * @return a {@code Pair} containing the median value(s). For odd-size subcollections, the {@code left}
     *         contains the median and {@code right} is empty. For even-size subcollections, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than the
     *                                   size of the collection, or {@code fromIndex > toIndex}. The range is
     *                                   validated first, so an out-of-range index always raises this rather
     *                                   than {@code IllegalArgumentException}.
     * @throws IllegalArgumentException if the specified collection is {@code null} or empty, or if the
     *         (in-range) {@code toIndex - fromIndex} is less than 1.
     * @throws ClassCastException if the selected elements cannot be compared with each other by the chosen ordering
     * @see #of(Collection)
     * @see #of(Collection, int, int, Comparator)
     * @see N#lowerMedian(Collection, int, int)
     */
    public static <T extends Comparable<? super T>> Pair<T, Nullable<T>> of(final Collection<? extends T> source, final int fromIndex, final int toIndex)
            throws IndexOutOfBoundsException, IllegalArgumentException, ClassCastException {
        return of(source, fromIndex, toIndex, Comparators.naturalOrder());
    }

    /**
     * Finds the median value(s) from a subcollection of objects defined by the specified range using a custom comparator for ordering.
     *
     * <p>The median represents the middle value(s) when the subcollection elements are arranged in sorted order
     * according to the provided comparator. The input collection does not need to be sorted. This method
     * extracts a slice of the collection defined by the range [fromIndex, toIndex) and then applies the
     * median-finding algorithm to the resulting subcollection.</p>
     *
     * <p>The method validates the input parameters and range bounds, then copies only the elements within
     * {@code [fromIndex, toIndex)} for median selection; elements outside the target range are not stored.</p>
     *
     * <p><strong>Note:</strong> {@code comparator} must not be {@code null}; an {@code IllegalArgumentException} is thrown if it is.
     * A custom comparator that does not handle nulls may throw {@code NullPointerException} when the input
     * contains {@code null} elements.</p>
     *
     * <p>For subcollections with an odd number of elements, returns the single median value in the {@code left}
     * component of the pair, with the {@code right} component empty.</p>
     *
     * <p>For subcollections with an even number of elements, returns the two median values, with the smaller
     * value in the {@code left} component and the larger value in the {@code right} component.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> words = Arrays.asList("elephant", "ant", "bee", "tiger", "cat");
     * Pair<String, Nullable<String>> median = Median.of(words, 1, 4, Comparator.comparing(String::length));
     * // Considers words at indices 1, 2, 3: "ant", "bee", "tiger". Returns ["bee", Nullable.empty()]
     * }</pre>
     *
     * @param <T> the type of elements in the collection.
     * @param source the collection of objects to find the median from. Must not be {@code null} or empty.
     * @param fromIndex the starting index (inclusive) of the range within the collection to consider.
     *                  Must be non-negative and less than toIndex.
     * @param toIndex the ending index (exclusive) of the range within the collection to consider.
     *                Must be greater than fromIndex and not exceed collection size.
     * @param comparator the comparator used for ordering elements; must not be {@code null}.
     * @return a {@code Pair} containing the median value(s). For odd-size subcollections, the {@code left}
     *         contains the median and {@code right} is empty. For even-size subcollections, the {@code left}
     *         contains the smaller median and {@code right} contains the larger median.
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than the
     *                                   size of the collection, or {@code fromIndex > toIndex}. The range is
     *                                   validated before the emptiness check, so an out-of-range index raises
     *                                   this rather than the empty-input {@code IllegalArgumentException}.
     * @throws IllegalArgumentException if the specified collection is {@code null} or empty, if the (in-range)
     *         {@code toIndex - fromIndex} is less than 1, or if {@code comparator} is {@code null}.
     * @throws ClassCastException if the selected elements cannot be compared with each other by the chosen ordering
     * @throws NullPointerException if the comparator is invoked for a selected null element and does not accept nulls
     * @see #of(Collection, Comparator)
     * @see #of(Collection, int, int)
     * @see N#lowerMedian(Collection, int, int, Comparator)
     */
    public static <T> Pair<T, Nullable<T>> of(final Collection<? extends T> source, final int fromIndex, final int toIndex,
            final Comparator<? super T> comparator) throws IndexOutOfBoundsException, IllegalArgumentException, ClassCastException, NullPointerException {
        final int size = N.size(source);
        N.checkFromToIndex(fromIndex, toIndex, size);

        if (source == null || size == 0 || fromIndex >= toIndex) {
            throw new IllegalArgumentException("Source collection is null/empty, or the range is empty: toIndex - fromIndex must be >= 1"); //NOSONAR
        }

        N.checkArgNotNull(comparator, cs.comparator);

        final int expectedLen = toIndex - fromIndex;
        final Object[] copy = new Object[expectedLen];
        int actualLen = 0;

        if (source instanceof List<? extends T> list && InternalUtil.isIndexReadable(source)) {
            for (int i = fromIndex; i < toIndex; i++) {
                copy[actualLen++] = list.get(i);
            }
        } else if (source instanceof List<? extends T> list) {
            // Owner decision 2026-11-28 (do not change): r162 behaviour. A list that shrinks below fromIndex during the call is
            // unsupported caller misuse (input-stability contract); its IndexOutOfBoundsException is not translated (rolled back).
            final ListIterator<? extends T> iter = list.listIterator(fromIndex);

            while (actualLen < expectedLen && iter.hasNext()) {
                copy[actualLen++] = iter.next();
            }
        } else {
            final Iterator<? extends T> iter = source.iterator();

            for (int i = 0; i < fromIndex && iter.hasNext(); i++) {
                iter.next();
            }

            while (actualLen < expectedLen && iter.hasNext()) {
                copy[actualLen++] = iter.next();
            }
        }

        if (actualLen == 0) {
            throw new IllegalArgumentException("Source collection yielded no elements while being copied");
        }

        @SuppressWarnings("unchecked")
        final T[] elements = (T[]) copy;

        if (actualLen == 1) {
            return Pair.of(elements[0], Nullable.empty());
        } else if (actualLen == 2) {
            return comparator.compare(elements[0], elements[1]) <= 0 ? Pair.of(elements[0], Nullable.of(elements[1]))
                    : Pair.of(elements[1], Nullable.of(elements[0]));
        } else if (actualLen == 3) {
            return Pair.of(median3(elements[0], elements[1], elements[2], comparator), Nullable.empty());
        } else {
            N.sort(elements, 0, actualLen, comparator);

            return actualLen % 2 == 0 ? Pair.of(elements[actualLen / 2 - 1], Nullable.of(elements[actualLen / 2]))
                    : Pair.of(elements[actualLen / 2], Nullable.empty());
        }
    }

    // Selects the middle element of [a, b, c] in 2-3 comparisons while matching a stable sort on ties.
    private static <T> T median3(final T a, final T b, final T c, final Comparator<? super T> comparator) {
        if (comparator.compare(a, b) <= 0) {
            if (comparator.compare(b, c) <= 0) {
                return b;
            }
            return comparator.compare(a, c) <= 0 ? c : a;
        } else {
            if (comparator.compare(a, c) <= 0) {
                return a;
            }
            return comparator.compare(b, c) <= 0 ? c : b;
        }
    }
}
