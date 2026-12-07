/*
 * Copyright (C) 2016 HaiYang Li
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

package com.landawn.abacus.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

import com.landawn.abacus.util.NoCachingNoUpdating.DisposableObjArray;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.function.IntBiObjFunction;
import com.landawn.abacus.util.function.IntBiObjPredicate;
import com.landawn.abacus.util.function.TriFunction;
import com.landawn.abacus.util.stream.Stream;

/**
 * A fluent wrapper class that provides a builder pattern for manipulating objects of type {@code T}.
 * This class enables method chaining operations on wrapped values, offering specialized builders
 * for collections, maps, primitive lists, and other data structures commonly used in data processing
 * and manipulation scenarios.
 *
 * <p>The Builder pattern facilitates fluent manipulation of mutable objects by returning the builder
 * instance after each operation, allowing for elegant method chaining. The class provides both generic
 * building capabilities and specialized builders optimized for specific data structure types with
 * type-specific operations and performance characteristics.</p>
 *
 * <p><b>Key Features:</b>
 * <ul>
 *   <li><b>Fluent Interface:</b> Method chaining for readable and concise object manipulation</li>
 *   <li><b>Type Safety:</b> Strongly typed generic wrapper with compile-time type checking</li>
 *   <li><b>Specialized Builders:</b> Optimized builders for collections, maps, primitive lists, and datasets</li>
 *   <li><b>Automatic Detection:</b> Smart factory method that automatically selects appropriate builder type</li>
 *   <li><b>Wrapped-Value Validation:</b> Builder creation rejects a {@code null} wrapped value;
 *       arguments passed to subsequent operations follow those operations' own contracts</li>
 *   <li><b>Functional Integration:</b> Support for lambda expressions and functional programming patterns</li>
 *   <li><b>Comparison Utilities:</b> Built-in comparison and equality builders for complex comparisons</li>
 * </ul>
 *
 * <p><b>⚠️ IMPORTANT - Design Decisions:</b>
 * <ul>
 *   <li>Builder instances hold references to mutable objects - modifications affect the original</li>
 *   <li>Null values are not permitted in constructor - throws {@link IllegalArgumentException}</li>
 *   <li>Specialized builders provide type-specific optimizations and additional operations</li>
 *   <li>Not thread-safe - external synchronization required for concurrent access</li>
 * </ul>
 *
 * <p><b>Specialized Builder Types:</b>
 * <ul>
 *   <li><b>Primitive List Builders:</b> {@link BooleanListBuilder}, {@link IntListBuilder}, etc.</li>
 *   <li><b>Collection Builders:</b> {@link ListBuilder}, {@link CollectionBuilder}</li>
 *   <li><b>Map Builders:</b> {@link MapBuilder} for key-value collections</li>
 *   <li><b>Multimap Builders:</b> {@link MultimapBuilder} for one-to-many mappings</li>
 *   <li><b>Dataset Builders:</b> {@link DatasetBuilder} for tabular data manipulation</li>
 *   <li><b>Multiset Builders:</b> {@link MultisetBuilder} for counting collections</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b>
 * <ul>
 *   <li><b>Collection Building:</b> Fluent construction and manipulation of lists, sets, and maps</li>
 *   <li><b>Data Processing:</b> Chain operations on datasets and primitive collections</li>
 *   <li><b>Object Manipulation:</b> Method chaining for complex object modifications</li>
 *   <li><b>Functional Programming:</b> Integration with streams and functional operations</li>
 *   <li><b>Testing and Mocking:</b> Fluent setup of test data and mock objects</li>
 *   <li><b>Configuration Building:</b> Structured configuration object construction</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Basic collection building
 * List<String> names = Builder.of(new ArrayList<String>())
 *     .add("Alice")
 *     .add("Bob")
 *     .add("Charlie")
 *     .val();
 *
 * // Map building with specialized builder
 * Map<String, Integer> scores = Builder.of(new HashMap<String, Integer>())
 *     .put("Alice", 95)
 *     .put("Bob", 87)
 *     .put("Charlie", 92)
 *     .val();
 *
 * // Primitive list building
 * IntList numbers = Builder.of(IntList.of(1, 2, 3))
 *     .addAll(IntList.of(4, 5, 6))
 *     .add(7)
 *     .val();
 *
 * // Functional operations
 * List<String> processed = Builder.of(new ArrayList<String>())
 *     .accept(list -> list.addAll(Arrays.asList("a", "b", "c")))
 *     .apply(list -> list.stream().map(String::toUpperCase).collect(Collectors.toList()));
 *
 * // Dataset manipulation
 * Dataset result = Builder.of(Dataset.rows(Arrays.asList("name", "age"),
 *         new Object[][] { { "Alice", 25 }, { "Bob", 30 } }))
 *     .addColumn("active", Arrays.asList(true, false))
 *     .renameColumn("age", "years")
 *     .val();
 * }</pre>
 *
 * <p><b>Factory Methods:</b>
 * <ul>
 *   <li>{@link #of(BooleanList)} - BooleanListBuilder for primitive boolean collections</li>
 *   <li>{@link #of(List)} - ListBuilder for generic list operations</li>
 *   <li>{@link #of(Collection)} - CollectionBuilder for generic collections</li>
 *   <li>{@link #of(Map)} - MapBuilder for key-value maps</li>
 *   <li>{@link #of(Multiset)} - MultisetBuilder for counting collections</li>
 *   <li>{@link #of(Multimap)} - MultimapBuilder for one-to-many mappings</li>
 *   <li>{@link #of(Dataset)} - DatasetBuilder for tabular data</li>
 *   <li>{@link #of(Object)} - Generic builder with automatic type detection</li>
 * </ul>
 *
 * <p><b>Automatic Type Detection:</b>
 * The generic {@link #of(Object)} method inspects the <i>runtime</i> class of its argument and returns the most
 * appropriate specialized builder. The selection is a runtime one only: {@code of(Object)} is declared to return
 * {@code Builder<T>}, so the specialized methods become reachable only after a cast.
 * <pre>{@code
 * Object val = IntList.of(1, 2, 3);
 * Builder<?> b = Builder.of(val);                           // runtime class is IntListBuilder
 * Builder.IntListBuilder ilb = (Builder.IntListBuilder) b;  // cast needed - the static type is Builder<?>
 * ilb.add(4);
 * }</pre>
 *
 * <p>When the argument's type is known at compile time, javac picks the specialized overload directly and no cast
 * is needed. The calls below bind to {@link #of(IntList)}, {@link #of(List)} and {@link #of(Map)} respectively,
 * not to {@link #of(Object)}:
 * <pre>{@code
 * var intBuilder = Builder.of(IntList.of());                    // static type IntListBuilder
 * var listBuilder = Builder.of(new ArrayList<String>());        // static type ListBuilder
 * var mapBuilder = Builder.of(new HashMap<String, Integer>());  // static type MapBuilder
 * }</pre>
 *
 * <p><b>Utility Builders:</b>
 * <ul>
 *   <li><b>{@link ComparisonBuilder}:</b> Chained comparisons with short-circuiting</li>
 *   <li><b>{@link EquivalenceBuilder}:</b> Chained equality checks with short-circuiting</li>
 *   <li><b>{@link HashCodeBuilder}:</b> Fluent hash code computation following Java conventions</li>
 * </ul>
 *
 * <p><b>Performance Characteristics:</b>
 * <ul>
 *   <li>Builder creation: O(1) constant time</li>
 *   <li>Method chaining: constant wrapper overhead; operation cost depends on the underlying data structure</li>
 *   <li>Value extraction: O(1) constant time</li>
 *   <li>Memory overhead: Minimal - single reference to wrapped object</li>
 * </ul>
 *
 * <p><b>Thread Safety:</b>
 * Builder instances are <b>not thread-safe</b>:
 * <ul>
 *   <li>Each builder instance should be used by a single thread</li>
 *   <li>Underlying objects may be modified during building operations</li>
 *   <li>Use external synchronization if concurrent access is required</li>
 *   <li>Wrapping a concurrent collection does not make a chain of builder operations atomic</li>
 * </ul>
 *
 * <p><b>Integration Points:</b>
 * <ul>
 *   <li><b>{@link Stream}:</b> Convert builder values to streams for functional processing</li>
 *   <li><b>{@link N}:</b> Utility class factory methods for creating collections</li>
 *   <li><b>Collections Framework:</b> Full compatibility with Java Collections API</li>
 *   <li><b>Functional Interfaces:</b> Support for Consumer, Function, and Predicate operations</li>
 * </ul>
 *
 * <p><b>Best Practices:</b>
 * <ul>
 *   <li>Use appropriate specialized builders for better performance and type safety</li>
 *   <li>Extract the final value using {@link #val()} when building is complete</li>
 *   <li>Prefer method chaining over intermediate variable assignments</li>
 *   <li>Use functional operations ({@link #accept}, {@link #apply}) for complex transformations</li>
 *   <li>Consider immutable alternatives for thread-safe scenarios</li>
 * </ul>
 *
 * <p><b>Error Handling:</b>
 * <ul>
 *   <li>Constructor throws {@link IllegalArgumentException} for {@code null} inputs</li>
 *   <li>Individual operations may throw exceptions based on underlying object behavior</li>
 *   <li>Null safety is enforced at builder creation time</li>
 *   <li>Type safety is enforced at compile time through generics</li>
 * </ul>
 *
 * <p><b>Comparison Utilities:</b>
 * Builder also provides static utility methods for creating comparison and hash code builders:
 * <pre>{@code
 * // Chained comparisons
 * int result = Builder.compare(person1.getLastName(), person2.getLastName())
 *                    .compare(person1.getFirstName(), person2.getFirstName())
 *                    .compare(person1.getAge(), person2.getAge())
 *                    .result();
 *
 * // Chained equality checks
 * boolean equal = Builder.equals(obj1.getField1(), obj2.getField1())
 *                       .equals(obj1.getField2(), obj2.getField2())
 *                       .result();
 *
 * // Fluent hash code building
 * int hashCode = Builder.hash(firstName)
 *                      .hash(lastName)
 *                      .hash(age)
 *                      .result();
 * }</pre>
 *
 * <p><b>Mixing a primitive with its wrapper is ambiguous.</b> {@code compare} and {@code equals} are
 * overloaded for references and primitives: {@code equals} accepts {@link Object} references or matching primitive
 * values, while {@code compare} accepts {@link Comparable} references or matching numeric or {@code char} values.
 * When one argument is primitive and the other is its wrapper, the reference and primitive overloads can be
 * ambiguous, so calls such as the following do not compile:
 * <pre>{@code
 * int count = 7;
 * Integer other = 7;
 *
 * Builder.equals(count, other);   // error: reference to equals is ambiguous
 * Builder.compare(count, other);  // error: reference to compare is ambiguous
 *
 * Builder.equals(count, (int) other);     // OK - picks equals(int, int)
 * Builder.equals((Object) count, other);  // OK - picks equals(Object, Object)
 * }</pre>
 * Cast one side to select the overload you want. Both casts give the same result for the shown {@code int}
 * and non-null {@code Integer} values. Unboxing a null wrapper throws {@link NullPointerException}, whereas
 * reference equality handles nulls. Reference equality also distinguishes numeric wrapper types: an
 * {@code Integer} and a {@code Long} are unequal even when their primitive numeric values are equal.
 *
 * @param <T> the type of the value this Builder wraps and manipulates.
 *
 * @see BooleanListBuilder
 * @see ListBuilder
 * @see CollectionBuilder
 * @see MapBuilder
 * @see MultisetBuilder
 * @see MultimapBuilder
 * @see DatasetBuilder
 * @see ComparisonBuilder
 * @see EquivalenceBuilder
 * @see HashCodeBuilder
 * @see Stream
 * @see N
 */
@SuppressWarnings("java:S6539")
public class Builder<T> {

    final T val;

    /**
     * Constructs a new Builder wrapping the given value.
     *
     * @param value the value to wrap; must not be {@code null}
     * @throws IllegalArgumentException if {@code value} is {@code null}.
     */
    Builder(final T value) throws IllegalArgumentException {
        N.checkArgNotNull(value, cs.value);

        this.val = value;
    }

    /**
     * Creates a specialized BooleanListBuilder for the given BooleanList.
     * This builder provides fluent methods for adding, removing, and modifying boolean elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * BooleanList result = Builder.of(list)
     *     .add(false)
     *     .addAll(BooleanList.of(true, true))
     *     .remove(false)
     *     .val();
     * }</pre>
     *
     * @param value the BooleanList to wrap in a builder.
     * @return a new BooleanListBuilder instance.
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    public static BooleanListBuilder of(final BooleanList value) throws IllegalArgumentException {
        return new BooleanListBuilder(value);
    }

    /**
     * Creates a specialized CharListBuilder for the given CharList.
     * This builder provides fluent methods for adding, removing, and modifying char elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');
     * CharList result = Builder.of(list)
     *     .add('d')
     *     .addAll(CharList.of('e', 'f'))
     *     .remove('b')
     *     .val();
     * }</pre>
     *
     * @param value the CharList to wrap in a builder.
     * @return a new CharListBuilder instance.
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    public static CharListBuilder of(final CharList value) throws IllegalArgumentException {
        return new CharListBuilder(value);
    }

    /**
     * Creates a specialized ByteListBuilder for the given ByteList.
     * This builder provides fluent methods for adding, removing, and modifying byte elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3);
     * ByteList result = Builder.of(list)
     *     .add((byte) 4)
     *     .addAll(ByteList.of((byte) 5, (byte) 6))
     *     .remove((byte) 2)
     *     .val();
     * }</pre>
     *
     * @param value the ByteList to wrap in a builder.
     * @return a new ByteListBuilder instance.
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    public static ByteListBuilder of(final ByteList value) throws IllegalArgumentException {
        return new ByteListBuilder(value);
    }

    /**
     * Creates a specialized ShortListBuilder for the given ShortList.
     * This builder provides fluent methods for adding, removing, and modifying short elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * ShortList result = Builder.of(list)
     *     .add((short) 40)
     *     .addAll(ShortList.of((short) 50, (short) 60))
     *     .remove((short) 20)
     *     .val();
     * }</pre>
     *
     * @param value the ShortList to wrap in a builder.
     * @return a new ShortListBuilder instance.
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    public static ShortListBuilder of(final ShortList value) throws IllegalArgumentException {
        return new ShortListBuilder(value);
    }

    /**
     * Creates a specialized IntListBuilder for the given IntList.
     * This builder provides fluent methods for adding, removing, and modifying int elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3);
     * IntList result = Builder.of(list)
     *     .add(4)
     *     .addAll(IntList.of(5, 6, 7))
     *     .remove(2)
     *     .val();
     * }</pre>
     *
     * @param value the IntList to wrap in a builder.
     * @return a new IntListBuilder instance.
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    public static IntListBuilder of(final IntList value) throws IllegalArgumentException {
        return new IntListBuilder(value);
    }

    /**
     * Creates a specialized LongListBuilder for the given LongList.
     * This builder provides fluent methods for adding, removing, and modifying long elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(100L, 200L, 300L);
     * LongList result = Builder.of(list)
     *     .add(400L)
     *     .addAll(LongList.of(500L, 600L))
     *     .remove(200L)
     *     .val();
     * }</pre>
     *
     * @param value the LongList to wrap in a builder.
     * @return a new LongListBuilder instance.
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    public static LongListBuilder of(final LongList value) throws IllegalArgumentException {
        return new LongListBuilder(value);
    }

    /**
     * Creates a specialized FloatListBuilder for the given FloatList.
     * This builder provides fluent methods for adding, removing, and modifying float elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1.5f, 2.5f, 3.5f);
     * FloatList result = Builder.of(list)
     *     .add(4.5f)
     *     .addAll(FloatList.of(5.5f, 6.5f))
     *     .remove(2.5f)
     *     .val();
     * }</pre>
     *
     * @param value the FloatList to wrap in a builder.
     * @return a new FloatListBuilder instance.
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    public static FloatListBuilder of(final FloatList value) throws IllegalArgumentException {
        return new FloatListBuilder(value);
    }

    /**
     * Creates a specialized DoubleListBuilder for the given DoubleList.
     * This builder provides fluent methods for adding, removing, and modifying double elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * DoubleList result = Builder.of(list)
     *     .add(4.0)
     *     .addAll(DoubleList.of(5.0, 6.0))
     *     .remove(2.0)
     *     .val();
     * }</pre>
     *
     * @param value the DoubleList to wrap in a builder.
     * @return a new DoubleListBuilder instance.
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    public static DoubleListBuilder of(final DoubleList value) throws IllegalArgumentException {
        return new DoubleListBuilder(value);
    }

    /**
     * Creates a specialized ListBuilder for the given List.
     * This builder provides fluent methods for adding, removing, and modifying elements with
     * support for indexed operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = new ArrayList<>();
     * List<String> result = Builder.of(list)
     *     .add("Alice")
     *     .add("Bob")
     *     .addAll(Arrays.asList("Charlie", "David"))
     *     .remove("Bob")
     *     .val();
     * }</pre>
     *
     * @param <T> the element type of the list
     * @param <L> the list type
     * @param value the List to wrap in a builder
     * @return a new ListBuilder instance.
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    public static <T, L extends List<T>> ListBuilder<T, L> of(final L value) throws IllegalArgumentException {
        return new ListBuilder<>(value);
    }

    /**
     * Creates a specialized CollectionBuilder for the given Collection.
     * This builder provides fluent methods for adding and removing elements from any collection type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<String> set = new HashSet<>();
     * Set<String> result = Builder.of(set)
     *     .add("apple")
     *     .add("banana")
     *     .addAll(Arrays.asList("cherry", "date"))
     *     .remove("banana")
     *     .val();
     * }</pre>
     *
     * @param <T> the element type of the collection
     * @param <C> the collection type
     * @param value the Collection to wrap in a builder
     * @return a new CollectionBuilder instance.
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    public static <T, C extends Collection<T>> CollectionBuilder<T, C> of(final C value) throws IllegalArgumentException {
        return new CollectionBuilder<>(value);
    }

    /**
     * Creates a specialized MapBuilder for the given Map.
     * This builder provides fluent methods for adding, removing, and modifying key-value pairs.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * Map<String, Integer> result = Builder.of(map)
     *     .put("Alice", 95)
     *     .put("Bob", 87)
     *     .putAll(Map.of("Charlie", 92, "David", 88))
     *     .remove("Bob")
     *     .val();
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param <M> the map type
     * @param value the Map to wrap in a builder
     * @return a new MapBuilder instance.
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    public static <K, V, M extends Map<K, V>> MapBuilder<K, V, M> of(final M value) throws IllegalArgumentException {
        return new MapBuilder<>(value);
    }

    /**
     * Creates a specialized MultisetBuilder for the given Multiset.
     * This builder provides fluent methods for managing element occurrences in a multiset.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = new Multiset<>();
     * Multiset<String> result = Builder.of(multiset)
     *     .add("apple")
     *     .add("apple", 2)
     *     .setCount("banana", 3)
     *     .remove("apple")
     *     .val();
     * }</pre>
     *
     * @param <T> the element type of the multiset
     * @param value the Multiset to wrap in a builder
     * @return a new MultisetBuilder instance.
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    public static <T> MultisetBuilder<T> of(final Multiset<T> value) throws IllegalArgumentException {
        return new MultisetBuilder<>(value);
    }

    /**
     * Creates a specialized MultimapBuilder for the given Multimap.
     * This builder provides fluent methods for managing one-to-many key-value mappings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, String> multimap = N.newListMultimap();
     * Multimap<String, String, List<String>> result = Builder.of(multimap)
     *     .put("fruits", "apple")
     *     .put("fruits", "banana")
     *     .putMany("colors", Arrays.asList("red", "blue"))
     *     .removeOne("fruits", "apple")
     *     .val();
     * }</pre>
     *
     * @param <K> the key type
     * @param <E> the element type of the value collection
     * @param <V> the value collection type
     * @param <M> the multimap type
     * @param value the Multimap to wrap in a builder
     * @return a new MultimapBuilder instance.
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    public static <K, E, V extends Collection<E>, M extends Multimap<K, E, V>> MultimapBuilder<K, E, V, M> of(final M value) throws IllegalArgumentException {
        return new MultimapBuilder<>(value);
    }

    /**
     * Creates a specialized DatasetBuilder for the given Dataset.
     * This builder provides fluent methods for manipulating tabular data including adding/removing
     * columns, renaming, filtering, and transforming data.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Dataset dataset = Dataset.rows(Arrays.asList("name", "age"),
     *         new Object[][] { { "Alice", 25 }, { "Bob", 30 }, { "Charlie", 35 } });
     * Dataset result = Builder.of(dataset)
     *     .addColumn("active", Arrays.asList(true, false, true))
     *     .renameColumn("age", "years")
     *     .val();
     * }</pre>
     *
     * @param value the Dataset to wrap in a builder
     * @return a new DatasetBuilder instance.
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    public static DatasetBuilder of(final Dataset value) throws IllegalArgumentException {
        return new DatasetBuilder(value);
    }

    @SuppressWarnings("rawtypes")
    private static final Map<Class<?>, Function<Object, Builder>> creatorMap = N.newHashMap(20);

    static {
        initCreatorMap();
    }

    @SuppressWarnings("rawtypes")
    private static void initCreatorMap() {
        creatorMap.put(BooleanList.class, val -> Builder.of((BooleanList) val));
        creatorMap.put(CharList.class, val -> Builder.of((CharList) val));
        creatorMap.put(ByteList.class, val -> Builder.of((ByteList) val));
        creatorMap.put(ShortList.class, val -> Builder.of((ShortList) val));
        creatorMap.put(IntList.class, val -> Builder.of((IntList) val));
        creatorMap.put(LongList.class, val -> Builder.of((LongList) val));
        creatorMap.put(FloatList.class, val -> Builder.of((FloatList) val));
        creatorMap.put(DoubleList.class, val -> Builder.of((DoubleList) val));

        // The eight primitive-list entries above are NOT optional: PrimitiveList does not implement
        // java.util.List, so the instanceof chain in of(Object) has no branch for them and dropping an entry
        // would silently downgrade of(Object) to a plain Builder for that type.
        //
        // Keys are matched against val.getClass(), so only concrete classes can ever hit this lookup -
        // an interface key would be dead weight. For the collection types below the lookup is only a fast
        // path: anything not listed still reaches the right builder through the instanceof chain in
        // of(Object), at a slightly higher cost.
        creatorMap.put(ArrayList.class, val -> Builder.of((List) val));
        creatorMap.put(LinkedList.class, val -> Builder.of((List) val));

        creatorMap.put(HashSet.class, val -> Builder.of((Collection) val));
        creatorMap.put(LinkedHashSet.class, val -> Builder.of((Collection) val));

        creatorMap.put(HashMap.class, val -> Builder.of((Map) val));
        creatorMap.put(LinkedHashMap.class, val -> Builder.of((Map) val));
        creatorMap.put(TreeMap.class, val -> Builder.of((Map) val));

        creatorMap.put(Multiset.class, val -> Builder.of((Multiset) val));

        creatorMap.put(Multimap.class, val -> Builder.of((Multimap) val));
        creatorMap.put(ListMultimap.class, val -> Builder.of((Multimap) val));
        creatorMap.put(SetMultimap.class, val -> Builder.of((Multimap) val));

        creatorMap.put(RowDataset.class, val -> Builder.of((Dataset) val));
    }

    /**
     * Creates a Builder for the given value. This method automatically selects the most appropriate
     * specialized builder based on the runtime type of the value. If the value is a known collection
     * type (List, Set, Map, etc.), a specialized builder is returned. Otherwise, a generic Builder
     * is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String result = Builder.of(new StringBuilder("hello"))
     *     .accept(sb -> sb.append(" world"))
     *     .apply(StringBuilder::toString);            // returns "hello world"
     *
     * Object rawList = new ArrayList<String>();
     * Builder<?> detected = Builder.of(rawList);      // runtime class is ListBuilder
     *
     * try {
     *     Builder.of((Object) null);
     * } catch (IllegalArgumentException e) {
     *     // null value rejected
     * }
     * }</pre>
     *
     * @param <T> the type of the value to wrap
     * @param value the value to wrap in a builder; must not be {@code null}
     * @return an appropriate {@code Builder} instance for the given value; never {@code null}
     * @throws IllegalArgumentException if the specified {@code value} is {@code null}.
     */
    @SuppressWarnings("rawtypes")
    public static <T> Builder<T> of(final T value) throws IllegalArgumentException {
        N.checkArgNotNull(value, cs.value);

        final Function<Object, Builder> func = creatorMap.get(value.getClass());

        if (func != null) {
            return func.apply(value);
        }

        Builder result = null;

        if (value instanceof List) {
            result = of((List) value);
        } else if (value instanceof Multiset) {
            result = of((Multiset) value);
        } else if (value instanceof Collection) {
            result = of((Collection) value);
        } else if (value instanceof Map) {
            result = of((Map) value);
        } else if (value instanceof Multimap) {
            result = of((Multimap) value);
        } else if (value instanceof Dataset) {
            result = of((Dataset) value);
        } else {
            result = new Builder<>(value);
        }

        return result;
    }

    //    public static <T> Builder<T> get(final Supplier<T> supplier) {
    //        return new Builder<>(supplier.get());
    //    }

    /**
     * Returns the wrapped value held by this builder.
     *
     * <p>The same object reference passed to (or detected by) the factory method is returned;
     * any mutations performed through this builder are reflected in the returned object.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String str = Builder.of("hello").val();                 // returns "hello"
     *
     * IntList list = Builder.of(IntList.of(1, 2, 3)).val();   // returns [1, 2, 3]
     *
     * Map<String, Integer> map = Builder.of(new HashMap<String, Integer>())
     *     .put("a", 1).put("b", 2).val();            // returns {a=1, b=2}
     * }</pre>
     *
     * @return the wrapped value; never {@code null}
     */
    public T val() {
        return val;
    }

    /**
     * Performs the given action on the wrapped value and returns this builder for method chaining.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> result = Builder.of(new ArrayList<String>())
     *     .accept(list -> list.add("a"))
     *     .accept(list -> list.add("b"))
     *     .val();
     * }</pre>
     *
     * @param consumer the action to perform on the wrapped value; must not be {@code null}
     * @return this builder instance for method chaining
     * @throws IllegalArgumentException if {@code consumer} is {@code null}.
     */
    public Builder<T> accept(final Consumer<? super T> consumer) throws IllegalArgumentException {
        N.checkArgNotNull(consumer, cs.consumer);

        consumer.accept(val);

        return this;
    }

    /**
     * Applies the given function to the wrapped value and returns the result directly.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer size = Builder.of(list).apply(List::size);
     * }</pre>
     *
     * @param <R> the type of the result of the function
     * @param function the function to apply to the wrapped value; must not be {@code null}
     * @return the result of applying the function to the wrapped value
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     */
    public <R> R apply(final Function<? super T, ? extends R> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return function.apply(val);
    }

    /**
     * Creates a Stream containing only the wrapped value as a single element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Builder.of(myObject)
     *     .stream()
     *     .map(Object::toString)
     *     .forEach(System.out::println);
     * }</pre>
     *
     * @return a Stream containing the wrapped value as its only element
     */
    public Stream<T> stream() {
        return Stream.of(val);
    }

    /**
     * Specialized builder for {@link BooleanList} that provides fluent methods for adding, removing,
     * and modifying boolean elements. Each mutating method returns this builder so calls can be chained;
     * call {@link #val()} to obtain the wrapped {@code BooleanList}.
     *
     * @see BooleanList
     * @see Builder#of(BooleanList)
     */
    public static final class BooleanListBuilder extends Builder<BooleanList> {

        /**
         * Creates a builder wrapping the specified {@code BooleanList}. The wrapped value is not copied;
         * mutations made through this builder are applied to it directly.
         *
         * @param value the list to wrap; must not be {@code null}
         * @throws IllegalArgumentException if {@code value} is {@code null}.
         */
        BooleanListBuilder(final BooleanList value) throws IllegalArgumentException {
            super(value);
        }

        /**
         * Performs the given action on the wrapped {@code BooleanList} and returns this builder for method chaining.
         *
         * <p>Overridden only to narrow the return type: {@link Builder#accept(Consumer)} returns the general
         * {@code Builder}, which would end the chain of {@code BooleanListBuilder}-specific operations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * BooleanList result = Builder.of(BooleanList.of(true))
         *     .accept(l -> l.add(false))
         *     .add(true)
         *     .val();   // returns [true, false, true]
         * }</pre>
         *
         * @param consumer the action to perform on the wrapped value; must not be {@code null}
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        @Override
        public BooleanListBuilder accept(final Consumer<? super BooleanList> consumer) throws IllegalArgumentException {
            super.accept(consumer);

            return this;
        }

        /**
         * Sets the element at the specified position in the list to the specified value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * BooleanListBuilder lb = Builder.of(BooleanList.of(true, false, true));
         * BooleanList result = lb.set(0, false).val();          // replaces first element
         * try {
         *     lb.set(10, false);
         * } catch (IndexOutOfBoundsException e) {
         *     // invalid index
         * }
         * }</pre>
         *
         * @param index the index of the element to replace
         * @param e the boolean value to be stored at the specified position
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public BooleanListBuilder set(final int index, final boolean e) throws IndexOutOfBoundsException {
            val.set(index, e);

            return this;
        }

        /**
         * Appends the specified boolean value to the end of the list.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * BooleanListBuilder lb = Builder.of(BooleanList.of(true, false));
         * BooleanList result = lb.add(true).val();                           // returns [true, false, true]
         * BooleanList empty = Builder.of(BooleanList.of()).add(true).val();  // returns [true]
         * }</pre>
         *
         * @param e the boolean value to append
         * @return this builder instance
         */
        public BooleanListBuilder add(final boolean e) {
            val.add(e);

            return this;
        }

        /**
         * Inserts the specified boolean value at the specified position in the list.
         * Shifts the element currently at that position (if any) and any subsequent
         * elements to the right.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * BooleanListBuilder lb = Builder.of(BooleanList.of(true, false, true));
         * BooleanList result = lb.add(1, false).val();            // returns [true, false, false, true]
         * try {
         *     lb.add(10, false);
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * @param index the index at which the specified element is to be inserted
         * @param e the boolean value to be inserted
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public BooleanListBuilder add(final int index, final boolean e) throws IndexOutOfBoundsException {
            val.add(index, e);

            return this;
        }

        /**
         * Appends all of the elements in the specified BooleanList to the end of this list,
         * in the order that they are returned by the specified list's iterator.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * BooleanListBuilder lb = Builder.of(BooleanList.of(true, false));
         * BooleanList result = lb.addAll(BooleanList.of(true, false)).val();  // returns [true,false,true,false]
         * lb.addAll(BooleanList.of()).val();                                  // unchanged (empty argument)
         * }</pre>
         *
         * @param c the BooleanList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         */
        public BooleanListBuilder addAll(final BooleanList c) {
            val.addAll(c);

            return this;
        }

        /**
         * Inserts all of the elements in the specified BooleanList into this list,
         * starting at the specified position.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * BooleanListBuilder lb = Builder.of(BooleanList.of(true, false, true));
         * BooleanList result = lb.addAll(1, BooleanList.of(false, true)).val(); // insert at index 1
         * try {
         *     lb.addAll(10, BooleanList.of(false));
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * <p>The index is validated even when {@code c} is {@code null} or empty, so an out-of-range
         * index is reported consistently rather than only when there happens to be something to insert.</p>
         *
         * @param index the index at which to insert the first element from the specified list
         * @param c the BooleanList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public BooleanListBuilder addAll(final int index, final BooleanList c) throws IndexOutOfBoundsException {
            val.addAll(index, c);

            return this;
        }

        /**
         * Removes the first occurrence of the specified boolean value from this list, if it is present.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * BooleanListBuilder lb = Builder.of(BooleanList.of(true, false, true));
         * BooleanList result = lb.remove(false).val();  // returns [true, true]
         * lb.remove(true); lb.remove(true);             // removes both true elements; list is now []
         * }</pre>
         *
         * @param e the boolean value to be removed from this list, if present
         * @return this builder instance
         */
        public BooleanListBuilder remove(final boolean e) {
            val.remove(e);

            return this;
        }

        /**
         * Removes from this list all of its elements that are contained in the specified BooleanList.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * BooleanListBuilder lb = Builder.of(BooleanList.of(true, false, true, false));
         * BooleanList result = lb.removeAll(BooleanList.of(true, true)).val();  // returns [false,false]
         * lb.removeAll(BooleanList.of()).val();                                 // unchanged (empty argument)
         * }</pre>
         *
         * @param c the BooleanList containing elements to be removed from this list; may be {@code null} or
         *        empty, in which case the list is left unchanged
         * @return this builder instance
         */
        public BooleanListBuilder removeAll(final BooleanList c) {
            val.removeAll(c);

            return this;
        }
    }

    /**
     * Specialized builder for {@link CharList} that provides fluent methods for adding, removing,
     * and modifying char elements. Each mutating method returns this builder so calls can be chained;
     * call {@link #val()} to obtain the wrapped {@code CharList}.
     *
     * @see CharList
     * @see Builder#of(CharList)
     */
    public static final class CharListBuilder extends Builder<CharList> {

        /**
         * Creates a builder wrapping the specified {@code CharList}. The wrapped value is not copied;
         * mutations made through this builder are applied to it directly.
         *
         * @param value the list to wrap; must not be {@code null}
         * @throws IllegalArgumentException if {@code value} is {@code null}.
         */
        CharListBuilder(final CharList value) throws IllegalArgumentException {
            super(value);
        }

        /**
         * Performs the given action on the wrapped {@code CharList} and returns this builder for method chaining.
         *
         * <p>Overridden only to narrow the return type: {@link Builder#accept(Consumer)} returns the general
         * {@code Builder}, which would end the chain of {@code CharListBuilder}-specific operations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CharList result = Builder.of(CharList.of('a'))
         *     .accept(l -> l.add('b'))
         *     .add('c')
         *     .val();   // returns [a, b, c]
         * }</pre>
         *
         * @param consumer the action to perform on the wrapped value; must not be {@code null}
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        @Override
        public CharListBuilder accept(final Consumer<? super CharList> consumer) throws IllegalArgumentException {
            super.accept(consumer);

            return this;
        }

        /**
         * Sets the element at the specified position in the list to the specified value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CharListBuilder lb = Builder.of(CharList.of('a', 'b', 'c'));
         * CharList result = lb.set(0, 'd').val();          // replaces first element
         * try {
         *     lb.set(10, 'd');
         * } catch (IndexOutOfBoundsException e) {
         *     // invalid index
         * }
         * }</pre>
         *
         * @param index the index of the element to replace
         * @param e the char value to be stored at the specified position
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public CharListBuilder set(final int index, final char e) throws IndexOutOfBoundsException {
            val.set(index, e);

            return this;
        }

        /**
         * Appends the specified char value to the end of the list.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CharListBuilder lb = Builder.of(CharList.of('a', 'b'));
         * CharList result = lb.add('c').val();                        // returns [a, b, c]
         * CharList empty = Builder.of(CharList.of()).add('a').val();  // returns [a]
         * }</pre>
         *
         * @param e the char value to append
         * @return this builder instance
         */
        public CharListBuilder add(final char e) {
            val.add(e);

            return this;
        }

        /**
         * Inserts the specified char value at the specified position in the list.
         * Shifts the element currently at that position (if any) and any subsequent
         * elements to the right.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CharListBuilder lb = Builder.of(CharList.of('a', 'b', 'c'));
         * CharList result = lb.add(1, 'd').val();            // returns [a, d, b, c]
         * try {
         *     lb.add(10, 'd');
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * @param index the index at which the specified element is to be inserted
         * @param e the char value to be inserted
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public CharListBuilder add(final int index, final char e) throws IndexOutOfBoundsException {
            val.add(index, e);

            return this;
        }

        /**
         * Appends all of the elements in the specified CharList to the end of this list,
         * in the order that they are returned by the specified list's iterator.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CharListBuilder lb = Builder.of(CharList.of('a', 'b'));
         * CharList result = lb.addAll(CharList.of('c', 'd')).val();  // returns [a,b,c,d]
         * lb.addAll(CharList.of()).val();                            // unchanged (empty argument)
         * }</pre>
         *
         * @param c the CharList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         */
        public CharListBuilder addAll(final CharList c) {
            val.addAll(c);

            return this;
        }

        /**
         * Inserts all of the elements in the specified CharList into this list,
         * starting at the specified position.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CharListBuilder lb = Builder.of(CharList.of('a', 'b', 'c'));
         * CharList result = lb.addAll(1, CharList.of('d', 'e')).val(); // insert at index 1
         * try {
         *     lb.addAll(10, CharList.of('d'));
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * <p>The index is validated even when {@code c} is {@code null} or empty, so an out-of-range
         * index is reported consistently rather than only when there happens to be something to insert.</p>
         *
         * @param index the index at which to insert the first element from the specified list
         * @param c the CharList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public CharListBuilder addAll(final int index, final CharList c) throws IndexOutOfBoundsException {
            val.addAll(index, c);

            return this;
        }

        /**
         * Removes the first occurrence of the specified char value from this list, if it is present.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CharListBuilder lb = Builder.of(CharList.of('a', 'b', 'c'));
         * CharList result = lb.remove('b').val();  // returns [a, c]
         * lb.remove('a'); lb.remove('a');          // second remove is no-op
         * }</pre>
         *
         * @param e the char value to be removed from this list, if present
         * @return this builder instance
         */
        public CharListBuilder remove(final char e) {
            val.remove(e);

            return this;
        }

        /**
         * Removes from this list all of its elements that are contained in the specified CharList.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CharListBuilder lb = Builder.of(CharList.of('a', 'b', 'c', 'd'));
         * CharList result = lb.removeAll(CharList.of('a', 'c')).val();  // returns [b,d]
         * lb.removeAll(CharList.of()).val();                            // unchanged (empty argument)
         * }</pre>
         *
         * @param c the CharList containing elements to be removed from this list; may be {@code null} or
         *        empty, in which case the list is left unchanged
         * @return this builder instance
         */
        public CharListBuilder removeAll(final CharList c) {
            val.removeAll(c);

            return this;
        }
    }

    /**
     * Specialized builder for {@link ByteList} that provides fluent methods for adding, removing,
     * and modifying byte elements. Each mutating method returns this builder so calls can be chained;
     * call {@link #val()} to obtain the wrapped {@code ByteList}.
     *
     * @see ByteList
     * @see Builder#of(ByteList)
     */
    public static final class ByteListBuilder extends Builder<ByteList> {

        /**
         * Creates a builder wrapping the specified {@code ByteList}. The wrapped value is not copied;
         * mutations made through this builder are applied to it directly.
         *
         * @param value the list to wrap; must not be {@code null}
         * @throws IllegalArgumentException if {@code value} is {@code null}.
         */
        ByteListBuilder(final ByteList value) throws IllegalArgumentException {
            super(value);
        }

        /**
         * Performs the given action on the wrapped {@code ByteList} and returns this builder for method chaining.
         *
         * <p>Overridden only to narrow the return type: {@link Builder#accept(Consumer)} returns the general
         * {@code Builder}, which would end the chain of {@code ByteListBuilder}-specific operations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ByteList result = Builder.of(ByteList.of((byte) 1))
         *     .accept(l -> l.add((byte) 2))
         *     .add((byte) 3)
         *     .val();   // returns [1, 2, 3]
         * }</pre>
         *
         * @param consumer the action to perform on the wrapped value; must not be {@code null}
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        @Override
        public ByteListBuilder accept(final Consumer<? super ByteList> consumer) throws IllegalArgumentException {
            super.accept(consumer);

            return this;
        }

        /**
         * Sets the element at the specified position in the list to the specified value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ByteListBuilder lb = Builder.of(ByteList.of((byte)1, (byte)2, (byte)3));
         * ByteList result = lb.set(0, (byte)4).val();          // replaces first element
         * try {
         *     lb.set(10, (byte)4);
         * } catch (IndexOutOfBoundsException e) {
         *     // invalid index
         * }
         * }</pre>
         *
         * @param index the index of the element to replace
         * @param e the byte value to be stored at the specified position
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public ByteListBuilder set(final int index, final byte e) throws IndexOutOfBoundsException {
            val.set(index, e);

            return this;
        }

        /**
         * Appends the specified byte value to the end of the list.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ByteListBuilder lb = Builder.of(ByteList.of((byte)1, (byte)2));
         * ByteList result = lb.add((byte)3).val();                        // returns [1, 2, 3]
         * ByteList empty = Builder.of(ByteList.of()).add((byte)1).val();  // returns [1]
         * }</pre>
         *
         * @param e the byte value to append
         * @return this builder instance
         */
        public ByteListBuilder add(final byte e) {
            val.add(e);

            return this;
        }

        /**
         * Inserts the specified byte value at the specified position in the list.
         * Shifts the element currently at that position (if any) and any subsequent
         * elements to the right.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ByteListBuilder lb = Builder.of(ByteList.of((byte)1, (byte)2, (byte)3));
         * ByteList result = lb.add(1, (byte)4).val();            // returns [1, 4, 2, 3]
         * try {
         *     lb.add(10, (byte)4);
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * @param index the index at which the specified element is to be inserted
         * @param e the byte value to be inserted
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public ByteListBuilder add(final int index, final byte e) throws IndexOutOfBoundsException {
            val.add(index, e);

            return this;
        }

        /**
         * Appends all of the elements in the specified ByteList to the end of this list,
         * in the order that they are returned by the specified list's iterator.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ByteListBuilder lb = Builder.of(ByteList.of((byte)1, (byte)2));
         * ByteList result = lb.addAll(ByteList.of((byte)3, (byte)4)).val();  // returns [1,2,3,4]
         * lb.addAll(ByteList.of()).val();                                    // unchanged (empty argument)
         * }</pre>
         *
         * @param c the ByteList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         */
        public ByteListBuilder addAll(final ByteList c) {
            val.addAll(c);

            return this;
        }

        /**
         * Inserts all of the elements in the specified ByteList into this list,
         * starting at the specified position.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ByteListBuilder lb = Builder.of(ByteList.of((byte)1, (byte)2, (byte)3));
         * ByteList result = lb.addAll(1, ByteList.of((byte)4, (byte)5)).val(); // insert at index 1
         * try {
         *     lb.addAll(10, ByteList.of((byte)4));
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * <p>The index is validated even when {@code c} is {@code null} or empty, so an out-of-range
         * index is reported consistently rather than only when there happens to be something to insert.</p>
         *
         * @param index the index at which to insert the first element from the specified list
         * @param c the ByteList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public ByteListBuilder addAll(final int index, final ByteList c) throws IndexOutOfBoundsException {
            val.addAll(index, c);

            return this;
        }

        /**
         * Removes the first occurrence of the specified byte value from this list, if it is present.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ByteListBuilder lb = Builder.of(ByteList.of((byte)1, (byte)2, (byte)3));
         * ByteList result = lb.remove((byte)2).val();  // returns [1, 3]
         * lb.remove((byte)1); lb.remove((byte)1);      // second remove is no-op
         * }</pre>
         *
         * @param e the byte value to be removed from this list, if present
         * @return this builder instance
         */
        public ByteListBuilder remove(final byte e) {
            val.remove(e);

            return this;
        }

        /**
         * Removes from this list all of its elements that are contained in the specified ByteList.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ByteListBuilder lb = Builder.of(ByteList.of((byte)1, (byte)2, (byte)3, (byte)4));
         * ByteList result = lb.removeAll(ByteList.of((byte)1, (byte)3)).val();  // returns [2,4]
         * lb.removeAll(ByteList.of()).val();                                    // unchanged (empty argument)
         * }</pre>
         *
         * @param c the ByteList containing elements to be removed from this list; may be {@code null} or
         *        empty, in which case the list is left unchanged
         * @return this builder instance
         */
        public ByteListBuilder removeAll(final ByteList c) {
            val.removeAll(c);

            return this;
        }
    }

    /**
     * Specialized builder for {@link ShortList} that provides fluent methods for adding, removing,
     * and modifying short elements. Each mutating method returns this builder so calls can be chained;
     * call {@link #val()} to obtain the wrapped {@code ShortList}.
     *
     * @see ShortList
     * @see Builder#of(ShortList)
     */
    public static final class ShortListBuilder extends Builder<ShortList> {

        /**
         * Creates a builder wrapping the specified {@code ShortList}. The wrapped value is not copied;
         * mutations made through this builder are applied to it directly.
         *
         * @param value the list to wrap; must not be {@code null}
         * @throws IllegalArgumentException if {@code value} is {@code null}.
         */
        ShortListBuilder(final ShortList value) throws IllegalArgumentException {
            super(value);
        }

        /**
         * Performs the given action on the wrapped {@code ShortList} and returns this builder for method chaining.
         *
         * <p>Overridden only to narrow the return type: {@link Builder#accept(Consumer)} returns the general
         * {@code Builder}, which would end the chain of {@code ShortListBuilder}-specific operations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ShortList result = Builder.of(ShortList.of((short) 1))
         *     .accept(l -> l.add((short) 2))
         *     .add((short) 3)
         *     .val();   // returns [1, 2, 3]
         * }</pre>
         *
         * @param consumer the action to perform on the wrapped value; must not be {@code null}
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        @Override
        public ShortListBuilder accept(final Consumer<? super ShortList> consumer) throws IllegalArgumentException {
            super.accept(consumer);

            return this;
        }

        /**
         * Sets the element at the specified position in the list to the specified value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ShortListBuilder lb = Builder.of(ShortList.of((short)10, (short)20, (short)30));
         * ShortList result = lb.set(0, (short)40).val();          // replaces first element
         * try {
         *     lb.set(10, (short)40);
         * } catch (IndexOutOfBoundsException e) {
         *     // invalid index
         * }
         * }</pre>
         *
         * @param index the index of the element to replace
         * @param e the short value to be stored at the specified position
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public ShortListBuilder set(final int index, final short e) throws IndexOutOfBoundsException {
            val.set(index, e);

            return this;
        }

        /**
         * Appends the specified short value to the end of the list.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ShortListBuilder lb = Builder.of(ShortList.of((short)10, (short)20));
         * ShortList result = lb.add((short)30).val();                         // returns [10, 20, 30]
         * ShortList empty = Builder.of(ShortList.of()).add((short)10).val();  // returns [10]
         * }</pre>
         *
         * @param e the short value to append
         * @return this builder instance
         */
        public ShortListBuilder add(final short e) {
            val.add(e);

            return this;
        }

        /**
         * Inserts the specified short value at the specified position in the list.
         * Shifts the element currently at that position (if any) and any subsequent
         * elements to the right.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ShortListBuilder lb = Builder.of(ShortList.of((short)10, (short)20, (short)30));
         * ShortList result = lb.add(1, (short)40).val();            // returns [10, 40, 20, 30]
         * try {
         *     lb.add(10, (short)40);
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * @param index the index at which the specified element is to be inserted
         * @param e the short value to be inserted
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public ShortListBuilder add(final int index, final short e) throws IndexOutOfBoundsException {
            val.add(index, e);

            return this;
        }

        /**
         * Appends all of the elements in the specified ShortList to the end of this list,
         * in the order that they are returned by the specified list's iterator.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ShortListBuilder lb = Builder.of(ShortList.of((short)10, (short)20));
         * ShortList result = lb.addAll(ShortList.of((short)30, (short)40)).val();  // returns [10,20,30,40]
         * lb.addAll(ShortList.of()).val();                                         // unchanged (empty argument)
         * }</pre>
         *
         * @param c the ShortList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         */
        public ShortListBuilder addAll(final ShortList c) {
            val.addAll(c);

            return this;
        }

        /**
         * Inserts all of the elements in the specified ShortList into this list,
         * starting at the specified position.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ShortListBuilder lb = Builder.of(ShortList.of((short)10, (short)20, (short)30));
         * ShortList result = lb.addAll(1, ShortList.of((short)40, (short)50)).val(); // insert at index 1
         * try {
         *     lb.addAll(10, ShortList.of((short)40));
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * <p>The index is validated even when {@code c} is {@code null} or empty, so an out-of-range
         * index is reported consistently rather than only when there happens to be something to insert.</p>
         *
         * @param index the index at which to insert the first element from the specified list
         * @param c the ShortList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public ShortListBuilder addAll(final int index, final ShortList c) throws IndexOutOfBoundsException {
            val.addAll(index, c);

            return this;
        }

        /**
         * Removes the first occurrence of the specified short value from this list, if it is present.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ShortListBuilder lb = Builder.of(ShortList.of((short)10, (short)20, (short)30));
         * ShortList result = lb.remove((short)20).val();  // returns [10, 30]
         * lb.remove((short)10); lb.remove((short)10);     // second remove is no-op
         * }</pre>
         *
         * @param e the short value to be removed from this list, if present
         * @return this builder instance
         */
        public ShortListBuilder remove(final short e) {
            val.remove(e);

            return this;
        }

        /**
         * Removes from this list all of its elements that are contained in the specified ShortList.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ShortListBuilder lb = Builder.of(ShortList.of((short)10, (short)20, (short)30, (short)40));
         * ShortList result = lb.removeAll(ShortList.of((short)10, (short)30)).val();  // returns [20,40]
         * lb.removeAll(ShortList.of()).val();                                         // unchanged (empty argument)
         * }</pre>
         *
         * @param c the ShortList containing elements to be removed from this list; may be {@code null} or
         *        empty, in which case the list is left unchanged
         * @return this builder instance
         */
        public ShortListBuilder removeAll(final ShortList c) {
            val.removeAll(c);

            return this;
        }
    }

    /**
     * Specialized builder for {@link IntList} that provides fluent methods for adding, removing,
     * and modifying int elements. Each mutating method returns this builder so calls can be chained;
     * call {@link #val()} to obtain the wrapped {@code IntList}.
     *
     * @see IntList
     * @see Builder#of(IntList)
     */
    public static final class IntListBuilder extends Builder<IntList> {

        /**
         * Creates a builder wrapping the specified {@code IntList}. The wrapped value is not copied;
         * mutations made through this builder are applied to it directly.
         *
         * @param value the list to wrap; must not be {@code null}
         * @throws IllegalArgumentException if {@code value} is {@code null}.
         */
        IntListBuilder(final IntList value) throws IllegalArgumentException {
            super(value);
        }

        /**
         * Performs the given action on the wrapped {@code IntList} and returns this builder for method chaining.
         *
         * <p>Overridden only to narrow the return type: {@link Builder#accept(Consumer)} returns the general
         * {@code Builder}, which would end the chain of {@code IntListBuilder}-specific operations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * IntList result = Builder.of(IntList.of(1))
         *     .accept(l -> l.add(2))
         *     .add(3)
         *     .val();   // returns [1, 2, 3]
         * }</pre>
         *
         * @param consumer the action to perform on the wrapped value; must not be {@code null}
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        @Override
        public IntListBuilder accept(final Consumer<? super IntList> consumer) throws IllegalArgumentException {
            super.accept(consumer);

            return this;
        }

        /**
         * Sets the element at the specified position in the list to the specified value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * IntListBuilder lb = Builder.of(IntList.of(1, 2, 3));
         * IntList result = lb.set(0, 4).val();          // replaces first element
         * try {
         *     lb.set(10, 4);
         * } catch (IndexOutOfBoundsException e) {
         *     // invalid index
         * }
         * }</pre>
         *
         * @param index the index of the element to replace
         * @param e the int value to be stored at the specified position
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public IntListBuilder set(final int index, final int e) throws IndexOutOfBoundsException {
            val.set(index, e);

            return this;
        }

        /**
         * Appends the specified int value to the end of the list.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * IntListBuilder lb = Builder.of(IntList.of(1, 2));
         * IntList result = lb.add(3).val();                       // returns [1, 2, 3]
         * IntList empty = Builder.of(IntList.of()).add(1).val();  // returns [1]
         * }</pre>
         *
         * @param e the int value to append
         * @return this builder instance
         */
        public IntListBuilder add(final int e) {
            val.add(e);

            return this;
        }

        /**
         * Inserts the specified int value at the specified position in the list.
         * Shifts the element currently at that position (if any) and any subsequent
         * elements to the right.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * IntListBuilder lb = Builder.of(IntList.of(1, 2, 3));
         * IntList result = lb.add(1, 4).val();            // returns [1, 4, 2, 3]
         * try {
         *     lb.add(10, 4);
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * @param index the index at which the specified element is to be inserted
         * @param e the int value to be inserted
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public IntListBuilder add(final int index, final int e) throws IndexOutOfBoundsException {
            val.add(index, e);

            return this;
        }

        /**
         * Appends all of the elements in the specified IntList to the end of this list,
         * in the order that they are returned by the specified list's iterator.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * IntListBuilder lb = Builder.of(IntList.of(1, 2));
         * IntList result = lb.addAll(IntList.of(3, 4)).val();  // returns [1,2,3,4]
         * lb.addAll(IntList.of()).val();                       // unchanged (empty argument)
         * }</pre>
         *
         * @param c the IntList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         */
        public IntListBuilder addAll(final IntList c) {
            val.addAll(c);

            return this;
        }

        /**
         * Inserts all of the elements in the specified IntList into this list,
         * starting at the specified position.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * IntListBuilder lb = Builder.of(IntList.of(1, 2, 3));
         * IntList result = lb.addAll(1, IntList.of(4, 5)).val(); // insert at index 1
         * try {
         *     lb.addAll(10, IntList.of(4));
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * <p>The index is validated even when {@code c} is {@code null} or empty, so an out-of-range
         * index is reported consistently rather than only when there happens to be something to insert.</p>
         *
         * @param index the index at which to insert the first element from the specified list
         * @param c the IntList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public IntListBuilder addAll(final int index, final IntList c) throws IndexOutOfBoundsException {
            val.addAll(index, c);

            return this;
        }

        /**
         * Removes the first occurrence of the specified int value from this list, if it is present.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * IntListBuilder lb = Builder.of(IntList.of(1, 2, 3));
         * IntList result = lb.remove(2).val();  // returns [1, 3]
         * lb.remove(1); lb.remove(1);           // second remove is no-op
         * }</pre>
         *
         * @param e the int value to be removed from this list, if present
         * @return this builder instance
         */
        public IntListBuilder remove(final int e) {
            val.remove(e);

            return this;
        }

        /**
         * Removes from this list all of its elements that are contained in the specified IntList.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * IntListBuilder lb = Builder.of(IntList.of(1, 2, 3, 4));
         * IntList result = lb.removeAll(IntList.of(1, 3)).val();  // returns [2,4]
         * lb.removeAll(IntList.of()).val();                       // unchanged (empty argument)
         * }</pre>
         *
         * @param c the IntList containing elements to be removed from this list; may be {@code null} or
         *        empty, in which case the list is left unchanged
         * @return this builder instance
         */
        public IntListBuilder removeAll(final IntList c) {
            val.removeAll(c);

            return this;
        }
    }

    /**
     * Specialized builder for {@link LongList} that provides fluent methods for adding, removing,
     * and modifying long elements. Each mutating method returns this builder so calls can be chained;
     * call {@link #val()} to obtain the wrapped {@code LongList}.
     *
     * @see LongList
     * @see Builder#of(LongList)
     */
    public static final class LongListBuilder extends Builder<LongList> {

        /**
         * Creates a builder wrapping the specified {@code LongList}. The wrapped value is not copied;
         * mutations made through this builder are applied to it directly.
         *
         * @param value the list to wrap; must not be {@code null}
         * @throws IllegalArgumentException if {@code value} is {@code null}.
         */
        LongListBuilder(final LongList value) throws IllegalArgumentException {
            super(value);
        }

        /**
         * Performs the given action on the wrapped {@code LongList} and returns this builder for method chaining.
         *
         * <p>Overridden only to narrow the return type: {@link Builder#accept(Consumer)} returns the general
         * {@code Builder}, which would end the chain of {@code LongListBuilder}-specific operations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * LongList result = Builder.of(LongList.of(1L))
         *     .accept(l -> l.add(2L))
         *     .add(3L)
         *     .val();   // returns [1, 2, 3]
         * }</pre>
         *
         * @param consumer the action to perform on the wrapped value; must not be {@code null}
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        @Override
        public LongListBuilder accept(final Consumer<? super LongList> consumer) throws IllegalArgumentException {
            super.accept(consumer);

            return this;
        }

        /**
         * Sets the element at the specified position in the list to the specified value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * LongListBuilder lb = Builder.of(LongList.of(100L, 200L, 300L));
         * LongList result = lb.set(0, 400L).val();          // replaces first element
         * try {
         *     lb.set(10, 400L);
         * } catch (IndexOutOfBoundsException e) {
         *     // invalid index
         * }
         * }</pre>
         *
         * @param index the index of the element to replace
         * @param e the long value to be stored at the specified position
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public LongListBuilder set(final int index, final long e) throws IndexOutOfBoundsException {
            val.set(index, e);

            return this;
        }

        /**
         * Appends the specified long value to the end of the list.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * LongListBuilder lb = Builder.of(LongList.of(100L, 200L));
         * LongList result = lb.add(300L).val();                        // returns [100, 200, 300]
         * LongList empty = Builder.of(LongList.of()).add(100L).val();  // returns [100]
         * }</pre>
         *
         * @param e the long value to append
         * @return this builder instance
         */
        public LongListBuilder add(final long e) {
            val.add(e);

            return this;
        }

        /**
         * Inserts the specified long value at the specified position in the list.
         * Shifts the element currently at that position (if any) and any subsequent
         * elements to the right.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * LongListBuilder lb = Builder.of(LongList.of(100L, 200L, 300L));
         * LongList result = lb.add(1, 400L).val();            // returns [100, 400, 200, 300]
         * try {
         *     lb.add(10, 400L);
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * @param index the index at which the specified element is to be inserted
         * @param e the long value to be inserted
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public LongListBuilder add(final int index, final long e) throws IndexOutOfBoundsException {
            val.add(index, e);

            return this;
        }

        /**
         * Appends all of the elements in the specified LongList to the end of this list,
         * in the order that they are returned by the specified list's iterator.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * LongListBuilder lb = Builder.of(LongList.of(100L, 200L));
         * LongList result = lb.addAll(LongList.of(300L, 400L)).val();  // returns [100,200,300,400]
         * lb.addAll(LongList.of()).val();                              // unchanged (empty argument)
         * }</pre>
         *
         * @param c the LongList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         */
        public LongListBuilder addAll(final LongList c) {
            val.addAll(c);

            return this;
        }

        /**
         * Inserts all of the elements in the specified LongList into this list,
         * starting at the specified position.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * LongListBuilder lb = Builder.of(LongList.of(100L, 200L, 300L));
         * LongList result = lb.addAll(1, LongList.of(400L, 500L)).val(); // insert at index 1
         * try {
         *     lb.addAll(10, LongList.of(400L));
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * <p>The index is validated even when {@code c} is {@code null} or empty, so an out-of-range
         * index is reported consistently rather than only when there happens to be something to insert.</p>
         *
         * @param index the index at which to insert the first element from the specified list
         * @param c the LongList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public LongListBuilder addAll(final int index, final LongList c) throws IndexOutOfBoundsException {
            val.addAll(index, c);

            return this;
        }

        /**
         * Removes the first occurrence of the specified long value from this list, if it is present.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * LongListBuilder lb = Builder.of(LongList.of(100L, 200L, 300L));
         * LongList result = lb.remove(200L).val();  // returns [100, 300]
         * lb.remove(100L); lb.remove(100L);         // second remove is no-op
         * }</pre>
         *
         * @param e the long value to be removed from this list, if present
         * @return this builder instance
         */
        public LongListBuilder remove(final long e) {
            val.remove(e);

            return this;
        }

        /**
         * Removes from this list all of its elements that are contained in the specified LongList.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * LongListBuilder lb = Builder.of(LongList.of(100L, 200L, 300L, 400L));
         * LongList result = lb.removeAll(LongList.of(100L, 300L)).val();  // returns [200,400]
         * lb.removeAll(LongList.of()).val();                              // unchanged (empty argument)
         * }</pre>
         *
         * @param c the LongList containing elements to be removed from this list; may be {@code null} or
         *        empty, in which case the list is left unchanged
         * @return this builder instance
         */
        public LongListBuilder removeAll(final LongList c) {
            val.removeAll(c);

            return this;
        }
    }

    /**
     * Specialized builder for {@link FloatList} that provides fluent methods for adding, removing,
     * and modifying float elements. Each mutating method returns this builder so calls can be chained;
     * call {@link #val()} to obtain the wrapped {@code FloatList}.
     *
     * @see FloatList
     * @see Builder#of(FloatList)
     */
    public static final class FloatListBuilder extends Builder<FloatList> {

        /**
         * Creates a builder wrapping the specified {@code FloatList}. The wrapped value is not copied;
         * mutations made through this builder are applied to it directly.
         *
         * @param value the list to wrap; must not be {@code null}
         * @throws IllegalArgumentException if {@code value} is {@code null}.
         */
        FloatListBuilder(final FloatList value) throws IllegalArgumentException {
            super(value);
        }

        /**
         * Performs the given action on the wrapped {@code FloatList} and returns this builder for method chaining.
         *
         * <p>Overridden only to narrow the return type: {@link Builder#accept(Consumer)} returns the general
         * {@code Builder}, which would end the chain of {@code FloatListBuilder}-specific operations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * FloatList result = Builder.of(FloatList.of(1.5f))
         *     .accept(l -> l.add(2.5f))
         *     .add(3.5f)
         *     .val();   // returns [1.5, 2.5, 3.5]
         * }</pre>
         *
         * @param consumer the action to perform on the wrapped value; must not be {@code null}
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        @Override
        public FloatListBuilder accept(final Consumer<? super FloatList> consumer) throws IllegalArgumentException {
            super.accept(consumer);

            return this;
        }

        /**
         * Sets the element at the specified position in the list to the specified value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * FloatListBuilder lb = Builder.of(FloatList.of(1.5f, 2.5f, 3.5f));
         * FloatList result = lb.set(0, 4.5f).val();          // replaces first element
         * try {
         *     lb.set(10, 4.5f);
         * } catch (IndexOutOfBoundsException e) {
         *     // invalid index
         * }
         * }</pre>
         *
         * @param index the index of the element to replace
         * @param e the float value to be stored at the specified position
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public FloatListBuilder set(final int index, final float e) throws IndexOutOfBoundsException {
            val.set(index, e);

            return this;
        }

        /**
         * Appends the specified float value to the end of the list.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * FloatListBuilder lb = Builder.of(FloatList.of(1.5f, 2.5f));
         * FloatList result = lb.add(3.5f).val();                         // returns [1.5, 2.5, 3.5]
         * FloatList empty = Builder.of(FloatList.of()).add(1.5f).val();  // returns [1.5]
         * }</pre>
         *
         * @param e the float value to append
         * @return this builder instance
         */
        public FloatListBuilder add(final float e) {
            val.add(e);

            return this;
        }

        /**
         * Inserts the specified float value at the specified position in the list.
         * Shifts the element currently at that position (if any) and any subsequent
         * elements to the right.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * FloatListBuilder lb = Builder.of(FloatList.of(1.5f, 2.5f, 3.5f));
         * FloatList result = lb.add(1, 4.5f).val();            // returns [1.5, 4.5, 2.5, 3.5]
         * try {
         *     lb.add(10, 4.5f);
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * @param index the index at which the specified element is to be inserted
         * @param e the float value to be inserted
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public FloatListBuilder add(final int index, final float e) throws IndexOutOfBoundsException {
            val.add(index, e);

            return this;
        }

        /**
         * Appends all of the elements in the specified FloatList to the end of this list,
         * in the order that they are returned by the specified list's iterator.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * FloatListBuilder lb = Builder.of(FloatList.of(1.5f, 2.5f));
         * FloatList result = lb.addAll(FloatList.of(3.5f, 4.5f)).val();  // returns [1.5,2.5,3.5,4.5]
         * lb.addAll(FloatList.of()).val();                               // unchanged (empty argument)
         * }</pre>
         *
         * @param c the FloatList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         */
        public FloatListBuilder addAll(final FloatList c) {
            val.addAll(c);

            return this;
        }

        /**
         * Inserts all of the elements in the specified FloatList into this list,
         * starting at the specified position.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * FloatListBuilder lb = Builder.of(FloatList.of(1.5f, 2.5f, 3.5f));
         * FloatList result = lb.addAll(1, FloatList.of(4.5f, 5.5f)).val(); // insert at index 1
         * try {
         *     lb.addAll(10, FloatList.of(4.5f));
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * <p>The index is validated even when {@code c} is {@code null} or empty, so an out-of-range
         * index is reported consistently rather than only when there happens to be something to insert.</p>
         *
         * @param index the index at which to insert the first element from the specified list
         * @param c the FloatList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public FloatListBuilder addAll(final int index, final FloatList c) throws IndexOutOfBoundsException {
            val.addAll(index, c);

            return this;
        }

        /**
         * Removes the first occurrence of the specified float value from this list, if it is present.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * FloatListBuilder lb = Builder.of(FloatList.of(1.5f, 2.5f, 3.5f));
         * FloatList result = lb.remove(2.5f).val();  // returns [1.5, 3.5]
         * lb.remove(1.5f); lb.remove(1.5f);          // second remove is no-op
         * }</pre>
         *
         * @param e the float value to be removed from this list, if present
         * @return this builder instance
         */
        public FloatListBuilder remove(final float e) {
            val.remove(e);

            return this;
        }

        /**
         * Removes from this list all of its elements that are contained in the specified FloatList.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * FloatListBuilder lb = Builder.of(FloatList.of(1.5f, 2.5f, 3.5f, 4.5f));
         * FloatList result = lb.removeAll(FloatList.of(1.5f, 3.5f)).val();  // returns [2.5,4.5]
         * lb.removeAll(FloatList.of()).val();                               // unchanged (empty argument)
         * }</pre>
         *
         * @param c the FloatList containing elements to be removed from this list; may be {@code null} or
         *        empty, in which case the list is left unchanged
         * @return this builder instance
         */
        public FloatListBuilder removeAll(final FloatList c) {
            val.removeAll(c);

            return this;
        }
    }

    /**
     * Specialized builder for {@link DoubleList} that provides fluent methods for adding, removing,
     * and modifying double elements. Each mutating method returns this builder so calls can be chained;
     * call {@link #val()} to obtain the wrapped {@code DoubleList}.
     *
     * @see DoubleList
     * @see Builder#of(DoubleList)
     */
    public static final class DoubleListBuilder extends Builder<DoubleList> {

        /**
         * Creates a builder wrapping the specified {@code DoubleList}. The wrapped value is not copied;
         * mutations made through this builder are applied to it directly.
         *
         * @param value the list to wrap; must not be {@code null}
         * @throws IllegalArgumentException if {@code value} is {@code null}.
         */
        DoubleListBuilder(final DoubleList value) throws IllegalArgumentException {
            super(value);
        }

        /**
         * Performs the given action on the wrapped {@code DoubleList} and returns this builder for method chaining.
         *
         * <p>Overridden only to narrow the return type: {@link Builder#accept(Consumer)} returns the general
         * {@code Builder}, which would end the chain of {@code DoubleListBuilder}-specific operations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * DoubleList result = Builder.of(DoubleList.of(1.0))
         *     .accept(l -> l.add(2.0))
         *     .add(3.0)
         *     .val();   // returns [1.0, 2.0, 3.0]
         * }</pre>
         *
         * @param consumer the action to perform on the wrapped value; must not be {@code null}
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        @Override
        public DoubleListBuilder accept(final Consumer<? super DoubleList> consumer) throws IllegalArgumentException {
            super.accept(consumer);

            return this;
        }

        /**
         * Sets the element at the specified position in the list to the specified value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * DoubleListBuilder lb = Builder.of(DoubleList.of(1.0, 2.0, 3.0));
         * DoubleList result = lb.set(0, 4.0).val();          // replaces first element
         * try {
         *     lb.set(10, 4.0);
         * } catch (IndexOutOfBoundsException e) {
         *     // invalid index
         * }
         * }</pre>
         *
         * @param index the index of the element to replace
         * @param e the double value to be stored at the specified position
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public DoubleListBuilder set(final int index, final double e) throws IndexOutOfBoundsException {
            val.set(index, e);

            return this;
        }

        /**
         * Appends the specified double value to the end of the list.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * DoubleListBuilder lb = Builder.of(DoubleList.of(1.0, 2.0));
         * DoubleList result = lb.add(3.0).val();                          // returns [1.0, 2.0, 3.0]
         * DoubleList empty = Builder.of(DoubleList.of()).add(1.0).val();  // returns [1.0]
         * }</pre>
         *
         * @param e the double value to append
         * @return this builder instance
         */
        public DoubleListBuilder add(final double e) {
            val.add(e);

            return this;
        }

        /**
         * Inserts the specified double value at the specified position in the list.
         * Shifts the element currently at that position (if any) and any subsequent
         * elements to the right.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * DoubleListBuilder lb = Builder.of(DoubleList.of(1.0, 2.0, 3.0));
         * DoubleList result = lb.add(1, 4.0).val();            // returns [1.0, 4.0, 2.0, 3.0]
         * try {
         *     lb.add(10, 4.0);
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * @param index the index at which the specified element is to be inserted
         * @param e the double value to be inserted
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public DoubleListBuilder add(final int index, final double e) throws IndexOutOfBoundsException {
            val.add(index, e);

            return this;
        }

        /**
         * Appends all of the elements in the specified DoubleList to the end of this list,
         * in the order that they are returned by the specified list's iterator.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * DoubleListBuilder lb = Builder.of(DoubleList.of(1.0, 2.0));
         * DoubleList result = lb.addAll(DoubleList.of(3.0, 4.0)).val();  // returns [1.0,2.0,3.0,4.0]
         * lb.addAll(DoubleList.of()).val();                              // unchanged (empty argument)
         * }</pre>
         *
         * @param c the DoubleList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         */
        public DoubleListBuilder addAll(final DoubleList c) {
            val.addAll(c);

            return this;
        }

        /**
         * Inserts all of the elements in the specified DoubleList into this list,
         * starting at the specified position.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * DoubleListBuilder lb = Builder.of(DoubleList.of(1.0, 2.0, 3.0));
         * DoubleList result = lb.addAll(1, DoubleList.of(4.0, 5.0)).val(); // insert at index 1
         * try {
         *     lb.addAll(10, DoubleList.of(4.0));
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * <p>The index is validated even when {@code c} is {@code null} or empty, so an out-of-range
         * index is reported consistently rather than only when there happens to be something to insert.</p>
         *
         * @param index the index at which to insert the first element from the specified list
         * @param c the DoubleList containing elements to be added to this list; may be {@code null} or empty,
         *        in which case the list is left unchanged
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public DoubleListBuilder addAll(final int index, final DoubleList c) throws IndexOutOfBoundsException {
            val.addAll(index, c);

            return this;
        }

        /**
         * Removes the first occurrence of the specified double value from this list, if it is present.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * DoubleListBuilder lb = Builder.of(DoubleList.of(1.0, 2.0, 3.0));
         * DoubleList result = lb.remove(2.0).val();  // returns [1.0, 3.0]
         * lb.remove(1.0); lb.remove(1.0);            // second remove is no-op
         * }</pre>
         *
         * @param e the double value to be removed from this list, if present
         * @return this builder instance
         */
        public DoubleListBuilder remove(final double e) {
            val.remove(e);

            return this;
        }

        /**
         * Removes from this list all of its elements that are contained in the specified DoubleList.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * DoubleListBuilder lb = Builder.of(DoubleList.of(1.0, 2.0, 3.0, 4.0));
         * DoubleList result = lb.removeAll(DoubleList.of(1.0, 3.0)).val();  // returns [2.0,4.0]
         * lb.removeAll(DoubleList.of()).val();                              // unchanged (empty argument)
         * }</pre>
         *
         * @param c the DoubleList containing elements to be removed from this list; may be {@code null} or
         *        empty, in which case the list is left unchanged
         * @return this builder instance
         */
        public DoubleListBuilder removeAll(final DoubleList c) {
            val.removeAll(c);

            return this;
        }
    }

    /**
     * Specialized builder for {@link List} that provides fluent methods for adding, removing,
     * and modifying elements. This builder extends {@link CollectionBuilder} with List-specific
     * operations such as indexed insertion and removal. Each mutating method returns this builder
     * so calls can be chained; call {@link #val()} to obtain the wrapped list.
     *
     * @param <T> the element type
     * @param <L> the concrete list type being built
     * @see List
     * @see CollectionBuilder
     * @see Builder#of(List)
     */
    public static final class ListBuilder<T, L extends List<T>> extends CollectionBuilder<T, L> {

        /**
         * Creates a builder wrapping the specified list. The wrapped value is not copied;
         * mutations made through this builder are applied to it directly.
         *
         * @param c the list to wrap; must not be {@code null}
         * @throws IllegalArgumentException if {@code c} is {@code null}.
         */
        ListBuilder(final L c) throws IllegalArgumentException {
            super(c);
        }

        /**
         * Performs the given action on the wrapped {@code L} and returns this builder for method chaining.
         *
         * <p>Overridden only to narrow the return type: {@link Builder#accept(Consumer)} returns the general
         * {@code Builder}, which would end the chain of {@code ListBuilder<T, L>}-specific operations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * List<String> result = Builder.of(new ArrayList<String>())
         *     .add("a")
         *     .accept(l -> l.add("b"))
         *     .add("c")
         *     .val();   // returns [a, b, c]
         * }</pre>
         *
         * @param consumer the action to perform on the wrapped value; must not be {@code null}
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        @Override
        public ListBuilder<T, L> accept(final Consumer<? super L> consumer) throws IllegalArgumentException {
            super.accept(consumer);

            return this;
        }

        /**
         * Replaces the element at the specified position in the list with the specified element.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ListBuilder<String, ArrayList<String>> lb = Builder.of(new ArrayList<>(Arrays.asList("Alice", "Bob")));
         * List<String> result = lb.set(1, "Charlie").val();   // returns [Alice, Charlie]
         * }</pre>
         *
         * @param index the index of the element to replace
         * @param e the element to store at the specified position
         * @return this builder instance for method chaining
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public ListBuilder<T, L> set(final int index, final T e) throws IndexOutOfBoundsException {
            val.set(index, e);

            return this;
        }

        /**
         * Appends the specified element to the end of the list.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ListBuilder<String, ArrayList<String>> lb = Builder.of(new ArrayList<String>());
         * List<String> result = lb.add("Alice").add("Bob").val();  // returns [Alice, Bob]
         * lb.add(null);                                            // null allowed if list permits
         * }</pre>
         *
         * @param e the element to append; may be {@code null} if the underlying list permits {@code null} elements
         * @return this builder instance for method chaining
         */
        @Override
        public ListBuilder<T, L> add(final T e) {
            val.add(e);

            return this;
        }

        /**
         * Appends all of the elements in the specified collection to the end of the list,
         * in the order that they are returned by the specified collection's iterator.
         * Does nothing if the collection is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ListBuilder<String, ArrayList<String>> lb = Builder.of(new ArrayList<String>());
         * lb.addAll(Arrays.asList("Alice", "Bob")).val();  // returns [Alice, Bob]
         * lb.addAll((Collection<String>) null).val();      // returns [Alice, Bob] (null is ignored)
         * }</pre>
         *
         * @param c the collection containing elements to be added to the list
         * @return this builder instance for method chaining
         */
        @Override
        public ListBuilder<T, L> addAll(final Collection<? extends T> c) {
            if (N.notEmpty(c)) {
                val.addAll(c);
            }

            return this;
        }

        /**
         * Appends all of the elements in the specified array to the end of the list,
         * in the order that they appear in the array. Does nothing if the array is
         * {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ListBuilder<String, ArrayList<String>> lb = Builder.of(new ArrayList<String>());
         * lb.addAll("Alice", "Bob").val();   // returns [Alice, Bob]
         * lb.addAll((String[]) null).val();  // returns [Alice, Bob] (null is ignored)
         * }</pre>
         *
         * @param a the array containing elements to be added to the list
         * @return this builder instance for method chaining
         */
        @SafeVarargs
        @Override
        public final ListBuilder<T, L> addAll(final T... a) {
            if (N.notEmpty(a)) {
                val.addAll(Arrays.asList(a));
            }

            return this;
        }

        /**
         * Removes the first occurrence of the specified element from the list, if it is present.
         * If the list does not contain the element, it is unchanged.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ListBuilder<String, ArrayList<String>> lb = Builder.of(new ArrayList<>());
         * lb.add("Alice").add("Bob");
         * lb.remove("Alice").val();  // returns [Bob]
         * lb.remove("Zed").val();    // returns [Bob] (not present)
         * }</pre>
         *
         * <p><b>Note:</b> for a list of boxed integers this overload competes with
         * {@link #remove(int)}, exactly as {@link List#remove(Object)} competes with
         * {@link List#remove(int)}. An {@code int} argument always selects the index-based overload:
         * {@code Builder.of(intList).remove(1)} removes the element <i>at index 1</i>. Write
         * {@code remove((Object) 1)} - or {@code remove(Integer.valueOf(1))} - to remove by value.</p>
         *
         * @param e the element to be removed from the list, if present
         * @return this builder instance for method chaining
         * @see #remove(int)
         */
        @Override
        public ListBuilder<T, L> remove(final Object e) {
            //noinspection SuspiciousMethodCalls
            val.remove(e);

            return this;
        }

        /**
         * Removes from the list all of its elements that are contained in the specified collection.
         * Does nothing if the collection is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ListBuilder<String, ArrayList<String>> lb = Builder.of(new ArrayList<>());
         * lb.addAll("Alice", "Bob", "Charlie");
         * lb.removeAll(Arrays.asList("Alice", "Charlie")).val();  // returns [Bob]
         * lb.removeAll((Collection<?>) null).val();               // returns [Bob] (null is ignored)
         * }</pre>
         *
         * @param c the collection containing elements to be removed from the list
         * @return this builder instance for method chaining
         */
        @Override
        public ListBuilder<T, L> removeAll(final Collection<?> c) {
            if (N.notEmpty(c)) {
                //noinspection SuspiciousMethodCalls
                val.removeAll(c);
            }

            return this;
        }

        /**
         * Removes from the list all of its elements that are contained in the specified array.
         * Does nothing if the array is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ListBuilder<String, ArrayList<String>> lb = Builder.of(new ArrayList<>());
         * lb.addAll("Alice", "Bob", "Charlie");
         * lb.removeAll("Alice", "Charlie").val();  // returns [Bob]
         * lb.removeAll((String[]) null).val();     // returns [Bob] (null is ignored)
         * }</pre>
         *
         * @param a the array containing elements to be removed from the list
         * @return this builder instance for method chaining
         */
        @SafeVarargs
        @Override
        public final ListBuilder<T, L> removeAll(final T... a) {
            if (N.notEmpty(a)) {
                val.removeAll(Arrays.asList(a));
            }

            return this;
        }

        /**
         * Inserts the specified element at the specified position in this list.
         * Shifts the element currently at that position (if any) and any subsequent
         * elements to the right.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ListBuilder<String, ArrayList<String>> lb = Builder.of(new ArrayList<>());
         * lb.add("Alice").add("Charlie");
         * lb.add(1, "Bob").val();                          // returns [Alice, Bob, Charlie]
         * try {
         *     lb.add(10, "X");
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * @param index the index at which the specified element is to be inserted
         * @param e the element to be inserted
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public ListBuilder<T, L> add(final int index, final T e) throws IndexOutOfBoundsException {
            val.add(index, e);

            return this;
        }

        /**
         * Inserts all of the elements in the specified collection into this list,
         * starting at the specified position. Shifts the element currently at that
         * position (if any) and any subsequent elements to the right.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ListBuilder<String, ArrayList<String>> lb = Builder.of(new ArrayList<>());
         * lb.add("Alice").add("David");
         * lb.addAll(1, Arrays.asList("Bob", "Charlie")).val(); // returns [Alice,Bob,Charlie,David]
         * try {
         *     lb.addAll(10, Arrays.asList("X"));
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * <p>The index is validated even when {@code c} is {@code null} or empty, so an out-of-range index is
         * reported consistently rather than only when there happens to be something to insert.</p>
         *
         * @param index the index at which to insert the first element from the specified collection
         * @param c the collection containing elements to be added to this list; may be {@code null} or empty,
         *          in which case the list is left unchanged
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         */
        public ListBuilder<T, L> addAll(final int index, final Collection<? extends T> c) throws IndexOutOfBoundsException {
            N.checkPositionIndex(index, val.size());

            if (N.notEmpty(c)) {
                val.addAll(index, c);
            }

            return this;
        }

        /**
         * Removes the element at the specified position in this list.
         * Shifts any subsequent elements to the left.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ListBuilder<String, ArrayList<String>> lb = Builder.of(new ArrayList<>());
         * lb.addAll("Alice", "Bob", "Charlie");
         * lb.remove(1).val();                               // returns [Alice, Charlie]
         * try {
         *     lb.remove(10);
         * } catch (IndexOutOfBoundsException e) {
         *     // index out of range
         * }
         * }</pre>
         *
         * <p><b>Note:</b> an {@code int} argument always selects this overload, never
         * {@link #remove(Object)} - so for a {@code ListBuilder<Integer, ?>}, {@code remove(1)} removes the
         * element at index 1 rather than the element equal to 1. Cast the argument
         * ({@code remove((Object) 1)}) to remove by value.
         *
         * @param index the index of the element to be removed
         * @return this builder instance
         * @throws IndexOutOfBoundsException if {@code index} is out of range for the wrapped list
         * @see #remove(Object)
         */
        public ListBuilder<T, L> remove(final int index) throws IndexOutOfBoundsException {
            val.remove(index);

            return this;
        }
    }

    /**
     * Builder for {@link Collection} that provides fluent methods for adding and removing elements.
     * This is the base builder for collection types and is extended by {@link ListBuilder}.
     * Each mutating method returns this builder so calls can be chained; call {@link #val()}
     * to obtain the wrapped collection.
     *
     * @param <T> the element type
     * @param <C> the concrete collection type being built
     * @see Collection
     * @see ListBuilder
     * @see Builder#of(Collection)
     */
    public static sealed class CollectionBuilder<T, C extends Collection<T>> extends Builder<C> permits ListBuilder {

        /**
         * Creates a builder wrapping the specified collection. The wrapped value is not copied;
         * mutations made through this builder are applied to it directly.
         *
         * @param c the collection to wrap; must not be {@code null}
         * @throws IllegalArgumentException if {@code c} is {@code null}.
         */
        CollectionBuilder(final C c) throws IllegalArgumentException {
            super(c);
        }

        /**
         * Performs the given action on the wrapped {@code C} and returns this builder for method chaining.
         *
         * <p>Overridden only to narrow the return type: {@link Builder#accept(Consumer)} returns the general
         * {@code Builder}, which would end the chain of {@code CollectionBuilder<T, C>}-specific operations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Set<String> result = Builder.of(new LinkedHashSet<String>())
         *     .add("a")
         *     .accept(c -> c.add("b"))
         *     .add("c")
         *     .val();   // returns [a, b, c]
         * }</pre>
         *
         * @param consumer the action to perform on the wrapped value; must not be {@code null}
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        @Override
        public CollectionBuilder<T, C> accept(final Consumer<? super C> consumer) throws IllegalArgumentException {
            super.accept(consumer);

            return this;
        }

        /**
         * Adds the specified element to this collection.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CollectionBuilder<String, LinkedHashSet<String>> cb = Builder.of(new LinkedHashSet<String>());
         * Set<String> result = cb.add("apple").add("banana").val();  // returns [apple, banana]
         * cb.add("apple");                                           // no change - the backing Set rejects the duplicate
         * }</pre>
         *
         * @param e the element to add
         * @return this builder instance
         */
        public CollectionBuilder<T, C> add(final T e) {
            val.add(e);

            return this;
        }

        /**
         * Adds all of the elements in the specified collection to this collection.
         * Does nothing if the collection is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CollectionBuilder<String, LinkedHashSet<String>> cb = Builder.of(new LinkedHashSet<String>());
         * cb.addAll(Arrays.asList("apple", "banana")).val();  // returns [apple, banana]
         * cb.addAll((Collection<String>) null).val();         // returns [apple, banana] (null is ignored)
         * }</pre>
         *
         * @param c the collection containing elements to be added to this collection
         * @return this builder instance
         */
        public CollectionBuilder<T, C> addAll(final Collection<? extends T> c) {
            if (N.notEmpty(c)) {
                val.addAll(c);
            }

            return this;
        }

        /**
         * Adds all of the elements in the specified array to this collection.
         * Does nothing if the array is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CollectionBuilder<String, LinkedHashSet<String>> cb = Builder.of(new LinkedHashSet<String>());
         * cb.addAll("apple", "banana").val();  // returns [apple, banana]
         * cb.addAll((String[]) null).val();    // returns [apple, banana] (null is ignored)
         * }</pre>
         *
         * @param a the array containing elements to be added to this collection
         * @return this builder instance
         */
        @SuppressWarnings("unchecked")
        public CollectionBuilder<T, C> addAll(final T... a) {
            if (N.notEmpty(a)) {
                val.addAll(Arrays.asList(a));
            }

            return this;
        }

        /**
         * Removes a single instance of the specified element from this collection,
         * if it is present.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CollectionBuilder<String, LinkedHashSet<String>> cb = Builder.of(new LinkedHashSet<String>());
         * cb.add("apple").add("banana");
         * cb.remove("apple").val();  // returns [banana]
         * cb.remove("nope").val();   // returns [banana] (not present)
         * }</pre>
         *
         * @param e the element to be removed from this collection, if present
         * @return this builder instance
         */
        public CollectionBuilder<T, C> remove(final Object e) {
            //noinspection SuspiciousMethodCalls
            val.remove(e);

            return this;
        }

        /**
         * Removes all of this collection's elements that are also contained in the
         * specified collection. After this call returns, this collection will contain
         * no elements in common with the specified collection.
         * Does nothing if the collection is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CollectionBuilder<String, LinkedHashSet<String>> cb = Builder.of(new LinkedHashSet<String>());
         * cb.add("apple").add("banana").add("cherry");
         * cb.removeAll(Arrays.asList("apple", "cherry")).val();  // returns [banana]
         * cb.removeAll((Collection<?>) null).val();              // returns [banana] (null is ignored)
         * }</pre>
         *
         * @param c the collection containing elements to be removed from this collection
         * @return this builder instance
         */
        public CollectionBuilder<T, C> removeAll(final Collection<?> c) {
            if (N.notEmpty(c)) {
                //noinspection SuspiciousMethodCalls
                val.removeAll(c);
            }

            return this;
        }

        /**
         * Removes all of this collection's elements that are also contained in the
         * specified array. Does nothing if the array is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CollectionBuilder<String, LinkedHashSet<String>> cb = Builder.of(new LinkedHashSet<String>());
         * cb.add("apple").add("banana").add("cherry");
         * cb.removeAll("apple", "cherry").val();  // returns [banana]
         * cb.removeAll((String[]) null).val();    // returns [banana] (null is ignored)
         * }</pre>
         *
         * @param a the array containing elements to be removed from this collection
         * @return this builder instance
         */
        @SuppressWarnings("unchecked")
        public CollectionBuilder<T, C> removeAll(final T... a) {
            if (N.notEmpty(a)) {
                val.removeAll(Arrays.asList(a));
            }

            return this;
        }
    }

    /**
     * Specialized builder for Multiset that provides fluent methods for managing element occurrences.
     * A Multiset is a collection that allows duplicate elements and tracks the count of each element.
     *
     * @param <T> the element type
     * @see Multiset
     * @see Builder#of(Multiset)
     */
    public static final class MultisetBuilder<T> extends Builder<Multiset<T>> {

        /**
         * Creates a builder wrapping the specified multiset. The wrapped value is not copied;
         * mutations made through this builder are applied to it directly.
         *
         * @param c the multiset to wrap; must not be {@code null}
         * @throws IllegalArgumentException if {@code c} is {@code null}.
         */
        MultisetBuilder(final Multiset<T> c) throws IllegalArgumentException {
            super(c);
        }

        /**
         * Performs the given action on the wrapped {@code Multiset<T>} and returns this builder for method chaining.
         *
         * <p>Overridden only to narrow the return type: {@link Builder#accept(Consumer)} returns the general
         * {@code Builder}, which would end the chain of {@code MultisetBuilder<T>}-specific operations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Multiset<String> result = Builder.of(new Multiset<String>())
         *     .add("a")
         *     .accept(m -> m.add("b"))
         *     .add("c")
         *     .val();
         * }</pre>
         *
         * @param consumer the action to perform on the wrapped value; must not be {@code null}
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        @Override
        public MultisetBuilder<T> accept(final Consumer<? super Multiset<T>> consumer) throws IllegalArgumentException {
            super.accept(consumer);

            return this;
        }

        /**
         * Sets the count of the specified element to the specified non-negative value.
         * If the element is not already in the multiset and occurrences is positive,
         * it will be added. If occurrences is zero, the element will be removed entirely.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MultisetBuilder<String> mb = Builder.of(new Multiset<String>());
         * Multiset<String> result = mb.setCount("apple", 3).val();  // returns {apple=3}
         * mb.setCount("banana", 1).val();                           // adds banana ({apple=3, banana=1})
         * mb.setCount("banana", 0).val();                           // removes banana ({apple=3})
         * try {
         *     mb.setCount("apple", -1);
         * } catch (IllegalArgumentException e) {
         *     // negative count rejected
         * }
         * }</pre>
         *
         * @param e the element whose count is to be set
         * @param occurrences the desired count of the element; must be non-negative
         * @return this builder instance
         * @throws IllegalArgumentException if {@code occurrences} is negative.
         * @see Multiset#setCount(Object, int)
         */
        public MultisetBuilder<T> setCount(final T e, final int occurrences) throws IllegalArgumentException {
            val.setCount(e, occurrences);

            return this;
        }

        /**
         * Adds a single occurrence of the specified element to this multiset.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MultisetBuilder<String> mb = Builder.of(new Multiset<String>());
         * mb.add("apple").add("apple").add("banana").val();  // multiset has apple=2, banana=1
         * mb.add(null).val();                                // null counted like any other element (default backing map allows it)
         * }</pre>
         *
         * @param e the element to add
         * @return this builder instance
         * @throws IllegalArgumentException if the element already has {@link Integer#MAX_VALUE} occurrences.
         * @see Multiset#add(Object)
         */
        public MultisetBuilder<T> add(final T e) throws IllegalArgumentException {
            val.add(e);

            return this;
        }

        /**
         * Adds the specified number of occurrences of the specified element to this multiset.
         * Adding zero occurrences leaves the multiset unchanged.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MultisetBuilder<String> mb = Builder.of(new Multiset<String>());
         * mb.add("apple", 3).val();  // returns {apple=3}
         * mb.add("apple", 0).val();  // returns {apple=3} (zero occurrences added)
         * try {
         *     mb.add("apple", -1);
         * } catch (IllegalArgumentException e) {
         *     // negative occurrences rejected
         * }
         * }</pre>
         *
         * @param e the element to add
         * @param occurrencesToAdd the number of occurrences to add; must be non-negative
         * @return this builder instance
         * @throws IllegalArgumentException if {@code occurrencesToAdd} is negative, or if the resulting total count
         *         would overflow an {@code int}.
         * @see Multiset#add(Object, int)
         */
        public MultisetBuilder<T> add(final T e, final int occurrencesToAdd) throws IllegalArgumentException {
            val.add(e, occurrencesToAdd);

            return this;
        }

        /**
         * Removes a single occurrence of the specified element from this multiset, if present.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MultisetBuilder<String> mb = Builder.of(new Multiset<String>());
         * mb.add("apple", 3);
         * mb.remove("apple").val();   // returns {apple=2}
         * mb.remove("banana").val();  // returns {apple=2} (not present)
         * }</pre>
         *
         * @param e the element to remove one occurrence of
         * @return this builder instance
         */
        public MultisetBuilder<T> remove(final Object e) {
            //noinspection SuspiciousMethodCalls
            val.remove(e);

            return this;
        }

        /**
         * Removes the specified number of occurrences of the specified element from this multiset.
         * If the multiset contains fewer than this number of occurrences, all occurrences
         * will be removed.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MultisetBuilder<String> mb = Builder.of(new Multiset<String>());
         * mb.add("apple", 5);
         * mb.remove("apple", 2).val();   // returns {apple=3}
         * mb.remove("apple", 10).val();  // returns {} (apple removed entirely)
         * try {
         *     mb.remove("apple", -1);
         * } catch (IllegalArgumentException e) {
         *     // negative occurrences rejected
         * }
         * }</pre>
         *
         * @param e the element to remove occurrences of
         * @param occurrencesToRemove the number of occurrences to remove; must be non-negative
         * @return this builder instance
         * @throws IllegalArgumentException if {@code occurrencesToRemove} is negative.
         * @see Multiset#remove(Object, int)
         */
        public MultisetBuilder<T> remove(final Object e, final int occurrencesToRemove) throws IllegalArgumentException {
            val.remove(e, occurrencesToRemove);

            return this;
        }

        /**
         * Removes all occurrences of all elements in the specified collection from this multiset.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MultisetBuilder<String> mb = Builder.of(new Multiset<String>());
         * mb.add("apple", 2).add("banana", 3).add("cherry", 1);
         * mb.removeAll(Arrays.asList("apple", "banana")).val();  // returns {cherry=1}
         * mb.removeAll(Arrays.asList()).val();                   // returns {cherry=1} (empty collection)
         * }</pre>
         *
         * @param c the collection of elements to remove all occurrences of
         * @return this builder instance
         * @see #removeAllOccurrencesOfAll(Collection)
         * @deprecated Use {@link #removeAllOccurrencesOfAll(Collection)} instead
         */
        @Deprecated
        public MultisetBuilder<T> removeAll(final Collection<?> c) {
            return removeAllOccurrencesOfAll(c);
        }

        /**
         * Removes all occurrences of the specified element from this multiset.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MultisetBuilder<String> mb = Builder.of(new Multiset<String>());
         * mb.add("apple", 3).add("banana", 2);
         * mb.removeAllOccurrencesOf("apple").val();  // returns {banana=2}
         * mb.removeAllOccurrencesOf("nope").val();   // returns {banana=2} (not present)
         * }</pre>
         *
         * @param e the element to remove all occurrences of; the whole object is the element, even when it
         *        is itself a {@link Collection} - use {@link #removeAllOccurrencesOfAll(Collection)} to
         *        treat the argument as a collection <i>of</i> elements
         * @return this builder instance
         * @see #removeAllOccurrencesOfAll(Collection)
         * @see Multiset#removeAllOccurrencesOf(Object)
         */
        public MultisetBuilder<T> removeAllOccurrencesOf(final Object e) {
            val.removeAllOccurrencesOf(e);

            return this;
        }

        /**
         * Removes all occurrences of all elements in the specified collection from this multiset.
         *
         * <p>The name distinguishes this from {@link #removeAllOccurrencesOf(Object)}, which removes the
         * argument itself. Overloading both on {@code Object} and on {@code Collection<?>} silently
         * mis-resolves for a multiset whose element type <i>is</i> a collection: for a
         * {@code Multiset<List<String>>}, {@code removeAllOccurrencesOf(someList)} would bind to the bulk
         * overload and try to remove the list's <i>elements</i>, which are not members, leaving the
         * multiset untouched.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MultisetBuilder<String> mb = Builder.of(new Multiset<String>());
         * mb.add("apple", 2).add("banana", 3).add("cherry", 1);
         * mb.removeAllOccurrencesOfAll(Arrays.asList("apple", "banana")).val();  // returns {cherry=1}
         * mb.removeAllOccurrencesOfAll(Arrays.asList()).val();                   // returns {cherry=1} (empty collection)
         * }</pre>
         *
         * @param c the collection whose elements should each have all their occurrences removed; may be
         *        {@code null} or empty, in which case the multiset is left unchanged
         * @return this builder instance
         * @see #removeAllOccurrencesOf(Object)
         * @see Multiset#removeAllOccurrencesOf(Collection)
         */
        public MultisetBuilder<T> removeAllOccurrencesOfAll(final Collection<?> c) {
            val.removeAllOccurrencesOf(c);

            return this;
        }
    }

    /**
     * Specialized builder for {@link Map} that provides fluent methods for adding and removing
     * key-value pairs. Each mutating method returns this builder so calls can be chained;
     * call {@link #val()} to obtain the wrapped map.
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param <M> the concrete map type being built
     * @see Map
     * @see Builder#of(Map)
     */
    public static final class MapBuilder<K, V, M extends Map<K, V>> extends Builder<M> {

        /**
         * Creates a builder wrapping the specified map. The wrapped value is not copied;
         * mutations made through this builder are applied to it directly.
         *
         * @param m the map to wrap; must not be {@code null}
         * @throws IllegalArgumentException if {@code m} is {@code null}.
         */
        MapBuilder(final M m) throws IllegalArgumentException {
            super(m);
        }

        /**
         * Performs the given action on the wrapped {@code M} and returns this builder for method chaining.
         *
         * <p>Overridden only to narrow the return type: {@link Builder#accept(Consumer)} returns the general
         * {@code Builder}, which would end the chain of {@code MapBuilder<K, V, M>}-specific operations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, Integer> result = Builder.of(new LinkedHashMap<String, Integer>())
         *     .put("a", 1)
         *     .accept(m -> m.put("b", 2))
         *     .put("c", 3)
         *     .val();   // returns {a=1, b=2, c=3}
         * }</pre>
         *
         * @param consumer the action to perform on the wrapped value; must not be {@code null}
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        @Override
        public MapBuilder<K, V, M> accept(final Consumer<? super M> consumer) throws IllegalArgumentException {
            super.accept(consumer);

            return this;
        }

        /**
         * Associates the specified value with the specified key in this map.
         * If the map previously contained a mapping for the key, the old value is replaced.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MapBuilder<String, Integer, LinkedHashMap<String, Integer>> mb = Builder.of(new LinkedHashMap<>());
         * mb.put("Alice", 95).put("Bob", 87).val();  // returns {Alice=95, Bob=87}
         * mb.put("Alice", 100).val();                // returns {Alice=100, Bob=87} (replaces Alice)
         * }</pre>
         *
         * @param k the key with which the specified value is to be associated
         * @param v the value to be associated with the specified key
         * @return this builder instance
         */
        public MapBuilder<K, V, M> put(final K k, final V v) {
            val.put(k, v);

            return this;
        }

        /**
         * Copies all of the mappings from the specified map to this map.
         * The effect of this call is equivalent to that of calling {@code put(k, v)}
         * on this map once for each mapping from key {@code k} to value {@code v} in the
         * specified map. Does nothing if the specified map is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MapBuilder<String, Integer, LinkedHashMap<String, Integer>> mb = Builder.of(new LinkedHashMap<>());
         * Map<String, Integer> data = new LinkedHashMap<>();
         * data.put("Alice", 95);
         * data.put("Bob", 87);
         * mb.putAll(data).val();  // returns {Alice=95, Bob=87}
         * mb.putAll(null).val();  // returns {Alice=95, Bob=87} (null is ignored)
         * }</pre>
         *
         * @param m the mappings to be stored in this map
         * @return this builder instance
         */
        public MapBuilder<K, V, M> putAll(final Map<? extends K, ? extends V> m) {
            if (N.notEmpty(m)) {
                val.putAll(m);
            }

            return this;
        }

        /**
         * Associates the specified value with the specified key in this map if the key
         * is not already associated with a value or is associated with {@code null}.
         *
         * <p>Here, absent means the key is not found in this map or is mapped to {@code null}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MapBuilder<String, Integer, LinkedHashMap<String, Integer>> mb = Builder.of(new LinkedHashMap<>());
         * mb.put("Alice", 95);
         * mb.putIfAbsent("Alice", 100).val();     // returns {Alice=95} - already present
         * mb.putIfAbsent("Bob", 87).val();        // returns {Alice=95, Bob=87} - absent
         * mb.putIfAbsent("Charlie", null).val();  // null stored if absent
         * }</pre>
         *
         * @param key the key with which the specified value is to be associated
         * @param value the value to be associated with the specified key
         * @return this builder instance
         * @see #putIfAbsentBySupplier(Object, Supplier)
         * @see Map#putIfAbsent(Object, Object)
         */
        public MapBuilder<K, V, M> putIfAbsent(final K key, final V value) {
            val.putIfAbsent(key, value);

            return this;
        }

        /**
         * Associates the value produced by the supplier with the specified key in this map
         * if the key is not already associated with a value or is associated with {@code null}.
         * The supplier is only invoked if the value needs to be added.
         *
         * <p>Here, absent means the key is not found in this map or is mapped to {@code null}.</p>
         *
         * <p>The name differs from {@link #putIfAbsent(Object, Object)} on purpose. Overloading on
         * {@code V} and {@code Supplier<? extends V>} is a trap once {@code V} is wide enough to hold a
         * supplier: in a {@code MapBuilder<String, Object, ?>} the supplier overload is the more specific
         * one, so {@code putIfAbsent(key, someSupplier)} would silently store the supplier's <i>result</i>
         * instead of the supplier. Naming the two apart makes the intent explicit at the call site.
         * The corresponding Maps utility is {@link Maps#putIfAbsent(Map, Object, Supplier)}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MapBuilder<String, Integer, LinkedHashMap<String, Integer>> mb = Builder.of(new LinkedHashMap<>());
         * mb.put("Alice", 95);
         * mb.putIfAbsentBySupplier("Alice", () -> 100).val();  // returns {Alice=95} - supplier not invoked
         * mb.putIfAbsentBySupplier("Bob", () -> 87).val();     // returns {Alice=95, Bob=87}
         * }</pre>
         *
         * @param key the key with which the specified value is to be associated
         * @param supplier the supplier that produces the value to be associated with the specified key
         * @return this builder instance
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         * @see #putIfAbsent(Object, Object)
         * @see Map#putIfAbsent(Object, Object)
         */
        public MapBuilder<K, V, M> putIfAbsentBySupplier(final K key, final Supplier<? extends V> supplier) throws IllegalArgumentException {
            N.checkArgNotNull(supplier, cs.supplier);

            final V v = val.get(key);

            if (v == null) {
                val.put(key, supplier.get());
            }

            return this;
        }

        /**
         * Removes the mapping for a key from this map if it is present.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MapBuilder<String, Integer, LinkedHashMap<String, Integer>> mb = Builder.of(new LinkedHashMap<>());
         * mb.put("Alice", 95).put("Bob", 87);
         * mb.remove("Alice").val();    // returns {Bob=87}
         * mb.remove("Charlie").val();  // returns {Bob=87} (not present)
         * }</pre>
         *
         * @param k the key whose mapping is to be removed from the map
         * @return this builder instance
         */
        public MapBuilder<K, V, M> remove(final Object k) {
            //noinspection SuspiciousMethodCalls
            val.remove(k);

            return this;
        }

        /**
         * Removes all mappings for the specified keys from this map if they are present.
         * <p>
         * This is equivalent to calling {@link Map#remove(Object)} for each key in the
         * provided collection, but with the added convenience of method chaining.
         * If the collection is empty or {@code null}, no changes are made to the map.
         * The keys are captured before removal, so the collection may be a live view backed by this map.
         *
         * <p><b>Cardinality note:</b> this method accepts a collection of keys and removes each
         * corresponding map entry. By contrast, {@link MultimapBuilder#removeAll(Object)} accepts
         * one key and removes all values associated with that single key.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MapBuilder<String, Integer, LinkedHashMap<String, Integer>> mb = Builder.of(new LinkedHashMap<>());
         * mb.put("Alice", 95).put("Bob", 87).put("Charlie", 92);
         * mb.removeAll(Arrays.asList("Alice", "Charlie")).val();  // returns {Bob=87}
         * mb.removeAll(null).val();                               // returns {Bob=87} (null is ignored)
         * }</pre>
         *
         * @param keysToRemove the collection containing keys to be removed from the map
         * @return this builder instance for method chaining
         * @see #remove(Object)
         * @see Map#remove(Object)
         */
        public MapBuilder<K, V, M> removeAll(final Collection<?> keysToRemove) {
            if (N.notEmpty(keysToRemove)) {
                // A key or value view of this map changes as entries are removed.
                // Multiset.toArray() expands every occurrence, which can OOM or throw on huge counts.
                final Object[] keys = keysToRemove instanceof Multiset<?> multiset ? multiset.elementSet().toArray() : keysToRemove.toArray();

                for (final Object k : keys) {
                    //noinspection SuspiciousMethodCalls
                    val.remove(k);
                }
            }

            return this;
        }
    }

    /**
     * Specialized builder for {@link Multimap} that provides fluent methods for adding, removing, and manipulating
     * key-value mappings in a multimap structure.
     *
     * @param <K> the key type
     * @param <E> the element type stored in the collection values
     * @param <V> the collection type that holds the values (e.g., List, Set)
     * @param <M> the specific Multimap implementation type
     * @see Multimap
     * @see ListMultimap
     * @see SetMultimap
     * @see Builder#of(Multimap)
     */
    public static final class MultimapBuilder<K, E, V extends Collection<E>, M extends Multimap<K, E, V>> extends Builder<M> {

        /**
         * Creates a builder wrapping the specified multimap. The wrapped value is not copied;
         * mutations made through this builder are applied to it directly.
         *
         * @param m the multimap to wrap; must not be {@code null}
         * @throws IllegalArgumentException if {@code m} is {@code null}.
         */
        MultimapBuilder(final M m) throws IllegalArgumentException {
            super(m);
        }

        /**
         * Performs the given action on the wrapped {@code M} and returns this builder for method chaining.
         *
         * <p>Overridden only to narrow the return type: {@link Builder#accept(Consumer)} returns the general
         * {@code Builder}, which would end the chain of {@code MultimapBuilder<K, E, V, M>}-specific operations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ListMultimap<String, String> mm = N.newListMultimap();
         * Builder.of(mm)
         *     .put("k", "a")
         *     .accept(m -> m.put("k", "b"))
         *     .put("k", "c");
         * }</pre>
         *
         * @param consumer the action to perform on the wrapped value; must not be {@code null}
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        @Override
        public MultimapBuilder<K, E, V, M> accept(final Consumer<? super M> consumer) throws IllegalArgumentException {
            super.accept(consumer);

            return this;
        }

        /**
         * Adds a single key-value mapping to the multimap.
         * If the key already exists, the value is added to the collection associated with that key.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * multimapBuilder.put("fruits", "apple")
         *                .put("fruits", "orange");
         * }</pre>
         *
         * @param key the key to map
         * @param e the value to add to the collection for this key
         * @return this builder instance for method chaining
         * @throws NullPointerException if a new value collection is needed and the wrapped multimap's value supplier returns {@code null}
         */
        public MultimapBuilder<K, E, V, M> put(final K key, final E e) {
            val.put(key, e);

            return this;
        }

        /**
         * Adds all key-value mappings from the specified map to the multimap.
         * Each entry in the map results in a single value being added to the multimap.
         * Does nothing if the map is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, String> map = Map.of("color", "red", "size", "large");
         * multimapBuilder.put(map);
         * }</pre>
         *
         * @param m the map containing key-value pairs to add
         * @return this builder instance for method chaining
         * @throws NullPointerException if a new value collection is needed and the wrapped multimap's value supplier returns {@code null}
         */
        public MultimapBuilder<K, E, V, M> put(final Map<? extends K, ? extends E> m) {
            val.putAll(m);

            return this;
        }

        /**
         * Adds multiple values for a single key to the multimap.
         * All values in the collection are associated with the specified key.
         * Does nothing if the collection is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * multimapBuilder.putMany("colors", Arrays.asList("red", "green", "blue"));
         * }</pre>
         *
         * @param k the key to map
         * @param c the collection of values to add for this key
         * @return this builder instance for method chaining
         * @throws NullPointerException if a new value collection is needed and the wrapped multimap's value supplier returns {@code null}
         */
        public MultimapBuilder<K, E, V, M> putMany(final K k, final Collection<? extends E> c) {
            val.putValues(k, c);

            return this;
        }

        /**
         * Adds multiple key-collection mappings from the specified map to the multimap.
         * Each key with a non-empty collection is mapped to all values in its corresponding collection;
         * entries whose value collection is {@code null} or empty are skipped and do not create a key.
         * Does nothing if the map is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, List<String>> map = Map.of(
         *     "fruits", Arrays.asList("apple", "orange"),
         *     "colors", Arrays.asList("red", "blue")
         * );
         * multimapBuilder.putMany(map);
         * }</pre>
         *
         * @param m the map containing key-collection pairs to add; entries with a {@code null} or empty collection are skipped
         * @return this builder instance for method chaining
         * @throws NullPointerException if a new value collection is needed and the wrapped multimap's value supplier returns {@code null}
         */
        public MultimapBuilder<K, E, V, M> putMany(final Map<? extends K, ? extends Collection<? extends E>> m) {
            val.putValues(m);

            return this;
        }

        /**
         * Adds all key-value mappings from another multimap to this multimap.
         * Keys in the source multimap whose value collection is empty are skipped and do not create a key.
         * Does nothing if the multimap is {@code null} or empty.
         *
         * <p>The source multimap's value-collection type is independent of this one's, so, for example, a
         * {@link SetMultimap} can be copied into a {@link ListMultimap}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // source is a Multimap whose entries should be copied
         * multimapBuilder.putMany(source);
         * }</pre>
         *
         * @param m the multimap whose mappings should be added; keys mapped to an empty collection are skipped
         * @return this builder instance for method chaining
         * @throws NullPointerException if a new value collection is needed and the wrapped multimap's value supplier returns {@code null}
         * @see Multimap#putValues(Multimap)
         */
        public MultimapBuilder<K, E, V, M> putMany(final Multimap<? extends K, ? extends E, ? extends Collection<? extends E>> m) {
            val.putValues(m);

            return this;
        }

        /**
         * Removes a single occurrence of the specified key-value mapping from the multimap.
         * If the key-value pair exists multiple times, only one occurrence is removed. To remove
         * every value associated with one key, use {@link #removeAll(Object)}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * multimapBuilder.removeOne("fruits", "apple");
         * }</pre>
         *
         * @param k the key of the mapping to remove
         * @param e the value to remove from the key's collection
         * @return this builder instance for method chaining
         */
        public MultimapBuilder<K, E, V, M> removeOne(final Object k, final Object e) {
            val.removeEntry(k, e);

            return this;
        }

        /**
         * Removes single occurrences of all key-value mappings specified in the map.
         * For each entry, one occurrence of the key-value pair is removed if it exists.
         * Does nothing if the map is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, String> toRemove = Map.of("fruits", "apple", "colors", "red");
         * multimapBuilder.removeOne(toRemove);
         * }</pre>
         *
         * @param m the map containing key-value pairs to remove
         * @return this builder instance for method chaining
         */
        public MultimapBuilder<K, E, V, M> removeOne(final Map<? extends K, ? extends E> m) {
            val.removeEntries(m);

            return this;
        }

        /**
         * Removes all values associated with the specified key from the multimap.
         * After this operation, the key will no longer be present in the multimap. Unlike
         * {@link #removeOne(Object, Object)}, the argument is only a key: this method removes
         * every mapping for that one key, not one occurrence of a key-value pair.
         *
         * <p><b>Cardinality note:</b> this method accepts one key and removes all values associated
         * with it. By contrast, {@link MapBuilder#removeAll(Collection)} accepts a collection of
         * keys and removes one map entry for each key.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * multimapBuilder.removeAll("fruits");
         * }</pre>
         *
         * @param k the key whose mappings should be removed
         * @return this builder instance for method chaining
         */
        public MultimapBuilder<K, E, V, M> removeAll(final Object k) {
            val.removeAll(k);

            return this;
        }

        /**
         * Removes multiple specific values associated with a key from the multimap.
         * Only the specified values are removed; other values for the key remain.
         * Unlike {@link #removeOne(Object, Object)}, <i>every</i> occurrence of each specified value is removed:
         * for a {@link ListMultimap} holding {@code k=[a, b, a]}, {@code removeMany("k", List.of("a"))} leaves
         * {@code k=[b]}. Does nothing if the collection is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * multimapBuilder.removeMany("fruits", Arrays.asList("apple", "orange"));
         * }</pre>
         *
         * @param k the key whose values should be partially removed
         * @param valuesToRemove the collection of values to remove for this key
         * @return this builder instance for method chaining
         */
        public MultimapBuilder<K, E, V, M> removeMany(final Object k, final Collection<?> valuesToRemove) {
            val.removeValues(k, valuesToRemove);

            return this;
        }

        /**
         * Removes multiple values for multiple keys as specified in the map.
         * For each key in the map, the associated collection of values is removed; as with
         * {@link #removeMany(Object, Collection)}, every occurrence of each listed value is removed, not just one.
         * Does nothing if the map is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, List<String>> toRemove = Map.of(
         *     "fruits", Arrays.asList("apple", "orange"),
         *     "colors", Arrays.asList("red")
         * );
         * multimapBuilder.removeMany(toRemove);
         * }</pre>
         *
         * @param m the map containing key-collection pairs to remove
         * @return this builder instance for method chaining
         */
        public MultimapBuilder<K, E, V, M> removeMany(final Map<?, ? extends Collection<?>> m) {
            val.removeValues(m);

            return this;
        }

        /**
         * Removes all key-value mappings that exist in the specified multimap from this multimap.
         * Each key-value pair in the source multimap is removed from this multimap if present - every
         * occurrence of it, however many times the pair appears in either multimap.
         * Does nothing if the multimap is {@code null} or empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // toRemove is a Multimap whose mappings should be removed
         * multimapBuilder.removeMany(toRemove);
         * }</pre>
         *
         * @param m the multimap containing mappings to remove
         * @return this builder instance for method chaining
         */
        public MultimapBuilder<K, E, V, M> removeMany(final Multimap<?, ?, ?> m) {
            val.removeValues(m);

            return this;
        }
    }

    /**
     * Specialized builder for {@link Dataset} that provides fluent methods for data manipulation operations
     * such as renaming columns, adding/removing columns, transforming data, and combining datasets.
     * Each mutating method returns this builder so calls can be chained; call {@link #val()}
     * to obtain the wrapped {@code Dataset}.
     *
     * @see Dataset
     * @see Builder#of(Dataset)
     */
    public static final class DatasetBuilder extends Builder<Dataset> {

        /**
         * Creates a builder wrapping the specified {@code Dataset}. The wrapped value is not copied;
         * mutations made through this builder are applied to it directly.
         *
         * @param dataset the dataset to wrap; must not be {@code null}
         * @throws IllegalArgumentException if {@code dataset} is {@code null}.
         */
        DatasetBuilder(final Dataset dataset) throws IllegalArgumentException {
            super(dataset);
        }

        /**
         * Performs the given action on the wrapped {@code Dataset} and returns this builder for method chaining.
         *
         * <p>Overridden only to narrow the return type: {@link Builder#accept(Consumer)} returns the general
         * {@code Builder}, which would end the chain of {@code DatasetBuilder}-specific operations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Dataset result = Builder.of(dataset)
         *     .renameColumn("age", "years")
         *     .accept(ds -> ds.removeColumn("tmp"))
         *     .renameColumn("name", "fullName")
         *     .val();
         * }</pre>
         *
         * @param consumer the action to perform on the wrapped value; must not be {@code null}
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        @Override
        public DatasetBuilder accept(final Consumer<? super Dataset> consumer) throws IllegalArgumentException {
            super.accept(consumer);

            return this;
        }

        /**
         * Renames a single column in the dataset.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.renameColumn("old_name", "new_name");
         * }</pre>
         *
         * @param columnName the current name of the column
         * @param newColumnName the new name for the column
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code columnName} is not a column of the wrapped Dataset, or if
         *         {@code newColumnName} is {@code null}, empty, or already a column of the wrapped Dataset (unless
         *         equal to {@code columnName}, in which case the call is a no-op)
         */
        public DatasetBuilder renameColumn(final String columnName, final String newColumnName) throws IllegalStateException, IllegalArgumentException {
            val.renameColumn(columnName, newColumnName);

            return this;
        }

        /**
         * Renames multiple columns in the dataset using a map of old names to new names.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, String> renames = Map.of(
         *     "old_col1", "new_col1",
         *     "old_col2", "new_col2"
         * );
         * datasetBuilder.renameColumns(renames);
         * }</pre>
         *
         * @param oldNewNames a map where keys are current column names and values are new names
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code oldNewNames} is {@code null}, if any key is not a column of
         *         the wrapped Dataset, if any new name is {@code null} or empty, or if the renamed Dataset would have
         *         duplicated column names
         */
        public DatasetBuilder renameColumns(final Map<String, String> oldNewNames) throws IllegalStateException, IllegalArgumentException {
            val.renameColumns(oldNewNames);

            return this;
        }

        /**
         * Renames specified columns using a function that transforms column names.
         * The function is applied to each column name in the collection.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.renameColumns(Arrays.asList("col1", "col2"),
         *                             name -> name.toUpperCase());
         * }</pre>
         *
         * @param columnNames the collection of column names to rename
         * @param function the function that transforms old names to new names
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code function} is {@code null}, if {@code columnNames} is {@code null}
         *         or is empty while the wrapped Dataset has at least one column, or lists a column the wrapped
         *         Dataset does not have or lists the same column twice, if {@code function} returns a {@code null} or
         *         empty name, or if the renamed Dataset would have duplicated column names
         * @throws RuntimeException if {@code function} throws while mapping a selected column name
         */
        public DatasetBuilder renameColumns(final Collection<String> columnNames, final Function<? super String, String> function)
                throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.renameColumns(columnNames, function);

            return this;
        }

        /**
         * Renames all columns in the dataset using a function that transforms column names.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.renameColumns(name -> "prefix_" + name);
         * }</pre>
         *
         * @param function the function that transforms old names to new names
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code function} is {@code null}, if {@code function} returns a {@code null}
         *         or empty name, or if the renamed Dataset would have duplicated column names
         * @throws RuntimeException if {@code function} throws while mapping a selected column name
         */
        public DatasetBuilder renameColumns(final Function<? super String, String> function)
                throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.renameColumns(function);

            return this;
        }

        /**
         * Adds a new column to the dataset at the end with the specified name and values.
         * A non-empty {@code column} must hold one value per row; a {@code null} or empty {@code column} is
         * accepted and fills the new column with nulls. On a Dataset that has no columns yet, the first column
         * added <i>establishes</i> the row count, so there is nothing for its size to disagree with.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.addColumn("age", Arrays.asList(25, 30, 35));
         * }</pre>
         *
         * @param columnName the name of the new column
         * @param column the values for the new column, in row order
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code columnName} is {@code null} or empty, or is already a column
         *         of the wrapped Dataset, or if {@code column} is not empty and its size differs from the
         *         Dataset's row count (unless the wrapped Dataset has no columns, in which case {@code column}
         *         establishes the row count)
         * @see Dataset#addColumn(String, Collection)
         */
        public DatasetBuilder addColumn(final String columnName, final Collection<?> column) throws IllegalStateException, IllegalArgumentException {
            val.addColumn(columnName, column);

            return this;
        }

        /**
         * Adds a new column to the dataset at the specified position with the given name and values.
         * Existing columns at or after the index are shifted to the right.
         * A non-empty {@code column} must hold one value per row; a {@code null} or empty {@code column} is
         * accepted and fills the new column with nulls. On a Dataset that has no columns yet, the first column
         * added <i>establishes</i> the row count, so there is nothing for its size to disagree with.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.addColumn(1, "age", Arrays.asList(25, 30, 35));
         * }</pre>
         *
         * @param columnIndex the position where the column should be inserted (0-based)
         * @param columnName the name of the new column
         * @param column the values for the new column, in row order
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IndexOutOfBoundsException if {@code columnIndex} is negative or greater than the column count
         * @throws IllegalArgumentException if {@code columnName} is {@code null} or empty, or is already a column
         *         of the wrapped Dataset, or if {@code column} is not empty and its size differs from the
         *         Dataset's row count (unless the wrapped Dataset has no columns, in which case {@code column}
         *         establishes the row count)
         * @see Dataset#addColumn(int, String, Collection)
         */
        public DatasetBuilder addColumn(final int columnIndex, final String columnName, final Collection<?> column)
                throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException {
            val.addColumn(columnIndex, columnName, column);

            return this;
        }

        /**
         * Adds a new column by applying a function to values from an existing column.
         * The function transforms each value in the source column to produce the new column.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.addColumn("age_squared", "age",
         *                         (Integer age) -> age * age);
         * }</pre>
         *
         * @param newColumnName the name of the new column
         * @param fromColumnName the name of the source column
         * @param function the function to transform values from the source column
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code function} is {@code null}, if {@code newColumnName} is
         *         {@code null} or empty or is already a column of the wrapped Dataset, or if
         *         {@code fromColumnName} is not a column of the wrapped Dataset
         * @throws RuntimeException if {@code function} throws while processing selected cell values
         */
        public DatasetBuilder addColumn(final String newColumnName, final String fromColumnName, final Function<?, ?> function)
                throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.addColumn(newColumnName, fromColumnName, function);

            return this;
        }

        /**
         * Adds a new column at a specific position by applying a function to values from an existing column.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.addColumn(2, "age_squared", "age",
         *                         (Integer age) -> age * age);
         * }</pre>
         *
         * @param columnIndex the position where the column should be inserted (0-based)
         * @param newColumnName the name of the new column
         * @param fromColumnName the name of the source column
         * @param function the function to transform values from the source column
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IndexOutOfBoundsException if {@code columnIndex} is negative or greater than the column count
         * @throws IllegalArgumentException if {@code function} is {@code null}, if {@code newColumnName} is
         *         {@code null} or empty or is already a column of the wrapped Dataset, or if
         *         {@code fromColumnName} is not a column of the wrapped Dataset
         * @throws RuntimeException if {@code function} throws while processing selected cell values
         */
        public DatasetBuilder addColumn(final int columnIndex, final String newColumnName, final String fromColumnName, final Function<?, ?> function)
                throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException, RuntimeException {
            val.addColumn(columnIndex, newColumnName, fromColumnName, function);

            return this;
        }

        /**
         * Adds a new column by applying a function to values from multiple existing columns.
         * The function receives a reused {@link DisposableObjArray} view of the selected values for each row;
         * it must not retain or return that view.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.addColumn("full_name", Arrays.asList("first", "last"),
         *     arr -> arr.get(0) + " " + arr.get(1));
         * }</pre>
         *
         * @param newColumnName the name of the new column
         * @param fromColumnNames the names of the source columns
         * @param function the function that combines values from source columns
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code function} is {@code null}, if {@code newColumnName} is
         *         {@code null} or empty or is already a column of the wrapped Dataset, or if
         *         {@code fromColumnNames} is {@code null} or is empty while the wrapped Dataset has at least one
         *         column, or lists a column the wrapped Dataset does not have or lists the same column twice
         * @throws RuntimeException if {@code function} throws while processing selected cell values
         */
        public DatasetBuilder addColumn(final String newColumnName, final Collection<String> fromColumnNames,
                final Function<? super DisposableObjArray, ?> function) throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.addColumn(newColumnName, fromColumnNames, function);

            return this;
        }

        /**
         * Adds a new column at a specific position by applying a function to values from multiple columns.
         * The function receives a reused {@link DisposableObjArray} view of the selected values for each row;
         * it must not retain or return that view.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.addColumn(1, "full_name", Arrays.asList("first", "last"),
         *     arr -> arr.get(0) + " " + arr.get(1));
         * }</pre>
         *
         * @param columnIndex the position where the column should be inserted (0-based)
         * @param newColumnName the name of the new column
         * @param fromColumnNames the names of the source columns
         * @param function the function that combines values from source columns
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IndexOutOfBoundsException if {@code columnIndex} is negative or greater than the column count
         * @throws IllegalArgumentException if {@code function} is {@code null}, if {@code newColumnName} is
         *         {@code null} or empty or is already a column of the wrapped Dataset, or if
         *         {@code fromColumnNames} is {@code null} or is empty while the wrapped Dataset has at least one
         *         column, or lists a column the wrapped Dataset does not have or lists the same column twice
         * @throws RuntimeException if {@code function} throws while processing selected cell values
         */
        public DatasetBuilder addColumn(final int columnIndex, final String newColumnName, final Collection<String> fromColumnNames,
                final Function<? super DisposableObjArray, ?> function)
                throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException, RuntimeException {
            val.addColumn(columnIndex, newColumnName, fromColumnNames, function);

            return this;
        }

        /**
         * Adds a new column by applying a binary function to values from two existing columns.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.addColumn("sum", Tuple.of("col1", "col2"),
         *     (Integer a, Integer b) -> a + b);
         * }</pre>
         *
         * @param newColumnName the name of the new column
         * @param fromColumnNames a tuple containing the names of two source columns
         * @param function the binary function to combine values from the two columns
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code function} is {@code null}, if {@code newColumnName} is
         *         {@code null} or empty or is already a column of the wrapped Dataset, or if
         *         {@code fromColumnNames} is {@code null} or names a column the wrapped Dataset does not have
         * @throws RuntimeException if {@code function} throws while processing selected cell values
         */
        public DatasetBuilder addColumn(final String newColumnName, final Tuple2<String, String> fromColumnNames, final BiFunction<?, ?, ?> function)
                throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.addColumn(newColumnName, fromColumnNames, function);

            return this;
        }

        /**
         * Adds a new column at a specific position by applying a binary function to values from two columns.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.addColumn(3, "sum", Tuple.of("col1", "col2"),
         *     (Integer a, Integer b) -> a + b);
         * }</pre>
         *
         * @param columnIndex the position where the column should be inserted (0-based)
         * @param newColumnName the name of the new column
         * @param fromColumnNames a tuple containing the names of two source columns
         * @param function the binary function to combine values from the two columns
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IndexOutOfBoundsException if {@code columnIndex} is negative or greater than the column count
         * @throws IllegalArgumentException if {@code function} is {@code null}, if {@code newColumnName} is
         *         {@code null} or empty or is already a column of the wrapped Dataset, or if
         *         {@code fromColumnNames} is {@code null} or names a column the wrapped Dataset does not have
         * @throws RuntimeException if {@code function} throws while processing selected cell values
         */
        public DatasetBuilder addColumn(final int columnIndex, final String newColumnName, final Tuple2<String, String> fromColumnNames,
                final BiFunction<?, ?, ?> function) throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException, RuntimeException {
            val.addColumn(columnIndex, newColumnName, fromColumnNames, function);

            return this;
        }

        /**
         * Adds a new column by applying a ternary function to values from three existing columns.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.addColumn("result", Tuple.of("a", "b", "c"),
         *     (Integer a, Integer b, Integer c) -> a + b + c);
         * }</pre>
         *
         * @param newColumnName the name of the new column
         * @param fromColumnNames a tuple containing the names of three source columns
         * @param function the ternary function to combine values from the three columns
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code function} is {@code null}, if {@code newColumnName} is
         *         {@code null} or empty or is already a column of the wrapped Dataset, or if
         *         {@code fromColumnNames} is {@code null} or names a column the wrapped Dataset does not have
         * @throws RuntimeException if {@code function} throws while processing selected cell values
         */
        public DatasetBuilder addColumn(final String newColumnName, final Tuple3<String, String, String> fromColumnNames,
                final TriFunction<?, ?, ?, ?> function) throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.addColumn(newColumnName, fromColumnNames, function);

            return this;
        }

        /**
         * Adds a new column at a specific position by applying a ternary function to values from three columns.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.addColumn(2, "result", Tuple.of("a", "b", "c"),
         *     (Integer a, Integer b, Integer c) -> a + b + c);
         * }</pre>
         *
         * @param columnIndex the position where the column should be inserted (0-based)
         * @param newColumnName the name of the new column
         * @param fromColumnNames a tuple containing the names of three source columns
         * @param function the ternary function to combine values from the three columns
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IndexOutOfBoundsException if {@code columnIndex} is negative or greater than the column count
         * @throws IllegalArgumentException if {@code function} is {@code null}, if {@code newColumnName} is
         *         {@code null} or empty or is already a column of the wrapped Dataset, or if
         *         {@code fromColumnNames} is {@code null} or names a column the wrapped Dataset does not have
         * @throws RuntimeException if {@code function} throws while processing selected cell values
         */
        public DatasetBuilder addColumn(final int columnIndex, final String newColumnName, final Tuple3<String, String, String> fromColumnNames,
                final TriFunction<?, ?, ?, ?> function) throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException, RuntimeException {
            val.addColumn(columnIndex, newColumnName, fromColumnNames, function);

            return this;
        }

        /**
         * Removes a column from the dataset by name.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.removeColumn("unnecessary_column");
         * }</pre>
         *
         * @param columnName the name of the column to remove
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code columnName} is not a column of the wrapped Dataset, or if it is
         *         the last column while the wrapped Dataset still has rows
         */
        public DatasetBuilder removeColumn(final String columnName) throws IllegalStateException, IllegalArgumentException {
            val.removeColumn(columnName);

            return this;
        }

        /**
         * Removes multiple columns from the dataset by their names.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.removeColumns(Arrays.asList("col1", "col2", "col3"));
         * }</pre>
         *
         * @param columnNames the collection of column names to remove
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code columnNames} is {@code null} or names a column the wrapped
         *         Dataset does not have, or if it would remove every column while the wrapped Dataset still has rows
         */
        public DatasetBuilder removeColumns(final Collection<String> columnNames) throws IllegalStateException, IllegalArgumentException {
            val.removeColumns(columnNames);

            return this;
        }

        /**
         * Removes all columns that match the specified predicate condition.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.removeColumns(name -> name.startsWith("temp_"));
         * }</pre>
         *
         * @param filter the predicate to test column names; columns returning {@code true} are removed
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code filter} is {@code null}, or if it selects every column while the
         *         wrapped Dataset still has rows
         * @throws RuntimeException if {@code filter} throws while testing a column name
         */
        public DatasetBuilder removeColumns(final Predicate<? super String> filter) throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.removeColumns(filter);

            return this;
        }

        /**
         * Updates all values in a column by applying a transformation function.
         * Each value in the column is replaced with the result of the function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.updateColumn("price", (Double p) -> p * 1.1);
         * }</pre>
         *
         * @param columnName the name of the column to update
         * @param function the function to transform each value in the column
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code function} is {@code null}, or if {@code columnName} is not a
         *         column of the wrapped Dataset
         * @throws RuntimeException if {@code function} throws while processing selected cell values; the update is in
         *         place and not all-or-nothing, so cells already updated keep their new values
         */
        public DatasetBuilder updateColumn(final String columnName, final Function<?, ?> function)
                throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.updateColumn(columnName, function);

            return this;
        }

        /**
         * Updates all values in multiple columns by applying the same transformation function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // function receives the row index, the column name and the current value (typed as Object)
         * datasetBuilder.updateColumns(Arrays.asList("price", "cost"), (i, c, v) -> ((Double) v) * 1.1);
         * }</pre>
         *
         * @param columnNames the names of columns to update; an empty collection is accepted and updates nothing
         * @param function the function to transform values in the specified columns; it receives the row index,
         *             the column name and the current value
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code function} is {@code null}, if {@code columnNames} is {@code null},
         *         or if it lists a column the wrapped Dataset does not have or lists the same column twice
         * @throws RuntimeException if {@code function} throws while processing selected cell values; the update is in
         *         place and not all-or-nothing, so cells already updated keep their new values
         * @see Dataset#updateColumns(Collection, IntBiObjFunction)
         */
        public DatasetBuilder updateColumns(final Collection<String> columnNames, final IntBiObjFunction<String, ?, ?> function)
                throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.updateColumns(columnNames, function);

            return this;
        }

        /**
         * Converts a column's data type to the specified target type.
         * Values are converted using appropriate type conversion rules.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.convertColumn("age", Integer.class);
         * }</pre>
         *
         * @param columnName the name of the column to convert
         * @param targetType the target class type for the column values
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code columnName} is not a column of the wrapped Dataset, or if a
         *         value cannot be converted to {@code targetType}
         * @throws ArithmeticException if a numeric value is outside an integral target's range, or is non-finite for an
         *         integral target
         * @throws RuntimeException if a converter, type handler, reflective bean operation, or resource read or cleanup
         *         fails while converting a cell
         */
        public DatasetBuilder convertColumn(final String columnName, final Class<?> targetType)
                throws IllegalStateException, IllegalArgumentException, ArithmeticException, RuntimeException {
            val.convertColumn(columnName, targetType);

            return this;
        }

        /**
         * Converts multiple columns to their specified target types.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, Class<?>> conversions = Map.of(
         *     "age", Integer.class,
         *     "salary", Double.class
         * );
         * datasetBuilder.convertColumns(conversions);
         * }</pre>
         *
         * @param columnTargetTypes a map of column names to their target types
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code columnTargetTypes} is {@code null} or names a column the
         *         wrapped Dataset does not have, or if a value cannot be converted to its target type
         * @throws ArithmeticException if a numeric value is outside an integral target's range, or is non-finite for an
         *         integral target
         * @throws RuntimeException if a converter, type handler, reflective bean operation, or resource read or cleanup
         *         fails while converting a cell
         */
        public DatasetBuilder convertColumns(final Map<String, Class<?>> columnTargetTypes)
                throws IllegalStateException, IllegalArgumentException, ArithmeticException, RuntimeException {
            val.convertColumns(columnTargetTypes);

            return this;
        }

        /**
         * Combines multiple columns into a single new column whose values hold the combined row.
         *
         * <p>{@code newColumnClass} must be one of the row types the {@code Dataset} can materialise: an
         * {@code Object} array type, a {@link Collection} type, a {@link Map} type, or a bean class. Each
         * combined value holds the source columns' values for that row - positionally for an array or
         * collection, keyed by column name for a map or bean. An unsupported type (for example
         * {@code LocalDate}) is rejected with an {@link IllegalArgumentException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // {year=2020, month=1, day=2} -> a single "date" column holding [2020, 1, 2]
         * datasetBuilder.combineColumns(Arrays.asList("year", "month", "day"), "date", List.class);
         *
         * // ... or holding {year=2020, month=1, day=2}
         * datasetBuilder.combineColumns(Arrays.asList("year", "month", "day"), "date", Map.class);
         * }</pre>
         *
         * @param columnNames the names of columns to combine
         * @param newColumnName the name of the resulting combined column
         * @param newColumnClass the row type each combined value is materialised as; must be an
         *        {@code Object} array type, a {@code Collection} type, a {@code Map} type, or a bean class
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code newColumnClass} is {@code null} or not a supported row type, if
         *         {@code columnNames} is {@code null} or empty or lists a column the wrapped Dataset does not
         *         have or lists the same column twice, or if {@code newColumnName} is {@code null} or empty or
         *         is already a column of the wrapped Dataset
         * @throws ArrayStoreException if a selected cell is incompatible with the component type of a destination
         *         object array
         * @throws NullPointerException if a destination collection or map rejects a null cell value
         * @throws ClassCastException if a destination collection or map rejects a selected value's type or
         *         comparison requirements
         * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only
         *         property cannot accept its value, a selected nested property has a non-bean parent, or a destination
         *         collection or map does not support insertion
         * @throws RuntimeException if destination construction, bean conversion or a reflective operation fails while
         *         creating the combined column
         */
        public DatasetBuilder combineColumns(final Collection<String> columnNames, final String newColumnName, final Class<?> newColumnClass)
                throws IllegalStateException, IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException,
                UnsupportedOperationException, RuntimeException {
            val.combineColumns(columnNames, newColumnName, newColumnClass);

            return this;
        }

        /**
         * Combines multiple columns into a single new column using a custom combine function.
         * The function receives a reused {@link DisposableObjArray} view of the selected values for each row;
         * it must not retain or return that view.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.combineColumns(Arrays.asList("first", "last"), "fullName",
         *     arr -> arr.get(0) + " " + arr.get(1));
         * }</pre>
         *
         * @param columnNames the names of columns to combine
         * @param newColumnName the name of the resulting combined column
         * @param combineFunction the function that combines values from the source columns
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code combineFunction} is {@code null}, if {@code columnNames} is
         *         {@code null} or empty or lists a column the wrapped Dataset does not have or lists the same
         *         column twice, or if {@code newColumnName} is {@code null} or empty or is already a column of the
         *         wrapped Dataset
         * @throws RuntimeException if {@code combineFunction} throws while processing selected cell values
         */
        public DatasetBuilder combineColumns(final Collection<String> columnNames, final String newColumnName,
                final Function<? super DisposableObjArray, ?> combineFunction) throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.combineColumns(columnNames, newColumnName, combineFunction);

            return this;
        }

        /**
         * Combines two columns into a single new column using a binary function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.combineColumns(Tuple.of("width", "height"), "area",
         *     (Integer w, Integer h) -> w * h);
         * }</pre>
         *
         * @param columnNames a tuple containing the names of two columns to combine
         * @param newColumnName the name of the resulting combined column
         * @param combineFunction the binary function to combine values from the two columns
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code columnNames} or {@code combineFunction} is {@code null}, if {@code columnNames} names a
         *         column the wrapped Dataset does not have or names the same column twice, or if
         *         {@code newColumnName} is {@code null} or empty or is already a column of the wrapped Dataset
         * @throws RuntimeException if {@code combineFunction} throws while processing selected cell values
         */
        public DatasetBuilder combineColumns(final Tuple2<String, String> columnNames, final String newColumnName, final BiFunction<?, ?, ?> combineFunction)
                throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.combineColumns(columnNames, newColumnName, combineFunction);

            return this;
        }

        /**
         * Combines three columns into a single new column using a ternary function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.combineColumns(Tuple.of("red", "green", "blue"), "rgb",
         *     (Integer r, Integer g, Integer b) -> String.format("#%02X%02X%02X", r, g, b));
         * }</pre>
         *
         * @param columnNames a tuple containing the names of three columns to combine
         * @param newColumnName the name of the resulting combined column
         * @param combineFunction the ternary function to combine values from the three columns
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code columnNames} or {@code combineFunction} is {@code null}, if {@code columnNames} names a
         *         column the wrapped Dataset does not have or names the same column twice, or if
         *         {@code newColumnName} is {@code null} or empty or is already a column of the wrapped Dataset
         * @throws RuntimeException if {@code combineFunction} throws while processing selected cell values
         */
        public DatasetBuilder combineColumns(final Tuple3<String, String, String> columnNames, final String newColumnName,
                final TriFunction<?, ?, ?, ?> combineFunction) throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.combineColumns(columnNames, newColumnName, combineFunction);

            return this;
        }

        /**
         * Divides a single column into multiple new columns using a function that returns a list.
         * Each value in the source column is split into multiple values for the new columns.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.divideColumn("full_name", Arrays.asList("first", "last"),
         *     (String name) -> Arrays.asList(name.split(" ")));
         * }</pre>
         *
         * @param columnName the name of the column to divide
         * @param newColumnNames the names of the new columns to create
         * @param divideFunction the function that splits a value into multiple values
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code divideFunction} is {@code null}, if {@code columnName} is not a
         *         column of the wrapped Dataset, if {@code newColumnNames} is {@code null} or empty or holds a
         *         duplicate, a {@code null} or empty name, or a name that is already a column of the wrapped Dataset,
         *         or if {@code divideFunction} returns a list whose size differs from the size of {@code newColumnNames}
         * @throws NullPointerException if {@code divideFunction} returns {@code null}
         * @throws RuntimeException if {@code divideFunction} throws while processing selected cell values
         */
        public DatasetBuilder divideColumn(final String columnName, final Collection<String> newColumnNames,
                final Function<?, ? extends List<?>> divideFunction)
                throws IllegalStateException, IllegalArgumentException, NullPointerException, RuntimeException {
            val.divideColumn(columnName, newColumnNames, divideFunction);

            return this;
        }

        /**
         * Divides a single column into multiple new columns using a consumer that populates an array.
         * The consumer receives the source value and a reused output array (cleared to {@code null} before each row)
         * to fill; it must not retain that array.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.divideColumn("coordinates", Arrays.asList("x", "y", "z"),
         *     (String coords, Object[] output) -> {
         *         String[] parts = coords.split(",");
         *         output[0] = Double.parseDouble(parts[0]);
         *         output[1] = Double.parseDouble(parts[1]);
         *         output[2] = Double.parseDouble(parts[2]);
         *     });
         * }</pre>
         *
         * @param columnName the name of the column to divide
         * @param newColumnNames the names of the new columns to create
         * @param output the consumer that populates the output array with divided values
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code output} is {@code null}, if {@code columnName} is not a
         *         column of the wrapped Dataset, or if {@code newColumnNames} is {@code null} or empty or holds a
         *         duplicate, a {@code null} or empty name, or a name that is already a column of the wrapped Dataset
         * @throws RuntimeException if {@code output} throws while processing selected cell values
         */
        public DatasetBuilder divideColumn(final String columnName, final Collection<String> newColumnNames, final BiConsumer<?, Object[]> output)
                throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.divideColumn(columnName, newColumnNames, output);

            return this;
        }

        /**
         * Divides a single column into two new columns using a consumer that populates a Pair.
         * The consumer receives the source value and a reused {@link Pair} (reset to {@code null} elements before
         * each row) to populate; it must not retain that {@code Pair}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.divideColumn("key_value", Tuple.of("key", "value"),
         *     (String kv, Pair<Object, Object> output) -> {
         *         String[] parts = kv.split(":");
         *         output.setLeft(parts[0]);
         *         output.setRight(parts[1]);
         *     });
         * }</pre>
         *
         * @param columnName the name of the column to divide
         * @param newColumnNames a tuple containing the names of two new columns
         * @param output the consumer that populates the output pair
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code newColumnNames} or {@code output} is {@code null}, if {@code columnName} is not a
         *         column of the wrapped Dataset, or if {@code newColumnNames} holds a duplicate, a {@code null} or
         *         empty name, or a name that is already a column of the wrapped Dataset
         * @throws RuntimeException if {@code output} throws while processing selected cell values
         */
        public DatasetBuilder divideColumn(final String columnName, final Tuple2<String, String> newColumnNames,
                final BiConsumer<?, Pair<Object, Object>> output) throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.divideColumn(columnName, newColumnNames, output);

            return this;
        }

        /**
         * Divides a single column into three new columns using a consumer that populates a Triple.
         * The consumer receives the source value and a reused {@link Triple} (reset to {@code null} elements before
         * each row) to populate; it must not retain that {@code Triple}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.divideColumn("rgb", Tuple.of("red", "green", "blue"),
         *     (String color, Triple<Object, Object, Object> output) -> {
         *         String[] parts = color.split(",");
         *         output.setLeft(parts[0]);
         *         output.setMiddle(parts[1]);
         *         output.setRight(parts[2]);
         *     });
         * }</pre>
         *
         * @param columnName the name of the column to divide
         * @param newColumnNames a tuple containing the names of three new columns
         * @param output the consumer that populates the output triple
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code newColumnNames} or {@code output} is {@code null}, if {@code columnName} is not a
         *         column of the wrapped Dataset, or if {@code newColumnNames} holds a duplicate, a {@code null} or
         *         empty name, or a name that is already a column of the wrapped Dataset
         * @throws RuntimeException if {@code output} throws while processing selected cell values
         */
        public DatasetBuilder divideColumn(final String columnName, final Tuple3<String, String, String> newColumnNames,
                final BiConsumer<?, Triple<Object, Object, Object>> output) throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.divideColumn(columnName, newColumnNames, output);

            return this;
        }

        /**
         * Updates all values in the entire dataset by applying a transformation function.
         * The function is applied to every value in every column.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.updateAll(value -> value == null ? "" : value);
         * }</pre>
         *
         * @param function the function to transform all values in the dataset
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code function} is {@code null}.
         * @throws RuntimeException if {@code function} throws while processing selected cell values; the update is in
         *         place and not all-or-nothing, so cells already updated keep their new values
         */
        public DatasetBuilder updateAll(final Function<?, ?> function) throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.updateAll(function);

            return this;
        }

        /**
         * Updates all values in the entire dataset by applying a function that receives the row index,
         * column name, and current value for each cell, and returns the replacement value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.updateAll((rowIndex, colName, value) -> {
         *     if ("status".equals(colName) && value == null) {
         *         return "inactive";
         *     }
         *     return value;
         * });
         * }</pre>
         *
         * @param function the function applied to each cell; receives the row index, column name, and
         *             current value, and returns the new value
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code function} is {@code null}.
         * @throws RuntimeException if {@code function} throws while processing selected cell values; the update is in
         *         place and not all-or-nothing, so cells already updated keep their new values
         * @see Dataset#updateAll(IntBiObjFunction)
         */
        public DatasetBuilder updateAll(final IntBiObjFunction<String, ?, ?> function)
                throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.updateAll(function);

            return this;
        }

        /**
         * Replaces all values in the dataset that match a predicate with a new value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.replaceIf(value -> value == null || "".equals(value), "N/A");
         * }</pre>
         *
         * @param predicate the condition to test each value
         * @param newValue the replacement value for matching elements
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws RuntimeException if {@code predicate} throws; the replacement is in place and not all-or-nothing,
         *         so cells already replaced keep {@code newValue}
         */
        public DatasetBuilder replaceIf(final Predicate<?> predicate, final Object newValue)
                throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.replaceIf(predicate, newValue);

            return this;
        }

        /**
         * Replaces all values in the dataset that satisfy the specified predicate with a new value.
         * The predicate receives the row index, column name, and current value for each cell,
         * and returns {@code true} if that cell's value should be replaced.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * datasetBuilder.replaceIf((rowIndex, colName, value) -> "status".equals(colName) && "inactive".equals(value), "N/A");
         * }</pre>
         *
         * @param predicate the predicate to test each cell; receives the row index,
         *                  column name, and the current value, and returns {@code true} if the value
         *                  should be replaced
         * @param newValue the replacement value for cells satisfying the predicate
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws RuntimeException if {@code predicate} throws; the replacement is in place and not all-or-nothing,
         *         so cells already replaced keep {@code newValue}
         * @see Dataset#replaceIf(IntBiObjPredicate, Object)
         */
        public DatasetBuilder replaceIf(final IntBiObjPredicate<String, ?> predicate, final Object newValue)
                throws IllegalStateException, IllegalArgumentException, RuntimeException {
            val.replaceIf(predicate, newValue);

            return this;
        }

        /**
         * Prepends the rows from another Dataset to the beginning of this Dataset.
         * Both Datasets must have the same set of column names; the column order may differ, and the values are
         * aligned by column name.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // header is a Dataset with the same columns as this builder's Dataset
         * datasetBuilder.prepend(header);
         * }</pre>
         *
         * @param other the Dataset whose rows should be added at the beginning
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code other} is {@code null} or its column names differ from the
         *         wrapped Dataset's
         * @see Dataset#prepend(Dataset)
         */
        public DatasetBuilder prepend(final Dataset other) throws IllegalStateException, IllegalArgumentException {
            val.prepend(other);

            return this;
        }

        /**
         * Appends the rows from another Dataset to the end of this Dataset.
         * Both Datasets must have the same set of column names; the column order may differ, and the values are
         * aligned by column name.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // moreData is a Dataset with the same columns as this builder's Dataset
         * datasetBuilder.append(moreData);
         * }</pre>
         *
         * @param other the Dataset whose rows should be added at the end
         * @return this builder instance for method chaining
         * @throws IllegalStateException if the wrapped Dataset is frozen
         * @throws IllegalArgumentException if {@code other} is {@code null} or its column names differ from the
         *         wrapped Dataset's
         * @see Dataset#append(Dataset)
         */
        public DatasetBuilder append(final Dataset other) throws IllegalStateException, IllegalArgumentException {
            val.append(other);

            return this;
        }

    }

    /**
     * Creates a new ComparisonBuilder and compares two comparable objects using their natural ordering.
     * This is the starting point for building a comparison chain.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compare(obj1.getName(), obj2.getName())
     *                     .compare(obj1.getAge(), obj2.getAge())
     *                     .result();
     * }</pre>
     *
     * @param <T> the type of objects being compared (must be Comparable)
     * @param left the first object to compare
     * @param right the second object to compare
     * @return a new ComparisonBuilder for method chaining
     */
    public static <T extends Comparable<? super T>> ComparisonBuilder compare(final T left, final T right) {
        return new ComparisonBuilder().compare(left, right);
    }

    /**
     * Creates a new ComparisonBuilder and compares two objects using a specified comparator.
     * This is the starting point for building a comparison chain with custom comparison logic.
     *
     * <p><b>The comparator receives both arguments unchanged, {@code null} included.</b> No null-handling is
     * applied before the call, so a {@code null} argument reaches comparators such as
     * {@link Comparator#naturalOrder()} or {@code Comparator.comparing(Person::getAge)} and makes them throw
     * {@link NullPointerException}. Wrap the comparator in {@link Comparator#nullsFirst(Comparator)} or
     * {@link Comparator#nullsLast(Comparator)}, or use {@link #compareNullLess(Comparable, Comparable)} /
     * {@link #compareNullBigger(Comparable, Comparable)}, when either side may be {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compare(str1, str2, String.CASE_INSENSITIVE_ORDER)
     *                     .compare(obj1.getDate(), obj2.getDate())
     *                     .result();
     * }</pre>
     *
     * @param <T> the type of objects being compared
     * @param left the first object to compare; handed to {@code comparator} as given, so it may be {@code null}
     *        only if {@code comparator} accepts {@code null}
     * @param right the second object to compare; handed to {@code comparator} as given, so it may be {@code null}
     *        only if {@code comparator} accepts {@code null}
     * @param comparator the comparator to use for comparison
     * @return a new ComparisonBuilder for method chaining
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws NullPointerException if {@code comparator} rejects a {@code null} argument; the exception comes from
     *         {@code comparator}, not from a check performed here, and any other exception it throws propagates
     *         unchanged
     */
    public static <T> ComparisonBuilder compare(final T left, final T right, final Comparator<? super T> comparator)
            throws IllegalArgumentException, NullPointerException {
        return new ComparisonBuilder().compare(left, right, comparator);
    }

    /**
     * Creates a new ComparisonBuilder and compares two comparable objects, treating {@code null} as smaller.
     * Null values are considered less than {@code non-null} values in the comparison.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compareNullLess(obj1.getName(), obj2.getName())
     *                     .compareNullLess(obj1.getDescription(), obj2.getDescription())
     *                     .result();
     * }</pre>
     *
     * <p><b>This is the same comparison as {@link #compare(Comparable, Comparable)}</b>, which also orders
     * {@code null} before every non-{@code null} value; the name states that policy explicitly. Use
     * {@link #compareNullBigger(Comparable, Comparable)} for the opposite ordering.</p>
     *
     * @param <T> the type of objects being compared (must be Comparable)
     * @param left the first object to compare
     * @param right the second object to compare
     * @return a new ComparisonBuilder for method chaining
     * @see #compare(Comparable, Comparable)
     * @see #compareNullBigger(Comparable, Comparable)
     */
    public static <T extends Comparable<? super T>> ComparisonBuilder compareNullLess(final T left, final T right) {
        return new ComparisonBuilder().compareNullLess(left, right);
    }

    /**
     * Creates a new ComparisonBuilder and compares two comparable objects, treating {@code null} as bigger.
     * Null values are considered greater than {@code non-null} values in the comparison.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compareNullBigger(obj1.getOptionalField(), obj2.getOptionalField())
     *                     .compare(obj1.getId(), obj2.getId())
     *                     .result();
     * }</pre>
     *
     * @param <T> the type of objects being compared (must be Comparable)
     * @param left the first object to compare
     * @param right the second object to compare
     * @return a new ComparisonBuilder for method chaining
     */
    public static <T extends Comparable<? super T>> ComparisonBuilder compareNullBigger(final T left, final T right) {
        return new ComparisonBuilder().compareNullBigger(left, right);
    }

    /**
     * Creates a new ComparisonBuilder and compares two boolean values, treating {@code false} as less than {@code true}.
     * This is useful for sorting where {@code false} values should come before {@code true} values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compareFalseLess(obj1.isActive(), obj2.isActive())
     *                     .compare(obj1.getName(), obj2.getName())
     *                     .result();
     * }</pre>
     *
     * @param left the first boolean to compare
     * @param right the second boolean to compare
     * @return a new ComparisonBuilder for method chaining
     */
    public static ComparisonBuilder compareFalseLess(final boolean left, final boolean right) {
        return new ComparisonBuilder().compareFalseLess(left, right);
    }

    /**
     * Creates a new ComparisonBuilder and compares two boolean values, treating {@code true} as less than {@code false}.
     * This is useful for sorting where {@code true} values should come before {@code false} values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compareTrueLess(obj1.isPriority(), obj2.isPriority())
     *                     .compare(obj1.getTimestamp(), obj2.getTimestamp())
     *                     .result();
     * }</pre>
     *
     * @param left the first boolean to compare
     * @param right the second boolean to compare
     * @return a new ComparisonBuilder for method chaining
     */
    public static ComparisonBuilder compareTrueLess(final boolean left, final boolean right) {
        return new ComparisonBuilder().compareTrueLess(left, right);
    }

    /**
     * Creates a new ComparisonBuilder and compares two char values.
     * Characters are compared by their numeric values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compare(obj1.getGrade(), obj2.getGrade())
     *                     .compare(obj1.getScore(), obj2.getScore())
     *                     .result();
     * }</pre>
     *
     * @param left the first char to compare
     * @param right the second char to compare
     * @return a new ComparisonBuilder for method chaining
     */
    public static ComparisonBuilder compare(final char left, final char right) {
        return new ComparisonBuilder().compare(left, right);
    }

    /**
     * Creates a new ComparisonBuilder and compares two byte values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compare(obj1.getPriority(), obj2.getPriority())
     *                     .compare(obj1.getLevel(), obj2.getLevel())
     *                     .result();
     * }</pre>
     *
     * @param left the first byte to compare
     * @param right the second byte to compare
     * @return a new ComparisonBuilder for method chaining
     */
    public static ComparisonBuilder compare(final byte left, final byte right) {
        return new ComparisonBuilder().compare(left, right);
    }

    /**
     * Creates a new ComparisonBuilder and compares two short values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compare(obj1.getRank(), obj2.getRank())
     *                     .compare(obj1.getYear(), obj2.getYear())
     *                     .result();
     * }</pre>
     *
     * @param left the first short to compare
     * @param right the second short to compare
     * @return a new ComparisonBuilder for method chaining
     */
    public static ComparisonBuilder compare(final short left, final short right) {
        return new ComparisonBuilder().compare(left, right);
    }

    /**
     * Creates a new ComparisonBuilder and compares two int values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compare(obj1.getAge(), obj2.getAge())
     *                     .compare(obj1.getId(), obj2.getId())
     *                     .result();
     * }</pre>
     *
     * @param left the first int to compare
     * @param right the second int to compare
     * @return a new ComparisonBuilder for method chaining
     */
    public static ComparisonBuilder compare(final int left, final int right) {
        return new ComparisonBuilder().compare(left, right);
    }

    /**
     * Creates a new ComparisonBuilder and compares two long values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compare(obj1.getTimestamp(), obj2.getTimestamp())
     *                     .compare(obj1.getSize(), obj2.getSize())
     *                     .result();
     * }</pre>
     *
     * @param left the first long to compare
     * @param right the second long to compare
     * @return a new ComparisonBuilder for method chaining
     */
    public static ComparisonBuilder compare(final long left, final long right) {
        return new ComparisonBuilder().compare(left, right);
    }

    /**
     * Creates a new ComparisonBuilder and compares two float values.
     * Uses Float.compare() for proper handling of NaN and special values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compare(obj1.getWeight(), obj2.getWeight())
     *                     .compare(obj1.getHeight(), obj2.getHeight())
     *                     .result();
     * }</pre>
     *
     * @param left the first float to compare
     * @param right the second float to compare
     * @return a new ComparisonBuilder for method chaining
     */
    public static ComparisonBuilder compare(final float left, final float right) {
        return new ComparisonBuilder().compare(left, right);
    }

    /**
     * Creates a new ComparisonBuilder and compares two float values with a specified tolerance.
     * This is useful for comparing floating-point numbers where exact equality is not required.
     *
     * <p><b>Warning - this comparison is not transitive, so the chain is no longer a valid ordering.</b>
     * With a tolerance of {@code 0.01}, {@code 0} and {@code 0.009} compare equal and {@code 0.009} and
     * {@code 0.018} compare equal, yet {@code 0} and {@code 0.018} do not. A {@link Comparable#compareTo}
     * or {@link java.util.Comparator} built on a chain containing this call therefore violates its general
     * contract, and sorting with it can fail with
     * {@code IllegalArgumentException: Comparison method violates its general contract!} on inputs large
     * enough for TimSort to detect it. Use it for one-off comparisons, not for ordering.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compare(obj1.getWeight(), obj2.getWeight(), 0.01f)
     *                     .compare(obj1.getHeight(), obj2.getHeight(), 0.01f)
     *                     .result();
     * }</pre>
     *
     * @param left the first float to compare
     * @param right the second float to compare
     * @param tolerance the acceptable difference between the two floats; two {@code NaN}s, and two infinities of the same
     *        sign, are equal at any tolerance
     * @return a new ComparisonBuilder for method chaining
     * @throws IllegalArgumentException if {@code tolerance} is negative or NaN.
     * @see ComparisonBuilder#compare(float, float, float)
     */
    public static ComparisonBuilder compare(final float left, final float right, final float tolerance) throws IllegalArgumentException {
        return new ComparisonBuilder().compare(left, right, tolerance);
    }

    /**
     * Creates a new ComparisonBuilder and compares two double values.
     * Uses Double.compare() for proper handling of NaN and special values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compare(obj1.getPrice(), obj2.getPrice())
     *                     .compare(obj1.getDiscount(), obj2.getDiscount())
     *                     .result();
     * }</pre>
     *
     * @param left the first double to compare
     * @param right the second double to compare
     * @return a new ComparisonBuilder for method chaining
     */
    public static ComparisonBuilder compare(final double left, final double right) {
        return new ComparisonBuilder().compare(left, right);
    }

    /**
     * Creates a new ComparisonBuilder and compares two double values with a specified tolerance.
     * This is useful for comparing floating-point numbers where exact equality is not required.
     *
     * <p><b>Warning - this comparison is not transitive, so the chain is no longer a valid ordering.</b>
     * With a tolerance of {@code 0.01}, {@code 0} and {@code 0.009} compare equal and {@code 0.009} and
     * {@code 0.018} compare equal, yet {@code 0} and {@code 0.018} do not. A {@link Comparable#compareTo}
     * or {@link java.util.Comparator} built on a chain containing this call therefore violates its general
     * contract, and sorting with it can fail with
     * {@code IllegalArgumentException: Comparison method violates its general contract!} on inputs large
     * enough for TimSort to detect it. Use it for one-off comparisons, not for ordering.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder.compare(obj1.getPrice(), obj2.getPrice(), 0.01)
     *                     .compare(obj1.getDiscount(), obj2.getDiscount(), 0.01)
     *                     .result();
     * }</pre>
     *
     * @param left the first double to compare
     * @param right the second double to compare
     * @param tolerance the acceptable difference between the two doubles; two {@code NaN}s, and two infinities of the same
     *        sign, are equal at any tolerance
     * @return a new ComparisonBuilder for method chaining
     * @throws IllegalArgumentException if {@code tolerance} is negative or NaN.
     * @see ComparisonBuilder#compare(double, double, double)
     */
    public static ComparisonBuilder compare(final double left, final double right, final double tolerance) throws IllegalArgumentException {
        return new ComparisonBuilder().compare(left, right, tolerance);
    }

    /**
     * Creates a new EquivalenceBuilder and checks equality of two objects.
     * Uses N.equals() for null-safe comparison.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean equal = Builder.equals(obj1.getName(), obj2.getName())
     *                        .equals(obj1.getAge(), obj2.getAge())
     *                        .result();
     * }</pre>
     *
     * @param left the first object to compare
     * @param right the second object to compare
     * @return a new EquivalenceBuilder for method chaining
     */
    public static EquivalenceBuilder equals(final Object left, final Object right) {
        return new EquivalenceBuilder().equals(left, right);
    }

    /**
     * Creates a new EquivalenceBuilder and checks equality using a custom function.
     * The function determines whether the two objects should be considered equal.
     *
     * <p>The predicate is invoked with the arguments unchanged, {@code null} included, so a predicate that
     * dereferences them must guard them itself.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean equal = Builder.equals(obj1, obj2, (a, b) -> a != null && b != null && a.getId() == b.getId())
     *                        .equals(obj1.getName(), obj2.getName())
     *                        .result();
     * }</pre>
     *
     * @param <T> the type of objects being compared
     * @param left the first object to compare, may be {@code null}
     * @param right the second object to compare, may be {@code null}
     * @param predicate the predicate to check equality; invoked with the arguments as given, so it is
     *        called even when both are {@code null}
     * @return a new EquivalenceBuilder for method chaining
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public static <T> EquivalenceBuilder equals(final T left, final T right, final BiPredicate<? super T, ? super T> predicate)
            throws IllegalArgumentException {
        return new EquivalenceBuilder().equals(left, right, predicate);
    }

    /**
     * Creates a new EquivalenceBuilder and checks equality of two boolean values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean equal = Builder.equals(obj1.isActive(), obj2.isActive())
     *                        .equals(obj1.isEnabled(), obj2.isEnabled())
     *                        .result();
     * }</pre>
     *
     * @param left the first boolean to compare
     * @param right the second boolean to compare
     * @return a new EquivalenceBuilder for method chaining
     */
    public static EquivalenceBuilder equals(final boolean left, final boolean right) {
        return new EquivalenceBuilder().equals(left, right);
    }

    /**
     * Creates a new EquivalenceBuilder and checks equality of two char values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean equal = Builder.equals(obj1.getGrade(), obj2.getGrade())
     *                        .equals(obj1.getCategory(), obj2.getCategory())
     *                        .result();
     * }</pre>
     *
     * @param left the first char to compare
     * @param right the second char to compare
     * @return a new EquivalenceBuilder for method chaining
     */
    public static EquivalenceBuilder equals(final char left, final char right) {
        return new EquivalenceBuilder().equals(left, right);
    }

    /**
     * Creates a new EquivalenceBuilder and checks equality of two byte values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean equal = Builder.equals(obj1.getLevel(), obj2.getLevel())
     *                        .equals(obj1.getRank(), obj2.getRank())
     *                        .result();
     * }</pre>
     *
     * @param left the first byte to compare
     * @param right the second byte to compare
     * @return a new EquivalenceBuilder for method chaining
     */
    public static EquivalenceBuilder equals(final byte left, final byte right) {
        return new EquivalenceBuilder().equals(left, right);
    }

    /**
     * Creates a new EquivalenceBuilder and checks equality of two short values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean equal = Builder.equals(obj1.getYear(), obj2.getYear())
     *                        .equals(obj1.getMonth(), obj2.getMonth())
     *                        .result();
     * }</pre>
     *
     * @param left the first short to compare
     * @param right the second short to compare
     * @return a new EquivalenceBuilder for method chaining
     */
    public static EquivalenceBuilder equals(final short left, final short right) {
        return new EquivalenceBuilder().equals(left, right);
    }

    /**
     * Creates a new EquivalenceBuilder and checks equality of two int values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean equal = Builder.equals(obj1.getId(), obj2.getId())
     *                        .equals(obj1.getAge(), obj2.getAge())
     *                        .result();
     * }</pre>
     *
     * @param left the first int to compare
     * @param right the second int to compare
     * @return a new EquivalenceBuilder for method chaining
     */
    public static EquivalenceBuilder equals(final int left, final int right) {
        return new EquivalenceBuilder().equals(left, right);
    }

    /**
     * Creates a new EquivalenceBuilder and checks equality of two long values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean equal = Builder.equals(obj1.getTimestamp(), obj2.getTimestamp())
     *                        .equals(obj1.getSize(), obj2.getSize())
     *                        .result();
     * }</pre>
     *
     * @param left the first long to compare
     * @param right the second long to compare
     * @return a new EquivalenceBuilder for method chaining
     */
    public static EquivalenceBuilder equals(final long left, final long right) {
        return new EquivalenceBuilder().equals(left, right);
    }

    /**
     * Creates a new EquivalenceBuilder and checks equality of two float values.
     * Uses Float.compare() for proper handling of NaN and special values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean equal = Builder.equals(obj1.getWeight(), obj2.getWeight())
     *                        .equals(obj1.getHeight(), obj2.getHeight())
     *                        .result();
     * }</pre>
     *
     * @param left the first float to compare
     * @param right the second float to compare
     * @return a new EquivalenceBuilder for method chaining
     */
    public static EquivalenceBuilder equals(final float left, final float right) {
        return new EquivalenceBuilder().equals(left, right);
    }

    /**
     * Creates a new EquivalenceBuilder and checks equality of two float values with a specified tolerance.
     * This is useful for comparing floating-point numbers where exact equality is not required.
     *
     * <p><b>Warning - fuzzy equality is not transitive.</b> With a tolerance of {@code 0.01}, {@code 0}
     * equals {@code 0.009} and {@code 0.009} equals {@code 0.018}, yet {@code 0} does not equal
     * {@code 0.018}. An {@link Object#equals(Object)} built on a chain containing this call therefore
     * violates the equivalence contract. Ordinary exact-value hash codes can also disagree for values
     * treated as equal by this tolerance. Use it for assertions and one-off checks, not for the identity
     * of a value type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean equal = Builder.equals(obj1.getWeight(), obj2.getWeight(), 0.01f)
     *                        .equals(obj1.getHeight(), obj2.getHeight(), 0.01f)
     *                        .result();
     * }</pre>
     *
     * @param left the first float to compare
     * @param right the second float to compare
     * @param tolerance the acceptable difference between the two floats; two {@code NaN}s, and two infinities of the same
     *        sign, are equal at any tolerance
     * @return a new EquivalenceBuilder for method chaining
     * @throws IllegalArgumentException if {@code tolerance} is negative or NaN.
     * @see EquivalenceBuilder#equals(float, float, float)
     */
    public static EquivalenceBuilder equals(final float left, final float right, final float tolerance) throws IllegalArgumentException {
        return new EquivalenceBuilder().equals(left, right, tolerance);
    }

    /**
     * Creates a new EquivalenceBuilder and checks equality of two double values.
     * Uses Double.compare() for proper handling of NaN and special values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean equal = Builder.equals(obj1.getPrice(), obj2.getPrice())
     *                        .equals(obj1.getDiscount(), obj2.getDiscount())
     *                        .result();
     * }</pre>
     *
     * @param left the first double to compare
     * @param right the second double to compare
     * @return a new EquivalenceBuilder for method chaining
     */
    public static EquivalenceBuilder equals(final double left, final double right) {
        return new EquivalenceBuilder().equals(left, right);
    }

    /**
     * Creates a new EquivalenceBuilder and checks equality of two double values with a specified tolerance.
     * This is useful for comparing floating-point numbers where exact equality is not required.
     *
     * <p><b>Warning - fuzzy equality is not transitive.</b> With a tolerance of {@code 0.01}, {@code 0}
     * equals {@code 0.009} and {@code 0.009} equals {@code 0.018}, yet {@code 0} does not equal
     * {@code 0.018}. An {@link Object#equals(Object)} built on a chain containing this call therefore
     * violates the equivalence contract. Ordinary exact-value hash codes can also disagree for values
     * treated as equal by this tolerance. Use it for assertions and one-off checks, not for the identity
     * of a value type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean equal = Builder.equals(obj1.getPrice(), obj2.getPrice(), 0.01)
     *                        .equals(obj1.getDiscount(), obj2.getDiscount(), 0.01)
     *                        .result();
     * }</pre>
     *
     * @param left the first double to compare
     * @param right the second double to compare
     * @param tolerance the acceptable difference between the two doubles; two {@code NaN}s, and two infinities of the same
     *        sign, are equal at any tolerance
     * @return a new EquivalenceBuilder for method chaining
     * @throws IllegalArgumentException if {@code tolerance} is negative or NaN.
     * @see EquivalenceBuilder#equals(double, double, double)
     */
    public static EquivalenceBuilder equals(final double left, final double right, final double tolerance) throws IllegalArgumentException {
        return new EquivalenceBuilder().equals(left, right, tolerance);
    }

    /**
     * Creates a new HashCodeBuilder and adds the hash code of the specified object.
     * This is the starting point for building a hash code from multiple values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int hashCode = Builder.hash(obj.getName())
     *                       .hash(obj.getAge())
     *                       .hash(obj.isActive())
     *                       .result();
     * }</pre>
     *
     * @param value the object whose hash code should be added
     * @return a new HashCodeBuilder for method chaining
     */
    public static HashCodeBuilder hash(final Object value) {
        return new HashCodeBuilder().hash(value);
    }

    /**
     * Creates a new HashCodeBuilder and adds a hash code computed by a custom function.
     * This allows custom hash code calculation for complex objects.
     *
     * <p><b>The function receives {@code value} unchanged, {@code null} included.</b> Unlike
     * {@link #hash(Object)}, no null-handling is applied before the call, so a function that dereferences its
     * argument must guard it itself &mdash; the example below throws {@link NullPointerException} when
     * {@code person} is {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int hashCode = Builder.hash(person, p -> p.getId())
     *                       .hash(person.getName())
     *                       .result();
     * }</pre>
     *
     * @param <T> the type of the value
     * @param value the object to hash; handed to {@code function} as given, so it may be {@code null} only if
     *        {@code function} accepts {@code null}
     * @param function the function that computes the hash code for the value
     * @return a new HashCodeBuilder for method chaining
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws NullPointerException if {@code function} dereferences a {@code null} {@code value}; the exception comes
     *         from {@code function}, not from a check performed here, and any other exception {@code function} throws
     *         propagates unchanged
     */
    public static <T> HashCodeBuilder hash(final T value, final ToIntFunction<? super T> function) throws IllegalArgumentException, NullPointerException {
        return new HashCodeBuilder().hash(value, function);
    }

    /**
     * Creates a new HashCodeBuilder and adds the hash code of a boolean value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int hashCode = Builder.hash(obj.isActive())
     *                       .hash(obj.isEnabled())
     *                       .result();
     * }</pre>
     *
     * @param value the boolean value to hash
     * @return a new HashCodeBuilder for method chaining
     */
    public static HashCodeBuilder hash(final boolean value) {
        return new HashCodeBuilder().hash(value);
    }

    /**
     * Creates a new HashCodeBuilder and adds the hash code of a char value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int hashCode = Builder.hash(obj.getGrade())
     *                       .hash(obj.getCategory())
     *                       .result();
     * }</pre>
     *
     * @param value the char value to hash
     * @return a new HashCodeBuilder for method chaining
     */
    public static HashCodeBuilder hash(final char value) {
        return new HashCodeBuilder().hash(value);
    }

    /**
     * Creates a new HashCodeBuilder and adds the hash code of a byte value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int hashCode = Builder.hash(obj.getLevel())
     *                       .hash(obj.getRank())
     *                       .result();
     * }</pre>
     *
     * @param value the byte value to hash
     * @return a new HashCodeBuilder for method chaining
     */
    public static HashCodeBuilder hash(final byte value) {
        return new HashCodeBuilder().hash(value);
    }

    /**
     * Creates a new HashCodeBuilder and adds the hash code of a short value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int hashCode = Builder.hash(obj.getYear())
     *                       .hash(obj.getMonth())
     *                       .result();
     * }</pre>
     *
     * @param value the short value to hash
     * @return a new HashCodeBuilder for method chaining
     */
    public static HashCodeBuilder hash(final short value) {
        return new HashCodeBuilder().hash(value);
    }

    /**
     * Creates a new HashCodeBuilder and adds the hash code of an int value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int hashCode = Builder.hash(obj.getId())
     *                       .hash(obj.getAge())
     *                       .result();
     * }</pre>
     *
     * @param value the int value to hash
     * @return a new HashCodeBuilder for method chaining
     */
    public static HashCodeBuilder hash(final int value) {
        return new HashCodeBuilder().hash(value);
    }

    /**
     * Creates a new HashCodeBuilder and adds the hash code of a long value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int hashCode = Builder.hash(obj.getTimestamp())
     *                       .hash(obj.getSize())
     *                       .result();
     * }</pre>
     *
     * @param value the long value to hash
     * @return a new HashCodeBuilder for method chaining
     */
    public static HashCodeBuilder hash(final long value) {
        return new HashCodeBuilder().hash(value);
    }

    /**
     * Creates a new HashCodeBuilder and adds the hash code of a float value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int hashCode = Builder.hash(obj.getWeight())
     *                       .hash(obj.getHeight())
     *                       .result();
     * }</pre>
     *
     * @param value the float value to hash
     * @return a new HashCodeBuilder for method chaining
     */
    public static HashCodeBuilder hash(final float value) {
        return new HashCodeBuilder().hash(value);
    }

    /**
     * Creates a new HashCodeBuilder and adds the hash code of a double value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int hashCode = Builder.hash(obj.getPrice())
     *                       .hash(obj.getDiscount())
     *                       .result();
     * }</pre>
     *
     * @param value the double value to hash
     * @return a new HashCodeBuilder for method chaining
     */
    public static HashCodeBuilder hash(final double value) {
        return new HashCodeBuilder().hash(value);
    }

    /**
     * Validates a fuzzy-comparison tolerance, using exactly the same rule and message as
     * {@link Numbers#fuzzyEquals(double, double, double)} so that a caller sees the identical exception whether
     * or not the surrounding comparison chain has already short-circuited.
     *
     * @param tolerance the tolerance to validate
     * @throws IllegalArgumentException if {@code tolerance} is negative or {@code NaN}
     */
    private static void checkTolerance(final double tolerance) throws IllegalArgumentException {
        if (!(tolerance >= 0)) { // NOSONAR - negated so that NaN, which fails every comparison, is rejected too
            throw new IllegalArgumentException("tolerance must be non-negative and not NaN");
        }
    }

    /**
     * A builder class for performing chained comparisons between objects.
     * This class follows the builder pattern to allow multiple comparisons to be
     * chained together, with the result being determined by the first non-zero
     * comparison result.
     *
     * <p>The comparison chain short-circuits on the first non-equal comparison,
     * making it efficient for comparing objects with multiple fields. Once a
     * non-zero result is found, subsequent comparisons are skipped.</p>
     *
     * <p><strong>Thread Safety:</strong> This class is not thread-safe and should
     * not be shared between threads.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int result = Builder
     *     .compare(person1.getLastName(), person2.getLastName())
     *     .compare(person1.getFirstName(), person2.getFirstName())
     *     .compare(person1.getAge(), person2.getAge())
     *     .result();
     * }</pre>
     *
     */
    public static final class ComparisonBuilder {

        /** The result. */
        private int result = 0;

        private ComparisonBuilder() {
            // Use Builder.compare(...) factory methods to obtain an instance
        }

        /**
         * Compares two comparable objects using their natural ordering.
         * If the result of this comparison chain has not already been determined
         * (i.e., all previous comparisons returned 0), this method compares the
         * two objects using {@link Comparable#compareTo}.
         *
         * <p>This method handles {@code null} values gracefully, considering them equal
         * to each other but less than any {@code non-null} value.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compare("apple", "banana")
         *     .result();   // returns negative value
         * }</pre>
         *
         * @param <T> the type of objects being compared, must implement Comparable
         * @param left the first object to compare, may be {@code null}
         * @param right the second object to compare, may be {@code null}
         * @return this ComparisonBuilder instance for method chaining
         */
        public <T extends Comparable<? super T>> ComparisonBuilder compare(final T left, final T right) {
            if (result == 0) {
                result = N.compare(left, right);
            }

            return this;
        }

        /**
         * Compares two objects using a specified comparator.
         * If the result of this comparison chain has not already been determined,
         * this method uses the provided comparator to compare the objects.
         *
         * <p>The comparator must not be {@code null}. This allows for flexible comparison strategies.</p>
         *
         * <p><b>When the comparator is invoked it receives both arguments unchanged, {@code null} included.</b>
         * No null-handling is applied before the call, so a {@code null} argument reaches comparators such as
         * {@link Comparator#naturalOrder()} or the {@code Comparator.comparing(Person::getAge)} used in the
         * example below and makes them throw {@link NullPointerException}. Once an earlier link has decided the
         * chain, however, the comparator is not invoked at all, so neither that exception nor any other one it
         * would throw can occur. Wrap the comparator in
         * {@link Comparator#nullsFirst(Comparator)} or {@link Comparator#nullsLast(Comparator)}, or use
         * {@link #compareNullLess(Comparable, Comparable)} / {@link #compareNullBigger(Comparable, Comparable)},
         * when either side may be {@code null}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compare(person1, person2, Comparator.comparing(Person::getAge))
         *     .result();
         * }</pre>
         *
         * @param <T> the type of objects being compared
         * @param left the first object to compare; handed to {@code comparator} as given, so it may be
         *        {@code null} only if {@code comparator} accepts {@code null}
         * @param right the second object to compare; handed to {@code comparator} as given, so it may be
         *        {@code null} only if {@code comparator} accepts {@code null}
         * @param comparator the comparator used to compare {@code left} and {@code right}; must not be {@code null}
         * @return this ComparisonBuilder instance for method chaining
         * @throws IllegalArgumentException if {@code comparator} is {@code null}.
         * @throws NullPointerException if the comparator is invoked (that is, the chain is still undecided) and
         *         rejects a {@code null} argument; the exception comes from {@code comparator}, not from a check
         *         performed here, and any other exception it throws propagates unchanged
         */
        public <T> ComparisonBuilder compare(final T left, final T right, final Comparator<? super T> comparator)
                throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(comparator, cs.comparator);

            if (result == 0) {
                result = comparator.compare(left, right);
            }

            return this;
        }

        /**
         * Compares two comparable objects with {@code null} values considered less than {@code non-null} values.
         * This method provides explicit null-handling behavior where {@code null} is treated as the
         * smallest possible value.
         *
         * <p>Comparison behavior:</p>
         * <ul>
         *   <li>null == {@code null} returns 0</li>
         *   <li>null &lt; {@code non-null} returns -1</li>
         *   <li>non-null &gt; {@code null} returns 1</li>
         *   <li>non-null values are compared using compareTo</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compareNullLess(null, "value")
         *     .result();   // returns -1
         * }</pre>
         *
         * <p><b>This is the same comparison as {@link #compare(Comparable, Comparable)}</b>, which also
         * orders {@code null} before every non-{@code null} value; the name states that policy explicitly.</p>
         *
         * @param <T> the type of objects being compared, must implement Comparable
         * @param left the first object to compare, may be {@code null}
         * @param right the second object to compare, may be {@code null}
         * @return this ComparisonBuilder instance for method chaining
         * @see #compare(Comparable, Comparable)
         * @see #compareNullBigger(Comparable, Comparable)
         */
        public <T extends Comparable<? super T>> ComparisonBuilder compareNullLess(final T left, final T right) {
            if (result == 0) {
                result = left == null ? (right == null ? 0 : -1) : (right == null ? 1 : left.compareTo(right));
            }

            return this;
        }

        /**
         * Compares two comparable objects with {@code null} values considered greater than {@code non-null} values.
         * This method provides explicit null-handling behavior where {@code null} is treated as the
         * largest possible value.
         *
         * <p>Comparison behavior:</p>
         * <ul>
         *   <li>null == {@code null} returns 0</li>
         *   <li>null &gt; {@code non-null} returns 1</li>
         *   <li>non-null &lt; {@code null} returns -1</li>
         *   <li>non-null values are compared using compareTo</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compareNullBigger("value", null)
         *     .result();   // returns -1
         * }</pre>
         *
         * @param <T> the type of objects being compared, must implement Comparable
         * @param left the first object to compare, may be {@code null}
         * @param right the second object to compare, may be {@code null}
         * @return this ComparisonBuilder instance for method chaining
         */
        public <T extends Comparable<? super T>> ComparisonBuilder compareNullBigger(final T left, final T right) {
            if (result == 0) {
                result = left == null ? (right == null ? 0 : 1) : (right == null ? -1 : left.compareTo(right));
            }

            return this;
        }

        /**
         * Compares two boolean values with {@code false} considered less than {@code true}.
         * If the result of this comparison chain has not already been determined,
         * this method compares the boolean values.
         *
         * <p>Comparison behavior:</p>
         * <ul>
         *   <li>false &lt; {@code true} returns -1</li>
         *   <li>true &gt; {@code false} returns 1</li>
         *   <li>equal values return 0</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compareFalseLess(false, true)
         *     .result();   // returns -1
         * }</pre>
         *
         * @param left the first boolean value
         * @param right the second boolean value
         * @return this ComparisonBuilder instance for method chaining
         */
        public ComparisonBuilder compareFalseLess(final boolean left, final boolean right) {
            if (result == 0) {
                result = left == right ? 0 : (left ? 1 : -1);
            }

            return this;
        }

        /**
         * Compares two boolean values with {@code true} considered less than {@code false}.
         * If the result of this comparison chain has not already been determined,
         * this method compares the boolean values.
         *
         * <p>Comparison behavior:</p>
         * <ul>
         *   <li>true &lt; {@code false} returns -1</li>
         *   <li>false &gt; {@code true} returns 1</li>
         *   <li>equal values return 0</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compareTrueLess(true, false)
         *     .result();   // returns -1
         * }</pre>
         *
         * @param left the first boolean value
         * @param right the second boolean value
         * @return this ComparisonBuilder instance for method chaining
         */
        public ComparisonBuilder compareTrueLess(final boolean left, final boolean right) {
            if (result == 0) {
                result = left == right ? 0 : (left ? -1 : 1);
            }

            return this;
        }

        /**
         * Compares two char values numerically.
         * If the result of this comparison chain has not already been determined,
         * this method compares the char values based on their numeric values.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compare('a', 'b')
         *     .result();   // returns -1
         * }</pre>
         *
         * @param left the first char value
         * @param right the second char value
         * @return this ComparisonBuilder instance for method chaining
         */
        public ComparisonBuilder compare(final char left, final char right) {
            if (result == 0) {
                result = N.compare(left, right);
            }

            return this;
        }

        /**
         * Compares two byte values numerically.
         * If the result of this comparison chain has not already been determined,
         * this method compares the byte values.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compare((byte)10, (byte)20)
         *     .result();   // returns a negative value
         * }</pre>
         *
         * @param left the first byte value
         * @param right the second byte value
         * @return this ComparisonBuilder instance for method chaining
         */
        public ComparisonBuilder compare(final byte left, final byte right) {
            if (result == 0) {
                result = N.compare(left, right);
            }

            return this;
        }

        /**
         * Compares two short values numerically.
         * If the result of this comparison chain has not already been determined,
         * this method compares the short values.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compare((short)100, (short)200)
         *     .result();   // returns a negative value
         * }</pre>
         *
         * @param left the first short value
         * @param right the second short value
         * @return this ComparisonBuilder instance for method chaining
         */
        public ComparisonBuilder compare(final short left, final short right) {
            if (result == 0) {
                result = N.compare(left, right);
            }

            return this;
        }

        /**
         * Compares two int values numerically.
         * If the result of this comparison chain has not already been determined,
         * this method compares the int values.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compare(42, 100)
         *     .result();   // returns -1
         * }</pre>
         *
         * @param left the first int value
         * @param right the second int value
         * @return this ComparisonBuilder instance for method chaining
         */
        public ComparisonBuilder compare(final int left, final int right) {
            if (result == 0) {
                result = N.compare(left, right);
            }

            return this;
        }

        /**
         * Compares two long values numerically.
         * If the result of this comparison chain has not already been determined,
         * this method compares the long values.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compare(1000L, 2000L)
         *     .result();   // returns -1
         * }</pre>
         *
         * @param left the first long value
         * @param right the second long value
         * @return this ComparisonBuilder instance for method chaining
         */
        public ComparisonBuilder compare(final long left, final long right) {
            if (result == 0) {
                result = N.compare(left, right);
            }

            return this;
        }

        /**
         * Compares two float values as specified by {@link Float#compare}.
         * If the result of this comparison chain has not already been determined,
         * this method compares the float values handling NaN and infinity correctly.
         *
         * <p>This method handles special float values:</p>
         * <ul>
         *   <li>NaN is considered greater than any other value</li>
         *   <li>0.0f is considered greater than -0.0f</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compare(1.5f, 2.5f)
         *     .result();   // returns -1
         * }</pre>
         *
         * @param left the first float value
         * @param right the second float value
         * @return this ComparisonBuilder instance for method chaining
         */
        public ComparisonBuilder compare(final float left, final float right) {
            if (result == 0) {
                result = N.compare(left, right);
            }

            return this;
        }

        /**
         * Compares two float values using a fuzzy comparison with the given tolerance.
         * This method is useful for comparing floating-point numbers that may have
         * small differences due to rounding errors or precision limitations.
         *
         * <p>Values are considered equal if their absolute difference, computed in {@code float} arithmetic, is less
         * than or equal to the specified tolerance, as defined by {@link Numbers#fuzzyEquals(float, float, float)}. Two cases
         * do not follow from that difference: two {@code NaN}s are equal at any tolerance, and two
         * infinities of the same sign are equal at any tolerance (their difference is {@code NaN}).</p>
         *
         * <p><b>Warning - this comparison is not transitive, so the chain is no longer a valid ordering.</b>
         * With a tolerance of {@code 0.01}, {@code 0} and {@code 0.009} compare equal and {@code 0.009} and
         * {@code 0.018} compare equal, yet {@code 0} and {@code 0.018} do not. A {@link Comparable#compareTo}
         * or {@link java.util.Comparator} built on a chain containing this call therefore violates its general
         * contract, and sorting with it can fail with
         * {@code IllegalArgumentException: Comparison method violates its general contract!} on inputs large
         * enough for TimSort to detect it. Use it for one-off comparisons, not for ordering.</p>
         *
         * <p>Values that are not fuzzily equal are ordered as by
         * {@link Numbers#fuzzyCompare(float, float, float)}, which places every {@code NaN} above every
         * other value, {@code +Infinity} included.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compare(1.0001f, 1.0002f, 0.001f)
         *     .result();   // returns 0 (considered equal)
         * }</pre>
         *
         * @param left the first float to compare
         * @param right the second float to compare
         * @param tolerance the maximum difference allowed for the values to be considered equal
         * @return this ComparisonBuilder instance for method chaining
         * @throws IllegalArgumentException if {@code tolerance} is negative or NaN.
         */
        public ComparisonBuilder compare(final float left, final float right, final float tolerance) throws IllegalArgumentException {
            // Validate before the short-circuit: otherwise an invalid tolerance would only be reported when
            // no earlier comparison in the chain had already decided the result.
            checkTolerance(tolerance);

            if (result == 0) {
                result = Numbers.fuzzyCompare(left, right, tolerance);
            }

            return this;
        }

        /**
         * Compares two double values as specified by {@link Double#compare}.
         * If the result of this comparison chain has not already been determined,
         * this method compares the double values handling NaN and infinity correctly.
         *
         * <p>This method handles special double values:</p>
         * <ul>
         *   <li>NaN is considered greater than any other value</li>
         *   <li>0.0d is considered greater than -0.0d</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compare(1.5, 2.5)
         *     .result();   // returns -1
         * }</pre>
         *
         * @param left the first double value
         * @param right the second double value
         * @return this ComparisonBuilder instance for method chaining
         */
        public ComparisonBuilder compare(final double left, final double right) {
            if (result == 0) {
                result = N.compare(left, right);
            }

            return this;
        }

        /**
         * Compares two double values using a fuzzy comparison with the given tolerance.
         * This method is useful for comparing floating-point numbers that may have
         * small differences due to rounding errors or precision limitations.
         *
         * <p>Values are considered equal if their absolute difference is less than or equal to the
         * specified tolerance, as defined by {@link Numbers#fuzzyEquals(double, double, double)}. Two cases
         * do not follow from that difference: two {@code NaN}s are equal at any tolerance, and two
         * infinities of the same sign are equal at any tolerance (their difference is {@code NaN}).</p>
         *
         * <p><b>Warning - this comparison is not transitive, so the chain is no longer a valid ordering.</b>
         * With a tolerance of {@code 0.01}, {@code 0} and {@code 0.009} compare equal and {@code 0.009} and
         * {@code 0.018} compare equal, yet {@code 0} and {@code 0.018} do not. A {@link Comparable#compareTo}
         * or {@link java.util.Comparator} built on a chain containing this call therefore violates its general
         * contract, and sorting with it can fail with
         * {@code IllegalArgumentException: Comparison method violates its general contract!} on inputs large
         * enough for TimSort to detect it. Use it for one-off comparisons, not for ordering.</p>
         *
         * <p>Values that are not fuzzily equal are ordered as by
         * {@link Numbers#fuzzyCompare(double, double, double)}, which places every {@code NaN} above every
         * other value, {@code +Infinity} included.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .compare(1.00001, 1.00002, 0.0001)
         *     .result();   // returns 0 (considered equal)
         * }</pre>
         *
         * @param left the first double to compare
         * @param right the second double to compare
         * @param tolerance the maximum difference allowed for the values to be considered equal
         * @return this ComparisonBuilder instance for method chaining
         * @throws IllegalArgumentException if {@code tolerance} is negative or NaN.
         */
        public ComparisonBuilder compare(final double left, final double right, final double tolerance) throws IllegalArgumentException {
            // Validate before the short-circuit: otherwise an invalid tolerance would only be reported when
            // no earlier comparison in the chain had already decided the result.
            checkTolerance(tolerance);

            if (result == 0) {
                result = Numbers.fuzzyCompare(left, right, tolerance);
            }

            return this;
        }

        /**
         * Returns the result of the comparison chain.
         *
         * <p>The result follows standard comparison conventions:</p>
         * <ul>
         *   <li>Returns 0 if all compared values are equal</li>
         *   <li>Returns a negative value if the first value is less than the second</li>
         *   <li>Returns a positive value if the first value is greater than the second</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * int comparison = Builder
         *     .compare(obj1.getName(), obj2.getName())
         *     .compare(obj1.getAge(), obj2.getAge())
         *     .result();
         *
         * if (comparison < 0) {
         *     // obj1 is less than obj2
         * } else if (comparison > 0) {
         *     // obj1 is greater than obj2
         * } else {
         *     // obj1 equals obj2
         * }
         * }</pre>
         *
         * @return 0 if all values are equal; a negative value if the first
         *         differing value is less; a positive value if the first
         *         differing value is greater
         */
        public int result() {
            return result;
        }
    }

    /**
     * A builder class for performing chained equality comparisons between objects.
     * This class follows the builder pattern to allow multiple equality checks to be
     * chained together, with the result being {@code true} only if all comparisons are equal.
     *
     * <p>The equivalence chain short-circuits on the first non-equal comparison,
     * making it efficient for comparing objects with multiple fields. Once a
     * {@code false} result is found, subsequent comparisons are skipped.</p>
     *
     * <p><strong>Thread Safety:</strong> This class is not thread-safe and should
     * not be shared between threads.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean equal = Builder
     *     .equals(person1.getFirstName(), person2.getFirstName())
     *     .equals(person1.getLastName(), person2.getLastName())
     *     .equals(person1.getAge(), person2.getAge())
     *     .result();
     * }</pre>
     *
     */
    public static final class EquivalenceBuilder {

        /** The result. */
        private boolean result = true;

        private EquivalenceBuilder() {
            // Use Builder.equals(...) factory methods to obtain an instance
        }

        /**
         * Compares two objects for equality using {@link N#equals(Object, Object)}.
         * If the result of this equivalence chain has not already been determined
         * to be {@code false}, this method checks if the two objects are equal.
         *
         * <p>This method handles {@code null} values gracefully, considering two null
         * values as equal.</p>
         *
         * <p>Arrays are compared <b>by identity</b>, matching {@link N#equals(Object, Object)}: two distinct
         * arrays with equal contents are <i>not</i> equal here. Use
         * {@link #equals(Object, Object, BiPredicate)} with, for example, {@code N::deepEquals} to compare array
         * contents. This is consistent with {@link HashCodeBuilder#hash(Object)}, which also hashes arrays by
         * identity.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .equals("hello", "hello")
         *     .equals(null, null)
         *     .result();   // returns true
         * }</pre>
         *
         * @param left the first object to compare, may be {@code null}
         * @param right the second object to compare, may be {@code null}
         * @return this EquivalenceBuilder instance for method chaining
         */
        public EquivalenceBuilder equals(final Object left, final Object right) {
            if (result) {
                result = N.equals(left, right);
            }

            return this;
        }

        /**
         * Compares two objects for equality using a custom function.
         * If the result of this equivalence chain has not already been determined
         * to be {@code false}, this method uses the provided function to check equality.
         *
         * <p>This allows for custom equality logic beyond standard equals() method.</p>
         *
         * <p><b>The predicate receives the arguments unchanged, {@code null} included.</b> Unlike
         * {@link #equals(Object, Object)}, no null-handling is applied before the call, so a predicate that
         * dereferences its arguments must guard them itself.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .equals(str1, str2, (a, b) -> a == null ? b == null : a.equalsIgnoreCase(b))
         *     .result();
         * }</pre>
         *
         * @param <T> the type of objects being compared
         * @param left the first object to compare, may be {@code null}
         * @param right the second object to compare, may be {@code null}
         * @param predicate the predicate to check equality; invoked with the arguments as given, so it is
         *        called even when both are {@code null}
         * @return this EquivalenceBuilder instance for method chaining
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         */
        public <T> EquivalenceBuilder equals(final T left, final T right, final BiPredicate<? super T, ? super T> predicate) throws IllegalArgumentException {
            N.checkArgNotNull(predicate, cs.predicate);

            if (result) {
                result = predicate.test(left, right);
            }

            return this;
        }

        /**
         * Compares two boolean values for equality.
         * If the result of this equivalence chain has not already been determined
         * to be {@code false}, this method checks if the two boolean values are equal.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .equals(true, true)
         *     .equals(false, false)
         *     .result();   // returns true
         * }</pre>
         *
         * @param left the first boolean value
         * @param right the second boolean value
         * @return this EquivalenceBuilder instance for method chaining
         */
        public EquivalenceBuilder equals(final boolean left, final boolean right) {
            if (result) {
                result = left == right;
            }

            return this;
        }

        /**
         * Compares two char values for equality.
         * If the result of this equivalence chain has not already been determined
         * to be {@code false}, this method checks if the two char values are equal.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .equals('a', 'a')
         *     .equals('X', 'X')
         *     .result();   // returns true
         * }</pre>
         *
         * @param left the first char value
         * @param right the second char value
         * @return this EquivalenceBuilder instance for method chaining
         */
        public EquivalenceBuilder equals(final char left, final char right) {
            if (result) {
                result = left == right;
            }

            return this;
        }

        /**
         * Compares two byte values for equality.
         * If the result of this equivalence chain has not already been determined
         * to be {@code false}, this method checks if the two byte values are equal.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .equals((byte)10, (byte)10)
         *     .result();   // returns true
         * }</pre>
         *
         * @param left the first byte value
         * @param right the second byte value
         * @return this EquivalenceBuilder instance for method chaining
         */
        public EquivalenceBuilder equals(final byte left, final byte right) {
            if (result) {
                result = left == right;
            }

            return this;
        }

        /**
         * Compares two short values for equality.
         * If the result of this equivalence chain has not already been determined
         * to be {@code false}, this method checks if the two short values are equal.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .equals((short)100, (short)100)
         *     .result();   // returns true
         * }</pre>
         *
         * @param left the first short value
         * @param right the second short value
         * @return this EquivalenceBuilder instance for method chaining
         */
        public EquivalenceBuilder equals(final short left, final short right) {
            if (result) {
                result = left == right;
            }

            return this;
        }

        /**
         * Compares two int values for equality.
         * If the result of this equivalence chain has not already been determined
         * to be {@code false}, this method checks if the two int values are equal.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .equals(42, 42)
         *     .equals(100, 100)
         *     .result();   // returns true
         * }</pre>
         *
         * @param left the first int value
         * @param right the second int value
         * @return this EquivalenceBuilder instance for method chaining
         */
        public EquivalenceBuilder equals(final int left, final int right) {
            if (result) {
                result = left == right;
            }

            return this;
        }

        /**
         * Compares two long values for equality.
         * If the result of this equivalence chain has not already been determined
         * to be {@code false}, this method checks if the two long values are equal.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .equals(1000L, 1000L)
         *     .result();   // returns true
         * }</pre>
         *
         * @param left the first long value
         * @param right the second long value
         * @return this EquivalenceBuilder instance for method chaining
         */
        public EquivalenceBuilder equals(final long left, final long right) {
            if (result) {
                result = left == right;
            }

            return this;
        }

        /**
         * Compares two float values for equality using {@link Float#compare}.
         * If the result of this equivalence chain has not already been determined
         * to be {@code false}, this method checks if the two float values are equal.
         *
         * <p>This method correctly handles special float values including NaN,
         * positive and negative infinity, and distinguishes between 0.0f and -0.0f.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .equals(1.5f, 1.5f)
         *     .equals(Float.NaN, Float.NaN)
         *     .result();   // returns true
         * }</pre>
         *
         * @param left the first float value
         * @param right the second float value
         * @return this EquivalenceBuilder instance for method chaining
         */
        public EquivalenceBuilder equals(final float left, final float right) {
            if (result) {
                result = Float.compare(left, right) == 0;
            }

            return this;
        }

        /**
         * Compares two float values for equality using fuzzy comparison with the given tolerance.
         * This method is useful for comparing floating-point numbers that may have
         * small differences due to rounding errors or precision limitations.
         *
         * <p>Values are considered equal if their absolute difference, computed in {@code float} arithmetic, is less
         * than or equal to the specified tolerance, as defined by {@link Numbers#fuzzyEquals(float, float, float)}. Two cases
         * do not follow from that difference: two {@code NaN}s are equal at any tolerance, and two
         * infinities of the same sign are equal at any tolerance (their difference is {@code NaN}).</p>
         *
         * <p><b>Warning - fuzzy equality is not transitive.</b> With a tolerance of {@code 0.01}, {@code 0}
         * equals {@code 0.009} and {@code 0.009} equals {@code 0.018}, yet {@code 0} does not equal
         * {@code 0.018}. An {@link Object#equals(Object)} built on a chain containing this call therefore
         * violates the equivalence contract. Ordinary exact-value hash codes can also disagree for values
         * treated as equal by this tolerance. Use it for assertions and one-off checks, not for the identity
         * of a value type.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .equals(1.0001f, 1.0002f, 0.001f)
         *     .result();   // returns true
         * }</pre>
         *
         * @param left the first float to compare
         * @param right the second float to compare
         * @param tolerance the maximum difference allowed for the values to be considered equal
         * @return this EquivalenceBuilder instance for method chaining
         * @throws IllegalArgumentException if {@code tolerance} is negative or NaN.
         */
        public EquivalenceBuilder equals(final float left, final float right, final float tolerance) throws IllegalArgumentException {
            // Validate before the short-circuit: otherwise an invalid tolerance would only be reported when
            // no earlier comparison in the chain had already produced false.
            checkTolerance(tolerance);

            if (result) {
                result = Numbers.fuzzyEquals(left, right, tolerance);
            }

            return this;
        }

        /**
         * Compares two double values for equality using {@link Double#compare}.
         * If the result of this equivalence chain has not already been determined
         * to be {@code false}, this method checks if the two double values are equal.
         *
         * <p>This method correctly handles special double values including NaN,
         * positive and negative infinity, and distinguishes between 0.0d and -0.0d.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .equals(1.5, 1.5)
         *     .equals(Double.NaN, Double.NaN)
         *     .result();   // returns true
         * }</pre>
         *
         * @param left the first double value
         * @param right the second double value
         * @return this EquivalenceBuilder instance for method chaining
         */
        public EquivalenceBuilder equals(final double left, final double right) {
            if (result) {
                result = Double.compare(left, right) == 0;
            }

            return this;
        }

        /**
         * Compares two double values for equality using fuzzy comparison with the given tolerance.
         * This method is useful for comparing floating-point numbers that may have
         * small differences due to rounding errors or precision limitations.
         *
         * <p>Values are considered equal if their absolute difference is less than or equal to the
         * specified tolerance, as defined by {@link Numbers#fuzzyEquals(double, double, double)}. Two cases
         * do not follow from that difference: two {@code NaN}s are equal at any tolerance, and two
         * infinities of the same sign are equal at any tolerance (their difference is {@code NaN}).</p>
         *
         * <p><b>Warning - fuzzy equality is not transitive.</b> With a tolerance of {@code 0.01}, {@code 0}
         * equals {@code 0.009} and {@code 0.009} equals {@code 0.018}, yet {@code 0} does not equal
         * {@code 0.018}. An {@link Object#equals(Object)} built on a chain containing this call therefore
         * violates the equivalence contract. Ordinary exact-value hash codes can also disagree for values
         * treated as equal by this tolerance. Use it for assertions and one-off checks, not for the identity
         * of a value type.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .equals(1.00001, 1.00002, 0.0001)
         *     .result();   // returns true
         * }</pre>
         *
         * @param left the first double to compare
         * @param right the second double to compare
         * @param tolerance the maximum difference allowed for the values to be considered equal
         * @return this EquivalenceBuilder instance for method chaining
         * @throws IllegalArgumentException if {@code tolerance} is negative or NaN.
         */
        public EquivalenceBuilder equals(final double left, final double right, final double tolerance) throws IllegalArgumentException {
            // Validate before the short-circuit: otherwise an invalid tolerance would only be reported when
            // no earlier comparison in the chain had already produced false.
            checkTolerance(tolerance);

            if (result) {
                result = Numbers.fuzzyEquals(left, right, tolerance);
            }

            return this;
        }

        /**
         * Returns the result of the equivalence chain.
         *
         * <p>Returns {@code true} if and only if all comparisons in the chain returned {@code true}.
         * If any comparison returned {@code false}, this method returns {@code false}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * boolean areEqual = Builder
         *     .equals(obj1.getField1(), obj2.getField1())
         *     .equals(obj1.getField2(), obj2.getField2())
         *     .result();
         *
         * if (areEqual) {
         *     // All fields are equal
         * }
         * }</pre>
         *
         * @return {@code true} if all values compared are equal, {@code false} otherwise
         */
        public boolean result() {
            return result;
        }

    }

    /**
     * A builder class for computing hash codes using the standard Java hash code algorithm.
     * This class follows the builder pattern to allow multiple values to be
     * incorporated into a single hash code calculation.
     *
     * <p>The hash code is computed using the standard Java convention where the
     * running total is multiplied by 31 before each value's hash code is added
     * ({@code result = result * 31 + hash(value)}). This
     * provides good distribution of hash values for use in hash-based collections.</p>
     *
     * <p><b>The running total starts at 0</b>, not at 1 as {@link java.util.Objects#hash(Object...)} and
     * {@link java.util.Arrays#hashCode(Object[])} do. Two consequences:</p>
     * <ul>
     *   <li>A single-value chain is the identity: {@code Builder.hash(x).result()} equals
     *       {@code N.hashCode(x)}, and for a non-null {@code x} that is {@code x.hashCode()}.</li>
     *   <li>Leading values whose hash is 0 &mdash; a {@code null} reference, the zero of every numeric or
     *       {@code char} primitive ({@code 0}, {@code 0L}, {@code 0.0f}, {@code 0.0}, {@code (byte) 0},
     *       {@code (short) 0}, {@code '\u005Cu0000'}), and <i>any</i> object whose {@code hashCode()} is 0, such as
     *       the empty {@code String}, an empty {@code Set} or an empty {@code Map} &mdash; do not change the result,
     *       so chains of <i>different</i> lengths can collide: {@code Builder.hash(nullRef).hash(x)} equals
     *       {@code Builder.hash(x)}. This is harmless for the intended use &mdash; deriving one class's
     *       {@code hashCode()} from a fixed list of fields &mdash; because at a fixed chain length the seed is only a
     *       constant offset, leaving the distribution identical to a seed of 1. Prefer
     *       {@link java.util.Objects#hash(Object...)} if you need chains of varying length to be distinguished. Note
     *       that {@code false} hashes to 1237, that {@code -0.0f} and {@code -0.0} hash to {@link Integer#MIN_VALUE},
     *       and that an empty {@code List} hashes to 1, so none of those is a zero-hash value.</li>
     * </ul>
     *
     * <p><b>Arrays</b> are hashed by identity, because {@link #hash(Object)} delegates to
     * {@link N#hashCode(Object)}. Use {@link #hash(Object, ToIntFunction)} with, for example,
     * {@code Arrays::hashCode} to hash an array by content.</p>
     *
     * <p><strong>Thread Safety:</strong> This class is not thread-safe and should
     * not be shared between threads.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int hashCode = Builder
     *     .hash(firstName)
     *     .hash(lastName)
     *     .hash(age)
     *     .result();
     * }</pre>
     *
     */
    public static final class HashCodeBuilder {

        /** The result. */
        private int result = 0;

        private HashCodeBuilder() {
            // Use Builder.hash(...) factory methods to obtain an instance
        }

        /**
         * Adds the hash code of the specified object to the running hash code.
         * The object's hash code is computed using {@link N#hashCode(Object)},
         * which handles {@code null} values gracefully (returning 0 for null).
         *
         * <p>The hash code is updated using the formula:
         * {@code result = result * 31 + hashCode(value)}, starting from a running total of 0 &mdash; so the
         * first value in a chain contributes its own hash unchanged. See the class javadoc for what that
         * implies.</p>
         *
         * <p>An array argument is hashed <b>by identity</b>, matching {@link N#hashCode(Object)}. To hash one by
         * content, use {@link #hash(Object, ToIntFunction)} with {@code Arrays::hashCode} (or
         * {@code Arrays::deepHashCode} for a nested array).</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .hash("Hello")
         *     .hash(null)
         *     .hash(42)
         *     .result();
         * }</pre>
         *
         * @param value the object whose hash code should be added, may be {@code null}
         * @return this HashCodeBuilder instance for method chaining
         */
        public HashCodeBuilder hash(final Object value) {
            result = result * 31 + N.hashCode(value);

            return this;
        }

        /**
         * Adds a custom hash code for the specified value using the provided function.
         * This allows for custom hash code calculations beyond the standard
         * Object.hashCode() method.
         *
         * <p>The hash code is updated using the formula:
         * {@code result = result * 31 + function.applyAsInt(value)}</p>
         *
         * <p><b>The function receives {@code value} unchanged, {@code null} included.</b> Unlike
         * {@link #hash(Object)}, no null-handling is applied before the call, so a function that dereferences
         * its argument must guard it itself.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .hash(person, p -> p.getId())
         *     .hash(name, String::length)
         *     .result();
         * }</pre>
         *
         * @param <T> the type of the value
         * @param value the value to hash; handed to {@code function} as given, so it may be {@code null} only if
         *        {@code function} accepts {@code null}
         * @param function the function to compute the hash code.
         * @return this HashCodeBuilder instance for method chaining
         * @throws IllegalArgumentException if {@code function} is {@code null}.
         * @throws NullPointerException if {@code function} dereferences a {@code null} {@code value}; the exception
         *         comes from {@code function}, not from a check performed here, and any other exception {@code function}
         *         throws propagates unchanged
         */
        public <T> HashCodeBuilder hash(final T value, final ToIntFunction<? super T> function) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(function, cs.function);

            result = result * 31 + function.applyAsInt(value);

            return this;
        }

        /**
         * Adds the hash code of a boolean value to the running hash code.
         * {@code true} is mapped to 1231 and {@code false} to 1237, following Java conventions.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .hash(true)
         *     .hash(false)
         *     .result();
         * }</pre>
         *
         * @param value the boolean value to hash
         * @return this HashCodeBuilder instance for method chaining
         */
        public HashCodeBuilder hash(final boolean value) {
            result = result * 31 + (value ? 1231 : 1237);

            return this;
        }

        /**
         * Adds the hash code of a char value to the running hash code.
         * The char value is used directly as its hash code.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .hash('A')
         *     .hash('Z')
         *     .result();
         * }</pre>
         *
         * @param value the char value to hash
         * @return this HashCodeBuilder instance for method chaining
         */
        public HashCodeBuilder hash(final char value) {
            result = result * 31 + N.hashCode(value);

            return this;
        }

        /**
         * Adds the hash code of a byte value to the running hash code.
         * The byte value is used directly as its hash code.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .hash((byte)10)
         *     .hash((byte)20)
         *     .result();
         * }</pre>
         *
         * @param value the byte value to hash
         * @return this HashCodeBuilder instance for method chaining
         */
        public HashCodeBuilder hash(final byte value) {
            result = result * 31 + N.hashCode(value);

            return this;
        }

        /**
         * Adds the hash code of a short value to the running hash code.
         * The short value is used directly as its hash code.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .hash((short)100)
         *     .hash((short)200)
         *     .result();
         * }</pre>
         *
         * @param value the short value to hash
         * @return this HashCodeBuilder instance for method chaining
         */
        public HashCodeBuilder hash(final short value) {
            result = result * 31 + N.hashCode(value);

            return this;
        }

        /**
         * Adds the hash code of an int value to the running hash code.
         * The int value is used directly as its hash code.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .hash(42)
         *     .hash(100)
         *     .result();
         * }</pre>
         *
         * @param value the int value to hash
         * @return this HashCodeBuilder instance for method chaining
         */
        public HashCodeBuilder hash(final int value) {
            result = result * 31 + N.hashCode(value);

            return this;
        }

        /**
         * Adds the hash code of a long value to the running hash code.
         * The hash code is computed as {@code (int)(value ^ (value >>> 32))}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .hash(1000L)
         *     .hash(2000L)
         *     .result();
         * }</pre>
         *
         * @param value the long value to hash
         * @return this HashCodeBuilder instance for method chaining
         */
        public HashCodeBuilder hash(final long value) {
            result = result * 31 + N.hashCode(value);

            return this;
        }

        /**
         * Adds the hash code of a float value to the running hash code.
         * The hash code is computed using {@link Float#floatToIntBits(float)}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .hash(1.5f)
         *     .hash(2.5f)
         *     .result();
         * }</pre>
         *
         * @param value the float value to hash
         * @return this HashCodeBuilder instance for method chaining
         */
        public HashCodeBuilder hash(final float value) {
            result = result * 31 + N.hashCode(value);

            return this;
        }

        /**
         * Adds the hash code of a double value to the running hash code.
         * The hash code is computed by XORing the high and low 32-bit halves of
         * {@link Double#doubleToLongBits(double)}, as in {@link Double#hashCode(double)}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Builder
         *     .hash(1.5)
         *     .hash(2.5)
         *     .result();
         * }</pre>
         *
         * @param value the double value to hash
         * @return this HashCodeBuilder instance for method chaining
         */
        public HashCodeBuilder hash(final double value) {
            result = result * 31 + N.hashCode(value);

            return this;
        }

        /**
         * Returns the computed hash code.
         *
         * <p>The hash code is computed using the standard Java algorithm where
         * the running total is multiplied by 31 before each value's hash code is added.
         * This provides good distribution for use in hash-based collections.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @Override
         * public int hashCode() {
         *     return Builder
         *         .hash(field1)
         *         .hash(field2)
         *         .hash(field3)
         *         .result();
         * }
         * }</pre>
         *
         * @return the computed hash code
         */
        public int result() {
            return result;
        }
    }

}
