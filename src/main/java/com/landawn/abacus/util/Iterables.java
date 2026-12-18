/*
 * Copyright (c) 2018, Haiyang Li.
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

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.NavigableSet;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.SequencedCollection;
import java.util.Set;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;
import java.util.function.UnaryOperator;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.Range.BoundType;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.u.OptionalShort;

/**
 * Aggregates, searches, collection views and combinatorial operations. Most aggregations and searches
 * return an empty optional on null or empty input. {@link Nullable} distinguishes a matching null element
 * from an absent result. Comparators, extractors and other required callbacks must be non-null.
 *
 * <pre>{@code
 * List<Integer> numbers = Arrays.asList(1, 2, 3, 4, 5);
 * OptionalDouble average = Iterables.averageInt(numbers);  // OptionalDouble[3.0]
 * Nullable<Integer> max = Iterables.max(numbers);          // Nullable[5]
 * OptionalLong sum = Iterables.sumIntToLong(numbers);      // OptionalLong[15]
 * OptionalInt index = Iterables.indexOf(numbers, 2);       // OptionalInt[1]
 * }</pre>
 *
 * <p>The {@code find*} methods take an array or collection because they may traverse it twice.
 * For a single-use source, see {@link Iterators} and {@link com.landawn.abacus.util.stream.Stream}.</p>
 *
 * <p>Natural ordering and the {@code minDouble} and {@code maxDouble} extractors place {@code NaN}
 * above all other values. For example, the minimum of {@code new Double[] {1.0, Double.NaN}} is
 * {@code 1.0}. Primitive {@link #min(double...)} and {@link #min(float...)} propagate {@code NaN}
 * when any element is {@code NaN}, following {@link Math#min(double, double)}.</p>
 *
 * <p>{@link SetView} results are unmodifiable live views of their input sets. Changes to the backing
 * collections remain visible. {@link #powerSet(Set)}, {@link #permutations(Collection)} and
 * {@link #cartesianProduct(Collection)} snapshot their inputs and generate results on demand.
 * {@code fill} and {@code copyInto} modify their destinations. Views and mutators inherit the
 * thread-safety characteristics of the supplied collections.</p>
 *
 * <p>This class includes code adapted from Apache Commons Lang, Google Guava and other open source
 * projects under the Apache License 2.0.</p>
 *
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Iterators
 * @see com.landawn.abacus.util.Nulls
 * @see com.landawn.abacus.util.Maps
 * @see com.landawn.abacus.util.Beans
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Strings
 * @see com.landawn.abacus.util.Numbers
 * @see com.landawn.abacus.util.u.Optional
 * @see com.landawn.abacus.util.stream.Stream
 * @see java.util.Collections
 * @see java.util.stream.Stream
 * @see java.lang.Iterable
 */
public final class Iterables {

    // Keep ordinary fills to one array. Above ~16 MiB with compressed references,
    // avoid retaining a huge speculative buffer if a later supplier call fails.
    private static final int MAX_INITIAL_FILL = 1 << 22;

    // Raw binary64 exponent mask and threshold matching KahanSummation.EXACT_TOTAL_THRESHOLD (2^960),
    // used by inline compensated double sum/average fast paths to avoid allocating KahanSummation on normal data.
    private static final long DOUBLE_EXPONENT_MASK = 0x7FF0000000000000L;
    private static final long EXACT_TOTAL_THRESHOLD_EXPONENT = Double.doubleToRawLongBits(KahanSummation.EXACT_TOTAL_THRESHOLD) & DOUBLE_EXPONENT_MASK;

    private Iterables() {
        // Utility class.
    }

    /**
     * Returns the minimum value from the provided array of characters.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalChar}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] array = {'a', 'b', 'c'};
     * OptionalChar result = Iterables.min(array);   // OptionalChar[a]
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code Iterables.min()} is ambiguous among the seven primitive overloads, and
     * {@code Iterables.min(null)} is ambiguous among the reference overloads ({@link #min(Iterable)},
     * {@link #min(Iterator)} and {@link #min(Comparable[])}); pass a typed empty array or a typed {@code null}
     * (for example {@code min(new char[0])} or {@code min((char[]) null)}) when the element type is not implied
     * by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array of characters to evaluate.
     * @return an {@code OptionalChar} containing the minimum value if the array is not {@code null} or empty, otherwise an empty {@code OptionalChar}.
     * @see N#min(char...)
     */
    public static OptionalChar min(final char... a) {
        return a == null || a.length == 0 ? OptionalChar.empty() : OptionalChar.of(N.min(a));
    }

    /**
     * Returns the minimum value from the provided array of bytes.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalByte}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] array = {1, 2, 3};
     * OptionalByte result = Iterables.min(array);   // OptionalByte[1]
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code Iterables.min()} is ambiguous among the seven primitive overloads, and
     * {@code Iterables.min(null)} is ambiguous among the reference overloads ({@link #min(Iterable)},
     * {@link #min(Iterator)} and {@link #min(Comparable[])}); pass a typed empty array or a typed {@code null}
     * (for example {@code min(new byte[0])} or {@code min((byte[]) null)}) when the element type is not implied
     * by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array of bytes to evaluate.
     * @return an {@code OptionalByte} containing the minimum value if the array is not {@code null} or empty, otherwise an empty {@code OptionalByte}.
     * @see N#min(byte...)
     */
    public static OptionalByte min(final byte... a) {
        return a == null || a.length == 0 ? OptionalByte.empty() : OptionalByte.of(N.min(a));
    }

    /**
     * Returns the minimum value from the provided array of shorts.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalShort}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] array = {1, 2, 3};
     * OptionalShort result = Iterables.min(array);   // OptionalShort[1]
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code Iterables.min()} is ambiguous among the seven primitive overloads, and
     * {@code Iterables.min(null)} is ambiguous among the reference overloads ({@link #min(Iterable)},
     * {@link #min(Iterator)} and {@link #min(Comparable[])}); pass a typed empty array or a typed {@code null}
     * (for example {@code min(new short[0])} or {@code min((short[]) null)}) when the element type is not implied
     * by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array of shorts to evaluate.
     * @return an {@code OptionalShort} containing the minimum value if the array is not {@code null} or empty, otherwise an empty {@code OptionalShort}.
     * @see N#min(short...)
     */
    public static OptionalShort min(final short... a) {
        return a == null || a.length == 0 ? OptionalShort.empty() : OptionalShort.of(N.min(a));
    }

    /**
     * Returns the minimum value from the provided array of integers.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalInt}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] array = {1, 2, 3};
     * OptionalInt result = Iterables.min(array);   // OptionalInt[1]
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code Iterables.min()} is ambiguous among the seven primitive overloads, and
     * {@code Iterables.min(null)} is ambiguous among the reference overloads ({@link #min(Iterable)},
     * {@link #min(Iterator)} and {@link #min(Comparable[])}); pass a typed empty array or a typed {@code null}
     * (for example {@code min(new int[0])} or {@code min((int[]) null)}) when the element type is not implied
     * by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array of integers to evaluate.
     * @return an {@code OptionalInt} containing the minimum value if the array is not {@code null} or empty, otherwise an empty {@code OptionalInt}.
     * @see N#min(int...)
     */
    public static OptionalInt min(final int... a) {
        return a == null || a.length == 0 ? OptionalInt.empty() : OptionalInt.of(N.min(a));
    }

    /**
     * Returns the minimum value from the provided array of longs.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalLong}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] array = {1L, 2L, 3L};
     * OptionalLong result = Iterables.min(array);   // OptionalLong[1]
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code Iterables.min()} is ambiguous among the seven primitive overloads, and
     * {@code Iterables.min(null)} is ambiguous among the reference overloads ({@link #min(Iterable)},
     * {@link #min(Iterator)} and {@link #min(Comparable[])}); pass a typed empty array or a typed {@code null}
     * (for example {@code min(new long[0])} or {@code min((long[]) null)}) when the element type is not implied
     * by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array of longs to evaluate.
     * @return an {@code OptionalLong} containing the minimum value if the array is not {@code null} or empty, otherwise an empty {@code OptionalLong}.
     * @see N#min(long...)
     */
    public static OptionalLong min(final long... a) {
        return a == null || a.length == 0 ? OptionalLong.empty() : OptionalLong.of(N.min(a));
    }

    /**
     * Returns the minimum value from the provided array of floats.
     * NaN propagates per {@link Math#min(float, float)}:
     * if any element is NaN, the contained value is NaN.
     * This is <b>not</b> how the extractor-based {@code minDouble} family (there is no {@code float} counterpart)
     * orders {@code NaN}: those use the
     * {@link N#compare(double, double) N.compare(double, double)} total order, under which {@code NaN} is greater than every other value,
     * so a non-NaN value is preferred over {@code NaN} there.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalFloat}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] array = {1.0f, 2.0f, 3.0f};
     * OptionalFloat result = Iterables.min(array);          // OptionalFloat[1.0]
     *
     * float[] withNaN = {1.0f, Float.NaN, 3.0f};
     * OptionalFloat nan = Iterables.min(withNaN);         // OptionalFloat[NaN]
     * OptionalFloat empty = Iterables.min(new float[0]);  // OptionalFloat.empty()
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code Iterables.min()} is ambiguous among the seven primitive overloads, and
     * {@code Iterables.min(null)} is ambiguous among the reference overloads ({@link #min(Iterable)},
     * {@link #min(Iterator)} and {@link #min(Comparable[])}); pass a typed empty array or a typed {@code null}
     * (for example {@code min(new float[0])} or {@code min((float[]) null)}) when the element type is not implied
     * by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array of floats to evaluate.
     * @return an {@code OptionalFloat} containing the minimum value if the array is not {@code null} or empty, otherwise an empty {@code OptionalFloat}; NaN if any element is NaN.
     * @see N#min(float...)
     * @see Math#min(float, float)
     */
    public static OptionalFloat min(final float... a) {
        return a == null || a.length == 0 ? OptionalFloat.empty() : OptionalFloat.of(N.min(a));
    }

    /**
     * Returns the minimum value from the provided array of doubles.
     * NaN propagates per {@link Math#min(double, double)}:
     * if any element is NaN, the contained value is NaN.
     * This is <b>not</b> how the extractor-based {@code minDouble} family orders {@code NaN}: those use the
     * {@link N#compare(double, double) N.compare(double, double)} total order, under which {@code NaN} is greater than every other value,
     * so a non-NaN value is preferred over {@code NaN} there.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] array = {1.0, 2.0, 3.0};
     * OptionalDouble result = Iterables.min(array);          // OptionalDouble[1.0]
     *
     * double[] withNaN = {1.0, Double.NaN, 3.0};
     * OptionalDouble nan = Iterables.min(withNaN);          // OptionalDouble[NaN]
     * OptionalDouble empty = Iterables.min(new double[0]);  // OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code Iterables.min()} is ambiguous among the seven primitive overloads, and
     * {@code Iterables.min(null)} is ambiguous among the reference overloads ({@link #min(Iterable)},
     * {@link #min(Iterator)} and {@link #min(Comparable[])}); pass a typed empty array or a typed {@code null}
     * (for example {@code min(new double[0])} or {@code min((double[]) null)}) when the element type is not implied
     * by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array of doubles to evaluate.
     * @return an {@code OptionalDouble} containing the minimum value if the array is not {@code null} or empty, otherwise an empty {@code OptionalDouble}; NaN if any element is NaN.
     * @see N#min(double...)
     * @see Math#min(double, double)
     */
    public static OptionalDouble min(final double... a) {
        return a == null || a.length == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.min(a));
    }

    /**
     * Returns the minimum value from the provided array of elements based on their natural ordering.
     * Null values are considered to be the maximum value.
     * If the array is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"b", "a", "c"};
     * Nullable<String> result = Iterables.min(array);   // Nullable[a]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @return a {@code Nullable} containing the minimum value if the array is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#min(Comparable[])
     */
    public static <T extends Comparable<? super T>> Nullable<T> min(final T[] a) throws ClassCastException {
        return N.isEmpty(a) ? Nullable.empty() : Nullable.of(N.min(a));
    }

    /**
     * Returns the minimum value from the provided array of elements according to the provided comparator.
     * If the array is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"b", "a", "c"};
     * Nullable<String> result = Iterables.min(array, Comparator.reverseOrder());   // Nullable[c]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param comparator the comparator to determine the order of the elements.
     * @return a {@code Nullable} containing the minimum value if the array is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#min(Object[], Comparator)
     */
    public static <T> Nullable<T> min(final T[] a, final Comparator<? super T> comparator) throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        return N.isEmpty(a) ? Nullable.empty() : Nullable.of(N.min(a, comparator));
    }

    /**
     * Returns the minimum value from the provided iterable of elements based on their natural ordering.
     * Null values are considered to be the maximum value.
     * If the iterable is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("b", "a", "c");
     * Nullable<String> result = Iterables.min(list);   // Nullable[a]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @return a {@code Nullable} containing the minimum value if the iterable is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#min(Iterable)
     */
    public static <T extends Comparable<? super T>> Nullable<T> min(final Iterable<? extends T> c) throws ClassCastException {
        return min(c, N.NULL_MAX_COMPARATOR);
    }

    private static boolean isEmptyCollectionFast(final Iterable<?> c) {
        return c == null || (c instanceof Collection && !(c instanceof SetView) && ((Collection<?>) c).isEmpty());
    }

    /**
     * Returns the minimum value from the provided iterable of elements according to the provided comparator.
     * If the iterable is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("b", "a", "c");
     * Nullable<String> result = Iterables.min(list, Comparator.reverseOrder());   // Nullable[c]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param comparator the comparator to determine the order of the elements.
     * @return a {@code Nullable} containing the minimum value if the iterable is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#min(Iterable, Comparator)
     */
    public static <T> Nullable<T> min(final Iterable<? extends T> c, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (c == null) {
            return Nullable.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return minArrayList((ArrayList<? extends T>) c, comparator);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return minList((List<? extends T>) c, comparator);
        }

        if (isEmptyCollectionFast(c)) {
            return Nullable.empty();
        }

        if (c instanceof Collection<?> values && N.hasCompactOccurrences(N.occurrenceSource(values))) {
            return Nullable.of(N.min(c, comparator));
        }

        return min(c.iterator(), comparator);
    }

    @SuppressFBWarnings("NP_LOAD_OF_KNOWN_NULL_VALUE")
    private static <T> Nullable<T> minArrayList(final ArrayList<? extends T> list, final Comparator<? super T> comparator) {
        final int size = list.size();

        if (size == 0) {
            return Nullable.empty();
        }

        final boolean isNullMinComparator = comparator == N.NULL_MIN_COMPARATOR;
        T candidate = list.get(0);

        for (int i = 1; i < size; i++) {
            final T next = list.get(i);

            if (comparator.compare(next, candidate) < 0) {
                candidate = next;
            }

            if (isNullMinComparator && candidate == null) { // NOSONAR
                //noinspection ConstantValue
                return Nullable.of(candidate);
            }
        }

        return Nullable.of(candidate);
    }

    @SuppressFBWarnings("NP_LOAD_OF_KNOWN_NULL_VALUE")
    private static <T> Nullable<T> minList(final List<? extends T> list, final Comparator<? super T> comparator) {
        final int size = list.size();

        if (size == 0) {
            return Nullable.empty();
        }

        final boolean isNullMinComparator = comparator == N.NULL_MIN_COMPARATOR;
        T candidate = list.get(0);

        for (int i = 1; i < size; i++) {
            final T next = list.get(i);

            if (comparator.compare(next, candidate) < 0) {
                candidate = next;
            }

            if (isNullMinComparator && candidate == null) { // NOSONAR
                //noinspection ConstantValue
                return Nullable.of(candidate);
            }
        }

        return Nullable.of(candidate);
    }

    /**
     * Returns the minimum value from the provided iterator of elements based on their natural ordering.
     * Null values are considered to be the maximum value.
     * If the iterator is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("b", "a", "c").iterator();
     * Nullable<String> result = Iterables.min(iter);   // Nullable[a]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate.
     * @return a {@code Nullable} containing the minimum value if the iterator is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#min(Iterator)
     */
    public static <T extends Comparable<? super T>> Nullable<T> min(final Iterator<? extends T> iterator) throws ClassCastException {
        return min(iterator, N.NULL_MAX_COMPARATOR);
    }

    /**
     * Returns the minimum value from the provided iterator of elements according to the provided comparator.
     * If the iterator is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>The iterator may be left partially consumed.</b> When {@code comparator} is the nulls-first comparator - the one
     * shared instance returned by both {@link Comparators#nullsFirst()} and {@link Comparators#naturalOrder()} - nothing
     * can compare less than {@code null}, so this method returns after a comparison leaves a null running candidate,
     * leaving the remaining elements unread. If the first element is null, a second element is still consumed when
     * available before this check. Every other comparator drains the iterator, including
     * {@code Comparators.nullsFirst(someComparator)}: the short-circuit is keyed on that one shared instance, not on
     * comparator semantics, because Java offers no way to recognise an equivalent comparator. This matches
     * {@link N#min(Iterator, Comparator)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("b", "a", "c").iterator();
     * Nullable<String> result = Iterables.min(iter, Comparator.reverseOrder());   // Nullable[c]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate. It may be left only <i>partially consumed</i>: see the note above.
     * @param comparator the comparator to determine the order of the elements.
     * @return a {@code Nullable} containing the minimum value if the iterator is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#min(Iterator, Comparator)
     */
    public static <T> Nullable<T> min(final Iterator<? extends T> iterator, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        return iterator == null || !iterator.hasNext() ? Nullable.empty() : Nullable.of(N.extremeNonEmpty(iterator, comparator, true));
    }

    /**
     * Returns the minimum value from the provided array of elements according to the key extracted by the {@code keyExtractor} function.
     * Elements whose extracted key is {@code null} are treated as the maximum; a {@code null} element is passed to {@code keyExtractor} as-is (which may throw).
     * {@code keyExtractor} is applied at most once per element (not at all when there is a single element); among elements with
     * equal keys the first one encountered is returned.
     * If the array is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"apple", "banana", "pear"};
     * Nullable<String> result = Iterables.minBy(array, String::length);   // Nullable[pear]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param keyExtractor the function to transform the elements into a comparable type for comparison.
     * @return a {@code Nullable} containing the minimum value if the array is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @throws ClassCastException if extracted non-null keys are not mutually comparable.
     * @see N#minBy(Object[], Function)
     */
    @SuppressWarnings("rawtypes")
    public static <T> Nullable<T> minBy(final T[] a, final Function<? super T, ? extends Comparable> keyExtractor)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return minOrMaxBy(a, keyExtractor, false);
    }

    /**
     * Returns the minimum value from the provided iterable of elements according to the key extracted by the {@code keyExtractor} function.
     * Elements whose extracted key is {@code null} are treated as the maximum; a {@code null} element is passed to {@code keyExtractor} as-is (which may throw).
     * {@code keyExtractor} is applied at most once per element (not at all when there is a single element); among elements with
     * equal keys the first one encountered is returned.
     * For a {@link Multiset}, including a view from {@link ImmutableCollection#wrap(Collection)},
     * repeated occurrences of a key share its extracted value.
     * If the iterable is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("apple", "banana", "pear");
     * Nullable<String> result = Iterables.minBy(list, String::length);   // Nullable[pear]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param keyExtractor the function to transform the elements into a comparable type for comparison.
     * @return a {@code Nullable} containing the minimum value if the iterable is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @throws ClassCastException if extracted non-null keys are not mutually comparable.
     * @see N#minBy(Iterable, Function)
     */
    @SuppressWarnings("rawtypes")
    public static <T> Nullable<T> minBy(final Iterable<? extends T> c, final Function<? super T, ? extends Comparable> keyExtractor)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        if (c == null) {
            return Nullable.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return minOrMaxByArrayList((ArrayList<? extends T>) c, keyExtractor, false);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return minOrMaxBy((List<? extends T>) c, keyExtractor, false);
        }

        if (isEmptyCollectionFast(c)) {
            return Nullable.empty();
        }

        if (N.occurrenceSource(c) instanceof Multiset<?>) {
            return Nullable.of(N.minBy(c, keyExtractor));
        }

        return minOrMaxBy(c.iterator(), keyExtractor, false);
    }

    /**
     * Returns the minimum value from the provided iterator of elements according to the key extracted by the {@code keyExtractor} function.
     * Elements whose extracted key is {@code null} are treated as the maximum; a {@code null} element is passed to {@code keyExtractor} as-is (which may throw).
     * {@code keyExtractor} is applied at most once per element (not at all when there is a single element); among elements with
     * equal keys the first one encountered is returned.
     * If the iterator is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("apple", "banana", "pear").iterator();
     * Nullable<String> result = Iterables.minBy(iter, String::length);   // Nullable[pear]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate.
     * @param keyExtractor the function to transform the elements into a comparable type for comparison.
     * @return a {@code Nullable} containing the minimum value if the iterator is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @throws ClassCastException if extracted non-null keys are not mutually comparable.
     * @see N#minBy(Iterator, Function)
     */
    @SuppressWarnings("rawtypes")
    public static <T> Nullable<T> minBy(final Iterator<? extends T> iterator, final Function<? super T, ? extends Comparable> keyExtractor)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return minOrMaxBy(iterator, keyExtractor, false);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static <T> Nullable<T> minOrMaxBy(final T[] a, final Function<? super T, ? extends Comparable> keyExtractor, final boolean isMax) {
        if (N.isEmpty(a)) {
            return Nullable.empty();
        }

        T candidate = a[0];
        final int len = a.length;

        if (len == 1) {
            return Nullable.of(candidate);
        }

        final Comparator<Comparable> keyCmp = isMax ? N.NULL_MIN_COMPARATOR : N.NULL_MAX_COMPARATOR;
        Comparable candidateKey = null;
        boolean candidateKeyExtracted = false;

        for (int i = 1; i < len; i++) {
            final T next = a[i];
            final Comparable nextKey = keyExtractor.apply(next);

            if (!candidateKeyExtracted) {
                candidateKey = keyExtractor.apply(candidate);
                candidateKeyExtracted = true;
            }

            final int cmp = keyCmp.compare(nextKey, candidateKey);

            if (isMax ? cmp > 0 : cmp < 0) {
                candidate = next;
                candidateKey = nextKey;
            }
        }

        return Nullable.of(candidate);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static <T> Nullable<T> minOrMaxByArrayList(final ArrayList<? extends T> list, final Function<? super T, ? extends Comparable> keyExtractor,
            final boolean isMax) {
        final int size = list.size();

        if (size == 0) {
            return Nullable.empty();
        }

        T candidate = list.get(0);

        if (size == 1) {
            return Nullable.of(candidate);
        }

        final Comparator<Comparable> keyCmp = isMax ? N.NULL_MIN_COMPARATOR : N.NULL_MAX_COMPARATOR;
        Comparable candidateKey = null;
        boolean candidateKeyExtracted = false;

        for (int i = 1; i < size; i++) {
            final T next = list.get(i);
            final Comparable nextKey = keyExtractor.apply(next);

            if (!candidateKeyExtracted) {
                candidateKey = keyExtractor.apply(candidate);
                candidateKeyExtracted = true;
            }

            final int cmp = keyCmp.compare(nextKey, candidateKey);

            if (isMax ? cmp > 0 : cmp < 0) {
                candidate = next;
                candidateKey = nextKey;
            }
        }

        return Nullable.of(candidate);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static <T> Nullable<T> minOrMaxBy(final List<? extends T> list, final Function<? super T, ? extends Comparable> keyExtractor, final boolean isMax) {
        final int size = list.size();

        if (size == 0) {
            return Nullable.empty();
        }

        T candidate = list.get(0);

        if (size == 1) {
            return Nullable.of(candidate);
        }

        final Comparator<Comparable> keyCmp = isMax ? N.NULL_MIN_COMPARATOR : N.NULL_MAX_COMPARATOR;
        Comparable candidateKey = null;
        boolean candidateKeyExtracted = false;

        for (int i = 1; i < size; i++) {
            final T next = list.get(i);
            final Comparable nextKey = keyExtractor.apply(next);

            if (!candidateKeyExtracted) {
                candidateKey = keyExtractor.apply(candidate);
                candidateKeyExtracted = true;
            }

            final int cmp = keyCmp.compare(nextKey, candidateKey);

            if (isMax ? cmp > 0 : cmp < 0) {
                candidate = next;
                candidateKey = nextKey;
            }
        }

        return Nullable.of(candidate);
    }

    /**
     * Shared body of {@code minBy}/{@code maxBy}: a single pass that applies {@code keyExtractor} at most once per
     * element and caches the running candidate's key.
     *
     * <p>Delegating to {@code min/max(.., Comparators.nullsLastBy/nullsFirstBy(keyExtractor))} re-extracted the
     * candidate's key on every comparison ({@code 2(n - 1)} calls instead of {@code n}). The candidate's key is
     * extracted lazily, right after the second element's key, so the call order matches that comparator, and a
     * one-element input still never reaches {@code keyExtractor}. A {@code null} key is the maximum for min and the
     * minimum for max; ties keep the first-encountered element.</p>
     *
     * @param <T> the element type
     * @param iterator the elements, possibly {@code null}
     * @param keyExtractor the non-null key function.
     * @param isMax {@code true} for {@code maxBy}, {@code false} for {@code minBy}.
     * @return the selected element, or an empty {@code Nullable} if {@code iterator} is {@code null} or empty.
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static <T> Nullable<T> minOrMaxBy(final Iterator<? extends T> iterator, final Function<? super T, ? extends Comparable> keyExtractor,
            final boolean isMax) {
        if (iterator == null || !iterator.hasNext()) {
            return Nullable.empty();
        }

        final Comparator<Comparable> keyCmp = isMax ? N.NULL_MIN_COMPARATOR : N.NULL_MAX_COMPARATOR;
        T candidate = iterator.next();
        Comparable candidateKey = null;
        boolean candidateKeyExtracted = false;

        while (iterator.hasNext()) {
            final T next = iterator.next();
            final Comparable nextKey = keyExtractor.apply(next);

            if (!candidateKeyExtracted) {
                candidateKey = keyExtractor.apply(candidate);
                candidateKeyExtracted = true;
            }

            final int cmp = keyCmp.compare(nextKey, candidateKey);

            if (isMax ? cmp > 0 : cmp < 0) {
                candidate = next;
                candidateKey = nextKey;
            }
        }

        return Nullable.of(candidate);
    }

    /**
     * Returns the minimum integer value extracted from the elements in the provided array by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalInt}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"a", "bb", "ccc"};
     * OptionalInt result = Iterables.minInt(array, String::length);   // OptionalInt[1]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param valueExtractor the function to extract an integer value from each element.
     * @return an {@code OptionalInt} containing the minimum extracted integer value if the array is not {@code null} or empty, otherwise an empty {@code OptionalInt}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#minIntOrDefaultIfEmpty(Object[], ToIntFunction, int)
     */
    @Beta
    public static <T> OptionalInt minInt(final T[] a, final ToIntFunction<? super T> valueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (N.isEmpty(a)) {
            return OptionalInt.empty();
        }

        int candidate = valueExtractor.applyAsInt(a[0]);

        for (int i = 1, len = a.length; i < len; i++) {
            final int next = valueExtractor.applyAsInt(a[i]);

            if (next < candidate) {
                candidate = next;
            }
        }

        return OptionalInt.of(candidate);
    }

    /**
     * Returns the minimum integer value extracted from the elements in the provided iterable by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalInt}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "bb", "ccc");
     * OptionalInt result = Iterables.minInt(list, String::length);   // OptionalInt[1]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param valueExtractor the function to extract an integer value from each element.
     * @return an {@code OptionalInt} containing the minimum extracted integer value if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalInt}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#minIntOrDefaultIfEmpty(Iterable, ToIntFunction, int)
     */
    @Beta
    public static <T> OptionalInt minInt(final Iterable<? extends T> c, final ToIntFunction<? super T> valueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (c == null) {
            return OptionalInt.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return minIntArrayList((ArrayList<? extends T>) c, valueExtractor);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return minIntList((List<? extends T>) c, valueExtractor);
        }

        if (isEmptyCollectionFast(c)) {
            return OptionalInt.empty();
        }

        return minInt(c.iterator(), valueExtractor);
    }

    private static <T> OptionalInt minIntArrayList(final ArrayList<? extends T> list, final ToIntFunction<? super T> valueExtractor) {
        final int size = list.size();

        if (size == 0) {
            return OptionalInt.empty();
        }

        int candidate = valueExtractor.applyAsInt(list.get(0));

        for (int i = 1; i < size; i++) {
            final int next = valueExtractor.applyAsInt(list.get(i));

            if (next < candidate) {
                candidate = next;
            }
        }

        return OptionalInt.of(candidate);
    }

    private static <T> OptionalInt minIntList(final List<? extends T> list, final ToIntFunction<? super T> valueExtractor) {
        final int size = list.size();

        if (size == 0) {
            return OptionalInt.empty();
        }

        int candidate = valueExtractor.applyAsInt(list.get(0));

        for (int i = 1; i < size; i++) {
            final int next = valueExtractor.applyAsInt(list.get(i));

            if (next < candidate) {
                candidate = next;
            }
        }

        return OptionalInt.of(candidate);
    }

    /**
     * Returns the minimum integer value extracted from the elements in the provided iterator by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the iterator is {@code null} or empty, it returns an empty {@code OptionalInt}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a", "bb", "ccc").iterator();
     * OptionalInt result = Iterables.minInt(iter, String::length);   // OptionalInt[1]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate.
     * @param valueExtractor the function to extract an integer value from each element.
     * @return an {@code OptionalInt} containing the minimum extracted integer value if the iterator is not {@code null} or empty, otherwise an empty {@code OptionalInt}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#minIntOrDefaultIfEmpty(Iterator, ToIntFunction, int)
     */
    @Beta
    public static <T> OptionalInt minInt(final Iterator<? extends T> iterator, final ToIntFunction<? super T> valueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (iterator == null || !iterator.hasNext()) {
            return OptionalInt.empty();
        }

        int candidate = valueExtractor.applyAsInt(iterator.next());

        while (iterator.hasNext()) {
            final int next = valueExtractor.applyAsInt(iterator.next());

            if (next < candidate) {
                candidate = next;
            }
        }

        return OptionalInt.of(candidate);
    }

    /**
     * Returns the minimum long value extracted from the elements in the provided array by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalLong}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"a", "bb", "ccc"};
     * OptionalLong result = Iterables.minLong(array, s -> (long) s.length());   // OptionalLong[1]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param valueExtractor the function to extract a {@code long} value from each element.
     * @return an {@code OptionalLong} containing the minimum extracted long value if the array is not {@code null} or empty, otherwise an empty {@code OptionalLong}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#minLongOrDefaultIfEmpty(Object[], ToLongFunction, long)
     */
    @Beta
    public static <T> OptionalLong minLong(final T[] a, final ToLongFunction<? super T> valueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (N.isEmpty(a)) {
            return OptionalLong.empty();
        }

        long candidate = valueExtractor.applyAsLong(a[0]);

        for (int i = 1, len = a.length; i < len; i++) {
            final long next = valueExtractor.applyAsLong(a[i]);

            if (next < candidate) {
                candidate = next;
            }
        }

        return OptionalLong.of(candidate);
    }

    /**
     * Returns the minimum long value extracted from the elements in the provided iterable by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalLong}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "bb", "ccc");
     * OptionalLong result = Iterables.minLong(list, s -> (long) s.length());   // OptionalLong[1]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param valueExtractor the function to extract a {@code long} value from each element.
     * @return an {@code OptionalLong} containing the minimum extracted long value if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalLong}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#minLongOrDefaultIfEmpty(Iterable, ToLongFunction, long)
     */
    @Beta
    public static <T> OptionalLong minLong(final Iterable<? extends T> c, final ToLongFunction<? super T> valueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (c == null) {
            return OptionalLong.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return minLongArrayList((ArrayList<? extends T>) c, valueExtractor);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return minLongList((List<? extends T>) c, valueExtractor);
        }

        if (isEmptyCollectionFast(c)) {
            return OptionalLong.empty();
        }

        return minLong(c.iterator(), valueExtractor);
    }

    private static <T> OptionalLong minLongArrayList(final ArrayList<? extends T> list, final ToLongFunction<? super T> valueExtractor) {
        final int size = list.size();

        if (size == 0) {
            return OptionalLong.empty();
        }

        long candidate = valueExtractor.applyAsLong(list.get(0));

        for (int i = 1; i < size; i++) {
            final long next = valueExtractor.applyAsLong(list.get(i));

            if (next < candidate) {
                candidate = next;
            }
        }

        return OptionalLong.of(candidate);
    }

    private static <T> OptionalLong minLongList(final List<? extends T> list, final ToLongFunction<? super T> valueExtractor) {
        final int size = list.size();

        if (size == 0) {
            return OptionalLong.empty();
        }

        long candidate = valueExtractor.applyAsLong(list.get(0));

        for (int i = 1; i < size; i++) {
            final long next = valueExtractor.applyAsLong(list.get(i));

            if (next < candidate) {
                candidate = next;
            }
        }

        return OptionalLong.of(candidate);
    }

    /**
     * Returns the minimum long value extracted from the elements in the provided iterator by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the iterator is {@code null} or empty, it returns an empty {@code OptionalLong}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a", "bb", "ccc").iterator();
     * OptionalLong result = Iterables.minLong(iter, s -> (long) s.length());   // OptionalLong[1]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate.
     * @param valueExtractor the function to extract a {@code long} value from each element.
     * @return an {@code OptionalLong} containing the minimum extracted long value if the iterator is not {@code null} or empty, otherwise an empty {@code OptionalLong}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#minLongOrDefaultIfEmpty(Iterator, ToLongFunction, long)
     */
    @Beta
    public static <T> OptionalLong minLong(final Iterator<? extends T> iterator, final ToLongFunction<? super T> valueExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (iterator == null || !iterator.hasNext()) {
            return OptionalLong.empty();
        }

        long candidate = valueExtractor.applyAsLong(iterator.next());

        while (iterator.hasNext()) {
            final long next = valueExtractor.applyAsLong(iterator.next());

            if (next < candidate) {
                candidate = next;
            }
        }

        return OptionalLong.of(candidate);
    }

    /**
     * Returns the minimum double value extracted from the elements in the provided array by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     * Extracted values are ordered by {@link N#compare(double, double) N.compare(double, double)} (total order): {@code NaN} is greater than
     * every other value, including {@link Double#POSITIVE_INFINITY}, so a non-NaN value is preferred over {@code NaN}.
     * This differs from {@link N#min(double...)} / {@link Math#min(double, double)}, which propagate {@code NaN}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"a", "bb", "ccc"};
     * OptionalDouble result = Iterables.minDouble(array, s -> (double) s.length());   // OptionalDouble[1.0]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param valueExtractor the function to extract a double value from each element.
     * @return an {@code OptionalDouble} containing the minimum extracted double value if the array is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#minDoubleOrDefaultIfEmpty(Object[], ToDoubleFunction, double)
     */
    @Beta
    public static <T> OptionalDouble minDouble(final T[] a, final ToDoubleFunction<? super T> valueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (N.isEmpty(a)) {
            return OptionalDouble.empty();
        }

        double candidate = valueExtractor.applyAsDouble(a[0]);

        for (int i = 1, len = a.length; i < len; i++) {
            final double next = valueExtractor.applyAsDouble(a[i]);

            if (N.compare(next, candidate) < 0) {
                candidate = next;
            }
        }

        return OptionalDouble.of(candidate);
    }

    /**
     * Returns the minimum double value extracted from the elements in the provided iterable by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     * Extracted values are ordered by {@link N#compare(double, double) N.compare(double, double)} (total order): {@code NaN} is greater than
     * every other value, including {@link Double#POSITIVE_INFINITY}, so a non-NaN value is preferred over {@code NaN}.
     * This differs from {@link N#min(double...)} / {@link Math#min(double, double)}, which propagate {@code NaN}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "bb", "ccc");
     * OptionalDouble result = Iterables.minDouble(list, s -> (double) s.length());   // OptionalDouble[1.0]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param valueExtractor the function to extract a double value from each element.
     * @return an {@code OptionalDouble} containing the minimum extracted double value if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#minDoubleOrDefaultIfEmpty(Iterable, ToDoubleFunction, double)
     */
    @Beta
    public static <T> OptionalDouble minDouble(final Iterable<? extends T> c, final ToDoubleFunction<? super T> valueExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (c == null) {
            return OptionalDouble.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return minDoubleArrayList((ArrayList<? extends T>) c, valueExtractor);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return minDoubleList((List<? extends T>) c, valueExtractor);
        }

        if (isEmptyCollectionFast(c)) {
            return OptionalDouble.empty();
        }

        return minDouble(c.iterator(), valueExtractor);
    }

    private static <T> OptionalDouble minDoubleArrayList(final ArrayList<? extends T> list, final ToDoubleFunction<? super T> valueExtractor) {
        final int size = list.size();

        if (size == 0) {
            return OptionalDouble.empty();
        }

        double candidate = valueExtractor.applyAsDouble(list.get(0));

        for (int i = 1; i < size; i++) {
            final double next = valueExtractor.applyAsDouble(list.get(i));

            if (N.compare(next, candidate) < 0) {
                candidate = next;
            }
        }

        return OptionalDouble.of(candidate);
    }

    private static <T> OptionalDouble minDoubleList(final List<? extends T> list, final ToDoubleFunction<? super T> valueExtractor) {
        final int size = list.size();

        if (size == 0) {
            return OptionalDouble.empty();
        }

        double candidate = valueExtractor.applyAsDouble(list.get(0));

        for (int i = 1; i < size; i++) {
            final double next = valueExtractor.applyAsDouble(list.get(i));

            if (N.compare(next, candidate) < 0) {
                candidate = next;
            }
        }

        return OptionalDouble.of(candidate);
    }

    /**
     * Returns the minimum double value extracted from the elements in the provided iterator by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the iterator is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     * Extracted values are ordered by {@link N#compare(double, double) N.compare(double, double)} (total order): {@code NaN} is greater than
     * every other value, including {@link Double#POSITIVE_INFINITY}, so a non-NaN value is preferred over {@code NaN}.
     * This differs from {@link N#min(double...)} / {@link Math#min(double, double)}, which propagate {@code NaN}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a", "bb", "ccc").iterator();
     * OptionalDouble result = Iterables.minDouble(iter, s -> (double) s.length());   // OptionalDouble[1.0]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate.
     * @param valueExtractor the function to extract a double value from each element.
     * @return an {@code OptionalDouble} containing the minimum extracted double value if the iterator is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#minDoubleOrDefaultIfEmpty(Iterator, ToDoubleFunction, double)
     */
    @Beta
    public static <T> OptionalDouble minDouble(final Iterator<? extends T> iterator, final ToDoubleFunction<? super T> valueExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (iterator == null || !iterator.hasNext()) {
            return OptionalDouble.empty();
        }

        double candidate = valueExtractor.applyAsDouble(iterator.next());

        while (iterator.hasNext()) {
            final double next = valueExtractor.applyAsDouble(iterator.next());

            if (N.compare(next, candidate) < 0) {
                candidate = next;
            }
        }

        return OptionalDouble.of(candidate);
    }

    /**
     * Returns the maximum value from the provided array of characters.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalChar}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] array = {'a', 'b', 'c'};
     * OptionalChar result = Iterables.max(array);   // OptionalChar[c]
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code Iterables.max()} is ambiguous among the seven primitive overloads, and
     * {@code Iterables.max(null)} is ambiguous among the reference overloads ({@link #max(Iterable)},
     * {@link #max(Iterator)} and {@link #max(Comparable[])}); pass a typed empty array or a typed {@code null}
     * (for example {@code max(new char[0])} or {@code max((char[]) null)}) when the element type is not implied
     * by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array of characters to evaluate.
     * @return an {@code OptionalChar} containing the maximum value if the array is not {@code null} or empty, otherwise an empty {@code OptionalChar}.
     * @see N#max(char...)
     */
    public static OptionalChar max(final char... a) {
        return a == null || a.length == 0 ? OptionalChar.empty() : OptionalChar.of(N.max(a));
    }

    /**
     * Returns the maximum value from the provided array of bytes.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalByte}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] array = {1, 2, 3};
     * OptionalByte result = Iterables.max(array);   // OptionalByte[3]
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code Iterables.max()} is ambiguous among the seven primitive overloads, and
     * {@code Iterables.max(null)} is ambiguous among the reference overloads ({@link #max(Iterable)},
     * {@link #max(Iterator)} and {@link #max(Comparable[])}); pass a typed empty array or a typed {@code null}
     * (for example {@code max(new byte[0])} or {@code max((byte[]) null)}) when the element type is not implied
     * by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array of bytes to evaluate.
     * @return an {@code OptionalByte} containing the maximum value if the array is not {@code null} or empty, otherwise an empty {@code OptionalByte}.
     * @see N#max(byte...)
     */
    public static OptionalByte max(final byte... a) {
        return a == null || a.length == 0 ? OptionalByte.empty() : OptionalByte.of(N.max(a));
    }

    /**
     * Returns the maximum value from the provided array of shorts.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalShort}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] array = {1, 2, 3};
     * OptionalShort result = Iterables.max(array);   // OptionalShort[3]
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code Iterables.max()} is ambiguous among the seven primitive overloads, and
     * {@code Iterables.max(null)} is ambiguous among the reference overloads ({@link #max(Iterable)},
     * {@link #max(Iterator)} and {@link #max(Comparable[])}); pass a typed empty array or a typed {@code null}
     * (for example {@code max(new short[0])} or {@code max((short[]) null)}) when the element type is not implied
     * by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array of shorts to evaluate.
     * @return an {@code OptionalShort} containing the maximum value if the array is not {@code null} or empty, otherwise an empty {@code OptionalShort}.
     * @see N#max(short...)
     */
    public static OptionalShort max(final short... a) {
        return a == null || a.length == 0 ? OptionalShort.empty() : OptionalShort.of(N.max(a));
    }

    /**
     * Returns the maximum value from the provided array of integers.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalInt}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] array = {1, 2, 3};
     * OptionalInt result = Iterables.max(array);   // OptionalInt[3]
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code Iterables.max()} is ambiguous among the seven primitive overloads, and
     * {@code Iterables.max(null)} is ambiguous among the reference overloads ({@link #max(Iterable)},
     * {@link #max(Iterator)} and {@link #max(Comparable[])}); pass a typed empty array or a typed {@code null}
     * (for example {@code max(new int[0])} or {@code max((int[]) null)}) when the element type is not implied
     * by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array of integers to evaluate.
     * @return an {@code OptionalInt} containing the maximum value if the array is not {@code null} or empty, otherwise an empty {@code OptionalInt}.
     * @see N#max(int...)
     */
    public static OptionalInt max(final int... a) {
        return a == null || a.length == 0 ? OptionalInt.empty() : OptionalInt.of(N.max(a));
    }

    /**
     * Returns the maximum value from the provided array of longs.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalLong}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] array = {1L, 2L, 3L};
     * OptionalLong result = Iterables.max(array);   // OptionalLong[3]
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code Iterables.max()} is ambiguous among the seven primitive overloads, and
     * {@code Iterables.max(null)} is ambiguous among the reference overloads ({@link #max(Iterable)},
     * {@link #max(Iterator)} and {@link #max(Comparable[])}); pass a typed empty array or a typed {@code null}
     * (for example {@code max(new long[0])} or {@code max((long[]) null)}) when the element type is not implied
     * by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array of longs to evaluate.
     * @return an {@code OptionalLong} containing the maximum value if the array is not {@code null} or empty, otherwise an empty {@code OptionalLong}.
     * @see N#max(long...)
     */
    public static OptionalLong max(final long... a) {
        return a == null || a.length == 0 ? OptionalLong.empty() : OptionalLong.of(N.max(a));
    }

    /**
     * Returns the maximum value from the provided array of floats.
     * NaN propagates per {@link Math#max(float, float)}:
     * if any element is NaN, the contained value is NaN.
     * The extractor-based {@code maxDouble} family (there is no {@code float} counterpart) reaches the same result by
     * a different route: it uses the {@link N#compare(double, double) N.compare(double, double)} total order, under which {@code NaN} is greater
     * than every other value, so {@code NaN} wins there too. The two <i>do</i> diverge on the {@code min} side - see
     * {@link #min(float...)} and {@link #minDouble(Object[], ToDoubleFunction)}.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalFloat}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] array = {1.0f, 2.0f, 3.0f};
     * OptionalFloat result = Iterables.max(array);          // OptionalFloat[3.0]
     *
     * float[] withNaN = {1.0f, Float.NaN, 3.0f};
     * OptionalFloat nan = Iterables.max(withNaN);         // OptionalFloat[NaN]
     * OptionalFloat empty = Iterables.max(new float[0]);  // OptionalFloat.empty()
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code Iterables.max()} is ambiguous among the seven primitive overloads, and
     * {@code Iterables.max(null)} is ambiguous among the reference overloads ({@link #max(Iterable)},
     * {@link #max(Iterator)} and {@link #max(Comparable[])}); pass a typed empty array or a typed {@code null}
     * (for example {@code max(new float[0])} or {@code max((float[]) null)}) when the element type is not implied
     * by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array of floats to evaluate.
     * @return an {@code OptionalFloat} containing the maximum value if the array is not {@code null} or empty, otherwise an empty {@code OptionalFloat}; NaN if any element is NaN.
     * @see N#max(float...)
     * @see Math#max(float, float)
     */
    public static OptionalFloat max(final float... a) {
        return a == null || a.length == 0 ? OptionalFloat.empty() : OptionalFloat.of(N.max(a));
    }

    /**
     * Returns the maximum value from the provided array of doubles.
     * NaN propagates per {@link Math#max(double, double)}:
     * if any element is NaN, the contained value is NaN.
     * The extractor-based {@code maxDouble} family reaches the same result by a different route: it uses the
     * {@link N#compare(double, double) N.compare(double, double)} total order, under which {@code NaN} is greater than every other value, so
     * {@code NaN} wins there too. The two <i>do</i> diverge on the {@code min} side - see {@link #min(double...)} and
     * {@link #minDouble(Object[], ToDoubleFunction)}.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] array = {1.0, 2.0, 3.0};
     * OptionalDouble result = Iterables.max(array);          // OptionalDouble[3.0]
     *
     * double[] withNaN = {1.0, Double.NaN, 3.0};
     * OptionalDouble nan = Iterables.max(withNaN);          // OptionalDouble[NaN]
     * OptionalDouble empty = Iterables.max(new double[0]);  // OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code Iterables.max()} is ambiguous among the seven primitive overloads, and
     * {@code Iterables.max(null)} is ambiguous among the reference overloads ({@link #max(Iterable)},
     * {@link #max(Iterator)} and {@link #max(Comparable[])}); pass a typed empty array or a typed {@code null}
     * (for example {@code max(new double[0])} or {@code max((double[]) null)}) when the element type is not implied
     * by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array of doubles to evaluate.
     * @return an {@code OptionalDouble} containing the maximum value if the array is not {@code null} or empty, otherwise an empty {@code OptionalDouble}; NaN if any element is NaN.
     * @see N#max(double...)
     * @see Math#max(double, double)
     */
    public static OptionalDouble max(final double... a) {
        return a == null || a.length == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.max(a));
    }

    /**
     * Returns the maximum value from the provided array of elements based on their natural ordering.
     * Null values are considered to be the minimum value.
     * If the array is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"a", "c", "b"};
     * Nullable<String> result = Iterables.max(array);   // Nullable[c]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @return a {@code Nullable} containing the maximum value if the array is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#max(Comparable[])
     */
    public static <T extends Comparable<? super T>> Nullable<T> max(final T[] a) throws ClassCastException {
        return N.isEmpty(a) ? Nullable.empty() : Nullable.of(N.max(a));
    }

    /**
     * Returns the maximum value from the provided array of elements according to the provided comparator.
     * If the array is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"a", "c", "b"};
     * Nullable<String> result = Iterables.max(array, Comparator.reverseOrder());   // Nullable[a]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param comparator the comparator to determine the order of the elements.
     * @return a {@code Nullable} containing the maximum value if the array is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#max(Object[], Comparator)
     */
    public static <T> Nullable<T> max(final T[] a, final Comparator<? super T> comparator) throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        return N.isEmpty(a) ? Nullable.empty() : Nullable.of(N.max(a, comparator));
    }

    /**
     * Returns the maximum value from the provided iterable of elements based on their natural ordering.
     * Null values are considered to be the minimum value.
     * If the iterable is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "c", "b");
     * Nullable<String> result = Iterables.max(list);   // Nullable[c]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @return a {@code Nullable} containing the maximum value if the iterable is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#max(Iterable)
     */
    public static <T extends Comparable<? super T>> Nullable<T> max(final Iterable<? extends T> c) throws ClassCastException {
        return max(c, N.NULL_MIN_COMPARATOR);
    }

    /**
     * Returns the maximum value from the provided iterable of elements according to the provided comparator.
     * If the iterable is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "c", "b");
     * Nullable<String> result = Iterables.max(list, Comparator.reverseOrder());   // Nullable[a]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param comparator the comparator to determine the order of the elements.
     * @return a {@code Nullable} containing the maximum value if the iterable is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#max(Iterable, Comparator)
     */
    public static <T> Nullable<T> max(final Iterable<? extends T> c, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (c == null) {
            return Nullable.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return maxArrayList((ArrayList<? extends T>) c, comparator);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return maxList((List<? extends T>) c, comparator);
        }

        if (isEmptyCollectionFast(c)) {
            return Nullable.empty();
        }

        if (c instanceof Collection<?> values && N.hasCompactOccurrences(N.occurrenceSource(values))) {
            return Nullable.of(N.max(c, comparator));
        }

        return max(c.iterator(), comparator);
    }

    @SuppressFBWarnings("NP_LOAD_OF_KNOWN_NULL_VALUE")
    private static <T> Nullable<T> maxArrayList(final ArrayList<? extends T> list, final Comparator<? super T> comparator) {
        final int size = list.size();

        if (size == 0) {
            return Nullable.empty();
        }

        final boolean isNullMaxComparator = comparator == N.NULL_MAX_COMPARATOR;
        T candidate = list.get(0);

        for (int i = 1; i < size; i++) {
            final T next = list.get(i);

            if (comparator.compare(next, candidate) > 0) {
                candidate = next;
            }

            if (isNullMaxComparator && candidate == null) { // NOSONAR
                //noinspection ConstantValue
                return Nullable.of(candidate);
            }
        }

        return Nullable.of(candidate);
    }

    @SuppressFBWarnings("NP_LOAD_OF_KNOWN_NULL_VALUE")
    private static <T> Nullable<T> maxList(final List<? extends T> list, final Comparator<? super T> comparator) {
        final int size = list.size();

        if (size == 0) {
            return Nullable.empty();
        }

        final boolean isNullMaxComparator = comparator == N.NULL_MAX_COMPARATOR;
        T candidate = list.get(0);

        for (int i = 1; i < size; i++) {
            final T next = list.get(i);

            if (comparator.compare(next, candidate) > 0) {
                candidate = next;
            }

            if (isNullMaxComparator && candidate == null) { // NOSONAR
                //noinspection ConstantValue
                return Nullable.of(candidate);
            }
        }

        return Nullable.of(candidate);
    }

    /**
     * Returns the maximum value from the provided iterator of elements based on their natural ordering.
     * Null values are considered to be the minimum value.
     * If the iterator is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a", "c", "b").iterator();
     * Nullable<String> result = Iterables.max(iter);   // Nullable[c]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate.
     * @return a {@code Nullable} containing the maximum value if the iterator is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#max(Iterator)
     */
    public static <T extends Comparable<? super T>> Nullable<T> max(final Iterator<? extends T> iterator) throws ClassCastException {
        return max(iterator, N.NULL_MIN_COMPARATOR);
    }

    /**
     * Returns the maximum value from the provided iterator of elements according to the provided comparator.
     * If the iterator is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>The iterator may be left partially consumed.</b> When {@code comparator} is the nulls-last comparator returned by
     * {@link Comparators#nullsLast()}, nothing can compare greater than {@code null}, so this method returns after a
     * comparison leaves a null running candidate, leaving the remaining elements unread. If the first element is null,
     * a second element is still consumed when available before this check. Every other comparator drains the
     * iterator, including {@code Comparators.nullsLast(someComparator)}: the short-circuit is keyed on that one shared
     * instance, not on comparator semantics, because Java offers no way to recognise an equivalent comparator. This
     * matches {@link N#max(Iterator, Comparator)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a", "c", "b").iterator();
     * Nullable<String> result = Iterables.max(iter, Comparator.reverseOrder());   // Nullable[a]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate. It may be left only <i>partially consumed</i>: see the note above.
     * @param comparator the comparator to determine the order of the elements.
     * @return a {@code Nullable} containing the maximum value if the iterator is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#max(Iterator, Comparator)
     */
    public static <T> Nullable<T> max(final Iterator<? extends T> iterator, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        return iterator == null || !iterator.hasNext() ? Nullable.empty() : Nullable.of(N.extremeNonEmpty(iterator, comparator, false));
    }

    /**
     * Returns the maximum value from the provided array of elements according to the key extracted by the {@code keyExtractor} function.
     * Elements whose extracted key is {@code null} are treated as the minimum; a {@code null} element is passed to {@code keyExtractor} as-is (which may throw).
     * {@code keyExtractor} is applied at most once per element (not at all when there is a single element); among elements with
     * equal keys the first one encountered is returned.
     * If the array is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"apple", "banana", "pear"};
     * Nullable<String> result = Iterables.maxBy(array, String::length);   // Nullable[banana]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param keyExtractor the function to transform the elements into a comparable type for comparison.
     * @return a {@code Nullable} containing the maximum value if the array is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @throws ClassCastException if extracted non-null keys are not mutually comparable.
     * @see N#maxBy(Object[], Function)
     */
    @SuppressWarnings("rawtypes")
    public static <T> Nullable<T> maxBy(final T[] a, final Function<? super T, ? extends Comparable> keyExtractor)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return minOrMaxBy(a, keyExtractor, true);
    }

    /**
     * Returns the maximum value from the provided iterable of elements according to the key extracted by the {@code keyExtractor} function.
     * Elements whose extracted key is {@code null} are treated as the minimum; a {@code null} element is passed to {@code keyExtractor} as-is (which may throw).
     * {@code keyExtractor} is applied at most once per element (not at all when there is a single element); among elements with
     * equal keys the first one encountered is returned.
     * For a {@link Multiset}, including a view from {@link ImmutableCollection#wrap(Collection)},
     * repeated occurrences of a key share its extracted value.
     * If the iterable is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("apple", "banana", "pear");
     * Nullable<String> result = Iterables.maxBy(list, String::length);   // Nullable[banana]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param keyExtractor the function to transform the elements into a comparable type for comparison.
     * @return a {@code Nullable} containing the maximum value if the iterable is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @throws ClassCastException if extracted non-null keys are not mutually comparable.
     * @see N#maxBy(Iterable, Function)
     */
    @SuppressWarnings("rawtypes")
    public static <T> Nullable<T> maxBy(final Iterable<? extends T> c, final Function<? super T, ? extends Comparable> keyExtractor)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        if (c == null) {
            return Nullable.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return minOrMaxByArrayList((ArrayList<? extends T>) c, keyExtractor, true);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return minOrMaxBy((List<? extends T>) c, keyExtractor, true);
        }

        if (isEmptyCollectionFast(c)) {
            return Nullable.empty();
        }

        if (N.occurrenceSource(c) instanceof Multiset<?>) {
            return Nullable.of(N.maxBy(c, keyExtractor));
        }

        return minOrMaxBy(c.iterator(), keyExtractor, true);
    }

    /**
     * Returns the maximum value from the provided iterator of elements according to the key extracted by the {@code keyExtractor} function.
     * Elements whose extracted key is {@code null} are treated as the minimum; a {@code null} element is passed to {@code keyExtractor} as-is (which may throw).
     * {@code keyExtractor} is applied at most once per element (not at all when there is a single element); among elements with
     * equal keys the first one encountered is returned.
     * If the iterator is {@code null} or empty, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("apple", "banana", "pear").iterator();
     * Nullable<String> result = Iterables.maxBy(iter, String::length);   // Nullable[banana]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate.
     * @param keyExtractor the function to transform the elements into a comparable type for comparison.
     * @return a {@code Nullable} containing the maximum value if the iterator is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @throws ClassCastException if extracted non-null keys are not mutually comparable.
     * @see N#maxBy(Iterator, Function)
     */
    @SuppressWarnings("rawtypes")
    public static <T> Nullable<T> maxBy(final Iterator<? extends T> iterator, final Function<? super T, ? extends Comparable> keyExtractor)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return minOrMaxBy(iterator, keyExtractor, true);
    }

    /**
     * Returns the maximum integer value extracted from the elements in the provided array by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalInt}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"a", "bb", "ccc"};
     * OptionalInt result = Iterables.maxInt(array, String::length);   // OptionalInt[3]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param valueExtractor the function to extract an integer value from each element.
     * @return an {@code OptionalInt} containing the maximum extracted integer value if the array is not {@code null} or empty, otherwise an empty {@code OptionalInt}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#maxIntOrDefaultIfEmpty(Object[], ToIntFunction, int)
     */
    @Beta
    public static <T> OptionalInt maxInt(final T[] a, final ToIntFunction<? super T> valueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (N.isEmpty(a)) {
            return OptionalInt.empty();
        }

        int candidate = valueExtractor.applyAsInt(a[0]);

        for (int i = 1, len = a.length; i < len; i++) {
            final int next = valueExtractor.applyAsInt(a[i]);

            if (next > candidate) {
                candidate = next;
            }
        }

        return OptionalInt.of(candidate);
    }

    /**
     * Returns the maximum integer value extracted from the elements in the provided iterable by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalInt}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "bb", "ccc");
     * OptionalInt result = Iterables.maxInt(list, String::length);   // OptionalInt[3]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param valueExtractor the function to extract an integer value from each element.
     * @return an {@code OptionalInt} containing the maximum extracted integer value if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalInt}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#maxIntOrDefaultIfEmpty(Iterable, ToIntFunction, int)
     */
    @Beta
    public static <T> OptionalInt maxInt(final Iterable<? extends T> c, final ToIntFunction<? super T> valueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (c == null) {
            return OptionalInt.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return maxIntArrayList((ArrayList<? extends T>) c, valueExtractor);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return maxIntList((List<? extends T>) c, valueExtractor);
        }

        if (isEmptyCollectionFast(c)) {
            return OptionalInt.empty();
        }

        return maxInt(c.iterator(), valueExtractor);
    }

    private static <T> OptionalInt maxIntArrayList(final ArrayList<? extends T> list, final ToIntFunction<? super T> valueExtractor) {
        final int size = list.size();

        if (size == 0) {
            return OptionalInt.empty();
        }

        int candidate = valueExtractor.applyAsInt(list.get(0));

        for (int i = 1; i < size; i++) {
            final int next = valueExtractor.applyAsInt(list.get(i));

            if (next > candidate) {
                candidate = next;
            }
        }

        return OptionalInt.of(candidate);
    }

    private static <T> OptionalInt maxIntList(final List<? extends T> list, final ToIntFunction<? super T> valueExtractor) {
        final int size = list.size();

        if (size == 0) {
            return OptionalInt.empty();
        }

        int candidate = valueExtractor.applyAsInt(list.get(0));

        for (int i = 1; i < size; i++) {
            final int next = valueExtractor.applyAsInt(list.get(i));

            if (next > candidate) {
                candidate = next;
            }
        }

        return OptionalInt.of(candidate);
    }

    /**
     * Returns the maximum integer value extracted from the elements in the provided iterator by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the iterator is {@code null} or empty, it returns an empty {@code OptionalInt}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a", "bb", "ccc").iterator();
     * OptionalInt result = Iterables.maxInt(iter, String::length);   // OptionalInt[3]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate.
     * @param valueExtractor the function to extract an integer value from each element.
     * @return an {@code OptionalInt} containing the maximum extracted integer value if the iterator is not {@code null} or empty, otherwise an empty {@code OptionalInt}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#maxIntOrDefaultIfEmpty(Iterator, ToIntFunction, int)
     */
    @Beta
    public static <T> OptionalInt maxInt(final Iterator<? extends T> iterator, final ToIntFunction<? super T> valueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (iterator == null || !iterator.hasNext()) {
            return OptionalInt.empty();
        }

        int candidate = valueExtractor.applyAsInt(iterator.next());

        while (iterator.hasNext()) {
            final int next = valueExtractor.applyAsInt(iterator.next());

            if (next > candidate) {
                candidate = next;
            }
        }

        return OptionalInt.of(candidate);
    }

    /**
     * Returns the maximum long value extracted from the elements in the provided array by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalLong}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"a", "bb", "ccc"};
     * OptionalLong result = Iterables.maxLong(array, s -> (long) s.length());   // OptionalLong[3]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param valueExtractor the function to extract a {@code long} value from each element.
     * @return an {@code OptionalLong} containing the maximum extracted long value if the array is not {@code null} or empty, otherwise an empty {@code OptionalLong}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#maxLongOrDefaultIfEmpty(Object[], ToLongFunction, long)
     */
    @Beta
    public static <T> OptionalLong maxLong(final T[] a, final ToLongFunction<? super T> valueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (N.isEmpty(a)) {
            return OptionalLong.empty();
        }

        long candidate = valueExtractor.applyAsLong(a[0]);

        for (int i = 1, len = a.length; i < len; i++) {
            final long next = valueExtractor.applyAsLong(a[i]);

            if (next > candidate) {
                candidate = next;
            }
        }

        return OptionalLong.of(candidate);
    }

    /**
     * Returns the maximum long value extracted from the elements in the provided iterable by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalLong}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "bb", "ccc");
     * OptionalLong result = Iterables.maxLong(list, s -> (long) s.length());   // OptionalLong[3]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param valueExtractor the function to extract a {@code long} value from each element.
     * @return an {@code OptionalLong} containing the maximum extracted long value if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalLong}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#maxLongOrDefaultIfEmpty(Iterable, ToLongFunction, long)
     */
    @Beta
    public static <T> OptionalLong maxLong(final Iterable<? extends T> c, final ToLongFunction<? super T> valueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (c == null) {
            return OptionalLong.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return maxLongArrayList((ArrayList<? extends T>) c, valueExtractor);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return maxLongList((List<? extends T>) c, valueExtractor);
        }

        if (isEmptyCollectionFast(c)) {
            return OptionalLong.empty();
        }

        return maxLong(c.iterator(), valueExtractor);
    }

    private static <T> OptionalLong maxLongArrayList(final ArrayList<? extends T> list, final ToLongFunction<? super T> valueExtractor) {
        final int size = list.size();

        if (size == 0) {
            return OptionalLong.empty();
        }

        long candidate = valueExtractor.applyAsLong(list.get(0));

        for (int i = 1; i < size; i++) {
            final long next = valueExtractor.applyAsLong(list.get(i));

            if (next > candidate) {
                candidate = next;
            }
        }

        return OptionalLong.of(candidate);
    }

    private static <T> OptionalLong maxLongList(final List<? extends T> list, final ToLongFunction<? super T> valueExtractor) {
        final int size = list.size();

        if (size == 0) {
            return OptionalLong.empty();
        }

        long candidate = valueExtractor.applyAsLong(list.get(0));

        for (int i = 1; i < size; i++) {
            final long next = valueExtractor.applyAsLong(list.get(i));

            if (next > candidate) {
                candidate = next;
            }
        }

        return OptionalLong.of(candidate);
    }

    /**
     * Returns the maximum long value extracted from the elements in the provided iterator by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the iterator is {@code null} or empty, it returns an empty {@code OptionalLong}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a", "bb", "ccc").iterator();
     * OptionalLong result = Iterables.maxLong(iter, s -> (long) s.length());   // OptionalLong[3]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate.
     * @param valueExtractor the function to extract a {@code long} value from each element.
     * @return an {@code OptionalLong} containing the maximum extracted long value if the iterator is not {@code null} or empty, otherwise an empty {@code OptionalLong}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#maxLongOrDefaultIfEmpty(Iterator, ToLongFunction, long)
     */
    @Beta
    public static <T> OptionalLong maxLong(final Iterator<? extends T> iterator, final ToLongFunction<? super T> valueExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (iterator == null || !iterator.hasNext()) {
            return OptionalLong.empty();
        }

        long candidate = valueExtractor.applyAsLong(iterator.next());

        while (iterator.hasNext()) {
            final long next = valueExtractor.applyAsLong(iterator.next());

            if (next > candidate) {
                candidate = next;
            }
        }

        return OptionalLong.of(candidate);
    }

    /**
     * Returns the maximum double value extracted from the elements in the provided array by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     * Extracted values are ordered by {@link N#compare(double, double) N.compare(double, double)} (total order): {@code NaN} is greater than
     * every other value, including {@link Double#POSITIVE_INFINITY}, so {@code NaN} wins over any non-NaN value.
     * That is the same outcome as {@link N#max(double...)} / {@link Math#max(double, double)}, which propagate
     * {@code NaN}; the total order and NaN propagation only disagree on the {@code min} side.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"a", "bb", "ccc"};
     * OptionalDouble result = Iterables.maxDouble(array, s -> (double) s.length());   // OptionalDouble[3.0]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param valueExtractor the function to extract a double value from each element.
     * @return an {@code OptionalDouble} containing the maximum extracted double value if the array is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#maxDoubleOrDefaultIfEmpty(Object[], ToDoubleFunction, double)
     */
    @Beta
    public static <T> OptionalDouble maxDouble(final T[] a, final ToDoubleFunction<? super T> valueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (N.isEmpty(a)) {
            return OptionalDouble.empty();
        }

        double candidate = valueExtractor.applyAsDouble(a[0]);

        for (int i = 1, len = a.length; i < len; i++) {
            final double next = valueExtractor.applyAsDouble(a[i]);

            if (N.compare(next, candidate) > 0) {
                candidate = next;
            }
        }

        return OptionalDouble.of(candidate);
    }

    /**
     * Returns the maximum double value extracted from the elements in the provided iterable by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     * Extracted values are ordered by {@link N#compare(double, double) N.compare(double, double)} (total order): {@code NaN} is greater than
     * every other value, including {@link Double#POSITIVE_INFINITY}, so {@code NaN} wins over any non-NaN value.
     * That is the same outcome as {@link N#max(double...)} / {@link Math#max(double, double)}, which propagate
     * {@code NaN}; the total order and NaN propagation only disagree on the {@code min} side.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "bb", "ccc");
     * OptionalDouble result = Iterables.maxDouble(list, s -> (double) s.length());   // OptionalDouble[3.0]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param valueExtractor the function to extract a double value from each element.
     * @return an {@code OptionalDouble} containing the maximum extracted double value if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#maxDoubleOrDefaultIfEmpty(Iterable, ToDoubleFunction, double)
     */
    @Beta
    public static <T> OptionalDouble maxDouble(final Iterable<? extends T> c, final ToDoubleFunction<? super T> valueExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (c == null) {
            return OptionalDouble.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return maxDoubleArrayList((ArrayList<? extends T>) c, valueExtractor);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return maxDoubleList((List<? extends T>) c, valueExtractor);
        }

        if (isEmptyCollectionFast(c)) {
            return OptionalDouble.empty();
        }

        return maxDouble(c.iterator(), valueExtractor);
    }

    private static <T> OptionalDouble maxDoubleArrayList(final ArrayList<? extends T> list, final ToDoubleFunction<? super T> valueExtractor) {
        final int size = list.size();

        if (size == 0) {
            return OptionalDouble.empty();
        }

        double candidate = valueExtractor.applyAsDouble(list.get(0));

        for (int i = 1; i < size; i++) {
            final double next = valueExtractor.applyAsDouble(list.get(i));

            if (N.compare(next, candidate) > 0) {
                candidate = next;
            }
        }

        return OptionalDouble.of(candidate);
    }

    private static <T> OptionalDouble maxDoubleList(final List<? extends T> list, final ToDoubleFunction<? super T> valueExtractor) {
        final int size = list.size();

        if (size == 0) {
            return OptionalDouble.empty();
        }

        double candidate = valueExtractor.applyAsDouble(list.get(0));

        for (int i = 1; i < size; i++) {
            final double next = valueExtractor.applyAsDouble(list.get(i));

            if (N.compare(next, candidate) > 0) {
                candidate = next;
            }
        }

        return OptionalDouble.of(candidate);
    }

    /**
     * Returns the maximum double value extracted from the elements in the provided iterator by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the iterator is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     * Extracted values are ordered by {@link N#compare(double, double) N.compare(double, double)} (total order): {@code NaN} is greater than
     * every other value, including {@link Double#POSITIVE_INFINITY}, so {@code NaN} wins over any non-NaN value.
     * That is the same outcome as {@link N#max(double...)} / {@link Math#max(double, double)}, which propagate
     * {@code NaN}; the total order and NaN propagation only disagree on the {@code min} side.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a", "bb", "ccc").iterator();
     * OptionalDouble result = Iterables.maxDouble(iter, s -> (double) s.length());   // OptionalDouble[3.0]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate.
     * @param valueExtractor the function to extract a double value from each element.
     * @return an {@code OptionalDouble} containing the maximum extracted double value if the iterator is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws IllegalArgumentException if {@code valueExtractor} is {@code null}.
     * @see N#maxDoubleOrDefaultIfEmpty(Iterator, ToDoubleFunction, double)
     */
    @Beta
    public static <T> OptionalDouble maxDouble(final Iterator<? extends T> iterator, final ToDoubleFunction<? super T> valueExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (iterator == null || !iterator.hasNext()) {
            return OptionalDouble.empty();
        }

        double candidate = valueExtractor.applyAsDouble(iterator.next());

        while (iterator.hasNext()) {
            final double next = valueExtractor.applyAsDouble(iterator.next());

            if (N.compare(next, candidate) > 0) {
                candidate = next;
            }
        }

        return OptionalDouble.of(candidate);
    }

    /**
     * Returns the minimum and maximum values from the provided array of elements based on their natural ordering.
     * The result is wrapped in an Optional Pair, where the first element is the minimum and the second is the maximum.
     * If the array is {@code null} or empty, it returns an empty Optional.
     *
     * <p>Null values are ignored if the array contains any {@code non-null} element. If all elements are {@code null},
     * both values in the returned pair are {@code null}.</p>
     *
     * <p><b>{@code NaN}:</b> under a natural ordering {@code NaN} is greater than every other value, so a
     * {@code Double[]}/{@code Float[]} containing one yields it as the <i>maximum</i>. The minimum is also NaN
     * when all non-null elements are NaN; otherwise a non-NaN value is the minimum. For example,
     * {@code minMax(new Double[] {1.0, NaN, 3.0})} is {@code (1.0, NaN)}. This is the opposite of
     * {@link #min(double...)}, which propagates {@code NaN} through {@link Math#min(double, double)}. There is no
     * primitive {@code minMax} overload, so this is the only form available for {@code double}/{@code float} data.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] array = {5, 2, 8, 1, 9};
     * Optional<Pair<Integer, Integer>> result = Iterables.minMax(array);   // Optional[(1, 9)]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @return an {@code Optional} containing a {@code Pair} of the minimum and maximum values if the array is not {@code null} or empty, otherwise an empty {@code Optional}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#minMax(Comparable[])
     */
    public static <T extends Comparable<? super T>> Optional<Pair<T, T>> minMax(final T[] a) throws ClassCastException {
        return N.isEmpty(a) ? Optional.empty() : Optional.of(N.minMax(a));
    }

    /**
     * Returns the minimum and maximum values from the provided array of elements according to the provided comparator.
     * The result is wrapped in an Optional Pair, where the first element is the minimum and the second is the maximum.
     * If the array is {@code null} or empty, it returns an empty Optional.
     *
     * <p><b>{@code null} elements:</b> unlike the natural-ordering overload {@link #minMax(Comparable[])}, {@code null} elements
     * are <i>not</i> skipped here - they are handed straight to {@code comparator}, so a comparator that is not null-safe
     * throws {@link NullPointerException}. Pass {@link Comparators#nullsFirst()} or {@link Comparators#nullsLast()}
     * to give them a defined position instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] array = {5, 2, 8, 1, 9};
     * Optional<Pair<Integer, Integer>> result = Iterables.minMax(array, Comparator.naturalOrder());   // Optional[(1, 9)]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param comparator the comparator to determine the order of the elements.
     * @return an {@code Optional} containing a {@code Pair} of the minimum and maximum values if the array is not {@code null} or empty, otherwise an empty {@code Optional}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#minMax(Object[], Comparator)
     */
    public static <T> Optional<Pair<T, T>> minMax(final T[] a, final Comparator<? super T> comparator) throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        return N.isEmpty(a) ? Optional.empty() : Optional.of(N.minMax(a, comparator));
    }

    /**
     * Returns the minimum and maximum values from the provided iterable of elements based on their natural ordering.
     * The first element of the pair is the minimum and the second is the maximum.
     * Repeated occurrences in a {@link Multiset}, including a view from {@link ImmutableCollection#wrap(Collection)},
     * may share comparisons. If the iterable is {@code null} or empty, this method returns an empty {@code Optional}.
     *
     * <p>Null values are ignored if the iterable contains any {@code non-null} element. If all elements are {@code null},
     * both values in the returned pair are {@code null}.</p>
     *
     * <p><b>{@code NaN}:</b> under a natural ordering {@code NaN} is greater than every other value, so a
     * {@code Double}/{@code Float} source containing one yields it as the <i>maximum</i>. The minimum is also NaN
     * when all non-null elements are NaN; otherwise a non-NaN value is the minimum.
     * This is the opposite of {@link #min(double...)}, which propagates {@code NaN} through
     * {@link Math#min(double, double)}. There is no primitive {@code minMax} overload, so this is the only form
     * available for {@code double}/{@code float} data.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list = Arrays.asList(5, 2, 8, 1, 9);
     * Optional<Pair<Integer, Integer>> result = Iterables.minMax(list);   // Optional[(1, 9)]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @return an {@code Optional} containing a {@code Pair} of the minimum and maximum values if the iterable is not {@code null} or empty, otherwise an empty {@code Optional}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#minMax(Iterable)
     */
    public static <T extends Comparable<? super T>> Optional<Pair<T, T>> minMax(final Iterable<? extends T> c) throws ClassCastException {
        if (c == null) {
            return Optional.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return minMaxArrayList((ArrayList<? extends T>) c);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return minMaxList((List<? extends T>) c);
        }

        if (isEmptyCollectionFast(c)) {
            return Optional.empty();
        }

        if (c instanceof Collection<?> values && N.hasCompactOccurrences(N.occurrenceSource(values))) {
            return Optional.of(N.minMax(c));
        }

        final Iterator<? extends T> iter = c.iterator();

        return !iter.hasNext() ? Optional.empty() : Optional.of(N.minMaxNonEmpty(iter));
    }

    private static <T extends Comparable<? super T>> Optional<Pair<T, T>> minMaxArrayList(final ArrayList<? extends T> list) {
        final int size = list.size();

        if (size == 0) {
            return Optional.empty();
        }

        T min = null;
        T max = null;

        for (int i = 0; i < size; i++) {
            final T e = list.get(i);

            if (e == null) {
                continue;
            }

            if (min == null) {
                min = e;
                max = e;
            } else {
                final int cp = e.compareTo(min);

                if (cp < 0) {
                    min = e;
                } else if (cp > 0 && e.compareTo(max) > 0) {
                    max = e;
                }
            }
        }

        return Optional.of(Pair.of(min, max));
    }

    private static <T extends Comparable<? super T>> Optional<Pair<T, T>> minMaxList(final List<? extends T> list) {
        final int size = list.size();

        if (size == 0) {
            return Optional.empty();
        }

        T min = null;
        T max = null;

        for (int i = 0; i < size; i++) {
            final T e = list.get(i);

            if (e == null) {
                continue;
            }

            if (min == null) {
                min = e;
                max = e;
            } else {
                final int cp = e.compareTo(min);

                if (cp < 0) {
                    min = e;
                } else if (cp > 0 && e.compareTo(max) > 0) {
                    max = e;
                }
            }
        }

        return Optional.of(Pair.of(min, max));
    }

    /**
     * Returns the minimum and maximum values from the provided iterable of elements, according to the provided comparator.
     * The first element of the pair is the minimum and the second is the maximum.
     * Repeated occurrences in a {@link Multiset}, including a view from {@link ImmutableCollection#wrap(Collection)},
     * may share comparisons. If the iterable is {@code null} or empty, this method returns an empty {@code Optional}.
     *
     * <p><b>{@code null} elements:</b> unlike the natural-ordering overload {@link #minMax(Iterable)}, {@code null} elements
     * are <i>not</i> skipped here - they are handed straight to {@code comparator}, so a comparator that is not null-safe
     * throws {@link NullPointerException}. Pass {@link Comparators#nullsFirst()} or {@link Comparators#nullsLast()}
     * to give them a defined position instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list = Arrays.asList(5, 2, 8, 1, 9);
     * Optional<Pair<Integer, Integer>> result = Iterables.minMax(list, Comparator.naturalOrder());   // Optional[(1, 9)]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param comparator the comparator to determine the order of the elements.
     * @return an {@code Optional} containing a {@code Pair} of the minimum and maximum values if the iterable is not {@code null} or empty, otherwise an empty {@code Optional}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#minMax(Iterable, Comparator)
     */
    public static <T> Optional<Pair<T, T>> minMax(final Iterable<? extends T> c, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (c == null) {
            return Optional.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return minMaxArrayList((ArrayList<? extends T>) c, comparator);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return minMaxList((List<? extends T>) c, comparator);
        }

        if (isEmptyCollectionFast(c)) {
            return Optional.empty();
        }

        if (c instanceof Collection<?> values && N.hasCompactOccurrences(N.occurrenceSource(values))) {
            return Optional.of(N.minMax(c, comparator));
        }

        final Iterator<? extends T> iter = c.iterator();

        return !iter.hasNext() ? Optional.empty() : Optional.of(N.minMaxNonEmpty(iter, comparator));
    }

    private static <T> Optional<Pair<T, T>> minMaxArrayList(final ArrayList<? extends T> list, final Comparator<? super T> comparator) {
        final int size = list.size();

        if (size == 0) {
            return Optional.empty();
        }

        T min = list.get(0);
        T max = min;

        for (int i = 1; i < size; i++) {
            final T e = list.get(i);
            final int cp = comparator.compare(e, min);

            if (cp < 0) {
                min = e;
            } else if (cp > 0 && comparator.compare(e, max) > 0) {
                max = e;
            }
        }

        return Optional.of(Pair.of(min, max));
    }

    private static <T> Optional<Pair<T, T>> minMaxList(final List<? extends T> list, final Comparator<? super T> comparator) {
        final int size = list.size();

        if (size == 0) {
            return Optional.empty();
        }

        T min = list.get(0);
        T max = min;

        for (int i = 1; i < size; i++) {
            final T e = list.get(i);
            final int cp = comparator.compare(e, min);

            if (cp < 0) {
                min = e;
            } else if (cp > 0 && comparator.compare(e, max) > 0) {
                max = e;
            }
        }

        return Optional.of(Pair.of(min, max));
    }

    /**
     * Returns the minimum and maximum values from the provided iterator of elements based on their natural ordering.
     * The result is wrapped in an Optional Pair, where the first element is the minimum and the second is the maximum.
     * If the iterator is {@code null} or empty, it returns an empty Optional.
     *
     * <p>Null values are ignored if the iterator contains any {@code non-null} element. If all elements are {@code null},
     * both values in the returned pair are {@code null}.</p>
     *
     * <p><b>{@code NaN}:</b> under a natural ordering {@code NaN} is greater than every other value, so a
     * {@code Double}/{@code Float} source containing one yields it as the <i>maximum</i>. The minimum is also NaN
     * when all non-null elements are NaN; otherwise a non-NaN value is the minimum.
     * This is the opposite of {@link #min(double...)}, which propagates {@code NaN} through
     * {@link Math#min(double, double)}. There is no primitive {@code minMax} overload, so this is the only form
     * available for {@code double}/{@code float} data.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(5, 2, 8, 1, 9).iterator();
     * Optional<Pair<Integer, Integer>> result = Iterables.minMax(iter);   // Optional[(1, 9)]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate.
     * @return an {@code Optional} containing a {@code Pair} of the minimum and maximum values if the iterator is not {@code null} or empty, otherwise an empty {@code Optional}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#minMax(Iterator)
     */
    public static <T extends Comparable<? super T>> Optional<Pair<T, T>> minMax(final Iterator<? extends T> iterator) throws ClassCastException {
        return iterator == null || !iterator.hasNext() ? Optional.empty() : Optional.of(N.minMaxNonEmpty(iterator));
    }

    /**
     * Returns the minimum and maximum values from the provided iterator of elements, according to the provided comparator.
     * The result is wrapped in an Optional Pair, where the first element is the minimum and the second is the maximum.
     * If the iterator is {@code null} or empty, it returns an empty Optional.
     *
     * <p><b>{@code null} elements:</b> unlike the natural-ordering overload {@link #minMax(Iterator)}, {@code null} elements
     * are <i>not</i> skipped here - they are handed straight to {@code comparator}, so a comparator that is not null-safe
     * throws {@link NullPointerException}. Pass {@link Comparators#nullsFirst()} or {@link Comparators#nullsLast()}
     * to give them a defined position instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(5, 2, 8, 1, 9).iterator();
     * Optional<Pair<Integer, Integer>> result = Iterables.minMax(iter, Comparator.naturalOrder());   // Optional[(1, 9)]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param iterator the iterator of elements to evaluate.
     * @param comparator the comparator to determine the order of the elements.
     * @return an {@code Optional} containing a {@code Pair} of the minimum and maximum values if the iterator is not {@code null} or empty, otherwise an empty {@code Optional}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#minMax(Iterator, Comparator)
     */
    public static <T> Optional<Pair<T, T>> minMax(final Iterator<? extends T> iterator, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        return iterator == null || !iterator.hasNext() ? Optional.empty() : Optional.of(N.minMaxNonEmpty(iterator, comparator));
    }

    /**
     * Returns the <i>lower median</i> of all elements in the specified array.
     *
     * <p>The median is the middle value when the elements are sorted in ascending order. For an array with
     * an odd number of elements, this is the exact middle element. For an array with an even number of
     * elements, this method returns the lower of the two middle elements (not the average).</p>
     *
     * <p>Only array and {@code Collection} inputs are supported because the element count is needed up front;
     * for an {@code Iterable}/{@code Iterator}, wrap it in a {@code Stream}/{@code Seq} instead.</p>
     *
     * <p><b>{@code null} elements:</b> under a natural ordering a {@code null} sorts as the <i>minimum</i>, so a
     * {@code null} can be returned as the result. This is the opposite of {@link #min(Comparable[])}, which treats
     * {@code null} as the maximum; it matches {@link #max(Comparable[])}, which treats it as the minimum. The
     * {@code Comparator} overloads instead order {@code null} however that comparator defines.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] oddArray = {1, 5, 2, 8, 3};
     * Nullable<Integer> median1 = Iterables.lowerMedian(oddArray);   // Nullable[3]
     *
     * Integer[] evenArray = {1, 5, 2, 8, 3, 4};
     * Nullable<Integer> median2 = Iterables.lowerMedian(evenArray);   // Nullable[3]
     *
     * // null sorts as the minimum, so it can be the result
     * Iterables.lowerMedian(new Integer[] {3, null, 1});     // Nullable[1]
     * Iterables.lowerMedian(new Integer[] {null, null, 5});  // Nullable[null]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of values to find the median of.
     * @return a {@code Nullable} containing the lower median if the array is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#lowerMedian(Comparable[])
     * @see Median#of(Comparable[])
     * @see Median#of(Object[], Comparator)
     */
    public static <T extends Comparable<? super T>> Nullable<T> lowerMedian(final T[] a) throws ClassCastException {
        return N.isEmpty(a) ? Nullable.empty() : Nullable.of(N.lowerMedian(a));
    }

    /**
     * Returns the <i>lower median</i> of all elements in the specified array.
     *
     * <p>The median is the middle value when the elements are sorted in ascending order. For an array with
     * an odd number of elements, this is the exact middle element. For an array with an even number of
     * elements, this method returns the lower of the two middle elements (not the average).</p>
     *
     * <p>Only array and {@code Collection} inputs are supported because the element count is needed up front;
     * for an {@code Iterable}/{@code Iterator}, wrap it in a {@code Stream}/{@code Seq} instead.</p>
     *
     * <p><b>{@code null} elements:</b> {@code null} elements are passed straight to {@code comparator} whenever two
     * elements are compared, so a comparator that is not null-safe (such as {@link Comparator#naturalOrder()}) throws
     * {@link NullPointerException}; with a null-safe comparator (for example {@link Comparators#nullsFirst(Comparator)}
     * or {@link Comparators#nullsLast(Comparator)}), {@code null} is ordered accordingly and can be returned as the
     * result (unlike the natural-order overload, which always treats {@code null} as the minimum).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] oddArray = {1, 5, 2, 8, 3};
     * Nullable<Integer> median1 = Iterables.lowerMedian(oddArray, Comparator.naturalOrder());   // Nullable[3]
     *
     * Integer[] evenArray = {1, 5, 2, 8, 3, 4};
     * Nullable<Integer> median2 = Iterables.lowerMedian(evenArray, Comparator.naturalOrder());   // Nullable[3]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of values to find the median of.
     * @param comparator the comparator to determine the order of the values.
     * @return a {@code Nullable} containing the lower median if the array is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#lowerMedian(Object[], Comparator)
     * @see Median#of(Comparable[])
     * @see Median#of(Object[], Comparator)
     */
    public static <T> Nullable<T> lowerMedian(final T[] a, final Comparator<? super T> comparator) throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        return N.isEmpty(a) ? Nullable.empty() : Nullable.of(N.lowerMedian(a, comparator));
    }

    /**
     * Returns the <i>lower median</i> of all elements in the specified collection.
     *
     * <p>The median is the middle value when the elements are sorted in ascending order. For a collection with
     * an odd number of elements, this is the exact middle element. For a collection with an even number of
     * elements, this method returns the lower of the two middle elements (not the average).</p>
     *
     * <p>Only array and {@code Collection} inputs are supported because the element count is needed up front;
     * for an {@code Iterable}/{@code Iterator}, wrap it in a {@code Stream}/{@code Seq} instead.</p>
     *
     * <p><b>{@code null} elements:</b> under a natural ordering a {@code null} sorts as the <i>minimum</i>, so a
     * {@code null} can be returned as the result. This is the opposite of {@link #min(Comparable[])}, which treats
     * {@code null} as the maximum; it matches {@link #max(Comparable[])}, which treats it as the minimum. The
     * {@code Comparator} overloads instead order {@code null} however that comparator defines.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> oddList = Arrays.asList(1, 5, 2, 8, 3);
     * Nullable<Integer> median1 = Iterables.lowerMedian(oddList);   // Nullable[3]
     *
     * List<Integer> evenList = Arrays.asList(1, 5, 2, 8, 3, 4);
     * Nullable<Integer> median2 = Iterables.lowerMedian(evenList);   // Nullable[3]
     *
     * // null sorts as the minimum, so it can be the result
     * Iterables.lowerMedian(Arrays.asList(3, null, 1));     // Nullable[1]
     * Iterables.lowerMedian(Arrays.asList(null, null, 5));  // Nullable[null]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the collection of values to find the median of.
     * @return a {@code Nullable} containing the lower median if the collection is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws ArithmeticException if the collection contains more than {@link Long#MAX_VALUE} occurrences.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#lowerMedian(Collection)
     * @see Median#of(Collection)
     * @see Median#of(Collection, Comparator)
     */
    @SuppressWarnings("unchecked")
    public static <T extends Comparable<? super T>> Nullable<T> lowerMedian(final Collection<? extends T> c) throws ClassCastException {
        if (c == null) {
            return Nullable.empty();
        }

        final int size = c.size();

        return size == 0 ? Nullable.empty() : Nullable.of(N.lowerMedianCollectionUnchecked(c, 0, size, (Comparator<T>) N.NULL_MIN_COMPARATOR));
    }

    /**
     * Returns the <i>lower median</i> of all elements in the specified collection.
     *
     * <p>The median is the middle value when the elements are sorted in ascending order. For a collection with
     * an odd number of elements, this is the exact middle element. For a collection with an even number of
     * elements, this method returns the lower of the two middle elements (not the average).</p>
     *
     * <p>Only array and {@code Collection} inputs are supported because the element count is needed up front;
     * for an {@code Iterable}/{@code Iterator}, wrap it in a {@code Stream}/{@code Seq} instead.</p>
     *
     * <p><b>{@code null} elements:</b> {@code null} elements are passed straight to {@code comparator} whenever two
     * elements are compared, so a comparator that is not null-safe (such as {@link Comparator#naturalOrder()}) throws
     * {@link NullPointerException}; with a null-safe comparator (for example {@link Comparators#nullsFirst(Comparator)}
     * or {@link Comparators#nullsLast(Comparator)}), {@code null} is ordered accordingly and can be returned as the
     * result (unlike the natural-order overload, which always treats {@code null} as the minimum).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> oddList = Arrays.asList(1, 5, 2, 8, 3);
     * Nullable<Integer> median1 = Iterables.lowerMedian(oddList, Comparator.naturalOrder());   // Nullable[3]
     *
     * List<Integer> evenList = Arrays.asList(1, 5, 2, 8, 3, 4);
     * Nullable<Integer> median2 = Iterables.lowerMedian(evenList, Comparator.naturalOrder());   // Nullable[3]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the collection of values to find the median of.
     * @param comparator the comparator to determine the order of the values.
     * @return a {@code Nullable} containing the lower median if the collection is not {@code null} or empty, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ArithmeticException if the collection contains more than {@link Long#MAX_VALUE} occurrences.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#lowerMedian(Collection, Comparator)
     * @see Median#of(Collection)
     * @see Median#of(Collection, Comparator)
     */
    public static <T> Nullable<T> lowerMedian(final Collection<? extends T> c, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (c == null) {
            return Nullable.empty();
        }

        final int size = c.size();

        return size == 0 ? Nullable.empty() : Nullable.of(N.lowerMedianCollectionUnchecked(c, 0, size, comparator));
    }

    /**
     * Returns the <i>k-th</i> largest element from the provided array based on their natural ordering.
     * If the array is {@code null}, empty, or its length is less than {@code k}, it returns an empty {@code Nullable}.
     *
     * <p>Only array and {@code Collection} inputs are supported because the element count is needed up front;
     * for an {@code Iterable}/{@code Iterator}, wrap it in a {@code Stream}/{@code Seq} instead.</p>
     *
     * <p><b>{@code null} elements:</b> under a natural ordering a {@code null} sorts as the <i>minimum</i>, so a
     * {@code null} can be returned as the result. This is the opposite of {@link #min(Comparable[])}, which treats
     * {@code null} as the maximum; it matches {@link #max(Comparable[])}, which treats it as the minimum. The
     * {@code Comparator} overloads instead order {@code null} however that comparator defines.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] array = {3, 1, 4, 1, 5, 9, 2, 6};
     * Nullable<Integer> result = Iterables.kthLargest(array, 3);   // Nullable[5] (3rd largest is 5)
     *
     * // null sorts as the minimum, so it ranks last and can be the result
     * Iterables.kthLargest(new Integer[] {3, null, 1}, 1);  // Nullable[3]
     * Iterables.kthLargest(new Integer[] {3, null, 1}, 3);  // Nullable[null]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param k the position of the largest element to find (1-based index).
     * @return a {@code Nullable} containing the <i>k-th</i> largest value if the array is not {@code null}, not empty, and has at least {@code k} elements, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code k <= 0} and the array is neither {@code null} nor empty.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#kthLargest(Comparable[], int)
     */
    public static <T extends Comparable<? super T>> Nullable<T> kthLargest(final T[] a, final int k) throws IllegalArgumentException, ClassCastException {
        return N.isEmpty(a) || a.length < k ? Nullable.empty() : Nullable.of(N.kthLargest(a, k));
    }

    /**
     * Returns the <i>k-th</i> largest element from the provided array according to the provided comparator.
     * If the array is {@code null}, empty, or its length is less than {@code k}, it returns an empty {@code Nullable}.
     *
     * <p>Only array and {@code Collection} inputs are supported because the element count is needed up front;
     * for an {@code Iterable}/{@code Iterator}, wrap it in a {@code Stream}/{@code Seq} instead.</p>
     *
     * <p><b>{@code null} elements:</b> {@code null} elements are passed straight to {@code comparator} whenever two
     * elements are compared, so a comparator that is not null-safe (such as {@link Comparator#naturalOrder()}) throws
     * {@link NullPointerException}; with a null-safe comparator (for example {@link Comparators#nullsFirst(Comparator)}
     * or {@link Comparators#nullsLast(Comparator)}), {@code null} is ordered accordingly and can be returned as the
     * result (unlike the natural-order overload, which always treats {@code null} as the minimum).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] array = {3, 1, 4, 1, 5, 9, 2, 6};
     * Nullable<Integer> result = Iterables.kthLargest(array, 3, Comparator.naturalOrder());   // Nullable[5]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param k the position of the largest element to find (1-based index).
     * @param comparator the comparator to determine the order of the elements.
     * @return a {@code Nullable} containing the <i>k-th</i> largest value if the array is not {@code null}, not empty, and has at least {@code k} elements, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code k <= 0} and the array is neither {@code null} nor empty, or if
     *         {@code comparator} is {@code null}.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#kthLargest(Object[], int, Comparator)
     */
    public static <T> Nullable<T> kthLargest(final T[] a, final int k, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        return N.isEmpty(a) || a.length < k ? Nullable.empty() : Nullable.of(N.kthLargest(a, k, comparator));
    }

    /**
     * Returns the <i>k-th</i> largest element from the provided collection based on their natural ordering.
     * If the collection is {@code null}, empty, or its size is less than {@code k}, it returns an empty {@code Nullable}.
     *
     * <p>Only array and {@code Collection} inputs are supported because the element count is needed up front;
     * for an {@code Iterable}/{@code Iterator}, wrap it in a {@code Stream}/{@code Seq} instead.</p>
     *
     * <p><b>{@code null} elements:</b> under a natural ordering a {@code null} sorts as the <i>minimum</i>, so a
     * {@code null} can be returned as the result. This is the opposite of {@link #min(Comparable[])}, which treats
     * {@code null} as the maximum; it matches {@link #max(Comparable[])}, which treats it as the minimum. The
     * {@code Comparator} overloads instead order {@code null} however that comparator defines.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list = Arrays.asList(3, 1, 4, 1, 5, 9, 2, 6);
     * Nullable<Integer> result = Iterables.kthLargest(list, 3);   // Nullable[5]
     *
     * // null sorts as the minimum, so it ranks last and can be the result
     * Iterables.kthLargest(Arrays.asList(3, null, 1), 1);  // Nullable[3]
     * Iterables.kthLargest(Arrays.asList(3, null, 1), 3);  // Nullable[null]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the collection of elements to evaluate.
     * @param k the position of the largest element to find (1-based index).
     * @return a {@code Nullable} containing the <i>k-th</i> largest value if the collection is not {@code null}, not empty, and has at least {@code k} elements, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code k <= 0} and the collection is neither {@code null} nor empty.
     * @throws ArithmeticException if the collection contains more than {@link Long#MAX_VALUE} occurrences.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#kthLargest(Collection, int)
     */
    @SuppressWarnings("unchecked")
    public static <T extends Comparable<? super T>> Nullable<T> kthLargest(final Collection<? extends T> c, final int k)
            throws IllegalArgumentException, ClassCastException {
        if (c == null) {
            return Nullable.empty();
        }

        final int size = c.size();

        return size == 0 || size < k ? Nullable.empty() : Nullable.of(N.kthLargestUnchecked(c, 0, size, k, (Comparator<T>) N.NULL_MIN_COMPARATOR, true));
    }

    /**
     * Returns the <i>k-th</i> largest element from the provided collection based on the provided comparator.
     * If the collection is {@code null}, empty, or its size is less than {@code k}, it returns an empty {@code Nullable}.
     *
     * <p>Only array and {@code Collection} inputs are supported because the element count is needed up front;
     * for an {@code Iterable}/{@code Iterator}, wrap it in a {@code Stream}/{@code Seq} instead.</p>
     *
     * <p><b>{@code null} elements:</b> {@code null} elements are passed straight to {@code comparator} whenever two
     * elements are compared, so a comparator that is not null-safe (such as {@link Comparator#naturalOrder()}) throws
     * {@link NullPointerException}; with a null-safe comparator (for example {@link Comparators#nullsFirst(Comparator)}
     * or {@link Comparators#nullsLast(Comparator)}), {@code null} is ordered accordingly and can be returned as the
     * result (unlike the natural-order overload, which always treats {@code null} as the minimum).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list = Arrays.asList(3, 1, 4, 1, 5, 9, 2, 6);
     * Nullable<Integer> result = Iterables.kthLargest(list, 3, Comparator.naturalOrder());   // Nullable[5]
     * }</pre>
     *
     * @param <T> the type of elements in the collection.
     * @param c the collection from which to find the <i>k-th</i> largest element.
     * @param k the 1-based rank from the largest: {@code k=1} is the largest, {@code k=2} is the second-largest, and so on.
     * @param comparator the comparator used to determine the order of the collection's elements.
     * @return a {@code Nullable} containing the <i>k-th</i> largest element if the collection is not {@code null}, not empty, and has at least {@code k} elements, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code k <= 0} and the collection is neither {@code null} nor empty, or if
     *         {@code comparator} is {@code null}.
     * @throws ArithmeticException if the collection contains more than {@link Long#MAX_VALUE} occurrences.
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#kthLargest(Collection, int, Comparator)
     */
    public static <T> Nullable<T> kthLargest(final Collection<? extends T> c, final int k, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (c == null) {
            return Nullable.empty();
        }

        final int size = c.size();

        return size == 0 || size < k ? Nullable.empty() : Nullable.of(N.kthLargestUnchecked(c, 0, size, k, comparator, true));
    }

    /**
     * Returns the sum of the integer values of the provided numbers as an {@code OptionalInt}.
     * Each element is converted exactly: its value is truncated toward zero like {@link Number#intValue()} (so {@code 1.7}
     * becomes {@code 1}), but an element outside the {@code int} range, {@code NaN} or infinite throws
     * {@code ArithmeticException} instead of silently wrapping; a {@code null} element is treated as {@code 0}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalInt}.
     * Only the final total must fit in an {@code int}, even if an intermediate sum exceeds the {@code long} range.
     * Use {@link #sumIntToLong(Iterable)} if the total may exceed the {@code int} range.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(1, 2, 3, 4, 5);
     * OptionalInt sum = Iterables.sumInt(numbers);   // OptionalInt[15]
     * }</pre>
     *
     * @param c the iterable of elements to evaluate.
     * @return an {@code OptionalInt} containing the sum if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalInt}.
     * @throws ArithmeticException if an element is outside the {@code int} range, {@code NaN} or infinite, or if the sum overflows an {@code int}.
     * @see #sumIntToLong(Iterable)
     * @see N#sumInt(Iterable)
     */
    public static OptionalInt sumInt(final Iterable<? extends Number> c) throws ArithmeticException {
        if (N.occurrenceSource(c) instanceof Collection<? extends Number> counts && N.hasCompactOccurrences(counts)) {
            return counts.isEmpty() ? OptionalInt.empty() : OptionalInt.of(N.sumInt(counts));
        }

        return sumInt(c, N.NUM_TO_INT_EXACT);
    }

    /**
     * Returns the sum of the integer values extracted from the elements in the provided iterable by {@code function}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalInt}.
     * Only the final total must fit in an {@code int}, even if an intermediate sum exceeds the {@code long} range.
     * Use {@link #sumIntToLong(Iterable, ToIntFunction)} if the total may exceed the {@code int} range.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "bb", "ccc");
     * OptionalInt sum = Iterables.sumInt(list, String::length);   // OptionalInt[6] (1 + 2 + 3)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param function the function to extract an integer value from each element.
     * @return an {@code OptionalInt} containing the sum if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalInt}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws ArithmeticException if the sum overflows an {@code int}.
     * @see #sumIntToLong(Iterable, ToIntFunction)
     * @see N#sumInt(Iterable, ToIntFunction)
     */
    public static <T> OptionalInt sumInt(final Iterable<? extends T> c, final ToIntFunction<? super T> function)
            throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(function, cs.function);

        if (c == null) {
            return OptionalInt.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return sumIntArrayList((ArrayList<? extends T>) c, function);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return sumIntList((List<? extends T>) c, function);
        }

        return sumIntIterable(c, function);
    }

    private static <T> OptionalInt sumIntArrayList(final ArrayList<? extends T> list, final ToIntFunction<? super T> function) {
        final int size = list.size();

        if (size == 0) {
            return OptionalInt.empty();
        }

        long sum = 0;

        for (int i = 0; i < size; i++) {
            sum += function.applyAsInt(list.get(i));
        }

        return OptionalInt.of(Numbers.toIntExact(sum));
    }

    private static <T> OptionalInt sumIntList(final List<? extends T> list, final ToIntFunction<? super T> function) {
        final int size = list.size();

        if (size == 0) {
            return OptionalInt.empty();
        }

        long sum = 0;

        for (int i = 0; i < size; i++) {
            sum += function.applyAsInt(list.get(i));
        }

        return OptionalInt.of(Numbers.toIntExact(sum));
    }

    private static <T> OptionalInt sumIntIterable(final Iterable<? extends T> c, final ToIntFunction<? super T> function) {
        if (isEmptyCollectionFast(c)) {
            return OptionalInt.empty();
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return OptionalInt.empty();
        }

        return OptionalInt.of(N.sumIntIterator(iter, function));
    }

    /**
     * Returns the sum of the integer values of the provided numbers as an {@code OptionalLong},
     * accumulating as a {@code long} to avoid {@code int} overflow. If the sum exceeds the {@code long} range, it wraps.
     * Each element is converted exactly: its value is truncated toward zero like {@link Number#intValue()} (so {@code 1.7}
     * becomes {@code 1}), but an element outside the {@code int} range, {@code NaN} or infinite throws
     * {@code ArithmeticException} instead of silently wrapping; a {@code null} element is treated as {@code 0}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalLong}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(Integer.MAX_VALUE, 1, 2);
     * OptionalLong sum = Iterables.sumIntToLong(numbers);   // OptionalLong[2147483650]
     * }</pre>
     *
     * @param c the iterable of elements to evaluate.
     * @return an {@code OptionalLong} containing the sum if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalLong}.
     * @throws ArithmeticException if an element is outside the {@code int} range, {@code NaN} or infinite.
     * @see N#sumIntToLong(Iterable)
     */
    public static OptionalLong sumIntToLong(final Iterable<? extends Number> c) throws ArithmeticException {
        if (N.occurrenceSource(c) instanceof Collection<? extends Number> counts && N.hasCompactOccurrences(counts)) {
            return counts.isEmpty() ? OptionalLong.empty() : OptionalLong.of(N.sumIntToLong(counts));
        }

        return sumIntToLong(c, N.NUM_TO_INT_EXACT);
    }

    /**
     * Returns the sum of the integer values extracted from the elements in the provided iterable by {@code function} as an {@code OptionalLong},
     * accumulating as a {@code long} to avoid {@code int} overflow. If the sum exceeds the {@code long} range, it wraps.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalLong}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "bb", "ccc");
     * OptionalLong sum = Iterables.sumIntToLong(list, String::length);   // OptionalLong[6]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param function the function to extract an integer value from each element.
     * @return an {@code OptionalLong} containing the sum if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalLong}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see N#sumIntToLong(Iterable, ToIntFunction)
     */
    public static <T> OptionalLong sumIntToLong(final Iterable<? extends T> c, final ToIntFunction<? super T> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        if (c == null) {
            return OptionalLong.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return sumIntToLongArrayList((ArrayList<? extends T>) c, function);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return sumIntToLongList((List<? extends T>) c, function);
        }

        return sumIntToLongIterable(c, function);
    }

    private static <T> OptionalLong sumIntToLongArrayList(final ArrayList<? extends T> list, final ToIntFunction<? super T> function) {
        final int size = list.size();

        if (size == 0) {
            return OptionalLong.empty();
        }

        long sum = 0;

        for (int i = 0; i < size; i++) {
            sum += function.applyAsInt(list.get(i));
        }

        return OptionalLong.of(sum);
    }

    private static <T> OptionalLong sumIntToLongList(final List<? extends T> list, final ToIntFunction<? super T> function) {
        final int size = list.size();

        if (size == 0) {
            return OptionalLong.empty();
        }

        long sum = 0;

        for (int i = 0; i < size; i++) {
            sum += function.applyAsInt(list.get(i));
        }

        return OptionalLong.of(sum);
    }

    private static <T> OptionalLong sumIntToLongIterable(final Iterable<? extends T> c, final ToIntFunction<? super T> function) {
        if (isEmptyCollectionFast(c)) {
            return OptionalLong.empty();
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return OptionalLong.empty();
        }

        long sum = 0;
        do {
            sum += function.applyAsInt(iter.next());
        } while (iter.hasNext());
        return OptionalLong.of(sum);
    }

    /**
     * Returns the sum of the long values of the provided numbers as an {@code OptionalLong}.
     * Each element's value is extracted via {@link Number#longValue()}; a {@code null} element is treated as {@code 0}.
     * Addition uses {@code long} arithmetic and <b>overflow wraps around silently</b> (unlike {@link #sumInt(Iterable)},
     * which throws): sum {@link java.math.BigInteger} values with {@link #sumBigInteger(Iterable)} when the total may
     * exceed the {@code long} range.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalLong}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Long> numbers = Arrays.asList(1L, 2L, 3L, 4L, 5L);
     * OptionalLong sum = Iterables.sumLong(numbers);   // OptionalLong[15]
     * }</pre>
     *
     * @param c the iterable of elements to evaluate.
     * @return an {@code OptionalLong} containing the sum if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalLong}.
     * @see N#sumLong(Iterable)
     */
    public static OptionalLong sumLong(final Iterable<? extends Number> c) {
        if (N.occurrenceSource(c) instanceof Collection<? extends Number> counts && N.hasCompactOccurrences(counts)) {
            return counts.isEmpty() ? OptionalLong.empty() : OptionalLong.of(N.sumLong(counts));
        }

        return sumLong(c, Fn.numToLong());
    }

    /**
     * Returns the sum of the long values extracted from the elements in the provided iterable by {@code function}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalLong}.
     * Addition uses {@code long} arithmetic and <b>overflow wraps around silently</b> (unlike
     * {@link #sumInt(Iterable, ToIntFunction)}, which throws): use {@link #sumBigInteger(Iterable, Function)} when the total
     * may exceed the {@code long} range.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "bb", "ccc");
     * OptionalLong sum = Iterables.sumLong(list, s -> (long) s.length());   // OptionalLong[6] (1 + 2 + 3)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param function the function to extract a {@code long} value from each element.
     * @return an {@code OptionalLong} containing the sum if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalLong}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see N#sumLong(Iterable, ToLongFunction)
     */
    public static <T> OptionalLong sumLong(final Iterable<? extends T> c, final ToLongFunction<? super T> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        if (c == null) {
            return OptionalLong.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return sumLongArrayList((ArrayList<? extends T>) c, function);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return sumLongList((List<? extends T>) c, function);
        }

        return sumLongIterable(c, function);
    }

    private static <T> OptionalLong sumLongArrayList(final ArrayList<? extends T> list, final ToLongFunction<? super T> function) {
        final int size = list.size();

        if (size == 0) {
            return OptionalLong.empty();
        }

        long sum = 0;

        for (int i = 0; i < size; i++) {
            sum += function.applyAsLong(list.get(i));
        }

        return OptionalLong.of(sum);
    }

    private static <T> OptionalLong sumLongList(final List<? extends T> list, final ToLongFunction<? super T> function) {
        final int size = list.size();

        if (size == 0) {
            return OptionalLong.empty();
        }

        long sum = 0;

        for (int i = 0; i < size; i++) {
            sum += function.applyAsLong(list.get(i));
        }

        return OptionalLong.of(sum);
    }

    private static <T> OptionalLong sumLongIterable(final Iterable<? extends T> c, final ToLongFunction<? super T> function) {
        if (isEmptyCollectionFast(c)) {
            return OptionalLong.empty();
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return OptionalLong.empty();
        }

        long sum = 0;
        do {
            sum += function.applyAsLong(iter.next());
        } while (iter.hasNext());
        return OptionalLong.of(sum);
    }

    /**
     * Returns the sum of the double values of the provided numbers as an {@code OptionalDouble}.
     * A {@code null} element is treated as {@code 0}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Note:</b> a {@link Float} element is converted through its shortest decimal representation, not by
     * {@link Float#doubleValue()} widening, so {@code 1.1f} contributes exactly {@code 1.1} rather than
     * {@code 1.100000023841858}. {@link #averageDouble(Iterable)} uses the same conversion.</p>
     *
     * <p>Summation is compensated (Kahan), so the result can differ in the last bits from a naive left-to-right
     * {@code +=} over the same values. This uses the same compensated accumulator as {@link N#sumDouble(Iterable)}, and
     * {@code averageDouble} compensates the same way; rounding means multiplying that average by the count need not
     * reproduce this sum. If a value is {@code NaN} or infinite, the non-finite values alone decide the result, because
     * finite values cannot change an infinite or {@code NaN} total: a {@code NaN}, or a mix of
     * {@link Double#POSITIVE_INFINITY} and {@link Double#NEGATIVE_INFINITY}, yields {@code NaN}, and
     * {@code (MAX_VALUE, MAX_VALUE, -Infinity)} yields {@code -Infinity} in any order. Signed zero is the
     * one IEEE 754 case the accumulator does not carry through: it starts from {@code +0.0} and {@code 0.0 + -0.0}
     * is {@code +0.0}, so a sum of nothing but {@code -0.0} returns {@code +0.0} rather than {@code -0.0}. That
     * matches {@link N#sumDouble(Iterable)} and {@link java.util.stream.DoubleStream#sum()}.</p>
     *
     * <p>Once a value or the running sum reaches {@code 2^960} in magnitude, well before it can overflow, the remaining
     * values are accumulated exactly and the total is rounded once, so the result is infinite only when the true total is outside the {@code double} range (or an
     * input is infinite or {@code NaN}): {@code Iterables.sumDouble(Arrays.asList(1e308, 1e308, -1e308, -1e308, 5.0))}
     * is {@code OptionalDouble[5.0]}, not {@code Infinity} - the same accumulator, and the same total, as
     * {@link N#sumDouble(Iterable)}.</p>
     *
     * <p>For {@link Collections#nCopies(int, Object)} and {@link Multiset}, repeated immutable
     * numbers can be accumulated together with the same rounding as separate additions.
     * Custom number types are still converted once per occurrence.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Double> numbers = Arrays.asList(1.0, 2.0, 3.0, 4.0, 5.0);
     * OptionalDouble sum = Iterables.sumDouble(numbers);   // OptionalDouble[15.0]
     * }</pre>
     *
     * @param c the iterable of elements to evaluate.
     * @return an {@code OptionalDouble} containing the sum if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws ArithmeticException if more than {@link Long#MAX_VALUE} values are accumulated.
     * @see N#sumDouble(Iterable)
     */
    public static OptionalDouble sumDouble(final Iterable<? extends Number> c) throws ArithmeticException {
        final KahanSummation total = N.compactDoubleTotal(c);
        if (total == null) {
            return sumDouble(c, Fn.numToDouble());
        }

        return total.count() == 0 ? OptionalDouble.empty() : OptionalDouble.of(total.sum());
    }

    /**
     * Returns the sum of the double values extracted from the elements in the provided iterable by {@code function}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p>Summation is compensated (Kahan), so the result can differ in the last bits from a naive left-to-right
     * {@code +=} over the same values. This uses the same compensated accumulator as {@link N#sumDouble(Iterable)}, and
     * {@code averageDouble} compensates the same way; rounding means multiplying that average by the count need not
     * reproduce this sum. If a value is {@code NaN} or infinite, the non-finite values alone decide the result, because
     * finite values cannot change an infinite or {@code NaN} total: a {@code NaN}, or a mix of
     * {@link Double#POSITIVE_INFINITY} and {@link Double#NEGATIVE_INFINITY}, yields {@code NaN}, and
     * {@code (MAX_VALUE, MAX_VALUE, -Infinity)} yields {@code -Infinity} in any order. Signed zero is the
     * one IEEE 754 case the accumulator does not carry through: it starts from {@code +0.0} and {@code 0.0 + -0.0}
     * is {@code +0.0}, so a sum of nothing but {@code -0.0} returns {@code +0.0} rather than {@code -0.0}. That
     * matches {@link N#sumDouble(Iterable)} and {@link java.util.stream.DoubleStream#sum()}.</p>
     *
     * <p>Once a value or the running sum reaches {@code 2^960} in magnitude, well before it can overflow, the remaining
     * values are accumulated exactly and the total is rounded once, so the result is infinite only when the true total is outside the {@code double} range (or an
     * input is infinite or {@code NaN}): {@code Iterables.sumDouble(Arrays.asList(1e308, 1e308, -1e308, -1e308, 5.0), Double::doubleValue)}
     * is {@code OptionalDouble[5.0]}, not {@code Infinity} - the same accumulator, and the same total, as
     * {@link N#sumDouble(Iterable, ToDoubleFunction)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "bb", "ccc");
     * OptionalDouble sum = Iterables.sumDouble(list, s -> (double) s.length());   // OptionalDouble[6.0]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param function the function to extract a double value from each element.
     * @return an {@code OptionalDouble} containing the sum if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws ArithmeticException if more than {@link Long#MAX_VALUE} values are accumulated.
     * @see N#sumDouble(Iterable, ToDoubleFunction)
     */
    public static <T> OptionalDouble sumDouble(final Iterable<? extends T> c, final ToDoubleFunction<? super T> function)
            throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(function, cs.function);

        if (c == null) {
            return OptionalDouble.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return sumDoubleArrayList((ArrayList<? extends T>) c, function);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return sumDoubleList((List<? extends T>) c, function);
        }

        return sumDoubleIterable(c, function);
    }

    private static <T> OptionalDouble sumDoubleArrayList(final ArrayList<? extends T> list, final ToDoubleFunction<? super T> function) {
        final int size = list.size();

        if (size == 0) {
            return OptionalDouble.empty();
        }

        double sum = 0d;
        double correction = 0d;

        for (int i = 0; i < size; i++) {
            final double value = function.applyAsDouble(list.get(i));
            final double next = sum + value;

            if ((Double.doubleToRawLongBits(value) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT
                    || (Double.doubleToRawLongBits(next) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT) {
                return finishCompensatedDoubleList(list, i + 1, size, i, sum, correction, value, function, false);
            }

            if (Math.abs(sum) >= Math.abs(value)) {
                correction -= (sum - next) + value;
            } else {
                correction -= (value - next) + sum;
            }

            sum = next;
        }

        return OptionalDouble.of(sum - correction);
    }

    private static <T> OptionalDouble sumDoubleList(final List<? extends T> list, final ToDoubleFunction<? super T> function) {
        final int size = list.size();

        if (size == 0) {
            return OptionalDouble.empty();
        }

        double sum = 0d;
        double correction = 0d;

        for (int i = 0; i < size; i++) {
            final double value = function.applyAsDouble(list.get(i));
            final double next = sum + value;

            if ((Double.doubleToRawLongBits(value) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT
                    || (Double.doubleToRawLongBits(next) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT) {
                return finishCompensatedDoubleList(list, i + 1, size, i, sum, correction, value, function, false);
            }

            if (Math.abs(sum) >= Math.abs(value)) {
                correction -= (sum - next) + value;
            } else {
                correction -= (value - next) + sum;
            }

            sum = next;
        }

        return OptionalDouble.of(sum - correction);
    }

    private static <T> OptionalDouble sumDoubleIterable(final Iterable<? extends T> c, final ToDoubleFunction<? super T> function) {
        if (isEmptyCollectionFast(c)) {
            return OptionalDouble.empty();
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return OptionalDouble.empty();
        }

        // Inline Neumaier compensated loop matching KahanSummation.add bit-for-bit without heap-allocating
        // KahanSummation on ordinary finite inputs; hands off to exact/non-finite accumulation only at 2^960 or non-finite.
        double sum = 0d;
        double correction = 0d;
        long count = 0;

        do {
            final double value = function.applyAsDouble(iter.next());
            final double next = sum + value;

            if ((Double.doubleToRawLongBits(value) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT
                    || (Double.doubleToRawLongBits(next) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT) {
                return finishCompensatedDoubleIterator(iter, Long.MAX_VALUE, count, sum, correction, value, function, false);
            }

            if (count == Long.MAX_VALUE) {
                throw new ArithmeticException("long overflow");
            }

            if (Math.abs(sum) >= Math.abs(value)) {
                correction -= (sum - next) + value;
            } else {
                correction -= (value - next) + sum;
            }

            sum = next;
            count++;
        } while (iter.hasNext());

        return OptionalDouble.of(sum - correction);
    }

    /**
     * Returns the sum of the BigInteger values in the provided iterable.
     * {@code null} elements are skipped (treated as zero), the same effective behavior as the {@code sumInt}/{@code sumLong}/{@code sumDouble} variants, which treat a {@code null} element as {@code 0}.
     * If the iterable is {@code null} or empty, it returns an empty {@code Optional<BigInteger>}.
     *
     * <p><b>Presence, and how it differs from {@code averageBigInteger}:</b> the result is present whenever the
     * source had at least one element. A {@code null} contributes the additive identity, so
     * {@code sumBigInteger} of a two-element all-{@code null} source is {@code Optional[0]} - a real sum of zero
     * over zero contributing values. {@code averageBigInteger} reports presence differently, on whether at least
     * one non-{@code null} value existed, because a divisor of {@code 0} has no answer; it returns
     * {@code Optional.empty()} for that same source. The two are answering different questions.</p>
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<BigInteger> numbers = Arrays.asList(BigInteger.valueOf(1), BigInteger.valueOf(2));
     * Optional<BigInteger> sum = Iterables.sumBigInteger(numbers);   // Optional[3]
     * }</pre>
     *
     * @param c the iterable of BigInteger elements to evaluate.
     * @return an {@code Optional<BigInteger>} containing the sum if the iterable is not {@code null} or empty, otherwise an empty {@code Optional}.
     * @throws ArithmeticException if the accumulated sum exceeds the magnitude supported by {@code BigInteger}.
     * @see N#sumBigInteger(Iterable)
     */
    public static Optional<BigInteger> sumBigInteger(final Iterable<? extends BigInteger> c) throws ArithmeticException {
        final N.BigTotal<BigInteger> total = N.compactIntegerTotal(c);
        return total == null ? sumBigInteger(c, Fn.identity()) : Optional.of(total.sum());
    }

    /**
     * Returns the sum of the BigInteger values extracted from the elements in the provided iterable by {@code function}.
     * Elements for which the extractor returns {@code null} are skipped (treated as zero).
     * If the iterable is {@code null} or empty, it returns an empty {@code Optional<BigInteger>}.
     *
     * <p><b>Presence, and how it differs from {@code averageBigInteger}:</b> the result is present whenever the
     * source had at least one element. A {@code null} extractor result contributes the additive identity, so
     * {@code sumBigInteger} of a two-element source whose extracted values are both {@code null} is {@code Optional[0]} - a real sum of zero
     * over zero contributing values. {@code averageBigInteger} reports presence differently, on whether at least
     * one non-{@code null} extracted value existed, because a divisor of {@code 0} has no answer; it returns
     * {@code Optional.empty()} for that same source. The two are answering different questions.</p>
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("1", "2", "3");
     * Optional<BigInteger> sum = Iterables.sumBigInteger(list, BigInteger::new);   // Optional[6]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param function the function to extract a BigInteger value from each element.
     * @return an {@code Optional<BigInteger>} containing the sum if the iterable is not {@code null} or empty, otherwise an empty {@code Optional}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws ArithmeticException if the accumulated sum exceeds the magnitude supported by {@code BigInteger}.
     * @see N#sumBigInteger(Iterable, Function)
     */
    public static <T> Optional<BigInteger> sumBigInteger(final Iterable<? extends T> c, final Function<? super T, BigInteger> function)
            throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(function, cs.function);

        if (c == null) {
            return Optional.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return sumBigIntegerArrayList((ArrayList<? extends T>) c, function);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return sumBigIntegerList((List<? extends T>) c, function);
        }

        return sumBigIntegerIterable(c, function);
    }

    private static <T> Optional<BigInteger> sumBigIntegerArrayList(final ArrayList<? extends T> list, final Function<? super T, BigInteger> function) {
        final int size = list.size();

        if (size == 0) {
            return Optional.empty();
        }

        final IntegerAccumulator total = new IntegerAccumulator();

        for (int i = 0; i < size; i++) {
            final BigInteger v = function.apply(list.get(i));

            if (v != null) {
                total.add(v);
            }
        }

        return Optional.of(total.sum());
    }

    private static <T> Optional<BigInteger> sumBigIntegerList(final List<? extends T> list, final Function<? super T, BigInteger> function) {
        final int size = list.size();

        if (size == 0) {
            return Optional.empty();
        }

        final IntegerAccumulator total = new IntegerAccumulator();

        for (int i = 0; i < size; i++) {
            final BigInteger v = function.apply(list.get(i));

            if (v != null) {
                total.add(v);
            }
        }

        return Optional.of(total.sum());
    }

    private static <T> Optional<BigInteger> sumBigIntegerIterable(final Iterable<? extends T> c, final Function<? super T, BigInteger> function) {
        if (isEmptyCollectionFast(c)) {
            return Optional.empty();
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return Optional.empty();
        }

        final IntegerAccumulator total = new IntegerAccumulator();

        do {
            final BigInteger v = function.apply(iter.next());

            if (v != null) {
                total.add(v);
            }
        } while (iter.hasNext());

        return Optional.of(total.sum());
    }

    /**
     * Returns the sum of the BigDecimal values in the provided iterable.
     * {@code null} elements are skipped (treated as zero), the same effective behavior as the {@code sumInt}/{@code sumLong}/{@code sumDouble} variants, which treat a {@code null} element as {@code 0}.
     * If the iterable is {@code null} or empty, it returns an empty {@code Optional<BigDecimal>}.
     *
     * <p><b>Presence, and how it differs from {@code averageBigDecimal}:</b> the result is present whenever the
     * source had at least one element. A {@code null} contributes the additive identity, so
     * {@code sumBigDecimal} of a two-element all-{@code null} source is {@code Optional[0]} - a real sum of zero
     * over zero contributing values. {@code averageBigDecimal} reports presence differently, on whether at least
     * one non-{@code null} value existed, because a divisor of {@code 0} has no answer; it returns
     * {@code Optional.empty()} for that same source. The two are answering different questions.</p>
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<BigDecimal> numbers = Arrays.asList(new BigDecimal("1.5"), new BigDecimal("2.5"));
     * Optional<BigDecimal> sum = Iterables.sumBigDecimal(numbers);   // Optional[4.0]
     * }</pre>
     *
     * @param c the iterable of BigDecimal elements to evaluate.
     * @return an {@code Optional<BigDecimal>} containing the sum if the iterable is not {@code null} or empty, otherwise an empty {@code Optional}.
     * @throws ArithmeticException if the sum or intermediate decimal value exceeds the supported magnitude or scale range.
     * @see N#sumBigDecimal(Iterable)
     */
    public static Optional<BigDecimal> sumBigDecimal(final Iterable<? extends BigDecimal> c) throws ArithmeticException {
        final N.BigTotal<BigDecimal> total = N.compactDecimalTotal(c);
        return total == null ? sumBigDecimal(c, Fn.identity()) : Optional.of(total.sum());
    }

    /**
     * Returns the sum of the BigDecimal values extracted from the elements in the provided iterable by {@code function}.
     * Elements for which the extractor returns {@code null} are skipped (treated as zero).
     * If the iterable is {@code null} or empty, it returns an empty {@code Optional<BigDecimal>}.
     *
     * <p><b>Presence, and how it differs from {@code averageBigDecimal}:</b> the result is present whenever the
     * source had at least one element. A {@code null} extractor result contributes the additive identity, so
     * {@code sumBigDecimal} of a two-element source whose extracted values are both {@code null} is {@code Optional[0]} - a real sum of zero
     * over zero contributing values. {@code averageBigDecimal} reports presence differently, on whether at least
     * one non-{@code null} extracted value existed, because a divisor of {@code 0} has no answer; it returns
     * {@code Optional.empty()} for that same source. The two are answering different questions.</p>
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("1.5", "2.5", "3.0");
     * Optional<BigDecimal> sum = Iterables.sumBigDecimal(list, BigDecimal::new);   // Optional[7.0]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param function the function to extract a BigDecimal value from each element.
     * @return an {@code Optional<BigDecimal>} containing the sum if the iterable is not {@code null} or empty, otherwise an empty {@code Optional}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws ArithmeticException if the sum or intermediate decimal value exceeds the supported magnitude or scale range.
     * @see N#sumBigDecimal(Iterable, Function)
     */
    public static <T> Optional<BigDecimal> sumBigDecimal(final Iterable<? extends T> c, final Function<? super T, BigDecimal> function)
            throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(function, cs.function);

        if (c == null) {
            return Optional.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return sumBigDecimalArrayList((ArrayList<? extends T>) c, function);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return sumBigDecimalList((List<? extends T>) c, function);
        }

        return sumBigDecimalIterable(c, function);
    }

    private static <T> Optional<BigDecimal> sumBigDecimalArrayList(final ArrayList<? extends T> list, final Function<? super T, BigDecimal> function) {
        final int size = list.size();

        if (size == 0) {
            return Optional.empty();
        }

        final N.DecimalAccumulator total = new N.DecimalAccumulator();

        for (int i = 0; i < size; i++) {
            final BigDecimal v = function.apply(list.get(i));

            if (v != null) {
                total.add(v);
            }
        }

        return Optional.of(total.sum());
    }

    private static <T> Optional<BigDecimal> sumBigDecimalList(final List<? extends T> list, final Function<? super T, BigDecimal> function) {
        final int size = list.size();

        if (size == 0) {
            return Optional.empty();
        }

        final N.DecimalAccumulator total = new N.DecimalAccumulator();

        for (int i = 0; i < size; i++) {
            final BigDecimal v = function.apply(list.get(i));

            if (v != null) {
                total.add(v);
            }
        }

        return Optional.of(total.sum());
    }

    private static <T> Optional<BigDecimal> sumBigDecimalIterable(final Iterable<? extends T> c, final Function<? super T, BigDecimal> function) {
        if (isEmptyCollectionFast(c)) {
            return Optional.empty();
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return Optional.empty();
        }

        final N.DecimalAccumulator total = new N.DecimalAccumulator();
        do {
            final BigDecimal v = function.apply(iter.next());
            if (v != null) {
                total.add(v);
            }
        } while (iter.hasNext());
        return Optional.of(total.sum());
    }

    /**
     * Returns the average of the specified {@code char} values as an {@code OptionalDouble}.
     * Each {@code char} contributes its numeric UTF-16 code unit value, so {@code 'A'} counts as {@code 65}.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterables.average('A', 'B', 'C');  // OptionalDouble[66.0] ((65 + 66 + 67) / 3)
     * Iterables.average('a');            // OptionalDouble[97.0]
     *
     * // Edge cases
     * Iterables.average(new char[0]);    // OptionalDouble.empty()
     * Iterables.average((char[]) null);  // OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Note:</b> unlike {@link N#average(char...)}, which returns {@code 0d} for a {@code null} or
     * empty array, this method reports "no elements" as an empty {@code OptionalDouble} so that an absent
     * average is distinguishable from a genuine average of zero.</p>
     *
     * <p><b>Note:</b> the seven primitive overloads make a bare {@code Iterables.average()} or
     * {@code Iterables.average(null)} ambiguous; pass a typed empty array or a typed {@code null}
     * (for example {@code average(new char[0])} or {@code average((char[]) null)}) when the element
     * type is not implied by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array or varargs of char values to average; may be {@code null} or empty.
     * @return an {@code OptionalDouble} containing the average if the array is not {@code null} or empty,
     *         otherwise an empty {@code OptionalDouble}.
     * @see N#average(char...)
     * @see #averageInt(Number[])
     * @see #averageLong(Number[])
     * @see #averageDouble(Number[])
     */
    public static OptionalDouble average(final char... a) {
        return a == null || a.length == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.average(a));
    }

    /**
     * Returns the average of the specified {@code byte} values as an {@code OptionalDouble}.
     * The values are summed exactly, so the result cannot overflow regardless of the array length.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterables.average(new byte[] { 1, 2, 3 });     // OptionalDouble[2.0]
     * Iterables.average(new byte[] { -1, -2, -3 });  // OptionalDouble[-2.0]
     *
     * // Edge cases
     * Iterables.average(new byte[0]);    // OptionalDouble.empty()
     * Iterables.average((byte[]) null);  // OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Note:</b> unlike {@link N#average(byte...)}, which returns {@code 0d} for a {@code null} or
     * empty array, this method reports "no elements" as an empty {@code OptionalDouble} so that an absent
     * average is distinguishable from a genuine average of zero.</p>
     *
     * <p><b>Note:</b> the seven primitive overloads make a bare {@code Iterables.average()} or
     * {@code Iterables.average(null)} ambiguous; pass a typed empty array or a typed {@code null}
     * (for example {@code average(new byte[0])} or {@code average((byte[]) null)}) when the element
     * type is not implied by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array or varargs of byte values to average; may be {@code null} or empty.
     * @return an {@code OptionalDouble} containing the average if the array is not {@code null} or empty,
     *         otherwise an empty {@code OptionalDouble}.
     * @see N#average(byte...)
     * @see #averageInt(Number[])
     * @see #averageLong(Number[])
     * @see #averageDouble(Number[])
     */
    public static OptionalDouble average(final byte... a) {
        return a == null || a.length == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.average(a));
    }

    /**
     * Returns the average of the specified {@code short} values as an {@code OptionalDouble}.
     * The values are summed exactly, so the result cannot overflow regardless of the array length.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterables.average(new short[] { 10, 20, 30 });   // OptionalDouble[20.0]
     *
     * // Edge cases
     * Iterables.average(new short[0]);    // OptionalDouble.empty()
     * Iterables.average((short[]) null);  // OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Note:</b> unlike {@link N#average(short...)}, which returns {@code 0d} for a {@code null} or
     * empty array, this method reports "no elements" as an empty {@code OptionalDouble} so that an absent
     * average is distinguishable from a genuine average of zero.</p>
     *
     * <p><b>Note:</b> the seven primitive overloads make a bare {@code Iterables.average()} or
     * {@code Iterables.average(null)} ambiguous; pass a typed empty array or a typed {@code null}
     * (for example {@code average(new short[0])} or {@code average((short[]) null)}) when the element
     * type is not implied by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array or varargs of short values to average; may be {@code null} or empty.
     * @return an {@code OptionalDouble} containing the average if the array is not {@code null} or empty,
     *         otherwise an empty {@code OptionalDouble}.
     * @see N#average(short...)
     * @see #averageInt(Number[])
     * @see #averageLong(Number[])
     * @see #averageDouble(Number[])
     */
    public static OptionalDouble average(final short... a) {
        return a == null || a.length == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.average(a));
    }

    /**
     * Returns the average of the specified {@code int} values as an {@code OptionalDouble}.
     * No intermediate sum overflows, whatever the magnitudes involved: the average of two {@code Integer.MAX_VALUE} elements is {@code Integer.MAX_VALUE}, not a wrapped negative value.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterables.average(1, 2, 3, 4);                            // OptionalDouble[2.5]
     * Iterables.average(Integer.MAX_VALUE, Integer.MAX_VALUE);  // OptionalDouble[2.147483647E9] (no overflow)
     *
     * // Edge cases
     * Iterables.average(new int[0]);    // OptionalDouble.empty()
     * Iterables.average((int[]) null);  // OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Note:</b> unlike {@link N#average(int...)}, which returns {@code 0d} for a {@code null} or
     * empty array, this method reports "no elements" as an empty {@code OptionalDouble} so that an absent
     * average is distinguishable from a genuine average of zero.</p>
     *
     * <p><b>Note:</b> the seven primitive overloads make a bare {@code Iterables.average()} or
     * {@code Iterables.average(null)} ambiguous; pass a typed empty array or a typed {@code null}
     * (for example {@code average(new int[0])} or {@code average((int[]) null)}) when the element
     * type is not implied by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array or varargs of int values to average; may be {@code null} or empty.
     * @return an {@code OptionalDouble} containing the average if the array is not {@code null} or empty,
     *         otherwise an empty {@code OptionalDouble}.
     * @see N#average(int...)
     * @see #averageInt(Number[])
     * @see #averageLong(Number[])
     * @see #averageDouble(Number[])
     */
    public static OptionalDouble average(final int... a) {
        return a == null || a.length == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.average(a));
    }

    /**
     * Returns the average of the specified {@code long} values as an {@code OptionalDouble}.
     * Accumulates the sum exactly and rounds the quotient once to the nearest {@code double}, with ties to even.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterables.average(1L, 2L, 3L);                      // OptionalDouble[2.0]
     * Iterables.average(Long.MAX_VALUE, Long.MAX_VALUE);  // OptionalDouble[9.223372036854776E18] (no overflow)
     *
     * // Edge cases
     * Iterables.average(new long[0]);    // OptionalDouble.empty()
     * Iterables.average((long[]) null);  // OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Note:</b> unlike {@link N#average(long...)}, which returns {@code 0d} for a {@code null} or
     * empty array, this method reports "no elements" as an empty {@code OptionalDouble} so that an absent
     * average is distinguishable from a genuine average of zero.</p>
     *
     * <p><b>Note:</b> the seven primitive overloads make a bare {@code Iterables.average()} or
     * {@code Iterables.average(null)} ambiguous; pass a typed empty array or a typed {@code null}
     * (for example {@code average(new long[0])} or {@code average((long[]) null)}) when the element
     * type is not implied by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array or varargs of long values to average; may be {@code null} or empty.
     * @return an {@code OptionalDouble} containing the average if the array is not {@code null} or empty,
     *         otherwise an empty {@code OptionalDouble}.
     * @see N#average(long...)
     * @see #averageInt(Number[])
     * @see #averageLong(Number[])
     * @see #averageDouble(Number[])
     */
    public static OptionalDouble average(final long... a) {
        return a == null || a.length == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.average(a));
    }

    /**
     * Returns the average of the specified {@code float} values as an {@code OptionalDouble}.
     * Summation is compensated (Kahan) for accuracy, and each {@code float} is widened to {@code double} before it is added, so the result reflects the widened binary values rather than the decimal literals they were written as. A {@code NaN} or infinite element propagates per IEEE 754.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterables.average(1.5f, 2.5f);        // OptionalDouble[2.0]
     * Iterables.average(0.1f, 0.2f, 0.3f);  // OptionalDouble[0.2000000054637591] (float widening)
     *
     * // Edge cases
     * Iterables.average(1.0f, Float.NaN);  // OptionalDouble[NaN]
     * Iterables.average(new float[0]);     // OptionalDouble.empty()
     * Iterables.average((float[]) null);   // OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Note:</b> unlike {@link N#average(float...)}, which returns {@code 0d} for a {@code null} or
     * empty array, this method reports "no elements" as an empty {@code OptionalDouble} so that an absent
     * average is distinguishable from a genuine average of zero.</p>
     *
     * <p><b>Note:</b> the seven primitive overloads make a bare {@code Iterables.average()} or
     * {@code Iterables.average(null)} ambiguous; pass a typed empty array or a typed {@code null}
     * (for example {@code average(new float[0])} or {@code average((float[]) null)}) when the element
     * type is not implied by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array or varargs of float values to average; may be {@code null} or empty.
     * @return an {@code OptionalDouble} containing the average if the array is not {@code null} or empty,
     *         otherwise an empty {@code OptionalDouble}.
     * @see N#average(float...)
     * @see #averageInt(Number[])
     * @see #averageLong(Number[])
     * @see #averageDouble(Number[])
     */
    public static OptionalDouble average(final float... a) {
        return a == null || a.length == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.average(a));
    }

    /**
     * Returns the average of the specified {@code double} values as an {@code OptionalDouble}.
     * Summation is compensated (Kahan) for accuracy. If a sum of finite values would overflow, an overflow-safe fallback still reports a representable average rather than infinity; if any element is {@code NaN} or infinite, the non-finite elements alone decide the result.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterables.average(1.5, 2.5, 3.0);                       // OptionalDouble[2.3333333333333335]
     * Iterables.average(Double.MAX_VALUE, Double.MAX_VALUE);  // OptionalDouble[1.7976931348623157E308] (not Infinity)
     *
     * // Edge cases
     * Iterables.average(1.0, Double.NaN);  // OptionalDouble[NaN]
     * Iterables.average(new double[0]);    // OptionalDouble.empty()
     * Iterables.average((double[]) null);  // OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Note:</b> unlike {@link N#average(double...)}, which returns {@code 0d} for a {@code null} or
     * empty array, this method reports "no elements" as an empty {@code OptionalDouble} so that an absent
     * average is distinguishable from a genuine average of zero.</p>
     *
     * <p><b>Note:</b> the seven primitive overloads make a bare {@code Iterables.average()} or
     * {@code Iterables.average(null)} ambiguous; pass a typed empty array or a typed {@code null}
     * (for example {@code average(new double[0])} or {@code average((double[]) null)}) when the element
     * type is not implied by the arguments. This matches {@link N}'s overload set.</p>
     *
     * @param a the array or varargs of double values to average; may be {@code null} or empty.
     * @return an {@code OptionalDouble} containing the average if the array is not {@code null} or empty,
     *         otherwise an empty {@code OptionalDouble}.
     * @see N#average(double...)
     * @see #averageInt(Number[])
     * @see #averageLong(Number[])
     * @see #averageDouble(Number[])
     * @see Numbers#mean(double...)
     */
    public static OptionalDouble average(final double... a) {
        return a == null || a.length == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.average(a));
    }

    /**
     * Returns the average of the integer values of the provided numbers as an {@code OptionalDouble}.
     * Each element is converted exactly: its value is truncated toward zero like {@link Number#intValue()} (so {@code 1.7}
     * becomes {@code 1}), but an element outside the {@code int} range, {@code NaN} or infinite throws
     * {@code ArithmeticException} instead of silently wrapping; a {@code null} element is treated as {@code 0}.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] array = {1, 2, 3, 4, 5};
     * OptionalDouble avg = Iterables.averageInt(array);   // OptionalDouble[3.0]
     * }</pre>
     *
     * @param <T> the type of the elements in the array, which must extend {@code Number}.
     * @param a the array of elements to evaluate.
     * @return an {@code OptionalDouble} containing the average if the array is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws ArithmeticException if an element is outside the {@code int} range, {@code NaN} or infinite.
     * @see N#averageInt(Number[])
     */
    public static <T extends Number> OptionalDouble averageInt(final T[] a) throws ArithmeticException {
        return averageInt(a, N.NUM_TO_INT_EXACT);
    }

    /**
     * Returns the average of the integer values of the provided numbers in the specified range as an {@code OptionalDouble}.
     * Each element is converted exactly: its value is truncated toward zero like {@link Number#intValue()} (so {@code 1.7}
     * becomes {@code 1}), but an element outside the {@code int} range, {@code NaN} or infinite throws
     * {@code ArithmeticException} instead of silently wrapping.
     * A {@code null} element is treated as {@code 0} and counted toward the average.
     * If the specified range is empty ({@code fromIndex == toIndex}), it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] array = {10, 20, 30, 40};
     * Iterables.averageInt(array, 1, 3);  // OptionalDouble[25.0] (average of 20, 30)
     * Iterables.averageInt(array, 0, 4);  // OptionalDouble[25.0] (average of all)
     * Iterables.averageInt(array, 2, 2);  // OptionalDouble.empty() (empty range)
     * Iterables.averageInt(array, 0, 5);  // throws IndexOutOfBoundsException (toIndex > length)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param fromIndex the start index of the range, inclusive.
     * @param toIndex the end index of the range, exclusive.
     * @return the average of the integer values of the provided numbers in the specified range as an {@code OptionalDouble} if the range is not empty, otherwise an empty {@code OptionalDouble}.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex}
     *         exceeds the array length (zero for a null array).
     * @throws ArithmeticException if an element is outside the {@code int} range, {@code NaN} or infinite.
     * @see N#averageInt(Number[], int, int)
     */
    public static <T extends Number> OptionalDouble averageInt(final T[] a, final int fromIndex, final int toIndex)
            throws IndexOutOfBoundsException, ArithmeticException {
        return averageInt(a, fromIndex, toIndex, N.NUM_TO_INT_EXACT);
    }

    /**
     * Returns the average of the integer values extracted from the elements in the provided array by {@code function} as an {@code OptionalDouble}.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] words = {"a", "bb", "ccc", "dddd"};
     * OptionalDouble avg = Iterables.averageInt(words, String::length);
     * // Returns OptionalDouble[2.5] (average of 1, 2, 3, 4)
     * }</pre>
     *
     * @param <T> the type of the elements in the array.
     * @param a the array of elements to evaluate.
     * @param function the function to extract an integer value from each element.
     * @return the average of the integer values if the array is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see N#averageInt(Object[], ToIntFunction)
     */
    public static <T> OptionalDouble averageInt(final T[] a, final ToIntFunction<? super T> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        if (N.isEmpty(a)) {
            return OptionalDouble.empty();
        }

        return averageInt(a, 0, a.length, function);
    }

    /**
     * Returns the average of the integer values extracted from the elements in the specified range by {@code function} as an {@code OptionalDouble}.
     * If the specified range is empty ({@code fromIndex == toIndex}), it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] words = {"a", "bb", "ccc", "dddd", "eeeee"};
     * OptionalDouble avg = Iterables.averageInt(words, 1, 4, String::length);
     * // Returns OptionalDouble[3.0] (average of 2, 3, 4)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param fromIndex the start index of the range, inclusive.
     * @param toIndex the end index of the range, exclusive.
     * @param function the function to extract an integer value from each element.
     * @return the average of the extracted integer values in the specified range as an {@code OptionalDouble} if the range is not empty, otherwise an empty {@code OptionalDouble}.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex} exceeds the input size (zero for a null input).
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see N#averageInt(Object[], int, int, ToIntFunction)
     */
    public static <T> OptionalDouble averageInt(final T[] a, final int fromIndex, final int toIndex, final ToIntFunction<? super T> function)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(a));
        N.checkArgNotNull(function, cs.function);

        if (fromIndex == toIndex) {
            return OptionalDouble.empty();
        }

        return OptionalDouble.of(N.averageInt(a, fromIndex, toIndex, function));
    }

    /**
     * Returns the average of the integer values of the provided numbers in the specified range as an {@code OptionalDouble}.
     * Each element is converted exactly: its value is truncated toward zero like {@link Number#intValue()} (so {@code 1.7}
     * becomes {@code 1}), but an element outside the {@code int} range, {@code NaN} or infinite throws
     * {@code ArithmeticException} instead of silently wrapping; a {@code null} element is treated as {@code 0}.
     * If the specified range is empty ({@code fromIndex == toIndex}), it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list = Arrays.asList(10, 20, 30, 40);
     * Iterables.averageInt(list, 1, 3);  // OptionalDouble[25.0] (average of 20, 30)
     * Iterables.averageInt(list, 0, 4);  // OptionalDouble[25.0] (average of all)
     * Iterables.averageInt(list, 2, 2);  // OptionalDouble.empty() (empty range)
     * Iterables.averageInt(list, 0, 5);  // throws IndexOutOfBoundsException (toIndex > size)
     * }</pre>
     *
     * @param c the collection of elements to evaluate.
     * @param fromIndex the start index of the range, inclusive.
     * @param toIndex the end index of the range, exclusive.
     * @return an {@code OptionalDouble} containing the average if the range is not empty, otherwise an empty {@code OptionalDouble}.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex}
     *         exceeds the collection size (zero for a null collection).
     * @throws ArithmeticException if an element is outside the {@code int} range, {@code NaN} or infinite.
     * @see N#averageInt(Collection, int, int)
     */
    public static OptionalDouble averageInt(final Collection<? extends Number> c, final int fromIndex, final int toIndex)
            throws IndexOutOfBoundsException, ArithmeticException {
        final Collection<? extends Number> source = N.occurrenceSource(c);
        if (N.hasCompactOccurrences(source)) {
            final double average = N.averageInt(source, fromIndex, toIndex);
            return fromIndex == toIndex ? OptionalDouble.empty() : OptionalDouble.of(average);
        }

        return averageInt(c, fromIndex, toIndex, N.NUM_TO_INT_EXACT);
    }

    /**
     * Returns the average of the integer values extracted from the elements in the specified range by {@code function} as an {@code OptionalDouble}.
     * If the specified range is empty ({@code fromIndex == toIndex}), it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> words = Arrays.asList("a", "bb", "ccc", "dddd", "eeeee");
     * OptionalDouble avg = Iterables.averageInt(words, 1, 4, String::length);
     * // Returns OptionalDouble[3.0] (average of 2, 3, 4)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the collection of elements to evaluate.
     * @param fromIndex the start index of the range, inclusive.
     * @param toIndex the end index of the range, exclusive.
     * @param function the function to extract an integer value from each element.
     * @return the average of the extracted integer values in the specified range as an {@code OptionalDouble} if the range is not empty, otherwise an empty {@code OptionalDouble}.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex} exceeds the input size (zero for a null input).
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see N#averageInt(Collection, int, int, ToIntFunction)
     */
    public static <T> OptionalDouble averageInt(final Collection<? extends T> c, final int fromIndex, final int toIndex,
            final ToIntFunction<? super T> function) throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromIndex, toIndex, N.size(c));
        N.checkArgNotNull(function, cs.function);

        if (fromIndex == toIndex) {
            return OptionalDouble.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return averageIntArrayListRange((ArrayList<? extends T>) c, fromIndex, toIndex, function);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return averageIntListRange((List<? extends T>) c, fromIndex, toIndex, function);
        }

        return averageIntCollectionRange(c, fromIndex, toIndex, function);
    }

    private static <T> OptionalDouble averageIntArrayListRange(final ArrayList<? extends T> list, final int fromIndex, final int toIndex,
            final ToIntFunction<? super T> function) {
        // The range bounds limit this sum to at most Integer.MAX_VALUE int values, which fit in a long.
        long sum = 0;

        for (int i = fromIndex; i < toIndex; i++) {
            sum += function.applyAsInt(list.get(i));
        }

        return OptionalDouble.of((double) sum / (toIndex - fromIndex));
    }

    private static <T> OptionalDouble averageIntListRange(final List<? extends T> list, final int fromIndex, final int toIndex,
            final ToIntFunction<? super T> function) {
        long sum = 0;

        for (int i = fromIndex; i < toIndex; i++) {
            sum += function.applyAsInt(list.get(i));
        }

        return OptionalDouble.of((double) sum / (toIndex - fromIndex));
    }

    private static <T> OptionalDouble averageIntCollectionRange(final Collection<? extends T> c, final int fromIndex, final int toIndex,
            final ToIntFunction<? super T> function) {
        final Iterator<? extends T> iter = InternalUtil.iteratorFrom(c, fromIndex);
        long sum = 0;
        int count = 0;

        for (int idx = fromIndex; idx < toIndex && iter.hasNext(); idx++) {
            sum += function.applyAsInt(iter.next());
            count++;
        }

        return count == 0 ? OptionalDouble.empty() : OptionalDouble.of((double) sum / count);
    }

    /**
     * Returns the average of the integer values of the provided numbers as an {@code OptionalDouble}.
     * Each element is converted exactly: its value is truncated toward zero like {@link Number#intValue()} (so {@code 1.7}
     * becomes {@code 1}), but an element outside the {@code int} range, {@code NaN} or infinite throws
     * {@code ArithmeticException} instead of silently wrapping.
     * A {@code null} element is treated as {@code 0} and counted toward the average (unlike the
     * {@code averageBigInteger}/{@code averageBigDecimal} variants, which skip {@code null} values).
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(1, 2, 3, 4, 5);
     * OptionalDouble avg = Iterables.averageInt(numbers);   // OptionalDouble[3.0]
     *
     * List<Double> decimals = Arrays.asList(1.7, 2.3, 3.9);
     * OptionalDouble avg2 = Iterables.averageInt(decimals);   // OptionalDouble[2.0] (truncates to int)
     *
     * List<Integer> empty = Arrays.asList();
     * OptionalDouble avg3 = Iterables.averageInt(empty);   // OptionalDouble.empty()
     * }</pre>
     *
     * @param c the iterable of elements to evaluate.
     * @return an {@code OptionalDouble} containing the average if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws ArithmeticException if an element is outside the {@code int} range, {@code NaN} or infinite.
     * @see N#averageInt(Iterable)
     */
    public static OptionalDouble averageInt(final Iterable<? extends Number> c) throws ArithmeticException {
        if (N.occurrenceSource(c) instanceof Collection<? extends Number> counts && N.hasCompactOccurrences(counts)) {
            return counts.isEmpty() ? OptionalDouble.empty() : OptionalDouble.of(N.averageInt(counts));
        }

        return averageInt(c, N.NUM_TO_INT_EXACT);
    }

    /**
     * Returns the average of the integer values extracted from the elements in the provided iterable by {@code function} as an {@code OptionalDouble}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> words = Arrays.asList("a", "bb", "ccc", "dddd");
     * OptionalDouble avgLength = Iterables.averageInt(words, String::length);   // OptionalDouble[2.5] (avg of 1,2,3,4)
     *
     * List<String> empty = new ArrayList<>();
     * Iterables.averageInt(empty, String::length);                             // OptionalDouble.empty()
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param function the function to extract an integer value from each element.
     * @return an {@code OptionalDouble} containing the average if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see N#averageInt(Iterable, ToIntFunction)
     */
    public static <T> OptionalDouble averageInt(final Iterable<? extends T> c, final ToIntFunction<? super T> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        if (c == null) {
            return OptionalDouble.empty();
        }

        if (c.getClass() == ArrayList.class) {
            final ArrayList<? extends T> list = (ArrayList<? extends T>) c;
            final int size = list.size();
            return size == 0 ? OptionalDouble.empty() : averageIntArrayListRange(list, 0, size, function);
        }

        if (InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
            final int size = list.size();
            return size == 0 ? OptionalDouble.empty() : averageIntListRange(list, 0, size, function);
        }

        return averageIntIterable(c, function);
    }

    private static <T> OptionalDouble averageIntIterable(final Iterable<? extends T> c, final ToIntFunction<? super T> function) {
        if (isEmptyCollectionFast(c)) {
            return OptionalDouble.empty();
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return OptionalDouble.empty();
        }

        // Iterate the same iterator we already advanced; calling c.iterator() again breaks
        // single-use iterables (e.g., stream::iterator). Up to 2^32 int values fit in a signed long without overflow.
        long sum = 0;
        long count = 0;

        do {
            if (count == N.MAX_SAFE_INT_SUM_COUNT) {
                return OptionalDouble.of(averageIntOverflowIterator(iter, sum, count, function));
            }

            sum += function.applyAsInt(iter.next());
            count++;
        } while (iter.hasNext());

        return OptionalDouble.of((double) sum / count);
    }

    /**
     * Returns the average of the long values of the provided numbers as an {@code OptionalDouble}.
     * Each element is converted exactly: its value is truncated toward zero like {@link Number#longValue()} (so {@code 1.7}
     * becomes {@code 1}), but an element outside the {@code long} range (a large {@code BigInteger}/{@code BigDecimal}, say),
     * {@code NaN} or infinite throws {@code ArithmeticException} instead of silently wrapping.
     * A {@code null} element is treated as {@code 0} and counted toward the average.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Long[] array = {1L, 2L, 3L, 4L, 5L};
     * Iterables.averageLong(array);          // OptionalDouble[3.0]
     * Iterables.averageLong(new Long[0]);    // OptionalDouble.empty()
     * Iterables.averageLong((Long[]) null);  // OptionalDouble.empty()
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @return an {@code OptionalDouble} containing the average if the array is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws ArithmeticException if an element is outside the {@code long} range, {@code NaN} or infinite.
     * @see N#averageLong(Number[])
     */
    public static <T extends Number> OptionalDouble averageLong(final T[] a) throws ArithmeticException {
        return averageLong(a, N.NUM_TO_LONG_EXACT);
    }

    /**
     * Returns the average of the long values of the provided numbers in the specified range as an {@code OptionalDouble}.
     * Each element is converted exactly: its value is truncated toward zero like {@link Number#longValue()} (so {@code 1.7}
     * becomes {@code 1}), but an element outside the {@code long} range (a large {@code BigInteger}/{@code BigDecimal}, say),
     * {@code NaN} or infinite throws {@code ArithmeticException} instead of silently wrapping.
     * A {@code null} element is treated as {@code 0} and counted toward the average.
     * If the specified range is empty ({@code fromIndex == toIndex}), it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Long[] array = {10L, 20L, 30L, 40L};
     * Iterables.averageLong(array, 1, 3);  // OptionalDouble[25.0] (average of 20, 30)
     * Iterables.averageLong(array, 2, 2);  // OptionalDouble.empty() (empty range)
     * Iterables.averageLong(array, 0, 5);  // throws IndexOutOfBoundsException (toIndex > length)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param fromIndex the start index of the range, inclusive.
     * @param toIndex the end index of the range, exclusive.
     * @return the average of the long values of the provided numbers in the specified range as an {@code OptionalDouble} if the range is not empty, otherwise an empty {@code OptionalDouble}.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex}
     *         exceeds the array length (zero for a null array).
     * @throws ArithmeticException if an element is outside the {@code long} range, {@code NaN} or infinite.
     * @see N#averageLong(Number[], int, int)
     */
    public static <T extends Number> OptionalDouble averageLong(final T[] a, final int fromIndex, final int toIndex)
            throws IndexOutOfBoundsException, ArithmeticException {
        return averageLong(a, fromIndex, toIndex, N.NUM_TO_LONG_EXACT);
    }

    /**
     * Returns the average of the long values extracted from the elements in the provided array by {@code function} as an {@code OptionalDouble}.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] words = {"a", "bb", "ccc", "dddd"};
     * Iterables.averageLong(words, s -> (long) s.length());          // OptionalDouble[2.5] (avg of 1,2,3,4)
     * Iterables.averageLong(new String[0], s -> (long) s.length());  // OptionalDouble.empty()
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param function the function to extract a {@code long} value from each element.
     * @return an {@code OptionalDouble} containing the average if the array is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see N#averageLong(Object[], ToLongFunction)
     */
    public static <T> OptionalDouble averageLong(final T[] a, final ToLongFunction<? super T> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        if (N.isEmpty(a)) {
            return OptionalDouble.empty();
        }

        return averageLong(a, 0, a.length, function);
    }

    /**
     * Returns the average of the long values extracted from the elements in the specified range by {@code function} as an {@code OptionalDouble}.
     * If the specified range is empty ({@code fromIndex == toIndex}), it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] words = {"a", "bb", "ccc", "dddd", "eeeee"};
     * Iterables.averageLong(words, 1, 4, s -> (long) s.length());  // OptionalDouble[3.0] (avg of 2,3,4)
     * Iterables.averageLong(words, 2, 2, s -> (long) s.length());  // OptionalDouble.empty() (empty range)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param fromIndex the start index of the range, inclusive.
     * @param toIndex the end index of the range, exclusive.
     * @param function the function to extract a long value from each element.
     * @return the average of the extracted long values in the specified range as an {@code OptionalDouble} if the range is not empty, otherwise an empty {@code OptionalDouble}.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex} exceeds the input size (zero for a null input).
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see N#averageLong(Object[], int, int, ToLongFunction)
     */
    public static <T> OptionalDouble averageLong(final T[] a, final int fromIndex, final int toIndex, final ToLongFunction<? super T> function)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(a));
        N.checkArgNotNull(function, cs.function);

        if (fromIndex == toIndex) {
            return OptionalDouble.empty();
        }

        long sum = 0;

        for (int i = fromIndex; i < toIndex; i++) {
            final long v = function.applyAsLong(a[i]);
            final long next = sum + v;

            if (N.LongAverageAccumulator.overflows(sum, v, next)) {
                return OptionalDouble.of(averageLongOverflowArray(a, i + 1, toIndex, (i - fromIndex) + 1L, next, v >> 63, function));
            }

            sum = next;
        }

        return OptionalDouble.of(N.LongAverageAccumulator.divide(sum, toIndex - fromIndex));
    }

    /**
     * Returns the average of the long values of the provided numbers in the specified range as an {@code OptionalDouble}.
     * Each element is converted exactly: its value is truncated toward zero like {@link Number#longValue()} (so {@code 1.7}
     * becomes {@code 1}), but an element outside the {@code long} range (a large {@code BigInteger}/{@code BigDecimal}, say),
     * {@code NaN} or infinite throws {@code ArithmeticException} instead of silently wrapping.
     * A {@code null} element is treated as {@code 0} and counted toward the average.
     * If the specified range is empty ({@code fromIndex == toIndex}), it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Long> list = Arrays.asList(10L, 20L, 30L, 40L);
     * Iterables.averageLong(list, 1, 3);  // OptionalDouble[25.0] (average of 20, 30)
     * Iterables.averageLong(list, 2, 2);  // OptionalDouble.empty() (empty range)
     * Iterables.averageLong(list, 0, 5);  // throws IndexOutOfBoundsException (toIndex > size)
     * }</pre>
     *
     * @param c the collection of elements to evaluate.
     * @param fromIndex the start index of the range, inclusive.
     * @param toIndex the end index of the range, exclusive.
     * @return the average of the long values of the provided numbers in the specified range as an {@code OptionalDouble} if the range is not empty, otherwise an empty {@code OptionalDouble}.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex}
     *         exceeds the collection size (zero for a null collection).
     * @throws ArithmeticException if an element is outside the {@code long} range, {@code NaN} or infinite.
     * @see N#averageLong(Collection, int, int)
     */
    public static OptionalDouble averageLong(final Collection<? extends Number> c, final int fromIndex, final int toIndex)
            throws IndexOutOfBoundsException, ArithmeticException {
        final Collection<? extends Number> source = N.occurrenceSource(c);
        if (N.hasCompactOccurrences(source)) {
            final double average = N.averageLong(source, fromIndex, toIndex);
            return fromIndex == toIndex ? OptionalDouble.empty() : OptionalDouble.of(average);
        }

        return averageLong(c, fromIndex, toIndex, N.NUM_TO_LONG_EXACT);
    }

    /**
     * Returns the average of the long values extracted from the elements in the specified range by {@code function} as an {@code OptionalDouble}.
     * If the specified range is empty ({@code fromIndex == toIndex}), it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> words = Arrays.asList("a", "bb", "ccc", "dddd", "eeeee");
     * Iterables.averageLong(words, 1, 4, s -> (long) s.length());  // OptionalDouble[3.0] (avg of 2,3,4)
     * Iterables.averageLong(words, 2, 2, s -> (long) s.length());  // OptionalDouble.empty() (empty range)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the collection of elements to evaluate.
     * @param fromIndex the start index of the range, inclusive.
     * @param toIndex the end index of the range, exclusive.
     * @param function the function to extract a long value from each element.
     * @return the average of the extracted long values in the specified range as an {@code OptionalDouble} if the range is not empty, otherwise an empty {@code OptionalDouble}.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex} exceeds the input size (zero for a null input).
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see N#averageLong(Collection, int, int, ToLongFunction)
     */
    public static <T> OptionalDouble averageLong(final Collection<? extends T> c, final int fromIndex, final int toIndex,
            final ToLongFunction<? super T> function) throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromIndex, toIndex, N.size(c));
        N.checkArgNotNull(function, cs.function);

        if (fromIndex == toIndex) {
            return OptionalDouble.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return averageLongArrayListRange((ArrayList<? extends T>) c, fromIndex, toIndex, function);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return averageLongListRange((List<? extends T>) c, fromIndex, toIndex, function);
        }

        return averageLongCollectionRange(c, fromIndex, toIndex, function);
    }

    private static <T> OptionalDouble averageLongArrayListRange(final ArrayList<? extends T> list, final int fromIndex, final int toIndex,
            final ToLongFunction<? super T> function) {
        long sum = 0;

        for (int i = fromIndex; i < toIndex; i++) {
            final long v = function.applyAsLong(list.get(i));
            final long next = sum + v;

            if (N.LongAverageAccumulator.overflows(sum, v, next)) {
                return OptionalDouble.of(averageLongOverflowList(list, i + 1, toIndex, (i - fromIndex) + 1L, next, v >> 63, function));
            }

            sum = next;
        }

        return OptionalDouble.of(N.LongAverageAccumulator.divide(sum, toIndex - fromIndex));
    }

    private static <T> OptionalDouble averageLongListRange(final List<? extends T> list, final int fromIndex, final int toIndex,
            final ToLongFunction<? super T> function) {
        long sum = 0;

        for (int i = fromIndex; i < toIndex; i++) {
            final long v = function.applyAsLong(list.get(i));
            final long next = sum + v;

            if (N.LongAverageAccumulator.overflows(sum, v, next)) {
                return OptionalDouble.of(averageLongOverflowList(list, i + 1, toIndex, (i - fromIndex) + 1L, next, v >> 63, function));
            }

            sum = next;
        }

        return OptionalDouble.of(N.LongAverageAccumulator.divide(sum, toIndex - fromIndex));
    }

    private static <T> OptionalDouble averageLongCollectionRange(final Collection<? extends T> c, final int fromIndex, final int toIndex,
            final ToLongFunction<? super T> function) {
        final Iterator<? extends T> iter = InternalUtil.iteratorFrom(c, fromIndex);
        long sum = 0;
        long count = 0;

        for (int idx = fromIndex; idx < toIndex && iter.hasNext(); idx++) {
            final long v = function.applyAsLong(iter.next());
            final long next = sum + v;

            if (N.LongAverageAccumulator.overflows(sum, v, next)) {
                return OptionalDouble.of(averageLongOverflowIterator(iter, toIndex - idx - 1L, count + 1, next, v >> 63, function));
            }

            sum = next;

            count++;
        }

        return count == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.LongAverageAccumulator.divide(sum, count));
    }

    /**
     * Returns the average of the long values of the provided numbers as an {@code OptionalDouble}.
     * Each element is converted exactly: its value is truncated toward zero like {@link Number#longValue()} (so {@code 1.7}
     * becomes {@code 1}), but an element outside the {@code long} range (a large {@code BigInteger}/{@code BigDecimal}, say),
     * {@code NaN} or infinite throws {@code ArithmeticException} instead of silently wrapping.
     * A {@code null} element is treated as {@code 0} and counted toward the average (unlike the
     * {@code averageBigInteger}/{@code averageBigDecimal} variants, which skip {@code null} values).
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Long> numbers = Arrays.asList(1L, 2L, 3L, 4L, 5L);
     * OptionalDouble avg = Iterables.averageLong(numbers);   // OptionalDouble[3.0]
     *
     * List<Integer> ints = Arrays.asList(100, 200, 300);
     * OptionalDouble avg2 = Iterables.averageLong(ints);   // OptionalDouble[200.0]
     * }</pre>
     *
     * @param c the iterable of elements to evaluate.
     * @return an {@code OptionalDouble} containing the average if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws ArithmeticException if an element is outside the {@code long} range, {@code NaN} or infinite.
     * @see N#averageLong(Iterable)
     */
    public static OptionalDouble averageLong(final Iterable<? extends Number> c) throws ArithmeticException {
        if (N.occurrenceSource(c) instanceof Collection<? extends Number> counts && N.hasCompactOccurrences(counts)) {
            return counts.isEmpty() ? OptionalDouble.empty() : OptionalDouble.of(N.averageLong(counts));
        }

        return averageLong(c, N.NUM_TO_LONG_EXACT);
    }

    /**
     * Returns the average of the long values extracted from the elements in the provided iterable by {@code function} as an {@code OptionalDouble}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     * The quotient of the exact sum and count is rounded once to the nearest {@code double}, with ties to even,
     * as in {@link N#averageLong(Iterable, ToLongFunction)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> timestamps = Arrays.asList("1000000000", "2000000000", "3000000000");
     * OptionalDouble avg = Iterables.averageLong(timestamps, Long::parseLong);   // OptionalDouble[2.0E9]
     *
     * List<String> empty = new ArrayList<>();
     * Iterables.averageLong(empty, Long::parseLong);                             // OptionalDouble.empty()
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param function the function to extract a long value from each element.
     * @return an {@code OptionalDouble} containing the average if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see N#averageLong(Iterable, ToLongFunction)
     */
    public static <T> OptionalDouble averageLong(final Iterable<? extends T> c, final ToLongFunction<? super T> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        if (c == null) {
            return OptionalDouble.empty();
        }

        if (c.getClass() == ArrayList.class) {
            final ArrayList<? extends T> list = (ArrayList<? extends T>) c;
            final int size = list.size();
            return size == 0 ? OptionalDouble.empty() : averageLongArrayListRange(list, 0, size, function);
        }

        if (InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
            final int size = list.size();
            return size == 0 ? OptionalDouble.empty() : averageLongListRange(list, 0, size, function);
        }

        return averageLongIterable(c, function);
    }

    private static <T> OptionalDouble averageLongIterable(final Iterable<? extends T> c, final ToLongFunction<? super T> function) {
        if (isEmptyCollectionFast(c)) {
            return OptionalDouble.empty();
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return OptionalDouble.empty();
        }

        // Iterate the same iterator we already advanced; calling c.iterator() again breaks
        // single-use iterables (e.g., stream::iterator).
        long sum = 0;
        long count = 0;

        do {
            final long v = function.applyAsLong(iter.next());
            final long next = sum + v;

            if (N.LongAverageAccumulator.overflows(sum, v, next)) {
                return OptionalDouble.of(averageLongOverflowIterator(iter, Long.MAX_VALUE, count + 1, next, v >> 63, function));
            }

            sum = next;

            count++;
        } while (iter.hasNext());

        return OptionalDouble.of(N.LongAverageAccumulator.divide(sum, count));
    }

    /**
     * Returns the average of the double values of the provided numbers as an {@code OptionalDouble}.
     * A {@code null} element is treated as {@code 0} and counted toward the average.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Note:</b> a {@link Float} element is converted through its shortest decimal representation, not by
     * {@link Float#doubleValue()} widening, so {@code 1.1f} contributes exactly {@code 1.1} rather than
     * {@code 1.100000023841858}. This differs from {@link #average(float...)}, which widens and therefore does show
     * the binary artefacts of the {@code float} values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Double[] array = {1.5, 2.5, 3.5, 4.5};
     * Iterables.averageDouble(array);            // OptionalDouble[3.0]
     * Iterables.averageDouble(new Double[0]);    // OptionalDouble.empty()
     * Iterables.averageDouble((Double[]) null);  // OptionalDouble.empty()
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @return an {@code OptionalDouble} containing the average if the array is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @see N#averageDouble(Number[])
     */
    public static <T extends Number> OptionalDouble averageDouble(final T[] a) {
        return averageDouble(a, Fn.numToDouble());
    }

    /**
     * Returns the average of the double values of the provided numbers in the specified range as an {@code OptionalDouble}.
     * A {@code null} element is treated as {@code 0} and counted toward the average.
     * If the specified range is empty ({@code fromIndex == toIndex}), it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Note:</b> a {@link Float} element is converted through its shortest decimal representation, not by
     * {@link Float#doubleValue()} widening, so {@code 1.1f} contributes exactly {@code 1.1} rather than
     * {@code 1.100000023841858}. This differs from {@link #average(float...)}, which widens and therefore does show
     * the binary artefacts of the {@code float} values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Double[] array = {10.0, 20.0, 30.0, 40.0};
     * Iterables.averageDouble(array, 1, 3);  // OptionalDouble[25.0] (average of 20.0, 30.0)
     * Iterables.averageDouble(array, 2, 2);  // OptionalDouble.empty() (empty range)
     * Iterables.averageDouble(array, 0, 5);  // throws IndexOutOfBoundsException (toIndex > length)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param fromIndex the start index of the range, inclusive.
     * @param toIndex the end index of the range, exclusive.
     * @return the average of the double values of the provided numbers in the specified range as an {@code OptionalDouble} if the range is not empty, otherwise an empty {@code OptionalDouble}.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex}
     *         exceeds the array length (zero for a null array).
     * @see N#averageDouble(Number[], int, int)
     */
    public static <T extends Number> OptionalDouble averageDouble(final T[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return averageDouble(a, fromIndex, toIndex, Fn.numToDouble());
    }

    /**
     * Returns the average of the double values extracted from the elements in the provided array by {@code function} as an {@code OptionalDouble}.
     * The average is computed using Kahan compensated summation for improved numerical accuracy.
     * If the array is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] words = {"a", "bb", "ccc", "dddd"};
     * Iterables.averageDouble(words, s -> (double) s.length());          // OptionalDouble[2.5] (avg of 1,2,3,4)
     * Iterables.averageDouble(new String[0], s -> (double) s.length());  // OptionalDouble.empty()
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param function the function to extract a {@code double} value from each element.
     * @return an {@code OptionalDouble} containing the average if the array is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see N#averageDouble(Object[], ToDoubleFunction)
     */
    public static <T> OptionalDouble averageDouble(final T[] a, final ToDoubleFunction<? super T> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        if (N.isEmpty(a)) {
            return OptionalDouble.empty();
        }

        return averageDouble(a, 0, a.length, function);
    }

    /**
     * Returns the average of the double values extracted from the elements in the specified range by {@code function} as an {@code OptionalDouble}.
     * If the specified range is empty ({@code fromIndex == toIndex}), it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] words = {"a", "bb", "ccc", "dddd", "eeeee"};
     * Iterables.averageDouble(words, 1, 4, s -> (double) s.length());  // OptionalDouble[3.0] (avg of 2,3,4)
     * Iterables.averageDouble(words, 2, 2, s -> (double) s.length());  // OptionalDouble.empty() (empty range)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param fromIndex the start index of the range, inclusive.
     * @param toIndex the end index of the range, exclusive.
     * @param function the function to extract a double value from each element.
     * @return the average of the extracted double values in the specified range as an {@code OptionalDouble} if the range is not empty, otherwise an empty {@code OptionalDouble}.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex} exceeds the input size (zero for a null input).
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see N#averageDouble(Object[], int, int, ToDoubleFunction)
     */
    public static <T> OptionalDouble averageDouble(final T[] a, final int fromIndex, final int toIndex, final ToDoubleFunction<? super T> function)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(a));
        N.checkArgNotNull(function, cs.function);

        if (fromIndex == toIndex) {
            return OptionalDouble.empty();
        }

        double sum = 0d;
        double correction = 0d;

        for (int i = fromIndex; i < toIndex; i++) {
            final double value = function.applyAsDouble(a[i]);
            final double next = sum + value;

            if ((Double.doubleToRawLongBits(value) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT
                    || (Double.doubleToRawLongBits(next) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT) {
                return finishCompensatedDoubleArray(a, i + 1, toIndex, i - fromIndex, sum, correction, value, function);
            }

            if (Math.abs(sum) >= Math.abs(value)) {
                correction -= (sum - next) + value;
            } else {
                correction -= (value - next) + sum;
            }

            sum = next;
        }

        return OptionalDouble.of((sum - correction) / (toIndex - fromIndex));
    }

    /**
     * Returns the average of the double values of the provided numbers in the specified range as an {@code OptionalDouble}.
     * A {@code null} element is treated as {@code 0} and counted toward the average.
     * If the specified range is empty ({@code fromIndex == toIndex}), it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Note:</b> a {@link Float} element is converted through its shortest decimal representation, not by
     * {@link Float#doubleValue()} widening, so {@code 1.1f} contributes exactly {@code 1.1} rather than
     * {@code 1.100000023841858}. This differs from {@link #average(float...)}, which widens and therefore does show
     * the binary artefacts of the {@code float} values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Double> list = Arrays.asList(10.0, 20.0, 30.0, 40.0);
     * Iterables.averageDouble(list, 1, 3);  // OptionalDouble[25.0] (average of 20.0, 30.0)
     * Iterables.averageDouble(list, 2, 2);  // OptionalDouble.empty() (empty range)
     * Iterables.averageDouble(list, 0, 5);  // throws IndexOutOfBoundsException (toIndex > size)
     * }</pre>
     *
     * @param c the collection of elements to evaluate.
     * @param fromIndex the start index of the range, inclusive.
     * @param toIndex the end index of the range, exclusive.
     * @return the average of the double values of the provided numbers in the specified range as an {@code OptionalDouble} if the range is not empty, otherwise an empty {@code OptionalDouble}.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex}
     *         exceeds the collection size (zero for a null collection).
     * @see N#averageDouble(Collection, int, int)
     */
    public static OptionalDouble averageDouble(final Collection<? extends Number> c, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        final KahanSummation total = N.compactDoubleTotal(c, fromIndex, toIndex);
        return total == null ? averageDouble(c, fromIndex, toIndex, Fn.numToDouble()) : total.average();
    }

    /**
     * Returns the average of the double values extracted from the elements in the specified range by {@code function} as an {@code OptionalDouble}.
     * If the specified range is empty ({@code fromIndex == toIndex}), it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> words = Arrays.asList("a", "bb", "ccc", "dddd", "eeeee");
     * Iterables.averageDouble(words, 1, 4, s -> (double) s.length());  // OptionalDouble[3.0] (avg of 2,3,4)
     * Iterables.averageDouble(words, 2, 2, s -> (double) s.length());  // OptionalDouble.empty() (empty range)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the collection of elements to evaluate.
     * @param fromIndex the start index of the range, inclusive.
     * @param toIndex the end index of the range, exclusive.
     * @param function the function to extract a double value from each element.
     * @return the average of the extracted double values in the specified range as an {@code OptionalDouble} if the range is not empty, otherwise an empty {@code OptionalDouble}.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex} exceeds the input size (zero for a null input).
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see N#averageDouble(Collection, int, int, ToDoubleFunction)
     */
    public static <T> OptionalDouble averageDouble(final Collection<? extends T> c, final int fromIndex, final int toIndex,
            final ToDoubleFunction<? super T> function) throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromIndex, toIndex, N.size(c));
        N.checkArgNotNull(function, cs.function);

        if (fromIndex == toIndex) {
            return OptionalDouble.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return averageDoubleArrayListRange((ArrayList<? extends T>) c, fromIndex, toIndex, function);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return averageDoubleListRange((List<? extends T>) c, fromIndex, toIndex, function);
        }

        return averageDoubleCollectionRange(c, fromIndex, toIndex, function);
    }

    private static <T> OptionalDouble averageDoubleArrayListRange(final ArrayList<? extends T> list, final int fromIndex, final int toIndex,
            final ToDoubleFunction<? super T> function) {
        double sum = 0d;
        double correction = 0d;

        for (int i = fromIndex; i < toIndex; i++) {
            final double value = function.applyAsDouble(list.get(i));
            final double next = sum + value;

            if ((Double.doubleToRawLongBits(value) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT
                    || (Double.doubleToRawLongBits(next) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT) {
                return finishCompensatedDoubleList(list, i + 1, toIndex, i - fromIndex, sum, correction, value, function, true);
            }

            if (Math.abs(sum) >= Math.abs(value)) {
                correction -= (sum - next) + value;
            } else {
                correction -= (value - next) + sum;
            }

            sum = next;
        }

        return OptionalDouble.of((sum - correction) / (toIndex - fromIndex));
    }

    private static <T> OptionalDouble averageDoubleListRange(final List<? extends T> list, final int fromIndex, final int toIndex,
            final ToDoubleFunction<? super T> function) {
        double sum = 0d;
        double correction = 0d;

        for (int i = fromIndex; i < toIndex; i++) {
            final double value = function.applyAsDouble(list.get(i));
            final double next = sum + value;

            if ((Double.doubleToRawLongBits(value) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT
                    || (Double.doubleToRawLongBits(next) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT) {
                return finishCompensatedDoubleList(list, i + 1, toIndex, i - fromIndex, sum, correction, value, function, true);
            }

            if (Math.abs(sum) >= Math.abs(value)) {
                correction -= (sum - next) + value;
            } else {
                correction -= (value - next) + sum;
            }

            sum = next;
        }

        return OptionalDouble.of((sum - correction) / (toIndex - fromIndex));
    }

    private static <T> OptionalDouble averageDoubleCollectionRange(final Collection<? extends T> c, final int fromIndex, final int toIndex,
            final ToDoubleFunction<? super T> function) {
        // Positioned at fromIndex directly (see InternalUtil.iteratorFrom), not by walking over the leading elements.
        final Iterator<? extends T> iter = InternalUtil.iteratorFrom(c, fromIndex);
        double sum = 0d;
        double correction = 0d;
        long count = 0;

        for (int idx = fromIndex; idx < toIndex && iter.hasNext(); idx++) {
            final double value = function.applyAsDouble(iter.next());
            final double next = sum + value;

            if ((Double.doubleToRawLongBits(value) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT
                    || (Double.doubleToRawLongBits(next) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT) {
                return finishCompensatedDoubleIterator(iter, toIndex - idx - 1L, count, sum, correction, value, function, true);
            }

            if (Math.abs(sum) >= Math.abs(value)) {
                correction -= (sum - next) + value;
            } else {
                correction -= (value - next) + sum;
            }

            sum = next;
            count++;
        }

        return count == 0 ? OptionalDouble.empty() : OptionalDouble.of((sum - correction) / count);
    }

    /**
     * Returns the average of the double values of the provided numbers as an {@code OptionalDouble}.
     * A {@code null} element is treated as {@code 0} and counted toward the average (unlike the
     * {@code averageBigInteger}/{@code averageBigDecimal} variants, which skip {@code null} values).
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Note:</b> a {@link Float} element is converted through its shortest decimal representation, not by
     * {@link Float#doubleValue()} widening, so {@code 1.1f} contributes exactly {@code 1.1} rather than
     * {@code 1.100000023841858}. This differs from {@link #average(float...)}, which widens and therefore does show
     * the binary artefacts of the {@code float} values.</p>
     *
     * <p>For {@link Collections#nCopies(int, Object)} and {@link Multiset}, repeated immutable
     * numbers can be accumulated together with the same rounding as separate additions.
     * Custom number types are still converted once per occurrence.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Double> numbers = Arrays.asList(1.5, 2.5, 3.5, 4.5);
     * OptionalDouble avg = Iterables.averageDouble(numbers);   // OptionalDouble[3.0]
     *
     * List<Float> floats = Arrays.asList(1.1f, 2.2f, 3.3f);
     * OptionalDouble avg2 = Iterables.averageDouble(floats);   // OptionalDouble[2.1999999999999997]
     * }</pre>
     *
     * @param c the iterable of elements to evaluate.
     * @return an {@code OptionalDouble} containing the average (computed with Kahan compensated summation and an overflow-safe fallback for finite values) if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws ArithmeticException if more than {@link Long#MAX_VALUE} values are accumulated.
     * @see N#averageDouble(Iterable)
     */
    public static OptionalDouble averageDouble(final Iterable<? extends Number> c) throws ArithmeticException {
        final KahanSummation total = N.compactDoubleTotal(c);
        return total == null ? averageDouble(c, Fn.numToDouble()) : total.average();
    }

    /**
     * Returns the average of the double values extracted from the elements in the provided iterable by {@code function} as an {@code OptionalDouble}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> prices = Arrays.asList("10.5", "20.75", "15.25");
     * OptionalDouble avgPrice = Iterables.averageDouble(prices, Double::parseDouble);   // OptionalDouble[15.5]
     *
     * List<String> empty = new ArrayList<>();
     * Iterables.averageDouble(empty, Double::parseDouble);                              // OptionalDouble.empty()
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param function the function to extract a {@code double} value from each element.
     * @return an {@code OptionalDouble} containing the average (computed with Kahan compensated summation and an overflow-safe fallback for finite values) if the iterable is not {@code null} or empty, otherwise an empty {@code OptionalDouble}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws ArithmeticException if more than {@link Long#MAX_VALUE} values are accumulated.
     * @see N#averageDouble(Iterable, ToDoubleFunction)
     */
    public static <T> OptionalDouble averageDouble(final Iterable<? extends T> c, final ToDoubleFunction<? super T> function)
            throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(function, cs.function);

        if (c == null) {
            return OptionalDouble.empty();
        }

        if (c.getClass() == ArrayList.class) {
            final ArrayList<? extends T> list = (ArrayList<? extends T>) c;
            final int size = list.size();
            return size == 0 ? OptionalDouble.empty() : averageDoubleArrayListRange(list, 0, size, function);
        }

        if (InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
            final int size = list.size();
            return size == 0 ? OptionalDouble.empty() : averageDoubleListRange(list, 0, size, function);
        }

        return averageDoubleIterable(c, function);
    }

    private static <T> OptionalDouble averageDoubleIterable(final Iterable<? extends T> c, final ToDoubleFunction<? super T> function) {
        if (isEmptyCollectionFast(c)) {
            return OptionalDouble.empty();
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return OptionalDouble.empty();
        }

        double sum = 0d;
        double correction = 0d;
        long count = 0;

        do {
            final double value = function.applyAsDouble(iter.next());
            final double next = sum + value;

            if ((Double.doubleToRawLongBits(value) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT
                    || (Double.doubleToRawLongBits(next) & DOUBLE_EXPONENT_MASK) >= EXACT_TOTAL_THRESHOLD_EXPONENT) {
                return finishCompensatedDoubleIterator(iter, Long.MAX_VALUE, count, sum, correction, value, function, true);
            }

            if (count == Long.MAX_VALUE) {
                throw new ArithmeticException("long overflow");
            }

            if (Math.abs(sum) >= Math.abs(value)) {
                correction -= (sum - next) + value;
            } else {
                correction -= (value - next) + sum;
            }

            sum = next;
            count++;
        } while (iter.hasNext());

        return OptionalDouble.of((sum - correction) / count);
    }

    /**
     * Returns the average of the BigInteger values of the provided numbers as an {@code Optional<BigDecimal>}.
     * The average is computed with {@link java.math.MathContext#DECIMAL128} precision.
     * {@code null} elements are skipped and not counted in the divisor.
     * <p>Every "nothing to average" case is reported the same way, as {@code Optional.empty()}: a {@code null} or
     * empty iterable, and equally a non-empty iterable whose values are all {@code null} (which would leave the
     * divisor at {@code 0}). A genuine average of zero therefore stays distinguishable from the absence of one.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<BigInteger> nums = Arrays.asList(BigInteger.valueOf(2), BigInteger.valueOf(4), BigInteger.valueOf(6));
     * Iterables.averageBigInteger(nums);                                    // Optional[4]
     * Iterables.averageBigInteger(new ArrayList<BigInteger>());             // Optional.empty() (empty)
     * Iterables.averageBigInteger((Iterable<BigInteger>) null);             // Optional.empty() (null)
     * Iterables.averageBigInteger(Arrays.asList((BigInteger) null, null));  // Optional.empty() (no values to average)
     * }</pre>
     *
     * @param c the iterable of {@code BigInteger} elements to evaluate.
     * @return an {@code Optional<BigDecimal>} containing the average if there is at least one non-{@code null} value to average, otherwise an empty {@code Optional}.
     * @throws ArithmeticException if the sum or intermediate decimal value exceeds the supported magnitude or scale range.
     * @see N#averageBigInteger(Iterable)
     */
    public static Optional<BigDecimal> averageBigInteger(final Iterable<? extends BigInteger> c) throws ArithmeticException {
        final N.BigTotal<BigInteger> total = N.compactIntegerTotal(c);
        return total == null ? averageBigInteger(c, Fn.identity()) : total.count() == 0 ? Optional.empty() : Optional.of(total.average());
    }

    /**
     * Returns the average of the BigInteger values extracted from the elements in the provided iterable by {@code function} as an {@code Optional<BigDecimal>}.
     * The average is computed with {@link java.math.MathContext#DECIMAL128} precision.
     * {@code null} values returned by the extractor are skipped and not counted in the divisor.
     * <p>Every "nothing to average" case is reported the same way, as {@code Optional.empty()}: a {@code null} or
     * empty iterable, and equally a non-empty iterable whose extracted values are all {@code null} (which would leave the
     * divisor at {@code 0}). A genuine average of zero therefore stays distinguishable from the absence of one.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("2", "4", "6");
     * Iterables.averageBigInteger(list, BigInteger::new);                     // Optional[4]
     * Iterables.averageBigInteger(new ArrayList<String>(), BigInteger::new);  // Optional.empty() (empty)
     * Iterables.averageBigInteger(list, s -> null);                           // Optional.empty() (all null)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param function the function to extract a {@code BigInteger} value from each element; may return {@code null} to skip an element.
     * @return an {@code Optional<BigDecimal>} containing the average if there is at least one non-{@code null} value to average, otherwise an empty {@code Optional}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws ArithmeticException if the sum or intermediate decimal value exceeds the supported magnitude or scale range.
     * @see N#averageBigInteger(Iterable, Function)
     */
    public static <T> Optional<BigDecimal> averageBigInteger(final Iterable<? extends T> c, final Function<? super T, BigInteger> function)
            throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(function, cs.function);

        if (c == null) {
            return Optional.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return averageBigIntegerArrayList((ArrayList<? extends T>) c, function);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return averageBigIntegerList((List<? extends T>) c, function);
        }

        return averageBigIntegerIterable(c, function);
    }

    private static <T> Optional<BigDecimal> averageBigIntegerArrayList(final ArrayList<? extends T> list, final Function<? super T, BigInteger> function) {
        final int size = list.size();

        if (size == 0) {
            return Optional.empty();
        }

        final IntegerAccumulator total = new IntegerAccumulator();
        long cnt = 0;

        for (int i = 0; i < size; i++) {
            final BigInteger v = function.apply(list.get(i));

            if (v != null) {
                cnt++;
                total.add(v);
            }
        }

        return total.average(cnt);
    }

    private static <T> Optional<BigDecimal> averageBigIntegerList(final List<? extends T> list, final Function<? super T, BigInteger> function) {
        final int size = list.size();

        if (size == 0) {
            return Optional.empty();
        }

        final IntegerAccumulator total = new IntegerAccumulator();
        long cnt = 0;

        for (int i = 0; i < size; i++) {
            final BigInteger v = function.apply(list.get(i));

            if (v != null) {
                cnt++;
                total.add(v);
            }
        }

        return total.average(cnt);
    }

    private static <T> Optional<BigDecimal> averageBigIntegerIterable(final Iterable<? extends T> c, final Function<? super T, BigInteger> function) {
        if (isEmptyCollectionFast(c)) {
            return Optional.empty();
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return Optional.empty();
        }

        // Iterate the same iterator we already advanced; calling c.iterator() again breaks
        // single-use iterables (e.g., stream::iterator).
        final IntegerAccumulator total = new IntegerAccumulator();
        long cnt = 0;

        do {
            final BigInteger v = function.apply(iter.next());

            if (v != null) {
                cnt++;
                total.add(v);
            }
        } while (iter.hasNext());

        return total.average(cnt);
    }

    /**
     * Returns the average of the BigDecimal values of the provided numbers as an {@code Optional<BigDecimal>}.
     * The average is computed with {@link java.math.MathContext#DECIMAL128} precision.
     * {@code null} elements are skipped and not counted in the divisor.
     * <p>Every "nothing to average" case is reported the same way, as {@code Optional.empty()}: a {@code null} or
     * empty iterable, and equally a non-empty iterable whose values are all {@code null} (which would leave the
     * divisor at {@code 0}). A genuine average of zero therefore stays distinguishable from the absence of one.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<BigDecimal> nums = Arrays.asList(new BigDecimal("1.5"), new BigDecimal("2.5"));
     * Iterables.averageBigDecimal(nums).get().doubleValue();                // 2.0
     * Iterables.averageBigDecimal(new ArrayList<BigDecimal>());             // Optional.empty() (empty)
     * Iterables.averageBigDecimal((Iterable<BigDecimal>) null);             // Optional.empty() (null)
     * Iterables.averageBigDecimal(Arrays.asList((BigDecimal) null, null));  // Optional.empty() (no values to average)
     * }</pre>
     *
     * @param c the iterable of {@code BigDecimal} elements to evaluate.
     * @return an {@code Optional<BigDecimal>} containing the average if there is at least one non-{@code null} value to average, otherwise an empty {@code Optional}.
     * @throws ArithmeticException if the sum or intermediate decimal value exceeds the supported magnitude or scale range.
     * @see N#averageBigDecimal(Iterable)
     */
    public static Optional<BigDecimal> averageBigDecimal(final Iterable<? extends BigDecimal> c) throws ArithmeticException {
        final N.BigTotal<BigDecimal> total = N.compactDecimalTotal(c);
        return total == null ? averageBigDecimal(c, Fn.identity()) : total.count() == 0 ? Optional.empty() : Optional.of(total.average());
    }

    /**
     * Returns the average of the BigDecimal values extracted from the elements in the provided iterable by {@code function} as an {@code Optional<BigDecimal>}.
     * The average is computed with {@link java.math.MathContext#DECIMAL128} precision.
     * {@code null} values returned by the extractor are skipped and not counted in the divisor.
     * <p>Every "nothing to average" case is reported the same way, as {@code Optional.empty()}: a {@code null} or
     * empty iterable, and equally a non-empty iterable whose extracted values are all {@code null} (which would leave the
     * divisor at {@code 0}). A genuine average of zero therefore stays distinguishable from the absence of one.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("1.5", "2.5");
     * Iterables.averageBigDecimal(list, BigDecimal::new).get().doubleValue();  // 2.0
     * Iterables.averageBigDecimal(new ArrayList<String>(), BigDecimal::new);   // Optional.empty() (empty)
     * Iterables.averageBigDecimal(list, s -> null);                            // Optional.empty() (all null)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the iterable of elements to evaluate.
     * @param function the function to extract a {@code BigDecimal} value from each element; may return {@code null} to skip an element.
     * @return an {@code Optional<BigDecimal>} containing the average if there is at least one non-{@code null} value to average, otherwise an empty {@code Optional}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws ArithmeticException if the sum or intermediate decimal value exceeds the supported magnitude or scale range.
     * @see N#averageBigDecimal(Iterable, Function)
     */
    public static <T> Optional<BigDecimal> averageBigDecimal(final Iterable<? extends T> c, final Function<? super T, BigDecimal> function)
            throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(function, cs.function);

        if (c == null) {
            return Optional.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return averageBigDecimalArrayList((ArrayList<? extends T>) c, function);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return averageBigDecimalList((List<? extends T>) c, function);
        }

        return averageBigDecimalIterable(c, function);
    }

    private static <T> Optional<BigDecimal> averageBigDecimalArrayList(final ArrayList<? extends T> list, final Function<? super T, BigDecimal> function) {
        final int size = list.size();

        if (size == 0) {
            return Optional.empty();
        }

        final N.DecimalAccumulator total = new N.DecimalAccumulator();
        long cnt = 0;

        for (int i = 0; i < size; i++) {
            final BigDecimal next = function.apply(list.get(i));

            if (next != null) {
                total.add(next);
                cnt++;
            }
        }

        return cnt == 0 ? Optional.empty() : Optional.of(total.sum().divide(BigDecimal.valueOf(cnt), MathContext.DECIMAL128));
    }

    private static <T> Optional<BigDecimal> averageBigDecimalList(final List<? extends T> list, final Function<? super T, BigDecimal> function) {
        final int size = list.size();

        if (size == 0) {
            return Optional.empty();
        }

        final N.DecimalAccumulator total = new N.DecimalAccumulator();
        long cnt = 0;

        for (int i = 0; i < size; i++) {
            final BigDecimal next = function.apply(list.get(i));

            if (next != null) {
                total.add(next);
                cnt++;
            }
        }

        return cnt == 0 ? Optional.empty() : Optional.of(total.sum().divide(BigDecimal.valueOf(cnt), MathContext.DECIMAL128));
    }

    private static <T> Optional<BigDecimal> averageBigDecimalIterable(final Iterable<? extends T> c, final Function<? super T, BigDecimal> function) {
        if (isEmptyCollectionFast(c)) {
            return Optional.empty();
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return Optional.empty();
        }

        // Iterate the same iterator we already advanced; calling c.iterator() again breaks
        // single-use iterables (e.g., stream::iterator).
        final N.DecimalAccumulator total = new N.DecimalAccumulator();
        long cnt = 0;
        do {
            final BigDecimal next = function.apply(iter.next());
            if (next != null) {
                total.add(next);
                cnt++;
            }
        } while (iter.hasNext());

        // cnt == 0 means every extracted value was null, so there is nothing to average: report that as an empty
        // Optional, exactly like an empty input, instead of Optional[0] - which is indistinguishable from a real
        // average of zero and is the very confusion this Optional-returning API exists to prevent.
        return cnt == 0 ? Optional.empty() : Optional.of(total.sum().divide(BigDecimal.valueOf(cnt), MathContext.DECIMAL128));
    }

    // Preserve long subtotal boundaries for BigInteger subclasses. For ordinary values, several
    // long overflows can share the same two-word sum until a wider value requires BigInteger arithmetic.
    private static final class IntegerAccumulator {
        private long small;
        private N.LongAverageAccumulator overflow;
        private BigInteger large;

        void add(final BigInteger value) {
            if (value.bitLength() < Long.SIZE) {
                final long units = value.longValue();
                final long next = small + units;
                if (!N.LongAverageAccumulator.overflows(small, units, next)) {
                    small = next;
                    return;
                }

                if (large == null && value.getClass() == BigInteger.class) {
                    if (overflow == null) {
                        overflow = new N.LongAverageAccumulator();
                    }
                    overflow.add(small);
                    overflow.add(units);
                    small = 0;
                    return;
                }
            }

            if (overflow != null) {
                large = overflow.bigIntegerSum();
                overflow = null;
            }
            if (small != 0) {
                large = large == null ? BigInteger.valueOf(small) : large.add(BigInteger.valueOf(small));
                small = 0;
            }
            large = large == null ? value : large.add(value);
        }

        BigInteger sum() {
            final BigInteger subtotal = overflow == null ? large : overflow.bigIntegerSum();
            return subtotal == null ? BigInteger.valueOf(small) : small == 0 ? subtotal : subtotal.add(BigInteger.valueOf(small));
        }

        Optional<BigDecimal> average(final long count) {
            // Missing values do not contribute to the denominator. A zero total can still have a present average.
            if (count == 0) {
                return Optional.empty();
            }
            final BigDecimal decimal = overflow == null && large == null ? BigDecimal.valueOf(small) : new BigDecimal(sum());
            return Optional.of(decimal.divide(BigDecimal.valueOf(count), MathContext.DECIMAL128));
        }
    }

    private static <T> double averageIntOverflowIterator(final Iterator<? extends T> iter, final long sum, long count,
            final ToIntFunction<? super T> function) {
        long low = sum;
        long high = sum < 0 ? -1L : 0L;

        do {
            final long v = function.applyAsInt(iter.next());
            final long prevLow = low;
            low += v;
            high += v < 0 ? -1L : 0L;

            if (Long.compareUnsigned(low, prevLow) < 0) {
                high++;
            }

            count++;
        } while (iter.hasNext());

        return N.LongAverageAccumulator.divide128(high, low, count);
    }

    private static <T> double averageLongOverflowArray(final T[] a, final int nextIdx, final int toIndex, long count, long low, long high,
            final ToLongFunction<? super T> function) {
        for (int i = nextIdx; i < toIndex; i++) {
            final long v = function.applyAsLong(a[i]);
            final long prevLow = low;
            low += v;
            high += v < 0 ? -1L : 0L;

            if (Long.compareUnsigned(low, prevLow) < 0) {
                high++;
            }

            count++;
        }

        return N.LongAverageAccumulator.divide128(high, low, count);
    }

    private static <T> double averageLongOverflowList(final List<? extends T> list, final int nextIdx, final int toIndex, long count, long low, long high,
            final ToLongFunction<? super T> function) {
        for (int i = nextIdx; i < toIndex; i++) {
            final long v = function.applyAsLong(list.get(i));
            final long prevLow = low;
            low += v;
            high += v < 0 ? -1L : 0L;

            if (Long.compareUnsigned(low, prevLow) < 0) {
                high++;
            }

            count++;
        }

        return N.LongAverageAccumulator.divide128(high, low, count);
    }

    private static <T> double averageLongOverflowIterator(final Iterator<? extends T> iter, final long maxRemaining, long count, long low, long high,
            final ToLongFunction<? super T> function) {
        for (long rem = 0; rem < maxRemaining && iter.hasNext(); rem++) {
            final long v = function.applyAsLong(iter.next());
            final long prevLow = low;
            low += v;
            high += v < 0 ? -1L : 0L;

            if (Long.compareUnsigned(low, prevLow) < 0) {
                high++;
            }

            count++;
        }

        return N.LongAverageAccumulator.divide128(high, low, count);
    }

    private static <T> OptionalDouble finishCompensatedDoubleArray(final T[] a, final int nextIdx, final int toIndex, final long prevCount,
            final double prevSum, final double prevCorrection, final double triggerValue, final ToDoubleFunction<? super T> function) {
        final KahanSummation total = new KahanSummation(prevCount, prevSum, prevCorrection);
        total.add(triggerValue);
        for (int i = nextIdx; i < toIndex; i++) {
            total.add(function.applyAsDouble(a[i]));
        }

        return total.average();
    }

    private static <T> OptionalDouble finishCompensatedDoubleList(final List<? extends T> list, final int nextIdx, final int toIndex, final long prevCount,
            final double prevSum, final double prevCorrection, final double triggerValue, final ToDoubleFunction<? super T> function, final boolean isAverage) {
        final KahanSummation total = new KahanSummation(prevCount, prevSum, prevCorrection);
        total.add(triggerValue);
        for (int i = nextIdx; i < toIndex; i++) {
            total.add(function.applyAsDouble(list.get(i)));
        }

        return isAverage ? total.average() : OptionalDouble.of(total.sum());
    }

    private static <T> OptionalDouble finishCompensatedDoubleIterator(final Iterator<? extends T> iter, final long maxRemaining, final long prevCount,
            final double prevSum, final double prevCorrection, final double triggerValue, final ToDoubleFunction<? super T> function, final boolean isAverage) {
        final KahanSummation total = new KahanSummation(prevCount, prevSum, prevCorrection);
        total.add(triggerValue);
        for (long rem = 0; rem < maxRemaining && iter.hasNext(); rem++) {
            total.add(function.applyAsDouble(iter.next()));
        }

        return isAverage ? total.average() : OptionalDouble.of(total.sum());
    }

    /**
     * Returns the index of the first occurrence of the specified value in the provided array as an {@code OptionalInt}.
     * If the array is {@code null} or doesn't contain the specified value, it returns an empty {@code OptionalInt}.
     *
     * <p>Note: this is a convenience delegate to {@link Index#of(Object[], Object)}; {@link Index} is the canonical home of
     * index-search operations and also offers {@code fromIndex}, primitive-array and {@code Iterator} variants.
     * The same-named {@link N#indexOf(Object[], Object) N.indexOf} returns a primitive {@code int} with {@code -1} as the not-found
     * sentinel, and {@link Iterators#indexOf(Iterator, Object)} returns a {@code long} with {@code -1} as the
     * not-found sentinel.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"apple", "banana", "cherry", "banana"};
     * OptionalInt index = Iterables.indexOf(array, "banana");    // OptionalInt[1]
     * OptionalInt notFound = Iterables.indexOf(array, "grape");  // OptionalInt.empty()
     *
     * Integer[] numbers = {10, 20, 30, 40};
     * OptionalInt idx = Iterables.indexOf(numbers, 30);   // OptionalInt[2]
     * }</pre>
     *
     * @param a the array of elements to evaluate.
     * @param valueToFind the value to find in the array.
     * @return an {@code OptionalInt} containing the index of the first occurrence of the specified value if found, otherwise an empty {@code OptionalInt}.
     * @see N#indexOf(Object[], Object) N.indexOf(Object[], Object)
     * @see Iterators#indexOf(Iterator, Object)
     * @see Index#of(Object[], Object)
     */
    public static OptionalInt indexOf(final Object[] a, final Object valueToFind) {
        return Index.of(a, valueToFind);
    }

    /**
     * Returns the index of the first occurrence of the specified value in the provided collection as an {@code OptionalInt}.
     * If the collection is {@code null} or doesn't contain the specified value, it returns an empty {@code OptionalInt}.
     *
     * <p>Note: this is a convenience delegate to {@link Index#of(Collection, Object)}; {@link Index} is the canonical home of
     * index-search operations and also offers {@code fromIndex}, primitive-array and {@code Iterator} variants.
     * The same-named {@link N#indexOf(Collection, Object) N.indexOf} returns a primitive {@code int} with {@code -1} as the not-found
     * sentinel, and {@link Iterators#indexOf(Iterator, Object)} returns a {@code long} with {@code -1} as the
     * not-found sentinel.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("apple", "banana", "cherry", "banana");
     * OptionalInt index = Iterables.indexOf(list, "banana");    // OptionalInt[1] (first occurrence)
     * OptionalInt notFound = Iterables.indexOf(list, "grape");  // OptionalInt.empty()
     *
     * Set<Integer> set = new LinkedHashSet<>(Arrays.asList(10, 20, 30, 40));
     * OptionalInt idx = Iterables.indexOf(set, 30);   // OptionalInt[2]
     * }</pre>
     *
     * @param c the collection of elements to evaluate.
     * @param valueToFind the value to find in the collection.
     * @return an {@code OptionalInt} containing the index of the first occurrence of the specified value if found, otherwise an empty {@code OptionalInt}.
     * @throws ArithmeticException if the matching element's index exceeds {@link Integer#MAX_VALUE}.
     * @see N#indexOf(Collection, Object) N.indexOf(Collection, Object)
     * @see Iterators#indexOf(Iterator, Object)
     * @see Index#of(Collection, Object)
     */
    public static OptionalInt indexOf(final Collection<?> c, final Object valueToFind) {
        return Index.of(c, valueToFind);
    }

    /**
     * Returns the index of the last occurrence of the specified value in the provided array as an {@code OptionalInt}.
     * If the array is {@code null} or doesn't contain the specified value, it returns an empty {@code OptionalInt}.
     *
     * <p>Note: this is a convenience delegate to {@link Index#last(Object[], Object)}; {@link Index} is the canonical home of
     * index-search operations and also offers {@code startIndexFromBack} and primitive-array variants. The same-named
     * {@link N#lastIndexOf(Object[], Object) N.lastIndexOf} returns a primitive {@code int} with {@code -1} as the not-found sentinel.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"apple", "banana", "cherry", "banana"};
     * OptionalInt lastIndex = Iterables.lastIndexOf(array, "banana");  // OptionalInt[3]
     * OptionalInt notFound = Iterables.lastIndexOf(array, "grape");    // OptionalInt.empty()
     *
     * Integer[] numbers = {10, 20, 30, 20, 40};
     * OptionalInt idx = Iterables.lastIndexOf(numbers, 20);   // OptionalInt[3]
     * }</pre>
     *
     * @param a the array of elements to evaluate.
     * @param valueToFind the value to find in the array.
     * @return an {@code OptionalInt} containing the index of the last occurrence of the specified value if found, otherwise an empty {@code OptionalInt}.
     * @see N#lastIndexOf(Object[], Object) N.lastIndexOf(Object[], Object)
     * @see Index#last(Object[], Object)
     */
    public static OptionalInt lastIndexOf(final Object[] a, final Object valueToFind) {
        return Index.last(a, valueToFind);
    }

    /**
     * Returns the index of the last occurrence of the specified value in the provided collection as an {@code OptionalInt}.
     * If the collection is {@code null} or doesn't contain the specified value, it returns an empty {@code OptionalInt}.
     *
     * <p>Note: this is a convenience delegate to {@link Index#last(Collection, Object)}; {@link Index} is the canonical home of
     * index-search operations and also offers {@code startIndexFromBack} and primitive-array variants. The same-named
     * {@link N#lastIndexOf(Collection, Object) N.lastIndexOf} returns a primitive {@code int} with {@code -1} as the not-found sentinel.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("apple", "banana", "cherry", "banana");
     * OptionalInt lastIndex = Iterables.lastIndexOf(list, "banana");  // OptionalInt[3]
     * OptionalInt notFound = Iterables.lastIndexOf(list, "grape");    // OptionalInt.empty()
     *
     * List<Integer> numbers = Arrays.asList(10, 20, 30, 20, 40);
     * OptionalInt idx = Iterables.lastIndexOf(numbers, 20);   // OptionalInt[3]
     * }</pre>
     *
     * @param c the collection of elements to evaluate.
     * @param valueToFind the value to find in the collection.
     * @return an {@code OptionalInt} containing the index of the last occurrence of the specified value if found, otherwise an empty {@code OptionalInt}.
     * @throws ArithmeticException if the matching element's index exceeds {@link Integer#MAX_VALUE}.
     * @see N#lastIndexOf(Collection, Object) N.lastIndexOf(Collection, Object)
     * @see Index#last(Collection, Object)
     */
    public static OptionalInt lastIndexOf(final Collection<?> c, final Object valueToFind) {
        return Index.last(c, valueToFind);
    }

    /**
     * Returns the first element in the provided array that satisfies the given {@code predicateForFirst},
     * or if no such element is found, returns the last element that satisfies the {@code predicateForLast}.
     * If the array is {@code null} or doesn't contain any element that satisfies the predicates, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] array = {1, 2, 3, 4, 5};
     * Iterables.findFirstOrLast(array, n -> n > 2, n -> n < 2);         // Nullable[3] (first matching predicateForFirst)
     * Iterables.findFirstOrLast(array, n -> n > 9, n -> n < 4);         // Nullable[3] (no first match; last < 4)
     * Iterables.findFirstOrLast(array, n -> n > 9, n -> n > 9);         // Nullable.empty() (no match)
     * Iterables.findFirstOrLast(new Integer[0], n -> true, n -> true);  // Nullable.empty() (empty array)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param predicateForFirst the predicate to test for the first element.
     * @param predicateForLast the predicate to test for the last element.
     * @return the first element satisfying {@code predicateForFirst} if found, otherwise the last element satisfying {@code predicateForLast} if found, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if any of {@code predicateForFirst}, {@code predicateForLast} is {@code null}.
     * @see N#findFirst(Object[], Predicate) N.findFirst(Object[], Predicate)
     * @see N#findLast(Object[], Predicate) N.findLast(Object[], Predicate)
     */
    public static <T> Nullable<T> findFirstOrLast(final T[] a, final Predicate<? super T> predicateForFirst, final Predicate<? super T> predicateForLast)
            throws IllegalArgumentException {
        N.checkArgNotNull(predicateForFirst, cs.predicateForFirst);
        N.checkArgNotNull(predicateForLast, cs.predicateForLast);

        if (N.isEmpty(a)) {
            return Nullable.empty();
        }

        final Nullable<T> res = N.findFirst(a, predicateForFirst);

        return res.isPresent() ? res : N.findLast(a, predicateForLast);
    }

    /**
     * Returns the first element in the provided collection that satisfies the given {@code predicateForFirst},
     * or if no such element is found, returns the last element that satisfies the {@code predicateForLast}.
     * If the collection is {@code null} or doesn't contain any element that satisfies the predicates, it returns an empty {@code Nullable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list = Arrays.asList(1, 2, 3, 4, 5);
     * Iterables.findFirstOrLast(list, n -> n > 2, n -> n < 2);                    // Nullable[3] (first matching predicateForFirst)
     * Iterables.findFirstOrLast(list, n -> n > 9, n -> n < 4);                    // Nullable[3] (no first match; last < 4)
     * Iterables.findFirstOrLast(list, n -> n > 9, n -> n > 9);                    // Nullable.empty() (no match)
     * Iterables.findFirstOrLast(new ArrayList<Integer>(), n -> true, n -> true);  // Nullable.empty() (empty)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the collection of elements to evaluate.
     * @param predicateForFirst the predicate to test for the first element.
     * @param predicateForLast the predicate to test for the last element.
     * @return the first element satisfying {@code predicateForFirst} if found, otherwise the last element satisfying {@code predicateForLast} if found, otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if any of {@code predicateForFirst}, {@code predicateForLast} is {@code null}.
     * @see N#findFirst(Iterable, Predicate) N.findFirst(Iterable, Predicate)
     * @see N#findLast(Iterable, Predicate) N.findLast(Iterable, Predicate)
     */
    public static <T> Nullable<T> findFirstOrLast(final Collection<? extends T> c, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) throws IllegalArgumentException {
        N.checkArgNotNull(predicateForFirst, cs.predicateForFirst);
        N.checkArgNotNull(predicateForLast, cs.predicateForLast);

        if (c == null) {
            return Nullable.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return findFirstOrLastArrayList((ArrayList<? extends T>) c, predicateForFirst, predicateForLast);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return findFirstOrLastList((List<? extends T>) c, predicateForFirst, predicateForLast);
        }

        if (isEmptyCollectionFast(c)) {
            return Nullable.empty();
        }

        final Nullable<T> res = N.findFirst(c, predicateForFirst);

        return res.isPresent() ? res : N.findLast(c, predicateForLast);
    }

    private static <T> Nullable<T> findFirstOrLastArrayList(final ArrayList<? extends T> list, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) {
        final int size = list.size();

        for (int i = 0; i < size; i++) {
            final T e = list.get(i);

            if (predicateForFirst.test(e)) {
                return Nullable.of(e);
            }
        }

        for (int i = size - 1; i >= 0; i--) {
            final T e = list.get(i);

            if (predicateForLast.test(e)) {
                return Nullable.of(e);
            }
        }

        return Nullable.empty();
    }

    private static <T> Nullable<T> findFirstOrLastList(final List<? extends T> list, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) {
        final int size = list.size();

        for (int i = 0; i < size; i++) {
            final T e = list.get(i);

            if (predicateForFirst.test(e)) {
                return Nullable.of(e);
            }
        }

        for (int i = size - 1; i >= 0; i--) {
            final T e = list.get(i);

            if (predicateForLast.test(e)) {
                return Nullable.of(e);
            }
        }

        return Nullable.empty();
    }

    /**
     * Returns the index of the first element in the provided array that satisfies the given {@code predicateForFirst},
     * or if no such element is found, returns the index of the last element that satisfies the {@code predicateForLast}.
     * If the array is {@code null} or doesn't contain any element that satisfies the predicates, it returns an empty {@code OptionalInt}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] array = {1, 2, 3, 4, 5};
     * Iterables.findFirstOrLastIndex(array, n -> n > 2, n -> n < 2);         // OptionalInt[2] (index of first > 2)
     * Iterables.findFirstOrLastIndex(array, n -> n > 9, n -> n < 4);         // OptionalInt[2] (index of last < 4)
     * Iterables.findFirstOrLastIndex(array, n -> n > 9, n -> n > 9);         // OptionalInt.empty() (no match)
     * Iterables.findFirstOrLastIndex(new Integer[0], n -> true, n -> true);  // OptionalInt.empty() (empty array)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param predicateForFirst the predicate to test for the first element.
     * @param predicateForLast the predicate to test for the last element.
     * @return the index of the first element satisfying {@code predicateForFirst} if found, otherwise the index of the last element satisfying {@code predicateForLast} if found, otherwise an empty {@code OptionalInt}.
     * @throws IllegalArgumentException if any of {@code predicateForFirst}, {@code predicateForLast} is {@code null}.
     * @see N#findFirstIndex(Object[], Predicate) N.findFirstIndex(Object[], Predicate)
     * @see N#findLastIndex(Object[], Predicate) N.findLastIndex(Object[], Predicate)
     */
    public static <T> OptionalInt findFirstOrLastIndex(final T[] a, final Predicate<? super T> predicateForFirst, final Predicate<? super T> predicateForLast)
            throws IllegalArgumentException {
        N.checkArgNotNull(predicateForFirst, cs.predicateForFirst);
        N.checkArgNotNull(predicateForLast, cs.predicateForLast);

        if (N.isEmpty(a)) {
            return OptionalInt.empty();
        }

        final OptionalInt res = N.findFirstIndex(a, predicateForFirst);

        return res.isPresent() ? res : N.findLastIndex(a, predicateForLast);
    }

    /**
     * Returns the index of the first element in the provided collection that satisfies the given {@code predicateForFirst},
     * or if no such element is found, returns the index of the last element that satisfies the {@code predicateForLast}.
     * If the collection is {@code null} or doesn't contain any element that satisfies the predicates, it returns an empty {@code OptionalInt}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list = Arrays.asList(1, 2, 3, 4, 5);
     * Iterables.findFirstOrLastIndex(list, n -> n > 2, n -> n < 2);                    // OptionalInt[2] (index of first > 2)
     * Iterables.findFirstOrLastIndex(list, n -> n > 9, n -> n < 4);                    // OptionalInt[2] (index of last < 4)
     * Iterables.findFirstOrLastIndex(list, n -> n > 9, n -> n > 9);                    // OptionalInt.empty() (no match)
     * Iterables.findFirstOrLastIndex(new ArrayList<Integer>(), n -> true, n -> true);  // OptionalInt.empty() (empty)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the collection of elements to evaluate.
     * @param predicateForFirst the predicate to test for the first element.
     * @param predicateForLast the predicate to test for the last element.
     * @return the index of the first element satisfying {@code predicateForFirst} if found, otherwise the index of the last element satisfying {@code predicateForLast} if found, otherwise an empty {@code OptionalInt}.
     * @throws IllegalArgumentException if any of {@code predicateForFirst}, {@code predicateForLast} is {@code null}.
     * @throws ArithmeticException if the matching element's index exceeds {@link Integer#MAX_VALUE}.
     * @see N#findFirstIndex(Collection, Predicate) N.findFirstIndex(Collection, Predicate)
     * @see N#findLastIndex(Collection, Predicate) N.findLastIndex(Collection, Predicate)
     */
    public static <T> OptionalInt findFirstOrLastIndex(final Collection<? extends T> c, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) throws IllegalArgumentException {
        N.checkArgNotNull(predicateForFirst, cs.predicateForFirst);
        N.checkArgNotNull(predicateForLast, cs.predicateForLast);

        if (c == null) {
            return OptionalInt.empty();
        }

        if (c.getClass() == ArrayList.class) {
            return findFirstOrLastIndexArrayList((ArrayList<? extends T>) c, predicateForFirst, predicateForLast);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return findFirstOrLastIndexList((List<? extends T>) c, predicateForFirst, predicateForLast);
        }

        if (isEmptyCollectionFast(c)) {
            return OptionalInt.empty();
        }

        final OptionalInt res = N.findFirstIndex(c, predicateForFirst);

        return res.isPresent() ? res : N.findLastIndex(c, predicateForLast);
    }

    private static <T> OptionalInt findFirstOrLastIndexArrayList(final ArrayList<? extends T> list, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) {
        final int size = list.size();

        for (int i = 0; i < size; i++) {
            if (predicateForFirst.test(list.get(i))) {
                return OptionalInt.of(i);
            }
        }

        for (int i = size - 1; i >= 0; i--) {
            if (predicateForLast.test(list.get(i))) {
                return OptionalInt.of(i);
            }
        }

        return OptionalInt.empty();
    }

    private static <T> OptionalInt findFirstOrLastIndexList(final List<? extends T> list, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) {
        final int size = list.size();

        for (int i = 0; i < size; i++) {
            if (predicateForFirst.test(list.get(i))) {
                return OptionalInt.of(i);
            }
        }

        for (int i = size - 1; i >= 0; i--) {
            if (predicateForLast.test(list.get(i))) {
                return OptionalInt.of(i);
            }
        }

        return OptionalInt.empty();
    }

    /**
     * Returns a pair of {@code Nullable} objects containing the first and last elements in the provided array that satisfy the given {@code predicate}.
     * If the array is {@code null} or doesn't contain any element that satisfies the predicate, it returns a pair of empty {@code Nullable} objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] array = {1, 2, 3, 4, 5};
     * Pair<Nullable<Integer>, Nullable<Integer>> p = Iterables.findFirstAndLast(array, n -> n % 2 == 1);
     * // p.left() => Nullable[1] (first odd), p.right() => Nullable[5] (last odd)
     * Iterables.findFirstAndLast(array, n -> n > 9);
     * // both Nullable.empty() (no match)
     * Iterables.findFirstAndLast(new Integer[0], n -> true);
     * // both Nullable.empty() (empty array)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param predicate the predicate to test for the first and last elements.
     * @return a {@code Pair} whose first value is the first element matching {@code predicate} (or empty {@code Nullable}) and whose second value is the last element matching {@code predicate} (or empty {@code Nullable}).
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #findFirstAndLast(Object[], Predicate, Predicate)
     * @see #findFirstOrLast(Object[], Predicate, Predicate)
     * @see N#findFirst(Object[], Predicate) N.findFirst(Object[], Predicate)
     * @see N#findLast(Object[], Predicate) N.findLast(Object[], Predicate)
     */
    public static <T> Pair<Nullable<T>, Nullable<T>> findFirstAndLast(final T[] a, final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (N.isEmpty(a)) {
            return Pair.of(Nullable.empty(), Nullable.empty());
        }

        final int len = a.length;

        for (int i = 0; i < len; i++) {
            final T e = a[i];

            if (predicate.test(e)) {
                final Nullable<T> first = Nullable.of(e);

                for (int j = len - 1; j > i; j--) {
                    final T lastElem = a[j];

                    if (predicate.test(lastElem)) {
                        return Pair.of(first, Nullable.of(lastElem));
                    }
                }

                return Pair.of(first, first);
            }
        }

        return Pair.of(Nullable.empty(), Nullable.empty());
    }

    /**
     * Returns a pair of {@code Nullable} objects containing the first and last elements in the provided array that satisfy the given predicates.
     * If the array is {@code null} or doesn't contain any element that satisfies the predicates, it returns a pair of empty {@code Nullable} objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] array = {1, 2, 3, 4, 5};
     * Pair<Nullable<Integer>, Nullable<Integer>> p = Iterables.findFirstAndLast(array, n -> n < 3, n -> n > 3);
     * // p.left() => Nullable[1] (first < 3), p.right() => Nullable[5] (last > 3)
     * Iterables.findFirstAndLast(array, n -> n > 9, n -> n > 9);
     * // both Nullable.empty() (no match)
     * Iterables.findFirstAndLast(new Integer[0], n -> true, n -> true);
     * // both Nullable.empty() (empty array)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param predicateForFirst the predicate to test for the first element.
     * @param predicateForLast the predicate to test for the last element.
     * @return a {@code Pair} whose first value is the first element matching {@code predicateForFirst} (or empty {@code Nullable}) and whose second value is the last element matching {@code predicateForLast} (or empty {@code Nullable}).
     * @throws IllegalArgumentException if any of {@code predicateForFirst}, {@code predicateForLast} is {@code null}.
     * @see #findFirstAndLast(Object[], Predicate)
     * @see #findFirstOrLast(Object[], Predicate, Predicate)
     * @see N#findFirst(Object[], Predicate) N.findFirst(Object[], Predicate)
     * @see N#findLast(Object[], Predicate) N.findLast(Object[], Predicate)
     */
    public static <T> Pair<Nullable<T>, Nullable<T>> findFirstAndLast(final T[] a, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) throws IllegalArgumentException {
        N.checkArgNotNull(predicateForFirst, cs.predicateForFirst);
        N.checkArgNotNull(predicateForLast, cs.predicateForLast);

        if (N.isEmpty(a)) {
            return Pair.of(Nullable.empty(), Nullable.empty());
        }

        return Pair.of(N.findFirst(a, predicateForFirst), N.findLast(a, predicateForLast));
    }

    /**
     * Returns a pair of {@code Nullable} objects containing the first and last elements in the provided collection that satisfy the given {@code predicate}.
     * If the collection is {@code null} or doesn't contain any element that satisfies the predicate, it returns a pair of empty {@code Nullable} objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list = Arrays.asList(1, 2, 3, 4, 5);
     * Pair<Nullable<Integer>, Nullable<Integer>> p = Iterables.findFirstAndLast(list, n -> n % 2 == 1);
     * // p.left() => Nullable[1] (first odd), p.right() => Nullable[5] (last odd)
     * Iterables.findFirstAndLast(list, n -> n > 9);
     * // both Nullable.empty() (no match)
     * Iterables.findFirstAndLast(new ArrayList<Integer>(), n -> true);
     * // both Nullable.empty() (empty)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the collection of elements to evaluate.
     * @param predicate the predicate to test for the first and last elements.
     * @return a {@code Pair} whose first value is the first element matching {@code predicate} (or empty {@code Nullable}) and whose second value is the last element matching {@code predicate} (or empty {@code Nullable}).
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #findFirstAndLast(Collection, Predicate, Predicate)
     * @see #findFirstOrLast(Collection, Predicate, Predicate)
     * @see N#findFirst(Iterable, Predicate) N.findFirst(Iterable, Predicate)
     * @see N#findLast(Iterable, Predicate) N.findLast(Iterable, Predicate)
     */
    @SuppressWarnings("deprecation")
    public static <T> Pair<Nullable<T>, Nullable<T>> findFirstAndLast(final Collection<? extends T> c, final Predicate<? super T> predicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (c == null) {
            return Pair.of(Nullable.empty(), Nullable.empty());
        }

        if (c.getClass() == ArrayList.class) {
            return findFirstAndLastArrayList((ArrayList<? extends T>) c, predicate);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return findFirstAndLastList((List<? extends T>) c, predicate);
        }

        if (isEmptyCollectionFast(c)) {
            return Pair.of(Nullable.empty(), Nullable.empty());
        }

        // Compact sources support a reverse search without expanding the intervening occurrences.
        if (!(c instanceof SequencedCollection) && !N.hasCompactOccurrences(N.occurrenceSource(c))) {
            return findFirstAndLastSinglePass(c, predicate);
        }

        final Nullable<T> first = N.findFirst(c, predicate);

        if (first.isEmpty()) {
            return Pair.of(Nullable.empty(), Nullable.empty());
        }

        return Pair.of(first, N.findLast(c, predicate));
    }

    private static <T> Pair<Nullable<T>, Nullable<T>> findFirstAndLastSinglePass(final Collection<? extends T> c, final Predicate<? super T> predicate) {
        // For collections without O(1) reverse access (e.g. HashSet, SetView, Queue), a single forward pass
        // avoids N.findLast's O(n) toArray() snapshot allocation and second full traversal.
        final Iterator<? extends T> iter = c.iterator();

        while (iter.hasNext()) {
            final T e = iter.next();

            if (predicate.test(e)) {
                final Nullable<T> first = Nullable.of(e);
                T lastElem = null;
                boolean foundLast = false;

                while (iter.hasNext()) {
                    final T next = iter.next();

                    if (predicate.test(next)) {
                        lastElem = next;
                        foundLast = true;
                    }
                }

                return Pair.of(first, foundLast ? Nullable.of(lastElem) : first);
            }
        }

        return Pair.of(Nullable.empty(), Nullable.empty());
    }

    private static <T> Pair<Nullable<T>, Nullable<T>> findFirstAndLastArrayList(final ArrayList<? extends T> list, final Predicate<? super T> predicate) {
        final int size = list.size();

        for (int i = 0; i < size; i++) {
            final T e = list.get(i);

            if (predicate.test(e)) {
                final Nullable<T> first = Nullable.of(e);

                for (int j = size - 1; j > i; j--) {
                    final T lastElem = list.get(j);

                    if (predicate.test(lastElem)) {
                        return Pair.of(first, Nullable.of(lastElem));
                    }
                }

                return Pair.of(first, first);
            }
        }

        return Pair.of(Nullable.empty(), Nullable.empty());
    }

    private static <T> Pair<Nullable<T>, Nullable<T>> findFirstAndLastList(final List<? extends T> list, final Predicate<? super T> predicate) {
        final int size = list.size();

        for (int i = 0; i < size; i++) {
            final T e = list.get(i);

            if (predicate.test(e)) {
                final Nullable<T> first = Nullable.of(e);

                for (int j = size - 1; j > i; j--) {
                    final T lastElem = list.get(j);

                    if (predicate.test(lastElem)) {
                        return Pair.of(first, Nullable.of(lastElem));
                    }
                }

                return Pair.of(first, first);
            }
        }

        return Pair.of(Nullable.empty(), Nullable.empty());
    }

    /**
     * Returns a pair of {@code Nullable} objects containing the first and last elements in the provided collection that satisfy the given predicates.
     * If the collection is {@code null} or doesn't contain any element that satisfies the predicates, it returns a pair of empty {@code Nullable} objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list = Arrays.asList(1, 2, 3, 4, 5);
     * Pair<Nullable<Integer>, Nullable<Integer>> p = Iterables.findFirstAndLast(list, n -> n < 3, n -> n > 3);
     * // p.left() => Nullable[1] (first < 3), p.right() => Nullable[5] (last > 3)
     * Iterables.findFirstAndLast(list, n -> n > 9, n -> n > 9);
     * // both Nullable.empty() (no match)
     * Iterables.findFirstAndLast(new ArrayList<Integer>(), n -> true, n -> true);
     * // both Nullable.empty() (empty)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the collection of elements to evaluate.
     * @param predicateForFirst the predicate to test for the first element.
     * @param predicateForLast the predicate to test for the last element.
     * @return a {@code Pair} whose first value is the first element matching {@code predicateForFirst} (or empty {@code Nullable}) and whose second value is the last element matching {@code predicateForLast} (or empty {@code Nullable}).
     * @throws IllegalArgumentException if any of {@code predicateForFirst}, {@code predicateForLast} is {@code null}.
     * @see #findFirstAndLast(Collection, Predicate)
     * @see #findFirstOrLast(Collection, Predicate, Predicate)
     * @see N#findFirst(Iterable, Predicate) N.findFirst(Iterable, Predicate)
     * @see N#findLast(Iterable, Predicate) N.findLast(Iterable, Predicate)
     */
    public static <T> Pair<Nullable<T>, Nullable<T>> findFirstAndLast(final Collection<? extends T> c, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) throws IllegalArgumentException {
        N.checkArgNotNull(predicateForFirst, cs.predicateForFirst);
        N.checkArgNotNull(predicateForLast, cs.predicateForLast);

        if (c == null) {
            return Pair.of(Nullable.empty(), Nullable.empty());
        }

        if (c.getClass() == ArrayList.class) {
            return findFirstAndLastArrayList((ArrayList<? extends T>) c, predicateForFirst, predicateForLast);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return findFirstAndLastList((List<? extends T>) c, predicateForFirst, predicateForLast);
        }

        if (isEmptyCollectionFast(c)) {
            return Pair.of(Nullable.empty(), Nullable.empty());
        }

        return Pair.of(N.findFirst(c, predicateForFirst), N.findLast(c, predicateForLast));
    }

    private static <T> Pair<Nullable<T>, Nullable<T>> findFirstAndLastArrayList(final ArrayList<? extends T> list, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) {
        final int size = list.size();

        if (size == 0) {
            return Pair.of(Nullable.empty(), Nullable.empty());
        }

        Nullable<T> first = Nullable.empty();

        for (int i = 0; i < size; i++) {
            final T e = list.get(i);

            if (predicateForFirst.test(e)) {
                first = Nullable.of(e);
                break;
            }
        }

        Nullable<T> last = Nullable.empty();

        for (int i = size - 1; i >= 0; i--) {
            final T e = list.get(i);

            if (predicateForLast.test(e)) {
                last = Nullable.of(e);
                break;
            }
        }

        return Pair.of(first, last);
    }

    private static <T> Pair<Nullable<T>, Nullable<T>> findFirstAndLastList(final List<? extends T> list, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) {
        final int size = list.size();

        if (size == 0) {
            return Pair.of(Nullable.empty(), Nullable.empty());
        }

        Nullable<T> first = Nullable.empty();

        for (int i = 0; i < size; i++) {
            final T e = list.get(i);

            if (predicateForFirst.test(e)) {
                first = Nullable.of(e);
                break;
            }
        }

        Nullable<T> last = Nullable.empty();

        for (int i = size - 1; i >= 0; i--) {
            final T e = list.get(i);

            if (predicateForLast.test(e)) {
                last = Nullable.of(e);
                break;
            }
        }

        return Pair.of(first, last);
    }

    /**
     * Returns a pair of OptionalInt objects containing the indices of the first and last elements in the provided array that satisfy the given {@code predicate}.
     * If the array is {@code null} or doesn't contain any element that satisfies the predicate, it returns a pair of empty {@code OptionalInt} objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] array = {1, 2, 3, 4, 5};
     * Pair<OptionalInt, OptionalInt> p = Iterables.findFirstAndLastIndex(array, n -> n % 2 == 1);
     * // p.left() => OptionalInt[0] (index of first odd), p.right() => OptionalInt[4] (index of last odd)
     * Iterables.findFirstAndLastIndex(array, n -> n > 9);
     * // both OptionalInt.empty() (no match)
     * Iterables.findFirstAndLastIndex(new Integer[0], n -> true);
     * // both OptionalInt.empty() (empty array)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param predicate the predicate to test for the first and last elements.
     * @return a {@code Pair} whose first value is the index of the first element matching {@code predicate} (or empty {@code OptionalInt}) and whose second value is the index of the last element matching {@code predicate} (or empty {@code OptionalInt}).
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #findFirstAndLastIndex(Object[], Predicate, Predicate)
     * @see #findFirstOrLastIndex(Object[], Predicate, Predicate)
     * @see N#findFirstIndex(Object[], Predicate) N.findFirstIndex(Object[], Predicate)
     * @see N#findLastIndex(Object[], Predicate) N.findLastIndex(Object[], Predicate)
     */
    public static <T> Pair<OptionalInt, OptionalInt> findFirstAndLastIndex(final T[] a, final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (N.isEmpty(a)) {
            return Pair.of(OptionalInt.empty(), OptionalInt.empty());
        }

        final int len = a.length;

        for (int i = 0; i < len; i++) {
            if (predicate.test(a[i])) {
                final OptionalInt first = OptionalInt.of(i);

                for (int j = len - 1; j > i; j--) {
                    if (predicate.test(a[j])) {
                        return Pair.of(first, OptionalInt.of(j));
                    }
                }

                return Pair.of(first, first);
            }
        }

        return Pair.of(OptionalInt.empty(), OptionalInt.empty());
    }

    /**
     * Returns a pair of OptionalInt objects containing the indices of the first and last elements in the provided array that satisfy the given predicates.
     * If the array is {@code null} or doesn't contain any element that satisfies the predicates, it returns a pair of empty {@code OptionalInt} objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] array = {1, 2, 3, 4, 5};
     * Pair<OptionalInt, OptionalInt> p = Iterables.findFirstAndLastIndex(array, n -> n < 3, n -> n > 3);
     * // p.left() => OptionalInt[0] (index of first < 3), p.right() => OptionalInt[4] (index of last > 3)
     * Iterables.findFirstAndLastIndex(array, n -> n > 9, n -> n > 9);
     * // both OptionalInt.empty() (no match)
     * Iterables.findFirstAndLastIndex(new Integer[0], n -> true, n -> true);
     * // both OptionalInt.empty() (empty array)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array of elements to evaluate.
     * @param predicateForFirst the predicate to test for the first element.
     * @param predicateForLast the predicate to test for the last element.
     * @return a {@code Pair} whose first value is the index of the first element matching {@code predicateForFirst} (or empty {@code OptionalInt}) and whose second value is the index of the last element matching {@code predicateForLast} (or empty {@code OptionalInt}).
     * @throws IllegalArgumentException if any of {@code predicateForFirst}, {@code predicateForLast} is {@code null}.
     * @see #findFirstAndLastIndex(Object[], Predicate)
     * @see #findFirstOrLastIndex(Object[], Predicate, Predicate)
     * @see N#findFirstIndex(Object[], Predicate) N.findFirstIndex(Object[], Predicate)
     * @see N#findLastIndex(Object[], Predicate) N.findLastIndex(Object[], Predicate)
     */
    public static <T> Pair<OptionalInt, OptionalInt> findFirstAndLastIndex(final T[] a, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) throws IllegalArgumentException {
        N.checkArgNotNull(predicateForFirst, cs.predicateForFirst);
        N.checkArgNotNull(predicateForLast, cs.predicateForLast);

        if (N.isEmpty(a)) {
            return Pair.of(OptionalInt.empty(), OptionalInt.empty());
        }

        return Pair.of(N.findFirstIndex(a, predicateForFirst), N.findLastIndex(a, predicateForLast));
    }

    /**
     * Returns a pair of OptionalInt objects containing the indices of the first and last elements in the provided collection that satisfy the given {@code predicate}.
     * If the collection is {@code null} or doesn't contain any element that satisfies the predicate, it returns a pair of empty {@code OptionalInt} objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list = Arrays.asList(1, 2, 3, 4, 5);
     * Pair<OptionalInt, OptionalInt> p = Iterables.findFirstAndLastIndex(list, n -> n % 2 == 1);
     * // p.left() => OptionalInt[0] (index of first odd), p.right() => OptionalInt[4] (index of last odd)
     * Iterables.findFirstAndLastIndex(list, n -> n > 9);
     * // both OptionalInt.empty() (no match)
     * Iterables.findFirstAndLastIndex(new ArrayList<Integer>(), n -> true);
     * // both OptionalInt.empty() (empty)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the collection of elements to evaluate.
     * @param predicate the predicate to test for the first and last elements.
     * @return a {@code Pair} whose first value is the index of the first element matching {@code predicate} (or empty {@code OptionalInt}) and whose second value is the index of the last element matching {@code predicate} (or empty {@code OptionalInt}).
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws ArithmeticException if a matching element's index exceeds {@link Integer#MAX_VALUE}.
     * @see #findFirstAndLastIndex(Collection, Predicate, Predicate)
     * @see #findFirstOrLastIndex(Collection, Predicate, Predicate)
     * @see N#findFirstIndex(Collection, Predicate) N.findFirstIndex(Collection, Predicate)
     * @see N#findLastIndex(Collection, Predicate) N.findLastIndex(Collection, Predicate)
     */
    public static <T> Pair<OptionalInt, OptionalInt> findFirstAndLastIndex(final Collection<? extends T> c, final Predicate<? super T> predicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (c == null) {
            return Pair.of(OptionalInt.empty(), OptionalInt.empty());
        }

        if (c.getClass() == ArrayList.class) {
            return findFirstAndLastIndexArrayList((ArrayList<? extends T>) c, predicate);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return findFirstAndLastIndexList((List<? extends T>) c, predicate);
        }

        if (isEmptyCollectionFast(c)) {
            return Pair.of(OptionalInt.empty(), OptionalInt.empty());
        }

        // Compact sources support a reverse search without expanding the intervening occurrences.
        if (!(c instanceof SequencedCollection) && !N.hasCompactOccurrences(N.occurrenceSource(c))) {
            return findFirstAndLastIndexSinglePass(c, predicate, 0L);
        }

        final OptionalInt first = N.findFirstIndex(c, predicate);

        if (first.isEmpty()) {
            return Pair.of(OptionalInt.empty(), OptionalInt.empty());
        }

        return Pair.of(first, N.findLastIndex(c, predicate));
    }

    // Package-private startIndex parameter lets unit tests verify fail-fast > Integer.MAX_VALUE overflow without 2^31 iterations.
    static <T> Pair<OptionalInt, OptionalInt> findFirstAndLastIndexSinglePass(final Collection<? extends T> c, final Predicate<? super T> predicate,
            final long startIndex) {
        // For collections without O(1) reverse access (e.g. HashSet, SetView, Queue), a single forward pass
        // avoids N.findLastIndex's O(n) toArray() snapshot allocation and second full traversal.
        final Iterator<? extends T> iter = c.iterator();
        long idx = startIndex;

        while (iter.hasNext()) {
            if (predicate.test(iter.next())) {
                // Fail fast as soon as any matching index exceeds Integer.MAX_VALUE, matching N.findFirstIndex.
                final int firstIdx = Numbers.toIntExact(idx);
                int lastIdx = firstIdx;
                idx++;

                while (iter.hasNext()) {
                    if (predicate.test(iter.next())) {
                        lastIdx = Numbers.toIntExact(idx);
                    }

                    idx++;
                }

                final OptionalInt first = OptionalInt.of(firstIdx);
                return Pair.of(first, lastIdx == firstIdx ? first : OptionalInt.of(lastIdx));
            }

            idx++;
        }

        return Pair.of(OptionalInt.empty(), OptionalInt.empty());
    }

    private static <T> Pair<OptionalInt, OptionalInt> findFirstAndLastIndexArrayList(final ArrayList<? extends T> list, final Predicate<? super T> predicate) {
        final int size = list.size();

        for (int i = 0; i < size; i++) {
            if (predicate.test(list.get(i))) {
                final OptionalInt first = OptionalInt.of(i);

                for (int j = size - 1; j > i; j--) {
                    if (predicate.test(list.get(j))) {
                        return Pair.of(first, OptionalInt.of(j));
                    }
                }

                return Pair.of(first, first);
            }
        }

        return Pair.of(OptionalInt.empty(), OptionalInt.empty());
    }

    private static <T> Pair<OptionalInt, OptionalInt> findFirstAndLastIndexList(final List<? extends T> list, final Predicate<? super T> predicate) {
        final int size = list.size();

        for (int i = 0; i < size; i++) {
            if (predicate.test(list.get(i))) {
                final OptionalInt first = OptionalInt.of(i);

                for (int j = size - 1; j > i; j--) {
                    if (predicate.test(list.get(j))) {
                        return Pair.of(first, OptionalInt.of(j));
                    }
                }

                return Pair.of(first, first);
            }
        }

        return Pair.of(OptionalInt.empty(), OptionalInt.empty());
    }

    /**
     * Returns a pair of OptionalInt objects containing the indices of the first and last elements in the provided collection that satisfy the given predicates.
     * If the collection is {@code null} or doesn't contain any element that satisfies the predicates, it returns a pair of empty {@code OptionalInt} objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list = Arrays.asList(1, 2, 3, 4, 5);
     * Pair<OptionalInt, OptionalInt> p = Iterables.findFirstAndLastIndex(list, n -> n < 3, n -> n > 3);
     * // p.left() => OptionalInt[0] (index of first < 3), p.right() => OptionalInt[4] (index of last > 3)
     * Iterables.findFirstAndLastIndex(list, n -> n > 9, n -> n > 9);
     * // both OptionalInt.empty() (no match)
     * Iterables.findFirstAndLastIndex(new ArrayList<Integer>(), n -> true, n -> true);
     * // both OptionalInt.empty() (empty)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the collection of elements to evaluate.
     * @param predicateForFirst the predicate to test for the first element.
     * @param predicateForLast the predicate to test for the last element.
     * @return a {@code Pair} whose first value is the index of the first element matching {@code predicateForFirst} (or empty {@code OptionalInt}) and whose second value is the index of the last element matching {@code predicateForLast} (or empty {@code OptionalInt}).
     * @throws IllegalArgumentException if any of {@code predicateForFirst}, {@code predicateForLast} is {@code null}.
     * @throws ArithmeticException if a matching element's index exceeds {@link Integer#MAX_VALUE}.
     * @see #findFirstAndLastIndex(Collection, Predicate)
     * @see #findFirstOrLastIndex(Collection, Predicate, Predicate)
     * @see N#findFirstIndex(Collection, Predicate) N.findFirstIndex(Collection, Predicate)
     * @see N#findLastIndex(Collection, Predicate) N.findLastIndex(Collection, Predicate)
     */
    public static <T> Pair<OptionalInt, OptionalInt> findFirstAndLastIndex(final Collection<? extends T> c, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) throws IllegalArgumentException {
        N.checkArgNotNull(predicateForFirst, cs.predicateForFirst);
        N.checkArgNotNull(predicateForLast, cs.predicateForLast);

        if (c == null) {
            return Pair.of(OptionalInt.empty(), OptionalInt.empty());
        }

        if (c.getClass() == ArrayList.class) {
            return findFirstAndLastIndexArrayList((ArrayList<? extends T>) c, predicateForFirst, predicateForLast);
        }

        if (InternalUtil.isIndexReadable(c)) {
            return findFirstAndLastIndexList((List<? extends T>) c, predicateForFirst, predicateForLast);
        }

        if (isEmptyCollectionFast(c)) {
            return Pair.of(OptionalInt.empty(), OptionalInt.empty());
        }

        return Pair.of(N.findFirstIndex(c, predicateForFirst), N.findLastIndex(c, predicateForLast));
    }

    private static <T> Pair<OptionalInt, OptionalInt> findFirstAndLastIndexArrayList(final ArrayList<? extends T> list,
            final Predicate<? super T> predicateForFirst, final Predicate<? super T> predicateForLast) {
        final int size = list.size();

        if (size == 0) {
            return Pair.of(OptionalInt.empty(), OptionalInt.empty());
        }

        OptionalInt first = OptionalInt.empty();

        for (int i = 0; i < size; i++) {
            if (predicateForFirst.test(list.get(i))) {
                first = OptionalInt.of(i);
                break;
            }
        }

        OptionalInt last = OptionalInt.empty();

        for (int i = size - 1; i >= 0; i--) {
            if (predicateForLast.test(list.get(i))) {
                last = OptionalInt.of(i);
                break;
            }
        }

        return Pair.of(first, last);
    }

    private static <T> Pair<OptionalInt, OptionalInt> findFirstAndLastIndexList(final List<? extends T> list, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) {
        final int size = list.size();

        if (size == 0) {
            return Pair.of(OptionalInt.empty(), OptionalInt.empty());
        }

        OptionalInt first = OptionalInt.empty();

        for (int i = 0; i < size; i++) {
            if (predicateForFirst.test(list.get(i))) {
                first = OptionalInt.of(i);
                break;
            }
        }

        OptionalInt last = OptionalInt.empty();

        for (int i = size - 1; i >= 0; i--) {
            if (predicateForLast.test(list.get(i))) {
                last = OptionalInt.of(i);
                break;
            }
        }

        return Pair.of(first, last);
    }

    /**
     * Fills every slot of the specified array with values provided by the specified supplier.
     * If the array is {@code null} or empty, this method does nothing.
     *
     * <p>Note: these array-filling overloads live in {@code Iterables} rather than {@code N} because adding them to {@code N}
     * would make calls ambiguous with {@link N#fill(Object[], Object) N.fill(Object[], Object)} whenever the element type is itself a {@code Supplier}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] a = new String[3];
     * Iterables.fill(a, () -> "x");          // a is ["x", "x", "x"]
     *
     * Integer[] b = new Integer[4];
     * int[] counter = {0};
     * Iterables.fill(b, () -> ++counter[0]);        // b is [1, 2, 3, 4]
     *
     * Iterables.fill(new String[0], () -> "x");    // no change (empty array)
     * Iterables.fill((String[]) null, () -> "x");  // no change (null array)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param a the array to be filled. If {@code null} or empty, no action is taken.
     * @param supplier the non-null provider of the value to fill each slot; called once per element.
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws ArrayStoreException if a value returned by {@code supplier} cannot be stored in the runtime component type of {@code a}.
     * @see Arrays#fill(Object[], Object)
     * @see N#setAll(Object[], IntFunction)
     * @see N#replaceAll(Object[], UnaryOperator)
     * @see N#fill(Object[], Object) N.fill(Object[], Object)
     * @see N#fill(Object[], int, int, Object) N.fill(Object[], int, int, Object)
     * @see Fn#s(com.landawn.abacus.util.function.Supplier)
     * @see Fn#s(Object, java.util.function.Function)
     * @see Suppliers#of(com.landawn.abacus.util.function.Supplier)
     * @see Suppliers#of(Object, com.landawn.abacus.util.function.Function)
     */
    @Beta
    public static <T> void fill(final T[] a, final Supplier<? extends T> supplier) throws IllegalArgumentException, ArrayStoreException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (N.isEmpty(a)) {
            return;
        }

        for (int i = 0, len = a.length; i < len; i++) {
            a[i] = supplier.get();
        }
    }

    /**
     * Fills the specified array with values provided by the specified supplier from {@code fromIndex} (inclusive) to {@code toIndex} (exclusive).
     * If {@code fromIndex == toIndex}, this method does nothing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] a = {"a", "b", "c", "d"};
     * Iterables.fill(a, 1, 3, () -> "x");  // a is ["a", "x", "x", "d"]
     * Iterables.fill(a, 2, 2, () -> "y");  // a is unchanged (empty range)
     * Iterables.fill(a, 0, 5, () -> "z");  // throws IndexOutOfBoundsException (toIndex > length)
     * }</pre>
     *
     * @param <T> the type of elements in the array.
     * @param a the array to be filled.
     * @param fromIndex the start index of the range to fill (inclusive).
     * @param toIndex the end index of the range to fill (exclusive).
     * @param supplier the non-null provider of the value to fill each slot; called once per element.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex} exceeds the input size (zero for a null input).
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws ArrayStoreException if a value returned by {@code supplier} cannot be stored in the runtime component type of {@code a}.
     * @see Arrays#fill(Object[], int, int, Object)
     * @see N#fill(Object[], Object) N.fill(Object[], Object)
     * @see N#fill(Object[], int, int, Object) N.fill(Object[], int, int, Object)
     * @see Fn#s(com.landawn.abacus.util.function.Supplier)
     * @see Fn#s(Object, java.util.function.Function)
     * @see Suppliers#of(com.landawn.abacus.util.function.Supplier)
     * @see Suppliers#of(Object, com.landawn.abacus.util.function.Function)
     */
    @Beta
    public static <T> void fill(final T[] a, final int fromIndex, final int toIndex, final Supplier<? extends T> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, ArrayStoreException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(a));
        N.checkArgNotNull(supplier, cs.supplier);

        if (fromIndex == toIndex) {
            return;
        }

        for (int i = fromIndex; i < toIndex; i++) {
            a[i] = supplier.get();
        }
    }

    /**
     * Fills the specified list with values provided by the specified supplier.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = new ArrayList<>(Arrays.asList("a", "b", "c"));
     * Iterables.fill(list, () -> "x");
     * // list => ["x", "x", "x"]
     *
     * List<Integer> numbers = new ArrayList<>(Arrays.asList(0, 0, 0, 0));
     * AtomicInteger counter = new AtomicInteger(1);
     * Iterables.fill(numbers, counter::getAndIncrement);
     * // numbers => [1, 2, 3, 4]
     * }</pre>
     *
     * @param <T> the type of elements in the list.
     * @param list the list to be filled. Must support {@link List#set(int, Object)}.
     * @param supplier the non-null provider of the value to fill each slot; called once per element.
     * @throws IllegalArgumentException if {@code list} is {@code null}, or if {@code supplier} is {@code null}.
     * @throws UnsupportedOperationException if {@code list} does not support {@code set} - an unmodifiable list,
     *         for instance. As with {@link java.util.Collections#fill(List, Object)}, the list may have been
     *         partially filled before the exception was raised.
     * @see N#fill(List, Object) N.fill(List, Object)
     * @see N#fill(List, int, int, Object) N.fill(List, int, int, Object)
     * @see N#setAll(List, java.util.function.IntFunction)
     * @see N#replaceAll(List, java.util.function.UnaryOperator)
     * @see N#padLeft(List, int, Object) N.padLeft(List, int, Object)
     * @see N#padRight(List, int, Object) N.padRight(List, int, Object)
     * @see Fn#s(com.landawn.abacus.util.function.Supplier)
     * @see Fn#s(Object, java.util.function.Function)
     * @see Suppliers#of(com.landawn.abacus.util.function.Supplier)
     * @see Suppliers#of(Object, com.landawn.abacus.util.function.Function)
     */
    @Beta
    public static <T> void fill(final List<? super T> list, final Supplier<? extends T> supplier)
            throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(list, cs.list);
        N.checkArgNotNull(supplier, cs.supplier);

        fill(list, 0, list.size(), supplier);
    }

    /**
     * Fills the specified list with values provided by the specified supplier from the specified start index to the specified end index.
     * The list will be extended automatically if the size of the list is less than the specified toIndex.
     * Only the slots in {@code [fromIndex, toIndex)} are populated from the supplier; when {@code fromIndex > list.size()}
     * the gap between the current size and {@code fromIndex} is padded with {@code null}, consistent with {@link N#fill(List, int, int, Object) N.fill(List, int, int, Object)}.
     *
     * <p>Unlike {@link N#fill(List, int, int, Object) N.fill(List, int, int, Object)}, which appends the new elements before overwriting any existing
     * one (so a list that cannot grow is left unchanged), this overload deliberately fills the existing part of the
     * range first and appends afterwards, so that {@code supplier} is called in index order - growing first would hand
     * the appended slots the earlier supplier values. A fixed-size list is therefore filled in place before the
     * extension fails with {@code UnsupportedOperationException} (see below).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = new ArrayList<>(Arrays.asList("a", "b", "c", "d", "e"));
     * Iterables.fill(list, 1, 4, () -> "x");
     * // list => ["a", "x", "x", "x", "e"]
     *
     * List<Integer> numbers = new ArrayList<>(Arrays.asList(0, 0, 0));
     * Iterables.fill(numbers, 2, 5, () -> 99);
     * // numbers => [0, 0, 99, 99, 99] (index 2 overwritten, then list extended to toIndex)
     *
     * List<Integer> withGap = new ArrayList<>(Arrays.asList(1, 2));
     * Iterables.fill(withGap, 3, 5, () -> 9);
     * // withGap => [1, 2, null, 9, 9] (gap [2, 3) padded with null)
     * }</pre>
     *
     * @param <T> the type of elements in the list.
     * @param list the list to be filled.
     * @param fromIndex the starting index (inclusive) to begin filling.
     * @param toIndex the ending index (exclusive) to stop filling. May exceed {@code list.size()}, in which case the list is extended.
     * @param supplier the non-null provider of the value to fill each slot; called once per element.
     * @throws IllegalArgumentException if {@code list} is {@code null}, or if {@code supplier} is {@code null}.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0} or {@code fromIndex > toIndex}; the list may be extended when {@code toIndex} exceeds its current size.
     * @throws UnsupportedOperationException if {@code list} does not support the operations this range needs:
     *         {@code set} for existing elements in the range, and {@code add} when {@code toIndex} exceeds the current size - so a
     *         fixed-size list such as {@link java.util.Arrays#asList(Object...)} is filled in place but cannot be
     *         extended. As with {@link java.util.Collections#fill(List, Object)}, the list may have been partially
     *         filled before the exception was raised.
     * @see N#fill(List, Object) N.fill(List, Object)
     * @see N#fill(List, int, int, Object) N.fill(List, int, int, Object)
     * @see N#setAll(List, java.util.function.IntFunction)
     * @see N#replaceAll(List, java.util.function.UnaryOperator)
     * @see N#padLeft(List, int, Object) N.padLeft(List, int, Object)
     * @see N#padRight(List, int, Object) N.padRight(List, int, Object)
     * @see Fn#s(com.landawn.abacus.util.function.Supplier)
     * @see Fn#s(Object, java.util.function.Function)
     * @see Suppliers#of(com.landawn.abacus.util.function.Supplier)
     * @see Suppliers#of(Object, com.landawn.abacus.util.function.Function)
     */
    @Beta
    public static <T> void fill(final List<? super T> list, final int fromIndex, final int toIndex, final Supplier<? extends T> supplier)
            throws IllegalArgumentException, IndexOutOfBoundsException, UnsupportedOperationException {
        N.checkArgNotNull(list, cs.list);

        // Not N.checkFromToIndex(fromIndex, toIndex, len): toIndex may legitimately exceed list.size()
        // (the list is extended), so there is no upper bound to check against. Passing Integer.MAX_VALUE
        // as the length would report it back as "out-of-bounds for length 2147483647", which is nonsense
        // to a caller holding a two-element list.
        if (fromIndex < 0 || fromIndex > toIndex) {
            throw new IndexOutOfBoundsException("Index range [" + fromIndex + ", " + toIndex + ") is invalid: expected 0 <= fromIndex <= toIndex");
        }

        N.checkArgNotNull(supplier, cs.supplier);

        final int size = list.size();

        if (size < toIndex) {
            if (fromIndex < size) {
                // The in-place prefix goes through the in-range branch below (a ListIterator for a large
                // non-RandomAccess list), not a per-index set(i, ..) loop, which is quadratic on a LinkedList.
                fill(list, fromIndex, size, supplier);
            }

            final boolean arrayList = list.getClass() == ArrayList.class;

            if (arrayList && fromIndex > size) {
                ((ArrayList<?>) list).ensureCapacity(toIndex <= MAX_INITIAL_FILL ? toIndex : fromIndex);
            }

            // Only padding is callback-free. Each supplier invocation can observe
            // all preceding writes, and if it fails that prefix remains visible.
            if (fromIndex - size > 1 && list.getClass() == CopyOnWriteArrayList.class) {
                list.addAll(Collections.nCopies(fromIndex - size, null));
            } else {
                for (int i = size; i < fromIndex; i++) {
                    list.add(null);
                }
            }

            for (int i = 0, len = toIndex - list.size(); i < len; i++) {
                final T value = supplier.get();

                // With no gap, the first supplier can fail without changing the
                // list or invalidating its iterators through ensureCapacity.
                if (i == 0 && arrayList && fromIndex <= size && toIndex <= MAX_INITIAL_FILL) {
                    ((ArrayList<?>) list).ensureCapacity(toIndex);
                }

                list.add(value);
            }
        } else {
            if (size < N.FILL_THRESHOLD || toIndex - fromIndex <= 1 || list instanceof RandomAccess) {
                for (int i = fromIndex; i < toIndex; i++) {
                    list.set(i, supplier.get());
                }
            } else {
                final ListIterator<? super T> itr = list.listIterator(fromIndex);

                for (int i = fromIndex; i < toIndex; i++) {
                    itr.next();

                    itr.set(supplier.get());
                }
            }
        }
    }

    /**
     * Copies all the elements from the source list into the destination list.
     * After the operation, the index of each copied element in the destination list
     * will be identical to its index in the source list. The destination list must
     * be at least as long as the source list. If it is longer, the remaining elements
     * in the destination list are unaffected.
     *
     * <p>The copy takes linear time with ordinary array and linked lists. For standard
     * {@link CopyOnWriteArrayList} destinations and known sources such as an {@link ArrayList}
     * or {@link LinkedList}, one replacement publishes all changes. A custom source or view
     * can require a separate array copy for each changed slot.</p>
     *
     * <p><b>Note on argument order:</b> unlike {@link java.util.Collections#copy(List, List)},
     * which takes the destination first ({@code copy(dest, src)}), this method takes the
     * <i>source</i> first ({@code copyInto(src, dest)}), matching the "copy src into dest" reading.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> src = Arrays.asList("a", "b", "c");
     * List<String> dest = new ArrayList<>(Arrays.asList("x", "y", "z", "w"));
     * Iterables.copyInto(src, dest);
     * // dest => ["a", "b", "c", "w"]
     *
     * List<Integer> numbers = Arrays.asList(1, 2, 3);
     * List<Integer> target = new ArrayList<>(Arrays.asList(0, 0, 0));
     * Iterables.copyInto(numbers, target);
     * // target => [1, 2, 3]
     * }</pre>
     *
     * <p>If {@code source} is {@code null} or empty, this method does nothing and {@code destination} is left unchanged.</p>
     *
     * @param <T> the type of the elements.
     * @param source the source list from which elements are to be copied. May be {@code null} or empty; in that case the method does nothing.
     * @param destination the destination list into which elements are to be copied. Must not be {@code null}, including when {@code source} is {@code null} or empty.
     * @throws IllegalArgumentException if {@code destination} is {@code null}.
     * @throws IndexOutOfBoundsException if {@code destination.size() < source.size()} (the source does not fit in the destination).
     * @throws UnsupportedOperationException if at least one element is copied and the destination does not support replacing existing elements.
     * @throws ConcurrentModificationException if a copy-on-write range detects an intervening modification.
     * @see #copyInto(List, int, List, int, int)
     * @see java.util.Collections#copy(List, List)
     * @see N#copy(Object[], int, Object[], int, int) N.copy(Object[], int, Object[], int, int)
     */
    public static <T> void copyInto(final List<? extends T> source, final List<? super T> destination)
            throws IllegalArgumentException, IndexOutOfBoundsException, UnsupportedOperationException {
        N.checkArgNotNull(destination, cs.destination);

        if (source == null) {
            return;
        }

        final int srcSize = source.size();

        if (srcSize == 0) {
            return;
        }

        final int destSize = destination.size();

        if (srcSize > destSize) {
            throw new IndexOutOfBoundsException("Source of size " + srcSize + " does not fit in dest of size " + destSize);
        }

        copyIntoUnchecked(source, 0, destination, 0, srcSize);
    }

    // Moved from Class CommonUtil/N to Iterables to avoid ambiguity with N.copy(Object, Collection<String>).
    /**
     * Copies a portion of one list into another. The portion to be copied begins at the index {@code srcPos} in the source list and spans {@code length} elements.
     * The elements are copied into the destination list starting at position {@code destPos}. Both source and destination positions are zero-based.
     * If {@code source} and {@code destination} are the same list <i>object</i> ({@code source == destination}) and the ranges overlap, the source
     * elements are copied as if they were first saved to a temporary list. Like {@link System#arraycopy}, which gives this
     * guarantee only for the same array object, overlap between two <i>different</i> list objects that share storage - for
     * example two {@code subList} views of one backing list - is not detected: the elements are then copied one by one in
     * ascending index order, so a destination range starting after the source range can overwrite source elements before
     * they are read.
     *
     * <p>A standard {@link CopyOnWriteArrayList} can publish the range in one replacement,
     * including for a self-copy. A custom source or view retains element-by-element reads
     * and writes in the order described above.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> src = Arrays.asList("a", "b", "c", "d", "e");
     * List<String> dest = new ArrayList<>(Arrays.asList("x", "y", "z", "w", "v"));
     * Iterables.copyInto(src, 1, dest, 2, 3);
     * // dest => ["x", "y", "b", "c", "d"]
     *
     * List<Integer> numbers = Arrays.asList(10, 20, 30, 40);
     * List<Integer> target = new ArrayList<>(Arrays.asList(0, 0, 0, 0, 0));
     * Iterables.copyInto(numbers, 0, target, 1, 2);
     * // target => [0, 10, 20, 0, 0]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param source the source list from which to copy elements.
     * @param srcPos the starting position (inclusive) in the source list.
     * @param destination the destination list into which to copy elements.
     * @param destPos the starting position (inclusive) in the destination list.
     * @param length the number of elements to be copied. {@code 0} copies no elements, but positions are still validated;
     *               either list may be {@code null} only when its corresponding position is {@code 0}.
     * @throws IllegalArgumentException if {@code length} is negative.
     * @throws IndexOutOfBoundsException if {@code srcPos + length > source.size()} or {@code destPos + length > destination.size()} or either position is negative.
     *         A {@code null} list counts as size {@code 0}, so a {@code null} {@code source} or {@code destination} with {@code length > 0} (or a non-zero position)
     *         also throws this exception.
     * @throws UnsupportedOperationException if at least one element is copied and the destination does not support replacing existing elements.
     * @throws ConcurrentModificationException if a copy-on-write range detects an intervening modification.
     * @see #copyInto(List, List)
     * @see N#copy(Object[], int, Object[], int, int) N.copy(Object[], int, Object[], int, int)
     * @see Collections#copy(List, List)
     */
    public static <T> void copyInto(final List<? extends T> source, final int srcPos, final List<? super T> destination, final int destPos, final int length)
            throws IllegalArgumentException, IndexOutOfBoundsException, UnsupportedOperationException {
        N.checkArgNotNegative(length, cs.length);
        N.checkFromIndexSize(srcPos, length, N.size(source));
        N.checkFromIndexSize(destPos, length, N.size(destination));

        // Positions have been validated, treating a null list as empty; no element access is needed for an empty range.
        if (length == 0) {
            return;
        }

        copyIntoUnchecked(source, srcPos, destination, destPos, length);
    }

    private static <T> void copyIntoUnchecked(final List<? extends T> source, final int srcPos, final List<? super T> destination, final int destPos,
            final int length) {
        // Only skip writes known to have no effect. A view may reject set(), and a subclass can observe it.
        if (source == destination && srcPos == destPos && (source.getClass() == ArrayList.class || source.getClass() == LinkedList.class)) {
            return;
        }

        if (length > 1 && destination.getClass() == CopyOnWriteArrayList.class && (InternalUtil.isIndexReadable(source)
                || source.getClass() == CopyOnWriteArrayList.class || source.getClass() == LinkedList.class || N.isCopiesList(source))) {
            copyIntoCopyOnWrite(source, srcPos, destination, destPos, length);
            return;
        }

        // Forward overlap on the same list: copy in reverse order to avoid overwriting unread source
        // elements in O(1) extra space instead of materializing a snapshot list.
        if (source == destination && destPos > srcPos && destPos < srcPos + length) {
            copyIntoOverlapReverse(source, srcPos, destination, destPos, length);
            return;
        }

        // How to write is decided by the destination alone: a RandomAccess list that supports set(int, E) need not
        // support ListIterator.set (CopyOnWriteArrayList does not), so the source's type must not route the writes
        // through the destination's list iterator.
        if (destination instanceof RandomAccess) {
            copyIntoRandomAccessDest(source, srcPos, destination, destPos, length);
        } else {
            copyIntoSequentialDest(source, srcPos, destination, destPos, length);
        }
    }

    // Restrict this path to sources whose iterators never run application code under
    // the destination's lock. For a self-copy the input iterator captures the original
    // array. An intervening destination change invalidates the range before publication.
    private static <T> void copyIntoCopyOnWrite(final List<? extends T> source, final int srcPos, final List<? super T> destination, final int destPos,
            final int length) {
        if (source == destination && srcPos == destPos) {
            return;
        }

        final List<? super T> range = destination.subList(destPos, destPos + length);
        final ListIterator<? extends T> input = source.listIterator(srcPos);
        final Iterator<?> current = range.iterator();

        // CopyOnWriteArrayList.set retains the backing array when the reference
        // is unchanged. Preserve other live sublists on a no-op copy.
        for (int i = 0; i < length; i++) {
            if (input.next() != current.next()) {
                input.previous();
                final List<? super T> changed = i == 0 ? range : range.subList(i, length);
                changed.replaceAll(ignored -> input.next());
                return;
            }
        }
    }

    private static <T> void copyIntoOverlapReverse(final List<? extends T> source, final int srcPos, final List<? super T> destination, final int destPos,
            final int length) {
        if (destination instanceof RandomAccess) {
            for (int i = length - 1; i >= 0; i--) {
                destination.set(destPos + i, source.get(srcPos + i));
            }
        } else {
            final ListIterator<? extends T> srcIterator = source.listIterator(srcPos + length);
            final ListIterator<? super T> destIterator = destination.listIterator(destPos + length);

            for (int i = 0; i < length; i++) {
                destIterator.previous();
                destIterator.set(srcIterator.previous());
            }
        }
    }

    private static <T> void copyIntoRandomAccessDest(final List<? extends T> source, final int srcPos, final List<? super T> destination, final int destPos,
            final int length) {
        if (source.getClass() == ArrayList.class && destination.getClass() == ArrayList.class) {
            final ArrayList<? extends T> srcList = (ArrayList<? extends T>) source;
            final ArrayList<? super T> dstList = (ArrayList<? super T>) destination;

            for (int i = 0; i < length; i++) {
                dstList.set(destPos + i, srcList.get(srcPos + i));
            }
        } else if (source instanceof RandomAccess) {
            for (int i = 0; i < length; i++) {
                destination.set(destPos + i, source.get(srcPos + i));
            }
        } else {
            final Iterator<? extends T> srcIterator = source.listIterator(srcPos);

            for (int i = 0; i < length; i++) {
                destination.set(destPos + i, srcIterator.next());
            }
        }
    }

    private static <T> void copyIntoSequentialDest(final List<? extends T> source, final int srcPos, final List<? super T> destination, final int destPos,
            final int length) {
        if (source instanceof RandomAccess) {
            final ListIterator<? super T> destIterator = destination.listIterator(destPos);

            for (int i = 0; i < length; i++) {
                destIterator.next();
                destIterator.set(source.get(srcPos + i));
            }
        } else {
            final ListIterator<? extends T> srcIterator = source.listIterator(srcPos);
            final ListIterator<? super T> destIterator = destination.listIterator(destPos);

            for (int i = 0; i < length; i++) {
                destIterator.next();
                destIterator.set(srcIterator.next());
            }
        }
    }

    /**
     * <p>Copied from Google Guava under Apache License v2.0 and may be modified.</p>
     *
     * Returns a reversed view of the specified list. For example, {@code
     * asReversed(Arrays.asList(1, 2, 3))} returns a list containing {@code 3, 2, 1}. The returned
     * list is backed by the input list, so changes in the returned list are reflected in the input list, and
     * vice versa. The returned list supports the optional list operations supported by the input
     * list, with one caveat: the operations it performs through a list iterator - {@code remove(Object)},
     * {@code removeAll}, {@code retainAll}, {@code removeIf}, {@code replaceAll}, {@code sort}, and
     * {@code remove}/{@code set}/{@code add} on its own iterators - write through the input list's
     * {@link ListIterator}, so they throw {@link UnsupportedOperationException} when that iterator is read-only,
     * even if the input list supports the operation itself. A {@link java.util.concurrent.CopyOnWriteArrayList}
     * is such a list: its reversed view supports {@code set(int, E)}, {@code add(int, E)}, {@code remove(int)}
     * and {@code clear()}, but not {@code remove(Object)} of a present element or {@code replaceAll}.
     *
     * <p>The returned list is random-access if the specified list is random access, with one exception:
     * the reversed <i>view</i> of an {@link ImmutableList} never implements {@link RandomAccess}
     * (see {@link ImmutableList#reversed()}), even when the forward list does and positional access
     * therefore remains constant time. A zero- or one-element {@code ImmutableList} that owns its
     * backing storage is returned unchanged and so keeps the marker.</p>
     *
     * <p>Iterators over a {@link CopyOnWriteArrayList} retain the snapshot they started with, including
     * the positions reported by {@link ListIterator#nextIndex()} and {@link ListIterator#previousIndex()}.
     * Its reversed spliterator also uses a single snapshot once traversal begins.</p>
     *
     * <p>Calling {@link List#reversed()} on the view created here returns the original list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(1, 2, 3, 4, 5);
     * List<Integer> reversed = Iterables.asReversed(numbers);
     * // reversed => [5, 4, 3, 2, 1]
     *
     * List<String> words = Arrays.asList("hello", "world", "java");
     * List<String> reversedWords = Iterables.asReversed(words);
     * // reversedWords => ["java", "world", "hello"]
     *
     * // The returned list is a view - changes are reflected in both lists
     * List<Integer> mutable = new ArrayList<>(Arrays.asList(1, 2, 3));
     * List<Integer> reversedView = Iterables.asReversed(mutable);
     * reversedView.set(0, 99);
     * // mutable => [1, 2, 99], reversedView => [99, 2, 1]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param list the non-null list to be reversed.
     * @return a reversed view of the specified list.
     * @throws IllegalArgumentException if {@code list} is {@code null}.
     * @see N#reverse(List) N.reverse(List)
     * @see N#reverse(Collection) N.reverse(Collection)
     * @see N#toReversedList(Collection) N.toReversedList(Collection)
     */
    public static <T> List<T> asReversed(final List<T> list) throws IllegalArgumentException {
        if (list instanceof ImmutableList || list instanceof ReverseList) {
            return list.reversed();
        } else if (list instanceof RandomAccess) {
            return new RandomAccessReverseList<>(list);
        } else {
            return new ReverseList<>(list);
        }
    }

    // Copied from Google Guava under Apache License v2.0 and may be modified.
    private static sealed class ReverseList<T> extends AbstractList<T> permits RandomAccessReverseList {
        private final List<T> forwardList;

        /**
         * @throws IllegalArgumentException if the backing collection is {@code null}.
         */
        ReverseList(final List<T> forwardList) throws IllegalArgumentException {
            this.forwardList = N.checkArgNotNull(forwardList, cs.list);
        }

        @Override
        public final List<T> reversed() {
            return forwardList;
        }

        /**
         * @throws IndexOutOfBoundsException if {@code index < 0} or {@code index >= size()}.
         */
        private int reverseIndex(final int index) throws IndexOutOfBoundsException {
            final int size = size();
            N.checkElementIndex(index, size);

            return (size - 1) - index;
        }

        /**
         * @throws IndexOutOfBoundsException if {@code index < 0} or {@code index > size()}.
         */
        private int reversePosition(final int index) throws IndexOutOfBoundsException {
            final int size = size();
            N.checkPositionIndex(index, size);

            return size - index;
        }

        /**
         * {@inheritDoc}
         * @throws IndexOutOfBoundsException if {@code index < 0} or {@code index > size()}.
         * @throws UnsupportedOperationException if the backing list or its iterator does not support this modification.
         */
        @Override
        public void add(final int index, final T element) throws IndexOutOfBoundsException, UnsupportedOperationException {
            forwardList.add(reversePosition(index), element);
        }

        /**
         * {@inheritDoc}
         * @throws UnsupportedOperationException if the backing list or its iterator does not support this modification.
         */
        @Override
        public void clear() throws UnsupportedOperationException {
            forwardList.clear();
        }

        /**
         * {@inheritDoc}
         * @throws IndexOutOfBoundsException if {@code index < 0} or {@code index >= size()}.
         * @throws UnsupportedOperationException if the backing list or its iterator does not support this modification.
         */
        @Override
        public T remove(final int index) throws IndexOutOfBoundsException, UnsupportedOperationException {
            return forwardList.remove(reverseIndex(index));
        }

        /**
         * {@inheritDoc}
         * @throws IndexOutOfBoundsException if {@code index < 0} or {@code index >= size()}.
         * @throws UnsupportedOperationException if the backing list or its iterator does not support this modification.
         */
        @Override
        public T set(final int index, final T element) throws IndexOutOfBoundsException, UnsupportedOperationException {
            return forwardList.set(reverseIndex(index), element);
        }

        /**
         * {@inheritDoc}
         * @throws IndexOutOfBoundsException if {@code index < 0} or {@code index >= size()}.
         */
        @Override
        public T get(final int index) throws IndexOutOfBoundsException {
            return forwardList.get(reverseIndex(index));
        }

        @Override
        public int size() {
            return forwardList.size();
        }

        @Override
        public boolean isEmpty() {
            return forwardList.isEmpty();
        }

        @Override
        public boolean contains(final Object o) {
            return forwardList.contains(o);
        }

        @Override
        public int indexOf(final Object o) {
            if (InternalUtil.isIndexReadable(forwardList) || InternalUtil.isCopiesList(forwardList)) {
                final int idx = forwardList.lastIndexOf(o);
                return idx < 0 ? -1 : (forwardList.size() - 1) - idx;
            }

            return super.indexOf(o);
        }

        @Override
        public int lastIndexOf(final Object o) {
            if (InternalUtil.isIndexReadable(forwardList) || InternalUtil.isCopiesList(forwardList)) {
                final int idx = forwardList.indexOf(o);
                return idx < 0 ? -1 : (forwardList.size() - 1) - idx;
            }

            return super.lastIndexOf(o);
        }

        /**
         * {@inheritDoc}
         * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > size()}, or {@code fromIndex > toIndex}.
         */
        @Override
        public List<T> subList(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
            final int size = size();
            N.checkFromToIndex(fromIndex, toIndex, size);

            return asReversed(forwardList.subList(size - toIndex, size - fromIndex));
        }

        @Override
        public Iterator<T> iterator() {
            return listIterator();
        }

        /**
         * {@inheritDoc}
         * @throws IndexOutOfBoundsException if {@code index < 0} or {@code index > size()}.
         */
        @Override
        public ListIterator<T> listIterator(final int index) throws IndexOutOfBoundsException {
            final int start = reversePosition(index);
            final ListIterator<T> forwardIterator = forwardList.listIterator(start);

            final class ReverseIterator implements ListIterator<T> {
                // A snapshot cursor can outlive changes to the backing list. Only this
                // iterator's own structural edits change its coordinate system.
                private int size;
                private boolean canRemoveOrSet;

                ReverseIterator(final int size) {
                    this.size = size;
                }

                /**
                 * {@inheritDoc}
                 * @throws UnsupportedOperationException if the backing list or its iterator does not support this modification.
                 */
                @Override
                public void add(final T e) throws UnsupportedOperationException {
                    forwardIterator.add(e);
                    size++;
                    // Repositioning exposes the inserted element to the backing iterator.
                    // Keep it protected until a traversal succeeds for the caller.
                    canRemoveOrSet = false;
                    forwardIterator.previous();
                }

                @Override
                public boolean hasNext() {
                    return forwardIterator.hasPrevious();
                }

                @Override
                public boolean hasPrevious() {
                    return forwardIterator.hasNext();
                }

                /**
                 * {@inheritDoc}
                 * @throws NoSuchElementException if the iterator has no next element.
                 */
                @Override
                public T next() throws NoSuchElementException {
                    if (!hasNext()) {
                        throw new NoSuchElementException();
                    }

                    final T value = forwardIterator.previous();
                    canRemoveOrSet = true;
                    return value;
                }

                @Override
                public int nextIndex() {
                    return size - forwardIterator.nextIndex();
                }

                /**
                 * {@inheritDoc}
                 * @throws NoSuchElementException if the iterator has no previous element.
                 */
                @Override
                public T previous() throws NoSuchElementException {
                    if (!hasPrevious()) {
                        throw new NoSuchElementException();
                    }

                    final T value = forwardIterator.next();
                    canRemoveOrSet = true;
                    return value;
                }

                @Override
                public int previousIndex() {
                    return nextIndex() - 1;
                }

                /**
                 * {@inheritDoc}
                 * @throws IllegalStateException if neither next nor previous has been called, or add or remove has been called since the last returned element.
                 * @throws UnsupportedOperationException if the backing iterator does not support this modification.
                 */
                @Override
                public void remove() throws IllegalStateException, UnsupportedOperationException {
                    checkRemove(canRemoveOrSet);

                    forwardIterator.remove();
                    size--;
                    canRemoveOrSet = false;
                }

                /**
                 * {@inheritDoc}
                 * @throws IllegalStateException if neither next nor previous has been called, or add or remove has been called since the last returned element.
                 * @throws UnsupportedOperationException if the backing iterator does not support this modification.
                 */
                @Override
                public void set(final T e) throws IllegalStateException, UnsupportedOperationException {
                    checkRemove(canRemoveOrSet);

                    forwardIterator.set(e);
                }
            }

            return new ReverseIterator(start + index);
        }
    }

    // Copied from Google Guava under Apache License v2.0 and may be modified.
    private static final class RandomAccessReverseList<T> extends ReverseList<T> implements RandomAccess {
        /**
         * @throws IllegalArgumentException if the backing collection is {@code null}.
         */
        RandomAccessReverseList(final List<T> forwardList) throws IllegalArgumentException {
            super(forwardList);
        }

        @Override
        public Spliterator<T> spliterator() {
            // AbstractList indexes RandomAccess lists. A live get() could otherwise
            // read a different copy-on-write array on each step of one traversal.
            return reversed() instanceof CopyOnWriteArrayList<?> ? Spliterators.spliterator(this, Spliterator.ORDERED) : super.spliterator();
        }

        @Override
        public void forEach(final Consumer<? super T> action) {
            Objects.requireNonNull(action);

            final List<T> list = reversed();

            // Fixed-size/immutable index-readable lists (Arrays$ArrayList, List.of variants) cannot be structurally
            // modified; exclude ArrayList so it delegates to super.forEach and preserves fail-fast CME checks.
            if (list.getClass() != ArrayList.class && InternalUtil.isIndexReadable(list)) {
                for (int i = list.size() - 1; i >= 0; i--) {
                    action.accept(list.get(i));
                }

                return;
            }

            super.forEach(action);
        }
    }

    /**
     * Verifies that an iterator is in a state where {@code remove()} or {@code set(E)} is legal, that is, that
     * {@code next()} or {@code previous()} has been called since the last {@code remove()} or {@code add(E)}.
     *
     * @param canRemove {@code true} if the iterator has produced an element that has not yet been removed.
     * @throws IllegalStateException if {@code canRemove} is {@code false}.
     */
    static void checkRemove(final boolean canRemove) throws IllegalStateException {
        N.checkState(canRemove, "no calls to next() or previous() since the last call to remove() or add()");
    }

    /**
     * An unmodifiable <b>live view</b> over one or two backing sets, with an extra {@link #copyInto(Set)}
     * convenience.
     *
     * <p><b>Unmodifiable, not immutable.</b> Every mutator throws {@link UnsupportedOperationException}, but the
     * contents are <i>not</i> fixed: the view reads through to its backing set(s), so its elements, {@link #size()}
     * and {@link #hashCode()} all change when a backing set changes. That is why this type extends
     * {@link AbstractSet} rather than {@link ImmutableSet} - an {@code ImmutableSet} carries the
     * {@link com.landawn.abacus.annotation.Immutable} marker that {@link N#unmodifiableSet(Set) N.unmodifiableSet} and friends
     * treat as "safe to hand back as-is", which would have let a mutable view escape as an immutable value.
     * Call {@link #copyInto(Set)} to take a real, independent snapshot.</p>
     *
     * @param <T> the type of the elements.
     */
    public static class SetView<T> extends AbstractSet<T> {
        private final Set<? extends T> backingSet;
        private final boolean distinctByEquals;
        private final boolean trustedObjIterator;

        /**
         * Creates a view backed by the specified set. The set is not copied, so later changes to it
         * are visible through this view.
         *
         * @param set the backing set; must not be {@code null}.
         * @param distinctByEquals whether elements emitted by this view are unique according to {@link Object#equals(Object)}
         * @param trustedObjIterator whether the backing set supplies its own read-only {@link ObjIterator}
         * @throws IllegalArgumentException if the backing collection is {@code null}.
         */
        SetView(final Set<? extends T> set, final boolean distinctByEquals, final boolean trustedObjIterator) throws IllegalArgumentException {
            backingSet = N.checkArgNotNull(set, cs.set);
            this.distinctByEquals = distinctByEquals;
            this.trustedObjIterator = trustedObjIterator;
        }

        private static boolean usesEquals(final Set<?> set) {
            // An identity set, a comparator-based set, or an opaque wrapper around either can
            // contain equal elements even if its own spliterator advertises DISTINCT.
            return set == null || set instanceof java.util.EnumSet<?> || N.isStandardEqualsSet(set);
        }

        /**
         * Opens a read-only iterator in the backing set's encounter order.
         * Its behavior during concurrent changes depends on the backing set.
         *
         * @return an iterator over the elements of this view
         */
        @Override
        @SuppressWarnings("unchecked")
        public ObjIterator<T> iterator() {
            if (backingSet == N.emptySet()) {
                return ObjIterator.empty();
            }

            return trustedObjIterator ? (ObjIterator<T>) backingSet.iterator() : ObjIterator.of(backingSet.iterator());
        }

        /**
         * Applies an action to each element in the order supplied by the backing set.
         * An exception from the action stops traversal and propagates to the caller.
         *
         * @param action the action to perform on each element
         * @throws NullPointerException if {@code action} is null, even for an empty view
         */
        @Override
        public void forEach(final Consumer<? super T> action) {
            Objects.requireNonNull(action);

            backingSet.forEach(action);
        }

        /**
         * Returns a late-binding, unsized spliterator. It reports {@link Spliterator#DISTINCT}
         * when the contributing sets are known to enforce uniqueness by equality.
         *
         * <p>Traversal binds to the backing sets on first use. A change made after creating a stream and
         * before running its terminal operation is visible. Computing {@link #size()} can require a full
         * traversal, so the spliterator omits it to keep short-circuiting operations lazy.
         * Recursive traversal while {@code tryAdvance} obtains the iterator throws {@link IllegalStateException}.</p>
         *
         * @return a late-binding spliterator over the elements of this view
         */
        @Override
        public Spliterator<T> spliterator() {
            // Review 2026-11-28: Spliterators.spliteratorUnknownSize(iterator(), ...) bound the backing iterator eagerly,
            // so stream(), then a backing-set change, then the terminal operation threw ConcurrentModificationException.
            return new Spliterators.AbstractSpliterator<>(Long.MAX_VALUE, distinctByEquals ? Spliterator.DISTINCT : 0) {
                private Iterator<T> iter;
                private boolean binding;

                private Iterator<T> iter() {
                    if (iter == null) {
                        ImmutableIterator.checkSelection(binding);
                        binding = true;
                        try {
                            iter = iterator();
                        } finally {
                            binding = false;
                        }
                    }

                    return iter;
                }

                @Override
                public boolean tryAdvance(final Consumer<? super T> action) {
                    Objects.requireNonNull(action);

                    final Iterator<T> it = iter();

                    if (it.hasNext()) {
                        action.accept(it.next());
                        return true;
                    }

                    return false;
                }

                @Override
                public void forEachRemaining(final Consumer<? super T> action) {
                    Objects.requireNonNull(action);

                    if (iter == null) {
                        ImmutableIterator.checkSelection(binding);
                        // Claim the bulk traversal before calling user code. A reentrant tryAdvance
                        // must not open a second iterator and replay elements from the beginning.
                        iter = ObjIterator.empty();
                        forEach(action);
                    } else {
                        iter.forEachRemaining(action);
                    }
                }
            };
        }

        /**
         * Returns the current size of the view. Computing a set operation's size can
         * require a traversal of the contributing sets.
         *
         * @return the number of elements, capped at {@link Integer#MAX_VALUE}
         */
        @Override
        public int size() {
            return backingSet.size();
        }

        /**
         * Checks whether the backing set currently has any elements.
         *
         * @return {@code true} if this view is empty
         */
        @Override
        public boolean isEmpty() {
            return backingSet.isEmpty();
        }

        /**
         * Tests membership using the backing set's comparison and null-handling rules.
         *
         * @param o the value to look up
         * @return {@code true} if the value belongs to this view
         * @throws ClassCastException if the backing set rejects the type of {@code o}
         * @throws NullPointerException if the backing set rejects a null lookup
         */
        @Override
        public boolean contains(final Object o) {
            return backingSet.contains(o);
        }

        /**
         * Delegates to the backing set after reducing a multiset query to its distinct keys.
         *
         * @param c the collection to be checked for containment in this view.
         * @return {@code true} if this view contains all elements of {@code c}.
         * @throws NullPointerException if {@code c} is {@code null}.
         */
        @Override
        public boolean containsAll(final Collection<?> c) throws NullPointerException {
            return backingSet.containsAll(N.membershipElements(c));
        }

        /**
         * Always throws - this is a read-only view.
         *
         * @param e ignored
         * @return never returns
         * @throws UnsupportedOperationException always
         * @deprecated unsupported operation
         */
        @Deprecated
        @Override
        public boolean add(final T e) throws UnsupportedOperationException {
            throw new UnsupportedOperationException();
        }

        /**
         * Always throws - this is a read-only view.
         *
         * @param o ignored
         * @return never returns
         * @throws UnsupportedOperationException always
         * @deprecated unsupported operation
         */
        @Deprecated
        @Override
        public boolean remove(final Object o) throws UnsupportedOperationException {
            throw new UnsupportedOperationException();
        }

        /**
         * Always throws - this is a read-only view.
         *
         * @param c ignored
         * @return never returns
         * @throws UnsupportedOperationException always
         * @deprecated unsupported operation
         */
        @Deprecated
        @Override
        public boolean addAll(final Collection<? extends T> c) throws UnsupportedOperationException {
            throw new UnsupportedOperationException();
        }

        /**
         * Always throws - this is a read-only view.
         *
         * @param c ignored
         * @return never returns
         * @throws UnsupportedOperationException always
         * @deprecated unsupported operation
         */
        @Deprecated
        @Override
        public boolean removeAll(final Collection<?> c) throws UnsupportedOperationException {
            throw new UnsupportedOperationException();
        }

        /**
         * Always throws - this is a read-only view.
         *
         * @param filter ignored
         * @return never returns
         * @throws UnsupportedOperationException always
         * @deprecated unsupported operation
         */
        @Deprecated
        @Override
        public boolean removeIf(final java.util.function.Predicate<? super T> filter) throws UnsupportedOperationException {
            throw new UnsupportedOperationException();
        }

        /**
         * Always throws - this is a read-only view.
         *
         * @param c ignored
         * @return never returns
         * @throws UnsupportedOperationException always
         * @deprecated unsupported operation
         */
        @Deprecated
        @Override
        public boolean retainAll(final Collection<?> c) throws UnsupportedOperationException {
            throw new UnsupportedOperationException();
        }

        /**
         * Always throws - this is a read-only view.
         *
         * @throws UnsupportedOperationException always
         * @deprecated unsupported operation
         */
        @Deprecated
        @Override
        public void clear() throws UnsupportedOperationException {
            throw new UnsupportedOperationException();
        }

        /**
         * Copies all elements from this set view into the specified set.
         *
         * <p>The elements copied are exactly the ones {@link #iterator()} yields, offered to {@code set} in that
         * order - the destination is never handed a backing element the view itself filters out. What survives is
         * then up to the destination's own notion of equality: a set whose equivalence relation is <i>coarser</i>
         * than the view's (a case-insensitive {@code TreeSet}, say) can retain fewer distinct copied elements than the
         * view exposes. Existing destination elements are retained, so the destination's total size may exceed
         * the view's size.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Set<Integer> s1 = new LinkedHashSet<>(Arrays.asList(1, 2, 3));
         * Set<Integer> s2 = new LinkedHashSet<>(Arrays.asList(3, 4, 5));
         * Iterables.SetView<Integer> view = Iterables.union(s1, s2);
         * Set<Integer> materialized = view.copyInto(new LinkedHashSet<>());
         * // materialized => [1, 2, 3, 4, 5] (a real, independent Set)
         * }</pre>
         *
         * @param <S> the type of the set.
         * @param set the non-null set to copy elements into.
         * @return the set after copying elements into it.
         * @throws IllegalArgumentException if {@code set} is {@code null}.
         * @throws UnsupportedOperationException if the destination set does not support the {@code addAll} operation.
         */
        public <S extends Set<? super T>> S copyInto(final S set) throws IllegalArgumentException, UnsupportedOperationException {
            N.checkArgNotNull(set, cs.set);

            set.addAll(this);
            return set;
        }
    }

    // The second source is opened only after the first is exhausted. copyInto(second)
    // can add elements to it during the first pass and would invalidate an eager iterator.
    private static final class TwoSetIterator<T> extends ObjIterator<T> {
        private final boolean symmetric;
        private Set<?> first;
        private Set<? extends T> second;
        private Iterator<? extends T> iter;
        private T next;
        private boolean ready;
        private boolean selecting;

        TwoSetIterator(final Set<? extends T> first, final Set<? extends T> second, final boolean symmetric) {
            this.first = first;
            this.second = second;
            this.symmetric = symmetric;
            iter = Objects.requireNonNull(first.iterator());
        }

        @Override
        public boolean hasNext() {
            return ready || select(false);
        }

        @Override
        public T next() {
            if (!ready && !select(true)) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final T value = next;
            next = null;
            ready = false;
            return value;
        }

        private boolean select(final boolean consume) {
            checkSelection(selecting);
            selecting = true;

            try {
                if (second != null && iter != null) {
                    if (symmetric && findAbsent(second)) {
                        return true;
                    }
                    if (!symmetric && iter.hasNext()) {
                        // Union passes the first side straight through. A probe must not consume it.
                        if (consume) {
                            next = iter.next();
                        }
                        return true;
                    }
                    iter = null;
                }

                if (second != null) {
                    // If acquisition fails, retry without probing the exhausted first side again.
                    iter = Objects.requireNonNull(second.iterator());
                    second = null;
                }

                if (iter != null && findAbsent(first)) {
                    return true;
                }

                iter = null;
                first = null;
                return false;
            } finally {
                selecting = false;
            }
        }

        private boolean findAbsent(final Set<?> excluded) {
            while (iter.hasNext()) {
                final T candidate = iter.next();
                if (!excluded.contains(candidate)) {
                    next = candidate;
                    ready = true;
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Returns an unmodifiable <b>view</b> of the union of two sets. The returned set contains all
     * elements that are contained in either backing set. Iterating over the returned set iterates
     * first over all the elements of {@code set1}, then over each element of {@code set2}, in order,
     * that is not contained in {@code set1}.
     * Changes to either non-{@code null} backing set are reflected in the view, including when
     * that set was empty when this method was called.
     *
     * <p>When both sets are present, a recursive read of the same iterator during selection
     * throws {@link IllegalStateException}. After reporting exhaustion, that iterator releases both
     * sets. Start a new traversal to observe later changes. With two backing sets, {@code forEach}
     * iterates each set without holding its monitor across callbacks. If another thread can modify
     * a synchronized backing set, coordinate access during traversal or use a snapshot.</p>
     *
     * <p>Results are undefined if the two sets disagree on which elements are equivalent.
     * For example, a {@link HashSet} of strings distinguishes {@code "A"} from {@code "a"},
     * while a {@link TreeSet} using {@link String#CASE_INSENSITIVE_ORDER} treats them as equal.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<Integer> set1 = new LinkedHashSet<>(Arrays.asList(1, 2, 3));
     * Set<Integer> set2 = new LinkedHashSet<>(Arrays.asList(3, 4, 5));
     * Iterables.SetView<Integer> union = Iterables.union(set1, set2);
     * new ArrayList<>(union);  // [1, 2, 3, 4, 5]
     *
     * Set<String> words1 = new LinkedHashSet<>(Arrays.asList("hello", "world"));
     * Set<String> words2 = new LinkedHashSet<>(Arrays.asList("world", "java"));
     * Iterables.SetView<String> allWords = Iterables.union(words1, words2);
     * new ArrayList<>(allWords);  // [hello, world, java]
     * words1.remove("hello");
     * new ArrayList<>(allWords);  // [world, java]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param set1 the first set. May be {@code null} or empty.
     * @param set2 the second set. May be {@code null} or empty.
     * @return an unmodifiable {@code SetView} containing all elements from both sets; never {@code null}.
     */
    public static <T> SetView<T> union(final Set<? extends T> set1, final Set<? extends T> set2) {
        Set<? extends T> tmp = null;
        boolean trustedObjIterator = false;

        if (set1 == null) {
            tmp = set2 == null ? N.emptySet() : set2;
        } else if (set2 == null) {
            tmp = set1;
        } else {
            trustedObjIterator = true;
            tmp = new AbstractSet<>() {
                @Override
                public ObjIterator<T> iterator() {
                    return new TwoSetIterator<>(set1, set2, false);
                }

                @Override
                public void forEach(final Consumer<? super T> action) {
                    Objects.requireNonNull(action);

                    // A synchronized set's forEach holds its monitor. In either loop the action can
                    // acquire the other set's monitor, and the second loop also probes set1 directly.
                    // Iterating both sets avoids introducing opposite lock orders in two union views.
                    for (final T e : set1) {
                        action.accept(e);
                    }

                    for (final T e : set2) {
                        if (!set1.contains(e)) {
                            action.accept(e);
                        }
                    }
                }

                @Override
                public boolean contains(final Object object) {
                    return set1.contains(object) || set2.contains(object);
                }

                @Override
                public int size() {
                    // Collection.size() must saturate when the live view exceeds the int range.
                    long size = set1.size();

                    for (final T e : set2) {
                        if (!set1.contains(e)) {
                            size++;
                        }
                    }

                    return Numbers.saturatedCastToInt(size);
                }

                @Override
                public boolean isEmpty() {
                    return set1.isEmpty() && set2.isEmpty();
                }
            };
        }

        // No copyInto override here: adding set1 and set2 to the destination wholesale copies elements this view
        // does not expose. The de-duplication is done by set1.contains(..) in iterator()/size() above, but the
        // destination re-does it with its OWN notion of equality, so two backing elements that set1 considers
        // equal both survive in, say, an identity-based destination - a two-element copy of a one-element view.
        // The inherited copyInto(set) drains this view instead, which is what it promises.
        return new SetView<>(tmp, SetView.usesEquals(set1) && SetView.usesEquals(set2), trustedObjIterator);
    }

    /**
     * Returns an unmodifiable <b>view</b> of the intersection of two sets. The returned set contains
     * all elements that are contained by both backing sets. The iteration order of the returned set
     * matches that of {@code set1}.
     * Changes to either non-{@code null} backing set are reflected in the view, including when
     * that set was empty when this method was called.
     *
     * <p>When both sets are present, a recursive read of the same iterator during selection
     * throws {@link IllegalStateException}.</p>
     *
     * <p>Results are undefined if the two sets disagree on which elements are equivalent.
     * For example, a {@link HashSet} of strings distinguishes {@code "A"} from {@code "a"},
     * while a {@link TreeSet} using {@link String#CASE_INSENSITIVE_ORDER} treats them as equal.</p>
     *
     * <p>{@link SetView#isEmpty()}, {@link SetView#size()} and {@link SetView#iterator()} all reach their
     * answer through the same {@code contains} probes, so a set whose {@code contains} rejects an element it
     * is asked about - a {@link TreeSet} asked about {@code null}, say - propagates that exception from all
     * three alike, rather than from only some of them. Each of them still stops as soon as its own answer is
     * settled, so an element past that point is probed by none of them: {@code isEmpty()} can therefore return
     * normally where {@code size()}, which has to visit every element, throws.</p>
     *
     * <p><b>Note:</b> The returned view performs slightly better when {@code set1} is the smaller of
     * the two sets. If you have reason to believe one of your sets will generally be smaller than the
     * other, pass it first. Unfortunately, since this method sets the generic type of the returned
     * set based on the type of the first set passed, this could in rare cases force you to make a
     * cast.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Iteration order follows set1 (use LinkedHashSet for a determinate order)
     * Set<Integer> set1 = new LinkedHashSet<>(Arrays.asList(1, 2, 3, 4));
     * Set<Integer> set2 = new LinkedHashSet<>(Arrays.asList(3, 4, 5, 6));
     * Iterables.SetView<Integer> common = Iterables.intersection(set1, set2);
     * // new ArrayList<>(common) => [3, 4]
     *
     * Set<String> users1 = new LinkedHashSet<>(Arrays.asList("alice", "bob", "charlie"));
     * Set<String> users2 = new LinkedHashSet<>(Arrays.asList("bob", "charlie", "david"));
     * Iterables.SetView<String> commonUsers = Iterables.intersection(users1, users2);
     * // new ArrayList<>(commonUsers) => ["bob", "charlie"]
     *
     * Iterables.intersection(set1, new HashSet<Integer>()).size();  // 0 (empty set2)
     * Iterables.intersection((Set<Integer>) null, set2).size();     // 0 (null set1)
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param set1 the first set, whose iteration order determines the iteration order of the view. May be {@code null} or empty.
     * @param set2 the second set used to filter elements of {@code set1}. May be {@code null} or empty.
     * @return an unmodifiable {@code SetView} containing elements common to both sets; never {@code null}.
     * @see N#intersection(int[], int[])
     * @see N#intersection(Collection, Collection)
     * @see N#commonSet(Collection, Collection)
     * @see Collection#retainAll(Collection)
     * @see Maps#intersection(Map, Map)
     */
    public static <T> SetView<T> intersection(final Set<T> set1, final Set<?> set2) {
        Set<T> tmp = null;
        boolean trustedObjIterator = false;

        if (set1 == null || set2 == null) {
            tmp = N.emptySet();
        } else {
            trustedObjIterator = true;
            tmp = new AbstractSet<>() {
                @Override
                public ObjIterator<T> iterator() {
                    return Iterators.filter(set1.iterator(), set2::contains);
                }

                @Override
                public void forEach(final Consumer<? super T> action) {
                    Objects.requireNonNull(action);

                    // As in union, avoid nesting synchronized sets' monitors.
                    for (final T e : set1) {
                        if (set2.contains(e)) {
                            action.accept(e);
                        }
                    }
                }

                @Override
                public boolean contains(final Object object) {
                    return set1.contains(object) && set2.contains(object);
                }

                @Override
                public boolean containsAll(final Collection<?> collection) {
                    return set1.containsAll(collection) && set2.containsAll(collection);
                }

                @Override
                public int size() {
                    long size = 0;

                    for (final T e : set1) {
                        if (set2.contains(e)) {
                            size++;
                        }
                    }

                    return Numbers.saturatedCastToInt(size);
                }

                @Override
                public boolean isEmpty() {
                    // Not Collections.disjoint(set1, set2): because set1 is a Set, that picks set1 as the
                    // "contains" side and iterates set2 - the opposite direction from iterator()/size() above.
                    // That made isEmpty() cost O(set2) even though this view is documented to iterate set1 and
                    // probe set2 ("pass the smaller set first"), and let isEmpty() disagree with size() whenever
                    // the two sets order/compare elements differently.
                    for (final T e : set1) {
                        if (set2.contains(e)) {
                            return false;
                        }
                    }

                    return true;
                }
            };
        }

        return new SetView<>(tmp, set2 == null || SetView.usesEquals(set1), trustedObjIterator);
    }

    /**
     * Returns an unmodifiable <b>view</b> of the difference of two sets. The returned set contains
     * all elements that are contained in {@code set1} but not in {@code set2}.
     *
     * <p>When both sets are present, a recursive read of the same iterator during selection
     * throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Basic set difference
     * Set<String> set1 = new LinkedHashSet<>(Arrays.asList("a", "b", "c", "d"));
     * Set<String> set2 = new HashSet<>(Arrays.asList("b", "d", "e"));
     * Iterables.SetView<String> difference = Iterables.difference(set1, set2);
     * // difference contains: ["a", "c"]
     *
     * // Finding unique elements in first collection
     * Set<Integer> all = new LinkedHashSet<>(Arrays.asList(1, 2, 3, 4, 5));
     * Set<Integer> toExclude = new HashSet<>(Arrays.asList(2, 4));
     * Iterables.SetView<Integer> unique = Iterables.difference(all, toExclude);
     * // unique contains: [1, 3, 5]
     *
     * // The view can be copied to a new set if needed
     * Set<String> diffCopy = difference.copyInto(new HashSet<>());
     * }</pre>
     *
     * <p>The iteration order of the returned set matches that of {@code set1}.
     * Elements in {@code set2} that are not present in {@code set1} are simply ignored.
     * The returned view is backed by both non-{@code null} input sets, so changes to either set are
     * reflected in the view, including when that set was empty when this method was called.</p>
     *
     * <p>Results are undefined if the two sets disagree on which elements are equivalent.
     * For example, a {@link HashSet} of strings distinguishes {@code "A"} from {@code "a"},
     * while a {@link TreeSet} using {@link String#CASE_INSENSITIVE_ORDER} treats them as equal.</p>
     *
     * <p>{@link SetView#isEmpty()}, {@link SetView#size()} and {@link SetView#iterator()} all reach their
     * answer through the same {@code contains} probes, so a set whose {@code contains} rejects an element it
     * is asked about - a {@link TreeSet} asked about {@code null}, say - propagates that exception from all
     * three alike, rather than from only some of them. Each of them still stops as soon as its own answer is
     * settled, so an element past that point is probed by none of them: {@code isEmpty()} can therefore return
     * normally where {@code size()}, which has to visit every element, throws.</p>
     *
     * @param <T> the type of the elements.
     * @param set1 the base set whose elements may be included in the result. May be {@code null} or empty.
     * @param set2 the set containing elements to be excluded from the result. May be {@code null} or empty.
     * @return an unmodifiable {@code SetView} containing elements present in {@code set1} but not in {@code set2}; never {@code null}.
     * @see N#difference(Collection, Collection)
     * @see N#symmetricDifference(Collection, Collection)
     * @see N#excludeAll(Collection, Collection)
     * @see N#excludeAllToSet(Collection, Collection)
     * @see N#removeAll(Collection, Iterable)
     * @see N#intersection(Collection, Collection)
     * @see N#commonSet(Collection, Collection)
     * @see Difference#of(Collection, Collection)
     * @see Maps#difference(Map, Map)
     */
    public static <T> SetView<T> difference(final Set<T> set1, final Set<?> set2) {
        Set<T> tmp = null;
        boolean trustedObjIterator = false;

        if (set1 == null) {
            tmp = N.emptySet();
        } else if (set2 == null) {
            tmp = set1;
        } else {
            trustedObjIterator = true;
            tmp = new AbstractSet<>() {
                @Override
                public ObjIterator<T> iterator() {
                    return Iterators.filter(set1.iterator(), value -> !set2.contains(value));
                }

                @Override
                public void forEach(final Consumer<? super T> action) {
                    Objects.requireNonNull(action);

                    // As in union, avoid nesting synchronized sets' monitors.
                    for (final T e : set1) {
                        if (!set2.contains(e)) {
                            action.accept(e);
                        }
                    }
                }

                @Override
                public boolean contains(final Object object) {
                    return set1.contains(object) && !set2.contains(object);
                }

                @Override
                public int size() {
                    long size = 0;

                    for (final T e : set1) {
                        if (!set2.contains(e)) {
                            size++;
                        }
                    }

                    return Numbers.saturatedCastToInt(size);
                }

                @Override
                public boolean isEmpty() {
                    // Not set2.containsAll(set1): containsAll is overridable and need not probe element by
                    // element (EnumSet, for one, short-circuits on the element type), so it is not structurally
                    // the same question iterator()/size() above ask. Probing set2 directly keeps all three
                    // answers - and any exception a probe raises - identical, as this method's javadoc promises,
                    // and matches intersection()/symmetricDifference().
                    for (final T e : set1) {
                        if (!set2.contains(e)) {
                            return false;
                        }
                    }

                    return true;
                }
            };
        }

        return new SetView<>(tmp, SetView.usesEquals(set1), trustedObjIterator);
    }

    /**
     * Returns an unmodifiable <b>view</b> of the symmetric difference of two sets. The returned set contains
     * all elements that are contained in either {@code set1} or {@code set2} but not in both.
     *
     * <p>When both sets are present, a recursive read of the same iterator during selection
     * throws {@link IllegalStateException}. After reporting exhaustion, that iterator releases both
     * sets. Start a new traversal to observe later changes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<String> set1 = new HashSet<>(Arrays.asList("a", "b", "c"));
     * Set<String> set2 = new HashSet<>(Arrays.asList("b", "c", "d"));
     *
     * Iterables.SetView<String> symDiff = Iterables.symmetricDifference(set1, set2);
     * // symDiff contains: "a", "d"
     *
     * // The view can be copied to a new set if needed
     * Set<String> symDiffCopy = symDiff.copyInto(new HashSet<>());
     * }</pre>
     *
     * <p>The iteration order of the returned set is undefined.
     * The returned view is backed by both non-{@code null} input sets, so changes in the original
     * sets are reflected in the view, including when a set was empty when this method was called.</p>
     *
     * <p>Results are undefined if the two sets disagree on which elements are equivalent.
     * For example, a {@link HashSet} of strings distinguishes {@code "A"} from {@code "a"},
     * while a {@link TreeSet} using {@link String#CASE_INSENSITIVE_ORDER} treats them as equal.</p>
     *
     * <p>{@link SetView#isEmpty()}, {@link SetView#size()} and {@link SetView#iterator()} all reach their
     * answer through the same {@code contains} probes, so a set whose {@code contains} rejects an element it
     * is asked about - a {@link TreeSet} asked about {@code null}, say - propagates that exception from all
     * three alike, rather than from only some of them. Each of them still stops as soon as its own answer is
     * settled, so an element past that point is probed by none of them: {@code isEmpty()} can therefore return
     * normally where {@code size()}, which has to visit every element, throws.</p>
     *
     * @param <T> the type of the elements.
     * @param set1 the first set. May be {@code null} or empty.
     * @param set2 the second set. May be {@code null} or empty.
     * @return an unmodifiable {@code SetView} containing elements present in either set but not in both; never {@code null}.
     * @see N#symmetricDifference(Collection, Collection)
     * @see N#symmetricDifference(int[], int[])
     * @see N#difference(Collection, Collection)
     * @see #difference(Set, Set)
     * @see #intersection(Set, Set)
     * @see #union(Set, Set)
     * @see Maps#symmetricDifference(Map, Map)
     */
    public static <T> SetView<T> symmetricDifference(final Set<? extends T> set1, final Set<? extends T> set2) {
        Set<? extends T> tmp = null;
        boolean trustedObjIterator = false;

        if (set1 == null) {
            tmp = set2 == null ? N.emptySet() : set2;
        } else if (set2 == null) {
            tmp = set1;
        } else {
            trustedObjIterator = true;
            tmp = new AbstractSet<>() {
                @Override
                public ObjIterator<T> iterator() {
                    return new TwoSetIterator<>(set1, set2, true);
                }

                @Override
                public void forEach(final Consumer<? super T> action) {
                    Objects.requireNonNull(action);

                    // Traverse via iterator() instead of set1.forEach/set2.forEach so synchronized sets do not
                    // hold one set's monitor while probing the other in opposite lock orders (AB-BA deadlock).
                    for (final T e : set1) {
                        if (!set2.contains(e)) {
                            action.accept(e);
                        }
                    }

                    for (final T e : set2) {
                        if (!set1.contains(e)) {
                            action.accept(e);
                        }
                    }
                }

                @Override
                public boolean contains(final Object object) {
                    return set1.contains(object) ^ set2.contains(object);
                }

                @Override
                public int size() {
                    // Count in long so two individually valid sets cannot overflow this view's size.
                    long size = 0;

                    for (final T e : set1) {
                        if (!set2.contains(e)) {
                            size++;
                        }
                    }

                    for (final T e : set2) {
                        if (!set1.contains(e)) {
                            size++;
                        }
                    }

                    return Numbers.saturatedCastToInt(size);
                }

                @Override
                public boolean isEmpty() {
                    // Not set1.equals(set2): AbstractSet.equals is one-directional (size check plus
                    // set1.containsAll(set2)), so it answered with set1's notion of membership only and could
                    // report "empty" for a view whose iterator() still yields elements. Test both directions
                    // with the same probes iterator()/size() use.
                    for (final T e : set1) {
                        if (!set2.contains(e)) {
                            return false;
                        }
                    }

                    for (final T e : set2) {
                        if (!set1.contains(e)) {
                            return false;
                        }
                    }

                    return true;
                }
            };
        }

        return new SetView<>(tmp, SetView.usesEquals(set1) && SetView.usesEquals(set2), trustedObjIterator);
    }

    /**
     * Returns a view of the portion of the provided {@code NavigableSet} whose elements lie within the specified range.
     * The returned {@code NavigableSet} is backed by the original set — changes in either are reflected in the other.
     * The iteration order of the returned set matches that of the original set.
     *
     * <p>If the specified set is empty, the returned range view is initially empty but remains
     * backed by that set. If the set is {@code null}, an <b>immutable</b> empty set is returned instead - unlike the
     * normal path, it is not backed by anything and every mutator throws {@link UnsupportedOperationException}.</p>
     *
     * <p><b>The set's ordering must agree with the range's:</b> {@code range} is built and validated under the
     * natural ordering of {@code T}, so this method rejects - with {@link IllegalArgumentException} - any set whose
     * own comparator puts {@code range.upperEndpoint()} <i>before</i> {@code range.lowerEndpoint()}. A custom
     * comparator is fine as long as it agrees on those two endpoints; a set ordered by string length, for example,
     * accepts {@code Range.closed("a", "ccc")}. The case this rules out in practice is a <b>descending</b> set - a
     * reverse-ordered {@code TreeSet} or a {@link NavigableSet#descendingSet() descendingSet()} view - combined with
     * a range whose endpoints differ. There is no reversed {@code Range} to pass instead, so call
     * {@link NavigableSet#subSet(Object, boolean, Object, boolean)} directly for those, swapping the endpoints
     * yourself: {@code desc.subSet(4, true, 2, true)}. This method deliberately does not swap them for you, because
     * for an asymmetric bound type such as {@code Range.closedOpen(2, 4)} it is not determinable which endpoint the
     * caller meant to leave open.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * NavigableSet<Integer> set = new TreeSet<>(Arrays.asList(1, 2, 3, 4, 5));
     * Iterables.subSet(set, Range.closedOpen(2, 4));                       // [2, 3] (2 inclusive, 4 exclusive)
     * Iterables.subSet(set, Range.closed(2, 4));                           // [2, 3, 4] (both inclusive)
     * Iterables.subSet(set, Range.open(2, 4));                             // [3] (both exclusive)
     * Iterables.subSet((NavigableSet<Integer>) null, Range.closed(2, 4));  // [] (null set)
     *
     * // A descending set orders 4 before 2, so a non-degenerate range is rejected:
     * NavigableSet<Integer> desc = set.descendingSet();
     * Iterables.subSet(desc, Range.closed(3, 3));   // [3] (degenerate range is fine)
     * // Iterables.subSet(desc, Range.closed(2, 4));   // throws IllegalArgumentException
     * desc.subSet(4, true, 2, true);                // [4, 3, 2] - call the NavigableSet method directly
     * }</pre>
     *
     * @param <T> the type of the elements, which must implement {@link Comparable}.
     * @param set the original {@code NavigableSet} from which to derive the subset. May be {@code null} or empty.
     * @param range the non-null {@code Range} that defines the lower and upper bounds of the subset (inclusive/exclusive per bound type).
     * @return a {@code NavigableSet} view of the elements within the specified range; an immutable empty {@code NavigableSet} only if {@code set} is {@code null}.
     * @throws IllegalArgumentException if {@code range} is null, its endpoints are ordered oppositely by the set comparator, or an endpoint lies outside the permitted bounds of an existing set view.
     * @throws ClassCastException if the range endpoints cannot be compared with each other or with elements of the set.
     * @throws NullPointerException if an endpoint is null and the set ordering does not permit null endpoints.
     * @see NavigableSet#subSet(Object, boolean, Object, boolean)
     */
    public static <T extends Comparable<? super T>> NavigableSet<T> subSet(final NavigableSet<T> set, final Range<T> range)
            throws IllegalArgumentException, ClassCastException, NullPointerException {
        N.checkArgNotNull(range, cs.range);

        if (set == null) {
            return N.emptyNavigableSet();
        }

        final Comparator<? super T> comparator = set.comparator();

        if (comparator != null && comparator != N.NATURAL_COMPARATOR) { // NOSONAR
            N.checkArgument(comparator.compare(range.lowerEndpoint(), range.upperEndpoint()) <= 0,
                    "Range endpoints are ordered oppositely by the set comparator: %s, %s", range.lowerEndpoint(), range.upperEndpoint());
        }

        return set.subSet(range.lowerEndpoint(), range.boundType() == BoundType.CLOSED_OPEN || range.boundType() == BoundType.CLOSED_CLOSED,
                range.upperEndpoint(), range.boundType() == BoundType.OPEN_CLOSED || range.boundType() == BoundType.CLOSED_CLOSED);
    }

    /**
     * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
     * Returns the set of all possible subsets of {@code set}. For example,
     * {@code powerSet(ImmutableSet.of(1, 2))} returns the set {@code {{},
     * {1}, {2}, {1, 2}}}.
     *
     * <p>Elements appear in these subsets in the same iteration order as they
     * appeared in the input set. The order in which these subsets appear in the
     * outer set is undefined. Note that the power set of the empty set is not the
     * empty set, but a one-element set containing the empty set.</p>
     *
     * <p>The returned set and its constituent sets use {@code equals} to decide
     * whether two elements are identical, even if the input set uses a different
     * concept of equivalence. Equal input elements are collapsed, retaining the first
     * representative in input iteration order. A candidate subset containing two
     * elements equal under this rule cannot match any generated subset.</p>
     *
     * <p><i>Performance notes:</i> while the power set of a set with size {@code
     * n} after collapsing equal elements is of size {@code 2^n}, its memory usage is only {@code O(n)}. When the
     * power set is constructed, the input set is merely copied. Only as the
     * power set is iterated are the individual subsets created, and these subsets
     * themselves occupy only a small constant amount of memory.</p>
     *
     * <p>A {@code null} set is treated as an empty set, whose power set is a one-element set containing the empty set.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<Integer> set = new LinkedHashSet<>(Arrays.asList(1, 2));
     * Set<Set<Integer>> ps = Iterables.powerSet(set);
     * // ps.size() => 4 : {}, {1}, {2}, {1, 2}
     *
     * Iterables.powerSet(new LinkedHashSet<Integer>()).size();  // 1 (just the empty set)
     * Iterables.powerSet((Set<Integer>) null).size();           // 1 (null treated as empty)
     *
     * Set<Integer> three = new LinkedHashSet<>(Arrays.asList(1, 2, 3));
     * Iterables.powerSet(three).size();                          // 8 (2^3)
     * }</pre>
     *
     * <p>The returned set is a lazy view: {@code toString()} therefore renders the <i>input</i> elements
     * ({@code powerSet([1, 2])}) rather than materialising all {@code 2^n} subsets. Wrap it in a
     * {@code new ArrayList<>(...)} if you want the subsets themselves printed.</p>
     *
     * @param <T> the type of the elements.
     * @param set the set of elements to construct a power set from.
     * @return an unmodifiable {@code Set} containing all {@code 2^n} possible subsets, where {@code n} counts distinct elements by {@code equals}.
     * @throws IllegalArgumentException if {@code set} has more than 30 elements, checked before collapsing equal elements.
     *         This bounds construction work and ensures the result size fits an {@code int}.
     * @see <a href="http://en.wikipedia.org/wiki/Power_set">Power set article at Wikipedia</a>
     */
    public static <T> Set<Set<T>> powerSet(final Set<T> set) throws IllegalArgumentException {
        return new PowerSet<>(N.nullToEmpty(set));
    }

    /**
     * Generates a rollup (a list of cumulative subsets) of the given collection.
     * Each subset is a list that includes the elements of the original collection from the start to a certain index.
     * The rollup starts with an empty list, and each subsequent list in the rollup includes one more element from the collection.
     * For example, given a collection [a, b, c], the rollup would be [[], [a], [a, b], [a, b, c]].
     *
     * <p><b>Memory:</b> every list in the result is an independent, modifiable copy of its prefix, so for {@code n}
     * elements the result holds {@code n * (n + 1) / 2} element references in total - {@code O(n^2)} time and memory.
     * To avoid copying the elements of every prefix, consider {@code list.subList(0, k)} views that share the backing list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<List<String>> r = Iterables.rollup(Arrays.asList("a", "b", "c"));
     * // r => [[], [a], [a, b], [a, b, c]]
     *
     * List<List<Object>> empty = Iterables.rollup(null);
     * // empty => [[]]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param c the original collection from which to generate the rollup. A {@code null} or empty collection yields a single empty list.
     * @return a list of independent, modifiable prefixes, starting with the empty prefix and
     *         ending with all elements in iteration order. Never {@code null}.
     * @throws ArithmeticException if a {@link Multiset} or {@link Collections#nCopies(int, Object)}
     *         input would produce more prefixes than an array-backed list can hold, including
     *         through {@link ImmutableCollection#wrap(Collection)}.
     */
    public static <T> List<List<T>> rollup(final Collection<? extends T> c) throws ArithmeticException {
        final int size = c == null ? 0 : c.size();
        if (size >= N.MAX_ARRAY_SIZE && N.hasCompactOccurrences(N.occurrenceSource(c))) {
            N.checkedResultSize((long) size + 1);
        }

        // A live collection may yield fewer or more elements than it reports. Beyond
        // 65,536 elements even the prefixes alone require over two billion references.
        // Let the lists grow there instead of reserving two potentially huge arrays.
        final int capacity = size >= 0 && size <= 65_536 ? size : 0;
        final List<List<T>> result = new ArrayList<>(capacity + 1);
        result.add(new ArrayList<>());

        if (c == null) {
            return result;
        }

        final Iterator<? extends T> iter = c.iterator();
        if (!iter.hasNext()) {
            return result;
        }

        final T firstValue = iter.next();
        final List<T> first = new ArrayList<>(1);
        first.add(firstValue);
        result.add(first);

        // Allocate the working prefix only for two or more elements. ArrayList's copy
        // constructor creates each independent prefix without an addAll temporary.
        if (iter.hasNext()) {
            final int prefixCapacity = Math.max(capacity, 2);
            final ArrayList<T> prefix = new ArrayList<>(prefixCapacity);
            prefix.add(firstValue);

            do {
                prefix.add(iter.next());
                if (!iter.hasNext()) {
                    // Keep the final prefix itself when there is no unused capacity.
                    result.add(prefix.size() == prefixCapacity ? prefix : new ArrayList<>(prefix));
                    break;
                }
                result.add(new ArrayList<>(prefix));
            } while (true);
        }

        return result;
    }

    /**
     * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
     *
     * Returns a {@link Collection} of all the permutations of the specified
     * {@link Collection}.
     *
     * <p><i>Notes:</i> This is an implementation of the Plain Changes algorithm
     * for permutation generation, described in Knuth's "The Art of Computer
     * Programming", Volume 4, Chapter 7, Section 7.2.1.2.</p>
     *
     * <p>If the input collection contains equal elements, some of the generated
     * permutations will be equal. Membership uses the candidate's element equality
     * in the same direction as {@link List#contains(Object)}.</p>
     *
     * <p>An empty collection has only one permutation, which is an empty list.</p>
     *
     * <p>Like {@link #powerSet(Set)}, {@link #rollup(Collection)} and {@link #cartesianProduct(Collection)},
     * a {@code null} input is treated as an empty collection (yielding the single empty permutation).</p>
     *
     * <p><b>Size caveat:</b> the returned collection reports {@code n!} through {@link Collection#size()}, which
     * saturates at {@link Integer#MAX_VALUE} once {@code n >= 13} (13! already exceeds the {@code int} range).
     * Its spliterator reports the exact count when it fits in a {@code long}, and an unknown size
     * otherwise. Iterating creates a mutable list for each permutation. For a compact input wider
     * than {@code Integer.MAX_VALUE - 8}, creating such a list throws {@link ArithmeticException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Collection<List<Integer>> perms = Iterables.permutations(Arrays.asList(1, 2, 3));
     * perms.size();  // 6 (all permutations, in no guaranteed order)
     *
     * Iterables.permutations(new ArrayList<Integer>()).size();    // 1 (the single empty permutation)
     * Iterables.permutations(Arrays.asList(1, 1)).size();         // 2 (equal elements still permuted)
     * Iterables.permutations((Collection<Integer>) null).size();  // 1 (null treated as empty)
     * }</pre>
     *
     * <p>The returned collection is a lazy view: {@code toString()} therefore renders the <i>input</i> elements
     * ({@code permutations([1, 2, 3])}). Compact repetitions longer than 1024 entries are
     * displayed as {@code nCopies(count, value)}. Wrap the result in a
     * {@code new ArrayList<>(...)} if you want the permutations themselves printed.</p>
     *
     * @param <T> the type of the elements.
     * @param elements the original collection whose elements have to be permuted. A {@code null} collection is treated as empty.
     * @return an unmodifiable {@code Collection} of all permutations of the original collection.
     */
    public static <T> Collection<List<T>> permutations(final Collection<T> elements) {
        return new PermutationCollection<>(N.nullToEmpty(elements));
    }

    /**
     * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
     *
     * Returns a {@link Collection} of all the permutations of the specified
     * {@link Collection}.
     *
     * <p><i>Notes:</i> This is an implementation of the algorithm for
     * Lexicographical Permutations Generation, described in Knuth's "The Art of
     * Computer Programming", Volume 4, Chapter 7, Section 7.2.1.2. The
     * iteration order follows the lexicographical order. This means that
     * the first permutation will be in ascending order, and the last will be in
     * descending order.</p>
     *
     * <p>Duplicate elements are considered equal. For example, the collection [1, 1]
     * will have only one permutation, instead of two. This is why the elements
     * have to implement {@link Comparable}.</p>
     *
     * <p>The natural ordering must be consistent across the input types. For example, if a
     * {@link java.util.Date} and a {@link java.sql.Timestamp} with finer precision can occur together,
     * use the comparator overload with {@code Comparator.comparingLong(java.util.Date::getTime)}
     * to treat values in the same millisecond as a tie.</p>
     *
     * <p>If elements compare equal but are not equal by {@code equals}, {@code contains} checks the actual
     * generated arrangements. That check can traverse every distinct permutation. When all input values that
     * compare equal are also equal by {@code equals}, membership instead compares element multiplicities by
     * {@code equals}, regardless of the candidate elements' ordering keys.</p>
     *
     * <p>An empty collection has only one permutation, which is an empty list.</p>
     *
     * <p>Like {@link #powerSet(Set)}, {@link #rollup(Collection)} and {@link #cartesianProduct(Collection)},
     * a {@code null} input is treated as an empty collection (yielding the single empty permutation).</p>
     *
     * <p><b>Size caveat:</b> the returned collection reports the number of <i>distinct</i> permutations through
     * {@link Collection#size()} - {@code n! / (m1! * ... * mk!)}, where {@code m1..mk} are the sizes of the groups
     * of elements that compare equal under the natural ordering - which saturates at {@link Integer#MAX_VALUE}
     * once that count exceeds the {@code int} range. It is therefore the <i>distinct</i> count that decides
     * saturation, not {@code n}: 13 distinct elements already saturate, while 20 mutually equal ones report 1.
     * Its spliterator reports the exact count when it fits in a {@code long}, and an unknown size
     * otherwise. Iteration still yields every permutation. Materializing them all in an array can
     * exceed the array size limit or the available memory.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Collection<List<Integer>> perms = Iterables.orderedPermutations(Arrays.asList(3, 1, 2));
     * // perms.size() => 6, first is [1, 2, 3] (ascending), last is [3, 2, 1] (descending)
     *
     * Iterables.orderedPermutations(Arrays.asList(1, 1, 2)).size();    // 3 (duplicates collapse: 3!/2!)
     * Iterables.orderedPermutations(new ArrayList<Integer>()).size();  // 1 (the single empty permutation)
     * }</pre>
     *
     * <p>The returned collection is a lazy view. Its {@code toString()} shows the sorted input
     * ({@code orderedPermutations([1, 2, 3])}). Compact repetitions longer than 1024 entries
     * are displayed as {@code nCopies(count, value)}. A repeated scalar input may be counted
     * even when a single permutation exceeds the array length limit. In that case calling
     * {@code next()} on the iterator throws {@link ArithmeticException}.</p>
     *
     * @param <T> the type of the elements.
     * @param elements the original collection whose elements have to be permuted. A {@code null} collection is treated as empty.
     * @return an unmodifiable {@code Collection} of ordered permutations of the original collection, in lexicographic order.
     * @throws ArithmeticException if repeated elements require sorting and exceed the array length limit
     * @throws ClassCastException if input elements cannot be compared using the selected ordering.
     */
    public static <T extends Comparable<? super T>> Collection<List<T>> orderedPermutations(final Collection<T> elements) throws ClassCastException {
        return orderedPermutations(N.nullToEmpty(elements), N.NATURAL_COMPARATOR);
    }

    /**
     * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
     *
     * Returns a {@link Collection} of all the permutations of the specified
     * {@link Collection} using the specified {@link Comparator} for establishing
     * the lexicographical ordering.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     *   for (List<String> perm : Iterables.orderedPermutations(Arrays.asList("b", "c", "a"), Comparator.naturalOrder())) {
     *     System.out.println(perm);
     *   }
     *   // -> [a, b, c]
     *   // -> [a, c, b]
     *   // -> [b, a, c]
     *   // -> [b, c, a]
     *   // -> [c, a, b]
     *   // -> [c, b, a]
     *
     *   for (List<Integer> perm : Iterables.orderedPermutations(Arrays.asList(1, 2, 2, 1), Comparator.naturalOrder())) {
     *     System.out.println(perm);
     *   }
     *   // -> [1, 1, 2, 2]
     *   // -> [1, 2, 1, 2]
     *   // -> [1, 2, 2, 1]
     *   // -> [2, 1, 1, 2]
     *   // -> [2, 1, 2, 1]
     *   // -> [2, 2, 1, 1]
     *
     *   // The count of distinct permutations is 4! / (2! * 2!).
     *   Iterables.orderedPermutations(Arrays.asList(1, 2, 2, 1), Comparator.naturalOrder()).size();   // 6
     * }</pre>
     *
     * <p><i>Notes:</i> This is an implementation of the algorithm for
     * Lexicographical Permutations Generation, described in Knuth's "The Art of
     * Computer Programming", Volume 4, Chapter 7, Section 7.2.1.2. The
     * iteration order follows the lexicographical order. This means that
     * the first permutation will be in ascending order, and the last will be in
     * descending order.</p>
     *
     * <p>Elements that compare equal are considered equal, and no new permutations
     * are created by swapping them. The comparator must define a consistent total order
     * across all input types.</p>
     *
     * <p>If elements compare equal but are not equal by {@code equals}, {@code contains} checks the actual
     * generated arrangements. That check can traverse every distinct permutation. When all input values that
     * compare equal are also equal by {@code equals}, membership instead compares element multiplicities by
     * {@code equals}, regardless of the candidate elements' ordering keys.</p>
     *
     * <p>An empty collection has only one permutation, which is an empty list.</p>
     *
     * <p>Like {@link #powerSet(Set)}, {@link #rollup(Collection)} and {@link #cartesianProduct(Collection)},
     * a {@code null} input is treated as an empty collection (yielding the single empty permutation).</p>
     *
     * <p><b>Size caveat:</b> the returned collection reports the number of <i>distinct</i> permutations through
     * {@link Collection#size()} - {@code n! / (m1! * ... * mk!)}, where {@code m1..mk} are the sizes of the groups
     * of elements this {@code comparator} considers equal - which saturates at {@link Integer#MAX_VALUE} once that
     * count exceeds the {@code int} range. It is therefore the <i>distinct</i> count that decides saturation, not
     * {@code n}: 13 distinct elements already saturate, while 20 mutually equal ones report 1.
     * Its spliterator reports the exact count when it fits in a {@code long}, and an unknown size
     * otherwise. Iteration still yields every permutation. Materializing them all in an array can
     * exceed the array size limit or the available memory.</p>
     *
     * <p>The returned collection is a lazy view. Its {@code toString()} shows the sorted input
     * ({@code orderedPermutations([1, 2, 3])}). Compact repetitions longer than 1024 entries
     * are displayed as {@code nCopies(count, value)}. A repeated scalar input may be counted
     * even when a single permutation exceeds the array length limit. In that case calling
     * {@code next()} on the iterator throws {@link ArithmeticException}.</p>
     *
     * @param <T> the type of elements in the collection.
     * @param elements the original collection whose elements have to be permuted. A {@code null} collection is treated as empty.
     * @param comparator the comparator that establishes the lexicographic ordering for the permutations. Must not be {@code null}.
     * @return an unmodifiable {@code Collection} containing all distinct permutations of the original collection, in lexicographic order as defined by {@code comparator}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ArithmeticException if repeated elements require sorting and exceed the array length limit
     * @throws ClassCastException if input elements cannot be compared using the selected ordering.
     */
    @SuppressWarnings("unchecked")
    public static <T> Collection<List<T>> orderedPermutations(final Collection<T> elements, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        return new OrderedPermutationCollection<>(N.nullToEmpty(elements), comparator);
    }

    private static String permutationInput(final List<?> elements) {
        if (elements.size() > 1024 && N.isCopiesList(elements)) {
            return "nCopies(" + elements.size() + ", " + elements.getFirst() + ")";
        }
        return elements.toString();
    }

    /**
     * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
     *
     * Returns every possible list that can be formed by choosing one element
     * from each of the given lists in order; the "n-ary
     * <a href="http://en.wikipedia.org/wiki/Cartesian_product">Cartesian
     * product</a>" of the lists.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<List<Object>> product = Iterables.<Object>cartesianProduct(
     *         Arrays.asList(1, 2), Arrays.asList("A", "B", "C"));
     * // product is [[1, A], [1, B], [1, C], [2, A], [2, B], [2, C]] - six lists, in this order
     * }</pre>
     *
     * <p>Each tuple is built on demand by {@link java.util.List#get(int)} and is a <i>new, modifiable</i>
     * {@code List} that is not retained: mutating a returned tuple does not change the product, and the next
     * {@code get(i)} for the same index returns a fresh tuple. A returned tuple can be kept and modified directly.</p>
     *
     * <p>The result is guaranteed to be in the "traditional", lexicographical
     * order for Cartesian products that you would get from nesting for loops:</p>
     * <pre>{@code
     * List<List<String>> lists = Arrays.asList(Arrays.asList("S", "M"), Arrays.asList("red", "blue"));
     * for (String size : lists.get(0)) {
     *     for (String color : lists.get(1)) {
     *         List<String> tuple = Arrays.asList(size, color);
     *         // operate on tuple: [S, red], then [S, blue], [M, red], [M, blue]
     *     }
     * }
     * }</pre>
     *
     * <p>Note that if any input list is empty, the Cartesian product will also be
     * empty. If no lists at all are provided (an empty list), the resulting
     * Cartesian product has one element, an empty list (counter-intuitive, but
     * mathematically consistent).</p>
     *
     * <p><i>Performance notes:</i> while the cartesian product of lists of size
     * {@code m, n, p} is a list of size {@code m x n x p}, its actual memory
     * consumption is much smaller. Construction takes a shallow snapshot of each axis.
     * Axes created by {@link Collections#nCopies(int, Object)} stay compact. Large {@link Multiset}
     * axes with many repeated occurrences store each key and its count in iteration order. These
     * optimizations also apply through {@link ImmutableCollection#wrap(Collection)} and, for repeated
     * lists, {@link ImmutableList#wrap(List)}. A coordinate lookup
     * takes constant time for uniform counts and at most logarithmic time in the number
     * of distinct keys for varying counts. Each tuple is created on demand.</p>
     *
     * <p>The returned list is a lazy view: {@code toString()} therefore renders the axes
     * ({@code cartesianProduct([[1, 2], [A, B]])}). Compact axes longer than 1024 entries
     * show repeated values as {@code nCopies(count, value)}. Wrap the product in a {@code new ArrayList<>(...)}
     * if you want the tuples themselves printed.</p>
     *
     * <p>{@code contains}, {@code indexOf} and {@code lastIndexOf} answer by probing each axis, without building any
     * tuple. Hashing and comparison between Cartesian products use constant extra space and
     * normally take time linear in the total number of elements across the axes. Different axis
     * lengths and mixed element classes can require comparing every block of repeated values.
     * Comparisons with other lists may visit every tuple.</p>
     *
     * @param <T> any common base class shared by all axes (often just {@link Object})
     * @param cs the collections to choose elements from, in the order that
     *     the elements chosen from those collections should appear in each resulting list.
     *     A {@code null} collection (axis) is treated as an empty collection, which collapses the whole product to empty.
     * @return an unmodifiable list containing every possible list that can be formed by choosing one element from each of the given collections in order;
     *     an empty list if any input collection is empty (including any {@code null} axis);
     *     a single-element list containing the empty list if no input collections are provided.
     * @throws IllegalArgumentException if the size of the Cartesian product would exceed {@link Integer#MAX_VALUE}.
     */
    @SafeVarargs
    public static <T> List<List<T>> cartesianProduct(final Collection<? extends T>... cs) throws IllegalArgumentException {
        return new CartesianList<>(cs);
    }

    /**
     * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
     *
     * Returns every possible list that can be formed by choosing one element
     * from each of the given lists in order; the "n-ary
     * <a href="http://en.wikipedia.org/wiki/Cartesian_product">Cartesian
     * product</a>" of the lists.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Collection<? extends Object>> axes = Arrays.asList(
     *         Arrays.asList(1, 2), Arrays.asList("A", "B", "C"));
     * List<List<Object>> product = Iterables.cartesianProduct(axes);
     * // product is [[1, A], [1, B], [1, C], [2, A], [2, B], [2, C]] - six lists, in this order
     * }</pre>
     *
     * <p>Each tuple is built on demand by {@link java.util.List#get(int)} and is a <i>new, modifiable</i>
     * {@code List} that is not retained: mutating a returned tuple does not change the product, and the next
     * {@code get(i)} for the same index returns a fresh tuple. A returned tuple can be kept and modified directly.</p>
     *
     * <p>The result is guaranteed to be in the "traditional", lexicographical
     * order for Cartesian products that you would get from nesting for loops:</p>
     * <pre>{@code
     * List<List<String>> lists = Arrays.asList(Arrays.asList("S", "M"), Arrays.asList("red", "blue"));
     * for (String size : lists.get(0)) {
     *     for (String color : lists.get(1)) {
     *         List<String> tuple = Arrays.asList(size, color);
     *         // operate on tuple: [S, red], then [S, blue], [M, red], [M, blue]
     *     }
     * }
     * }</pre>
     *
     * <p>Note that if any input list is empty, the Cartesian product will also be
     * empty. If no lists at all are provided (an empty list), the resulting
     * Cartesian product has one element, an empty list (counter-intuitive, but
     * mathematically consistent).</p>
     *
     * <p><i>Performance notes:</i> while the cartesian product of lists of size
     * {@code m, n, p} is a list of size {@code m x n x p}, its actual memory
     * consumption is much smaller. Construction takes a shallow snapshot of each axis.
     * Axes created by {@link Collections#nCopies(int, Object)} stay compact. Large {@link Multiset}
     * axes with many repeated occurrences store each key and its count in iteration order. These
     * optimizations also apply through {@link ImmutableCollection#wrap(Collection)} and, for repeated
     * lists, {@link ImmutableList#wrap(List)}. A coordinate lookup
     * takes constant time for uniform counts and at most logarithmic time in the number
     * of distinct keys for varying counts. Each tuple is created on demand.</p>
     *
     * <p>The returned list is a lazy view: {@code toString()} therefore renders the axes
     * ({@code cartesianProduct([[1, 2], [A, B]])}). Compact axes longer than 1024 entries
     * show repeated values as {@code nCopies(count, value)}. Wrap the product in a {@code new ArrayList<>(...)}
     * if you want the tuples themselves printed.</p>
     *
     * <p>{@code contains}, {@code indexOf} and {@code lastIndexOf} answer by probing each axis, without building any
     * tuple. Hashing and comparison between Cartesian products use constant extra space and
     * normally take time linear in the total number of elements across the axes. Different axis
     * lengths and mixed element classes can require comparing every block of repeated values.
     * Comparisons with other lists may visit every tuple.</p>
     *
     * @param <T> any common base class shared by all axes (often just {@link Object})
     * @param cs the collections to choose elements from, in the order that
     *     the elements chosen from those collections should appear in each resulting list.
     *     A {@code null} value is treated as an empty collection.
     * @return an unmodifiable list containing every possible list that can be formed by choosing one element from each of the given collections in order;
     *     an empty list if any input collection is empty;
     *     a single-element list containing the empty list if {@code cs} is {@code null} or empty.
     * @throws IllegalArgumentException if the size of the Cartesian product would exceed {@link Integer#MAX_VALUE}.
     */
    public static <T> List<List<T>> cartesianProduct(final Collection<? extends Collection<? extends T>> cs) throws IllegalArgumentException {
        return new CartesianList<>(N.nullToEmpty(cs));
    }

    // This answers candidate.equals(permutation), so the candidate's values
    // must be the lookup keys. Reading its iterator also checks its reported size.
    private static boolean isPermutation(final List<?> input, final List<?> candidate) {
        final int size = input.size();
        if (size != candidate.size()) {
            return false;
        }

        if (size == 0) {
            return !candidate.iterator().hasNext();
        }

        if (size == 1 || N.isCopiesList(input)) {
            final Object only = input.getFirst();
            if (N.isCopiesList(candidate)) {
                return N.equals(candidate.getFirst(), only);
            }

            int count = 0;
            for (final Object probe : candidate) {
                if (count++ == size || !N.equals(probe, only)) {
                    return false;
                }
            }
            return count == size;
        }

        if (N.isCopiesList(candidate)) {
            final Object probe = candidate.getFirst();
            for (final Object value : input) {
                if (!N.equals(probe, value)) {
                    return false;
                }
            }
            return true;
        }

        // Date.equals(timestamp) can be true while Timestamp.equals(date) is false.
        // Never let insertion order merge their counters. Match exact timestamp
        // probes first, then use any remaining timestamps for plain date probes.
        final Map<Object, Number> counts = N.newHashMap(N.distinctCapacity(input, 0, size));
        Map<Object, Number> timestamps = null;
        for (final Object value : input) {
            if (value instanceof java.sql.Timestamp) {
                if (timestamps == null) {
                    timestamps = new HashMap<>();
                }
                timestamps.merge(value, 1, Iterables::addOccurrence);
            } else {
                counts.merge(value, 1, Iterables::addOccurrence);
            }
        }

        int count = 0;
        List<Object> deferred = null;
        for (final Object probe : candidate) {
            if (count++ == size) {
                return false;
            }

            if (takeOne(counts, probe)) {
                continue;
            }
            if (timestamps == null) {
                return false;
            }
            if (probe instanceof java.sql.Timestamp) {
                if (!takeOne(timestamps, probe)) {
                    return false;
                }
            } else if (timestamps.containsKey(probe)) {
                if (deferred == null) {
                    deferred = new ArrayList<>();
                }
                deferred.add(probe);
            } else {
                return false;
            }
        }

        if (count != size || !counts.isEmpty()) {
            return false;
        }
        if (deferred != null) {
            for (final Object probe : deferred) {
                if (!takeOne(timestamps, probe)) {
                    return false;
                }
            }
        }
        return true;
    }

    // Share Integer.valueOf(1) for singleton keys. A duplicate needs one
    // mutable counter, regardless of how often the value occurs.
    private static Number addOccurrence(final Number current, final Number increment) {
        if (current instanceof MutableInt counter) {
            counter.add(increment.intValue());
            return counter;
        }
        return MutableInt.of(current.intValue() + increment.intValue());
    }

    private static boolean takeOne(final Map<Object, Number> counts, final Object probe) {
        final Number count = counts.get(probe);
        if (count == null) {
            return false;
        }
        if (!(count instanceof MutableInt counter) || counter.decrementAndGet() == 0) {
            counts.remove(probe);
        }
        return true;
    }

    /**
     * The Class PowerSet.
     *
     * @param <T> the element type in the source set
     */
    private static final class PowerSet<T> extends AbstractSet<Set<T>> {

        /** The input set. */
        final ImmutableMap<T, Integer> inputSet;

        /** The input elements in iteration order, built once and shared by all subset views. */
        final Object[] elements;

        /**
         * @throws IllegalArgumentException if the input set contains more than 30 elements.
         */
        PowerSet(final Set<T> input) throws IllegalArgumentException {
            final int size = input.size();
            N.checkArgument(size <= 30, "Too many elements to create power set: %s > 30", size);

            inputSet = indexMap(input, size);
            elements = inputSet.keySet().toArray();
        }

        @Override
        public int size() {
            return 1 << inputSet.size();
        }

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public Iterator<Set<T>> iterator() {
            return new Iterator<>() {
                private final int size = size();
                private int position;

                @Override
                public boolean hasNext() {
                    return position < size;
                }

                /**
                 * {@inheritDoc}
                 * @throws NoSuchElementException if the iterator has no next element.
                 */
                @Override
                public Set<T> next() throws NoSuchElementException {
                    if (!hasNext()) {
                        throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    return new SubSet<>(inputSet, elements, position++);
                }

                /**
                 * {@inheritDoc}
                 * @throws UnsupportedOperationException always, because this view does not support element removal
                 */
                @Override
                public void remove() throws UnsupportedOperationException {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Override
        public void forEach(final Consumer<? super Set<T>> action) {
            Objects.requireNonNull(action);

            for (int mask = 0, size = size(); mask < size; mask++) {
                action.accept(new SubSet<>(inputSet, elements, mask));
            }
        }

        @Override
        public boolean contains(final Object obj) {
            if (!(obj instanceof Set<?> set)) {
                return false;
            }

            final int size = set.size();
            if (size > elements.length) {
                return false;
            }

            // An identity or comparator-based set can present equal elements
            // twice. Every member of the power set uses each bit at most once.
            int mask = 0;
            for (final Object value : set) {
                final Integer index = inputSet.get(value);
                if (index == null || (mask & (1 << index)) != 0) {
                    return false;
                }
                mask |= 1 << index;
            }
            return Integer.bitCount(mask) == size;
        }

        @Override
        public boolean equals(final Object obj) {
            if (obj instanceof final PowerSet<?> that) {
                // Compare element sets only: inputSet maps element -> iteration index, and comparing
                // the index values would make equal power sets unequal (Set.equals transitivity).
                return inputSet.keySet().equals(that.inputSet.keySet());
            }
            return super.equals(obj);
        }

        @Override
        public int hashCode() {
            /*
             * The sum of the sums of the hash codes in each subset is just the sum of
             * each input element's hash code times the number of sets that element
             * appears in. Each element appears in exactly half of the 2^n sets, so:
             */
            return inputSet.keySet().hashCode() << (inputSet.size() - 1);
        }

        @Override
        public String toString() {
            // Render the elements, not inputSet: that map is element -> iteration index, so printing it
            // would leak the internal indices as "powerSet({a=0, b=1})" instead of "powerSet([a, b])".
            return "powerSet(" + Arrays.toString(elements) + ")";
        }

        private static <T> ImmutableMap<T, Integer> indexMap(final Collection<T> c, final int size) {
            final Map<T, Integer> map = N.newLinkedHashMap(size);
            int count = 0;

            for (final T e : c) {
                // A live set may have grown since size() was read. Bound work before collapsing equal keys.
                if (++count > 30) {
                    throw new IllegalArgumentException("Too many elements to create power set: 31 > 30");
                }

                // Identity/comparator sets may contain elements equal under ordinary Set equality.
                // Keep their first representative and assign contiguous bits only to distinct values.
                map.putIfAbsent(e, map.size());
            }

            return ImmutableMap.wrap(map);
        }
    }

    /**
     * The Class SubSet.
     *
     * @param <T> the element type in each subset view
     */
    private static final class SubSet<T> extends AbstractSet<T> { //NOSONAR

        /** The input set. */
        private final ImmutableMap<T, Integer> inputSet;

        /** The elements. */
        private final Object[] elements;

        /** The mask. */
        private final int mask;

        SubSet(final ImmutableMap<T, Integer> inputSet, final Object[] elements, final int mask) {
            this.inputSet = inputSet;
            this.elements = elements;
            this.mask = mask;
        }

        @Override
        public Iterator<T> iterator() {
            return new Iterator<>() {
                int remainingSetBits = mask;

                @Override
                public boolean hasNext() {
                    return remainingSetBits != 0;
                }

                /**
                 * {@inheritDoc}
                 * @throws NoSuchElementException if the iterator has no next element.
                 */
                @Override
                @SuppressWarnings("unchecked")
                public T next() throws NoSuchElementException {
                    final int bits = remainingSetBits;

                    if (bits == 0) {
                        throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    remainingSetBits = bits & (bits - 1);
                    return (T) elements[Integer.numberOfTrailingZeros(bits)];
                }

                /**
                 * {@inheritDoc}
                 * @throws UnsupportedOperationException always, because this view does not support element removal
                 */
                @Override
                public void remove() throws UnsupportedOperationException {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Override
        @SuppressWarnings("unchecked")
        public void forEach(final Consumer<? super T> action) {
            Objects.requireNonNull(action);

            int bits = mask;

            while (bits != 0) {
                action.accept((T) elements[Integer.numberOfTrailingZeros(bits)]);
                bits &= bits - 1;
            }
        }

        @Override
        public Object[] toArray() {
            int bits = mask;

            final Object[] res = new Object[Integer.bitCount(bits)];
            int i = 0;

            while (bits != 0) {
                res[i++] = elements[Integer.numberOfTrailingZeros(bits)];
                bits &= bits - 1;
            }

            return res;
        }

        @Override
        public boolean isEmpty() {
            return mask == 0;
        }

        @Override
        public int size() {
            return Integer.bitCount(mask);
        }

        @Override
        public boolean contains(final Object o) {
            @SuppressWarnings("SuspiciousMethodCalls")
            final Integer index = inputSet.get(o);
            return index != null && (mask & (1 << index)) != 0;
        }
    }

    private static <T> Spliterator<List<T>> permutationSpliterator(final Collection<List<T>> permutations, final long exactSize) {
        // A count-only stream needs no iterator or permutation work arrays.
        final Iterator<List<T>> iterator = ObjIterator.defer(permutations::iterator);
        return exactSize < 0 ? Spliterators.spliteratorUnknownSize(iterator, Spliterator.ORDERED)
                : Spliterators.spliterator(iterator, exactSize, Spliterator.ORDERED);
    }

    /**
     * The Class PermutationCollection.
     *
     * @param <T> the element type in each generated permutation
     */
    private static final class PermutationCollection<T> extends AbstractCollection<List<T>> {

        /** The input list. */
        final List<T> inputList;

        PermutationCollection(final Collection<T> input) {
            final List<T> copies = PermutationIterator.repetitions(input, null);
            inputList = copies == null ? ImmutableList.copyOf(input) : copies;
        }

        @Override
        public int size() {
            return Numbers.saturatedFactorial(inputList.size());
        }

        @Override
        public Spliterator<List<T>> spliterator() {
            final long size = Numbers.saturatedFactorialToLong(inputList.size());
            return permutationSpliterator(this, size == Long.MAX_VALUE ? -1 : size);
        }

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public Iterator<List<T>> iterator() {
            return PermutationIterator.of(inputList);
        }

        @Override
        public boolean contains(final Object obj) {
            return obj instanceof List<?> candidate && isPermutation(inputList, candidate);
        }

        @Override
        public String toString() {
            return "permutations(" + permutationInput(inputList) + ")";
        }
    }

    /**
     * The Class OrderedPermutationCollection.
     *
     * @param <T> the element type in each ordered permutation
     */
    private static final class OrderedPermutationCollection<T> extends AbstractCollection<List<T>> {

        /** The input list. */
        final List<T> inputList;

        /** The comparator. */
        final Comparator<? super T> comparator;

        /** Exact count, or -1 when the count exceeds the long range. */
        final long exactSize;

        /** Whether comparator ties distinguish values under ordinary collection equality. */
        final boolean hasUnequalTies;

        /**
         * @throws ClassCastException if input elements cannot be compared using the selected ordering.
         */
        OrderedPermutationCollection(final Collection<T> input, final Comparator<? super T> comparator) throws ClassCastException {
            this.comparator = comparator;
            final List<T> copies = PermutationIterator.repetitions(input, comparator);
            if (copies != null) {
                inputList = copies;
                exactSize = 1;
                hasUnequalTies = false;
                return;
            }

            final ArrayList<T> sorted = N.copyListContents(input);
            N.sort(sorted, comparator);
            inputList = sorted;

            // Compute exactSize and hasUnequalTies in a single pass over the sorted list to halve comparator calls.
            long permutations = 1;
            int groupSize = 1;
            boolean unequalTies = false;
            final int size = sorted.size();

            if (size > 0) {
                T prev = sorted.get(0);

                for (int i = 1; i < size; i++) {
                    final T curr = sorted.get(i);
                    final int cmp = comparator.compare(prev, curr);

                    if (cmp < 0) {
                        if (permutations > 0) {
                            permutations = countWithGroup(permutations, i, groupSize);
                        }

                        groupSize = 1;
                    } else {
                        if (!unequalTies && (!N.equals(prev, curr) || !N.equals(curr, prev))) {
                            unequalTies = true;
                        }

                        groupSize++;
                    }

                    if (permutations < 0 && unequalTies) {
                        break;
                    }

                    prev = curr;
                }

                if (permutations > 0) {
                    permutations = countWithGroup(permutations, size, groupSize);
                }
            }

            exactSize = permutations;
            hasUnequalTies = unequalTies;
        }

        @Override
        public int size() {
            return exactSize < 0 ? Integer.MAX_VALUE : Numbers.saturatedCastToInt(exactSize);
        }

        @Override
        public Spliterator<List<T>> spliterator() {
            return permutationSpliterator(this, exactSize);
        }

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public Iterator<List<T>> iterator() {
            return PermutationIterator.ordered(inputList, comparator);
        }

        @Override
        public boolean contains(final Object obj) {
            return obj instanceof List<?> candidate && isOrderedPermutation(candidate);
        }

        /**
         * Tests membership among the actual arrangements yielded by this collection.
         *
         * <p>An equals-based multiset comparison suffices when comparator-equal input values are also equal by
         * {@code equals}. Otherwise membership must account for the particular representatives emitted by the iterator.</p>
         *
         * @param candidate the list to test for membership.
         * @return {@code true} if {@code candidate} is one of the permutations this collection yields.
         */
        private boolean isOrderedPermutation(final List<?> candidate) {
            if (candidate.size() != inputList.size()) {
                return false;
            }

            if (hasUnequalTies) {
                if (!isPermutation(inputList, candidate)) {
                    return false;
                }

                // The iterator reverses suffixes, which can reorder unequal values that compare equal.
                // Stable sorting therefore both rejects emitted arrangements and accepts non-emitted ones.
                for (final List<T> permutation : this) {
                    if (candidate.equals(permutation)) {
                        return true;
                    }
                }
                return false;
            }

            // Every arrangement of equals-equivalent input values is represented here. Sorting the candidate
            // would incorrectly reject equal replacements whose ordering keys (or comparator-compatible types) differ.
            return isPermutation(inputList, candidate);
        }

        @Override
        public String toString() {
            // Named after the factory method that produced it, matching PermutationCollection/PowerSet. The list
            // shown is the comparator-sorted copy this collection permutes, not the caller's original ordering.
            return "orderedPermutations(" + permutationInput(inputList) + ")";
        }

        private static long countWithGroup(final long permutations, final int elements, final int groupSize) {
            try {
                return Math.multiplyExact(permutations, Numbers.binomialExactToLong(elements, groupSize));
            } catch (final ArithmeticException overflow) {
                // size() can saturate to int, but a SIZED spliterator must give a true count.
                return -1;
            }
        }
    }

    /**
     * The Class CartesianList.
     *
     * @param <T> the element type along each axis of the cartesian product
     */
    private static final class CartesianList<T> extends AbstractList<List<T>> implements RandomAccess { //NOSONAR

        // Ordinary axes use a private array. A JDK nCopies list or a snapshot of
        // multiset runs preserves logical sizes beyond the array length limit.
        private final Object[] axes;
        private final int[] axesSizeProduct;

        /**
         * @throws IllegalArgumentException if the Cartesian product size exceeds {@link Integer#MAX_VALUE}.
         */
        CartesianList(final Collection<? extends T>[] cs) throws IllegalArgumentException {
            final int len = cs == null ? 0 : cs.length;
            axes = new Object[len];

            for (int i = 0; i < len; i++) {
                axes[i] = snapshotAxis(cs[i]);
            }

            axesSizeProduct = buildAxesSizeProduct(axes);
        }

        /**
         * @throws IllegalArgumentException if the Cartesian product size exceeds {@link Integer#MAX_VALUE}.
         */
        CartesianList(final Collection<? extends Collection<? extends T>> cs) throws IllegalArgumentException {
            if (InternalUtil.isIndexReadable(cs)) {
                final List<? extends Collection<? extends T>> list = (List<? extends Collection<? extends T>>) cs;
                final int len = list.size();
                axes = new Object[len];

                for (int i = 0; i < len; i++) {
                    axes[i] = snapshotAxis(list.get(i));
                }
            } else {
                // How many axes there are comes from iterating cs, not from cs.size(): the two are independent reads,
                // and a disagreement used to either truncate the product (under-reported size) or blow up with an
                // undocumented NoSuchElementException (over-reported). size() is kept only as a capacity hint.
                final List<Object> axisList = new ArrayList<>(Math.min(1024, cs.size()));

                for (final Collection<? extends T> axis : cs) {
                    axisList.add(snapshotAxis(axis));
                }

                axes = axisList.toArray();
            }

            axesSizeProduct = buildAxesSizeProduct(axes);
        }

        private static Object snapshotAxis(final Collection<?> input) {
            // A read-only collection view can hide runs that are too large to materialize.
            // Only reuse immutable repetitions. Multiset runs must still be snapshotted.
            final Collection<?> axis = N.occurrenceSource(input);
            if (axis == null) {
                return N.EMPTY_OBJECT_ARRAY;
            }

            if (N.isCopiesList(axis)) {
                return axis instanceof ImmutableList<?> immutable ? immutable.list : axis;
            }

            if (axis instanceof Multiset<?> counts) {
                final long size = counts.sumOfOccurrences();
                if (size > 1024) {
                    final int distinct = counts.countOfDistinctElements();
                    if (size > N.MAX_ARRAY_SIZE || size > 4L * distinct) {
                        // Capture keys in iterator order, including keys distinguished by identity.
                        // The mutable counters and the source map must not escape into this view.
                        final CountedAxis snapshot = new CountedAxis(counts, distinct);
                        return snapshot.keys.size() == 1 ? Collections.nCopies(snapshot.length(0), snapshot.keys.getFirst()) : snapshot;
                    }
                }

                return counts.snapshotOccurrences(size);
            }

            return axis.toArray();
        }

        private static final class CountedAxis {
            private final List<Object> keys;
            private final int[] firstRuns;
            private final int shift;
            private long size;
            private int firstLength;
            private int[] ends;

            CountedAxis(final Multiset<?> counts, final int distinct) {
                keys = new ArrayList<>(distinct);
                counts.forEach((value, count) -> {
                    // Equal runs need only a divisor. Recover preceding counts on
                    // the first mismatch without traversing the caller's map again.
                    final int run = keys.size();
                    keys.add(value);
                    size += count;

                    if (run == 0) {
                        firstLength = count;
                    } else if (ends == null && firstLength != count) {
                        ends = new int[Math.max(distinct, keys.size())];
                        Arrays.fill(ends, 0, run, firstLength);
                    } else if (ends != null && run == ends.length) {
                        // A weakly consistent map may expose more keys than it reported.
                        final int grown = (int) Math.min(N.MAX_ARRAY_SIZE, run + (long) (run >>> 1));
                        ends = Arrays.copyOf(ends, Math.max(grown, keys.size()));
                    }
                    if (ends != null) {
                        ends[run] = count;
                    }
                });

                // Only an empty sibling can make an oversized axis legal. Such a
                // product has no coordinates, so retain the counts just for toString.
                if (ends == null || size > Integer.MAX_VALUE) {
                    shift = 0;
                    firstRuns = null;
                    return;
                }

                // Record the run crossing the start of each equal-width block.
                // Round the block size up to keep at most one int per four runs.
                if (keys.size() < 256) {
                    shift = 0;
                    firstRuns = null;
                } else {
                    final int last = (int) size - 1;
                    shift = Integer.SIZE - Integer.numberOfLeadingZeros(last / (keys.size() >>> 2));
                    firstRuns = new int[(last >>> shift) + 1];
                }

                for (int run = 0, block = 1, sum = 0, n = keys.size(); run < n; run++) {
                    sum += ends[run];
                    ends[run] = sum;
                    if (firstRuns != null) {
                        while (block < firstRuns.length && (block << shift) < sum) {
                            firstRuns[block++] = run;
                        }
                    }
                }
            }

            long size() {
                return size;
            }

            int start(final int run) {
                return run == 0 ? 0 : end(run - 1);
            }

            int end(final int run) {
                return ends == null ? (run + 1) * firstLength : ends[run];
            }

            int length(final int run) {
                if (ends == null) {
                    return firstLength;
                }
                return size > Integer.MAX_VALUE ? ends[run] : ends[run] - start(run);
            }

            Object get(final int index) {
                if (ends == null) {
                    return keys.get(index / firstLength);
                }
                if (firstRuns != null) {
                    int run = firstRuns[index >>> shift];
                    // A very uneven block can contain many short runs. Fall back
                    // to binary search after a bounded local scan.
                    for (int i = 0; i < 8; i++) {
                        if (index < ends[run]) {
                            return keys.get(run);
                        }
                        run++;
                    }
                }
                final int position = Arrays.binarySearch(ends, 0, keys.size(), index + 1);
                return keys.get(position < 0 ? ~position : position);
            }

            @Override
            public String toString() {
                final StringBuilder sb = new StringBuilder("[");
                for (int i = 0; i < keys.size(); i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    final int count = length(i);
                    if (count == 1) {
                        sb.append(keys.get(i));
                    } else {
                        sb.append("nCopies(").append(count).append(", ").append(keys.get(i)).append(')');
                    }
                }
                return sb.append(']').toString();
            }
        }

        private static long axisSize(final Object axis) {
            if (axis instanceof Object[] values) {
                return values.length;
            }
            return axis instanceof List<?> copies ? copies.size() : ((CountedAxis) axis).size();
        }

        private static Object coordinate(final Object axis, final int index) {
            if (axis instanceof Object[] values) {
                return values[index];
            }
            return axis instanceof CountedAxis counts ? counts.get(index) : ((List<?>) axis).getFirst();
        }

        private static int[] buildAxesSizeProduct(final Object[] axes) {
            final int[] product = new int[axes.length + 1];
            product[axes.length] = 1;

            // Keep looking for an empty axis even after a suffix overflows. A multiset
            // can itself be larger than the list limit, so cap each factor before multiplying.
            long total = 1;
            for (int i = axes.length - 1; i >= 0; i--) {
                final long size = axisSize(axes[i]);
                if (size == 0) {
                    return product;
                }

                if (total <= Integer.MAX_VALUE) {
                    total *= Math.min(size, Integer.MAX_VALUE + 1L);
                    if (total <= Integer.MAX_VALUE) {
                        product[i] = (int) total;
                    }
                }
            }

            if (total > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Cartesian product too large; must have size at most Integer.MAX_VALUE");
            }

            return product;
        }

        /**
         * Returns the tuple at the specified index in this Cartesian product list.
         *
         * @param index the index of the element to return.
         * @return the element at the specified index in this Cartesian product list.
         * @throws IndexOutOfBoundsException if {@code index} is out of range ({@code index < 0 || index >= size()}).
         */
        @Override
        @SuppressWarnings("unchecked")
        public List<T> get(final int index) throws IndexOutOfBoundsException {
            N.checkElementIndex(index, size());

            final int len = axes.length;

            if (len == 0) {
                return new ArrayList<>(0);
            }

            final ArrayList<T> result = new ArrayList<>(len);

            // Carry the running remainder across axes to replace 2*len divisions/modulos with len-1 divisions.
            int rem = index;
            final int last = len - 1;

            for (int k = 0; k < last; k++) {
                final int div = axesSizeProduct[k + 1];
                final int axisIdx = rem / div;
                rem -= axisIdx * div;
                result.add((T) coordinate(axes[k], axisIdx));
            }

            result.add((T) coordinate(axes[last], rem));
            return result;
        }

        @Override
        @SuppressWarnings("unchecked")
        public Iterator<List<T>> iterator() {
            if (axesSizeProduct[0] == 0) {
                return ObjIterator.empty();
            }

            final int len = axes.length;

            if (len == 0) {
                return new ObjIterator<>() {
                    private boolean hasNext = true;

                    @Override
                    public boolean hasNext() {
                        return hasNext;
                    }

                    @Override
                    public List<T> next() {
                        if (!hasNext) {
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;
                        return new ArrayList<>(0);
                    }
                };
            }

            if (len == 1 && !(axes[0] instanceof CountedAxis)) {
                final Object axis0 = axes[0];
                final int size = size();

                return new ObjIterator<>() {
                    private int cursor;

                    @Override
                    public boolean hasNext() {
                        return cursor < size;
                    }

                    @Override
                    public List<T> next() {
                        if (cursor >= size) {
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final ArrayList<T> result = new ArrayList<>(1);
                        result.add((T) coordinate(axis0, cursor++));
                        return result;
                    }
                };
            }

            // Odometer traversal eliminates all integer divisions during sequential iteration.
            return new ObjIterator<>() {
                private final int[] indices = new int[len];
                private final int[] positions = newRunPositions();
                private boolean hasNext = true;

                @Override
                public boolean hasNext() {
                    return hasNext;
                }

                @Override
                public List<T> next() {
                    if (!hasNext) {
                        throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final ArrayList<T> result = new ArrayList<>(len);

                    for (int k = 0; k < len; k++) {
                        result.add((T) runKey(axes[k], indices[k]));
                    }

                    for (int k = len - 1; k >= 0; k--) {
                        final Object axis = axes[k];
                        if (axis instanceof Object[] values) {
                            if (++indices[k] < values.length) {
                                break;
                            }
                        } else if (axis instanceof CountedAxis counts) {
                            if (++positions[k] < counts.end(indices[k]) || ++indices[k] < counts.keys.size()) {
                                break;
                            }
                            positions[k] = 0;
                        } else if (++indices[k] < ((List<?>) axis).size()) {
                            break;
                        }

                        indices[k] = 0;

                        if (k == 0) {
                            hasNext = false;
                        }
                    }

                    return result;
                }
            };
        }

        @Override
        @SuppressWarnings("unchecked")
        public void forEach(final Consumer<? super List<T>> action) {
            Objects.requireNonNull(action);

            if (axesSizeProduct[0] == 0) {
                return;
            }

            final int len = axes.length;

            if (len == 0) {
                action.accept(new ArrayList<>(0));
                return;
            }

            if (len == 1 && axes[0] instanceof Object[] values) {
                for (final Object e : values) {
                    final ArrayList<T> tuple = new ArrayList<>(1);
                    tuple.add((T) e);
                    action.accept(tuple);
                }

                return;
            }

            if (len == 2 && axes[0] instanceof Object[] axis0 && axes[1] instanceof Object[] axis1) {
                for (final Object e0 : axis0) {
                    for (final Object e1 : axis1) {
                        final ArrayList<T> tuple = new ArrayList<>(2);
                        tuple.add((T) e0);
                        tuple.add((T) e1);
                        action.accept(tuple);
                    }
                }

                return;
            }

            // For one or two compact axes, drain complete runs in lexical
            // order without a per-tuple cursor lookup or a division.
            if (len <= 2) {
                final Object first = axes[0];
                for (int i = 0, n = runCount(first); i < n; i++) {
                    final T value = (T) runKey(first, i);
                    for (int left = runLength(first, i); left > 0; left--) {
                        if (len == 1) {
                            final ArrayList<T> tuple = new ArrayList<>(1);
                            tuple.add(value);
                            action.accept(tuple);
                        } else {
                            forEachPair(value, axes[1], action);
                        }
                    }
                }
                return;
            }

            iterator().forEachRemaining(action);
        }

        @SuppressWarnings("unchecked")
        private void forEachPair(final T first, final Object second, final Consumer<? super List<T>> action) {
            for (int i = 0, n = runCount(second); i < n; i++) {
                final T value = (T) runKey(second, i);
                for (int left = runLength(second, i); left > 0; left--) {
                    final ArrayList<T> tuple = new ArrayList<>(2);
                    tuple.add(first);
                    tuple.add(value);
                    action.accept(tuple);
                }
            }
        }

        // While walking a counted axis, move to the next run only at a boundary.
        // This avoids a binary search for each tuple and keeps iterators independent.
        private int[] newRunPositions() {
            for (final Object axis : axes) {
                if (axis instanceof CountedAxis) {
                    return new int[axes.length];
                }
            }
            return N.EMPTY_INT_ARRAY;
        }

        @Override
        public int size() {
            return axesSizeProduct[0];
        }

        /**
         * Probes each axis for the corresponding element of {@code obj}, exactly as {@link #indexOf(Object)} does
         * (same result, same guard against a {@code List} whose iteration disagrees with its {@code size()}).
         */
        @Override
        public boolean contains(final Object obj) {
            // one code path with indexOf/lastIndexOf; the axis walk that was here read past the
            // last axis (ArrayIndexOutOfBoundsException) for a List whose iterator yields more elements than size().
            return productIndexOf(obj, false) >= 0;
        }

        /**
         * Computes the index of {@code obj} directly from the position of each of its elements on the corresponding
         * axis, instead of the inherited {@code O(size())} walk that builds a tuple per index. The product index
         * of a tuple is the mixed-radix number formed by its per-axis positions, so the first (lowest) product
         * index uses the first match on every axis.
         *
         * @param obj the element to search for.
         * @return the index of the first occurrence of {@code obj}, or {@code -1} if it is not in this product.
         */
        @Override
        public int indexOf(final Object obj) {
            return productIndexOf(obj, false);
        }

        /**
         * Same as {@link #indexOf(Object)}, taking the last match on every axis (duplicate axis elements give
         * duplicate tuples).
         *
         * @param obj the element to search for.
         * @return the index of the last occurrence of {@code obj}, or {@code -1} if it is not in this product.
         */
        @Override
        public int lastIndexOf(final Object obj) {
            return productIndexOf(obj, true);
        }

        private int productIndexOf(final Object obj, final boolean last) {
            if (axesSizeProduct[0] == 0 || !(obj instanceof final List<?> c) || (c.size() != axes.length)) {
                return -1;
            }

            int result = 0;

            if (InternalUtil.isIndexReadable(c)) {
                for (int axisIdx = 0, len = axes.length; axisIdx < len; axisIdx++) {
                    final Object e = c.get(axisIdx);
                    final int pos = findInAxis(axes[axisIdx], e, last);

                    if (pos < 0) {
                        return -1;
                    }

                    result += pos * axesSizeProduct[axisIdx + 1];
                }

                return result;
            }

            int axisIdx = 0;

            for (final Object e : c) {
                if (axisIdx >= axes.length) { // a list whose iteration disagrees with its size()
                    return -1;
                }

                final int pos = findInAxis(axes[axisIdx], e, last);

                if (pos < 0) {
                    return -1; // also covers an empty axis, i.e. an empty product
                }

                result += pos * axesSizeProduct[axisIdx + 1];
                axisIdx++;
            }

            return axisIdx == axes.length ? result : -1;
        }

        private static int findInAxis(final Object source, final Object e, final boolean last) {
            if (source instanceof List<?> copies) {
                return N.equals(e, copies.getFirst()) ? (last ? copies.size() - 1 : 0) : -1;
            }

            if (source instanceof CountedAxis counts) {
                for (int i = last ? counts.keys.size() - 1 : 0; i >= 0 && i < counts.keys.size(); i += last ? -1 : 1) {
                    if (N.equals(e, counts.keys.get(i))) {
                        return last ? counts.end(i) - 1 : counts.start(i);
                    }
                }
                return -1;
            }

            final Object[] axis = (Object[]) source;

            if (last) {
                for (int i = axis.length - 1; i >= 0; i--) {
                    if (N.equals(e, axis[i])) {
                        return i;
                    }
                }
            } else {
                for (int i = 0, len = axis.length; i < len; i++) {
                    if (N.equals(e, axis[i])) {
                        return i;
                    }
                }
            }

            return -1;
        }

        @Override
        public boolean equals(final Object obj) {
            if (obj == this) {
                return true;
            }

            if (obj instanceof CartesianList<?> other) {
                if (size() != other.size()) {
                    return false;
                }
                if (size() == 0) {
                    return true;
                }
                if (axes.length != other.axes.length) {
                    return false;
                }

                for (int i = 0; i < axes.length; i++) {
                    if (!sameAxis(other, i)) {
                        return false;
                    }
                }

                return true;
            }

            return super.equals(obj);
        }

        private static int runCount(final Object axis) {
            if (axis instanceof Object[] values) {
                return values.length;
            }
            return axis instanceof CountedAxis counts ? counts.keys.size() : 1;
        }

        private static Object runKey(final Object axis, final int index) {
            if (axis instanceof Object[] values) {
                return values[index];
            }
            return axis instanceof CountedAxis counts ? counts.keys.get(index) : ((List<?>) axis).getFirst();
        }

        private static int runLength(final Object axis, final int index) {
            if (axis instanceof Object[]) {
                return 1;
            }
            return axis instanceof CountedAxis counts ? counts.length(index) : ((List<?>) axis).size();
        }

        private boolean sameAxis(final CartesianList<?> other, final int axis) {
            final Object a = axes[axis];
            final Object b = other.axes[axis];
            final int storedLeft = runCount(a);
            final int storedRight = runCount(b);

            // With one constant coordinate, compare each value directly in List.equals order.
            // Comparing elements of the opposite axis to one another can reverse equals.
            if (storedLeft == 1 || storedRight == 1) {
                for (int i = 0, len = Math.max(storedLeft, storedRight); i < len; i++) {
                    if (!Objects.equals(runKey(a, storedLeft == 1 ? 0 : i), runKey(b, storedRight == 1 ? 0 : i))) {
                        return false;
                    }
                }

                return true;
            }

            final int leftStep = axesSizeProduct[axis + 1];
            final int rightStep = other.axesSizeProduct[axis + 1];
            final int leftCycle = axesSizeProduct[axis];
            final int rightCycle = other.axesSizeProduct[axis];
            if (a instanceof CountedAxis || b instanceof CountedAxis) {
                final int joint = leftCycle / Numbers.gcd(leftCycle, rightCycle) * rightCycle;
                return sameBlocks(a, leftStep, b, rightStep, joint);
            }

            final Object[] left = (Object[]) a;
            final Object[] right = (Object[]) b;
            if (leftStep == rightStep && left.length == right.length) {
                return Arrays.equals(left, right);
            }

            // Each coordinate repeats in blocks of 'step' tuples. Both full cycles divide the
            // product size, so equal coordinates must repeat with the gcd of the cycle lengths.
            // If that period cuts a block, both coordinates must be constant.
            final int period = Numbers.gcd(leftCycle, rightCycle);
            final boolean aligned = period % leftStep == 0 && period % rightStep == 0;
            final int leftCount = aligned ? period / leftStep : 1;
            final int rightCount = aligned ? period / rightStep : 1;

            // Comparing later blocks with their own first period assumes equality is transitive
            // and symmetric. Across classes (notably Date and Timestamp) this may be false.
            // In that case compare the actual pairs in tuple order through one joint cycle.
            final int jointCycle = leftCycle / period * rightCycle;
            int i = 0;
            int j = 0;

            while (i < leftCount && j < rightCount) {
                if (!Objects.equals(left[i], right[j])) {
                    return false;
                }

                if (!sameType(left[i], right[j])) {
                    return sameBlocks(left, leftStep, right, rightStep, jointCycle);
                }

                final int leftEnd = (i + 1) * leftStep;
                final int rightEnd = (j + 1) * rightStep;
                if (leftEnd <= rightEnd) {
                    i++;
                }
                if (rightEnd <= leftEnd) {
                    j++;
                }
            }

            if (!repeatsTypes(left, leftCount) || !repeatsTypes(right, rightCount)) {
                return sameBlocks(left, leftStep, right, rightStep, jointCycle);
            }

            return Arrays.equals(left, 0, left.length - leftCount, left, leftCount, left.length)
                    && Arrays.equals(right, 0, right.length - rightCount, right, rightCount, right.length);
        }

        private static boolean sameType(final Object a, final Object b) {
            return a == b || (a != null && b != null && a.getClass() == b.getClass());
        }

        private static boolean repeatsTypes(final Object[] values, final int period) {
            for (int i = period; i < values.length; i++) {
                if (!sameType(values[i - period], values[i])) {
                    return false;
                }
            }

            return true;
        }

        private static boolean sameBlocks(final Object left, final int leftStep, final Object right, final int rightStep, final int jointCycle) {
            // Both cycle lengths divide the product size. The joint cycle and every boundary
            // through its end therefore fit in int, even at Integer.MAX_VALUE.
            final int leftRuns = runCount(left);
            final int rightRuns = runCount(right);
            final int leftCycle = (int) axisSize(left) * leftStep;
            final int rightCycle = (int) axisSize(right) * rightStep;
            int i = 0;
            int j = 0;
            int leftEnd = runLength(left, i) * leftStep;
            int rightEnd = runLength(right, j) * rightStep;

            while (Objects.equals(runKey(left, i), runKey(right, j))) {
                final int end = Math.min(leftEnd, rightEnd);
                if (end == jointCycle) {
                    return true;
                }

                if (leftEnd == end) {
                    if (++i == leftRuns) {
                        i = 0;
                        leftEnd = skipCycles(end, leftCycle, rightEnd, runLength(right, j) * rightStep);
                    }
                    leftEnd += runLength(left, i) * leftStep;
                }
                if (rightEnd == end) {
                    if (++j == rightRuns) {
                        j = 0;
                        rightEnd = skipCycles(end, rightCycle, leftEnd, runLength(left, i) * leftStep);
                    }
                    rightEnd += runLength(right, j) * rightStep;
                }
            }

            return false;
        }

        // A long run can span millions of cycles of the opposite coordinate.
        // Once one complete cycle matched this key, skip identical cycles strictly
        // inside that run. Leave its end to the loop so both cursors advance together.
        private static int skipCycles(final int end, final int cycle, final int runEnd, final int runLength) {
            if (runEnd - end <= cycle || runEnd - runLength > end - cycle) {
                return end;
            }
            return end + (runEnd - end - 1) / cycle * cycle;
        }

        @Override
        public int hashCode() {
            if (size() == 0) {
                return 1;
            }

            // Folding a block of tuples with a common prefix transforms the outer list hash h
            // into scale * h + weight * prefixHash + offset. With no axes left the block is a
            // single tuple, so the List contract gives 31 * h + prefixHash. Prepend one axis
            // at a time, substituting 31 * prefixHash + elementHash for each child block.
            int scale = 31;
            int weight = 1;
            int offset = 0;

            for (int i = axes.length - 1; i >= 0; i--) {
                int nextScale = 1;
                int nextWeight = 0;
                int nextOffset = 0;

                if (axes[i] instanceof Object[] values) {
                    for (final Object e : values) {
                        nextScale *= scale;
                        nextWeight = nextWeight * scale + 31 * weight;
                        nextOffset = nextOffset * scale + weight * Objects.hashCode(e) + offset;
                    }
                } else {
                    // Apply each repeated block in one step. For a run of length n,
                    // 1 + (scale - 1) * (1 + scale + ... + scale^(n-1)) is scale^n.
                    final Object axis = axes[i];
                    for (int run = 0, n = runCount(axis); run < n; run++) {
                        final int sum = geometricSum(scale, runLength(axis, run));
                        final int factor = 1 + (scale - 1) * sum;
                        nextScale *= factor;
                        nextWeight = nextWeight * factor + 31 * weight * sum;
                        nextOffset = nextOffset * factor + (weight * Objects.hashCode(runKey(axis, run)) + offset) * sum;
                    }
                }

                scale = nextScale;
                weight = nextWeight;
                offset = nextOffset;
            }

            // Both the outer list and the empty prefix start at 1. Int wraparound is intentional.
            return scale + weight + offset;
        }

        // Folding identical blocks needs 1 + scale + ... + scale^(count-1). Double the
        // block length each step and append a block for each set bit, with List's int wraparound.
        private static int geometricSum(final int scale, final int count) {
            int factor = scale;
            int block = 1;
            int sum = 0;

            for (int n = count; n > 0; n >>>= 1) {
                if ((n & 1) != 0) {
                    sum = sum * factor + block;
                }

                block *= factor + 1;
                factor *= factor;
            }

            return sum;
        }

        /**
         * Returns a string naming this Cartesian product and the axes it was built from.
         *
         * <p>The axes are rendered instead of the product itself: the inherited
         * {@link java.util.AbstractCollection#toString()} would build every one of the {@link #size()} tuples, which
         * is precisely what this lazy view exists to avoid - for a product of a few million tuples a stray
         * {@code toString()} from a log statement or a debugger would turn into an {@link OutOfMemoryError}. The two
         * sibling combinatorial collections, {@code PowerSet} and {@code PermutationCollection}, name their factory
         * method for the same reason.</p>
         *
         * @return a string of the form {@code cartesianProduct([[1, 2], [A, B]])}.
         */
        @Override
        public String toString() {
            final StringBuilder sb = new StringBuilder("cartesianProduct([");

            for (int i = 0, len = axes.length; i < len; i++) {
                if (i > 0) {
                    sb.append(", ");
                }

                if (axes[i] instanceof Object[] values) {
                    sb.append(Arrays.toString(values));
                } else if (axes[i] instanceof CountedAxis counts) {
                    sb.append(counts);
                } else {
                    final List<?> copies = (List<?>) axes[i];

                    if (copies.size() > 1024) {
                        sb.append("nCopies(").append(copies.size()).append(", ").append(copies.getFirst()).append(')');
                    } else {
                        sb.append(copies);
                    }
                }
            }

            return sb.append("])").toString();
        }
    }

    /**
     * The Class Slice.
     *
     * @param <T> the element type exposed by this slice view
     */
    @SuppressFBWarnings("EQ_DOESNT_OVERRIDE_EQUALS")
    static final class Slice<T> extends ImmutableCollection<T> { //NOSONAR

        /** The start index. */
        private final int fromIndex;

        /** The to index. */
        private final int toIndex;

        /**
         * Creates a slice over the {@code [fromIndex, toIndex)} range of the specified array.
         * The array is wrapped, not copied, so later changes to it are visible through this slice.
         *
         * @param a the backing array.
         * @param fromIndex the start index of the slice, inclusive.
         * @param toIndex the end index of the slice, exclusive.
         * @throws IndexOutOfBoundsException if {@code fromIndex < 0} or {@code toIndex > a.length} (zero for a {@code null} array).
         * @throws IllegalArgumentException if {@code fromIndex > toIndex}.
         */
        Slice(final T[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException, IllegalArgumentException {
            this(Array.asList(a), fromIndex, toIndex);
        }

        /**
         * Creates a slice over the {@code [fromIndex, toIndex)} range of the specified list.
         * The list is wrapped, not copied, so later changes to it are visible through this slice.
         *
         * @param c the backing list; must not be {@code null}.
         * @param fromIndex the start index of the slice, inclusive.
         * @param toIndex the end index of the slice, exclusive.
         * @throws IllegalArgumentException if {@code c} is {@code null} or {@code fromIndex > toIndex}.
         * @throws IndexOutOfBoundsException if {@code fromIndex < 0} or {@code toIndex > c.size()}.
         */
        Slice(final List<? extends T> c, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
            super(listSliceBacking(N.checkArgNotNull(c, cs.c), fromIndex, toIndex));
            this.fromIndex = 0;
            this.toIndex = toIndex - fromIndex;
        }

        /**
         * Creates a slice over the {@code [fromIndex, toIndex)} range of the specified collection.
         * The collection is wrapped, not copied, so later changes to it are visible through this slice.
         * When {@code c} is not a {@code List} the range is applied by skipping/limiting during iteration.
         * A {@code null} collection is treated as size {@code 0} and yields an empty slice when {@code fromIndex == 0} and {@code toIndex == 0}.
         *
         * @param c the backing collection; may be {@code null} (treated as size {@code 0}).
         * @param fromIndex the start index of the slice, inclusive.
         * @param toIndex the end index of the slice, exclusive.
         * @throws IndexOutOfBoundsException if {@code fromIndex < 0} or {@code toIndex} exceeds the collection size (zero for a {@code null} collection).
         * @throws IllegalArgumentException if {@code fromIndex > toIndex}.
         */
        Slice(final Collection<? extends T> c, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException, IllegalArgumentException {
            super(collectionSliceBacking(c, fromIndex, toIndex));
            this.fromIndex = c instanceof List ? 0 : fromIndex;
            this.toIndex = c instanceof List ? toIndex - fromIndex : toIndex;
        }

        /**
         * Creates a slice over a non-{@code List} collection whose range the caller has already validated against
         * {@code c}'s size, as {@link CommonUtil#slice(Collection, int, int)} does. It skips the constructor's own
         * validation, which would compute the size a second time - {@code size()} is O(n) for collections such as
         * {@link java.util.concurrent.ConcurrentLinkedQueue}.
         *
         * @param <T> the element type
         * @param c the non-{@code List} backing collection, which must be non-null
         * @param fromIndex the validated start index of the slice, inclusive.
         * @param toIndex the validated end index of the slice, exclusive.
         * @return a slice over {@code [fromIndex, toIndex)} of {@code c}
         */
        static <T> Slice<T> ofValidatedRange(final Collection<? extends T> c, final int fromIndex, final int toIndex) {
            return new Slice<>(c, fromIndex, toIndex, true);
        }

        /** Trusted constructor behind {@link #ofValidatedRange(Collection, int, int)}; the flag only selects it. */
        private Slice(final Collection<? extends T> c, final int fromIndex, final int toIndex, @SuppressWarnings("unused") final boolean rangeValidated) {
            super(c);
            this.fromIndex = fromIndex;
            this.toIndex = toIndex;
        }

        private static <E> List<? extends E> listSliceBacking(final List<? extends E> c, final int fromIndex, final int toIndex) {
            return fromIndex == 0 && toIndex == c.size() ? c : c.subList(fromIndex, toIndex);
        }

        private static <E> Collection<? extends E> collectionSliceBacking(final Collection<? extends E> c, final int fromIndex, final int toIndex) {
            if (c instanceof List) {
                return listSliceBacking((List<? extends E>) c, fromIndex, toIndex);
            }

            final int size = N.size(c);

            if (fromIndex < 0 || toIndex > size) {
                throw new IndexOutOfBoundsException("Index range [" + fromIndex + ", " + toIndex + ") out of bounds for size " + size);
            }

            if (fromIndex > toIndex) {
                throw new IllegalArgumentException("fromIndex(" + fromIndex + ") > toIndex(" + toIndex + ")");
            }

            return c == null ? Collections.emptyList() : c;
        }

        // Lists are already sliced. For a nonzero offset, iteratorFrom skips whole Multiset runs by count.
        private Iterator<T> iteratorAtStart() {
            return fromIndex == 0 ? coll.iterator() : InternalUtil.iteratorFrom(coll, fromIndex);
        }

        @Override
        public boolean contains(final Object o) {
            if (fromIndex == toIndex) {
                return false;
            }

            if (coll.getClass() == ArrayList.class) {
                final ArrayList<? extends T> list = (ArrayList<? extends T>) coll;

                for (int i = fromIndex, end = Math.min(toIndex, list.size()); i < end; i++) {
                    if (N.equals(o, list.get(i))) {
                        return true;
                    }
                }

                return false;
            }

            if (InternalUtil.isIndexReadable(coll)) {
                final List<? extends T> list = (List<? extends T>) coll;

                for (int i = fromIndex, end = Math.min(toIndex, list.size()); i < end; i++) {
                    if (N.equals(o, list.get(i))) {
                        return true;
                    }
                }

                return false;
            }

            final Iterator<T> iter = iteratorAtStart();
            // Collection.contains uses the probe's equals. A custom probe can observe
            // every call, even within a run of identical references.
            final boolean skipRepeats = N.hasCompactOccurrences(N.occurrenceSource(coll)) && N.isBuiltinScalar(o);

            for (int remaining = toIndex - fromIndex; remaining > 0 && iter.hasNext(); remaining--) {
                if (N.equals(o, iter.next())) {
                    return true;
                }

                if (skipRepeats && remaining > 1) {
                    final long repeats = Iterators.repeatedPrefixSize(iter);
                    if (repeats >= remaining - 1) {
                        return false;
                    }
                    if (repeats > 0) {
                        remaining -= (int) Iterators.advanceBatch(iter, repeats);
                    }
                }
            }

            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NullPointerException if {@code c} is {@code null}.
         */
        @Override
        public boolean containsAll(final Collection<?> c) throws NullPointerException {
            for (final Object e : N.membershipElements(c)) {
                if (!contains(e)) {
                    return false;
                }
            }

            return true;
        }

        @Override
        public boolean isEmpty() {
            if (fromIndex == toIndex) {
                return true;
            } else if (fromIndex == 0) {
                return coll.isEmpty();
            }

            return size() == 0;
        }

        /**
         * Returns the number of elements this slice currently exposes.
         *
         * <p>{@code fromIndex}/{@code toIndex} are positions in the backing collection, which is <i>wrapped rather
         * than copied</i> and may therefore shrink after this slice was created. Both ends are clamped to the current
         * backing size so that {@code size()} can never over-report relative to {@link #iterator()}: without the
         * clamp, {@link #toArray()} would call {@code next()} more times than the iterator yields and fail with
         * {@link NoSuchElementException}.</p>
         *
         * @return the number of elements in the {@code [fromIndex, toIndex)} range that the backing collection still has.
         */
        @Override
        public int size() {
            if (fromIndex == toIndex) {
                return 0;
            }

            final int backingSize = coll.size();

            return N.min(toIndex, backingSize) - N.min(fromIndex, backingSize); //NOSONAR
        }

        /**
         * Returns a string representation of this slice's elements, in iteration order.
         *
         * <p>This override is required: {@link ImmutableCollection#toString()} renders the backing collection,
         * which for a {@code non-List} source is the <i>unsliced</i> one (the range is applied lazily by
         * {@link #iterator()} instead of by a {@code subList} view). Inheriting it would print every element of
         * the source - including for an empty slice - rather than the {@code [fromIndex, toIndex)} range.</p>
         *
         * @return a string representation of the elements in this slice.
         */
        @Override
        public String toString() {
            if (fromIndex == toIndex) {
                return "[]";
            }

            final Iterator<T> iter = iteratorAtStart();

            if (!iter.hasNext()) {
                return "[]";
            }

            final StringBuilder sb = new StringBuilder();
            sb.append('[');
            int remaining = toIndex - fromIndex;

            for (;;) {
                final T e = iter.next();
                sb.append(e == this ? "(this Collection)" : e);

                if (--remaining == 0 || !iter.hasNext()) {
                    return sb.append(']').toString();
                }

                sb.append(',').append(' ');
            }
        }

        @Override
        public ObjIterator<T> iterator() {
            if (fromIndex == toIndex) {
                return ObjIterator.empty();
            }

            // Skip on first traversal, including for multisets whose entry counts can change
            // without a structural change to their backing map.
            return Iterators.skipAndLimit(coll.iterator(), fromIndex, toIndex - fromIndex);
        }

        /**
         * Performs {@code action} for each element of this slice, in iteration order.
         *
         * <p>This override is required: {@link ImmutableCollection#forEach(Consumer)} delegates to the backing
         * collection, which for a {@code non-List} source is the <i>unsliced</i> one, so it visited every element of
         * the source instead of the {@code [fromIndex, toIndex)} range.</p>
         *
         * @param action the action to perform on each element.
         * @throws NullPointerException if {@code action} is {@code null}.
         */
        @Override
        public void forEach(final Consumer<? super T> action) throws NullPointerException {
            Objects.requireNonNull(action);

            if (fromIndex == toIndex) {
                return;
            }

            if (coll.getClass() == ArrayList.class) {
                // Delegate to ArrayList.forEach when the full list fits within [0, toIndex) so ArrayList's
                // fail-fast modCount checks are preserved without iterator allocation; otherwise fall through
                // to the bounded iterator loop so elements appended past toIndex are not visited.
                if (fromIndex == 0 && coll.size() <= toIndex) {
                    coll.forEach(action);
                    return;
                }
            } else if (InternalUtil.isIndexReadable(coll)) {
                // Fixed-size/immutable index-readable lists (Arrays$ArrayList, List.of variants) cannot be
                // structurally modified, so direct indexed traversal is safe.
                final List<? extends T> list = (List<? extends T>) coll;

                for (int i = fromIndex, end = Math.min(toIndex, list.size()); i < end; i++) {
                    action.accept(list.get(i));
                }

                return;
            }

            final Iterator<T> iter = iteratorAtStart();

            for (int remaining = toIndex - fromIndex; remaining > 0 && iter.hasNext(); remaining--) {
                action.accept(iter.next());
            }
        }

        /**
         * Returns a late-binding {@link Spliterator} over the elements of this slice.
         *
         * <p>This override is required for the same reason as {@link #forEach(Consumer)}: the inherited
         * {@link ImmutableCollection#spliterator()} is the backing collection's, so {@code stream()},
         * {@code parallelStream()} and {@code count()} saw the whole source. The returned spliterator reads
         * {@link #iterator()} and {@link #size()} only when traversal starts, so it follows the same live clamp as
         * they do. It reports {@link Spliterator#ORDERED} (plus {@code SIZED}/{@code SUBSIZED}) but not
         * {@code SORTED}/{@code DISTINCT}: the slice is a positional range of the source's iteration order.</p>
         *
         * @return a {@code Spliterator} over the elements of this slice.
         */
        @Override
        public Spliterator<T> spliterator() {
            return Spliterators.spliterator(this, Spliterator.ORDERED);
        }

        /**
         * {@inheritDoc}
         * @throws ArithmeticException if this slice exceeds the maximum supported array length
         */
        @Override
        public Object[] toArray() {
            final Object[] result = new Object[N.checkedResultSize(size())];
            final int written = copyTo(result, result.length);
            return written == result.length ? result : Arrays.copyOf(result, written);
        }

        private int copyTo(final Object[] a, final int size) {
            if (size == 0) {
                return 0;
            }

            int i = 0;

            if (coll.getClass() == ArrayList.class) {
                final ArrayList<? extends T> list = (ArrayList<? extends T>) coll;

                for (int idx = fromIndex, end = Math.min(toIndex, list.size()); idx < end && i < size; idx++, i++) {
                    a[i] = list.get(idx);
                }
            } else if (InternalUtil.isIndexReadable(coll)) {
                final List<? extends T> list = (List<? extends T>) coll;

                for (int idx = fromIndex, end = Math.min(toIndex, list.size()); idx < end && i < size; idx++, i++) {
                    a[i] = list.get(idx);
                }
            } else {
                final Collection<?> source = N.occurrenceSource(coll);
                if (source instanceof Multiset<?> counts) {
                    return counts.copyOccurrenceRange(fromIndex, a, size);
                }

                if (source instanceof List<?> copies && N.isCopiesList(copies)) {
                    // Every position, including a slice with a nonzero offset, has the same reference.
                    Arrays.fill(a, 0, size, copies.getFirst());
                    return size;
                }

                final Iterator<T> iter = iteratorAtStart();

                // Guarded by hasNext(): the backing collection is a live view and may shrink between the size() above
                // and this drain, in which case the array is trimmed to what the iterator actually yielded.
                for (; i < size && iter.hasNext(); i++) {
                    a[i] = iter.next();
                }
            }

            return i;
        }

        /**
         * {@inheritDoc}
         * @throws NullPointerException if {@code a} is {@code null}.
         * @throws ArrayStoreException if a slice element cannot be stored in the runtime component type of {@code a}.
         * @throws ArithmeticException if this slice exceeds the maximum supported array length
         */
        @Override
        public <A> A[] toArray(final A[] a) throws NullPointerException, ArrayStoreException {
            Objects.requireNonNull(a);

            final int size = N.checkedResultSize(size());

            if (size == 0) {
                if (a.length > 0) {
                    a[0] = null;
                }

                return a;
            }

            final A[] r = a.length >= size ? a
                    : (a.getClass() == Object[].class ? (A[]) new Object[size] : (A[]) N.newArray(a.getClass().getComponentType(), size));

            final int i = copyTo(r, size);

            if (r == a) {
                if (a.length > i) {
                    a[i] = null;
                }

                return a;
            } else if (a.length < i) {
                // Allocated r for initial size(), and the shrunk count still exceeds a.length: trim r to exact length.
                return i == r.length ? r : N.copyOf(r, i);
            } else {
                // Backing collection shrank enough to fit in the caller's array after all.
                System.arraycopy(r, 0, a, 0, i);

                if (a.length > i) {
                    a[i] = null;
                }

                return a;
            }
        }
    }

    /**
     * Checks if the specified {@code arg} is {@code null} or empty, and throws {@code IllegalArgumentException} if it is.
     *
     * @param <T> the type of the elements.
     * @param arg the iterable to check.
     * @param argNameOrErrorMsg the parameter name or error message.
     * @return an {@code Iterator} over the elements of the specified iterable.
     * @throws IllegalArgumentException if the specified {@code arg} is {@code null} or empty.
     */
    static <T> Iterator<T> iterateNonEmpty(final Iterable<T> arg, final String argNameOrErrorMsg) throws IllegalArgumentException {
        final Iterator<T> iter = isEmptyCollectionFast(arg) ? null : arg.iterator();

        if (iter == null || !iter.hasNext()) {
            if (argNameOrErrorMsg.indexOf(' ') == N.INDEX_NOT_FOUND) {
                throw new IllegalArgumentException("'" + argNameOrErrorMsg + "' cannot be null or empty");
            } else {
                throw new IllegalArgumentException(argNameOrErrorMsg);
            }
        }

        return iter;
    }
}
