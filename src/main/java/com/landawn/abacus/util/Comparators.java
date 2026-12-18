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

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.Map;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.Builder.ComparisonBuilder;
import com.landawn.abacus.util.function.ToBooleanFunction;
import com.landawn.abacus.util.function.ToByteFunction;
import com.landawn.abacus.util.function.ToCharFunction;
import com.landawn.abacus.util.function.ToFloatFunction;
import com.landawn.abacus.util.function.ToShortFunction;

/**
 * Factories for natural, reversed, key-based and lexicographic comparators.
 *
 * <p>{@link #naturalOrder()} puts nulls first and {@link #reverseOrder()} puts them last.
 * For an extracted key, the key comparator determines where a null key sorts. This does
 * not protect the extractor from null objects. Use {@link #nullsFirst(Comparator)} or
 * {@link #nullsLast(Comparator)} around the result to handle those separately.</p>
 *
 * <pre>{@code
 * Comparator<Person> byAge = Comparators.comparingInt(Person::getAge);
 * people.sort(Comparators.nullsLast(byAge.thenComparing(Person::getName, Comparators.naturalOrder())));
 * }</pre>
 *
 * <p>Size and length comparators treat null as empty. Lexicographic comparators place a
 * null container before an empty one. They compare elements in iteration order, so
 * unordered containers may produce different results for equal sets or maps. Comparing
 * iterators consumes their common prefix and the first differing pair, if any. Two
 * references to the same iterator compare equal without consuming any elements.</p>
 *
 * <p>Do not assume every comparator is serializable. Even if a wrapper implements
 * {@link Serializable}, its captured comparator or extractor must also be serializable.</p>
 *
 * @see Comparator
 * @see Comparable
 * @see Collections#sort(java.util.List, Comparator)
 * @see java.util.stream.Stream#sorted(Comparator)
 * @see ComparisonBuilder
 */
public final class Comparators {

    @SuppressWarnings("rawtypes")
    static final Comparator<Comparable> NULL_FIRST_COMPARATOR = (a, b) -> a == null ? (b == null ? 0 : -1) : (b == null ? 1 : a.compareTo(b));

    @SuppressWarnings("rawtypes")
    static final Comparator<Comparable> NULL_FIRST_REVERSED_ORDER = (a, b) -> a == null ? (b == null ? 0 : -1) : (b == null ? 1 : b.compareTo(a));

    @SuppressWarnings("rawtypes")
    static final Comparator<Comparable> NULL_LAST_COMPARATOR = (a, b) -> a == null ? (b == null ? 0 : 1) : (b == null ? -1 : a.compareTo(b));

    @SuppressWarnings("rawtypes")
    static final Comparator<Comparable> NULL_LAST_REVERSED_ORDER = (a, b) -> a == null ? (b == null ? 0 : 1) : (b == null ? -1 : b.compareTo(a));

    @SuppressWarnings("rawtypes")
    static final Comparator NATURAL_ORDER = NULL_FIRST_COMPARATOR;

    // Reversed comparison order (b.compareTo(a)) with nulls treated as greater (nulls last)
    @SuppressWarnings("rawtypes")
    static final Comparator REVERSED_ORDER = NULL_LAST_REVERSED_ORDER;

    static final Comparator<String> COMPARING_IGNORE_CASE = (a, b) -> a == null ? (b == null ? 0 : -1) : (b == null ? 1 : a.compareToIgnoreCase(b));

    // The extractor carries "& Serializable" so that Comparator.comparingInt's own Serializable marker is
    // honourable: it captures the extractor, and a plain lambda there makes every write attempt throw.
    static final Comparator<CharSequence> COMPARING_BY_LENGTH = Comparator
            .comparingInt((ToIntFunction<CharSequence> & Serializable) a -> a == null ? 0 : a.length());

    // Array.getLength(null) already returns 0, so no null guard is needed here.
    static final Comparator<Object> COMPARING_BY_ARRAY_LENGTH = Comparator.comparingInt((ToIntFunction<Object> & Serializable) Array::getLength);

    @SuppressWarnings("rawtypes")
    static final Comparator<Collection> COMPARING_BY_SIZE = Comparator.comparingInt((ToIntFunction<Collection> & Serializable) a -> a == null ? 0 : a.size());

    @SuppressWarnings("rawtypes")
    static final Comparator<Map> COMPARING_BY_MAP_SIZE = Comparator.comparingInt((ToIntFunction<Map> & Serializable) a -> a == null ? 0 : a.size());

    /**
     * A comparator for boolean arrays that compares elements lexicographically.
     * The comparison is performed element by element until a difference is found.
     * If all compared elements are equal, the shorter array is considered less than the longer array.
     * In element comparison, {@code false} is considered less than {@code true}.
     * A {@code null} array is less than any non-{@code null} array, including an empty one; two {@code null}
     * arrays are equal.
     *
     * @see Arrays#compare(boolean[], boolean[])
     */
    public static final Comparator<boolean[]> BOOLEAN_ARRAY_COMPARATOR = Arrays::compare;

    /**
     * A comparator for char arrays that compares elements lexicographically.
     * The comparison is performed element by element until a difference is found.
     * If all compared elements are equal, the shorter array is considered less than the longer array.
     * Characters are compared by their numeric values.
     * A {@code null} array is less than any non-{@code null} array, including an empty one; two {@code null}
     * arrays are equal.
     *
     * @see Arrays#compare(char[], char[])
     */
    public static final Comparator<char[]> CHAR_ARRAY_COMPARATOR = Arrays::compare;

    /**
     * A comparator for byte arrays that compares elements lexicographically.
     * The comparison is performed element by element until a difference is found.
     * If all compared elements are equal, the shorter array is considered less than the longer array.
     * Bytes are compared as signed values.
     * A {@code null} array is less than any non-{@code null} array, including an empty one; two {@code null}
     * arrays are equal.
     *
     * @see Arrays#compare(byte[], byte[])
     */
    public static final Comparator<byte[]> BYTE_ARRAY_COMPARATOR = Arrays::compare;

    /**
     * A comparator for short arrays that compares elements lexicographically.
     * The comparison is performed element by element until a difference is found.
     * If all compared elements are equal, the shorter array is considered less than the longer array.
     * Shorts are compared as signed values.
     * A {@code null} array is less than any non-{@code null} array, including an empty one; two {@code null}
     * arrays are equal.
     *
     * @see Arrays#compare(short[], short[])
     */
    public static final Comparator<short[]> SHORT_ARRAY_COMPARATOR = Arrays::compare;

    /**
     * A comparator for int arrays that compares elements lexicographically.
     * The comparison is performed element by element until a difference is found.
     * If all compared elements are equal, the shorter array is considered less than the longer array.
     * Integers are compared as signed values.
     * A {@code null} array is less than any non-{@code null} array, including an empty one; two {@code null}
     * arrays are equal.
     *
     * @see Arrays#compare(int[], int[])
     */
    public static final Comparator<int[]> INT_ARRAY_COMPARATOR = Arrays::compare;

    /**
     * A comparator for long arrays that compares elements lexicographically.
     * The comparison is performed element by element until a difference is found.
     * If all compared elements are equal, the shorter array is considered less than the longer array.
     * Longs are compared as signed values.
     * A {@code null} array is less than any non-{@code null} array, including an empty one; two {@code null}
     * arrays are equal.
     *
     * @see Arrays#compare(long[], long[])
     */
    public static final Comparator<long[]> LONG_ARRAY_COMPARATOR = Arrays::compare;

    /**
     * A comparator for float arrays that compares elements lexicographically.
     * The comparison is performed element by element until a difference is found.
     * If all compared elements are equal, the shorter array is considered less than the longer array.
     * Floats are compared using {@link Float#compare(float, float)} to handle NaN and -0.0f correctly.
     * A {@code null} array is less than any non-{@code null} array, including an empty one; two {@code null}
     * arrays are equal.
     *
     * @see Arrays#compare(float[], float[])
     */
    public static final Comparator<float[]> FLOAT_ARRAY_COMPARATOR = Arrays::compare;

    /**
     * A comparator for double arrays that compares elements lexicographically.
     * The comparison is performed element by element until a difference is found.
     * If all compared elements are equal, the shorter array is considered less than the longer array.
     * Doubles are compared using {@link Double#compare(double, double)} to handle NaN and -0.0 correctly.
     * A {@code null} array is less than any non-{@code null} array, including an empty one; two {@code null}
     * arrays are equal.
     *
     * @see Arrays#compare(double[], double[])
     */
    public static final Comparator<double[]> DOUBLE_ARRAY_COMPARATOR = Arrays::compare;

    /**
     * A comparator for Object arrays that compares elements lexicographically using natural ordering.
     * The comparison is performed element by element until a difference is found.
     * If all compared elements are equal, the shorter array is considered less than the longer array.
     * Elements are compared using their natural ordering with {@code null} considered as the minimum value.
     * A {@code null} array is less than any non-{@code null} array, including an empty one; two {@code null}
     * arrays are equal.
     *
     * @see Arrays#compare(Comparable[], Comparable[])
     */
    public static final Comparator<Object[]> OBJECT_ARRAY_COMPARATOR = (a, b) -> {
        // Keep this shortcut (also in the other array/collection comparators below): it is what makes two nulls equal,
        // and the same instance is equal without consulting the element comparator, which may reject its elements.
        if (a == b) {
            return 0;
        }

        if (a == null) {
            return -1;
        } else if (b == null) {
            return 1;
        }

        final int lenA = a.length;
        final int lenB = b.length;
        int result = 0;

        for (int i = 0, minLen = N.min(lenA, lenB); i < minLen; i++) {
            result = NATURAL_ORDER.compare(a[i], b[i]);

            if (result != 0) {
                return result;
            }
        }

        return Integer.compare(lenA, lenB);
    };

    /**
     * A comparator for Collections that compares elements lexicographically using natural ordering.
     * The comparison is performed by iterating through elements until a difference is found.
     * If all compared elements are equal, the smaller collection is considered less than the larger collection.
     * Elements are compared using their natural ordering with {@code null} considered as the minimum value.
     * A {@code null} collection is less than any non-{@code null} collection, including an empty one; two
     * {@code null} collections are equal. An empty collection is less than a non-empty collection.
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static final Comparator<Collection> COLLECTION_COMPARATOR = (a, b) -> compareIterables(a, b, NATURAL_ORDER);

    private Comparators() {
        // Utility class.
    }

    /**
     * Returns a comparator that compares {@link Comparable} objects in their natural order.
     * Null values are considered less than {@code non-null} values (nulls first).
     * This method is equivalent to {@link #nullsFirst()}.
     *
     * <p><b>Note:</b> Unlike {@link java.util.Comparator#naturalOrder()}, which throws a
     * {@link NullPointerException} when either argument is {@code null}, this comparator is
     * null-safe and treats {@code null} as less than any {@code non-null} value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("banana", null, "apple", "cherry");
     * list.sort(Comparators.naturalOrder());
     * // Result: [null, "apple", "banana", "cherry"]
     * }</pre>
     *
     * @param <T> the type of the objects being compared, must be mutually comparable through {@code Comparable<? super T>}.
     * @return a comparator that imposes the natural ordering with nulls first.
     * @see #nullsFirst()
     * @see #reverseOrder()
     */
    @SuppressWarnings({ "unchecked" })
    public static <T extends Comparable<? super T>> Comparator<T> naturalOrder() {
        return NATURAL_ORDER;
    }

    /**
     * Returns a comparator that compares {@link Comparable} objects in their natural order
     * with {@code null} values considered less than {@code non-null} values.
     * This method is equivalent to {@link #naturalOrder()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list = Arrays.asList(3, null, 1, 4, null, 2);
     * list.sort(Comparators.nullsFirst());
     * // Result: [null, null, 1, 2, 3, 4]
     * }</pre>
     *
     * @param <T> the type of the objects being compared, must be mutually comparable through {@code Comparable<? super T>}.
     * @return a comparator that considers {@code null} less than {@code non-null} values, comparing {@code non-null} values in natural order.
     * @see #naturalOrder()
     * @see #nullsLast()
     */
    public static <T extends Comparable<? super T>> Comparator<T> nullsFirst() {
        // The public bound guarantees that every T can compare with every other T.
        return (Comparator<T>) (Comparator<?>) NULL_FIRST_COMPARATOR;
    }

    /**
     * Returns a comparator that considers {@code null} values to be less than {@code non-null} values.
     * When both values are {@code non-null}, the specified comparator is used for comparison.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<String> lengthComparator = Comparator.comparingInt(String::length);
     * List<String> list = Arrays.asList("long", null, "a", "medium");
     * list.sort(Comparators.nullsFirst(lengthComparator));
     * // Result: [null, "a", "long", "medium"]
     * }</pre>
     *
     * @param <T> the type of the objects being compared.
     * @param comparator the comparator used when both values are {@code non-null}; must not be {@code null}
     * @return a comparator that considers {@code null} less than {@code non-null} values, comparing {@code non-null} values using the specified comparator.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    public static <T> Comparator<T> nullsFirst(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (comparator == NULL_FIRST_COMPARATOR) { // NOSONAR
            return (Comparator<T>) NULL_FIRST_COMPARATOR;
        }

        return (a, b) -> a == null ? (b == null ? 0 : -1) : (b == null ? 1 : comparator.compare(a, b));
    }

    /**
     * Returns a comparator that compares objects by extracting a {@link Comparable} key using the provided function.
     * The extracted keys are compared using natural ordering with {@code null} keys considered less than {@code non-null} keys.
     * This is a convenience method that combines key extraction with null-safe natural ordering comparison.
     *
     * <p><b>Note:</b> The key extractor is applied to both objects regardless of whether those objects are
     * {@code null}. If the objects themselves may be {@code null}, use
     * {@link #comparingByIfNotNullOrElseNullsFirst(Function)} instead.</p>
     *
     * <p><b>This is the same comparator as {@link #comparingBy(Function)}</b>, whose key comparison is also
     * nulls-first; the name states that policy explicitly. Use {@link #nullsLastBy(Function)} for the
     * opposite key ordering.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Person {
     *     String name;
     *     Integer age;
     * }
     * List<Person> people = new ArrayList<>(Arrays.asList(
     *     new Person() {{ name = "Bob"; age = 30; }},
     *     new Person() {{ name = "Alice"; age = null; }}
     * ));
     * people.sort(Comparators.nullsFirstBy(person -> person.age));
     * // Sorts by age with null ages first
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param <K> the mutually comparable extracted key type
     * @param keyExtractor the function to extract the comparable key from objects; must not be {@code null}.
     * @return a comparator that compares by extracted keys with nulls first
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @see #comparingByIfNotNullOrElseNullsFirst(Function)
     * @see #comparingByIfNotNullOrElseNullsLast(Function)
     */
    public static <T, K extends Comparable<? super K>> Comparator<T> nullsFirstBy(final Function<? super T, ? extends K> keyExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (a, b) -> NULL_FIRST_COMPARATOR.compare(keyExtractor.apply(a), keyExtractor.apply(b));
    }

    @SuppressWarnings("rawtypes")
    private static final Comparator NULLS_FIRST_OR_ELSE_EQUAL = (a, b) -> a == null ? (b == null ? 0 : -1) : (b == null ? 1 : 0);

    /**
     * Returns a comparator that considers {@code null} values to be less than {@code non-null} values,
     * but treats all {@code non-null} values as equal. This is useful when you only want to
     * separate {@code null} from {@code non-null} values without ordering the {@code non-null} values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("b", null, "a", null, "c");
     * list.sort(Comparators.nullsFirstOrElseEqual());
     * // Result: [null, null, "b", "a", "c"] (non-null values remain in original order)
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @return a comparator that puts nulls first and treats all {@code non-null} values as equal
     * @see #nullsFirst()
     * @see #nullsLastOrElseEqual()
     */
    @Beta
    public static <T> Comparator<T> nullsFirstOrElseEqual() {
        return NULLS_FIRST_OR_ELSE_EQUAL;
    }

    /**
     * Returns a comparator that compares {@link Comparable} objects in their natural order
     * with {@code null} values considered greater than {@code non-null} values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("banana", null, "apple", "cherry");
     * list.sort(Comparators.nullsLast());
     * // Result: ["apple", "banana", "cherry", null]
     * }</pre>
     *
     * @param <T> the type of the objects being compared, must be mutually comparable through {@code Comparable<? super T>}.
     * @return a comparator that considers {@code null} greater than {@code non-null} values, comparing {@code non-null} values in natural order.
     * @see #nullsFirst()
     */
    public static <T extends Comparable<? super T>> Comparator<T> nullsLast() {
        // The public bound guarantees that every T can compare with every other T.
        return (Comparator<T>) (Comparator<?>) NULL_LAST_COMPARATOR;
    }

    /**
     * Returns a comparator that considers {@code null} values to be greater than {@code non-null} values.
     * When both values are {@code non-null}, the specified comparator is used for comparison.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<String> reverseComparator = Comparator.reverseOrder();
     * List<String> list = Arrays.asList("b", null, "a", "c");
     * list.sort(Comparators.nullsLast(reverseComparator));
     * // Result: ["c", "b", "a", null]
     * }</pre>
     *
     * @param <T> the type of the objects being compared.
     * @param comparator the comparator used when both values are {@code non-null}; must not be {@code null}
     * @return a comparator that considers {@code null} greater than {@code non-null} values, comparing {@code non-null} values using the specified comparator.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    public static <T> Comparator<T> nullsLast(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (comparator == NULL_LAST_COMPARATOR) { // NOSONAR
            return (Comparator<T>) NULL_LAST_COMPARATOR;
        }

        return (a, b) -> a == null ? (b == null ? 0 : 1) : (b == null ? -1 : comparator.compare(a, b));
    }

    @SuppressWarnings("rawtypes")
    private static final Comparator NULLS_LAST_OR_ELSE_EQUAL = (a, b) -> a == null ? (b == null ? 0 : 1) : (b == null ? -1 : 0);

    /**
     * Returns a comparator that compares objects by extracting a {@link Comparable} key using the provided function.
     * The extracted keys are compared using natural ordering with {@code null} keys considered greater than {@code non-null} keys.
     * This is a convenience method that combines key extraction with null-safe natural ordering comparison.
     *
     * <p><b>Note:</b> The key extractor is applied to both objects regardless of whether those objects are
     * {@code null}. If the objects themselves may be {@code null}, use
     * {@link #comparingByIfNotNullOrElseNullsLast(Function)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Product {
     *     String name;
     *     Double price;
     * }
     * List<Product> products = new ArrayList<>(Arrays.asList(
     *     new Product() {{ name = "Book"; price = 19.99; }},
     *     new Product() {{ name = "Gift"; price = null; }}
     * ));
     * products.sort(Comparators.nullsLastBy(product -> product.price));
     * // Sorts by price with null prices last
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param <K> the mutually comparable extracted key type
     * @param keyExtractor the function to extract the comparable key from objects; must not be {@code null}.
     * @return a comparator that compares by extracted keys with nulls last
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @see #comparingByIfNotNullOrElseNullsFirst(Function)
     * @see #comparingByIfNotNullOrElseNullsLast(Function)
     */
    public static <T, K extends Comparable<? super K>> Comparator<T> nullsLastBy(final Function<? super T, ? extends K> keyExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (a, b) -> NULL_LAST_COMPARATOR.compare(keyExtractor.apply(a), keyExtractor.apply(b));
    }

    /**
     * Returns a comparator that considers {@code null} values to be greater than {@code non-null} values,
     * but treats all {@code non-null} values as equal. This is useful when you only want to
     * separate {@code null} from {@code non-null} values without ordering the {@code non-null} values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("b", null, "a", null, "c");
     * list.sort(Comparators.nullsLastOrElseEqual());
     * // Result: ["b", "a", "c", null, null] (non-null values remain in original order)
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @return a comparator that puts nulls last and treats all {@code non-null} values as equal
     * @see #nullsLast()
     * @see #nullsFirstOrElseEqual()
     */
    @Beta
    public static <T> Comparator<T> nullsLastOrElseEqual() {
        return NULLS_LAST_OR_ELSE_EQUAL;
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static final Comparator<u.Optional> EMPTIES_FIRST = (a, b) -> a == null || a.isEmpty() ? (b == null || b.isEmpty() ? 0 : -1)
            : (b == null || b.isEmpty() ? 1 : NATURAL_ORDER.compare(a.get(), b.get()));

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static final Comparator<u.Optional> EMPTIES_LAST = (a, b) -> a == null || a.isEmpty() ? (b == null || b.isEmpty() ? 0 : 1)
            : (b == null || b.isEmpty() ? -1 : NATURAL_ORDER.compare(a.get(), b.get()));

    /**
     * Returns a comparator for {@link u.Optional} that considers empty optionals to be less than
     * present optionals. When both optionals are present, their values are compared using
     * their natural ordering. Null optionals are treated the same as empty optionals.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<u.Optional<String>> list = Arrays.asList(
     *     u.Optional.of("b"), u.Optional.empty(), u.Optional.of("a")
     * );
     * list.sort(Comparators.emptiesFirst());
     * // Result: [Optional.empty(), Optional.of("a"), Optional.of("b")]
     * }</pre>
     *
     * @param <T> the type of the optional value, must be mutually comparable through {@code Comparable<? super T>}
     * @return a comparator that treats empty optionals as less than present optionals
     * @see #emptiesLast()
     * @see #emptiesFirst(Comparator)
     */
    @SuppressWarnings("unchecked")
    public static <T extends Comparable<? super T>> Comparator<u.Optional<T>> emptiesFirst() {
        return (Comparator<u.Optional<T>>) (Comparator<?>) EMPTIES_FIRST;
    }

    /**
     * Returns a comparator for {@link u.Optional} that considers empty optionals to be less than
     * present optionals. When both optionals are present, their values are compared using
     * the specified comparator. Null optionals are treated the same as empty optionals.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<String> lengthComparator = Comparator.comparingInt(String::length);
     * List<u.Optional<String>> list = Arrays.asList(
     *     u.Optional.of("long"), u.Optional.empty(), u.Optional.of("a")
     * );
     * list.sort(Comparators.emptiesFirst(lengthComparator));
     * // Result: [Optional.empty(), Optional.of("a"), Optional.of("long")]
     * }</pre>
     *
     * @param <T> the type of the optional value
     * @param comparator the comparator to use for comparing present values
     * @return a comparator that treats empty optionals as less than present optionals
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    public static <T> Comparator<u.Optional<T>> emptiesFirst(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (comparator == NATURAL_ORDER) { // NOSONAR
            return (Comparator<u.Optional<T>>) (Comparator<?>) EMPTIES_FIRST;
        }

        // return Comparators.<u.Optional<T>, T> comparingBy(o -> o.orElse(null), Comparator.nullsFirst(cmp));

        return (a, b) -> a == null || a.isEmpty() ? (b == null || b.isEmpty() ? 0 : -1) : (b == null || b.isEmpty() ? 1 : comparator.compare(a.get(), b.get()));
    }

    /**
     * Returns a comparator for {@link u.Optional} that considers empty optionals to be greater than
     * present optionals. When both optionals are present, their values are compared using
     * their natural ordering. Null optionals are treated the same as empty optionals.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<u.Optional<Integer>> list = Arrays.asList(
     *     u.Optional.of(2), u.Optional.empty(), u.Optional.of(1)
     * );
     * list.sort(Comparators.emptiesLast());
     * // Result: [Optional.of(1), Optional.of(2), Optional.empty()]
     * }</pre>
     *
     * @param <T> the type of the optional value, must be mutually comparable through {@code Comparable<? super T>}
     * @return a comparator that treats empty optionals as greater than present optionals
     * @see #emptiesFirst()
     * @see #emptiesLast(Comparator)
     */
    @SuppressWarnings("unchecked")
    public static <T extends Comparable<? super T>> Comparator<u.Optional<T>> emptiesLast() {
        return (Comparator<u.Optional<T>>) (Comparator<?>) EMPTIES_LAST;
    }

    /**
     * Returns a comparator for {@link u.Optional} that considers empty optionals to be greater than
     * present optionals. When both optionals are present, their values are compared using
     * the specified comparator. Null optionals are treated the same as empty optionals.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<String> reverseComparator = Comparator.reverseOrder();
     * List<u.Optional<String>> list = Arrays.asList(
     *     u.Optional.of("a"), u.Optional.empty(), u.Optional.of("b")
     * );
     * list.sort(Comparators.emptiesLast(reverseComparator));
     * // Result: [Optional.of("b"), Optional.of("a"), Optional.empty()]
     * }</pre>
     *
     * @param <T> the type of the optional value
     * @param comparator the comparator to use for comparing present values
     * @return a comparator that treats empty optionals as greater than present optionals
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    public static <T> Comparator<u.Optional<T>> emptiesLast(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (comparator == NATURAL_ORDER) { // NOSONAR
            return (Comparator<u.Optional<T>>) (Comparator<?>) EMPTIES_LAST;
        }

        // return Comparators.<u.Optional<T>, T> comparingBy(o -> o.orElse(null), Comparator.nullsLast(cmp));

        return (a, b) -> a == null || a.isEmpty() ? (b == null || b.isEmpty() ? 0 : 1) : (b == null || b.isEmpty() ? -1 : comparator.compare(a.get(), b.get()));
    }

    /**
     * Returns a comparator that compares objects by extracting a {@link Comparable} key using the provided function.
     * The extracted keys are compared using natural ordering. This method treats {@code null} keys as the minimum value
     * (equivalent to using nullsFirst for the key comparison), so it is the same comparator as
     * {@link #nullsFirstBy(Function)}.
     *
     * <p><b>Note:</b> The key extractor is applied to both objects regardless of whether those objects are
     * {@code null}. If the objects themselves may be {@code null}, use
     * {@link #comparingByIfNotNullOrElseNullsFirst(Function)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Person {
     *     String name;
     *     int age;
     * }
     * List<Person> people = new ArrayList<>(Arrays.asList(
     *     new Person() {{ name = "Bob"; age = 30; }},
     *     new Person() {{ name = "Alice"; age = 25; }}
     * ));
     * people.sort(Comparators.comparingBy(person -> person.name));
     * // Sorts people by name in natural order
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param <K> the mutually comparable extracted key type
     * @param keyExtractor the function to extract the comparable key from objects; must not be {@code null}.
     * @return a comparator that compares by extracted keys using natural ordering
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @see #nullsFirstBy(Function)
     * @see #nullsLastBy(Function)
     * @see #comparingByIfNotNullOrElseNullsFirst(Function)
     * @see #comparingByIfNotNullOrElseNullsLast(Function)
     */
    public static <T, K extends Comparable<? super K>> Comparator<T> comparingBy(final Function<? super T, ? extends K> keyExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (a, b) -> NATURAL_ORDER.compare(keyExtractor.apply(a), keyExtractor.apply(b));
    }

    /**
     * Returns a comparator that compares objects by extracting a {@link Comparable} key using the provided function,
     * but only compares {@code non-null} objects. If either object being compared is {@code null}, it is treated as less than
     * any {@code non-null} object. The extracted keys are compared using natural ordering with nulls first.
     *
     * <p>This method is useful when you want to handle {@code null} objects specially while still comparing
     * their extracted keys with null-safe natural ordering.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Person> people = Arrays.asList(
     *     new Person("Alice", 30),
     *     null,
     *     new Person("Bob", null),
     *     new Person("Charlie", 25)
     * );
     * people.sort(Comparators.comparingByIfNotNullOrElseNullsFirst(p -> p.age));
     * // Result: [null, Person("Bob", null), Person("Charlie", 25), Person("Alice", 30)]
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param <K> the mutually comparable extracted key type
     * @param keyExtractor the function to extract the comparable key from objects; must not be {@code null}.
     * @return a comparator that handles {@code null} objects and {@code null} keys appropriately
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @see #comparingBy(Function)
     * @see #comparingByIfNotNullOrElseNullsLast(Function)
     */
    @Beta
    public static <T, K extends Comparable<? super K>> Comparator<T> comparingByIfNotNullOrElseNullsFirst(final Function<? super T, ? extends K> keyExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (a, b) -> a == null ? (b == null ? 0 : -1) : (b == null ? 1 : NULL_FIRST_COMPARATOR.compare(keyExtractor.apply(a), keyExtractor.apply(b)));
    }

    /**
     * Returns a comparator that compares objects by extracting a {@link Comparable} key using the provided function,
     * but only compares {@code non-null} objects. If either object being compared is {@code null}, it is treated as greater than
     * any {@code non-null} object. The extracted keys are compared using natural ordering with nulls last.
     *
     * <p>This method is useful when you want to handle {@code null} objects specially while still comparing
     * their extracted keys with null-safe natural ordering.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Person> people = Arrays.asList(
     *     new Person("Alice", 30),
     *     null,
     *     new Person("Bob", null),
     *     new Person("Charlie", 25)
     * );
     * people.sort(Comparators.comparingByIfNotNullOrElseNullsLast(p -> p.age));
     * // Result: [Person("Charlie", 25), Person("Alice", 30), Person("Bob", null), null]
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param <K> the mutually comparable extracted key type
     * @param keyExtractor the function to extract the comparable key from objects; must not be {@code null}.
     * @return a comparator that handles {@code null} objects and {@code null} keys appropriately
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @see #comparingBy(Function)
     * @see #comparingByIfNotNullOrElseNullsFirst(Function)
     */
    @Beta
    public static <T, K extends Comparable<? super K>> Comparator<T> comparingByIfNotNullOrElseNullsLast(final Function<? super T, ? extends K> keyExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (a, b) -> a == null ? (b == null ? 0 : 1) : (b == null ? -1 : NULL_LAST_COMPARATOR.compare(keyExtractor.apply(a), keyExtractor.apply(b)));
    }

    /**
     * Returns a comparator that compares objects by extracting a key using the provided function
     * and comparing the keys with the specified comparator. This provides full control over
     * both the key extraction and the comparison logic.
     *
     * <p><b>Note:</b> The key extractor is applied to both objects regardless of whether those objects are
     * {@code null}. If the objects themselves may be {@code null}, use
     * {@link #comparingByIfNotNullOrElseNullsFirst(Function, Comparator)} or
     * {@link #comparingByIfNotNullOrElseNullsLast(Function, Comparator)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * record Address(String city) {}
     * record Person(String name, Address address) {}
     * List<Person> people = Arrays.asList(
     *     new Person("Bob", new Address("seattle")),
     *     new Person("Alice", new Address("Austin"))
     * );
     * people.sort(Comparators.comparingBy(p -> p.address().city(), String.CASE_INSENSITIVE_ORDER));
     * people.get(0).name();   // returns "Alice"
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param <U> the type of the keys extracted for comparison
     * @param keyExtractor the function to extract keys from objects; must not be {@code null}.
     * @param keyComparator the comparator to use for comparing extracted keys; must not be {@code null}.
     * @return a comparator that compares objects by their extracted keys
     * @throws IllegalArgumentException if any of {@code keyExtractor}, {@code keyComparator} is {@code null}.
     * @see #comparingByIfNotNullOrElseNullsFirst(Function, Comparator)
     * @see #comparingByIfNotNullOrElseNullsLast(Function, Comparator)
     */
    public static <T, U> Comparator<T> comparingBy(final Function<? super T, ? extends U> keyExtractor, final Comparator<? super U> keyComparator)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        N.checkArgNotNull(keyComparator, cs.keyComparator);

        return (a, b) -> keyComparator.compare(keyExtractor.apply(a), keyExtractor.apply(b));
    }

    /**
     * Returns a comparator that compares objects by extracting a key using the provided function
     * and comparing the keys with the specified comparator, but only for {@code non-null} objects.
     * If either object being compared is {@code null}, it is treated as less than any {@code non-null} object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<LocalDate> dateComparator = Comparator.naturalOrder();
     * List<Event> events = Arrays.asList(
     *     new Event("A", LocalDate.of(2023, 1, 15)),
     *     null,
     *     new Event("B", LocalDate.of(2023, 1, 10))
     * );
     * events.sort(Comparators.comparingByIfNotNullOrElseNullsFirst(
     *     e -> e.date, dateComparator));
     * // Result: [null, Event("B", 2023-01-10), Event("A", 2023-01-15)]
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param <U> the type of the keys extracted for comparison
     * @param keyExtractor the function to extract keys from objects; must not be {@code null}.
     * @param keyComparator the comparator to use for comparing extracted keys; must not be {@code null}.
     * @return a comparator that handles {@code null} objects appropriately
     * @throws IllegalArgumentException if any of {@code keyExtractor}, {@code keyComparator} is {@code null}.
     */
    public static <T, U> Comparator<T> comparingByIfNotNullOrElseNullsFirst(final Function<? super T, ? extends U> keyExtractor,
            final Comparator<? super U> keyComparator) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        N.checkArgNotNull(keyComparator, cs.keyComparator);

        return (a, b) -> a == null ? (b == null ? 0 : -1) : (b == null ? 1 : keyComparator.compare(keyExtractor.apply(a), keyExtractor.apply(b)));
    }

    /**
     * Returns a comparator that compares objects by extracting a key using the provided function
     * and comparing the keys with the specified comparator, but only for {@code non-null} objects.
     * If either object being compared is {@code null}, it is treated as greater than any {@code non-null} object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<BigDecimal> priceComparator = Comparator.reverseOrder();
     * List<Product> products = Arrays.asList(
     *     new Product("A", new BigDecimal("19.99")),
     *     null,
     *     new Product("B", new BigDecimal("29.99"))
     * );
     * products.sort(Comparators.comparingByIfNotNullOrElseNullsLast(
     *     p -> p.price, priceComparator));
     * // Result: [Product("B", 29.99), Product("A", 19.99), null]
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param <U> the type of the keys extracted for comparison
     * @param keyExtractor the function to extract keys from objects; must not be {@code null}.
     * @param keyComparator the comparator to use for comparing extracted keys; must not be {@code null}.
     * @return a comparator that handles {@code null} objects appropriately
     * @throws IllegalArgumentException if any of {@code keyExtractor}, {@code keyComparator} is {@code null}.
     */
    public static <T, U> Comparator<T> comparingByIfNotNullOrElseNullsLast(final Function<? super T, ? extends U> keyExtractor,
            final Comparator<? super U> keyComparator) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        N.checkArgNotNull(keyComparator, cs.keyComparator);

        return (a, b) -> a == null ? (b == null ? 0 : 1) : (b == null ? -1 : keyComparator.compare(keyExtractor.apply(a), keyExtractor.apply(b)));
    }

    /**
     * Returns a comparator that compares objects by extracting a boolean value using the provided function.
     * Boolean values are compared with {@code false} considered less than {@code true}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Task {
     *     String name;
     *     boolean completed;
     * }
     * List<Task> tasks = new ArrayList<>(Arrays.asList(
     *     new Task() {{ name = "write"; completed = true; }},
     *     new Task() {{ name = "test"; completed = false; }}
     * ));
     * tasks.sort(Comparators.comparingBoolean(task -> task.completed));
     * // Result: incomplete tasks first, then completed tasks
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param keyExtractor the function to extract boolean values from objects; must not be {@code null}.
     * @return a comparator that compares by extracted boolean values
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> comparingBoolean(final ToBooleanFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        // The whole comparingXxx/reversedComparingXxx primitive family is built with an explicit
        // "& Serializable" intersection so it behaves uniformly: serializable exactly when the caller's key
        // extractor is. Do not "simplify" one of these back to Comparator.comparingInt(keyExtractor::applyAsX)
        // - that returns a (Comparator & Serializable) but captures a method-reference adapter that is NOT
        // serializable, so the result carries the marker and then always throws NotSerializableException.
        return (Comparator<T> & Serializable) (a, b) -> Boolean.compare(keyExtractor.applyAsBoolean(a), keyExtractor.applyAsBoolean(b));
    }

    /**
     * Returns a comparator that compares objects by extracting a char value using the provided function.
     * Characters are compared by their numeric UTF-16 code-unit values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Grade {
     *     String student;
     *     char letter;  // e.g. 'A', 'B', 'C', etc.
     * }
     * List<Grade> grades = new ArrayList<>(Arrays.asList(
     *     new Grade() {{ student = "Bob"; letter = 'B'; }},
     *     new Grade() {{ student = "Alice"; letter = 'A'; }}
     * ));
     * grades.sort(Comparators.comparingChar(grade -> grade.letter));
     * // Result: grades sorted by letter (A, B, C, ...)
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param keyExtractor the function to extract char values from objects; must not be {@code null}.
     * @return a comparator that compares by extracted char values
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> comparingChar(final ToCharFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Character.compare(keyExtractor.applyAsChar(a), keyExtractor.applyAsChar(b));
    }

    /**
     * Returns a comparator that compares objects by extracting a byte value using the provided function.
     * Byte values are compared as signed values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Packet {
     *     byte priority;
     *     byte[] data;
     * }
     * List<Packet> packets = new ArrayList<>(Arrays.asList(
     *     new Packet() {{ priority = 2; data = new byte[] {1}; }},
     *     new Packet() {{ priority = 1; data = new byte[] {2}; }}
     * ));
     * packets.sort(Comparators.comparingByte(packet -> packet.priority));
     * // Result: packets sorted by priority (lowest to highest)
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param keyExtractor the function to extract byte values from objects; must not be {@code null}.
     * @return a comparator that compares by extracted byte values
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> comparingByte(final ToByteFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Byte.compare(keyExtractor.applyAsByte(a), keyExtractor.applyAsByte(b));
    }

    /**
     * Returns a comparator that compares objects by extracting a short value using the provided function.
     * Short values are compared as signed values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Product {
     *     String name;
     *     short quantity;
     * }
     * List<Product> inventory = new ArrayList<>(Arrays.asList(
     *     new Product() {{ name = "Book"; quantity = 10; }},
     *     new Product() {{ name = "Pen"; quantity = 2; }}
     * ));
     * inventory.sort(Comparators.comparingShort(product -> product.quantity));
     * // Result: products sorted by quantity (lowest to highest)
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param keyExtractor the function to extract short values from objects; must not be {@code null}.
     * @return a comparator that compares by extracted short values
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> comparingShort(final ToShortFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Short.compare(keyExtractor.applyAsShort(a), keyExtractor.applyAsShort(b));
    }

    /**
     * Returns a comparator that compares objects by extracting an int value using the provided function.
     * Integer values are compared as signed values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Person {
     *     String name;
     *     int age;
     * }
     * List<Person> people = new ArrayList<>(Arrays.asList(
     *     new Person() {{ name = "Bob"; age = 30; }},
     *     new Person() {{ name = "Alice"; age = 25; }}
     * ));
     * people.sort(Comparators.comparingInt(person -> person.age));
     * // Result: people sorted by age (youngest to oldest)
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param keyExtractor the function to extract int values from objects; must not be {@code null}.
     * @return a comparator that compares by extracted int values
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> comparingInt(final ToIntFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Integer.compare(keyExtractor.applyAsInt(a), keyExtractor.applyAsInt(b));
    }

    /**
     * Returns a comparator that compares objects by extracting a long value using the provided function.
     * Long values are compared as signed values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class File {
     *     String name;
     *     long size;
     * }
     * List<File> files = new ArrayList<>(Arrays.asList(
     *     new File() {{ name = "large.log"; size = 1024L; }},
     *     new File() {{ name = "small.log"; size = 128L; }}
     * ));
     * files.sort(Comparators.comparingLong(file -> file.size));
     * // Result: files sorted by size (smallest to largest)
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param keyExtractor the function to extract long values from objects; must not be {@code null}.
     * @return a comparator that compares by extracted long values
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> comparingLong(final ToLongFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Long.compare(keyExtractor.applyAsLong(a), keyExtractor.applyAsLong(b));
    }

    /**
     * Returns a comparator that compares objects by extracting a float value using the provided function.
     * Float values are compared using {@link Float#compare(float, float)} to properly handle NaN and -0.0f.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Measurement {
     *     String name;
     *     float value;
     * }
     * List<Measurement> measurements = new ArrayList<>(Arrays.asList(
     *     new Measurement() {{ name = "high"; value = 9.5f; }},
     *     new Measurement() {{ name = "low"; value = 2.0f; }}
     * ));
     * measurements.sort(Comparators.comparingFloat(m -> m.value));
     * // Result: measurements sorted by value (lowest to highest)
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param keyExtractor the function to extract float values from objects; must not be {@code null}.
     * @return a comparator that compares by extracted float values
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> comparingFloat(final ToFloatFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Float.compare(keyExtractor.applyAsFloat(a), keyExtractor.applyAsFloat(b));
    }

    /**
     * Returns a comparator that compares objects by extracting a double value using the provided function.
     * Double values are compared using {@link Double#compare(double, double)} to properly handle NaN and -0.0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Score {
     *     String player;
     *     double points;
     * }
     * List<Score> scores = new ArrayList<>(Arrays.asList(
     *     new Score() {{ player = "Bob"; points = 7.5d; }},
     *     new Score() {{ player = "Alice"; points = 9.0d; }}
     * ));
     * scores.sort(Comparators.comparingDouble(score -> score.points));
     * // Result: scores sorted by points (lowest to highest)
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param keyExtractor the function to extract double values from objects; must not be {@code null}.
     * @return a comparator that compares by extracted double values
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> comparingDouble(final ToDoubleFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Double.compare(keyExtractor.applyAsDouble(a), keyExtractor.applyAsDouble(b));
    }

    /**
     * Returns a comparator that compares strings ignoring case differences.
     * Null values are considered less than {@code non-null} values. This comparator
     * uses {@link String#compareToIgnoreCase(String)} for the comparison.
     *
     * <p><b>Case folding is simple and locale-independent.</b> Comparison is by Unicode code point with
     * {@code toUpperCase} then {@code toLowerCase} applied to each, so supplementary code points are folded
     * correctly, but:</p>
     * <ul>
     *   <li>it is <i>simple</i> folding, not <i>full</i> folding - {@code "straße"} does not match
     *       {@code "STRASSE"}</li>
     *   <li>no locale is consulted, so it is not a substitute for {@link java.text.Collator}; the
     *       Turkish dotted/dotless {@code I} rules, for instance, are not applied</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> names = Arrays.asList("john", "Alice", null, "BOB");
     * names.sort(Comparators.comparingIgnoreCase());
     * // Result: [null, "Alice", "BOB", "john"]
     * }</pre>
     *
     * @return a case-insensitive string comparator with nulls first
     */
    public static Comparator<String> comparingIgnoreCase() {
        return COMPARING_IGNORE_CASE;
    }

    /**
     * Returns a comparator that compares objects by extracting a String value using the provided function
     * and comparing them ignoring case differences. Null extracted strings are considered less than
     * {@code non-null} strings.
     *
     * <p><b>Note:</b> The key extractor is applied to both objects regardless of whether those objects are
     * {@code null}; only the extracted strings are compared null-safely. Wrap the result in
     * {@link #nullsFirst(Comparator)} or {@link #nullsLast(Comparator)} if the objects themselves may be
     * {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class User {
     *     String username;
     *     String email;
     * }
     * List<User> users = new ArrayList<>(Arrays.asList(
     *     new User() {{ username = "bob"; email = "bob@example.com"; }},
     *     new User() {{ username = "alice"; email = "Alice@example.com"; }}
     * ));
     * users.sort(Comparators.comparingIgnoreCase(user -> user.email));
     * // Result: users sorted by email case-insensitively
     * }</pre>
     *
     * @param <T> the type of the objects being compared
     * @param keyExtractor the function to extract String values from objects; must not be {@code null}.
     * @return a comparator that performs case-insensitive comparison on extracted strings
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> comparingIgnoreCase(final Function<? super T, String> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (a, b) -> COMPARING_IGNORE_CASE.compare(keyExtractor.apply(a), keyExtractor.apply(b));
    }

    /**
     * Returns a comparator for {@link Map.Entry} objects that compares entries by their keys
     * using the keys' natural ordering. Keys must implement {@link Comparable}.
     *
     * <p><b>Note:</b> The returned comparator throws a {@link NullPointerException} if either
     * entry being compared is {@code null} (a {@code null} key compares as less than a
     * {@code non-null} key, but a {@code null} entry is not tolerated).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> scores = N.asMap("Bob", 80, "Alice", 95);
     * List<Map.Entry<String, Integer>> entries = scores.entrySet().stream()
     *     .collect(Collectors.toList());
     * entries.sort(Comparators.comparingByKey());
     * // Result: entries sorted by key in natural order
     * }</pre>
     *
     * @param <K> the key type, must extend Comparable
     * @param <V> the value type
     * @return a comparator that compares map entries by their keys
     */
    public static <K extends Comparable<? super K>, V> Comparator<Map.Entry<K, V>> comparingByKey() {
        return (a, b) -> NATURAL_ORDER.compare(a.getKey(), b.getKey());
    }

    /**
     * Returns a comparator for {@link Map.Entry} objects that compares entries by their values
     * using the values' natural ordering. Values must implement {@link Comparable}.
     *
     * <p><b>Note:</b> The returned comparator throws a {@link NullPointerException} if either
     * entry being compared is {@code null} (a {@code null} value compares as less than a
     * {@code non-null} value, but a {@code null} entry is not tolerated).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> scores = N.asMap("Bob", 80, "Alice", 95);
     * List<Map.Entry<String, Integer>> sortedScores = scores.entrySet().stream()
     *     .sorted(Comparators.comparingByValue())
     *     .collect(Collectors.toList());
     * // Result: entries sorted by score value (lowest to highest)
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type, must extend Comparable
     * @return a comparator that compares map entries by their values
     */
    public static <K, V extends Comparable<? super V>> Comparator<Map.Entry<K, V>> comparingByValue() {
        return (a, b) -> NATURAL_ORDER.compare(a.getValue(), b.getValue());
    }

    /**
     * Returns a comparator for {@link Map.Entry} objects that compares entries by their keys
     * using the specified comparator.
     *
     * <p><b>Note:</b> The returned comparator throws a {@link NullPointerException} if either
     * entry being compared is {@code null} (null-key handling is delegated to the supplied
     * comparator, but a {@code null} entry is not tolerated).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<String> lengthComparator = Comparator.comparingInt(String::length);
     * Map<String, Integer> scores = N.asMap("bb", 80, "a", 95);
     * List<Map.Entry<String, Integer>> entries = new ArrayList<>(scores.entrySet());
     * entries.sort(Comparators.comparingByKey(lengthComparator));
     * // Result: entries sorted by key length
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param comparator the comparator to use for comparing keys
     * @return a comparator that compares map entries by their keys
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    public static <K, V> Comparator<Map.Entry<K, V>> comparingByKey(final Comparator<? super K> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return (a, b) -> comparator.compare(a.getKey(), b.getKey());
    }

    /**
     * Returns a comparator for {@link Map.Entry} objects that compares entries by their values
     * using the specified comparator.
     *
     * <p><b>Note:</b> The returned comparator throws a {@link NullPointerException} if either
     * entry being compared is {@code null} (null-value handling is delegated to the supplied
     * comparator, but a {@code null} entry is not tolerated).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<Integer> reverseOrder = Comparator.reverseOrder();
     * Map<String, Integer> scores = N.asMap("Bob", 80, "Alice", 95);
     * List<Map.Entry<String, Integer>> topScores = scores.entrySet().stream()
     *     .sorted(Comparators.comparingByValue(reverseOrder))
     *     .collect(Collectors.toList());
     * // Result: entries sorted by score value (highest to lowest)
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param comparator the comparator to use for comparing values
     * @return a comparator that compares map entries by their values
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    public static <K, V> Comparator<Map.Entry<K, V>> comparingByValue(final Comparator<? super V> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return (a, b) -> comparator.compare(a.getValue(), b.getValue());
    }

    /**
     * Returns a comparator that compares {@link CharSequence} objects by their length.
     * Null values are treated as having length 0. This comparator can be used with
     * String, StringBuilder, StringBuffer, and other CharSequence implementations.
     *
     * <p>Length means {@link CharSequence#length()}, i.e. the number of UTF-16 <i>code units</i>, not code
     * points: a string holding one supplementary character counts as 2 and therefore ties with
     * {@code "ab"}. Use {@code Comparators.comparingInt(s -> s.codePointCount(0, s.length()))} if you need
     * code-point length.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> words = Arrays.asList("short", "a", "medium", "very long string");
     * words.sort(Comparators.comparingByLength());
     * // Result: ["a", "short", "medium", "very long string"]
     * }</pre>
     *
     * @param <T> the type of {@link CharSequence} being compared
     * @return a comparator that compares {@code CharSequence} instances by their length, with {@code null} treated as length 0
     * @see #comparingByArrayLength()
     * @see #comparingBySize()
     */
    public static <T extends CharSequence> Comparator<T> comparingByLength() {
        return (Comparator<T>) COMPARING_BY_LENGTH;
    }

    /**
     * Returns a comparator that compares arrays by their length.
     * This works with any array type (primitive or object arrays).
     * Null arrays are treated as having length 0.
     *
     * <p><b>Note:</b> The type parameter {@code <T>} is unbounded, so this method does not
     * enforce an array type at compile time. If a {@code non-null}, non-array object is
     * compared, the returned comparator throws an {@link IllegalArgumentException} at
     * compare time.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<int[]> arrays = Arrays.asList(
     *     new int[] {1, 2, 3},
     *     new int[] {1},
     *     new int[] {1, 2, 3, 4, 5}
     * );
     * arrays.sort(Comparators.comparingByArrayLength());
     * // Result: arrays sorted by length: [1], [1,2,3], [1,2,3,4,5]
     * }</pre>
     *
     * @param <T> the type of array being compared
     * @return a comparator that compares arrays by length
     */
    public static <T> Comparator<T> comparingByArrayLength() {
        return (Comparator<T>) COMPARING_BY_ARRAY_LENGTH;
    }

    /**
     * Returns a comparator that compares {@link Collection} objects by their size.
     * Null collections are treated as having size 0. This works with List, Set,
     * and other Collection implementations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<List<String>> lists = Arrays.asList(
     *     Arrays.asList("a", "b", "c"),
     *     Arrays.asList("x"),
     *     Arrays.asList("m", "n")
     * );
     * lists.sort(Comparators.comparingBySize());
     * // Result: lists sorted by size: ["x"], ["m","n"], ["a","b","c"]
     * }</pre>
     *
     * @param <T> the type of Collection being compared
     * @return a comparator that compares Collections by size
     */
    @SuppressWarnings("rawtypes")
    public static <T extends Collection> Comparator<T> comparingBySize() {
        return (Comparator<T>) COMPARING_BY_SIZE;
    }

    /**
     * Returns a comparator that compares {@link Map} objects by their size.
     * Null maps are treated as having size 0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Map<String, Integer>> maps = Arrays.asList(
     *     Map.of("a", 1, "b", 2, "c", 3),
     *     Map.of("x", 1),
     *     Map.of("m", 1, "n", 2)
     * );
     * maps.sort(Comparators.comparingByMapSize());
     * // Result: maps sorted by size (1, 2, 3 entries)
     * }</pre>
     *
     * @param <T> the type of Map being compared
     * @return a comparator that compares Maps by size
     */
    @SuppressWarnings("rawtypes")
    public static <T extends Map> Comparator<T> comparingByMapSize() {
        return (Comparator<T>) COMPARING_BY_MAP_SIZE;
    }

    /**
     * Returns a comparator that compares {@code Object[]} arrays using the specified comparator
     * for element-wise comparison. The arrays are compared lexicographically, with shorter
     * arrays considered less than longer arrays when all compared elements are equal.
     *
     * <p>The comparison algorithm:</p>
     * <ol>
     *   <li>A {@code null} array is less than any non-{@code null} array, including an empty one; two
     *       {@code null} arrays are equal. An empty array is less than a non-empty array</li>
     *   <li>Elements are compared in order using the provided comparator</li>
     *   <li>The first non-equal comparison determines the result</li>
     *   <li>If all compared elements are equal, the shorter array is considered less</li>
     * </ol>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<Object[]> cmp = Comparators.comparingObjArray(String.CASE_INSENSITIVE_ORDER);
     * Object[] arr1 = {"apple", "banana"};
     * Object[] arr2 = {"APPLE", "CHERRY"};
     * int result = cmp.compare(arr1, arr2);   // returns negative (banana < cherry)
     * }</pre>
     *
     * <p><b>The element comparator is applied unchecked.</b> {@code comparator} is accepted at any element type so
     * that a narrower comparator such as {@link String#CASE_INSENSITIVE_ORDER} can be used on an
     * {@code Object[]}; nothing verifies that the array elements are acceptable to it. The <i>returned
     * comparator</i> therefore throws {@link ClassCastException} at comparison time if an element is not of
     * the type {@code comparator} expects. Use {@link #comparingArray(Comparator)} when the element type is known -
     * it is checked at compile time.</p>
     *
     * @param comparator the comparator to use for comparing array elements; must not be {@code null}
     * @return a comparator that performs lexicographic comparison of Object arrays
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @see #comparingArray(Comparator)
     */
    @SuppressWarnings("rawtypes")
    public static Comparator<Object[]> comparingObjArray(final Comparator<?> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return comparingArray((Comparator) comparator);
    }

    /**
     * Returns a comparator that compares arrays of {@link Comparable} elements using their
     * natural ordering. The arrays are compared lexicographically, with shorter arrays
     * considered less than longer arrays when all compared elements are equal.
     *
     * <p>This method is equivalent to calling {@code comparingArray(Comparators.naturalOrder())}
     * (null elements are treated as the minimum value)
     * but is type-safe for arrays of Comparable elements.
     * A {@code null} array is less than any non-{@code null} array, including an empty one; two {@code null}
     * arrays are equal. An empty array is less than a non-empty array - the same rule as
     * {@link #OBJECT_ARRAY_COMPARATOR} and {@link Arrays#compare(Comparable[], Comparable[])}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] arr1 = {"apple", "banana"};
     * String[] arr2 = {"apple", "cherry"};
     * Comparator<String[]> cmp = Comparators.comparingArray();
     * int result = cmp.compare(arr1, arr2);   // returns negative (banana < cherry)
     * }</pre>
     *
     * @param <T> the type of Comparable elements in the arrays
     * @return a comparator that performs lexicographic comparison using natural ordering
     */
    @SuppressWarnings("unchecked")
    public static <T extends Comparable<? super T>> Comparator<T[]> comparingArray() {
        return (Comparator<T[]>) (Comparator<?>) OBJECT_ARRAY_COMPARATOR;
    }

    /**
     * Returns a comparator that compares arrays of elements using the specified comparator
     * for element-wise comparison. The arrays are compared lexicographically.
     *
     * <p>The comparison algorithm:</p>
     * <ol>
     *   <li>A {@code null} array is less than any non-{@code null} array, including an empty one; two
     *       {@code null} arrays are equal</li>
     *   <li>An empty array is considered less than a non-empty array</li>
     *   <li>Elements are compared in order until a difference is found</li>
     *   <li>If all compared elements are equal, the shorter array is considered less</li>
     * </ol>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<Integer[]> cmp = Comparators.comparingArray(Integer::compare);
     * Integer[] arr1 = {1, 2, 3};
     * Integer[] arr2 = {1, 2, 3, 4};
     * int result = cmp.compare(arr1, arr2);   // returns negative (arr1 is shorter)
     * }</pre>
     *
     * @param <T> the type of elements in the arrays
     * @param comparator the comparator to use for comparing array elements
     * @return a comparator that performs lexicographic comparison of arrays
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    public static <T> Comparator<T[]> comparingArray(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (comparator == NATURAL_ORDER) { // NOSONAR
            return (Comparator<T[]>) (Comparator<?>) OBJECT_ARRAY_COMPARATOR;
        }

        return (a, b) -> {
            if (a == b) {
                return 0;
            }

            if (a == null) {
                return -1;
            } else if (b == null) {
                return 1;
            }

            final int lenA = a.length;
            final int lenB = b.length;
            int result = 0;

            for (int i = 0, minLen = N.min(lenA, lenB); i < minLen; i++) {
                result = comparator.compare(a[i], b[i]);

                if (result != 0) {
                    return result;
                }
            }

            return Integer.compare(lenA, lenB);
        };
    }

    /**
     * Returns a comparator that compares {@link Collection} objects containing {@link Comparable}
     * elements using their natural ordering. The collections are compared lexicographically
     * by iterating through their elements in order.
     *
     * <p>This method is particularly useful for comparing Lists, Sets, or other Collections
     * where element order matters. For Sets, the iteration order depends on the Set implementation.</p>
     * A {@code null} collection is less than any non-{@code null} collection, including an empty one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list1 = Arrays.asList(1, 2, 3);
     * List<Integer> list2 = Arrays.asList(1, 2, 4);
     * Comparator<List<Integer>> cmp = Comparators.comparingCollection();
     * int result = cmp.compare(list1, list2);   // returns negative (3 < 4)
     * }</pre>
     *
     * @param <T> the mutually comparable element type
     * @param <C> the type of Collection containing those elements
     * @return a comparator that performs lexicographic comparison using natural ordering
     */
    @SuppressWarnings("unchecked")
    public static <T extends Comparable<? super T>, C extends Collection<? extends T>> Comparator<C> comparingCollection() {
        return (Comparator<C>) (Comparator<?>) COLLECTION_COMPARATOR;
    }

    /**
     * Returns a comparator that compares {@link Collection} objects using the specified
     * comparator for element-wise comparison. The collections are compared lexicographically
     * by iterating through their elements in order.
     *
     * <p>The comparison algorithm:</p>
     * <ol>
     *   <li>A {@code null} collection is less than any non-{@code null} collection, including an empty one;
     *       two {@code null} collections are equal. An empty collection is less than a non-empty one</li>
     *   <li>Elements are compared in iteration order until a difference is found</li>
     *   <li>If all compared elements are equal, the collection exhausted first is considered less</li>
     * </ol>
     *
     * <p>The comparison is driven by the collections' iterators, so a collection whose {@code size()}
     * disagrees with what its iterator yields is compared by its actual contents.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<List<String>> cmp = Comparators.comparingCollection(String.CASE_INSENSITIVE_ORDER);
     * List<String> list1 = Arrays.asList("apple", "BANANA");
     * List<String> list2 = Arrays.asList("APPLE", "banana", "cherry");
     * int result = cmp.compare(list1, list2);   // returns negative (smaller size)
     * }</pre>
     *
     * @param <T> the type of elements in the collections
     * @param <C> the type of Collection
     * @param comparator the comparator to use for comparing collection elements
     * @return a comparator that performs lexicographic comparison of collections
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    public static <T, C extends Collection<? extends T>> Comparator<C> comparingCollection(final Comparator<? super T> comparator)
            throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (comparator == NATURAL_ORDER) { // NOSONAR
            return (Comparator<C>) (Comparator<?>) COLLECTION_COMPARATOR;
        }

        return (a, b) -> compareIterables(a, b, comparator);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static final Comparator<Iterable> ITERABLE_COMPARATOR = (a, b) -> compareIterables(a, b, NATURAL_ORDER);

    private static <T> int compareIterables(final Iterable<? extends T> a, final Iterable<? extends T> b, final Comparator<? super T> comparator) {
        if (a == b) {
            return 0;
        }

        if (a == null) {
            return -1;
        } else if (b == null) {
            return 1;
        }

        return compareIterators(CommonUtil.comparisonIterator(a), CommonUtil.comparisonIterator(b), comparator);
    }

    /**
     * Returns a comparator that compares {@link Iterable} objects containing {@link Comparable}
     * elements using their natural ordering. The iterables are compared lexicographically
     * by iterating through their elements.
     *
     * <p>This method works with any Iterable implementation, including custom iterables.
     * The comparison continues until one iterable is exhausted or a difference is found.</p>
     * A {@code null} iterable is less than any non-{@code null} iterable, including an empty one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterable<String> iter1 = Arrays.asList("apple", "banana");
     * Iterable<String> iter2 = Arrays.asList("apple", "cherry");
     * Comparator<Iterable<String>> cmp = Comparators.comparingIterable();
     * int result = cmp.compare(iter1, iter2);   // returns negative (banana < cherry)
     * }</pre>
     *
     * @param <T> the mutually comparable element type
     * @param <C> the type of Iterable containing those elements
     * @return a comparator that performs lexicographic comparison using natural ordering
     */
    @SuppressWarnings("unchecked")
    public static <T extends Comparable<? super T>, C extends Iterable<? extends T>> Comparator<C> comparingIterable() {
        return (Comparator<C>) (Comparator<?>) ITERABLE_COMPARATOR;
    }

    /**
     * Returns a comparator that compares {@link Iterable} objects using the specified
     * comparator for element-wise comparison. The iterables are compared lexicographically
     * by iterating through their elements until a difference is found or one is exhausted.
     *
     * <p>The comparison algorithm:</p>
     * <ol>
     *   <li>A {@code null} iterable is less than any non-{@code null} iterable, including an empty one;
     *       two {@code null} iterables are equal. An empty iterable is less than a non-empty one</li>
     *   <li>Elements are compared in iteration order</li>
     *   <li>If one iterable is exhausted first, it is considered less</li>
     *   <li>If both are exhausted simultaneously with all elements equal, they are equal</li>
     * </ol>
     *
     * <p>If both arguments are the same object, the comparator returns {@code 0} without
     * requesting an iterator. This preserves reflexivity for one-shot {@code Iterable}
     * implementations whose {@link Iterable#iterator()} method returns the same iterator.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<Iterable<Person>> cmp = Comparators.comparingIterable(
     *     Comparator.comparing(Person::getAge)
     * );
     * Iterable<Person> team1 = getTeam1();
     * Iterable<Person> team2 = getTeam2();
     * int result = cmp.compare(team1, team2);
     * }</pre>
     *
     * @param <T> the type of elements in the iterables
     * @param <C> the type of Iterable
     * @param comparator the comparator to use for comparing iterable elements
     * @return a comparator that performs lexicographic comparison of iterables
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    public static <T, C extends Iterable<? extends T>> Comparator<C> comparingIterable(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (comparator == NATURAL_ORDER) { // NOSONAR
            return (Comparator<C>) (Comparator<?>) ITERABLE_COMPARATOR;
        }

        return (a, b) -> compareIterables(a, b, comparator);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static final Comparator<Iterator> ITERATOR_COMPARATOR = (a, b) -> compareIterators(a, b, NATURAL_ORDER);

    static <T> int compareIterators(final Iterator<? extends T> a, final Iterator<? extends T> b, final Comparator<? super T> comparator) {
        // Distinct one-shot iterables may return the same iterator. Advancing it twice would skip elements.
        if (a == b) {
            return 0;
        }

        if (a == null) {
            return -1;
        } else if (b == null) {
            return 1;
        }

        // A view's size may no longer match the number of elements its iterator returns.
        final boolean runs = ImmutableIterator.independentRuns(a, b);
        while (a.hasNext()) {
            if (!b.hasNext()) {
                return 1;
            }

            final T left = a.next();
            final T right = b.next();
            final int result = comparator.compare(left, right);
            if (result != 0) {
                return result;
            }

            if (runs && CommonUtil.canSkipSelfComparisons(left, comparator) && CommonUtil.isBuiltinScalar(right)) {
                ImmutableIterator.skipEqualTails(a, b, Long.MAX_VALUE);
            }
        }

        return b.hasNext() ? -1 : 0;
    }

    /**
     * Returns a comparator that compares {@link Iterator} objects containing {@link Comparable}
     * elements using their natural ordering. The iterators are compared lexicographically
     * by consuming elements from both iterators until a difference is found or one is exhausted.
     *
     * <p><strong>Warning:</strong> This comparator consumes elements from the iterators during
     * comparison, so later traversal resumes after the consumed elements. When both arguments are
     * the same iterator object, or either argument is {@code null}, no elements are consumed.</p>
     * A {@code null} iterator is less than any non-{@code null} iterator, including an already-exhausted one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter1 = Arrays.asList(1, 2, 3).iterator();
     * Iterator<Integer> iter2 = Arrays.asList(1, 2, 4).iterator();
     * Comparator<Iterator<Integer>> cmp = Comparators.comparingIterator();
     * int result = cmp.compare(iter1, iter2);   // returns negative (3 < 4)
     * // Note: iter1 and iter2 are now exhausted
     * }</pre>
     *
     * @param <T> the mutually comparable element type
     * @param <C> the type of Iterator containing those elements
     * @return a comparator that performs lexicographic comparison using natural ordering
     */
    @SuppressWarnings("unchecked")
    public static <T extends Comparable<? super T>, C extends Iterator<? extends T>> Comparator<C> comparingIterator() {
        return (Comparator<C>) (Comparator<?>) ITERATOR_COMPARATOR;
    }

    /**
     * Returns a comparator that compares {@link Iterator} objects using the specified
     * comparator for element-wise comparison. The iterators are compared lexicographically
     * by consuming elements from both iterators.
     *
     * <p><strong>Warning:</strong> This comparator consumes elements from the iterators during
     * comparison, so later traversal resumes after the consumed elements. When both arguments are
     * the same iterator object, or either argument is {@code null}, no elements are consumed.
     * Use {@link #comparingIterable(Comparator)} with a repeatable iterable if later comparisons
     * must start from the original contents.</p>
     *
     * <p>The comparison algorithm:</p>
     * <ol>
     *   <li>A {@code null} iterator is less than any non-{@code null} iterator, including an already-exhausted
     *       one; two {@code null} iterators are equal. An exhausted iterator is less than a non-exhausted one</li>
     *   <li>Elements are consumed and compared until a difference is found</li>
     *   <li>If one iterator is exhausted first, it is considered less</li>
     * </ol>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter1 = getDataStream1();
     * Iterator<String> iter2 = getDataStream2();
     * Comparator<Iterator<String>> cmp = Comparators.comparingIterator(String::compareToIgnoreCase);
     * int result = cmp.compare(iter1, iter2);
     * // Both iterators are now partially or fully consumed
     * }</pre>
     *
     * @param <T> the type of elements in the iterators
     * @param <C> the type of Iterator
     * @param comparator the comparator to use for comparing iterator elements
     * @return a comparator that performs lexicographic comparison of iterators
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    public static <T, C extends Iterator<? extends T>> Comparator<C> comparingIterator(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (comparator == NATURAL_ORDER) { // NOSONAR
            return (Comparator<C>) (Comparator<?>) ITERATOR_COMPARATOR;
        }

        return (a, b) -> compareIterators(a, b, comparator);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static final Comparator<Map> MAP_BY_KEY_COMPARATOR = (a, b) -> {
        if (a == b) {
            return 0;
        }

        if (a == null) {
            return -1;
        } else if (b == null) {
            return 1;
        }

        return compareIterators(a.keySet().iterator(), b.keySet().iterator(), NATURAL_ORDER);
    };

    /**
     * Returns a comparator that compares {@link Map} objects by their keys using the natural
     * ordering of the keys. The maps are compared by iterating through their key sets in the
     * order returned by the map's key set iterator.
     *
     * <p><strong>Note:</strong> The comparison order depends on the Map implementation. For predictable results,
     * use sorted maps (e.g., TreeMap) or maps with consistent iteration order (e.g., LinkedHashMap).</p>
     * A {@code null} map is less than any non-{@code null} map, including an empty one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map1 = new TreeMap<>();
     * map1.put("apple", 1);
     * map1.put("banana", 2);
     *
     * Map<String, Integer> map2 = new TreeMap<>();
     * map2.put("apple", 1);
     * map2.put("cherry", 3);
     *
     * Comparator<Map<String, Integer>> cmp = Comparators.comparingMapByKey();
     * int result = cmp.compare(map1, map2);   // returns negative (banana < cherry)
     * }</pre>
     *
     * @param <K> the mutually comparable key type
     * @param <M> the type of Map with Comparable keys
     * @return a comparator that compares maps by their keys using natural ordering
     */
    @SuppressWarnings("unchecked")
    public static <K extends Comparable<? super K>, M extends Map<? extends K, ?>> Comparator<M> comparingMapByKey() {
        return (Comparator<M>) (Comparator<?>) MAP_BY_KEY_COMPARATOR;
    }

    /**
     * Returns a comparator that compares {@link Map} objects by their keys using the specified
     * comparator. The maps are compared by iterating through their key sets in the order
     * returned by the map's key set iterator.
     *
     * <p>The comparison algorithm:</p>
     * <ol>
     *   <li>A {@code null} map is less than any non-{@code null} map, including an empty one; two
     *       {@code null} maps are equal. An empty map is less than a non-empty one</li>
     *   <li>Keys are compared in iteration order using the provided comparator</li>
     *   <li>If all compared keys are equal, the smaller map is considered less</li>
     * </ol>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<Map<String, Integer>> cmp = Comparators.comparingMapByKey(
     *     String.CASE_INSENSITIVE_ORDER
     * );
     * Map<String, Integer> map1 = new LinkedHashMap<>();
     * map1.put("apple", 1);
     * map1.put("BANANA", 2);
     * Map<String, Integer> map2 = new LinkedHashMap<>();
     * map2.put("APPLE", 1);
     * map2.put("banana", 2);
     * map2.put("cherry", 3);
     * int result = cmp.compare(map1, map2);   // returns negative (smaller size)
     * }</pre>
     *
     * @param <K> the type of keys in the maps
     * @param <M> the type of Map
     * @param comparator the comparator to use for comparing map keys
     * @return a comparator that compares maps by their keys
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    public static <K, M extends Map<? extends K, ?>> Comparator<M> comparingMapByKey(final Comparator<? super K> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (comparator == NATURAL_ORDER) { // NOSONAR
            return (Comparator<M>) (Comparator<?>) MAP_BY_KEY_COMPARATOR;
        }

        return (a, b) -> {
            if (a == b) {
                return 0;
            }

            if (a == null) {
                return -1;
            } else if (b == null) {
                return 1;
            }

            return compareIterators(a.keySet().iterator(), b.keySet().iterator(), comparator);
        };
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static final Comparator<Map> MAP_BY_VALUE_COMPARATOR = (a, b) -> {
        if (a == b) {
            return 0;
        }

        if (a == null) {
            return -1;
        } else if (b == null) {
            return 1;
        }

        return compareIterators(a.values().iterator(), b.values().iterator(), NATURAL_ORDER);
    };

    /**
     * Returns a comparator that compares {@link Map} objects by their values using the natural
     * ordering of the values. The maps are compared by iterating through their value collections
     * in the order returned by the map's values iterator.
     *
     * <p><strong>Note:</strong> The comparison order depends on the Map implementation and may not be predictable
     * for hash-based maps. This comparator is most useful when the iteration order is meaningful.</p>
     * A {@code null} map is less than any non-{@code null} map, including an empty one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> scores1 = new LinkedHashMap<>();
     * scores1.put("Alice", 85);
     * scores1.put("Bob", 92);
     *
     * Map<String, Integer> scores2 = new LinkedHashMap<>();
     * scores2.put("Carol", 85);
     * scores2.put("Dave", 88);
     *
     * Comparator<Map<String, Integer>> cmp = Comparators.comparingMapByValue();
     * int result = cmp.compare(scores1, scores2);   // returns positive (92 > 88)
     * }</pre>
     *
     * @param <V> the mutually comparable value type
     * @param <M> the type of Map with Comparable values
     * @return a comparator that compares maps by their values using natural ordering
     */
    @SuppressWarnings("unchecked")
    public static <V extends Comparable<? super V>, M extends Map<?, ? extends V>> Comparator<M> comparingMapByValue() {
        return (Comparator<M>) (Comparator<?>) MAP_BY_VALUE_COMPARATOR;
    }

    /**
     * Returns a comparator that compares {@link Map} objects by their values using the specified
     * comparator. The maps are compared by iterating through their value collections in the
     * order returned by the map's values iterator.
     *
     * <p>This comparator is useful for comparing maps based on their value content rather than
     * their keys. The iteration order of values depends on the Map implementation.</p>
     * A {@code null} map is less than any non-{@code null} map, including an empty one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<Map<String, Person>> cmp = Comparators.comparingMapByValue(
     *     Comparator.comparing(Person::getAge).thenComparing(Person::getName)
     * );
     * Map<String, Person> team1 = getTeam1Roster();
     * Map<String, Person> team2 = getTeam2Roster();
     * int result = cmp.compare(team1, team2);
     * }</pre>
     *
     * @param <V> the type of values in the maps
     * @param <M> the type of Map
     * @param comparator the comparator to use for comparing map values
     * @return a comparator that compares maps by their values
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    public static <V, M extends Map<?, ? extends V>> Comparator<M> comparingMapByValue(final Comparator<? super V> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (comparator == NATURAL_ORDER) { // NOSONAR
            return (Comparator<M>) (Comparator<?>) MAP_BY_VALUE_COMPARATOR;
        }

        return (a, b) -> {
            if (a == b) {
                return 0;
            }

            if (a == null) {
                return -1;
            } else if (b == null) {
                return 1;
            }

            return compareIterators(a.values().iterator(), b.values().iterator(), comparator);
        };
    }

    /**
     * Returns a comparator that compares Java beans by extracting and comparing the specified
     * properties using reflection. Properties are compared in the order they appear in the
     * collection, using their natural ordering. The comparator takes a snapshot, so changes to
     * {@code propNamesToCompare} do not affect it. Repeated names from {@link Collections#nCopies}
     * or a {@link Multiset} are stored with their counts. Each occurrence still reads both property values
     * until the comparison finds a difference.
     *
     * <p><strong>Performance Warning:</strong> This method uses reflection to access properties,
     * which can significantly impact performance. For better performance, use explicit comparators
     * with getter methods or {@link ComparisonBuilder}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> propsToCompare = Arrays.asList("age", "name", "salary");
     * Comparator<Employee> cmp = Comparators.comparingBeanByProps(propsToCompare);
     * List<Employee> employees = getEmployees();
     * employees.sort(cmp);
     * // Employees sorted by age, then name, then salary
     * }</pre>
     *
     * <p><b>Behavior of the returned comparator:</b> it rejects {@code null} objects and validates the
     * compared objects lazily, because the work is delegated to
     * {@link N#compareByProps(Object, Object, Collection) N.compareByProps} at comparison time. It throws:</p>
     * <ul>
     *   <li>{@link IllegalArgumentException} if either compared object is {@code null}, is not a bean class,
     *       or does not declare one of the requested properties</li>
     *   <li>{@link ClassCastException} if a compared property value does not implement {@link Comparable}
     *       (a {@code Collection}, {@code Map} or nested bean property, for example)</li>
     * </ul>
     *
     * @param <T> the type of beans to compare
     * @param propNamesToCompare collection of property names to compare in order; must not be {@code null} or empty
     * @return a comparator that compares beans by the specified properties
     * @throws IllegalArgumentException if {@code propNamesToCompare} is {@code null} or empty.
     * @see Builder#compare(Object, Object, Comparator)
     * @see ComparisonBuilder
     * @see N#compareByProps(Object, Object, Collection) N.compareByProps(Object, Object, Collection)
     * @deprecated calling {@code getPropValue} by reflection APIs during comparison or sorting may have a huge impact on performance. Use {@link ComparisonBuilder} instead.
     */
    @Deprecated
    public static <T> Comparator<T> comparingBeanByProps(final Collection<String> propNamesToCompare) throws IllegalArgumentException {
        N.checkArgNotEmpty(propNamesToCompare, cs.propNamesToCompare);

        final Collection<String> source = N.occurrenceSource(propNamesToCompare);
        // A repeated name may need more getter calls than an array can hold. Snapshot the
        // counts, but keep a copies list as-is since it already has immutable membership.
        final Collection<String> propNames = source instanceof Multiset<String> counts ? new InternalUtil.RunSnapshot<>(counts)
                : N.isCopiesList(source) ? source : new ArrayList<>(source);
        N.checkArgNotEmpty(propNames, cs.propNamesToCompare);
        return (a, b) -> N.compareByProps(a, b, propNames);
    }

    /**
     * Returns a comparator that imposes the reverse of the natural ordering on a collection
     * of {@link Comparable} objects. Unlike {@code Collections.reverseOrder()}, this comparator
     * handles {@code null} values by treating them as greater than {@code non-null} values (nulls last).
     *
     * <p>The returned comparator does NOT throw {@link NullPointerException} when comparing
     * {@code null} values. Instead, {@code null} is considered greater than any {@code non-null} value, and when both
     * values are {@code null}, they are considered equal.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(3, 1, null, 4, 1, 5, 9);
     * numbers.sort(Comparators.reverseOrder());
     * // Result: [9, 5, 4, 3, 1, 1, null]
     *
     * List<String> words = Arrays.asList("apple", null, "zebra", "banana");
     * words.sort(Comparators.reverseOrder());
     * // Result: ["zebra", "banana", "apple", null]
     * }</pre>
     *
     * @param <T> the type of Comparable objects to compare
     * @return a comparator that imposes the reverse natural ordering with nulls last
     */
    public static <T extends Comparable<? super T>> Comparator<T> reverseOrder() {
        return REVERSED_ORDER;
    }

    /**
     * Returns a comparator that imposes the reverse ordering of the specified comparator.
     * If the specified comparator is the natural-order comparator, returns the reverse natural-order
     * comparator. If the specified comparator is already the reverse natural-order comparator, returns
     * the natural-order comparator. Otherwise returns {@link Collections#reverseOrder(Comparator)} for
     * the given comparator.
     *
     * <p>This method provides optimization for common cases:</p>
     * <ul>
     *   <li>{@code reverseOrder(naturalOrder())} returns reverse natural order</li>
     *   <li>{@code reverseOrder(reverseOrder())} returns natural order</li>
     *   <li>{@code reverseOrder(customComparator)} returns a reversed custom comparator</li>
     * </ul>
     *
     * <p>Unlike {@link Collections#reverseOrder(Comparator)}, a {@code null} {@code comparator} is rejected
     * rather than treated as natural order.</p>
     *
     * <p>Serialization depends on the actual comparator returned by {@link Collections#reverseOrder(Comparator)}.
     * A newly created reverse wrapper implements {@link Serializable}, but serializing it also requires its
     * captured comparator to be serializable. The JDK may instead unwrap an existing reverse wrapper and return
     * its original comparator, which need not implement {@code Serializable}. The two short-circuits above
     * return this class's shared constants, which are not serializable.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Comparator<Person> byAge = Comparator.comparing(Person::getAge);
     * Comparator<Person> byAgeReversed = Comparators.reverseOrder(byAge);
     *
     * List<Person> people = getPeople();
     * people.sort(byAgeReversed);   // Sorts from oldest to youngest
     * }</pre>
     *
     * @param <T> the type of objects to compare
     * @param comparator the comparator whose ordering is to be reversed; must not be {@code null}
     * @return a comparator that imposes the reverse ordering of {@code comparator}
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    public static <T> Comparator<T> reverseOrder(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (comparator == NATURAL_ORDER) { // NOSONAR
            return REVERSED_ORDER;
        } else if (comparator == REVERSED_ORDER) { // NOSONAR
            return NATURAL_ORDER;
        }

        // Reversing a Comparator<? super T> yields a comparator usable wherever a Comparator<T> is expected.
        return (Comparator<T>) Collections.reverseOrder(comparator);
    }

    /**
     * Returns a comparator that compares objects by extracting a boolean key and comparing
     * in reverse order. In the reversed boolean ordering, {@code true} is considered less
     * than {@code false}.
     *
     * <p>This is useful when you want to sort items with a boolean property where true
     * values should appear first (since normal boolean ordering places {@code false} before true).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Task> tasks = getTasks();
     * // Sort tasks with completed tasks first
     * tasks.sort(Comparators.reversedComparingBoolean(Task::isCompleted));
     *
     * // Sort products with in-stock items first
     * products.sort(Comparators.reversedComparingBoolean(Product::isInStock));
     * }</pre>
     *
     * @param <T> the type of objects to compare
     * @param keyExtractor function to extract boolean keys from objects; must not be {@code null}.
     * @return a comparator that compares by extracted boolean values in reverse order
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> reversedComparingBoolean(final ToBooleanFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Boolean.compare(keyExtractor.applyAsBoolean(b), keyExtractor.applyAsBoolean(a));
    }

    /**
     * Returns a comparator that compares objects by extracting a char key and comparing
     * in reverse order. Characters are compared by their numeric values in descending order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Student> students = getStudents();
     * // Sort students by grade in reverse order (Z to A)
     * students.sort(Comparators.reversedComparingChar(Student::getGrade));
     *
     * // Sort items by priority code in reverse order
     * items.sort(Comparators.reversedComparingChar(Item::getPriorityCode));
     * }</pre>
     *
     * @param <T> the type of objects to compare
     * @param keyExtractor function to extract char keys from objects; must not be {@code null}.
     * @return a comparator that compares by extracted char values in reverse order
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> reversedComparingChar(final ToCharFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Character.compare(keyExtractor.applyAsChar(b), keyExtractor.applyAsChar(a));
    }

    /**
     * Returns a comparator that compares objects by extracting a byte key and comparing
     * in reverse order. Bytes are compared numerically in descending order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * record DataPacket(byte priority) {}
     * List<DataPacket> packets = new ArrayList<>(List.of(
     *     new DataPacket((byte) 2), new DataPacket((byte) 7)));
     * packets.sort(Comparators.reversedComparingByte(DataPacket::priority));
     * // Priorities are now 7, 2
     * }</pre>
     *
     * @param <T> the type of objects to compare
     * @param keyExtractor function to extract byte keys from objects; must not be {@code null}.
     * @return a comparator that compares by extracted byte values in reverse order
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> reversedComparingByte(final ToByteFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Byte.compare(keyExtractor.applyAsByte(b), keyExtractor.applyAsByte(a));
    }

    /**
     * Returns a comparator that compares objects by extracting a short key and comparing
     * in reverse order. Shorts are compared numerically in descending order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * record Product(short quantity) {}
     * List<Product> products = new ArrayList<>(List.of(
     *     new Product((short) 20), new Product((short) 120)));
     * products.sort(Comparators.reversedComparingShort(Product::quantity));
     * // Quantities are now 120, 20
     * }</pre>
     *
     * @param <T> the type of objects to compare
     * @param keyExtractor function to extract short keys from objects; must not be {@code null}.
     * @return a comparator that compares by extracted short values in reverse order
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> reversedComparingShort(final ToShortFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Short.compare(keyExtractor.applyAsShort(b), keyExtractor.applyAsShort(a));
    }

    /**
     * Returns a comparator that compares objects by extracting an int key and comparing
     * in reverse order. Integers are compared numerically in descending order.
     *
     * <p>This is one of the most commonly used reversed comparators, useful for sorting
     * by numeric properties in descending order.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Employee> employees = getEmployees();
     * // Sort employees by salary in descending order
     * employees.sort(Comparators.reversedComparingInt(Employee::getSalary));
     *
     * // Sort posts by view count (most viewed first)
     * posts.sort(Comparators.reversedComparingInt(Post::getViewCount));
     * }</pre>
     *
     * @param <T> the type of objects to compare
     * @param keyExtractor function to extract int keys from objects; must not be {@code null}.
     * @return a comparator that compares by extracted int values in reverse order
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> reversedComparingInt(final ToIntFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Integer.compare(keyExtractor.applyAsInt(b), keyExtractor.applyAsInt(a));
    }

    /**
     * Returns a comparator that compares objects by extracting a long key and comparing
     * in reverse order. Longs are compared numerically in descending order.
     *
     * <p>Commonly used for sorting by timestamps, IDs, or large numeric values in
     * descending order.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<File> files = new ArrayList<>(List.of(new File("a.txt"), new File("b.txt")));
     * files.sort(Comparators.reversedComparingLong(File::length));   // Largest first
     * }</pre>
     *
     * @param <T> the type of objects to compare
     * @param keyExtractor function to extract long keys from objects; must not be {@code null}.
     * @return a comparator that compares by extracted long values in reverse order
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> reversedComparingLong(final ToLongFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Long.compare(keyExtractor.applyAsLong(b), keyExtractor.applyAsLong(a));
    }

    /**
     * Returns a comparator that compares objects by extracting a float key and comparing
     * in reverse order. Floats are compared numerically in descending order, with proper
     * handling of NaN values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Product> products = getProducts();
     * // Sort products by rating (highest rated first)
     * products.sort(Comparators.reversedComparingFloat(Product::getRating));
     *
     * // Sort by discount percentage (highest discount first)
     * items.sort(Comparators.reversedComparingFloat(Item::getDiscountPercent));
     * }</pre>
     *
     * @param <T> the type of objects to compare
     * @param keyExtractor function to extract float keys from objects; must not be {@code null}.
     * @return a comparator that compares by extracted float values in reverse order
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> reversedComparingFloat(final ToFloatFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Float.compare(keyExtractor.applyAsFloat(b), keyExtractor.applyAsFloat(a));
    }

    /**
     * Returns a comparator that compares objects by extracting a double key and comparing
     * in reverse order. Doubles are compared numerically in descending order, with proper
     * handling of NaN values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Student> students = getStudents();
     * // Sort students by GPA (highest first)
     * students.sort(Comparators.reversedComparingDouble(Student::getGpa));
     *
     * // Sort locations by distance (farthest first)
     * locations.sort(Comparators.reversedComparingDouble(Location::getDistance));
     * }</pre>
     *
     * @param <T> the type of objects to compare
     * @param keyExtractor function to extract double keys from objects; must not be {@code null}.
     * @return a comparator that compares by extracted double values in reverse order
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> Comparator<T> reversedComparingDouble(final ToDoubleFunction<? super T> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (Comparator<T> & Serializable) (a, b) -> Double.compare(keyExtractor.applyAsDouble(b), keyExtractor.applyAsDouble(a));
    }

    /**
     * Returns a comparator that compares objects by extracting a {@link Comparable} key
     * and comparing in reverse order. The extracted keys must implement {@link Comparable} and
     * are compared using their natural ordering in reverse. {@code null} keys are treated as
     * greater than any {@code non-null} key (nulls last in the reversed ordering).
     *
     * <p><b>Note:</b> The key extractor is applied to both objects regardless of whether those objects are
     * {@code null}. If the objects themselves may be {@code null}, use
     * {@link #reversedComparingByIfNotNullOrElseNullsFirst(Function)} or
     * {@link #reversedComparingByIfNotNullOrElseNullsLast(Function)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Person> people = getPeople();
     * // Sort people by name in reverse alphabetical order (Z to A)
     * people.sort(Comparators.reversedComparingBy(Person::getName));
     *
     * // Sort events by date in reverse chronological order (newest first)
     * events.sort(Comparators.reversedComparingBy(Event::getDate));
     * }</pre>
     *
     * @param <T> the type of objects to compare
     * @param <K> the mutually comparable extracted key type
     * @param keyExtractor function to extract Comparable keys from objects; must not be {@code null}.
     * @return a comparator that compares by extracted Comparable values in reverse order
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @see #reversedComparingByIfNotNullOrElseNullsFirst(Function)
     * @see #reversedComparingByIfNotNullOrElseNullsLast(Function)
     */
    public static <T, K extends Comparable<? super K>> Comparator<T> reversedComparingBy(final Function<? super T, ? extends K> keyExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (a, b) -> REVERSED_ORDER.compare(keyExtractor.apply(a), keyExtractor.apply(b));
    }

    /**
     * Returns a comparator that compares objects by extracting a key using the provided function
     * and comparing the keys with the specified comparator in reverse order. This is the reversed
     * twin of {@link #comparingBy(Function, Comparator)}: it is equivalent to
     * {@code comparingBy(keyExtractor, keyComparator).reversed()} but documents the reversed intent
     * directly.
     *
     * <p><b>Note:</b> The key extractor is applied to both objects regardless of whether those objects are
     * {@code null}. Wrap the result in {@link #nullsFirst(Comparator)} or {@link #nullsLast(Comparator)} if
     * the objects themselves may be {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Person> people = getPeople();
     * // Sort people by name length, longest first
     * people.sort(Comparators.reversedComparingBy(Person::getName,
     *     Comparator.comparingInt(String::length)));
     * }</pre>
     *
     * @param <T> the type of objects to compare
     * @param <U> the type of the keys extracted for comparison
     * @param keyExtractor the function to extract keys from objects; must not be {@code null}.
     * @param keyComparator the comparator used to compare extracted keys; must not be {@code null}.
     * @return a comparator that compares by extracted keys in reverse order
     * @throws IllegalArgumentException if any of {@code keyExtractor}, {@code keyComparator} is {@code null}.
     * @see #comparingBy(Function, Comparator)
     */
    public static <T, U> Comparator<T> reversedComparingBy(final Function<? super T, ? extends U> keyExtractor, final Comparator<? super U> keyComparator)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        N.checkArgNotNull(keyComparator, cs.keyComparator);

        return (a, b) -> keyComparator.compare(keyExtractor.apply(b), keyExtractor.apply(a));
    }

    /**
     * Returns a comparator that compares objects by extracting a {@link Comparable} key
     * and comparing in reverse order, with special {@code null} handling. If either object being
     * compared is {@code null}, it is treated as the minimum value (nulls first). The extracted
     * keys are compared using reverse natural ordering, with {@code null} keys considered less
     * than {@code non-null} keys.
     *
     * <p>This method is useful when you need reverse ordering but want to ensure that
     * {@code null} objects appear at the beginning of the sorted collection.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Employee> employees = getEmployees();
     * // Sort by salary in descending order, with null employees first
     * employees.sort(Comparators.reversedComparingByIfNotNullOrElseNullsFirst(
     *     emp -> emp.getSalary()
     * ));
     * }</pre>
     *
     * @param <T> the type of objects to compare
     * @param <K> the mutually comparable extracted key type
     * @param keyExtractor function to extract Comparable keys from objects; must not be {@code null}.
     * @return a comparator with reverse ordering and nulls-first behavior
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    @Beta
    public static <T, K extends Comparable<? super K>> Comparator<T> reversedComparingByIfNotNullOrElseNullsFirst(
            final Function<? super T, ? extends K> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (a, b) -> a == null ? (b == null ? 0 : -1) : (b == null ? 1 : NULL_FIRST_REVERSED_ORDER.compare(keyExtractor.apply(a), keyExtractor.apply(b)));
    }

    /**
     * Returns a comparator that compares objects by extracting a {@link Comparable} key
     * and comparing in reverse order, with special {@code null} handling. If either object being
     * compared is {@code null}, it is treated as the maximum value (nulls last). The extracted
     * keys are compared using reverse natural ordering, with {@code null} keys considered greater
     * than {@code non-null} keys.
     *
     * <p>This method is useful when you need reverse ordering but want to ensure that
     * {@code null} objects appear at the end of the sorted collection.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Product> products = getProducts();
     * // Sort by price in descending order, with null products last
     * products.sort(Comparators.reversedComparingByIfNotNullOrElseNullsLast(
     *     prod -> prod.getPrice()
     * ));
     * }</pre>
     *
     * @param <T> the type of objects to compare
     * @param <K> the mutually comparable extracted key type
     * @param keyExtractor function to extract Comparable keys from objects; must not be {@code null}.
     * @return a comparator with reverse ordering and nulls-last behavior
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    @Beta
    public static <T, K extends Comparable<? super K>> Comparator<T> reversedComparingByIfNotNullOrElseNullsLast(
            final Function<? super T, ? extends K> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (a, b) -> a == null ? (b == null ? 0 : 1) : (b == null ? -1 : NULL_LAST_REVERSED_ORDER.compare(keyExtractor.apply(a), keyExtractor.apply(b)));
    }

    /**
     * Returns a comparator that compares {@link Map.Entry} objects by their keys in
     * reverse natural ordering. The keys must implement {@link Comparable}.
     *
     * <p>This comparator is useful for sorting map entries by key in descending order,
     * such as when processing map entries in reverse alphabetical or reverse numeric order.</p>
     *
     * <p><b>Note:</b> The returned comparator throws a {@link NullPointerException} if either
     * entry being compared is {@code null} (a {@code null} key compares as greater than a
     * {@code non-null} key, but a {@code null} entry is not tolerated).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> scores = Map.of("Alice", 95, "Bob", 87, "Carol", 92);
     * List<Map.Entry<String, Integer>> entries = new ArrayList<>(scores.entrySet());
     * entries.sort(Comparators.reversedComparingByKey());
     * // Result: entries sorted by name in reverse order: Carol, Bob, Alice
     * }</pre>
     *
     * @param <K> the key type (must be Comparable)
     * @param <V> the value type
     * @return a comparator that compares entries by key in reverse natural order
     */
    public static <K extends Comparable<? super K>, V> Comparator<Map.Entry<K, V>> reversedComparingByKey() {
        return (a, b) -> REVERSED_ORDER.compare(a.getKey(), b.getKey());
    }

    /**
     * Returns a comparator that compares {@link Map.Entry} objects by their values in
     * reverse natural ordering. The values must implement {@link Comparable}.
     *
     * <p>This comparator is useful for sorting map entries by value in descending order,
     * such as creating a ranking from highest to lowest values.</p>
     *
     * <p><b>Note:</b> The returned comparator throws a {@link NullPointerException} if either
     * entry being compared is {@code null} (a {@code null} value compares as greater than a
     * {@code non-null} value, but a {@code null} entry is not tolerated).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> scores = Map.of("Alice", 95, "Bob", 87, "Carol", 92);
     * List<Map.Entry<String, Integer>> entries = new ArrayList<>(scores.entrySet());
     * entries.sort(Comparators.reversedComparingByValue());
     * // Result: entries sorted by score descending: Alice(95), Carol(92), Bob(87)
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type (must be Comparable)
     * @return a comparator that compares entries by value in reverse natural order
     */
    public static <K, V extends Comparable<? super V>> Comparator<Map.Entry<K, V>> reversedComparingByValue() {
        return (a, b) -> REVERSED_ORDER.compare(a.getValue(), b.getValue());
    }

    /**
     * Returns a comparator that compares {@link Map.Entry} objects by their keys in
     * reverse order using the specified comparator. This allows custom comparison
     * logic for the keys while maintaining reverse ordering.
     *
     * <p><b>Note:</b> The returned comparator throws a {@link NullPointerException} if either
     * entry being compared is {@code null} (null-key handling is delegated to the reversed form of
     * the supplied comparator, but a {@code null} entry is not tolerated).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sort entries by key length in reverse order (longest first)
     * Comparator<Map.Entry<String, Integer>> cmp = Comparators.reversedComparingByKey(
     *     Comparator.comparingInt(String::length)
     * );
     *
     * Map<String, Integer> data = Map.of("a", 1, "abc", 2, "ab", 3);
     * List<Map.Entry<String, Integer>> entries = new ArrayList<>(data.entrySet());
     * entries.sort(cmp);
     * // Result: "abc"=2, "ab"=3, "a"=1
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param comparator the comparator to use for comparing keys (will be reversed)
     * @return a comparator that compares entries by key using the reversed {@code comparator}
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    public static <K, V> Comparator<Map.Entry<K, V>> reversedComparingByKey(final Comparator<? super K> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (comparator == Comparator.naturalOrder() || comparator == Comparator.reverseOrder()) {
            // The JDK can supply the opposite singleton directly, including its null diagnostics.
            return comparingByKey(reverseOrder(comparator));
        }
        // Read the entries in encounter order and reverse only the comparison.
        return (a, b) -> {
            final K left = a.getKey();
            return comparator.compare(b.getKey(), left);
        };
    }

    /**
     * Returns a comparator that compares {@link Map.Entry} objects by their values in
     * reverse order using the specified comparator. This allows custom comparison
     * logic for the values while maintaining reverse ordering.
     *
     * <p><b>Note:</b> The returned comparator throws a {@link NullPointerException} if either
     * entry being compared is {@code null} (null-value handling is delegated to the reversed form of
     * the supplied comparator, but a {@code null} entry is not tolerated).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sort entries by person age in reverse order (oldest first)
     * Comparator<Map.Entry<String, Person>> cmp = Comparators.reversedComparingByValue(
     *     Comparator.comparingInt(Person::getAge)
     * );
     *
     * Map<String, Person> people = getPeopleMap();
     * List<Map.Entry<String, Person>> entries = new ArrayList<>(people.entrySet());
     * entries.sort(cmp);
     * // Result: entries sorted by age descending
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param comparator the comparator to use for comparing values (will be reversed)
     * @return a comparator that compares entries by value using the reversed {@code comparator}
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    public static <K, V> Comparator<Map.Entry<K, V>> reversedComparingByValue(final Comparator<? super V> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (comparator == Comparator.naturalOrder() || comparator == Comparator.reverseOrder()) {
            return comparingByValue(reverseOrder(comparator));
        }
        return (a, b) -> {
            final V left = a.getValue();
            return comparator.compare(b.getValue(), left);
        };
    }
}
