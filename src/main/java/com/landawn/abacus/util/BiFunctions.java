/*
 * Copyright (c) 2026, Haiyang Li.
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
import java.util.Map;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SequentialOnly;
import com.landawn.abacus.annotation.Stateful;
import com.landawn.abacus.util.function.BiFunction;
import com.landawn.abacus.util.function.IntBiObjFunction;

/**
 * Utility class providing various BiFunction implementations and factory methods.
 * This class contains predefined BiFunctions for common collection and map operations.
 *
 * <p>This class is a top-level sibling of {@link Fn} (formerly nested as {@code Fn.BiFunctions}),
 * not a nested type. Use {@link Fn} for the general functional-interface factory and {@link Fnn}
 * for {@link Throwables} variants that can declare checked exceptions. For one-argument functions
 * see {@link Functions}; for three-argument functions see {@link TriFunctions}; for two-argument
 * operators that return the same type see {@link BinaryOperators}.</p>
 *
 * <p>Note: the former {@code Fn.BiFunctions.ofAddAlll()} and {@code Fn.BiFunctions.ofRemoveAlll()}
 * factories for {@link PrimitiveList} have been removed. {@code PrimitiveList} is not a
 * {@link Collection}, so {@code ofAddAll()} / {@code ofRemoveAll()} cannot stand in for them;
 * use a typed lambda instead, for example one that calls {@code a.addAll(b)} (or
 * {@code a.removeAll(b)}) and then returns {@code a}.</p>
 *
 * @see Fn
 * @see Fnn
 * @see Functions
 * @see TriFunctions
 * @see BinaryOperators
 * @see BiConsumers
 * @see BiPredicates
 */
public final class BiFunctions {

    /** The Constant RETURN_FIRST. */
    private static final BiFunction<Object, Object, Object> RETURN_FIRST = (t, u) -> t;

    /** The Constant RETURN_SECOND. */
    private static final BiFunction<Object, Object, Object> RETURN_SECOND = (t, u) -> u;

    /** The Constant ADD. */
    private static final BiFunction<Collection<Object>, Object, Collection<Object>> ADD = (t, u) -> {
        t.add(u);
        return t;
    };

    /** The Constant ADD_ALL. */
    private static final BiFunction<Collection<Object>, Collection<Object>, Collection<Object>> ADD_ALL = (t, u) -> {
        t.addAll(u);
        return t;
    };

    /** The Constant REMOVE. */
    private static final BiFunction<Collection<Object>, Object, Collection<Object>> REMOVE = (t, u) -> {
        t.remove(u);
        return t;
    };

    /** The Constant REMOVE_ALL. */
    private static final BiFunction<Collection<Object>, Collection<Object>, Collection<Object>> REMOVE_ALL = (t, u) -> {
        t.removeAll(u);
        return t;
    };

    /** The Constant PUT. */
    private static final BiFunction<Map<Object, Object>, Map.Entry<Object, Object>, Map<Object, Object>> PUT = (t, u) -> {
        t.put(u.getKey(), u.getValue());
        return t;
    };

    /** The Constant PUT_ALL. */
    private static final BiFunction<Map<Object, Object>, Map<Object, Object>, Map<Object, Object>> PUT_ALL = (t, u) -> {
        t.putAll(u);
        return t;
    };

    /** The Constant REMOVE_BY_KEY. */
    private static final BiFunction<Map<Object, Object>, Object, Map<Object, Object>> REMOVE_BY_KEY = (t, u) -> {
        t.remove(u);
        return t;
    };

    /** The Constant MERGE. */
    private static final BiFunction<Joiner, Joiner, Joiner> MERGE = Joiner::merge;

    /** The Constant APPEND. */
    private static final BiFunction<StringBuilder, Object, StringBuilder> APPEND = StringBuilder::append;

    private BiFunctions() {
    }

    /**
     * Returns a BiFunction that always returns the first argument.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiFunctions.selectFirst().apply("first","second");  // returns "first"
     * BiFunctions.selectFirst().apply(1,2);               // returns 1
     * }</pre>
     *
     * @param <T> the type of the first argument and result
     * @param <U> the type of the second argument
     * @return a BiFunction that returns the first argument
     */
    @SuppressWarnings("unchecked")
    public static <T, U> BiFunction<T, U, T> selectFirst() {
        return (BiFunction<T, U, T>) RETURN_FIRST;
    }

    /**
     * Returns a BiFunction that always returns the second argument.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiFunctions.selectSecond().apply("first","second");  // returns "second"
     * BiFunctions.selectSecond().apply(1,2);               // returns 2
     * }</pre>
     *
     * @param <T> the type of the first argument
     * @param <U> the type of the second argument and result
     * @return a BiFunction that returns the second argument
     */
    @SuppressWarnings("unchecked")
    public static <T, U> BiFunction<T, U, U> selectSecond() {
        return (BiFunction<T, U, U>) RETURN_SECOND;
    }

    /**
     * Returns a BiFunction that adds an element to a collection and returns the collection.
     * The BiFunction calls {@link Collection#add(Object)} and returns the modified collection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiFunctions.<String, java.util.List<String>>ofAdd().apply(new java.util.ArrayList<>(java.util.List.of("a")), "b");        // adds "b", returns the list
     * }</pre>
     *
     * @param <T> the type of element to add
     * @param <C> the type of collection
     * @return a BiFunction that adds the second argument to the first argument collection and returns the collection
     */
    @SuppressWarnings("unchecked")
    public static <T, C extends Collection<? super T>> BiFunction<C, T, C> ofAdd() {
        return (BiFunction<C, T, C>) ADD;
    }

    /**
     * Returns a BiFunction that adds all elements from one collection to another and returns the target collection.
     * The BiFunction calls {@link Collection#addAll(Collection)} and returns the modified collection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiFunctions.<String, java.util.List<String>>ofAddAll().apply(new java.util.ArrayList<>(java.util.List.of("a")), new java.util.ArrayList<>(java.util.List.of("b")));   // adds all, returns the first list
     * }</pre>
     *
     * @param <T> the type of elements in the collections
     * @param <C> the type of collection
     * @return a BiFunction that adds all elements from the second collection to the first and returns the first collection
     */
    @SuppressWarnings("unchecked")
    public static <T, C extends Collection<T>> BiFunction<C, C, C> ofAddAll() {
        return (BiFunction<C, C, C>) ADD_ALL;
    }

    /**
     * Returns a BiFunction that removes an element from a collection and returns the collection.
     * The BiFunction calls {@link Collection#remove(Object)} and returns the modified collection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiFunctions.<String, java.util.List<String>>ofRemove().apply(new java.util.ArrayList<>(java.util.List.of("a", "b")), "a");   // removes "a", returns the list
     * }</pre>
     *
     * @param <T> the type of element to remove
     * @param <C> the type of collection
     * @return a BiFunction that removes the second argument from the first argument collection and returns the collection
     */
    @SuppressWarnings("unchecked")
    public static <T, C extends Collection<? super T>> BiFunction<C, T, C> ofRemove() {
        return (BiFunction<C, T, C>) REMOVE;
    }

    /**
     * Returns a BiFunction that removes all elements of one collection from another and returns the target collection.
     * The BiFunction calls {@link Collection#removeAll(Collection)} and returns the modified collection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiFunctions.<String, java.util.List<String>>ofRemoveAll().apply(new java.util.ArrayList<>(java.util.List.of("a", "b")), new java.util.ArrayList<>(java.util.List.of("a")));   // removes all, returns the first list
     * }</pre>
     *
     * @param <T> the type of elements in the collections
     * @param <C> the type of collection
     * @return a BiFunction that removes all elements in the second collection from the first and returns the first collection
     */
    @SuppressWarnings("unchecked")
    public static <T, C extends Collection<T>> BiFunction<C, C, C> ofRemoveAll() {
        return (BiFunction<C, C, C>) REMOVE_ALL;
    }

    /**
     * Returns a BiFunction that puts a {@link Map.Entry} into a {@link Map} and returns the map.
     * The BiFunction extracts the key and value from the entry, puts them into the map via {@link Map#put(Object, Object)}, and returns the map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiFunctions.<String, Integer, java.util.Map<String, Integer>, java.util.Map.Entry<String, Integer>>ofPut().apply(new java.util.HashMap<>(), java.util.Map.entry("k", 1));   // returns the map after the put
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map
     * @param <V> the type of mapped values
     * @param <M> the type of map
     * @param <E> the type of map entry
     * @return a BiFunction that puts the entry into the map and returns the map
     */
    @SuppressWarnings("unchecked")
    public static <K, V, M extends Map<K, V>, E extends Map.Entry<K, V>> BiFunction<M, E, M> ofPut() {
        return (BiFunction<M, E, M>) PUT;
    }

    /**
     * Returns a BiFunction that puts all entries from one map into another and returns the target map.
     * The BiFunction calls {@link Map#putAll(Map)} and returns the modified map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiFunctions.<String, Integer, java.util.Map<String, Integer>>ofPutAll().apply(new java.util.HashMap<>(java.util.Map.of("k", 1)), java.util.Map.of("m", 2));   // returns the first map after putting all
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map
     * @param <V> the type of mapped values
     * @param <M> the type of map
     * @return a BiFunction that puts all entries from the second map into the first and returns the first map
     */
    @SuppressWarnings("unchecked")
    public static <K, V, M extends Map<K, V>> BiFunction<M, M, M> ofPutAll() {
        return (BiFunction<M, M, M>) PUT_ALL;
    }

    /**
     * Returns a BiFunction that removes an entry from a map by key and returns the map.
     * The BiFunction calls {@link Map#remove(Object)} and returns the modified map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiFunctions.<String, Integer, java.util.Map<String, Integer>>ofRemoveByKey().apply(new java.util.HashMap<>(java.util.Map.of("k", 1)), "k");   // removes by key, returns the map
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map
     * @param <V> the type of mapped values
     * @param <M> the type of map
     * @return a BiFunction that removes the entry with the given key from the map and returns the map
     */
    @SuppressWarnings("unchecked")
    public static <K, V, M extends Map<K, V>> BiFunction<M, K, M> ofRemoveByKey() {
        return (BiFunction<M, K, M>) REMOVE_BY_KEY;
    }

    /**
     * Returns a BiFunction that merges two Joiner instances and returns the result.
     * The BiFunction calls {@link Joiner#merge(Joiner)} and returns the merged Joiner.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiFunctions.ofMerge().apply(Joiner.with(",").append("a"), Joiner.with(",").append("b"));   // returns the merged Joiner
     * }</pre>
     *
     * @return a BiFunction that merges the second Joiner into the first and returns the result
     */
    public static BiFunction<Joiner, Joiner, Joiner> ofMerge() {
        return MERGE;
    }

    /**
     * Returns a BiFunction that appends an object to a StringBuilder and returns the StringBuilder.
     * The BiFunction calls {@link StringBuilder#append(Object)} and returns the modified StringBuilder.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiFunctions.<String>ofAppend().apply(new StringBuilder("a"), "hello");   // returns the StringBuilder after appending
     * }</pre>
     *
     * @param <T> the type of object to append
     * @return a BiFunction that appends the second argument to the first argument StringBuilder and returns the StringBuilder
     */
    @SuppressWarnings("unchecked")
    public static <T> BiFunction<StringBuilder, T, StringBuilder> ofAppend() {
        return (BiFunction<StringBuilder, T, StringBuilder>) APPEND;
    }

    /**
     * Returns a stateful BiFunction that applies a function based on element index position.
     * The function maintains an internal counter that increments with each apply call, starting from 0.
     *
     * <p><b>Important:</b> This method is marked as {@code @Beta}, {@code @SequentialOnly}, and {@code @Stateful},
     * indicating it should not be saved, cached for reuse, or used in parallel streams. Each invocation
     * creates a new instance with its own independent counter starting at 0.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create indexed pairs from two lists
     * List<String> names = Arrays.asList("Alice", "Bob", "Charlie");
     * List<Integer> ages = Arrays.asList(25, 30, 35);
     *
     * BiFunction<String, Integer, String> indexedFormatter =
     *     BiFunctions.indexed((idx, name, age) ->
     *         String.format("[%d] %s is %d years old", idx, name, age));
     *
     * // Apply to pairs - index increments with each call
     * System.out.println(indexedFormatter.apply(names.get(0), ages.get(0)));
     * // Output: "[0] Alice is 25 years old"
     * System.out.println(indexedFormatter.apply(names.get(1), ages.get(1)));
     * // Output: "[1] Bob is 30 years old"
     * }</pre>
     *
     * <p>The returned callback uses indices from zero through {@link Integer#MAX_VALUE}. Later calls
     * throw {@link ArithmeticException} without invoking user code. An invocation consumes its index
     * even when user code throws.</p>
     *
     * @param <T> the type of the first argument to the function
     * @param <U> the type of the second argument to the function
     * @param <R> the type of the result of the function
     * @param function the IntBiObjFunction that accepts an index and two elements and produces a result
     * @return a stateful BiFunction that applies the given IntBiObjFunction with an incrementing index
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     */
    @Beta
    @SequentialOnly
    @Stateful
    public static <T, U, R> BiFunction<T, U, R> indexed(final IntBiObjFunction<? super T, ? super U, ? extends R> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return new BiFunction<>() {
            private long idx;

            /**
             * {@inheritDoc}
             * @throws ArithmeticException if all nonnegative {@code int} indices have already been used by prior invocations
             */
            @Override
            public R apply(final T t, final U u) throws ArithmeticException {
                // Keep exhaustion representable and reject before invoking user code.
                if (idx > Integer.MAX_VALUE) {
                    throw new ArithmeticException("Index exceeds Integer.MAX_VALUE");
                }

                return function.apply((int) idx++, t, u);
            }
        };
    }
}
