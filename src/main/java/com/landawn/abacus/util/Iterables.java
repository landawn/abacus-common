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
import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.NavigableSet;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.Set;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.TreeSet;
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
 * A comprehensive utility class providing an extensive collection of static methods for iterable
 * aggregations, searches, and set/collection manipulations. This class complements {@link com.landawn.abacus.util.N}
 * in the Abacus library, offering null-safe operations with a focus on {@code Optional}/{@code Nullable}-based
 * return types for statistical and searching operations.
 * A significant number of functions in {@code Iterables} return {@code Optional}, {@code OptionalInt},
 * related variants, or {@code Nullable}. These functions supplement or extend the functions in {@link N}.
 *
 * <p>The {@code Iterables} class is a final utility class that provides aggregation (min, max, sum,
 * average, median, k-th largest), searching (indexOf, findFirstOrLast, findFirstAndLast), set views
 * (union, intersection, difference, symmetric difference), and combinatorial helpers (power set,
 * permutations, cartesian product). The methods have no shared mutable state. Operations that return
 * views or mutate caller-supplied collections inherit the thread-safety characteristics of those
 * collections. Many aggregation methods accept {@code null} and empty inputs, while methods with
 * required collaborators (for example, comparators or suppliers) validate those arguments.</p>
 *
 * <p>Direct null-selection helpers such as {@link Nulls#firstNonNull(Object...)} and
 * {@link Nulls#lastNonNull(Object...)} are provided by {@link Nulls}.</p>
 *
 * <p><b>Key Features:</b></p>
 * <ul>
 *   <li><b>Optional-Based Returns:</b> Aggregation/search methods return {@code Optional}, {@code Nullable},
 *       or primitive optionals for null-safe value handling</li>
 *   <li><b>Null-Safe Design:</b> Methods handle {@code null} and empty inputs gracefully, typically
 *       returning an empty {@code Optional}/{@code Nullable} rather than throwing</li>
 *   <li><b>Statistical Functions:</b> Mathematical operations like sum, average, min, max, lowerMedian, kthLargest</li>
 *   <li><b>Set Views:</b> Lazy, unmodifiable views for union, intersection, difference, and symmetric difference of sets</li>
 *   <li><b>Type Safety:</b> Generic methods with compile-time type checking</li>
 * </ul>
 *
 * <p><b>Core Categories:</b></p>
 * <ul>
 *   <li><b>Aggregation:</b> {@code min}, {@code max}, {@code minBy}, {@code maxBy}, {@code minInt}/{@code minLong}/{@code minDouble}
 *       (and {@code max*}), {@code minMax} for arrays, iterables, and iterators; {@code lowerMedian} and {@code kthLargest}
 *       for arrays and collections only (they need the size up front — use {@code Stream}/{@code Seq} for iterator inputs)</li>
 *   <li><b>Numeric Sums/Averages:</b> {@code sumInt}, {@code sumIntToLong}, {@code sumLong}, {@code sumDouble},
 *       {@code sumBigInteger}, {@code sumBigDecimal}, and corresponding {@code averageInt}/{@code averageLong}/{@code averageDouble}/
 *       {@code averageBigInteger}/{@code averageBigDecimal}. The {@code sum*} family takes an {@code Iterable} only —
 *       there are no array, range or {@code Iterator} shapes; use {@link N#sum(int...)} and friends for arrays, and wrap an
 *       {@code Iterator} in a {@code Stream}. The {@code averageInt}, {@code averageLong}, and {@code averageDouble}
 *       methods add array and range shapes (while {@code averageBigInteger} and {@code averageBigDecimal}, like
 *       {@code sum*}, take an {@code Iterable} only), and none have an {@code Iterator} overload. {@code average} additionally has seven <em>primitive array</em> overloads
 *       ({@code char}/{@code byte}/{@code short}/{@code int}/{@code long}/{@code float}/{@code double}) that mirror
 *       {@link N#average(int...)} but report an empty array as {@code OptionalDouble.empty()} instead of {@code 0d}</li>
 *   <li><b>Search:</b> {@code indexOf}, {@code lastIndexOf}, {@code findFirstOrLast}, {@code findFirstAndLast},
 *       {@code findFirstOrLastIndex}, {@code findFirstAndLastIndex}. Unlike {@code min}/{@code max}, the
 *       {@code find*} family takes an array or a {@code Collection} but never a bare {@code Iterable} or
 *       {@code Iterator}: each of them may traverse the input twice - once for the first match, once for the last -
 *       which a single-use {@code Iterable} such as {@code stream::iterator} would not survive. Use
 *       {@link com.landawn.abacus.util.stream.Stream}/{@link Seq} for those sources</li>
 *   <li><b>Set Operations:</b> {@code union}, {@code intersection}, {@code difference},
 *       {@code symmetricDifference}, {@code subSet}, {@code powerSet}</li>
 *   <li><b>Combinatorial:</b> {@code rollup}, {@code permutations}, {@code orderedPermutations},
 *       {@code cartesianProduct}</li>
 *   <li><b>Mutation Helpers:</b> {@code fill}, {@code copyInto}, {@code asReversed}</li>
 * </ul>
 *
 * <p><b>Design Philosophy:</b></p>
 * <ul>
 *   <li><b>Optional First:</b> Aggregation/search methods prefer returning {@code Optional}/{@code Nullable}
 *       over element types to handle empty results gracefully and avoid {@code null} pointer exceptions</li>
 *   <li><b>Null Safety:</b> Read-only methods handle {@code null} inputs gracefully, typically returning
 *       an empty {@code Optional}/{@code Nullable} rather than throwing. The mutators are stricter, mirroring
 *       {@link N}: {@link #fill(Object[], Supplier)} ignores a {@code null} array, but {@link #fill(List, Supplier)}
 *       rejects a {@code null} list with {@code IllegalArgumentException}, and {@link #copyInto(List, List)} likewise
 *       rejects a {@code null} destination with {@code IllegalArgumentException}, even when the source is
 *       {@code null} or empty</li>
 *   <li><b>Read-Only by Default:</b> Most methods only read input parameters; the {@code fill}
 *       and {@code copyInto} methods mutate the supplied destination/array as documented</li>
 *   <li><b>Empty Inputs:</b> Empty inputs normally produce empty results. Invalid arguments and
 *       failures from supplied callbacks still propagate as documented</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Statistical operations with Optional/Nullable returns
 * List<Integer> numbers = Arrays.asList(1, 2, 3, 4, 5);
 * OptionalDouble average = Iterables.averageInt(numbers);  // OptionalDouble[3.0]
 * Nullable<Integer> max = Iterables.max(numbers);          // Nullable[5]
 * OptionalLong sum = Iterables.sumIntToLong(numbers);      // OptionalLong[15]
 *
 * // Primitive arrays average the same way, and report "no elements" as an empty optional
 * OptionalDouble primAvg = Iterables.average(1, 2, 3, 4);  // OptionalDouble[2.5]
 * OptionalDouble noAvg = Iterables.average(new int[0]);    // OptionalDouble.empty()
 *
 * // Search operations with null safety
 * List<String> names = Arrays.asList("Alice", "Bob", "Charlie");
 * Nullable<String> found = Iterables.findFirstOrLast(names,
 *         s -> s.startsWith("B"), s -> s.startsWith("X"));    // Nullable[Bob]
 *
 * // Null-safe operations
 * Nullable<Integer> maxFromNull = Iterables.max((List<Integer>) null);   // Nullable.empty()
 *
 * // Index search
 * OptionalInt index = Iterables.indexOf(names, "Bob");        // OptionalInt[1]
 *
 * // Set view operations
 * Set<Integer> set1 = new LinkedHashSet<>(Arrays.asList(1, 2, 3));
 * Set<Integer> set2 = new LinkedHashSet<>(Arrays.asList(2, 3, 4));
 * Iterables.SetView<Integer> intersection = Iterables.intersection(set1, set2);  // [2, 3]
 * Iterables.SetView<Integer> union = Iterables.union(set1, set2);                // [1, 2, 3, 4]
 * }</pre>
 *
 * <p><b>Optional-Based Return Types:</b></p>
 * <ul>
 *   <li><b>Primitive Optionals:</b> {@code OptionalInt}, {@code OptionalLong}, {@code OptionalDouble}</li>
 *   <li><b>Object Optional:</b> {@code Optional<T>} for object types (e.g., {@code minMax}, {@code sumBigInteger})</li>
 *   <li><b>Specialized Optionals:</b> {@code OptionalByte}, {@code OptionalChar}, {@code OptionalFloat},
 *       {@code OptionalShort} for primitive array aggregations</li>
 *   <li><b>Nullable:</b> {@code Nullable<T>} for element results that may legitimately be {@code null}
 *       (e.g., {@code min}, {@code max}, {@code lowerMedian}, {@code kthLargest})</li>
 *   <li><b>Empty Handling:</b> Aggregation methods return an empty {@code Optional}/{@code Nullable}
 *       for {@code null} or empty inputs</li>
 * </ul>
 *
 * <p><b>View semantics:</b> the {@link SetView} results of {@code union}/{@code intersection}/{@code difference}/
 * {@code symmetricDifference} are unmodifiable but <i>live</i> - they read through to the input sets.
 * {@link #subSet(NavigableSet, Range)} is a mutable range view of its argument - except for a {@code null}
 * argument, which has no range to view and yields an immutable empty set - whereas {@link #powerSet(Set)},
 * {@link #permutations(Collection)} and {@link #cartesianProduct(Collection)} copy their input up front.</p>
 *
 * <p><b>Floating-point elements and {@code NaN}:</b> the aggregations that order elements by their <i>natural
 * ordering</i> - {@code min}/{@code max}/{@code minMax}/{@code lowerMedian}/{@code kthLargest} over a
 * {@code Double[]}, {@code List<Float>} and the like - inherit {@link Double#compareTo(Double)}, which places
 * {@code NaN} <b>above every other value, including {@code POSITIVE_INFINITY}</b>. Such a call therefore returns
 * {@code NaN} as the <i>maximum</i>; the minimum is also {@code NaN} if all non-null elements are NaN.
 * For example, {@code minMax(new Double[] {1.0, NaN, 3.0})}
 * is {@code (1.0, NaN)}. The primitive overloads {@link #min(double...)} and {@link #min(float...)} do the
 * opposite - they delegate to {@link Math#min(double, double)}, so a single {@code NaN} makes the whole result
 * {@code NaN} - while the extractor-based {@code minDouble}/{@code maxDouble} family uses the same total order as
 * the natural ordering. Each of those primitive/extractor methods documents its own rule; this paragraph is the
 * rule for everything else. A caller-supplied {@code Comparator} of course decides for itself.</p>
 *
 * <p><b>Practical notes:</b></p>
 * <ul>
 *   <li>For {@code intersection}, pass the smaller set first: the view iterates {@code set1} and probes {@code set2}</li>
 *   <li>For functional transformations (map/filter/reduce) or for {@code Iterator} inputs, use
 *       {@link com.landawn.abacus.util.stream.Stream} or {@link Seq} rather than materialising a collection</li>
 * </ul>
 *
 * <p><b>Related Utility Classes:</b></p>
 * <ul>
 *   <li><b>{@link com.landawn.abacus.util.N}:</b> General utility class with collection operations</li>
 *   <li><b>{@link com.landawn.abacus.util.Iterators}:</b> Iterator-specific utility operations</li>
 *   <li><b>{@link com.landawn.abacus.util.CommonUtil}:</b> Base utility operations</li>
 *   <li><b>{@link com.landawn.abacus.util.stream.Stream}:</b> Stream-based processing utilities</li>
 *   <li><b>{@link com.landawn.abacus.util.Maps}:</b> Map-specific utilities and operations</li>
 *   <li><b>{@link com.landawn.abacus.util.Array}:</b> Array manipulation utilities</li>
 *   <li><b>{@link java.util.Collections}:</b> Core Java collection utilities</li>
 *   <li><b>{@link java.util.stream.Stream}:</b> Java 8+ Stream API</li>
 * </ul>
 *
 * <p><b>Usage Examples: Data Analysis Pipeline</b></p>
 * <pre>{@code
 * // Statistical analysis with null safety
 * List<Double> salesData = Arrays.asList(1200.50, 1450.75, 980.25, 1350.00, 1600.25);
 *
 * OptionalDouble average = Iterables.averageDouble(salesData);  // OptionalDouble[1316.35]
 * Nullable<Double> max = Iterables.max(salesData);              // Nullable[1600.25]
 * Nullable<Double> min = Iterables.min(salesData);              // Nullable[980.25]
 * OptionalDouble total = Iterables.sumDouble(salesData);        // OptionalDouble[6581.75]
 *
 * // Min/Max in a single pass
 * Optional<Pair<Double, Double>> range = Iterables.minMax(salesData);
 * // range => Optional[(980.25, 1600.25)]
 *
 * // Conditional search: first sale above 1500, else last sale below 1000
 * Nullable<Double> notable = Iterables.findFirstOrLast(salesData,
 *         sale -> sale > 1500.0, sale -> sale < 1000.0);
 * // notable => Nullable[1600.25]
 *
 * // Median
 * Nullable<Double> median = Iterables.lowerMedian(salesData);    // Nullable[1350.0]
 * }</pre>
 *
 * <p><b>Usage Examples: Set and Collection Operations</b></p>
 * <pre>{@code
 * Set<String> catalogA = new LinkedHashSet<>(Arrays.asList("Electronics", "Books", "Clothing"));
 * Set<String> catalogB = new LinkedHashSet<>(Arrays.asList("Books", "Toys"));
 *
 * // Set views (unmodifiable, backed by the inputs)
 * Iterables.SetView<String> all = Iterables.union(catalogA, catalogB);                    // [Electronics, Books, Clothing, Toys]
 * Iterables.SetView<String> common = Iterables.intersection(catalogA, catalogB);          // [Books]
 * Iterables.SetView<String> onlyA = Iterables.difference(catalogA, catalogB);             // [Electronics, Clothing]
 * Iterables.SetView<String> symDiff = Iterables.symmetricDifference(catalogA, catalogB);  // [Electronics, Clothing, Toys]
 *
 * // Materialize a view into a concrete set when needed
 * Set<String> commonCopy = common.copyInto(new LinkedHashSet<>());
 *
 * // Index search
 * List<String> categories = Arrays.asList("Electronics", "Books", "Clothing", "Books");
 * OptionalInt firstBooks = Iterables.indexOf(categories, "Books");     // OptionalInt[1]
 * OptionalInt lastBooks = Iterables.lastIndexOf(categories, "Books");  // OptionalInt[3]
 *
 * // Combinatorial helpers
 * List<List<String>> rollup = Iterables.rollup(Arrays.asList("a", "b"));  // [[], [a], [a, b]]
 * Set<Set<String>> powerSet = Iterables.powerSet(catalogB);               // powerSet([Books, Toys])
 * // its 4 members, in iteration order:                                     [], [Books], [Toys], [Books, Toys]
 * }</pre>
 *
 * <p><b>Attribution:</b>
 * This class includes code adapted from Apache Commons Lang, Google Guava, and other open source
 * projects under the Apache License 2.0. Methods from these libraries may have been modified for
 * consistency, performance optimization, and enhanced null-safety within the Abacus framework.</p>
 *
 * <p><b>{@code Iterables} vs. related APIs:</b> Most aggregation and search methods eagerly compute a result
 * from an existing collection. Set operations, reversed/subset views, and combinatorial collections may
 * instead return lazy or backed views. Pick a sibling when you need a multi-step transformation pipeline.</p>
 * <table>
 *   <caption>When to use Iterables versus Iterators, N, and Stream</caption>
 *   <tr>
 *     <th>API</th>
 *     <th>Operates on</th>
 *     <th>Returns</th>
 *     <th>Use when</th>
 *   </tr>
 *   <tr>
 *     <td>{@code Iterables}</td>
 *     <td>an {@link Iterable} / {@link java.util.Collection}</td>
 *     <td>concrete values, optional results, or collection views</td>
 *     <td>you need a one-shot aggregate or lookup — {@code min}/{@code max}/{@code sum}, {@code indexOf},
 *         set operations, {@code powerSet} — over an existing collection</td>
 *   </tr>
 *   <tr>
 *     <td>{@link Iterators}</td>
 *     <td>{@link java.util.Iterator}s</td>
 *     <td>new {@code Iterator}s (lazy); also a small set of Guava-style eager iterator helpers</td>
 *     <td>you want to compose or adapt iteration ({@code concat}/{@code skip}/{@code limit}/{@code filter}/{@code map})
 *         without materializing — or need a Guava-style eager iterator utility ({@code elementAt}/{@code frequency}/{@code count}/{@code indexOf})</td>
 *   </tr>
 *   <tr>
 *     <td>{@link N}</td>
 *     <td>arrays, {@code Collection}s, {@code Iterable}s</td>
 *     <td>concrete values &amp; collections (eager)</td>
 *     <td>doing common, broadly-applicable collection/array operations</td>
 *   </tr>
 *   <tr>
 *     <td>{@link com.landawn.abacus.util.stream.Stream Stream} / {@link Seq}</td>
 *     <td>any source</td>
 *     <td>a lazy, chainable pipeline</td>
 *     <td>chaining many transformations or processing large/streamed data</td>
 *   </tr>
 * </table>
 *
 * <p><b>Optional-returning accessors:</b> methods that search by <i>predicate</i> for an element that may be
 * absent and return a {@link Nullable}/{@link OptionalInt} (or a {@link Pair} of them) rather than throwing are
 * named with the {@code find*} prefix in this class (e.g.&nbsp;{@code findFirstOrLast}, {@code findFirstAndLast},
 * {@code findFirstOrLastIndex}). Value- and order-based lookups keep their conventional names even though they
 * also return an empty optional instead of throwing: {@code indexOf}/{@code lastIndexOf} (an {@link OptionalInt}),
 * and {@code min}/{@code max}/{@code minBy}/{@code maxBy}/{@code lowerMedian}/{@code kthLargest} (a
 * {@link Nullable}). The sibling utility classes use different verbs for the same idea —
 * {@code *IfExists} in {@link Maps} (e.g.&nbsp;{@code getIfExists}) and {@code *IfPresent} in {@link Beans}
 * (e.g.&nbsp;{@code getPropValueIfPresent}).</p>
 *
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Iterators
 * @see com.landawn.abacus.util.CommonUtil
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
     * {@link N#compare(double, double)} total order, under which {@code NaN} is greater than every other value,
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
     * {@link N#compare(double, double)} total order, under which {@code NaN} is greater than every other value,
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

        if (isEmptyCollectionFast(c)) {
            return Nullable.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final Collection<? extends T> coll = (Collection<? extends T>) c;
            final int size = coll.size();
            return size == 0 ? Nullable.empty() : Nullable.of(N.min(coll, 0, size, comparator));
        }

        return min(c.iterator(), comparator);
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
    @SuppressFBWarnings("NP_LOAD_OF_KNOWN_NULL_VALUE")
    public static <T> Nullable<T> min(final Iterator<? extends T> iterator, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        final boolean isNullMinComparator = comparator == N.NULL_MIN_COMPARATOR;

        if (iterator == null || !iterator.hasNext()) {
            return Nullable.empty();
        }

        T candidate = iterator.next();

        while (iterator.hasNext()) {
            final T next = iterator.next();

            if (comparator.compare(next, candidate) < 0) {
                candidate = next;
            }

            if (isNullMinComparator && candidate == null) { // NOSONAR
                // Nothing can compare less than null under NULL_MIN_COMPARATOR, so the answer is settled.
                // Testing the running candidate rather than the element just read also catches a null FIRST
                // element (which is never re-examined by the comparison above), matching N.min(Iterator,
                // Comparator). This leaves the iterator only partially consumed - documented above.
                //noinspection ConstantValue
                return Nullable.of(candidate);
            }
        }

        return Nullable.of(candidate);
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

        if (isEmptyCollectionFast(c)) {
            return Nullable.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            return minOrMaxBy((List<? extends T>) c, keyExtractor, false);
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
     * @param iterator the elements; may be {@code null}.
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

        if (isEmptyCollectionFast(c)) {
            return OptionalInt.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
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

        return minInt(c.iterator(), valueExtractor);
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

        if (isEmptyCollectionFast(c)) {
            return OptionalLong.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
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

        return minLong(c.iterator(), valueExtractor);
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
     * Extracted values are ordered by {@link N#compare(double, double)} (total order): {@code NaN} is greater than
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
     * Extracted values are ordered by {@link N#compare(double, double)} (total order): {@code NaN} is greater than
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

        if (isEmptyCollectionFast(c)) {
            return OptionalDouble.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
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

        return minDouble(c.iterator(), valueExtractor);
    }

    /**
     * Returns the minimum double value extracted from the elements in the provided iterator by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the iterator is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     * Extracted values are ordered by {@link N#compare(double, double)} (total order): {@code NaN} is greater than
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
     * a different route: it uses the {@link N#compare(double, double)} total order, under which {@code NaN} is greater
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
     * {@link N#compare(double, double)} total order, under which {@code NaN} is greater than every other value, so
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

        if (isEmptyCollectionFast(c)) {
            return Nullable.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<T> coll = (List<T>) c;
            final int size = coll.size();
            return size == 0 ? Nullable.empty() : Nullable.of(N.max(coll, 0, size, comparator));
        }

        return max(c.iterator(), comparator);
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
    @SuppressFBWarnings("NP_LOAD_OF_KNOWN_NULL_VALUE")
    public static <T> Nullable<T> max(final Iterator<? extends T> iterator, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        final boolean isNullMaxComparator = comparator == N.NULL_MAX_COMPARATOR;

        if (iterator == null || !iterator.hasNext()) {
            return Nullable.empty();
        }

        T candidate = iterator.next();

        while (iterator.hasNext()) {
            final T next = iterator.next();

            if (comparator.compare(next, candidate) > 0) {
                candidate = next;
            }

            if (isNullMaxComparator && candidate == null) { // NOSONAR
                // Nothing can compare greater than null under NULL_MAX_COMPARATOR, so the answer is settled.
                // Testing the running candidate rather than the element just read also catches a null FIRST
                // element (which is never re-examined by the comparison above), matching N.max(Iterator,
                // Comparator). This leaves the iterator only partially consumed - documented above.
                //noinspection ConstantValue
                return Nullable.of(candidate);
            }
        }

        return Nullable.of(candidate);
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

        return N.isEmpty(a) ? Nullable.empty() : minOrMaxBy(a, keyExtractor, true);
    }

    /**
     * Returns the maximum value from the provided iterable of elements according to the key extracted by the {@code keyExtractor} function.
     * Elements whose extracted key is {@code null} are treated as the minimum; a {@code null} element is passed to {@code keyExtractor} as-is (which may throw).
     * {@code keyExtractor} is applied at most once per element (not at all when there is a single element); among elements with
     * equal keys the first one encountered is returned.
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

        if (isEmptyCollectionFast(c)) {
            return Nullable.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            return minOrMaxBy((List<? extends T>) c, keyExtractor, true);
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

        if (isEmptyCollectionFast(c)) {
            return OptionalInt.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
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

        return maxInt(c.iterator(), valueExtractor);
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

        if (isEmptyCollectionFast(c)) {
            return OptionalLong.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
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

        return maxLong(c.iterator(), valueExtractor);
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
     * Extracted values are ordered by {@link N#compare(double, double)} (total order): {@code NaN} is greater than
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
     * Extracted values are ordered by {@link N#compare(double, double)} (total order): {@code NaN} is greater than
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

        if (isEmptyCollectionFast(c)) {
            return OptionalDouble.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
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

        return maxDouble(c.iterator(), valueExtractor);
    }

    /**
     * Returns the maximum double value extracted from the elements in the provided iterator by the input {@code valueExtractor} function.
     * Elements are passed to {@code valueExtractor} as-is; a {@code null} element is not filtered and may cause a {@code NullPointerException}.
     * If the iterator is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     * Extracted values are ordered by {@link N#compare(double, double)} (total order): {@code NaN} is greater than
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
     * The result is wrapped in an Optional Pair, where the first element is the minimum and the second is the maximum.
     * If the iterable is {@code null} or empty, it returns an empty Optional.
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
        final Iterator<? extends T> iter = isEmptyCollectionFast(c) ? null : c.iterator();

        return iter == null || !iter.hasNext() ? Optional.empty() : Optional.of(N.minMax(iter));
    }

    /**
     * Returns the minimum and maximum values from the provided iterable of elements, according to the provided comparator.
     * The result is wrapped in an Optional Pair, where the first element is the minimum and the second is the maximum.
     * If the iterable is {@code null} or empty, it returns an empty Optional.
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

        final Iterator<? extends T> iter = isEmptyCollectionFast(c) ? null : c.iterator();

        return iter == null || !iter.hasNext() ? Optional.empty() : Optional.of(N.minMax(iter, comparator));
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
        return iterator == null || !iterator.hasNext() ? Optional.empty() : Optional.of(N.minMax(iterator));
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

        return iterator == null || !iterator.hasNext() ? Optional.empty() : Optional.of(N.minMax(iterator, comparator));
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
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#lowerMedian(Collection)
     * @see Median#of(Collection)
     * @see Median#of(Collection, Comparator)
     */
    public static <T extends Comparable<? super T>> Nullable<T> lowerMedian(final Collection<? extends T> c) throws ClassCastException {
        return N.isEmpty(c) ? Nullable.empty() : Nullable.of(N.lowerMedian(c));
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
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#lowerMedian(Collection, Comparator)
     * @see Median#of(Collection)
     * @see Median#of(Collection, Comparator)
     */
    public static <T> Nullable<T> lowerMedian(final Collection<? extends T> c, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        return N.isEmpty(c) ? Nullable.empty() : Nullable.of(N.lowerMedian(c, comparator));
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
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#kthLargest(Collection, int)
     */
    public static <T extends Comparable<? super T>> Nullable<T> kthLargest(final Collection<? extends T> c, final int k)
            throws IllegalArgumentException, ClassCastException {
        return N.isEmpty(c) || c.size() < k ? Nullable.empty() : Nullable.of(N.kthLargest(c, k));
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
     * @throws ClassCastException if reached elements cannot be compared using the selected ordering.
     * @see N#kthLargest(Collection, int, Comparator)
     */
    public static <T> Nullable<T> kthLargest(final Collection<? extends T> c, final int k, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        return N.isEmpty(c) || c.size() < k ? Nullable.empty() : Nullable.of(N.kthLargest(c, k, comparator));
    }

    /**
     * Returns the sum of the integer values of the provided numbers as an {@code OptionalInt}.
     * Each element is converted exactly: its value is truncated toward zero like {@link Number#intValue()} (so {@code 1.7}
     * becomes {@code 1}), but an element outside the {@code int} range, {@code NaN} or infinite throws
     * {@code ArithmeticException} instead of silently wrapping; a {@code null} element is treated as {@code 0}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalInt}.
     * The sum is accumulated as a {@code long} but must fit in an {@code int};
     * use {@link #sumIntToLong(Iterable)} if the total may exceed the {@code int} range.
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
        return sumInt(c, N.NUM_TO_INT_EXACT);
    }

    /**
     * Returns the sum of the integer values extracted from the elements in the provided iterable by the input {@code function} function.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalInt}.
     * The sum is accumulated as a {@code long} but must fit in an {@code int};
     * use {@link #sumIntToLong(Iterable, ToIntFunction)} if the total may exceed the {@code int} range.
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

        if (isEmptyCollectionFast(c)) {
            return OptionalInt.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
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

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return OptionalInt.empty();
        }

        // Iterate the same iterator we already advanced; calling c.iterator() again breaks
        // single-use iterables (e.g., stream::iterator). Accumulate in long and check overflow
        // like N.sumInt: a silent int wrap-around returns a value wrong in sign and magnitude.
        long sum = 0;
        do {
            sum += function.applyAsInt(iter.next());
        } while (iter.hasNext());
        return OptionalInt.of(Numbers.toIntExact(sum));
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
        return sumIntToLong(c, N.NUM_TO_INT_EXACT);
    }

    /**
     * Returns the sum of the integer values extracted from the elements in the provided iterable by the input {@code function} function as an {@code OptionalLong},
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

        if (isEmptyCollectionFast(c)) {
            return OptionalLong.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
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
        return sumLong(c, Fn.numToLong());
    }

    /**
     * Returns the sum of the long values extracted from the elements in the provided iterable by the input {@code function} function.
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

        if (isEmptyCollectionFast(c)) {
            return OptionalLong.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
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
        return sumDouble(c, Fn.numToDouble());
    }

    /**
     * Returns the sum of the double values extracted from the elements in the provided iterable by the input {@code function} function.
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

        if (isEmptyCollectionFast(c)) {
            return OptionalDouble.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
            final int size = list.size();

            if (size == 0) {
                return OptionalDouble.empty();
            }

            final KahanSummation summation = new KahanSummation();

            for (int i = 0; i < size; i++) {
                summation.add(function.applyAsDouble(list.get(i)));
            }

            return OptionalDouble.of(summation.sum());
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return OptionalDouble.empty();
        }

        // The same accumulator N.sumDouble uses, so the two twins return the same total. KahanSummation.sum() is
        // overflow-safe: [1e308, 1e308, -1e308, -1e308, 5] sums to 5.0, not Infinity, and this class's averageDouble
        // (KahanSummation.average()) is overflow-safe the same way. (sum == average * count is NOT promised: see the javadoc.)
        final KahanSummation summation = new KahanSummation();

        do {
            summation.add(function.applyAsDouble(iter.next()));
        } while (iter.hasNext());

        return OptionalDouble.of(summation.sum());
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
        return sumBigInteger(c, Fn.identity());
    }

    /**
     * Returns the sum of the BigInteger values extracted from the elements in the provided iterable by the input {@code function} function.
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

        if (isEmptyCollectionFast(c)) {
            return Optional.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
            final int size = list.size();

            if (size == 0) {
                return Optional.empty();
            }

            BigInteger sum = BigInteger.ZERO;

            for (int i = 0; i < size; i++) {
                final BigInteger v = function.apply(list.get(i));
                if (v != null) {
                    sum = sum.add(v);
                }
            }

            return Optional.of(sum);
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return Optional.empty();
        }

        BigInteger sum = BigInteger.ZERO;
        do {
            final BigInteger v = function.apply(iter.next());
            if (v != null) {
                sum = sum.add(v);
            }
        } while (iter.hasNext());
        return Optional.of(sum);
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
        return sumBigDecimal(c, Fn.identity());
    }

    /**
     * Returns the sum of the BigDecimal values extracted from the elements in the provided iterable by the input {@code function} function.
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

        if (isEmptyCollectionFast(c)) {
            return Optional.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
            final int size = list.size();

            if (size == 0) {
                return Optional.empty();
            }

            BigDecimal sum = BigDecimal.ZERO;

            for (int i = 0; i < size; i++) {
                final BigDecimal v = function.apply(list.get(i));
                if (v != null) {
                    sum = sum.add(v);
                }
            }

            return Optional.of(sum);
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return Optional.empty();
        }

        BigDecimal sum = BigDecimal.ZERO;
        do {
            final BigDecimal v = function.apply(iter.next());
            if (v != null) {
                sum = sum.add(v);
            }
        } while (iter.hasNext());
        return Optional.of(sum);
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
     * No intermediate sum overflows, whatever the magnitudes involved: the average of two {@code Long.MAX_VALUE} elements is {@code Long.MAX_VALUE}, not a wrapped negative value. The returned {@code double} is still subject to ordinary binary floating-point rounding.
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
     * Returns the average of the integer values extracted from the elements in the provided array by the input {@code function} function as an {@code OptionalDouble}.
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
     * Returns the average of the integer values extracted from the elements in the specified range by the input {@code function} function as an {@code OptionalDouble}.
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
        return averageInt(c, fromIndex, toIndex, N.NUM_TO_INT_EXACT);
    }

    /**
     * Returns the average of the integer values extracted from the elements in the specified range by the input {@code function} function as an {@code OptionalDouble}.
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

        final N.LongAverageAccumulator accumulator = new N.LongAverageAccumulator();

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;

            for (int i = fromIndex; i < toIndex; i++) {
                accumulator.add(function.applyAsInt(list.get(i)));
            }
        } else {
            final Iterator<? extends T> iter = InternalUtil.iteratorFrom(c, fromIndex);

            for (int idx = fromIndex; idx < toIndex && iter.hasNext(); idx++) {
                accumulator.add(function.applyAsInt(iter.next()));
            }
        }

        return accumulator.optionalAverage();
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
        return averageInt(c, N.NUM_TO_INT_EXACT);
    }

    /**
     * Returns the average of the integer values extracted from the elements in the provided iterable by the input {@code function} function as an {@code OptionalDouble}.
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

        if (isEmptyCollectionFast(c)) {
            return OptionalDouble.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
            final int size = list.size();

            if (size == 0) {
                return OptionalDouble.empty();
            }

            // At most Integer.MAX_VALUE int values are summed, which fits in a signed 64-bit long without overflow.
            long sum = 0;

            for (int i = 0; i < size; i++) {
                sum += function.applyAsInt(list.get(i));
            }

            return OptionalDouble.of((double) sum / size);
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return OptionalDouble.empty();
        }

        // Iterate the same iterator we already advanced; calling c.iterator() again breaks
        // single-use iterables (e.g., stream::iterator).
        final N.LongAverageAccumulator accumulator = new N.LongAverageAccumulator();

        do {
            accumulator.add(function.applyAsInt(iter.next()));
        } while (iter.hasNext());

        return OptionalDouble.of(accumulator.average());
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
     * Returns the average of the long values extracted from the elements in the provided array by the input {@code function} function as an {@code OptionalDouble}.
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
     * Returns the average of the long values extracted from the elements in the specified range by the input {@code function} function as an {@code OptionalDouble}.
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

        return OptionalDouble.of(N.averageLong(a, fromIndex, toIndex, function));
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
        return averageLong(c, fromIndex, toIndex, N.NUM_TO_LONG_EXACT);
    }

    /**
     * Returns the average of the long values extracted from the elements in the specified range by the input {@code function} function as an {@code OptionalDouble}.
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

        final N.LongAverageAccumulator accumulator = new N.LongAverageAccumulator();

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;

            for (int i = fromIndex; i < toIndex; i++) {
                accumulator.add(function.applyAsLong(list.get(i)));
            }
        } else {
            final Iterator<? extends T> iter = InternalUtil.iteratorFrom(c, fromIndex);

            for (int idx = fromIndex; idx < toIndex && iter.hasNext(); idx++) {
                accumulator.add(function.applyAsLong(iter.next()));
            }
        }

        return accumulator.optionalAverage();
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
        return averageLong(c, N.NUM_TO_LONG_EXACT);
    }

    /**
     * Returns the average of the long values extracted from the elements in the provided iterable by the input {@code function} function as an {@code OptionalDouble}.
     * If the iterable is {@code null} or empty, it returns an empty {@code OptionalDouble}.
     * The integral sum is accumulated without overflow before the final conversion to {@code double}, matching
     * the corresponding overload in {@link N#averageLong(Iterable, ToLongFunction)}.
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

        if (isEmptyCollectionFast(c)) {
            return OptionalDouble.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
            final int size = list.size();

            if (size == 0) {
                return OptionalDouble.empty();
            }

            final N.LongAverageAccumulator accumulator = new N.LongAverageAccumulator();

            for (int i = 0; i < size; i++) {
                accumulator.add(function.applyAsLong(list.get(i)));
            }

            return OptionalDouble.of(accumulator.average());
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return OptionalDouble.empty();
        }

        // Iterate the same iterator we already advanced; calling c.iterator() again breaks
        // single-use iterables (e.g., stream::iterator).
        final N.LongAverageAccumulator accumulator = new N.LongAverageAccumulator();

        do {
            accumulator.add(function.applyAsLong(iter.next()));
        } while (iter.hasNext());

        return OptionalDouble.of(accumulator.average());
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
     * Returns the average of the double values extracted from the elements in the provided array by the input {@code function} function as an {@code OptionalDouble}.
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
     * Returns the average of the double values extracted from the elements in the specified range by the input {@code function} function as an {@code OptionalDouble}.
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

        final KahanSummation summation = new KahanSummation();

        for (int i = fromIndex; i < toIndex; i++) {
            summation.add(function.applyAsDouble(a[i]));
        }

        return summation.average();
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
        return averageDouble(c, fromIndex, toIndex, Fn.numToDouble());
    }

    /**
     * Returns the average of the double values extracted from the elements in the specified range by the input {@code function} function as an {@code OptionalDouble}.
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

        final KahanSummation summation = new KahanSummation();

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;

            for (int i = fromIndex; i < toIndex; i++) {
                summation.add(function.applyAsDouble(list.get(i)));
            }
        } else {
            // Positioned at fromIndex directly (see InternalUtil.iteratorFrom), not by walking over the leading elements.
            final Iterator<? extends T> iter = InternalUtil.iteratorFrom(c, fromIndex);

            for (int idx = fromIndex; idx < toIndex && iter.hasNext(); idx++) {
                summation.add(function.applyAsDouble(iter.next()));
            }
        }

        return summation.average();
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
        return averageDouble(c, Fn.numToDouble());
    }

    /**
     * Returns the average of the double values extracted from the elements in the provided iterable by the input {@code function} function as an {@code OptionalDouble}.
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

        if (isEmptyCollectionFast(c)) {
            return OptionalDouble.empty();
        }

        if (c instanceof List && InternalUtil.isIndexReadable(c)) {
            final List<? extends T> list = (List<? extends T>) c;
            final int size = list.size();

            if (size == 0) {
                return OptionalDouble.empty();
            }

            final KahanSummation summation = new KahanSummation();

            for (int i = 0; i < size; i++) {
                summation.add(function.applyAsDouble(list.get(i)));
            }

            return summation.average();
        }

        final Iterator<? extends T> iter = c.iterator();

        if (!iter.hasNext()) {
            return OptionalDouble.empty();
        }

        final KahanSummation summation = new KahanSummation();

        do {
            summation.add(function.applyAsDouble(iter.next()));
        } while (iter.hasNext());

        return summation.average();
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
        return averageBigInteger(c, Fn.identity());
    }

    /**
     * Returns the average of the BigInteger values extracted from the elements in the provided iterable by the input {@code function} function as an {@code Optional<BigDecimal>}.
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

        final Iterator<? extends T> iter = isEmptyCollectionFast(c) ? null : c.iterator();

        if (iter == null || !iter.hasNext()) {
            return Optional.empty();
        }

        // Iterate the same iterator we already advanced; calling c.iterator() again breaks
        // single-use iterables (e.g., stream::iterator).
        BigInteger sum = BigInteger.ZERO;
        long cnt = 0;

        do {
            final BigInteger next = function.apply(iter.next());
            if (next != null) {
                sum = sum.add(next);
                cnt++;
            }
        } while (iter.hasNext());

        // cnt == 0 means every extracted value was null, so there is nothing to average: report that as an empty
        // Optional, exactly like an empty input, instead of Optional[0] - which is indistinguishable from a real
        // average of zero and is the very confusion this Optional-returning API exists to prevent.
        return cnt == 0 ? Optional.empty() : Optional.of(new BigDecimal(sum).divide(BigDecimal.valueOf(cnt), java.math.MathContext.DECIMAL128));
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
        return averageBigDecimal(c, Fn.identity());
    }

    /**
     * Returns the average of the BigDecimal values extracted from the elements in the provided iterable by the input {@code function} function as an {@code Optional<BigDecimal>}.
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

        final Iterator<? extends T> iter = isEmptyCollectionFast(c) ? null : c.iterator();

        if (iter == null || !iter.hasNext()) {
            return Optional.empty();
        }

        // Iterate the same iterator we already advanced; calling c.iterator() again breaks
        // single-use iterables (e.g., stream::iterator).
        BigDecimal sum = BigDecimal.ZERO;
        long cnt = 0;
        do {
            final BigDecimal next = function.apply(iter.next());
            if (next != null) {
                sum = sum.add(next);
                cnt++;
            }
        } while (iter.hasNext());

        // cnt == 0 means every extracted value was null, so there is nothing to average: report that as an empty
        // Optional, exactly like an empty input, instead of Optional[0] - which is indistinguishable from a real
        // average of zero and is the very confusion this Optional-returning API exists to prevent.
        return cnt == 0 ? Optional.empty() : Optional.of(sum.divide(BigDecimal.valueOf(cnt), java.math.MathContext.DECIMAL128));
    }

    /**
     * Returns the index of the first occurrence of the specified value in the provided array as an {@code OptionalInt}.
     * If the array is {@code null} or doesn't contain the specified value, it returns an empty {@code OptionalInt}.
     *
     * <p>Note: this is a convenience delegate to {@link Index#of(Object[], Object)}; {@link Index} is the canonical home of
     * index-search operations and also offers {@code fromIndex}, primitive-array and {@code Iterator} variants.
     * The same-named {@link N#indexOf(Object[], Object)} returns a primitive {@code int} with {@code -1} as the not-found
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
     * @see N#indexOf(Object[], Object)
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
     * The same-named {@link N#indexOf(Collection, Object)} returns a primitive {@code int} with {@code -1} as the not-found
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
     * @see N#indexOf(Collection, Object)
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
     * {@link N#lastIndexOf(Object[], Object)} returns a primitive {@code int} with {@code -1} as the not-found sentinel.</p>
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
     * @see N#lastIndexOf(Object[], Object)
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
     * {@link N#lastIndexOf(Collection, Object)} returns a primitive {@code int} with {@code -1} as the not-found sentinel.</p>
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
     * @see N#lastIndexOf(Collection, Object)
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
     * @see N#findFirst(Object[], Predicate)
     * @see N#findLast(Object[], Predicate)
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
     * @see N#findFirst(Iterable, Predicate)
     * @see N#findLast(Iterable, Predicate)
     */
    public static <T> Nullable<T> findFirstOrLast(final Collection<? extends T> c, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) throws IllegalArgumentException {
        N.checkArgNotNull(predicateForFirst, cs.predicateForFirst);
        N.checkArgNotNull(predicateForLast, cs.predicateForLast);

        if (isEmptyCollectionFast(c)) {
            return Nullable.empty();
        }

        final Nullable<T> res = N.findFirst(c, predicateForFirst);

        return res.isPresent() ? res : N.findLast(c, predicateForLast);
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
     * @see N#findFirstIndex(Object[], Predicate)
     * @see N#findLastIndex(Object[], Predicate)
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
     * @see N#findFirstIndex(Collection, Predicate)
     * @see N#findLastIndex(Collection, Predicate)
     */
    public static <T> OptionalInt findFirstOrLastIndex(final Collection<? extends T> c, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) throws IllegalArgumentException {
        N.checkArgNotNull(predicateForFirst, cs.predicateForFirst);
        N.checkArgNotNull(predicateForLast, cs.predicateForLast);

        if (isEmptyCollectionFast(c)) {
            return OptionalInt.empty();
        }

        final OptionalInt res = N.findFirstIndex(c, predicateForFirst);

        return res.isPresent() ? res : N.findLastIndex(c, predicateForLast);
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
     * @see N#findFirst(Object[], Predicate)
     * @see N#findLast(Object[], Predicate)
     */
    @SuppressWarnings("deprecation")
    public static <T> Pair<Nullable<T>, Nullable<T>> findFirstAndLast(final T[] a, final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (N.isEmpty(a)) {
            return Pair.of(Nullable.empty(), Nullable.empty());
        }

        final Nullable<T> first = N.findFirst(a, predicate);

        if (first.isEmpty()) {
            return Pair.of(Nullable.empty(), Nullable.empty());
        }

        return Pair.of(first, N.findLast(a, predicate));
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
     * @see N#findFirst(Object[], Predicate)
     * @see N#findLast(Object[], Predicate)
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
     * @see N#findFirst(Iterable, Predicate)
     * @see N#findLast(Iterable, Predicate)
     */
    @SuppressWarnings("deprecation")
    public static <T> Pair<Nullable<T>, Nullable<T>> findFirstAndLast(final Collection<? extends T> c, final Predicate<? super T> predicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (isEmptyCollectionFast(c)) {
            return Pair.of(Nullable.empty(), Nullable.empty());
        }

        final Nullable<T> first = N.findFirst(c, predicate);

        if (first.isEmpty()) {
            return Pair.of(Nullable.empty(), Nullable.empty());
        }

        return Pair.of(first, N.findLast(c, predicate));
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
     * @see N#findFirst(Iterable, Predicate)
     * @see N#findLast(Iterable, Predicate)
     */
    public static <T> Pair<Nullable<T>, Nullable<T>> findFirstAndLast(final Collection<? extends T> c, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) throws IllegalArgumentException {
        N.checkArgNotNull(predicateForFirst, cs.predicateForFirst);
        N.checkArgNotNull(predicateForLast, cs.predicateForLast);

        if (isEmptyCollectionFast(c)) {
            return Pair.of(Nullable.empty(), Nullable.empty());
        }

        return Pair.of(N.findFirst(c, predicateForFirst), N.findLast(c, predicateForLast));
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
     * @see N#findFirstIndex(Object[], Predicate)
     * @see N#findLastIndex(Object[], Predicate)
     */
    public static <T> Pair<OptionalInt, OptionalInt> findFirstAndLastIndex(final T[] a, final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (N.isEmpty(a)) {
            return Pair.of(OptionalInt.empty(), OptionalInt.empty());
        }

        final OptionalInt first = N.findFirstIndex(a, predicate);

        if (first.isEmpty()) {
            return Pair.of(OptionalInt.empty(), OptionalInt.empty());
        }

        if (first.getAsInt() == a.length - 1) {
            return Pair.of(first, first);
        }

        return Pair.of(first, N.findLastIndex(a, predicate));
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
     * @see N#findFirstIndex(Object[], Predicate)
     * @see N#findLastIndex(Object[], Predicate)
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
     * @see N#findFirstIndex(Collection, Predicate)
     * @see N#findLastIndex(Collection, Predicate)
     */
    public static <T> Pair<OptionalInt, OptionalInt> findFirstAndLastIndex(final Collection<? extends T> c, final Predicate<? super T> predicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (isEmptyCollectionFast(c)) {
            return Pair.of(OptionalInt.empty(), OptionalInt.empty());
        }

        final OptionalInt first = N.findFirstIndex(c, predicate);

        if (first.isEmpty()) {
            return Pair.of(OptionalInt.empty(), OptionalInt.empty());
        }

        return Pair.of(first, N.findLastIndex(c, predicate));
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
     * @see N#findFirstIndex(Collection, Predicate)
     * @see N#findLastIndex(Collection, Predicate)
     */
    public static <T> Pair<OptionalInt, OptionalInt> findFirstAndLastIndex(final Collection<? extends T> c, final Predicate<? super T> predicateForFirst,
            final Predicate<? super T> predicateForLast) throws IllegalArgumentException {
        N.checkArgNotNull(predicateForFirst, cs.predicateForFirst);
        N.checkArgNotNull(predicateForLast, cs.predicateForLast);

        if (isEmptyCollectionFast(c)) {
            return Pair.of(OptionalInt.empty(), OptionalInt.empty());
        }

        return Pair.of(N.findFirstIndex(c, predicateForFirst), N.findLastIndex(c, predicateForLast));
    }

    /**
     * Fills every slot of the specified array with values provided by the specified supplier.
     * If the array is {@code null} or empty, this method does nothing.
     *
     * <p>Note: these array-filling overloads live in {@code Iterables} rather than {@code N} because adding them to {@code N}
     * would make calls ambiguous with {@link N#fill(Object[], Object)} whenever the element type is itself a {@code Supplier}.</p>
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
     * @see N#fill(Object[], Object)
     * @see N#fill(Object[], int, int, Object)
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
     * @see N#fill(Object[], Object)
     * @see N#fill(Object[], int, int, Object)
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
     * @see N#fill(List, Object)
     * @see N#fill(List, int, int, Object)
     * @see N#setAll(List, java.util.function.IntFunction)
     * @see N#replaceAll(List, java.util.function.UnaryOperator)
     * @see N#padLeft(List, int, Object)
     * @see N#padRight(List, int, Object)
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
     * the gap between the current size and {@code fromIndex} is padded with {@code null}, consistent with {@link N#fill(List, int, int, Object)}.
     *
     * <p>Unlike {@link N#fill(List, int, int, Object)}, which appends the new elements before overwriting any existing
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
     * @see N#fill(List, Object)
     * @see N#fill(List, int, int, Object)
     * @see N#setAll(List, java.util.function.IntFunction)
     * @see N#replaceAll(List, java.util.function.UnaryOperator)
     * @see N#padLeft(List, int, Object)
     * @see N#padRight(List, int, Object)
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

            if (list.getClass() == ArrayList.class) {
                ((ArrayList<?>) list).ensureCapacity(toIndex);
            }

            // Pad the [size, fromIndex) gap with null to align with N.fill(List, int, int, Object);
            // only the [fromIndex, toIndex) slots are populated from the supplier.
            for (int i = size; i < fromIndex; i++) {
                list.add(null);
            }

            for (int i = 0, len = toIndex - list.size(); i < len; i++) {
                list.add(supplier.get());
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
     * <p>This method runs in linear time.</p>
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
     * @see #copyInto(List, int, List, int, int)
     * @see java.util.Collections#copy(List, List)
     * @see N#copy(Object[], int, Object[], int, int)
     */
    public static <T> void copyInto(final List<? extends T> source, final List<? super T> destination)
            throws IllegalArgumentException, IndexOutOfBoundsException, UnsupportedOperationException {
        N.checkArgNotNull(destination, cs.destination);

        if (N.isEmpty(source)) {
            return;
        }

        if (source.size() > destination.size()) {
            throw new IndexOutOfBoundsException("Source of size " + source.size() + " does not fit in dest of size " + destination.size());
        }

        copyInto(source, 0, destination, 0, source.size());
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
     * @see #copyInto(List, List)
     * @see N#copy(Object[], int, Object[], int, int)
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

        // Forward overlap on the same list: copy in reverse order to avoid overwriting unread source
        // elements in O(1) extra space instead of materializing a snapshot list.
        if (source == destination && destPos > srcPos && destPos < srcPos + length) {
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

            return;
        }

        // How to write is decided by the destination alone: a RandomAccess list that supports set(int, E) need not
        // support ListIterator.set (CopyOnWriteArrayList does not), so the source's type must not route the writes
        // through the destination's list iterator.
        if (destination instanceof RandomAccess) {
            if (source instanceof RandomAccess) {
                for (int i = 0; i < length; i++) {
                    destination.set(destPos + i, source.get(srcPos + i));
                }
            } else {
                final Iterator<? extends T> srcIterator = source.listIterator(srcPos);

                for (int i = 0; i < length; i++) {
                    destination.set(destPos + i, srcIterator.next());
                }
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
     * @see N#reverse(List)
     * @see N#reverse(Collection)
     * @see N#toReversedList(Collection)
     */
    public static <T> List<T> asReversed(final List<T> list) throws IllegalArgumentException {
        if (list instanceof ImmutableList) {
            return ((ImmutableList<T>) list).reversed();
        } else if (list instanceof ReverseList) {
            return ((ReverseList<T>) list).getForwardList();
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

        List<T> getForwardList() {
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
         * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > size()}, or {@code fromIndex > toIndex}.
         * @throws UnsupportedOperationException if the backing list or its iterator does not support this modification.
         */
        @Override
        protected void removeRange(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException, UnsupportedOperationException {
            subList(fromIndex, toIndex).clear();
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

        /**
         * {@inheritDoc}
         * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > size()}, or {@code fromIndex > toIndex}.
         */
        @Override
        public List<T> subList(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
            N.checkFromToIndex(fromIndex, toIndex, size());

            return asReversed(forwardList.subList(reversePosition(toIndex), reversePosition(fromIndex)));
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

            return new ListIterator<>() {
                boolean canRemoveOrSet;

                /**
                 * {@inheritDoc}
                 * @throws UnsupportedOperationException if the backing list or its iterator does not support this modification.
                 */
                @Override
                public void add(final T e) throws UnsupportedOperationException {
                    forwardIterator.add(e);
                    forwardIterator.previous();
                    canRemoveOrSet = false;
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

                    canRemoveOrSet = true;
                    return forwardIterator.previous();
                }

                @Override
                public int nextIndex() {
                    return reversePosition(forwardIterator.nextIndex());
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

                    canRemoveOrSet = true;

                    return forwardIterator.next();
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
            };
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
     * {@link com.landawn.abacus.annotation.Immutable} marker that {@link N#unmodifiableSet(Set)} and friends
     * treat as "safe to hand back as-is", which would have let a mutable view escape as an immutable value.
     * Call {@link #copyInto(Set)} to take a real, independent snapshot.</p>
     *
     * @param <T> the type of the elements.
     */
    public static class SetView<T> extends AbstractSet<T> {
        private static final Class<?> SMALL_JDK_SET = Set.of(1).getClass();
        private static final Class<?> GENERAL_JDK_SET = Set.of().getClass();

        private final Set<? extends T> backingSet;
        private final boolean distinctByEquals;

        /**
         * Creates a view backed by the specified set. The set is not copied, so later changes to it
         * are visible through this view.
         *
         * @param set the backing set; must not be {@code null}.
         * @param distinctByEquals whether elements emitted by this view are unique according to equals
         * @throws IllegalArgumentException if the backing collection is {@code null}.
         */
        SetView(final Set<? extends T> set, final boolean distinctByEquals) throws IllegalArgumentException {
            backingSet = N.checkArgNotNull(set, cs.set);
            this.distinctByEquals = distinctByEquals;
        }

        private static boolean usesEquals(final Set<?> set) {
            if (set == null || set instanceof java.util.EnumSet<?>) {
                return true;
            }
            // An identity set, a comparator-based set, or an opaque wrapper around either can
            // contain equal elements even if its own spliterator advertises DISTINCT.
            final Class<?> type = set.getClass();
            return type == HashSet.class || type == java.util.LinkedHashSet.class || type == SMALL_JDK_SET || type == GENERAL_JDK_SET;
        }

        @Override
        public ObjIterator<T> iterator() {
            return ObjIterator.of(backingSet.iterator());
        }

        /**
         * Returns a late-binding, unsized spliterator. It reports {@link Spliterator#DISTINCT}
         * when the contributing sets are known to enforce uniqueness by equality.
         *
         * <p>The underlying iterator is created on the first traversal, not when this method (or {@code stream()}) is
         * called, so a backing-set change made between creating the stream and running its terminal operation is seen
         * rather than failing with {@code ConcurrentModificationException}, as for a JDK collection's spliterator. The
         * spliterator is unsized because {@link #size()} of a union, intersection or difference view walks the backing
         * set(s); not calling it also keeps a short-circuiting traversal from probing elements it never reaches.</p>
         *
         * @return a late-binding spliterator over the elements of this view
         */
        @Override
        public Spliterator<T> spliterator() {
            // Review 2026-11-28: Spliterators.spliteratorUnknownSize(iterator(), ...) bound the backing iterator eagerly,
            // so stream(), then a backing-set change, then the terminal operation threw ConcurrentModificationException.
            return new Spliterators.AbstractSpliterator<>(Long.MAX_VALUE, distinctByEquals ? Spliterator.DISTINCT : 0) {
                private Iterator<T> iter;

                private Iterator<T> iter() {
                    if (iter == null) {
                        iter = iterator();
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

                    iter().forEachRemaining(action);
                }
            };
        }

        @Override
        public int size() {
            return backingSet.size();
        }

        @Override
        public boolean isEmpty() {
            return backingSet.isEmpty();
        }

        @Override
        public boolean contains(final Object o) {
            return backingSet.contains(o);
        }

        /**
         * Forwarded to the backing set, so that a view which answers {@code containsAll} more cheaply than one
         * {@code contains} probe per element (the {@link Iterables#intersection(Set, Set)} view asks both of its
         * sets) is actually used; the inherited implementation would bypass it.
         *
         * @param c the collection to be checked for containment in this view.
         * @return {@code true} if this view contains all elements of {@code c}.
         * @throws NullPointerException if {@code c} is {@code null}.
         */
        @Override
        public boolean containsAll(final Collection<?> c) throws NullPointerException {
            return backingSet.containsAll(c);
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

    /**
     * Returns an unmodifiable <b>view</b> of the union of two sets. The returned set contains all
     * elements that are contained in either backing set. Iterating over the returned set iterates
     * first over all the elements of {@code set1}, then over each element of {@code set2}, in order,
     * that is not contained in {@code set1}.
     * Changes to either non-{@code null} backing set are reflected in the view, including when
     * that set was empty when this method was called.
     *
     * <p>Results are undefined if {@code set1} and {@code set2} are sets based on different
     * equivalence relations (as {@link HashSet}, {@link TreeSet}, and the {@link Map#keySet} of an
     * {@code IdentityHashMap} all are).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<Integer> set1 = new HashSet<>(Arrays.asList(1, 2, 3));
     * Set<Integer> set2 = new HashSet<>(Arrays.asList(3, 4, 5));
     * Iterables.SetView<Integer> union = Iterables.union(set1, set2);
     * // union contains: [1, 2, 3, 4, 5]
     *
     * Set<String> words1 = new HashSet<>(Arrays.asList("hello", "world"));
     * Set<String> words2 = new HashSet<>(Arrays.asList("world", "java"));
     * Iterables.SetView<String> allWords = Iterables.union(words1, words2);
     * // allWords contains: ["hello", "world", "java"]
     * }</pre>
     *
     * @param <T> the type of the elements.
     * @param set1 the first set. May be {@code null} or empty.
     * @param set2 the second set. May be {@code null} or empty.
     * @return an unmodifiable {@code SetView} containing all elements from both sets; never {@code null}.
     */
    public static <T> SetView<T> union(final Set<? extends T> set1, final Set<? extends T> set2) {
        Set<? extends T> tmp = null;

        if (set1 == null) {
            tmp = set2 == null ? N.emptySet() : set2;
        } else if (set2 == null) {
            tmp = set1;
        } else {
            tmp = new AbstractSet<>() {
                @Override
                public ObjIterator<T> iterator() {
                    return new ObjIterator<>() {
                        private final Iterator<? extends T> iter1 = set1.iterator();
                        // Created lazily, once set1 is exhausted: copyInto(set2) / set2.addAll(view) adds set1's
                        // elements to set2 during the first phase, and an iterator taken up front would then fail
                        // with ConcurrentModificationException (the elements it yields later are already in set2).
                        private Iterator<? extends T> iter2 = null;
                        private T next = (T) N.NULL_SENTINEL; //NOSONAR

                        @Override
                        public boolean hasNext() {
                            if (iter1.hasNext() || next != N.NULL_SENTINEL) {
                                return true;
                            }

                            if (iter2 == null) {
                                iter2 = set2.iterator();
                            }

                            while (iter2.hasNext()) {
                                // `next` is assigned only after the membership probe succeeds: a contains() that throws leaves no
                                // stale cached element behind, so hasNext()/next() do not later hand out an unchecked candidate.
                                final T candidate = iter2.next();

                                if (!set1.contains(candidate)) {
                                    next = candidate;
                                    return true;
                                }
                            }

                            return false;
                        }

                        /**
                         * {@inheritDoc}
                         * @throws NoSuchElementException if the iterator has no next element.
                         */
                        @Override
                        public T next() throws NoSuchElementException {
                            if (!hasNext()) {
                                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                            }

                            if (iter1.hasNext()) {
                                return iter1.next();
                            } else {
                                final T result = next;
                                next = (T) N.NULL_SENTINEL; //NOSONAR
                                return result;
                            }
                        }
                    };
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
        return new SetView<>(tmp, SetView.usesEquals(set1) && SetView.usesEquals(set2));
    }

    /**
     * Returns an unmodifiable <b>view</b> of the intersection of two sets. The returned set contains
     * all elements that are contained by both backing sets. The iteration order of the returned set
     * matches that of {@code set1}.
     * Changes to either non-{@code null} backing set are reflected in the view, including when
     * that set was empty when this method was called.
     *
     * <p>Results are undefined if {@code set1} and {@code set2} are sets based on different
     * equivalence relations (as {@code HashSet}, {@code TreeSet}, and the keySet of an {@code
     * IdentityHashMap} all are).</p>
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

        if (set1 == null || set2 == null) {
            tmp = N.emptySet();
        } else {
            tmp = new AbstractSet<>() {
                @Override
                public ObjIterator<T> iterator() {
                    return new ObjIterator<>() {
                        private final Iterator<T> iter1 = set1.iterator();
                        private T next = (T) N.NULL_SENTINEL; //NOSONAR

                        @Override
                        public boolean hasNext() {
                            if (next != N.NULL_SENTINEL) {
                                return true;
                            }

                            while (iter1.hasNext()) {
                                // `next` is assigned only after the membership probe succeeds: a contains() that throws leaves no
                                // stale cached element behind, so hasNext()/next() do not later hand out an unchecked candidate.
                                final T candidate = iter1.next();

                                if (set2.contains(candidate)) {
                                    next = candidate;
                                    return true;
                                }
                            }

                            return false;
                        }

                        /**
                         * {@inheritDoc}
                         * @throws NoSuchElementException if the iterator has no next element.
                         */
                        @Override
                        public T next() throws NoSuchElementException {
                            if (!hasNext()) {
                                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                            }

                            final T result = next;
                            next = (T) N.NULL_SENTINEL; //NOSONAR
                            return result;
                        }
                    };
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

        return new SetView<>(tmp, set2 == null || SetView.usesEquals(set1));
    }

    /**
     * Returns an unmodifiable <b>view</b> of the difference of two sets. The returned set contains
     * all elements that are contained in {@code set1} but not in {@code set2}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Basic set difference
     * Set<String> set1 = new HashSet<>(Arrays.asList("a", "b", "c", "d"));
     * Set<String> set2 = new HashSet<>(Arrays.asList("b", "d", "e"));
     * Iterables.SetView<String> difference = Iterables.difference(set1, set2);
     * // difference contains: ["a", "c"]
     *
     * // Finding unique elements in first collection
     * Set<Integer> all = new HashSet<>(Arrays.asList(1, 2, 3, 4, 5));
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
     * <p>Results are undefined if {@code set1} and {@code set2} are sets based on different
     * equivalence relations (as {@link HashSet}, {@link TreeSet}, and the keySet of an
     * {@code IdentityHashMap} all are).</p>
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

        if (set1 == null) {
            tmp = N.emptySet();
        } else if (set2 == null) {
            tmp = set1;
        } else {
            tmp = new AbstractSet<>() {
                @Override
                public ObjIterator<T> iterator() {
                    return new ObjIterator<>() {
                        private final Iterator<T> iter1 = set1.iterator();
                        private T next = (T) N.NULL_SENTINEL; //NOSONAR

                        @Override
                        public boolean hasNext() {
                            if (next != N.NULL_SENTINEL) {
                                return true;
                            }

                            while (iter1.hasNext()) {
                                // `next` is assigned only after the membership probe succeeds: a contains() that throws leaves no
                                // stale cached element behind, so hasNext()/next() do not later hand out an unchecked candidate.
                                final T candidate = iter1.next();

                                if (!set2.contains(candidate)) {
                                    next = candidate;
                                    return true;
                                }
                            }

                            return false;
                        }

                        /**
                         * {@inheritDoc}
                         * @throws NoSuchElementException if the iterator has no next element.
                         */
                        @Override
                        public T next() throws NoSuchElementException {
                            if (!hasNext()) {
                                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                            }

                            final T result = next;
                            next = (T) N.NULL_SENTINEL; //NOSONAR
                            return result;
                        }
                    };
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

        return new SetView<>(tmp, SetView.usesEquals(set1));
    }

    /**
     * Returns an unmodifiable <b>view</b> of the symmetric difference of two sets. The returned set contains
     * all elements that are contained in either {@code set1} or {@code set2} but not in both.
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
     * <p>Results are undefined if {@code set1} and {@code set2} are sets based on different
     * equivalence relations (as {@link HashSet}, {@link TreeSet}, and the keySet of an
     * {@code IdentityHashMap} all are).</p>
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

        if (set1 == null) {
            tmp = set2 == null ? N.emptySet() : set2;
        } else if (set2 == null) {
            tmp = set1;
        } else {
            tmp = new AbstractSet<>() {
                @Override
                public ObjIterator<T> iterator() {
                    return new ObjIterator<>() {
                        private final Iterator<? extends T> iter1 = set1.iterator();
                        // Created lazily, once set1 is exhausted - see union(): copyInto(set2) adds to set2 during
                        // the first phase, which would make an up-front set2 iterator fail fast.
                        private Iterator<? extends T> iter2 = null;
                        private T next = (T) N.NULL_SENTINEL; //NOSONAR

                        @Override
                        public boolean hasNext() {
                            if (next != N.NULL_SENTINEL) {
                                return true;
                            }

                            while (iter1.hasNext()) {
                                // `next` is assigned only after the membership probe succeeds: a contains() that throws leaves no
                                // stale cached element behind, so hasNext()/next() do not later hand out an unchecked candidate.
                                final T candidate = iter1.next();

                                if (!set2.contains(candidate)) {
                                    next = candidate;
                                    return true;
                                }
                            }

                            if (iter2 == null) {
                                iter2 = set2.iterator();
                            }

                            while (iter2.hasNext()) {
                                // `next` is assigned only after the membership probe succeeds: a contains() that throws leaves no
                                // stale cached element behind, so hasNext()/next() do not later hand out an unchecked candidate.
                                final T candidate = iter2.next();

                                if (!set1.contains(candidate)) {
                                    next = candidate;
                                    return true;
                                }
                            }

                            return false;
                        }

                        /**
                         * {@inheritDoc}
                         * @throws NoSuchElementException if the iterator has no next element.
                         */
                        @Override
                        public T next() throws NoSuchElementException {
                            if (!hasNext()) {
                                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                            }

                            final T result = next;
                            next = (T) N.NULL_SENTINEL; //NOSONAR
                            return result;
                        }
                    };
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

        return new SetView<>(tmp, SetView.usesEquals(set1) && SetView.usesEquals(set2));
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
     * representative in input iteration order.</p>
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
     * For a large collection prefer {@code list.subList(0, k)} views of one list, which cost nothing per prefix.</p>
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
     * @return a {@code List} of {@code List}s representing the rollup of the collection, starting with an empty list and progressively including more elements; for {@code n} elements the result contains {@code n + 1} lists. Never {@code null}.
     */
    public static <T> List<List<T>> rollup(final Collection<? extends T> c) {
        final List<List<T>> res = new ArrayList<>(N.isEmpty(c) ? 1 : (c.size() < Integer.MAX_VALUE ? c.size() + 1 : Integer.MAX_VALUE));
        res.add(new ArrayList<>());

        if (N.notEmpty(c)) {
            for (final T e : c) {
                final List<T> prev = res.get(res.size() - 1);
                final List<T> cur = new ArrayList<>(prev.size() + 1);
                cur.addAll(prev);
                cur.add(e);
                res.add(cur);
            }
        }

        return res;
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
     * permutations will be equal.</p>
     *
     * <p>An empty collection has only one permutation, which is an empty list.</p>
     *
     * <p>Like {@link #powerSet(Set)}, {@link #rollup(Collection)} and {@link #cartesianProduct(Collection)},
     * a {@code null} input is treated as an empty collection (yielding the single empty permutation).</p>
     *
     * <p><b>Size caveat:</b> the returned collection reports {@code n!} through {@link Collection#size()}, which
     * saturates at {@link Integer#MAX_VALUE} once {@code n >= 13} (13! already exceeds the {@code int} range).
     * Its spliterator reports the exact count when it fits in a {@code long}, and an unknown size
     * otherwise. Iteration still yields every permutation. Materializing them all in an array can
     * exceed the array size limit or the available memory.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Collection<List<Integer>> perms = Iterables.permutations(Arrays.asList(1, 2, 3));
     * // perms.size() => 6 : every ordering of {1, 2, 3}, e.g. [1,2,3], [1,3,2], [2,1,3], ...
     *
     * Iterables.permutations(new ArrayList<Integer>()).size();    // 1 (the single empty permutation)
     * Iterables.permutations(Arrays.asList(1, 1)).size();         // 2 (equal elements still permuted)
     * Iterables.permutations((Collection<Integer>) null).size();  // 1 (null treated as empty)
     * }</pre>
     *
     * <p>The returned collection is a lazy view: {@code toString()} therefore renders the <i>input</i> elements
     * ({@code permutations([1, 2, 3])}) rather than materialising every permutation. Wrap it in a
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
     * <p>If elements compare equal but are not equal by {@code equals}, {@code contains} checks the actual
     * generated arrangements. That check can traverse every distinct permutation; when all input values that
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
     * <p>The returned collection is a lazy view: {@code toString()} therefore renders the <i>sorted input</i>
     * elements ({@code orderedPermutations([1, 2, 3])}) rather than materialising every permutation. Wrap it in a
     * {@code new ArrayList<>(...)} if you want the permutations themselves printed.</p>
     *
     * @param <T> the type of the elements.
     * @param elements the original collection whose elements have to be permuted. A {@code null} collection is treated as empty.
     * @return an unmodifiable {@code Collection} of ordered permutations of the original collection, in lexicographic order.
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
     *   // -> ["a", "b", "c"]
     *   // -> ["a", "c", "b"]
     *   // -> ["b", "a", "c"]
     *   // -> ["b", "c", "a"]
     *   // -> ["c", "a", "b"]
     *   // -> ["c", "b", "a"]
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
     *   // size() is that distinct count - 4!/(2!*2!) - not 4!:
     *   Iterables.orderedPermutations(Arrays.asList(1, 2, 2, 1), Comparator.naturalOrder()).size();   // 6, not 24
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
     * are created by swapping them.</p>
     *
     * <p>If elements compare equal but are not equal by {@code equals}, {@code contains} checks the actual
     * generated arrangements. That check can traverse every distinct permutation; when all input values that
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
     * <p>The returned collection is a lazy view: {@code toString()} therefore renders the <i>sorted input</i>
     * elements ({@code orderedPermutations([1, 2, 3])}) rather than materialising every permutation. Wrap it in a
     * {@code new ArrayList<>(...)} if you want the permutations themselves printed.</p>
     *
     * @param <T> the type of elements in the collection.
     * @param elements the original collection whose elements have to be permuted. A {@code null} collection is treated as empty.
     * @param comparator the comparator that establishes the lexicographic ordering for the permutations. Must not be {@code null}.
     * @return an unmodifiable {@code Collection} containing all distinct permutations of the original collection, in lexicographic order as defined by {@code comparator}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ClassCastException if input elements cannot be compared using the selected ordering.
     */
    @SuppressWarnings("unchecked")
    public static <T> Collection<List<T>> orderedPermutations(final Collection<T> elements, final Comparator<? super T> comparator)
            throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(comparator, cs.comparator);

        return new OrderedPermutationCollection<>(N.nullToEmpty(elements), comparator);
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
     * consumption is much smaller. When the cartesian product is constructed, the
     * input lists are merely copied. Only as the resulting list is iterated are
     * the individual lists created, and these are not retained after iteration.</p>
     *
     * <p>The returned list is a lazy view: {@code toString()} therefore renders the axes
     * ({@code cartesianProduct([[1, 2], [A, B]])}) rather than materialising every tuple. Wrap it in a
     * {@code new ArrayList<>(...)} if you want the tuples themselves printed.</p>
     *
     * <p>{@code contains}, {@code indexOf} and {@code lastIndexOf} answer by probing each axis, without building any
     * tuple. {@code equals} and {@code hashCode} are the inherited {@link java.util.AbstractList} implementations,
     * so {@code hashCode} walks the whole product and {@code equals} may do so, though it can return early.
     * These operations can allocate {@code O(size())} tuples. Avoid comparing these lists or using them
     * as map keys when the product is large.</p>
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
        return cartesianProduct(Array.asList(cs));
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
     * consumption is much smaller. When the cartesian product is constructed, the
     * input lists are merely copied. Only as the resulting list is iterated are
     * the individual lists created, and these are not retained after iteration.</p>
     *
     * <p>The returned list is a lazy view: {@code toString()} therefore renders the axes
     * ({@code cartesianProduct([[1, 2], [A, B]])}) rather than materialising every tuple. Wrap it in a
     * {@code new ArrayList<>(...)} if you want the tuples themselves printed.</p>
     *
     * <p>{@code contains}, {@code indexOf} and {@code lastIndexOf} answer by probing each axis, without building any
     * tuple. {@code equals} and {@code hashCode} are the inherited {@link java.util.AbstractList} implementations,
     * so {@code hashCode} walks the whole product and {@code equals} may do so, though it can return early.
     * These operations can allocate {@code O(size())} tuples. Avoid comparing these lists or using them
     * as map keys when the product is large.</p>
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

    /**
     * Returns {@code true} if the second collection is an {@code equals}-based permutation of the first, that is, if
     * the two hold the same elements with the same multiplicities.
     *
     * <p>This is the right membership test for {@code PermutationCollection}, which permutes by position and so does
     * yield every arrangement of the input. It also suffices for {@code OrderedPermutationCollection} when
     * comparator-equal input elements are equal by {@code equals}; otherwise that collection yields only some
     * arrangements and additionally checks them in {@code OrderedPermutationCollection.isOrderedPermutation}.</p>
     *
     * @param a the first collection.
     * @param b the second collection.
     * @return {@code true} if the second collection is a permutation of the first, {@code false} otherwise.
     */
    private static boolean isPermutations(final Collection<?> a, final Collection<?> b) {
        if (a.size() != b.size()) {
            return false;
        }

        // Multiset equality. Equivalent to N.difference(a, b).isEmpty() given the equal sizes checked above,
        // but decrements a count map instead of materialising the whole difference list, and bails out on the
        // first uncovered element. HashMap is used directly because b may contain null.
        final Map<Object, Integer> counts = N.newHashMap(b.size());

        for (final Object e : b) {
            counts.merge(e, 1, Integer::sum);
        }

        for (final Object e : a) {
            final Integer cnt = counts.get(e);

            if (cnt == null) {
                return false;
            } else if (cnt == 1) {
                counts.remove(e);
            } else {
                counts.put(e, cnt - 1);
            }
        }

        return counts.isEmpty();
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
        final ImmutableList<T> elements;

        /**
         * @throws IllegalArgumentException if the input set contains more than 30 elements.
         */
        PowerSet(final Set<T> input) throws IllegalArgumentException {
            // Checked before indexMap() rather than after: a huge input would otherwise be copied into a full
            // LinkedHashMap (and could exhaust the heap) before this limit had a chance to reject it.
            N.checkArgument(input.size() <= 30, "Too many elements to create power set: %s > 30", input.size());

            inputSet = indexMap(input);

            // Re-check against the count indexMap actually saw. The guard above reads input.size(), while
            // size() below shifts by inputSet.size(); a Set whose size() under-reports its iterator therefore
            // slipped through and made size() return 1 << 31 == Integer.MIN_VALUE - a power set that iterates
            // as empty and whose toArray() throws NegativeArraySizeException.
            N.checkArgument(inputSet.size() <= 30, "Too many elements to create power set: %s > 30", inputSet.size());

            elements = ImmutableList.copyOf(inputSet.keySet());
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
        public boolean contains(final Object obj) {
            if (obj instanceof final Set<?> set) {
                //noinspection SuspiciousMethodCalls
                return inputSet.keySet().containsAll(set);
            }
            return false;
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
            return "powerSet(" + elements + ")";
        }

        private static <T> ImmutableMap<T, Integer> indexMap(final Collection<T> c) {
            final Map<T, Integer> map = N.newLinkedHashMap(c.size());

            for (final T e : c) {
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
        private final ImmutableList<T> elements;

        /** The mask. */
        private final int mask;

        SubSet(final ImmutableMap<T, Integer> inputSet, final ImmutableList<T> elements, final int mask) {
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
                public T next() throws NoSuchElementException {
                    final int index = Integer.numberOfTrailingZeros(remainingSetBits);
                    if (index == 32) {
                        throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                    remainingSetBits &= ~(1 << index);
                    return elements.get(index);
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
            inputList = ImmutableList.copyOf(input);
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
            if (obj instanceof List) {
                return isPermutations(inputList, (Collection<?>) obj);
            }

            return false;
        }

        @Override
        public String toString() {
            return "permutations(" + inputList + ")";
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
            inputList = new ArrayList<>(input);
            N.sort(inputList, comparator);
            this.comparator = comparator;
            exactSize = calculateSize(inputList, comparator);

            boolean unequalTies = false;
            for (int i = 1; i < inputList.size(); i++) {
                if (comparator.compare(inputList.get(i - 1), inputList.get(i)) == 0 && !N.equals(inputList.get(i - 1), inputList.get(i))) {
                    unequalTies = true;
                    break;
                }
            }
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
            if (obj instanceof List) {
                return isOrderedPermutation((List<?>) obj);
            }
            return false;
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
                if (!isPermutations(inputList, candidate)) {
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
            return isPermutations(inputList, candidate);
        }

        @Override
        public String toString() {
            // Named after the factory method that produced it, matching PermutationCollection/PowerSet. The list
            // shown is the comparator-sorted copy this collection permutes, not the caller's original ordering.
            return "orderedPermutations(" + inputList + ")";
        }

        /**
         * The number of permutations with repeated elements is calculated as
         * follows:
         * <ul>
         * <li>For an empty list, it is 1 (base case).</li>
         * <li>When r numbers are added to a list of n-r elements, the number of
         * permutations is increased by a factor of (n choose r).</li>
         * </ul>
         *
         * @param <T> the type of the elements.
         * @param sortedInputList the sorted input list.
         * @param comparator the comparator to determine the order of the elements.
         * @return the exact number of permutations, or -1 if it exceeds the long range
         * @throws ClassCastException if input elements cannot be compared using the selected ordering.
         */
        private static <T> long calculateSize(final List<T> sortedInputList, final Comparator<? super T> comparator) throws ClassCastException {
            long permutations = 1;
            int groupSize = 1;

            for (int i = 1, size = sortedInputList.size(); i < size; i++) {
                if (comparator.compare(sortedInputList.get(i - 1), sortedInputList.get(i)) < 0) {
                    permutations = countWithGroup(permutations, i, groupSize);
                    if (permutations < 0) {
                        return -1;
                    }
                    groupSize = 0;
                }
                groupSize++;
            }

            return sortedInputList.isEmpty() ? 1 : countWithGroup(permutations, sortedInputList.size(), groupSize);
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

        /** The axes. */
        private final Object[][] axes; //NOSONAR

        /** The axes size product. */
        private final int[] axesSizeProduct; //NOSONAR

        /**
         * @throws IllegalArgumentException if the Cartesian product size exceeds {@link Integer#MAX_VALUE}.
         */
        CartesianList(final Collection<? extends Collection<? extends T>> cs) throws IllegalArgumentException {
            // How many axes there are comes from iterating cs, not from cs.size(): the two are independent reads,
            // and a disagreement used to either truncate the product (under-reported size) or blow up with an
            // undocumented NoSuchElementException (over-reported). size() is kept only as a capacity hint.
            final List<Object[]> axisList = new ArrayList<>(cs.size());

            for (final Collection<? extends T> axis : cs) {
                axisList.add(axis == null ? new Object[0] : axis.toArray());
            }

            axes = axisList.toArray(new Object[axisList.size()][]);

            axesSizeProduct = new int[axes.length + 1];
            axesSizeProduct[axes.length] = 1;

            // An empty axis makes the whole product empty, even if a nonempty suffix would overflow.
            for (final Object[] axis : axes) {
                if (axis.length == 0) {
                    return;
                }
            }

            try {
                for (int i = axes.length - 1; i >= 0; i--) {
                    axesSizeProduct[i] = Numbers.multiplyExact(axesSizeProduct[i + 1], axes[i].length);
                }
            } catch (final ArithmeticException e) {
                throw new IllegalArgumentException("Cartesian product too large; must have size at most Integer.MAX_VALUE");
            }
        }

        /**
         * Returns the tuple at the specified index in this Cartesian product list.
         *
         * @param index the index of the element to return.
         * @return the element at the specified index in this Cartesian product list.
         * @throws IndexOutOfBoundsException if {@code index} is out of range ({@code index < 0 || index >= size()}).
         */
        @Override
        public List<T> get(final int index) throws IndexOutOfBoundsException {
            N.checkElementIndex(index, size());

            final List<T> result = new ArrayList<>(axes.length);

            for (int k = 0, len = axes.length; k < len; k++) {
                result.add((T) axes[k][getAxisIndexForProductIndex(index, k)]);
            }

            return result;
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
            int axisIdx = 0;

            for (final Object e : c) {
                if (axisIdx >= axes.length) { // a list whose iteration disagrees with its size()
                    return -1;
                }

                final Object[] axis = axes[axisIdx];
                int pos = -1;

                if (last) {
                    for (int i = axis.length - 1; i >= 0; i--) {
                        if (N.equals(e, axis[i])) {
                            pos = i;
                            break;
                        }
                    }
                } else {
                    for (int i = 0, len = axis.length; i < len; i++) {
                        if (N.equals(e, axis[i])) {
                            pos = i;
                            break;
                        }
                    }
                }

                if (pos < 0) {
                    return -1; // also covers an empty axis, i.e. an empty product
                }

                result += pos * axesSizeProduct[axisIdx + 1];
                axisIdx++;
            }

            return axisIdx == axes.length ? result : -1;
        }

        private int getAxisIndexForProductIndex(final int index, final int axis) {
            return (index / axesSizeProduct[axis + 1]) % axes[axis].length;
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

                sb.append(Arrays.toString(axes[i]));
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
         * @param c the non-{@code List} backing collection; must not be {@code null}.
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

        @Override
        public boolean contains(final Object o) {
            for (final T element : this) {
                if (N.equals(element, o)) {
                    return true;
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
            for (final Object e : c) {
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
            final Iterator<T> iter = iterator();

            if (!iter.hasNext()) {
                return "[]";
            }

            final StringBuilder sb = new StringBuilder();
            sb.append('[');

            for (;;) {
                final T e = iter.next();
                sb.append(e == this ? "(this Collection)" : e);

                if (!iter.hasNext()) {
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

            final Iterator<T> iter = coll.iterator();

            if (fromIndex == 0) {
                // Always enforce the upper bound without calling coll.size(): size() can be O(n), and a live/concurrent
                // backing collection growing past toIndex would otherwise yield elements beyond toIndex.
                return Iterators.limit(iter, toIndex);
            } else {
                return Iterators.skipAndLimit(iter, fromIndex, toIndex - fromIndex);
            }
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

            iterator().forEachRemaining(action);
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

        @Override
        public Object[] toArray() {
            final Iterator<T> iter = this.iterator();
            final Object[] a = new Object[size()];
            int i = 0;

            // Guarded by hasNext(): the backing collection is a live view and may shrink between the size() above
            // and this drain, in which case the array is trimmed to what the iterator actually yielded.
            for (final int len = a.length; i < len && iter.hasNext(); i++) {
                a[i] = iter.next();
            }

            return i == a.length ? a : N.copyOf(a, i);
        }

        /**
         * {@inheritDoc}
         * @throws NullPointerException if {@code a} is {@code null}.
         * @throws ArrayStoreException if a slice element cannot be stored in the runtime component type of {@code a}.
         */
        @Override
        public <A> A[] toArray(final A[] a) throws NullPointerException, ArrayStoreException {
            final int size = size();
            final A[] r = a.length >= size ? a
                    : (a.getClass() == Object[].class ? (A[]) new Object[size] : (A[]) N.newArray(a.getClass().getComponentType(), size));

            final Iterator<T> iter = this.iterator();
            int i = 0;

            // See toArray(): hasNext() guards against the live backing collection shrinking mid-drain.
            for (; i < size && iter.hasNext(); i++) {
                r[i] = (A) iter.next();
            }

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
