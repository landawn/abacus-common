/*
 * Copyright (C) 2016, 2017, 2018, 2019 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.util.stream;

import static com.landawn.abacus.util.stream.StreamBase.ERROR_MSG_FOR_NO_SUCH_EX;
import static com.landawn.abacus.util.stream.StreamBase.MAX_ELEMENT_LENGTH_IN_ERROR_MSG;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.Deque;
import java.util.DoubleSummaryStatistics;
import java.util.EnumSet;
import java.util.IntSummaryStatistics;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;
import java.util.stream.Collector;
import java.util.stream.Collector.Characteristics;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.Array;
import com.landawn.abacus.util.BiConsumers;
import com.landawn.abacus.util.BiMap;
import com.landawn.abacus.util.BigDecimalSummaryStatistics;
import com.landawn.abacus.util.BigIntegerSummaryStatistics;
import com.landawn.abacus.util.BinaryOperators;
import com.landawn.abacus.util.BooleanList;
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.ByteSummaryStatistics;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.CharSummaryStatistics;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Comparators;
import com.landawn.abacus.util.Dataset;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.FloatSummaryStatistics;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.ImmutableMap;
import com.landawn.abacus.util.ImmutableSet;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.Joiner;
import com.landawn.abacus.util.KahanSummation;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.ShortList;
import com.landawn.abacus.util.ShortSummaryStatistics;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.Tuple.Tuple4;
import com.landawn.abacus.util.Tuple.Tuple5;
import com.landawn.abacus.util.Tuple.Tuple6;
import com.landawn.abacus.util.Tuple.Tuple7;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.QuadFunction;
import com.landawn.abacus.util.function.ToByteFunction;
import com.landawn.abacus.util.function.ToCharFunction;
import com.landawn.abacus.util.function.ToFloatFunction;
import com.landawn.abacus.util.function.ToShortFunction;
import com.landawn.abacus.util.function.TriFunction;

/**
 * A comprehensive factory utility class providing static methods for creating {@link Collector} instances
 * for use with Java Streams. This abstract sealed class extends the functionality of the standard
 * {@code java.util.stream.Collectors} with additional collectors for specialized data structures,
 * advanced aggregations, and custom collection types specific to the abacus-common framework.
 *
 * <p>Collectors serves as the central hub for all stream collection operations, offering pre-built
 * collectors for common scenarios and sophisticated collectors for complex data transformations.
 * The class provides collectors for primitive lists, immutable collections, multimaps, bidirectional
 * maps, statistical summaries, and advanced grouping operations with extensive customization options.</p>
 *
 * <p><b>Key Features:</b></p>
 * <ul>
 *   <li><b>Extended Collection Types:</b> Collectors for primitive lists, immutable collections, and specialized maps</li>
 *   <li><b>Advanced Grouping:</b> Sophisticated grouping and partitioning with custom downstream collectors</li>
 *   <li><b>Statistical Aggregation:</b> Comprehensive summary statistics for all numeric types including BigDecimal</li>
 *   <li><b>Multimap Support:</b> Collection of values per key with various collection types</li>
 *   <li><b>Bidirectional Maps:</b> BiMap collectors for reversible key-value associations</li>
 *   <li><b>Functional Composition:</b> Teeing and combining collectors for single-pass aggregation</li>
 *   <li><b>Performance Optimization:</b> Specialized collectors optimized for specific data types</li>
 *   <li><b>Null Handling:</b> Collector-specific behavior documented by each factory method</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b></p>
 * <ul>
 *   <li><b>Data Aggregation:</b> Collecting stream elements into various container types</li>
 *   <li><b>Grouping Operations:</b> Partitioning data by keys with downstream processing</li>
 *   <li><b>Statistical Analysis:</b> Computing summary statistics and numerical aggregations</li>
 *   <li><b>Data Transformation:</b> Converting streams to specialized collection types</li>
 *   <li><b>Performance Optimization:</b> Using primitive collections to avoid boxing overhead</li>
 *   <li><b>Immutable Collections:</b> Creating thread-safe immutable data structures</li>
 *   <li><b>Multi-valued Mappings:</b> Building maps with multiple values per key</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Primitive list collection (primitive storage in the result)
 * IntList numbers = Stream.of(1, 2, 3, 4, 5)
 *     .collect(Collectors.toIntList());
 *
 * // Immutable collection creation
 * ImmutableList<String> names = people.stream()
 *     .map(Person::getName)
 *     .collect(Collectors.toImmutableList());
 *
 * // BiMap for bidirectional lookups
 * BiMap<String, Integer> userIds = users.stream()
 *     .collect(Collectors.toBiMap(User::getName, User::getId));
 *
 * // Multimap grouping: all employees of each department
 * ListMultimap<Department, Employee> byDept = employees.stream()
 *     .collect(Collectors.toMultimap(Employee::getDepartment));
 *
 * // Advanced grouping with downstream processing
 * Map<Department, Double> avgSalaryByDept = employees.stream()
 *     .collect(Collectors.groupingBy(
 *         Employee::getDepartment,
 *         Collectors.averagingDouble(Employee::getSalary)));
 *
 * // Statistical summary collection
 * DoubleSummaryStatistics stats = values.stream()
 *     .collect(Collectors.summarizingDouble(Double::doubleValue));
 *
 * // Teeing: two downstream collectors fed in a single pass
 * Pair<Long, Double> countAndAvg = numbers.stream()
 *     .boxed()
 *     .collect(Collectors.teeing(
 *         Collectors.counting(),
 *         Collectors.averagingDouble(Number::doubleValue),
 *         Pair::of));
 * }</pre>
 *
 * <p><b>&#9888;&#65039; What "encounter order" means in this class.</b> Many collectors below are
 * documented as collecting "in encounter order". That describes <b>sequential</b> execution. On an
 * abacus parallel stream ({@link com.landawn.abacus.util.stream.Stream#parallel() Stream.parallel()})
 * encounter order is <b>not</b> preserved: elements are handed to worker threads one at a time and
 * results are emitted in completion order, so a collector's output is an unspecified permutation
 * &mdash; this differs from the JDK, whose parallel streams do preserve encounter order for ordered
 * sources. Where a collector's own text describes <i>how</i> partial results are combined (for example
 * "by appending the later segment to the earlier one"), that describes the combiner, not a guarantee
 * that the segments arrive in source order.
 *
 * <p>Two consequences worth calling out: the size-limited collectors
 * {@link #toList(int)} / {@link #toSet(int)} / {@link #toCollection(int, Supplier)} keep an arbitrary
 * <i>n</i> elements rather than the first <i>n</i> under parallel execution (use
 * {@link #first(int)} on a sequential stream when you need the first <i>n</i>); and
 * "first encountered wins" tie-breaks such as {@link #minAll(Comparator, int)} likewise hold only
 * sequentially. Collect from a sequential stream, or sort the result, when order matters.
 *
 * <p><b>Collector Categories:</b></p>
 * <ul>
 *   <li><b>Basic Collections:</b> {@code toList()}, {@code toSet()}, {@code toCollection()}</li>
 *   <li><b>Primitive Collections:</b> {@code toIntList()}, {@code toLongList()}, {@code toDoubleList()}, etc.</li>
 *   <li><b>Immutable Collections:</b> {@code toImmutableList()}, {@code toImmutableSet()}, {@code toImmutableMap()}</li>
 *   <li><b>Maps:</b> {@code toMap()}, {@code toLinkedHashMap()}, {@code toConcurrentMap()}, {@code toBiMap()}</li>
 *   <li><b>Multimaps:</b> {@code toMultimap()}, {@code flatMappingValueToMultimap()}, {@code flatMappingKeyToMultimap()}</li>
 *   <li><b>Grouping:</b> {@code groupingBy()}, {@code partitioningBy()}, {@code countingBy()}</li>
 *   <li><b>Aggregation:</b> {@code summingInt()}, {@code averagingDouble()}, {@code summarizing*()}</li>
 *   <li><b>Reduction:</b> {@code reducing()}, {@code maxBy()}, {@code minBy()}</li>
 *   <li><b>String Operations:</b> {@code joining()}, {@code commonPrefix()}, {@code commonSuffix()}</li>
 * </ul>
 *
 * <p><b>Primitive Collection Support:</b></p>
 * <ul>
 *   <li><b>Primitive Storage:</b> Results store primitive values directly; input wrapper values are unboxed</li>
 *   <li><b>Memory Efficiency:</b> Reduced memory footprint compared to wrapper collections</li>
 *   <li><b>Type Safety:</b> Compile-time type checking for primitive operations</li>
 *   <li><b>Available Types:</b> boolean, byte, char, short, int, long, float, double</li>
 * </ul>
 *
 * <p><b>Immutable Collection Benefits:</b></p>
 * <ul>
 *   <li><b>Thread Safety:</b> Immutable collections are inherently thread-safe</li>
 *   <li><b>Defensive Copying:</b> Prevents accidental modification of shared data</li>
 *   <li><b>API Clarity:</b> Clear intent that data should not be modified</li>
 *   <li><b>Performance:</b> Optimized implementations for read-only access patterns</li>
 * </ul>
 *
 * <p><b>Advanced Grouping Features:</b></p>
 * <ul>
 *   <li><b>Downstream Collectors:</b> Chain collectors for complex aggregations</li>
 *   <li><b>Custom Map Types:</b> Control ordering and concurrency with map suppliers</li>
 *   <li><b>Value Transformation:</b> Transform grouped values with downstream processing</li>
 *   <li><b>Concurrent Grouping:</b> Thread-safe grouping operations for parallel streams</li>
 * </ul>
 *
 * <p><b>BiMap Collector Features:</b></p>
 * <ul>
 *   <li><b>Bidirectional Lookup:</b> Efficient key-to-value and value-to-key operations</li>
 *   <li><b>Uniqueness Enforcement:</b> Ensures bijective relationship between keys and values</li>
 *   <li><b>Merge Functions:</b> Handle duplicate keys with custom merge logic</li>
 *   <li><b>No Forced Re-binding:</b> A value already bound to a different key is rejected with an
 *       {@code IllegalArgumentException}; it is never moved to the new key</li>
 * </ul>
 *
 * <p><b>Multimap Collector Options:</b></p>
 * <ul>
 *   <li><b>Collection Types:</b> Choose List, Set, or custom collections for values</li>
 *   <li><b>Flat Mapping:</b> Expand single elements into multiple key-value pairs</li>
 *   <li><b>Key/Value Extraction:</b> Flexible mapping from elements to keys and values</li>
 *   <li><b>Custom Implementations:</b> Support for different Multimap implementations</li>
 * </ul>
 *
 * <p><b>Statistical Collectors:</b></p>
 * <ul>
 *   <li><b>Primitive Statistics:</b> int, long, double with count, sum, min, max, average</li>
 *   <li><b>BigDecimal/BigInteger:</b> Arbitrary-precision sums and decimal averages</li>
 *   <li><b>Custom Numeric Types:</b> char, byte, short, float with specialized summary statistics</li>
 *   <li><b>Kahan Summation:</b> Improved accuracy for floating-point summation</li>
 * </ul>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li>Collection building: O(n) time where n is the number of elements</li>
 *   <li>Grouping operations: typically O(n) time and O(k) groups, plus downstream storage that may retain all n elements</li>
 *   <li>Map construction: O(n) average time, O(n²) worst case for hash-based maps</li>
 *   <li>Statistical aggregation: O(n) time with O(1) space for most operations</li>
 * </ul>
 *
 * <p><b>Thread Safety:</b></p>
 * <ul>
 *   <li><b>Collector Instances:</b> Returned collectors are reusable when their supplied functions,
 *       factories, and downstream collectors satisfy the {@link Collector} contract</li>
 *   <li><b>Concurrent Accumulation:</b> Only collectors declaring
 *       {@link Characteristics#CONCURRENT CONCURRENT} permit multiple threads to update one
 *       accumulation container; other parallel collectors rely on isolated partial containers</li>
 *   <li><b>Result Containers:</b> A result is thread-safe only when its documented result type or
 *       supplied factory provides that guarantee</li>
 *   <li><b>Parallel Streams:</b> Most collectors support parallel reduction; sequential-only
 *       collectors are identified in their method documentation</li>
 * </ul>
 *
 * <p><b>Error Handling:</b></p>
 * <ul>
 *   <li>Validates required parameters when collectors are created; exception types are documented per method</li>
 *   <li>Throws {@link IllegalStateException} for constraint violations (e.g., duplicate keys)</li>
 *   <li>Handles {@code null} elements according to the specific collector's documented behavior</li>
 *   <li>Provides clear error messages for debugging collection failures</li>
 * </ul>
 *
 * <p><b>Integration with Standard Collectors:</b></p>
 * <ul>
 *   <li>Fully compatible with {@code java.util.stream.Collectors}</li>
 *   <li>Can be used as downstream collectors in standard grouping operations</li>
 *   <li>Supports all {@link Collector.Characteristics} for optimization</li>
 *   <li>Works seamlessly with custom collectors and third-party libraries</li>
 * </ul>
 *
 * <p><b>Best Practices:</b></p>
 * <ul>
 *   <li>Use primitive-result collectors when collecting numeric values from object streams</li>
 *   <li>Choose immutable collectors for shared or cached data structures</li>
 *   <li>Consider concurrent collectors for parallel stream processing</li>
 *   <li>Use appropriate initial capacity hints for known data sizes</li>
 *   <li>Prefer specific collectors over generic ones for type safety and performance</li>
 * </ul>
 *
 * <p><b>Extension Points:</b></p>
 * <ul>
 *   <li><b>{@link MoreCollectors}:</b> Additional specialized collectors for advanced use cases</li>
 *   <li><b>Custom Suppliers:</b> Provide custom collection implementations via suppliers</li>
 *   <li><b>Merge Functions:</b> Define custom behavior for handling duplicate keys/values</li>
 *   <li><b>Downstream Collectors:</b> Chain collectors for complex data transformations</li>
 * </ul>
 *
 * <p><b>Memory Management:</b></p>
 * <ul>
 *   <li>Collectors optimize memory usage based on known collection characteristics</li>
 *   <li>Primitive collections reduce memory overhead compared to object collections</li>
 *   <li>Immutable collections may share internal structures for memory efficiency</li>
 *   <li>Consider bounded or batched processing when all results should not be retained in memory</li>
 * </ul>
 *
 * <p><b>Comparison with Standard Collectors:</b></p>
 * <ul>
 *   <li><b>Extended Types:</b> Support for primitive and immutable collections</li>
 *   <li><b>Enhanced Features:</b> BiMaps, Multimaps, and advanced statistical operations</li>
 *   <li><b>Specialized Implementations:</b> Purpose-built collectors for additional result types</li>
 *   <li><b>Null Handling:</b> Behavior is documented for each collector</li>
 * </ul>
 *
 * @see java.util.stream.Collector
 * @see java.util.stream.Collectors
 * @see MoreCollectors
 * @see Stream
 * @see ImmutableList
 * @see ImmutableSet
 * @see ImmutableMap
 * @see BiMap
 * @see Multimap
 * @see ListMultimap
 */
@SuppressWarnings("java:S1694")
public abstract sealed class Collectors permits Collectors.MoreCollectors { // NOSONAR

    static final Object NONE = ClassUtil.newNullSentinel(); //NOSONAR

    static final Characteristics[] CH_NOID = {};

    static final Characteristics[] CH_ID = { Characteristics.IDENTITY_FINISH };

    static final Characteristics[] CH_UNORDERED_NOID = { Characteristics.UNORDERED };

    static final Characteristics[] CH_UNORDERED_ID = { Characteristics.UNORDERED, Characteristics.IDENTITY_FINISH };

    static final Characteristics[] CH_CONCURRENT_NOID = { Characteristics.CONCURRENT, Characteristics.UNORDERED };

    static final Characteristics[] CH_CONCURRENT_ID = { Characteristics.CONCURRENT, Characteristics.UNORDERED, Characteristics.IDENTITY_FINISH };

    // deep review 2026-11-30 G07: every subset of Characteristics as one shared immutable set, indexed by the bit mask of the
    // ordinals of its members. create(..) hands these to the collectors it builds instead of having Collector.of allocate an
    // EnumSet and an unmodifiable wrapper for each collector (80 -> 32 bytes per collector). Keep this ahead of the static
    // state below: a static field built with create(..) must find it initialized.
    private static final Set<Characteristics>[] SHARED_CHARACTERISTICS = newSharedCharacteristics();

    private static final int IDENTITY_FINISH_MASK = 1 << Characteristics.IDENTITY_FINISH.ordinal();

    private static final Function<Object, Object> IDENTITY_FINISHER = a -> a;

    // ============================================================================================================

    private static final Function<List<Object>, ImmutableList<Object>> ImmutableList_Finisher = c -> c.isEmpty() ? ImmutableList.empty()
            : ImmutableList.wrap(c);

    private static final Function<Set<Object>, ImmutableSet<Object>> ImmutableSet_Finisher = c -> c.isEmpty() ? ImmutableSet.empty() : ImmutableSet.wrap(c);

    private static final Function<Map<Object, Object>, ImmutableMap<Object, Object>> ImmutableMap_Finisher = m -> m.isEmpty() ? ImmutableMap.empty()
            : ImmutableMap.wrap(m);

    private static final BiConsumer<Multiset<Object>, Object> Multiset_Accumulator = Multiset::add;

    private static final BinaryOperator<Multiset<Object>> Multiset_Combiner = (a, b) -> {
        a.addAll(b);
        return a;
    };

    private static final BiConsumer<BooleanList, Boolean> BooleanList_Accumulator = BooleanList::add;

    private static final BinaryOperator<BooleanList> BooleanList_Combiner = (a, b) -> {
        a.addAll(b);
        return a;
    };

    @SuppressWarnings("deprecation")
    private static final Function<BooleanList, boolean[]> BooleanArray_Finisher = t -> t.trimToSize().internalArray();

    private static final BiConsumer<CharList, Character> CharList_Accumulator = CharList::add;

    private static final BinaryOperator<CharList> CharList_Combiner = (a, b) -> {
        a.addAll(b);
        return a;
    };

    @SuppressWarnings("deprecation")
    private static final Function<CharList, char[]> CharArray_Finisher = t -> t.trimToSize().internalArray();

    private static final BiConsumer<ByteList, Byte> ByteList_Accumulator = ByteList::add;

    private static final BinaryOperator<ByteList> ByteList_Combiner = (a, b) -> {
        a.addAll(b);
        return a;
    };

    @SuppressWarnings("deprecation")
    private static final Function<ByteList, byte[]> ByteArray_Finisher = t -> t.trimToSize().internalArray();

    private static final BiConsumer<ShortList, Short> ShortList_Accumulator = ShortList::add;

    private static final BinaryOperator<ShortList> ShortList_Combiner = (a, b) -> {
        a.addAll(b);
        return a;
    };

    @SuppressWarnings("deprecation")
    private static final Function<ShortList, short[]> ShortArray_Finisher = t -> t.trimToSize().internalArray();

    private static final BiConsumer<IntList, Integer> IntList_Accumulator = IntList::add;

    private static final BinaryOperator<IntList> IntList_Combiner = (a, b) -> {
        a.addAll(b);
        return a;
    };

    @SuppressWarnings("deprecation")
    private static final Function<IntList, int[]> IntArray_Finisher = t -> t.trimToSize().internalArray();

    private static final BiConsumer<LongList, Long> LongList_Accumulator = LongList::add;

    private static final BinaryOperator<LongList> LongList_Combiner = (a, b) -> {
        a.addAll(b);
        return a;
    };

    @SuppressWarnings("deprecation")
    private static final Function<LongList, long[]> LongArray_Finisher = t -> t.trimToSize().internalArray();

    private static final BiConsumer<FloatList, Float> FloatList_Accumulator = FloatList::add;

    private static final BinaryOperator<FloatList> FloatList_Combiner = (a, b) -> {
        a.addAll(b);
        return a;
    };

    @SuppressWarnings("deprecation")
    private static final Function<FloatList, float[]> FloatArray_Finisher = t -> t.trimToSize().internalArray();

    private static final BiConsumer<DoubleList, Double> DoubleList_Accumulator = DoubleList::add;

    private static final BinaryOperator<DoubleList> DoubleList_Combiner = (a, b) -> {
        a.addAll(b);
        return a;
    };

    @SuppressWarnings("deprecation")
    private static final Function<DoubleList, double[]> DoubleArray_Finisher = t -> t.trimToSize().internalArray();

    private static final BiConsumer<Joiner, Object> Joiner_Accumulator = Joiner::append;

    private static final BinaryOperator<Joiner> Joiner_Combiner = Joiner::merge;

    private static final Function<Joiner, String> Joiner_Finisher = Joiner::toString;

    private static final Supplier<int[]> SummingInt_Supplier = () -> new int[1];
    private static final Supplier<int[]> SummingInt_Supplier_2 = () -> new int[2];
    private static final Supplier<int[]> SummingInt_Supplier_3 = () -> new int[3];

    private static final Supplier<long[]> SummingIntToLong_Supplier = () -> new long[1];
    private static final Supplier<long[]> SummingIntToLong_Supplier_2 = () -> new long[2];
    private static final Supplier<long[]> SummingIntToLong_Supplier_3 = () -> new long[3];

    private static final BinaryOperator<int[]> SummingInt_Combiner = (a, b) -> {
        a[0] += b[0];
        return a;
    };

    private static final BinaryOperator<int[]> SummingInt_Combiner_2 = (a, b) -> {
        a[0] += b[0];
        a[1] += b[1];
        return a;
    };

    private static final BinaryOperator<int[]> SummingInt_Combiner_3 = (a, b) -> {
        a[0] += b[0];
        a[1] += b[1];
        a[2] += b[2];
        return a;
    };

    private static final BinaryOperator<long[]> SummingIntToLong_Combiner = (a, b) -> {
        a[0] += b[0];
        return a;
    };

    private static final BinaryOperator<long[]> SummingIntToLong_Combiner_2 = (a, b) -> {
        a[0] += b[0];
        a[1] += b[1];
        return a;
    };

    private static final BinaryOperator<long[]> SummingIntToLong_Combiner_3 = (a, b) -> {
        a[0] += b[0];
        a[1] += b[1];
        a[2] += b[2];
        return a;
    };

    private static final Function<int[], Integer> SummingInt_Finisher = a -> a[0];
    private static final Function<int[], Tuple2<Integer, Integer>> SummingInt_Finisher_2 = a -> Tuple.of(a[0], a[1]);
    private static final Function<int[], Tuple3<Integer, Integer, Integer>> SummingInt_Finisher_3 = a -> Tuple.of(a[0], a[1], a[2]);

    private static final Function<long[], Long> SummingIntToLong_Finisher = a -> a[0];
    private static final Function<long[], Tuple2<Long, Long>> SummingIntToLong_Finisher_2 = a -> Tuple.of(a[0], a[1]);
    private static final Function<long[], Tuple3<Long, Long, Long>> SummingIntToLong_Finisher_3 = a -> Tuple.of(a[0], a[1], a[2]);

    private static final Supplier<long[]> SummingLong_Supplier = () -> new long[1];
    private static final Supplier<long[]> SummingLong_Supplier_2 = () -> new long[2];
    private static final Supplier<long[]> SummingLong_Supplier_3 = () -> new long[3];

    private static final BinaryOperator<long[]> SummingLong_Combiner = (a, b) -> {
        a[0] += b[0];
        return a;
    };

    private static final BinaryOperator<long[]> SummingLong_Combiner_2 = (a, b) -> {
        a[0] += b[0];
        a[1] += b[1];
        return a;
    };

    private static final BinaryOperator<long[]> SummingLong_Combiner_3 = (a, b) -> {
        a[0] += b[0];
        a[1] += b[1];
        a[2] += b[2];
        return a;
    };

    private static final Function<long[], Long> SummingLong_Finisher = a -> a[0];
    private static final Function<long[], Tuple2<Long, Long>> SummingLong_Finisher_2 = a -> Tuple.of(a[0], a[1]);
    private static final Function<long[], Tuple3<Long, Long, Long>> SummingLong_Finisher_3 = a -> Tuple.of(a[0], a[1], a[2]);

    private static final Supplier<KahanSummation> SummingDouble_Supplier = KahanSummation::new;
    private static final Supplier<KahanSummation[]> SummingDouble_Supplier_2 = () -> new KahanSummation[] { new KahanSummation(), new KahanSummation() };
    private static final Supplier<KahanSummation[]> SummingDouble_Supplier_3 = () -> new KahanSummation[] { new KahanSummation(), new KahanSummation(),
            new KahanSummation() };

    private static final BinaryOperator<KahanSummation> SummingDouble_Combiner = (a, b) -> {
        a.combine(b);
        return a;
    };

    private static final BinaryOperator<KahanSummation[]> SummingDouble_Combiner_2 = (a, b) -> {
        a[0].combine(b[0]);
        a[1].combine(b[1]);
        return a;
    };

    private static final BinaryOperator<KahanSummation[]> SummingDouble_Combiner_3 = (a, b) -> {
        a[0].combine(b[0]);
        a[1].combine(b[1]);
        a[2].combine(b[2]);
        return a;
    };

    private static final Function<KahanSummation, Double> SummingDouble_Finisher = KahanSummation::sum;
    private static final Function<KahanSummation[], Tuple2<Double, Double>> SummingDouble_Finisher_2 = a -> Tuple.of(a[0].sum(), a[1].sum());
    private static final Function<KahanSummation[], Tuple3<Double, Double, Double>> SummingDouble_Finisher_3 = a -> Tuple.of(a[0].sum(), a[1].sum(),
            a[2].sum());

    private static final Supplier<BigInteger[]> SummingBigInteger_Supplier = () -> new BigInteger[] { BigInteger.ZERO };
    private static final Supplier<BigInteger[]> SummingBigInteger_Supplier_2 = () -> new BigInteger[] { BigInteger.ZERO, BigInteger.ZERO };
    private static final Supplier<BigInteger[]> SummingBigInteger_Supplier_3 = () -> new BigInteger[] { BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO };

    private static final BinaryOperator<BigInteger[]> SummingBigInteger_Combiner = (a, b) -> {
        a[0] = a[0].add(b[0]);
        return a;
    };

    private static final BinaryOperator<BigInteger[]> SummingBigInteger_Combiner_2 = (a, b) -> {
        a[0] = a[0].add(b[0]);
        a[1] = a[1].add(b[1]);
        return a;
    };

    private static final BinaryOperator<BigInteger[]> SummingBigInteger_Combiner_3 = (a, b) -> {
        a[0] = a[0].add(b[0]);
        a[1] = a[1].add(b[1]);
        a[2] = a[2].add(b[2]);
        return a;
    };

    private static final Function<BigInteger[], BigInteger> SummingBigInteger_Finisher = a -> a[0];
    private static final Function<BigInteger[], Tuple2<BigInteger, BigInteger>> SummingBigInteger_Finisher_2 = a -> Tuple.of(a[0], a[1]);
    private static final Function<BigInteger[], Tuple3<BigInteger, BigInteger, BigInteger>> SummingBigInteger_Finisher_3 = a -> Tuple.of(a[0], a[1], a[2]);

    private static final Supplier<BigDecimal[]> SummingBigDecimal_Supplier = () -> new BigDecimal[] { BigDecimal.ZERO };
    private static final Supplier<BigDecimal[]> SummingBigDecimal_Supplier_2 = () -> new BigDecimal[] { BigDecimal.ZERO, BigDecimal.ZERO };
    private static final Supplier<BigDecimal[]> SummingBigDecimal_Supplier_3 = () -> new BigDecimal[] { BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO };

    private static final BinaryOperator<BigDecimal[]> SummingBigDecimal_Combiner = (a, b) -> {
        a[0] = a[0].add(b[0]);
        return a;
    };

    private static final BinaryOperator<BigDecimal[]> SummingBigDecimal_Combiner_2 = (a, b) -> {
        a[0] = a[0].add(b[0]);
        a[1] = a[1].add(b[1]);
        return a;
    };

    private static final BinaryOperator<BigDecimal[]> SummingBigDecimal_Combiner_3 = (a, b) -> {
        a[0] = a[0].add(b[0]);
        a[1] = a[1].add(b[1]);
        a[2] = a[2].add(b[2]);
        return a;
    };

    private static final Function<BigDecimal[], BigDecimal> SummingBigDecimal_Finisher = a -> a[0];
    private static final Function<BigDecimal[], Tuple2<BigDecimal, BigDecimal>> SummingBigDecimal_Finisher_2 = a -> Tuple.of(a[0], a[1]);
    private static final Function<BigDecimal[], Tuple3<BigDecimal, BigDecimal, BigDecimal>> SummingBigDecimal_Finisher_3 = a -> Tuple.of(a[0], a[1], a[2]);

    private static final Supplier<long[]> AveragingInt_Supplier = () -> new long[2];
    private static final Supplier<long[]> AveragingInt_Supplier_2 = () -> new long[3]; // sums at [0..1], shared count at [2]
    private static final Supplier<long[]> AveragingInt_Supplier_3 = () -> new long[4]; // sums at [0..2], shared count at [3]

    private static final BinaryOperator<long[]> AveragingInt_Combiner = (a, b) -> {
        a[0] += b[0];
        a[1] += b[1];
        return a;
    };

    private static final BinaryOperator<long[]> AveragingInt_Combiner_2 = (a, b) -> {
        a[0] += b[0];
        a[1] += b[1];
        a[2] += b[2];
        return a;
    };

    private static final BinaryOperator<long[]> AveragingInt_Combiner_3 = (a, b) -> {
        a[0] += b[0];
        a[1] += b[1];
        a[2] += b[2];
        a[3] += b[3];
        return a;
    };

    private static final Function<long[], OptionalDouble> AveragingInt_Finisher_op = a -> {
        if (a[1] == 0) {
            return OptionalDouble.empty();
        } else {
            return OptionalDouble.of(((double) a[0]) / a[1]);
        }
    };

    private static final Function<long[], Double> AveragingInt_Finisher_orElseThrow = a -> {
        if (a[1] == 0) {
            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
        }

        return ((double) a[0]) / a[1];
    };

    private static final Function<long[], Tuple2<Double, Double>> AveragingInt_Finisher_2 = a -> Tuple.of(a[2] == 0 ? 0.0d : ((double) a[0]) / a[2],
            a[2] == 0 ? 0.0d : ((double) a[1]) / a[2]);

    private static final Function<long[], Tuple3<Double, Double, Double>> AveragingInt_Finisher_3 = a -> Tuple.of(a[3] == 0 ? 0.0d : ((double) a[0]) / a[3],
            a[3] == 0 ? 0.0d : ((double) a[1]) / a[3], a[3] == 0 ? 0.0d : ((double) a[2]) / a[3]);

    private static final Supplier<long[]> AveragingLong_Supplier = () -> new long[2];
    private static final Supplier<long[]> AveragingLong_Supplier_2 = () -> new long[3]; // sums at [0..1], shared count at [2]
    private static final Supplier<long[]> AveragingLong_Supplier_3 = () -> new long[4]; // sums at [0..2], shared count at [3]

    private static final BinaryOperator<long[]> AveragingLong_Combiner = (a, b) -> {
        a[0] += b[0];
        a[1] += b[1];
        return a;
    };

    private static final BinaryOperator<long[]> AveragingLong_Combiner_2 = (a, b) -> {
        a[0] += b[0];
        a[1] += b[1];
        a[2] += b[2];
        return a;
    };

    private static final BinaryOperator<long[]> AveragingLong_Combiner_3 = (a, b) -> {
        a[0] += b[0];
        a[1] += b[1];
        a[2] += b[2];
        a[3] += b[3];
        return a;
    };

    private static final Function<long[], OptionalDouble> AveragingLong_Finisher_op = a -> {
        if (a[1] == 0) {
            return OptionalDouble.empty();
        } else {
            return OptionalDouble.of(((double) a[0]) / a[1]);
        }
    };

    private static final Function<long[], Double> AveragingLong_Finisher_orElseThrow = a -> {
        if (a[1] == 0) {
            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
        }

        return ((double) a[0]) / a[1];
    };

    private static final Function<long[], Tuple2<Double, Double>> AveragingLong_Finisher_2 = a -> Tuple.of(a[2] == 0 ? 0.0d : ((double) a[0]) / a[2],
            a[2] == 0 ? 0.0d : ((double) a[1]) / a[2]);

    private static final Function<long[], Tuple3<Double, Double, Double>> AveragingLong_Finisher_3 = a -> Tuple.of(a[3] == 0 ? 0.0d : ((double) a[0]) / a[3],
            a[3] == 0 ? 0.0d : ((double) a[1]) / a[3], a[3] == 0 ? 0.0d : ((double) a[2]) / a[3]);

    private static final Supplier<KahanSummation> AveragingDouble_Supplier = KahanSummation::new;
    private static final Supplier<KahanSummation[]> AveragingDouble_Supplier_2 = () -> new KahanSummation[] { new KahanSummation(), new KahanSummation() };
    private static final Supplier<KahanSummation[]> AveragingDouble_Supplier_3 = () -> new KahanSummation[] { new KahanSummation(), new KahanSummation(),
            new KahanSummation() };

    private static final BinaryOperator<KahanSummation> AveragingDouble_Combiner = (a, b) -> {
        a.combine(b);
        return a;
    };

    private static final BinaryOperator<KahanSummation[]> AveragingDouble_Combiner_2 = (a, b) -> {
        a[0].combine(b[0]);
        a[1].combine(b[1]);
        return a;
    };

    private static final BinaryOperator<KahanSummation[]> AveragingDouble_Combiner_3 = (a, b) -> {
        a[0].combine(b[0]);
        a[1].combine(b[1]);
        a[2].combine(b[2]);
        return a;
    };

    private static final Function<KahanSummation, Double> AveragingDouble_Finisher = a -> a.average().orElseZero();

    private static final Function<KahanSummation, OptionalDouble> AveragingDouble_Finisher_op = KahanSummation::average;

    private static final Function<KahanSummation, Double> AveragingDouble_Finisher_orElseThrow = a -> {
        if (a.count() == 0) {
            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
        }

        return a.average().get();
    };

    // average() is empty exactly when count() == 0.
    private static final Function<KahanSummation[], Tuple2<Double, Double>> AveragingDouble_Finisher_2 = a -> Tuple.of(a[0].average().orElseZero(),
            a[1].average().orElseZero());

    private static final Function<KahanSummation[], Tuple3<Double, Double, Double>> AveragingDouble_Finisher_3 = a -> Tuple.of(a[0].average().orElseZero(),
            a[1].average().orElseZero(), a[2].average().orElseZero());

    private static final Supplier<BigIntegerAverageHolder> AveragingBigInteger_Supplier = BigIntegerAverageHolder::new;

    private static final Supplier<BigIntegerAverageHolder2> AveragingBigInteger_Supplier_2 = BigIntegerAverageHolder2::new;

    private static final Supplier<BigIntegerAverageHolder3> AveragingBigInteger_Supplier_3 = BigIntegerAverageHolder3::new;

    private static final BinaryOperator<BigIntegerAverageHolder> AveragingBigInteger_Combiner = (a, b) -> {
        a.sum = a.sum.add(b.sum);
        a.count += b.count;
        return a;
    };

    private static final BinaryOperator<BigIntegerAverageHolder2> AveragingBigInteger_Combiner_2 = (a, b) -> {
        a.sum1 = a.sum1.add(b.sum1);
        a.sum2 = a.sum2.add(b.sum2);
        a.count += b.count;
        return a;
    };

    private static final BinaryOperator<BigIntegerAverageHolder3> AveragingBigInteger_Combiner_3 = (a, b) -> {
        a.sum1 = a.sum1.add(b.sum1);
        a.sum2 = a.sum2.add(b.sum2);
        a.sum3 = a.sum3.add(b.sum3);
        a.count += b.count;
        return a;
    };

    private static final Function<BigIntegerAverageHolder, BigDecimal> AveragingBigInteger_Finisher = a -> a.count == 0 ? BigDecimal.ZERO
            : new BigDecimal(a.sum).divide(BigDecimal.valueOf(a.count), MathContext.DECIMAL128);

    private static final Function<BigIntegerAverageHolder, Optional<BigDecimal>> AveragingBigInteger_Finisher_op = a -> a.count == 0 ? Optional.empty()
            : Optional.of(new BigDecimal(a.sum).divide(BigDecimal.valueOf(a.count), MathContext.DECIMAL128));

    private static final Function<BigIntegerAverageHolder, BigDecimal> AveragingBigInteger_Finisher_orElseThrow = a -> {
        if (a.count == 0) {
            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
        }

        return new BigDecimal(a.sum).divide(BigDecimal.valueOf(a.count), MathContext.DECIMAL128);
    };

    private static final Function<BigIntegerAverageHolder2, Tuple2<BigDecimal, BigDecimal>> AveragingBigInteger_Finisher_2 = a -> {
        final long count = a.count;

        if (count == 0) {
            return Tuple.of(BigDecimal.ZERO, BigDecimal.ZERO);
        }

        final BigDecimal divisor = BigDecimal.valueOf(count);
        return Tuple.of(new BigDecimal(a.sum1).divide(divisor, MathContext.DECIMAL128), new BigDecimal(a.sum2).divide(divisor, MathContext.DECIMAL128));
    };

    private static final Function<BigIntegerAverageHolder3, Tuple3<BigDecimal, BigDecimal, BigDecimal>> AveragingBigInteger_Finisher_3 = a -> {
        final long count = a.count;

        if (count == 0) {
            return Tuple.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }

        final BigDecimal divisor = BigDecimal.valueOf(count);
        return Tuple.of(new BigDecimal(a.sum1).divide(divisor, MathContext.DECIMAL128), new BigDecimal(a.sum2).divide(divisor, MathContext.DECIMAL128),
                new BigDecimal(a.sum3).divide(divisor, MathContext.DECIMAL128));
    };

    private static final Supplier<BigDecimalAverageHolder> AveragingBigDecimal_Supplier = BigDecimalAverageHolder::new;

    private static final Supplier<BigDecimalAverageHolder2> AveragingBigDecimal_Supplier_2 = BigDecimalAverageHolder2::new;

    private static final Supplier<BigDecimalAverageHolder3> AveragingBigDecimal_Supplier_3 = BigDecimalAverageHolder3::new;

    private static final BinaryOperator<BigDecimalAverageHolder> AveragingBigDecimal_Combiner = (a, b) -> {
        a.sum = a.sum.add(b.sum);
        a.count += b.count;
        return a;
    };

    private static final BinaryOperator<BigDecimalAverageHolder2> AveragingBigDecimal_Combiner_2 = (a, b) -> {
        a.sum1 = a.sum1.add(b.sum1);
        a.sum2 = a.sum2.add(b.sum2);
        a.count += b.count;
        return a;
    };

    private static final BinaryOperator<BigDecimalAverageHolder3> AveragingBigDecimal_Combiner_3 = (a, b) -> {
        a.sum1 = a.sum1.add(b.sum1);
        a.sum2 = a.sum2.add(b.sum2);
        a.sum3 = a.sum3.add(b.sum3);
        a.count += b.count;
        return a;
    };

    private static final Function<BigDecimalAverageHolder, BigDecimal> AveragingBigDecimal_Finisher = a -> a.count == 0 ? BigDecimal.ZERO
            : a.sum.divide(BigDecimal.valueOf(a.count), MathContext.DECIMAL128);

    private static final Function<BigDecimalAverageHolder, Optional<BigDecimal>> AveragingBigDecimal_Finisher_op = a -> a.count == 0 ? Optional.empty()
            : Optional.of(a.sum.divide(BigDecimal.valueOf(a.count), MathContext.DECIMAL128));

    private static final Function<BigDecimalAverageHolder, BigDecimal> AveragingBigDecimal_Finisher_orElseThrow = a -> {
        if (a.count == 0) {
            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
        }

        return a.sum.divide(BigDecimal.valueOf(a.count), MathContext.DECIMAL128);
    };

    private static final Function<BigDecimalAverageHolder2, Tuple2<BigDecimal, BigDecimal>> AveragingBigDecimal_Finisher_2 = a -> {
        final long count = a.count;

        if (count == 0) {
            return Tuple.of(BigDecimal.ZERO, BigDecimal.ZERO);
        }

        final BigDecimal divisor = BigDecimal.valueOf(count);
        return Tuple.of(a.sum1.divide(divisor, MathContext.DECIMAL128), a.sum2.divide(divisor, MathContext.DECIMAL128));
    };

    private static final Function<BigDecimalAverageHolder3, Tuple3<BigDecimal, BigDecimal, BigDecimal>> AveragingBigDecimal_Finisher_3 = a -> {
        final long count = a.count;

        if (count == 0) {
            return Tuple.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }

        final BigDecimal divisor = BigDecimal.valueOf(count);
        return Tuple.of(a.sum1.divide(divisor, MathContext.DECIMAL128), a.sum2.divide(divisor, MathContext.DECIMAL128),
                a.sum3.divide(divisor, MathContext.DECIMAL128));
    };

    private static final Supplier<CharSummaryStatistics> SummarizingChar_Supplier = CharSummaryStatistics::new;

    private static final BinaryOperator<CharSummaryStatistics> SummarizingChar_Combiner = (a, b) -> {
        a.combine(b);
        return a;
    };

    private static final Supplier<ByteSummaryStatistics> SummarizingByte_Supplier = ByteSummaryStatistics::new;

    private static final BinaryOperator<ByteSummaryStatistics> SummarizingByte_Combiner = (a, b) -> {
        a.combine(b);
        return a;
    };

    private static final Supplier<ShortSummaryStatistics> SummarizingShort_Supplier = ShortSummaryStatistics::new;

    private static final BinaryOperator<ShortSummaryStatistics> SummarizingShort_Combiner = (a, b) -> {
        a.combine(b);
        return a;
    };

    private static final Supplier<IntSummaryStatistics> SummarizingInt_Supplier = IntSummaryStatistics::new;

    private static final BinaryOperator<IntSummaryStatistics> SummarizingInt_Combiner = (a, b) -> {
        a.combine(b);
        return a;
    };

    private static final Supplier<LongSummaryStatistics> SummarizingLong_Supplier = LongSummaryStatistics::new;

    private static final BinaryOperator<LongSummaryStatistics> SummarizingLong_Combiner = (a, b) -> {
        a.combine(b);
        return a;
    };

    private static final Supplier<FloatSummaryStatistics> SummarizingFloat_Supplier = FloatSummaryStatistics::new;

    private static final BinaryOperator<FloatSummaryStatistics> SummarizingFloat_Combiner = (a, b) -> {
        a.combine(b);
        return a;
    };

    private static final Supplier<DoubleSummaryStatistics> SummarizingDouble_Supplier = DoubleSummaryStatistics::new;

    private static final BinaryOperator<DoubleSummaryStatistics> SummarizingDouble_Combiner = (a, b) -> {
        a.combine(b);
        return a;
    };

    private static final Supplier<BigIntegerSummaryStatistics> SummarizingBigInteger_Supplier = BigIntegerSummaryStatistics::new;

    private static final BinaryOperator<BigIntegerSummaryStatistics> SummarizingBigInteger_Combiner = (a, b) -> {
        a.combine(b);
        return a;
    };

    private static final Supplier<BigDecimalSummaryStatistics> SummarizingBigDecimal_Supplier = BigDecimalSummaryStatistics::new;

    private static final BinaryOperator<BigDecimalSummaryStatistics> SummarizingBigDecimal_Combiner = (a, b) -> {
        a.combine(b);
        return a;
    };

    private static final BiConsumer<OptHolder<Object>, Object> Reducing_Accumulator = OptHolder::accept;

    private static final BinaryOperator<OptHolder<Object>> Reducing_Combiner = (a, b) -> {
        if (b.present) {
            a.accept(b.value);
        }

        return a;
    };

    private static final Function<OptHolder<Object>, Optional<Object>> Reducing_Finisher = a -> a.present ? Optional.of(a.value)
            : (Optional<Object>) Optional.empty();

    private static final BiConsumer<MappingOptHolder<Object, Object>, Object> Reducing_Accumulator_2 = MappingOptHolder::accept;

    private static final BinaryOperator<MappingOptHolder<Object, Object>> Reducing_Combiner_2 = (a, b) -> {
        if (b.present) {
            if (a.present) {
                a.value = a.op.apply(a.value, b.value);
            } else {
                a.value = b.value;
                a.present = true;
            }
        }

        return a;
    };

    private static final Function<MappingOptHolder<Object, Object>, Optional<Object>> Reducing_Finisher_2 = a -> a.present ? Optional.of(a.value)
            : (Optional<Object>) Optional.empty();

    // ============================================================================================================

    Collectors() {
    }

    @SuppressWarnings("unchecked")
    private static Set<Characteristics>[] newSharedCharacteristics() {
        final Characteristics[] values = Characteristics.values();
        final Set<Characteristics>[] sets = new Set[1 << values.length];

        for (int mask = 0; mask < sets.length; mask++) {
            final EnumSet<Characteristics> set = EnumSet.noneOf(Characteristics.class);

            for (final Characteristics value : values) {
                if ((mask & (1 << value.ordinal())) != 0) {
                    set.add(value);
                }
            }

            // The kinds of set Collector.of builds: the empty set, or an unmodifiable view of an EnumSet.
            sets[mask] = set.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(set);
        }

        return sets;
    }

    /**
     * Returns the shared immutable set holding the specified {@code characteristics} plus the members of
     * {@code impliedMask} ({@link #IDENTITY_FINISH_MASK} for a collector without a finisher, otherwise {@code 0}).
     *
     * @throws IllegalArgumentException if {@code characteristics} or any of its elements is {@code null}.
     */
    private static Set<Characteristics> sharedCharacteristics(final Characteristics[] characteristics, final int impliedMask) throws IllegalArgumentException {
        checkCharacteristics(characteristics);

        int mask = impliedMask;

        for (final Characteristics characteristic : characteristics) {
            mask |= 1 << characteristic.ordinal();
        }

        return SHARED_CHARACTERISTICS[mask];
    }

    /**
     * Returns the shared immutable set holding the elements of the specified {@code characteristics} collection plus the
     * members of {@code impliedMask} ({@link #IDENTITY_FINISH_MASK} for a collector without a finisher, otherwise {@code 0}).
     *
     * <p>A {@code null} element is rejected with an {@link IllegalArgumentException} naming its position in iteration
     * order, as {@link #checkCharacteristics(Characteristics[])} does for an array.
     *
     * @param characteristics the characteristics to convert; may be {@code null} or empty
     * @throws IllegalArgumentException if {@code characteristics} contains a {@code null} element
     */
    private static Set<Characteristics> sharedCharacteristics(final Collection<Characteristics> characteristics, final int impliedMask)
            throws IllegalArgumentException {
        int mask = impliedMask;

        if (N.notEmpty(characteristics)) {
            int i = 0;

            for (final Characteristics characteristic : characteristics) {
                if (characteristic == null) {
                    // Runs for every collector construction: build the indexed message only for a failing element.
                    N.checkArgNotNull(characteristic, "characteristics[" + i + "]");
                }

                mask |= 1 << characteristic.ordinal();
                i++;
            }
        }

        return SHARED_CHARACTERISTICS[mask];
    }

    /**
     * @throws IllegalArgumentException if {@code characteristics} or any of its elements is {@code null}.
     */
    private static void checkCharacteristics(final Characteristics[] characteristics) throws IllegalArgumentException {
        N.checkArgNotNull(characteristics, cs.characteristics);

        for (int i = 0, len = characteristics.length; i < len; i++) {
            if (characteristics[i] == null) {
                // Runs for every collector construction: build the indexed message only for a failing element.
                N.checkArgNotNull(characteristics[i], "characteristics[" + i + "]");
            }
        }
    }

    /**
     * The collector every {@code create(..)} overload returns: the components as given and one of the
     * {@link #SHARED_CHARACTERISTICS} sets. A record like the collector {@code Collector.of} returns, so two collectors
     * with the same components are still {@code equals}.
     */
    private record CollectorImpl<T, A, R>(Supplier<A> supplier, BiConsumer<A, T> accumulator, BinaryOperator<A> combiner, Function<A, R> finisher,
            Set<Characteristics> characteristics) implements Collector<T, A, R> {
    }

    private static Set<Characteristics> characteristicsOrEmpty(final Collector<?, ?, ?> collector) {
        final Set<Characteristics> characteristics = collector.characteristics();

        return characteristics == null ? Collections.emptySet() : characteristics;
    }

    private static <A, R> Function<A, R> downstreamFinisher(final Collector<?, A, R> collector) {
        return downstreamFinisher(collector, StreamBase.isIdentityFinish(collector));
    }

    private static <A, R> Function<A, R> downstreamFinisher(final Collector<?, A, R> collector, final Set<Characteristics> characteristics) {
        return downstreamFinisher(collector, characteristics.contains(Characteristics.IDENTITY_FINISH));
    }

    @SuppressWarnings("unchecked")
    private static <A, R> Function<A, R> downstreamFinisher(final Collector<?, A, R> collector, final boolean isIdentityFinish) {
        if (isIdentityFinish) {
            return a -> (R) a;
        }

        // A non-identity collector whose finisher() returns null keeps the r156 outcome of each caller: a composing collector
        // that passes it to create(...) (filtering, mapping, flatMapping, flatmapping) rejects it at construction with
        // IllegalArgumentException, and one that applies it while finishing fails there with NullPointerException.
        return collector.finisher();
    }

    private static <R> Supplier<R> nonNullFactory(final Supplier<? extends R> factory, final String message) {
        return () -> N.requireNonNull(factory.get(), message);
    }

    private static void checkDownstreamComponents(final Supplier<?> supplier, final BiConsumer<?, ?> accumulator, final BinaryOperator<?> combiner)
            throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);
        N.checkArgNotNull(accumulator, cs.accumulator);
        N.checkArgNotNull(combiner, cs.combiner);
    }

    /**
     * Returns a collector that keeps {@code downstream}'s supplier, combiner, finisher and characteristics but accumulates
     * with {@code accumulator}: the common tail of {@code filtering}, {@code mapping}, {@code flatMapping} and
     * {@code flatmapping}. An {@code IDENTITY_FINISH} downstream's {@code finisher()} is never called.
     */
    @SuppressWarnings("unchecked")
    private static <T, A, R> Collector<T, ?, R> withAccumulator(final Collector<?, A, R> downstream, final BiConsumer<A, T> accumulator) {
        N.checkArgNotNull(downstream.accumulator(), cs.accumulator);

        final Set<Characteristics> characteristics = characteristicsOrEmpty(downstream);

        if (characteristics.contains(Characteristics.IDENTITY_FINISH)) {
            return (Collector<T, ?, R>) create(downstream.supplier(), accumulator, downstream.combiner(), characteristics);
        }

        return create(downstream.supplier(), accumulator, downstream.combiner(), downstreamFinisher(downstream, characteristics), characteristics);
    }

    /**
     * Creates a new {@code Collector} with the specified supplier, accumulator, and combiner.
     *
     * <p>This is a factory method for creating custom collectors. The type parameter indicates
     * that the intermediate accumulation type is the same as the final result type.</p>
     *
     * <p>As with {@link Collector#of(Supplier, BiConsumer, BinaryOperator, Characteristics...)}, the returned
     * collector always has the {@link Characteristics#IDENTITY_FINISH IDENTITY_FINISH} characteristic, whether or
     * not {@code characteristics} lists it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a custom collector that concatenates strings
     * Collector<String, StringBuilder, StringBuilder> collector = Collectors.create(
     *     StringBuilder::new,
     *     (sb, s) -> sb.append(s).append(","),
     *     (sb1, sb2) -> sb1.append(sb2)
     * );
     * }</pre>
     *
     * @param <T> the type of input elements to the collector
     * @param <R> the type of the mutable result container and the final result
     * @param supplier the supplier function that provides a new mutable result container
     * @param accumulator the accumulator function that folds a value into a mutable result container
     * @param combiner the combiner function that merges two result containers
     * @param characteristics optional characteristics of the collector
     * @return a new {@code Collector} with the specified supplier, accumulator, and combiner
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, {@code combiner}, or
     *         {@code characteristics} is {@code null}, or if {@code characteristics} contains a {@code null} element
     * @see Collector#of(Supplier, BiConsumer, BinaryOperator, Characteristics...)
     */
    @SafeVarargs
    public static <T, R> Collector<T, R, R> create(final Supplier<? extends R> supplier, final BiConsumer<? super R, ? super T> accumulator,
            final BinaryOperator<R> combiner, final Characteristics... characteristics) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);
        N.checkArgNotNull(accumulator, cs.accumulator);
        N.checkArgNotNull(combiner, cs.combiner);

        return new CollectorImpl<>((Supplier<R>) supplier, (BiConsumer<R, T>) accumulator, combiner, (Function<R, R>) IDENTITY_FINISHER,
                sharedCharacteristics(characteristics, IDENTITY_FINISH_MASK));
    }

    /**
     * Creates a new {@code Collector} with the specified supplier, accumulator, and combiner.
     *
     * <p>This is a factory method for creating custom collectors. The type parameter indicates
     * that the intermediate accumulation type is the same as the final result type. This variant
     * accepts characteristics as a Collection rather than varargs.</p>
     *
     * <p>As with {@link Collector#of(Supplier, BiConsumer, BinaryOperator, Characteristics...)}, the returned
     * collector always has the {@link Characteristics#IDENTITY_FINISH IDENTITY_FINISH} characteristic, whether or
     * not {@code characteristics} contains it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a custom collector with characteristics collection
     * Set<Collector.Characteristics> chars = EnumSet.of(Collector.Characteristics.IDENTITY_FINISH);
     * Collector<String, StringBuilder, StringBuilder> collector = Collectors.create(
     *     StringBuilder::new,
     *     (sb, s) -> sb.append(s),
     *     (sb1, sb2) -> sb1.append(sb2),
     *     chars
     * );
     * }</pre>
     *
     * @param <T> the type of input elements to the collector
     * @param <R> the type of the mutable result container and the final result
     * @param supplier the supplier function that provides a new mutable result container
     * @param accumulator the accumulator function that folds a value into a mutable result container
     * @param combiner the combiner function that merges two result containers
     * @param characteristics optional characteristics of the collector; may be {@code null} or empty, but must not
     *        contain a {@code null} element
     * @return a new {@code Collector} with the specified supplier, accumulator, and combiner
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, or {@code combiner} is
     *         {@code null}, or if {@code characteristics} contains a {@code null} element.
     * @see Collector#of(Supplier, BiConsumer, BinaryOperator, Characteristics...)
     */
    public static <T, R> Collector<T, R, R> create(final Supplier<? extends R> supplier, final BiConsumer<? super R, ? super T> accumulator,
            final BinaryOperator<R> combiner, final Collection<Characteristics> characteristics) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);
        N.checkArgNotNull(accumulator, cs.accumulator);
        N.checkArgNotNull(combiner, cs.combiner);

        return new CollectorImpl<>((Supplier<R>) supplier, (BiConsumer<R, T>) accumulator, combiner, (Function<R, R>) IDENTITY_FINISHER,
                sharedCharacteristics(characteristics, IDENTITY_FINISH_MASK));
    }

    /**
     * Creates a new {@code Collector} with the specified supplier, accumulator, combiner, and finisher.
     *
     * <p>This factory method creates custom collectors where the intermediate accumulation type
     * differs from the final result type. The finisher function transforms the accumulated result
     * into the desired output type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a collector that builds a string from integers
     * Collector<Integer, StringBuilder, String> collector = Collectors.create(
     *     StringBuilder::new,
     *     (sb, i) -> sb.append(i).append(" "),
     *     (sb1, sb2) -> sb1.append(sb2),
     *     StringBuilder::toString
     * );
     * }</pre>
     *
     * @param <T> the type of input elements to the collector
     * @param <A> the type of the intermediate accumulation result
     * @param <R> the type of the final result of the collector
     * @param supplier the supplier function that provides a new mutable result container
     * @param accumulator the accumulator function that folds a value into a mutable result container
     * @param combiner the combiner function that merges two result containers
     * @param finisher the function that transforms the intermediate result to the final result
     * @param characteristics optional characteristics of the collector
     * @return a new {@code Collector} with the specified components
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, {@code combiner},
     *         {@code finisher}, or {@code characteristics} is {@code null}, or if {@code characteristics} contains a {@code null} element
     * @see Collector#of(Supplier, BiConsumer, BinaryOperator, Function, Characteristics...)
     */
    @SafeVarargs
    public static <T, A, R> Collector<T, A, R> create(final Supplier<? extends A> supplier, final BiConsumer<? super A, ? super T> accumulator,
            final BinaryOperator<A> combiner, final Function<? super A, ? extends R> finisher, final Characteristics... characteristics)
            throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);
        N.checkArgNotNull(accumulator, cs.accumulator);
        N.checkArgNotNull(combiner, cs.combiner);
        N.checkArgNotNull(finisher, cs.finisher);

        return new CollectorImpl<>((Supplier<A>) supplier, (BiConsumer<A, T>) accumulator, combiner, (Function<A, R>) finisher,
                sharedCharacteristics(characteristics, 0));
    }

    /**
     * Creates a new {@code Collector} with the specified supplier, accumulator, combiner, and finisher.
     *
     * <p>This factory method creates custom collectors where the intermediate accumulation type
     * differs from the final result type. The finisher function transforms the accumulated result
     * into the desired output type. This variant accepts characteristics as a Collection rather
     * than varargs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a collector with finisher and characteristics collection
     * Set<Collector.Characteristics> chars = EnumSet.of(Collector.Characteristics.UNORDERED);
     * Collector<Integer, List<Integer>, Integer> collector = Collectors.create(
     *     ArrayList::new,
     *     List::add,
     *     (l1, l2) -> { l1.addAll(l2); return l1; },
     *     list -> list.stream().mapToInt(Integer::intValue).sum(),
     *     chars
     * );
     * }</pre>
     *
     * @param <T> the type of input elements to the collector
     * @param <A> the type of the intermediate accumulation result
     * @param <R> the type of the final result of the collector
     * @param supplier the supplier function that provides a new mutable result container
     * @param accumulator the accumulator function that folds a value into a mutable result container
     * @param combiner the combiner function that merges two result containers
     * @param finisher the function that transforms the intermediate result to the final result
     * @param characteristics optional characteristics of the collector; may be {@code null} or empty, but must not
     *        contain a {@code null} element
     * @return a new {@code Collector} with the specified components
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, {@code combiner}, or
     *         {@code finisher} is {@code null}, or if {@code characteristics} contains a {@code null} element.
     * @see Collector#of(Supplier, BiConsumer, BinaryOperator, Function, Characteristics...)
     */
    public static <T, A, R> Collector<T, A, R> create(final Supplier<? extends A> supplier, final BiConsumer<? super A, ? super T> accumulator,
            final BinaryOperator<A> combiner, final Function<? super A, ? extends R> finisher, final Collection<Characteristics> characteristics)
            throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);
        N.checkArgNotNull(accumulator, cs.accumulator);
        N.checkArgNotNull(combiner, cs.combiner);
        N.checkArgNotNull(finisher, cs.finisher);

        return new CollectorImpl<>((Supplier<A>) supplier, (BiConsumer<A, T>) accumulator, combiner, (Function<A, R>) finisher,
                sharedCharacteristics(characteristics, 0));
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a new collection,
     * created by the provided factory function.
     *
     * <p>This collector is useful when you need to collect elements into a specific type of
     * collection that is not covered by the standard collectors (like {@code toList()},
     * {@code toSet()}, etc.). The collection factory should return a new, empty collection
     * instance each time it's called.</p>
     *
     * <p><b>Null Handling:</b> The collector allows {@code null} elements if the underlying collection
     * supports {@code null} values. The behavior depends on the collection implementation provided
     * by the factory.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams. The combiner
     * adds all elements of the second partial collection to the first. Iteration order and
     * duplicate handling follow the supplied collection's semantics; see the class-level
     * encounter-order note for abacus parallel streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect to a LinkedList
     * LinkedList<Integer> numbers = Stream.of(1, 2, 3, 4, 5)
     *     .collect(Collectors.toCollection(LinkedList::new));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code collectionFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param <C> the type of the resulting collection
     * @param collectionFactory a supplier providing a new empty collection into which
     *                         the results will be inserted
     * @return a {@code Collector} which collects all input elements using the supplied collection's semantics
     * @throws IllegalArgumentException if {@code collectionFactory} is {@code null}.
     * @see #toCollection(int, Supplier)
     * @see #toCollection(Supplier, BiConsumer)
     * @see #toList()
     * @see #toSet()
     */
    public static <T, C extends Collection<T>> Collector<T, ?, C> toCollection(final Supplier<? extends C> collectionFactory) throws IllegalArgumentException {
        N.checkArgNotNull(collectionFactory, cs.collectionFactory);

        final BiConsumer<C, T> accumulator = BiConsumers.ofAdd();
        // Left-preserving: a bigger-wins combiner reorders segments under JDK parallel streams,
        // breaking the documented encounter order.
        final BinaryOperator<C> combiner = BinaryOperators.ofAddAllToFirst();

        return create(nonNullFactory(collectionFactory, "collectionFactory returned null"), accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a new collection,
     * created by the provided factory function, limiting the collection to at most the
     * specified number of elements.
     *
     * <p>This collector is particularly useful when you want to collect only a limited number
     * of elements from a potentially large stream. Once the collection reaches the specified
     * size limit, subsequent elements are ignored. For parallel streams, the combiner ensures
     * that the final collection size does not exceed the limit.</p>
     *
     * <p>When combining collections in parallel processing, if the collection holding the
     * later segment is a {@code List}, the combiner copies the needed prefix of it via
     * {@code subList} for efficiency. For other collection types, it iterates through its
     * elements until the size limit is reached.</p>
     *
     * <p><b>Null Handling:</b> The collector allows {@code null} elements if the underlying collection
     * supports {@code null} values. Null elements count toward the size limit.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams with
     * appropriate combining logic to maintain the size limit.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect first 10 elements from a large stream
     * List<Integer> firstTen = Stream.iterate(1, n -> n + 1)
     *     .limit(1000)
     *     .collect(Collectors.toCollection(10, ArrayList::new));
     * // Result will contain only [1, 2, 3, 4, 5, 6, 7, 8, 9, 10]
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code collectionFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param <C> the type of the resulting collection
     * @param atMostSize the maximum number of elements to collect. &#9888;&#65039; On a parallel
     *        stream these are an <i>arbitrary</i> {@code atMostSize} elements, not the first ones:
     *        workers are fed interleaved elements and share the cursor. Use {@link #first(int)}
     *        on a sequential stream when you need the first {@code n}
     * @param collectionFactory a supplier providing a new empty collection into which
     *                         the results will be inserted
     * @return a {@code Collector} which collects at most the specified number of input
     *         elements into a collection using the supplied collection's semantics
     * @throws IllegalArgumentException if {@code atMostSize} is negative, or if {@code collectionFactory} is
     *         {@code null}.
     * @see #toCollection(Supplier)
     * @see #first(int)
     * @see #toList(int)
     */
    public static <T, C extends Collection<T>> Collector<T, ?, C> toCollection(final int atMostSize, final Supplier<? extends C> collectionFactory)
            throws IllegalArgumentException {
        N.checkArgNotNegative(atMostSize, cs.atMostSize);
        N.checkArgNotNull(collectionFactory, cs.collectionFactory);

        final BiConsumer<C, T> accumulator = (c, t) -> {
            if (c.size() < atMostSize) {
                c.add(t);
            }
        };

        final BinaryOperator<C> combiner = (a, b) -> {
            if (a.size() < atMostSize) {
                final int n = atMostSize - a.size();

                if (b.size() <= n) {
                    a.addAll(b);
                } else {
                    if (b instanceof List) {
                        a.addAll(((List<T>) b).subList(0, n));
                    } else {
                        final Iterator<T> iter = b.iterator();

                        while (iter.hasNext() && a.size() < atMostSize) {
                            a.add(iter.next());
                        }
                    }
                }
            }

            return a;
        };

        return create(nonNullFactory(collectionFactory, "collectionFactory returned null"), accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a new collection,
     * created by the provided factory function, using a custom accumulator.
     *
     * <p>This collector allows you to specify custom logic for how elements are added to
     * the collection. The accumulator function receives the collection and an element,
     * and is responsible for updating the collection.</p>
     *
     * <p>The combiner adds all elements of the second partial collection to the first.
     * Iteration order and duplicate handling follow the supplied collection's semantics.</p>
     *
     * <p><b>Null Handling:</b> Null handling depends on the custom accumulator implementation.
     * The accumulator function is responsible for handling {@code null} elements appropriately.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams with
     * a default combiner that appends the later partial collection to the earlier one.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect only even numbers
     * List<Integer> evens = Stream.of(1, 2, 3, 4, 5, 6)
     *     .collect(Collectors.toCollection(ArrayList::new,
     *         (list, n) -> { if (n % 2 == 0) list.add(n); }));
     * // returns [2, 4, 6]
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code supplier} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param <C> the type of the resulting collection
     * @param supplier a supplier providing a new empty collection into which
     *                 the results will be inserted
     * @param accumulator a function for incorporating a new element into a collection
     * @return a {@code Collector} which collects input elements into a collection
     *         using the specified accumulator
     * @throws IllegalArgumentException if {@code supplier} or {@code accumulator} is {@code null}.
     * @see #toCollection(Supplier, BiConsumer, BinaryOperator)
     * @see #toCollection(Supplier)
     */
    public static <T, C extends Collection<T>> Collector<T, ?, C> toCollection(final Supplier<? extends C> supplier,
            final BiConsumer<? super C, ? super T> accumulator) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);
        N.checkArgNotNull(accumulator, cs.accumulator);

        // Left-preserving: a bigger-wins combiner reorders segments under JDK parallel streams,
        // breaking the documented encounter order.
        final BinaryOperator<C> combiner = BinaryOperators.ofAddAllToFirst();

        return toCollection(supplier, accumulator, combiner);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a new collection,
     * created by the provided factory function, using custom accumulator and combiner functions.
     *
     * <p>This collector provides full control over how elements are accumulated into the
     * collection and how partial collections are combined in parallel processing. This is
     * the most flexible form of collection collector.</p>
     *
     * <p>The accumulator function defines how individual elements are added to the collection.
     * The combiner function defines how two collections are merged together, which is
     * essential for parallel stream processing.</p>
     *
     * <p><b>Null Handling:</b> Null handling depends on the custom accumulator and combiner
     * implementations. These functions are responsible for handling {@code null} elements
     * appropriately; a {@code null} collection from {@code supplier} fails as described below.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams with
     * the provided custom combiner function for merging partial results.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Custom collector that adds elements in reverse order
     * List<String> reversed = Stream.of("a", "b", "c")
     *     .collect(Collectors.toCollection(
     *         LinkedList::new,
     *         (list, elem) -> list.addFirst(elem),
     *         (list1, list2) -> { list1.addAll(0, list2); return list1; }
     *     ));
     * // returns ["c", "b", "a"]
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code supplier} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param <C> the type of the resulting collection
     * @param supplier a supplier providing a new empty collection into which
     *                 the results will be inserted
     * @param accumulator a function for incorporating a new element into a collection
     * @param combiner a function for combining two collections into one
     * @return a {@code Collector} which collects input elements into a collection
     *         using the specified accumulator and combiner
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, or {@code combiner} is
     *         {@code null}.
     * @see #toCollection(Supplier, BiConsumer)
     * @see #toCollection(Supplier)
     * @see #create(Supplier, BiConsumer, BinaryOperator, Characteristics...)
     */
    public static <T, C extends Collection<T>> Collector<T, ?, C> toCollection(final Supplier<? extends C> supplier,
            final BiConsumer<? super C, ? super T> accumulator, final BinaryOperator<C> combiner) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);
        N.checkArgNotNull(accumulator, cs.accumulator);
        N.checkArgNotNull(combiner, cs.combiner);

        return toCollection(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Internal delegate to {@link #create(Supplier, BiConsumer, BinaryOperator, Characteristics...)}.
     *
     * <p><b>Not public API.</b> This overload is package-private and cannot be called from outside
     * {@code com.landawn.abacus.util.stream}. Callers that need to supply their own
     * {@link Characteristics} should use
     * {@link #create(Supplier, BiConsumer, BinaryOperator, Characteristics...)} directly; the public
     * {@code toCollection} overloads cover the cases that do not need explicit characteristics.
     *
     * @param <T> the type of input elements
     * @param <C> the type of the resulting collection
     * @param supplier a supplier providing a new empty collection into which the results will be inserted
     * @param accumulator a function for incorporating a new element into a collection
     * @param combiner a function for combining two collections into one
     * @param characteristics optional characteristics of the collector
     * @return a {@code Collector} which collects input elements into a collection
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, {@code combiner}, or {@code characteristics}
     *         is {@code null}, or {@code characteristics} contains a {@code null} element
     * @see #create(Supplier, BiConsumer, BinaryOperator, Characteristics...)
     * @see #toCollection(Supplier, BiConsumer, BinaryOperator)
     */
    static <T, C extends Collection<T>> Collector<T, ?, C> toCollection(final Supplier<? extends C> supplier,
            final BiConsumer<? super C, ? super T> accumulator, final BinaryOperator<C> combiner, final Characteristics... characteristics)
            throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        return create(nonNullFactory(supplier, "supplier returned null"), accumulator, combiner, characteristics);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a new {@code List}.
     *
     * <p>This is one of the most commonly used collectors. It collects all stream elements
     * into a {@code List} in encounter order. There are no guarantees on the type,
     * mutability, serializability, or thread-safety of the {@code List} returned.</p>
     *
     * <p>For streams with defined encounter order, the elements will appear in the
     * resulting list in the same order. For unordered streams, no order is guaranteed.</p>
     *
     * <p><b>Null Handling:</b> This collector accepts {@code null} elements. The resulting list
     * will contain {@code null} values in the positions where they were encountered in the stream.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams and
     * efficiently combines partial results.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect stream elements to a list
     * List<String> list = Stream.of("apple", "banana", "orange")
     *     .collect(Collectors.toList());                  // returns ["apple", "banana", "orange"]
     *
     * // Collect empty stream returns empty list
     * List<String> empty = Stream.<String>empty()
     *     .collect(Collectors.toList());                  // returns []
     *
     * // Null elements are allowed
     * List<String> withNull = Stream.of("a", null, "c")
     *     .collect(Collectors.toList());                  // returns ["a", null, "c"]
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects all input elements into a {@code List},
     *         in encounter order
     * @see #toLinkedList()
     * @see #toImmutableList()
     * @see #toUnmodifiableList()
     * @see #toList(int)
     */
    public static <T> Collector<T, ?, List<T>> toList() {
        final Supplier<List<T>> supplier = Suppliers.ofList();
        final BiConsumer<List<T>, T> accumulator = BiConsumers.ofAdd();
        final BinaryOperator<List<T>> combiner = BinaryOperators.ofAddAllToFirst();

        // deep review 2026-11-30 G07: built directly, as toSet() is, instead of through toCollection(Supplier): the
        // library's own supplier never returns null, so the null-checking wrapper toCollection puts around a caller's
        // factory (one more object per collector, one more call per container) is not needed.
        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a new {@code LinkedList}.
     *
     * <p>This collector is useful when you specifically need a {@code LinkedList} implementation,
     * for example when you need efficient insertion and removal at both ends of the list.
     * Elements are collected in encounter order.</p>
     *
     * <p>Unlike the generic {@code toList()} collector, this method guarantees that the
     * returned collection will be a {@code LinkedList}.</p>
     *
     * <p><b>Null Handling:</b> This collector accepts {@code null} elements as {@code LinkedList}
     * supports {@code null} values.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams and
     * efficiently combines partial results.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect to a LinkedList for efficient head/tail operations
     * LinkedList<Integer> linkedList = Stream.of(1, 2, 3, 4, 5)
     *     .collect(Collectors.toLinkedList());           // returns [1, 2, 3, 4, 5]
     *
     * // Collect empty stream returns empty LinkedList
     * LinkedList<Integer> empty = Stream.<Integer>empty()
     *     .collect(Collectors.toLinkedList());           // returns []
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects all input elements into a {@code LinkedList},
     *         in encounter order
     * @see #toList()
     * @see #toDeque()
     */
    public static <T> Collector<T, ?, LinkedList<T>> toLinkedList() {
        final Supplier<LinkedList<T>> supplier = Suppliers.ofLinkedList();
        final BiConsumer<LinkedList<T>, T> accumulator = BiConsumers.ofAdd();
        final BinaryOperator<LinkedList<T>> combiner = BinaryOperators.ofAddAllToFirst();

        // deep review 2026-12-04 G07: built directly, as toList() is: the library's own supplier never returns null, so the
        // null-checking wrapper toCollection(Supplier) puts around a caller's factory is not needed. Same for toQueue/toDeque.
        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into an {@code ImmutableList}.
     *
     * <p>This collector first collects all elements into a regular list, then converts it
     * to an immutable list. The returned list cannot be modified after creation - any
     * attempt to modify it will result in an {@code UnsupportedOperationException}.</p>
     *
     * <p>This is useful when you need to ensure that the collected data cannot be
     * accidentally modified after collection. Elements are preserved in encounter order.</p>
     *
     * <p><b>Null Handling:</b> This collector accepts {@code null} elements if they are present
     * in the stream. The resulting immutable list will contain {@code null} values.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams and
     * efficiently combines partial results.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create an immutable list from stream elements
     * ImmutableList<String> immutable = Stream.of("a", "b", "c")
     *     .collect(Collectors.toImmutableList());       // returns ["a", "b", "c"]
     *
     * // Collect empty stream returns empty ImmutableList
     * ImmutableList<String> empty = Stream.<String>empty()
     *     .collect(Collectors.toImmutableList());       // returns []
     *
     * // immutable.add("d");                            // throws UnsupportedOperationException
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects all input elements into an {@code ImmutableList},
     *         in encounter order
     * @see #toList()
     * @see #toUnmodifiableList()
     * @see #toImmutableSet()
     */
    public static <T> Collector<T, ?, ImmutableList<T>> toImmutableList() {
        final Supplier<List<T>> supplier = Suppliers.ofList();
        final BiConsumer<List<T>, T> accumulator = BiConsumers.ofAdd();
        final BinaryOperator<List<T>> combiner = BinaryOperators.ofAddAllToFirst();
        @SuppressWarnings("rawtypes")
        final Function<List<T>, ImmutableList<T>> finisher = (Function) ImmutableList_Finisher;

        // deep review 2026-11-30 G07: the components and characteristics of collectingAndThen(toList(), finisher), built
        // directly: no intermediate toList() collector and composed finisher per call.
        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into an unmodifiable {@code List}.
     *
     * <p>This collector produces a list that cannot be modified after creation. Any attempt
     * to modify the returned list, either directly or through its iterator, will result
     * in an {@code UnsupportedOperationException}.</p>
     *
     * <p>This method delegates to the JDK's {@code Collectors.toUnmodifiableList()} method
     * and provides the same guarantees. Elements are preserved in encounter order.</p>
     *
     * <p><b>Null Handling:</b> This collector does not accept {@code null} elements. If the stream
     * contains any {@code null} values, a {@code NullPointerException} will be thrown.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams and
     * efficiently combines partial results.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create an unmodifiable list
     * List<Integer> unmodifiable = Stream.of(1, 2, 3)
     *     .collect(Collectors.toUnmodifiableList());  // returns [1, 2, 3]
     *
     * // Collect empty stream returns empty unmodifiable list
     * List<Integer> empty = Stream.<Integer>empty()
     *     .collect(Collectors.toUnmodifiableList());    // returns []
     *
     * // Stream.of("a", null).collect(Collectors.toUnmodifiableList()); // throws NullPointerException
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects all input elements into an unmodifiable {@code List}
     * @see java.util.stream.Collectors#toUnmodifiableList
     */
    public static <T> Collector<T, ?, List<T>> toUnmodifiableList() {
        return java.util.stream.Collectors.toUnmodifiableList();
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a new {@code Set}.
     *
     * <p>This collector accumulates elements into a {@code Set}, automatically removing
     * duplicates. The elements are compared using their {@code equals} method. There are
     * no guarantees on the type, mutability, serializability, or thread-safety of the
     * {@code Set} returned.</p>
     *
     * <p>For ordered streams, no order is preserved in the resulting set, as sets
     * are inherently unordered collections (unless a specific ordered set implementation
     * is used).</p>
     *
     * <p><b>Null Handling:</b> This collector accepts {@code null} elements if the underlying
     * set implementation supports {@code null} values.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams and
     * has the UNORDERED characteristic for optimal performance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect unique elements to a set (duplicates are removed)
     * Set<Integer> uniqueNumbers = Stream.of(1, 2, 2, 3, 3, 3)
     *     .collect(Collectors.toSet());                 // returns [1, 2, 3] (order not guaranteed)
     *
     * // Collect empty stream returns empty set
     * Set<Integer> empty = Stream.<Integer>empty()
     *     .collect(Collectors.toSet());                  // returns []
     *
     * // Single element
     * Set<Integer> single = Stream.of(1)
     *     .collect(Collectors.toSet());                 // returns [1]
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects all input elements into a {@code Set}
     * @see #toLinkedHashSet()
     * @see #toImmutableSet()
     * @see #toUnmodifiableSet()
     * @see #toSet(int)
     */
    public static <T> Collector<T, ?, Set<T>> toSet() {
        final Supplier<Set<T>> supplier = Suppliers.ofSet();
        final BiConsumer<Set<T>, T> accumulator = BiConsumers.ofAdd();
        final BinaryOperator<Set<T>> combiner = BinaryOperators.ofAddAllToBigger();

        return create(supplier, accumulator, combiner, CH_UNORDERED_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a new {@code LinkedHashSet}.
     *
     * <p>This collector accumulates elements into a {@code LinkedHashSet}, which maintains
     * insertion order while removing duplicates. This is useful when you need both the
     * uniqueness guarantee of a set and predictable iteration order.</p>
     *
     * <p>Elements are compared using their {@code equals} method for uniqueness, and the
     * iteration order matches the order in which elements were first encountered in the stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect unique elements preserving insertion order
     * Set<String> orderedSet = Stream.of("c", "a", "b", "a", "c")
     *     .collect(Collectors.toLinkedHashSet());      // returns ["c", "a", "b"] in encounter order
     *
     * // Collect empty stream returns empty LinkedHashSet
     * Set<String> empty = Stream.<String>empty()
     *     .collect(Collectors.toLinkedHashSet());      // returns []
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects all input elements into a {@code LinkedHashSet}
     */
    public static <T> Collector<T, ?, Set<T>> toLinkedHashSet() {
        final Supplier<Set<T>> supplier = Suppliers.ofLinkedHashSet();
        final BiConsumer<Set<T>, T> accumulator = BiConsumers.ofAdd();
        // Left-preserving: a bigger-wins combiner reorders segments under JDK parallel streams,
        // breaking the insertion-order contract.
        final BinaryOperator<Set<T>> combiner = BinaryOperators.ofAddAllToFirst();

        // LinkedHashSet's defining contract is insertion order — must NOT be UNORDERED.
        return create(supplier, accumulator, combiner, CH_ID);

    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into an {@code ImmutableSet}.
     *
     * <p>This collector first collects all unique elements into a regular set, then converts
     * it to an immutable set. The returned set cannot be modified after creation - any
     * attempt to modify it will result in an {@code UnsupportedOperationException}.</p>
     *
     * <p>Duplicate elements are removed based on their {@code equals} method. The iteration
     * order of the resulting set is not specified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create an immutable set from stream elements (duplicates removed)
     * ImmutableSet<String> immutable = Stream.of("a", "b", "b", "c")
     *     .collect(Collectors.toImmutableSet());       // returns ImmutableSet containing ["a", "b", "c"]
     *
     * // Collect empty stream returns empty ImmutableSet
     * ImmutableSet<String> empty = Stream.<String>empty()
     *     .collect(Collectors.toImmutableSet());       // returns empty ImmutableSet
     *
     * // immutable.add("d");                            // throws UnsupportedOperationException
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects all input elements into an {@code ImmutableSet}
     */
    public static <T> Collector<T, ?, ImmutableSet<T>> toImmutableSet() {
        final Supplier<Set<T>> supplier = Suppliers.ofSet();
        final BiConsumer<Set<T>, T> accumulator = BiConsumers.ofAdd();
        final BinaryOperator<Set<T>> combiner = BinaryOperators.ofAddAllToBigger();
        @SuppressWarnings("rawtypes")
        final Function<Set<T>, ImmutableSet<T>> finisher = (Function) ImmutableSet_Finisher;

        // deep review 2026-11-30 G07: the components and characteristics of collectingAndThen(toSet(), finisher), built
        // directly: no intermediate toSet() collector and composed finisher per call.
        return create(supplier, accumulator, combiner, finisher, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into an unmodifiable {@code Set}.
     *
     * <p>This collector produces a set that cannot be modified after creation. Any attempt
     * to modify the returned set, either directly or through its iterator, will result
     * in an {@code UnsupportedOperationException}. Duplicates are removed based on the
     * {@code equals} method.</p>
     *
     * <p>This method delegates to the JDK's {@code Collectors.toUnmodifiableSet()} method
     * and provides the same guarantees.</p>
     *
     * <p><b>Null Handling:</b> This collector does not accept {@code null} elements. If the stream
     * contains any {@code null} values, a {@code NullPointerException} will be thrown.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams and
     * efficiently combines partial results.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create an unmodifiable set (duplicates removed)
     * Set<Integer> unmodifiable = Stream.of(1, 2, 2, 3)
     *     .collect(Collectors.toUnmodifiableSet());    // returns set containing [1, 2, 3]
     *
     * // Collect empty stream returns empty unmodifiable set
     * Set<Integer> empty = Stream.<Integer>empty()
     *     .collect(Collectors.toUnmodifiableSet());    // returns []
     *
     * // Stream.of(1, null, 3).collect(Collectors.toUnmodifiableSet()); // throws NullPointerException
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects all input elements into an unmodifiable {@code Set}
     * @see java.util.stream.Collectors#toUnmodifiableSet
     */
    public static <T> Collector<T, ?, Set<T>> toUnmodifiableSet() {
        return java.util.stream.Collectors.toUnmodifiableSet();
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a new {@code Queue}.
     *
     * <p>This collector accumulates elements into a {@code Queue} implementation. The specific
     * implementation of {@code Queue} returned is not specified. Elements are added to the
     * queue in encounter order, making this suitable for FIFO (First-In-First-Out) processing.</p>
     *
     * <p>The returned queue supports all optional {@code Queue} operations. There are no
     * guarantees on the thread-safety of the {@code Queue} returned.</p>
     *
     * <p><b>Null Handling:</b> This collector accepts {@code null} elements as the underlying
     * {@code Queue} implementation supports {@code null} values.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams and
     * efficiently combines partial results.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect elements into a queue for FIFO processing
     * Queue<String> taskQueue = Stream.of("task1", "task2", "task3")
     *     .collect(Collectors.toQueue());               // returns queue with 3 elements
     *
     * // Collect empty stream returns empty queue
     * Queue<String> empty = Stream.<String>empty()
     *     .collect(Collectors.toQueue());               // returns empty queue
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects all input elements into a {@code Queue}
     */
    public static <T> Collector<T, ?, Queue<T>> toQueue() {
        final Supplier<Queue<T>> supplier = Suppliers.ofQueue();
        final BiConsumer<Queue<T>, T> accumulator = BiConsumers.ofAdd();
        final BinaryOperator<Queue<T>> combiner = BinaryOperators.ofAddAllToFirst();

        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a new {@code Deque}.
     *
     * <p>This collector accumulates elements into a {@code Deque} (double-ended queue)
     * implementation. Elements can be efficiently added or removed from both ends of the
     * deque. The specific implementation of {@code Deque} returned is not specified.</p>
     *
     * <p>Elements are added to the deque in encounter order. The deque can be used for
     * both FIFO and LIFO (Last-In-First-Out) operations.</p>
     *
     * <p><b>Null Handling:</b> This collector accepts {@code null} elements as the underlying
     * {@code Deque} implementation supports {@code null} values.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams and
     * efficiently combines partial results.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect elements into a deque for flexible processing
     * Deque<Integer> deque = Stream.of(1, 2, 3, 4)
     *     .collect(Collectors.toDeque());                // returns deque with [1, 2, 3, 4]
     *
     * // Collect empty stream returns empty deque
     * Deque<Integer> empty = Stream.<Integer>empty()
     *     .collect(Collectors.toDeque());                // returns empty deque
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects all input elements into a {@code Deque}
     */
    public static <T> Collector<T, ?, Deque<T>> toDeque() {
        final Supplier<Deque<T>> supplier = Suppliers.ofDeque();
        final BiConsumer<Deque<T>, T> accumulator = BiConsumers.ofAdd();
        final BinaryOperator<Deque<T>> combiner = BinaryOperators.ofAddAllToFirst();

        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a new {@code List},
     * limiting the list to at most the specified number of elements.
     *
     * <p>This collector is useful when you want to collect only a limited number of elements
     * into a list. Once the list reaches the specified size limit, subsequent elements are
     * ignored. This is more efficient than collecting all elements and then truncating.</p>
     *
     * <p>Each list starts with a capacity of {@code min(16, atMostSize)} and grows as needed, so a
     * large limit does not pre-allocate a large array. Elements are collected in encounter order.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect at most 3 elements from a large stream
     * List<Integer> limited = Stream.of(1, 2, 3, 4, 5)
     *     .collect(Collectors.toList(3));                // returns [1, 2, 3]
     *
     * // Fewer elements than limit - all are collected
     * List<Integer> fewer = Stream.of(1, 2)
     *     .collect(Collectors.toList(5));                // returns [1, 2]
     *
     * // Stream.of(1, 2, 3).collect(Collectors.toList(-1)); // throws IllegalArgumentException
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param atMostSize the maximum number of elements to collect. &#9888;&#65039; On a parallel
     *        stream these are an <i>arbitrary</i> {@code atMostSize} elements, not the first ones:
     *        workers are fed interleaved elements and share the cursor. Use {@link #first(int)}
     *        on a sequential stream when you need the first {@code n}
     * @return a {@code Collector} which collects at most the specified number of input
     *         elements into a {@code List}, in encounter order
     * @throws IllegalArgumentException if {@code atMostSize} is negative.
     */
    public static <T> Collector<T, ?, List<T>> toList(final int atMostSize) throws IllegalArgumentException {
        final Supplier<List<T>> supplier = () -> new ArrayList<>(Math.min(16, atMostSize));

        return toCollection(atMostSize, supplier);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a new {@code Set},
     * limiting the set to at most the specified number of elements.
     *
     * <p>This collector is useful when you want to collect only a limited number of unique
     * elements into a set. Once the set reaches the specified size limit, subsequent elements
     * are ignored. Duplicates are automatically handled by the set semantics.</p>
     *
     * <p>Note that if the stream contains fewer than {@code atMostSize} unique elements, the final
     * size will be the number of unique elements in the stream; duplicates encountered before the set
     * reaches {@code atMostSize} do not count toward the limit.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect at most 3 unique elements
     * Set<Integer> limitedSet = Stream.of(1, 2, 2, 3, 4, 5)
     *     .collect(Collectors.toSet(3));                  // returns set with at most 3 elements
     *
     * // Stream.of(1, 2, 3).collect(Collectors.toSet(-1)); // throws IllegalArgumentException
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param atMostSize the maximum number of elements to collect. &#9888;&#65039; On a parallel
     *        stream these are an <i>arbitrary</i> {@code atMostSize} elements, not the first ones:
     *        workers are fed interleaved elements and share the cursor. Use {@link #first(int)}
     *        on a sequential stream when you need the first {@code n}
     * @return a {@code Collector} which collects at most the specified number of unique
     *         input elements into a {@code Set}
     * @throws IllegalArgumentException if {@code atMostSize} is negative.
     */
    public static <T> Collector<T, ?, Set<T>> toSet(final int atMostSize) throws IllegalArgumentException {
        final Supplier<Set<T>> supplier = () -> N.newHashSet(Math.min(16, atMostSize));

        return toCollection(atMostSize, supplier);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a new {@code Multiset}.
     *
     * <p>A {@code Multiset} is a collection that allows duplicate elements and keeps track
     * of the count of each element. Unlike a regular set, the same element can appear
     * multiple times, and the multiset maintains the count of occurrences.</p>
     *
     * <p>This collector is useful for frequency counting and when you need to know not just
     * which elements are present, but how many times each appears.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Count frequency of elements
     * Multiset<String> wordCounts = Stream.of("apple", "banana", "apple", "apple", "banana")
     *     .collect(Collectors.toMultiset());             // returns a Multiset; count("apple") is 3
     *
     * // Collect empty stream returns empty Multiset
     * Multiset<String> empty = Stream.<String>empty()
     *     .collect(Collectors.toMultiset());             // returns empty Multiset
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects all input elements into a {@code Multiset},
     *         maintaining counts of duplicate elements
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, Multiset<T>> toMultiset() {
        final Supplier<Multiset<T>> supplier = Suppliers.ofMultiset();
        final BiConsumer<Multiset<T>, T> accumulator = (BiConsumer) Multiset_Accumulator;
        final BinaryOperator<Multiset<T>> combiner = (BinaryOperator) Multiset_Combiner;

        return create(supplier, accumulator, combiner, CH_UNORDERED_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a {@code Multiset}
     * created by the provided factory function.
     *
     * <p>This collector allows you to configure the {@code Multiset} instance to use (for example,
     * selecting its backing {@code Map} implementation such as {@code LinkedHashMap} or {@code TreeMap},
     * or specifying an initial capacity). The multiset will maintain counts of duplicate elements as they are collected.</p>
     *
     * <p>The collector handles merging of multisets correctly in parallel operations,
     * combining the counts of elements from different segments of the stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Configure a Multiset backed by LinkedHashMap to preserve insertion order
     * Multiset<Integer> counts = Stream.of(1, 2, 2, 3, 3, 3)
     *     .collect(Collectors.toMultiset(() -> new Multiset<>(LinkedHashMap.class))); // count(3) is 3
     *
     * // Collect empty stream with custom supplier
     * Multiset<Integer> empty = Stream.<Integer>empty()
     *     .collect(Collectors.toMultiset(Multiset::new)); // returns empty Multiset
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code supplier} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param supplier a supplier providing a new empty {@code Multiset} into which
     *                 the results will be inserted
     * @return a {@code Collector} which collects all input elements into a {@code Multiset}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, Multiset<T>> toMultiset(final Supplier<? extends Multiset<T>> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        final BiConsumer<Multiset<T>, T> accumulator = (BiConsumer) Multiset_Accumulator;
        final BinaryOperator<Multiset<T>> combiner = (BinaryOperator) Multiset_Combiner;

        // Supplier may return an insertion-ordered or sorted Multiset (e.g. LinkedHashMap/TreeMap), so omit UNORDERED.
        return create(nonNullFactory(supplier, "supplier returned null"), accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into a new {@code Object} array.
     *
     * <p>This collector collects all stream elements into an {@code Object[]} array. Elements
     * are stored in encounter order. This is useful when you need the result as an array
     * rather than a collection.</p>
     *
     * <p>The collector first accumulates elements into a list for efficiency, then converts
     * to an array as the final step.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect stream elements to an Object array
     * Object[] array = Stream.of("a", "b", "c")
     *     .collect(Collectors.toArray());                // returns Object[]{"a", "b", "c"}
     *
     * // Collect empty stream returns empty array
     * Object[] empty = Stream.<String>empty()
     *     .collect(Collectors.toArray());                // returns Object[]{}
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects all input elements into an {@code Object[]},
     *         in encounter order
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static <T> Collector<T, ?, Object[]> toArray() {
        final Supplier<List<T>> supplier = Suppliers.ofList();
        final BiConsumer<List<T>, T> accumulator = (BiConsumer) BiConsumers.ofAdd();
        final BinaryOperator<List<T>> combiner = BinaryOperators.ofAddAllToFirst();

        return create(supplier, accumulator, combiner, List::toArray, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into an array
     * created by the provided array supplier.
     *
     * <p>This collector allows you to specify the exact type of array to create. The array
     * supplier should provide an array of the desired type and size. If the supplied array
     * is large enough to hold all elements, it will be used; otherwise, a new array of the
     * same type will be created. As with {@link Collection#toArray(Object[])}, when the supplied
     * array is longer than the number of collected elements, the slot immediately following the
     * last element is set to {@code null} (the remaining slots are left unchanged).</p>
     *
     * <p>Elements are collected in encounter order. This method uses reflection to create
     * arrays of the appropriate type when necessary. Every collected element must be
     * assignment-compatible with the supplied array's component type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect to a typed array
     * String[] strings = Stream.of("a", "b", "c")
     *     .collect(Collectors.toArray(() -> new String[0])); // returns {"a", "b", "c"}
     *
     * // Collect empty stream returns empty typed array
     * String[] empty = Stream.<String>empty()
     *     .collect(Collectors.toArray(() -> new String[0])); // returns String[]{}
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link ArrayStoreException} if an element is not assignable to the supplied array's component type.
     * The finisher throws {@link NullPointerException} if {@code arraySupplier} returns {@code null}.</p>
     *
     * @param <T> the type of input elements
     * @param <A> the component type of the array
     * @param arraySupplier a supplier providing an array of the desired type
     * @return a {@code Collector} which collects all input elements into an array
     * @throws IllegalArgumentException if {@code arraySupplier} is {@code null}.
     */
    public static <T, A> Collector<T, ?, A[]> toArray(final Supplier<A[]> arraySupplier) throws IllegalArgumentException {
        N.checkArgNotNull(arraySupplier, cs.arraySupplier);

        final Supplier<List<A>> supplier = Suppliers.ofList();
        @SuppressWarnings("rawtypes")
        final BiConsumer<List<A>, T> accumulator = (BiConsumer) BiConsumers.ofAdd();
        // Left-preserving: a bigger-wins combiner reorders segments under JDK parallel streams,
        // breaking the documented encounter order.
        final BinaryOperator<List<A>> combiner = BinaryOperators.ofAddAllToFirst();
        final Function<List<A>, A[]> finisher = t -> t.toArray(N.requireNonNull(arraySupplier.get(), "arraySupplier returned null"));

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that accumulates the input elements into an array
     * created by the provided array factory function.
     *
     * <p>This collector allows you to create an array of the exact size needed. The
     * {@code IntFunction} receives the size of the collection and should return an
     * array of that size. This is more efficient than the supplier version as it
     * creates an array of the exact size needed.</p>
     *
     * <p>Elements are collected in encounter order. This is the preferred method when
     * you know the component type of the array at compile time. Every collected element
     * must be assignment-compatible with the returned array's component type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect to an Integer array with exact sizing
     * Integer[] numbers = Stream.of(1, 2, 3, 4, 5)
     *     .collect(Collectors.toArray(Integer[]::new));   // returns {1, 2, 3, 4, 5}
     *
     * // Collect empty stream returns empty typed array
     * Integer[] empty = Stream.<Integer>empty()
     *     .collect(Collectors.toArray(Integer[]::new));   // returns Integer[]{}
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link ArrayStoreException} if an element is not assignable to the returned array's component type.
     * The finisher throws {@link NullPointerException} if {@code arraySupplier} returns {@code null}.</p>
     *
     * @param <T> the type of input elements
     * @param <A> the component type of the array
     * @param arraySupplier a function which produces a new array of the desired
     *                      type and the provided length
     * @return a {@code Collector} which collects all input elements into an array
     * @throws IllegalArgumentException if {@code arraySupplier} is {@code null}.
     */
    public static <T, A> Collector<T, ?, A[]> toArray(final IntFunction<A[]> arraySupplier) throws IllegalArgumentException {
        N.checkArgNotNull(arraySupplier, cs.arraySupplier);

        final Supplier<List<A>> supplier = Suppliers.ofList();
        @SuppressWarnings("rawtypes")
        final BiConsumer<List<A>, T> accumulator = (BiConsumer) BiConsumers.ofAdd();
        // Left-preserving: a bigger-wins combiner reorders segments under JDK parallel streams,
        // breaking the documented encounter order.
        final BinaryOperator<List<A>> combiner = BinaryOperators.ofAddAllToFirst();
        final Function<List<A>, A[]> finisher = t -> t.toArray(N.requireNonNull(arraySupplier.apply(t.size()), "arraySupplier returned null"));

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Boolean} elements into a {@code BooleanList}.
     *
     * <p>This collector is optimized for primitive boolean values, storing them in a
     * specialized list implementation that stores primitive values directly. The {@code BooleanList}
     * provides efficient storage and access for boolean values.</p>
     *
     * <p>Elements are collected in encounter order. The collector handles both combining
     * partial results in parallel streams and converting to the final {@code BooleanList}.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect boolean values efficiently
     * BooleanList flags = Stream.of(true, false, true, true, false)
     *     .collect(Collectors.toBooleanList());        // returns BooleanList[true, false, true, true, false]
     *
     * // Collect empty stream returns empty BooleanList
     * BooleanList empty = Stream.<Boolean>empty()
     *     .collect(Collectors.toBooleanList());         // returns empty BooleanList
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Boolean} elements into a {@code BooleanList}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Boolean, ?, BooleanList> toBooleanList() {
        final Supplier<BooleanList> supplier = Suppliers.ofBooleanList();
        final BiConsumer<BooleanList, Boolean> accumulator = BooleanList_Accumulator;
        final BinaryOperator<BooleanList> combiner = BooleanList_Combiner;

        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Boolean} elements into a primitive {@code boolean} array.
     *
     * <p>This collector efficiently converts a stream of {@code Boolean} objects into a
     * primitive {@code boolean[]} array, avoiding boxing overhead in the final result.
     * Elements are collected in encounter order.</p>
     *
     * <p>The collector internally uses a {@code BooleanList} for accumulation, then converts
     * to an array as the final step, ensuring efficient memory usage throughout the process.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert Boolean stream to primitive array
     * boolean[] array = Stream.of(true, false, true)
     *     .collect(Collectors.toBooleanArray());        // returns boolean[]{true, false, true}
     *
     * // Collect empty stream returns empty array
     * boolean[] empty = Stream.<Boolean>empty()
     *     .collect(Collectors.toBooleanArray());         // returns boolean[]{}
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Boolean} elements into a {@code boolean[]}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Boolean, ?, boolean[]> toBooleanArray() {
        final Supplier<BooleanList> supplier = Suppliers.ofBooleanList();
        final BiConsumer<BooleanList, Boolean> accumulator = BooleanList_Accumulator;
        final BinaryOperator<BooleanList> combiner = BooleanList_Combiner;
        final Function<BooleanList, boolean[]> finisher = BooleanArray_Finisher;

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Character} elements into a {@code CharList}.
     *
     * <p>This collector is optimized for primitive char values, storing them in a
     * specialized list implementation that stores primitive values directly. The {@code CharList}
     * provides efficient storage and access for character values.</p>
     *
     * <p>Elements are collected in encounter order. This is particularly useful when
     * working with character data that needs to be processed as a list.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect characters efficiently
     * CharList chars = Stream.of('a', 'b', 'c', 'd')
     *     .collect(Collectors.toCharList());             // returns CharList['a', 'b', 'c', 'd']
     *
     * // Collect empty stream returns empty CharList
     * CharList empty = Stream.<Character>empty()
     *     .collect(Collectors.toCharList());            // returns empty CharList
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Character} elements into a {@code CharList}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Character, ?, CharList> toCharList() {
        final Supplier<CharList> supplier = Suppliers.ofCharList();
        final BiConsumer<CharList, Character> accumulator = CharList_Accumulator;
        final BinaryOperator<CharList> combiner = CharList_Combiner;

        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Character} elements into a primitive {@code char} array.
     *
     * <p>This collector efficiently converts a stream of {@code Character} objects into a
     * primitive {@code char[]} array, avoiding boxing overhead in the final result.
     * This is useful for text processing operations that need character data as an array.</p>
     *
     * <p>Elements are collected in encounter order. The collector internally uses a
     * {@code CharList} for efficient accumulation.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert Character stream to primitive array
     * char[] array = Stream.of('H', 'e', 'l', 'l', 'o')
     *     .collect(Collectors.toCharArray());            // returns char[]{'H','e','l','l','o'}
     *
     * // Collect empty stream returns empty array
     * char[] empty = Stream.<Character>empty()
     *     .collect(Collectors.toCharArray());            // returns char[]{}
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Character} elements into a {@code char[]}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Character, ?, char[]> toCharArray() {
        final Supplier<CharList> supplier = Suppliers.ofCharList();
        final BiConsumer<CharList, Character> accumulator = CharList_Accumulator;
        final BinaryOperator<CharList> combiner = CharList_Combiner;
        final Function<CharList, char[]> finisher = CharArray_Finisher;

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Byte} elements into a {@code ByteList}.
     *
     * <p>This collector is optimized for primitive byte values, storing them in a
     * specialized list implementation that stores primitive values directly. The {@code ByteList}
     * provides efficient storage and access for byte values.</p>
     *
     * <p>Elements are collected in encounter order. This is particularly useful when
     * working with binary data or byte-oriented operations.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect bytes efficiently
     * ByteList bytes = Stream.of((byte)1, (byte)2, (byte)3)
     *     .collect(Collectors.toByteList());             // returns ByteList[1, 2, 3]
     *
     * // Collect empty stream returns empty ByteList
     * ByteList empty = Stream.<Byte>empty()
     *     .collect(Collectors.toByteList());             // returns empty ByteList
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Byte} elements into a {@code ByteList}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Byte, ?, ByteList> toByteList() {
        final Supplier<ByteList> supplier = Suppliers.ofByteList();
        final BiConsumer<ByteList, Byte> accumulator = ByteList_Accumulator;
        final BinaryOperator<ByteList> combiner = ByteList_Combiner;

        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Byte} elements into a primitive {@code byte} array.
     *
     * <p>This collector efficiently converts a stream of {@code Byte} objects into a
     * primitive {@code byte[]} array, avoiding boxing overhead in the final result.
     * This is essential for binary data processing and I/O operations.</p>
     *
     * <p>Elements are collected in encounter order. The collector internally uses a
     * {@code ByteList} for efficient accumulation.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert Byte stream to primitive array
     * byte[] array = Stream.of((byte)10, (byte)20, (byte)30)
     *     .collect(Collectors.toByteArray());             // returns byte[]{10, 20, 30}
     *
     * // Collect empty stream returns empty array
     * byte[] empty = Stream.<Byte>empty()
     *     .collect(Collectors.toByteArray());             // returns byte[]{}
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Byte} elements into a {@code byte[]}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Byte, ?, byte[]> toByteArray() {
        final Supplier<ByteList> supplier = Suppliers.ofByteList();
        final BiConsumer<ByteList, Byte> accumulator = ByteList_Accumulator;
        final BinaryOperator<ByteList> combiner = ByteList_Combiner;
        final Function<ByteList, byte[]> finisher = ByteArray_Finisher;

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Short} elements into a {@code ShortList}.
     *
     * <p>This collector is optimized for primitive short values, storing them in a
     * specialized list implementation that stores primitive values directly. The {@code ShortList}
     * provides efficient storage and access for short values.</p>
     *
     * <p>Elements are collected in encounter order. This is useful when working with
     * numeric data that fits within the short range (-32,768 to 32,767).</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect shorts efficiently
     * ShortList shorts = Stream.of((short)100, (short)200, (short)300)
     *     .collect(Collectors.toShortList());            // returns ShortList[100, 200, 300]
     *
     * // Collect empty stream returns empty ShortList
     * ShortList empty = Stream.<Short>empty()
     *     .collect(Collectors.toShortList());            // returns empty ShortList
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Short} elements into a {@code ShortList}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Short, ?, ShortList> toShortList() {
        final Supplier<ShortList> supplier = Suppliers.ofShortList();
        final BiConsumer<ShortList, Short> accumulator = ShortList_Accumulator;
        final BinaryOperator<ShortList> combiner = ShortList_Combiner;

        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Short} elements into a primitive {@code short} array.
     *
     * <p>This collector efficiently converts a stream of {@code Short} objects into a
     * primitive {@code short[]} array, avoiding boxing overhead in the final result.
     * Elements are collected in encounter order.</p>
     *
     * <p>The collector internally uses a {@code ShortList} for efficient accumulation
     * before converting to the final array format.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert Short stream to primitive array
     * short[] array = Stream.of((short)1, (short)2, (short)3)
     *     .collect(Collectors.toShortArray());           // returns short[]{1, 2, 3}
     *
     * // Collect empty stream returns empty array
     * short[] empty = Stream.<Short>empty()
     *     .collect(Collectors.toShortArray());            // returns short[]{}
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Short} elements into a {@code short[]}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Short, ?, short[]> toShortArray() {
        final Supplier<ShortList> supplier = Suppliers.ofShortList();
        final BiConsumer<ShortList, Short> accumulator = ShortList_Accumulator;
        final BinaryOperator<ShortList> combiner = ShortList_Combiner;
        final Function<ShortList, short[]> finisher = ShortArray_Finisher;

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Integer} elements into an {@code IntList}.
     *
     * <p>This collector is optimized for primitive int values, storing them in a
     * specialized list implementation that stores primitive values directly. The {@code IntList}
     * provides efficient storage and access for integer values.</p>
     *
     * <p>Elements are collected in encounter order. This is one of the most commonly
     * used primitive collectors for numeric operations.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect integers efficiently (stores primitives in the result)
     * IntList ints = Stream.of(1, 2, 3, 4, 5)
     *     .collect(Collectors.toIntList());              // returns IntList[1, 2, 3, 4, 5]
     *
     * // Collect empty stream returns empty IntList
     * IntList empty = Stream.<Integer>empty()
     *     .collect(Collectors.toIntList());              // returns empty IntList
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Integer} elements into an {@code IntList}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Integer, ?, IntList> toIntList() {
        final Supplier<IntList> supplier = Suppliers.ofIntList();
        final BiConsumer<IntList, Integer> accumulator = IntList_Accumulator;
        final BinaryOperator<IntList> combiner = IntList_Combiner;

        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Integer} elements into a primitive {@code int} array.
     *
     * <p>This collector efficiently converts a stream of {@code Integer} objects into a
     * primitive {@code int[]} array, avoiding boxing overhead in the final result.
     * This is essential for performance-critical numeric computations.</p>
     *
     * <p>Elements are collected in encounter order. The collector internally uses an
     * {@code IntList} for efficient accumulation.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert Integer stream to primitive array
     * int[] array = Stream.of(10, 20, 30, 40, 50)
     *     .collect(Collectors.toIntArray());              // returns int[]{10, 20, 30, 40, 50}
     *
     * // Collect empty stream returns empty array
     * int[] empty = Stream.<Integer>empty()
     *     .collect(Collectors.toIntArray());              // returns int[]{}
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Integer} elements into an {@code int[]}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Integer, ?, int[]> toIntArray() {
        final Supplier<IntList> supplier = Suppliers.ofIntList();
        final BiConsumer<IntList, Integer> accumulator = IntList_Accumulator;
        final BinaryOperator<IntList> combiner = IntList_Combiner;
        final Function<IntList, int[]> finisher = IntArray_Finisher;

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Long} elements into a {@code LongList}.
     *
     * <p>This collector is optimized for primitive long values, storing them in a
     * specialized list implementation that stores primitive values directly. The {@code LongList}
     * provides efficient storage and access for long values.</p>
     *
     * <p>Elements are collected in encounter order. This is useful for working with
     * large numeric values or timestamps.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect longs efficiently (stores primitives in the result)
     * LongList longs = Stream.of(1000L, 2000L, 3000L)
     *     .collect(Collectors.toLongList());              // returns LongList[1000, 2000, 3000]
     *
     * // Collect empty stream returns empty LongList
     * LongList empty = Stream.<Long>empty()
     *     .collect(Collectors.toLongList());              // returns empty LongList
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Long} elements into a {@code LongList}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Long, ?, LongList> toLongList() {
        final Supplier<LongList> supplier = Suppliers.ofLongList();
        final BiConsumer<LongList, Long> accumulator = LongList_Accumulator;
        final BinaryOperator<LongList> combiner = LongList_Combiner;

        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Long} elements into a primitive {@code long} array.
     *
     * <p>This collector efficiently converts a stream of {@code Long} objects into a
     * primitive {@code long[]} array, avoiding boxing overhead in the final result.
     * This is important for memory efficiency when working with large datasets.</p>
     *
     * <p>Elements are collected in encounter order. The collector internally uses a
     * {@code LongList} for efficient accumulation.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert Long stream to primitive array
     * long[] array = Stream.of(100L, 200L, 300L)
     *     .collect(Collectors.toLongArray());              // returns long[]{100, 200, 300}
     *
     * // Collect empty stream returns empty array
     * long[] empty = Stream.<Long>empty()
     *     .collect(Collectors.toLongArray());               // returns long[]{}
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Long} elements into a {@code long[]}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Long, ?, long[]> toLongArray() {
        final Supplier<LongList> supplier = Suppliers.ofLongList();
        final BiConsumer<LongList, Long> accumulator = LongList_Accumulator;
        final BinaryOperator<LongList> combiner = LongList_Combiner;
        final Function<LongList, long[]> finisher = LongArray_Finisher;

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Float} elements into a {@code FloatList}.
     *
     * <p>This collector is optimized for primitive float values, storing them in a
     * specialized list implementation that stores primitive values directly. The {@code FloatList}
     * provides efficient storage and access for floating-point values.</p>
     *
     * <p>Elements are collected in encounter order. This is useful for scientific
     * calculations and graphics programming where float precision is sufficient.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect floats efficiently (stores primitives in the result)
     * FloatList floats = Stream.of(1.5f, 2.5f, 3.5f)
     *     .collect(Collectors.toFloatList());            // returns FloatList[1.5, 2.5, 3.5]
     *
     * // Collect empty stream returns empty FloatList
     * FloatList empty = Stream.<Float>empty()
     *     .collect(Collectors.toFloatList());            // returns empty FloatList
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Float} elements into a {@code FloatList}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Float, ?, FloatList> toFloatList() {
        final Supplier<FloatList> supplier = Suppliers.ofFloatList();
        final BiConsumer<FloatList, Float> accumulator = FloatList_Accumulator;
        final BinaryOperator<FloatList> combiner = FloatList_Combiner;

        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Float} elements into a primitive {@code float} array.
     *
     * <p>This collector efficiently converts a stream of {@code Float} objects into a
     * primitive {@code float[]} array, avoiding boxing overhead in the final result.
     * This is essential for performance in graphics and scientific applications.</p>
     *
     * <p>Elements are collected in encounter order. The collector internally uses a
     * {@code FloatList} for efficient accumulation.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert Float stream to primitive array
     * float[] array = Stream.of(1.0f, 2.0f, 3.0f)
     *     .collect(Collectors.toFloatArray());
     * // returns [1.0, 2.0, 3.0] as float[]
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Float} elements into a {@code float[]}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Float, ?, float[]> toFloatArray() {
        final Supplier<FloatList> supplier = Suppliers.ofFloatList();
        final BiConsumer<FloatList, Float> accumulator = FloatList_Accumulator;
        final BinaryOperator<FloatList> combiner = FloatList_Combiner;
        final Function<FloatList, float[]> finisher = FloatArray_Finisher;

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Double} elements into a {@code DoubleList}.
     *
     * <p>This collector is optimized for primitive double values, storing them in a
     * specialized list implementation that stores primitive values directly. The {@code DoubleList}
     * provides efficient storage and access for double-precision floating-point values.</p>
     *
     * <p>Elements are collected in encounter order. This is useful for high-precision
     * numeric calculations where double precision is required.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect doubles efficiently
     * DoubleList doubles = Stream.of(1.5, 2.5, 3.5)
     *     .collect(Collectors.toDoubleList());
     * // returns [1.5, 2.5, 3.5] in DoubleList
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Double} elements into a {@code DoubleList}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Double, ?, DoubleList> toDoubleList() {
        final Supplier<DoubleList> supplier = Suppliers.ofDoubleList();
        final BiConsumer<DoubleList, Double> accumulator = DoubleList_Accumulator;
        final BinaryOperator<DoubleList> combiner = DoubleList_Combiner;

        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Double} elements into a primitive {@code double} array.
     *
     * <p>This collector efficiently converts a stream of {@code Double} objects into a
     * primitive {@code double[]} array, avoiding boxing overhead in the final result.
     * This is essential for performance in scientific and financial calculations.</p>
     *
     * <p>Elements are collected in encounter order. The collector internally uses a
     * {@code DoubleList} for efficient accumulation.</p>
     *
     * <p>Input wrapper values are unboxed during accumulation. A {@code null} input
     * element causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert Double stream to primitive array
     * double[] array = Stream.of(1.1, 2.2, 3.3)
     *     .collect(Collectors.toDoubleArray());
     * // returns [1.1, 2.2, 3.3] as double[]
     * }</pre>
     *
     * @return a {@code Collector} which collects {@code Double} elements into a {@code double[]}
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static Collector<Double, ?, double[]> toDoubleArray() {
        final Supplier<DoubleList> supplier = Suppliers.ofDoubleList();
        final BiConsumer<DoubleList, Double> accumulator = DoubleList_Accumulator;
        final BinaryOperator<DoubleList> combiner = DoubleList_Combiner;
        final Function<DoubleList, double[]> finisher = DoubleArray_Finisher;

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    // Use the NONE sentinel to distinguish "no element yet" from "element present (possibly null)".
    // Defer wrapping until after duplicate detection, including when the first element is null.
    private static final Supplier<Holder<Object>> onlyOne_supplier = () -> Holder.of(NONE);

    private static final BiConsumer<Holder<Object>, Object> onlyOne_accumulator = (holder, val) -> {
        if (holder.value() != NONE) {
            throw onlyOneTooManyElements(holder.value(), val);
        }

        holder.setValue(val);
    };

    private static final BinaryOperator<Holder<Object>> onlyOne_combiner = (t, u) -> {
        if (t.value() != NONE && u.value() != NONE) {
            throw onlyOneTooManyElements(t.value(), u.value());
        }

        return t.value() != NONE ? t : u;
    };

    // deep review 2026-12-04 G07: the message of Stream.onlyOne / Seq.onlyOne, each element's string form abbreviated to
    // MAX_ELEMENT_LENGTH_IN_ERROR_MSG characters (an element's toString() is arbitrary user data and may be huge or
    // multi-line); r175 said only "More than one element".
    private static TooManyElementsException onlyOneTooManyElements(final Object first, final Object second) {
        return new TooManyElementsException("There are at least two elements: " + onlyOneElementInMessage(first) + ", " + onlyOneElementInMessage(second));
    }

    @SuppressWarnings("removal")
    private static String onlyOneElementInMessage(final Object element) {
        String description;
        try {
            description = N.toString(element);
        } catch (final ThreadDeath | VirtualMachineError fatal) {
            throw fatal;
        } catch (final Throwable e) { // NOSONAR: user formatting can throw an AssertionError while reporting a duplicate
            description = Objects.toIdentityString(element);
        }

        return Strings.abbreviate(description, MAX_ELEMENT_LENGTH_IN_ERROR_MSG);
    }

    private static final Function<Holder<Object>, Optional<Object>> onlyOne_finisher = h -> h.value() == NONE ? Optional.empty() : Optional.of(h.value());

    /**
     * Returns a {@code Collector} that returns the only collected element, if one is present,
     * wrapped in an {@code Optional}.
     *
     * <p>This collector throws a {@code TooManyElementsException} if more than one element
     * is encountered in the stream. It returns an empty {@code Optional} if the stream
     * is empty. A sole {@code null} element causes a {@link NullPointerException}.
     * This is useful for operations
     * where you expect at most one result.</p>
     *
     * <p>This collector enforces uniqueness and is suitable for queries that should return
     * a single result or no result at all.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Stream with exactly one element returns it
     * Optional<Integer> single = Stream.of(42)
     *     .collect(Collectors.onlyOne());
     * // returns Optional[42]
     *
     * // Empty stream returns Optional.empty()
     * Optional<Integer> empty = Stream.<Integer>empty()
     *     .collect(Collectors.onlyOne());
     * // returns Optional.empty
     *
     * // Throws TooManyElementsException if multiple matches found
     * Stream.of(1, 2, 3).collect(Collectors.onlyOne()); // throws TooManyElementsException
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link TooManyElementsException} if more than one element is collected.
     * Its message names two elements, using the class name and identity hash code for an element whose formatting
     * fails with a nonfatal throwable. Each description is abbreviated to at most 128 characters.</p>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects the single element into an {@code Optional}
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, Optional<T>> onlyOne() {
        final Supplier<Holder<T>> supplier = (Supplier) onlyOne_supplier;
        final BiConsumer<Holder<T>, T> accumulator = (BiConsumer) onlyOne_accumulator;
        final BinaryOperator<Holder<T>> combiner = (BinaryOperator) onlyOne_combiner;
        final Function<Holder<T>, Optional<T>> finisher = (Function) onlyOne_finisher;

        return create(supplier, accumulator, combiner, finisher, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that returns the only element matching the given
     * predicate, if one is present, wrapped in an {@code Optional}.
     *
     * <p>This collector filters elements using the provided predicate, then returns the
     * single matching element if present. It throws a {@code TooManyElementsException} if
     * more than one element matches the predicate. It returns an empty {@code Optional} if
     * no elements match. A sole matching {@code null} element causes a {@link NullPointerException}.</p>
     *
     * <p>This is a combination of filtering and the onlyOne collector, useful for
     * finding a unique element matching specific criteria.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the only even number in a specific range
     * Optional<Integer> onlyEven = Stream.of(1, 3, 4, 5, 7)
     *     .collect(Collectors.onlyOne(n -> n % 2 == 0));
     * // returns Optional[4]
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link TooManyElementsException} if more than one element matches the predicate.
     * The two matching elements are described as in {@link #onlyOne()}, including the 128-character limit per element.</p>
     *
     * @param <T> the type of input elements
     * @param predicate a predicate to apply to elements
     * @return a {@code Collector} which collects the single matching element into an {@code Optional}
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public static <T> Collector<T, ?, Optional<T>> onlyOne(final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        final Collector<T, ?, Optional<T>> downstream = onlyOne();

        return filtering(predicate, downstream);
    }

    private static final Supplier<Holder<Object>> first_last_supplier = () -> Holder.of(NONE);

    private static final BiConsumer<Holder<Object>, Object> first_accumulator = (holder, val) -> {
        if (holder.value() == NONE) {
            holder.setValue(val);
        }
    };

    private static final BiConsumer<Holder<Object>, Object> last_accumulator = Holder::setValue;

    private static final BinaryOperator<Holder<Object>> first_last_combiner = (t, u) -> {
        if (t.value() != NONE && u.value() != NONE) {
            throw new UnsupportedOperationException("The 'first' and 'last' collectors can only be used with sequential streams"); //NOSONAR
        }

        return t.value() != NONE ? t : u;
    };

    private static final Function<Holder<Object>, Optional<Object>> first_last_finisher = t -> t.value() == NONE ? Optional.empty() : Optional.of(t.value());

    /**
     * Returns a {@code Collector} that collects the first element of a sequential stream
     * into an {@code Optional}.
     *
     * <p>This collector captures the first element encountered in the stream. If the stream
     * is empty, it returns an empty {@code Optional}. This collector is designed for
     * sequential streams only. Its combiner throws an {@code UnsupportedOperationException}
     * when two nonempty partial results are combined, so parallel use is unsupported even
     * though an empty or otherwise unsplit parallel reduction might happen to complete.
     * If the first element is {@code null}, collection throws a {@link NullPointerException}.</p>
     *
     * <p>Note that this is different from {@code findFirst()} as it's implemented as a
     * collector and can be combined with other collectors.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get the first element as a collector
     * Optional<String> first = Stream.of("a", "b", "c")
     *     .collect(Collectors.first());
     * // returns Optional[a]
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link UnsupportedOperationException} if a reduction combines two nonempty partial results.</p>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects the first element into an {@code Optional}
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, Optional<T>> first() {
        final Supplier<Holder<T>> supplier = (Supplier) first_last_supplier;
        final BiConsumer<Holder<T>, T> accumulator = (BiConsumer) first_accumulator;
        final BinaryOperator<Holder<T>> combiner = (BinaryOperator) first_last_combiner;
        final Function<Holder<T>, Optional<T>> finisher = (Function) first_last_finisher;

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that collects the last element of a sequential stream
     * into an {@code Optional}.
     *
     * <p>This collector captures the last element encountered in the stream. If the stream
     * is empty, it returns an empty {@code Optional}. This collector is designed for
     * sequential streams only. Its combiner throws an {@code UnsupportedOperationException}
     * when two nonempty partial results are combined, so parallel use is unsupported even
     * though an empty or otherwise unsplit parallel reduction might happen to complete.
     * If the last element is {@code null}, collection throws a {@link NullPointerException}.</p>
     *
     * <p>Each element encountered replaces the previous one, so the final result is
     * the last element in encounter order.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get the last element as a collector
     * Optional<String> last = Stream.of("a", "b", "c")
     *     .collect(Collectors.last());
     * // returns Optional[c]
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link UnsupportedOperationException} if a reduction combines two nonempty partial results.</p>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which collects the last element into an {@code Optional}
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, Optional<T>> last() {
        final Supplier<Holder<T>> supplier = (Supplier) first_last_supplier;
        final BiConsumer<Holder<T>, T> accumulator = (BiConsumer) last_accumulator;
        final BinaryOperator<Holder<T>> combiner = (BinaryOperator) first_last_combiner;
        final Function<Holder<T>, Optional<T>> finisher = (Function) first_last_finisher;

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that collects the first n elements of a sequential stream
     * into a {@code List}.
     *
     * <p>This collector captures up to the first n elements encountered in the stream.
     * If the stream contains fewer than n elements, all elements are collected. This
     * collector is designed for sequential streams only. Its combiner throws an
     * {@code UnsupportedOperationException} when two nonempty partial results are combined,
     * so parallel use is unsupported even though an empty or otherwise unsplit parallel
     * reduction might happen to complete.</p>
     *
     * <p>Once {@code n} elements have been collected, subsequent elements are ignored.
     * As with any collector, this does not short-circuit traversal of the source.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get the first 3 elements
     * List<Integer> firstThree = Stream.of(1, 2, 3, 4, 5)
     *     .collect(Collectors.first(3));
     * // returns [1, 2, 3]
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link UnsupportedOperationException} if a reduction combines two nonempty partial results.</p>
     *
     * @param <T> the type of input elements
     * @param n the maximum number of elements to collect
     * @return a {@code Collector} which collects the first n elements into a {@code List}
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public static <T> Collector<T, ?, List<T>> first(final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        final Supplier<List<T>> supplier = () -> new ArrayList<>(Math.min(16, n));

        final BiConsumer<List<T>, T> accumulator = (c, t) -> {
            if (c.size() < n) {
                c.add(t);
            }
        };

        final BinaryOperator<List<T>> combiner = (a, b) -> {
            if (N.notEmpty(a) && N.notEmpty(b)) {
                throw new UnsupportedOperationException("The 'first' and 'last' collectors can only be used with sequential streams");
            }

            return a.size() > 0 ? a : b;
        };

        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that collects the last n elements of a sequential stream
     * into a {@code List}.
     *
     * <p>This collector maintains a sliding window of the last n elements encountered.
     * It keeps them in a circular buffer of at most {@code n} slots that grows as elements
     * arrive (a large {@code n} does not pre-allocate a large array) and overwrites the oldest
     * element once full; {@code null} elements are collected like any other. The result is a
     * new {@code List} holding the retained elements in encounter order.</p>
     *
     * <p>This collector is designed for sequential streams only. Its combiner throws an
     * {@code UnsupportedOperationException} when two nonempty partial results are combined,
     * so parallel use is unsupported even though an empty or otherwise unsplit parallel
     * reduction might happen to complete.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get the last 3 elements
     * List<Integer> lastThree = Stream.of(1, 2, 3, 4, 5)
     *     .collect(Collectors.last(3));
     * // returns [3, 4, 5]
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link UnsupportedOperationException} if a reduction combines two nonempty partial results.</p>
     *
     * @param <T> the type of input elements
     * @param n the maximum number of elements to collect
     * @return a {@code Collector} which collects the last n elements into a {@code List}
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public static <T> Collector<T, ?, List<T>> last(final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        final Supplier<LastWindow<T>> supplier = () -> new LastWindow<>(n);
        final BinaryOperator<LastWindow<T>> combiner = (a, b) -> {
            if (a.size > 0 && b.size > 0) {
                throw new UnsupportedOperationException("The 'first' and 'last' collectors can only be used with sequential streams");
            }

            return b.size == 0 ? a : b;
        };

        return create(supplier, LastWindow::add, combiner, LastWindow::toList, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that concatenates the input elements into a {@code String}.
     *
     * <p>This collector concatenates all elements directly without any delimiter between them.
     * It's equivalent to calling {@code joining("", "", "")}. The elements are converted
     * to strings by {@link N#toString(Object)}: an array is rendered by its contents (e.g. {@code [1, 2]})
     * and {@code null} as {@code "null"}.</p>
     *
     * <p>This is useful for simple string concatenation where no formatting is needed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate characters into a string
     * String result = Stream.of("H", "e", "l", "l", "o")
     *     .collect(Collectors.joining());
     * // returns "Hello"
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which concatenates input elements into a {@code String}
     */
    public static <T> Collector<T, ?, String> joining() {
        return joining("", "", "");
    }

    /**
     * Returns a {@code Collector} that concatenates the input elements, separated by
     * the specified delimiter, into a {@code String}.
     *
     * <p>This collector joins elements with the specified delimiter between each element.
     * No prefix or suffix is added to the result. The elements are converted to strings
     * by {@link N#toString(Object)}: an array is rendered by its contents (e.g. {@code [1, 2]})
     * and {@code null} as {@code "null"}.</p>
     *
     * <p>This is one of the most commonly used string collectors for creating
     * comma-separated values, space-separated words, etc.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create comma-separated values
     * String csv = Stream.of("apple", "banana", "orange")
     *     .collect(Collectors.joining(", "));
     * // returns "apple, banana, orange"
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param delimiter the delimiter to be used between each element
     * @return a {@code Collector} which concatenates input elements, separated by the
     *         specified delimiter, into a {@code String}
     * @throws IllegalArgumentException if {@code delimiter} is {@code null}.
     */
    public static <T> Collector<T, ?, String> joining(final CharSequence delimiter) throws IllegalArgumentException {
        return joining(delimiter, "", "");
    }

    /**
     * Returns a {@code Collector} that concatenates the input elements, separated by the
     * specified delimiter, with the specified prefix and suffix, into a {@code String}.
     *
     * <p>This collector provides full control over the string joining process. Elements
     * are joined with the delimiter between each element, and the entire result is
     * wrapped with the specified prefix and suffix.</p>
     *
     * <p>The collector uses a {@code Joiner} internally. Elements are converted to strings by
     * {@link N#toString(Object)}: an array is rendered by its contents (e.g. {@code [1, 2]})
     * and {@code null} as {@code "null"}.</p>
     *
     * <p>The delimiter, prefix, and suffix are converted to immutable {@code String}
     * snapshots when this method is called. Later mutations of a supplied mutable
     * {@code CharSequence} therefore do not change the collector's formatting.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a formatted list
     * String list = Stream.of("apple", "banana", "orange")
     *     .collect(Collectors.joining(", ", "[", "]"));
     * // returns "[apple, banana, orange]"
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param delimiter the delimiter to be used between each element
     * @param prefix the sequence of characters to be used at the beginning
     * @param suffix the sequence of characters to be used at the end
     * @return a {@code Collector} which concatenates input elements, separated by the
     *         specified delimiter, into a {@code String} with the specified prefix and suffix
     * @throws IllegalArgumentException if {@code delimiter}, {@code prefix}, or {@code suffix} is {@code null}.
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static <T> Collector<T, ?, String> joining(final CharSequence delimiter, final CharSequence prefix, final CharSequence suffix)
            throws IllegalArgumentException {
        N.checkArgNotNull(delimiter, cs.delimiter);
        N.checkArgNotNull(prefix, cs.prefix);
        N.checkArgNotNull(suffix, cs.suffix);

        // Snapshot mutable CharSequence arguments once. Every parallel accumulation container
        // must use the same formatting configuration even if a caller later mutates an argument.
        final String delimiterString = delimiter.toString();
        final String prefixString = prefix.toString();
        final String suffixString = suffix.toString();

        @SuppressWarnings("resource")
        final Supplier<Joiner> supplier = () -> Joiner.with(delimiterString, prefixString, suffixString);

        final BiConsumer<Joiner, Object> accumulator = Joiner_Accumulator;
        final BinaryOperator<Joiner> combiner = Joiner_Combiner;
        final Function<Joiner, String> finisher = Joiner_Finisher;

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} which passes only those elements to the specified
     * downstream collector which match the given predicate.
     *
     * <p>This collector acts as a filter in the collection process. Only elements that
     * satisfy the predicate are passed to the downstream collector. It is most useful as a
     * downstream collector: unlike filtering the stream first, a {@code groupingBy} group whose
     * elements are all rejected still appears in the result, mapped to the downstream collector's
     * empty result.</p>
     *
     * <p>The characteristics of the returned collector are inherited from the downstream
     * collector. This behaves like the JDK 9+ {@code filtering} collector.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect only even numbers to a list
     * List<Integer> evens = Stream.of(1, 2, 3, 4, 5, 6)
     *     .collect(Collectors.filtering(n -> n % 2 == 0, Collectors.toList()));
     * // returns [2, 4, 6]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <A> intermediate accumulation type of the downstream collector
     * @param <R> result type of collector
     * @param predicate a filter function to be applied to the input elements
     * @param downstream a collector which will accept filtered values
     * @return a collector which applies the predicate to the input elements and provides
     *         the elements for which predicate returned {@code true} to the downstream collector
     * @throws IllegalArgumentException if {@code predicate} or {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} (or its finisher, unless {@code downstream} has the {@code IDENTITY_FINISH} characteristic) is {@code null}.
     * @see #filteringToList(Predicate)
     */
    public static <T, A, R> Collector<T, ?, R> filtering(final Predicate<? super T> predicate, final Collector<? super T, A, R> downstream)
            throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);
        N.checkArgNotNull(downstream, cs.downstream);

        final BiConsumer<A, ? super T> downstreamAccumulator = downstream.accumulator();

        final BiConsumer<A, T> accumulator = (a, t) -> {
            if (predicate.test(t)) {
                downstreamAccumulator.accept(a, t);
            }
        };

        return withAccumulator(downstream, accumulator);
    }

    /**
     * Returns a {@code Collector} which filters input elements by the supplied predicate,
     * collecting them to a {@code List}.
     *
     * <p>This is a convenience method that combines filtering with collecting to a list.
     * It behaves like {@code filtering(predicate, Collectors.toList())}. Only elements
     * that satisfy the predicate are included in the resulting list.</p>
     *
     * <p>There are no guarantees on the type, mutability, serializability, or
     * thread-safety of the {@code List} returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Filter and collect positive numbers
     * List<Integer> positives = Stream.of(-1, 2, -3, 4, -5, 6)
     *     .collect(Collectors.filteringToList(n -> n > 0));
     * // returns [2, 4, 6]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param predicate a filter function to be applied to the input elements
     * @return a collector which applies the predicate to the input elements and collects
     *         the elements for which predicate returned {@code true} to the {@code List}
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #filtering(Predicate, Collector)
     */
    @Beta
    public static <T> Collector<T, ?, List<T>> filteringToList(final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        final Collector<? super T, ?, List<T>> downstream = Collectors.toList();

        return filtering(predicate, downstream);
    }

    /**
     * Returns a {@code Collector} that applies a mapping function to each input element
     * before accumulation by the downstream collector.
     *
     * <p>This collector transforms each element using the provided mapper function before
     * passing it to the downstream collector. This is useful for transforming elements
     * during the collection process without modifying the original stream.</p>
     *
     * <p>The mapper is applied to each element as it is accumulated. On a whole stream this is
     * equivalent to mapping the stream first; the collector form is most useful as a downstream
     * collector of a multi-level reduction such as {@code groupingBy} or {@code partitioningBy}.
     * The characteristics of the returned collector are inherited from the downstream collector.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect string lengths to a list
     * List<Integer> lengths = Stream.of("apple", "banana", "orange")
     *     .collect(Collectors.mapping(String::length, Collectors.toList()));
     * // returns [5, 6, 6]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <U> type of elements accepted by the downstream collector
     * @param <A> intermediate accumulation type of the downstream collector
     * @param <R> result type of collector
     * @param mapper a function to be applied to the input elements
     * @param downstream a collector which will accept mapped values
     * @return a collector which applies the mapping function to the input elements and
     *         provides the mapped results to the downstream collector
     * @throws IllegalArgumentException if {@code mapper} or {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} (or its finisher, unless {@code downstream} has the {@code IDENTITY_FINISH} characteristic) is {@code null}.
     * @see #mappingToList(Function)
     */
    public static <T, U, A, R> Collector<T, ?, R> mapping(final Function<? super T, ? extends U> mapper, final Collector<? super U, A, R> downstream)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);
        N.checkArgNotNull(downstream, cs.downstream);

        final BiConsumer<A, ? super U> downstreamAccumulator = downstream.accumulator();

        final BiConsumer<A, T> accumulator = (a, t) -> downstreamAccumulator.accept(a, mapper.apply(t));

        return withAccumulator(downstream, accumulator);
    }

    /**
     * Returns a {@code Collector} that applies a mapping function to each input element
     * and collects the results to a {@code List}.
     *
     * <p>This is a convenience method that combines mapping with collecting to a list.
     * It behaves like {@code mapping(mapper, Collectors.toList())}. Each element is
     * transformed by the mapper function and the results are collected into a list.</p>
     *
     * <p>There are no guarantees on the type, mutability, serializability, or
     * thread-safety of the {@code List} returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Extract and collect first characters
     * List<Character> firstChars = Stream.of("apple", "banana", "cherry")
     *     .collect(Collectors.mappingToList(s -> s.charAt(0)));
     * // returns ['a', 'b', 'c']
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <U> the type of the mapped elements
     * @param mapper a function to be applied to the input elements
     * @return a collector which applies the mapping function to the input elements and
     *         collects the mapped results to a {@code List}
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #mapping(Function, Collector)
     */
    @Beta
    public static <T, U> Collector<T, ?, List<U>> mappingToList(final Function<? super T, ? extends U> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        return Collectors.mapping(mapper, Collectors.<U> toList());
    }

    /**
     * Returns a {@code Collector} that applies a flat mapping function to each input
     * element and accumulates the elements of the resulting streams.
     *
     * <p>This collector is similar to {@code flatMap} but operates during the collection
     * phase. The mapper function returns a {@code Stream} for each input element, and
     * all elements from these streams are accumulated by the downstream collector.</p>
     *
     * <p>The streams returned by the mapper function are automatically closed after
     * their elements have been consumed. A {@code null} stream is treated as empty.
     * This ensures proper resource management.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Flatten nested lists during collection
     * List<Integer> flattened = Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4))
     *     .collect(Collectors.flatMapping(list -> Stream.of(list), Collectors.toList()));
     * // returns [1, 2, 3, 4]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <U> type of elements accepted by the downstream collector
     * @param <A> intermediate accumulation type of the downstream collector
     * @param <R> result type of collector
     * @param mapper a function to be applied to the input elements, which returns a stream
     *               of results
     * @param downstream a collector which will accept elements of the streams returned by mapper
     * @return a collector which applies the flat mapping function to the input elements and
     *         provides the elements of the resulting streams to the downstream collector
     * @throws IllegalArgumentException if {@code mapper} or {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} (or its finisher, unless {@code downstream} has the {@code IDENTITY_FINISH} characteristic) is {@code null}.
     * @see #flatMappingToList(Function)
     */
    public static <T, U, A, R> Collector<T, ?, R> flatMapping(final Function<? super T, ? extends Stream<? extends U>> mapper,
            final Collector<? super U, A, R> downstream) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);
        N.checkArgNotNull(downstream, cs.downstream);

        final BiConsumer<A, ? super U> downstreamAccumulator = downstream.accumulator();

        final BiConsumer<A, T> accumulator = (a, t) -> {
            @SuppressWarnings("resource")
            final Stream<? extends U> stream = mapper.apply(t);

            try {
                final ObjIterator<? extends U> iter = StreamBase.iterate(stream);

                while (iter.hasNext()) {
                    downstreamAccumulator.accept(a, iter.next());
                }
            } catch (final Throwable e) {
                // Preserve the traversal failure even when a close handler throws the same instance.
                if (stream != null) {
                    stream.closeAfterFailure(e);
                }

                throw e;
            } finally {
                if (stream != null) {
                    stream.close();
                }
            }
        };

        return withAccumulator(downstream, accumulator);
    }

    /**
     * Returns a {@code Collector} that applies a flat mapping function to each input
     * element and collects all resulting elements to a {@code List}.
     *
     * <p>This is a convenience method that combines flat mapping with collecting to a list.
     * It behaves like {@code flatMapping(mapper, Collectors.toList())}. Each element is
     * transformed into a stream by the mapper function, and all elements from all streams
     * are collected into a single list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Split strings into characters and collect
     * List<Character> chars = Stream.of("abc", "def")
     *     .collect(Collectors.flatMappingToList(
     *         s -> Stream.of(s.toCharArray())));
     * // returns ['a', 'b', 'c', 'd', 'e', 'f']
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <U> the type of elements in the streams returned by mapper
     * @param mapper a function to be applied to the input elements, which returns a stream
     *               of results
     * @return a collector which applies the flat mapping function to the input elements and
     *         collects all resulting elements to a {@code List}
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #flatMapping(Function, Collector)
     */
    @Beta
    public static <T, U> Collector<T, ?, List<U>> flatMappingToList(final Function<? super T, ? extends Stream<? extends U>> mapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        return flatMapping(mapper, Collectors.<U> toList());
    }

    /**
     * Returns a {@code Collector} that applies a flat mapping function returning collections
     * to each input element and accumulates all elements from the resulting collections.
     *
     * <p>This collector is similar to {@code flatMapping} but works with {@code Collection}
     * instead of {@code Stream}. This can be more efficient when the mapper function
     * already returns collections, avoiding the overhead of stream creation.</p>
     *
     * <p>Null or empty collections returned by the mapper are treated as empty and don't
     * contribute any elements to the downstream collector.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Flatten a map's values
     * Map<String, List<Integer>> map = new LinkedHashMap<>();
     * map.put("a", Arrays.asList(1, 2));
     * map.put("b", Arrays.asList(3, 4));
     * List<Integer> values = map.entrySet().stream()
     *     .collect(Collectors.flatmapping(Map.Entry::getValue, Collectors.toList()));
     * // returns [1, 2, 3, 4]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <U> type of elements in collections returned by mapper
     * @param <A> intermediate accumulation type of the downstream collector
     * @param <R> result type of collector
     * @param mapper a function to be applied to the input elements, which returns a
     *               collection of results
     * @param downstream a collector which will accept elements of the collections returned
     *                   by mapper
     * @return a collector which applies the flat mapping function to the input elements and
     *         provides the elements of the resulting collections to the downstream collector
     * @throws IllegalArgumentException if {@code mapper} or {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} (or its finisher, unless {@code downstream} has the {@code IDENTITY_FINISH} characteristic) is {@code null}.
     * @see #flatmappingToList(Function)
     */
    public static <T, U, A, R> Collector<T, ?, R> flatmapping(final Function<? super T, ? extends Collection<? extends U>> mapper, // NOSONAR
            final Collector<? super U, A, R> downstream) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);
        N.checkArgNotNull(downstream, cs.downstream);

        final BiConsumer<A, ? super U> downstreamAccumulator = downstream.accumulator();

        final BiConsumer<A, T> accumulator = (a, t) -> {
            final Collection<? extends U> c = mapper.apply(t);

            if (N.notEmpty(c)) {
                for (final U u : c) {
                    downstreamAccumulator.accept(a, u);
                }
            }
        };

        return withAccumulator(downstream, accumulator);
    }

    /**
     * Returns a {@code Collector} that applies a flat mapping function returning collections
     * and collects all resulting elements to a {@code List}.
     *
     * <p>This is a convenience method that combines flat mapping of collections with
     * collecting to a list. Each element is transformed into a collection by the mapper
     * function, and all elements from all collections are collected into a single list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect all tags from multiple posts
     * List<Post> posts = getPosts();
     * List<String> allTags = posts.stream()
     *     .collect(Collectors.flatmappingToList(Post::getTags));
     * // Collects all tags from all posts into a single list
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <U> the type of elements in collections returned by mapper
     * @param mapper a function to be applied to the input elements, which returns a
     *               collection of results
     * @return a collector which applies the flat mapping function to the input elements and
     *         collects all resulting elements to a {@code List}
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #flatmapping(Function, Collector)
     */
    @Beta
    public static <T, U> Collector<T, ?, List<U>> flatmappingToList(final Function<? super T, ? extends Collection<? extends U>> mapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        // NOSONAR
        return flatmapping(mapper, Collectors.<U> toList());
    }

    /**
     * Returns a {@code Collector} that performs an additional finishing transformation
     * on the results of another collector.
     *
     * <p>This collector adapts a downstream collector to perform an additional finishing
     * transformation. After the downstream collector finishes its operation, the finisher
     * function is applied to transform the result. This is useful for post-processing
     * collected data.</p>
     *
     * <p>The characteristics of the returned collector are derived from the downstream
     * collector, with only {@code IDENTITY_FINISH} removed. In particular, a concurrent
     * downstream collector remains concurrent because the additional finisher runs only
     * after accumulation has completed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect to a list then get its size
     * Integer count = Stream.of("a", "b", "c")
     *     .collect(Collectors.collectingAndThen(
     *         Collectors.toList(),
     *         List::size));
     * // returns 3
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <A> intermediate accumulation type of the downstream collector
     * @param <R> result type of the downstream collector
     * @param <RR> result type of the resulting collector
     * @param downstream a collector
     * @param finisher a function to be applied to the final result of the downstream collector
     * @return a collector which performs the action of the downstream collector, followed by
     *         an additional finishing step
     * @throws IllegalArgumentException if {@code downstream} or {@code finisher} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     */
    public static <T, A, R, RR> Collector<T, A, RR> collectingAndThen(final Collector<? super T, A, R> downstream,
            final Function<? super R, ? extends RR> finisher) throws IllegalArgumentException {
        N.checkArgNotNull(downstream, cs.downstream);
        N.checkArgNotNull(finisher, cs.finisher);

        Set<Characteristics> characteristics = characteristicsOrEmpty(downstream);
        final Function<A, R> downstreamFinisher = downstreamFinisher(downstream, characteristics);

        final Function<A, RR> thenFinisher = t -> finisher.apply(downstreamFinisher.apply(t));

        if (characteristics.contains(Characteristics.IDENTITY_FINISH)) {
            // A private copy that create(..) only reads (it builds the collector's own set from it).
            characteristics = EnumSet.copyOf(characteristics);
            characteristics.remove(Characteristics.IDENTITY_FINISH);
        }

        return create(downstream.supplier(), downstream.accumulator(), downstream.combiner(), thenFinisher, characteristics);
    }

    /**
     * Returns a {@code Collector} that wraps the result in an {@code Optional}, returning
     * an empty {@code Optional} if no elements were collected.
     *
     * <p>This collector tracks whether any elements were accumulated and returns an
     * empty {@code Optional} if the stream was empty, or an {@code Optional} containing
     * the collected result otherwise. If the downstream finisher returns {@code null},
     * collection throws a {@link NullPointerException}. This is useful when you want to distinguish
     * between an empty collection result and no elements being processed.</p>
     *
     * <p>Presence is based on whether this wrapper receives an input element, not on whether
     * the downstream collector retains that element. To make a rejected element count as absent,
     * place {@link #filtering(Predicate, Collector)} outside this collector.</p>
     *
     * <p>The returned collector inherits the downstream collector's characteristics except
     * {@link Characteristics#IDENTITY_FINISH IDENTITY_FINISH} and
     * {@link Characteristics#CONCURRENT CONCURRENT}, which are always removed: an extra
     * finisher is applied, and the seen-an-element flag is tracked per accumulation container.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // returns Optional.empty() for empty stream
     * Optional<List<String>> result = Stream.<String>empty()
     *     .collect(Collectors.collectingOrEmpty(Collectors.toList()));
     * // returns Optional.empty()
     *
     * // returns Optional.empty() when no elements reach the collector
     * Optional<List<String>> filtered = Stream.of("a", "b", "c")
     *     .filter(s -> s.length() > 5)
     *     .collect(Collectors.collectingOrEmpty(Collectors.toList()));
     * // returns Optional.empty() (no elements were accumulated)
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <A> intermediate accumulation type of the collector
     * @param <R> result type of the collector
     * @param collector the downstream collector
     * @return a collector which returns an {@code Optional} of the collected result,
     *         or empty if no elements were collected
     * @throws IllegalArgumentException if {@code collector} is {@code null}, or if its supplier, accumulator or combiner is {@code null}.
     */
    @Beta
    public static <T, A, R> Collector<T, ?, Optional<R>> collectingOrEmpty(final Collector<? super T, A, R> collector) throws IllegalArgumentException {
        N.checkArgNotNull(collector, cs.collector);

        return collectingWithPresence(collector, Optional::of, Optional::empty);
    }

    /**
     * Returns a {@code Collector} that uses a default value when no elements are collected.
     *
     * <p>This collector tracks whether any elements were accumulated. If no elements
     * were collected, it returns the specified default value instead of the collector's
     * normal empty result. This is useful for providing fallback values.</p>
     *
     * <p>The returned collector inherits the downstream collector's characteristics except
     * {@link Characteristics#IDENTITY_FINISH IDENTITY_FINISH} and
     * {@link Characteristics#CONCURRENT CONCURRENT}, which are always removed: an extra
     * finisher is applied, and the seen-an-element flag is tracked per accumulation container.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Returns default list when stream is empty
     * List<String> result = Stream.<String>empty()
     *     .collect(Collectors.collectingOrDefaultIfEmpty(
     *         Collectors.toList(),
     *         Arrays.asList("default")));
     * // returns ["default"]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <A> intermediate accumulation type of the collector
     * @param <R> result type of the collector
     * @param collector the downstream collector
     * @param defaultForEmpty the default value to return if no elements are collected
     * @return a collector which returns the collected result, or the default value if
     *         no elements were collected
     * @throws IllegalArgumentException if {@code collector} is {@code null}, or if its supplier, accumulator or combiner is {@code null}.
     */
    @Beta
    public static <T, A, R> Collector<T, ?, R> collectingOrDefaultIfEmpty(final Collector<? super T, A, R> collector, final R defaultForEmpty)
            throws IllegalArgumentException {
        return collectingOrElseGetIfEmpty(collector, () -> defaultForEmpty);
    }

    /**
     * Returns a {@code Collector} that uses a supplier to provide a default value when
     * no elements are collected.
     *
     * <p>This collector tracks whether any elements were accumulated. If no elements
     * were collected, it calls the supplier to get a default value instead of the
     * collector's normal empty result. The supplier is only called if needed, allowing
     * for lazy evaluation of the default.</p>
     *
     * <p>The returned collector inherits the downstream collector's characteristics except
     * {@link Characteristics#IDENTITY_FINISH IDENTITY_FINISH} and
     * {@link Characteristics#CONCURRENT CONCURRENT}, which are always removed: an extra
     * finisher is applied, and the seen-an-element flag is tracked per accumulation container.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Compute default only if needed
     * List<String> result = Stream.<String>empty()
     *     .collect(Collectors.collectingOrElseGetIfEmpty(
     *         Collectors.toList(),
     *         () -> loadDefaultsFromDatabase()));
     * // loadDefaultsFromDatabase() is only called because stream was empty
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <A> intermediate accumulation type of the collector
     * @param <R> result type of the collector
     * @param collector the downstream collector
     * @param defaultForEmpty a supplier for the default value if no elements are collected
     * @return a collector which returns the collected result, or the supplied default value
     *         if no elements were collected
     * @throws IllegalArgumentException if {@code collector} or {@code defaultForEmpty} is {@code null}, or if the supplier, accumulator or combiner of {@code collector} is {@code null}.
     */
    @Beta
    public static <T, A, R> Collector<T, ?, R> collectingOrElseGetIfEmpty(final Collector<? super T, A, R> collector,
            final Supplier<? extends R> defaultForEmpty) throws IllegalArgumentException {
        N.checkArgNotNull(collector, cs.collector);
        N.checkArgNotNull(defaultForEmpty, cs.defaultForEmpty);

        return collectingWithPresence(collector, Fn.<R> identity(), defaultForEmpty);
    }

    /**
     * The common body of {@link #collectingOrEmpty(Collector)} and {@link #collectingOrElseGetIfEmpty(Collector, Supplier)}:
     * wraps each accumulation container of {@code collector} with a flag recording whether an element was accumulated
     * into it, then finishes with {@code presentFinisher} applied to the downstream result, or with {@code absentResult}
     * when no element was accumulated. {@code IDENTITY_FINISH} and {@code CONCURRENT} are removed from the downstream
     * characteristics.
     */
    private static <T, A, R, RR> Collector<T, ?, RR> collectingWithPresence(final Collector<? super T, A, R> collector,
            final Function<? super R, ? extends RR> presentFinisher, final Supplier<? extends RR> absentResult) {
        final Supplier<A> downstreamSupplier = collector.supplier();
        final BiConsumer<A, ? super T> downstreamAccumulator = collector.accumulator();
        final BinaryOperator<A> downstreamCombiner = collector.combiner();
        checkDownstreamComponents(downstreamSupplier, downstreamAccumulator, downstreamCombiner);
        Set<Characteristics> characteristics = characteristicsOrEmpty(collector);
        final Function<A, R> downstreamFinisher = downstreamFinisher(collector, characteristics);

        // The accumulated-flag must live in the accumulation container, not in the collector:
        // a collector can be reused, and groupingBy creates one container per group.
        final Supplier<PresenceHolder<A>> supplier = () -> new PresenceHolder<>(downstreamSupplier.get());

        final BiConsumer<PresenceHolder<A>, T> newAccumulator = (a, t) -> {
            downstreamAccumulator.accept(a.value, t);
            a.present = true;
        };

        final BinaryOperator<PresenceHolder<A>> newCombiner = (a, b) -> {
            a.value = downstreamCombiner.apply(a.value, b.value);
            if (b.present) {
                a.present = true;
            }
            return a;
        };

        final Function<PresenceHolder<A>, RR> newFinisher = a -> {
            if (a.present) {
                return presentFinisher.apply(downstreamFinisher.apply(a.value));
            } else {
                return absentResult.get();
            }
        };

        if (characteristics.contains(Characteristics.IDENTITY_FINISH) || characteristics.contains(Characteristics.CONCURRENT)) {
            // A private copy that create(..) only reads (it builds the collector's own set from it).
            characteristics = EnumSet.copyOf(characteristics);
            characteristics.remove(Characteristics.IDENTITY_FINISH);
            characteristics.remove(Characteristics.CONCURRENT);
        }

        return create(supplier, newAccumulator, newCombiner, newFinisher, characteristics);
    }

    /**
     * Returns a {@code Collector} that throws {@code NoSuchElementException} when no
     * elements are collected.
     *
     * <p>This collector tracks whether any elements were accumulated. If no elements
     * were collected, it throws a {@code NoSuchElementException}. This is useful when
     * an empty result is an error condition.</p>
     *
     * <p>The returned collector inherits the downstream collector's characteristics except
     * {@link Characteristics#IDENTITY_FINISH IDENTITY_FINISH} and
     * {@link Characteristics#CONCURRENT CONCURRENT}, which are always removed: an extra
     * finisher is applied, and the seen-an-element flag is tracked per accumulation container.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collecting empty stream throws NoSuchElementException
     * List<String> result = Stream.of("a", "b", "c")
     *     .filter(s -> s.length() > 5)
     *     .collect(Collectors.collectingOrElseThrowIfEmpty(Collectors.toList()));
     * // throws NoSuchElementException
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NoSuchElementException} if no elements are collected.</p>
     *
     * @param <T> the type of the input elements
     * @param <A> intermediate accumulation type of the collector
     * @param <R> result type of the collector
     * @param collector the downstream collector
     * @return a collector which returns the collected result, or throws if no elements
     *         were collected
     * @throws IllegalArgumentException if {@code collector} is {@code null}, or if its supplier, accumulator or combiner is {@code null}.
     */
    @Beta
    public static <T, A, R> Collector<T, ?, R> collectingOrElseThrowIfEmpty(final Collector<? super T, A, R> collector) throws IllegalArgumentException {
        return collectingOrElseGetIfEmpty(collector, () -> {
            throw noSuchElementExceptionSupplier.get();
        });
    }

    /**
     * Returns a {@code Collector} that throws a custom exception when no elements are collected.
     *
     * <p>This collector tracks whether any elements were accumulated. If no elements
     * were collected, it throws the exception provided by the supplier. This allows
     * for custom error handling when empty results are not acceptable.</p>
     *
     * <p>The returned collector inherits the downstream collector's characteristics except
     * {@link Characteristics#IDENTITY_FINISH IDENTITY_FINISH} and
     * {@link Characteristics#CONCURRENT CONCURRENT}, which are always removed: an extra
     * finisher is applied, and the seen-an-element flag is tracked per accumulation container.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // throws custom exception if no valid data found
     * List<Data> result = dataStream
     *     .filter(Data::isValid)
     *     .collect(Collectors.collectingOrElseThrowIfEmpty(
     *         Collectors.toList(),
     *         () -> new DataNotFoundException("No valid data found")));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws the exception supplied by {@code exceptionSupplier} if no elements are collected. If {@code exceptionSupplier} returns {@code null}, throwing it causes {@link NullPointerException}.</p>
     *
     * @param <T> the type of the input elements
     * @param <A> intermediate accumulation type of the collector
     * @param <R> result type of the collector
     * @param collector the downstream collector
     * @param exceptionSupplier supplier for the exception to throw if no elements are collected
     * @return a collector which returns the collected result, or throws if no elements
     *         were collected
     * @throws IllegalArgumentException if {@code collector} or {@code exceptionSupplier} is {@code null}, or if the supplier, accumulator or combiner of {@code collector} is {@code null}.
     */
    @Beta
    public static <T, A, R> Collector<T, ?, R> collectingOrElseThrowIfEmpty(final Collector<? super T, A, R> collector,
            final Supplier<? extends RuntimeException> exceptionSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(collector, cs.collector);
        N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

        return collectingOrElseGetIfEmpty(collector, () -> {
            throw exceptionSupplier.get();
        });
    }

    /**
     * Returns a {@code Collector} which collects distinct elements into a {@code List}
     * based on a key extraction function.
     *
     * <p>This collector maintains the first occurrence of each distinct key. Elements
     * are considered distinct if their extracted keys are equal according to
     * {@code Object.equals()}. For ordered streams, the first element with each distinct
     * key is preserved. Array keys therefore use identity equality, unlike the deep array
     * equality of abacus {@link Stream#distinctBy(Function)}.</p>
     *
     * <p>This operation is equivalent to mapping elements to their keys, deduplicating,
     * then collecting the corresponding elements to a list, but is implemented as a
     * single collector pass.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Keep first person of each age
     * List<Person> distinctByAge = people.stream()
     *     .collect(Collectors.distinctByToList(Person::getAge));
     * // If multiple people have the same age, only the first is kept
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param keyMapper a function which classifies input elements
     * @return a collector which collects distinct elements to the {@code List}
     * @throws IllegalArgumentException if {@code keyMapper} is {@code null}.
     */
    public static <T> Collector<T, ?, List<T>> distinctByToList(final Function<? super T, ?> keyMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);

        final Supplier<Map<Object, Object>> mapSupplier = Suppliers.ofLinkedHashMap();

        // Store NONE for null elements so putIfAbsent distinguishes a stored null element from an absent key in a single lookup.
        final BiConsumer<Map<Object, Object>, T> accumulator = (map, t) -> map.putIfAbsent(keyMapper.apply(t), t == null ? NONE : t);

        final BinaryOperator<Map<Object, Object>> combiner = (a, b) -> {
            for (final Map.Entry<Object, Object> entry : b.entrySet()) {
                a.putIfAbsent(entry.getKey(), entry.getValue());
            }

            return a;
        };

        @SuppressWarnings("unchecked")
        final Function<Map<Object, Object>, List<T>> finisher = map -> {
            final List<T> result = new ArrayList<>(map.size());

            for (final Object v : map.values()) {
                result.add(v == NONE ? null : (T) v);
            }

            return result;
        };

        return create(mapSupplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} which collects distinct elements into a collection
     * based on a key extraction function.
     *
     * <p>This collector maintains the first occurrence of each distinct key. Elements
     * are added to the supplied collection type. The collector uses a {@code LinkedHashMap}
     * internally to maintain insertion order while checking for duplicates, so keys are compared
     * with {@code Object.equals()}: array keys use identity equality, unlike the deep array
     * equality of abacus {@link Stream#distinctBy(Function)}.</p>
     *
     * <p>For ordered streams, the first occurrence for each key is passed to the supplied
     * collection in encounter order. The final iteration order and any additional duplicate
     * elimination still follow the semantics of that collection (for example, a
     * {@code TreeSet} sorts its elements).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect distinct strings by length to a TreeSet
     * Set<String> distinctByLength = words.stream()
     *     .collect(Collectors.distinctByToCollection(
     *         String::length,
     *         TreeSet::new));
     * }</pre>
     *
     * <p>During reduction, the returned collector's finisher throws {@link NullPointerException} if {@code supplier} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of the input elements
     * @param <C> the type of the resulting collection
     * @param keyMapper a function which classifies input elements
     * @param supplier a supplier providing a new empty collection into which the
     *                 distinct elements will be inserted
     * @return a collector which collects distinct elements to the specified collection type
     * @throws IllegalArgumentException if {@code keyMapper} or {@code supplier} is {@code null}.
     */
    public static <T, C extends Collection<T>> Collector<T, ?, C> distinctByToCollection(final Function<? super T, ?> keyMapper,
            final Supplier<? extends C> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(supplier, cs.supplier);

        final Supplier<Map<Object, Object>> mapSupplier = Suppliers.ofLinkedHashMap();

        final BiConsumer<Map<Object, Object>, T> accumulator = (map, t) -> map.putIfAbsent(keyMapper.apply(t), t == null ? NONE : t);

        final BinaryOperator<Map<Object, Object>> combiner = (a, b) -> {
            for (final Map.Entry<Object, Object> entry : b.entrySet()) {
                a.putIfAbsent(entry.getKey(), entry.getValue());
            }

            return a;
        };

        @SuppressWarnings("unchecked")
        final Function<Map<Object, Object>, C> finisher = map -> {
            final C c = N.requireNonNull(supplier.get(), "supplier returned null");

            for (final Object v : map.values()) {
                c.add(v == NONE ? null : (T) v);
            }

            return c;
        };

        // Keeps the FIRST occurrence per key in encounter order (LinkedHashMap + left-preserving
        // combiner) — must NOT be UNORDERED, matching the documented first-occurrence contract.
        return create(mapSupplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} which counts the number of distinct values produced
     * by the mapper function.
     *
     * <p>This collector counts unique values based on the keys extracted by the mapper
     * function. Elements with equal keys (according to {@code Object.equals()}) are
     * counted only once. This is useful for counting unique properties without collecting
     * the actual elements.</p>
     *
     * <p>The mapped keys are accumulated into a set, whose size is returned as an {@code Integer}.
     * Array keys use identity equality, unlike the deep array equality of abacus
     * {@link Stream#distinct()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Count unique departments
     * Integer uniqueDepartments = employees.stream()
     *     .collect(Collectors.distinctByToCounting(Employee::getDepartment));
     * // returns number of distinct departments
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param keyMapper a function which classifies input elements
     * @return a collector which counts the number of distinct values the mapper
     *         function returns for the stream elements
     * @throws IllegalArgumentException if {@code keyMapper} is {@code null}.
     */
    public static <T> Collector<T, ?, Integer> distinctByToCounting(final Function<? super T, ?> keyMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);

        final Supplier<Set<Object>> supplier = Suppliers.ofSet();

        final BiConsumer<Set<Object>, T> accumulator = (c, t) -> c.add(keyMapper.apply(t));

        final BinaryOperator<Set<Object>> combiner = BinaryOperators.ofAddAllToBigger();

        final Function<Set<Object>, Integer> finisher = Set::size;

        return create(supplier, accumulator, combiner, finisher, CH_UNORDERED_NOID);
    }

    // Same containers, combiners and finishers as summingLong(it -> 1L) / summingInt(it -> 1), without a mapper call per element.
    private static final BiConsumer<long[], Object> Counting_Accumulator = (a, t) -> a[0]++;

    private static final BiConsumer<int[], Object> CountingToInt_Accumulator = (a, t) -> a[0]++;

    /**
     * Returns a {@code Collector} that counts the number of input elements.
     *
     * <p>This collector counts all elements in the stream, returning the count as a
     * {@code Long}. This is equivalent to {@code stream.count()} but can be used
     * as a downstream collector in more complex collection operations.</p>
     *
     * <p>The implementation optimizes by incrementing a counter rather than storing
     * elements, making it memory efficient for large streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Count total elements
     * Long count = stream.collect(Collectors.counting());
     *
     * // Use as downstream collector
     * Map<String, Long> counts = stream
     *     .collect(Collectors.groupingBy(
     *         String::toLowerCase,
     *         Collectors.counting()));
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @return a {@code Collector} that counts the input elements
     */
    public static <T> Collector<T, ?, Long> counting() {
        return create(SummingLong_Supplier, Counting_Accumulator, SummingLong_Combiner, SummingLong_Finisher, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that counts the number of input elements as an {@code Integer}.
     *
     * <p>This collector counts all elements in the stream, returning the count as an
     * {@code Integer}. This is useful when you know the count will fit in an integer
     * range and want to avoid the overhead of {@code Long}.</p>
     *
     * <p>Be aware that this collector may overflow for streams with more than
     * {@code Integer.MAX_VALUE} elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Count elements as int
     * Integer count = stream.collect(Collectors.countingToInt());
     *
     * // Use in grouping
     * Map<Category, Integer> categoryCounts = products.stream()
     *     .collect(Collectors.groupingBy(
     *         Product::getCategory,
     *         Collectors.countingToInt()));
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @return a {@code Collector} that counts the input elements as an {@code Integer}
     */
    public static <T> Collector<T, ?, Integer> countingToInt() {
        return create(SummingInt_Supplier, CountingToInt_Accumulator, SummingInt_Combiner, SummingInt_Finisher, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that finds the minimum element according to the
     * natural ordering.
     *
     * <p>This collector finds the minimum element, treating {@code null} as the largest
     * value (using {@code nullsLast} comparison). The result is wrapped in an
     * {@code Optional} which is empty only if the stream is empty. If a nonempty stream
     * contains only {@code null} elements, collection throws a {@link NullPointerException}.</p>
     *
     * <p>Elements must implement {@code Comparable}. For custom comparison logic,
     * use {@link #min(Comparator)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find minimum value
     * Optional<Integer> min = Stream.of(3, 1, 4, 1, 5)
     *     .collect(Collectors.min());
     * // returns Optional[1]
     * }</pre>
     *
     * @param <T> the type of the input elements, must be {@code Comparable}
     * @return a {@code Collector} that produces the minimal element, wrapped in an
     *         {@code Optional}
     */
    public static <T extends Comparable<? super T>> Collector<T, ?, Optional<T>> min() {
        return min(Comparators.nullsLast());
    }

    /**
     * Returns a {@code Collector} that finds the minimum element according to a given
     * {@code Comparator}.
     *
     * <p>This collector finds the minimum element using the provided comparator.
     * The result is wrapped in an {@code Optional} which is empty if the stream is empty.
     * A selected {@code null} minimum causes a {@link NullPointerException}.
     * The comparator is used for all comparisons, including handling of {@code null} values
     * if present. If multiple elements are considered equal according to the comparator,
     * the first encountered element is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find shortest string
     * Optional<String> shortest = Stream.of("apple", "pie", "banana")
     *     .collect(Collectors.min(Comparator.comparing(String::length)));
     * // returns Optional[pie]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param comparator a {@code Comparator} to compare the elements
     * @return a {@code Collector} that produces the minimal element according to the
     *         comparator, wrapped in an {@code Optional}
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @see #minBy(java.util.function.Function)
     */
    public static <T> Collector<T, ?, Optional<T>> min(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        final BinaryOperator<T> op = (a, b) -> comparator.compare(a, b) <= 0 ? a : b;

        return reducing(op);
    }

    /**
     * Returns a {@code Collector} that finds the minimum element with a default value
     * for empty streams.
     *
     * <p>This collector finds the minimum element according to natural ordering.
     * If the stream is empty, it returns the specified default value instead of
     * an empty {@code Optional}. This is useful when you always need a value.</p>
     *
     * <p>The returned collector handles {@code null} values by placing them last in the
     * ordering (nulls are considered greater than {@code non-null} values), so a stream holding only {@code null}
     * elements gives {@code null}: {@code defaultForEmpty} is returned only for an empty stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find minimum with default
     * Integer min = Stream.<Integer>empty()
     *     .collect(Collectors.minOrElse(Integer.MAX_VALUE));
     * // returns Integer.MAX_VALUE (the default)
     * }</pre>
     *
     * @param <T> the type of the input elements, must be {@code Comparable}
     * @param defaultForEmpty the default value to return if the stream is empty
     * @return a {@code Collector} that produces the minimal element, or the default
     *         value if no elements are present
     */
    public static <T extends Comparable<? super T>> Collector<T, ?, T> minOrElse(final T defaultForEmpty) {
        return minOrElseGet(() -> defaultForEmpty);
    }

    /**
     * Returns a {@code Collector} that finds the minimum element according to a comparator,
     * with a default value for empty streams.
     *
     * <p>This collector finds the minimum element using the provided comparator.
     * If the stream is empty, it returns the specified default value. This combines
     * custom comparison with a fallback value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find shortest string with default
     * String shortest = emptyStream
     *     .collect(Collectors.minOrElse(
     *         Comparator.comparing(String::length),
     *         "NO_DATA"));
     * // returns "NO_DATA" if stream is empty
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param comparator a {@code Comparator} to compare the elements
     * @param defaultForEmpty the default value to return if the stream is empty
     * @return a {@code Collector} that produces the minimal element according to the
     *         comparator, or the default value if no elements are present
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    public static <T> Collector<T, ?, T> minOrElse(final Comparator<? super T> comparator, final T defaultForEmpty) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return minOrElseGet(comparator, () -> defaultForEmpty);
    }

    /**
     * Returns a {@code Collector} that finds the minimum element according to the
     * natural order, or returns the value supplied by {@code supplierForEmpty} if
     * no elements are present.
     *
     * <p>This collector is useful when you need a default value instead of dealing
     * with an empty {@code Optional}. The elements must be {@code Comparable}.</p>
     *
     * <p>The returned collector handles {@code null} values by placing them last in the
     * ordering (nulls are considered greater than {@code non-null} values), so a stream holding only {@code null}
     * elements gives {@code null}: {@code supplierForEmpty} is called only for an empty stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get minimum or default value
     * Integer min = Stream.of(5, 3, 8, 2)
     *     .collect(Collectors.minOrElseGet(() -> 0));
     * // returns 2
     *
     * // Empty stream returns default
     * Integer defaultMin = Stream.<Integer>empty()
     *     .collect(Collectors.minOrElseGet(() -> -1));
     * // returns -1
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param supplierForEmpty a supplier providing the default value if no elements are present
     * @return a {@code Collector} which finds the minimum element or returns the default value
     * @throws IllegalArgumentException if {@code supplierForEmpty} is {@code null}.
     */
    public static <T extends Comparable<? super T>> Collector<T, ?, T> minOrElseGet(final Supplier<? extends T> supplierForEmpty)
            throws IllegalArgumentException {
        N.checkArgNotNull(supplierForEmpty, cs.supplierForEmpty);

        return minOrElseGet(Comparators.nullsLast(), supplierForEmpty);
    }

    /**
     * Returns a {@code Collector} that finds the minimum element according to the
     * provided comparator, or returns the value supplied by {@code supplierForEmpty}
     * if no elements are present.
     *
     * <p>This collector provides more flexibility than {@code minOrElseGet(Supplier)}
     * by allowing custom comparison logic through the comparator parameter.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find minimum by string length or return default
     * String shortest = Stream.of("apple", "pi", "banana")
     *     .collect(Collectors.minOrElseGet(
     *         Comparator.comparingInt(String::length),
     *         () -> "none"));
     * // returns "pi"
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param comparator a {@code Comparator} for comparing elements
     * @param supplierForEmpty a supplier providing the default value if no elements are present
     * @return a {@code Collector} which finds the minimum element or returns the default value
     * @throws IllegalArgumentException if {@code comparator} or {@code supplierForEmpty} is {@code null}.
     */
    public static <T> Collector<T, ?, T> minOrElseGet(final Comparator<? super T> comparator, final Supplier<? extends T> supplierForEmpty)
            throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);
        N.checkArgNotNull(supplierForEmpty, cs.supplierForEmpty);

        final BinaryOperator<T> op = (a, b) -> comparator.compare(a, b) <= 0 ? a : b;

        return reducingOrElseGet(op, supplierForEmpty);
    }

    /**
     * Returns a {@code Collector} that finds the minimum element according to the
     * natural order, throwing a {@code NoSuchElementException} if no elements are present.
     *
     * <p>This collector is useful when the absence of elements should be treated as
     * an exceptional condition. The elements must be {@code Comparable}.</p>
     *
     * <p>The returned collector handles {@code null} values by placing them last in the
     * ordering (nulls are considered greater than {@code non-null} values), so a stream holding only {@code null}
     * elements gives {@code null}: the exception is thrown only for an empty stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find minimum element
     * Integer min = Stream.of(5, 3, 8, 2)
     *     .collect(Collectors.minOrElseThrow());
     * // returns 2
     *
     * // Empty stream throws exception
     * Stream.<Integer>empty()
     *     .collect(Collectors.minOrElseThrow());
     * // Throws: NoSuchElementException
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which finds the minimum element or throws if empty
     */
    public static <T extends Comparable<? super T>> Collector<T, ?, T> minOrElseThrow() {
        return minOrElseThrow(Comparators.nullsLast());
    }

    /**
     * Returns a {@code Collector} that finds the minimum element according to the
     * provided comparator, throwing a {@code NoSuchElementException} if no elements are present.
     *
     * <p>This collector provides more flexibility than {@code minOrElseThrow()}
     * by allowing custom comparison logic through the comparator parameter.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find minimum by string length
     * String shortest = Stream.of("apple", "pi", "banana")
     *     .collect(Collectors.minOrElseThrow(
     *         Comparator.comparingInt(String::length)));
     * // returns "pi"
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param comparator a {@code Comparator} for comparing elements
     * @return a {@code Collector} which finds the minimum element or throws if empty
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    public static <T> Collector<T, ?, T> minOrElseThrow(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return minOrElseThrow(comparator, noSuchElementExceptionSupplier);
    }

    /**
     * Returns a {@code Collector} that finds the minimum element according to the
     * provided comparator, throwing a custom exception if no elements are present.
     *
     * <p>This collector allows you to specify both the comparison logic and the
     * exception to throw when the stream is empty, providing maximum flexibility.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find minimum with custom exception
     * Person youngest = people.stream()
     *     .collect(Collectors.minOrElseThrow(
     *         Comparator.comparingInt(Person::getAge),
     *         () -> new IllegalStateException("No people found")));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws the exception provided by {@code exceptionSupplier} if no elements are present. If {@code exceptionSupplier} returns {@code null}, throwing it causes {@link NullPointerException}.</p>
     *
     * @param <T> the type of input elements
     * @param comparator a {@code Comparator} for comparing elements
     * @param exceptionSupplier a supplier providing the exception to throw if no elements are present
     * @return a {@code Collector} which finds the minimum element or throws a custom exception
     * @throws IllegalArgumentException if {@code comparator} or {@code exceptionSupplier} is {@code null}.
     */
    public static <T> Collector<T, ?, T> minOrElseThrow(final Comparator<? super T> comparator, final Supplier<? extends RuntimeException> exceptionSupplier)
            throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);
        N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

        final BinaryOperator<T> op = (a, b) -> comparator.compare(a, b) <= 0 ? a : b;

        return reducingOrElseThrow(op, exceptionSupplier);
    }

    private static final Supplier<NoSuchElementException> noSuchElementExceptionSupplier = () -> new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);

    /**
     * Returns a {@code Collector} that finds the minimum element by extracting a
     * {@code Comparable} key from each element, returning an {@code Optional}.
     *
     * <p>This collector is useful when you want to find the minimum element based
     * on a specific property. The key extractor function should return a
     * {@code Comparable} value.</p>
     *
     * <p>The returned collector handles {@code null} keys by placing them last in the
     * ordering (null keys are considered greater than {@code non-null} keys).</p>
     *
     * <p>An empty stream produces an empty {@code Optional}. A selected {@code null} element
     * causes a {@link NullPointerException} during collection. A non-null element whose
     * extracted key is {@code null} can still be returned.</p>
     *
     * <p>{@code keyMapper} is applied exactly once to each element of a stream with two or more elements (the
     * key of the first element is extracted when the second one arrives, and the key of the current minimum is
     * kept, not re-extracted for every comparison); a single-element stream does not invoke {@code keyMapper}.
     * It must therefore tolerate {@code null} whenever a stream of two or more elements may contain one.
     * {@code minBy(Person::getAge)} over a multi-element stream holding a {@code null} element throws a
     * {@link NullPointerException} from the extractor itself, even when that {@code null} element is not the minimum.</p>
     *
     * <p><b>Note:</b> the argument is a sort-<i>key extractor</i> ({@link Function}), not a
     * {@link java.util.Comparator}. This differs from {@link java.util.stream.Collectors#minBy(java.util.Comparator)},
     * whose argument IS a Comparator. For the comparator-based form in this class use {@link #min(java.util.Comparator)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find person with minimum age
     * Optional<Person> youngest = people.stream()
     *     .collect(Collectors.minBy(Person::getAge));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param keyMapper a function extracting a {@code Comparable} key from each element
     * @return a {@code Collector} which finds the element with the minimum key
     * @throws IllegalArgumentException if {@code keyMapper} is {@code null}.
     * @see #min(java.util.Comparator)
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, Optional<T>> minBy(final Function<? super T, ? extends Comparable> keyMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);

        return keyedExtreme(keyMapper, false, KeyedExtremeHolder::toOptional);
    }

    /**
     * Returns a {@code Collector} that finds the minimum element by extracting a
     * {@code Comparable} key from each element, or returns the value supplied by
     * {@code supplierForEmpty} if no elements are present.
     *
     * <p>This collector combines the convenience of key-based comparison with
     * a default value for empty streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find person with minimum age or return default
     * Person youngest = people.stream()
     *     .collect(Collectors.minByOrElseGet(
     *         Person::getAge,
     *         () -> new Person("Unknown", 0)));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param keyMapper a function extracting a {@code Comparable} key from each element
     * @param supplierForEmpty a supplier providing the default value if no elements are present
     * @return a {@code Collector} which finds the element with the minimum key or returns default
     * @throws IllegalArgumentException if {@code keyMapper} or {@code supplierForEmpty} is {@code null}.
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, T> minByOrElseGet(final Function<? super T, ? extends Comparable> keyMapper, final Supplier<? extends T> supplierForEmpty)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(supplierForEmpty, cs.supplierForEmpty);

        return keyedExtreme(keyMapper, false, h -> h.present ? h.value : supplierForEmpty.get());
    }

    /**
     * Returns a {@code Collector} that finds the minimum element by extracting a
     * {@code Comparable} key from each element, throwing a {@code NoSuchElementException}
     * if no elements are present.
     *
     * <p>This collector is useful when you need to find the minimum based on a
     * property and want to treat empty streams as exceptional cases.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find person with minimum age or throw
     * Person youngest = people.stream()
     *     .collect(Collectors.minByOrElseThrow(Person::getAge));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param keyMapper a function extracting a {@code Comparable} key from each element
     * @return a {@code Collector} which finds the element with the minimum key or throws
     * @throws IllegalArgumentException if {@code keyMapper} is {@code null}.
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, T> minByOrElseThrow(final Function<? super T, ? extends Comparable> keyMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);

        return minByOrElseThrow(keyMapper, noSuchElementExceptionSupplier);
    }

    /**
     * Returns a {@code Collector} that finds the minimum element by extracting a
     * {@code Comparable} key from each element, throwing a custom exception if
     * no elements are present.
     *
     * <p>This collector provides maximum flexibility for key-based minimum finding
     * with custom exception handling.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find product with minimum price or throw custom exception
     * Product cheapest = products.stream()
     *     .collect(Collectors.minByOrElseThrow(
     *         Product::getPrice,
     *         () -> new ProductNotFoundException("No products available")));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws the exception provided by {@code exceptionSupplier} if no elements are present. If {@code exceptionSupplier} returns {@code null}, throwing it causes {@link NullPointerException}.</p>
     *
     * @param <T> the type of input elements
     * @param keyMapper a function extracting a {@code Comparable} key from each element
     * @param exceptionSupplier a supplier providing the exception to throw if no elements are present
     * @return a {@code Collector} which finds the element with the minimum key or throws
     * @throws IllegalArgumentException if {@code keyMapper} or {@code exceptionSupplier} is {@code null}.
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, T> minByOrElseThrow(final Function<? super T, ? extends Comparable> keyMapper,
            final Supplier<? extends RuntimeException> exceptionSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

        return keyedExtreme(keyMapper, false, h -> h.valueOrElseThrow(exceptionSupplier));
    }

    /**
     * Returns a {@code Collector} that finds the maximum element according to the
     * natural order, returning an {@code Optional}.
     *
     * <p>This collector is the counterpart to {@code min()} and finds the largest
     * element. The elements must be {@code Comparable}.</p>
     *
     * <p>The returned collector handles {@code null} values by placing them first in the
     * ordering (nulls are considered less than {@code non-null} values). The returned
     * {@code Optional} is empty only if the stream is empty. If a nonempty stream contains
     * only {@code null} elements, collection throws a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find maximum element
     * Optional<Integer> max = Stream.of(5, 3, 8, 2)
     *     .collect(Collectors.max());
     * // returns Optional[8]
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which finds the maximum element
     */
    public static <T extends Comparable<? super T>> Collector<T, ?, Optional<T>> max() {
        return max(Comparators.nullsFirst());
    }

    /**
     * Returns a {@code Collector} that finds the maximum element according to the
     * provided comparator, returning an {@code Optional}.
     *
     * <p>This collector allows custom comparison logic for finding the maximum
     * element. If multiple elements are considered equal according to the comparator,
     * the first encountered element is returned. The result is empty if the stream is
     * empty. A selected {@code null} maximum causes a {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find longest string
     * Optional<String> longest = Stream.of("apple", "pi", "banana")
     *     .collect(Collectors.max(Comparator.comparingInt(String::length)));
     * // returns Optional[banana]
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param comparator a {@code Comparator} for comparing elements
     * @return a {@code Collector} which finds the maximum element
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @see #maxBy(java.util.function.Function)
     */
    public static <T> Collector<T, ?, Optional<T>> max(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        final BinaryOperator<T> op = (a, b) -> comparator.compare(a, b) >= 0 ? a : b;

        return reducing(op);
    }

    /**
     * Returns a {@code Collector} that finds the maximum element according to the
     * natural order, or returns the specified default value if no elements are present.
     *
     * <p>This collector is a convenience method that provides a default value
     * directly instead of using a supplier.</p>
     *
     * <p>The returned collector handles {@code null} values by placing them first in the
     * ordering (nulls are considered less than {@code non-null} values), so a stream holding only {@code null}
     * elements gives {@code null}: {@code defaultForEmpty} is returned only for an empty stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find maximum with default value
     * Integer max = Stream.of(5, 3, 8, 2)
     *     .collect(Collectors.maxOrElse(0));
     * // returns 8
     *
     * // Empty stream returns default
     * Integer defaultMax = Stream.<Integer>empty()
     *     .collect(Collectors.maxOrElse(0));
     * // returns 0
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param defaultForEmpty the default value to return if no elements are present
     * @return a {@code Collector} which finds the maximum element or returns the default
     */
    public static <T extends Comparable<? super T>> Collector<T, ?, T> maxOrElse(final T defaultForEmpty) {
        return maxOrElseGet(() -> defaultForEmpty);
    }

    /**
     * Returns a {@code Collector} that finds the maximum element according to the
     * provided comparator, or returns the specified default value if no elements are present.
     *
     * <p>This collector combines custom comparison logic with a simple default value
     * for empty streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find longest string with default
     * String longest = Stream.of("apple", "pi", "banana")
     *     .collect(Collectors.maxOrElse(
     *         Comparator.comparingInt(String::length),
     *         "empty"));
     * // returns "banana"
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param comparator a {@code Comparator} for comparing elements
     * @param defaultForEmpty the default value to return if no elements are present
     * @return a {@code Collector} which finds the maximum element or returns the default
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    public static <T> Collector<T, ?, T> maxOrElse(final Comparator<? super T> comparator, final T defaultForEmpty) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return maxOrElseGet(comparator, () -> defaultForEmpty);
    }

    /**
     * Returns a {@code Collector} that finds the maximum element according to the
     * natural order, or returns the value supplied by {@code supplierForEmpty} if
     * no elements are present.
     *
     * <p>This collector is useful when you need a default value instead of dealing
     * with an empty {@code Optional}. The elements must be {@code Comparable}.</p>
     *
     * <p>The returned collector handles {@code null} values by placing them first in the
     * ordering (nulls are considered less than {@code non-null} values), so a stream holding only {@code null}
     * elements gives {@code null}: {@code supplierForEmpty} is called only for an empty stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find maximum or compute default
     * Integer max = Stream.of(5, 3, 8, 2)
     *     .collect(Collectors.maxOrElseGet(() -> computeDefault()));
     * // returns 8
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param supplierForEmpty a supplier providing the default value if no elements are present
     * @return a {@code Collector} which finds the maximum element or returns the default
     * @throws IllegalArgumentException if {@code supplierForEmpty} is {@code null}.
     */
    public static <T extends Comparable<? super T>> Collector<T, ?, T> maxOrElseGet(final Supplier<? extends T> supplierForEmpty)
            throws IllegalArgumentException {
        N.checkArgNotNull(supplierForEmpty, cs.supplierForEmpty);

        return maxOrElseGet(Comparators.nullsFirst(), supplierForEmpty);
    }

    /**
     * Returns a {@code Collector} that finds the maximum element according to the
     * provided comparator, or returns the value supplied by {@code supplierForEmpty}
     * if no elements are present.
     *
     * <p>This collector provides full flexibility for finding maximum elements with
     * custom comparison and default value logic.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find person with maximum age or create default
     * Person oldest = people.stream()
     *     .collect(Collectors.maxOrElseGet(
     *         Comparator.comparingInt(Person::getAge),
     *         () -> new Person("Unknown", 0)));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param comparator a {@code Comparator} for comparing elements
     * @param supplierForEmpty a supplier providing the default value if no elements are present
     * @return a {@code Collector} which finds the maximum element or returns the default
     * @throws IllegalArgumentException if {@code comparator} or {@code supplierForEmpty} is {@code null}.
     */
    public static <T> Collector<T, ?, T> maxOrElseGet(final Comparator<? super T> comparator, final Supplier<? extends T> supplierForEmpty)
            throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);
        N.checkArgNotNull(supplierForEmpty, cs.supplierForEmpty);

        final BinaryOperator<T> op = (a, b) -> comparator.compare(a, b) >= 0 ? a : b;

        return reducingOrElseGet(op, supplierForEmpty);
    }

    /**
     * Returns a {@code Collector} that finds the maximum element according to the
     * natural order, throwing a {@code NoSuchElementException} if no elements are present.
     *
     * <p>This collector is useful when the absence of elements should be treated as
     * an exceptional condition. The elements must be {@code Comparable}.</p>
     *
     * <p>The returned collector handles {@code null} values by placing them first in the
     * ordering (nulls are considered less than {@code non-null} values), so a stream holding only {@code null}
     * elements gives {@code null}: the exception is thrown only for an empty stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find maximum element
     * Integer max = Stream.of(5, 3, 8, 2)
     *     .collect(Collectors.maxOrElseThrow());
     * // returns 8
     *
     * // Empty stream throws exception
     * Stream.<Integer>empty()
     *     .collect(Collectors.maxOrElseThrow());
     * // Throws: NoSuchElementException
     * }</pre>
     *
     * @param <T> the type of input elements
     * @return a {@code Collector} which finds the maximum element or throws if empty
     */
    public static <T extends Comparable<? super T>> Collector<T, ?, T> maxOrElseThrow() {
        return maxOrElseThrow(Comparators.nullsFirst());
    }

    /**
     * Returns a {@code Collector} that finds the maximum element according to the
     * provided comparator, throwing a {@code NoSuchElementException} if no elements are present.
     *
     * <p>This collector provides more flexibility than {@code maxOrElseThrow()}
     * by allowing custom comparison logic.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find longest string or throw
     * String longest = Stream.of("apple", "pi", "banana")
     *     .collect(Collectors.maxOrElseThrow(
     *         Comparator.comparingInt(String::length)));
     * // returns "banana"
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param comparator a {@code Comparator} for comparing elements
     * @return a {@code Collector} which finds the maximum element or throws if empty
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    public static <T> Collector<T, ?, T> maxOrElseThrow(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return maxOrElseThrow(comparator, noSuchElementExceptionSupplier);
    }

    /**
     * Returns a {@code Collector} that finds the maximum element according to the
     * provided comparator, throwing a custom exception if no elements are present.
     *
     * <p>This collector allows you to specify both the comparison logic and the
     * exception to throw when the stream is empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find maximum with custom exception
     * Product mostExpensive = products.stream()
     *     .collect(Collectors.maxOrElseThrow(
     *         Comparator.comparingDouble(Product::getPrice),
     *         () -> new ProductNotFoundException("No products found")));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws the exception provided by {@code exceptionSupplier} if no elements are present. If {@code exceptionSupplier} returns {@code null}, throwing it causes {@link NullPointerException}.</p>
     *
     * @param <T> the type of input elements
     * @param comparator a {@code Comparator} for comparing elements
     * @param exceptionSupplier a supplier providing the exception to throw if no elements are present
     * @return a {@code Collector} which finds the maximum element or throws a custom exception
     * @throws IllegalArgumentException if {@code comparator} or {@code exceptionSupplier} is {@code null}.
     */
    public static <T> Collector<T, ?, T> maxOrElseThrow(final Comparator<? super T> comparator, final Supplier<? extends RuntimeException> exceptionSupplier)
            throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);
        N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

        final BinaryOperator<T> op = (a, b) -> comparator.compare(a, b) >= 0 ? a : b;

        return reducingOrElseThrow(op, exceptionSupplier);
    }

    /**
     * Returns a {@code Collector} that finds the maximum element by extracting a
     * {@code Comparable} key from each element, returning an {@code Optional}.
     *
     * <p>This collector is useful when you want to find the maximum element based
     * on a specific property. The key extractor function should return a
     * {@code Comparable} value.</p>
     *
     * <p>The returned collector handles {@code null} keys by placing them first in the
     * ordering (null keys are considered less than {@code non-null} keys).</p>
     *
     * <p>An empty stream produces an empty {@code Optional}. A selected {@code null} element
     * causes a {@link NullPointerException} during collection. A non-null element whose
     * extracted key is {@code null} can still be returned.</p>
     *
     * <p>{@code keyMapper} is applied exactly once to each element of a stream with two or more elements (the
     * key of the first element is extracted when the second one arrives, and the key of the current maximum is
     * kept, not re-extracted for every comparison); a single-element stream does not invoke {@code keyMapper}.
     * It must therefore tolerate {@code null} whenever a stream of two or more elements may contain one.
     * {@code maxBy(Person::getAge)} over a multi-element stream holding a {@code null} element throws a
     * {@link NullPointerException} from the extractor itself, even when that {@code null} element is not the maximum.</p>
     *
     * <p><b>Note:</b> the argument is a sort-<i>key extractor</i> ({@link Function}), not a
     * {@link java.util.Comparator}. This differs from {@link java.util.stream.Collectors#maxBy(java.util.Comparator)},
     * whose argument IS a Comparator. For the comparator-based form in this class use {@link #max(java.util.Comparator)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find person with maximum age
     * Optional<Person> oldest = people.stream()
     *     .collect(Collectors.maxBy(Person::getAge));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param keyMapper a function extracting a {@code Comparable} key from each element
     * @return a {@code Collector} which finds the element with the maximum key
     * @throws IllegalArgumentException if {@code keyMapper} is {@code null}.
     * @see #max(java.util.Comparator)
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, Optional<T>> maxBy(final Function<? super T, ? extends Comparable> keyMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);

        return keyedExtreme(keyMapper, true, KeyedExtremeHolder::toOptional);
    }

    /**
     * Returns a {@code Collector} that finds the maximum element by extracting a
     * {@code Comparable} key from each element, or returns the value supplied by
     * {@code supplierForEmpty} if no elements are present.
     *
     * <p>This collector combines the convenience of key-based comparison with
     * a default value for empty streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find person with maximum age or return default
     * Person oldest = people.stream()
     *     .collect(Collectors.maxByOrElseGet(
     *         Person::getAge,
     *         () -> new Person("Unknown", 0)));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param keyMapper a function extracting a {@code Comparable} key from each element
     * @param supplierForEmpty a supplier providing the default value if no elements are present
     * @return a {@code Collector} which finds the element with the maximum key or returns default
     * @throws IllegalArgumentException if {@code keyMapper} or {@code supplierForEmpty} is {@code null}.
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, T> maxByOrElseGet(final Function<? super T, ? extends Comparable> keyMapper, final Supplier<? extends T> supplierForEmpty)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(supplierForEmpty, cs.supplierForEmpty);

        return keyedExtreme(keyMapper, true, h -> h.present ? h.value : supplierForEmpty.get());
    }

    /**
     * Returns a {@code Collector} that finds the maximum element by extracting a
     * {@code Comparable} key from each element, throwing a {@code NoSuchElementException}
     * if no elements are present.
     *
     * <p>This collector is useful when you need to find the maximum based on a
     * property and want to treat empty streams as exceptional cases.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find person with maximum age or throw
     * Person oldest = people.stream()
     *     .collect(Collectors.maxByOrElseThrow(Person::getAge));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param keyMapper a function extracting a {@code Comparable} key from each element
     * @return a {@code Collector} which finds the element with the maximum key or throws
     * @throws IllegalArgumentException if {@code keyMapper} is {@code null}.
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, T> maxByOrElseThrow(final Function<? super T, ? extends Comparable> keyMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);

        return maxByOrElseThrow(keyMapper, noSuchElementExceptionSupplier);
    }

    /**
     * Returns a {@code Collector} that finds the maximum element by extracting a
     * {@code Comparable} key from each element, throwing a custom exception if
     * no elements are present.
     *
     * <p>This collector provides maximum flexibility for key-based maximum finding
     * with custom exception handling.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find product with maximum price or throw custom exception
     * Product mostExpensive = products.stream()
     *     .collect(Collectors.maxByOrElseThrow(
     *         Product::getPrice,
     *         () -> new ProductNotFoundException("No products available")));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws the exception provided by {@code exceptionSupplier} if no elements are present. If {@code exceptionSupplier} returns {@code null}, throwing it causes {@link NullPointerException}.</p>
     *
     * @param <T> the type of input elements
     * @param keyMapper a function extracting a {@code Comparable} key from each element
     * @param exceptionSupplier a supplier providing the exception to throw if no elements are present
     * @return a {@code Collector} which finds the element with the maximum key or throws
     * @throws IllegalArgumentException if {@code keyMapper} or {@code exceptionSupplier} is {@code null}.
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, T> maxByOrElseThrow(final Function<? super T, ? extends Comparable> keyMapper,
            final Supplier<? extends RuntimeException> exceptionSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

        return keyedExtreme(keyMapper, true, h -> h.valueOrElseThrow(exceptionSupplier));
    }

    /**
     * The common implementation of the {@code minBy}/{@code maxBy} families: the same comparisons, in the same argument
     * order and with the same first-encountered tie-breaking, as {@code min(Comparators.nullsLastBy(keyMapper))} and
     * {@code max(Comparators.nullsFirstBy(keyMapper))}, which they replace.
     */
    @SuppressWarnings("rawtypes")
    private static <T, R> Collector<T, ?, R> keyedExtreme(final Function<? super T, ? extends Comparable> keyMapper, final boolean max,
            final Function<KeyedExtremeHolder<T>, R> finisher) {
        final Supplier<KeyedExtremeHolder<T>> supplier = () -> new KeyedExtremeHolder<>(keyMapper, max);

        // must NOT be UNORDERED: first-encountered tie-breaking (as reducing(BinaryOperator), CH_NOID).
        return create(supplier, KeyedExtremeHolder::accept, KeyedExtremeHolder::combine, finisher, CH_NOID);
    }

    /**
     * Accumulation container of {@link #keyedExtreme(Function, boolean, Function)}: the extreme element seen so far and
     * its key.
     */
    @SuppressWarnings("rawtypes")
    private static final class KeyedExtremeHolder<T> {
        /** The key order of {@link Comparators#nullsFirstBy(Function)} (maxBy). */
        @SuppressWarnings("unchecked")
        private static final Comparator<Comparable> NULLS_FIRST_KEY_ORDER = Comparators.<Comparable> nullsFirst();

        /** The key order of {@link Comparators#nullsLastBy(Function)} (minBy). */
        @SuppressWarnings("unchecked")
        private static final Comparator<Comparable> NULLS_LAST_KEY_ORDER = Comparators.<Comparable> nullsLast();

        private final Function<? super T, ? extends Comparable> keyMapper;
        private final Comparator<Comparable> keyComparator;
        private final boolean max;
        private T value;
        private Comparable key;
        private boolean keyed;
        private boolean present;

        KeyedExtremeHolder(final Function<? super T, ? extends Comparable> keyMapper, final boolean max) {
            this.keyMapper = keyMapper;
            this.keyComparator = max ? NULLS_FIRST_KEY_ORDER : NULLS_LAST_KEY_ORDER;
            this.max = max;
        }

        void accept(final T t) {
            if (!present) {
                // deep review 2026-11-27 G07: the first element's key is extracted only when a second element arrives, so
                // a single-element stream never invokes keyMapper (as with the comparator form). The kept key of the
                // current extreme replaces the two extractions per comparison of nullsLastBy/nullsFirstBy.
                value = t;
                present = true;
                return;
            }

            final Comparable currentKey = key(); // extracted before the new key: the comparator form's order
            final Comparable newKey = keyMapper.apply(t);

            if (isReplacedBy(currentKey, newKey)) {
                value = t;
                key = newKey;
            }
        }

        KeyedExtremeHolder<T> combine(final KeyedExtremeHolder<T> other) {
            if (!other.present) {
                return this;
            } else if (!present) {
                return other;
            }

            // Keep this (the earlier) value on ties.
            return isReplacedBy(key(), other.key()) ? other : this;
        }

        private boolean isReplacedBy(final Comparable currentKey, final Comparable newKey) {
            final int cmp = keyComparator.compare(currentKey, newKey);

            return max ? cmp < 0 : cmp > 0;
        }

        private Comparable key() {
            if (!keyed) {
                key = keyMapper.apply(value);
                keyed = true;
            }

            return key;
        }

        Optional<T> toOptional() {
            return present ? Optional.of(value) : Optional.empty();
        }

        T valueOrElseThrow(final Supplier<? extends RuntimeException> exceptionSupplier) {
            if (present) {
                return value;
            }

            throw exceptionSupplier.get();
        }
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and smaller than any other element according to the natural
     * order. The found elements are collected to {@link List}. {@code null} elements
     * are placed last in the ordering (so {@code null} elements are returned only when
     * all stream elements are {@code null}).
     *
     * <p>Copied from <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License v2 and may be modified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find all minimum integers
     * List<Integer> mins = Stream.of(3, 1, 4, 1, 5, 1)
     *     .collect(Collectors.minAll());
     * // returns [1, 1, 1]
     *
     * // Find all lexicographically smallest strings
     * List<String> smallest = Stream.of("apple", "pie", "cat", "dog")
     *     .collect(Collectors.minAll());
     * // returns ["apple"] ("apple" is smallest in natural/lexicographic ordering)
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @return a {@code Collector} which finds all the minimal elements and
     *         collects them to the {@code List}.
     * @see #minAll(Comparator)
     * @see #minAll(Collector)
     */
    public static <T extends Comparable<? super T>> Collector<T, ?, List<T>> minAll() {
        return minAll(Comparators.nullsLast());
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and smaller than any other element according to the
     * specified {@link Comparator}. The found elements are collected to
     * {@link List}.
     *
     * <p>Copied from <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License v2 and may be modified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find all people with the minimum age
     * List<Person> youngest = people.stream()
     *     .collect(Collectors.minAll(Comparator.comparingInt(Person::getAge)));
     *
     * // Find all strings with the minimum length
     * List<String> shortest = Stream.of("Apple", "pie", "CAT", "dog")
     *     .collect(Collectors.minAll(Comparator.comparingInt(String::length)));
     * // returns ["pie", "CAT", "dog"]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param comparator a {@code Comparator} to compare the elements
     * @return a {@code Collector} which finds all the minimal elements and
     *         collects them to the {@code List}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @see #minAll(Comparator, Collector)
     * @see #minAll()
     */
    public static <T> Collector<T, ?, List<T>> minAll(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return minAll(comparator, Integer.MAX_VALUE);
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and smaller than any other element according to the
     * specified {@link Comparator}, collecting at most the specified number of elements.
     *
     * <p>This collector is useful when you want to find all minimal elements but
     * limit the result size for memory efficiency.</p>
     *
     * <p>Comparator-equal elements are retained in encounter order: when there are more than {@code atMostSize}
     * minimal elements, the first {@code atMostSize} of them are collected (an {@code atMostSize} of {@code 0}
     * always gives an empty list). Consequently, the returned
     * collector does not have the {@link Characteristics#UNORDERED UNORDERED} characteristic.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find at most 5 minimum values
     * List<Integer> mins = Stream.of(1, 3, 1, 5, 1, 2, 1)
     *     .collect(Collectors.minAll(Comparator.naturalOrder(), 5));
     * // returns [1, 1, 1, 1] (all minimal values, limited by actual count)
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param comparator a {@code Comparator} to compare the elements
     * @param atMostSize the maximum number of minimal elements to collect
     * @return a {@code Collector} which finds at most the specified number of minimal elements
     * @throws IllegalArgumentException if {@code comparator} is {@code null} or {@code atMostSize} is negative.
     */
    public static <T> Collector<T, ?, List<T>> minAll(final Comparator<? super T> comparator, final int atMostSize) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return maxAll(Comparators.reverseOrder(comparator), atMostSize);
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and smaller than any other element according to the natural
     * order. The found elements are reduced using the specified downstream
     * {@code Collector}. {@code null} elements are placed last in the ordering.
     *
     * <p>Copied from <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License v2 and may be modified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Count how many minimum values exist
     * Long minCount = Stream.of(3, 1, 4, 1, 5, 1)
     *     .collect(Collectors.minAll(Collectors.counting()));
     * // returns 3
     *
     * // Join all minimum strings
     * String joined = Stream.of("apple", "pie", "cat", "dog")
     *     .collect(Collectors.minAll(Collectors.joining(", ")));
     * // returns "apple"
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <R> the result type of the downstream reduction
     * @param downstream a {@code Collector} implementing the downstream
     *        reduction
     * @return a {@code Collector} which finds all the minimal elements.
     * @throws IllegalArgumentException if {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     * @see #minAll(Comparator, Collector)
     * @see #minAll(Comparator)
     * @see #minAll()
     */
    public static <T extends Comparable<? super T>, R> Collector<T, ?, R> minAll(final Collector<? super T, ?, R> downstream) throws IllegalArgumentException {
        return minAll(Comparators.<T> nullsLast(), downstream);
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and smaller than any other element according to the
     * specified {@link Comparator}. The found elements are reduced using the
     * specified downstream {@code Collector}.
     *
     * <p>Copied from <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License v2 and may be modified.</p>
     *
     * <p>The returned collector is unordered only when the downstream collector is unordered;
     * otherwise comparator-equal elements retain the downstream collector's encounter-order requirements.</p>
     *
     * <p>Whenever a strictly smaller element is encountered, a fresh downstream accumulation
     * container is obtained from the downstream supplier. This permits downstream collectors
     * whose accumulation state cannot be reset by clearing collection or map elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find all people with minimum age and collect to a set
     * Set<Person> youngest = people.stream()
     *     .collect(Collectors.minAll(
     *         Comparator.comparingInt(Person::getAge),
     *         Collectors.toSet()));
     *
     * // Sum all products with minimum price
     * double totalMinPrice = products.stream()
     *     .collect(Collectors.minAll(
     *         Comparator.comparingDouble(Product::getPrice),
     *         Collectors.summingDouble(Product::getPrice)));
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <R> the result type of the downstream reduction
     * @param comparator a {@code Comparator} to compare the elements
     * @param downstream a {@code Collector} implementing the downstream
     *        reduction
     * @return a {@code Collector} which finds all the minimal elements.
     * @throws IllegalArgumentException if {@code comparator} or {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     * @see #minAll(Comparator)
     * @see #minAll(Collector)
     * @see #minAll()
     */
    public static <T, R> Collector<T, ?, R> minAll(final Comparator<? super T> comparator, final Collector<? super T, ?, R> downstream)
            throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return maxAll(Comparators.reverseOrder(comparator), downstream);
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and smaller than any other element according to the natural
     * order, returning an {@code Optional} containing the minimum element and the
     * result of the downstream collector. {@code null} elements are placed last in the ordering.
     *
     * <p>This collector is useful when you need both the minimum element and
     * some aggregation of all minimum elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find minimum value and count of occurrences
     * Optional<Pair<Integer, Long>> result = Stream.of(1, 3, 1, 5, 1)
     *     .collect(Collectors.minAllWith(Collectors.counting()));
     * // returns Optional[(1, 3)]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <R> the result type of the downstream reduction
     * @param downstream a {@code Collector} implementing the downstream reduction
     * @return a {@code Collector} which finds the minimum element and applies downstream
     * @throws IllegalArgumentException if {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     */
    @Beta
    public static <T extends Comparable<? super T>, R> Collector<T, ?, Optional<Pair<T, R>>> minAllWith(final Collector<? super T, ?, R> downstream)
            throws IllegalArgumentException {
        return minAllWith(Comparators.<T> nullsLast(), downstream);
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and smaller than any other element according to the
     * specified {@link Comparator}, returning an {@code Optional} containing the
     * minimum element and the result of the downstream collector.
     *
     * <p>This collector provides both the minimum element and an aggregation
     * of all elements that are equal to the minimum.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find shortest string and concatenate all shortest strings
     * Optional<Pair<String, String>> result = Stream.of("a", "bb", "a", "ccc")
     *     .collect(Collectors.minAllWith(
     *         Comparator.comparingInt(String::length),
     *         Collectors.joining(",")));
     * // returns Optional[(a, a,a)]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <R> the result type of the downstream reduction
     * @param comparator a {@code Comparator} to compare the elements
     * @param downstream a {@code Collector} implementing the downstream reduction
     * @return a {@code Collector} which finds the minimum element and applies downstream
     * @throws IllegalArgumentException if {@code comparator} or {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     */
    @Beta
    public static <T, R> Collector<T, ?, Optional<Pair<T, R>>> minAllWith(final Comparator<? super T> comparator, final Collector<? super T, ?, R> downstream)
            throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return minAllWith(comparator, downstream, Fn.identity());
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and smaller than any other element according to the
     * specified {@link Comparator}, applies a downstream collector, and then
     * applies a finisher function to the result.
     *
     * <p>This collector provides maximum flexibility by allowing transformation
     * of the final result.</p>
     *
     * <p>If several minimal elements compare equal, the pair contains the first encountered one.
     * Consequently, the returned collector does not have the
     * {@link Characteristics#UNORDERED UNORDERED} characteristic.</p>
     *
     * <p>Whenever a strictly smaller element is encountered, a fresh downstream accumulation
     * container is obtained from the downstream supplier. This permits downstream collectors
     * whose accumulation state cannot be reset by clearing collection or map elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find minimum and format result
     * String result = Stream.of(1, 3, 1, 5, 1)
     *     .collect(Collectors.minAllWith(
     *         Comparator.naturalOrder(),
     *         Collectors.counting(),
     *         opt -> opt.map(p -> "Min: " + p.left() + ", Count: " + p.right())
     *                   .orElse("No elements")));
     * // returns "Min: 1, Count: 3"
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <R> the result type of the downstream reduction
     * @param <RR> the final result type after applying the finisher
     * @param comparator a {@code Comparator} to compare the elements
     * @param downstream a {@code Collector} implementing the downstream reduction
     * @param finisher a function to apply to the final result
     * @return a {@code Collector} which finds the minimum and transforms the result
     * @throws IllegalArgumentException if {@code comparator}, {@code downstream}, or {@code finisher} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     */
    @Beta
    public static <T, R, RR> Collector<T, ?, RR> minAllWith(final Comparator<? super T> comparator, final Collector<? super T, ?, R> downstream,
            final Function<? super Optional<Pair<T, R>>, ? extends RR> finisher) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return maxAllWith(Comparators.reverseOrder(comparator), downstream, finisher);
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and bigger than any other element according to the natural
     * order. The found elements are collected to {@link List}. {@code null} elements
     * are placed first in the ordering (so {@code null} elements are returned only when
     * all stream elements are {@code null}).
     *
     * <p>Copied from <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License v2 and may be modified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find all maximum integers
     * List<Integer> maxs = Stream.of(3, 5, 4, 5, 1, 5)
     *     .collect(Collectors.maxAll());
     * // returns [5, 5, 5]
     *
     * // Find all lexicographically largest strings
     * List<String> largest = Stream.of("apple", "pie", "banana", "cherry")
     *     .collect(Collectors.maxAll());
     * // returns ["pie"]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @return a {@code Collector} which finds all the maximal elements and
     *         collects them to the {@code List}.
     * @see #maxAll(Comparator)
     * @see #maxAll(Collector)
     */
    public static <T extends Comparable<? super T>> Collector<T, ?, List<T>> maxAll() {
        return maxAll(Comparators.nullsFirst());
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and bigger than any other element according to the
     * specified {@link Comparator}. The found elements are collected to
     * {@link List}.
     *
     * <p>Copied from <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License v2 and may be modified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find all people with the maximum age
     * List<Person> oldest = people.stream()
     *     .collect(Collectors.maxAll(Comparator.comparingInt(Person::getAge)));
     *
     * // Find all strings with maximum length
     * List<String> longest = Stream.of("Apple", "pie", "banana", "cherry")
     *     .collect(Collectors.maxAll(Comparator.comparingInt(String::length)));
     * // returns ["banana", "cherry"]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param comparator a {@code Comparator} to compare the elements
     * @return a {@code Collector} which finds all the maximal elements and
     *         collects them to the {@code List}.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @see #maxAll(Comparator, Collector)
     * @see #maxAll()
     */
    public static <T> Collector<T, ?, List<T>> maxAll(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return maxAll(comparator, Integer.MAX_VALUE);
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and bigger than any other element according to the
     * specified {@link Comparator}, collecting at most the specified number of elements.
     *
     * <p>This collector is useful when you want to find all maximal elements but
     * limit the result size for memory efficiency.</p>
     *
     * <p>Comparator-equal elements are retained in encounter order: when there are more than {@code atMostSize}
     * maximal elements, the first {@code atMostSize} of them are collected (an {@code atMostSize} of {@code 0}
     * always gives an empty list). Consequently, the returned
     * collector does not have the {@link Characteristics#UNORDERED UNORDERED} characteristic.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find at most 3 maximum values
     * List<Integer> maxs = Stream.of(5, 3, 5, 1, 5, 2)
     *     .collect(Collectors.maxAll(Comparator.naturalOrder(), 3));
     * // returns [5, 5, 5]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param comparator a {@code Comparator} to compare the elements
     * @param atMostSize the maximum number of maximal elements to collect
     * @return a {@code Collector} which finds at most the specified number of maximal elements
     * @throws IllegalArgumentException if {@code comparator} is {@code null} or {@code atMostSize} is negative.
     */
    public static <T> Collector<T, ?, List<T>> maxAll(final Comparator<? super T> comparator, final int atMostSize) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);
        N.checkArgNotNegative(atMostSize, cs.atMostSize);

        final Supplier<Pair<T, List<T>>> supplier = () -> {
            final List<T> list = new ArrayList<>(Math.min(16, atMostSize));
            return Pair.of((T) NONE, list);
        };

        final BiConsumer<Pair<T, List<T>>, T> accumulator = (a, t) -> {
            if (a.left() == NONE) {
                a.setLeft(t);

                if (a.right().size() < atMostSize) {
                    a.right().add(t);
                }
            } else {
                final int cmp = comparator.compare(t, a.left());

                if (cmp > 0) {
                    a.setLeft(t);

                    if (a.right().size() > 16) {
                        // A long run of earlier ties may have grown the list: start a new one rather than keep that capacity.
                        a.setRight(new ArrayList<>(Math.min(16, atMostSize)));
                    } else {
                        a.right().clear();
                    }
                }

                if ((cmp >= 0) && (a.right().size() < atMostSize)) {
                    a.right().add(t);
                }
            }
        };

        final BinaryOperator<Pair<T, List<T>>> combiner = (a, b) -> {
            if (b.left() == NONE) {
                return a;
            } else if (a.left() == NONE) {
                return b;
            }

            final int cmp = comparator.compare(a.left(), b.left());

            if (cmp > 0) {
                return a;
            } else if (cmp < 0) {
                return b;
            }

            if (a.right().size() < atMostSize) {
                if (b.right().size() <= atMostSize - a.right().size()) {
                    a.right().addAll(b.right());
                } else {
                    a.right().addAll(b.right().subList(0, atMostSize - a.right().size()));
                }
            }

            return a;
        };

        final Function<Pair<T, List<T>>, List<T>> finisher = Pair::right;

        // Comparator-equal elements retain encounter order in the result list.
        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and bigger than any other element according to the natural
     * order. The found elements are reduced using the specified downstream
     * {@code Collector}. {@code null} elements are placed first in the ordering.
     *
     * <p>Copied from <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License v2 and may be modified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Count how many maximum values exist
     * Long maxCount = Stream.of(3, 5, 4, 5, 1, 5)
     *     .collect(Collectors.maxAll(Collectors.counting()));
     * // returns 3
     *
     * // Join all maximum strings with a delimiter
     * String joined = Stream.of("apple", "pie", "banana", "cherry")
     *     .collect(Collectors.maxAll(Collectors.joining(" & ")));
     * // returns "pie"
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <R> the result type of the downstream reduction
     * @param downstream a {@code Collector} implementing the downstream
     *        reduction
     * @return a {@code Collector} which finds all the maximal elements.
     * @throws IllegalArgumentException if {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     * @see #maxAll(Comparator, Collector)
     * @see #maxAll(Comparator)
     * @see #maxAll()
     */
    public static <T extends Comparable<? super T>, R> Collector<T, ?, R> maxAll(final Collector<? super T, ?, R> downstream) throws IllegalArgumentException {
        return maxAll(Comparators.<T> nullsFirst(), downstream);
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and bigger than any other element according to the
     * specified {@link Comparator}. The found elements are reduced using the
     * specified downstream {@code Collector}.
     *
     * <p>Copied from <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License v2 and may be modified.</p>
     *
     * <p>The returned collector is unordered only when the downstream collector is unordered;
     * otherwise comparator-equal elements retain the downstream collector's encounter-order requirements.</p>
     *
     * <p>Whenever a strictly greater element is encountered, a fresh downstream accumulation
     * container is obtained from the downstream supplier. This permits downstream collectors
     * whose accumulation state cannot be reset by clearing collection or map elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find all people with maximum age and collect to a set
     * Set<Person> oldest = people.stream()
     *     .collect(Collectors.maxAll(
     *         Comparator.comparingInt(Person::getAge),
     *         Collectors.toSet()));
     *
     * // Calculate average price of all products with maximum price
     * double avgMaxPrice = products.stream()
     *     .collect(Collectors.maxAll(
     *         Comparator.comparingDouble(Product::getPrice),
     *         Collectors.averagingDouble(Product::getPrice)));
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <R> the result type of the downstream reduction
     * @param comparator a {@code Comparator} to compare the elements
     * @param downstream a {@code Collector} implementing the downstream
     *        reduction
     * @return a {@code Collector} which finds all the maximal elements.
     * @throws IllegalArgumentException if {@code comparator} or {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     * @see #maxAll(Comparator)
     * @see #maxAll(Collector)
     * @see #maxAll()
     */
    public static <T, R> Collector<T, ?, R> maxAll(final Comparator<? super T> comparator, final Collector<? super T, ?, R> downstream)
            throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);
        N.checkArgNotNull(downstream, cs.downstream);

        final Set<Characteristics> downstreamCharacteristics = characteristicsOrEmpty(downstream);
        final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
        final BiConsumer<Object, ? super T> downstreamAccumulator = (BiConsumer<Object, ? super T>) downstream.accumulator();
        final BinaryOperator<Object> downstreamCombiner = (BinaryOperator<Object>) downstream.combiner();
        checkDownstreamComponents(downstreamSupplier, downstreamAccumulator, downstreamCombiner);
        final Function<Object, R> downstreamFinisher = downstreamFinisher((Collector<? super T, Object, R>) downstream, downstreamCharacteristics);
        final Supplier<Pair<T, Object>> supplier = () -> Pair.of((T) none(), downstreamSupplier.get());

        final BiConsumer<Pair<T, Object>, T> accumulator = (a, t) -> {
            if (a.left() == NONE) {
                a.setLeft(t);
                downstreamAccumulator.accept(a.right(), t);
            } else {
                final int cmp = comparator.compare(t, a.left());

                if (cmp > 0) {
                    // Downstream accumulation containers are opaque. clear() is not guaranteed to
                    // restore state outside Collection/Map elements, so obtain a fresh identity.
                    a.setRight(downstreamSupplier.get());
                    a.setLeft(t);
                }

                if (cmp >= 0) {
                    downstreamAccumulator.accept(a.right(), t);
                }
            }
        };

        final BinaryOperator<Pair<T, Object>> combiner = (a, b) -> {
            if (b.left() == NONE) {
                return a;
            } else if (a.left() == NONE) {
                return b;
            }

            final int cmp = comparator.compare(a.left(), b.left());

            if (cmp > 0) {
                return a;
            } else if (cmp < 0) {
                return b;
            }

            a.setRight(downstreamCombiner.apply(a.right(), b.right()));

            return a;
        };

        final Function<Pair<T, Object>, R> finisher = t -> downstreamFinisher.apply(t.right());

        // Selecting the maximum is order-insensitive, but accumulating comparator-equal
        // elements is only unordered when the downstream collector is unordered.
        final Characteristics[] characteristics = downstreamCharacteristics.contains(Characteristics.UNORDERED) ? CH_UNORDERED_NOID : CH_NOID;
        return create(supplier, accumulator, combiner, finisher, characteristics);
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and bigger than any other element according to the natural
     * order, returning an {@code Optional} containing the maximum element and the
     * result of the downstream collector. {@code null} elements are placed first in the ordering.
     *
     * <p>This collector is useful when you need both the maximum element and
     * some aggregation of all maximum elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find maximum value and sum of all maximums
     * Optional<Pair<Integer, Integer>> result = Stream.of(5, 3, 5, 1, 5)
     *     .collect(Collectors.maxAllWith(Collectors.summingInt(i -> i)));
     * // returns Optional[(5, 15)]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <R> the result type of the downstream reduction
     * @param downstream a {@code Collector} implementing the downstream reduction
     * @return a {@code Collector} which finds the maximum element and applies downstream
     * @throws IllegalArgumentException if {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     */
    @Beta
    public static <T extends Comparable<? super T>, R> Collector<T, ?, Optional<Pair<T, R>>> maxAllWith(final Collector<? super T, ?, R> downstream)
            throws IllegalArgumentException {
        return maxAllWith(Comparators.<T> nullsFirst(), downstream);
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and bigger than any other element according to the
     * specified {@link Comparator}, returning an {@code Optional} containing the
     * maximum element and the result of the downstream collector.
     *
     * <p>This collector provides both the maximum element and an aggregation
     * of all elements that are equal to the maximum.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find longest strings and join them
     * Optional<Pair<String, String>> result = Stream.of("abc", "xy", "def")
     *     .collect(Collectors.maxAllWith(
     *         Comparator.comparingInt(String::length),
     *         Collectors.joining("-")));
     * // returns Optional[(abc, abc-def)]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <R> the result type of the downstream reduction
     * @param comparator a {@code Comparator} to compare the elements
     * @param downstream a {@code Collector} implementing the downstream reduction
     * @return a {@code Collector} which finds the maximum element and applies downstream
     * @throws IllegalArgumentException if {@code comparator} or {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     */
    @Beta
    public static <T, R> Collector<T, ?, Optional<Pair<T, R>>> maxAllWith(final Comparator<? super T> comparator, final Collector<? super T, ?, R> downstream)
            throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return maxAllWith(comparator, downstream, Fn.identity());
    }

    /**
     * Returns a {@code Collector} which finds all the elements which are equal
     * to each other and bigger than any other element according to the
     * specified {@link Comparator}, applies a downstream collector, and then
     * applies a finisher function to the result.
     *
     * <p>This collector provides maximum flexibility by allowing transformation
     * of the final result.</p>
     *
     * <p>If several maximal elements compare equal, the pair contains the first encountered one.
     * Consequently, the returned collector does not have the
     * {@link Characteristics#UNORDERED UNORDERED} characteristic.</p>
     *
     * <p>Whenever a strictly greater element is encountered, a fresh downstream accumulation
     * container is obtained from the downstream supplier. This permits downstream collectors
     * whose accumulation state cannot be reset by clearing collection or map elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find maximum and create custom result
     * boolean hasMax = Stream.of(1, 3, 5, 5, 2)
     *     .collect(Collectors.maxAllWith(
     *         Comparator.naturalOrder(),
     *         Collectors.toList(),
     *         opt -> opt.isPresent() && opt.get().right().size() > 1));
     * // returns true (multiple elements with max value 5)
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <R> the result type of the downstream reduction
     * @param <RR> the final result type after applying the finisher
     * @param comparator a {@code Comparator} to compare the elements
     * @param downstream a {@code Collector} implementing the downstream reduction
     * @param finisher a function to apply to the final result
     * @return a {@code Collector} which finds the maximum and transforms the result
     * @throws IllegalArgumentException if {@code comparator}, {@code downstream}, or {@code finisher} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     */
    @Beta
    public static <T, R, RR> Collector<T, ?, RR> maxAllWith(final Comparator<? super T> comparator, final Collector<? super T, ?, R> downstream,
            final Function<? super Optional<Pair<T, R>>, ? extends RR> finisher) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);
        N.checkArgNotNull(downstream, cs.downstream);
        N.checkArgNotNull(finisher, cs.finisher);

        final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
        final BiConsumer<Object, ? super T> downstreamAccumulator = (BiConsumer<Object, ? super T>) downstream.accumulator();
        final BinaryOperator<Object> downstreamCombiner = (BinaryOperator<Object>) downstream.combiner();
        checkDownstreamComponents(downstreamSupplier, downstreamAccumulator, downstreamCombiner);
        final Function<Object, R> downstreamFinisher = downstreamFinisher((Collector<? super T, Object, R>) downstream);
        final Supplier<Pair<T, Object>> supplier = () -> Pair.of((T) none(), downstreamSupplier.get());

        final BiConsumer<Pair<T, Object>, T> accumulator = (a, t) -> {
            if (a.left() == NONE) {
                a.setLeft(t);
                downstreamAccumulator.accept(a.right(), t);
            } else {
                final int cmp = comparator.compare(t, a.left());

                if (cmp > 0) {
                    // See maxAll(comparator, downstream): a fresh downstream identity is required.
                    a.setRight(downstreamSupplier.get());
                    a.setLeft(t);
                }

                if (cmp >= 0) {
                    downstreamAccumulator.accept(a.right(), t);
                }
            }
        };

        final BinaryOperator<Pair<T, Object>> combiner = (a, b) -> {
            if (b.left() == NONE) {
                return a;
            } else if (a.left() == NONE) {
                return b;
            }

            final int cmp = comparator.compare(a.left(), b.left());

            if (cmp > 0) {
                return a;
            } else if (cmp < 0) {
                return b;
            } else {
                a.setRight(downstreamCombiner.apply(a.right(), b.right()));
                return a;
            }
        };

        final Function<Pair<T, Object>, RR> finalFinisher = a -> {
            final Optional<Pair<T, R>> result = a.left() == NONE ? Optional.empty() : Optional.of(Pair.of(a.left(), downstreamFinisher.apply(a.right())));

            return finisher.apply(result);
        };

        // The representative maximum stored in Pair.left is the first comparator-equal element,
        // so the result remains encounter-order-sensitive even with an unordered downstream.
        return create(supplier, accumulator, combiner, finalFinisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that finds both the minimum and maximum elements from
     * a stream of {@code Comparable} elements.
     *
     * <p>This collector finds both the minimum and maximum elements according to their
     * natural ordering. Null values are ignored if the stream contains any {@code non-null} element.
     * If the stream is empty, an empty {@code Optional} is returned. If all elements are
     * {@code null}, an {@code Optional} containing {@code Pair.of(null, null)} is returned.</p>
     *
     * <p>The collector produces a stable result for ordered streams: if several
     * minimal or maximal elements appear, the collector always selects the
     * first encountered.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find min and max from a stream of integers
     * Optional<Pair<Integer, Integer>> result = Stream.of(5, 2, 8, 1, 9)
     *     .collect(Collectors.minMax());
     * // returns Optional[(1, 9)]
     * }</pre>
     *
     * @param <T> the type of input elements, must be Comparable
     * @return a {@code Collector} which finds the minimum and maximum elements,
     *         wrapped in an {@code Optional<Pair>}
     */
    public static <T extends Comparable<? super T>> Collector<T, ?, Optional<Pair<T, T>>> minMax() {
        return naturalMinMax(a -> a.present ? Optional.of(Pair.of(a.min, a.max)) : Optional.empty());
    }

    /**
     * Returns a {@code Collector} that finds both the minimum and maximum elements from
     * a stream according to the specified comparator.
     *
     * <p>This collector finds both the minimum and maximum elements according to the
     * provided comparator. If the stream is empty, an empty {@code Optional} is returned.
     * Null input elements are passed to the comparator, so a null-aware comparator can select
     * {@code null} as a legitimate minimum or maximum.</p>
     *
     * <p>The collector produces a stable result for ordered streams: if several
     * minimal or maximal elements appear, the collector always selects the
     * first encountered.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find shortest and longest strings
     * Optional<Pair<String, String>> result = Stream.of("a", "abc", "ab", "abcd")
     *     .collect(Collectors.minMax(Comparator.comparing(String::length)));
     * // returns Optional[(a, abcd)]
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param comparator comparator used to compare elements
     * @return a {@code Collector} which finds the minimum and maximum elements,
     *         wrapped in an {@code Optional<Pair>}
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @see #minMax(Comparator, BiFunction)
     */
    public static <T> Collector<T, ?, Optional<Pair<T, T>>> minMax(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return minMax(comparator, Fn.pair());
    }

    /**
     * Returns a {@code Collector} which finds the minimal and maximal element
     * according to the supplied comparator, then applies finisher function to
     * them producing the final result.
     *
     * <p>This collector is useful when you need to perform a custom operation on
     * the minimum and maximum elements found. The finisher function is only called
     * if the stream contains at least one element.</p>
     *
     * <p>This collector produces a stable result for ordered streams: if several
     * minimal or maximal elements appear, the collector always selects the
     * first encountered.</p>
     *
     * <p>If there are no input elements, the finisher method is not called and
     * empty {@code Optional} is returned. Otherwise, the finisher result is
     * wrapped into {@code Optional}; a {@code null} finisher result causes a
     * {@link NullPointerException}. Null input elements are passed to the supplied comparator, so
     * null-aware comparators can select {@code null} as a legitimate minimum or maximum.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate the range (difference between max and min)
     * Optional<Integer> range = Stream.of(5, 2, 8, 1, 9)
     *     .collect(Collectors.minMax(Integer::compare, (min, max) -> max - min));
     * // returns Optional[8]
     * }</pre>
     *
     * @param <T> the type of the input elements
     * @param <R> the type of the result wrapped into {@code Optional}
     * @param comparator comparator which is used to find the minimal and maximal elements
     * @param finisher a {@link BiFunction} which takes the minimal and maximal elements and produces the final result
     * @return a {@code Collector} which finds minimal and maximal elements
     * @throws IllegalArgumentException if {@code comparator} or {@code finisher} is {@code null}.
     */
    public static <T, R> Collector<T, ?, Optional<R>> minMax(final Comparator<? super T> comparator,
            final BiFunction<? super T, ? super T, ? extends R> finisher) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);
        N.checkArgNotNull(finisher, cs.finisher);

        return minMax(comparator, a -> a.present ? Optional.of((R) finisher.apply(a.min, a.max)) : Optional.empty());
    }

    /**
     * Returns a {@code Collector} that finds both the minimum and maximum elements from
     * a stream by comparing the results of applying the given key extraction function.
     *
     * <p>This collector is useful when you want to find the elements with the minimum
     * and maximum values based on a specific property. The key mapper function extracts
     * a {@code Comparable} value from each element for comparison.</p>
     *
     * <p>{@code null} keys are ordered as by {@link #minBy(Function)} and {@link #maxBy(Function)}: last for the minimum
     * and first for the maximum, so an element whose key is {@code null} is selected only when every key is {@code null}
     * (then the first element is both the minimum and the maximum). The result is the pair of the elements
     * {@code minBy(keyMapper)} and {@code maxBy(keyMapper)} select. {@code keyMapper}
     * is applied exactly once to each element of a stream with two or more elements (the keys of the current
     * minimum and maximum are kept, not re-extracted for every comparison); a single-element stream does not
     * invoke {@code keyMapper}. It must tolerate {@code null} elements if a multi-element stream may contain them.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the person with minimum and maximum age
     * Optional<Pair<Person, Person>> result = people.stream()
     *     .collect(Collectors.minMaxBy(Person::getAge));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param keyMapper function to extract a {@code Comparable} key from elements
     * @return a {@code Collector} which finds the elements with minimum and maximum keys,
     *         wrapped in an {@code Optional<Pair>}
     * @throws IllegalArgumentException if {@code keyMapper} is {@code null}.
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, Optional<Pair<T, T>>> minMaxBy(final Function<? super T, ? extends Comparable> keyMapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);

        return keyedMinMax(keyMapper, a -> a.present ? Optional.of(Pair.of(a.min, a.max)) : Optional.empty());
    }

    /**
     * Returns a {@code Collector} that finds the elements with minimum and maximum keys
     * according to the provided key mapper, then applies a finisher function to produce
     * a final result.
     *
     * <p>This collector combines the functionality of finding min/max by a key with
     * a custom finisher operation. The finisher is only called if the stream contains
     * at least one element, and its result is wrapped into the {@code Optional}: a {@code null}
     * finisher result causes a {@link NullPointerException} during collection.</p>
     *
     * <p>As in {@link #minMaxBy(Function)}, {@code null} keys are ordered as by {@link #minBy(Function)} and
     * {@link #maxBy(Function)}: an element whose key is {@code null} is passed to the finisher only when every key is
     * {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the age difference between youngest and oldest person
     * Optional<Integer> ageDiff = people.stream()
     *     .collect(Collectors.minMaxBy(Person::getAge,
     *         (youngest, oldest) -> oldest.getAge() - youngest.getAge()));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <R> the type of the result wrapped into {@code Optional}
     * @param keyMapper function to extract a {@code Comparable} key from elements
     * @param finisher a {@link BiFunction} which takes the elements with minimum and maximum keys
     *                 and produces the final result
     * @return a {@code Collector} which finds elements with minimum and maximum keys
     *         and applies the finisher function
     * @throws IllegalArgumentException if {@code keyMapper} or {@code finisher} is {@code null}.
     */
    @SuppressWarnings("rawtypes")
    public static <T, R> Collector<T, ?, Optional<R>> minMaxBy(final Function<? super T, ? extends Comparable> keyMapper,
            final BiFunction<? super T, ? super T, ? extends R> finisher) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(finisher, cs.finisher);

        return keyedMinMax(keyMapper, a -> a.present ? Optional.of((R) finisher.apply(a.min, a.max)) : Optional.empty());
    }

    /**
     * Returns a {@code Collector} that finds both the minimum and maximum elements from
     * a stream of {@code Comparable} elements, returning a default value if the stream is empty.
     *
     * <p>This collector is similar to {@link #minMax()}, but instead of returning an
     * {@code Optional}, it returns the result of the supplier function when the stream
     * is empty. Null values are ignored if the stream contains any {@code non-null} element. If
     * all elements are {@code null}, {@code Pair.of(null, null)} is returned.</p>
     *
     * <p>For an empty stream the result is a new {@code Pair} holding the two elements of the pair obtained from
     * {@code supplierForEmpty} (not that pair itself), or {@code null} if the supplier returns {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find min and max with default values
     * Pair<Integer, Integer> result = Stream.<Integer>empty()
     *     .collect(Collectors.minMaxOrElseGet(() -> Pair.of(0, 100)));
     * // result is (0, 100)
     * }</pre>
     *
     * @param <T> the type of input elements, must be Comparable
     * @param supplierForEmpty supplier that provides a default {@code Pair} when stream is empty
     * @return a {@code Collector} which finds the minimum and maximum elements,
     *         or returns the supplied default if stream is empty
     * @throws IllegalArgumentException if {@code supplierForEmpty} is {@code null}.
     */
    public static <T extends Comparable<? super T>> Collector<T, ?, Pair<T, T>> minMaxOrElseGet(
            final Supplier<? extends Pair<? extends T, ? extends T>> supplierForEmpty) throws IllegalArgumentException {
        N.checkArgNotNull(supplierForEmpty, cs.supplierForEmpty);

        return naturalMinMax(a -> {
            if (a.present) {
                return Pair.of(a.min, a.max);
            }
            // Copy into a fresh Pair<T, T> instead of unchecked-casting mutable Pair<? extends T, ? extends T>.
            final Pair<? extends T, ? extends T> fallback = supplierForEmpty.get();
            return fallback == null ? null : Pair.of(fallback.left(), fallback.right());
        });
    }

    /**
     * Returns a {@code Collector} that finds both the minimum and maximum elements according
     * to the specified comparator, returning a default value if the stream is empty.
     *
     * <p>This collector finds both extremes according to the given comparator.
     * If the stream is empty, the supplier function is called to provide a default result.
     * Null input elements are passed to the comparator, so a null-aware comparator can select
     * {@code null} as a legitimate minimum or maximum without invoking the fallback.</p>
     *
     * <p>For an empty stream the result is a new {@code Pair} holding the two elements of the pair obtained from
     * {@code supplierForEmpty} (not that pair itself), or {@code null} if the supplier returns {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find shortest and longest strings with defaults
     * Pair<String, String> result = Stream.<String>empty()
     *     .collect(Collectors.minMaxOrElseGet(
     *         Comparator.comparing(String::length),
     *         () -> Pair.of("", "default")));
     * // result is (empty string, "default")
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param comparator comparator used to compare elements
     * @param supplierForEmpty supplier that provides a default {@code Pair} when stream is empty
     * @return a {@code Collector} which finds the minimum and maximum elements,
     *         or returns the supplied default if stream is empty
     * @throws IllegalArgumentException if {@code comparator} or {@code supplierForEmpty} is {@code null}.
     */
    public static <T> Collector<T, ?, Pair<T, T>> minMaxOrElseGet(final Comparator<? super T> comparator,
            final Supplier<? extends Pair<? extends T, ? extends T>> supplierForEmpty) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);
        N.checkArgNotNull(supplierForEmpty, cs.supplierForEmpty);

        return minMax(comparator, a -> {
            if (a.present) {
                return Pair.of(a.min, a.max);
            }
            final Pair<? extends T, ? extends T> fallback = supplierForEmpty.get();
            return fallback == null ? null : Pair.of(fallback.left(), fallback.right());
        });
    }

    /**
     * Returns a {@code Collector} that finds both the minimum and maximum elements from
     * a stream of {@code Comparable} elements, throwing an exception if the stream is empty.
     *
     * <p>This collector is useful when an empty stream represents an error condition
     * in your application logic. Null values are ignored if the stream contains any
     * {@code non-null} element. If all elements are {@code null}, {@code Pair.of(null, null)}
     * is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // This will throw NoSuchElementException if stream is empty
     * Pair<Integer, Integer> result = Stream.of(5, 2, 8, 1, 9)
     *     .collect(Collectors.minMaxOrElseThrow());
     * // result is (1, 9)
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NoSuchElementException} if the stream is empty.</p>
     *
     * @param <T> the type of input elements, must be Comparable
     * @return a {@code Collector} which finds the minimum and maximum elements
     */
    public static <T extends Comparable<? super T>> Collector<T, ?, Pair<T, T>> minMaxOrElseThrow() {
        return naturalMinMax(a -> {
            if (a.present) {
                return Pair.of(a.min, a.max);
            } else {
                throw noSuchElementExceptionSupplier.get();
            }
        });
    }

    /**
     * Returns a {@code Collector} that finds both the minimum and maximum elements according
     * to the specified comparator, throwing an exception if the stream is empty.
     *
     * <p>This collector finds both extremes according to the given comparator.
     * If the stream is empty, a {@code NoSuchElementException} is thrown. Null input elements
     * are passed to the comparator, so a null-aware comparator can select {@code null} as a
     * legitimate minimum or maximum.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find shortest and longest strings (throws if empty)
     * Pair<String, String> result = Stream.of("a", "abc", "ab")
     *     .collect(Collectors.minMaxOrElseThrow(
     *         Comparator.comparing(String::length)));
     * // result is ("a", "abc")
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NoSuchElementException} if the stream is empty.</p>
     *
     * @param <T> the type of input elements
     * @param comparator comparator used to compare elements
     * @return a {@code Collector} which finds the minimum and maximum elements
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    public static <T> Collector<T, ?, Pair<T, T>> minMaxOrElseThrow(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return minMax(comparator, a -> {
            if (a.present) {
                return Pair.of(a.min, a.max);
            }

            throw noSuchElementExceptionSupplier.get();
        });
    }

    private static <T, R> Collector<T, ?, R> minMax(final Comparator<? super T> comparator, final Function<MinMaxHolder<T>, R> finisher) {

        final Supplier<MinMaxHolder<T>> supplier = () -> new MinMaxHolder<>(comparator);

        return create(supplier, MinMaxHolder::accept, MinMaxHolder::combine, finisher, CH_NOID);
    }

    private static final class MinMaxHolder<T> {
        private final Comparator<? super T> comparator;
        private T min;
        private T max;
        private boolean present;

        MinMaxHolder(final Comparator<? super T> comparator) {
            this.comparator = comparator;
        }

        void accept(final T value) {
            if (!present) {
                // No comparator call for the first element (as in r156 and in min/max/reducing): a singleton stream is its own
                // minimum and maximum, and a key-extracting comparator is never invoked for it.
                min = value;
                max = value;
                present = true;
                return;
            }

            if (comparator.compare(value, min) < 0) {
                min = value;
            } else if (comparator.compare(value, max) > 0) {
                max = value;
            }
        }

        MinMaxHolder<T> combine(final MinMaxHolder<T> other) {
            if (!other.present) {
                return this;
            } else if (!present) {
                min = other.min;
                max = other.max;
                present = true;
                return this;
            }

            // Keep the left (earlier) value on ties to preserve encounter-order stability.
            if (comparator.compare(other.min, min) < 0) {
                min = other.min;
            }

            if (comparator.compare(other.max, max) > 0) {
                max = other.max;
            }

            return this;
        }
    }

    /**
     * The implementation of the {@code minMaxBy} overloads: the minimum as {@code minBy(keyMapper)} and the maximum as
     * {@code maxBy(keyMapper)} select them ({@code null} keys last for the minimum and first for the maximum), with the
     * same first-encountered tie-breaking.
     */
    @SuppressWarnings("rawtypes")
    private static <T, R> Collector<T, ?, R> keyedMinMax(final Function<? super T, ? extends Comparable> keyMapper,
            final Function<KeyedMinMaxHolder<T>, R> finisher) {
        final Supplier<KeyedMinMaxHolder<T>> supplier = () -> new KeyedMinMaxHolder<>(keyMapper);

        return create(supplier, KeyedMinMaxHolder::accept, KeyedMinMaxHolder::combine, finisher, CH_NOID);
    }

    /**
     * Accumulation container of {@link #keyedMinMax(Function, Function)}: the minimum and maximum elements seen so far
     * and their keys.
     */
    @SuppressWarnings("rawtypes")
    private static final class KeyedMinMaxHolder<T> {
        // deep review 2026-11-27 (owner decision): the key orders of minBy (null keys last) and maxBy (null keys first);
        // minMaxBy used Comparators.comparingBy (null keys first) for both, so a null key was always the minimum.
        /** The key order of {@link Comparators#nullsLastBy(Function)} (minBy), used for the minimum. */
        @SuppressWarnings("unchecked")
        private static final Comparator<Comparable> MIN_KEY_ORDER = Comparators.<Comparable> nullsLast();

        /** The key order of {@link Comparators#nullsFirstBy(Function)} (maxBy), used for the maximum. */
        @SuppressWarnings("unchecked")
        private static final Comparator<Comparable> MAX_KEY_ORDER = Comparators.<Comparable> nullsFirst();

        private final Function<? super T, ? extends Comparable> keyMapper;
        private T min;
        private T max;
        private Comparable minKey;
        private Comparable maxKey;
        private boolean minKeyed;
        private boolean maxKeyed;
        private boolean present;

        KeyedMinMaxHolder(final Function<? super T, ? extends Comparable> keyMapper) {
            this.keyMapper = keyMapper;
        }

        void accept(final T value) {
            if (!present) {
                // deep review 2026-11-27 G07: keys are extracted once per element and kept for the current minimum and
                // maximum (the comparator form extracted both keys in every comparison: up to four extractions per
                // element). The first element's key is extracted only when a second element arrives, so a
                // single-element stream still never invokes keyMapper.
                min = value;
                max = value;
                present = true;
                return;
            }

            // Evaluate the incoming element's key first (matching comparingBy(keyMapper).compare(value, min)),
            // while caching minKey/maxKey so keyMapper runs at most once per element.
            final Comparable key = keyMapper.apply(value);

            // Two independent checks: with different null orders a non-null key can replace both a null minimum key and a
            // null maximum key (the first element's key was null).
            if (MIN_KEY_ORDER.compare(key, minKey()) < 0) {
                min = value;
                minKey = key;
                minKeyed = true;
            }

            if (MAX_KEY_ORDER.compare(key, maxKey()) > 0) {
                max = value;
                maxKey = key;
                maxKeyed = true;
            }
        }

        KeyedMinMaxHolder<T> combine(final KeyedMinMaxHolder<T> other) {
            if (!other.present) {
                return this;
            } else if (!present) {
                return other;
            }

            final Comparable curMinKey = minKey();
            final Comparable curMaxKey = maxKey();

            // Keep the left (earlier) value on ties to preserve encounter-order stability.
            if (MIN_KEY_ORDER.compare(other.minKey(), curMinKey) < 0) {
                min = other.min;
                minKey = other.minKey;
                minKeyed = true;
            }

            if (MAX_KEY_ORDER.compare(other.maxKey(), curMaxKey) > 0) {
                max = other.max;
                maxKey = other.maxKey;
                maxKeyed = true;
            }

            return this;
        }

        // A minimum or maximum whose key was never extracted is still the first element; when both are, they share its key.
        private Comparable minKey() {
            if (!minKeyed) {
                minKey = keyMapper.apply(min);
                minKeyed = true;

                if (!maxKeyed) {
                    maxKey = minKey;
                    maxKeyed = true;
                }
            }

            return minKey;
        }

        private Comparable maxKey() {
            if (!maxKeyed) {
                maxKey = keyMapper.apply(max);
                maxKeyed = true;

                if (!minKeyed) {
                    minKey = maxKey;
                    minKeyed = true;
                }
            }

            return maxKey;
        }
    }

    @SuppressWarnings("unchecked")
    static <T> T none() { //NOSONAR
        return (T) NONE;
    }

    /**
     * Returns a {@code Collector} that produces the sum of an integer-valued function
     * applied to the input elements.
     *
     * <p>This collector sums up integer values extracted from the stream elements.
     * If no elements are present, the result is 0. The sum is computed using
     * integer arithmetic, which may overflow for large values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum the lengths of all strings
     * Integer totalLength = Stream.of("hello", "world", "!")
     *     .collect(Collectors.summingInt(String::length));
     * // returns 11
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper function to extract an integer value from an element
     * @return a {@code Collector} that produces the sum of the extracted values
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    public static <T> Collector<T, ?, Integer> summingInt(final ToIntFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<int[], T> accumulator = (a, t) -> a[0] += mapper.applyAsInt(t);

        return create(SummingInt_Supplier, accumulator, SummingInt_Combiner, SummingInt_Finisher, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the sum of an integer-valued function
     * applied to the input elements, with the result as a {@code Long}.
     *
     * <p>This collector is similar to {@link #summingInt(ToIntFunction)} but returns
     * a {@code Long} result so the sum can exceed the {@code int} range. Each value is
     * widened before addition; the {@code long} sum still wraps on overflow.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum large numbers safely
     * Long total = Stream.of(1_000_000, 2_000_000, 3_000_000)
     *     .collect(Collectors.summingIntToLong(i -> i));
     * // returns 6000000L
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper function to extract an integer value from an element
     * @return a {@code Collector} that produces the sum as a {@code Long}
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    public static <T> Collector<T, ?, Long> summingIntToLong(final ToIntFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<long[], T> accumulator = (a, t) -> a[0] += mapper.applyAsInt(t);

        return create(SummingIntToLong_Supplier, accumulator, SummingIntToLong_Combiner, SummingIntToLong_Finisher, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the sum of a long-valued function
     * applied to the input elements.
     *
     * <p>This collector sums up long values extracted from the stream elements.
     * If no elements are present, the result is 0L. The sum is computed using
     * long arithmetic, which may overflow for very large values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum file sizes
     * Long totalSize = files.stream()
     *     .collect(Collectors.summingLong(File::length));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper function to extract a long value from an element
     * @return a {@code Collector} that produces the sum of the extracted values
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    public static <T> Collector<T, ?, Long> summingLong(final ToLongFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<long[], T> accumulator = (a, t) -> a[0] += mapper.applyAsLong(t);

        return create(SummingLong_Supplier, accumulator, SummingLong_Combiner, SummingLong_Finisher, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the sum of a double-valued function
     * applied to the input elements.
     *
     * <p>This collector sums up double values extracted from the stream elements.
     * If no elements are present, the result is 0.0. The sum is computed using
     * Kahan summation algorithm for improved numerical accuracy with floating-point values.</p>
     *
     * <p>Floating-point addition remains order-sensitive even with compensated summation,
     * so the returned collector does not have the {@link Characteristics#UNORDERED UNORDERED}
     * characteristic.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum prices with decimal values
     * Double totalPrice = items.stream()
     *     .collect(Collectors.summingDouble(Item::getPrice));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper function to extract a double value from an element
     * @return a {@code Collector} that produces the sum of the extracted values
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    public static <T> Collector<T, ?, Double> summingDouble(final ToDoubleFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<KahanSummation, T> accumulator = (a, t) -> a.add(mapper.applyAsDouble(t));

        return create(SummingDouble_Supplier, accumulator, SummingDouble_Combiner, SummingDouble_Finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the sum of {@code BigInteger} values
     * extracted from the input elements.
     *
     * <p>This collector is useful for summing very large integer values that exceed
     * the range of primitive types. If no elements are present, the result is
     * {@code BigInteger.ZERO}. A {@code null} value returned by {@code mapper} causes a
     * {@link NullPointerException} during reduction.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum very large numbers
     * BigInteger total = Stream.of("1000000000000000000", "2000000000000000000")
     *     .collect(Collectors.summingBigInteger(BigInteger::new));
     * // returns 3000000000000000000
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper function to extract a {@code BigInteger} value from an element
     * @return a {@code Collector} that produces the sum of the extracted values
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    public static <T> Collector<T, ?, BigInteger> summingBigInteger(final Function<? super T, BigInteger> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<BigInteger[], T> accumulator = (a, t) -> a[0] = a[0].add(Objects.requireNonNull(mapper.apply(t), "mapper returned null"));

        return create(SummingBigInteger_Supplier, accumulator, SummingBigInteger_Combiner, SummingBigInteger_Finisher, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the sum of {@code BigDecimal} values
     * extracted from the input elements.
     *
     * <p>This collector is useful for precise decimal arithmetic, especially for
     * financial calculations. If no elements are present, the result is
     * {@code BigDecimal.ZERO}. A {@code null} value returned by {@code mapper} causes a
     * {@link NullPointerException} during reduction.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum monetary values precisely
     * BigDecimal totalAmount = transactions.stream()
     *     .collect(Collectors.summingBigDecimal(Transaction::getAmount));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper function to extract a {@code BigDecimal} value from an element
     * @return a {@code Collector} that produces the sum of the extracted values
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    public static <T> Collector<T, ?, BigDecimal> summingBigDecimal(final Function<? super T, BigDecimal> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<BigDecimal[], T> accumulator = (a, t) -> a[0] = a[0].add(Objects.requireNonNull(mapper.apply(t), "mapper returned null"));

        return create(SummingBigDecimal_Supplier, accumulator, SummingBigDecimal_Combiner, SummingBigDecimal_Finisher, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of an integer-valued
     * function applied to the input elements.
     *
     * <p>This collector computes the average by mapping each element to an integer value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * If no elements are present in the stream, the result is 0.0. The average is computed
     * and returned as a double-precision floating-point value to preserve fractional precision.</p>
     *
     * <p>This method delegates to the standard Java {@link java.util.stream.Collectors#averagingInt(ToIntFunction)}
     * implementation for compatibility with the Java Stream API.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average length of strings
     * Double avgLength = Stream.of("hello", "world", "!")
     *     .collect(Collectors.averagingInt(String::length));
     * // returns 3.6666666666666665 (average of 5, 5, and 1)
     *
     * // Calculate average age of people
     * List<Person> people = Arrays.asList(
     *     new Person("Alice", 25),
     *     new Person("Bob", 30),
     *     new Person("Charlie", 35)
     * );
     * Double avgAge = people.stream()
     *     .collect(Collectors.averagingInt(Person::getAge));
     * // returns 30.0
     *
     * // Empty stream returns 0.0
     * Double emptyAvg = Stream.<String>empty()
     *     .collect(Collectors.averagingInt(String::length));
     * // returns 0.0
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting an integer value from each input element
     * @return a {@code Collector} that produces the arithmetic mean of the extracted integer values as a {@code Double}.
     *         The values are summed with {@code long} arithmetic, so the total wraps only beyond roughly
     *         {@code 2^32} maximum-magnitude {@code int} values, and the returned mean is then wrong rather
     *         than merely imprecise
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingIntOrEmpty(ToIntFunction)
     * @see #averagingIntOrElseThrow(ToIntFunction)
     * @see java.util.stream.Collectors#averagingInt(ToIntFunction)
     */
    public static <T> Collector<T, ?, Double> averagingInt(final ToIntFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        return java.util.stream.Collectors.averagingInt(mapper);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of an integer-valued
     * function applied to the input elements, wrapped in an {@code OptionalDouble}.
     *
     * <p>This collector computes the average by mapping each element to an integer value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * Unlike {@link #averagingInt(ToIntFunction)}, this method returns an {@code OptionalDouble}
     * which will be empty if no elements are present in the stream. This allows for safer
     * handling of empty streams without having to distinguish between a true zero average
     * and the absence of elements.</p>
     *
     * <p>The average is computed and returned as a double-precision floating-point value
     * to preserve fractional precision. The running sum and element count use {@code long}
     * arithmetic and wrap on overflow.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average length of strings with Optional result
     * OptionalDouble avgLength = Stream.of("hello", "world", "!")
     *     .collect(Collectors.averagingIntOrEmpty(String::length));
     * // returns OptionalDouble[3.6666666666666665]
     * avgLength.ifPresent(avg -> System.out.println("Average: " + avg));
     *
     * // Empty stream returns empty Optional
     * OptionalDouble emptyAvg = Stream.<String>empty()
     *     .collect(Collectors.averagingIntOrEmpty(String::length));
     * // returns OptionalDouble.empty
     * System.out.println(emptyAvg.isPresent()); // false
     *
     * // Safe handling with orElse
     * double result = Stream.of("a", "bb")
     *     .collect(Collectors.averagingIntOrEmpty(String::length))
     *     .orElse(0.0);
     * // returns 1.5
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting an integer value from each input element
     * @return a {@code Collector} that produces an {@code OptionalDouble} containing the arithmetic mean,
     *         or an empty {@code OptionalDouble} if no elements were present
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingInt(ToIntFunction)
     * @see #averagingIntOrElseThrow(ToIntFunction)
     */
    public static <T> Collector<T, ?, OptionalDouble> averagingIntOrEmpty(final ToIntFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<long[], T> accumulator = (a, t) -> {
            a[0] += mapper.applyAsInt(t);
            a[1]++;
        };

        return create(AveragingInt_Supplier, accumulator, AveragingInt_Combiner, AveragingInt_Finisher_op, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of an integer-valued
     * function applied to the input elements, throwing an exception if no elements are present.
     *
     * <p>This collector computes the average by mapping each element to an integer value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * Unlike {@link #averagingInt(ToIntFunction)} which returns 0.0 for empty streams and
     * {@link #averagingIntOrEmpty(ToIntFunction)} which returns an empty Optional, this method
     * throws a {@code NoSuchElementException} if the stream is empty. This is useful when an
     * empty stream represents an error condition and you want to fail fast rather than return
     * a default value.</p>
     *
     * <p>The average is computed and returned as a double-precision floating-point value
     * to preserve fractional precision. The running sum and element count use {@code long}
     * arithmetic and wrap on overflow.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average age (throws if no people)
     * List<Person> people = Arrays.asList(
     *     new Person("Alice", 25),
     *     new Person("Bob", 30)
     * );
     * Double avgAge = people.stream()
     *     .collect(Collectors.averagingIntOrElseThrow(Person::getAge));
     * // returns 27.5
     *
     * // Empty stream throws exception
     * try {
     *     Double avg = Stream.<Person>empty()
     *         .collect(Collectors.averagingIntOrElseThrow(Person::getAge));
     * } catch (NoSuchElementException e) {
     *     System.out.println("Cannot compute average of empty stream");
     * }
     *
     * // Using with filtering - throws if no elements match
     * Double avgAdultAge = people.stream()
     *     .filter(p -> p.getAge() >= 18)
     *     .collect(Collectors.averagingIntOrElseThrow(Person::getAge));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NoSuchElementException} if no elements are present in the stream.</p>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting an integer value from each input element
     * @return a {@code Collector} that produces the arithmetic mean of the extracted integer values as a {@code Double}
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingInt(ToIntFunction)
     * @see #averagingIntOrEmpty(ToIntFunction)
     */
    public static <T> Collector<T, ?, Double> averagingIntOrElseThrow(final ToIntFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<long[], T> accumulator = (a, t) -> {
            a[0] += mapper.applyAsInt(t);
            a[1]++;
        };

        return create(AveragingInt_Supplier, accumulator, AveragingInt_Combiner, AveragingInt_Finisher_orElseThrow, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of a long-valued
     * function applied to the input elements.
     *
     * <p>This collector computes the average by mapping each element to a long value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * If no elements are present in the stream, the result is 0.0. The average is computed
     * and returned as a double-precision floating-point value to preserve fractional precision.</p>
     *
     * <p>This method delegates to the standard Java {@link java.util.stream.Collectors#averagingLong(ToLongFunction)}
     * implementation for compatibility with the Java Stream API.</p>
     *
     * <p>The running sum and element count use {@code long} arithmetic, so either can wrap on overflow.
     * A wrapped nonzero count is used in the final division; if the count wraps to zero, the finisher
     * returns {@code 0.0}, just as it does for an empty input. For example, averaging {@code Long.MAX_VALUE} and
     * {@code 1} gives {@code -4.611686018427388E18} (the sum wraps to {@code Long.MIN_VALUE}); use
     * {@link Stream#averageLong(java.util.function.ToLongFunction)} or {@link LongStream#average()} for an exact,
     * overflow-safe average.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average file size in bytes
     * List<File> files = Arrays.asList(
     *     new File("file1.txt"),
     *     new File("file2.txt"),
     *     new File("file3.txt")
     * );
     * Double avgSize = files.stream()
     *     .collect(Collectors.averagingLong(File::length));
     *
     * // Calculate average timestamp values
     * List<Event> events = getEvents();
     * Double avgTimestamp = events.stream()
     *     .collect(Collectors.averagingLong(Event::getTimestamp));
     *
     * // Empty stream returns 0.0
     * Double emptyAvg = Stream.<File>empty()
     *     .collect(Collectors.averagingLong(File::length));
     * // returns 0.0
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a long value from each input element
     * @return a {@code Collector} that produces the arithmetic mean of the extracted long values as a {@code Double}.
     *         The values are summed with {@code long} arithmetic, so a total beyond the {@code long} range wraps and
     *         the returned mean is then wrong rather than merely imprecise (as in {@link #summingLong(ToLongFunction)})
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingLongOrEmpty(ToLongFunction)
     * @see #averagingLongOrElseThrow(ToLongFunction)
     * @see java.util.stream.Collectors#averagingLong(ToLongFunction)
     */
    public static <T> Collector<T, ?, Double> averagingLong(final ToLongFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        return java.util.stream.Collectors.averagingLong(mapper);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of a long-valued
     * function applied to the input elements, wrapped in an {@code OptionalDouble}.
     *
     * <p>This collector computes the average by mapping each element to a long value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * Unlike {@link #averagingLong(ToLongFunction)}, this method returns an {@code OptionalDouble}
     * which will be empty if no elements are present in the stream. This allows for safer
     * handling of empty streams without having to distinguish between a true zero average
     * and the absence of elements.</p>
     *
     * <p>The average is computed and returned as a double-precision floating-point value
     * to preserve fractional precision.</p>
     *
     * <p>The running sum and element count use {@code long} arithmetic, so either can wrap on overflow.
     * A wrapped nonzero count is used in the final division; if the count wraps to zero, the finisher
     * returns {@link OptionalDouble#empty()} even though elements were processed.
     * For example, averaging {@code Long.MAX_VALUE} and {@code 1} gives {@code -4.611686018427388E18} (the sum
     * wraps to {@code Long.MIN_VALUE}); use {@link Stream#averageLong(java.util.function.ToLongFunction)} or
     * {@link LongStream#average()} for an exact, overflow-safe average.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average file size with Optional result
     * List<File> files = Arrays.asList(
     *     new File("file1.txt"),
     *     new File("file2.txt")
     * );
     * OptionalDouble avgSize = files.stream()
     *     .collect(Collectors.averagingLongOrEmpty(File::length));
     * avgSize.ifPresent(size -> System.out.println("Average size: " + size));
     *
     * // Empty stream returns empty Optional
     * OptionalDouble emptyAvg = Stream.<File>empty()
     *     .collect(Collectors.averagingLongOrEmpty(File::length));
     * System.out.println(emptyAvg.isPresent()); // false
     *
     * // Safe handling with orElse
     * double result = files.stream()
     *     .collect(Collectors.averagingLongOrEmpty(File::length))
     *     .orElse(0.0);
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a long value from each input element
     * @return a {@code Collector} that produces an {@code OptionalDouble} containing the arithmetic mean,
     *         or an empty {@code OptionalDouble} if no elements were present
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingLong(ToLongFunction)
     * @see #averagingLongOrElseThrow(ToLongFunction)
     */
    public static <T> Collector<T, ?, OptionalDouble> averagingLongOrEmpty(final ToLongFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<long[], T> accumulator = (a, t) -> {
            a[0] += mapper.applyAsLong(t);
            a[1]++;
        };

        return create(AveragingLong_Supplier, accumulator, AveragingLong_Combiner, AveragingLong_Finisher_op, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of a long-valued
     * function applied to the input elements, throwing an exception if no elements are present.
     *
     * <p>This collector computes the average by mapping each element to a long value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * Unlike {@link #averagingLong(ToLongFunction)} which returns 0.0 for empty streams and
     * {@link #averagingLongOrEmpty(ToLongFunction)} which returns an empty Optional, this method
     * throws a {@code NoSuchElementException} if the stream is empty. This is useful when an
     * empty stream represents an error condition and you want to fail fast rather than return
     * a default value.</p>
     *
     * <p>The average is computed and returned as a double-precision floating-point value
     * to preserve fractional precision.</p>
     *
     * <p>The running sum and element count use {@code long} arithmetic, so either can wrap on overflow.
     * A wrapped nonzero count is used in the final division; if the count wraps to zero, the finisher
     * throws {@link NoSuchElementException}, just as it does for an empty input.
     * For example, averaging {@code Long.MAX_VALUE} and {@code 1} gives {@code -4.611686018427388E18} (the sum
     * wraps to {@code Long.MIN_VALUE}); use {@link Stream#averageLong(java.util.function.ToLongFunction)} or
     * {@link LongStream#average()} for an exact, overflow-safe average.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average processing time (throws if no data)
     * List<Record> records = getRecords();
     * Double avgTime = records.stream()
     *     .collect(Collectors.averagingLongOrElseThrow(Record::getProcessingTime));
     *
     * // Empty stream throws exception
     * try {
     *     Double avg = Stream.<Record>empty()
     *         .collect(Collectors.averagingLongOrElseThrow(Record::getProcessingTime));
     * } catch (NoSuchElementException e) {
     *     System.out.println("Cannot compute average of empty stream");
     * }
     *
     * // Using with filtering - throws if no elements match
     * Double avgLargeFileSize = files.stream()
     *     .filter(f -> f.length() > 1000000)
     *     .collect(Collectors.averagingLongOrElseThrow(File::length));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NoSuchElementException} if no elements are present in the stream.</p>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a long value from each input element
     * @return a {@code Collector} that produces the arithmetic mean of the extracted long values as a {@code Double}
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingLong(ToLongFunction)
     * @see #averagingLongOrEmpty(ToLongFunction)
     */
    public static <T> Collector<T, ?, Double> averagingLongOrElseThrow(final ToLongFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<long[], T> accumulator = (a, t) -> {
            a[0] += mapper.applyAsLong(t);
            a[1]++;
        };

        return create(AveragingLong_Supplier, accumulator, AveragingLong_Combiner, AveragingLong_Finisher_orElseThrow, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of a double-valued
     * function applied to the input elements.
     *
     * <p>This collector computes the average by mapping each element to a double value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * If no elements are present in the stream, the result is 0.0. The average is computed
     * and returned as a double-precision floating-point value.</p>
     *
     * <p>The values are added with {@link KahanSummation}, like {@link #averagingDoubleOrEmpty(ToDoubleFunction)} and
     * {@link #averagingDoubleOrElseThrow(ToDoubleFunction)}, so the mean is overflow-safe: averaging
     * {@code Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE} gives {@code 0.0}. Non-finite
     * inputs alone decide a non-finite result: any {@code NaN}, or both infinities, gives {@code NaN}; otherwise an
     * infinite input gives that infinity. Results can therefore differ from
     * {@link java.util.stream.Collectors#averagingDouble(ToDoubleFunction)}, which returns {@code Infinity} for the input
     * above, and, because the compensation differs, in the last bits of ordinary results.</p>
     *
     * <p>Floating-point addition remains order-sensitive even with compensated summation,
     * so the returned collector does not have the {@link Characteristics#UNORDERED UNORDERED}
     * characteristic.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average price of products
     * List<Product> products = Arrays.asList(
     *     new Product("Laptop", 999.99),
     *     new Product("Mouse", 29.99),
     *     new Product("Keyboard", 79.99)
     * );
     * Double avgPrice = products.stream()
     *     .collect(Collectors.averagingDouble(Product::getPrice));
     * // returns 369.99
     *
     * // Calculate average score
     * List<Double> scores = Arrays.asList(85.5, 90.0, 78.3, 92.7);
     * Double avgScore = scores.stream()
     *     .collect(Collectors.averagingDouble(d -> d));
     * // returns 86.625
     *
     * // Empty stream returns 0.0
     * Double emptyAvg = Stream.<Product>empty()
     *     .collect(Collectors.averagingDouble(Product::getPrice));
     * // returns 0.0
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a double value from each input element
     * @return a {@code Collector} that produces the arithmetic mean of the extracted double values as a {@code Double}
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingDoubleOrEmpty(ToDoubleFunction)
     * @see #averagingDoubleOrElseThrow(ToDoubleFunction)
     * @see java.util.stream.Collectors#averagingDouble(ToDoubleFunction)
     */
    public static <T> Collector<T, ?, Double> averagingDouble(final ToDoubleFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<KahanSummation, T> accumulator = (a, t) -> a.add(mapper.applyAsDouble(t));

        return create(AveragingDouble_Supplier, accumulator, AveragingDouble_Combiner, AveragingDouble_Finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of a double-valued
     * function applied to the input elements, wrapped in an {@code OptionalDouble}.
     *
     * <p>This collector computes the average by mapping each element to a double value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * Unlike {@link #averagingDouble(ToDoubleFunction)}, this method returns an {@code OptionalDouble}
     * which will be empty if no elements are present in the stream. This allows for safer
     * handling of empty streams without having to distinguish between a true zero average
     * and the absence of elements.</p>
     *
     * <p>The average is computed and returned as a double-precision floating-point value.</p>
     *
     * <p>Floating-point addition remains order-sensitive even with compensated summation,
     * so the returned collector does not have the {@link Characteristics#UNORDERED UNORDERED}
     * characteristic.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average price with Optional result
     * List<Product> products = Arrays.asList(
     *     new Product("Laptop", 999.99),
     *     new Product("Mouse", 29.99)
     * );
     * OptionalDouble avgPrice = products.stream()
     *     .collect(Collectors.averagingDoubleOrEmpty(Product::getPrice));
     * avgPrice.ifPresent(price -> System.out.println("Average: $" + price));
     * // Output: Average: $514.99
     *
     * // Empty stream returns empty Optional
     * OptionalDouble emptyAvg = Stream.<Product>empty()
     *     .collect(Collectors.averagingDoubleOrEmpty(Product::getPrice));
     * System.out.println(emptyAvg.isPresent()); // false
     *
     * // Safe handling with orElse
     * double result = products.stream()
     *     .collect(Collectors.averagingDoubleOrEmpty(Product::getPrice))
     *     .orElse(0.0);
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a double value from each input element
     * @return a {@code Collector} that produces an {@code OptionalDouble} containing the arithmetic mean,
     *         or an empty {@code OptionalDouble} if no elements were present
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingDouble(ToDoubleFunction)
     * @see #averagingDoubleOrElseThrow(ToDoubleFunction)
     */
    public static <T> Collector<T, ?, OptionalDouble> averagingDoubleOrEmpty(final ToDoubleFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<KahanSummation, T> accumulator = (a, t) -> a.add(mapper.applyAsDouble(t));

        return create(AveragingDouble_Supplier, accumulator, AveragingDouble_Combiner, AveragingDouble_Finisher_op, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of a double-valued
     * function applied to the input elements, throwing an exception if no elements are present.
     *
     * <p>This collector computes the average by mapping each element to a double value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * Unlike {@link #averagingDouble(ToDoubleFunction)} which returns 0.0 for empty streams and
     * {@link #averagingDoubleOrEmpty(ToDoubleFunction)} which returns an empty Optional, this method
     * throws a {@code NoSuchElementException} if the stream is empty. This is useful when an
     * empty stream represents an error condition and you want to fail fast rather than return
     * a default value.</p>
     *
     * <p>The average is computed and returned as a double-precision floating-point value.</p>
     *
     * <p>Floating-point addition remains order-sensitive even with compensated summation,
     * so the returned collector does not have the {@link Characteristics#UNORDERED UNORDERED}
     * characteristic.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average score (throws if no scores)
     * List<Student> students = Arrays.asList(
     *     new Student("Alice", 85.5),
     *     new Student("Bob", 92.0),
     *     new Student("Charlie", 78.3)
     * );
     * Double avgScore = students.stream()
     *     .collect(Collectors.averagingDoubleOrElseThrow(Student::getScore));
     * // returns 85.26666666666667
     *
     * // Empty stream throws exception
     * try {
     *     Double avg = Stream.<Student>empty()
     *         .collect(Collectors.averagingDoubleOrElseThrow(Student::getScore));
     * } catch (NoSuchElementException e) {
     *     System.out.println("Cannot compute average of empty stream");
     * }
     *
     * // Using with filtering - throws if no elements match
     * Double avgHighScore = students.stream()
     *     .filter(s -> s.getScore() >= 90.0)
     *     .collect(Collectors.averagingDoubleOrElseThrow(Student::getScore));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NoSuchElementException} if no elements are present in the stream.</p>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a double value from each input element
     * @return a {@code Collector} that produces the arithmetic mean of the extracted double values as a {@code Double}
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingDouble(ToDoubleFunction)
     * @see #averagingDoubleOrEmpty(ToDoubleFunction)
     */
    public static <T> Collector<T, ?, Double> averagingDoubleOrElseThrow(final ToDoubleFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<KahanSummation, T> accumulator = (a, t) -> a.add(mapper.applyAsDouble(t));

        return create(AveragingDouble_Supplier, accumulator, AveragingDouble_Combiner, AveragingDouble_Finisher_orElseThrow, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of {@code BigInteger}
     * values extracted from the input elements.
     *
     * <p>This collector computes the average by mapping each element to a {@code BigInteger} value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * The average is calculated as a {@code BigDecimal} with
     * {@link MathContext#DECIMAL128} precision. If no elements are present in the stream,
     * the result is {@code BigDecimal.ZERO}.</p>
     *
     * <p>This collector is particularly useful when dealing with very large integer values that
     * exceed the capacity of primitive types (int, long) or when precision is critical.</p>
     *
     * <p>The element count is stored in a {@code long} and can wrap on overflow. A wrapped
     * nonzero count is used as the divisor; zero is treated like an empty input.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average of very large numbers
     * BigDecimal avg = Stream.of("1000000000000000000", "2000000000000000000", "3000000000000000000")
     *     .map(BigInteger::new)
     *     .collect(Collectors.averagingBigInteger(n -> n));
     * // returns 2000000000000000000
     *
     * // Average account balances with precise arithmetic
     * List<Account> accounts = getAccounts();
     * BigDecimal avgBalance = accounts.stream()
     *     .collect(Collectors.averagingBigInteger(Account::getBalanceBigInt));
     *
     * // Empty stream returns BigDecimal.ZERO
     * BigDecimal emptyAvg = Stream.<BigInteger>empty()
     *     .collect(Collectors.averagingBigInteger(n -> n));
     * // returns BigDecimal.ZERO
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a {@code BigInteger} value from each input element
     * @return a {@code Collector} that produces the arithmetic mean as a {@code BigDecimal}
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingBigIntegerOrEmpty(Function)
     * @see #averagingBigIntegerOrElseThrow(Function)
     */
    public static <T> Collector<T, ?, BigDecimal> averagingBigInteger(final Function<? super T, BigInteger> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<BigIntegerAverageHolder, T> accumulator = (a, t) -> {
            a.sum = a.sum.add(Objects.requireNonNull(mapper.apply(t), "mapper returned null"));
            a.count++;
        };

        return create(AveragingBigInteger_Supplier, accumulator, AveragingBigInteger_Combiner, AveragingBigInteger_Finisher, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of {@code BigInteger}
     * values extracted from the input elements, wrapped in an {@code Optional<BigDecimal>}.
     *
     * <p>This collector computes the average by mapping each element to a {@code BigInteger} value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * Unlike {@link #averagingBigInteger(Function)}, this method returns an {@code Optional<BigDecimal>}
     * which will be empty if no elements are present in the stream. This allows for safer handling
     * of empty streams without having to distinguish between a true zero average and the absence
     * of elements.</p>
     *
     * <p>The average is calculated as a {@code BigDecimal} with
     * {@link MathContext#DECIMAL128} precision.</p>
     *
     * <p>The element count is stored in a {@code long} and can wrap on overflow. A wrapped
     * nonzero count is used as the divisor; zero is treated like an empty input.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average of very large numbers with Optional result
     * Optional<BigDecimal> avg = Stream.of("1000000000000000000", "2000000000000000000")
     *     .map(BigInteger::new)
     *     .collect(Collectors.averagingBigIntegerOrEmpty(n -> n));
     * avg.ifPresent(a -> System.out.println("Average: " + a));
     * // Output: Average: 1500000000000000000
     *
     * // Empty stream returns empty Optional
     * Optional<BigDecimal> emptyAvg = Stream.<BigInteger>empty()
     *     .collect(Collectors.averagingBigIntegerOrEmpty(n -> n));
     * System.out.println(emptyAvg.isPresent()); // false
     *
     * // Safe handling with orElse
     * BigDecimal result = Stream.of(BigInteger.TEN, BigInteger.valueOf(20))
     *     .collect(Collectors.averagingBigIntegerOrEmpty(n -> n))
     *     .orElse(BigDecimal.ZERO);
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a {@code BigInteger} value from each input element
     * @return a {@code Collector} that produces an {@code Optional<BigDecimal>} containing the arithmetic mean,
     *         or an empty {@code Optional} if no elements were present
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingBigInteger(Function)
     * @see #averagingBigIntegerOrElseThrow(Function)
     */
    public static <T> Collector<T, ?, Optional<BigDecimal>> averagingBigIntegerOrEmpty(final Function<? super T, BigInteger> mapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<BigIntegerAverageHolder, T> accumulator = (a, t) -> {
            a.sum = a.sum.add(Objects.requireNonNull(mapper.apply(t), "mapper returned null"));
            a.count++;
        };

        return create(AveragingBigInteger_Supplier, accumulator, AveragingBigInteger_Combiner, AveragingBigInteger_Finisher_op, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of {@code BigInteger}
     * values extracted from the input elements, throwing an exception if no elements are present.
     *
     * <p>This collector computes the average by mapping each element to a {@code BigInteger} value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * Unlike {@link #averagingBigInteger(Function)} which returns {@code BigDecimal.ZERO} for empty streams
     * and {@link #averagingBigIntegerOrEmpty(Function)} which returns an empty Optional, this method
     * throws a {@code NoSuchElementException} if the stream is empty. This is useful when an empty
     * stream represents an error condition and you want to fail fast rather than return a default value.</p>
     *
     * <p>The average is calculated as a {@code BigDecimal} with
     * {@link MathContext#DECIMAL128} precision.</p>
     *
     * <p>The element count is stored in a {@code long} and can wrap on overflow. A wrapped
     * nonzero count is used as the divisor; zero is treated like an empty input.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average balance (throws if no accounts)
     * List<Account> accounts = getAccounts();
     * BigDecimal avgBalance = accounts.stream()
     *     .collect(Collectors.averagingBigIntegerOrElseThrow(Account::getBalanceBigInt));
     *
     * // Empty stream throws exception
     * try {
     *     BigDecimal avg = Stream.<Account>empty()
     *         .collect(Collectors.averagingBigIntegerOrElseThrow(Account::getBalanceBigInt));
     * } catch (NoSuchElementException e) {
     *     System.out.println("Cannot compute average of empty stream");
     * }
     *
     * // Using with filtering - throws if no elements match
     * BigDecimal avgLargeBalance = accounts.stream()
     *     .filter(a -> a.getBalanceBigInt().compareTo(BigInteger.valueOf(1000000)) > 0)
     *     .collect(Collectors.averagingBigIntegerOrElseThrow(Account::getBalanceBigInt));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NoSuchElementException} if no elements are present in the stream.</p>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a {@code BigInteger} value from each input element
     * @return a {@code Collector} that produces the arithmetic mean as a {@code BigDecimal}
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingBigInteger(Function)
     * @see #averagingBigIntegerOrEmpty(Function)
     */
    public static <T> Collector<T, ?, BigDecimal> averagingBigIntegerOrElseThrow(final Function<? super T, BigInteger> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<BigIntegerAverageHolder, T> accumulator = (a, t) -> {
            a.sum = a.sum.add(Objects.requireNonNull(mapper.apply(t), "mapper returned null"));
            a.count++;
        };

        return create(AveragingBigInteger_Supplier, accumulator, AveragingBigInteger_Combiner, AveragingBigInteger_Finisher_orElseThrow, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of {@code BigDecimal}
     * values extracted from the input elements.
     *
     * <p>This collector computes the average by mapping each element to a {@code BigDecimal} value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * The result is returned as a {@code BigDecimal}; division is performed with
     * {@link MathContext#DECIMAL128} precision. If no elements
     * are present in the stream, the result is {@code BigDecimal.ZERO}.</p>
     *
     * <p>This collector is particularly useful for precise decimal arithmetic, especially in
     * financial calculations, scientific computations, or any scenario where precision loss
     * from floating-point arithmetic is unacceptable.</p>
     *
     * <p>The element count is stored in a {@code long} and can wrap on overflow. A wrapped
     * nonzero count is used as the divisor; zero is treated like an empty input.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average transaction amount with precise decimal arithmetic
     * List<Transaction> transactions = Arrays.asList(
     *     new Transaction(new BigDecimal("100.50")),
     *     new Transaction(new BigDecimal("250.75")),
     *     new Transaction(new BigDecimal("175.25"))
     * );
     * BigDecimal avgAmount = transactions.stream()
     *     .collect(Collectors.averagingBigDecimal(Transaction::getAmount));
     * // returns 175.50 (precise)
     *
     * // Average prices with DECIMAL128 precision
     * List<BigDecimal> prices = Arrays.asList(
     *     new BigDecimal("19.99"),
     *     new BigDecimal("29.99"),
     *     new BigDecimal("39.99")
     * );
     * BigDecimal avgPrice = prices.stream()
     *     .collect(Collectors.averagingBigDecimal(p -> p));
     * // returns 29.99 (exact)
     *
     * // Empty stream returns BigDecimal.ZERO
     * BigDecimal emptyAvg = Stream.<BigDecimal>empty()
     *     .collect(Collectors.averagingBigDecimal(d -> d));
     * // returns BigDecimal.ZERO
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a {@code BigDecimal} value from each input element
     * @return a {@code Collector} that produces the arithmetic mean as a {@code BigDecimal}
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingBigDecimalOrEmpty(Function)
     * @see #averagingBigDecimalOrElseThrow(Function)
     */
    public static <T> Collector<T, ?, BigDecimal> averagingBigDecimal(final Function<? super T, BigDecimal> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<BigDecimalAverageHolder, T> accumulator = (a, t) -> {
            a.sum = a.sum.add(Objects.requireNonNull(mapper.apply(t), "mapper returned null"));
            a.count++;
        };

        return create(AveragingBigDecimal_Supplier, accumulator, AveragingBigDecimal_Combiner, AveragingBigDecimal_Finisher, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of {@code BigDecimal}
     * values extracted from the input elements, wrapped in an {@code Optional<BigDecimal>}.
     *
     * <p>This collector computes the average by mapping each element to a {@code BigDecimal} value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * Unlike {@link #averagingBigDecimal(Function)}, this method returns an {@code Optional<BigDecimal>}
     * which will be empty if no elements are present in the stream. This allows for safer handling
     * of empty streams without having to distinguish between a true zero average and the absence
     * of elements.</p>
     *
     * <p>This collector is particularly useful for precise decimal arithmetic in scenarios where
     * empty inputs are valid and need to be handled distinctly. Division is performed with
     * {@link MathContext#DECIMAL128} precision.</p>
     *
     * <p>The element count is stored in a {@code long} and can wrap on overflow. A wrapped
     * nonzero count is used as the divisor; zero is treated like an empty input.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average transaction amount with Optional result
     * List<Transaction> transactions = Arrays.asList(
     *     new Transaction(new BigDecimal("100.50")),
     *     new Transaction(new BigDecimal("250.75"))
     * );
     * Optional<BigDecimal> avgAmount = transactions.stream()
     *     .collect(Collectors.averagingBigDecimalOrEmpty(Transaction::getAmount));
     * avgAmount.ifPresent(amt -> System.out.println("Average: $" + amt));
     * // Output: Average: $175.625
     *
     * // Empty stream returns empty Optional
     * Optional<BigDecimal> emptyAvg = Stream.<Transaction>empty()
     *     .collect(Collectors.averagingBigDecimalOrEmpty(Transaction::getAmount));
     * System.out.println(emptyAvg.isPresent()); // false
     *
     * // Safe handling with orElse
     * BigDecimal result = transactions.stream()
     *     .collect(Collectors.averagingBigDecimalOrEmpty(Transaction::getAmount))
     *     .orElse(BigDecimal.ZERO);
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a {@code BigDecimal} value from each input element
     * @return a {@code Collector} that produces an {@code Optional<BigDecimal>} containing the arithmetic mean,
     *         or an empty {@code Optional} if no elements were present
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingBigDecimal(Function)
     * @see #averagingBigDecimalOrElseThrow(Function)
     */
    public static <T> Collector<T, ?, Optional<BigDecimal>> averagingBigDecimalOrEmpty(final Function<? super T, BigDecimal> mapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<BigDecimalAverageHolder, T> accumulator = (a, t) -> {
            a.sum = a.sum.add(Objects.requireNonNull(mapper.apply(t), "mapper returned null"));
            a.count++;
        };

        return create(AveragingBigDecimal_Supplier, accumulator, AveragingBigDecimal_Combiner, AveragingBigDecimal_Finisher_op, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces the arithmetic mean of {@code BigDecimal}
     * values extracted from the input elements, throwing an exception if no elements are present.
     *
     * <p>This collector computes the average by mapping each element to a {@code BigDecimal} value
     * using the provided mapper function, then calculating the arithmetic mean of all values.
     * Unlike {@link #averagingBigDecimal(Function)} which returns {@code BigDecimal.ZERO} for empty streams
     * and {@link #averagingBigDecimalOrEmpty(Function)} which returns an empty Optional, this method
     * throws a {@code NoSuchElementException} if the stream is empty. This is useful when an empty
     * stream represents an error condition and you want to fail fast rather than return a default value.</p>
     *
     * <p>This collector is particularly useful for precise decimal arithmetic in scenarios where
     * the presence of data is a precondition. Division is performed with
     * {@link MathContext#DECIMAL128} precision.</p>
     *
     * <p>The element count is stored in a {@code long} and can wrap on overflow. A wrapped
     * nonzero count is used as the divisor; zero is treated like an empty input.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate average price (throws if no items)
     * List<Item> items = getItems();
     * BigDecimal avgPrice = items.stream()
     *     .collect(Collectors.averagingBigDecimalOrElseThrow(Item::getPrice));
     *
     * // Empty stream throws exception
     * try {
     *     BigDecimal avg = Stream.<Item>empty()
     *         .collect(Collectors.averagingBigDecimalOrElseThrow(Item::getPrice));
     * } catch (NoSuchElementException e) {
     *     System.out.println("Cannot compute average of empty stream");
     * }
     *
     * // Using with filtering - throws if no elements match
     * BigDecimal avgExpensivePrice = items.stream()
     *     .filter(i -> i.getPrice().compareTo(new BigDecimal("100")) > 0)
     *     .collect(Collectors.averagingBigDecimalOrElseThrow(Item::getPrice));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NoSuchElementException} if no elements are present in the stream.</p>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a {@code BigDecimal} value from each input element
     * @return a {@code Collector} that produces the arithmetic mean as a {@code BigDecimal}
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #averagingBigDecimal(Function)
     * @see #averagingBigDecimalOrEmpty(Function)
     */
    public static <T> Collector<T, ?, BigDecimal> averagingBigDecimalOrElseThrow(final Function<? super T, BigDecimal> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final BiConsumer<BigDecimalAverageHolder, T> accumulator = (a, t) -> {
            a.sum = a.sum.add(Objects.requireNonNull(mapper.apply(t), "mapper returned null"));
            a.count++;
        };

        return create(AveragingBigDecimal_Supplier, accumulator, AveragingBigDecimal_Combiner, AveragingBigDecimal_Finisher_orElseThrow, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that produces summary statistics for char values
     * extracted from the input elements.
     *
     * <p>This collector computes comprehensive statistics by mapping each element to a char value
     * using the provided mapper function. The resulting {@code CharSummaryStatistics} object contains
     * the count, sum, minimum value, maximum value, and average of all char values encountered.
     * This is particularly useful for analyzing character data and obtaining multiple statistical
     * measures in a single, efficient pass through the stream.</p>
     *
     * <p>The collector is unordered and can be used efficiently in parallel streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get statistics of first characters in words
     * List<String> words = Arrays.asList("apple", "banana", "cherry", "date");
     * CharSummaryStatistics stats = words.stream()
     *     .collect(Collectors.summarizingChar(s -> s.charAt(0)));
     * System.out.println("Count: " + stats.getCount());      // 4
     * System.out.println("Min: " + stats.getMin());          // 'a'
     * System.out.println("Max: " + stats.getMax());          // 'd'
     * System.out.println("Average: " + stats.getAverage());  // prints the average of char values
     *
     * // Analyze character codes
     * String text = "Hello";
     * CharSummaryStatistics charStats = text.chars()
     *     .mapToObj(c -> (char) c)
     *     .collect(Collectors.summarizingChar(c -> c));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a char value from each input element
     * @return a {@code Collector} that produces {@code CharSummaryStatistics} containing comprehensive statistics
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static <T> Collector<T, ?, CharSummaryStatistics> summarizingChar(final ToCharFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        // NOSONAR

        final Supplier<CharSummaryStatistics> supplier = SummarizingChar_Supplier;

        final BiConsumer<CharSummaryStatistics, T> accumulator = (a, t) -> a.accept(mapper.applyAsChar(t));

        final BinaryOperator<CharSummaryStatistics> combiner = SummarizingChar_Combiner;

        return create(supplier, accumulator, combiner, CH_UNORDERED_ID);
    }

    /**
     * Returns a {@code Collector} that produces summary statistics for byte values
     * extracted from the input elements.
     *
     * <p>This collector computes comprehensive statistics by mapping each element to a byte value
     * using the provided mapper function. The resulting {@code ByteSummaryStatistics} object contains
     * the count, sum, minimum value, maximum value, and average of all byte values encountered.
     * This is useful for analyzing byte data and obtaining multiple statistical measures in a single,
     * efficient pass through the stream.</p>
     *
     * <p>The collector is unordered and can be used efficiently in parallel streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get statistics of byte values
     * List<Byte> bytes = Arrays.asList((byte)1, (byte)5, (byte)3, (byte)9, (byte)2);
     * ByteSummaryStatistics stats = bytes.stream()
     *     .collect(Collectors.summarizingByte(b -> b));
     * System.out.println("Count: " + stats.getCount());      // 5
     * System.out.println("Sum: " + stats.getSum());          // 20
     * System.out.println("Min: " + stats.getMin());          // 1
     * System.out.println("Max: " + stats.getMax());          // 9
     * System.out.println("Average: " + stats.getAverage());  // 4.0
     *
     * // Analyze byte array data
     * byte[] data = {10, 20, 30, 40, 50};
     * ByteSummaryStatistics byteStats = IntStream.range(0, data.length)
     *     .mapToObj(i -> data[i])
     *     .collect(Collectors.summarizingByte(b -> b));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a byte value from each input element
     * @return a {@code Collector} that produces {@code ByteSummaryStatistics} containing comprehensive statistics
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static <T> Collector<T, ?, ByteSummaryStatistics> summarizingByte(final ToByteFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        // NOSONAR

        final Supplier<ByteSummaryStatistics> supplier = SummarizingByte_Supplier;

        final BiConsumer<ByteSummaryStatistics, T> accumulator = (a, t) -> a.accept(mapper.applyAsByte(t));

        final BinaryOperator<ByteSummaryStatistics> combiner = SummarizingByte_Combiner;

        return create(supplier, accumulator, combiner, CH_UNORDERED_ID);
    }

    /**
     * Returns a {@code Collector} that produces summary statistics for short values
     * extracted from the input elements.
     *
     * <p>This collector computes comprehensive statistics by mapping each element to a short value
     * using the provided mapper function. The resulting {@code ShortSummaryStatistics} object contains
     * the count, sum, minimum value, maximum value, and average of all short values encountered.
     * This is useful for analyzing short integer data and obtaining multiple statistical measures
     * in a single, efficient pass through the stream.</p>
     *
     * <p>The collector is unordered and can be used efficiently in parallel streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get statistics of short values
     * List<Short> shorts = Arrays.asList((short)100, (short)200, (short)300, (short)150);
     * ShortSummaryStatistics stats = shorts.stream()
     *     .collect(Collectors.summarizingShort(s -> s));
     * System.out.println("Count: " + stats.getCount());      // 4
     * System.out.println("Sum: " + stats.getSum());          // 750
     * System.out.println("Min: " + stats.getMin());          // 100
     * System.out.println("Max: " + stats.getMax());          // 300
     * System.out.println("Average: " + stats.getAverage());  // 187.5
     *
     * // Parse and summarize values in the short range
     * List<String> samples = Arrays.asList("100", "200", "300");
     * ShortSummaryStatistics sampleStats = samples.stream()
     *     .collect(Collectors.summarizingShort(Short::parseShort));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a short value from each input element
     * @return a {@code Collector} that produces {@code ShortSummaryStatistics} containing comprehensive statistics
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static <T> Collector<T, ?, ShortSummaryStatistics> summarizingShort(final ToShortFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        // NOSONAR

        final Supplier<ShortSummaryStatistics> supplier = SummarizingShort_Supplier;

        final BiConsumer<ShortSummaryStatistics, T> accumulator = (a, t) -> a.accept(mapper.applyAsShort(t));

        final BinaryOperator<ShortSummaryStatistics> combiner = SummarizingShort_Combiner;

        return create(supplier, accumulator, combiner, CH_UNORDERED_ID);
    }

    /**
     * Returns a {@code Collector} that produces summary statistics for integer values
     * extracted from the input elements.
     *
     * <p>This collector computes comprehensive statistics by mapping each element to an integer value
     * using the provided mapper function. The resulting {@code IntSummaryStatistics} object contains
     * the count, sum, minimum value, maximum value, and average of all integer values encountered.
     * This is useful for analyzing integer data and obtaining multiple statistical measures in a single,
     * efficient pass through the stream.</p>
     *
     * <p>The collector is unordered and can be used efficiently in parallel streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get statistics of string lengths
     * List<String> strings = Arrays.asList("a", "abc", "ab", "abcde");
     * IntSummaryStatistics stats = strings.stream()
     *     .collect(Collectors.summarizingInt(String::length));
     * System.out.println("Count: " + stats.getCount());      // 4
     * System.out.println("Sum: " + stats.getSum());          // 11
     * System.out.println("Min: " + stats.getMin());          // 1
     * System.out.println("Max: " + stats.getMax());          // 5
     * System.out.println("Average: " + stats.getAverage());  // 2.75
     *
     * // Analyze ages
     * List<Person> people = getPeople();
     * IntSummaryStatistics ageStats = people.stream()
     *     .collect(Collectors.summarizingInt(Person::getAge));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting an integer value from each input element
     * @return a {@code Collector} that produces {@code IntSummaryStatistics} containing comprehensive statistics
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static <T> Collector<T, ?, IntSummaryStatistics> summarizingInt(final ToIntFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final Supplier<IntSummaryStatistics> supplier = SummarizingInt_Supplier;

        final BiConsumer<IntSummaryStatistics, T> accumulator = (a, t) -> a.accept(mapper.applyAsInt(t));

        final BinaryOperator<IntSummaryStatistics> combiner = SummarizingInt_Combiner;

        return create(supplier, accumulator, combiner, CH_UNORDERED_ID);
    }

    /**
     * Returns a {@code Collector} that produces summary statistics for long values
     * extracted from the input elements.
     *
     * <p>This collector computes comprehensive statistics by mapping each element to a long value
     * using the provided mapper function. The resulting {@code LongSummaryStatistics} object contains
     * the count, sum, minimum value, maximum value, and average of all long values encountered.
     * This is useful for analyzing long integer data and obtaining multiple statistical measures
     * in a single, efficient pass through the stream.</p>
     *
     * <p>The collector is unordered and can be used efficiently in parallel streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get statistics of file sizes
     * List<File> files = Arrays.asList(
     *     new File("file1.txt"),
     *     new File("file2.txt"),
     *     new File("file3.txt")
     * );
     * LongSummaryStatistics stats = files.stream()
     *     .collect(Collectors.summarizingLong(File::length));
     * System.out.println("Total size: " + stats.getSum());
     * System.out.println("Largest file: " + stats.getMax());
     * System.out.println("Smallest file: " + stats.getMin());
     * System.out.println("Average size: " + stats.getAverage());
     *
     * // Analyze timestamps
     * List<Event> events = getEvents();
     * LongSummaryStatistics timestampStats = events.stream()
     *     .collect(Collectors.summarizingLong(Event::getTimestamp));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a long value from each input element
     * @return a {@code Collector} that produces {@code LongSummaryStatistics} containing comprehensive statistics
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static <T> Collector<T, ?, LongSummaryStatistics> summarizingLong(final ToLongFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final Supplier<LongSummaryStatistics> supplier = SummarizingLong_Supplier;

        final BiConsumer<LongSummaryStatistics, T> accumulator = (a, t) -> a.accept(mapper.applyAsLong(t));

        final BinaryOperator<LongSummaryStatistics> combiner = SummarizingLong_Combiner;

        return create(supplier, accumulator, combiner, CH_UNORDERED_ID);
    }

    /**
     * Returns a {@code Collector} that produces summary statistics for float values
     * extracted from the input elements.
     *
     * <p>This collector computes comprehensive statistics by mapping each element to a float value
     * using the provided mapper function. The resulting {@code FloatSummaryStatistics} object contains
     * the count, sum, minimum value, maximum value, and average of all float values encountered.
     * This is useful for analyzing floating-point data and obtaining multiple statistical measures
     * in a single, efficient pass through the stream.</p>
     *
     * <p>The collector supports parallel streams, but its floating-point sum is
     * order-sensitive. It therefore retains encounter-order requirements and does not have
     * the {@link Characteristics#UNORDERED UNORDERED} characteristic.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get statistics of float measurements
     * List<Measurement> measurements = Arrays.asList(
     *     new Measurement(12.5f),
     *     new Measurement(15.8f),
     *     new Measurement(9.3f)
     * );
     * FloatSummaryStatistics stats = measurements.stream()
     *     .collect(Collectors.summarizingFloat(Measurement::getValue));
     * System.out.println("Count: " + stats.getCount());      // 3
     * System.out.println("Sum: " + stats.getSum());          // approximately 37.6
     * System.out.println("Min: " + stats.getMin());          // 9.3
     * System.out.println("Max: " + stats.getMax());          // 15.8
     * System.out.println("Average: " + stats.getAverage());  // approximately 12.5333
     *
     * // Analyze sensor readings
     * List<Float> readings = Arrays.asList(98.6f, 100.2f, 99.1f);
     * FloatSummaryStatistics readingStats = readings.stream()
     *     .collect(Collectors.summarizingFloat(f -> f));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a float value from each input element
     * @return a {@code Collector} that produces {@code FloatSummaryStatistics} containing comprehensive statistics
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static <T> Collector<T, ?, FloatSummaryStatistics> summarizingFloat(final ToFloatFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        // NOSONAR

        final Supplier<FloatSummaryStatistics> supplier = SummarizingFloat_Supplier;

        final BiConsumer<FloatSummaryStatistics, T> accumulator = (a, t) -> a.accept(mapper.applyAsFloat(t));

        final BinaryOperator<FloatSummaryStatistics> combiner = SummarizingFloat_Combiner;

        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that produces summary statistics for double values
     * extracted from the input elements.
     *
     * <p>This collector computes comprehensive statistics by mapping each element to a double value
     * using the provided mapper function. The resulting {@code DoubleSummaryStatistics} object contains
     * the count, sum, minimum value, maximum value, and average of all double values encountered.
     * This is useful for analyzing double-precision floating-point data and obtaining multiple
     * statistical measures in a single, efficient pass through the stream.</p>
     *
     * <p>The collector supports parallel streams, but its floating-point sum is
     * order-sensitive. It therefore retains encounter-order requirements and does not have
     * the {@link Characteristics#UNORDERED UNORDERED} characteristic.</p>
     *
     * <p>The result is a JDK {@link DoubleSummaryStatistics}: its sum is compensated, but with the JDK's own algorithm
     * and without the overflow-safe and non-finite handling of {@link #summingDouble(ToDoubleFunction)} and
     * {@link #averagingDouble(ToDoubleFunction)}, so for the values {@code Double.MAX_VALUE, Double.MAX_VALUE} its
     * {@code getAverage()} returns {@code Infinity} while {@code averagingDouble} returns {@code Double.MAX_VALUE}
     * (as {@link DoubleStream#summaryStatistics()} differs from {@link DoubleStream#average()}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get statistics of product prices
     * List<Product> products = Arrays.asList(
     *     new Product("Laptop", 999.99),
     *     new Product("Mouse", 29.99),
     *     new Product("Keyboard", 79.99)
     * );
     * DoubleSummaryStatistics stats = products.stream()
     *     .collect(Collectors.summarizingDouble(Product::getPrice));
     * System.out.println("Count: " + stats.getCount());       // 3
     * System.out.println("Total: $" + stats.getSum());        // prints $1109.97
     * System.out.println("Min: $" + stats.getMin());          // prints $29.99
     * System.out.println("Max: $" + stats.getMax());          // prints $999.99
     * System.out.println("Average: $" + stats.getAverage());  // prints $369.99
     *
     * // Analyze test scores
     * List<Student> students = getStudents();
     * DoubleSummaryStatistics scoreStats = students.stream()
     *     .collect(Collectors.summarizingDouble(Student::getScore));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a double value from each input element
     * @return a {@code Collector} that produces {@code DoubleSummaryStatistics} containing comprehensive statistics
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static <T> Collector<T, ?, DoubleSummaryStatistics> summarizingDouble(final ToDoubleFunction<? super T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final Supplier<DoubleSummaryStatistics> supplier = SummarizingDouble_Supplier;

        final BiConsumer<DoubleSummaryStatistics, T> accumulator = (a, t) -> a.accept(mapper.applyAsDouble(t));

        final BinaryOperator<DoubleSummaryStatistics> combiner = SummarizingDouble_Combiner;

        return create(supplier, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that produces summary statistics for {@code BigInteger}
     * values extracted from the input elements.
     *
     * <p>This collector computes comprehensive statistics by mapping each element to a {@code BigInteger} value
     * using the provided mapper function. The resulting {@code BigIntegerSummaryStatistics} object contains
     * the count, sum, minimum value, maximum value, and average (as {@code BigDecimal}) of all {@code BigInteger}
     * values encountered. This is particularly useful for analyzing very large integer values that exceed the
     * capacity of primitive types and obtaining multiple statistical measures in a single, efficient pass
     * through the stream.</p>
     *
     * <p>The collector is unordered and can be used efficiently in parallel streams. During reduction,
     * a {@code null} value returned by {@code mapper} throws {@link NullPointerException}, and exceeding
     * {@link Long#MAX_VALUE} elements throws {@link ArithmeticException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get statistics of very large numbers
     * List<String> largeNumbers = Arrays.asList(
     *     "1000000000000000000",
     *     "2000000000000000000",
     *     "3000000000000000000"
     * );
     * BigIntegerSummaryStatistics stats = largeNumbers.stream()
     *     .map(BigInteger::new)
     *     .collect(Collectors.summarizingBigInteger(n -> n));
     * System.out.println("Count: " + stats.getCount());      // 3
     * System.out.println("Sum: " + stats.getSum());          // 6000000000000000000
     * System.out.println("Min: " + stats.getMin());          // 1000000000000000000
     * System.out.println("Max: " + stats.getMax());          // 3000000000000000000
     * System.out.println("Average: " + stats.getAverage());  // 2000000000000000000
     *
     * // Analyze account balances
     * List<Account> accounts = getAccounts();
     * BigIntegerSummaryStatistics balanceStats = accounts.stream()
     *     .collect(Collectors.summarizingBigInteger(Account::getBalanceBigInt));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a {@code BigInteger} value from each input element
     * @return a {@code Collector} that produces {@code BigIntegerSummaryStatistics} containing comprehensive statistics
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static <T> Collector<T, ?, BigIntegerSummaryStatistics> summarizingBigInteger(final Function<? super T, BigInteger> mapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final Supplier<BigIntegerSummaryStatistics> supplier = SummarizingBigInteger_Supplier;

        final BiConsumer<BigIntegerSummaryStatistics, T> accumulator = (a, t) -> a.accept(Objects.requireNonNull(mapper.apply(t), "mapper returned null"));

        final BinaryOperator<BigIntegerSummaryStatistics> combiner = SummarizingBigInteger_Combiner;

        return create(supplier, accumulator, combiner, CH_UNORDERED_ID);
    }

    /**
     * Returns a {@code Collector} that produces summary statistics for {@code BigDecimal}
     * values extracted from the input elements.
     *
     * <p>This collector computes comprehensive statistics by mapping each element to a {@code BigDecimal} value
     * using the provided mapper function. The resulting {@code BigDecimalSummaryStatistics} object contains
     * the count, sum, minimum value, maximum value, and average of all {@code BigDecimal} values encountered.
     * This is particularly useful for precise decimal arithmetic, especially in financial calculations, and
     * for obtaining multiple statistical measures in a single, efficient pass through the stream.</p>
     *
     * <p>The collector is unordered and can be used efficiently in parallel streams. During reduction,
     * a {@code null} value returned by {@code mapper} throws {@link NullPointerException}, and exceeding
     * {@link Long#MAX_VALUE} elements throws {@link ArithmeticException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get statistics of monetary transaction amounts
     * List<Transaction> transactions = Arrays.asList(
     *     new Transaction(new BigDecimal("100.50")),
     *     new Transaction(new BigDecimal("250.75")),
     *     new Transaction(new BigDecimal("175.25")),
     *     new Transaction(new BigDecimal("89.99"))
     * );
     * BigDecimalSummaryStatistics stats = transactions.stream()
     *     .collect(Collectors.summarizingBigDecimal(Transaction::getAmount));
     * System.out.println("Count: " + stats.getCount());       // 4
     * System.out.println("Total: $" + stats.getSum());        // prints $616.49
     * System.out.println("Min: $" + stats.getMin());          // prints $89.99
     * System.out.println("Max: $" + stats.getMax());          // prints $250.75
     * System.out.println("Average: $" + stats.getAverage());  // prints $154.1225
     *
     * // Analyze invoice amounts
     * List<Invoice> invoices = getInvoices();
     * BigDecimalSummaryStatistics invoiceStats = invoices.stream()
     *     .collect(Collectors.summarizingBigDecimal(Invoice::getAmount));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param mapper a function extracting a {@code BigDecimal} value from each input element
     * @return a {@code Collector} that produces {@code BigDecimalSummaryStatistics} containing comprehensive statistics
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressWarnings("UnnecessaryLocalVariable")
    public static <T> Collector<T, ?, BigDecimalSummaryStatistics> summarizingBigDecimal(final Function<? super T, BigDecimal> mapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final Supplier<BigDecimalSummaryStatistics> supplier = SummarizingBigDecimal_Supplier;

        final BiConsumer<BigDecimalSummaryStatistics, T> accumulator = (a, t) -> a.accept(Objects.requireNonNull(mapper.apply(t), "mapper returned null"));

        final BinaryOperator<BigDecimalSummaryStatistics> combiner = SummarizingBigDecimal_Combiner;

        return create(supplier, accumulator, combiner, CH_UNORDERED_ID);
    }

    /**
     * Returns a {@code Collector} that performs a reduction on the input elements using
     * the provided identity value and binary operator.
     *
     * <p>This collector accumulates elements by repeatedly applying the binary operator,
     * starting with the identity value. The identity value serves as both the initial accumulation
     * value and the result when no elements are present. The identity must be an identity for
     * {@code operator}, meaning {@code operator.apply(identity, x)} must equal {@code x} for any value {@code x}.</p>
     *
     * <p>The reduction operation is equivalent to:</p>
     * <pre>{@code
     *     T result = identity;
     *     for (T element : stream)
     *         result = operator.apply(result, element);
     *     return result;
     * }</pre>
     *
     * <p>The returned collector does not have the {@link Characteristics#UNORDERED UNORDERED}
     * characteristic, so encounter-order reduction semantics are retained. The operator must be
     * associative for parallel collection. It need not be commutative when the parallel stream combines partial
     * results in encounter order (a JDK stream, or an array-backed parallel stream of this library using
     * {@link BaseStream.SplitStrategy#ARRAY}); with the default {@link BaseStream.SplitStrategy#ITERATOR}, or with
     * an iterator-backed parallel stream, each partial result covers an interleaved subset of the elements, so the
     * operator must then also be commutative.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate product of all numbers
     * Integer product = Stream.of(1, 2, 3, 4)
     *     .collect(Collectors.reducing(1, (a, b) -> a * b));
     * // returns 24
     *
     * // Concatenate with the empty-string identity, then add a prefix once.
     * // Note the identity really must be an identity: seeding with "start:" instead would make
     * // op.apply(identity, x) != x, and a parallel reduction would then repeat the seed per partition.
     * String result = Stream.of("a", "b", "c")
     *     .collect(Collectors.collectingAndThen(Collectors.reducing("", String::concat), s -> "start:" + s));
     * // returns "start:abc"
     *
     * // Find maximum with default value
     * Integer max = Stream.of(5, 3, 8, 1)
     *     .collect(Collectors.reducing(Integer.MIN_VALUE, Integer::max));
     * // returns 8
     *
     * // Empty stream returns identity
     * Integer emptyProduct = Stream.<Integer>empty()
     *     .collect(Collectors.reducing(1, (a, b) -> a * b));
     * // returns 1
     * }</pre>
     *
     * @param <T> the type of input elements and the result
     * @param identity the identity value for the reduction operation (also returned when no elements are present)
     * @param operator an associative, stateless binary operator for combining two values
     * @return a {@code Collector} that reduces the input elements using the binary operator
     * @throws IllegalArgumentException if {@code operator} is {@code null}.
     * @see #reducing(BinaryOperator)
     * @see #reducing(Object, Function, BinaryOperator)
     * @see java.util.stream.Collectors#reducing(Object, BinaryOperator)
     */
    public static <T> Collector<T, ?, T> reducing(final T identity, final BinaryOperator<T> operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        final BiConsumer<ValueBox<T>, T> accumulator = (a, t) -> a.value = operator.apply(a.value, t);

        final BinaryOperator<ValueBox<T>> combiner = (a, b) -> {
            a.value = operator.apply(a.value, b.value);
            return a;
        };

        @SuppressWarnings("rawtypes")
        final Function<ValueBox<T>, T> finisher = (Function) ValueBox_Finisher;

        return create(() -> new ValueBox<>(identity), accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that performs a reduction on the input elements using
     * the provided binary operator, with no identity value.
     *
     * <p>This collector accumulates elements by repeatedly applying the binary operator.
     * Unlike {@link #reducing(Object, BinaryOperator)}, this method does not require an identity value.
     * The first element encountered in the stream becomes the initial value for the reduction,
     * and subsequent elements are combined with it using the binary operator.</p>
     *
     * <p>If the stream is empty, an empty {@code Optional} is returned. A {@code null}
     * final reduced value causes a {@link NullPointerException}.</p>
     *
     * <p>The returned collector does not have the {@link Characteristics#UNORDERED UNORDERED}
     * characteristic, so encounter-order reduction semantics are retained. The operator must be
     * associative for parallel collection. It need not be commutative when the parallel stream combines partial
     * results in encounter order (a JDK stream, or an array-backed parallel stream of this library using
     * {@link BaseStream.SplitStrategy#ARRAY}); with the default {@link BaseStream.SplitStrategy#ITERATOR}, or with
     * an iterator-backed parallel stream, each partial result covers an interleaved subset of the elements, so the
     * operator must then also be commutative.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the longest string
     * Optional<String> longest = Stream.of("a", "abc", "ab")
     *     .collect(Collectors.reducing((s1, s2) ->
     *         s1.length() >= s2.length() ? s1 : s2));
     * // returns Optional[abc]
     *
     * // Find maximum number
     * Optional<Integer> max = Stream.of(5, 3, 8, 1, 9)
     *     .collect(Collectors.reducing(Integer::max));
     * // returns Optional[9]
     *
     * // Concatenate all strings
     * Optional<String> concatenated = Stream.of("Hello", " ", "World")
     *     .collect(Collectors.reducing(String::concat));
     * // returns Optional[Hello World]
     *
     * // Empty stream returns empty Optional
     * Optional<Integer> empty = Stream.<Integer>empty()
     *     .collect(Collectors.reducing(Integer::max));
     * // returns Optional.empty
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param operator an associative, stateless binary operator for combining two values
     * @return a {@code Collector} that reduces the input elements into an {@code Optional} containing the reduced value,
     *         or an empty {@code Optional} if no elements were present
     * @throws IllegalArgumentException if {@code operator} is {@code null}.
     * @see #reducing(Object, BinaryOperator)
     * @see #reducingOrElseGet(BinaryOperator, Supplier)
     * @see #reducingOrElseThrow(BinaryOperator)
     * @see java.util.stream.Collectors#reducing(BinaryOperator)
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, Optional<T>> reducing(final BinaryOperator<T> operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        final Supplier<OptHolder<T>> supplier = () -> new OptHolder<>(operator);

        final BiConsumer<OptHolder<T>, T> accumulator = (BiConsumer) Reducing_Accumulator;
        final BinaryOperator<OptHolder<T>> combiner = (BinaryOperator) Reducing_Combiner;
        final Function<OptHolder<T>, Optional<T>> finisher = (Function) Reducing_Finisher;

        // must NOT be UNORDERED: min/max are built on this operator and document first-encountered
        // tie-breaking, which an order-discarding parallel pipeline would break (JDK parity: CH_NOID).
        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that performs a reduction on the elements using
     * the provided binary operator, returning a default value if the stream is empty.
     *
     * <p>This collector is similar to {@link #reducing(BinaryOperator)} but returns
     * the result of the supplier function instead of an empty {@code Optional} when
     * the stream is empty.</p>
     *
     * <p>The returned collector does not have the {@link Characteristics#UNORDERED UNORDERED}
     * characteristic, so encounter-order reduction semantics are retained. The operator must be
     * associative for parallel collection. It need not be commutative when the parallel stream combines partial
     * results in encounter order (a JDK stream, or an array-backed parallel stream of this library using
     * {@link BaseStream.SplitStrategy#ARRAY}); with the default {@link BaseStream.SplitStrategy#ITERATOR}, or with
     * an iterator-backed parallel stream, each partial result covers an interleaved subset of the elements, so the
     * operator must then also be commutative.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find maximum with default
     * Integer max = Stream.<Integer>empty()
     *     .collect(Collectors.reducingOrElseGet(Integer::max, () -> 0));
     * // returns 0
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param operator binary operator used to reduce elements
     * @param supplierForEmpty supplier that provides a default value when stream is empty
     * @return a {@code Collector} that reduces elements or returns the supplied default
     * @throws IllegalArgumentException if {@code operator} or {@code supplierForEmpty} is {@code null}.
     * @see #reducing(BinaryOperator)
     * @see #reducingOrElseThrow(BinaryOperator)
     * @see #reducingOrElseGet(Function, BinaryOperator, Supplier)
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, T> reducingOrElseGet(final BinaryOperator<T> operator, final Supplier<? extends T> supplierForEmpty)
            throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);
        N.checkArgNotNull(supplierForEmpty, cs.supplierForEmpty);

        final Supplier<OptHolder<T>> supplier = () -> new OptHolder<>(operator);

        final BiConsumer<OptHolder<T>, T> accumulator = (BiConsumer) Reducing_Accumulator;
        final BinaryOperator<OptHolder<T>> combiner = (BinaryOperator) Reducing_Combiner;

        final Function<OptHolder<T>, T> finisher = a -> a.present ? a.value : supplierForEmpty.get();

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that performs a reduction on the elements using
     * the provided binary operator, throwing an exception if the stream is empty.
     *
     * <p>This collector is useful when an empty stream represents an error condition.
     * It guarantees that a result will be produced or an exception will be thrown.</p>
     *
     * <p>The returned collector does not have the {@link Characteristics#UNORDERED UNORDERED}
     * characteristic, so encounter-order reduction semantics are retained. The operator must be
     * associative for parallel collection. It need not be commutative when the parallel stream combines partial
     * results in encounter order (a JDK stream, or an array-backed parallel stream of this library using
     * {@link BaseStream.SplitStrategy#ARRAY}); with the default {@link BaseStream.SplitStrategy#ITERATOR}, or with
     * an iterator-backed parallel stream, each partial result covers an interleaved subset of the elements, so the
     * operator must then also be commutative.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find minimum (throws if empty)
     * Integer min = Stream.of(5, 2, 8, 1)
     *     .collect(Collectors.reducingOrElseThrow(Integer::min));
     * // returns 1
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NoSuchElementException} if the stream is empty.</p>
     *
     * @param <T> the type of input elements
     * @param operator binary operator used to reduce elements
     * @return a {@code Collector} that reduces elements or throws if empty
     * @throws IllegalArgumentException if {@code operator} is {@code null}.
     * @see #reducing(BinaryOperator)
     * @see #reducingOrElseGet(BinaryOperator, Supplier)
     * @see #reducingOrElseThrow(BinaryOperator, Supplier)
     */
    public static <T> Collector<T, ?, T> reducingOrElseThrow(final BinaryOperator<T> operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        return reducingOrElseThrow(operator, noSuchElementExceptionSupplier);
    }

    /**
     * Returns a {@code Collector} that reduces the input elements using the provided binary operator,
     * throwing a specified exception if no elements are present.
     *
     * <p>This collector is useful when you need to reduce elements and want to handle the empty case
     * with a custom exception. The collector applies the binary operator sequentially to combine
     * elements into a single result.</p>
     *
     * <p>The returned collector does not have the {@link Characteristics#UNORDERED UNORDERED}
     * characteristic, so encounter-order reduction semantics are retained. The operator must be
     * associative for parallel collection. It need not be commutative when the parallel stream combines partial
     * results in encounter order (a JDK stream, or an array-backed parallel stream of this library using
     * {@link BaseStream.SplitStrategy#ARRAY}); with the default {@link BaseStream.SplitStrategy#ITERATOR}, or with
     * an iterator-backed parallel stream, each partial result covers an interleaved subset of the elements, so the
     * operator must then also be commutative.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the maximum value, throw if empty
     * Integer max = Stream.of(3, 1, 4, 1, 5)
     *     .collect(Collectors.reducingOrElseThrow(
     *         Integer::max,
     *         () -> new IllegalStateException("No elements")
     *     ));
     * // returns 5
     * }</pre>
     *
     * <p>During reduction, the returned collector throws the exception provided by the supplier if no elements are present. If {@code exceptionSupplier} returns {@code null}, throwing it causes {@link NullPointerException}.</p>
     *
     * @param <T> the type of input elements
     * @param operator a binary operator used to reduce the input elements
     * @param exceptionSupplier a supplier that provides the exception to throw when no elements are present
     * @return a {@code Collector} which reduces the input elements using the binary operator
     * @throws IllegalArgumentException if {@code operator} or {@code exceptionSupplier} is {@code null}.
     * @see #reducing(BinaryOperator)
     * @see #reducingOrElseThrow(BinaryOperator)
     * @see #reducingOrElseGet(BinaryOperator, Supplier)
     */
    @SuppressWarnings("rawtypes")
    public static <T> Collector<T, ?, T> reducingOrElseThrow(final BinaryOperator<T> operator, final Supplier<? extends RuntimeException> exceptionSupplier)
            throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);
        N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

        final Supplier<OptHolder<T>> supplier = () -> new OptHolder<>(operator);

        final BiConsumer<OptHolder<T>, T> accumulator = (BiConsumer) Reducing_Accumulator;
        final BinaryOperator<OptHolder<T>> combiner = (BinaryOperator) Reducing_Combiner;

        final Function<OptHolder<T>, T> finisher = a -> {
            if (a.present) {
                return a.value;
            } else {
                throw exceptionSupplier.get();
            }
        };

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that reduces the input elements using the provided mapper function
     * and binary operator, with an identity value.
     *
     * <p>This collector first maps each input element using the mapper function, then reduces
     * the mapped values using the binary operator, starting with the identity value. The identity
     * value is used as the initial accumulation value and should be the identity for the binary
     * operator.</p>
     *
     * <p>The returned collector does not have the {@link Characteristics#UNORDERED UNORDERED}
     * characteristic, so encounter-order reduction semantics are retained. The operator must be
     * associative for parallel collection. It need not be commutative when the parallel stream combines partial
     * results in encounter order (a JDK stream, or an array-backed parallel stream of this library using
     * {@link BaseStream.SplitStrategy#ARRAY}); with the default {@link BaseStream.SplitStrategy#ITERATOR}, or with
     * an iterator-backed parallel stream, each partial result covers an interleaved subset of the elements, so the
     * operator must then also be commutative.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum the lengths of strings
     * Integer totalLength = Stream.of("hello", "world", "java")
     *     .collect(Collectors.reducing(0, String::length, Integer::sum));
     * // returns 14
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <R> the type of the result
     * @param identity the identity value for the reduction (also the value returned when there are no elements)
     * @param mapper a function to map input elements to the type used for reduction
     * @param operator a binary operator used to reduce the mapped values
     * @return a {@code Collector} which reduces the input elements
     * @throws IllegalArgumentException if {@code mapper} or {@code operator} is {@code null}.
     * @see #reducing(Object, BinaryOperator)
     * @see #reducing(Function, BinaryOperator)
     * @see java.util.stream.Collectors#reducing(Object, Function, BinaryOperator)
     */
    public static <T, R> Collector<T, ?, R> reducing(final R identity, final Function<? super T, ? extends R> mapper, final BinaryOperator<R> operator)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);
        N.checkArgNotNull(operator, cs.operator);

        final BiConsumer<ValueBox<R>, T> accumulator = (a, t) -> a.value = operator.apply(a.value, mapper.apply(t));

        final BinaryOperator<ValueBox<R>> combiner = (a, b) -> {
            a.value = operator.apply(a.value, b.value);

            return a;
        };

        @SuppressWarnings("rawtypes")
        final Function<ValueBox<R>, R> finisher = (Function) ValueBox_Finisher;

        return create(() -> new ValueBox<>(identity), accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that reduces the input elements using the provided mapper function
     * and binary operator, returning an {@code Optional} describing the result.
     *
     * <p>This collector first maps each input element using the mapper function, then reduces
     * the mapped values using the binary operator. If no elements are present, an empty
     * {@code Optional} is returned. A {@code null} final reduced value causes a
     * {@link NullPointerException} during collection. Mapped values and intermediate reduction
     * results may be {@code null} if the operator accepts them and the final result is non-null.</p>
     *
     * <p>The returned collector does not have the {@link Characteristics#UNORDERED UNORDERED}
     * characteristic, so encounter-order reduction semantics are retained. The operator must be
     * associative for parallel collection. It need not be commutative when the parallel stream combines partial
     * results in encounter order (a JDK stream, or an array-backed parallel stream of this library using
     * {@link BaseStream.SplitStrategy#ARRAY}); with the default {@link BaseStream.SplitStrategy#ITERATOR}, or with
     * an iterator-backed parallel stream, each partial result covers an interleaved subset of the elements, so the
     * operator must then also be commutative.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the longest string
     * Optional<String> longest = Stream.of("apple", "banana", "pear")
     *     .collect(Collectors.<String, String> reducing(
     *         Fn.identity(),
     *         (s1, s2) -> s1.length() >= s2.length() ? s1 : s2
     *     ));
     * // returns Optional[banana]
     * }</pre>
     *
     * <p><b>Note:</b> this overload needs the explicit type witness
     * {@code Collectors.<T, R>reducing(...)} shown above. Without it the compiler cannot separate this
     * method from {@link #reducing(Object, BinaryOperator)} &mdash; the {@code identity} parameter of
     * that overload can itself infer to a functional interface type &mdash; and reports
     * {@code reference to reducing is ambiguous}. If you do not need a mapper, prefer
     * {@link #reducing(BinaryOperator)}, which takes no witness.
     *
     * @param <T> the type of input elements
     * @param <R> the type of the result
     * @param mapper a function to map input elements to the type used for reduction
     * @param operator a binary operator used to reduce the mapped values
     * @return a {@code Collector} which reduces the input elements into an {@code Optional},
     *         or an empty {@code Optional} if no elements were present
     * @throws IllegalArgumentException if {@code mapper} or {@code operator} is {@code null}.
     * @see #reducing(Object, Function, BinaryOperator)
     * @see #reducingOrElseGet(Function, BinaryOperator, Supplier)
     * @see #reducingOrElseThrow(Function, BinaryOperator)
     */
    @SuppressWarnings("rawtypes")
    public static <T, R> Collector<T, ?, Optional<R>> reducing(final Function<? super T, ? extends R> mapper, final BinaryOperator<R> operator)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);
        N.checkArgNotNull(operator, cs.operator);

        final Supplier<MappingOptHolder<T, R>> supplier = () -> new MappingOptHolder<>(mapper, operator);

        final BiConsumer<MappingOptHolder<T, R>, T> accumulator = (BiConsumer) Reducing_Accumulator_2;
        final BinaryOperator<MappingOptHolder<T, R>> combiner = (BinaryOperator) Reducing_Combiner_2;
        final Function<MappingOptHolder<T, R>, Optional<R>> finisher = (Function) Reducing_Finisher_2;

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    private static final class BigIntegerAverageHolder {
        BigInteger sum = BigInteger.ZERO;
        long count;
    }

    private static final class BigIntegerAverageHolder2 {
        BigInteger sum1 = BigInteger.ZERO;
        BigInteger sum2 = BigInteger.ZERO;
        long count;
    }

    private static final class BigIntegerAverageHolder3 {
        BigInteger sum1 = BigInteger.ZERO;
        BigInteger sum2 = BigInteger.ZERO;
        BigInteger sum3 = BigInteger.ZERO;
        long count;
    }

    private static final class BigDecimalAverageHolder {
        BigDecimal sum = BigDecimal.ZERO;
        long count;
    }

    private static final class BigDecimalAverageHolder2 {
        BigDecimal sum1 = BigDecimal.ZERO;
        BigDecimal sum2 = BigDecimal.ZERO;
        long count;
    }

    private static final class BigDecimalAverageHolder3 {
        BigDecimal sum1 = BigDecimal.ZERO;
        BigDecimal sum2 = BigDecimal.ZERO;
        BigDecimal sum3 = BigDecimal.ZERO;
        long count;
    }

    private static final Function<ValueBox<Object>, Object> ValueBox_Finisher = a -> a.value;

    private static final class ValueBox<T> {
        T value;

        ValueBox(final T value) {
            this.value = value;
        }
    }

    private static final class PresenceHolder<A> {
        A value;
        boolean present;

        PresenceHolder(final A value) {
            this.value = value;
        }
    }

    private static class OptHolder<T> implements Consumer<T> {
        final BinaryOperator<T> op;
        T value = null;
        boolean present = false;

        OptHolder(final BinaryOperator<T> operator) {
            this.op = operator;
        }

        @Override
        public void accept(final T t) {
            if (present) {
                value = op.apply(value, t);
            } else {
                value = t;
                present = true;
            }
        }
    }

    private static <T extends Comparable<? super T>, R> Collector<T, ?, R> naturalMinMax(final Function<NaturalMinMaxHolder<T>, R> finisher) {
        final Supplier<NaturalMinMaxHolder<T>> supplier = NaturalMinMaxHolder::new;
        final BiConsumer<NaturalMinMaxHolder<T>, T> accumulator = NaturalMinMaxHolder::accept;
        final BinaryOperator<NaturalMinMaxHolder<T>> combiner = NaturalMinMaxHolder::combine;

        // must NOT be UNORDERED: minMax() documents that the first-encountered minimal/maximal
        // element is selected, which an order-discarding parallel pipeline would break.
        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    private static final class NaturalMinMaxHolder<T extends Comparable<? super T>> implements Consumer<T> {
        T min = null;
        T max = null;
        boolean present = false;
        boolean hasNonNull = false;

        @Override
        public void accept(final T value) {
            present = true;

            if (value != null) {
                acceptNonNull(value);
            }
        }

        NaturalMinMaxHolder<T> combine(final NaturalMinMaxHolder<T> other) {
            if (!other.present) {
                return this;
            }

            present = true;

            if (other.hasNonNull) {
                if (!hasNonNull) {
                    min = other.min;
                    max = other.max;
                    hasNonNull = true;
                } else {
                    if (other.min.compareTo(min) < 0) {
                        min = other.min;
                    }

                    if (other.max.compareTo(max) > 0) {
                        max = other.max;
                    }
                }
            }

            return this;
        }

        private void acceptNonNull(final T value) {
            if (!hasNonNull) {
                min = value;
                max = value;
                hasNonNull = true;
            } else {
                if (value.compareTo(min) < 0) {
                    min = value;
                } else if (value.compareTo(max) > 0) {
                    max = value;
                }
            }
        }
    }

    private static class MappingOptHolder<T, U> implements Consumer<T> {
        final Function<? super T, ? extends U> mapper;
        final BinaryOperator<U> op;
        U value = null;
        boolean present = false;

        MappingOptHolder(final Function<? super T, ? extends U> mapper, final BinaryOperator<U> operator) {
            this.mapper = mapper;
            this.op = operator;
        }

        @Override
        public void accept(final T t) {
            if (present) {
                value = op.apply(value, mapper.apply(t));
            } else {
                value = mapper.apply(t);
                present = true;
            }
        }
    }

    /**
     * Returns a {@code Collector} that reduces the input elements using the provided mapper function
     * and binary operator, returning a default value if no elements are present.
     *
     * <p>This collector first maps each input element using the mapper function, then reduces
     * the mapped values using the binary operator. If no elements are present, the value from
     * the supplier is returned.</p>
     *
     * <p>The returned collector does not have the {@link Characteristics#UNORDERED UNORDERED}
     * characteristic, so encounter-order reduction semantics are retained. The operator must be
     * associative for parallel collection. It need not be commutative when the parallel stream combines partial
     * results in encounter order (a JDK stream, or an array-backed parallel stream of this library using
     * {@link BaseStream.SplitStrategy#ARRAY}); with the default {@link BaseStream.SplitStrategy#ITERATOR}, or with
     * an iterator-backed parallel stream, each partial result covers an interleaved subset of the elements, so the
     * operator must then also be commutative.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get the product of all values, or 1 if empty
     * Integer product = Stream.<Integer>empty()
     *     .collect(Collectors.reducingOrElseGet(
     *         i -> i,
     *         (a, b) -> a * b,
     *         () -> 1
     *     ));
     * // returns 1
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <R> the type of the result
     * @param mapper a function to map input elements to the type used for reduction
     * @param operator a binary operator used to reduce the mapped values
     * @param supplierForEmpty a supplier that provides the value to return when no elements are present
     * @return a {@code Collector} which reduces the input elements
     * @throws IllegalArgumentException if any of {@code mapper}, {@code operator}, or {@code supplierForEmpty} is
     *         {@code null}.
     * @see #reducing(Function, BinaryOperator)
     * @see #reducingOrElseThrow(Function, BinaryOperator)
     * @see #reducingOrElseGet(BinaryOperator, Supplier)
     */
    @SuppressWarnings("rawtypes")
    public static <T, R> Collector<T, ?, R> reducingOrElseGet(final Function<? super T, ? extends R> mapper, final BinaryOperator<R> operator,
            final Supplier<? extends R> supplierForEmpty) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);
        N.checkArgNotNull(operator, cs.operator);
        N.checkArgNotNull(supplierForEmpty, cs.supplierForEmpty);

        final Supplier<MappingOptHolder<T, R>> supplier = () -> new MappingOptHolder<>(mapper, operator);

        final BiConsumer<MappingOptHolder<T, R>, T> accumulator = (BiConsumer) Reducing_Accumulator_2;
        final BinaryOperator<MappingOptHolder<T, R>> combiner = (BinaryOperator) Reducing_Combiner_2;
        final Function<MappingOptHolder<T, R>, R> finisher = a -> a.present ? a.value : supplierForEmpty.get();

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that reduces the input elements using the provided mapper function
     * and binary operator, throwing a specified exception if no elements are present.
     *
     * <p>This collector first maps each input element using the mapper function, then reduces
     * the mapped values using the binary operator. If no elements are present, the exception
     * from the supplier is thrown.</p>
     *
     * <p>The returned collector does not have the {@link Characteristics#UNORDERED UNORDERED}
     * characteristic, so encounter-order reduction semantics are retained. The operator must be
     * associative for parallel collection. It need not be commutative when the parallel stream combines partial
     * results in encounter order (a JDK stream, or an array-backed parallel stream of this library using
     * {@link BaseStream.SplitStrategy#ARRAY}); with the default {@link BaseStream.SplitStrategy#ITERATOR}, or with
     * an iterator-backed parallel stream, each partial result covers an interleaved subset of the elements, so the
     * operator must then also be commutative.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the minimum after mapping, throw if empty
     * Integer minLength = Stream.of("apple", "pie", "banana")
     *     .collect(Collectors.reducingOrElseThrow(
     *         String::length,
     *         Integer::min,
     *         () -> new NoSuchElementException("No strings found")
     *     ));
     * // returns 3
     * }</pre>
     *
     * <p>During reduction, the returned collector throws the exception provided by the supplier if no elements are present. If {@code exceptionSupplier} returns {@code null}, throwing it causes {@link NullPointerException}.</p>
     *
     * @param <T> the type of input elements
     * @param <R> the type of the result
     * @param mapper a function to map input elements to the type used for reduction
     * @param operator a binary operator used to reduce the mapped values
     * @param exceptionSupplier a supplier that provides the exception to throw when no elements are present
     * @return a {@code Collector} which reduces the input elements
     * @throws IllegalArgumentException if any of {@code mapper}, {@code operator}, or {@code exceptionSupplier} is
     *         {@code null}.
     * @see #reducing(Function, BinaryOperator)
     * @see #reducingOrElseThrow(Function, BinaryOperator)
     * @see #reducingOrElseThrow(BinaryOperator, Supplier)
     */
    @SuppressWarnings("rawtypes")
    public static <T, R> Collector<T, ?, R> reducingOrElseThrow(final Function<? super T, ? extends R> mapper, final BinaryOperator<R> operator,
            final Supplier<? extends RuntimeException> exceptionSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);
        N.checkArgNotNull(operator, cs.operator);
        N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

        final Supplier<MappingOptHolder<T, R>> supplier = () -> new MappingOptHolder<>(mapper, operator);

        final BiConsumer<MappingOptHolder<T, R>, T> accumulator = (BiConsumer) Reducing_Accumulator_2;
        final BinaryOperator<MappingOptHolder<T, R>> combiner = (BinaryOperator) Reducing_Combiner_2;
        final Function<MappingOptHolder<T, R>, R> finisher = a -> {
            if (a.present) {
                return a.value;
            } else {
                throw exceptionSupplier.get();
            }
        };

        return create(supplier, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a {@code Collector} that reduces the input elements using the provided mapper function
     * and binary operator, throwing a {@code NoSuchElementException} if no elements are present.
     *
     * <p>This collector first maps each input element using the mapper function, then reduces
     * the mapped values using the binary operator. If no elements are present, a
     * {@code NoSuchElementException} is thrown.</p>
     *
     * <p>The returned collector does not have the {@link Characteristics#UNORDERED UNORDERED}
     * characteristic, so encounter-order reduction semantics are retained. The operator must be
     * associative for parallel collection. It need not be commutative when the parallel stream combines partial
     * results in encounter order (a JDK stream, or an array-backed parallel stream of this library using
     * {@link BaseStream.SplitStrategy#ARRAY}); with the default {@link BaseStream.SplitStrategy#ITERATOR}, or with
     * an iterator-backed parallel stream, each partial result covers an interleaved subset of the elements, so the
     * operator must then also be commutative.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate all strings
     * String result = Stream.of("Hello", " ", "World")
     *     .collect(Collectors.reducingOrElseThrow(
     *         s -> s,
     *         String::concat
     *     ));
     * // returns "Hello World"
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NoSuchElementException} if no elements are present.</p>
     *
     * @param <T> the type of input elements
     * @param <R> the type of the result
     * @param mapper a function to map input elements to the type used for reduction
     * @param operator a binary operator used to reduce the mapped values
     * @return a {@code Collector} which reduces the input elements
     * @throws IllegalArgumentException if {@code mapper} or {@code operator} is {@code null}.
     * @see #reducing(Function, BinaryOperator)
     * @see #reducingOrElseGet(Function, BinaryOperator, Supplier)
     * @see #reducingOrElseThrow(Function, BinaryOperator, Supplier)
     */
    public static <T, R> Collector<T, ?, R> reducingOrElseThrow(final Function<? super T, ? extends R> mapper, final BinaryOperator<R> operator)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);
        N.checkArgNotNull(operator, cs.operator);

        return reducingOrElseThrow(mapper, operator, noSuchElementExceptionSupplier);
    }

    /**
     * Returns a {@code Collector} that computes the common prefix of input {@code CharSequence} objects,
     * returning the result as a {@code String}.
     *
     * <p>This collector finds the longest sequence of characters that appears at the beginning
     * of all input sequences. For empty input, an empty string is returned. The collector
     * does not split a valid Unicode surrogate pair at the end of the common prefix.</p>
     *
     * <p>Once the common prefix has been reduced to empty, subsequent elements no longer
     * affect the result, though the stream is still fully traversed. A {@code null} or empty
     * element reduces the common prefix to {@code ""}.</p>
     *
     * <p>The elements are not copied: each one is compared with an earlier element that the collector still
     * references, and the result is read from such an element when the collection finishes. A mutable
     * {@code CharSequence} (a {@code StringBuilder}, say) must therefore not be modified, or reused for a later
     * element, after it has been passed to the collector.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find common prefix
     * String prefix = Stream.of("prefix_test", "prefix_example", "prefix_demo")
     *     .collect(Collectors.commonPrefix());
     * // returns "prefix_"
     * }</pre>
     *
     * @return a {@code Collector} which computes the common prefix of input sequences
     */
    public static Collector<CharSequence, ?, String> commonPrefix() {
        final Supplier<Pair<CharSequence, Integer>> supplier = () -> Pair.of(null, -1);

        final BiConsumer<Pair<CharSequence, Integer>, CharSequence> accumulator = (a, t) -> {
            if (a.right() == -1) {
                a.setLeft(t);
                a.setRight(N.len(t));
            } else if (a.right() > 0) {
                final int prefixLength = a.right();
                final int newPrefixLength = commonPrefixLengthUpTo(a.left(), t, prefixLength);

                if (newPrefixLength != prefixLength) {
                    a.setRight(newPrefixLength);
                }

                a.setLeft(N.len(t) < N.len(a.left()) ? t : a.left());
            }

            if (a.right() == 0) {
                // Keep the CharSequence calls above (including their exceptions), then release the unused source.
                a.setLeft(null);
            }
        };

        final BinaryOperator<Pair<CharSequence, Integer>> combiner = (a, b) -> {
            if (a.right() == -1) {
                return b;
            } else if (b.right() == -1) {
                return a;
            }

            accumulator.accept(a, b.right() == 0 ? "" : b.left().subSequence(0, b.right()));

            return a;
        };

        final Function<Pair<CharSequence, Integer>, String> finisher = a -> a.left() == null || a.right() <= 0 ? ""
                : a.left().subSequence(0, a.right()).toString();

        return create(supplier, accumulator, combiner, finisher, CH_UNORDERED_NOID);
    }

    /**
     * Returns a {@code Collector} that computes the common suffix of input {@code CharSequence} objects,
     * returning the result as a {@code String}.
     *
     * <p>This collector finds the longest sequence of characters that appears at the end
     * of all input sequences. For empty input, an empty string is returned. The collector
     * does not split a valid Unicode surrogate pair at the start of the common suffix.</p>
     *
     * <p>Once the common suffix has been reduced to empty, subsequent elements no longer
     * affect the result, though the stream is still fully traversed. A {@code null} or empty
     * element reduces the common suffix to {@code ""}.</p>
     *
     * <p>The elements are not copied: each one is compared with an earlier element that the collector still
     * references, and the result is read from such an element when the collection finishes. A mutable
     * {@code CharSequence} (a {@code StringBuilder}, say) must therefore not be modified, or reused for a later
     * element, after it has been passed to the collector.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find common suffix
     * String suffix = Stream.of("test_suffix", "example_suffix", "demo_suffix")
     *     .collect(Collectors.commonSuffix());
     * // returns "_suffix"
     * }</pre>
     *
     * @return a {@code Collector} which computes the common suffix of input sequences
     */
    public static Collector<CharSequence, ?, String> commonSuffix() {
        final Supplier<Pair<CharSequence, Integer>> supplier = () -> Pair.of(null, -1);

        final BiConsumer<Pair<CharSequence, Integer>, CharSequence> accumulator = (a, t) -> {
            if (a.right() == -1) {
                a.setLeft(t);
                a.setRight(N.len(t));
            } else if (a.right() > 0) {
                final int suffixLength = a.right();
                final int newSuffixLength = commonSuffixLengthUpTo(a.left(), t, suffixLength);

                if (newSuffixLength != suffixLength) {
                    a.setRight(newSuffixLength);
                }

                a.setLeft(N.len(t) < N.len(a.left()) ? t : a.left());
            }

            if (a.right() == 0) {
                // No later input can extend an empty common suffix.
                a.setLeft(null);
            }
        };

        final BinaryOperator<Pair<CharSequence, Integer>> combiner = (a, b) -> {
            if (a.right() == -1) {
                return b;
            } else if (b.right() == -1) {
                return a;
            }

            // b.left() may be null when b's first accumulated element was null (right == 0 then),
            // so only dereference it in the non-zero branch (mirrors the commonPrefix combiner).
            accumulator.accept(a, b.right() == 0 ? "" : b.left().subSequence(b.left().length() - b.right(), b.left().length()));

            return a;
        };

        final Function<Pair<CharSequence, Integer>, String> finisher = a -> {
            if (a.left() == null || a.right() <= 0) {
                return "";
            }

            final int aLen = a.left().length();
            return a.left().subSequence(aLen - a.right(), aLen).toString();
        };

        return create(supplier, accumulator, combiner, finisher, CH_UNORDERED_NOID);
    }

    /**
     * Returns {@code Math.min(maxLength, Strings.lengthOfCommonPrefix(a, b))} for a non-empty {@code a} and
     * {@code maxLength > 0}, but compares at most {@code maxLength + 1} characters: once the first
     * {@code maxLength + 1} characters match, the common prefix (even after backing off one char so as not to split a
     * surrogate pair) is at least {@code maxLength} long, so the rest of a long common run does not need to be scanned.
     */
    private static int commonPrefixLengthUpTo(final CharSequence a, final CharSequence b, final int maxLength) {
        final int bLength = N.len(b);

        if (bLength == 0) {
            return 0;
        }

        final int maxPrefixLength = Math.min(a.length(), bLength);
        final int limit = maxLength < maxPrefixLength ? maxLength + 1 : maxPrefixLength;
        int matchCount = 0;

        while (matchCount < limit && a.charAt(matchCount) == b.charAt(matchCount)) {
            matchCount++;
        }

        if (matchCount > maxLength) {
            return maxLength;
        }

        if (isValidSurrogatePairAt(a, matchCount - 1) || isValidSurrogatePairAt(b, matchCount - 1)) {
            matchCount--;
        }

        return matchCount;
    }

    /**
     * Returns {@code Math.min(maxLength, Strings.lengthOfCommonSuffix(a, b))} for a non-empty {@code a} and
     * {@code maxLength > 0}, comparing at most {@code maxLength + 1} characters (see
     * {@link #commonPrefixLengthUpTo(CharSequence, CharSequence, int)}).
     */
    private static int commonSuffixLengthUpTo(final CharSequence a, final CharSequence b, final int maxLength) {
        final int bLength = N.len(b);

        if (bLength == 0) {
            return 0;
        }

        final int aLength = a.length();
        final int maxSuffixLength = Math.min(aLength, bLength);
        final int limit = maxLength < maxSuffixLength ? maxLength + 1 : maxSuffixLength;
        int matchCount = 0;

        while (matchCount < limit && a.charAt(aLength - matchCount - 1) == b.charAt(bLength - matchCount - 1)) {
            matchCount++;
        }

        if (matchCount > maxLength) {
            return maxLength;
        }

        if (isValidSurrogatePairAt(a, aLength - matchCount - 1) || isValidSurrogatePairAt(b, bLength - matchCount - 1)) {
            matchCount--;
        }

        return matchCount;
    }

    // Same check as the package-private Strings.validSurrogatePairAt, for a non-null str.
    private static boolean isValidSurrogatePairAt(final CharSequence str, final int index) {
        return index >= 0 && index <= (str.length() - 2) && Character.isHighSurrogate(str.charAt(index)) && Character.isLowSurrogate(str.charAt(index + 1));
    }

    /**
     * Returns a {@code Collector} that groups input elements by a classifier function,
     * collecting the elements in each group into a {@code List}.
     *
     * <p>This collector applies the classifier function to each input element to determine
     * its group key, then collects all elements with the same key into a list. The lists
     * preserve the encounter order of elements within each group.</p>
     *
     * <p>The returned collector is not concurrent and produces an unordered map.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group strings by their length
     * Map<Integer, List<String>> groupedByLength =
     *     Stream.of("apple", "pie", "banana", "cat")
     *         .collect(Collectors.groupingBy(String::length));
     * // returns {3=[pie, cat], 5=[apple], 6=[banana]}
     * }</pre>
     *
     * <p><b>Null keys:</b> the classifier must not map an element to a {@code null} key. Like
     * {@link java.util.stream.Collectors#groupingBy(Function) the JDK}, this collector rejects a
     * {@code null} key with a {@link NullPointerException} ("element cannot be mapped to a null key"),
     * as all the grouping collectors of this class ({@code groupingBy}, {@code groupingByConcurrent}, {@code countingBy},
     * {@code countingToIntBy}) do; {@code toMap}, {@code toMultimap} and
     * {@link com.landawn.abacus.util.stream.Stream#groupTo(com.landawn.abacus.util.Throwables.Function) Stream.groupTo}
     * accept a {@code null} key (when the map permits one).
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code keyMapper} maps an element to a {@code null} key.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys
     * @param keyMapper a classifier function mapping input elements to keys
     * @return a {@code Collector} implementing the group-by operation
     * @throws IllegalArgumentException if {@code keyMapper} is {@code null}.
     */
    public static <T, K> Collector<T, ?, Map<K, List<T>>> groupingBy(final Function<? super T, ? extends K> keyMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);

        final Collector<? super T, ?, List<T>> downstream = toList();

        return groupingBy(keyMapper, downstream);
    }

    /**
     * Returns a {@code Collector} that groups input elements by a classifier function,
     * collecting the elements in each group into a {@code List} and storing them in a
     * map created by the provided factory.
     *
     * <p>This collector applies the classifier function to each input element to determine
     * its group key, then collects all elements with the same key into a list. The map
     * instance is created by the provided factory function.</p>
     *
     * <p>The returned collector is not concurrent.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group strings by first letter into a TreeMap
     * TreeMap<Character, List<String>> groupedByFirstLetter =
     *     Stream.of("apple", "apricot", "banana", "cherry")
     *         .collect(Collectors.groupingBy(
     *             s -> s.charAt(0),
     *             TreeMap::new
     *         ));
     * // returns {a=[apple, apricot], b=[banana], c=[cherry]}
     * }</pre>
     *
     * <p><b>Null keys:</b> the classifier must not map an element to a {@code null} key. Like
     * {@link java.util.stream.Collectors#groupingBy(Function) the JDK}, this collector rejects a
     * {@code null} key with a {@link NullPointerException} ("element cannot be mapped to a null key"),
     * as all the grouping collectors of this class ({@code groupingBy}, {@code groupingByConcurrent}, {@code countingBy},
     * {@code countingToIntBy}) do; {@code toMap}, {@code toMultimap} and
     * {@link com.landawn.abacus.util.stream.Stream#groupTo(com.landawn.abacus.util.Throwables.Function) Stream.groupTo}
     * accept a {@code null} key (when the map permits one).
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code keyMapper} maps an element to a {@code null} key or if {@code mapFactory} returns {@code null}.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys
     * @param <M> the type of the resulting map
     * @param keyMapper a classifier function mapping input elements to keys
     * @param mapFactory a supplier providing a new empty map into which the results will be inserted
     * @return a {@code Collector} implementing the group-by operation
     * @throws IllegalArgumentException if {@code keyMapper} or {@code mapFactory} is {@code null}.
     */
    public static <T, K, M extends Map<K, List<T>>> Collector<T, ?, M> groupingBy(final Function<? super T, ? extends K> keyMapper,
            final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final Collector<? super T, ?, List<T>> downstream = toList();

        return groupingBy(keyMapper, downstream, mapFactory);
    }

    /**
     * Returns a {@code Collector} that groups input elements by a classifier function,
     * and then performs a reduction operation on the values in each group using the
     * specified downstream collector.
     *
     * <p>This collector applies the classifier function to each input element to determine
     * its group key, then applies the downstream collector to all elements with the same key.
     * The results are stored in a map where keys are produced by the classifier function
     * and values are results of the downstream collector.</p>
     *
     * <p>The returned collector is not concurrent and produces an unordered map.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Count strings by their length
     * Map<Integer, Long> countByLength =
     *     Stream.of("apple", "pie", "banana", "cat", "dog")
     *         .collect(Collectors.groupingBy(
     *             String::length,
     *             Collectors.counting()
     *         ));
     * // returns {3=3, 5=1, 6=1}
     * }</pre>
     *
     * <p><b>Null keys:</b> the classifier must not map an element to a {@code null} key. Like
     * {@link java.util.stream.Collectors#groupingBy(Function) the JDK}, this collector rejects a
     * {@code null} key with a {@link NullPointerException} ("element cannot be mapped to a null key"),
     * as all the grouping collectors of this class ({@code groupingBy}, {@code groupingByConcurrent}, {@code countingBy},
     * {@code countingToIntBy}) do; {@code toMap}, {@code toMultimap} and
     * {@link com.landawn.abacus.util.stream.Stream#groupTo(com.landawn.abacus.util.Throwables.Function) Stream.groupTo}
     * accept a {@code null} key (when the map permits one).
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code keyMapper} maps an element to a {@code null} key.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys
     * @param <A> the intermediate accumulation type of the downstream collector
     * @param <D> the result type of the downstream reduction
     * @param keyMapper a classifier function mapping input elements to keys
     * @param downstream a collector implementing the downstream reduction
     * @return a {@code Collector} implementing the cascaded group-by operation
     * @throws IllegalArgumentException if {@code keyMapper} or {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     */
    public static <T, K, A, D> Collector<T, ?, Map<K, D>> groupingBy(final Function<? super T, ? extends K> keyMapper,
            final Collector<? super T, A, D> downstream) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(downstream, cs.downstream);

        final Supplier<Map<K, D>> mapFactory = Suppliers.ofMap();

        return groupingBy(keyMapper, downstream, mapFactory);
    }

    /**
     * Returns a {@code Collector} that groups input elements by a classifier function,
     * performs a reduction operation on the values in each group using the specified
     * downstream collector, and stores the results in a map created by the provided factory.
     *
     * <p>This collector applies the classifier function to each input element to determine
     * its group key, then applies the downstream collector to all elements with the same key.
     * The results are stored in a map instance created by the provided factory function.</p>
     *
     * <p>The returned collector is not concurrent.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group persons by city and collect names in a TreeMap
     * TreeMap<String, Set<String>> namesByCity =
     *     persons.stream()
     *         .collect(Collectors.groupingBy(
     *             Person::getCity,
     *             Collectors.mapping(Person::getName, Collectors.toSet()),
     *             TreeMap::new
     *         ));
     * }</pre>
     *
     * <p><b>Null keys:</b> the classifier must not map an element to a {@code null} key. Like
     * {@link java.util.stream.Collectors#groupingBy(Function) the JDK}, this collector rejects a
     * {@code null} key with a {@link NullPointerException} ("element cannot be mapped to a null key"),
     * as all the grouping collectors of this class ({@code groupingBy}, {@code groupingByConcurrent}, {@code countingBy},
     * {@code countingToIntBy}) do; {@code toMap}, {@code toMultimap} and
     * {@link com.landawn.abacus.util.stream.Stream#groupTo(com.landawn.abacus.util.Throwables.Function) Stream.groupTo}
     * accept a {@code null} key (when the map permits one).
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code keyMapper} maps an element to a {@code null} key or if {@code mapFactory} returns {@code null}.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys
     * @param <A> the intermediate accumulation type of the downstream collector
     * @param <D> the result type of the downstream reduction
     * @param <M> the type of the resulting map
     * @param keyMapper a classifier function mapping input elements to keys
     * @param downstream a collector implementing the downstream reduction
     * @param mapFactory a supplier providing a new empty map into which the results will be inserted
     * @return a {@code Collector} implementing the cascaded group-by operation
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code downstream}, {@code mapFactory} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     * @see java.util.stream.Collectors#groupingBy(Function, Supplier, Collector)
     */
    public static <T, K, A, D, M extends Map<K, D>> Collector<T, ?, M> groupingBy(final Function<? super T, ? extends K> keyMapper,
            final Collector<? super T, A, D> downstream, final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(downstream, cs.downstream);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final Supplier<A> downstreamSupplier = downstream.supplier();
        final BiConsumer<A, ? super T> downstreamAccumulator = downstream.accumulator();
        final BinaryOperator<A> downstreamCombiner = downstream.combiner();
        checkDownstreamComponents(downstreamSupplier, downstreamAccumulator, downstreamCombiner);
        final Set<Characteristics> downstreamCharacteristics = characteristicsOrEmpty(downstream);

        @SuppressWarnings("unchecked")
        final Supplier<Map<K, A>> mangledFactory = () -> (Map<K, A>) N.requireNonNull(mapFactory.get(), "mapFactory returned null");

        // Latch whether any group container is null so normal non-null downstreams pay only one computeIfAbsent per element,
        // while null-container downstreams invoke downstreamSupplier.get() once per distinct key instead of on every element.
        final boolean[] mayContainNull = { false };
        final Function<K, A> newContainer = k -> {
            final A c = downstreamSupplier.get();

            if (c == null) {
                mayContainNull[0] = true;
            }

            return c;
        };

        final BiConsumer<Map<K, A>, T> accumulator = (m, t) -> {
            final K key = N.requireNonNull(keyMapper.apply(t), "element cannot be mapped to a null key");
            A container;

            if (mayContainNull[0]) {
                container = m.get(key);

                if (container == null && !m.containsKey(key)) {
                    container = downstreamSupplier.get();
                    m.put(key, container);
                }
            } else {
                container = m.computeIfAbsent(key, newContainer);

                if (container == null) {
                    m.put(key, null);
                }
            }

            downstreamAccumulator.accept(container, t);
        };

        final BinaryOperator<Map<K, A>> combiner = (m1, m2) -> {
            for (final Map.Entry<K, A> e : m2.entrySet()) {
                final K key = e.getKey();
                final A v2 = e.getValue();
                final A v1 = m1.get(key);

                if (v1 == null && !m1.containsKey(key)) {
                    if (v2 == null) {
                        mayContainNull[0] = true;
                    }

                    m1.put(key, v2);
                } else {
                    final A merged = downstreamCombiner.apply(v1, v2);

                    if (merged == null) {
                        mayContainNull[0] = true;
                    }

                    m1.put(key, merged);
                }
            }

            return m1;
        };

        if (downstreamCharacteristics.contains(Characteristics.IDENTITY_FINISH)) {
            @SuppressWarnings("unchecked")
            final Collector<T, ?, M> result = (Collector<T, ?, M>) create(mangledFactory, accumulator, combiner, CH_ID);
            return result;
        }

        final Function<A, D> downstreamFinisher = downstreamFinisher(downstream, downstreamCharacteristics);
        @SuppressWarnings("unchecked")
        final Function<Map<K, A>, M> finisher = intermediate -> {
            replaceAll((Map<K, Object>) intermediate, (k, v) -> downstreamFinisher.apply((A) v));
            return (M) intermediate;
        };

        return create(mangledFactory, accumulator, combiner, finisher, CH_NOID);
    }

    /**
     * Returns a concurrent {@code Collector} that groups input elements by a classifier function,
     * collecting the elements in each group into a {@code List}.
     *
     * <p>This collector is similar to {@link #groupingBy(Function)}, but the returned map
     * is concurrent and can be used safely in parallel streams. The collector applies the
     * classifier function to each input element to determine its group key, then collects
     * all elements with the same key into a list.</p>
     *
     * <p>The returned collector is concurrent and unordered.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group strings by length in parallel
     * ConcurrentMap<Integer, List<String>> groupedByLength =
     *     largeListOfStrings.parallelStream()
     *         .collect(Collectors.groupingByConcurrent(String::length));
     * }</pre>
     *
     * <p><b>Null keys:</b> the classifier must not map an element to a {@code null} key. Like
     * {@link java.util.stream.Collectors#groupingBy(Function) the JDK}, this collector rejects a
     * {@code null} key with a {@link NullPointerException} ("element cannot be mapped to a null key"),
     * as all the grouping collectors of this class ({@code groupingBy}, {@code groupingByConcurrent}, {@code countingBy},
     * {@code countingToIntBy}) do; {@code toMap}, {@code toMultimap} and
     * {@link com.landawn.abacus.util.stream.Stream#groupTo(com.landawn.abacus.util.Throwables.Function) Stream.groupTo}
     * accept a {@code null} key (when the map permits one).
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code keyMapper} maps an element to a {@code null} key.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys
     * @param keyMapper a classifier function mapping input elements to keys
     * @return a concurrent {@code Collector} implementing the group-by operation
     * @throws IllegalArgumentException if {@code keyMapper} is {@code null}.
     */
    public static <T, K> Collector<T, ?, ConcurrentMap<K, List<T>>> groupingByConcurrent(final Function<? super T, ? extends K> keyMapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);

        final Collector<? super T, ?, List<T>> downstream = toList();

        return groupingByConcurrent(keyMapper, downstream);
    }

    /**
     * Returns a concurrent {@code Collector} that groups input elements by a classifier function,
     * collecting the elements in each group into a {@code List} and storing them in a
     * concurrent map created by the provided factory.
     *
     * <p>This collector is similar to {@link #groupingBy(Function, Supplier)}, but the returned
     * map is concurrent and can be used safely in parallel streams. The map instance is created
     * by the provided factory function.</p>
     *
     * <p>The returned collector is concurrent and unordered.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group strings by first letter into a ConcurrentSkipListMap
     * ConcurrentSkipListMap<Character, List<String>> groupedByFirstLetter =
     *     strings.parallelStream()
     *         .collect(Collectors.groupingByConcurrent(
     *             s -> s.charAt(0),
     *             ConcurrentSkipListMap::new
     *         ));
     * }</pre>
     *
     * <p><b>Null keys:</b> the classifier must not map an element to a {@code null} key. Like
     * {@link java.util.stream.Collectors#groupingBy(Function) the JDK}, this collector rejects a
     * {@code null} key with a {@link NullPointerException} ("element cannot be mapped to a null key"),
     * as all the grouping collectors of this class ({@code groupingBy}, {@code groupingByConcurrent}, {@code countingBy},
     * {@code countingToIntBy}) do; {@code toMap}, {@code toMultimap} and
     * {@link com.landawn.abacus.util.stream.Stream#groupTo(com.landawn.abacus.util.Throwables.Function) Stream.groupTo}
     * accept a {@code null} key (when the map permits one).
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code keyMapper} maps an element to a {@code null} key or if {@code mapFactory} returns {@code null}.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys
     * @param <M> the type of the resulting concurrent map
     * @param keyMapper a classifier function mapping input elements to keys
     * @param mapFactory a supplier providing a new empty concurrent map into which the results will be inserted
     * @return a concurrent {@code Collector} implementing the group-by operation
     * @throws IllegalArgumentException if {@code keyMapper} or {@code mapFactory} is {@code null}.
     */
    public static <T, K, M extends ConcurrentMap<K, List<T>>> Collector<T, ?, M> groupingByConcurrent(final Function<? super T, ? extends K> keyMapper,
            final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final Collector<? super T, ?, List<T>> downstream = toList();

        return groupingByConcurrent(keyMapper, downstream, mapFactory);
    }

    /**
     * Returns a concurrent {@code Collector} that groups input elements by a classifier function,
     * and then performs a reduction operation on the values in each group using the
     * specified downstream collector.
     *
     * <p>This collector is similar to {@link #groupingBy(Function, Collector)}, but the returned
     * map is concurrent and can be used safely in parallel streams. The collector applies the
     * classifier function to each input element to determine its group key, then applies the
     * downstream collector to all elements with the same key.</p>
     *
     * <p>The returned collector is concurrent and unordered.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Count strings by length in parallel
     * ConcurrentMap<Integer, Long> countByLength =
     *     largeListOfStrings.parallelStream()
     *         .collect(Collectors.groupingByConcurrent(
     *             String::length,
     *             Collectors.counting()
     *         ));
     * }</pre>
     *
     * <p><b>Null keys:</b> the classifier must not map an element to a {@code null} key. Like
     * {@link java.util.stream.Collectors#groupingBy(Function) the JDK}, this collector rejects a
     * {@code null} key with a {@link NullPointerException} ("element cannot be mapped to a null key"),
     * as all the grouping collectors of this class ({@code groupingBy}, {@code groupingByConcurrent}, {@code countingBy},
     * {@code countingToIntBy}) do; {@code toMap}, {@code toMultimap} and
     * {@link com.landawn.abacus.util.stream.Stream#groupTo(com.landawn.abacus.util.Throwables.Function) Stream.groupTo}
     * accept a {@code null} key (when the map permits one).
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code keyMapper} maps an element to a {@code null} key.</p>
     *
     * <p><b>Null group results:</b> a group whose downstream result is {@code null} cannot be stored in a
     * {@code ConcurrentMap}: the reduction fails with a {@link NullPointerException}, as described for
     * {@link #groupingByConcurrent(Function, Collector, Supplier)}.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys
     * @param <A> the intermediate accumulation type of the downstream collector
     * @param <D> the result type of the downstream reduction
     * @param keyMapper a classifier function mapping input elements to keys
     * @param downstream a collector implementing the downstream reduction
     * @return a concurrent {@code Collector} implementing the cascaded group-by operation
     * @throws IllegalArgumentException if {@code keyMapper} or {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     */
    public static <T, K, A, D> Collector<T, ?, ConcurrentMap<K, D>> groupingByConcurrent(final Function<? super T, ? extends K> keyMapper,
            final Collector<? super T, A, D> downstream) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(downstream, cs.downstream);

        final Supplier<ConcurrentMap<K, D>> mapFactory = Suppliers.ofConcurrentMap();

        return groupingByConcurrent(keyMapper, downstream, mapFactory);
    }

    /**
     * Returns a concurrent {@code Collector} that groups input elements by a classifier function,
     * performs a reduction operation on the values in each group using the specified
     * downstream collector, and stores the results in a concurrent map created by the provided factory.
     *
     * <p>This collector is similar to {@link #groupingBy(Function, Collector, Supplier)}, but the
     * returned map is concurrent and can be used safely in parallel streams. The map instance
     * is created by the provided factory function.</p>
     *
     * <p>The returned collector is concurrent and unordered.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group persons by department and sum salaries in parallel
     * ConcurrentHashMap<String, Double> salaryByDept =
     *     employees.parallelStream()
     *         .collect(Collectors.groupingByConcurrent(
     *             Employee::getDepartment,
     *             Collectors.summingDouble(Employee::getSalary),
     *             ConcurrentHashMap::new
     *         ));
     * }</pre>
     *
     * <p><b>Null keys:</b> the classifier must not map an element to a {@code null} key. Like
     * {@link java.util.stream.Collectors#groupingBy(Function) the JDK}, this collector rejects a
     * {@code null} key with a {@link NullPointerException} ("element cannot be mapped to a null key"),
     * as all the grouping collectors of this class ({@code groupingBy}, {@code groupingByConcurrent}, {@code countingBy},
     * {@code countingToIntBy}) do; {@code toMap}, {@code toMultimap} and
     * {@link com.landawn.abacus.util.stream.Stream#groupTo(com.landawn.abacus.util.Throwables.Function) Stream.groupTo}
     * accept a {@code null} key (when the map permits one).
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code keyMapper} maps an element to a {@code null} key or if {@code mapFactory} returns {@code null}.</p>
     *
     * <p><b>Null group results:</b> unlike {@link #groupingBy(Function, Collector, Supplier)}, which keeps a group whose
     * downstream result is {@code null}, this collector cannot store one: the JDK's {@code ConcurrentMap} implementations
     * hold no {@code null} values, so the reduction fails with a {@link NullPointerException} when the downstream finisher
     * returns {@code null} for a group, or when the supplier or the combiner of an {@code IDENTITY_FINISH} downstream returns
     * {@code null} ("downstream supplier returned null", "downstream combiner returned null").</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys
     * @param <A> the intermediate accumulation type of the downstream collector
     * @param <D> the result type of the downstream reduction
     * @param <M> the type of the resulting concurrent map
     * @param keyMapper a classifier function mapping input elements to keys
     * @param downstream a collector implementing the downstream reduction
     * @param mapFactory a supplier providing a new empty concurrent map into which the results will be inserted
     * @return a concurrent {@code Collector} implementing the cascaded group-by operation
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code downstream}, {@code mapFactory} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     * @see java.util.stream.Collectors#groupingByConcurrent(Function, Supplier, Collector)
     */
    public static <T, K, A, D, M extends ConcurrentMap<K, D>> Collector<T, ?, M> groupingByConcurrent(final Function<? super T, ? extends K> keyMapper,
            final Collector<? super T, A, D> downstream, final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(downstream, cs.downstream);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final Supplier<A> downstreamSupplier = downstream.supplier();
        final BiConsumer<A, ? super T> downstreamAccumulator = downstream.accumulator();
        final BinaryOperator<A> downstreamCombiner = downstream.combiner();
        checkDownstreamComponents(downstreamSupplier, downstreamAccumulator, downstreamCombiner);
        final Set<Characteristics> downstreamCharacteristics = characteristicsOrEmpty(downstream);
        final boolean isConcurrent = downstreamCharacteristics.contains(Characteristics.CONCURRENT);

        if (downstreamCharacteristics.contains(Characteristics.IDENTITY_FINISH)) {
            @SuppressWarnings("unchecked")
            final Supplier<ConcurrentMap<K, A>> mangledFactory = () -> (ConcurrentMap<K, A>) N.requireNonNull(mapFactory.get(), "mapFactory returned null");
            final BiConsumer<ConcurrentMap<K, A>, T> accumulator;
            // deep review 2026-11-27 G08: one mapping function for every element, as in the non-identity path below, instead
            // of a capturing lambda allocated per accumulated element.
            final Function<K, A> newContainer = k -> Objects.requireNonNull(downstreamSupplier.get(), "downstream supplier returned null");

            if (isConcurrent) {
                accumulator = (m, t) -> {
                    final K key = N.requireNonNull(keyMapper.apply(t), "element cannot be mapped to a null key");
                    final A resultContainer = m.computeIfAbsent(key, newContainer);
                    downstreamAccumulator.accept(resultContainer, t);
                };
            } else {
                accumulator = (m, t) -> {
                    final K key = N.requireNonNull(keyMapper.apply(t), "element cannot be mapped to a null key");
                    final A resultContainer = m.computeIfAbsent(key, newContainer);

                    synchronized (resultContainer) {
                        downstreamAccumulator.accept(resultContainer, t);
                    }
                };
            }

            // deep review 2026-12-04 G09: ConcurrentMap.merge removes the key when the remapping function returns null, which
            // silently dropped a group whose combined container was null. The map cannot hold that group's result, so fail as
            // for a null container from the downstream supplier (the non-IDENTITY_FINISH path below keeps such a container).
            final BiFunction<A, A, A> nonNullCombiner = (a, b) -> Objects.requireNonNull(downstreamCombiner.apply(a, b), "downstream combiner returned null");

            final BinaryOperator<ConcurrentMap<K, A>> combiner = (m1, m2) -> {
                for (final Map.Entry<K, A> e : m2.entrySet()) {
                    m1.merge(e.getKey(), e.getValue(), nonNullCombiner);
                }

                return m1;
            };

            @SuppressWarnings("unchecked")
            final Collector<T, ?, M> result = (Collector<T, ?, M>) create(mangledFactory, accumulator, combiner, CH_CONCURRENT_ID);
            return result;
        }

        final Function<A, D> downstreamFinisher = downstreamFinisher(downstream, downstreamCharacteristics);
        @SuppressWarnings("unchecked")
        final Supplier<ConcurrentMap<K, ValueBox<A>>> mangledFactory = () -> (ConcurrentMap<K, ValueBox<A>>) N.requireNonNull(mapFactory.get(),
                "mapFactory returned null");
        final BiConsumer<ConcurrentMap<K, ValueBox<A>>, T> accumulator;

        // Wrap each group's accumulator in a non-null ValueBox so ConcurrentMap.computeIfAbsent and per-key synchronization
        // work even when downstreamSupplier.get() or downstreamCombiner.apply(...) returns null.
        // One mapping function for every element instead of a capturing lambda allocated per element (review 2026-11-27).
        final Function<K, ValueBox<A>> newBox = k -> new ValueBox<>(downstreamSupplier.get());

        if (isConcurrent) {
            accumulator = (m, t) -> {
                final K key = N.requireNonNull(keyMapper.apply(t), "element cannot be mapped to a null key");
                final ValueBox<A> box = m.computeIfAbsent(key, newBox);
                downstreamAccumulator.accept(box.value, t);
            };
        } else {
            accumulator = (m, t) -> {
                final K key = N.requireNonNull(keyMapper.apply(t), "element cannot be mapped to a null key");
                final ValueBox<A> box = m.computeIfAbsent(key, newBox);

                synchronized (box) {
                    downstreamAccumulator.accept(box.value, t);
                }
            };
        }

        final BinaryOperator<ValueBox<A>> boxCombiner = (b1, b2) -> {
            b1.value = downstreamCombiner.apply(b1.value, b2.value);
            return b1;
        };

        final BinaryOperator<ConcurrentMap<K, ValueBox<A>>> combiner = (m1, m2) -> {
            for (final Map.Entry<K, ValueBox<A>> e : m2.entrySet()) {
                m1.merge(e.getKey(), e.getValue(), boxCombiner);
            }

            return m1;
        };

        @SuppressWarnings("unchecked")
        final Function<ConcurrentMap<K, ValueBox<A>>, M> finisher = intermediate -> {
            replaceAll((Map<K, Object>) (Map<?, ?>) intermediate, (k, v) -> downstreamFinisher.apply(((ValueBox<A>) v).value));
            return (M) intermediate;
        };

        return create(mangledFactory, accumulator, combiner, finisher, CH_CONCURRENT_NOID);
    }

    /**
     * Returns a {@code Collector} that partitions the input elements according to a predicate,
     * collecting the elements in each partition into a {@code List}.
     *
     * <p>This collector applies the predicate to each input element to determine whether it
     * belongs to the {@code true} or {@code false} partition. The returned map always contains
     * exactly two entries: one for {@code true} and one for {@code false}, each containing a
     * list of elements (which may be empty).</p>
     *
     * <p>The lists preserve stream encounter order. Consequently, the returned collector
     * does not have the {@link Characteristics#UNORDERED UNORDERED} characteristic.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Partition numbers into even and odd
     * Map<Boolean, List<Integer>> evenOddPartition =
     *     Stream.of(1, 2, 3, 4, 5, 6)
     *         .collect(Collectors.partitioningBy(n -> n % 2 == 0));
     * // returns {false=[1, 3, 5], true=[2, 4, 6]}
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param predicate a predicate used for classifying input elements
     * @return a {@code Collector} implementing the partitioning operation
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public static <T> Collector<T, ?, Map<Boolean, List<T>>> partitioningBy(final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        final Collector<? super T, ?, List<T>> downstream = toList();

        return partitioningBy(predicate, downstream);
    }

    /**
     * Returns a {@code Collector} that partitions the input elements according to a predicate,
     * and then performs a reduction operation on the values in each partition using the
     * specified downstream collector.
     *
     * <p>This collector applies the predicate to each input element to determine whether it
     * belongs to the {@code true} or {@code false} partition, then applies the downstream
     * collector to all elements in each partition. The returned map always contains exactly
     * two entries: one for {@code true} and one for {@code false}.</p>
     *
     * <p>The returned collector is unordered only when the downstream collector is unordered;
     * otherwise it preserves the downstream collector's encounter-order requirements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Partition strings by length and count each partition
     * Map<Boolean, Long> lengthPartitionCount =
     *     Stream.of("a", "bb", "ccc", "dd", "e")
     *         .collect(Collectors.partitioningBy(
     *             s -> s.length() > 1,
     *             Collectors.counting()
     *         ));
     * // returns {false=2, true=3}
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <A> the intermediate accumulation type of the downstream collector
     * @param <D> the result type of the downstream reduction
     * @param predicate a predicate used for classifying input elements
     * @param downstream a collector implementing the downstream reduction
     * @return a {@code Collector} implementing the cascaded partitioning operation
     * @throws IllegalArgumentException if {@code predicate} or {@code downstream} is {@code null}, or if the supplier, accumulator or combiner of {@code downstream} is {@code null}.
     */
    public static <T, A, D> Collector<T, ?, Map<Boolean, D>> partitioningBy(final Predicate<? super T> predicate, final Collector<? super T, A, D> downstream)
            throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);
        N.checkArgNotNull(downstream, cs.downstream);

        final Set<Characteristics> downstreamCharacteristics = characteristicsOrEmpty(downstream);
        final Supplier<A> downstreamSupplier = downstream.supplier();
        final BiConsumer<A, ? super T> downstreamAccumulator = downstream.accumulator();
        final BinaryOperator<A> op = downstream.combiner();
        checkDownstreamComponents(downstreamSupplier, downstreamAccumulator, op);
        final Function<A, D> downstreamFinisher = downstreamFinisher(downstream, downstreamCharacteristics);

        final Supplier<Pair<A, A>> supplier = () -> Pair.of(downstreamSupplier.get(), downstreamSupplier.get());

        final BiConsumer<Pair<A, A>, T> accumulator = (a, t) -> downstreamAccumulator.accept(predicate.test(t) ? a.left() : a.right(), t);

        final BinaryOperator<Pair<A, A>> combiner = (a, b) -> {
            a.setLeft(op.apply(a.left(), b.left()));
            a.setRight(op.apply(a.right(), b.right()));
            return a;
        };

        final Function<Pair<A, A>, Map<Boolean, D>> finisher = a -> {
            final Map<Boolean, D> result = N.newHashMap(2);
            result.put(Boolean.TRUE, downstreamFinisher.apply(a.left()));
            result.put(Boolean.FALSE, downstreamFinisher.apply(a.right()));
            return result;
        };

        final Characteristics[] characteristics = downstreamCharacteristics.contains(Characteristics.UNORDERED) ? CH_UNORDERED_NOID : CH_NOID;
        return create(supplier, accumulator, combiner, finisher, characteristics);
    }

    /**
     * Returns a {@code Collector} that counts the number of input elements grouped by a
     * classifier function, storing the counts as {@code Long} values.
     *
     * <p>This collector applies the classifier function to each input element to determine
     * its group key, then counts the number of elements for each key. The returned map
     * contains the count for each distinct key.</p>
     *
     * <p>The returned collector is not concurrent and produces an unordered map.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Count strings by their first letter
     * Map<Character, Long> letterCounts =
     *     Stream.of("apple", "apricot", "banana", "cherry", "apple")
     *         .collect(Collectors.countingBy(s -> s.charAt(0)));
     * // returns {a=3, b=1, c=1}
     * }</pre>
     *
     * <p><b>Null keys:</b> the classifier must not map an element to a {@code null} key. Like
     * {@link java.util.stream.Collectors#groupingBy(Function) the JDK}, this collector rejects a
     * {@code null} key with a {@link NullPointerException} ("element cannot be mapped to a null key"),
     * as all the grouping collectors of this class ({@code groupingBy}, {@code groupingByConcurrent}, {@code countingBy},
     * {@code countingToIntBy}) do; {@code toMap}, {@code toMultimap} and
     * {@link com.landawn.abacus.util.stream.Stream#groupTo(com.landawn.abacus.util.Throwables.Function) Stream.groupTo}
     * accept a {@code null} key (when the map permits one).
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code keyMapper} maps an element to a {@code null} key.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys
     * @param keyMapper a classifier function mapping input elements to keys
     * @return a {@code Collector} implementing the counting operation
     * @throws IllegalArgumentException if {@code keyMapper} is {@code null}.
     */
    public static <T, K> Collector<T, ?, Map<K, Long>> countingBy(final Function<? super T, ? extends K> keyMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);

        return countingBy(keyMapper, Suppliers.ofMap());
    }

    /**
     * Returns a {@code Collector} that counts the number of input elements grouped by a
     * classifier function, storing the counts as {@code Long} values in a map created by
     * the provided factory.
     *
     * <p>This collector applies the classifier function to each input element to determine
     * its group key, then counts the number of elements for each key. The map instance is
     * created by the provided factory function.</p>
     *
     * <p>The returned collector is not concurrent. The iteration order of the result is
     * determined by the map created by {@code mapFactory}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Count strings by length into a TreeMap
     * TreeMap<Integer, Long> lengthCounts =
     *     Stream.of("a", "bb", "ccc", "dd", "e")
     *         .collect(Collectors.countingBy(
     *             String::length,
     *             TreeMap::new
     *         ));
     * // returns {1=2, 2=2, 3=1}
     * }</pre>
     *
     * <p><b>Null keys:</b> the classifier must not map an element to a {@code null} key. Like
     * {@link java.util.stream.Collectors#groupingBy(Function) the JDK}, this collector rejects a
     * {@code null} key with a {@link NullPointerException} ("element cannot be mapped to a null key"),
     * as all the grouping collectors of this class ({@code groupingBy}, {@code groupingByConcurrent}, {@code countingBy},
     * {@code countingToIntBy}) do; {@code toMap}, {@code toMultimap} and
     * {@link com.landawn.abacus.util.stream.Stream#groupTo(com.landawn.abacus.util.Throwables.Function) Stream.groupTo}
     * accept a {@code null} key (when the map permits one).
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code keyMapper} maps an element to a {@code null} key or if {@code mapFactory} returns {@code null}.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys
     * @param <M> the type of the resulting map
     * @param keyMapper a classifier function mapping input elements to keys
     * @param mapFactory a supplier providing a new empty map into which the results will be inserted
     * @return a {@code Collector} implementing the counting operation
     * @throws IllegalArgumentException if {@code keyMapper} or {@code mapFactory} is {@code null}.
     */
    public static <T, K, M extends Map<K, Long>> Collector<T, ?, M> countingBy(final Function<? super T, ? extends K> keyMapper,
            final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final Collector<? super T, ?, Long> downstream = counting();

        return groupingBy(keyMapper, downstream, mapFactory);
    }

    /**
     * Returns a {@code Collector} that counts the number of input elements grouped by a
     * classifier function, storing the counts as {@code Integer} values.
     *
     * <p>This collector is similar to {@link #countingBy(Function)}, but returns counts
     * as {@code Integer} values instead of {@code Long}. This is useful when you know
     * the counts will not exceed {@code Integer.MAX_VALUE}.</p>
     *
     * <p>The returned collector is not concurrent and produces an unordered map.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Count words by length (as integers)
     * Map<Integer, Integer> wordLengthCounts =
     *     Stream.of("hello", "world", "java", "code")
     *         .collect(Collectors.countingToIntBy(String::length));
     * // returns {4=2, 5=2}
     * }</pre>
     *
     * <p><b>Null keys:</b> the classifier must not map an element to a {@code null} key. Like
     * {@link java.util.stream.Collectors#groupingBy(Function) the JDK}, this collector rejects a
     * {@code null} key with a {@link NullPointerException} ("element cannot be mapped to a null key"),
     * as all the grouping collectors of this class ({@code groupingBy}, {@code groupingByConcurrent}, {@code countingBy},
     * {@code countingToIntBy}) do; {@code toMap}, {@code toMultimap} and
     * {@link com.landawn.abacus.util.stream.Stream#groupTo(com.landawn.abacus.util.Throwables.Function) Stream.groupTo}
     * accept a {@code null} key (when the map permits one).
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code keyMapper} maps an element to a {@code null} key.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys
     * @param keyMapper a classifier function mapping input elements to keys
     * @return a {@code Collector} implementing the counting operation with integer results
     * @throws IllegalArgumentException if {@code keyMapper} is {@code null}.
     */
    public static <T, K> Collector<T, ?, Map<K, Integer>> countingToIntBy(final Function<? super T, ? extends K> keyMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);

        return countingToIntBy(keyMapper, Suppliers.ofMap());
    }

    /**
     * Returns a {@code Collector} that counts the number of input elements grouped by a
     * classifier function, storing the counts as {@code Integer} values in a map created by
     * the provided factory.
     *
     * <p>This collector is similar to {@link #countingBy(Function, Supplier)}, but returns
     * counts as {@code Integer} values instead of {@code Long}. The map instance is created
     * by the provided factory function.</p>
     *
     * <p>The returned collector is not concurrent. The iteration order of the result is
     * determined by the map created by {@code mapFactory}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Count items by category into a LinkedHashMap (as integers)
     * LinkedHashMap<String, Integer> categoryCounts =
     *     items.stream()
     *         .collect(Collectors.countingToIntBy(
     *             Item::getCategory,
     *             LinkedHashMap::new
     *         ));
     * }</pre>
     *
     * <p><b>Null keys:</b> the classifier must not map an element to a {@code null} key. Like
     * {@link java.util.stream.Collectors#groupingBy(Function) the JDK}, this collector rejects a
     * {@code null} key with a {@link NullPointerException} ("element cannot be mapped to a null key"),
     * as all the grouping collectors of this class ({@code groupingBy}, {@code groupingByConcurrent}, {@code countingBy},
     * {@code countingToIntBy}) do; {@code toMap}, {@code toMultimap} and
     * {@link com.landawn.abacus.util.stream.Stream#groupTo(com.landawn.abacus.util.Throwables.Function) Stream.groupTo}
     * accept a {@code null} key (when the map permits one).
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code keyMapper} maps an element to a {@code null} key or if {@code mapFactory} returns {@code null}.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys
     * @param <M> the type of the resulting map
     * @param keyMapper a classifier function mapping input elements to keys
     * @param mapFactory a supplier providing a new empty map into which the results will be inserted
     * @return a {@code Collector} implementing the counting operation with integer results
     * @throws IllegalArgumentException if {@code keyMapper} or {@code mapFactory} is {@code null}.
     */
    public static <T, K, M extends Map<K, Integer>> Collector<T, ?, M> countingToIntBy(final Function<? super T, ? extends K> keyMapper,
            final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final Collector<? super T, ?, Integer> downstream = countingToInt();

        return groupingBy(keyMapper, downstream, mapFactory);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Map.Entry} elements into a {@code Map}.
     *
     * <p>This collector extracts keys and values from {@code Map.Entry} objects and
     * accumulates them into a new map. If duplicate keys are encountered, an
     * {@code IllegalStateException} is thrown.</p>
     *
     * <p><b>Null Handling:</b> Both {@code null} keys and {@code null} values are supported if the
     * underlying map implementation allows them.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert a list of entries to a map
     * Map<String, Integer> map = entryList.stream()
     *     .collect(Collectors.toMap());
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link IllegalStateException} if duplicate keys are encountered.</p>
     *
     * @param <K> the type of keys
     * @param <V> the type of values
     * @return a {@code Collector} which collects {@code Map.Entry} elements into a {@code Map}
     * @see #toMap(BinaryOperator)
     * @see #toMap(Supplier)
     * @see #toMap(Function, Function)
     */
    public static <K, V> Collector<Map.Entry<K, V>, ?, Map<K, V>> toMap() {
        final Function<Map.Entry<K, V>, ? extends K> keyMapper = Fn.key();
        final Function<Map.Entry<K, V>, ? extends V> valueMapper = Fn.value();

        return toMap(keyMapper, valueMapper);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Map.Entry} elements into a {@code Map},
     * using the provided merge function to resolve collisions between values associated with
     * the same key.
     *
     * <p>This collector extracts keys and values from {@code Map.Entry} objects and
     * accumulates them into a new map. When duplicate keys are encountered, the merge
     * function is used to combine the values.</p>
     *
     * <p><b>Null Handling:</b> Both {@code null} keys and {@code null} values are supported if the
     * underlying map implementation allows them. The merge function must handle {@code null} values
     * if they may be present; a {@code null} result from the merge function removes the key.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge entries, keeping the maximum value for duplicate keys
     * Map<String, Integer> maxValues = entries.stream()
     *     .collect(Collectors.toMap(Integer::max));
     * }</pre>
     *
     * @param <K> the type of keys
     * @param <V> the type of values
     * @param mergeFunction a merge function used to resolve collisions between values associated with the same key
     * @return a {@code Collector} which collects {@code Map.Entry} elements into a {@code Map}
     * @throws IllegalArgumentException if {@code mergeFunction} is {@code null}.
     * @see #toMap()
     * @see #toMap(BinaryOperator, Supplier)
     * @see #toMap(Function, Function, BinaryOperator)
     */
    public static <K, V> Collector<Map.Entry<K, V>, ?, Map<K, V>> toMap(final BinaryOperator<V> mergeFunction) throws IllegalArgumentException {
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        final Function<Map.Entry<K, V>, ? extends K> keyMapper = Fn.key();
        final Function<Map.Entry<K, V>, ? extends V> valueMapper = Fn.value();

        return toMap(keyMapper, valueMapper, mergeFunction);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Map.Entry} elements into a {@code Map}
     * created by the provided factory.
     *
     * <p>This collector extracts keys and values from {@code Map.Entry} objects and
     * accumulates them into a map instance created by the provided factory function.
     * If duplicate keys are encountered, an {@code IllegalStateException} is thrown.</p>
     *
     * <p>The iteration order of the returned map is determined by the map created by {@code mapFactory}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert entries to a TreeMap
     * TreeMap<String, Integer> sortedMap = entries.stream()
     *     .collect(Collectors.toMap(Suppliers.ofTreeMap()));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link IllegalStateException} if duplicate keys are encountered,
     * and {@link NullPointerException} if {@code mapFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <K> the type of keys
     * @param <V> the type of values
     * @param <M> the type of the resulting map
     * @param mapFactory a supplier providing a new empty map into which the results will be inserted
     * @return a {@code Collector} which collects {@code Map.Entry} elements into a {@code Map}
     * @throws IllegalArgumentException if {@code mapFactory} is {@code null}.
     * @see #toMap()
     * @see #toMap(BinaryOperator, Supplier)
     * @see #toMap(Function, Function, Supplier)
     */
    public static <K, V, M extends Map<K, V>> Collector<Map.Entry<K, V>, ?, M> toMap(final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final Function<Map.Entry<K, V>, ? extends K> keyMapper = Fn.key();
        final Function<Map.Entry<K, V>, ? extends V> valueMapper = Fn.value();

        return toMap(keyMapper, valueMapper, mapFactory);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Map.Entry} elements into a {@code Map}
     * created by the provided factory, using the provided merge function to resolve collisions
     * between values associated with the same key.
     *
     * <p>This collector extracts keys and values from {@code Map.Entry} objects and
     * accumulates them into a map instance created by the provided factory function.
     * When duplicate keys are encountered, the merge function is used to combine the values.</p>
     *
     * <p>The iteration order of the returned map is determined by the map created by {@code mapFactory}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge entries into a LinkedHashMap, summing values for duplicate keys
     * LinkedHashMap<String, Integer> summedMap = entries.stream()
     *     .collect(Collectors.toMap(Integer::sum, () -> new LinkedHashMap<String, Integer>()));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code mapFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <K> the type of keys
     * @param <V> the type of values
     * @param <M> the type of the resulting map
     * @param mergeFunction a merge function used to resolve collisions between values associated with the same key
     * @param mapFactory a supplier providing a new empty map into which the results will be inserted
     * @return a {@code Collector} which collects {@code Map.Entry} elements into a {@code Map}
     * @throws IllegalArgumentException if {@code mergeFunction} or {@code mapFactory} is {@code null}.
     * @see #toMap(BinaryOperator)
     * @see #toMap(Supplier)
     * @see #toMap(Function, Function, BinaryOperator, Supplier)
     */
    public static <K, V, M extends Map<K, V>> Collector<Map.Entry<K, V>, ?, M> toMap(final BinaryOperator<V> mergeFunction,
            final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final Function<Map.Entry<K, V>, ? extends K> keyMapper = Fn.key();
        final Function<Map.Entry<K, V>, ? extends V> valueMapper = Fn.value();

        return toMap(keyMapper, valueMapper, mergeFunction, mapFactory);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code Map} whose keys
     * and values are the result of applying the provided mapping functions to the input elements.
     *
     * <p>If the mapped keys contain duplicates, an {@code IllegalStateException} is thrown
     * when the collection operation is performed. To handle duplicate keys, use
     * {@link #toMap(Function, Function, BinaryOperator)} instead.</p>
     *
     * <p><b>Null Handling:</b> Both {@code null} keys and {@code null} values are supported if the
     * underlying map implementation allows them. The key and value mapper functions must
     * handle {@code null} input elements appropriately.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a map from student ID to student name
     * Map<Integer, String> studentMap = students.stream()
     *     .collect(Collectors.toMap(Student::getId, Student::getName));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link IllegalStateException} if duplicate keys are encountered.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys
     * @param <V> the type of values
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @return a {@code Collector} which collects elements into a {@code Map}
     * @throws IllegalArgumentException if {@code keyMapper} or {@code valueMapper} is {@code null}.
     * @see #toMap(Function, Function, BinaryOperator)
     * @see #toMap(Function, Function, Supplier)
     * @see #toMap(Function, Function, BinaryOperator, Supplier)
     */
    public static <T, K, V> Collector<T, ?, Map<K, V>> toMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);

        final BinaryOperator<V> mergeFunction = Fn.throwingMerger();

        return toMap(keyMapper, valueMapper, mergeFunction);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code Map} whose keys
     * and values are the result of applying the provided mapping functions to the input elements.
     *
     * <p>This collector uses the provided merge function to handle collisions between values
     * associated with the same key. The merge function is used to combine the existing value
     * with the new value when duplicate keys are encountered.</p>
     *
     * <p>The returned map is a general-purpose {@code Map} implementation. The map is created
     * using the default map factory which typically returns a {@code HashMap}.</p>
     *
     * <p><b>Null Handling:</b> Both {@code null} keys and {@code null} values are supported if the
     * underlying map implementation allows them. The key and value mapper functions as well
     * as the merge function must handle {@code null} values if they may be present; a {@code null} result from the
     * merge function removes the key.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum values for duplicate keys
     * Map<String, Integer> result = Stream.of("apple", "banana", "apple")
     *     .collect(Collectors.toMap(
     *         Function.identity(),
     *         String::length,
     *         Integer::sum));
     * // returns a map with apple=10 and banana=6 (HashMap: iteration order is unspecified)
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mergeFunction a merge function, used to resolve collisions between
     *                      values associated with the same key. A {@code null} result removes the key, as
     *                      {@link Map#merge(Object, Object, BiFunction)} does
     * @return a {@code Collector} which collects elements into a {@code Map}
     *         whose keys and values are the result of applying mapping functions to
     *         the input elements
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, or {@code mergeFunction}
     *         is {@code null}.
     * @see #toMap(Function, Function)
     * @see #toMap(Function, Function, Supplier)
     * @see #toMap(Function, Function, BinaryOperator, Supplier)
     */
    public static <T, K, V> Collector<T, ?, Map<K, V>> toMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper, final BinaryOperator<V> mergeFunction) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        final Supplier<Map<K, V>> mapFactory = Suppliers.ofMap();

        return toMap(keyMapper, valueMapper, mergeFunction, mapFactory);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code Map} whose keys
     * and values are the result of applying the provided mapping functions to the input elements.
     *
     * <p>If the mapped keys contain duplicates, an {@code IllegalStateException} is thrown
     * when the collection operation is performed.</p>
     *
     * <p>The Map is created by the provided supplier function. This allows you to specify
     * the exact type of Map to be created (e.g., {@code HashMap}, {@code TreeMap}, etc.).</p>
     *
     * <p><b>Null Handling:</b> Null keys and values are supported if the map implementation
     * created by the factory allows them.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect to a TreeMap
     * TreeMap<String, Integer> result = Stream.of("apple", "banana", "cherry")
     *     .collect(Collectors.toMap(
     *         Function.identity(),
     *         String::length,
     *         Suppliers.ofTreeMap()));
     * // returns {apple=5, banana=6, cherry=6} (sorted by key)
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link IllegalStateException} if duplicate keys are encountered,
     * and {@link NullPointerException} if {@code mapFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <M> the type of the resulting {@code Map}
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mapFactory a supplier providing a new empty {@code Map}
     *                   into which the results will be inserted
     * @return a {@code Collector} which collects elements into a {@code Map}
     *         whose keys and values are the result of applying mapping functions to
     *         the input elements
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, or {@code mapFactory} is
     *         {@code null}.
     * @see #toMap(Function, Function)
     * @see #toMap(Function, Function, BinaryOperator, Supplier)
     */
    public static <T, K, V, M extends Map<K, V>> Collector<T, ?, M> toMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper, final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final BinaryOperator<V> mergeFunction = Fn.throwingMerger();

        return toMap(keyMapper, valueMapper, mergeFunction, mapFactory);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code Map} whose keys
     * and values are the result of applying the provided mapping functions to the input elements.
     *
     * <p>This is the most general form of map collector, allowing you to specify the key mapper,
     * value mapper, merge function for handling duplicate keys, and the map factory for creating
     * the result map.</p>
     *
     * <p>The merge function is used to resolve collisions between values associated with the same key.
     * The map is created by the provided supplier function.</p>
     *
     * <p><b>Null Handling:</b> Null keys and values are supported if the map implementation
     * created by the factory allows them. The key mapper, value mapper, and merge function must
     * handle {@code null} values appropriately if they may be present.</p>
     *
     * <p><b>Parallel Stream Support:</b> This collector supports parallel streams. It does not advertise
     * {@code UNORDERED} because merge functions can be order-sensitive, so a parallel stream that combines
     * partial results in encounter order (a JDK stream, or an array-backed parallel stream of this library using
     * {@link BaseStream.SplitStrategy#ARRAY}) passes colliding values to {@code mergeFunction} in encounter order.
     * With the default {@link BaseStream.SplitStrategy#ITERATOR}, or with an iterator-backed parallel stream, each
     * partial map covers an interleaved subset of the elements, so an order-sensitive merge function (and the
     * insertion order of an ordered map such as {@code LinkedHashMap}) no longer follows encounter order.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect to a LinkedHashMap, concatenating values for duplicate keys
     * LinkedHashMap<String, String> result = Stream.of("a:1", "b:2", "a:3")
     *     .collect(Collectors.toMap(
     *         s -> s.split(":")[0],
     *         s -> s.split(":")[1],
     *         (v1, v2) -> v1 + "," + v2,
     *         () -> new LinkedHashMap<String, String>()));
     * // returns {a=1,3, b=2} (maintains insertion order)
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code mapFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <M> the type of the resulting {@code Map}
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mergeFunction a merge function, used to resolve collisions between
     *                      values associated with the same key. A {@code null} result removes the key, as
     *                      {@link Map#merge(Object, Object, BiFunction)} does
     * @param mapFactory a supplier providing a new empty {@code Map}
     *                   into which the results will be inserted
     * @return a {@code Collector} which collects elements into a {@code Map}
     *         whose keys and values are the result of applying mapping functions to
     *         the input elements
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction}, or
     *         {@code mapFactory} is {@code null}.
     * @see #toMap(Function, Function)
     * @see #toMap(Function, Function, BinaryOperator)
     * @see #toMap(Function, Function, Supplier)
     * @see #toLinkedHashMap(Function, Function, BinaryOperator)
     * @see #toConcurrentMap(Function, Function, BinaryOperator, Supplier)
     */
    public static <T, K, V, M extends Map<K, V>> Collector<T, ?, M> toMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        // Use the null-safe merge() helper rather than Map.merge(...). Map.merge throws NPE on
        // a null value, but the Javadoc on this collector explicitly says null values are
        // supported when the underlying map permits them.
        final BiConsumer<M, T> accumulator = (map, element) -> merge(map, keyMapper.apply(element), valueMapper.apply(element), mergeFunction);

        final BinaryOperator<M> combiner = mapMerger(mergeFunction);

        return create(nonNullFactory(mapFactory, "mapFactory returned null"), accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Map.Entry} elements into an {@code ImmutableMap}.
     *
     * <p>This collector is designed to work with streams of {@code Map.Entry} objects,
     * using the entry's key and value directly. If duplicate keys are encountered,
     * an {@code IllegalStateException} is thrown.</p>
     *
     * <p>The resulting map is immutable and cannot be modified after creation.
     * Any attempt to modify the returned map will result in an {@code UnsupportedOperationException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert a map to an immutable map
     * ImmutableMap<String, Integer> result = originalMap.entrySet().stream()
     *     .filter(e -> e.getValue() > 0)
     *     .collect(Collectors.toImmutableMap());
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link IllegalStateException} if duplicate keys are encountered.</p>
     *
     * @param <K> the type of map keys
     * @param <V> the type of map values
     * @return a {@code Collector} which collects {@code Map.Entry} elements into an {@code ImmutableMap}
     * @see #toImmutableMap(BinaryOperator)
     * @see #toImmutableMap(Function, Function)
     * @see #toMap()
     */
    public static <K, V> Collector<Map.Entry<K, V>, ?, ImmutableMap<K, V>> toImmutableMap() {
        final Collector<Map.Entry<K, V>, ?, Map<K, V>> downstream = toMap();
        @SuppressWarnings("rawtypes")
        final Function<Map<K, V>, ImmutableMap<K, V>> finisher = (Function) ImmutableMap_Finisher;

        return collectingAndThen(downstream, finisher);
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Map.Entry} elements into an {@code ImmutableMap}
     * with a merge function to handle duplicate keys.
     *
     * <p>This collector is designed to work with streams of {@code Map.Entry} objects.
     * When duplicate keys are encountered, the provided merge function is used to combine
     * the values.</p>
     *
     * <p>The resulting map is immutable and cannot be modified after creation.
     * Any attempt to modify the returned map will result in an {@code UnsupportedOperationException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge entries with duplicate keys by summing values
     * ImmutableMap<String, Integer> result = entries.stream()
     *     .collect(Collectors.toImmutableMap(Integer::sum));
     * }</pre>
     *
     * @param <K> the type of map keys
     * @param <V> the type of map values
     * @param mergeFunction a merge function, used to resolve collisions between
     *                      values associated with the same key. A {@code null} result removes the key, as
     *                      {@link Map#merge(Object, Object, BiFunction)} does
     * @return a {@code Collector} which collects {@code Map.Entry} elements into an {@code ImmutableMap}
     * @throws IllegalArgumentException if {@code mergeFunction} is {@code null}.
     * @see #toImmutableMap()
     * @see #toImmutableMap(Function, Function, BinaryOperator)
     * @see #toMap(BinaryOperator)
     */
    public static <K, V> Collector<Map.Entry<K, V>, ?, ImmutableMap<K, V>> toImmutableMap(final BinaryOperator<V> mergeFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        final Collector<Map.Entry<K, V>, ?, Map<K, V>> downstream = toMap(mergeFunction);
        @SuppressWarnings("rawtypes")
        final Function<Map<K, V>, ImmutableMap<K, V>> finisher = (Function) ImmutableMap_Finisher;

        return collectingAndThen(downstream, finisher);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into an {@code ImmutableMap}
     * whose keys and values are the result of applying the provided mapping functions.
     *
     * <p>If duplicate keys are encountered, an {@code IllegalStateException} is thrown.
     * The resulting map is immutable and cannot be modified after creation.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create an immutable map from a list of strings
     * ImmutableMap<String, Integer> result = Stream.of("apple", "banana", "cherry")
     *     .collect(Collectors.toImmutableMap(
     *         Function.identity(),
     *         String::length));
     * // returns a map with apple=5, banana=6 and cherry=6 (backed by a HashMap: iteration order is unspecified)
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link IllegalStateException} if duplicate keys are encountered.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @return a {@code Collector} which collects elements into an {@code ImmutableMap}
     * @throws IllegalArgumentException if {@code keyMapper} or {@code valueMapper} is {@code null}.
     * @see #toImmutableMap(Function, Function, BinaryOperator)
     * @see #toImmutableMap()
     * @see #toMap(Function, Function)
     */
    public static <T, K, V> Collector<T, ?, ImmutableMap<K, V>> toImmutableMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);

        final Collector<T, ?, Map<K, V>> downstream = toMap(keyMapper, valueMapper);
        @SuppressWarnings("rawtypes")
        final Function<Map<K, V>, ImmutableMap<K, V>> finisher = (Function) ImmutableMap_Finisher;

        return collectingAndThen(downstream, finisher);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into an {@code ImmutableMap}
     * whose keys and values are the result of applying the provided mapping functions,
     * with a merge function to handle duplicate keys.
     *
     * <p>When duplicate keys are encountered, the provided merge function is used to
     * combine the values. The resulting map is immutable and cannot be modified after creation.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create an immutable map, concatenating values for duplicate keys
     * ImmutableMap<String, String> result = Stream.of("a:1", "b:2", "a:3")
     *     .collect(Collectors.toImmutableMap(
     *         s -> s.split(":")[0],
     *         s -> s.split(":")[1],
     *         (v1, v2) -> v1 + "," + v2));
     * // returns {a=1,3, b=2}
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mergeFunction a merge function, used to resolve collisions between
     *                      values associated with the same key. A {@code null} result removes the key, as
     *                      {@link Map#merge(Object, Object, BiFunction)} does
     * @return a {@code Collector} which collects elements into an {@code ImmutableMap}
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, or {@code mergeFunction}
     *         is {@code null}.
     * @see #toImmutableMap(Function, Function)
     * @see #toImmutableMap(BinaryOperator)
     * @see #toMap(Function, Function, BinaryOperator)
     */
    public static <T, K, V> Collector<T, ?, ImmutableMap<K, V>> toImmutableMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper, final BinaryOperator<V> mergeFunction) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        final Collector<T, ?, Map<K, V>> downstream = toMap(keyMapper, valueMapper, mergeFunction);
        @SuppressWarnings("rawtypes")
        final Function<Map<K, V>, ImmutableMap<K, V>> finisher = (Function) ImmutableMap_Finisher;

        return collectingAndThen(downstream, finisher);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into an unmodifiable {@code Map}
     * whose keys and values are the result of applying the provided mapping functions.
     *
     * <p>This method delegates to the standard Java {@code Collectors.toUnmodifiableMap} method.
     * If duplicate keys are encountered, an {@code IllegalStateException} is thrown.
     * The returned map does not permit {@code null} keys or values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create an unmodifiable map
     * Map<String, Integer> result = Stream.of("apple", "banana", "cherry")
     *     .collect(Collectors.toUnmodifiableMap(
     *         Function.identity(),
     *         String::length));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link IllegalStateException} if duplicate keys are encountered,
     * and {@link NullPointerException} if a mapped key or value is {@code null}.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @return a {@code Collector} which collects elements into an unmodifiable {@code Map}
     * @throws IllegalArgumentException if {@code keyMapper} or {@code valueMapper} is {@code null}.
     * @see java.util.stream.Collectors#toUnmodifiableMap(Function, Function)
     */
    public static <T, K, V> Collector<T, ?, Map<K, V>> toUnmodifiableMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);

        return java.util.stream.Collectors.toUnmodifiableMap(keyMapper, valueMapper);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into an unmodifiable {@code Map}
     * whose keys and values are the result of applying the provided mapping functions,
     * with a merge function to handle duplicate keys.
     *
     * <p>This method delegates to the standard Java {@code Collectors.toUnmodifiableMap} method.
     * When duplicate keys are encountered, the provided merge function is used to combine values.
     * The returned map does not permit {@code null} keys or values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create an unmodifiable map, summing values for duplicate keys
     * Map<String, Integer> result = items.stream()
     *     .collect(Collectors.toUnmodifiableMap(
     *         Item::getCategory,
     *         Item::getValue,
     *         Integer::sum));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if a mapped key or value is
     * {@code null}.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mergeFunction a merge function, used to resolve collisions between
     *                      values associated with the same key. A {@code null} result removes the key, as
     *                      {@link Map#merge(Object, Object, BiFunction)} does
     * @return a {@code Collector} which collects elements into an unmodifiable {@code Map}
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, or {@code mergeFunction}
     *         is {@code null}.
     * @see java.util.stream.Collectors#toUnmodifiableMap(Function, Function, BinaryOperator)
     */
    public static <T, K, V> Collector<T, ?, Map<K, V>> toUnmodifiableMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper, final BinaryOperator<V> mergeFunction) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        return java.util.stream.Collectors.toUnmodifiableMap(keyMapper, valueMapper, mergeFunction);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code LinkedHashMap}
     * whose keys and values are the result of applying the provided mapping functions.
     *
     * <p>This collector maintains the insertion order of the elements. If duplicate keys
     * are encountered, an {@code IllegalStateException} is thrown.</p>
     *
     * <p>The returned map is a {@code LinkedHashMap}, which maintains a doubly-linked list
     * running through all of its entries, defining the iteration ordering.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a LinkedHashMap maintaining insertion order
     * Map<String, Integer> result = Stream.of("apple", "banana", "cherry")
     *     .collect(Collectors.toLinkedHashMap(
     *         Function.identity(),
     *         String::length));
     * // Result maintains order: {apple=5, banana=6, cherry=6}
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link IllegalStateException} if duplicate keys are encountered.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @return a {@code Collector} which collects elements into a {@code LinkedHashMap}
     * @throws IllegalArgumentException if {@code keyMapper} or {@code valueMapper} is {@code null}.
     * @see #toMap(Function, Function)
     */
    public static <T, K, V> Collector<T, ?, Map<K, V>> toLinkedHashMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);

        final BinaryOperator<V> mergeFunction = Fn.throwingMerger();

        return toLinkedHashMap(keyMapper, valueMapper, mergeFunction);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code LinkedHashMap}
     * whose keys and values are the result of applying the provided mapping functions,
     * with a merge function to handle duplicate keys.
     *
     * <p>This collector maintains the insertion order of the elements. When duplicate keys
     * are encountered, the provided merge function is used to combine the values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a LinkedHashMap, keeping the last value for duplicate keys
     * Map<String, String> result = Stream.of("a:1", "b:2", "a:3")
     *     .collect(Collectors.toLinkedHashMap(
     *         s -> s.split(":")[0],
     *         s -> s.split(":")[1],
     *         (v1, v2) -> v2));
     * // Result maintains order: {a=3, b=2}
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mergeFunction a merge function, used to resolve collisions between
     *                      values associated with the same key. A {@code null} result removes the key, as
     *                      {@link Map#merge(Object, Object, BiFunction)} does
     * @return a {@code Collector} which collects elements into a {@code LinkedHashMap}
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, or {@code mergeFunction}
     *         is {@code null}.
     * @see #toMap(Function, Function, BinaryOperator)
     */
    public static <T, K, V> Collector<T, ?, Map<K, V>> toLinkedHashMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper, final BinaryOperator<V> mergeFunction) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        // Build the collector inline so the LinkedHashMap supplier stays explicit while keeping
        // the ordered CH_ID characteristics used by toMap(...).
        final Supplier<Map<K, V>> mapFactory = Suppliers.ofLinkedHashMap();
        final BiConsumer<Map<K, V>, T> accumulator = (map, element) -> merge(map, keyMapper.apply(element), valueMapper.apply(element), mergeFunction);
        final BinaryOperator<Map<K, V>> combiner = mapMerger(mergeFunction);

        return create(mapFactory, accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code ConcurrentMap}
     * whose keys and values are the result of applying the provided mapping functions.
     *
     * <p>This collector is suitable for concurrent collection operations. If duplicate keys
     * are encountered, an {@code IllegalStateException} is thrown. The returned map is
     * thread-safe and can be safely accessed by multiple threads concurrently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a thread-safe concurrent map
     * ConcurrentMap<String, Integer> result = Stream.of("apple", "banana", "cherry")
     *     .parallel()
     *     .collect(Collectors.toConcurrentMap(
     *         Function.identity(),
     *         String::length));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link IllegalStateException} if duplicate keys are encountered,
     * and {@link NullPointerException} if a mapped key or value is {@code null}: unlike {@link #toMap(Function, Function)},
     * the {@code ConcurrentHashMap} it fills holds neither (see
     * {@link #toConcurrentMap(Function, Function, BinaryOperator, Supplier)}).</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @return a {@code Collector} which collects elements into a {@code ConcurrentMap}
     * @throws IllegalArgumentException if {@code keyMapper} or {@code valueMapper} is {@code null}.
     */
    public static <T, K, V> Collector<T, ?, ConcurrentMap<K, V>> toConcurrentMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);

        final BinaryOperator<V> mergeFunction = Fn.throwingMerger();

        return toConcurrentMap(keyMapper, valueMapper, mergeFunction);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code ConcurrentMap}
     * whose keys and values are the result of applying the provided mapping functions,
     * using the specified map factory.
     *
     * <p>This collector allows you to specify the exact type of {@code ConcurrentMap} to use.
     * If duplicate keys are encountered, an {@code IllegalStateException} is thrown.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a specific type of concurrent map
     * ConcurrentSkipListMap<String, Integer> result = Stream.of("apple", "banana", "cherry")
     *     .collect(Collectors.toConcurrentMap(
     *         Function.identity(),
     *         String::length,
     *         ConcurrentSkipListMap::new));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link IllegalStateException} if duplicate keys are encountered,
     * and {@link NullPointerException} if a mapped value is {@code null}, if a mapped key is {@code null} and the map
     * rejects {@code null} keys (see {@link #toConcurrentMap(Function, Function, BinaryOperator, Supplier)}), or if
     * {@code mapFactory} returns {@code null}.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <M> the type of the resulting {@code ConcurrentMap}
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mapFactory a supplier providing a new empty {@code ConcurrentMap}
     *                   into which the results will be inserted
     * @return a {@code Collector} which collects elements into a {@code ConcurrentMap}
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, or {@code mapFactory} is
     *         {@code null}.
     */
    public static <T, K, V, M extends ConcurrentMap<K, V>> Collector<T, ?, M> toConcurrentMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper, final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final BinaryOperator<V> mergeFunction = Fn.throwingMerger();

        return toConcurrentMap(keyMapper, valueMapper, mergeFunction, mapFactory);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code ConcurrentMap}
     * whose keys and values are the result of applying the provided mapping functions,
     * with a merge function to handle duplicate keys.
     *
     * <p>This collector is suitable for concurrent collection operations. When duplicate keys
     * are encountered, the provided merge function is used to combine the values. The returned
     * map is thread-safe.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a concurrent map, summing values for duplicate keys
     * ConcurrentMap<String, Integer> result = items.parallelStream()
     *     .collect(Collectors.toConcurrentMap(
     *         Item::getCategory,
     *         Item::getValue,
     *         Integer::sum));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if a mapped key or value is
     * {@code null}: unlike {@link #toMap(Function, Function, BinaryOperator)}, the {@code ConcurrentHashMap} it fills holds
     * neither (see {@link #toConcurrentMap(Function, Function, BinaryOperator, Supplier)}).</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mergeFunction a merge function, used to resolve collisions between
     *                      values associated with the same key. A {@code null} result removes the key, as
     *                      {@link Map#merge(Object, Object, BiFunction)} does
     * @return a {@code Collector} which collects elements into a {@code ConcurrentMap}
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, or {@code mergeFunction}
     *         is {@code null}.
     */
    public static <T, K, V> Collector<T, ?, ConcurrentMap<K, V>> toConcurrentMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper, final BinaryOperator<V> mergeFunction) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        final Supplier<ConcurrentMap<K, V>> mapFactory = Suppliers.ofConcurrentMap();

        return toConcurrentMap(keyMapper, valueMapper, mergeFunction, mapFactory);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code ConcurrentMap}
     * whose keys and values are the result of applying the provided mapping functions,
     * with a merge function to handle duplicate keys and a specified map factory.
     *
     * <p>This is the most general form of concurrent map collector, allowing you to specify
     * all aspects of the collection process. The collector is suitable for parallel streams
     * and produces a thread-safe result.</p>
     *
     * <p><b>Note on {@code null} values:</b> Unlike {@link #toMap(Function, Function, BinaryOperator, Supplier) toMap},
     * this collector does <i>not</i> perform null-safe merging. It applies the {@code null} policy of
     * {@link ConcurrentMap#merge(Object, Object, BiFunction)}: a {@code null} value is rejected with a
     * {@code NullPointerException} and the map implementation's null-key policy applies. With the default
     * {@link Fn#throwingMerger()} (what {@link #toConcurrentMap(Function, Function)} and
     * {@link #toConcurrentMap(Function, Function, Supplier)} pass) the insert is done with
     * {@code putIfAbsent}, so that the duplicate-key message can name the key; any other merge function goes through
     * {@code merge}. The default
     * {@link java.util.concurrent.ConcurrentHashMap} (and most {@link ConcurrentMap} implementations)
     * additionally forbid {@code null} keys and {@code null} values entirely. Callers that need to collect
     * {@code null} values should use {@link #toMap(Function, Function, BinaryOperator, Supplier) toMap}
     * with a null-permitting map factory instead.</p>
     *
     * <p>As with {@code ConcurrentMap.merge}, if the merge function returns {@code null} for a
     * duplicate key, that key is removed from the result.</p>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code mapFactory} returns {@code null}, also for an empty stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a ConcurrentSkipListMap with custom merge logic
     * ConcurrentSkipListMap<String, String> result = items.parallelStream()
     *     .collect(Collectors.toConcurrentMap(
     *         Item::getKey,
     *         Item::getValue,
     *         (v1, v2) -> v1 + ";" + v2,
     *         ConcurrentSkipListMap::new));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <M> the type of the resulting {@code ConcurrentMap}
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mergeFunction a merge function, used to resolve collisions between
     *                      values associated with the same key. A {@code null} result removes the key, as
     *                      {@link Map#merge(Object, Object, BiFunction)} does
     * @param mapFactory a supplier providing a new empty {@code ConcurrentMap}
     *                   into which the results will be inserted
     * @return a {@code Collector} which collects elements into a {@code ConcurrentMap}
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction}, or
     *         {@code mapFactory} is {@code null}.
     */
    public static <T, K, V, M extends ConcurrentMap<K, V>> Collector<T, ?, M> toConcurrentMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final BiConsumer<M, T> accumulator;

        if (mergeFunction == Fn.throwingMerger()) {
            // ConcurrentMap.merge would call the key-less throwingMerger; putIfAbsent keeps the insert atomic and lets
            // the duplicate-key message name the key, as toMap's does.
            accumulator = (map, element) -> putIfAbsentOrThrow(map, keyMapper.apply(element), valueMapper.apply(element));
        } else {
            accumulator = (map, element) -> map.merge(keyMapper.apply(element), valueMapper.apply(element), mergeFunction);
        }

        final BinaryOperator<M> combiner = concurrentMapMerger(mergeFunction);

        return create(nonNullFactory(mapFactory, "mapFactory returned null"), accumulator, combiner, CH_CONCURRENT_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code BiMap}
     * whose keys and values are the result of applying the provided mapping functions.
     *
     * <p>A {@code BiMap} is a map that preserves the uniqueness of its values as well
     * as that of its keys. If duplicate keys are encountered, an {@code IllegalStateException}
     * is thrown; if a duplicate value is encountered, an {@code IllegalArgumentException} is thrown.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a bidirectional map
     * BiMap<Integer, String> result = Stream.of("hi", "abc", "world")
     *     .collect(Collectors.toBiMap(
     *         String::length,
     *         Function.identity()));
     * // Can retrieve key by value: result.inverse().get("world") returns 5
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link IllegalStateException} if duplicate keys are encountered.
     * During reduction, the returned collector throws {@link IllegalArgumentException} if the key or mapped value is {@code null}, or if a value is already bound to a different key.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @return a {@code Collector} which collects elements into a {@code BiMap}
     * @throws IllegalArgumentException if {@code keyMapper} or {@code valueMapper} is {@code null}.
     */
    public static <T, K, V> Collector<T, ?, BiMap<K, V>> toBiMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);

        final BinaryOperator<V> mergeFunction = Fn.throwingMerger();

        return toBiMap(keyMapper, valueMapper, mergeFunction);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code BiMap}
     * whose keys and values are the result of applying the provided mapping functions,
     * using the specified map factory.
     *
     * <p>This collector allows you to specify the exact type of {@code BiMap} to use.
     * If duplicate keys are encountered, an {@code IllegalStateException} is thrown;
     * if a duplicate value is encountered, an {@code IllegalArgumentException} is thrown.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a specific type of BiMap (keys and values must both be unique)
     * BiMap<String, Integer> result = Stream.of("apple", "fig", "banana")
     *     .collect(Collectors.toBiMap(
     *         Function.identity(),
     *         String::length,
     *         () -> new BiMap<String, Integer>()));
     * // contains apple=5, fig=3 and banana=6 (iteration order is unspecified)
     * }</pre>
     *
     * <p><b>Note:</b> supply {@code mapFactory} as a lambda, not as the constructor reference
     * {@code BiMap::new}. A constructor reference is <i>inexact</i>, so the compiler cannot choose
     * between this overload and {@link #toBiMap(Function, Function, BinaryOperator)} and reports
     * {@code reference to toBiMap is ambiguous}.
     *
     * <p>During reduction, the returned collector throws {@link IllegalStateException} if duplicate keys are encountered.
     * During reduction, the returned collector throws {@link IllegalArgumentException} if the key or mapped value is {@code null}, or if a value is already bound to a different key.
     * During reduction, the returned collector throws {@link NullPointerException} if {@code mapFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mapFactory a supplier providing a new empty {@code BiMap}
     *                   into which the results will be inserted
     * @return a {@code Collector} which collects elements into a {@code BiMap}
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, or {@code mapFactory} is {@code null}.
     */
    public static <T, K, V> Collector<T, ?, BiMap<K, V>> toBiMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper, final Supplier<? extends BiMap<K, V>> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final BinaryOperator<V> mergeFunction = Fn.throwingMerger();

        return toBiMap(keyMapper, valueMapper, mergeFunction, mapFactory);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code BiMap}
     * whose keys and values are the result of applying the provided mapping functions,
     * with a merge function to handle duplicate keys.
     *
     * <p>When duplicate keys are encountered, the provided merge function is used to
     * combine the values. Every value in a {@code BiMap} must be unique: a value produced for a new key, or a
     * merged value, that is already bound to a <i>different</i> key raises an {@code IllegalArgumentException}
     * instead of silently re-binding that value (the {@code forcePut} behaviour of earlier versions). A merged value
     * equal to the one already held by the same key is accepted, and a {@code null} merge result removes the key.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a BiMap, using merge function for duplicate keys
     * BiMap<String, String> result = Stream.of("a:1", "b:2", "a:3")
     *     .collect(Collectors.toBiMap(
     *         s -> s.split(":")[0],
     *         s -> s.split(":")[1],
     *         (v1, v2) -> v1 + v2));
     * // returns {a=13, b=2}
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link IllegalArgumentException} if the key or mapped value is {@code null}, or if a value for a new key or a merged value is already bound to a different key.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mergeFunction a merge function, used to resolve collisions between
     *                      values associated with the same key. A {@code null} result removes the key, as
     *                      {@link Map#merge(Object, Object, BiFunction)} does
     * @return a {@code Collector} which collects elements into a {@code BiMap}
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, or {@code mergeFunction} is {@code null}.
     */
    public static <T, K, V> Collector<T, ?, BiMap<K, V>> toBiMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper, final BinaryOperator<V> mergeFunction) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        final Supplier<BiMap<K, V>> mapFactory = Suppliers.ofBiMap();

        return toBiMap(keyMapper, valueMapper, mergeFunction, mapFactory);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code BiMap}
     * whose keys and values are the result of applying the provided mapping functions,
     * with a merge function to handle duplicate keys and a specified map factory.
     *
     * <p>This is the most general form of BiMap collector, allowing you to specify
     * all aspects of the collection process.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a custom BiMap with merge logic
     * BiMap<String, Integer> result = items.stream()
     *     .collect(Collectors.toBiMap(
     *         Item::getName,
     *         Item::getId,
     *         (id1, id2) -> Math.max(id1, id2),
     *         Suppliers.ofBiMap()));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link IllegalArgumentException} if the key or mapped value is {@code null}, or if a value for a new key or a merged value is already bound to a different key.
     * During reduction, the returned collector throws {@link NullPointerException} if {@code mapFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mergeFunction a merge function, used to resolve collisions between
     *                      values associated with the same key. A {@code null} result removes the key, as
     *                      {@link Map#merge(Object, Object, BiFunction)} does
     * @param mapFactory a supplier providing a new empty {@code BiMap}
     *                   into which the results will be inserted
     * @return a {@code Collector} which collects elements into a {@code BiMap}
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction}, or {@code mapFactory} is
     *         {@code null}.
     */
    public static <T, K, V> Collector<T, ?, BiMap<K, V>> toBiMap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends BiMap<K, V>> mapFactory)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final BiConsumer<BiMap<K, V>, T> accumulator = (map, element) -> merge(map, keyMapper.apply(element), valueMapper.apply(element), mergeFunction);

        final BinaryOperator<BiMap<K, V>> combiner = biMapMerger(mergeFunction);

        return create(nonNullFactory(mapFactory, "mapFactory returned null"), accumulator, combiner, CH_ID);
    }

    /**
     * Associates {@code value} with {@code key} in {@code biMap}, merging with any value already
     * mapped to that key, with the {@link Map#merge(Object, Object, BiFunction)} contract: a {@code null}
     * merge result removes the key. A merged value that is already bound to a <i>different</i> key raises the
     * {@code IllegalArgumentException} of {@link BiMap#put(Object, Object)}; earlier versions used
     * {@code forcePut} here and silently stole the value from the other key.
     *
     * @param <K> the key type of the {@code BiMap}
     * @param <V> the value type of the {@code BiMap}
     * @param biMap the {@code BiMap} to update
     * @param key the key to associate the value with
     * @param value the value to insert or merge
     * @param remappingFunction applied to the existing and the new value when the key is already present
     * @throws IllegalArgumentException if {@code key} or {@code value} is {@code null}, or if the value to store is already
     *         bound to a different key in {@code biMap}
     */
    static <K, V> void merge(final BiMap<K, V> biMap, final K key, final V value, final BiFunction<? super V, ? super V, ? extends V> remappingFunction)
            throws IllegalArgumentException {
        if (key == null || value == null) {
            throw new IllegalArgumentException("Key and value cannot be null");
        }

        final V oldValue = biMap.get(key);

        if (oldValue == null) {
            biMap.put(key, value);
        } else {
            final V newValue = mergeValues(key, oldValue, value, remappingFunction);

            if (newValue == null) {
                biMap.remove(key);
            } else {
                biMap.put(key, newValue); // put, not forcePut: same key + same value is a no-op, another key's value is an error.
            }
        }
    }

    /**
     * Returns the combiner used by the {@code toBiMap} collectors: it copies every entry of the second
     * {@code BiMap} into the first, resolving key collisions with {@code mergeFunction}, and returns the
     * first map.
     *
     * @param <K> the key type of the {@code BiMap}
     * @param <V> the value type of the {@code BiMap}
     * @param mergeFunction used to resolve collisions between values associated with the same key
     * @return a combiner that merges the second {@code BiMap} into the first
     */
    static <K, V> BinaryOperator<BiMap<K, V>> biMapMerger(final BinaryOperator<V> mergeFunction) {

        return (m1, m2) -> {
            for (final Map.Entry<K, V> e : m2.entrySet()) {
                merge(m1, e.getKey(), e.getValue(), mergeFunction);
            }

            return m1;
        };
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Map.Entry} elements into a {@code ListMultimap}.
     *
     * <p>This collector is designed to work with streams of {@code Map.Entry} objects,
     * using the entry's key and value directly. Multiple values for the same key are
     * collected into a list in encounter order.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert entries to a multimap
     * ListMultimap<String, Integer> result = entries.stream()
     *     .collect(Collectors.toMultimap());
     * // Entries with same key are grouped: {a=[1, 2], b=[3]}
     * }</pre>
     *
     * @param <K> the type of map keys
     * @param <V> the type of map values
     * @return a {@code Collector} which collects {@code Map.Entry} elements into a {@code ListMultimap}
     */
    public static <K, V> Collector<Map.Entry<K, V>, ?, ListMultimap<K, V>> toMultimap() {
        return toMultimap(Fn.key(), Fn.value());
    }

    /**
     * Returns a {@code Collector} that accumulates {@code Map.Entry} elements into a {@code Multimap}
     * using the specified map factory.
     *
     * <p>This collector allows you to specify the exact type of {@code Multimap} to use.
     * Multiple values for the same key are collected into the collection type specified
     * by the multimap implementation.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a specific type of multimap from entries
     * ListMultimap<String, Integer> result = entries.stream()
     *     .collect(Collectors.toMultimap(() -> N.<String, Integer> newListMultimap()));
     * // Values for same key are stored in a list
     * }</pre>
     *
     * <p><b>Note:</b> supply {@code mapFactory} as a lambda. {@code N::newListMultimap} is an
     * <i>inexact</i> method reference (there are arity-0 and arity-1 {@code newListMultimap}
     * overloads), so the compiler cannot choose between this overload and
     * {@link #toMultimap(Function)} and reports {@code reference to toMultimap is ambiguous}.
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code mapFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <K> the type of map keys
     * @param <V> the type of map values
     * @param <C> the type of collection used to store values
     * @param <M> the type of the resulting {@code Multimap}
     * @param mapFactory a supplier providing a new empty {@code Multimap}
     *                   into which the results will be inserted
     * @return a {@code Collector} which collects {@code Map.Entry} elements into a {@code Multimap}
     * @throws IllegalArgumentException if {@code mapFactory} is {@code null}.
     */
    public static <K, V, C extends Collection<V>, M extends Multimap<K, V, C>> Collector<Map.Entry<K, V>, ?, M> toMultimap(
            final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        return toMultimap(Fn.key(), Fn.value(), mapFactory);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code ListMultimap}
     * whose keys are the result of applying the provided mapping function to the input elements.
     *
     * <p>The values in the multimap are the input elements themselves. Multiple elements
     * that map to the same key are collected into a list in encounter order.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group strings by their first character
     * ListMultimap<Character, String> result = Stream.of("apple", "apricot", "banana")
     *     .collect(Collectors.toMultimap(s -> s.charAt(0)));
     * // returns {a=[apple, apricot], b=[banana]}
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param keyMapper a mapping function to produce keys
     * @return a {@code Collector} which collects elements into a {@code ListMultimap}
     * @throws IllegalArgumentException if {@code keyMapper} is {@code null}.
     */
    public static <T, K> Collector<T, ?, ListMultimap<K, T>> toMultimap(final Function<? super T, ? extends K> keyMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);

        final Function<? super T, ? extends T> valueMapper = Fn.identity();

        return toMultimap(keyMapper, valueMapper);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code Multimap}
     * whose keys are the result of applying the provided mapping function to the input elements,
     * using the specified map factory.
     *
     * <p>The values in the multimap are the input elements themselves. This collector
     * allows you to specify the exact type of {@code Multimap} to use.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group strings by length into a ListMultimap
     * ListMultimap<Integer, String> result = Stream.of("apple", "banana", "cherry", "apple")
     *     .collect(Collectors.toMultimap(
     *         String::length,
     *         () -> N.<Integer, String> newListMultimap()));
     * // returns {5=[apple, apple], 6=[banana, cherry]}
     * }</pre>
     *
     * <p><b>Note:</b> supply {@code mapFactory} as a lambda. {@code N::newListMultimap} is an
     * <i>inexact</i> method reference, so the compiler cannot choose between this overload and
     * {@link #toMultimap(Function, Function)} and reports
     * {@code reference to toMultimap is ambiguous}.
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code mapFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <C> the type of collection used to store values
     * @param <M> the type of the resulting {@code Multimap}
     * @param keyMapper a mapping function to produce keys
     * @param mapFactory a supplier providing a new empty {@code Multimap}
     *                   into which the results will be inserted
     * @return a {@code Collector} which collects elements into a {@code Multimap}
     * @throws IllegalArgumentException if {@code keyMapper} or {@code mapFactory} is {@code null}.
     */
    public static <T, K, C extends Collection<T>, M extends Multimap<K, T, C>> Collector<T, ?, M> toMultimap(final Function<? super T, ? extends K> keyMapper,
            final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final Function<? super T, ? extends T> valueMapper = Fn.identity();

        return toMultimap(keyMapper, valueMapper, mapFactory);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code ListMultimap}
     * whose keys and values are the result of applying the provided mapping functions
     * to the input elements.
     *
     * <p>Multiple values that map to the same key are collected into a list in encounter order.
     * This is the default multimap collector that creates a {@code ListMultimap}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a multimap from person objects
     * ListMultimap<String, String> result = persons.stream()
     *     .collect(Collectors.toMultimap(
     *         Person::getDepartment,
     *         Person::getName));
     * // Groups names by department
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @return a {@code Collector} which collects elements into a {@code ListMultimap}
     * @throws IllegalArgumentException if {@code keyMapper} or {@code valueMapper} is {@code null}.
     */
    public static <T, K, V> Collector<T, ?, ListMultimap<K, V>> toMultimap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends V> valueMapper) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);

        final Supplier<ListMultimap<K, V>> mapFactory = Suppliers.ofListMultimap();

        return toMultimap(keyMapper, valueMapper, mapFactory);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code Multimap}
     * whose keys and values are the result of applying the provided mapping functions
     * to the input elements, using the specified map factory.
     *
     * <p>This is the most general form of multimap collector, allowing you to specify
     * the key mapper, value mapper, and the exact type of {@code Multimap} to create.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a multimap with sorted keys
     * ListMultimap<String, Integer> result = items.stream()
     *     .collect(Collectors.toMultimap(
     *         Item::getCategory,
     *         Item::getValue,
     *         Suppliers.ofListMultimap(TreeMap.class)));
     * // Keys are sorted
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code mapFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <C> the type of collection used to store values
     * @param <M> the type of the resulting {@code Multimap}
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mapFactory a supplier providing a new empty {@code Multimap}
     *                   into which the results will be inserted
     * @return a {@code Collector} which collects elements into a {@code Multimap}
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, or {@code mapFactory} is
     *         {@code null}.
     */
    public static <T, K, V, C extends Collection<V>, M extends Multimap<K, V, C>> Collector<T, ?, M> toMultimap(
            final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends V> valueMapper, final Supplier<? extends M> mapFactory)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final BiConsumer<M, T> accumulator = (map, element) -> map.put(keyMapper.apply(element), valueMapper.apply(element));

        final BinaryOperator<M> combiner = Collectors.multimapMerger();

        // Values per key are documented to be collected in encounter order (ListMultimap by default),
        // so this collector must NOT be UNORDERED.
        return create(nonNullFactory(mapFactory, "mapFactory returned null"), accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code ListMultimap}
     * by applying a key mapping function and a flat mapping function that produces
     * multiple values for each input element.
     *
     * <p>This collector is useful when each input element needs to be mapped to multiple
     * values for the same key. The flat value extractor should return a {@code Stream}
     * of values for each input element.</p>
     *
     * <p>Each nested stream is consumed sequentially and closed after use, including on failure.
     * A {@code null} nested stream contributes no values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map each person to multiple skills
     * ListMultimap<String, String> result = persons.stream()
     *     .collect(Collectors.flatMappingValueToMultimap(
     *         Person::getDepartment,
     *         person -> Stream.of(person.getSkills())));
     * // Each person's skills are added under their department key
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the type of values in the resulting multimap
     * @param keyMapper a mapping function to produce keys
     * @param flatValueExtractor a function that returns a stream of values for each element
     * @return a {@code Collector} which collects elements into a {@code ListMultimap}
     * @throws IllegalArgumentException if {@code keyMapper} or {@code flatValueExtractor} is {@code null}.
     * @see Collectors#toMultimap(Function, Function)
     */
    public static <T, K, V> Collector<T, ?, ListMultimap<K, V>> flatMappingValueToMultimap(final Function<? super T, ? extends K> keyMapper,
            final Function<? super T, ? extends Stream<? extends V>> flatValueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(flatValueExtractor, cs.flatValueExtractor);

        return flatMappingValueToMultimap(keyMapper, flatValueExtractor, Suppliers.ofListMultimap());
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code Multimap}
     * by applying a key mapping function and a flat mapping function that produces
     * multiple values for each input element, using the specified map factory.
     *
     * <p>This collector allows you to specify the exact type of {@code Multimap} to use
     * while flat mapping values. The flat value extractor should return a {@code Stream}
     * of values for each input element.</p>
     *
     * <p>Each nested stream is consumed sequentially and closed after use, including on failure.
     * A {@code null} nested stream contributes no values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a SetMultimap with flat mapped values
     * SetMultimap<String, String> result = items.stream()
     *     .collect(Collectors.flatMappingValueToMultimap(
     *         Item::getCategory,
     *         item -> Stream.of(item.getTags()),
     *         Suppliers.ofSetMultimap()));
     * // Tags are deduplicated within each category
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code mapFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the type of values in the resulting multimap
     * @param <C> the type of collection used to store values
     * @param <M> the type of the resulting {@code Multimap}
     * @param keyMapper a mapping function to produce keys
     * @param flatValueExtractor a function that returns a stream of values for each element
     * @param mapFactory a supplier providing a new empty {@code Multimap}
     *                   into which the results will be inserted
     * @return a {@code Collector} which collects elements into a {@code Multimap}
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code flatValueExtractor}, or
     *         {@code mapFactory} is {@code null}.
     * @see Collectors#toMultimap(Function, Function, Supplier)
     */
    public static <T, K, V, C extends Collection<V>, M extends Multimap<K, V, C>> Collector<T, ?, M> flatMappingValueToMultimap(
            final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends Stream<? extends V>> flatValueExtractor,
            final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(flatValueExtractor, cs.flatValueExtractor);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final BiConsumer<M, T> accumulator = (map, element) -> {
            final K key = keyMapper.apply(element);
            @SuppressWarnings("resource")
            final Stream<? extends V> stream = flatValueExtractor.apply(element);

            try {
                final ObjIterator<? extends V> iter = StreamBase.iterate(stream);

                while (iter.hasNext()) {
                    map.put(key, iter.next());
                }
            } catch (final Throwable e) {
                if (stream != null) {
                    stream.closeAfterFailure(e);
                }

                throw e;
            } finally {
                if (stream != null) {
                    stream.close();
                }
            }
        };

        final BinaryOperator<M> combiner = Collectors.multimapMerger();

        // Per-key values follow encounter order; keep ordered (no UNORDERED); see toMultimap.
        return create(nonNullFactory(mapFactory, "mapFactory returned null"), accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code ListMultimap}
     * by applying a key mapping function and a flat mapping function that produces
     * a collection of values for each input element.
     *
     * <p>This collector is similar to {@link #flatMappingValueToMultimap(Function, Function)} but works with
     * collections instead of streams. Each input element is mapped to a collection of values
     * that are all associated with the same key. A {@code null} or empty collection contributes no values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map each person to their list of phone numbers
     * ListMultimap<String, String> result = persons.stream()
     *     .collect(Collectors.flatmappingValueToMultimap(
     *         Person::getDepartment,
     *         Person::getPhoneNumbers));
     * // All phone numbers are added under the person's department
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the type of values in the resulting multimap
     * @param keyMapper a mapping function to produce keys
     * @param flatValueExtractor a function that returns a collection of values for each element
     * @return a {@code Collector} which collects elements into a {@code ListMultimap}
     * @throws IllegalArgumentException if {@code keyMapper} or {@code flatValueExtractor} is {@code null}.
     * @see Collectors#toMultimap(Function, Function)
     */
    public static <T, K, V> Collector<T, ?, ListMultimap<K, V>> flatmappingValueToMultimap(final Function<? super T, ? extends K> keyMapper, // NOSONAR
            final Function<? super T, ? extends Collection<? extends V>> flatValueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(flatValueExtractor, cs.flatValueExtractor);

        return flatmappingValueToMultimap(keyMapper, flatValueExtractor, Suppliers.ofListMultimap());
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code Multimap}
     * by applying a key mapping function and a flat mapping function that produces
     * a collection of values for each input element, using the specified map factory.
     *
     * <p>This collector allows you to specify the exact type of {@code Multimap} to use
     * while flat mapping collections of values. A {@code null} or empty collection contributes no values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a multimap with sorted keys from flat mapped collections
     * ListMultimap<String, String> result = items.stream()
     *     .collect(Collectors.flatmappingValueToMultimap(
     *         Item::getCategory,
     *         Item::getRelatedItems,
     *         Suppliers.ofListMultimap(TreeMap.class)));
     * // Category keys are sorted; values retain encounter order
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code mapFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the output type of the key mapping function
     * @param <V> the type of values in the resulting multimap
     * @param <C> the type of collection used to store values
     * @param <M> the type of the resulting {@code Multimap}
     * @param keyMapper a mapping function to produce keys
     * @param flatValueExtractor a function that returns a collection of values for each element
     * @param mapFactory a supplier providing a new empty {@code Multimap}
     *                   into which the results will be inserted
     * @return a {@code Collector} which collects elements into a {@code Multimap}
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code flatValueExtractor}, or
     *         {@code mapFactory} is {@code null}.
     * @see Collectors#toMultimap(Function, Function, Supplier)
     */
    public static <T, K, V, C extends Collection<V>, M extends Multimap<K, V, C>> Collector<T, ?, M> flatmappingValueToMultimap( // NOSONAR
            final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends Collection<? extends V>> flatValueExtractor,
            final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(keyMapper, cs.keyMapper);
        N.checkArgNotNull(flatValueExtractor, cs.flatValueExtractor);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final BiConsumer<M, T> accumulator = (map, element) -> {
            final K key = keyMapper.apply(element);
            final Collection<? extends V> values = flatValueExtractor.apply(element);

            map.putValues(key, values);
        };

        final BinaryOperator<M> combiner = Collectors.multimapMerger();

        // Per-key values follow encounter order; keep ordered (no UNORDERED); see toMultimap.
        return create(nonNullFactory(mapFactory, "mapFactory returned null"), accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code ListMultimap}
     * by extracting multiple keys from each element using a flat mapping function.
     *
     * <p>This collector is useful when each input element can be associated with multiple
     * keys. The flat key extractor function returns a stream of keys for each element,
     * and the value mapper extracts the value to be associated with those keys. Each
     * key-value pair is added to the resulting multimap.</p>
     *
     * <p>A nested stream returned by the key extractor is consumed sequentially, even if
     * that stream was configured for parallel execution. The outer collector supports parallel
     * streams; the values for each key follow encounter order when the parallel stream combines partial results
     * in encounter order (a JDK stream, or an array-backed parallel stream of this library using
     * {@link BaseStream.SplitStrategy#ARRAY}), but not with the default {@link BaseStream.SplitStrategy#ITERATOR}
     * or an iterator-backed parallel stream, whose partial results cover interleaved subsets of the elements.</p>
     *
     * <p>Each nested stream is closed after use, including on failure. A {@code null} nested
     * stream contributes no keys.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map products to multiple categories
     * ListMultimap<String, Product> productsByCategory = products.stream()
     *     .collect(Collectors.flatMappingKeyToMultimap(
     *         p -> Stream.of(p.getCategories()),
     *         Function.identity()
     *     ));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys in the multimap
     * @param <V> the type of values in the multimap
     * @param flatKeyExtractor a function that extracts a stream of keys from each element
     * @param valueMapper a function to produce values for the multimap
     * @return a {@code Collector} which collects elements into a {@code ListMultimap}
     *         using flat key extraction
     * @throws IllegalArgumentException if {@code flatKeyExtractor} or {@code valueMapper} is {@code null}.
     * @see Collectors#toMultimap(Function, Function)
     */
    public static <T, K, V> Collector<T, ?, ListMultimap<K, V>> flatMappingKeyToMultimap(
            final Function<? super T, ? extends Stream<? extends K>> flatKeyExtractor, final Function<? super T, ? extends V> valueMapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(flatKeyExtractor, cs.flatKeyExtractor);
        N.checkArgNotNull(valueMapper, cs.valueMapper);

        return flatMappingKeyToMultimap(flatKeyExtractor, valueMapper, Suppliers.ofListMultimap());
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a custom {@code Multimap}
     * implementation by extracting multiple keys from each element using a flat mapping function.
     *
     * <p>This collector provides full control over the type of multimap created by accepting
     * a custom map factory. The flat key extractor function returns a stream of keys for each
     * element, and the value mapper extracts the value to be associated with those keys.
     * Each key-value pair is added to the resulting multimap.</p>
     *
     * <p>A nested stream returned by the key extractor is consumed sequentially, even if
     * that stream was configured for parallel execution. The behavior of the resulting multimap
     * (such as whether it allows duplicate key-value pairs) depends on the implementation
     * provided by the map factory.</p>
     *
     * <p>Each nested stream is closed after use, including on failure. A {@code null} nested
     * stream contributes no keys.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map users to multiple roles using a SetMultimap
     * SetMultimap<String, User> usersByRole = users.stream()
     *     .collect(Collectors.flatMappingKeyToMultimap(
     *         u -> Stream.of(u.getRoles()),
     *         Function.identity(),
     *         Suppliers.ofSetMultimap()
     *     ));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code mapFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys in the multimap
     * @param <V> the type of values in the multimap
     * @param <C> the type of collection used to store values for each key
     * @param <M> the type of the resulting multimap
     * @param flatKeyExtractor a function that extracts a stream of keys from each element
     * @param valueMapper a function to produce values for the multimap
     * @param mapFactory a supplier providing a new empty multimap into which the results
     *                   will be inserted
     * @return a {@code Collector} which collects elements into a multimap using flat
     *         key extraction
     * @throws IllegalArgumentException if any of {@code flatKeyExtractor}, {@code valueMapper}, or
     *         {@code mapFactory} is {@code null}.
     * @see Collectors#toMultimap(Function, Function, Supplier)
     */
    public static <T, K, V, C extends Collection<V>, M extends Multimap<K, V, C>> Collector<T, ?, M> flatMappingKeyToMultimap(
            final Function<? super T, ? extends Stream<? extends K>> flatKeyExtractor, final Function<? super T, ? extends V> valueMapper,
            final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(flatKeyExtractor, cs.flatKeyExtractor);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final BiConsumer<M, T> accumulator = (map, element) -> {
            final V value = valueMapper.apply(element);
            @SuppressWarnings("resource")
            final Stream<? extends K> stream = flatKeyExtractor.apply(element);

            try {
                final ObjIterator<? extends K> iter = StreamBase.iterate(stream);

                while (iter.hasNext()) {
                    map.put(iter.next(), value);
                }
            } catch (final Throwable e) {
                if (stream != null) {
                    stream.closeAfterFailure(e);
                }

                throw e;
            } finally {
                if (stream != null) {
                    stream.close();
                }
            }
        };

        final BinaryOperator<M> combiner = Collectors.multimapMerger();

        // Per-key values follow encounter order; keep ordered (no UNORDERED); see toMultimap.
        return create(nonNullFactory(mapFactory, "mapFactory returned null"), accumulator, combiner, CH_ID);
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a {@code ListMultimap}
     * by extracting multiple keys from each element using a collection-based mapping function.
     *
     * <p>This collector is similar to {@link #flatMappingKeyToMultimap(Function, Function)}
     * but accepts a function that returns a collection of keys instead of a stream. This
     * can be more convenient when the keys are already available as a collection. Each
     * key from the collection is associated with the value extracted by the value mapper.</p>
     *
     * <p>The method handles {@code null} or empty key collections gracefully by not adding any entries
     * to the multimap for such elements. The resulting multimap allows duplicate key-value
     * pairs and preserves the encounter order of values for each key.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map employees to multiple departments
     * ListMultimap<String, Employee> employeesByDept = employees.stream()
     *     .collect(Collectors.flatmappingKeyToMultimap(
     *         Employee::getDepartments,
     *         Function.identity()
     *     ));
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys in the multimap
     * @param <V> the type of values in the multimap
     * @param flatKeyExtractor a function that extracts a collection of keys from each element
     * @param valueMapper a function to produce values for the multimap
     * @return a {@code Collector} which collects elements into a {@code ListMultimap}
     *         using collection-based key extraction
     * @throws IllegalArgumentException if {@code flatKeyExtractor} or {@code valueMapper} is {@code null}.
     * @see Collectors#toMultimap(Function, Function)
     */
    public static <T, K, V> Collector<T, ?, ListMultimap<K, V>> flatmappingKeyToMultimap( // NOSONAR
            final Function<? super T, ? extends Collection<? extends K>> flatKeyExtractor, final Function<? super T, ? extends V> valueMapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(flatKeyExtractor, cs.flatKeyExtractor);
        N.checkArgNotNull(valueMapper, cs.valueMapper);

        return flatmappingKeyToMultimap(flatKeyExtractor, valueMapper, Suppliers.ofListMultimap());
    }

    /**
     * Returns a {@code Collector} that accumulates elements into a custom {@code Multimap}
     * implementation by extracting multiple keys from each element using a collection-based
     * mapping function.
     *
     * <p>This collector provides full control over the type of multimap created by accepting
     * a custom map factory. The flat key extractor function returns a collection of keys for
     * each element, and the value mapper extracts the value to be associated with those keys.
     * Each key from the collection is paired with the extracted value and added to the multimap.</p>
     *
     * <p>The method handles {@code null} or empty key collections gracefully by not adding any entries
     * to the multimap for such elements. The behavior of the resulting multimap (such as
     * whether it allows duplicate key-value pairs) depends on the implementation provided
     * by the map factory.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map documents to multiple tags using a custom multimap
     * SetMultimap<String, Document> docsByTag = documents.stream()
     *     .collect(Collectors.flatmappingKeyToMultimap(
     *         Document::getTags,
     *         Function.identity(),
     *         Suppliers.ofSetMultimap()
     *     ));
     * }</pre>
     *
     * <p>During reduction, the returned collector throws {@link NullPointerException} if {@code mapFactory} returns {@code null}, also for an empty stream.</p>
     *
     * @param <T> the type of input elements
     * @param <K> the type of keys in the multimap
     * @param <V> the type of values in the multimap
     * @param <C> the type of collection used to store values for each key
     * @param <M> the type of the resulting multimap
     * @param flatKeyExtractor a function that extracts a collection of keys from each element
     * @param valueMapper a function to produce values for the multimap
     * @param mapFactory a supplier providing a new empty multimap into which the results
     *                   will be inserted
     * @return a {@code Collector} which collects elements into a multimap using
     *         collection-based key extraction
     * @throws IllegalArgumentException if any of {@code flatKeyExtractor}, {@code valueMapper}, or
     *         {@code mapFactory} is {@code null}.
     * @see Collectors#toMultimap(Function, Function, Supplier)
     */
    public static <T, K, V, C extends Collection<V>, M extends Multimap<K, V, C>> Collector<T, ?, M> flatmappingKeyToMultimap( // NOSONAR
            final Function<? super T, ? extends Collection<? extends K>> flatKeyExtractor, final Function<? super T, ? extends V> valueMapper,
            final Supplier<? extends M> mapFactory) throws IllegalArgumentException {
        N.checkArgNotNull(flatKeyExtractor, cs.flatKeyExtractor);
        N.checkArgNotNull(valueMapper, cs.valueMapper);
        N.checkArgNotNull(mapFactory, cs.mapFactory);

        final BiConsumer<M, T> accumulator = (map, element) -> {
            final V value = valueMapper.apply(element);
            final Collection<? extends K> keys = flatKeyExtractor.apply(element);

            if (N.notEmpty(keys)) {
                for (final K key : keys) {
                    map.put(key, value);
                }
            }
        };

        final BinaryOperator<M> combiner = Collectors.multimapMerger();

        // Per-key values follow encounter order; keep ordered (no UNORDERED); see toMultimap.
        return create(nonNullFactory(mapFactory, "mapFactory returned null"), accumulator, combiner, CH_ID);
    }

    /**
     * Replaces each value of {@code map} in place with the result of applying {@code function} to that
     * entry's key and value, using the map's replacement operation so maps with immutable entry views
     * are supported. If that operation rejects writing back the first result with
     * {@link UnsupportedOperationException} (an entry set without {@code Entry.setValue}), the values are
     * replaced with {@code put} instead, reusing that first result; any other {@code UnsupportedOperationException}
     * is rethrown. Exceptions from {@code function} are propagated unchanged.
     *
     * @param <K> the key type of the map
     * @param <V> the value type of the map
     * @param map the map whose values are replaced
     * @param function applied to each key and value to produce the replacement value
     * @throws ConcurrentModificationException if the backing map detects concurrent structural modification while replacing its entries
     */
    static <K, V> void replaceAll(final Map<K, V> map, final BiFunction<? super K, ? super V, ? extends V> function) throws ConcurrentModificationException {
        if (!map.isEmpty()) {
            // deep review 2026-11-27 G08: typed fields instead of an Object[] whose call counter boxed a new Integer per
            // entry once past the Integer cache; the counter saturates at 2 because only "exactly one call" matters.
            final ReplaceAllProgress<K, V> progress = new ReplaceAllProgress<>();

            try {
                map.replaceAll((k, v) -> {
                    progress.inProgress = true;
                    final V newValue = function.apply(k, v);
                    progress.inProgress = false;
                    progress.lastKey = k;
                    progress.lastValue = newValue;

                    if (progress.completedCalls < 2) {
                        progress.completedCalls++;
                    }

                    return newValue;
                });
            } catch (final UnsupportedOperationException e) {
                // Fall back only when exactly one call completed and nothing else ran: the map rejected writing back the
                // first result (an entrySet() without Entry.setValue). With more completed calls the map may already hold
                // finished values (it commits entry by entry) or would get every function call twice (it computes all
                // values first), so the failure is rethrown instead of applying the function again (review 2026-11-27).
                if (progress.inProgress || progress.completedCalls != 1) {
                    throw e;
                }

                // Fallback for mutable maps whose entrySet() does not implement Entry.setValue, reusing the first computed value.
                final K firstKey = progress.lastKey;
                final V firstVal = progress.lastValue;
                final List<Map.Entry<K, V>> entries = new ArrayList<>(map.entrySet());
                // The entry whose value was already computed: the same key instance if the map still holds it (a map with
                // identity or custom key equivalence may hold several keys that are equal() to it), else the equal() one.
                int firstIndex = -1;

                for (int i = 0, size = entries.size(); i < size; i++) {
                    if (entries.get(i).getKey() == firstKey) {
                        firstIndex = i;
                        break;
                    }
                }

                if (firstIndex < 0) {
                    for (int i = 0, size = entries.size(); i < size; i++) {
                        if (Objects.equals(entries.get(i).getKey(), firstKey)) {
                            firstIndex = i;
                            break;
                        }
                    }
                }

                try {
                    for (int i = 0, size = entries.size(); i < size; i++) {
                        final Map.Entry<K, V> entry = entries.get(i);
                        final K k = entry.getKey();

                        if (i == firstIndex) {
                            map.put(k, firstVal);
                        } else {
                            map.put(k, function.apply(k, entry.getValue()));
                        }
                    }
                } catch (final Throwable fallbackFailure) { // NOSONAR
                    StreamBase.addSuppressedIfDistinct(fallbackFailure, e);
                    throw fallbackFailure;
                }
            }
        }
    }

    /** Progress of the function calls made by {@link #replaceAll(Map, BiFunction)}, read by its fallback path. */
    private static final class ReplaceAllProgress<K, V> {
        /** Key of the last completed call. */
        K lastKey;
        /** Result of the last completed call. */
        V lastValue;
        /** {@code true} while a call is running (so a failure came from the function itself). */
        boolean inProgress;
        /** Number of completed calls, saturating at 2. */
        int completedCalls;
    }

    private static <K, V, M extends Map<K, V>> BinaryOperator<M> mapMerger(final BinaryOperator<V> mergeFunction) {

        return (m1, m2) -> {
            for (final Map.Entry<K, V> e : m2.entrySet()) {
                merge(m1, e.getKey(), e.getValue(), mergeFunction);
            }

            return m1;
        };
    }

    private static <K, V, M extends ConcurrentMap<K, V>> BinaryOperator<M> concurrentMapMerger(final BinaryOperator<V> mergeFunction) {
        if (mergeFunction == Fn.throwingMerger()) {
            return (m1, m2) -> {
                for (final Map.Entry<K, V> e : m2.entrySet()) {
                    putIfAbsentOrThrow(m1, e.getKey(), e.getValue());
                }

                return m1;
            };
        }

        return (m1, m2) -> {
            for (final Map.Entry<K, V> e : m2.entrySet()) {
                m1.merge(e.getKey(), e.getValue(), mergeFunction);
            }

            return m1;
        };
    }

    /**
     * Inserts {@code value} for {@code key} unless the key is already mapped, in which case it throws the
     * duplicate-key {@code IllegalStateException} that names the key. This is {@code map.merge(key, value,
     * Fn.throwingMerger())} with a better message: like {@code ConcurrentMap.merge}, a {@code null} value is
     * rejected with a {@code NullPointerException} and a key mapped to {@code null} counts as absent.
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param map the map to update
     * @param key the key
     * @param value the value
     * @throws IllegalStateException if {@code key} is already mapped to a non-null value
     */
    private static <K, V> void putIfAbsentOrThrow(final ConcurrentMap<K, V> map, final K key, final V value) {
        final V oldValue = map.putIfAbsent(key, Objects.requireNonNull(value));

        if (oldValue != null) {
            throw duplicateKeyException(key, oldValue, value);
        }
    }

    private static <K, U, V extends Collection<U>, M extends Multimap<K, U, V>> BinaryOperator<M> multimapMerger() {
        return (m1, m2) -> {
            m1.putValues(m2);
            return m1;
        };
    }

    /**
     * Associates {@code value} with {@code key} in {@code map}, merging with any value already mapped to
     * that key. Unlike {@link Map#merge(Object, Object, BiFunction)} this helper permits a
     * {@code null} value when the map and remapping function support it. A key present with a {@code null}
     * value is treated as an existing mapping and is passed to {@code remappingFunction}.
     * As with {@code Map.merge}, a {@code null} result of
     * {@code remappingFunction} removes the key.
     *
     * @param <K> the key type of the map
     * @param <V> the value type of the map
     * @param map the map to update
     * @param key the key to associate the value with
     * @param value the value to insert or merge
     * @param remappingFunction applied to the existing and the new value when the key is already present
     */
    static <K, V> void merge(final Map<K, V> map, final K key, final V value, final BiFunction<? super V, ? super V, ? extends V> remappingFunction) {
        final Class<?> mapClass = map.getClass();

        if (mapClass == java.util.HashMap.class || mapClass == java.util.LinkedHashMap.class || mapClass == java.util.TreeMap.class) {
            // deep review 2026-11-27 G08: one hash lookup instead of two for a new key, the common case of every toMap
            // collector and terminal operation. Only the exact JDK classes: their putIfAbsent stores value for an absent
            // key (size grows) or for a key mapped to null (size unchanged), and leaves a non-null mapping alone.
            // deep review 2026-11-30 G09: TreeMap.putIfAbsent has the same contract, so a new key costs one tree descent
            // instead of two (throwing merger: containsKey + put) or three (merge function: get + containsKey + put).
            final int sizeBefore = map.size();
            final V oldValue = map.putIfAbsent(key, value);

            if (oldValue != null) {
                final V newValue = mergeValues(key, oldValue, value, remappingFunction);

                if (newValue == null) {
                    map.remove(key);
                } else {
                    map.put(key, newValue);
                }

                return;
            } else if (map.size() != sizeBefore) {
                return;
            }

            // The key was mapped to null and putIfAbsent overwrote that null: restore it so the general path below sees
            // (and, if it throws, leaves) the map exactly as it was.
            map.put(key, null);
        }

        if (remappingFunction == Fn.throwingMerger()) {
            if (map.containsKey(key)) {
                throw duplicateKeyException(key, map.get(key), value);
            }

            map.put(key, value);
            return;
        }

        final V oldValue = map.get(key);

        if (oldValue == null && !map.containsKey(key)) {
            map.put(key, value);
        } else {
            // Same contract as Map.merge (and ConcurrentMap.merge used by toConcurrentMap): a null merge result
            // removes the mapping instead of storing a null value.
            final V newValue = mergeValues(key, oldValue, value, remappingFunction);

            if (newValue == null) {
                map.remove(key);
            } else {
                map.put(key, newValue);
            }
        }
    }

    /**
     * Applies {@code remappingFunction} to two values colliding on {@code key}. When it is
     * {@link Fn#throwingMerger()}, the {@code IllegalStateException} is raised here instead, because only this
     * caller knows the key: the message then names it like the JDK's {@code Collectors.toMap} does -
     * {@code "Duplicate key k (attempted merging values a and b)"}.
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param key the colliding key
     * @param oldValue the value already mapped to {@code key}
     * @param value the new value
     * @param remappingFunction the merge function
     * @return the merged value
     * @throws IllegalStateException if {@code remappingFunction} is {@link Fn#throwingMerger()}
     */
    private static <K, V> V mergeValues(final K key, final V oldValue, final V value, final BiFunction<? super V, ? super V, ? extends V> remappingFunction) {
        if (remappingFunction == Fn.throwingMerger()) {
            throw duplicateKeyException(key, oldValue, value);
        }

        return remappingFunction.apply(oldValue, value);
    }

    private static IllegalStateException duplicateKeyException(final Object key, final Object oldValue, final Object value) {
        return new IllegalStateException(String.format("Duplicate key %s (attempted merging values %s and %s)", key, oldValue, value));
    }

    /**
     * Returns a {@code Collector} that performs a reduction of its input elements under
     * two specified downstream collectors, then merges their results using the provided
     * merger function.
     *
     * <p>This collector allows you to perform two different collection operations on the
     * same stream of elements in a single pass. Each element is processed by both downstream
     * collectors independently, and their final results are combined using the merger function.
     * This is more efficient than processing the stream twice.</p>
     *
     * <p>The characteristics of the returned collector are determined by the intersection
     * of characteristics from both downstream collectors, excluding IDENTITY_FINISH.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate both sum and count in one pass
     * Pair<Integer, Long> result = Stream.of(1, 2, 3, 4, 5)
     *     .collect(Collectors.teeing(
     *         Collectors.summingInt(i -> i),
     *         Collectors.counting(),
     *         (sum, count) -> Pair.of(sum, count)
     *     ));
     * // result is (15, 5)
     * }</pre>
     *
     * @param <T> the type of input elements
     * @param <R1> the result type of the first downstream collector
     * @param <R2> the result type of the second downstream collector
     * @param <R> the final result type
     * @param downstream1 the first downstream collector
     * @param downstream2 the second downstream collector
     * @param merger a function to merge the results of the two downstream collectors
     * @return a {@code Collector} which performs the reduction of its input elements
     *         under the two downstream collectors and merges the results
     * @throws IllegalArgumentException if any of {@code downstream1}, {@code downstream2}, or {@code merger} is
     *         {@code null}.
     * @throws NullPointerException if a downstream collector's supplier, accumulator or combiner, or the finisher of one without
     *         {@code IDENTITY_FINISH}, is {@code null}
     */
    public static <T, R1, R2, R> Collector<T, ?, R> teeing(final Collector<? super T, ?, R1> downstream1, final Collector<? super T, ?, R2> downstream2,
            final BiFunction<? super R1, ? super R2, R> merger) throws IllegalArgumentException {
        N.checkArgNotNull(downstream1, cs.downstream1);
        N.checkArgNotNull(downstream2, cs.downstream2);
        N.checkArgNotNull(merger, cs.merger);

        // r156 delegated to java.util.stream.Collectors.teeing, which rejects null collector components at construction
        // with NullPointerException ("downstream1 supplier", ...): MoreCollectors.combine does the same (the finisher of
        // an IDENTITY_FINISH collector is not consulted).
        return MoreCollectors.combine(downstream1, downstream2, merger);
    }

    private static void requireNonNullComponents(final Collector<?, ?, ?> collector, final String name) {
        Objects.requireNonNull(collector.supplier(), name + " supplier");
        Objects.requireNonNull(collector.accumulator(), name + " accumulator");
        Objects.requireNonNull(collector.combiner(), name + " combiner");

        if (!StreamBase.isIdentityFinish(collector)) {
            Objects.requireNonNull(collector.finisher(), name + " finisher");
        }
    }

    /**
     * Extended collector factory providing advanced collectors for multi-value operations.
     *
     * <p>This class extends {@code Collectors} to provide additional collector methods that
     * operate on multiple values or mappers simultaneously. These collectors are particularly
     * useful when you need to perform multiple aggregations on the same stream elements in
     * a single pass, avoiding the need to process the stream multiple times.</p>
     *
     * <p>Key features include:</p>
     * <ul>
     * <li>Multiple summing operations (e.g., summing 2 or 3 different properties at once)</li>
     * <li>Multiple averaging operations with tuple results</li>
     * <li>Combining multiple collectors with custom merging functions</li>
     * </ul>
     *
     * <p>All mapper arguments are required to be non-null and are validated when the
     * collector is created, rather than on the first accumulated element.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate sum of two integer properties in one pass
     * Tuple2<Integer, Integer> result = orders.stream()
     *     .collect(MoreCollectors.summingInt(
     *         Order::getQuantity,
     *         Order::getPrice
     *     ));
     * }</pre>
     *
     * @see Collectors
     */
    public static final class MoreCollectors extends Collectors {
        /**
         * Package-private constructor. {@code MoreCollectors} exposes only static methods and is not
         * meant to be instantiated; this constructor exists solely to prevent instantiation from
         * outside this package.
         */
        MoreCollectors() {
            // Prevent external instantiation.
        }

        /**
         * Returns a {@code Collector} that computes the sum of two integer-valued functions
         * applied to the input elements.
         *
         * <p>This collector applies two different integer mapping functions to each input
         * element and maintains separate sums for each. The result is a tuple containing
         * both sums. This is useful when you need to calculate multiple integer sums from
         * the same stream in a single pass.</p>
         *
         * <p>The collector handles integer overflow by wrapping around as specified by
         * Java's integer arithmetic rules. The tuple of sums is independent of encounter
         * order.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate total price and quantity from orders
         * Tuple2<Integer, Integer> totals = orders.stream()
         *     .collect(MoreCollectors.summingInt(
         *         Order::getPrice,
         *         Order::getQuantity
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first integer property to sum
         * @param secondMapper a function extracting the second integer property to sum
         * @return a {@code Collector} that produces a tuple of the two sums
         * @throws IllegalArgumentException if {@code firstMapper} or {@code secondMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple2<Integer, Integer>> summingInt(final ToIntFunction<? super T> firstMapper,
                final ToIntFunction<? super T> secondMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);

            final BiConsumer<int[], T> accumulator = (a, t) -> {
                a[0] += firstMapper.applyAsInt(t);
                a[1] += secondMapper.applyAsInt(t);
            };

            return create(SummingInt_Supplier_2, accumulator, SummingInt_Combiner_2, SummingInt_Finisher_2, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the sum of three integer-valued functions
         * applied to the input elements.
         *
         * <p>This collector applies three different integer mapping functions to each input
         * element and maintains separate sums for each. The result is a tuple containing
         * all three sums. This is useful when you need to calculate multiple integer sums
         * from the same stream in a single pass.</p>
         *
         * <p>The collector handles integer overflow by wrapping around as specified by
         * Java's integer arithmetic rules. The tuple of sums is independent of encounter
         * order.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate total sales, units, and returns from transactions
         * Tuple3<Integer, Integer, Integer> stats = transactions.stream()
         *     .collect(MoreCollectors.summingInt(
         *         Transaction::getSalesAmount,
         *         Transaction::getUnitsSold,
         *         Transaction::getReturns
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first integer property to sum
         * @param secondMapper a function extracting the second integer property to sum
         * @param thirdMapper a function extracting the third integer property to sum
         * @return a {@code Collector} that produces a tuple of the three sums
         * @throws IllegalArgumentException if any of {@code firstMapper}, {@code secondMapper}, or
         *         {@code thirdMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple3<Integer, Integer, Integer>> summingInt(final ToIntFunction<? super T> firstMapper,
                final ToIntFunction<? super T> secondMapper, final ToIntFunction<? super T> thirdMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);
            N.checkArgNotNull(thirdMapper, cs.thirdMapper);

            final BiConsumer<int[], T> accumulator = (a, t) -> {
                a[0] += firstMapper.applyAsInt(t);
                a[1] += secondMapper.applyAsInt(t);
                a[2] += thirdMapper.applyAsInt(t);
            };

            return create(SummingInt_Supplier_3, accumulator, SummingInt_Combiner_3, SummingInt_Finisher_3, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the sum of two integer-valued functions
         * applied to the input elements, with the results widened to {@code long}.
         *
         * <p>This collector is similar to {@link #summingInt(ToIntFunction, ToIntFunction)}
         * but returns the sums as {@code long} values so totals may exceed the {@code int} range.
         * This is particularly useful when summing values that might exceed the range
         * of {@code int}.</p>
         *
         * <p>Each integer value is widened to {@code long} before addition, and the result is
         * independent of encounter order. The {@code long} sums still wrap on overflow.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate totals that may exceed the int range
         * Tuple2<Long, Long> largeTotals = largeDataset.stream()
         *     .collect(MoreCollectors.summingIntToLong(
         *         Data::getCount,
         *         Data::getValue
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first integer property to sum
         * @param secondMapper a function extracting the second integer property to sum
         * @return a {@code Collector} that produces a tuple of the two sums as longs
         * @throws IllegalArgumentException if {@code firstMapper} or {@code secondMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple2<Long, Long>> summingIntToLong(final ToIntFunction<? super T> firstMapper,
                final ToIntFunction<? super T> secondMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);

            final BiConsumer<long[], T> accumulator = (a, t) -> {
                a[0] += firstMapper.applyAsInt(t);
                a[1] += secondMapper.applyAsInt(t);
            };

            return create(SummingIntToLong_Supplier_2, accumulator, SummingIntToLong_Combiner_2, SummingIntToLong_Finisher_2, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the sum of three integer-valued functions
         * applied to the input elements, with the results widened to {@code long}.
         *
         * <p>This collector is similar to {@link #summingInt(ToIntFunction, ToIntFunction, ToIntFunction)}
         * but returns the sums as {@code long} values so totals may exceed the {@code int} range.
         * This is particularly useful when summing values that might exceed the range
         * of {@code int}.</p>
         *
         * <p>Each integer value is widened to {@code long} before addition, and the result is
         * independent of encounter order. The {@code long} sums still wrap on overflow.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate metrics that may exceed the int range
         * Tuple3<Long, Long, Long> metrics = dataset.stream()
         *     .collect(MoreCollectors.summingIntToLong(
         *         Data::getViews,
         *         Data::getClicks,
         *         Data::getConversions
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first integer property to sum
         * @param secondMapper a function extracting the second integer property to sum
         * @param thirdMapper a function extracting the third integer property to sum
         * @return a {@code Collector} that produces a tuple of the three sums as longs
         * @throws IllegalArgumentException if any of {@code firstMapper}, {@code secondMapper}, or
         *         {@code thirdMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple3<Long, Long, Long>> summingIntToLong(final ToIntFunction<? super T> firstMapper,
                final ToIntFunction<? super T> secondMapper, final ToIntFunction<? super T> thirdMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);
            N.checkArgNotNull(thirdMapper, cs.thirdMapper);

            final BiConsumer<long[], T> accumulator = (a, t) -> {
                a[0] += firstMapper.applyAsInt(t);
                a[1] += secondMapper.applyAsInt(t);
                a[2] += thirdMapper.applyAsInt(t);
            };

            return create(SummingIntToLong_Supplier_3, accumulator, SummingIntToLong_Combiner_3, SummingIntToLong_Finisher_3, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the sum of two long-valued functions
         * applied to the input elements.
         *
         * <p>This collector applies two different long mapping functions to each input
         * element and maintains separate sums for each. The result is a tuple containing
         * both sums. This is useful when you need to calculate multiple long sums from
         * the same stream in a single pass.</p>
         *
         * <p>The collector handles long overflow by wrapping around as specified by
         * Java's long arithmetic rules. The tuple of sums is independent of encounter
         * order.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate total bytes read and written
         * Tuple2<Long, Long> ioStats = files.stream()
         *     .collect(MoreCollectors.summingLong(
         *         File::getBytesRead,
         *         File::getBytesWritten
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first long property to sum
         * @param secondMapper a function extracting the second long property to sum
         * @return a {@code Collector} that produces a tuple of the two sums
         * @throws IllegalArgumentException if {@code firstMapper} or {@code secondMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple2<Long, Long>> summingLong(final ToLongFunction<? super T> firstMapper,
                final ToLongFunction<? super T> secondMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);

            final BiConsumer<long[], T> accumulator = (a, t) -> {
                a[0] += firstMapper.applyAsLong(t);
                a[1] += secondMapper.applyAsLong(t);
            };

            return create(SummingLong_Supplier_2, accumulator, SummingLong_Combiner_2, SummingLong_Finisher_2, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the sum of three long-valued functions
         * applied to the input elements.
         *
         * <p>This collector applies three different long mapping functions to each input
         * element and maintains separate sums for each. The result is a tuple containing
         * all three sums. This is useful when you need to calculate multiple long sums
         * from the same stream in a single pass.</p>
         *
         * <p>The collector handles long overflow by wrapping around as specified by
         * Java's long arithmetic rules. The tuple of sums is independent of encounter
         * order.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate storage metrics
         * Tuple3<Long, Long, Long> storage = servers.stream()
         *     .collect(MoreCollectors.summingLong(
         *         Server::getTotalSpace,
         *         Server::getUsedSpace,
         *         Server::getFreeSpace
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first long property to sum
         * @param secondMapper a function extracting the second long property to sum
         * @param thirdMapper a function extracting the third long property to sum
         * @return a {@code Collector} that produces a tuple of the three sums
         * @throws IllegalArgumentException if any of {@code firstMapper}, {@code secondMapper}, or
         *         {@code thirdMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple3<Long, Long, Long>> summingLong(final ToLongFunction<? super T> firstMapper,
                final ToLongFunction<? super T> secondMapper, final ToLongFunction<? super T> thirdMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);
            N.checkArgNotNull(thirdMapper, cs.thirdMapper);

            final BiConsumer<long[], T> accumulator = (a, t) -> {
                a[0] += firstMapper.applyAsLong(t);
                a[1] += secondMapper.applyAsLong(t);
                a[2] += thirdMapper.applyAsLong(t);
            };

            return create(SummingLong_Supplier_3, accumulator, SummingLong_Combiner_3, SummingLong_Finisher_3, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the sum of two double-valued functions
         * applied to the input elements.
         *
         * <p>This collector applies two different double mapping functions to each input
         * element and maintains separate sums for each. The result is a tuple containing
         * both sums. This is useful when you need to calculate multiple double sums from
         * the same stream in a single pass.</p>
         *
         * <p>The computation is performed in encounter order. Floating-point addition remains
         * order-sensitive even with compensated summation, so the returned collector does not
         * have the {@link Characteristics#UNORDERED UNORDERED} characteristic. Each sum is
         * overflow-safe and lets non-finite values alone decide a non-finite total, as
         * {@link KahanSummation#sum()} does: {@code (MAX_VALUE, MAX_VALUE, -MAX_VALUE)} sums to
         * {@code MAX_VALUE}, and {@code (MAX_VALUE, MAX_VALUE, -Infinity)} to {@code -Infinity}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate total revenue and tax
         * Tuple2<Double, Double> financials = sales.stream()
         *     .collect(MoreCollectors.summingDouble(
         *         Sale::getRevenue,
         *         Sale::getTax
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first double property to sum
         * @param secondMapper a function extracting the second double property to sum
         * @return a {@code Collector} that produces a tuple of the two sums
         * @throws IllegalArgumentException if {@code firstMapper} or {@code secondMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple2<Double, Double>> summingDouble(final ToDoubleFunction<? super T> firstMapper,
                final ToDoubleFunction<? super T> secondMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);

            final BiConsumer<KahanSummation[], T> accumulator = (a, t) -> {
                a[0].add(firstMapper.applyAsDouble(t));
                a[1].add(secondMapper.applyAsDouble(t));
            };

            return create(SummingDouble_Supplier_2, accumulator, SummingDouble_Combiner_2, SummingDouble_Finisher_2, CH_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the sum of three double-valued functions
         * applied to the input elements.
         *
         * <p>This collector applies three different double mapping functions to each input
         * element and maintains separate sums for each. The result is a tuple containing
         * all three sums. This is useful when you need to calculate multiple double sums
         * from the same stream in a single pass.</p>
         *
         * <p>The computation is performed in encounter order. Floating-point addition remains
         * order-sensitive even with compensated summation, so the returned collector does not
         * have the {@link Characteristics#UNORDERED UNORDERED} characteristic. Each sum is
         * overflow-safe and lets non-finite values alone decide a non-finite total, as
         * {@link KahanSummation#sum()} does: {@code (MAX_VALUE, MAX_VALUE, -MAX_VALUE)} sums to
         * {@code MAX_VALUE}, and {@code (MAX_VALUE, MAX_VALUE, -Infinity)} to {@code -Infinity}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate geometric measurements
         * Tuple3<Double, Double, Double> dims = shapes.stream()
         *     .collect(MoreCollectors.summingDouble(
         *         Shape::getArea,
         *         Shape::getPerimeter,
         *         Shape::getVolume
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first double property to sum
         * @param secondMapper a function extracting the second double property to sum
         * @param thirdMapper a function extracting the third double property to sum
         * @return a {@code Collector} that produces a tuple of the three sums
         * @throws IllegalArgumentException if any of {@code firstMapper}, {@code secondMapper}, or
         *         {@code thirdMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple3<Double, Double, Double>> summingDouble(final ToDoubleFunction<? super T> firstMapper,
                final ToDoubleFunction<? super T> secondMapper, final ToDoubleFunction<? super T> thirdMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);
            N.checkArgNotNull(thirdMapper, cs.thirdMapper);

            final BiConsumer<KahanSummation[], T> accumulator = (a, t) -> {
                a[0].add(firstMapper.applyAsDouble(t));
                a[1].add(secondMapper.applyAsDouble(t));
                a[2].add(thirdMapper.applyAsDouble(t));
            };

            return create(SummingDouble_Supplier_3, accumulator, SummingDouble_Combiner_3, SummingDouble_Finisher_3, CH_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the sum of two {@code BigInteger}-valued
         * functions applied to the input elements.
         *
         * <p>This collector maintains arbitrary precision throughout the calculation,
         * making it suitable for very large integer values that exceed the range of
         * primitive types. The result is a tuple containing both sums. Null values
         * returned by the mapping functions will cause a NullPointerException.</p>
         *
         * <p>The result is independent of encounter order. {@code BigInteger} arithmetic is
         * exact and does not overflow.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate large cryptographic values
         * Tuple2<BigInteger, BigInteger> crypto = keys.stream()
         *     .collect(MoreCollectors.summingBigInteger(
         *         Key::getPublicExponent,
         *         Key::getPrivateExponent
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first BigInteger property to sum
         * @param secondMapper a function extracting the second BigInteger property to sum
         * @return a {@code Collector} that produces a tuple of the two sums
         * @throws IllegalArgumentException if {@code firstMapper} or {@code secondMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple2<BigInteger, BigInteger>> summingBigInteger(final Function<? super T, BigInteger> firstMapper,
                final Function<? super T, BigInteger> secondMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);

            final BiConsumer<BigInteger[], T> accumulator = (a, t) -> {
                final BigInteger v1 = Objects.requireNonNull(firstMapper.apply(t), "firstMapper returned null");
                final BigInteger v2 = Objects.requireNonNull(secondMapper.apply(t), "secondMapper returned null");
                a[0] = a[0].add(v1);
                a[1] = a[1].add(v2);
            };

            return create(SummingBigInteger_Supplier_2, accumulator, SummingBigInteger_Combiner_2, SummingBigInteger_Finisher_2, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the sum of three {@code BigInteger}-valued
         * functions applied to the input elements.
         *
         * <p>This collector maintains arbitrary precision throughout the calculation,
         * making it suitable for very large integer values that exceed the range of
         * primitive types. The result is a tuple containing all three sums. Null values
         * returned by the mapping functions will cause a NullPointerException.</p>
         *
         * <p>The result is independent of encounter order. {@code BigInteger} arithmetic is
         * exact and does not overflow.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate blockchain statistics
         * Tuple3<BigInteger, BigInteger, BigInteger> blockchain = blocks.stream()
         *     .collect(MoreCollectors.summingBigInteger(
         *         Block::getDifficulty,
         *         Block::getReward,
         *         Block::getGasUsed
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first BigInteger property to sum
         * @param secondMapper a function extracting the second BigInteger property to sum
         * @param thirdMapper a function extracting the third BigInteger property to sum
         * @return a {@code Collector} that produces a tuple of the three sums
         * @throws IllegalArgumentException if any of {@code firstMapper}, {@code secondMapper}, or
         *         {@code thirdMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple3<BigInteger, BigInteger, BigInteger>> summingBigInteger(final Function<? super T, BigInteger> firstMapper,
                final Function<? super T, BigInteger> secondMapper, final Function<? super T, BigInteger> thirdMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);
            N.checkArgNotNull(thirdMapper, cs.thirdMapper);

            final BiConsumer<BigInteger[], T> accumulator = (a, t) -> {
                final BigInteger v1 = Objects.requireNonNull(firstMapper.apply(t), "firstMapper returned null");
                final BigInteger v2 = Objects.requireNonNull(secondMapper.apply(t), "secondMapper returned null");
                final BigInteger v3 = Objects.requireNonNull(thirdMapper.apply(t), "thirdMapper returned null");
                a[0] = a[0].add(v1);
                a[1] = a[1].add(v2);
                a[2] = a[2].add(v3);
            };

            return create(SummingBigInteger_Supplier_3, accumulator, SummingBigInteger_Combiner_3, SummingBigInteger_Finisher_3, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the sum of two {@code BigDecimal}-valued
         * functions applied to the input elements.
         *
         * <p>This collector maintains arbitrary precision decimal arithmetic throughout
         * the calculation, making it suitable for financial and scientific calculations
         * requiring exact decimal representation. The result is a tuple containing both
         * sums. Null values returned by the mapping functions will cause a NullPointerException.</p>
         *
         * <p>The result is independent of encounter order. {@code BigDecimal} addition is exact
         * and preserves all decimal places.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate financial totals with exact precision
         * Tuple2<BigDecimal, BigDecimal> totals = invoices.stream()
         *     .collect(MoreCollectors.summingBigDecimal(
         *         Invoice::getSubtotal,
         *         Invoice::getTaxAmount
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first BigDecimal property to sum
         * @param secondMapper a function extracting the second BigDecimal property to sum
         * @return a {@code Collector} that produces a tuple of the two sums
         * @throws IllegalArgumentException if {@code firstMapper} or {@code secondMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple2<BigDecimal, BigDecimal>> summingBigDecimal(final Function<? super T, BigDecimal> firstMapper,
                final Function<? super T, BigDecimal> secondMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);

            final BiConsumer<BigDecimal[], T> accumulator = (a, t) -> {
                final BigDecimal v1 = Objects.requireNonNull(firstMapper.apply(t), "firstMapper returned null");
                final BigDecimal v2 = Objects.requireNonNull(secondMapper.apply(t), "secondMapper returned null");
                a[0] = a[0].add(v1);
                a[1] = a[1].add(v2);
            };

            return create(SummingBigDecimal_Supplier_2, accumulator, SummingBigDecimal_Combiner_2, SummingBigDecimal_Finisher_2, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the sum of three {@code BigDecimal}-valued
         * functions applied to the input elements.
         *
         * <p>This collector maintains arbitrary precision decimal arithmetic throughout
         * the calculation, making it suitable for financial and scientific calculations
         * requiring exact decimal representation. The result is a tuple containing all
         * three sums. Null values returned by the mapping functions will cause a
         * NullPointerException.</p>
         *
         * <p>The result is independent of encounter order. {@code BigDecimal} addition is exact
         * and preserves all decimal places.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate currency conversions with precision
         * Tuple3<BigDecimal, BigDecimal, BigDecimal> currencies = exchanges.stream()
         *     .collect(MoreCollectors.summingBigDecimal(
         *         Exchange::getUsdAmount,
         *         Exchange::getEurAmount,
         *         Exchange::getGbpAmount
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first BigDecimal property to sum
         * @param secondMapper a function extracting the second BigDecimal property to sum
         * @param thirdMapper a function extracting the third BigDecimal property to sum
         * @return a {@code Collector} that produces a tuple of the three sums
         * @throws IllegalArgumentException if any of {@code firstMapper}, {@code secondMapper}, or
         *         {@code thirdMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple3<BigDecimal, BigDecimal, BigDecimal>> summingBigDecimal(final Function<? super T, BigDecimal> firstMapper,
                final Function<? super T, BigDecimal> secondMapper, final Function<? super T, BigDecimal> thirdMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);
            N.checkArgNotNull(thirdMapper, cs.thirdMapper);

            final BiConsumer<BigDecimal[], T> accumulator = (a, t) -> {
                final BigDecimal v1 = Objects.requireNonNull(firstMapper.apply(t), "firstMapper returned null");
                final BigDecimal v2 = Objects.requireNonNull(secondMapper.apply(t), "secondMapper returned null");
                final BigDecimal v3 = Objects.requireNonNull(thirdMapper.apply(t), "thirdMapper returned null");
                a[0] = a[0].add(v1);
                a[1] = a[1].add(v2);
                a[2] = a[2].add(v3);
            };

            return create(SummingBigDecimal_Supplier_3, accumulator, SummingBigDecimal_Combiner_3, SummingBigDecimal_Finisher_3, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the arithmetic mean of two integer-valued
         * functions applied to the input elements.
         *
         * <p>This collector calculates the average of values extracted by two different
         * mapping functions from each element. It accumulates one sum per column and a single
         * element count shared by all columns in {@code long} values and performs the final
         * division in {@code double}. If no
         * elements are collected, both averages are 0.0.</p>
         *
         * <p>The running sums and the shared count use Java {@code long} arithmetic and therefore
         * wrap on overflow. A wrapped nonzero count is used in the division; if the count wraps to
         * zero, every average is 0.0, as for an empty input.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate average age and salary
         * Tuple2<Double, Double> averages = employees.stream()
         *     .collect(MoreCollectors.averagingInt(
         *         Employee::getAge,
         *         Employee::getSalary
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first integer property to average
         * @param secondMapper a function extracting the second integer property to average
         * @return a {@code Collector} that produces a tuple of the two averages
         * @throws IllegalArgumentException if {@code firstMapper} or {@code secondMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple2<Double, Double>> averagingInt(final ToIntFunction<? super T> firstMapper,
                final ToIntFunction<? super T> secondMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);

            final BiConsumer<long[], T> accumulator = (a, t) -> {
                a[0] += firstMapper.applyAsInt(t);
                a[1] += secondMapper.applyAsInt(t);
                a[2] += 1;
            };

            return create(AveragingInt_Supplier_2, accumulator, AveragingInt_Combiner_2, AveragingInt_Finisher_2, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the arithmetic mean of three integer-valued
         * functions applied to the input elements.
         *
         * <p>This collector calculates the average of values extracted by three different
         * mapping functions from each element. It accumulates one sum per column and a single
         * element count shared by all columns in {@code long} values and performs the final
         * division in {@code double}. If no
         * elements are collected, all averages are 0.0.</p>
         *
         * <p>The running sums and the shared count use Java {@code long} arithmetic and therefore
         * wrap on overflow. A wrapped nonzero count is used in the division; if the count wraps to
         * zero, every average is 0.0, as for an empty input.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate average scores
         * Tuple3<Double, Double, Double> avgScores = students.stream()
         *     .collect(MoreCollectors.averagingInt(
         *         Student::getMathScore,
         *         Student::getScienceScore,
         *         Student::getEnglishScore
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first integer property to average
         * @param secondMapper a function extracting the second integer property to average
         * @param thirdMapper a function extracting the third integer property to average
         * @return a {@code Collector} that produces a tuple of the three averages
         * @throws IllegalArgumentException if any of {@code firstMapper}, {@code secondMapper}, or
         *         {@code thirdMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple3<Double, Double, Double>> averagingInt(final ToIntFunction<? super T> firstMapper,
                final ToIntFunction<? super T> secondMapper, final ToIntFunction<? super T> thirdMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);
            N.checkArgNotNull(thirdMapper, cs.thirdMapper);

            final BiConsumer<long[], T> accumulator = (a, t) -> {
                a[0] += firstMapper.applyAsInt(t);
                a[1] += secondMapper.applyAsInt(t);
                a[2] += thirdMapper.applyAsInt(t);
                a[3] += 1;
            };

            return create(AveragingInt_Supplier_3, accumulator, AveragingInt_Combiner_3, AveragingInt_Finisher_3, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the arithmetic mean of two long-valued
         * functions applied to the input elements.
         *
         * <p>This collector calculates the average of values extracted by two different
         * mapping functions from each element. The averages are computed using double
         * arithmetic to handle the division. If no elements are collected, both averages
         * will be 0.0.</p>
         *
         * <p>The computation maintains one running sum per column and a single element count
         * shared by all columns, converting to averages only in the final step. Both use
         * {@code long} arithmetic and therefore wrap on overflow. A wrapped nonzero count is used
         * in the division; if the count wraps to zero, every average is {@code 0.0}, as for an
         * empty input. For example, averaging
         * {@code Long.MAX_VALUE} and {@code 1} in one column gives {@code -4.611686018427388E18} (the sum wraps to
         * {@code Long.MIN_VALUE}); use {@link Stream#averageLong(java.util.function.ToLongFunction)} per column for an
         * exact, overflow-safe average.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate average file sizes
         * Tuple2<Double, Double> avgSizes = files.stream()
         *     .collect(MoreCollectors.averagingLong(
         *         File::getOriginalSize,
         *         File::getCompressedSize
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first long property to average
         * @param secondMapper a function extracting the second long property to average
         * @return a {@code Collector} that produces a tuple of the two averages
         * @throws IllegalArgumentException if {@code firstMapper} or {@code secondMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple2<Double, Double>> averagingLong(final ToLongFunction<? super T> firstMapper,
                final ToLongFunction<? super T> secondMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);

            final BiConsumer<long[], T> accumulator = (a, t) -> {
                a[0] += firstMapper.applyAsLong(t);
                a[1] += secondMapper.applyAsLong(t);
                a[2] += 1;
            };

            return create(AveragingLong_Supplier_2, accumulator, AveragingLong_Combiner_2, AveragingLong_Finisher_2, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the arithmetic mean of three long-valued
         * functions applied to the input elements.
         *
         * <p>This collector calculates the average of values extracted by three different
         * mapping functions from each element. The averages are computed using double
         * arithmetic to handle the division. If no elements are collected, all averages
         * will be 0.0.</p>
         *
         * <p>The computation maintains one running sum per column and a single element count
         * shared by all columns, converting to averages only in the final step. Both use
         * {@code long} arithmetic and therefore wrap on overflow. A wrapped nonzero count is used
         * in the division; if the count wraps to zero, every average is {@code 0.0}, as for an
         * empty input. For example, averaging
         * {@code Long.MAX_VALUE} and {@code 1} in one column gives {@code -4.611686018427388E18} (the sum wraps to
         * {@code Long.MIN_VALUE}); use {@link Stream#averageLong(java.util.function.ToLongFunction)} per column for an
         * exact, overflow-safe average.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate average network metrics
         * Tuple3<Double, Double, Double> avgMetrics = connections.stream()
         *     .collect(MoreCollectors.averagingLong(
         *         Connection::getBytesReceived,
         *         Connection::getBytesSent,
         *         Connection::getLatencyNanos
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first long property to average
         * @param secondMapper a function extracting the second long property to average
         * @param thirdMapper a function extracting the third long property to average
         * @return a {@code Collector} that produces a tuple of the three averages
         * @throws IllegalArgumentException if any of {@code firstMapper}, {@code secondMapper}, or
         *         {@code thirdMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple3<Double, Double, Double>> averagingLong(final ToLongFunction<? super T> firstMapper,
                final ToLongFunction<? super T> secondMapper, final ToLongFunction<? super T> thirdMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);
            N.checkArgNotNull(thirdMapper, cs.thirdMapper);

            final BiConsumer<long[], T> accumulator = (a, t) -> {
                a[0] += firstMapper.applyAsLong(t);
                a[1] += secondMapper.applyAsLong(t);
                a[2] += thirdMapper.applyAsLong(t);
                a[3] += 1;
            };

            return create(AveragingLong_Supplier_3, accumulator, AveragingLong_Combiner_3, AveragingLong_Finisher_3, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the arithmetic mean of two double-valued
         * functions applied to the input elements.
         *
         * <p>This collector calculates the average of values extracted by two different
         * mapping functions from each element. The averages are computed using double
         * arithmetic to handle the division. If no elements are collected, both averages
         * will be 0.0.</p>
         *
         * <p>The computation uses Kahan summation for improved numerical accuracy.
         * Floating-point addition remains order-sensitive even with compensated summation,
         * so the returned collector does not have the
         * {@link Characteristics#UNORDERED UNORDERED} characteristic.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate average temperatures
         * Tuple2<Double, Double> avgTemps = readings.stream()
         *     .collect(MoreCollectors.averagingDouble(
         *         Reading::getIndoorTemp,
         *         Reading::getOutdoorTemp
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first double property to average
         * @param secondMapper a function extracting the second double property to average
         * @return a {@code Collector} that produces a tuple of the two averages
         * @throws IllegalArgumentException if {@code firstMapper} or {@code secondMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple2<Double, Double>> averagingDouble(final ToDoubleFunction<? super T> firstMapper,
                final ToDoubleFunction<? super T> secondMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);

            final BiConsumer<KahanSummation[], T> accumulator = (a, t) -> {
                a[0].add(firstMapper.applyAsDouble(t));
                a[1].add(secondMapper.applyAsDouble(t));
            };

            return create(AveragingDouble_Supplier_2, accumulator, AveragingDouble_Combiner_2, AveragingDouble_Finisher_2, CH_NOID);
        }

        /**
         * Returns a {@code Collector} that computes the arithmetic mean of three double-valued
         * functions applied to the input elements.
         *
         * <p>This collector calculates the average of values extracted by three different
         * mapping functions from each element. The averages are computed using double
         * arithmetic to handle the division. If no elements are collected, all averages
         * will be 0.0.</p>
         *
         * <p>The computation uses Kahan summation for improved numerical accuracy.
         * Floating-point addition remains order-sensitive even with compensated summation,
         * so the returned collector does not have the
         * {@link Characteristics#UNORDERED UNORDERED} characteristic.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate average sensor readings
         * Tuple3<Double, Double, Double> avgReadings = sensors.stream()
         *     .collect(MoreCollectors.averagingDouble(
         *         Sensor::getPressure,
         *         Sensor::getHumidity,
         *         Sensor::getVoltage
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first double property to average
         * @param secondMapper a function extracting the second double property to average
         * @param thirdMapper a function extracting the third double property to average
         * @return a {@code Collector} that produces a tuple of the three averages
         * @throws IllegalArgumentException if any of {@code firstMapper}, {@code secondMapper}, or
         *         {@code thirdMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple3<Double, Double, Double>> averagingDouble(final ToDoubleFunction<? super T> firstMapper,
                final ToDoubleFunction<? super T> secondMapper, final ToDoubleFunction<? super T> thirdMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);
            N.checkArgNotNull(thirdMapper, cs.thirdMapper);

            final BiConsumer<KahanSummation[], T> accumulator = (a, t) -> {
                a[0].add(firstMapper.applyAsDouble(t));
                a[1].add(secondMapper.applyAsDouble(t));
                a[2].add(thirdMapper.applyAsDouble(t));
            };

            return create(AveragingDouble_Supplier_3, accumulator, AveragingDouble_Combiner_3, AveragingDouble_Finisher_3, CH_NOID);
        }

        /**
         * Returns a {@code Collector} that calculates the average of {@code BigInteger} values
         * extracted by two mapping functions from the input elements.
         *
         * <p>This collector is useful when you need to compute averages of very large integer
         * values that might exceed the range of primitive types. The collector accumulates
         * the sum of values from each mapper and counts the elements, then computes the
         * average as {@code BigDecimal} values with {@link MathContext#DECIMAL128} precision.</p>
         *
         * <p>The returned collector produces a {@code Tuple2} containing the averages of
         * the values extracted by each mapper function. Each average is calculated as
         * the sum divided by the count of elements.
         * If no elements are collected, all averages will be {@code BigDecimal.ZERO}.</p>
         *
         * <p>The element count (one count shared by all columns) is stored in a {@code long} and can
         * wrap on overflow. A wrapped nonzero count is used as the divisor; if it wraps to zero, every
         * average is treated like an empty input.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate average of price and quantity for large values
         * Tuple2<BigDecimal, BigDecimal> averages = orders.stream()
         *     .collect(MoreCollectors.averagingBigInteger(
         *         order -> order.getPrice(),
         *         order -> order.getQuantity()
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first {@code BigInteger} value from an element
         * @param secondMapper a function extracting the second {@code BigInteger} value from an element
         * @return a {@code Collector} which calculates the averages of the extracted values
         *         as a {@code Tuple2<BigDecimal, BigDecimal>}
         * @throws IllegalArgumentException if {@code firstMapper} or {@code secondMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple2<BigDecimal, BigDecimal>> averagingBigInteger(final Function<? super T, BigInteger> firstMapper,
                final Function<? super T, BigInteger> secondMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);

            final BiConsumer<BigIntegerAverageHolder2, T> accumulator = (a, t) -> {
                final BigInteger v1 = Objects.requireNonNull(firstMapper.apply(t), "firstMapper returned null");
                final BigInteger v2 = Objects.requireNonNull(secondMapper.apply(t), "secondMapper returned null");
                a.sum1 = a.sum1.add(v1);
                a.sum2 = a.sum2.add(v2);
                a.count++;
            };

            return create(AveragingBigInteger_Supplier_2, accumulator, AveragingBigInteger_Combiner_2, AveragingBigInteger_Finisher_2, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that calculates the average of {@code BigInteger} values
         * extracted by three mapping functions from the input elements.
         *
         * <p>This collector is useful when you need to compute averages of very large integer
         * values for multiple properties simultaneously. The collector accumulates the sum of
         * values from each mapper and counts the elements, then computes the averages as
         * {@code BigDecimal} values with {@link MathContext#DECIMAL128} precision.</p>
         *
         * <p>The returned collector produces a {@code Tuple3} containing the averages of
         * the values extracted by each mapper function. Each average is calculated as
         * the sum divided by the count of elements.
         * If no elements are collected, all averages will be {@code BigDecimal.ZERO}.</p>
         *
         * <p>The element count (one count shared by all columns) is stored in a {@code long} and can
         * wrap on overflow. A wrapped nonzero count is used as the divisor; if it wraps to zero, every
         * average is treated like an empty input.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate average of price, quantity, and discount for large values
         * Tuple3<BigDecimal, BigDecimal, BigDecimal> averages = orders.stream()
         *     .collect(MoreCollectors.averagingBigInteger(
         *         order -> order.getPrice(),
         *         order -> order.getQuantity(),
         *         order -> order.getDiscount()
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first {@code BigInteger} value from an element
         * @param secondMapper a function extracting the second {@code BigInteger} value from an element
         * @param thirdMapper a function extracting the third {@code BigInteger} value from an element
         * @return a {@code Collector} which calculates the averages of the extracted values
         *         as a {@code Tuple3<BigDecimal, BigDecimal, BigDecimal>}
         * @throws IllegalArgumentException if any of {@code firstMapper}, {@code secondMapper}, or
         *         {@code thirdMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple3<BigDecimal, BigDecimal, BigDecimal>> averagingBigInteger(final Function<? super T, BigInteger> firstMapper,
                final Function<? super T, BigInteger> secondMapper, final Function<? super T, BigInteger> thirdMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);
            N.checkArgNotNull(thirdMapper, cs.thirdMapper);

            final BiConsumer<BigIntegerAverageHolder3, T> accumulator = (a, t) -> {
                final BigInteger v1 = Objects.requireNonNull(firstMapper.apply(t), "firstMapper returned null");
                final BigInteger v2 = Objects.requireNonNull(secondMapper.apply(t), "secondMapper returned null");
                final BigInteger v3 = Objects.requireNonNull(thirdMapper.apply(t), "thirdMapper returned null");
                a.sum1 = a.sum1.add(v1);
                a.sum2 = a.sum2.add(v2);
                a.sum3 = a.sum3.add(v3);
                a.count++;
            };

            return create(AveragingBigInteger_Supplier_3, accumulator, AveragingBigInteger_Combiner_3, AveragingBigInteger_Finisher_3, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that calculates the average of {@code BigDecimal} values
         * extracted by two mapping functions from the input elements.
         *
         * <p>This collector is useful when you need to compute averages of decimal values
         * without binary floating-point conversion. The collector accumulates the sum of values from each
         * mapper and counts the elements, then computes the averages with
         * {@link MathContext#DECIMAL128} precision.</p>
         *
         * <p>The returned collector produces a {@code Tuple2} containing the averages of
         * the values extracted by each mapper function. Each average is calculated as
         * the sum divided by the count of elements using {@code BigDecimal} arithmetic.
         * If no elements are collected, all averages will be {@code BigDecimal.ZERO}.</p>
         *
         * <p>The element count (one count shared by all columns) is stored in a {@code long} and can
         * wrap on overflow. A wrapped nonzero count is used as the divisor; if it wraps to zero, every
         * average is treated like an empty input.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate average of price and tax amount with high precision
         * Tuple2<BigDecimal, BigDecimal> averages = transactions.stream()
         *     .collect(MoreCollectors.averagingBigDecimal(
         *         trans -> trans.getPrice(),
         *         trans -> trans.getTaxAmount()
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first {@code BigDecimal} value from an element
         * @param secondMapper a function extracting the second {@code BigDecimal} value from an element
         * @return a {@code Collector} which calculates the averages of the extracted values
         *         as a {@code Tuple2<BigDecimal, BigDecimal>}
         * @throws IllegalArgumentException if {@code firstMapper} or {@code secondMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple2<BigDecimal, BigDecimal>> averagingBigDecimal(final Function<? super T, BigDecimal> firstMapper,
                final Function<? super T, BigDecimal> secondMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);

            final BiConsumer<BigDecimalAverageHolder2, T> accumulator = (a, t) -> {
                final BigDecimal v1 = Objects.requireNonNull(firstMapper.apply(t), "firstMapper returned null");
                final BigDecimal v2 = Objects.requireNonNull(secondMapper.apply(t), "secondMapper returned null");
                a.sum1 = a.sum1.add(v1);
                a.sum2 = a.sum2.add(v2);
                a.count++;
            };

            return create(AveragingBigDecimal_Supplier_2, accumulator, AveragingBigDecimal_Combiner_2, AveragingBigDecimal_Finisher_2, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that calculates the average of {@code BigDecimal} values
         * extracted by three mapping functions from the input elements.
         *
         * <p>This collector is useful when you need to compute averages of decimal values
         * for multiple properties simultaneously. The collector accumulates the sum of values
         * from each mapper and counts the elements, then computes the averages with
         * {@link MathContext#DECIMAL128} precision.</p>
         *
         * <p>The returned collector produces a {@code Tuple3} containing the averages of
         * the values extracted by each mapper function. Each average is calculated as
         * the sum divided by the count of elements using {@code BigDecimal} arithmetic.
         * If no elements are collected, all averages will be {@code BigDecimal.ZERO}.</p>
         *
         * <p>The element count (one count shared by all columns) is stored in a {@code long} and can
         * wrap on overflow. A wrapped nonzero count is used as the divisor; if it wraps to zero, every
         * average is treated like an empty input.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate average of price, tax, and shipping cost with high precision
         * Tuple3<BigDecimal, BigDecimal, BigDecimal> averages = orders.stream()
         *     .collect(MoreCollectors.averagingBigDecimal(
         *         order -> order.getPrice(),
         *         order -> order.getTax(),
         *         order -> order.getShippingCost()
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param firstMapper a function extracting the first {@code BigDecimal} value from an element
         * @param secondMapper a function extracting the second {@code BigDecimal} value from an element
         * @param thirdMapper a function extracting the third {@code BigDecimal} value from an element
         * @return a {@code Collector} which calculates the averages of the extracted values
         *         as a {@code Tuple3<BigDecimal, BigDecimal, BigDecimal>}
         * @throws IllegalArgumentException if any of {@code firstMapper}, {@code secondMapper}, or
         *         {@code thirdMapper} is {@code null}.
         */
        public static <T> Collector<T, ?, Tuple3<BigDecimal, BigDecimal, BigDecimal>> averagingBigDecimal(final Function<? super T, BigDecimal> firstMapper,
                final Function<? super T, BigDecimal> secondMapper, final Function<? super T, BigDecimal> thirdMapper) throws IllegalArgumentException {
            N.checkArgNotNull(firstMapper, cs.firstMapper);
            N.checkArgNotNull(secondMapper, cs.secondMapper);
            N.checkArgNotNull(thirdMapper, cs.thirdMapper);

            final BiConsumer<BigDecimalAverageHolder3, T> accumulator = (a, t) -> {
                final BigDecimal v1 = Objects.requireNonNull(firstMapper.apply(t), "firstMapper returned null");
                final BigDecimal v2 = Objects.requireNonNull(secondMapper.apply(t), "secondMapper returned null");
                final BigDecimal v3 = Objects.requireNonNull(thirdMapper.apply(t), "thirdMapper returned null");
                a.sum1 = a.sum1.add(v1);
                a.sum2 = a.sum2.add(v2);
                a.sum3 = a.sum3.add(v3);
                a.count++;
            };

            return create(AveragingBigDecimal_Supplier_3, accumulator, AveragingBigDecimal_Combiner_3, AveragingBigDecimal_Finisher_3, CH_UNORDERED_NOID);
        }

        /**
         * Returns a {@code Collector} that combines the results of two component collectors
         * into a {@code Tuple2}.
         *
         * <p>This collector is useful when you need to perform two different collection
         * operations on the same stream of elements in a single pass. Each element is
         * processed by both component collectors, and their final results are combined
         * into a tuple.</p>
         *
         * <p>The returned collector forwards elements to both component collectors and
         * combines their results using {@code Tuple.of()}. The characteristics of the
         * returned collector are the intersection of the characteristics of the two
         * component collectors, excluding {@code IDENTITY_FINISH}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Count elements and calculate sum in one pass
         * Tuple2<Long, Integer> result = Stream.of(1, 2, 3, 4, 5)
         *     .collect(MoreCollectors.combine(
         *         Collectors.counting(),
         *         Collectors.summingInt(i -> i)
         *     ));
         * // result._1 = 5L (count), result._2 = 15 (sum)
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param <R1> the result type of the first component collector
         * @param <R2> the result type of the second component collector
         * @param downstream1 the first component collector
         * @param downstream2 the second component collector
         * @return a {@code Collector} which combines the results of two component collectors
         *         into a {@code Tuple2<R1, R2>}
         * @throws IllegalArgumentException if {@code downstream1} or {@code downstream2} is {@code null}.
         * @throws NullPointerException if a downstream collector's supplier, accumulator or combiner, or the finisher of one without
         *         {@code IDENTITY_FINISH}, is {@code null}
         */
        public static <T, R1, R2> Collector<T, ?, Tuple2<R1, R2>> combine(final Collector<? super T, ?, R1> downstream1,
                final Collector<? super T, ?, R2> downstream2) throws IllegalArgumentException {
            return combine(downstream1, downstream2, Tuple::of);
        }

        /**
         * Returns a {@code Collector} that combines the results of three component collectors
         * into a {@code Tuple3}.
         *
         * <p>This collector is useful when you need to perform three different collection
         * operations on the same stream of elements in a single pass. Each element is
         * processed by all three component collectors, and their final results are
         * combined into a tuple.</p>
         *
         * <p>The returned collector forwards elements to all component collectors and
         * combines their results using {@code Tuple.of()}. The characteristics of the
         * returned collector are the intersection of the characteristics of all three
         * component collectors, excluding {@code IDENTITY_FINISH}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Count, sum, and find max in one pass
         * Tuple3<Long, Integer, Optional<Integer>> result = Stream.of(1, 2, 3, 4, 5)
         *     .collect(MoreCollectors.combine(
         *         Collectors.counting(),
         *         Collectors.summingInt(i -> i),
         *         Collectors.maxBy(i -> i)
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param <R1> the result type of the first component collector
         * @param <R2> the result type of the second component collector
         * @param <R3> the result type of the third component collector
         * @param downstream1 the first component collector
         * @param downstream2 the second component collector
         * @param downstream3 the third component collector
         * @return a {@code Collector} which combines the results of three component collectors
         *         into a {@code Tuple3<R1, R2, R3>}
         * @throws IllegalArgumentException if any of {@code downstream1}, {@code downstream2}, or {@code downstream3} is {@code null}.
         * @throws NullPointerException if a downstream collector's supplier, accumulator or combiner, or the finisher of one without
         *         {@code IDENTITY_FINISH}, is {@code null}
         */
        public static <T, R1, R2, R3> Collector<T, ?, Tuple3<R1, R2, R3>> combine(final Collector<? super T, ?, R1> downstream1,
                final Collector<? super T, ?, R2> downstream2, final Collector<? super T, ?, R3> downstream3) throws IllegalArgumentException {
            return combine(downstream1, downstream2, downstream3, Tuple::of);
        }

        /**
         * Returns a {@code Collector} that combines the results of four component collectors
         * into a {@code Tuple4}.
         *
         * <p>This collector is useful when you need to perform four different collection
         * operations on the same stream of elements in a single pass. Each element is
         * processed by all four component collectors, and their final results are
         * combined into a tuple.</p>
         *
         * <p>The returned collector forwards elements to all component collectors and
         * combines their results using {@code Tuple.of()}. The characteristics of the
         * returned collector are the intersection of the characteristics of all four
         * component collectors, excluding {@code IDENTITY_FINISH}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Multiple statistics in one pass
         * Tuple4<Long, Integer, Optional<Integer>, Double> stats =
         *     Stream.of(1, 2, 3, 4, 5)
         *         .collect(MoreCollectors.combine(
         *             Collectors.counting(),
         *             Collectors.summingInt(i -> i),
         *             Collectors.maxBy(i -> i),
         *             Collectors.averagingInt(i -> i)
         *         ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param <R1> the result type of the first component collector
         * @param <R2> the result type of the second component collector
         * @param <R3> the result type of the third component collector
         * @param <R4> the result type of the fourth component collector
         * @param downstream1 the first component collector
         * @param downstream2 the second component collector
         * @param downstream3 the third component collector
         * @param downstream4 the fourth component collector
         * @return a {@code Collector} which combines the results of four component collectors
         *         into a {@code Tuple4<R1, R2, R3, R4>}
         * @throws IllegalArgumentException if any of {@code downstream1}, {@code downstream2}, {@code downstream3}, or
         *         {@code downstream4} is {@code null}.
         * @throws NullPointerException if a downstream collector's supplier, accumulator or combiner, or the finisher of one without
         *         {@code IDENTITY_FINISH}, is {@code null}
         */
        public static <T, R1, R2, R3, R4> Collector<T, ?, Tuple4<R1, R2, R3, R4>> combine(final Collector<? super T, ?, R1> downstream1,
                final Collector<? super T, ?, R2> downstream2, final Collector<? super T, ?, R3> downstream3, final Collector<? super T, ?, R4> downstream4)
                throws IllegalArgumentException {
            return combine(downstream1, downstream2, downstream3, downstream4, Tuple::of);
        }

        /**
         * Returns a {@code Collector} that combines the results of five component collectors
         * into a {@code Tuple5}.
         *
         * <p>This collector is useful when you need to perform five different collection
         * operations on the same stream of elements in a single pass. Each element is
         * processed by all five component collectors, and their final results are
         * combined into a tuple.</p>
         *
         * <p>The returned collector forwards elements to all component collectors and
         * combines their results using {@code Tuple.of()}. The characteristics of the
         * returned collector are the intersection of the characteristics of all five
         * component collectors, excluding {@code IDENTITY_FINISH}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Comprehensive statistics in one pass
         * Tuple5<Long, Integer, Optional<Integer>, Optional<Integer>, Double> stats =
         *     Stream.of(1, 2, 3, 4, 5)
         *         .collect(MoreCollectors.combine(
         *             Collectors.counting(),
         *             Collectors.summingInt(i -> i),
         *             Collectors.minBy(i -> i),
         *             Collectors.maxBy(i -> i),
         *             Collectors.averagingInt(i -> i)
         *         ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param <R1> the result type of the first component collector
         * @param <R2> the result type of the second component collector
         * @param <R3> the result type of the third component collector
         * @param <R4> the result type of the fourth component collector
         * @param <R5> the result type of the fifth component collector
         * @param downstream1 the first component collector
         * @param downstream2 the second component collector
         * @param downstream3 the third component collector
         * @param downstream4 the fourth component collector
         * @param downstream5 the fifth component collector
         * @return a {@code Collector} which combines the results of five component collectors
         *         into a {@code Tuple5<R1, R2, R3, R4, R5>}
         * @throws IllegalArgumentException if any of {@code downstream1}, {@code downstream2}, {@code downstream3}, {@code downstream4}, or
         *         {@code downstream5} is {@code null}.
         * @throws NullPointerException if a downstream collector's supplier, accumulator or combiner, or the finisher of one without
         *         {@code IDENTITY_FINISH}, is {@code null}
         */
        public static <T, R1, R2, R3, R4, R5> Collector<T, ?, Tuple5<R1, R2, R3, R4, R5>> combine(final Collector<? super T, ?, R1> downstream1,
                final Collector<? super T, ?, R2> downstream2, final Collector<? super T, ?, R3> downstream3, final Collector<? super T, ?, R4> downstream4,
                final Collector<? super T, ?, R5> downstream5) throws IllegalArgumentException {
            N.checkArgNotNull(downstream1, cs.downstream1); //NOSONAR
            N.checkArgNotNull(downstream2, cs.downstream2); //NOSONAR
            N.checkArgNotNull(downstream3, cs.downstream3); //NOSONAR
            N.checkArgNotNull(downstream4, cs.downstream4); //NOSONAR
            N.checkArgNotNull(downstream5, cs.downstream5); //NOSONAR

            final List<Collector<? super T, ?, ?>> downstreams = Array.asList(downstream1, downstream2, downstream3, downstream4, downstream5);

            final Function<Object[], Tuple5<R1, R2, R3, R4, R5>> finalMerger = a -> Tuple.of((R1) a[0], (R2) a[1], (R3) a[2], (R4) a[3], (R5) a[4]);

            return combine(downstreams, finalMerger);
        }

        /**
         * Returns a {@code Collector} that combines the results of six component collectors
         * into a {@code Tuple6}.
         *
         * <p>This collector is useful when you need to perform six different collection
         * operations on the same stream of elements in a single pass. Each element is
         * processed by all six component collectors, and their final results are
         * combined into a tuple.</p>
         *
         * <p>The returned collector forwards elements to all component collectors and
         * combines their results using {@code Tuple.of()}. The characteristics of the
         * returned collector are the intersection of the characteristics of all six
         * component collectors, excluding {@code IDENTITY_FINISH}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Multiple aggregations for product analysis
         * Tuple6<Long, Double, Double, Optional<Product>, Optional<Product>, List<String>> result =
         *     products.stream()
         *         .collect(MoreCollectors.combine(
         *             Collectors.counting(),
         *             Collectors.summingDouble(Product::getPrice),
         *             Collectors.averagingDouble(Product::getRating),
         *             Collectors.minBy(Product::getPrice),
         *             Collectors.maxBy(Product::getRating),
         *             Collectors.mapping(Product::getName, Collectors.toList())
         *         ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param <R1> the result type of the first component collector
         * @param <R2> the result type of the second component collector
         * @param <R3> the result type of the third component collector
         * @param <R4> the result type of the fourth component collector
         * @param <R5> the result type of the fifth component collector
         * @param <R6> the result type of the sixth component collector
         * @param downstream1 the first component collector
         * @param downstream2 the second component collector
         * @param downstream3 the third component collector
         * @param downstream4 the fourth component collector
         * @param downstream5 the fifth component collector
         * @param downstream6 the sixth component collector
         * @return a {@code Collector} which combines the results of six component collectors
         *         into a {@code Tuple6<R1, R2, R3, R4, R5, R6>}
         * @throws IllegalArgumentException if any of {@code downstream1}, {@code downstream2}, {@code downstream3}, {@code downstream4},
         *         {@code downstream5}, or {@code downstream6} is {@code null}.
         * @throws NullPointerException if a downstream collector's supplier, accumulator or combiner, or the finisher of one without
         *         {@code IDENTITY_FINISH}, is {@code null}
         */
        public static <T, R1, R2, R3, R4, R5, R6> Collector<T, ?, Tuple6<R1, R2, R3, R4, R5, R6>> combine(final Collector<? super T, ?, R1> downstream1,
                final Collector<? super T, ?, R2> downstream2, final Collector<? super T, ?, R3> downstream3, final Collector<? super T, ?, R4> downstream4,
                final Collector<? super T, ?, R5> downstream5, final Collector<? super T, ?, R6> downstream6) throws IllegalArgumentException {
            N.checkArgNotNull(downstream1, cs.downstream1);
            N.checkArgNotNull(downstream2, cs.downstream2);
            N.checkArgNotNull(downstream3, cs.downstream3);
            N.checkArgNotNull(downstream4, cs.downstream4);
            N.checkArgNotNull(downstream5, cs.downstream5);
            N.checkArgNotNull(downstream6, cs.downstream6);

            final List<Collector<? super T, ?, ?>> downstreams = Array.asList(downstream1, downstream2, downstream3, downstream4, downstream5, downstream6);

            final Function<Object[], Tuple6<R1, R2, R3, R4, R5, R6>> finalMerger = a -> Tuple.of((R1) a[0], (R2) a[1], (R3) a[2], (R4) a[3], (R5) a[4],
                    (R6) a[5]);

            return combine(downstreams, finalMerger);
        }

        /**
         * Returns a {@code Collector} that combines the results of seven component collectors
         * into a {@code Tuple7}.
         *
         * <p>This collector is useful when you need to perform seven different collection
         * operations on the same stream of elements in a single pass. Each element is
         * processed by all seven component collectors, and their final results are
         * combined into a tuple.</p>
         *
         * <p>The returned collector forwards elements to all component collectors and
         * combines their results using {@code Tuple.of()}. The characteristics of the
         * returned collector are the intersection of the characteristics of all seven
         * component collectors, excluding {@code IDENTITY_FINISH}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Comprehensive order statistics
         * Tuple7<Long, Double, Double, LocalDate, LocalDate,
         *        Map<String, Long>, Set<String>> stats =
         *     orders.stream()
         *         .collect(MoreCollectors.combine(
         *             Collectors.counting(),
         *             Collectors.summingDouble(Order::getTotal),
         *             Collectors.averagingDouble(Order::getTotal),
         *             Collectors.collectingAndThen(
         *                 Collectors.mapping(Order::getDate, Collectors.minBy(Function.identity())),
         *                 opt -> opt.orElse(null)),
         *             Collectors.collectingAndThen(
         *                 Collectors.mapping(Order::getDate, Collectors.maxBy(Function.identity())),
         *                 opt -> opt.orElse(null)),
         *             Collectors.groupingBy(Order::getStatus, Collectors.counting()),
         *             Collectors.mapping(Order::getCustomerId, Collectors.toSet())
         *         ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param <R1> the result type of the first component collector
         * @param <R2> the result type of the second component collector
         * @param <R3> the result type of the third component collector
         * @param <R4> the result type of the fourth component collector
         * @param <R5> the result type of the fifth component collector
         * @param <R6> the result type of the sixth component collector
         * @param <R7> the result type of the seventh component collector
         * @param downstream1 the first component collector
         * @param downstream2 the second component collector
         * @param downstream3 the third component collector
         * @param downstream4 the fourth component collector
         * @param downstream5 the fifth component collector
         * @param downstream6 the sixth component collector
         * @param downstream7 the seventh component collector
         * @return a {@code Collector} which combines the results of seven component collectors
         *         into a {@code Tuple7<R1, R2, R3, R4, R5, R6, R7>}
         * @throws IllegalArgumentException if any of {@code downstream1}, {@code downstream2}, {@code downstream3}, {@code downstream4},
         *         {@code downstream5}, {@code downstream6}, or {@code downstream7} is {@code null}.
         * @throws NullPointerException if a downstream collector's supplier, accumulator or combiner, or the finisher of one without
         *         {@code IDENTITY_FINISH}, is {@code null}
         */
        public static <T, R1, R2, R3, R4, R5, R6, R7> Collector<T, ?, Tuple7<R1, R2, R3, R4, R5, R6, R7>> combine(final Collector<? super T, ?, R1> downstream1,
                final Collector<? super T, ?, R2> downstream2, final Collector<? super T, ?, R3> downstream3, final Collector<? super T, ?, R4> downstream4,
                final Collector<? super T, ?, R5> downstream5, final Collector<? super T, ?, R6> downstream6, final Collector<? super T, ?, R7> downstream7)
                throws IllegalArgumentException {
            N.checkArgNotNull(downstream1, cs.downstream1);
            N.checkArgNotNull(downstream2, cs.downstream2);
            N.checkArgNotNull(downstream3, cs.downstream3);
            N.checkArgNotNull(downstream4, cs.downstream4);
            N.checkArgNotNull(downstream5, cs.downstream5);
            N.checkArgNotNull(downstream6, cs.downstream6);
            N.checkArgNotNull(downstream7, cs.downstream7);

            final List<Collector<? super T, ?, ?>> downstreams = Array.asList(downstream1, downstream2, downstream3, downstream4, downstream5, downstream6,
                    downstream7);

            final Function<Object[], Tuple7<R1, R2, R3, R4, R5, R6, R7>> finalMerger = a -> Tuple.of((R1) a[0], (R2) a[1], (R3) a[2], (R4) a[3], (R5) a[4],
                    (R6) a[5], (R7) a[6]);

            return combine(downstreams, finalMerger);
        }

        /**
         * Returns a {@code Collector} that combines the results of two component collectors
         * using a specified merger function.
         *
         * <p>This collector is useful when you need to perform two different collection
         * operations on the same stream of elements and combine their results in a custom
         * way. Each element is processed by both component collectors, and their final
         * results are combined using the provided merger function.</p>
         *
         * <p>The returned collector forwards elements to both component collectors and
         * combines their results using the provided merger. The characteristics of the
         * returned collector are the intersection of the characteristics of the two
         * component collectors, excluding {@code IDENTITY_FINISH}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Calculate count and average, returning formatted string
         * String summary = Stream.of(1, 2, 3, 4, 5)
         *     .collect(MoreCollectors.combine(
         *         Collectors.counting(),
         *         Collectors.averagingDouble(i -> i),
         *         (count, avg) -> String.format("Count: %d, Average: %.2f", count, avg)
         *     ));
         * // returns "Count: 5, Average: 3.00"
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param <R1> the result type of the first component collector
         * @param <R2> the result type of the second component collector
         * @param <R> the final result type
         * @param downstream1 the first component collector
         * @param downstream2 the second component collector
         * @param merger a function to merge the results of the two component collectors
         * @return a {@code Collector} which combines the results of two component collectors
         *         using the merger function
         * @throws IllegalArgumentException if any of {@code downstream1}, {@code downstream2}, or
         *         {@code merger} is {@code null}.
         * @throws NullPointerException if a downstream collector's supplier, accumulator or combiner, or the finisher of one without
         *         {@code IDENTITY_FINISH}, is {@code null}
         */
        @SuppressWarnings({ "rawtypes", "unchecked" })
        public static <T, R1, R2, R> Collector<T, ?, R> combine(final Collector<? super T, ?, R1> downstream1, final Collector<? super T, ?, R2> downstream2,
                final BiFunction<? super R1, ? super R2, R> merger) throws IllegalArgumentException {
            N.checkArgNotNull(downstream1, cs.downstream1);
            N.checkArgNotNull(downstream2, cs.downstream2);
            N.checkArgNotNull(merger, cs.merger);
            // deep review 2026-11-27 (owner decision): reject null components now, as teeing does (was: NPE on first use).
            requireNonNullComponents(downstream1, "downstream1");
            requireNonNullComponents(downstream2, "downstream2");

            final Set<Characteristics> c1Ch = characteristicsOrEmpty(downstream1);
            final Set<Characteristics> c2Ch = characteristicsOrEmpty(downstream2);
            final Supplier<Object> c1supplier = (Supplier) downstream1.supplier();
            final Supplier<Object> c2Supplier = (Supplier) downstream2.supplier();
            final BiConsumer<Object, ? super T> c1Accumulator = (BiConsumer) downstream1.accumulator();
            final BiConsumer<Object, ? super T> c2Accumulator = (BiConsumer) downstream2.accumulator();
            final BinaryOperator<Object> c1Combiner = (BinaryOperator) downstream1.combiner();
            final BinaryOperator<Object> c2Combiner = (BinaryOperator) downstream2.combiner();
            final Function<Object, R1> c1Finisher = downstreamFinisher((Collector<? super T, Object, R1>) downstream1, c1Ch);
            final Function<Object, R2> c2Finisher = downstreamFinisher((Collector<? super T, Object, R2>) downstream2, c2Ch);

            final Supplier<Tuple2<Object, Object>> supplier = () -> Tuple.of(c1supplier.get(), c2Supplier.get());

            final BiConsumer<Tuple2<Object, Object>, T> accumulator = (acct, e) -> {
                c1Accumulator.accept(acct._1, e);
                c2Accumulator.accept(acct._2, e);
            };

            final BinaryOperator<Tuple2<Object, Object>> combiner = (t, u) -> {
                final Object r1 = c1Combiner.apply(t._1, u._1);
                final Object r2 = c2Combiner.apply(t._2, u._2);
                return r1 == t._1 && r2 == t._2 ? t : Tuple.of(r1, r2);
            };

            final Function<Tuple2<Object, Object>, R> finisher = t -> merger.apply(c1Finisher.apply(t._1), c2Finisher.apply(t._2));

            Set<Characteristics> characteristics = N.emptySet();
            if (!c1Ch.isEmpty() && !c2Ch.isEmpty()) {
                final EnumSet<Characteristics> common = EnumSet.copyOf(c1Ch);
                common.retainAll(c2Ch);
                common.remove(Characteristics.IDENTITY_FINISH);
                if (!common.isEmpty()) {
                    characteristics = Collections.unmodifiableSet(common);
                }
            }

            return create(supplier, accumulator, combiner, finisher, characteristics);
        }

        /**
         * Returns a {@code Collector} that combines the results of three component collectors
         * using a specified merger function.
         *
         * <p>This collector is useful when you need to perform three different collection
         * operations on the same stream of elements and combine their results in a custom
         * way. Each element is processed by all three component collectors, and their
         * final results are combined using the provided merger function.</p>
         *
         * <p>The returned collector forwards elements to all component collectors and
         * combines their results using the provided merger. The characteristics of the
         * returned collector are the intersection of the characteristics of all three
         * component collectors, excluding {@code IDENTITY_FINISH}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Create custom statistics object
         * Statistics stats = Stream.of(1, 2, 3, 4, 5)
         *     .collect(MoreCollectors.combine(
         *         Collectors.counting(),
         *         Collectors.summingInt(i -> i),
         *         Collectors.averagingDouble(i -> i),
         *         (count, sum, avg) -> new Statistics(count, sum, avg)
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param <R1> the result type of the first component collector
         * @param <R2> the result type of the second component collector
         * @param <R3> the result type of the third component collector
         * @param <R> the final result type
         * @param downstream1 the first component collector
         * @param downstream2 the second component collector
         * @param downstream3 the third component collector
         * @param merger a function to merge the results of the three component collectors
         * @return a {@code Collector} which combines the results of three component collectors
         *         using the merger function
         * @throws IllegalArgumentException if any of {@code downstream1}, {@code downstream2},
         *         {@code downstream3}, or {@code merger} is {@code null}.
         * @throws NullPointerException if a downstream collector's supplier, accumulator or combiner, or the finisher of one without
         *         {@code IDENTITY_FINISH}, is {@code null}
         */
        @SuppressWarnings({ "rawtypes", "unchecked" })
        public static <T, R1, R2, R3, R> Collector<T, ?, R> combine(final Collector<? super T, ?, R1> downstream1,
                final Collector<? super T, ?, R2> downstream2, final Collector<? super T, ?, R3> downstream3,
                final TriFunction<? super R1, ? super R2, ? super R3, R> merger) throws IllegalArgumentException {
            N.checkArgNotNull(downstream1, cs.downstream1);
            N.checkArgNotNull(downstream2, cs.downstream2);
            N.checkArgNotNull(downstream3, cs.downstream3);
            N.checkArgNotNull(merger, cs.merger);
            // deep review 2026-11-27 (owner decision): reject null components now, as teeing does (was: NPE on first use).
            requireNonNullComponents(downstream1, "downstream1");
            requireNonNullComponents(downstream2, "downstream2");
            requireNonNullComponents(downstream3, "downstream3");

            final Set<Characteristics> c1Ch = characteristicsOrEmpty(downstream1);
            final Set<Characteristics> c2Ch = characteristicsOrEmpty(downstream2);
            final Set<Characteristics> c3Ch = characteristicsOrEmpty(downstream3);
            final Supplier<Object> c1supplier = (Supplier) downstream1.supplier();
            final Supplier<Object> c2Supplier = (Supplier) downstream2.supplier();
            final Supplier<Object> c3Supplier = (Supplier) downstream3.supplier();
            final BiConsumer<Object, ? super T> c1Accumulator = (BiConsumer) downstream1.accumulator();
            final BiConsumer<Object, ? super T> c2Accumulator = (BiConsumer) downstream2.accumulator();
            final BiConsumer<Object, ? super T> c3Accumulator = (BiConsumer) downstream3.accumulator();
            final BinaryOperator<Object> c1Combiner = (BinaryOperator) downstream1.combiner();
            final BinaryOperator<Object> c2Combiner = (BinaryOperator) downstream2.combiner();
            final BinaryOperator<Object> c3Combiner = (BinaryOperator) downstream3.combiner();
            final Function<Object, R1> c1Finisher = downstreamFinisher((Collector<? super T, Object, R1>) downstream1, c1Ch);
            final Function<Object, R2> c2Finisher = downstreamFinisher((Collector<? super T, Object, R2>) downstream2, c2Ch);
            final Function<Object, R3> c3Finisher = downstreamFinisher((Collector<? super T, Object, R3>) downstream3, c3Ch);

            final Supplier<Tuple3<Object, Object, Object>> supplier = () -> Tuple.of(c1supplier.get(), c2Supplier.get(), c3Supplier.get());

            final BiConsumer<Tuple3<Object, Object, Object>, T> accumulator = (acct, e) -> {
                c1Accumulator.accept(acct._1, e);
                c2Accumulator.accept(acct._2, e);
                c3Accumulator.accept(acct._3, e);
            };

            final BinaryOperator<Tuple3<Object, Object, Object>> combiner = (t, u) -> {
                final Object r1 = c1Combiner.apply(t._1, u._1);
                final Object r2 = c2Combiner.apply(t._2, u._2);
                final Object r3 = c3Combiner.apply(t._3, u._3);
                return r1 == t._1 && r2 == t._2 && r3 == t._3 ? t : Tuple.of(r1, r2, r3);
            };

            final Function<Tuple3<Object, Object, Object>, R> finisher = t -> merger.apply(c1Finisher.apply(t._1), c2Finisher.apply(t._2),
                    c3Finisher.apply(t._3));

            Set<Characteristics> characteristics = N.emptySet();
            if (!c1Ch.isEmpty() && !c2Ch.isEmpty() && !c3Ch.isEmpty()) {
                final EnumSet<Characteristics> common = EnumSet.copyOf(c1Ch);
                common.retainAll(c2Ch);
                common.retainAll(c3Ch);
                common.remove(Characteristics.IDENTITY_FINISH);
                if (!common.isEmpty()) {
                    characteristics = Collections.unmodifiableSet(common);
                }
            }

            return create(supplier, accumulator, combiner, finisher, characteristics);
        }

        /**
         * Returns a {@code Collector} that combines the results of four component collectors
         * using a specified merger function.
         *
         * <p>This collector is useful when you need to perform four different collection
         * operations on the same stream of elements and combine their results in a custom
         * way. Each element is processed by all four component collectors, and their
         * final results are combined using the provided merger function.</p>
         *
         * <p>The returned collector forwards elements to all component collectors and
         * combines their results using the provided merger. The characteristics of the
         * returned collector are the intersection of the characteristics of all four
         * component collectors, excluding {@code IDENTITY_FINISH}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Create comprehensive product analysis
         * ProductAnalysis analysis = products.stream()
         *     .collect(MoreCollectors.combine(
         *         Collectors.counting(),
         *         Collectors.averagingDouble(Product::getPrice),
         *         Collectors.mapping(Product::getCategory,
         *             Collectors.groupingBy(Function.identity(), Collectors.counting())),
         *         Collectors.partitioningBy(p -> p.getRating() >= 4.0),
         *         (count, avgPrice, categoryMap, ratingPartition) ->
         *             new ProductAnalysis(count, avgPrice, categoryMap, ratingPartition)
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param <R1> the result type of the first component collector
         * @param <R2> the result type of the second component collector
         * @param <R3> the result type of the third component collector
         * @param <R4> the result type of the fourth component collector
         * @param <R> the final result type
         * @param downstream1 the first component collector
         * @param downstream2 the second component collector
         * @param downstream3 the third component collector
         * @param downstream4 the fourth component collector
         * @param merger a function to merge the results of the four component collectors
         * @return a {@code Collector} which combines the results of four component collectors
         *         using the merger function
         * @throws IllegalArgumentException if any of {@code downstream1}, {@code downstream2},
         *         {@code downstream3}, {@code downstream4}, or {@code merger} is {@code null}.
         * @throws NullPointerException if a downstream collector's supplier, accumulator or combiner, or the finisher of one without
         *         {@code IDENTITY_FINISH}, is {@code null}
         */
        public static <T, R1, R2, R3, R4, R> Collector<T, ?, R> combine(final Collector<? super T, ?, R1> downstream1,
                final Collector<? super T, ?, R2> downstream2, final Collector<? super T, ?, R3> downstream3, final Collector<? super T, ?, R4> downstream4,
                final QuadFunction<? super R1, ? super R2, ? super R3, ? super R4, R> merger) throws IllegalArgumentException {
            N.checkArgNotNull(downstream1, cs.downstream1);
            N.checkArgNotNull(downstream2, cs.downstream2);
            N.checkArgNotNull(downstream3, cs.downstream3);
            N.checkArgNotNull(downstream4, cs.downstream4);
            N.checkArgNotNull(merger, cs.merger);

            final List<Collector<? super T, ?, ?>> downstreams = Array.asList(downstream1, downstream2, downstream3, downstream4);

            final Function<Object[], R> finalMerger = a -> merger.apply((R1) a[0], (R2) a[1], (R3) a[2], (R4) a[3]);

            return combine(downstreams, finalMerger);
        }

        /**
         * Returns a {@code Collector} that combines the results of multiple component collectors
         * using a specified merger function.
         *
         * <p>This collector is useful when you need to perform multiple different collection
         * operations on the same stream of elements and combine their results in a custom
         * way. Each element is processed by all component collectors, and their final
         * results are combined using the provided merger function that receives an array
         * of results.</p>
         *
         * <p>The returned collector forwards elements to all component collectors and
         * combines their results using the provided merger. The merger function receives
         * an array containing the results from each component collector in the same order
         * as they appear in the collection. The characteristics of the returned collector
         * are the intersection of the characteristics of all component collectors,
         * excluding {@code IDENTITY_FINISH}. The component sequence is captured when this
         * method is called; later structural changes to {@code downstreams} are not reflected.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Multiple collectors with dynamic combination
         * List<Collector<Order, ?, ?>> collectors = Arrays.asList(
         *     Collectors.counting(),
         *     Collectors.summingDouble(Order::getAmount),
         *     Collectors.averagingDouble(Order::getAmount),
         *     Collectors.mapping(Order::getCustomerId, Collectors.toSet())
         * );
         *
         * OrderSummary summary = orders.stream()
         *     .collect(MoreCollectors.combine(collectors,
         *         results -> new OrderSummary(
         *             (Long) results[0],
         *             (Double) results[1],
         *             (Double) results[2],
         *             (Set<String>) results[3]
         *         )
         *     ));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param <R> the final result type
         * @param downstreams a collection of component collectors to combine
         * @param merger a function to merge the results array from all component collectors
         * @return a {@code Collector} which combines the results of multiple component collectors
         *         using the merger function
         * @throws IllegalArgumentException if {@code downstreams} is {@code null} or empty, if it
         *         contains a {@code null} collector, or if {@code merger} is {@code null}.
         * @throws NullPointerException if a downstream collector's supplier, accumulator or combiner, or the finisher of one without
         *         {@code IDENTITY_FINISH}, is {@code null}
         */
        public static <T, R> Collector<T, ?, R> combine(final Collection<? extends Collector<? super T, ?, ?>> downstreams,
                final Function<? super Object[], ? extends R> merger) throws IllegalArgumentException {
            //NOSONAR
            N.checkArgument(N.notEmpty(downstreams), "The specified 'downstreams' cannot be null or empty");

            final List<Collector<? super T, ?, ?>> downstreamList = new ArrayList<>(downstreams.size());
            int downstreamIndex = 0;
            for (final Collector<? super T, ?, ?> downstream : downstreams) {
                if (downstream == null) {
                    // Build the indexed message only for a failing element, as checkCharacteristics does.
                    N.checkArgNotNull(downstream, "downstreams[" + downstreamIndex + "]");
                }

                downstreamList.add(downstream);
                downstreamIndex++;
            }

            N.checkArgNotNull(merger, cs.merger);

            final int size = downstreamList.size();
            @SuppressWarnings("unchecked")
            final Supplier<Object>[] suppliers = new Supplier[size];
            @SuppressWarnings("unchecked")
            final BiConsumer<Object, ? super T>[] accumulators = new BiConsumer[size];
            @SuppressWarnings("unchecked")
            final BinaryOperator<Object>[] combiners = new BinaryOperator[size];
            @SuppressWarnings("unchecked")
            final Function<Object, Object>[] finishers = new Function[size];
            EnumSet<Characteristics> common = null;

            for (int i = 0; i < size; i++) {
                final Collector<? super T, Object, Object> ds = (Collector<? super T, Object, Object>) downstreamList.get(i);
                final Set<Characteristics> dsCh = characteristicsOrEmpty(ds);
                // deep review 2026-11-27 (owner decision): reject null components now, as teeing does (was: NPE on first use).
                requireNonNullComponents(ds, "downstreams[" + i + "]");
                suppliers[i] = ds.supplier();
                accumulators[i] = ds.accumulator();
                combiners[i] = ds.combiner();
                finishers[i] = downstreamFinisher(ds, dsCh);

                // Must intersect ALL downstreams' characteristics, including empty sets.
                if (i == 0) {
                    common = dsCh.isEmpty() ? EnumSet.noneOf(Characteristics.class) : EnumSet.copyOf(dsCh);
                    common.remove(Characteristics.IDENTITY_FINISH);
                } else if (!common.isEmpty()) {
                    if (dsCh.isEmpty()) {
                        common.clear();
                    } else {
                        common.retainAll(dsCh);
                    }
                }
            }

            final Supplier<Object[]> supplier = () -> {
                final Object[] a = new Object[size];

                for (int i = 0; i < size; i++) {
                    a[i] = suppliers[i].get();
                }

                return a;
            };

            final BiConsumer<Object[], T> accumulator = (a, e) -> {
                for (int i = 0; i < size; i++) {
                    accumulators[i].accept(a[i], e);
                }
            };

            final BinaryOperator<Object[]> combiner = (a, b) -> {
                for (int i = 0; i < size; i++) {
                    a[i] = combiners[i].apply(a[i], b[i]);
                }

                return a;
            };

            final Function<Object[], R> finisher = a -> {
                final Object[] results = new Object[size];

                for (int i = 0; i < size; i++) {
                    results[i] = finishers[i].apply(a[i]);
                }

                return merger.apply(results);
            };

            final Set<Characteristics> characteristics = common.isEmpty() ? N.emptySet() : Collections.unmodifiableSet(common);

            return create(supplier, accumulator, combiner, finisher, characteristics);
        }

        /**
         * Returns a {@code Collector} that accumulates the input elements into a new {@code Dataset}.
         *
         * <p>This collector is useful when you need to convert a stream of elements into a
         * {@code Dataset} structure. The collector creates a {@code Dataset} with auto-generated
         * column names based on the properties of the elements.</p>
         *
         * <p>The returned collector accumulates elements into a list and then creates a
         * {@code Dataset} from that list. The column names are taken from the first element, which
         * must be a bean (its property names) or a {@code Map} (its keys), as in
         * {@link com.landawn.abacus.util.N#newDataset(java.util.Collection) N.newDataset(Collection)}.
         * An empty input gives an empty {@code Dataset}.</p>
         *
         * <p>During reduction, the returned collector throws {@link IllegalArgumentException} if the first
         * element is {@code null} or is neither a bean nor a {@code Map} (e.g. an array or a {@code List}),
         * if it is a {@code Map} without usable {@code String} keys, or if a later element cannot be read
         * against the column names derived from the first element.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Convert stream of entities to Dataset with auto-generated column names
         * List<Person> persons = Arrays.asList(
         *     new Person("John", 25),
         *     new Person("Jane", 30)
         * );
         * Dataset dataset = persons.stream()
         *     .collect(MoreCollectors.toDataset());
         * }</pre>
         *
         * @param <T> the type of input elements
         * @return a {@code Collector} which collects all input elements into a {@code Dataset}
         */
        public static <T> Collector<T, ?, Dataset> toDataset() {
            @SuppressWarnings("rawtypes")
            final Collector<T, List<T>, List<T>> collector = (Collector) Collectors.toList();

            final Function<List<T>, Dataset> finisher = it -> N.newDataset(it);

            return create(collector.supplier(), collector.accumulator(), collector.combiner(), finisher, Collectors.CH_NOID);
        }

        /**
         * Returns a {@code Collector} that accumulates the input elements into a new {@code Dataset}
         * with specified column names.
         *
         * <p>This collector is useful when you need to convert a stream of elements into a
         * {@code Dataset} structure with explicitly specified column names. The collector
         * uses the provided column names for the resulting data structure.</p>
         *
         * <p>The returned collector accumulates elements into a list and then creates a
         * {@code Dataset} from that list using the specified column names. Column names are required:
         * a {@code null} or empty {@code columnNames} is rejected with {@link IllegalArgumentException},
         * consistent with {@link com.landawn.abacus.util.stream.Stream#toDataset(java.util.List) Stream.toDataset}
         * and {@link com.landawn.abacus.util.N#newDataset(java.util.Collection, java.util.Collection) N.newDataset}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Convert stream to Dataset with specified column names
         * List<String> columnNames = Arrays.asList("Name", "Age");
         * List<Person> persons = Arrays.asList(
         *     new Person("John", 25),
         *     new Person("Jane", 30)
         * );
         * Dataset dataset = persons.stream()
         *     .collect(MoreCollectors.toDataset(columnNames));
         * }</pre>
         *
         * @param <T> the type of input elements
         * @param columnNames the names of columns for the resulting {@code Dataset}; must not be {@code null} or empty.
         *        The list is copied when this method is called; later changes to it do not affect the collector.
         * @return a {@code Collector} which collects all input elements into a {@code Dataset}
         *         with the specified column names
         * @throws IllegalArgumentException if {@code columnNames} is {@code null} or empty, or contains a {@code null} or
         *         empty name or a duplicate name.
         */
        public static <T> Collector<T, ?, Dataset> toDataset(final List<String> columnNames) throws IllegalArgumentException {
            N.checkArgNotEmpty(columnNames, cs.columnNames);

            // Snapshot: a reusable collector must not change schema (or bypass the emptiness check above) when the
            // caller later mutates its list - the same rule combine(Collection, ..) follows for its downstreams.
            final List<String> columnNameList = new ArrayList<>(columnNames);
            N.checkArgument(!N.anyEmpty(columnNameList), "Empty column name found in: {}", columnNameList);
            N.checkArgument(!N.containsDuplicates(columnNameList), "Duplicated column names found in: {}", columnNameList);

            @SuppressWarnings("rawtypes")
            final Collector<T, List<T>, List<T>> collector = (Collector) Collectors.toList();

            final Function<List<T>, Dataset> finisher = it -> N.newDataset(columnNameList, it);

            return create(collector.supplier(), collector.accumulator(), collector.combiner(), finisher, Collectors.CH_NOID);
        }

    }

    /** Null-tolerant last-element window, allocating only as input arrives. */
    private static final class LastWindow<T> {
        private final int limit;
        private Object[] values = N.EMPTY_OBJECT_ARRAY;
        private int size;
        private int first;

        private LastWindow(final int limit) {
            this.limit = limit;
        }

        private void add(final T value) {
            if (limit == 0) {
                return;
            }

            if (size < limit) {
                if (size == values.length) {
                    final int capacity = (int) Math.min(limit, Math.max(8L, (long) values.length * 2));
                    values = N.copyOf(values, capacity);
                }

                values[size++] = value;
            } else {
                values[first] = value;
                first = first + 1 == size ? 0 : first + 1;
            }
        }

        @SuppressWarnings("unchecked")
        private List<T> toList() {
            final List<T> result = new ArrayList<>(size);
            int cursor = first;

            for (int i = 0; i < size; i++) {
                result.add((T) values[cursor]);
                cursor = cursor + 1 == size ? 0 : cursor + 1;
            }

            return result;
        }
    }

}
