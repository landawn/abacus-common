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

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SequentialOnly;
import com.landawn.abacus.annotation.Stateful;
import com.landawn.abacus.util.function.IntObjPredicate;
import com.landawn.abacus.util.function.Predicate;

/**
 * Utility class providing various Predicate implementations and factory methods.
 * This class contains methods for creating stateful, indexed, and specialized predicates.
 *
 * <p>This class is a top-level sibling of {@link Fn} (formerly nested as {@code Fn.Predicates}),
 * not a nested type. Use {@link Fn} for the general functional-interface factory and {@link Fnn}
 * for {@link Throwables} variants that can declare checked exceptions. For two-argument predicates
 * see {@link BiPredicates}; for three-argument predicates see {@link TriPredicates}.</p>
 *
 * @see Fn
 * @see Fnn
 * @see BiPredicates
 * @see TriPredicates
 * @see Consumers
 * @see Functions
 */
public final class Predicates {
    // A shared package sentinel can itself arrive as a real key. Keep this null encoding private.
    private static final Object NULL_KEY = new Object();

    private Predicates() {
    }

    /**
     * Returns a stateful Predicate that tests elements based on their index position.
     * The predicate maintains an internal counter that increments with each test, starting from 0.
     * This method is marked as {@code @Beta}, {@code @SequentialOnly}, and {@code @Stateful}, indicating it should not be saved, cached for reuse, or used in parallel streams.
     * Each invocation creates a new instance with its own independent counter starting at 0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Predicate<String> firstTwo = Predicates.indexed((i, s) -> i < 2);
     * firstTwo.test("a");  // returns true (index 0 < 2)
     * firstTwo.test("b");  // returns true (index 1 < 2)
     * firstTwo.test("c");  // returns false (index 2 is not < 2)
     * }</pre>
     *
     * <p>The returned callback uses indices from zero through {@link Integer#MAX_VALUE}. Later calls
     * throw {@link ArithmeticException} without invoking user code. An invocation consumes its index
     * even when user code throws.</p>
     *
     * @param <T> the type of the input to the predicate
     * @param predicate the IntObjPredicate that accepts an index and element for testing
     * @return a stateful Predicate that applies the given IntObjPredicate with an incrementing index
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Beta
    @SequentialOnly
    @Stateful
    public static <T> Predicate<T> indexed(final IntObjPredicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return new Predicate<>() {
            private long idx;

            /**
             * {@inheritDoc}
             * @throws ArithmeticException if the next zero-based invocation index exceeds {@link Integer#MAX_VALUE}
             */
            @Override
            public boolean test(final T t) throws ArithmeticException {
                // Keep exhaustion representable and reject before invoking user code.
                if (idx > Integer.MAX_VALUE) {
                    throw new ArithmeticException("Index exceeds Integer.MAX_VALUE");
                }

                return predicate.test((int) idx++, t);
            }
        };
    }

    /**
     * Accepts the first occurrence of each value, including {@code null}. The predicate retains each
     * distinct value in a hash set. Create a fresh predicate for each sequential traversal.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Predicate<String> p = Predicates.distinct();
     * p.test("a");  // returns true (new)
     * p.test("a");  // returns false (seen)
     * p.test("b");  // returns true (new)
     * }</pre>
     *
     * @param <T> the type of the input to the predicate
     * @return a stateful Predicate that returns {@code true} for first occurrence of each distinct element
     */
    @Beta
    @SequentialOnly
    @Stateful
    public static <T> Predicate<T> distinct() {
        return new Predicate<>() {
            private final Set<Object> set = N.newHashSet();

            @Override
            public boolean test(final T value) {
                return set.add(value);
            }
        };
    }

    /**
     * Accepts the first element for each key, including a {@code null} key. The predicate retains each
     * distinct key in a hash set. Create a fresh predicate for each sequential traversal.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * record Person(String name) {}
     * Predicate<Person> p = Predicates.distinctBy(Person::name);
     * p.test(new Person("Alice"));  // returns true
     * p.test(new Person("Alice"));  // returns false
     * }</pre>
     *
     * @param <T> the type of the input to the predicate
     * @param mapper the function to extract the key for distinctness comparison
     * @return a stateful Predicate that returns {@code true} for elements with distinct mapped keys
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Beta
    @SequentialOnly
    @Stateful
    public static <T> Predicate<T> distinctBy(final java.util.function.Function<? super T, ?> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        return new Predicate<>() {
            private final Set<Object> set = N.newHashSet();

            @Override
            public boolean test(final T value) {
                return set.add(mapper.apply(value));
            }
        };
    }

    /**
     * Accepts each distinct value once, including {@code null}. Concurrent calls are safe. When equal
     * elements compete, whichever call registers its value first wins, regardless of encounter order.
     * The predicate retains the distinct values. Create a fresh predicate for each traversal.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Predicate<String> p = Predicates.concurrentDistinct();
     * p.test("a");  // returns true (thread-safe)
     * p.test("a");  // returns false
     * }</pre>
     *
     * @param <T> the type of the input to the predicate
     * @return a stateful thread-safe predicate accepting one occurrence of each distinct value
     */
    @Beta
    @Stateful
    public static <T> Predicate<T> concurrentDistinct() {
        return new Predicate<>() {
            private final Map<Object, Object> map = new ConcurrentHashMap<>();

            @Override
            public boolean test(final T value) {
                final Object key = value == null ? NULL_KEY : value;
                return map.putIfAbsent(key, NULL_KEY) == null;
            }
        };
    }

    /**
     * Accepts one element per distinct key, including a {@code null} key. Concurrent calls may invoke
     * the mapper simultaneously. Use a thread-safe mapper in parallel pipelines. Whichever call registers
     * a key first wins, regardless of encounter order. The predicate retains the distinct keys. Create a
     * fresh predicate for each traversal.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * record Person(String name) {}
     * Predicate<Person> p = Predicates.concurrentDistinctBy(Person::name);
     * p.test(new Person("Alice"));  // returns true (thread-safe)
     * p.test(new Person("Alice"));  // returns false
     * }</pre>
     *
     * @param <T> the type of the input to the predicate
     * @param mapper the function to extract the key for distinctness comparison
     * @return a stateful thread-safe Predicate that returns {@code true} for elements with distinct mapped keys
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Beta
    @Stateful
    public static <T> Predicate<T> concurrentDistinctBy(final java.util.function.Function<? super T, ?> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        return new Predicate<>() {
            private final Map<Object, Object> map = new ConcurrentHashMap<>();

            @Override
            public boolean test(final T value) {
                final Object key = mapper.apply(value);
                return map.putIfAbsent(key == null ? NULL_KEY : key, NULL_KEY) == null;
            }
        };
    }

    /**
     * Accepts the first element of each run of consecutive equal values. Only the previous element
     * is retained. Create a fresh predicate for each sequential traversal.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Predicate<String> p = Predicates.skipRepeats();
     * p.test("a");  // returns true
     * p.test("a");  // returns false (repeated)
     * p.test("b");  // returns true (different)
     * p.test("a");  // returns true (a new run)
     * }</pre>
     *
     * @param <T> the type of the input to the predicate
     * @return a stateful Predicate that returns {@code true} for elements different from their immediate predecessor
     */
    @Beta
    @SequentialOnly
    @Stateful
    public static <T> Predicate<T> skipRepeats() {
        return new Predicate<>() {
            private T previous;
            private boolean hasPrevious;

            @Override
            public boolean test(final T value) {
                final boolean res = !hasPrevious || !N.equals(value, previous);
                previous = value;
                hasPrevious = true;
                return res;
            }
        };
    }
}
