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

import java.util.Arrays;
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
 * modifying the input. Selection uses at most O(n) auxiliary space for a defensive copy.
 * The int, long, float and double overloads use selection with a bounded amount of partitioning work and an
 * O(n log n) sorting fallback. Large object arrays and some lists can use the same strategy.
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
 * <p><b>Algorithm.</b> For {@code int}, {@code long}, {@code float} and {@code double}, a single selection
 * locates the upper middle element. For even lengths, the lower middle element is either adjacent
 * or the maximum of the last partition discarded on the left. Selection switches to sorting if its
 * work budget runs out. When a selected rank contains a NaN, large ranges are sorted on a copy to
 * keep the NaN bit pattern chosen by {@link java.util.Arrays#sort(double[])} or its float counterpart.
 * The algorithm accounts for both zero signs when determining their ranks.</p>
 *
 * <p>Large byte, short and char ranges use a fixed table of 256 counts. For large object arrays
 * and plain array-backed lists, the algorithm first checks whether the middle elements already have
 * the required ranks. Otherwise it selects a rank on a copy and consults the original order to resolve
 * ties, or uses a stable sort when a long run is likely. Other object inputs are generally sorted on
 * a copy. Ranges of one to three elements use direct comparisons.</p>
 *
 * <p>For lists returned by {@link java.util.Collections#nCopies(int, Object)} and their
 * {@link ImmutableList} and {@link ImmutableCollection#wrap(Collection) ImmutableCollection} views,
 * every rank refers to the same object. Finding the medians takes constant time and space.</p>
 *
 * <p><b>Multisets.</b> Whole-collection overloads include every occurrence even when {@link Multiset#size()}
 * has reached {@link Integer#MAX_VALUE}. For heavily repeated inputs, the algorithm clips each entry to the
 * requested range in encounter order, stably sorts the surviving entries and locates the middle occurrences by
 * their counts. The working space is then proportional to the number of distinct entries in the range.
 * This also applies to a multiset wrapped with {@link ImmutableCollection#wrap(Collection)}.</p>
 *
 * <p>Whole-collection overloads also include all occurrences in other collections when
 * {@link Collection#size()} has saturated. When the range is too large for one array, the
 * algorithm stores consecutive runs of the same reference and stably sorts the runs.
 * The auxiliary space is proportional to the number of runs.</p>
 *
 * <p><b>Tie handling.</b> Object array and collection overloads return the elements a stable sort would
 * place at the middle positions. For primitives, the choice among values that compare equal is unspecified.</p>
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

    private static final int MIN_INDEXED_RANK_SIZE = 1024;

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
     * Large arrays use a fixed table of occurrence counts. Smaller arrays are sorted on a copy
     * or compared directly. The input is not modified.</p>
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
     * Only values in {@code [fromIndex, toIndex)} contribute. Large ranges use a fixed table
     * of occurrence counts. Smaller ranges are sorted on a copy or compared directly.
     * The input is not modified.</p>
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
            final N.RankPair pair = N.medianPair(source, fromIndex, toIndex);
            return Pair.of((char) pair.lower(), (len & 1) == 0 ? OptionalChar.of((char) pair.upper()) : OptionalChar.empty());
        }
    }

    /**
     * Finds the median value(s) from an array of bytes using natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order.
     * Large arrays use a fixed table of occurrence counts. Smaller arrays are sorted on a copy
     * or compared directly. The input is not modified.</p>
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
     * Only values in {@code [fromIndex, toIndex)} contribute. Large ranges use a fixed table
     * of occurrence counts. Smaller ranges are sorted on a copy or compared directly.
     * The input is not modified.</p>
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
            final N.RankPair pair = N.medianPair(source, fromIndex, toIndex);
            return Pair.of((byte) pair.lower(), (len & 1) == 0 ? OptionalByte.of((byte) pair.upper()) : OptionalByte.empty());
        }
    }

    /**
     * Finds the median value(s) from an array of short integers using natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order.
     * Large arrays use a fixed table of occurrence counts. Smaller arrays are sorted on a copy
     * or compared directly. The input is not modified.</p>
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
     * Only values in {@code [fromIndex, toIndex)} contribute. Large ranges use a fixed table
     * of occurrence counts. Smaller ranges are sorted on a copy or compared directly.
     * The input is not modified.</p>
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
            final N.RankPair pair = N.medianPair(source, fromIndex, toIndex);
            return Pair.of((short) pair.lower(), (len & 1) == 0 ? OptionalShort.of((short) pair.upper()) : OptionalShort.empty());
        }
    }

    /**
     * Finds the median value(s) from an array of integers using natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. Selection takes expected O(n) time and O(n log n) time in the worst case.
     * Small or ordered arrays can be read directly. Other arrays are copied for selection. The input is not modified.</p>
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
     * by the range [fromIndex, toIndex). Selection takes expected O(n) time and O(n log n) time in the worst case.
     * Small or ordered ranges can be read directly. Other ranges are copied for selection. The input is not modified.</p>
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
        } else if (len == 4) {
            int a0 = source[fromIndex];
            int a1 = source[fromIndex + 1];
            int a2 = source[fromIndex + 2];
            int a3 = source[fromIndex + 3];

            if (a0 > a1) {
                final int t = a0;
                a0 = a1;
                a1 = t;
            }

            if (a2 > a3) {
                final int t = a2;
                a2 = a3;
                a3 = t;
            }

            final int lower = a0 > a2 ? a0 : a2;
            final int upper = a1 < a3 ? a1 : a3;

            return lower <= upper ? Pair.of(lower, OptionalInt.of(upper)) : Pair.of(upper, OptionalInt.of(lower));
        } else if (len == 5) {
            return Pair.of(N.medianOfFive(source[fromIndex], source[fromIndex + 1], source[fromIndex + 2], source[fromIndex + 3], source[fromIndex + 4]),
                    OptionalInt.empty());
        } else {
            final int middle = len >>> 1;
            final int order = N.rangeOrder(source, fromIndex, toIndex);

            if (order > 0) {
                return (len & 1) != 0 ? Pair.of(source[fromIndex + middle], OptionalInt.empty())
                        : Pair.of(source[fromIndex + middle - 1], OptionalInt.of(source[fromIndex + middle]));
            } else if (order < 0) {
                return (len & 1) != 0 ? Pair.of(source[toIndex - 1 - middle], OptionalInt.empty())
                        : Pair.of(source[toIndex - middle], OptionalInt.of(source[toIndex - 1 - middle]));
            }

            final int[] copy = N.copyOfRange(source, fromIndex, toIndex);
            final int lower = N.selectMedianInPlace(copy);
            return Pair.of(lower, (len & 1) == 0 ? OptionalInt.of(copy[middle]) : OptionalInt.empty());
        }
    }

    /**
     * Finds the median value(s) from an array of long integers using natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. Selection takes expected O(n) time and O(n log n) time in the worst case.
     * Small or ordered arrays can be read directly. Other arrays are copied for selection. The input is not modified.</p>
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
     * by the range [fromIndex, toIndex). Selection takes expected O(n) time and O(n log n) time in the worst case.
     * Small or ordered ranges can be read directly. Other ranges are copied for selection. The input is not modified.</p>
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
        } else if (len == 4) {
            long a0 = source[fromIndex];
            long a1 = source[fromIndex + 1];
            long a2 = source[fromIndex + 2];
            long a3 = source[fromIndex + 3];

            if (a0 > a1) {
                final long t = a0;
                a0 = a1;
                a1 = t;
            }

            if (a2 > a3) {
                final long t = a2;
                a2 = a3;
                a3 = t;
            }

            final long lower = a0 > a2 ? a0 : a2;
            final long upper = a1 < a3 ? a1 : a3;

            return lower <= upper ? Pair.of(lower, OptionalLong.of(upper)) : Pair.of(upper, OptionalLong.of(lower));
        } else if (len == 5) {
            return Pair.of(N.medianOfFive(source[fromIndex], source[fromIndex + 1], source[fromIndex + 2], source[fromIndex + 3], source[fromIndex + 4]),
                    OptionalLong.empty());
        } else {
            final int middle = len >>> 1;
            final int order = N.rangeOrder(source, fromIndex, toIndex);

            if (order > 0) {
                return (len & 1) != 0 ? Pair.of(source[fromIndex + middle], OptionalLong.empty())
                        : Pair.of(source[fromIndex + middle - 1], OptionalLong.of(source[fromIndex + middle]));
            } else if (order < 0) {
                return (len & 1) != 0 ? Pair.of(source[toIndex - 1 - middle], OptionalLong.empty())
                        : Pair.of(source[toIndex - middle], OptionalLong.of(source[toIndex - 1 - middle]));
            }

            final long[] copy = N.copyOfRange(source, fromIndex, toIndex);
            final long lower = N.selectMedianInPlace(copy);
            return Pair.of(lower, (len & 1) == 0 ? OptionalLong.of(copy[middle]) : OptionalLong.empty());
        }
    }

    /**
     * Finds the median value(s) from an array of float values using natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. Selection takes expected O(n) time and O(n log n) time in the worst case.
     * Small or ordered arrays can be read directly. Other arrays are copied for selection. The input is not modified.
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
     * by the range [fromIndex, toIndex). Selection takes expected O(n) time and O(n log n) time in the worst case.
     * Small or ordered ranges can be read directly. Other ranges are copied for selection. The input is not modified.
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
            if (len == 4) {
                float a0 = source[fromIndex];
                float a1 = source[fromIndex + 1];
                float a2 = source[fromIndex + 2];
                float a3 = source[fromIndex + 3];

                if (!(N.isSpecialFloat(a0) || N.isSpecialFloat(a1) || N.isSpecialFloat(a2) || N.isSpecialFloat(a3))) {
                    if (a0 > a1) {
                        final float t = a0;
                        a0 = a1;
                        a1 = t;
                    }

                    if (a2 > a3) {
                        final float t = a2;
                        a2 = a3;
                        a3 = t;
                    }

                    final float lower = a0 > a2 ? a0 : a2;
                    final float upper = a1 < a3 ? a1 : a3;

                    return lower <= upper ? Pair.of(lower, OptionalFloat.of(upper)) : Pair.of(upper, OptionalFloat.of(lower));
                }
            } else if (len == 5) {
                final float a0 = source[fromIndex];
                final float a1 = source[fromIndex + 1];
                final float a2 = source[fromIndex + 2];
                final float a3 = source[fromIndex + 3];
                final float a4 = source[fromIndex + 4];

                if (!(N.isSpecialFloat(a0) || N.isSpecialFloat(a1) || N.isSpecialFloat(a2) || N.isSpecialFloat(a3) || N.isSpecialFloat(a4))) {
                    return Pair.of(N.medianOfFive(a0, a1, a2, a3, a4), OptionalFloat.empty());
                }
            }

            final int middle = len >>> 1;
            final int order = N.rangeOrderForRank(source, fromIndex, toIndex, middle);

            if (order == 1) {
                return (len & 1) != 0 ? Pair.of(source[fromIndex + middle], OptionalFloat.empty())
                        : Pair.of(source[fromIndex + middle - 1], OptionalFloat.of(source[fromIndex + middle]));
            } else if (order == -1) {
                return (len & 1) != 0 ? Pair.of(source[toIndex - 1 - middle], OptionalFloat.empty())
                        : Pair.of(source[toIndex - middle], OptionalFloat.of(source[toIndex - 1 - middle]));
            }

            final float[] copy = N.copyOfRange(source, fromIndex, toIndex);
            final float lower = N.selectMedianInPlace(copy, order == 2);
            return Pair.of(lower, (len & 1) == 0 ? OptionalFloat.of(copy[middle]) : OptionalFloat.empty());
        }
    }

    /**
     * Finds the median value(s) from an array of double values using natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order.
     * The input array does not need to be pre-sorted. Selection takes expected O(n) time and O(n log n) time in the worst case.
     * Small or ordered arrays can be read directly. Other arrays are copied for selection. The input is not modified.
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
     * by the range [fromIndex, toIndex). Selection takes expected O(n) time and O(n log n) time in the worst case.
     * Small or ordered ranges can be read directly. Other ranges are copied for selection. The input is not modified.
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
            if (len == 4) {
                double a0 = source[fromIndex];
                double a1 = source[fromIndex + 1];
                double a2 = source[fromIndex + 2];
                double a3 = source[fromIndex + 3];

                if (!(N.isSpecialDouble(a0) || N.isSpecialDouble(a1) || N.isSpecialDouble(a2) || N.isSpecialDouble(a3))) {
                    if (a0 > a1) {
                        final double t = a0;
                        a0 = a1;
                        a1 = t;
                    }

                    if (a2 > a3) {
                        final double t = a2;
                        a2 = a3;
                        a3 = t;
                    }

                    final double lower = a0 > a2 ? a0 : a2;
                    final double upper = a1 < a3 ? a1 : a3;

                    return lower <= upper ? Pair.of(lower, OptionalDouble.of(upper)) : Pair.of(upper, OptionalDouble.of(lower));
                }
            } else if (len == 5) {
                final double a0 = source[fromIndex];
                final double a1 = source[fromIndex + 1];
                final double a2 = source[fromIndex + 2];
                final double a3 = source[fromIndex + 3];
                final double a4 = source[fromIndex + 4];

                if (!(N.isSpecialDouble(a0) || N.isSpecialDouble(a1) || N.isSpecialDouble(a2) || N.isSpecialDouble(a3) || N.isSpecialDouble(a4))) {
                    return Pair.of(N.medianOfFive(a0, a1, a2, a3, a4), OptionalDouble.empty());
                }
            }

            final int middle = len >>> 1;
            final int order = N.rangeOrderForRank(source, fromIndex, toIndex, middle);

            if (order == 1) {
                return (len & 1) != 0 ? Pair.of(source[fromIndex + middle], OptionalDouble.empty())
                        : Pair.of(source[fromIndex + middle - 1], OptionalDouble.of(source[fromIndex + middle]));
            } else if (order == -1) {
                return (len & 1) != 0 ? Pair.of(source[toIndex - 1 - middle], OptionalDouble.empty())
                        : Pair.of(source[toIndex - middle], OptionalDouble.of(source[toIndex - 1 - middle]));
            }

            final double[] copy = N.copyOfRange(source, fromIndex, toIndex);
            final double lower = N.selectMedianInPlace(copy, order == 2);
            return Pair.of(lower, (len & 1) == 0 ? OptionalDouble.of(copy[middle]) : OptionalDouble.empty());
        }
    }

    /**
     * Finds the median value(s) from an array of Comparable objects using their natural ordering.
     *
     * <p>The median represents the middle value(s) when the array elements are arranged in sorted order
     * according to their natural comparison method ({@code compareTo}), with {@code null} elements ordered
     * before all non-null elements. The input array does not need to be pre-sorted.
     * When elements compare equal, their original order determines which ones are returned.
     * The input array is left unchanged.</p>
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
     * <p>The result contains the same objects as the middle positions of a stable sort with the supplied
     * comparator. The elements need not implement {@link Comparable}. The input array is left unchanged.</p>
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
        return of(source, 0, source.length, comparator);
    }

    /**
     * Finds the median value(s) from a subarray of objects defined by the specified range using a custom comparator for ordering.
     *
     * <p>Only the range {@code [fromIndex, toIndex)} participates in the comparison. The result contains
     * the same objects as the middle positions of a stable sort of that range with the supplied comparator.
     * The input array is left unchanged.</p>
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
        } else if (len >= MIN_INDEXED_RANK_SIZE) {
            return medianByRank(Arrays.asList(source), fromIndex, toIndex, comparator);
        } else {
            return medianOfCopy(N.copyOfRange(source, fromIndex, toIndex), len, comparator);
        }
    }

    /**
     * Finds the median value(s) from a collection of Comparable objects using their natural ordering.
     *
     * <p>The median represents the middle value(s) when the collection elements are arranged in sorted order
     * according to their natural comparison method ({@code compareTo}), with {@code null} elements ordered
     * before all non-null elements. The input collection does not need to be sorted.
     * Every occurrence contributes, even if {@link Collection#size()} has saturated.
     * The input collection is not modified.</p>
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
     * @throws ArithmeticException if the collection contains more than {@link Long#MAX_VALUE} occurrences.
     * @throws IllegalArgumentException if the specified collection is {@code null} or empty.
     * @throws ClassCastException if the selected elements cannot be compared with each other by the chosen ordering
     * @see #of(Collection, Comparator)
     * @see #of(Collection, int, int)
     * @see N#lowerMedian(Collection)
     * @see Iterables#lowerMedian(Collection)
     */
    public static <T extends Comparable<? super T>> Pair<T, Nullable<T>> of(final Collection<? extends T> source)
            throws ArithmeticException, IllegalArgumentException, ClassCastException {
        return of(source, Comparators.naturalOrder());
    }

    /**
     * Finds the median value(s) from a collection of objects using a custom comparator for ordering.
     *
     * <p>The median represents the middle value(s) when the collection elements are arranged in sorted order
     * according to the provided comparator. Equal elements retain their encounter order.
     * Every occurrence contributes, even if {@link Collection#size()} has saturated. The input collection is not modified.</p>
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
     * @throws ArithmeticException if the collection contains more than {@link Long#MAX_VALUE} occurrences.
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
            throws ArithmeticException, IllegalArgumentException, ClassCastException, NullPointerException {
        if (N.isEmpty(source)) {
            throw new IllegalArgumentException("Source collection is null or empty");
        }

        N.checkArgNotNull(comparator, cs.comparator);

        // A plain immutable view preserves every occurrence but hides the compact representation.
        final Collection<? extends T> elements = N.occurrenceSource(source);
        if (N.isCopiesList(elements)) {
            return medianOfCopies(elements, elements.size(), comparator);
        }

        if (elements instanceof Multiset<? extends T> counts) {
            // Collection.size() saturates. The upper median can be beyond Integer.MAX_VALUE.
            final long total = counts.sumOfOccurrences();

            if (N.useMultisetCounts(counts, total)) {
                return medianOfRuns(counts, 0, total, comparator);
            }
        } else if (source.size() > N.MAX_ARRAY_SIZE) {
            final N.RankedRange<T> range = N.largeMedianRuns(source, 0, Long.MAX_VALUE, comparator);
            return medianOfRuns(range.runs(), range.length());
        }

        if (source instanceof List<? extends T> list && InternalUtil.isIndexReadable(list)) {
            return medianOfList(list, 0, list.size(), comparator);
        }

        final Object[] copy = source.toArray();
        return medianOfCopy(copy, copy.length, comparator);
    }

    /**
     * Finds the median value(s) from a subcollection of Comparable objects defined by the specified range using their natural ordering.
     *
     * <p>The median represents the middle value(s) when the subcollection elements are arranged in sorted order
     * according to their natural comparison method ({@code compareTo}), with {@code null} elements ordered
     * before all non-null elements. The input collection does not need to be sorted.
     * The range selects occurrences in encounter order before sorting. In a {@link Multiset}, a range
     * may start or end inside a group of equal occurrences.</p>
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
     * according to the provided comparator. The range selects occurrences in encounter order before
     * sorting. Equal elements retain that order. For a {@link Multiset}, only occurrences inside
     * {@code [fromIndex, toIndex)} contribute to the ranks.</p>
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
        final Collection<? extends T> elements = N.occurrenceSource(source);

        if (N.isCopiesList(elements)) {
            return medianOfCopies(elements, expectedLen, comparator);
        }

        // For a short slice, skip whole runs and copy just the requested occurrences.
        if (expectedLen > 32 && elements instanceof Multiset<? extends T> counts && N.useMultisetCounts(counts, size)) {
            return medianOfRuns(counts, fromIndex, toIndex, comparator);
        } else if (expectedLen > N.MAX_ARRAY_SIZE) {
            final N.RankedRange<T> range = N.largeMedianRuns(source, fromIndex, expectedLen, comparator);
            return medianOfRuns(range.runs(), range.length());
        }

        if (source instanceof List<? extends T> list && InternalUtil.isIndexReadable(list)) {
            return medianOfList(list, fromIndex, toIndex, comparator);
        }

        final Object[] copy = new Object[expectedLen];
        int actualLen = 0;

        if (source instanceof List<? extends T> list) {
            // Owner decision 2026-11-28 (do not change): r162 behaviour. A list that shrinks below fromIndex during the call is
            // unsupported caller misuse (input-stability contract); its IndexOutOfBoundsException is not translated (rolled back).
            final ListIterator<? extends T> iter = list.listIterator(fromIndex);

            while (actualLen < expectedLen && iter.hasNext()) {
                copy[actualLen++] = iter.next();
            }
        } else {
            final Iterator<? extends T> iter = elements.iterator();

            Iterators.advance(iter, fromIndex);

            while (actualLen < expectedLen && iter.hasNext()) {
                copy[actualLen++] = iter.next();
            }
        }

        return medianOfCopy(copy, actualLen, comparator);
    }

    // Only for plain array-backed lists. Read all small-range values before invoking the comparator.
    private static <T> Pair<T, Nullable<T>> medianOfList(final List<? extends T> source, final int from, final int to, final Comparator<? super T> comparator) {
        final int length = to - from;
        if (length == 1) {
            return Pair.of(source.get(from), Nullable.empty());
        } else if (length == 2) {
            final T first = source.get(from);
            final T second = source.get(from + 1);
            return comparator.compare(first, second) <= 0 ? Pair.of(first, Nullable.of(second)) : Pair.of(second, Nullable.of(first));
        } else if (length == 3) {
            return Pair.of(median3(source.get(from), source.get(from + 1), source.get(from + 2), comparator), Nullable.empty());
        } else if (length >= MIN_INDEXED_RANK_SIZE) {
            return medianByRank(source, from, to, comparator);
        } else if (from == 0 && to == source.size()) {
            return medianOfCopy(source.toArray(), length, comparator);
        }

        final Object[] copy = new Object[length];
        for (int i = 0; i < length; i++) {
            copy[i] = source.get(from + i);
        }

        return medianOfCopy(copy, length, comparator);
    }

    @SuppressWarnings("unchecked")
    private static <T> Pair<T, Nullable<T>> medianByRank(final List<? extends T> source, final int from, final int to, final Comparator<? super T> comparator) {
        final int length = to - from;
        final int middle = (length - 1) >>> 1;
        final boolean even = (length & 1) == 0;

        // If the elements on each side already belong to that side, the middle
        // objects are exactly the ones a stable sort would pick. For descending
        // inputs require strict comparisons to avoid reversing any boundary ties.
        final int left = from + middle;
        final int right = even ? left + 1 : left;
        final T first = source.get(left);
        final T second = source.get(right);
        final boolean descending = even ? comparator.compare(first, second) > 0 : comparator.compare(source.get(from), first) > 0;
        if (middleRanksMatch(source, from, to, first, second, comparator, descending)) {
            return Pair.of(descending ? second : first, even ? Nullable.of(descending ? first : second) : Nullable.empty());
        }

        final T[] copy = (T[]) (from == 0 && to == source.size() ? source.toArray() : source.subList(from, to).toArray());

        // A few interior comparisons can suggest long ascending runs. TimSort handles
        // those well. This only chooses an algorithm, never determines a rank.
        if (increasingSample(copy, comparator)) {
            return medianOfCopy(copy, length, comparator);
        }

        N.selectInPlace(copy, middle, comparator);
        return stableMedianFromPartition(source, from, to, copy, middle, even, comparator);
    }

    private static <T> boolean middleRanksMatch(final List<? extends T> source, final int from, final int to, final T first, final T second,
            final Comparator<? super T> comparator, final boolean descending) {
        final int middle = from + ((to - from - 1) >>> 1);

        if (descending) {
            for (int i = from, j = to - 1; i < middle; i++, j--) {
                if (comparator.compare(source.get(i), first) <= 0 || comparator.compare(second, source.get(j)) <= 0) {
                    return false;
                }
            }
        } else {
            for (int i = from, j = to - 1; i < middle; i++, j--) {
                if (comparator.compare(source.get(i), first) > 0 || comparator.compare(second, source.get(j)) > 0) {
                    return false;
                }
            }
        }

        return true;
    }

    private static <T> boolean increasingSample(final T[] copy, final Comparator<? super T> comparator) {
        final int stride = copy.length >>> 4;

        for (int i = 1; i < 16; i++) {
            if (comparator.compare(copy[(i - 1) * stride], copy[i * stride]) >= 0) {
                return false;
            }
        }

        return true;
    }

    private static <T> Pair<T, Nullable<T>> stableMedianFromPartition(final List<? extends T> source, final int from, final int to, final T[] copy,
            final int middle, final boolean even, final Comparator<? super T> comparator) {
        final T pivot = copy[middle];

        // Partitioning is unstable. The number of equal elements to the left tells
        // us which occurrence a stable sort places at the lower median.
        int skip = 0;

        for (int j = 0; j < middle; j++) {
            if (comparator.compare(copy[j], pivot) == 0) {
                skip++;
            }
        }

        T lower = null;
        T upper = null;
        boolean hasUpper = false;

        for (int j = from; j < to; j++) {
            final T value = source.get(j);
            final int comparison = comparator.compare(value, pivot);

            if (comparison == 0) {
                if (skip < 0) {
                    return Pair.of(lower, Nullable.of(value));
                }

                if (skip-- == 0) {
                    if (!even) {
                        return Pair.of(value, Nullable.empty());
                    }

                    lower = value;
                }
            } else if (even && comparison > 0 && (!hasUpper || comparator.compare(value, upper) < 0)) {
                // If the tied group ends at the lower median, take the first
                // occurrence of the next larger value, including a possible null.
                upper = value;
                hasUpper = true;
            }
        }

        if (skip >= 0 || !hasUpper) {
            throw new IllegalArgumentException("Comparator changed the ordering of the selected elements");
        }

        return Pair.of(lower, Nullable.of(upper));
    }

    private static <T> Pair<T, Nullable<T>> medianOfCopies(final Collection<? extends T> source, final int length, final Comparator<? super T> comparator) {
        final T value = N.repeatedRank(source, length, comparator);
        return Pair.of(value, (length & 1) == 0 ? Nullable.of(value) : Nullable.empty());
    }

    private static <T> Pair<T, Nullable<T>> medianOfRuns(final Multiset<? extends T> counts, final long from, final long to,
            final Comparator<? super T> comparator) {
        return medianOfRuns(N.<T> rankedRuns(counts, from, to, comparator, false), to - from);
    }

    private static <T> Pair<T, Nullable<T>> medianOfRuns(final List<N.RankedRun<T>> runs, final long length) {
        long lower = (length - 1) / 2;

        for (int i = 0; i < runs.size(); i++) {
            final N.RankedRun<T> run = runs.get(i);

            if (lower < run.count()) {
                if ((length & 1) != 0) {
                    return Pair.of(run.element(), Nullable.empty());
                }

                // The two middle occurrences straddle runs only at the last slot of this run.
                // Guard against a shrinking source whose runs end right at the lower median.
                if (lower + 1 < run.count()) {
                    return Pair.of(run.element(), Nullable.of(run.element()));
                }

                if (i + 1 >= runs.size()) {
                    break;
                }

                return Pair.of(run.element(), Nullable.of(runs.get(i + 1).element()));
            }

            lower -= run.count();
        }

        throw new IllegalArgumentException("Source collection yielded too few occurrences for the selected range");
    }

    @SuppressWarnings("unchecked")
    private static <T> Pair<T, Nullable<T>> medianOfCopy(final Object[] copy, final int actualLen, final Comparator<? super T> comparator) {
        if (actualLen == 0) {
            throw new IllegalArgumentException("Source collection yielded no elements while being copied");
        }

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
