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

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.Tuple.Tuple0;
import com.landawn.abacus.util.Tuple.Tuple1;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.Tuple.Tuple4;
import com.landawn.abacus.util.Tuple.Tuple5;
import com.landawn.abacus.util.Tuple.Tuple6;
import com.landawn.abacus.util.Tuple.Tuple7;
import com.landawn.abacus.util.Tuple.Tuple8;
import com.landawn.abacus.util.Tuple.Tuple9;
import com.landawn.abacus.util.u.Optional;

/**
 * A comprehensive utility class for creating and managing structurally immutable, fixed-size tuples that can contain
 * between 0 and 9 elements of potentially different types. This class provides a type-safe alternative
 * to arrays or collections when you need to group a fixed number of heterogeneous values together,
 * particularly useful for returning multiple values from methods without creating dedicated classes.
 *
 * <p>Tuples represent ordered collections of elements where each position has a specific type and meaning.
 * Unlike arrays or lists, tuples have compile-time known sizes and can contain elements of different types
 * at each position. This makes them ideal for scenarios where you need structured data without the
 * overhead of creating custom classes or records.</p>
 *
 * <p><b>Key Features:</b></p>
 * <ul>
 *   <li><b>Type Safety:</b> Each tuple position has a specific generic type, preventing type errors at compile time</li>
 *   <li><b>Structural Immutability:</b> Tuple positions cannot be reassigned; referenced element objects may still be mutable</li>
 *   <li><b>Fixed Size:</b> Compile-time known arity from 0 to 9 elements with specialized implementations</li>
 *   <li><b>Heterogeneous Elements:</b> Each position can contain a different type, unlike homogeneous collections</li>
 *   <li><b>Memory Efficient:</b> Optimized implementations for each arity with minimal overhead</li>
 *   <li><b>Null Safe:</b> Elements can be {@code null}, with proper {@code null} handling throughout the API</li>
 *   <li><b>Functional Programming:</b> Integration with functional programming patterns and lambda expressions</li>
 *   <li><b>Conversion Support:</b> Easy conversion to/from collections, arrays, and other data structures</li>
 * </ul>
 *
 * <p><b>⚠️ IMPORTANT - Immutable Design:</b></p>
 * <ul>
 *   <li>This class implements {@link Immutable}; its tuple positions cannot be reassigned after construction</li>
 *   <li>All tuple elements are final fields set only during construction</li>
 *   <li>Immutability is shallow: referenced element objects are neither copied nor frozen</li>
 *   <li>Thread safety therefore also depends on the thread-safety and usage of the contained elements</li>
 *   <li>No operation reassigns a tuple position; transformations such as {@code reversed()} create new tuples</li>
 * </ul>
 *
 * <p><b>Design Philosophy:</b></p>
 * <ul>
 *   <li><b>Simplicity Over Complexity:</b> Provides simple, straightforward access to tuple elements</li>
 *   <li><b>Type Safety Over Flexibility:</b> Compile-time type checking prevents runtime errors</li>
 *   <li><b>Performance Over Convenience:</b> Optimized implementations for each tuple size</li>
 *   <li><b>Structural Immutability Over Mutability:</b> Prevents reassignment of tuple positions</li>
 *   <li><b>Explicitness Over Magic:</b> Clear, numbered field access rather than reflection-based access</li>
 * </ul>
 *
 * <p><b>Tuple Hierarchy and Specializations:</b></p>
 * <ul>
 *   <li><b>{@link Tuple0}:</b> the empty tuple (unit type). It has no public factory &mdash; a shared
 *       instance is produced by {@link #fromArray(Object[])} / {@link #fromCollection(Collection)} for
 *       empty input &mdash; but the type is public so that a {@code switch} over this
 *       {@code sealed} hierarchy can be exhaustive</li>
 *   <li><b>{@link Tuple1}:</b> Single element tuple, equivalent to a typed container</li>
 *   <li><b>{@link Tuple2}:</b> Two-element tuple, similar to {@link Pair} but with numbered access</li>
 *   <li><b>{@link Tuple3}:</b> Three-element tuple, similar to {@link Triple} but with numbered access</li>
 *   <li><b>{@link Tuple4} - {@link Tuple7}:</b> Standard multi-element tuples for common use cases.
 *       These arities offer only the whole-tuple {@code accept}/{@code map}/{@code filter} inherited
 *       from {@code Tuple}; element-wise overloads exist only for {@link Tuple2} (bi-) and
 *       {@link Tuple3} (tri-)</li>
 *   <li><b>{@link Tuple8} - {@link Tuple9}:</b> Large tuples whose factory methods are deprecated; consider using custom classes</li>
 * </ul>
 *
 * <p><b>Generic Type Parameter:</b></p>
 * <ul>
 *   <li><b>{@code TP}:</b> Self-type parameter representing the concrete tuple type (CRTP pattern)</li>
 *   <li><b>Purpose:</b> Enables type-safe method chaining and inheritance while maintaining specific tuple types</li>
 *   <li><b>Pattern:</b> Each concrete tuple class extends {@code Tuple<ConcreteType>} (e.g., {@code Tuple3<T1,T2,T3> extends Tuple<Tuple3<T1,T2,T3>>})</li>
 * </ul>
 *
 * <p><b>Element Access Pattern:</b></p>
 * <ul>
 *   <li><b>Numbered Fields:</b> Elements accessed via public final fields {@code _1, _2, _3, ...}</li>
 *   <li><b>1-Based Indexing:</b> Field names start from {@code _1} for the first element</li>
 *   <li><b>Direct Access:</b> No getter methods needed, fields are directly accessible</li>
 *   <li><b>Type Safety:</b> Each field has the exact type specified in the generic parameters</li>
 * </ul>
 *
 * <p><b>Common Usage Patterns:</b></p>
 * <pre>{@code
 * // Creating tuples of different sizes
 * Tuple1<String> single = Tuple.of("value");
 * Tuple2<String, Integer> pair = Tuple.of("name", 42);
 * Tuple3<String, Integer, Boolean> triple = Tuple.of("name", 42, true);
 *
 * // Accessing elements directly
 * String name = pair._1;
 * Integer age = pair._2;
 * Boolean active = triple._3;
 *
 * // Using tuples for multiple return values
 * class UserLookup {
 *     Tuple3<String, Integer, Boolean> getUserInfo(long userId) {
 *         return Tuple.of("Alice", 42, true);
 *     }
 * }
 *
 * // Accessing the returned components
 * Tuple3<String, Integer, Boolean> userInfo = new UserLookup().getUserInfo(123L);
 * String userName = userInfo._1;
 * Integer userAge = userInfo._2;
 * Boolean isUserActive = userInfo._3;
 * }</pre>
 *
 * <p><b>Advanced Usage Examples:</b></p>
 * <pre>{@code
 * // Functional programming with tuples
 * List<Tuple2<String, Integer>> nameLengthPairs = List.of("Alice", "Bob").stream()
 *     .map(nameValue -> Tuple.of(nameValue, nameValue.length()))
 *     .collect(Collectors.toList());
 *
 * // Using forEach for processing all elements
 * Tuple3<String, Integer, Double> data = Tuple.of("test", 42, 3.14);
 * data.forEach(System.out::println);   // Prints each element
 *
 * // Converting to collections
 * Tuple3<String, String, String> words = Tuple.of("apple", "banana", "cherry");
 * List<String> wordList = Tuple.toList(words);   // returns ["apple", "banana", "cherry"]
 *
 * // Working with collections and maps
 * Map<String, Integer> map = Map.of("key1", 1, "key2", 2);
 * List<Tuple2<String, Integer>> entries = map.entrySet().stream()
 *     .map(Tuple::from)
 *     .collect(Collectors.toList());
 *
 * // Beta feature: creating from an array (arity is only known at runtime)
 * Object[] array = {"hello", 42, true};
 * Tuple3<String, Integer, Boolean> t3 = (Tuple3<String, Integer, Boolean>) Tuple.fromArray(array);
 * }</pre>
 *
 * <p><b>Nested Tuple Operations (Beta):</b></p>
 * <pre>{@code
 * // Flattening nested tuples
 * Tuple2<String, Integer> inner = Tuple.of("name", 25);
 * Tuple2<Tuple2<String, Integer>, Boolean> nested = Tuple.of(inner, true);
 * Tuple3<String, Integer, Boolean> flattened = Tuple.flatten(nested);
 * // Result: flattened._1 = "name", flattened._2 = 25, flattened._3 = true
 *
 * // Complex nested structures
 * Tuple3<String, Integer, Boolean> base = Tuple.of("data", 100, false);
 * Tuple3<Tuple3<String, Integer, Boolean>, String, Double> complex = Tuple.of(base, "extra", 2.71);
 * Tuple5<String, Integer, Boolean, String, Double> expanded = Tuple.flatten(complex);
 * }</pre>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li><b>Creation Cost:</b> O(1) - Simple object allocation with field assignments</li>
 *   <li><b>Access Time:</b> O(1) - Direct field access without method call overhead</li>
 *   <li><b>Memory Overhead:</b> Minimal - Only standard object header plus final field references</li>
 *   <li><b>Iteration Cost:</b> O(n) where n is the arity; {@code forEach} simply invokes the consumer once per field (no reflection)</li>
 *   <li><b>Comparison Cost:</b> At most n element comparisons for {@code equals()}, with each comparison
 *       taking the time required by the corresponding element's {@code equals()} implementation</li>
 * </ul>
 *
 * <p><b>Equality:</b> Tuple elements are compared with {@link N#equals(Object, Object)} and
 * hashed with {@link N#hashCode(Object)} ({@link java.util.Objects#equals}/{@code hashCode}).
 * Array-valued elements therefore use identity semantics, not content equality. Note that
 * {@code toString()} does not follow suit: it renders an array element by its <em>contents</em>, so
 * two tuples holding distinct but equal-content arrays print identically while comparing unequal.
 * Wrap array elements in a list, or compare them with {@link N#deepEquals(Object, Object)}, when
 * content equality is wanted.</p>
 *
 * <p><b>Thread Safety:</b></p>
 * <ul>
 *   <li><b>Immutable Fields:</b> All element fields are final and set only during construction</li>
 *   <li><b>Safe Publication:</b> Final fields safely publish the element references when the tuple itself is safely obtained</li>
 *   <li><b>Concurrent Access:</b> Safe when the contained elements are immutable or are otherwise accessed safely</li>
 *   <li><b>No Element Synchronization:</b> Tuples do not coordinate concurrent access to mutable contained objects</li>
 * </ul>
 *
 * <p><b>Memory Management:</b></p>
 * <ul>
 *   <li><b>Efficient Allocation:</b> Small object size with minimal memory footprint</li>
 *   <li><b>Reference Retention:</b> A tuple strongly references each element for as long as the tuple remains reachable</li>
 *   <li><b>Reuse:</b> A tuple can be cached or shared when doing so is also safe for its contained elements</li>
 * </ul>
 *
 * <p><b>Comparison with Alternative Approaches:</b></p>
 * <ul>
 *   <li><b>vs. Custom Classes:</b> Tuples avoid boilerplate but sacrifice named fields and domain meaning</li>
 *   <li><b>vs. Arrays:</b> Tuples provide type safety and heterogeneous elements vs. homogeneous arrays</li>
 *   <li><b>vs. Collections:</b> Tuples have fixed size and direct access vs. dynamic collections</li>
 *   <li><b>vs. Records (Java 16+):</b> Records provide named fields but tuples offer positional access patterns</li>
 *   <li><b>vs. Pair/Triple:</b> Tuples use numbered access vs. named fields, supporting larger arities</li>
 * </ul>
 *
 * <p><b>Best Practices:</b></p>
 * <ul>
 *   <li>Use tuples for temporary grouping of 2-7 related values</li>
 *   <li>Prefer custom classes or records for domain objects with meaningful field names</li>
 *   <li>Use {@link Pair} or {@link Triple} when semantic meaning is more important than arity flexibility</li>
 *   <li>Document the meaning of each tuple position when not obvious from context</li>
 *   <li>Consider using records for Java 16+ projects when you need named fields</li>
 *   <li>Use tuple conversion methods ({@code Tuple.toList(...)}) when you need to process elements uniformly</li>
 *   <li>Leverage the type system to prevent mixing up tuple element order</li>
 * </ul>
 *
 * <p><b>Common Anti-Patterns to Avoid:</b></p>
 * <ul>
 *   <li>Using large tuples (8+ elements) instead of proper domain classes</li>
 *   <li>Creating tuples with unclear or undocumented element meanings</li>
 *   <li>Using tuples for long-term data storage instead of proper domain modeling</li>
 *   <li>Mixing up element order when creating or accessing tuple elements</li>
 *   <li>Using tuples when a simple array or collection would be more appropriate</li>
 *   <li>Ignoring type safety by using Object types instead of specific generics</li>
 * </ul>
 *
 * <p><b>Integration with Other Utilities:</b></p>
 * <ul>
 *   <li><b>{@link Pair}:</b> Specialized two-element container with named fields (left/right)</li>
 *   <li><b>{@link Triple}:</b> Specialized three-element container with named fields (left/middle/right)</li>
 *   <li><b>{@link Result}:</b> Can be converted to tuple for success/failure handling</li>
 *   <li><b>{@link Optional}:</b> Individual tuple elements can be wrapped in Optional for {@code null} safety</li>
 *   <li><b>Collections API:</b> Seamless conversion to/from lists and other collections</li>
 * </ul>
 *
 * <p><b>Design Patterns and Use Cases:</b></p>
 * <ul>
 *   <li><b>Multiple Return Values:</b> Returning multiple values from methods without custom classes</li>
 *   <li><b>Functional Programming:</b> Intermediate values in functional transformation pipelines</li>
 *   <li><b>Data Processing:</b> Grouping related values during stream processing operations</li>
 *   <li><b>Configuration Bundles:</b> Grouping related configuration parameters temporarily</li>
 *   <li><b>Coordinate Systems:</b> Representing points, vectors, or geometric data</li>
 *   <li><b>Database Results:</b> Representing query results with multiple columns</li>
 * </ul>
 *
 * <p><b>Arity Considerations:</b></p>
 * <ul>
 *   <li><b>Tuples 0-3:</b> Generally acceptable for most use cases</li>
 *   <li><b>Tuples 4-7:</b> Consider whether a custom class would be more appropriate</li>
 *   <li><b>Tuples 8-9:</b> Factory methods deprecated - strongly consider using custom classes or records</li>
 *   <li><b>Large Tuples:</b> Become difficult to understand and maintain without field names</li>
 * </ul>
 *
 * <p><b>Usage Examples: Data Processing Pipeline</b></p>
 * <pre>{@code
 * List<String> rawData = List.of("alpha,9.5,2", "beta,7.0,0", "gamma,8.5,3");
 * List<Tuple3<String, Double, Integer>> processed = rawData.stream()
 *     .map(row -> {
 *         String[] fields = row.split(",");
 *         return Tuple.of(fields[0], Double.valueOf(fields[1]), Integer.valueOf(fields[2]));
 *     })
 *     .filter(tuple -> tuple._3 > 0)                     // Filter by count
 *     .sorted((t1, t2) -> Double.compare(t2._2, t1._2))  // Sort by score descending
 *     .collect(Collectors.toList());
 *
 * List<String> summaries = processed.stream()
 *     .map(tuple -> tuple._1 + ": " + tuple._2 + " (" + tuple._3 + ")")
 *     .collect(Collectors.toList());
 * }</pre>
 *
 * @param <TP> the self-type of the tuple, enabling type-safe method chaining and inheritance.
 * @see Immutable
 * @see Pair
 * @see Triple
 * @see Result
 * @see Optional
 * @see Collection
 * @see Map.Entry
 * @see List
 * @see com.landawn.abacus.util.u.Nullable
 * @see com.landawn.abacus.util.Holder
 */
@com.landawn.abacus.annotation.Immutable
@SuppressWarnings({ "java:S116", "java:S117" })
public abstract sealed class Tuple<TP> implements Immutable permits Tuple0, Tuple1, Tuple2, Tuple3, Tuple4, Tuple5, Tuple6, Tuple7, Tuple8, Tuple9 {

    Tuple() {
    }

    /**
     * Returns the number of elements in this tuple.
     *
     * <p>The arity represents the fixed size of the tuple, which ranges from 0 to 9.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple3<String, Integer, Boolean> t = Tuple.of("a", 1, true);
     * int size = t.arity();   // returns 3
     * }</pre>
     *
     * @return the arity (size) of this tuple, which is the count of elements it contains.
     */
    public abstract int arity();

    /**
     * Checks if any element in this tuple is {@code null}.
     *
     * <p>This method performs a logical OR operation across all elements,
     * returning {@code true} as soon as any {@code null} element is found.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple3<String, Integer, Boolean> t1 = Tuple.of("a", null, true);
     * boolean hasNull = t1.anyNull();   // returns true
     *
     * Tuple3<String, Integer, Boolean> t2 = Tuple.of("a", 1, true);
     * boolean hasNull2 = t2.anyNull();   // returns false
     * }</pre>
     *
     * @return {@code true} if at least one element in this tuple is {@code null}, {@code false} if all elements are {@code non-null}.
     */
    public abstract boolean anyNull();

    /**
     * Checks if all elements in this tuple are {@code null}.
     *
     * <p>This method performs a logical AND operation across all elements,
     * returning {@code true} only if every element is {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple3<String, Integer, Boolean> t1 = Tuple.of(null, null, null);
     * boolean allNull = t1.allNull();   // returns true
     *
     * Tuple3<String, Integer, Boolean> t2 = Tuple.of("a", null, null);
     * boolean allNull2 = t2.allNull();   // returns false
     * }</pre>
     *
     * @return {@code true} if every element in this tuple is {@code null}, {@code false} if at least one element is {@code non-null}.
     */
    public abstract boolean allNull();

    /**
     * Checks if this tuple contains the specified value.
     *
     * <p>The comparison is performed using object equality (via {@code N.equals()}, which handles {@code null} values).
     * The method checks each element in order and returns {@code true} as soon as a match is found.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple3<String, Integer, Boolean> t = Tuple.of("hello", 42, true);
     * boolean found1 = t.contains(42);       // returns true
     * boolean found2 = t.contains("world");  // returns false
     * boolean found3 = t.contains(null);     // returns false
     * }</pre>
     *
     * @param valueToFind the value to search for in this tuple, may be {@code null}.
     * @return {@code true} if this tuple contains an element equal to the specified value, {@code false} otherwise.
     */
    public abstract boolean contains(final Object valueToFind);

    /**
     * Returns an array containing all elements of this tuple in their positional order.
     *
     * <p>For non-empty tuples, the returned array is a new instance and modifications to the
     * array itself do not affect the tuple. The arity-0 tuple may return a shared zero-length array.
     * In every case the array length equals the arity and element references are copied shallowly.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple3<String, Integer, Boolean> t = Tuple.of("a", 1, true);
     * Object[] array = t.toArray();   // returns ["a", 1, true]
     * }</pre>
     *
     * @return an Object array containing all tuple elements in order; non-empty tuples return a
     *         new array, while the arity-0 tuple returns a shared empty array
     */
    public abstract Object[] toArray();

    /**
     * Returns an array containing all elements of this tuple, using the specified array type.
     *
     * <p>If the provided array is large enough to hold all elements, it is used directly to store
     * the tuple elements at positions {@code 0..arity()-1}; any positions beyond the tuple's
     * elements are left unchanged. Otherwise, a new array of the same runtime type with length
     * equal to the tuple's arity is allocated.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple2<String, String> t = Tuple.of("hello", "world");
     * String[] array = t.toArray(new String[0]);   // returns a new String[2]: ["hello", "world"]
     *
     * // Using pre-sized array
     * String[] existing = new String[5];
     * String[] result = t.toArray(existing);   // Uses existing array, fills indexes 0..1
     * }</pre>
     *
     * @param <A> the component type of the array to contain the tuple elements.
     * @param a the array into which the elements of this tuple are to be stored, if it is big enough;
     *          otherwise, a new array of the same runtime type is allocated for this purpose.
     * @return an array containing all elements of this tuple.
     * @throws NullPointerException if the specified array is {@code null}.
     * @throws ArrayStoreException if the runtime type of the specified array is not a supertype
     *         of the runtime type of every element in this tuple.
     * @see #toArray()
     */
    public abstract <A> A[] toArray(A[] a) throws NullPointerException, ArrayStoreException;

    /**
     * Performs the given action for each element of this tuple in order.
     *
     * <p>Elements are passed to the consumer one by one from first to last position. Because tuple
     * positions may have unrelated types, the consumer must accept {@code Object}. For element-typed
     * processing use {@link Tuple2#accept(Throwables.BiConsumer)} or
     * {@link Tuple3#accept(Throwables.TriConsumer)}, or read the {@code _1}, {@code _2}, ... fields
     * directly.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple3<String, Integer, Boolean> t = Tuple.of("hello", 42, true);
     * t.forEach(System.out::println);   // Prints each element on a new line
     *
     * // Collecting elements
     * List<Object> list = new ArrayList<>();
     * t.forEach(list::add);
     * }</pre>
     *
     * @param <E> the type of exception that the consumer may throw.
     * @param consumer the action to be performed for each element; must accept {@code Object}.
     * @throws IllegalArgumentException if {@code consumer} is {@code null}.
     * @throws E if the consumer throws an exception.
     */
    public abstract <E extends Exception> void forEach(Throwables.Consumer<? super Object, E> consumer) throws IllegalArgumentException, E;

    /**
     * Performs the given action on this tuple as a whole.
     *
     * <p>The entire tuple is passed to the consumer as a single argument, allowing
     * type-safe access to all elements at once.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple2<String, Integer> t = Tuple.of("age", 25);
     * t.accept(tuple -> System.out.println(tuple._1 + ": " + tuple._2));
     * // Prints: "age: 25"
     * }</pre>
     *
     * @param <E> the type of exception that the action may throw.
     * @param action the action to be performed on this tuple.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception.
     */
    @SuppressWarnings("unchecked")
    public <E extends Exception> void accept(final Throwables.Consumer<? super TP, E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        action.accept((TP) this);
    }

    /**
     * Applies the given mapping function to this tuple and returns the result.
     *
     * <p>The entire tuple is passed to the mapper as a single argument, allowing
     * transformation of the tuple into any other type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple2<String, Integer> t = Tuple.of("John", 30);
     * String description = t.map(tuple -> tuple._1 + " is " + tuple._2 + " years old");
     * // Returns: "John is 30 years old"
     *
     * // Mapping to another value
     * String label = t.map(tuple -> tuple._1 + " (" + tuple._2 + ")");
     * }</pre>
     *
     * @param <R> the type of the result of the mapping function.
     * @param <E> the type of exception that the mapper may throw.
     * @param mapper the mapping function to apply to this tuple.
     * @return the result of applying the mapping function to this tuple.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @throws E if the mapper throws an exception.
     */
    @SuppressWarnings("unchecked")
    public <R, E extends Exception> R map(final Throwables.Function<? super TP, ? extends R, E> mapper) throws IllegalArgumentException, E {
        N.checkArgNotNull(mapper, cs.mapper);

        return mapper.apply((TP) this);
    }

    /**
     * Returns an Optional containing this tuple if it matches the given predicate,
     * otherwise returns an empty Optional.
     *
     * <p>This method is useful for conditional processing of tuples in a functional style.</p>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple2<String, Integer> t = Tuple.of("John", 30);
     * Optional<Tuple2<String, Integer>> adult = t.filter(tuple -> tuple._2 >= 18);
     * // Returns Optional containing the tuple
     *
     * Optional<Tuple2<String, Integer>> senior = t.filter(tuple -> tuple._2 >= 65);
     * // Returns empty Optional
     * }</pre>
     *
     * @param <E> the type of exception that the predicate may throw.
     * @param predicate the predicate to test this tuple against.
     * @return an Optional containing this tuple if the predicate returns {@code true}, otherwise an empty Optional.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception.
     */
    @Beta
    @SuppressWarnings("unchecked")
    public <E extends Exception> Optional<TP> filter(final Throwables.Predicate<? super TP, E> predicate) throws IllegalArgumentException, E {
        N.checkArgNotNull(predicate, cs.predicate);

        return predicate.test((TP) this) ? Optional.of((TP) this) : Optional.empty();
    }

    /**
     * Creates a new Tuple1 instance containing the specified element.
     *
     * <p>This is a static factory method that provides a convenient and type-safe way to create
     * a Tuple1 instance. The method allows for type inference, making the code more concise.
     * The element may be {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple1<String> single = Tuple.of("hello");
     * String value = single._1;
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param _1 the first element, may be {@code null}.
     * @return a new Tuple1 instance containing the specified element.
     */
    public static <T1> Tuple1<T1> of(final T1 _1) {
        return new Tuple1<>(_1);
    }

    /**
     * Creates a new Tuple2 instance containing the specified elements in order.
     *
     * <p>This is a static factory method that provides a convenient and type-safe way to create
     * a Tuple2 instance. The method allows for type inference, making the code more concise.
     * All elements may be {@code null}. This is commonly used for returning two values from a method or
     * grouping two related values together.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple2<String, Integer> nameAge = Tuple.of("Alice", 25);
     * System.out.println(nameAge._1 + " is " + nameAge._2);   // prints Alice is 25
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param _1 the first element, may be {@code null}.
     * @param _2 the second element, may be {@code null}.
     * @return a new Tuple2 instance containing the specified elements.
     */
    public static <T1, T2> Tuple2<T1, T2> of(final T1 _1, final T2 _2) {
        return new Tuple2<>(_1, _2);
    }

    /**
     * Creates a new Tuple3 instance containing the specified elements in order.
     *
     * <p>This is a static factory method that provides a convenient and type-safe way to create
     * a Tuple3 instance. The method allows for type inference, making the code more concise.
     * All elements may be {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple3<String, Integer, Boolean> user = Tuple.of("Bob", 30, true);
     * // Represents name, age, and active status
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param <T3> the type of the third element.
     * @param _1 the first element, may be {@code null}.
     * @param _2 the second element, may be {@code null}.
     * @param _3 the third element, may be {@code null}.
     * @return a new Tuple3 instance containing the specified elements.
     */
    public static <T1, T2, T3> Tuple3<T1, T2, T3> of(final T1 _1, final T2 _2, final T3 _3) {
        return new Tuple3<>(_1, _2, _3);
    }

    /**
     * Creates a Tuple4 containing the specified elements in order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple4<String, String, Integer, java.util.Date> record =
     *     Tuple.of("John", "Doe", 35, new java.util.Date());
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param <T3> the type of the third element.
     * @param <T4> the type of the fourth element.
     * @param _1 the first element to be contained in the tuple.
     * @param _2 the second element to be contained in the tuple.
     * @param _3 the third element to be contained in the tuple.
     * @param _4 the fourth element to be contained in the tuple.
     * @return a new Tuple4 containing the specified elements.
     */
    public static <T1, T2, T3, T4> Tuple4<T1, T2, T3, T4> of(final T1 _1, final T2 _2, final T3 _3, final T4 _4) {
        return new Tuple4<>(_1, _2, _3, _4);
    }

    /**
     * Creates a Tuple5 containing the specified elements in order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple5<String, Integer, Boolean, Double, LocalDate> data =
     *     Tuple.of("Product", 100, true, 99.99, LocalDate.now());
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param <T3> the type of the third element.
     * @param <T4> the type of the fourth element.
     * @param <T5> the type of the fifth element.
     * @param _1 the first element to be contained in the tuple.
     * @param _2 the second element to be contained in the tuple.
     * @param _3 the third element to be contained in the tuple.
     * @param _4 the fourth element to be contained in the tuple.
     * @param _5 the fifth element to be contained in the tuple.
     * @return a new Tuple5 containing the specified elements.
     */
    public static <T1, T2, T3, T4, T5> Tuple5<T1, T2, T3, T4, T5> of(final T1 _1, final T2 _2, final T3 _3, final T4 _4, final T5 _5) {
        return new Tuple5<>(_1, _2, _3, _4, _5);
    }

    /**
     * Creates a Tuple6 containing the specified elements in order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple6<String, String, Integer, String, String, String> address =
     *     Tuple.of("John", "Doe", 123, "Main St", "Boston", "MA");
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param <T3> the type of the third element.
     * @param <T4> the type of the fourth element.
     * @param <T5> the type of the fifth element.
     * @param <T6> the type of the sixth element.
     * @param _1 the first element to be contained in the tuple.
     * @param _2 the second element to be contained in the tuple.
     * @param _3 the third element to be contained in the tuple.
     * @param _4 the fourth element to be contained in the tuple.
     * @param _5 the fifth element to be contained in the tuple.
     * @param _6 the sixth element to be contained in the tuple.
     * @return a new Tuple6 containing the specified elements.
     */
    public static <T1, T2, T3, T4, T5, T6> Tuple6<T1, T2, T3, T4, T5, T6> of(final T1 _1, final T2 _2, final T3 _3, final T4 _4, final T5 _5, final T6 _6) {
        return new Tuple6<>(_1, _2, _3, _4, _5, _6);
    }

    /**
     * Creates a Tuple7 containing the specified elements in order.
     *
     * <p>For tuples of this size, consider whether a dedicated class with meaningful
     * field names would provide better code clarity.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple7<String, String, Integer, String, String, String, String> address =
     *     Tuple.of("John", "Doe", 123, "Main St", "Apt 4B", "Boston", "MA");
     * String firstName = address._1;
     * String streetName = address._4;
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param <T3> the type of the third element.
     * @param <T4> the type of the fourth element.
     * @param <T5> the type of the fifth element.
     * @param <T6> the type of the sixth element.
     * @param <T7> the type of the seventh element.
     * @param _1 the first element to be contained in the tuple.
     * @param _2 the second element to be contained in the tuple.
     * @param _3 the third element to be contained in the tuple.
     * @param _4 the fourth element to be contained in the tuple.
     * @param _5 the fifth element to be contained in the tuple.
     * @param _6 the sixth element to be contained in the tuple.
     * @param _7 the seventh element to be contained in the tuple.
     * @return a new Tuple7 containing the specified elements.
     */
    public static <T1, T2, T3, T4, T5, T6, T7> Tuple7<T1, T2, T3, T4, T5, T6, T7> of(final T1 _1, final T2 _2, final T3 _3, final T4 _4, final T5 _5,
            final T6 _6, final T7 _7) {
        return new Tuple7<>(_1, _2, _3, _4, _5, _6, _7);
    }

    /**
     * Creates a Tuple8 containing the specified elements in order.
     *
     * <p><b>Note:</b> This method is deprecated. For tuples with 8 or more elements,
     * it is strongly recommended to use a dedicated class or record with meaningful property names
     * for better code readability and maintainability.</p>
     *
     * <p>Example of preferred approach:</p>
     * <pre>{@code
     * // Instead of Tuple8, consider:
     * record PersonDetails(
     *     String firstName, String lastName, int age,
     *     String email, String phone, String address,
     *     String city, String country
     * ) {}
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param <T3> the type of the third element.
     * @param <T4> the type of the fourth element.
     * @param <T5> the type of the fifth element.
     * @param <T6> the type of the sixth element.
     * @param <T7> the type of the seventh element.
     * @param <T8> the type of the eighth element.
     * @param _1 the first element to be contained in the tuple.
     * @param _2 the second element to be contained in the tuple.
     * @param _3 the third element to be contained in the tuple.
     * @param _4 the fourth element to be contained in the tuple.
     * @param _5 the fifth element to be contained in the tuple.
     * @param _6 the sixth element to be contained in the tuple.
     * @param _7 the seventh element to be contained in the tuple.
     * @param _8 the eighth element to be contained in the tuple.
     * @return a new Tuple8 containing the specified elements.
     * @deprecated you should consider using a dedicated bean or record class, e.g. {@code record MyRecord(T1 propName1, T2 propName2, ...) {}}.
     */
    @Deprecated
    public static <T1, T2, T3, T4, T5, T6, T7, T8> Tuple8<T1, T2, T3, T4, T5, T6, T7, T8> of(final T1 _1, final T2 _2, final T3 _3, final T4 _4, final T5 _5,
            final T6 _6, final T7 _7, final T8 _8) {
        return new Tuple8<>(_1, _2, _3, _4, _5, _6, _7, _8);
    }

    /**
     * Creates a Tuple9 containing the specified elements in order.
     *
     * <p><b>Note:</b> This method is deprecated. For tuples with 9 elements,
     * it is strongly recommended to use a dedicated class or record with meaningful property names
     * for better code readability and maintainability.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Creating a Tuple9 (discouraged for production code):
     * @SuppressWarnings("deprecation")
     * Tuple9<String, String, Integer, String, String, String, String, String, String> contact =
     *     Tuple.of("John", "Doe", 35, "john@example.com", "555-1234",
     *              "123 Main St", "Apt 4B", "Boston", "MA");
     *
     * // Better approach - use a record or class:
     * record ContactInfo(
     *     String firstName, String lastName, int age,
     *     String email, String phone, String street,
     *     String apartment, String city, String state
     * ) {}
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param <T3> the type of the third element.
     * @param <T4> the type of the fourth element.
     * @param <T5> the type of the fifth element.
     * @param <T6> the type of the sixth element.
     * @param <T7> the type of the seventh element.
     * @param <T8> the type of the eighth element.
     * @param <T9> the type of the ninth element.
     * @param _1 the first element to be contained in the tuple.
     * @param _2 the second element to be contained in the tuple.
     * @param _3 the third element to be contained in the tuple.
     * @param _4 the fourth element to be contained in the tuple.
     * @param _5 the fifth element to be contained in the tuple.
     * @param _6 the sixth element to be contained in the tuple.
     * @param _7 the seventh element to be contained in the tuple.
     * @param _8 the eighth element to be contained in the tuple.
     * @param _9 the ninth element to be contained in the tuple.
     * @return a new Tuple9 containing the specified elements.
     * @deprecated you should consider using a dedicated bean or record class, e.g. {@code record MyRecord(T1 propName1, T2 propName2, ...) {}}.
     */
    @Deprecated
    public static <T1, T2, T3, T4, T5, T6, T7, T8, T9> Tuple9<T1, T2, T3, T4, T5, T6, T7, T8, T9> of(final T1 _1, final T2 _2, final T3 _3, final T4 _4,
            final T5 _5, final T6 _6, final T7 _7, final T8 _8, final T9 _9) {
        return new Tuple9<>(_1, _2, _3, _4, _5, _6, _7, _8, _9);
    }

    /**
     * Creates a Tuple2 from a Map.Entry, with the entry's key as the first element
     * and the entry's value as the second element.
     *
     * <p>This is useful for converting Map entries to tuples for further processing.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = Map.of("Alice", 25, "Bob", 30);
     * map.entrySet().stream()
     *     .map(Tuple::from)
     *     .forEach(t -> System.out.println(t._1 + ": " + t._2));
     * }</pre>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * @param <K> the key type of the map entry.
     * @param <V> the value type of the map entry.
     * @param entry the map entry to convert to a tuple, must not be {@code null}.
     * @return a new {@code Tuple2} containing the entry's key as {@code _1} and its value as {@code _2}.
     * @throws IllegalArgumentException if {@code entry} is {@code null}.
     */
    @Beta
    public static <K, V> Tuple2<K, V> from(final Map.Entry<? extends K, ? extends V> entry) throws IllegalArgumentException {
        N.checkArgNotNull(entry, cs.entry);

        return new Tuple2<>(entry.getKey(), entry.getValue());
    }

    /**
     * Creates a tuple from an array of objects.
     *
     * <p>The arity of the returned tuple matches the length of the array, so it is only known at
     * runtime. The declared return type is therefore {@code Tuple<?>}: cast it to the concrete arity
     * you expect, which makes the assumption &mdash; and any {@link ClassCastException} &mdash; visible
     * at the call site.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object[] data = {"hello", 42, true};
     * Tuple3<String, Integer, Boolean> t = (Tuple3<String, Integer, Boolean>) Tuple.fromArray(data);
     *
     * Tuple<?> any = Tuple.fromArray(data);
     * any.arity();                              // returns 3
     * }</pre>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * @param a the array of objects to convert to a tuple, may be {@code null} or empty.
     * @return a tuple containing the array elements in order, or the shared empty tuple (arity 0)
     *         if the array is {@code null} or empty; never {@code null}
     * @throws IllegalArgumentException if the array contains more than 9 elements.
     * @implNote An 8- or 9-element array produces a {@link Tuple8} / {@link Tuple9}. The matching
     *           {@code Tuple.of(...)} factories for those arities are deprecated in favour of a record
     *           or a dedicated class; prefer one of those for 8+ values.
     * @see #fromCollection(Collection)
     */
    @Beta
    public static Tuple<?> fromArray(final Object[] a) throws IllegalArgumentException {
        final int len = a == null ? 0 : a.length;

        if (len == 0) {
            return Tuple0.EMPTY;
        }

        Tuple<?> result = null;

        switch (len) {
            case 1:
                result = new Tuple1<>(a[0]);
                break;

            case 2:
                result = new Tuple2<>(a[0], a[1]);
                break;

            case 3:
                result = new Tuple3<>(a[0], a[1], a[2]);
                break;

            case 4:
                result = new Tuple4<>(a[0], a[1], a[2], a[3]);
                break;

            case 5:
                result = new Tuple5<>(a[0], a[1], a[2], a[3], a[4]);
                break;

            case 6:
                result = new Tuple6<>(a[0], a[1], a[2], a[3], a[4], a[5]);
                break;

            case 7:
                result = new Tuple7<>(a[0], a[1], a[2], a[3], a[4], a[5], a[6]);
                break;

            case 8:
                result = new Tuple8<>(a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7]);
                break;

            case 9:
                result = new Tuple9<>(a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7], a[8]);
                break;

            default:
                throw new IllegalArgumentException("Too many elements (" + a.length + ") to fill in Tuple.");
        }

        return result;
    }

    /**
     * Creates a tuple from a collection of objects.
     *
     * <p>The arity of the returned tuple matches the size of the collection and elements are taken in
     * the order returned by its iterator, so the arity is only known at runtime. The declared return
     * type is therefore {@code Tuple<?>}: cast it to the concrete arity you expect, which makes the
     * assumption &mdash; and any {@link ClassCastException} &mdash; visible at the call site.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Object> list = Arrays.asList("a", 1, true);
     * Tuple3<String, Integer, Boolean> t = (Tuple3<String, Integer, Boolean>) Tuple.fromCollection(list);
     *
     * Tuple<?> any = Tuple.fromCollection(list);
     * any.arity();                                // returns 3
     * }</pre>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * @param c the collection of objects to convert to a tuple, may be {@code null} or empty.
     * @return a tuple containing the collection elements in iteration order, or the shared empty tuple
     *         (arity 0) if the collection is {@code null} or empty; never {@code null}
     * @throws IllegalArgumentException if the collection contains more than 9 elements.
     * @implNote An 8- or 9-element collection produces a {@link Tuple8} / {@link Tuple9}. The matching
     *           {@code Tuple.of(...)} factories for those arities are deprecated in favour of a record
     *           or a dedicated class; prefer one of those for 8+ values.
     * @see #fromArray(Object[])
     */
    @Beta
    public static Tuple<?> fromCollection(final Collection<?> c) throws IllegalArgumentException {
        final int len = c == null ? 0 : c.size();

        if (len == 0) {
            return Tuple0.EMPTY;
        }

        if (len < 0) {
            throw new IllegalArgumentException("Invalid collection size (" + len + ") to fill in Tuple.");
        }

        if (len > 9) {
            throw new IllegalArgumentException("Too many elements (" + len + ") to fill in Tuple.");
        }

        // Guard each step with hasNext() so a concurrent collection that shrinks or grows after size()
        // never throws NoSuchElementException or silently drops trailing elements.
        final Iterator<?> iter = c.iterator();

        if (!iter.hasNext()) {
            return Tuple0.EMPTY;
        }
        final Object e1 = iter.next();
        if (!iter.hasNext()) {
            return new Tuple1<>(e1);
        }
        final Object e2 = iter.next();
        if (!iter.hasNext()) {
            return new Tuple2<>(e1, e2);
        }
        final Object e3 = iter.next();
        if (!iter.hasNext()) {
            return new Tuple3<>(e1, e2, e3);
        }
        final Object e4 = iter.next();
        if (!iter.hasNext()) {
            return new Tuple4<>(e1, e2, e3, e4);
        }
        final Object e5 = iter.next();
        if (!iter.hasNext()) {
            return new Tuple5<>(e1, e2, e3, e4, e5);
        }
        final Object e6 = iter.next();
        if (!iter.hasNext()) {
            return new Tuple6<>(e1, e2, e3, e4, e5, e6);
        }
        final Object e7 = iter.next();
        if (!iter.hasNext()) {
            return new Tuple7<>(e1, e2, e3, e4, e5, e6, e7);
        }
        final Object e8 = iter.next();
        if (!iter.hasNext()) {
            return new Tuple8<>(e1, e2, e3, e4, e5, e6, e7, e8);
        }
        final Object e9 = iter.next();
        if (iter.hasNext()) {
            throw new IllegalArgumentException("Too many elements (> 9) to fill in Tuple.");
        }

        return new Tuple9<>(e1, e2, e3, e4, e5, e6, e7, e8, e9);
    }

    /**
     * Converts a Tuple1 to a List containing its single element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple1<String> t = Tuple.of("hello");
     * List<String> list = Tuple.toList(t);   // returns ["hello"]
     * }</pre>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * @param <T> the type of the element in the tuple.
     * @param tuple the Tuple1 to convert to a list, must not be {@code null}.
     * @return a new mutable {@code List} holding the single element; it is a snapshot, not a view -
     *         changing the list structure does not affect the tuple; element objects remain shared
     * @throws IllegalArgumentException if {@code tuple} is {@code null}.
     */
    @Beta
    public static <T> List<T> toList(final Tuple1<? extends T> tuple) throws IllegalArgumentException {
        N.checkArgNotNull(tuple, cs.tuple);

        final List<T> result = new ArrayList<>(1);
        result.add(tuple._1);
        return result;
    }

    /**
     * Converts a Tuple2 to a List containing its elements in order.
     *
     * <p>All elements must be assignable to the common type T.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple2<String, String> t = Tuple.of("hello", "world");
     * List<String> list = Tuple.toList(t);   // returns ["hello", "world"]
     * }</pre>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * @param <T> the common type of the elements in the tuple.
     * @param tuple the Tuple2 to convert to a list, must not be {@code null}.
     * @return a new mutable {@code List} holding the two elements, in order; it is a snapshot, not a view -
     *         changing the list structure does not affect the tuple; element objects remain shared
     * @throws IllegalArgumentException if {@code tuple} is {@code null}.
     */
    @Beta
    public static <T> List<T> toList(final Tuple2<? extends T, ? extends T> tuple) throws IllegalArgumentException {
        N.checkArgNotNull(tuple, cs.tuple);

        final List<T> result = new ArrayList<>(2);
        result.add(tuple._1);
        result.add(tuple._2);
        return result;
    }

    /**
     * Converts a Tuple3 to a List containing its elements in order.
     *
     * <p>All elements must be assignable to the common type T.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple3<String, String, String> t = Tuple.of("apple", "banana", "cherry");
     * List<String> list = Tuple.toList(t);   // returns ["apple", "banana", "cherry"]
     * }</pre>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * @param <T> the common type of the elements in the tuple.
     * @param tuple the Tuple3 to convert to a list, must not be {@code null}.
     * @return a new mutable {@code List} holding the three elements, in order; it is a snapshot, not a view -
     *         changing the list structure does not affect the tuple; element objects remain shared
     * @throws IllegalArgumentException if {@code tuple} is {@code null}.
     */
    @Beta
    public static <T> List<T> toList(final Tuple3<? extends T, ? extends T, ? extends T> tuple) throws IllegalArgumentException {
        N.checkArgNotNull(tuple, cs.tuple);

        final List<T> result = new ArrayList<>(3);
        result.add(tuple._1);
        result.add(tuple._2);
        result.add(tuple._3);
        return result;
    }

    /**
     * Converts a Tuple4 to a List containing its elements in order.
     *
     * <p>All elements must be assignable to the common type T.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple4<Integer, Integer, Integer, Integer> t = Tuple.of(1, 2, 3, 4);
     * List<Integer> list = Tuple.toList(t);   // returns [1, 2, 3, 4]
     * }</pre>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * @param <T> the common type of the elements in the tuple.
     * @param tuple the Tuple4 to convert to a list, must not be {@code null}.
     * @return a new mutable {@code List} holding the four elements, in order; it is a snapshot, not a view -
     *         changing the list structure does not affect the tuple; element objects remain shared
     * @throws IllegalArgumentException if {@code tuple} is {@code null}.
     */
    @Beta
    public static <T> List<T> toList(final Tuple4<? extends T, ? extends T, ? extends T, ? extends T> tuple) throws IllegalArgumentException {
        N.checkArgNotNull(tuple, cs.tuple);

        final List<T> result = new ArrayList<>(4);
        result.add(tuple._1);
        result.add(tuple._2);
        result.add(tuple._3);
        result.add(tuple._4);
        return result;
    }

    /**
     * Converts a Tuple5 to a List containing its elements in order.
     *
     * <p>All elements must be assignable to the common type T.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple5<String, String, String, String, String> t =
     *     Tuple.of("Mon", "Tue", "Wed", "Thu", "Fri");
     * List<String> list = Tuple.toList(t);   // returns ["Mon", "Tue", "Wed", "Thu", "Fri"]
     * }</pre>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * @param <T> the common type of the elements in the tuple.
     * @param tuple the Tuple5 to convert to a list, must not be {@code null}.
     * @return a new mutable {@code List} holding the five elements, in order; it is a snapshot, not a view -
     *         changing the list structure does not affect the tuple; element objects remain shared
     * @throws IllegalArgumentException if {@code tuple} is {@code null}.
     */
    @Beta
    public static <T> List<T> toList(final Tuple5<? extends T, ? extends T, ? extends T, ? extends T, ? extends T> tuple) throws IllegalArgumentException {
        N.checkArgNotNull(tuple, cs.tuple);

        final List<T> result = new ArrayList<>(5);
        result.add(tuple._1);
        result.add(tuple._2);
        result.add(tuple._3);
        result.add(tuple._4);
        result.add(tuple._5);
        return result;
    }

    /**
     * Converts a Tuple6 to a List containing its elements in order.
     *
     * <p>All elements must be assignable to the common type T.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple6<Double, Double, Double, Double, Double, Double> t =
     *     Tuple.of(1.1, 2.2, 3.3, 4.4, 5.5, 6.6);
     * List<Double> list = Tuple.toList(t);   // returns [1.1, 2.2, 3.3, 4.4, 5.5, 6.6]
     * }</pre>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * @param <T> the common type of the elements in the tuple.
     * @param tuple the Tuple6 to convert to a list, must not be {@code null}.
     * @return a new mutable {@code List} holding the six elements, in order; it is a snapshot, not a view -
     *         changing the list structure does not affect the tuple; element objects remain shared
     * @throws IllegalArgumentException if {@code tuple} is {@code null}.
     */
    @Beta
    public static <T> List<T> toList(final Tuple6<? extends T, ? extends T, ? extends T, ? extends T, ? extends T, ? extends T> tuple)
            throws IllegalArgumentException {
        N.checkArgNotNull(tuple, cs.tuple);

        final List<T> result = new ArrayList<>(6);
        result.add(tuple._1);
        result.add(tuple._2);
        result.add(tuple._3);
        result.add(tuple._4);
        result.add(tuple._5);
        result.add(tuple._6);
        return result;
    }

    /**
     * Converts a Tuple7 to a List containing its elements in order.
     *
     * <p>All elements must be assignable to the common type T.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple7<Integer, Integer, Integer, Integer, Integer, Integer, Integer> t =
     *     Tuple.of(10, 20, 30, 40, 50, 60, 70);
     * List<Integer> list = Tuple.toList(t);   // returns [10, 20, 30, 40, 50, 60, 70]
     * }</pre>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * @param <T> the common type of the elements in the tuple.
     * @param tuple the Tuple7 to convert to a list, must not be {@code null}.
     * @return a new mutable {@code List} holding the seven elements, in order; it is a snapshot, not a view -
     *         changing the list structure does not affect the tuple; element objects remain shared
     * @throws IllegalArgumentException if {@code tuple} is {@code null}.
     */
    @Beta
    public static <T> List<T> toList(final Tuple7<? extends T, ? extends T, ? extends T, ? extends T, ? extends T, ? extends T, ? extends T> tuple)
            throws IllegalArgumentException {
        N.checkArgNotNull(tuple, cs.tuple);

        final List<T> result = new ArrayList<>(7);
        result.add(tuple._1);
        result.add(tuple._2);
        result.add(tuple._3);
        result.add(tuple._4);
        result.add(tuple._5);
        result.add(tuple._6);
        result.add(tuple._7);
        return result;
    }

    /**
     * Converts a Tuple8 to a List containing its elements in order.
     *
     * <p>All elements must be assignable to the common type T.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * @SuppressWarnings("deprecation")
     * Tuple8<String, String, String, String, String, String, String, String> t =
     *     Tuple.of("a", "b", "c", "d", "e", "f", "g", "h");
     * List<String> list = Tuple.toList(t);   // returns ["a", "b", "c", "d", "e", "f", "g", "h"]
     * }</pre>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * @param <T> the common type of the elements in the tuple.
     * @param tuple the Tuple8 to convert to a list, must not be {@code null}.
     * @return a new mutable {@code List} holding the eight elements, in order; it is a snapshot, not a view -
     *         changing the list structure does not affect the tuple; element objects remain shared
     * @throws IllegalArgumentException if {@code tuple} is {@code null}.
     */
    @Beta
    public static <T> List<T> toList(final Tuple8<? extends T, ? extends T, ? extends T, ? extends T, ? extends T, ? extends T, ? extends T, ? extends T> tuple)
            throws IllegalArgumentException {
        N.checkArgNotNull(tuple, cs.tuple);

        final List<T> result = new ArrayList<>(8);
        result.add(tuple._1);
        result.add(tuple._2);
        result.add(tuple._3);
        result.add(tuple._4);
        result.add(tuple._5);
        result.add(tuple._6);
        result.add(tuple._7);
        result.add(tuple._8);
        return result;
    }

    /**
     * Converts a Tuple9 to a List containing its elements in order.
     *
     * <p>All elements must be assignable to the common type T.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * @SuppressWarnings("deprecation")
     * Tuple9<Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer> t =
     *     Tuple.of(1, 2, 3, 4, 5, 6, 7, 8, 9);
     * List<Integer> list = Tuple.toList(t);   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9]
     * }</pre>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * @param <T> the common type of the elements in the tuple.
     * @param tuple the Tuple9 to convert to a list, must not be {@code null}.
     * @return a new mutable {@code List} holding the nine elements, in order; it is a snapshot, not a view -
     *         changing the list structure does not affect the tuple; element objects remain shared
     * @throws IllegalArgumentException if {@code tuple} is {@code null}.
     */
    @Beta
    public static <T> List<T> toList(
            final Tuple9<? extends T, ? extends T, ? extends T, ? extends T, ? extends T, ? extends T, ? extends T, ? extends T, ? extends T> tuple)
            throws IllegalArgumentException {
        N.checkArgNotNull(tuple, cs.tuple);

        final List<T> result = new ArrayList<>(9);
        result.add(tuple._1);
        result.add(tuple._2);
        result.add(tuple._3);
        result.add(tuple._4);
        result.add(tuple._5);
        result.add(tuple._6);
        result.add(tuple._7);
        result.add(tuple._8);
        result.add(tuple._9);
        return result;
    }

    /**
     * Flattens a nested Tuple2 structure into a Tuple3.
     *
     * <p>The input tuple contains a Tuple2 as its first element and a single element as its second element.
     * The result combines all three elements into a single Tuple3.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple2<Tuple2<String, Integer>, Boolean> nested =
     *     Tuple.of(Tuple.of("name", 25), true);
     * Tuple3<String, Integer, Boolean> flat = Tuple.flatten(nested);
     * // Result: ("name", 25, true)
     * }</pre>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * @param <T1> the type of the first element in the nested tuple.
     * @param <T2> the type of the second element in the nested tuple.
     * @param <T3> the type of the third element (second element of the outer tuple).
     * @param tuple the nested tuple structure to flatten, must not be {@code null}.
     * @return a new {@code Tuple3} containing {@code tuple._1._1}, {@code tuple._1._2}, and {@code tuple._2} in order.
     * @throws IllegalArgumentException if {@code tuple} is {@code null}.
     * @throws NullPointerException if the first element ({@code tuple._1}) is {@code null}.
     */
    @Beta
    public static <T1, T2, T3> Tuple3<T1, T2, T3> flatten(final Tuple2<? extends Tuple2<? extends T1, ? extends T2>, ? extends T3> tuple)
            throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(tuple, cs.tuple);

        return new Tuple3<>(tuple._1._1, tuple._1._2, tuple._2);
    }

    /**
     * Flattens a nested Tuple3 structure into a Tuple5.
     *
     * <p>The input tuple contains a Tuple3 as its first element and two additional elements.
     * The result combines all five elements into a single Tuple5.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple3<Tuple3<String, Integer, Double>, Boolean, java.util.Date> nested =
     *     Tuple.of(Tuple.of("data", 100, 3.14), true, new java.util.Date());
     * Tuple5<String, Integer, Double, Boolean, java.util.Date> flat = Tuple.flatten(nested);
     * // Result: ("data", 100, 3.14, true, java.util.Date)
     * }</pre>
     *
     * <p><b>Note:</b> This method is marked as {@link Beta} and may be subject to change.</p>
     *
     * @param <T1> the type of the first element in the nested tuple.
     * @param <T2> the type of the second element in the nested tuple.
     * @param <T3> the type of the third element in the nested tuple.
     * @param <T4> the type of the fourth element (second element of the outer tuple).
     * @param <T5> the type of the fifth element (third element of the outer tuple).
     * @param tuple the nested tuple structure to flatten, must not be {@code null}.
     * @return a new {@code Tuple5} containing {@code tuple._1._1}, {@code tuple._1._2}, {@code tuple._1._3}, {@code tuple._2}, and {@code tuple._3} in order.
     * @throws IllegalArgumentException if {@code tuple} is {@code null}.
     * @throws NullPointerException if the first element ({@code tuple._1}) is {@code null}.
     */
    @Beta
    public static <T1, T2, T3, T4, T5> Tuple5<T1, T2, T3, T4, T5> flatten(
            final Tuple3<? extends Tuple3<? extends T1, ? extends T2, ? extends T3>, ? extends T4, ? extends T5> tuple)
            throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(tuple, cs.tuple);

        return new Tuple5<>(tuple._1._1, tuple._1._2, tuple._1._3, tuple._2, tuple._3);
    }

    /**
     * Represents an empty tuple with no elements &mdash; the arity-0 member of the {@link Tuple}
     * hierarchy.
     *
     * <p>Instances are not created directly; a shared singleton is returned by
     * {@link Tuple#fromArray(Object[])} and {@link Tuple#fromCollection(Collection)} when the input is
     * {@code null} or empty. The type is nevertheless {@code public} so that it can be <i>named</i>:
     * {@code Tuple} is a {@code sealed} hierarchy, and a {@code switch} over a {@code Tuple<?>} can
     * only be exhaustive - and so omit a {@code default} branch - if every permitted subclass is
     * accessible to the caller.</p>
     *
     * <pre>{@code
     * class TupleArity {
     *     static int arityOf(Tuple<?> t) {
     *         return switch (t) {                 // exhaustive: no default branch needed
     *             case Tuple.Tuple0 unused -> 0;  // reachable: Tuple.fromArray(new Object[0])
     *             case Tuple.Tuple1<?> unused -> 1;
     *             case Tuple.Tuple2<?, ?> unused -> 2;
     *             case Tuple.Tuple3<?, ?, ?> unused -> 3;
     *             case Tuple.Tuple4<?, ?, ?, ?> unused -> 4;
     *             case Tuple.Tuple5<?, ?, ?, ?, ?> unused -> 5;
     *             case Tuple.Tuple6<?, ?, ?, ?, ?, ?> unused -> 6;
     *             case Tuple.Tuple7<?, ?, ?, ?, ?, ?, ?> unused -> 7;
     *             case Tuple.Tuple8<?, ?, ?, ?, ?, ?, ?, ?> unused -> 8;
     *             case Tuple.Tuple9<?, ?, ?, ?, ?, ?, ?, ?, ?> unused -> 9;
     *         };
     *     }
     * }
     * }</pre>
     *
     * <p><b>Note:</b> This class is marked as {@link Beta}.</p>
     */
    @Beta
    public static final class Tuple0 extends Tuple<Tuple0> {

        private static final Tuple0 EMPTY = new Tuple0();

        /**
         * Default constructor for serialization frameworks.
         * Creates an empty tuple.
         */
        Tuple0() {
        }

        /**
         * Returns the arity (number of elements) of this tuple.
         *
         * <p>For Tuple0, this always returns 0 as it contains no elements.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple<?> empty = Tuple.fromArray(new Object[0]);
         * int arity = empty.arity();   // returns 0
         * }</pre>
         *
         * @return 0, as this is an empty tuple.
         */
        @Override
        public int arity() {
            return 0;
        }

        /**
         * Checks if any element in this tuple is {@code null}.
         *
         * <p>For Tuple0, this always returns {@code false} since there are no elements to be {@code null}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple<?> empty = Tuple.fromArray(new Object[0]);
         * boolean hasNull = empty.anyNull();   // returns false
         * }</pre>
         *
         * @return {@code false}, as an empty tuple has no {@code null} elements.
         */
        @Override
        public boolean anyNull() {
            return false;
        }

        /**
         * Checks if all elements in this tuple are {@code null}.
         *
         * <p>For Tuple0, this always returns {@code true} by vacuous truth: an empty tuple
         * has no {@code non-null} elements, so the condition holds trivially.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple<?> empty = Tuple.fromArray(new Object[0]);
         * boolean allNull = empty.allNull();   // returns true
         * }</pre>
         *
         * @return {@code true}, since there are no elements that could be {@code non-null}.
         */
        @Override
        public boolean allNull() {
            return true;
        }

        /**
         * Checks if this tuple contains the specified value.
         *
         * <p>For Tuple0, this always returns {@code false} since there are no elements to contain.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple<?> empty = Tuple.fromArray(new Object[0]);
         * boolean found = empty.contains("hello");   // returns false
         * }</pre>
         *
         * @param valueToFind the value to search for.
         * @return {@code false}, as an empty tuple contains no elements.
         */
        @Override
        public boolean contains(final Object valueToFind) {
            return false;
        }

        /**
         * Returns an empty array.
         *
         * <p>For Tuple0, this always returns an empty Object array.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple<?> empty = Tuple.fromArray(new Object[0]);
         * Object[] array = empty.toArray();   // returns an empty Object[]
         * }</pre>
         *
         * @return an empty Object array.
         */
        @Override
        public Object[] toArray() {
            return N.EMPTY_OBJECT_ARRAY;
        }

        /**
         * Returns the specified array unchanged.
         *
         * <p>{@code Tuple0} has no elements to store, so &mdash; consistent with the
         * {@link Tuple#toArray(Object[])} contract, under which positions beyond a tuple's elements are
         * left unchanged &mdash; every position of {@code a} is left untouched and the same array
         * instance is returned; a new array is never created.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple<?> empty = Tuple.fromArray(new Object[0]);
         * String[] arr = empty.toArray(new String[5]);   // returns the same array, all elements untouched
         * }</pre>
         *
         * @param <A> the component type of the array.
         * @param a the array to return unchanged.
         * @return the same array {@code a}, unchanged.
         * @throws NullPointerException if the specified array is {@code null}.
         */
        @Override
        public <A> A[] toArray(final A[] a) throws NullPointerException {
            // Tuple0 has no elements to store; per Tuple#toArray(A[]) the supplied array is returned
            // unchanged. requireNonNull preserves the NullPointerException-on-null contract shared with Tuple1..Tuple9.
            return N.requireNonNull(a);
        }

        /**
         * Performs the given action for each element of this tuple.
         *
         * <p>For Tuple0, this method performs no action (the {@code consumer} is never invoked)
         * since there are no elements to iterate over.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple<?> empty = Tuple.fromArray(new Object[0]);
         * empty.forEach(System.out::println);   // Does nothing (no elements)
         * }</pre>
         *
         * @param <E> the type of exception that the consumer may throw.
         * @param consumer the action to be performed for each element.
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         * @throws E if the consumer throws an exception.
         */
        @Override
        public <E extends Exception> void forEach(final Throwables.Consumer<? super Object, E> consumer) throws IllegalArgumentException, E {
            N.checkArgNotNull(consumer, cs.consumer);

            // do nothing.
        }

        /**
         * Returns the hash code for an empty tuple.
         *
         * @return {@code 1}, the initial hash value used by the other tuple arities before incorporating elements.
         */
        @Override
        public int hashCode() {
            return 1;
        }

        /**
         * Compares this empty tuple with another object for value equality.
         * All {@code Tuple0} instances are equal because they contain no elements that could differ.
         *
         * @param obj the object to compare with.
         * @return {@code true} if {@code obj} is also a {@code Tuple0}; otherwise {@code false}.
         */
        @Override
        public boolean equals(final Object obj) {
            return obj instanceof Tuple0;
        }

        /**
         * Returns a string representation of this tuple.
         *
         * <p>For Tuple0, this always returns "()" representing an empty tuple.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple<?> empty = Tuple.fromArray(new Object[0]);
         * String str = empty.toString();   // returns "()"
         * }</pre>
         *
         * @return "()".
         */
        @Override
        public String toString() {
            return "()";
        }
    }

    /**
     * Represents a tuple with exactly one element.
     *
     * <p>This class provides a type-safe container for a single value and can be useful for:</p>
     * <ul>
     *   <li>Wrapping a single value to pass through generic APIs expecting tuples</li>
     *   <li>Maintaining consistency when working with methods that return different tuple sizes</li>
     *   <li>Representing optional single values in a tuple context</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple1<String> message = Tuple.of("Hello");
     * String value = message._1;
     *
     * // Converting to array
     * Object[] array = message.toArray();   // returns ["Hello"]
     * }</pre>
     *
     * <p><b>No element-wise {@code accept}/{@code map}/{@code filter}:</b> unlike {@link Tuple2} and
     * {@link Tuple3}, {@code Tuple1} cannot offer single-element overloads. An
     * {@code accept(Consumer<? super T1>)} would erase to the same signature as the inherited
     * {@link Tuple#accept(Throwables.Consumer)}, whose parameter is
     * {@code Consumer<? super Tuple1<T1>>}. Use the inherited whole-tuple methods, or read
     * {@link #_1} directly.</p>
     *
     * @param <T1> the type of the single element in this tuple.
     */
    public static final class Tuple1<T1> extends Tuple<Tuple1<T1>> {

        /** The first and only element of this tuple. May be {@code null}. */
        public final T1 _1;

        /**
         * Default constructor for serialization frameworks.
         * Creates a Tuple1 with a {@code null} element.
         */
        // For Kryo
        Tuple1() {
            this(null);
        }

        Tuple1(final T1 _1) {
            this._1 = _1;
        }

        /**
         * Returns the arity (number of elements) of this tuple.
         *
         * <p>For Tuple1, this always returns 1 as it contains exactly one element.</p>
         *
         * @return 1, the number of elements in this tuple.
         */
        @Override
        public int arity() {
            return 1;
        }

        /**
         * Checks if any element in this tuple is {@code null}.
         *
         * <p>For Tuple1, this returns {@code true} if and only if the single element is {@code null}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple1<String> t1 = Tuple.of("hello");
         * boolean hasNull1 = t1.anyNull();   // returns false
         *
         * Tuple1<String> t2 = Tuple.of((String) null);
         * boolean hasNull2 = t2.anyNull();   // returns true
         * }</pre>
         *
         * @return {@code true} if the element is {@code null}, {@code false} otherwise.
         */
        @Override
        public boolean anyNull() {
            return _1 == null;
        }

        /**
         * Checks if all elements in this tuple are {@code null}.
         *
         * <p>For Tuple1, this returns {@code true} if and only if the single element is {@code null}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple1<String> t1 = Tuple.of("hello");
         * boolean allNull1 = t1.allNull();   // returns false
         *
         * Tuple1<String> t2 = Tuple.of((String) null);
         * boolean allNull2 = t2.allNull();   // returns true
         * }</pre>
         *
         * @return {@code true} if the element is {@code null}, {@code false} otherwise.
         */
        @Override
        public boolean allNull() {
            return _1 == null;
        }

        /**
         * Checks if this tuple contains the specified value.
         *
         * <p>Since this tuple has only one element, this method returns true
         * if and only if the element equals the specified value (including {@code null} equality).</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple1<String> t = Tuple.of("hello");
         * boolean found1 = t.contains("hello");  // returns true
         * boolean found2 = t.contains("world");  // returns false
         * boolean found3 = t.contains(null);     // returns false
         * }</pre>
         *
         * @param valueToFind the value to search for.
         * @return {@code true} if the element equals the specified value.
         */
        @Override
        public boolean contains(final Object valueToFind) {
            return N.equals(_1, valueToFind);
        }

        /**
         * Returns an array containing the single element of this tuple.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple1<String> t = Tuple.of("hello");
         * Object[] array = t.toArray();   // returns ["hello"]
         * }</pre>
         *
         * @return a new Object array of length 1 containing the element.
         */
        @Override
        public Object[] toArray() {
            return new Object[] { _1 };
        }

        /**
         * Returns an array containing this tuple's element, using the specified array type.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple1<String> t = Tuple.of("hello");
         * String[] array = t.toArray(new String[0]);   // returns ["hello"]
         * }</pre>
         *
         * @param <A> the component type of the array.
         * @param a the array into which the element is to be stored, if it is big enough;
         *          otherwise a new array of the same runtime type is allocated.
         * @return an array containing the single tuple element.
         * @throws NullPointerException if the specified array is {@code null}.
         * @throws ArrayStoreException if the runtime type of the specified array is not a supertype
         *         of the runtime type of the element in this tuple.
         */
        @Override
        public <A> A[] toArray(A[] a) throws NullPointerException, ArrayStoreException {
            if (a.length < 1) {
                a = N.newArray(a.getClass().getComponentType(), 1);
            }

            final Object[] result = a;
            result[0] = _1;

            return a;
        }

        /**
         * Performs the given action on the single element of this tuple.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple1<String> t = Tuple.of("hello");
         * t.forEach(System.out::println);   // Prints "hello"
         * }</pre>
         *
         * @param <E> the type of exception that the consumer may throw.
         * @param consumer the action to be performed on the element.
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         * @throws E if the consumer throws an exception.
         */
        @Override
        public <E extends Exception> void forEach(final Throwables.Consumer<? super Object, E> consumer) throws IllegalArgumentException, E {
            N.checkArgNotNull(consumer, cs.consumer);

            consumer.accept(_1);
        }

        /**
         * Returns a hash code value for this tuple.
         *
         * <p>The hash code is computed based on the element value. Equal elements produce
         * equal hash codes. Tuple1 is suitable for use as a Map key or Set element while
         * the equality and hash-code state of its element remains unchanged.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple1<String> t1 = Tuple.of("hello");
         * Tuple1<String> t2 = Tuple.of("hello");
         * assert t1.hashCode() == t2.hashCode();   // same element = same hash code
         * }</pre>
         *
         * @return a hash code value for this tuple.
         */
        @Override
        public int hashCode() {
            final int prime = 31;
            final int result = 1;
            return prime * result + N.hashCode(_1);
        }

        /**
         * Checks if this tuple is equal to the specified object.
         *
         * <p>Two Tuple1 instances are equal if they contain equal elements.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple1<String> t1 = Tuple.of("hello");
         * Tuple1<String> t2 = Tuple.of("hello");
         * Tuple1<String> t3 = Tuple.of("world");
         * assert t1.equals(t2);     // returns true - same element
         * assert !t1.equals(t3);    // returns false - different element
         * assert !t1.equals(null);  // returns false
         * }</pre>
         *
         * @param obj the object to compare with.
         * @return {@code true} if the specified object is a Tuple1 with an equal element.
         */
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof Tuple1<?> other) {
                return N.equals(_1, other._1);
            }

            return false;
        }

        /**
         * Returns a string representation of this tuple.
         *
         * <p>The format is: ({@code _1})</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple1<String> t = Tuple.of("hello");
         * String str = t.toString();   // returns "(hello)"
         * }</pre>
         *
         * @return a string representation of this tuple.
         */
        @Override
        public String toString() {
            return "(" + N.toString(_1) + ")";
        }
    }

    /**
     * Represents a tuple with exactly two elements.
     *
     * <p>This is one of the most commonly used tuple types, often representing:</p>
     * <ul>
     *   <li>Key-value pairs</li>
     *   <li>Coordinates (x, y)</li>
     *   <li>Range boundaries (min, max)</li>
     *   <li>Two related values that don't warrant a dedicated class</li>
     * </ul>
     *
     * <p>Tuple2 provides additional utility methods for working with pairs of values,
     * including conversion to {@link Pair} and {@link java.util.Map.Entry}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Creating a key-value pair
     * Tuple2<String, Integer> score = Tuple.of("Alice", 95);
     *
     * // Using with bi-consumer
     * score.accept((name, points) ->
     *     System.out.println(name + " scored " + points));
     *
     * // Converting to Map.Entry
     * Map.Entry<String, Integer> entry = score.toImmutableEntry();
     *
     * // Reversing elements
     * Tuple2<Integer, String> reversed = score.reversed();   // returns (95, "Alice")
     * }</pre>
     *
     * <h2>{@code Tuple2} vs {@link Pair}</h2>
     *
     * <p>{@code Tuple2} and {@code Pair} both hold two heterogeneous values, but make
     * opposite trade-offs on mutability and API style. Prefer {@code Tuple2} as the default
     * two-value container; reach for {@link Pair} when you need mutation or {@link java.util.Map.Entry}
     * interop.</p>
     *
     * <table>
     *   <caption>Tuple2 vs Pair</caption>
     *   <thead>
     *     <tr>
     *       <th>Aspect</th>
     *       <th>{@code Tuple2<T1, T2>}</th>
     *       <th>{@code Pair<L, R>}</th>
     *     </tr>
     *   </thead>
     *   <tbody>
     *     <tr>
     *       <td>Mutability</td>
     *       <td><b>Structurally immutable</b> — {@link #_1} and {@link #_2} are {@code public final}; referenced objects may still be mutable</td>
     *       <td><b>Mutable</b> — implements {@link Mutable}; supports {@code setLeft} / {@code setRight}</td>
     *     </tr>
     *     <tr>
     *       <td>Field access</td>
     *       <td>Direct field access: {@code t._1}, {@code t._2}</td>
     *       <td>Named getters/setters: {@code left()}, {@code right()}, {@code getKey()}, {@code getValue()}</td>
     *     </tr>
     *     <tr>
     *       <td>Map.Entry interop</td>
     *       <td>No — convert via {@link #toImmutableEntry()} or {@link #toPair()}</td>
     *       <td><b>Yes</b> — implements {@link java.util.Map.Entry} directly</td>
     *     </tr>
     *     <tr>
     *       <td>Functional/tuple API</td>
     *       <td>Rich: {@link #accept accept(BiConsumer)}, {@link #map map(BiFunction)},
     *           {@link #filter filter(BiPredicate)}, {@link #reversed()},
     *           {@link #toArray()}, {@code Tuple.toList(t)}, plus the shared {@link Tuple} hierarchy</td>
     *       <td>Minimal: {@code map}, {@code filter}, {@code accept}, {@code forEach} (overloads accept either the two elements or the pair as a whole)</td>
     *     </tr>
     *     <tr>
     *       <td>Hash/equals stability</td>
     *       <td>Stable only while the equality/hash state of both referenced elements remains unchanged</td>
     *       <td>Hash code changes when fields or referenced element state is mutated — unsafe as a hash-table key while mutating</td>
     *     </tr>
     *     <tr>
     *       <td>Use when</td>
     *       <td>You want immutable, value-style semantics, a richer functional API, or a tuple that
     *           composes with {@link Tuple3}, {@link Tuple4}, etc.</td>
     *       <td>You need to mutate elements after construction, or you need a {@link java.util.Map.Entry}</td>
     *     </tr>
     *   </tbody>
     * </table>
     *
     * <p>Conversion: use {@link #toPair()} for a fresh mutable {@code Pair}, or
     * {@link Pair#toTuple()} to convert a {@code Pair} back into an immutable {@code Tuple2}.</p>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @see Pair
     */
    public static final class Tuple2<T1, T2> extends Tuple<Tuple2<T1, T2>> {

        /** The first element of this tuple. May be {@code null}. */
        public final T1 _1;

        /** The second element of this tuple. May be {@code null}. */
        public final T2 _2;

        /**
         * Default constructor for serialization frameworks.
         * Creates a Tuple2 with all {@code null} elements.
         */
        // For Kryo
        Tuple2() {
            this(null, null);
        }

        Tuple2(final T1 _1, final T2 _2) {
            this._1 = _1;
            this._2 = _2;
        }

        /**
         * Returns the arity (number of elements) of this tuple.
         *
         * <p>For Tuple2, this always returns 2 as it contains exactly two elements.</p>
         *
         * @return 2, the number of elements in this tuple.
         */
        @Override
        public int arity() {
            return 2;
        }

        /**
         * Checks if any element in this tuple is {@code null}.
         *
         * <p>For Tuple2, this returns {@code true} if either element is {@code null}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<String, Integer> t1 = Tuple.of("Alice", null);
         * boolean hasNull1 = t1.anyNull();   // returns true
         *
         * Tuple2<String, Integer> t2 = Tuple.of("Bob", 30);
         * boolean hasNull2 = t2.anyNull();   // returns false
         * }</pre>
         *
         * @return {@code true} if at least one element is {@code null}, {@code false} otherwise.
         */
        @Override
        public boolean anyNull() {
            return _1 == null || _2 == null;
        }

        /**
         * Checks if all elements in this tuple are {@code null}.
         *
         * <p>For Tuple2, this returns {@code true} if both elements are {@code null}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<String, Integer> t1 = Tuple.of((String) null, (Integer) null);
         * boolean allNull1 = t1.allNull();   // returns true
         *
         * Tuple2<String, Integer> t2 = Tuple.of("Alice", null);
         * boolean allNull2 = t2.allNull();   // returns false
         * }</pre>
         *
         * @return {@code true} if both elements are {@code null}, {@code false} otherwise.
         */
        @Override
        public boolean allNull() {
            return _1 == null && _2 == null;
        }

        /**
         * Checks if this tuple contains the specified value.
         *
         * <p>Returns {@code true} if either element equals the specified value.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<String, Integer> t = Tuple.of("Alice", 25);
         * boolean found1 = t.contains("Alice");  // returns true
         * boolean found2 = t.contains(25);       // returns true
         * boolean found3 = t.contains("Bob");    // returns false
         * }</pre>
         *
         * @param valueToFind the value to search for.
         * @return {@code true} if either element equals the specified value.
         */
        @Override
        public boolean contains(final Object valueToFind) {
            return N.equals(_1, valueToFind) || N.equals(_2, valueToFind);
        }

        /**
         * Returns an array containing the two elements of this tuple in order.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<String, Integer> t = Tuple.of("Alice", 25);
         * Object[] array = t.toArray();   // returns ["Alice", 25]
         * }</pre>
         *
         * @return a new Object array of length 2 containing the elements.
         */
        @Override
        public Object[] toArray() {
            return new Object[] { _1, _2 };
        }

        /**
         * Returns an array containing this tuple's elements, using the specified array type.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<String, String> t = Tuple.of("hello", "world");
         * String[] array = t.toArray(new String[0]);   // returns ["hello", "world"]
         * }</pre>
         *
         * @param <A> the component type of the array.
         * @param a the array into which the elements are to be stored, if it is big enough;
         *          otherwise a new array of the same runtime type is allocated.
         * @return an array containing the two tuple elements in order.
         * @throws NullPointerException if the specified array is {@code null}.
         * @throws ArrayStoreException if the runtime type of the specified array is not a supertype
         *         of the runtime type of every element in this tuple.
         */
        @Override
        public <A> A[] toArray(A[] a) throws NullPointerException, ArrayStoreException {
            if (a.length < 2) {
                a = N.newArray(a.getClass().getComponentType(), 2);
            }

            final Object[] result = a;
            result[0] = _1;
            result[1] = _2;

            return a;
        }

        /**
         * Converts this Tuple2 to a Pair with the same elements.
         *
         * <p>The first element becomes the left value and the second element
         * becomes the right value of the Pair.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<String, Integer> tuple = Tuple.of("key", 100);
         * Pair<String, Integer> pair = tuple.toPair();
         * // pair.left() returns "key", pair.right() returns 100
         * }</pre>
         *
         * @return a new {@code Pair} containing the same elements as this tuple.
         * @see #toImmutableEntry()
         * @see Pair
         */
        public Pair<T1, T2> toPair() {
            return Pair.of(_1, _2);
        }

        /**
         * Converts this Tuple2 to an ImmutableEntry (Map.Entry) with the same elements.
         *
         * <p>The first element becomes the key and the second element becomes the value
         * of the entry. This is useful for creating map entries or when working with
         * APIs that expect Map.Entry objects.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<String, Integer> tuple = Tuple.of("age", 25);
         * Map.Entry<String, Integer> entry = tuple.toImmutableEntry();
         * Map<String, Integer> map = new HashMap<>();
         * map.put(entry.getKey(), entry.getValue());
         * }</pre>
         *
         * @return a new {@code ImmutableEntry} containing the first element as the key and the second element as the value.
         * @see #toPair()
         * @see ImmutableEntry
         */
        public ImmutableEntry<T1, T2> toImmutableEntry() {
            return ImmutableEntry.of(_1, _2);
        }

        /**
         * Creates a new Tuple2 with the elements in reversed order.
         *
         * <p>This is useful when you need to swap the positions of elements,
         * such as converting from (key, value) to (value, key).</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<String, Integer> original = Tuple.of("name", 42);
         * Tuple2<Integer, String> reversed = original.reversed();   // returns (42, "name")
         * }</pre>
         *
         * @return a new Tuple2 with elements in reversed order.
         */
        public Tuple2<T2, T1> reversed() {
            return of(_2, _1); //NOSONAR
        }

        /**
         * Performs the given action for each element of this tuple.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<String, Integer> t = Tuple.of("Alice", 25);
         * t.forEach(System.out::println);   // Prints "Alice" then "25"
         * }</pre>
         *
         * @param <E> the type of exception that the consumer may throw.
         * @param consumer the action to be performed for each element.
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         * @throws E if the consumer throws an exception.
         */
        @Override
        public <E extends Exception> void forEach(final Throwables.Consumer<? super Object, E> consumer) throws IllegalArgumentException, E {
            N.checkArgNotNull(consumer, cs.consumer);

            consumer.accept(_1);
            consumer.accept(_2);
        }

        /**
         * Performs the given bi-consumer action on the two elements of this tuple.
         *
         * <p>This method provides a more natural way to work with the two elements
         * as separate parameters rather than accessing them through fields.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<String, Integer> nameAge = Tuple.of("Alice", 30);
         * nameAge.accept((name, age) ->
         *     System.out.println(name + " is " + age + " years old"));
         * }</pre>
         *
         * <p><b>Method references:</b> a lambda always resolves cleanly here because its arity is
         * written out; a <em>method reference</em> may not. One whose target has both a one-argument
         * and a multi-argument form fits this overload and {@link Tuple#accept(Throwables.Consumer)} equally, so the call is
         * ambiguous and does not compile. Disambiguate with a cast, e.g.
         * {@code (Throwables.BiConsumer<T1, T2, RuntimeException>) Foo::bar}.</p>
         *
         * @param <E> the type of exception that the action may throw.
         * @param action the bi-consumer action to be performed on the tuple elements.
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if the action throws an exception.
         */
        public <E extends Exception> void accept(final Throwables.BiConsumer<? super T1, ? super T2, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            action.accept(_1, _2);
        }

        /**
         * Applies the given bi-function to the two elements of this tuple and returns the result.
         *
         * <p>This method allows transformation of the tuple elements into a single value
         * using a function that takes both elements as parameters.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<Integer, Integer> dimensions = Tuple.of(10, 20);
         * Integer area = dimensions.map((width, height) -> width * height);   // returns 200
         *
         * Tuple2<String, String> names = Tuple.of("John", "Doe");
         * String fullName = names.map((first, last) -> first + " " + last);
         * }</pre>
         *
         * <p><b>Method references:</b> a lambda always resolves cleanly here because its arity is
         * written out; a <em>method reference</em> may not. One whose target has both a one-argument
         * and a multi-argument form fits this overload and {@link Tuple#map(Throwables.Function)} equally, so the call is
         * ambiguous and does not compile. Disambiguate with a cast, e.g.
         * {@code (Throwables.BiFunction<T1, T2, R, RuntimeException>) Foo::bar}.</p>
         *
         * @param <R> the type of the result of the bi-function.
         * @param <E> the type of exception that the mapper may throw.
         * @param mapper the bi-function to apply to the tuple elements.
         * @return the result of applying the bi-function to this tuple's elements.
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if the mapper throws an exception.
         */
        public <R, E extends Exception> R map(final Throwables.BiFunction<? super T1, ? super T2, ? extends R, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            return mapper.apply(_1, _2);
        }

        /**
         * Returns an Optional containing this tuple if the given bi-predicate returns {@code true} when applied to the two elements,
         * otherwise returns an empty Optional.
         *
         * <p>This method is useful for filtering tuples based on conditions involving both elements.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<Integer, Integer> range = Tuple.of(10, 20);
         * Optional<Tuple2<Integer, Integer>> valid = range.filter((min, max) -> min < max);
         * // Returns Optional containing the tuple
         *
         * Optional<Tuple2<Integer, Integer>> invalid = range.filter((min, max) -> min > max);
         * // Returns empty Optional
         * }</pre>
         *
         * <p><b>Method references:</b> a lambda always resolves cleanly here because its arity is
         * written out; a <em>method reference</em> may not. One whose target has both a one-argument
         * and a multi-argument form fits this overload and {@link Tuple#filter(Throwables.Predicate)} equally, so the call is
         * ambiguous and does not compile. Disambiguate with a cast, e.g.
         * {@code (Throwables.BiPredicate<T1, T2, RuntimeException>) Foo::bar}.</p>
         *
         * @param <E> the type of exception that the predicate may throw.
         * @param predicate the bi-predicate to test the tuple elements against.
         * @return an Optional containing this tuple if the predicate returns {@code true}, empty Optional otherwise.
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws E if the predicate throws an exception.
         */
        public <E extends Exception> Optional<Tuple2<T1, T2>> filter(final Throwables.BiPredicate<? super T1, ? super T2, E> predicate)
                throws IllegalArgumentException, E {
            N.checkArgNotNull(predicate, cs.predicate);

            return predicate.test(_1, _2) ? Optional.of(this) : Optional.empty();
        }

        /**
         * Returns a hash code value for this tuple.
         *
         * <p>The hash code is computed based on the values of both elements,
         * making Tuple2 suitable for use as a Map key or Set element while the equality
         * and hash-code state of both elements remains unchanged.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<String, Integer> t1 = Tuple.of("Alice", 25);
         * Tuple2<String, Integer> t2 = Tuple.of("Alice", 25);
         * assert t1.hashCode() == t2.hashCode();   // same elements = same hash code
         * }</pre>
         *
         * @return a hash code value for this tuple.
         */
        @Override
        public int hashCode() {
            final int prime = 31;
            int result = 1;
            result = prime * result + N.hashCode(_1);
            return prime * result + N.hashCode(_2);
        }

        /**
         * Checks if this tuple is equal to the specified object.
         *
         * <p>Two Tuple2 instances are equal if they contain equal elements in the same positions.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<String, Integer> t1 = Tuple.of("Alice", 25);
         * Tuple2<String, Integer> t2 = Tuple.of("Alice", 25);
         * Tuple2<String, Integer> t3 = Tuple.of("Bob", 30);
         * assert t1.equals(t2);     // returns true - same elements
         * assert !t1.equals(t3);    // returns false - different elements
         * assert !t1.equals(null);  // returns false
         * }</pre>
         *
         * @param obj the object to compare with.
         * @return {@code true} if the specified object is a Tuple2 with equal elements.
         */
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof Tuple2<?, ?> other) {
                return N.equals(_1, other._1) && N.equals(_2, other._2);
            }

            return false;
        }

        /**
         * Returns a string representation of this tuple.
         *
         * <p>The format is: ({@code _1}, {@code _2})</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple2<String, Integer> t = Tuple.of("Alice", 25);
         * String str = t.toString();   // returns "(Alice, 25)"
         * }</pre>
         *
         * @return a string representation of this tuple.
         */
        @Override
        public String toString() {
            return "(" + N.toString(_1) + ", " + N.toString(_2) + ")";
        }
    }

    /**
     * Represents a tuple with exactly three elements.
     *
     * <p>Tuple3 is commonly used for:</p>
     * <ul>
     *   <li>3D coordinates (x, y, z)</li>
     *   <li>RGB color values</li>
     *   <li>Database rows with three columns</li>
     *   <li>Returning three related values from a method</li>
     * </ul>
     *
     * <p>This class provides additional utility methods for working with three elements,
     * including specialized consumers and functions that accept three parameters.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // three-dimensional coordinates
     * Tuple3<Double, Double, Double> point = Tuple.of(1.0, 2.0, 3.0);
     *
     * // RGB color
     * Tuple3<Integer, Integer, Integer> color = Tuple.of(255, 128, 0);
     *
     * // Using tri-consumer
     * color.accept((r, g, b) ->
     *     System.out.printf("RGB(%d, %d, %d)%n", r, g, b));
     *
     * // Converting to Triple
     * Triple<String, Integer, Boolean> triple =
     *     Tuple.of("data", 42, true).toTriple();
     * }</pre>
     *
     * <h2>{@code Tuple3} vs {@link Triple}</h2>
     *
     * <p>{@code Tuple3} and {@code Triple} both hold three heterogeneous values. The trade-off
     * mirrors {@link Tuple2} vs {@link Pair}: {@code Tuple3} is the immutable, value-style,
     * functionally-oriented option; {@link Triple} is the mutable container with named accessors.</p>
     *
     * <table>
     *   <caption>Tuple3 vs Triple</caption>
     *   <thead>
     *     <tr>
     *       <th>Aspect</th>
     *       <th>{@code Tuple3<T1, T2, T3>}</th>
     *       <th>{@code Triple<L, M, R>}</th>
     *     </tr>
     *   </thead>
     *   <tbody>
     *     <tr>
     *       <td>Mutability</td>
     *       <td><b>Structurally immutable</b> — {@link #_1}, {@link #_2}, {@link #_3} are {@code public final}; referenced objects may still be mutable</td>
     *       <td><b>Mutable</b> — implements {@link Mutable}; supports {@code setLeft} / {@code setMiddle} / {@code setRight}</td>
     *     </tr>
     *     <tr>
     *       <td>Field access</td>
     *       <td>Direct field access: {@code t._1}, {@code t._2}, {@code t._3}</td>
     *       <td>Named getters/setters: {@code left()}, {@code middle()}, {@code right()}</td>
     *     </tr>
     *     <tr>
     *       <td>Functional/tuple API</td>
     *       <td>Rich: {@link #accept accept(TriConsumer)}, {@link #map map(TriFunction)},
     *           {@link #filter filter(TriPredicate)}, {@link #reversed()},
     *           {@link #toArray()}, {@code Tuple.toList(t)}, plus the shared {@link Tuple} hierarchy</td>
     *       <td>Minimal: {@code map}, {@code filter}, {@code accept}, {@code forEach} (overloads accept either the three elements or the triple as a whole)</td>
     *     </tr>
     *     <tr>
     *       <td>Hash/equals stability</td>
     *       <td>Stable only while the equality/hash state of all referenced elements remains unchanged</td>
     *       <td>Hash code changes when fields or referenced element state is mutated — unsafe as a hash-table key while mutating</td>
     *     </tr>
     *     <tr>
     *       <td>Use when</td>
     *       <td>You want immutable, value-style semantics, a richer functional API, or a tuple that
     *           composes with the rest of the {@link Tuple} family</td>
     *       <td>You need to mutate elements after construction, or prefer self-documenting
     *           left/middle/right accessors over positional indexing</td>
     *     </tr>
     *   </tbody>
     * </table>
     *
     * <p>Conversion: use {@link #toTriple()} for a fresh mutable {@code Triple}, or
     * {@link Triple#toTuple()} to convert a {@code Triple} back into an immutable {@code Tuple3}.</p>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param <T3> the type of the third element.
     * @see Triple
     */
    public static final class Tuple3<T1, T2, T3> extends Tuple<Tuple3<T1, T2, T3>> {

        /** The first element of this tuple. May be {@code null}. */
        public final T1 _1;

        /** The second element of this tuple. May be {@code null}. */
        public final T2 _2;

        /** The third element of this tuple. May be {@code null}. */
        public final T3 _3;

        /**
         * Default constructor for serialization frameworks.
         * Creates a Tuple3 with all {@code null} elements.
         */
        // For Kryo
        Tuple3() {
            this(null, null, null);
        }

        Tuple3(final T1 _1, final T2 _2, final T3 _3) {
            this._1 = _1;
            this._2 = _2;
            this._3 = _3;
        }

        /**
         * {@inheritDoc}
         *
         * @return 3, the number of elements in this tuple.
         */
        @Override
        public int arity() {
            return 3;
        }

        /**
         * {@inheritDoc}
         *
         * @return {@code true} if any of the three elements is {@code null}.
         */
        @Override
        public boolean anyNull() {
            return _1 == null || _2 == null || _3 == null;
        }

        /**
         * {@inheritDoc}
         *
         * @return {@code true} if all three elements are {@code null}.
         */
        @Override
        public boolean allNull() {
            return _1 == null && _2 == null && _3 == null;
        }

        /**
         * {@inheritDoc}
         *
         * @param valueToFind the value to search for.
         * @return {@code true} if any element equals the specified value.
         */
        @Override
        public boolean contains(final Object valueToFind) {
            return N.equals(_1, valueToFind) || N.equals(_2, valueToFind) || N.equals(_3, valueToFind);
        }

        /**
         * {@inheritDoc}
         *
         * @return an array containing [_1, _2, _3].
         */
        @Override
        public Object[] toArray() {
            return new Object[] { _1, _2, _3 };
        }

        /**
         * {@inheritDoc}
         *
         * @param <A> the component type of the array.
         * @param a the array to fill.
         * @return the filled array.
         * @throws NullPointerException if the specified array is {@code null}.
         * @throws ArrayStoreException if the runtime type of the specified array is not a supertype
         *         of the runtime type of every element in this tuple.
         */
        @Override
        public <A> A[] toArray(A[] a) throws NullPointerException, ArrayStoreException {
            if (a.length < 3) {
                a = N.newArray(a.getClass().getComponentType(), 3);
            }

            final Object[] result = a;
            result[0] = _1;
            result[1] = _2;
            result[2] = _3;

            return a;
        }

        /**
         * Converts this Tuple3 to a Triple with the same elements.
         *
         * <p>Triple is another representation of a three-element container.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple3<String, Integer, Boolean> tuple = Tuple.of("A", 1, true);
         * Triple<String, Integer, Boolean> triple = tuple.toTriple();
         * }</pre>
         *
         * @return a new {@code Triple} containing the same elements as this tuple.
         * @see Triple
         */
        public Triple<T1, T2, T3> toTriple() {
            return Triple.of(_1, _2, _3);
        }

        /**
         * Creates a new Tuple3 with the elements in reversed order.
         *
         * <p>The first element becomes the third, the third element becomes the first,
         * and the second element remains in the middle position.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple3<String, Integer, Boolean> original = Tuple.of("A", 2, true);
         * Tuple3<Boolean, Integer, String> reversed = original.reversed();
         * // reversed contains (true, 2, "A")
         * }</pre>
         *
         * @return a new Tuple3 with elements in reversed order.
         */
        public Tuple3<T3, T2, T1> reversed() {
            return new Tuple3<>(_3, _2, _1);
        }

        /**
         * {@inheritDoc}
         *
         * <p>Applies the consumer to each element in order: {@code _1}, {@code _2}, {@code _3}.</p>
         *
         * @param <E> the type of exception that may be thrown.
         * @param consumer the consumer to apply.
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         * @throws E if the consumer throws an exception.
         */
        @Override
        public <E extends Exception> void forEach(final Throwables.Consumer<? super Object, E> consumer) throws IllegalArgumentException, E {
            N.checkArgNotNull(consumer, cs.consumer);

            consumer.accept(_1);
            consumer.accept(_2);
            consumer.accept(_3);
        }

        /**
         * Performs the given tri-consumer action on the three elements of this tuple.
         *
         * <p>The elements are passed to the tri-consumer as separate arguments.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple3<String, Integer, Boolean> data = Tuple.of("John", 30, true);
         * data.accept((name, age, active) ->
         *     System.out.println(name + " is " + age + " years old"));
         * }</pre>
         *
         * <p><b>Method references:</b> a lambda always resolves cleanly here because its arity is
         * written out; a <em>method reference</em> may not. One whose target has both a one-argument
         * and a multi-argument form fits this overload and {@link Tuple#accept(Throwables.Consumer)} equally, so the call is
         * ambiguous and does not compile. Disambiguate with a cast, e.g.
         * {@code (Throwables.TriConsumer<T1, T2, T3, RuntimeException>) Foo::bar}.</p>
         *
         * @param <E> the type of exception that the action may throw.
         * @param action the tri-consumer action to be performed on the tuple elements.
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if the action throws an exception.
         */
        public <E extends Exception> void accept(final Throwables.TriConsumer<? super T1, ? super T2, ? super T3, E> action)
                throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            action.accept(_1, _2, _3);
        }

        /**
         * Applies the given tri-function to the three elements of this tuple and returns the result.
         *
         * <p>The elements are passed to the tri-function as separate arguments.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple3<Integer, Integer, Integer> rgb = Tuple.of(255, 128, 64);
         * String hex = rgb.map((r, g, b) ->
         *     String.format("#%02X%02X%02X", r, g, b));
         * // hex = "#FF8040"
         * }</pre>
         *
         * <p><b>Method references:</b> a lambda always resolves cleanly here because its arity is
         * written out; a <em>method reference</em> may not. One whose target has both a one-argument
         * and a multi-argument form fits this overload and {@link Tuple#map(Throwables.Function)} equally, so the call is
         * ambiguous and does not compile. Disambiguate with a cast, e.g.
         * {@code (Throwables.TriFunction<T1, T2, T3, R, RuntimeException>) Foo::bar}.</p>
         *
         * @param <R> the type of the result of the tri-function.
         * @param <E> the type of exception that the mapper may throw.
         * @param mapper the tri-function to apply to the tuple elements.
         * @return the result of applying the tri-function to this tuple's elements.
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if the mapper throws an exception.
         */
        public <R, E extends Exception> R map(final Throwables.TriFunction<? super T1, ? super T2, ? super T3, ? extends R, E> mapper)
                throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            return mapper.apply(_1, _2, _3);
        }

        /**
         * Returns an Optional containing this tuple if the given tri-predicate returns {@code true} when applied to the three elements,
         * otherwise returns an empty Optional.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple3<Integer, Integer, Integer> point = Tuple.of(3, 4, 5);
         * Optional<Tuple3<Integer, Integer, Integer>> rightTriangle =
         *     point.filter((a, b, c) -> a*a + b*b == c*c);
         * // rightTriangle.isPresent() == true
         * }</pre>
         *
         * <p><b>Method references:</b> a lambda always resolves cleanly here because its arity is
         * written out; a <em>method reference</em> may not. One whose target has both a one-argument
         * and a multi-argument form fits this overload and {@link Tuple#filter(Throwables.Predicate)} equally, so the call is
         * ambiguous and does not compile. Disambiguate with a cast, e.g.
         * {@code (Throwables.TriPredicate<T1, T2, T3, RuntimeException>) Foo::bar}.</p>
         *
         * @param <E> the type of exception that the predicate may throw.
         * @param predicate the tri-predicate to test the tuple elements against.
         * @return an Optional containing this tuple if the predicate returns {@code true}, empty Optional otherwise.
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws E if the predicate throws an exception.
         */
        public <E extends Exception> Optional<Tuple3<T1, T2, T3>> filter(final Throwables.TriPredicate<? super T1, ? super T2, ? super T3, E> predicate)
                throws IllegalArgumentException, E {
            N.checkArgNotNull(predicate, cs.predicate);

            return predicate.test(_1, _2, _3) ? Optional.of(this) : Optional.empty();
        }

        /**
         * Computes hash code based on all three elements.
         *
         * @return the hash code of this tuple.
         */
        @Override
        public int hashCode() {
            final int prime = 31;
            int result = 1;
            result = prime * result + N.hashCode(_1);
            result = prime * result + N.hashCode(_2);
            return prime * result + N.hashCode(_3);
        }

        /**
         * Two Tuple3 instances are equal if all corresponding elements are equal.
         *
         * @param obj the object to compare with.
         * @return {@code true} if the specified object is a Tuple3 with equal elements.
         */
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof Tuple3<?, ?, ?> other) {
                return N.equals(_1, other._1) && N.equals(_2, other._2) && N.equals(_3, other._3);
            }

            return false;
        }

        /**
         * Returns a string representation in the format {@code "(_1, _2, _3)"}.
         *
         * @return a string representation of this tuple.
         */
        @Override
        public String toString() {
            return "(" + N.toString(_1) + ", " + N.toString(_2) + ", " + N.toString(_3) + ")";
        }
    }

    /**
     * Represents a structurally immutable tuple of 4 elements of potentially different types.
     *
     * <p>Tuple4 is commonly used for:</p>
     * <ul>
     *   <li>RGBA color values (red, green, blue, alpha)</li>
     *   <li>Database rows with four columns</li>
     *   <li>4D coordinates or quaternions</li>
     *   <li>Returning four related values from a method</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // RGBA color
     * Tuple4<Integer, Integer, Integer, Float> color =
     *     Tuple.of(255, 128, 0, 0.8f);
     *
     * // Database record
     * Tuple4<Long, String, String, java.util.Date> user =
     *     Tuple.of(123L, "John", "john@example.com", new java.util.Date());
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param <T3> the type of the third element.
     * @param <T4> the type of the fourth element.
     */
    public static final class Tuple4<T1, T2, T3, T4> extends Tuple<Tuple4<T1, T2, T3, T4>> {

        /** The first element of this tuple. May be {@code null}. */
        public final T1 _1;

        /** The second element of this tuple. May be {@code null}. */
        public final T2 _2;

        /** The third element of this tuple. May be {@code null}. */
        public final T3 _3;

        /** The fourth element of this tuple. May be {@code null}. */
        public final T4 _4;

        /**
         * Default constructor for serialization frameworks.
         * Creates a Tuple4 with all {@code null} elements.
         */
        // For Kryo
        Tuple4() {
            this(null, null, null, null);
        }

        Tuple4(final T1 _1, final T2 _2, final T3 _3, final T4 _4) {
            this._1 = _1;
            this._2 = _2;
            this._3 = _3;
            this._4 = _4;
        }

        /**
         * {@inheritDoc}
         *
         * @return 4, the number of elements in this tuple.
         */
        @Override
        public int arity() {
            return 4;
        }

        /**
         * {@inheritDoc}
         *
         * @return {@code true} if any of the four elements is {@code null}.
         */
        @Override
        public boolean anyNull() {
            return _1 == null || _2 == null || _3 == null || _4 == null;
        }

        /**
         * {@inheritDoc}
         *
         * @return {@code true} if all four elements are {@code null}.
         */
        @Override
        public boolean allNull() {
            return _1 == null && _2 == null && _3 == null && _4 == null;
        }

        /**
         * {@inheritDoc}
         *
         * @param valueToFind the value to search for.
         * @return {@code true} if any element equals the specified value.
         */
        @Override
        public boolean contains(final Object valueToFind) {
            return N.equals(_1, valueToFind) || N.equals(_2, valueToFind) || N.equals(_3, valueToFind) || N.equals(_4, valueToFind);
        }

        /**
         * {@inheritDoc}
         *
         * @return an array containing [_1, _2, _3, _4].
         */
        @Override
        public Object[] toArray() {
            return new Object[] { _1, _2, _3, _4 };
        }

        /**
         * {@inheritDoc}
         *
         * @param <A> the component type of the array.
         * @param a the array to fill.
         * @return the filled array.
         * @throws NullPointerException if the specified array is {@code null}.
         * @throws ArrayStoreException if the runtime type of the specified array is not a supertype
         *         of the runtime type of every element in this tuple.
         */
        @Override
        public <A> A[] toArray(A[] a) throws NullPointerException, ArrayStoreException {
            if (a.length < 4) {
                a = N.newArray(a.getClass().getComponentType(), 4);
            }

            final Object[] result = a;
            result[0] = _1;
            result[1] = _2;
            result[2] = _3;
            result[3] = _4;

            return a;
        }

        /**
         * Creates a new Tuple4 with the elements in reversed order.
         *
         * <p>The first element becomes the fourth, the fourth element becomes the first,
         * the second element becomes the third, and the third element becomes the second.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple4<String, Integer, Double, Boolean> original =
         *     Tuple.of("A", 1, 2.0, true);
         * Tuple4<Boolean, Double, Integer, String> reversed =
         *     original.reversed();
         * // reversed contains (true, 2.0, 1, "A")
         * }</pre>
         *
         * @return a new Tuple4 with elements in reversed order.
         */
        public Tuple4<T4, T3, T2, T1> reversed() {
            return new Tuple4<>(_4, _3, _2, _1);
        }

        /**
         * {@inheritDoc}
         *
         * <p>Applies the consumer to each element in order: {@code _1}, {@code _2}, {@code _3}, {@code _4}.</p>
         *
         * @param <E> the type of exception that may be thrown.
         * @param consumer the consumer to apply.
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         * @throws E if the consumer throws an exception.
         */
        @Override
        public <E extends Exception> void forEach(final Throwables.Consumer<? super Object, E> consumer) throws IllegalArgumentException, E {
            N.checkArgNotNull(consumer, cs.consumer);

            consumer.accept(_1);
            consumer.accept(_2);
            consumer.accept(_3);
            consumer.accept(_4);
        }

        /**
         * Computes hash code based on all four elements.
         *
         * @return the hash code of this tuple.
         */
        @Override
        public int hashCode() {
            final int prime = 31;
            int result = 1;
            result = prime * result + N.hashCode(_1);
            result = prime * result + N.hashCode(_2);
            result = prime * result + N.hashCode(_3);
            return prime * result + N.hashCode(_4);
        }

        /**
         * Two Tuple4 instances are equal if all corresponding elements are equal.
         *
         * @param obj the object to compare with.
         * @return {@code true} if the specified object is a Tuple4 with equal elements.
         */
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof Tuple4<?, ?, ?, ?> other) {
                return N.equals(_1, other._1) && N.equals(_2, other._2) && N.equals(_3, other._3) && N.equals(_4, other._4);
            }

            return false;
        }

        /**
         * Returns a string representation in the format {@code "(_1, _2, _3, _4)"}.
         *
         * @return a string representation of this tuple.
         */
        @Override
        public String toString() {
            return "(" + N.toString(_1) + ", " + N.toString(_2) + ", " + N.toString(_3) + ", " + N.toString(_4) + ")";
        }
    }

    /**
     * Represents a structurally immutable tuple of 5 elements of potentially different types.
     *
     * <p>Tuple5 is suitable for very complex data structures requiring five components.
     * At this size, consider whether a dedicated class with meaningful field names
     * would provide better code readability and maintainability.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Database record with five fields
     * Tuple5<Long, String, String, java.util.Date, Boolean> employee =
     *     Tuple.of(123L, "John Doe", "Engineering", new java.util.Date(), true);
     *
     * // 5D point
     * Tuple5<Double, Double, Double, Double, Double> point5D =
     *     Tuple.of(1.0, 2.0, 3.0, 4.0, 5.0);
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param <T3> the type of the third element.
     * @param <T4> the type of the fourth element.
     * @param <T5> the type of the fifth element.
     */
    public static final class Tuple5<T1, T2, T3, T4, T5> extends Tuple<Tuple5<T1, T2, T3, T4, T5>> {

        /** The first element of this tuple. May be {@code null}. */
        public final T1 _1;

        /** The second element of this tuple. May be {@code null}. */
        public final T2 _2;

        /** The third element of this tuple. May be {@code null}. */
        public final T3 _3;

        /** The fourth element of this tuple. May be {@code null}. */
        public final T4 _4;

        /** The fifth element of this tuple. May be {@code null}. */
        public final T5 _5;

        /**
         * Default constructor for serialization frameworks.
         * Creates a Tuple5 with all {@code null} elements.
         */
        // For Kryo
        Tuple5() {
            this(null, null, null, null, null);
        }

        Tuple5(final T1 _1, final T2 _2, final T3 _3, final T4 _4, final T5 _5) {
            this._1 = _1;
            this._2 = _2;
            this._3 = _3;
            this._4 = _4;
            this._5 = _5;
        }

        /**
         * {@inheritDoc}
         *
         * @return 5, the number of elements in this tuple.
         */
        @Override
        public int arity() {
            return 5;
        }

        /**
         * {@inheritDoc}
         *
         * @return {@code true} if any of the five elements is {@code null}.
         */
        @Override
        public boolean anyNull() {
            return _1 == null || _2 == null || _3 == null || _4 == null || _5 == null;
        }

        /**
         * {@inheritDoc}
         *
         * @return {@code true} if all five elements are {@code null}.
         */
        @Override
        public boolean allNull() {
            return _1 == null && _2 == null && _3 == null && _4 == null && _5 == null;
        }

        /**
         * {@inheritDoc}
         *
         * @param valueToFind the value to search for.
         * @return {@code true} if any element equals the specified value.
         */
        @Override
        public boolean contains(final Object valueToFind) {
            return N.equals(_1, valueToFind) || N.equals(_2, valueToFind) || N.equals(_3, valueToFind) || N.equals(_4, valueToFind)
                    || N.equals(_5, valueToFind);
        }

        /**
         * {@inheritDoc}
         *
         * @return an array containing [_1, _2, _3, _4, _5].
         */
        @Override
        public Object[] toArray() {
            return new Object[] { _1, _2, _3, _4, _5 };
        }

        /**
         * {@inheritDoc}
         *
         * @param <A> the component type of the array.
         * @param a the array to fill.
         * @return the filled array.
         * @throws NullPointerException if the specified array is {@code null}.
         * @throws ArrayStoreException if the runtime type of the specified array is not a supertype
         *         of the runtime type of every element in this tuple.
         */
        @Override
        public <A> A[] toArray(A[] a) throws NullPointerException, ArrayStoreException {
            if (a.length < 5) {
                a = N.newArray(a.getClass().getComponentType(), 5);
            }

            final Object[] result = a;
            result[0] = _1;
            result[1] = _2;
            result[2] = _3;
            result[3] = _4;
            result[4] = _5;

            return a;
        }

        /**
         * Creates a new Tuple5 with the elements in reversed order.
         *
         * <p>The first element becomes the fifth, the fifth element becomes the first,
         * the second element becomes the fourth, the fourth element becomes the second,
         * and the third element remains in the middle position.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple5<String, Integer, Double, Boolean, Long> original =
         *     Tuple.of("A", 1, 2.0, true, 100L);
         * Tuple5<Long, Boolean, Double, Integer, String> reversed =
         *     original.reversed();
         * // reversed contains (100L, true, 2.0, 1, "A")
         * }</pre>
         *
         * @return a new Tuple5 with elements in reversed order.
         */
        public Tuple5<T5, T4, T3, T2, T1> reversed() {
            return new Tuple5<>(_5, _4, _3, _2, _1);
        }

        /**
         * {@inheritDoc}
         *
         * <p>Applies the consumer to each element in order: {@code _1}, {@code _2}, {@code _3}, {@code _4}, {@code _5}.</p>
         *
         * @param <E> the type of exception that may be thrown.
         * @param consumer the consumer to apply.
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         * @throws E if the consumer throws an exception.
         */
        @Override
        public <E extends Exception> void forEach(final Throwables.Consumer<? super Object, E> consumer) throws IllegalArgumentException, E {
            N.checkArgNotNull(consumer, cs.consumer);

            consumer.accept(_1);
            consumer.accept(_2);
            consumer.accept(_3);
            consumer.accept(_4);
            consumer.accept(_5);
        }

        /**
         * Computes hash code based on all five elements.
         *
         * @return the hash code of this tuple.
         */
        @Override
        public int hashCode() {
            final int prime = 31;
            int result = 1;
            result = prime * result + N.hashCode(_1);
            result = prime * result + N.hashCode(_2);
            result = prime * result + N.hashCode(_3);
            result = prime * result + N.hashCode(_4);
            return prime * result + N.hashCode(_5);
        }

        /**
         * Two Tuple5 instances are equal if all corresponding elements are equal.
         *
         * @param obj the object to compare with.
         * @return {@code true} if the specified object is a Tuple5 with equal elements.
         */
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof Tuple5<?, ?, ?, ?, ?> other) {
                return N.equals(_1, other._1) && N.equals(_2, other._2) && N.equals(_3, other._3) && N.equals(_4, other._4) && N.equals(_5, other._5);
            }

            return false;
        }

        /**
         * Returns a string representation in the format {@code "(_1, _2, _3, _4, _5)"}.
         *
         * @return a string representation of this tuple.
         */
        @Override
        public String toString() {
            return "(" + N.toString(_1) + ", " + N.toString(_2) + ", " + N.toString(_3) + ", " + N.toString(_4) + ", " + N.toString(_5) + ")";
        }
    }

    /**
     * Represents a structurally immutable tuple of 6 elements of potentially different types.
     *
     * <p>Tuple6 is suitable for very complex data structures requiring six components.
     * At this size, consider whether a dedicated class with meaningful field names
     * would provide better code readability and maintainability.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Configuration tuple
     * Tuple6<String, Integer, Boolean, String, Double, Long> config =
     *     Tuple.of("localhost", 8080, true, "admin", 3.14, 1000L);
     *
     * // Date/time components
     * Tuple6<Integer, Integer, Integer, Integer, Integer, Integer> datetime =
     *     Tuple.of(2024, 12, 25, 14, 30, 45);
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param <T3> the type of the third element.
     * @param <T4> the type of the fourth element.
     * @param <T5> the type of the fifth element.
     * @param <T6> the type of the sixth element.
     */
    public static final class Tuple6<T1, T2, T3, T4, T5, T6> extends Tuple<Tuple6<T1, T2, T3, T4, T5, T6>> {

        /** The first element of this tuple. May be {@code null}. */
        public final T1 _1;

        /** The second element of this tuple. May be {@code null}. */
        public final T2 _2;

        /** The third element of this tuple. May be {@code null}. */
        public final T3 _3;

        /** The fourth element of this tuple. May be {@code null}. */
        public final T4 _4;

        /** The fifth element of this tuple. May be {@code null}. */
        public final T5 _5;

        /** The sixth element of this tuple. May be {@code null}. */
        public final T6 _6;

        /**
         * Default constructor for serialization frameworks.
         * Creates a Tuple6 with all {@code null} elements.
         */
        // For Kryo
        Tuple6() {
            this(null, null, null, null, null, null);
        }

        Tuple6(final T1 _1, final T2 _2, final T3 _3, final T4 _4, final T5 _5, final T6 _6) {
            this._1 = _1;
            this._2 = _2;
            this._3 = _3;
            this._4 = _4;
            this._5 = _5;
            this._6 = _6;
        }

        /**
         * {@inheritDoc}
         *
         * @return 6, the number of elements in this tuple.
         */
        @Override
        public int arity() {
            return 6;
        }

        /**
         * {@inheritDoc}
         *
         * @return {@code true} if any of the six elements is {@code null}.
         */
        @Override
        public boolean anyNull() {
            return _1 == null || _2 == null || _3 == null || _4 == null || _5 == null || _6 == null;
        }

        /**
         * {@inheritDoc}
         *
         * @return {@code true} if all six elements are {@code null}.
         */
        @Override
        public boolean allNull() {
            return _1 == null && _2 == null && _3 == null && _4 == null && _5 == null && _6 == null;
        }

        /**
         * {@inheritDoc}
         *
         * @param valueToFind the value to search for.
         * @return {@code true} if any element equals the specified value.
         */
        @Override
        public boolean contains(final Object valueToFind) {
            return N.equals(_1, valueToFind) || N.equals(_2, valueToFind) || N.equals(_3, valueToFind) || N.equals(_4, valueToFind) || N.equals(_5, valueToFind)
                    || N.equals(_6, valueToFind);
        }

        /**
         * {@inheritDoc}
         *
         * @return an array containing [_1, _2, _3, _4, _5, _6].
         */
        @Override
        public Object[] toArray() {
            return new Object[] { _1, _2, _3, _4, _5, _6 };
        }

        /**
         * {@inheritDoc}
         *
         * @param <A> the component type of the array.
         * @param a the array to fill.
         * @return the filled array.
         * @throws NullPointerException if the specified array is {@code null}.
         * @throws ArrayStoreException if the runtime type of the specified array is not a supertype
         *         of the runtime type of every element in this tuple.
         */
        @Override
        public <A> A[] toArray(A[] a) throws NullPointerException, ArrayStoreException {
            if (a.length < 6) {
                a = N.newArray(a.getClass().getComponentType(), 6);
            }

            final Object[] result = a;
            result[0] = _1;
            result[1] = _2;
            result[2] = _3;
            result[3] = _4;
            result[4] = _5;
            result[5] = _6;

            return a;
        }

        /**
         * Creates a new Tuple6 with the elements in reversed order.
         *
         * <p>Elements are rearranged so the first becomes the sixth,
         * the second becomes the fifth, and so on.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple6<String, Integer, Double, Boolean, Long, Character> original =
         *     Tuple.of("A", 1, 2.0, true, 100L, 'X');
         * Tuple6<Character, Long, Boolean, Double, Integer, String> reversed =
         *     original.reversed();
         * // reversed contains ('X', 100L, true, 2.0, 1, "A")
         * }</pre>
         *
         * @return a new Tuple6 with elements in reversed order.
         */
        public Tuple6<T6, T5, T4, T3, T2, T1> reversed() {
            return new Tuple6<>(_6, _5, _4, _3, _2, _1);
        }

        /**
         * {@inheritDoc}
         *
         * <p>Applies the consumer to each element in order: {@code _1}, {@code _2}, {@code _3}, {@code _4}, {@code _5}, {@code _6}.</p>
         *
         * @param <E> the type of exception that may be thrown.
         * @param consumer the consumer to apply.
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         * @throws E if the consumer throws an exception.
         */
        @Override
        public <E extends Exception> void forEach(final Throwables.Consumer<? super Object, E> consumer) throws IllegalArgumentException, E {
            N.checkArgNotNull(consumer, cs.consumer);

            consumer.accept(_1);
            consumer.accept(_2);
            consumer.accept(_3);
            consumer.accept(_4);
            consumer.accept(_5);
            consumer.accept(_6);
        }

        /**
         * Computes hash code based on all six elements.
         *
         * @return the hash code of this tuple.
         */
        @Override
        public int hashCode() {
            final int prime = 31;
            int result = 1;
            result = prime * result + N.hashCode(_1);
            result = prime * result + N.hashCode(_2);
            result = prime * result + N.hashCode(_3);
            result = prime * result + N.hashCode(_4);
            result = prime * result + N.hashCode(_5);
            return prime * result + N.hashCode(_6);
        }

        /**
         * Two Tuple6 instances are equal if all corresponding elements are equal.
         *
         * @param obj the object to compare with.
         * @return {@code true} if the specified object is a Tuple6 with equal elements.
         */
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof Tuple6<?, ?, ?, ?, ?, ?> other) {
                return N.equals(_1, other._1) && N.equals(_2, other._2) && N.equals(_3, other._3) && N.equals(_4, other._4) && N.equals(_5, other._5)
                        && N.equals(_6, other._6);
            }

            return false;
        }

        /**
         * Returns a string representation in the format {@code "(_1, _2, _3, _4, _5, _6)"}.
         *
         * @return a string representation of this tuple.
         */
        @Override
        public String toString() {
            return "(" + N.toString(_1) + ", " + N.toString(_2) + ", " + N.toString(_3) + ", " + N.toString(_4) + ", " + N.toString(_5) + ", " + N.toString(_6)
                    + ")";
        }
    }

    /**
     * Represents a structurally immutable tuple of 7 elements of potentially different types.
     *
     * <p>Tuple7 is suitable for very complex data structures requiring seven components.
     * At this size, consider whether a dedicated class with meaningful field names
     * would provide better code readability and maintainability.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Weekly temperature readings
     * Tuple7<Double, Double, Double, Double, Double, Double, Double> weeklyTemp =
     *     Tuple.of(20.5, 21.0, 19.8, 22.3, 23.1, 24.0, 22.5);
     *
     * // Complex database record
     * Tuple7<Long, String, String, java.util.Date, Boolean, Double, String> record =
     *     Tuple.of(123L, "John", "Doe", new java.util.Date(), true, 75000.0, "Active");
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param <T3> the type of the third element.
     * @param <T4> the type of the fourth element.
     * @param <T5> the type of the fifth element.
     * @param <T6> the type of the sixth element.
     * @param <T7> the type of the seventh element.
     */
    public static final class Tuple7<T1, T2, T3, T4, T5, T6, T7> extends Tuple<Tuple7<T1, T2, T3, T4, T5, T6, T7>> {

        /** The first element of this tuple. May be {@code null}. */
        public final T1 _1;

        /** The second element of this tuple. May be {@code null}. */
        public final T2 _2;

        /** The third element of this tuple. May be {@code null}. */
        public final T3 _3;

        /** The fourth element of this tuple. May be {@code null}. */
        public final T4 _4;

        /** The fifth element of this tuple. May be {@code null}. */
        public final T5 _5;

        /** The sixth element of this tuple. May be {@code null}. */
        public final T6 _6;

        /** The seventh element of this tuple. May be {@code null}. */
        public final T7 _7;

        /**
         * Default constructor for serialization frameworks.
         * Creates a Tuple7 with all {@code null} elements.
         */
        // For Kryo
        Tuple7() {
            this(null, null, null, null, null, null, null);
        }

        Tuple7(final T1 _1, final T2 _2, final T3 _3, final T4 _4, final T5 _5, final T6 _6, final T7 _7) {
            this._1 = _1;
            this._2 = _2;
            this._3 = _3;
            this._4 = _4;
            this._5 = _5;
            this._6 = _6;
            this._7 = _7;
        }

        /**
         * {@inheritDoc}
         *
         * @return 7, the number of elements in this tuple.
         */
        @Override
        public int arity() {
            return 7;
        }

        /**
         * {@inheritDoc}
         *
         * @return {@code true} if any of the seven elements is {@code null}.
         */
        @Override
        public boolean anyNull() {
            return _1 == null || _2 == null || _3 == null || _4 == null || _5 == null || _6 == null || _7 == null;
        }

        /**
         * {@inheritDoc}
         *
         * @return {@code true} if all seven elements are {@code null}.
         */
        @Override
        public boolean allNull() {
            return _1 == null && _2 == null && _3 == null && _4 == null && _5 == null && _6 == null && _7 == null;
        }

        /**
         * {@inheritDoc}
         *
         * @param valueToFind the value to search for.
         * @return {@code true} if any element equals the specified value.
         */
        @Override
        public boolean contains(final Object valueToFind) {
            return N.equals(_1, valueToFind) || N.equals(_2, valueToFind) || N.equals(_3, valueToFind) || N.equals(_4, valueToFind) || N.equals(_5, valueToFind)
                    || N.equals(_6, valueToFind) || N.equals(_7, valueToFind);
        }

        /**
         * {@inheritDoc}
         *
         * @return an array containing [_1, _2, _3, _4, _5, _6, _7].
         */
        @Override
        public Object[] toArray() {
            return new Object[] { _1, _2, _3, _4, _5, _6, _7 };
        }

        /**
         * {@inheritDoc}
         *
         * @param <A> the component type of the array.
         * @param a the array to fill.
         * @return the filled array.
         * @throws NullPointerException if the specified array is {@code null}.
         * @throws ArrayStoreException if the runtime type of the specified array is not a supertype
         *         of the runtime type of every element in this tuple.
         */
        @Override
        public <A> A[] toArray(A[] a) throws NullPointerException, ArrayStoreException {
            if (a.length < 7) {
                a = N.newArray(a.getClass().getComponentType(), 7);
            }

            final Object[] result = a;
            result[0] = _1;
            result[1] = _2;
            result[2] = _3;
            result[3] = _4;
            result[4] = _5;
            result[5] = _6;
            result[6] = _7;

            return a;
        }

        /**
         * Creates a new Tuple7 with the elements in reversed order.
         *
         * <p>The ordering is completely reversed: first becomes seventh,
         * second becomes sixth, and so on.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Tuple7<String, Integer, Double, Boolean, Long, Character, Float> original =
         *     Tuple.of("A", 1, 2.0, true, 100L, 'X', 3.14f);
         * Tuple7<Float, Character, Long, Boolean, Double, Integer, String> reversed =
         *     original.reversed();
         * // reversed contains (3.14f, 'X', 100L, true, 2.0, 1, "A")
         * }</pre>
         *
         * @return a new Tuple7 with elements in reversed order.
         */
        public Tuple7<T7, T6, T5, T4, T3, T2, T1> reversed() {
            return new Tuple7<>(_7, _6, _5, _4, _3, _2, _1);
        }

        /**
         * {@inheritDoc}
         *
         * <p>Applies the consumer to each element in order: {@code _1}, {@code _2}, {@code _3}, {@code _4}, {@code _5}, {@code _6}, {@code _7}.</p>
         *
         * @param <E> the type of exception that may be thrown.
         * @param consumer the consumer to apply.
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         * @throws E if the consumer throws an exception.
         */
        @Override
        public <E extends Exception> void forEach(final Throwables.Consumer<? super Object, E> consumer) throws IllegalArgumentException, E {
            N.checkArgNotNull(consumer, cs.consumer);

            consumer.accept(_1);
            consumer.accept(_2);
            consumer.accept(_3);
            consumer.accept(_4);
            consumer.accept(_5);
            consumer.accept(_6);
            consumer.accept(_7);
        }

        /**
         * Computes hash code based on all seven elements.
         *
         * @return the hash code of this tuple.
         */
        @Override
        public int hashCode() {
            final int prime = 31;
            int result = 1;
            result = prime * result + N.hashCode(_1);
            result = prime * result + N.hashCode(_2);
            result = prime * result + N.hashCode(_3);
            result = prime * result + N.hashCode(_4);
            result = prime * result + N.hashCode(_5);
            result = prime * result + N.hashCode(_6);
            return prime * result + N.hashCode(_7);
        }

        /**
         * Two Tuple7 instances are equal if all corresponding elements are equal.
         *
         * @param obj the object to compare with.
         * @return {@code true} if the specified object is a Tuple7 with equal elements.
         */
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof Tuple7<?, ?, ?, ?, ?, ?, ?> other) {
                return N.equals(_1, other._1) && N.equals(_2, other._2) && N.equals(_3, other._3) && N.equals(_4, other._4) && N.equals(_5, other._5)
                        && N.equals(_6, other._6) && N.equals(_7, other._7);
            }

            return false;
        }

        /**
         * Returns a string representation in the format {@code "(_1, _2, _3, _4, _5, _6, _7)"}.
         *
         * @return a string representation of this tuple.
         */
        @Override
        public String toString() {
            return "(" + N.toString(_1) + ", " + N.toString(_2) + ", " + N.toString(_3) + ", " + N.toString(_4) + ", " + N.toString(_5) + ", " + N.toString(_6)
                    + ", " + N.toString(_7) + ")";
        }
    }

    /**
     * Represents a structurally immutable tuple of 8 elements of potentially different types.
     *
     * <p>Tuple8 is suitable for very complex data structures requiring eight components.
     * At this size, consider whether a dedicated class with meaningful field names
     * would provide better code readability and maintainability.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Complex configuration with eight parameters
     * @SuppressWarnings("deprecation")
     * Tuple8<String, Integer, String, Boolean, Double, Long, String, Integer> config =
     *     Tuple.of("server1", 8080, "https", true, 99.9, 5000L, "admin", 10);
     *
     * // Multi-dimensional data point
     * @SuppressWarnings("deprecation")
     * Tuple8<Double, Double, Double, Double, Double, Double, Double, Double> point8D =
     *     Tuple.of(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0);
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param <T3> the type of the third element.
     * @param <T4> the type of the fourth element.
     * @param <T5> the type of the fifth element.
     * @param <T6> the type of the sixth element.
     * @param <T7> the type of the seventh element.
     * @param <T8> the type of the eighth element.
     */
    public static final class Tuple8<T1, T2, T3, T4, T5, T6, T7, T8> extends Tuple<Tuple8<T1, T2, T3, T4, T5, T6, T7, T8>> {

        /** The first element of this tuple. May be {@code null}. */
        public final T1 _1;

        /** The second element of this tuple. May be {@code null}. */
        public final T2 _2;

        /** The third element of this tuple. May be {@code null}. */
        public final T3 _3;

        /** The fourth element of this tuple. May be {@code null}. */
        public final T4 _4;

        /** The fifth element of this tuple. May be {@code null}. */
        public final T5 _5;

        /** The sixth element of this tuple. May be {@code null}. */
        public final T6 _6;

        /** The seventh element of this tuple. May be {@code null}. */
        public final T7 _7;

        /** The eighth element of this tuple. May be {@code null}. */
        public final T8 _8;

        /**
         * Default constructor for serialization frameworks.
         * Creates a Tuple8 with all {@code null} elements.
         */
        // For Kryo
        Tuple8() {
            this(null, null, null, null, null, null, null, null);
        }

        Tuple8(final T1 _1, final T2 _2, final T3 _3, final T4 _4, final T5 _5, final T6 _6, final T7 _7, final T8 _8) {
            this._1 = _1;
            this._2 = _2;
            this._3 = _3;
            this._4 = _4;
            this._5 = _5;
            this._6 = _6;
            this._7 = _7;
            this._8 = _8;
        }

        /**
         * {@inheritDoc}
         *
         * @return 8, the number of elements in this tuple.
         */
        @Override
        public int arity() {
            return 8;
        }

        /**
         * {@inheritDoc}
         *
         * @return {@code true} if any of the eight elements is {@code null}.
         */
        @Override
        public boolean anyNull() {
            return _1 == null || _2 == null || _3 == null || _4 == null || _5 == null || _6 == null || _7 == null || _8 == null;
        }

        /**
         * {@inheritDoc}
         *
         * @return {@code true} if all eight elements are {@code null}.
         */
        @Override
        public boolean allNull() {
            return _1 == null && _2 == null && _3 == null && _4 == null && _5 == null && _6 == null && _7 == null && _8 == null;
        }

        /**
         * {@inheritDoc}
         *
         * @param valueToFind the value to search for.
         * @return {@code true} if any element equals the specified value.
         */
        @Override
        public boolean contains(final Object valueToFind) {
            return N.equals(_1, valueToFind) || N.equals(_2, valueToFind) || N.equals(_3, valueToFind) || N.equals(_4, valueToFind) || N.equals(_5, valueToFind)
                    || N.equals(_6, valueToFind) || N.equals(_7, valueToFind) || N.equals(_8, valueToFind);
        }

        /**
         * {@inheritDoc}
         *
         * @return an array containing [_1, _2, _3, _4, _5, _6, _7, _8].
         */
        @Override
        public Object[] toArray() {
            return new Object[] { _1, _2, _3, _4, _5, _6, _7, _8 };
        }

        /**
         * {@inheritDoc}
         *
         * @param <A> the component type of the array.
         * @param a the array to fill.
         * @return the filled array.
         * @throws NullPointerException if the specified array is {@code null}.
         * @throws ArrayStoreException if the runtime type of the specified array is not a supertype
         *         of the runtime type of every element in this tuple.
         */
        @Override
        public <A> A[] toArray(A[] a) throws NullPointerException, ArrayStoreException {
            if (a.length < 8) {
                a = N.newArray(a.getClass().getComponentType(), 8);
            }

            final Object[] result = a;
            result[0] = _1;
            result[1] = _2;
            result[2] = _3;
            result[3] = _4;
            result[4] = _5;
            result[5] = _6;
            result[6] = _7;
            result[7] = _8;

            return a;
        }

        /**
         * Creates a new Tuple8 with the elements in reversed order.
         *
         * <p>All elements are reversed: first becomes eighth, second becomes seventh, etc.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @SuppressWarnings("deprecation")
         * Tuple8<String, Integer, Double, Boolean, Long, Character, Float, Byte> original =
         *     Tuple.of("A", 1, 2.0, true, 100L, 'X', 3.14f, (byte)5);
         * Tuple8<Byte, Float, Character, Long, Boolean, Double, Integer, String> reversed =
         *     original.reversed();
         * // reversed contains ((byte)5, 3.14f, 'X', 100L, true, 2.0, 1, "A")
         * }</pre>
         *
         * @return a new Tuple8 with elements in reversed order.
         */
        public Tuple8<T8, T7, T6, T5, T4, T3, T2, T1> reversed() {
            return new Tuple8<>(_8, _7, _6, _5, _4, _3, _2, _1);
        }

        /**
         * {@inheritDoc}
         *
         * <p>Applies the consumer to each element in order: {@code _1} through {@code _8}.</p>
         *
         * @param <E> the type of exception that may be thrown.
         * @param consumer the consumer to apply.
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         * @throws E if the consumer throws an exception.
         */
        @Override
        public <E extends Exception> void forEach(final Throwables.Consumer<? super Object, E> consumer) throws IllegalArgumentException, E {
            N.checkArgNotNull(consumer, cs.consumer);

            consumer.accept(_1);
            consumer.accept(_2);
            consumer.accept(_3);
            consumer.accept(_4);
            consumer.accept(_5);
            consumer.accept(_6);
            consumer.accept(_7);
            consumer.accept(_8);
        }

        /**
         * Computes hash code based on all eight elements.
         *
         * @return the hash code of this tuple.
         */
        @Override
        public int hashCode() {
            final int prime = 31;
            int result = 1;
            result = prime * result + N.hashCode(_1);
            result = prime * result + N.hashCode(_2);
            result = prime * result + N.hashCode(_3);
            result = prime * result + N.hashCode(_4);
            result = prime * result + N.hashCode(_5);
            result = prime * result + N.hashCode(_6);
            result = prime * result + N.hashCode(_7);
            return prime * result + N.hashCode(_8);
        }

        /**
         * Two Tuple8 instances are equal if all corresponding elements are equal.
         *
         * @param obj the object to compare with.
         * @return {@code true} if the specified object is a Tuple8 with equal elements.
         */
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof Tuple8<?, ?, ?, ?, ?, ?, ?, ?> other) {
                return N.equals(_1, other._1) && N.equals(_2, other._2) && N.equals(_3, other._3) && N.equals(_4, other._4) && N.equals(_5, other._5)
                        && N.equals(_6, other._6) && N.equals(_7, other._7) && N.equals(_8, other._8);
            }

            return false;
        }

        /**
         * Returns a string representation in the format {@code "(_1, _2, _3, _4, _5, _6, _7, _8)"}.
         *
         * @return a string representation of this tuple.
         */
        @Override
        public String toString() {
            return "(" + N.toString(_1) + ", " + N.toString(_2) + ", " + N.toString(_3) + ", " + N.toString(_4) + ", " + N.toString(_5) + ", " + N.toString(_6)
                    + ", " + N.toString(_7) + ", " + N.toString(_8) + ")";
        }
    }

    /**
     * Represents a structurally immutable tuple of 9 elements of potentially different types.
     *
     * <p>Tuple9 is suitable for very complex data structures requiring nine components.
     * At this size, consider whether a dedicated class with meaningful field names
     * would provide better code readability and maintainability.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Creating a Tuple9
     * @SuppressWarnings("deprecation")
     * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t =
     *     Tuple.of("John", 30, 175.5, true, 'A', 1000L, 3.14f, (short)10, (byte)5);
     *
     * // Accessing elements
     * String name = t._1;
     * Integer age = t._2;    // returns 30
     * Double height = t._3;  // returns 175.5
     *
     * // Using functional operations
     * t.forEach(System.out::println);   // Prints all 9 elements
     * String summary = t.map(tuple -> tuple._1 + " is " + tuple._2 + " years old");
     * }</pre>
     *
     * @param <T1> the type of the first element.
     * @param <T2> the type of the second element.
     * @param <T3> the type of the third element.
     * @param <T4> the type of the fourth element.
     * @param <T5> the type of the fifth element.
     * @param <T6> the type of the sixth element.
     * @param <T7> the type of the seventh element.
     * @param <T8> the type of the eighth element.
     * @param <T9> the type of the ninth element.
     */
    public static final class Tuple9<T1, T2, T3, T4, T5, T6, T7, T8, T9> extends Tuple<Tuple9<T1, T2, T3, T4, T5, T6, T7, T8, T9>> {

        /** The first element of this tuple. May be {@code null}. */
        public final T1 _1;

        /** The second element of this tuple. May be {@code null}. */
        public final T2 _2;

        /** The third element of this tuple. May be {@code null}. */
        public final T3 _3;

        /** The fourth element of this tuple. May be {@code null}. */
        public final T4 _4;

        /** The fifth element of this tuple. May be {@code null}. */
        public final T5 _5;

        /** The sixth element of this tuple. May be {@code null}. */
        public final T6 _6;

        /** The seventh element of this tuple. May be {@code null}. */
        public final T7 _7;

        /** The eighth element of this tuple. May be {@code null}. */
        public final T8 _8;

        /** The ninth element of this tuple. May be {@code null}. */
        public final T9 _9;

        /**
         * Default no-arg constructor for serialization frameworks (e.g., Kryo).
         * Creates a Tuple9 with all elements set to {@code null}.
         *
         * <p>This constructor is primarily used by serialization libraries and should not
         * be called directly in application code.</p>
         */
        // For Kryo
        Tuple9() {
            this(null, null, null, null, null, null, null, null, null);
        }

        Tuple9(final T1 _1, final T2 _2, final T3 _3, final T4 _4, final T5 _5, final T6 _6, final T7 _7, final T8 _8, final T9 _9) {
            this._1 = _1;
            this._2 = _2;
            this._3 = _3;
            this._4 = _4;
            this._5 = _5;
            this._6 = _6;
            this._7 = _7;
            this._8 = _8;
            this._9 = _9;
        }

        //    public static <T1, T2, T3, T4, T5, T6, T7, T8, T9> Tuple9<T1, T2, T3, T4, T5, T6, T7, T8, T9> flatten(
        //            Tuple2<Tuple8<T1, T2, T3, T4, T5, T6, T7, T8>, T9> tp) {
        //        return new Tuple9<>(tp._1._1, tp._1._2, tp._1._3, tp._1._4, tp._1._5, tp._1._6, tp._1._7, tp._1._8, tp._2);
        //    }

        /**
         * Returns the arity (number of elements) of this tuple.
         *
         * <p>For Tuple9, this method always returns 9.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t =
         *     Tuple.of("A", 1, 2.0, true, 'X', 100L, 3.14f, (short)5, (byte)10);
         * int arity = t.arity();   // returns 9
         * }</pre>
         *
         * @return 9, the number of elements in this tuple.
         */
        @Override
        public int arity() {
            return 9;
        }

        /**
         * Checks if any element in this tuple is {@code null}.
         *
         * <p>This method performs a short-circuit evaluation, returning {@code true} as soon as
         * the first {@code null} element is encountered.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t1 =
         *     Tuple.of("A", null, 2.0, true, 'X', 100L, 3.14f, (short)5, (byte)10);
         * boolean hasNull = t1.anyNull();   // returns true
         *
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t2 =
         *     Tuple.of("A", 1, 2.0, true, 'X', 100L, 3.14f, (short)5, (byte)10);
         * boolean hasNull2 = t2.anyNull();   // returns false
         * }</pre>
         *
         * @return {@code true} if at least one element is {@code null}, {@code false} otherwise.
         */
        @Override
        public boolean anyNull() {
            return _1 == null || _2 == null || _3 == null || _4 == null || _5 == null || _6 == null || _7 == null || _8 == null || _9 == null;
        }

        /**
         * Checks if all elements in this tuple are {@code null}.
         *
         * <p>This method returns {@code true} only when every single element (_1 through _9) is {@code null}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t1 =
         *     Tuple.of(null, null, null, null, null, null, null, null, null);
         * boolean allNull = t1.allNull();   // returns true
         *
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t2 =
         *     Tuple.of("A", null, null, null, null, null, null, null, null);
         * boolean allNull2 = t2.allNull();   // returns false
         * }</pre>
         *
         * @return {@code true} if all 9 elements are {@code null}, {@code false} otherwise.
         */
        @Override
        public boolean allNull() {
            return _1 == null && _2 == null && _3 == null && _4 == null && _5 == null && _6 == null && _7 == null && _8 == null && _9 == null;
        }

        /**
         * Checks if this tuple contains the specified value.
         *
         * <p>The comparison uses {@code N.equals()}, which handles {@code null} values correctly.
         * The method checks each element in order (_1 through _9) and returns true
         * as soon as a matching element is found.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t =
         *     Tuple.of("A", 1, 2.0, true, 'X', 100L, 3.14f, (short)5, (byte)10);
         *
         * boolean found1 = t.contains("A");   // returns true
         * boolean found2 = t.contains(100L);  // returns true
         * boolean found3 = t.contains("B");   // returns false
         * boolean found4 = t.contains(null);  // returns false
         * }</pre>
         *
         * @param valueToFind the value to search for, may be {@code null}.
         * @return {@code true} if any element equals the specified value, {@code false} otherwise.
         */
        @Override
        public boolean contains(final Object valueToFind) {
            return N.equals(_1, valueToFind) || N.equals(_2, valueToFind) || N.equals(_3, valueToFind) || N.equals(_4, valueToFind) || N.equals(_5, valueToFind)
                    || N.equals(_6, valueToFind) || N.equals(_7, valueToFind) || N.equals(_8, valueToFind) || N.equals(_9, valueToFind);
        }

        /**
         * Returns a new array containing all elements of this tuple in order.
         *
         * <p>The returned array is always a new Object array of length 9, containing
         * the elements in positions _1 through _9. Modifications to the returned array
         * do not affect the tuple.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t =
         *     Tuple.of("A", 1, 2.0, true, 'X', 100L, 3.14f, (short)5, (byte)10);
         *
         * Object[] array = t.toArray();
         * // array = ["A", 1, 2.0, true, 'X', 100L, 3.14f, 5, 10]
         * }</pre>
         *
         * @return a new Object array containing all 9 elements in order.
         */
        @Override
        public Object[] toArray() {
            return new Object[] { _1, _2, _3, _4, _5, _6, _7, _8, _9 };
        }

        /**
         * Returns an array containing all elements of this tuple, using the provided array if possible.
         *
         * <p>If the provided array has a length of at least 9, it is filled with the tuple elements
         * at indexes 0..8 and returned; any positions beyond index 8 are left unchanged.
         * If the array is smaller than 9, a new array of the same runtime type with length 9 is created.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @SuppressWarnings("deprecation")
         * Tuple9<String, String, String, String, String, String, String, String, String> t =
         *     Tuple.of("A", "B", "C", "D", "E", "F", "G", "H", "I");
         *
         * // Using a smaller array - new array created
         * String[] small = new String[5];
         * String[] result1 = t.toArray(small);   // new String[9] array created
         *
         * // Using exact size array
         * String[] exact = new String[9];
         * String[] result2 = t.toArray(exact);   // same array returned
         *
         * // Using larger array
         * String[] large = new String[12];
         * String[] result3 = t.toArray(large);   // same array used, indexes 9..11 unchanged
         * }</pre>
         *
         * @param <A> the component type of the array.
         * @param a the array to fill, or whose runtime type to use for creating a new array.
         * @return an array containing all 9 elements of this tuple.
         * @throws NullPointerException if the specified array is {@code null}.
         * @throws ArrayStoreException if any tuple element cannot be stored in the array due to type mismatch.
         */
        @Override
        public <A> A[] toArray(A[] a) throws NullPointerException, ArrayStoreException {
            if (a.length < 9) {
                a = N.newArray(a.getClass().getComponentType(), 9);
            }

            final Object[] result = a;
            result[0] = _1;
            result[1] = _2;
            result[2] = _3;
            result[3] = _4;
            result[4] = _5;
            result[5] = _6;
            result[6] = _7;
            result[7] = _8;
            result[8] = _9;

            return a;
        }

        /**
         * Creates a new Tuple9 with the elements in reversed order.
         *
         * <p>The first element becomes the last, the second becomes
         * the second-to-last, and so on. The original tuple remains unchanged.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t =
         *     Tuple.of("A", 1, 2.0, true, 'X', 100L, 3.14f, (short)5, (byte)10);
         *
         * Tuple9<Byte, Short, Float, Long, Character, Boolean, Double, Integer, String> reversed =
         *     t.reversed();
         * // reversed = ((byte)10, (short)5, 3.14f, 100L, 'X', true, 2.0, 1, "A")
         * }</pre>
         *
         * @return a new Tuple9 with elements in reversed order.
         */
        public Tuple9<T9, T8, T7, T6, T5, T4, T3, T2, T1> reversed() {
            return new Tuple9<>(_9, _8, _7, _6, _5, _4, _3, _2, _1);
        }

        /**
         * Performs the given action for each element of this tuple in order.
         *
         * <p>The consumer is called once for each element, from _1 through _9 in sequence.
         * Each element is passed to the consumer as an Object, regardless of its actual type.
         * The consumer must handle any type casting if needed.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t =
         *     Tuple.of("A", 1, 2.0, true, 'X', 100L, 3.14f, (short)5, (byte)10);
         *
         * // Print each element
         * t.forEach(System.out::println);
         *
         * // Collect elements into a list
         * List<Object> list = new ArrayList<>();
         * t.forEach(list::add);
         *
         * // Count non-null elements
         * AtomicInteger count = new AtomicInteger();
         * t.forEach(e -> { if (e != null) count.incrementAndGet(); });
         * }</pre>
         *
         * @param <E> the type of exception that the consumer may throw.
         * @param consumer the action to perform on each element.
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         * @throws E if the consumer throws an exception.
         */
        @Override
        public <E extends Exception> void forEach(final Throwables.Consumer<? super Object, E> consumer) throws IllegalArgumentException, E {
            N.checkArgNotNull(consumer, cs.consumer);

            consumer.accept(_1);
            consumer.accept(_2);
            consumer.accept(_3);
            consumer.accept(_4);
            consumer.accept(_5);
            consumer.accept(_6);
            consumer.accept(_7);
            consumer.accept(_8);
            consumer.accept(_9);
        }

        /**
         * Returns a hash code value for this tuple.
         *
         * <p>The hash code is computed using all 9 elements. The calculation uses a standard
         * polynomial hash formula with prime number 31, and handles {@code null} values correctly
         * through {@code N.hashCode()}.</p>
         *
         * <p>The hash code is consistent with equals(): two tuples that are equal according
         * to equals() will have the same hash code.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t1 =
         *     Tuple.of("A", 1, 2.0, true, 'X', 100L, 3.14f, (short)5, (byte)10);
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t2 =
         *     Tuple.of("A", 1, 2.0, true, 'X', 100L, 3.14f, (short)5, (byte)10);
         *
         * assert t1.hashCode() == t2.hashCode();   // same elements = same hash code
         * }</pre>
         *
         * @return the hash code value for this tuple.
         */
        @Override
        public int hashCode() {
            final int prime = 31;
            int result = 1;
            result = prime * result + N.hashCode(_1);
            result = prime * result + N.hashCode(_2);
            result = prime * result + N.hashCode(_3);
            result = prime * result + N.hashCode(_4);
            result = prime * result + N.hashCode(_5);
            result = prime * result + N.hashCode(_6);
            result = prime * result + N.hashCode(_7);
            result = prime * result + N.hashCode(_8);
            return prime * result + N.hashCode(_9);
        }

        /**
         * Compares this tuple to the specified object for equality.
         *
         * <p>Two Tuple9 instances are considered equal if and only if all 9 corresponding
         * elements are equal according to {@code N.equals()} (which handles {@code null} values correctly).
         * The comparison is type-safe: the object must be exactly a Tuple9 instance.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t1 =
         *     Tuple.of("A", 1, 2.0, true, 'X', 100L, 3.14f, (short)5, (byte)10);
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t2 =
         *     Tuple.of("A", 1, 2.0, true, 'X', 100L, 3.14f, (short)5, (byte)10);
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t3 =
         *     Tuple.of("B", 1, 2.0, true, 'X', 100L, 3.14f, (short)5, (byte)10);
         *
         * assert t1.equals(t2);              // returns true - all elements equal
         * assert !t1.equals(t3);             // returns false - first element differs
         * assert !t1.equals("not a tuple");  // returns false - different type
         * }</pre>
         *
         * @param obj the object to compare with this tuple.
         * @return {@code true} if the specified object is a Tuple9 with all elements equal to this tuple's elements.
         */
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof Tuple9<?, ?, ?, ?, ?, ?, ?, ?, ?> other) {
                return N.equals(_1, other._1) && N.equals(_2, other._2) && N.equals(_3, other._3) && N.equals(_4, other._4) && N.equals(_5, other._5)
                        && N.equals(_6, other._6) && N.equals(_7, other._7) && N.equals(_8, other._8) && N.equals(_9, other._9);
            }

            return false;
        }

        /**
         * Returns a string representation of this tuple.
         *
         * <p>The string representation consists of the 9 elements enclosed in parentheses
         * and separated by commas and spaces. Each element is converted to string using
         * {@code N.toString()}, which handles {@code null} values by returning "null".</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t =
         *     Tuple.of("A", 1, 2.0, true, 'X', 100L, 3.14f, (short)5, (byte)10);
         *
         * String str = t.toString();
         * // Returns: "(A, 1, 2.0, true, X, 100, 3.14, 5, 10)"
         *
         * @SuppressWarnings("deprecation")
         * Tuple9<String, Integer, Double, Boolean, Character, Long, Float, Short, Byte> t2 =
         *     Tuple.of("A", null, 2.0, true, null, 100L, 3.14f, null, (byte)10);
         *
         * String str2 = t2.toString();
         * // Returns: "(A, null, 2.0, true, null, 100, 3.14, null, 10)"
         * }</pre>
         *
         * @return a string representation of this tuple in the format "(e1, e2, e3, e4, e5, e6, e7, e8, e9)".
         */
        @Override
        public String toString() {
            return "(" + N.toString(_1) + ", " + N.toString(_2) + ", " + N.toString(_3) + ", " + N.toString(_4) + ", " + N.toString(_5) + ", " + N.toString(_6)
                    + ", " + N.toString(_7) + ", " + N.toString(_8) + ", " + N.toString(_9) + ")";
        }
    }
}
