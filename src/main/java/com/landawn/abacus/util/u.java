/*
 * Copyright (c) 2019, Haiyang Li.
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
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.function.ByteSupplier;
import com.landawn.abacus.util.function.CharSupplier;
import com.landawn.abacus.util.function.FloatSupplier;
import com.landawn.abacus.util.function.ShortSupplier;
import com.landawn.abacus.util.stream.ByteStream;
import com.landawn.abacus.util.stream.CharStream;
import com.landawn.abacus.util.stream.DoubleStream;
import com.landawn.abacus.util.stream.FloatStream;
import com.landawn.abacus.util.stream.IntStream;
import com.landawn.abacus.util.stream.LongStream;
import com.landawn.abacus.util.stream.ShortStream;
import com.landawn.abacus.util.stream.Stream;

/**
 * A comprehensive utility class providing Optional and {@code Nullable} container implementations for all primitive
 * types and objects. This utility class serves as the central hub for optional value handling in functional
 * programming contexts. Its type-safe containers may be empty or contain a value (including an explicit
 * {@code null} in {@link Nullable}) and provide extensive functional operations, stream integration, and
 * null-safe transformations.
 *
 * <p>The class name "u" follows the pattern of short, memorable utility class names (similar to Arrays, Collections)
 * and provides a complete set of Optional implementations that extend beyond Java's standard Optional to include
 * all primitive types (boolean, char, byte, short, int, long, float, double) with consistent APIs and enhanced
 * functionality for functional programming patterns and stream processing.</p>
 *
 * <p><b>Key Features:</b></p>
 * <ul>
 *   <li><b>Complete Primitive Coverage:</b> Optional implementations that store every primitive type without boxing</li>
 *   <li><b>Functional Programming Support:</b> map, flatMap, filter, and other functional operations for all types</li>
 *   <li><b>Stream Integration:</b> Seamless conversion to streams for pipeline processing</li>
 *   <li><b>Type-Safe Transformations:</b> Cross-type mapping between different primitive types and objects</li>
 *   <li><b>Exception-Safe Operations:</b> Support for exception-throwing functional interfaces</li>
 *   <li><b>Structurally Immutable Design:</b> Container state cannot change after construction</li>
 *   <li><b>Null Safety:</b> Comprehensive {@code null} handling with explicit empty state representation</li>
 *   <li><b>Collection Conversion:</b> Direct conversion to various collection types with proper handling</li>
 * </ul>
 *
 * <p><b>Core Problem Solved:</b>
 * Java provides {@code OptionalInt}, {@code OptionalLong}, and {@code OptionalDouble}, but the other
 * primitive types still require a boxed {@code Optional<Wrapper>}. Boxing primitive values:</p>
 * <ul>
 *   <li>Creates unnecessary object allocation overhead</li>
 *   <li>Reduces performance in primitive-heavy computations</li>
 *   <li>Lacks type-specific operations for primitive types</li>
 *   <li>Forces developers to use wrapper types or {@code null} sentinels instead of primitives</li>
 * </ul>
 * <p>This class solves these issues by providing dedicated Optional implementations for each primitive type
 * with optimized performance and type-specific operations.</p>
 *
 * <p><b>Available Optional Types:</b></p>
 * <ul>
 *   <li><b>{@code OptionalBoolean}:</b> Container for boolean values with logical operations</li>
 *   <li><b>{@code OptionalChar}:</b> Container for character values with character-specific operations</li>
 *   <li><b>{@code OptionalByte}:</b> Container for byte values with numeric operations</li>
 *   <li><b>{@code OptionalShort}:</b> Container for short values with numeric operations</li>
 *   <li><b>{@code OptionalInt}:</b> Container for int values with enhanced numeric operations</li>
 *   <li><b>{@code OptionalLong}:</b> Container for long values with enhanced numeric operations</li>
 *   <li><b>{@code OptionalFloat}:</b> Container for float values with floating-point operations</li>
 *   <li><b>{@code OptionalDouble}:</b> Container for double values with enhanced floating-point operations</li>
 *   <li><b>{@code Optional<T>}:</b> Enhanced object container with additional functional operations</li>
 *   <li><b>{@code Nullable<T>}:</b> Specialized container allowing explicit {@code null} value storage</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b></p>
 * <ul>
 *   <li><b>Safe Primitive Operations:</b> Handling potentially absent primitive values without boxing</li>
 *   <li><b>Stream Processing:</b> Optional values in stream pipelines with type safety</li>
 *   <li><b>Configuration Values:</b> Optional configuration parameters with default fallbacks</li>
 *   <li><b>Database Operations:</b> Handling {@code nullable} database fields with type safety</li>
 *   <li><b>API Responses:</b> Optional fields in API responses with proper {@code null} handling</li>
 *   <li><b>Mathematical Computations:</b> Safe division, square root, and other operations that may fail</li>
 *   <li><b>Resource Management:</b> Optional resource availability with safe access patterns</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Boolean optional operations
 * OptionalBoolean maybeFlag = OptionalBoolean.of(true);
 * OptionalBoolean result = maybeFlag
 *     .filter(b -> b == true)
 *     .map(b -> !b);   // returns OptionalBoolean with false
 *
 * // Integer optional with mathematical operations
 * OptionalInt score = OptionalInt.of(85);
 * OptionalDouble percentage = score
 *     .filter(s -> s >= 0 && s <= 100)
 *     .mapToDouble(s -> s / 100.0);
 *
 * // Chaining optional operations
 * OptionalDouble safeDivision = OptionalDouble.of(10.0)
 *     .flatMap(dividend -> OptionalDouble.of(2.0)
 *         .filter(divisor -> divisor != 0.0)
 *         .map(divisor -> dividend / divisor));
 *
 * // Stream integration
 * IntStream values = OptionalInt.of(42).stream()
 *     .map(i -> i * 2);
 *
 * // Cross-type transformations
 * OptionalChar letter = OptionalInt.of(65)
 *     .mapToChar(i -> (char) i.intValue());   // returns OptionalChar with 'A'
 *
 * // Exception-safe operations
 * OptionalInt parsed = OptionalInt.empty()
 *     .or(() -> {
 *         try {
 *             return OptionalInt.of(Integer.parseInt("123"));
 *         } catch (NumberFormatException e) {
 *             return OptionalInt.empty();
 *         }
 *     });
 *
 * // Collection conversion
 * List<Integer> list = OptionalInt.of(42).toList();     // returns [42]
 * Set<Boolean> set = OptionalBoolean.of(true).toSet();  // returns [true]
 * }</pre>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li>Primitive optionals: Values are stored without boxing; operations that expose boxed collections,
 *       object streams, or object-typed callbacks may still box</li>
 *   <li>Memory footprint: Minimal - typically one boolean flag and one primitive value</li>
 *   <li>Operation costs: O(1) container work for get, isPresent, map, and filter,
 *       plus the time taken by any supplied callback</li>
 *   <li>Stream conversion: O(1) for single-element or empty stream creation</li>
 * </ul>
 *
 * <p><b>Thread Safety:</b></p>
 * <ul>
 *   <li><b>Immutable Container State:</b> Each container contains only final fields</li>
 *   <li><b>Primitive Containers:</b> Primitive optional instances are safe to share between threads</li>
 *   <li><b>Object Containers:</b> Sharing an {@code Optional<T>} or {@code Nullable<T>} is only as safe as
 *       sharing the contained value and the callbacks supplied to its methods</li>
 * </ul>
 *
 * <p><b>Functional Programming Support:</b>
 * Each Optional type provides comprehensive functional programming operations:</p>
 * <ul>
 *   <li><b>Filtering:</b> {@code filter()} with type-specific predicates</li>
 *   <li><b>Mapping:</b> {@code map()} for same-type transformations</li>
 *   <li><b>Cross-Type Mapping:</b> {@code mapToInt()}, {@code mapToDouble()}, {@code mapToObj()}, etc.</li>
 *   <li><b>Flat Mapping:</b> {@code flatMap()} for optional-returning transformations</li>
 *   <li><b>Conditional Actions:</b> {@code ifPresent()}, {@code ifPresentOrElse()}</li>
 *   <li><b>Alternative Values:</b> {@code or()}, {@code orElse()}, {@code orElseGet()}, {@code orElseThrow()}</li>
 * </ul>
 *
 * <p><b>Exception Handling Integration:</b></p>
 * <ul>
 *   <li><b>Throwables Support:</b> Mapping, filtering, and conditional methods accept exception-throwing interfaces where declared</li>
 *   <li><b>Type-Safe Exceptions:</b> Generic exception types provide compile-time safety</li>
 *   <li><b>Exception Propagation:</b> Exceptions are properly propagated through functional chains</li>
 *   <li><b>Checked Exceptions:</b> Callback exception types are propagated through generic method signatures</li>
 * </ul>
 *
 * <p><b>Stream Integration:</b></p>
 * <ul>
 *   <li><b>Direct Conversion:</b> {@code stream()} method for immediate stream creation</li>
 *   <li><b>Type-Specific Streams:</b> Returns appropriate stream type (IntStream, DoubleStream, etc.)</li>
 *   <li><b>Empty Handling:</b> Empty optionals produce empty streams</li>
 *   <li><b>Pipeline Compatibility:</b> Seamless integration with stream processing pipelines</li>
 * </ul>
 *
 * <p><b>Collection Conversion:</b></p>
 * <ul>
 *   <li><b>Standard Collections:</b> {@code toList()}, {@code toSet()} for mutable collections</li>
 *   <li><b>Immutable Collections:</b> {@code toImmutableList()}, {@code toImmutableSet()} for immutable variants</li>
 *   <li><b>Proper Sizing:</b> Collections are properly sized (empty or single-element)</li>
 *   <li><b>Type Safety:</b> Collections maintain proper generic types</li>
 * </ul>
 *
 * <p><b>Cross-Type Transformations:</b></p>
 * <ul>
 *   <li><b>From {@code Optional}/{@code Nullable}:</b> a complete set - {@code mapToBoolean()},
 *       {@code mapToChar()}, {@code mapToByte()}, {@code mapToShort()}, {@code mapToInt()},
 *       {@code mapToLong()}, {@code mapToFloat()}, {@code mapToDouble()}</li>
 *   <li><b>Between primitive optionals:</b> a deliberately partial set, not every pair. Each primitive
 *       optional converts to its own type via {@code map()} and to an object via {@code mapToObj()};
 *       beyond that only selected targets exist (for example {@code OptionalByte} and
 *       {@code OptionalShort} offer {@code mapToInt()} only, and no primitive optional offers
 *       {@code mapToByte()} or {@code mapToShort()}). Consult the individual class for what it
 *       provides, or route through {@code boxed()} / {@code mapToObj()}</li>
 *   <li><b>Object Mapping:</b> from primitives to objects via {@code mapToObj()} (a {@code null}
 *       result yields an empty {@code Optional}) and back via {@code Optional.mapToXxx()}</li>
 * </ul>
 *
 * <p><b>Null Safety Features:</b></p>
 * <ul>
 *   <li><b>Explicit Empty State:</b> Clear distinction between empty and null</li>
 *   <li><b>Null-Safe Factories:</b> {@code ofNullable()} methods handle {@code null} inputs gracefully</li>
 *   <li><b>Safe Unwrapping:</b> {@code orElse()} and related methods provide safe value extraction</li>
 *   <li><b>Nullable Variant:</b> Separate {@code Nullable} type for cases where {@code null} values are meaningful</li>
 * </ul>
 *
 * <p><b>Comparison and Equality:</b></p>
 * <ul>
 *   <li><b>Value-Based Equality:</b> Equality based on presence and value comparison</li>
 *   <li><b>Consistent Hashing:</b> Hash codes consistent with equals() implementation</li>
 *   <li><b>Natural Ordering:</b> Primitive optional implementations use empty-first ordering; object
 *       {@code Optional} and {@code Nullable} do not implement {@link Comparable}</li>
 *   <li><b>Type Safety:</b> Comparison only between same Optional types</li>
 * </ul>
 *
 * <p><b>Best Practices:</b></p>
 * <ul>
 *   <li>Use primitive optionals instead of Optional&lt;Wrapper&gt; for better performance</li>
 *   <li>Prefer functional operations (map, filter) over imperative isPresent() checks</li>
 *   <li>Use appropriate orElse methods to provide meaningful default values</li>
 *   <li>Chain operations functionally rather than nested isPresent() calls</li>
 *   <li>Consider using {@code Nullable} when {@code null} is a meaningful value rather than absence</li>
 * </ul>
 *
 * <p><b>Error Handling:</b></p>
 * <ul>
 *   <li>Throws {@link NoSuchElementException} when accessing absent values via {@code get()}</li>
 *   <li>Null callback handling and exception types are documented by individual methods</li>
 *   <li>Provides safe alternatives to exception-throwing operations</li>
 *   <li>Clear error messages for debugging absent value access</li>
 * </ul>
 *
 * <p><b>Memory Management:</b></p>
 * <ul>
 *   <li>Small, fixed container state: a value plus a presence flag where required</li>
 *   <li>Object containers retain a strong reference to their value for the lifetime of the container</li>
 *   <li>Empty instances and selected common values use small, bounded static caches</li>
 * </ul>
 *
 * <p><b>Integration with Standard APIs:</b></p>
 * <ul>
 *   <li><b>Java Optional:</b> Conversion methods to/from standard Optional where appropriate</li>
 *   <li><b>Stream API:</b> Native integration with all stream types</li>
 *   <li><b>Collection Framework:</b> Direct conversion to standard collection types</li>
 *   <li><b>Async-friendly values:</b> Optional results can be returned from async callbacks and futures without special integration APIs</li>
 * </ul>
 *
 * <p><b>Specialized Features by Type:</b></p>
 * <ul>
 *   <li><b>Numeric Types:</b> Type-specific filtering, mapping, conversion, and stream access</li>
 *   <li><b>Character Type:</b> Character filtering, mapping, conversion, and stream access</li>
 *   <li><b>Boolean Type:</b> Boolean filtering, mapping, and conditional execution</li>
 *   <li><b>Object Types:</b> Null-aware filtering, mapping, flat mapping, and conversions</li>
 * </ul>
 *
 * <p><b>Comparison with Standard Optional:</b></p>
 * <ul>
 *   <li><b>Performance:</b> Primitive values are stored without boxing</li>
 *   <li><b>Type Safety:</b> Compile-time type checking for primitive operations</li>
 *   <li><b>Functionality:</b> Enhanced operations specific to each primitive type</li>
 *   <li><b>Integration:</b> Better integration with primitive streams and collections</li>
 * </ul>
 *
 * @see java.util.Optional
 * @see java.util.OptionalInt
 * @see java.util.OptionalLong
 * @see java.util.OptionalDouble
 * @see Stream
 * @see CharStream
 * @see ByteStream
 * @see ShortStream
 * @see IntStream
 * @see LongStream
 * @see FloatStream
 * @see DoubleStream
 */
public class u { // NOSONAR

    private static final String NO_VALUE_PRESENT = "No value present"; // deliberately matches java.util.Optional's message for the primitive optionals; Optional/Nullable use InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX

    /**
     * Message for a mapping function that returns {@code null} where a non-null result is required
     * ({@code flatMap}, {@code flatMapIfNotNull}, {@code mapToNonNull}, {@code mapToNonNullIfNotNull}).
     * Every such site throws {@code NullPointerException} via {@code N.requireNonNull}: the mapper argument
     * itself was legal, the callback broke its postcondition (as with {@code java.util.Optional.flatMap}).
     * A {@code null} mapper argument is still an {@code IllegalArgumentException}.
     */
    private static final String MAPPER_RETURNED_NULL = "The mapping function must not return null";

    /**
     * Message for a supplier that returns {@code null} where a non-null result is required
     * ({@code or}, {@code orIfNull}). Like {@link #MAPPER_RETURNED_NULL}, every such site throws
     * {@code NullPointerException} via {@code N.requireNonNull}; a {@code null} supplier argument is still an
     * {@code IllegalArgumentException}.
     */
    private static final String SUPPLIER_RETURNED_NULL = "The supplier must not return null";

    private u() {
        // utility class
    }

    /**
     * A container object which may or may not contain a {@code boolean} value.
     * If a value is present, {@code isPresent()} returns {@code true}. If no
     * value is present, the object is considered <i>empty</i> and
     * {@code isPresent()} returns {@code false}.
     */
    @com.landawn.abacus.annotation.Immutable
    public static final class OptionalBoolean implements Comparable<OptionalBoolean>, Immutable {

        /** The singleton instance representing a present {@code false} value. */
        public static final OptionalBoolean FALSE = new OptionalBoolean(false);

        /** The singleton instance representing a present {@code true} value. */
        public static final OptionalBoolean TRUE = new OptionalBoolean(true);

        private static final OptionalBoolean EMPTY = new OptionalBoolean();

        private final boolean value;

        private final boolean isPresent;

        private OptionalBoolean() {
            value = false;
            isPresent = false;
        }

        private OptionalBoolean(final boolean value) {
            this.value = value;
            isPresent = true;
        }

        /**
         * Returns an empty {@code OptionalBoolean} instance. No value is present for this {@code OptionalBoolean}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean empty = OptionalBoolean.empty();
         * empty.isPresent();   // returns false
         * }</pre>
         *
         * @return an empty {@code OptionalBoolean}
         */
        public static OptionalBoolean empty() {
            return EMPTY;
        }

        /**
         * Returns an {@code OptionalBoolean} with the specified value present.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean optTrue = OptionalBoolean.of(true);
         * OptionalBoolean optFalse = OptionalBoolean.of(false);
         * optTrue.get();   // returns true
         * }</pre>
         *
         * @param value the value to describe
         * @return an {@code OptionalBoolean} with the value present
         */
        public static OptionalBoolean of(final boolean value) {
            return value ? TRUE : FALSE;
        }

        /**
         * Returns an {@code OptionalBoolean} describing the given value, if
         * {@code non-null}, otherwise returns an empty {@code OptionalBoolean}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Boolean nullValue = null;
         * Boolean trueValue = Boolean.TRUE;
         * OptionalBoolean.ofNullable(nullValue);  // returns empty OptionalBoolean
         * OptionalBoolean.ofNullable(trueValue);  // returns OptionalBoolean with true
         * }</pre>
         *
         * @param value the possibly-null value to describe
         * @return an {@code OptionalBoolean} with a present value if the specified value
         *         is {@code non-null}, otherwise an empty {@code OptionalBoolean}
         */
        public static OptionalBoolean ofNullable(final Boolean value) {
            if (value == null) {
                return empty();
            } else {
                return value ? TRUE : FALSE;
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).get();  // returns true
         * OptionalBoolean.empty().get();   // throws NoSuchElementException
         * }</pre>
         *
         * @return the value described by this {@code OptionalBoolean}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public boolean get() throws NoSuchElementException { // NOSONAR
            return orElseThrow();
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).getAsBoolean();  // returns true
         * OptionalBoolean.empty().getAsBoolean();   // throws NoSuchElementException
         * }</pre>
         *
         * @return the value described by this {@code OptionalBoolean}
         * @throws NoSuchElementException if no value is present
         * @see #get()
         */
        @Beta
        public boolean getAsBoolean() throws NoSuchElementException { // For AI
            return orElseThrow();
        }

        /**
         * If a value is present, returns {@code true}, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).isPresent();  // returns true
         * OptionalBoolean.empty().isPresent();   // returns false
         * }</pre>
         *
         * @return {@code true} if a value is present, otherwise {@code false}
         */
        public boolean isPresent() {
            return isPresent;
        }

        /**
         * If no value is present, returns {@code true}, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.empty().isEmpty();   // returns true
         * OptionalBoolean.of(true).isEmpty();  // returns false
         * }</pre>
         *
         * @return {@code true} if no value is present, otherwise {@code false}
         */
        public boolean isEmpty() {
            return !isPresent;
        }

        /**
         * If a value is present, performs the given action with the value,
         * otherwise does nothing.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).ifPresent(val -> System.out.println("Value: " + val));  // prints "Value: true"
         * OptionalBoolean.empty().ifPresent(val -> System.out.println("Value: " + val));   // does nothing
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param action the action to be performed, if a value is present
         * @return this {@code OptionalBoolean}
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         */
        public <E extends Exception> OptionalBoolean ifPresent(final Throwables.BooleanConsumer<E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (isPresent) {
                action.accept(value);
            }

            return this;
        }

        /**
         * If a value is present, performs the given action with the value,
         * otherwise performs the given empty-based action.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));  // prints "Present: true"
         * OptionalBoolean.empty().ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));   // prints "Empty"
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param <E2> the type of exception that the empty action may throw
         * @param action the action to be performed, if a value is present
         * @param emptyAction the empty-based action to be performed, if no value is present
         * @return this {@code OptionalBoolean}
         * @throws IllegalArgumentException if any of {@code action}, {@code emptyAction} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         * @throws E2 if no value is present and {@code emptyAction} throws
         */
        public <E extends Exception, E2 extends Exception> OptionalBoolean ifPresentOrElse(final Throwables.BooleanConsumer<E> action,
                final Throwables.Runnable<E2> emptyAction) throws IllegalArgumentException, E, E2 {
            N.checkArgNotNull(action, cs.action);
            N.checkArgNotNull(emptyAction, cs.emptyAction);

            if (isPresent) {
                action.accept(value);
            } else {
                emptyAction.run();
            }

            return this;
        }

        /**
         * If a value is present, and the value matches the given predicate,
         * returns an {@code OptionalBoolean} describing the value, otherwise returns an
         * empty {@code OptionalBoolean}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).filter(val -> val);   // returns OptionalBoolean with true
         * OptionalBoolean.of(false).filter(val -> val);  // returns empty OptionalBoolean
         * }</pre>
         *
         * @param <E> the type of exception that the predicate may throw
         * @param predicate the predicate to apply to a value, if present
         * @return an {@code OptionalBoolean} describing the value of this
         *         {@code OptionalBoolean}, if a value is present and the value matches the
         *         given predicate, otherwise an empty {@code OptionalBoolean}
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws E if a value is present and {@code predicate} throws while testing it
         */
        public <E extends Exception> OptionalBoolean filter(final Throwables.BooleanPredicate<E> predicate) throws IllegalArgumentException, E {
            N.checkArgNotNull(predicate, cs.predicate);

            if (isPresent && predicate.test(value)) {
                return this;
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalBoolean} describing (as if by
         * {@link #of}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code OptionalBoolean}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).map(val -> !val);  // returns OptionalBoolean with false
         * OptionalBoolean.empty().map(val -> !val);   // returns empty OptionalBoolean
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to a value, if present
         * @return an {@code OptionalBoolean} describing the result of applying a mapping
         *         function to the value of this {@code OptionalBoolean}, if a value is
         *         present, otherwise an empty {@code OptionalBoolean}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalBoolean map(final Throwables.BooleanUnaryOperator<E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalBoolean.of(mapper.applyAsBoolean(value));
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalChar} describing (as if by
         * {@link OptionalChar#of}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code OptionalChar}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).mapToChar(val -> 'A');  // returns OptionalChar with 'A'
         * OptionalBoolean.empty().mapToChar(val -> 'B');   // returns empty OptionalChar
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to a value, if present
         * @return an {@code OptionalChar} describing the result of applying a mapping
         *         function to the value of this {@code OptionalBoolean}, if a value is
         *         present, otherwise an empty {@code OptionalChar}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalChar mapToChar(final Throwables.ToCharFunction<? super Boolean, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalChar.of(mapper.applyAsChar(value));
            } else {
                return OptionalChar.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalInt} describing (as if by
         * {@link OptionalInt#of}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).mapToInt(val -> 1);  // returns OptionalInt with 1
         * OptionalBoolean.empty().mapToInt(val -> 1);   // returns empty OptionalInt
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to a value, if present
         * @return an {@code OptionalInt} describing the result of applying a mapping
         *         function to the value of this {@code OptionalBoolean}, if a value is
         *         present, otherwise an empty {@code OptionalInt}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalInt mapToInt(final Throwables.ToIntFunction<? super Boolean, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalInt.of(mapper.applyAsInt(value));
            } else {
                return OptionalInt.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalLong} describing (as if by
         * {@link OptionalLong#of}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code OptionalLong}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).mapToLong(val -> 1L);  // returns OptionalLong with 1L
         * OptionalBoolean.empty().mapToLong(val -> 1L);   // returns empty OptionalLong
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to a value, if present
         * @return an {@code OptionalLong} describing the result of applying a mapping
         *         function to the value of this {@code OptionalBoolean}, if a value is
         *         present, otherwise an empty {@code OptionalLong}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalLong mapToLong(final Throwables.ToLongFunction<? super Boolean, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalLong.of(mapper.applyAsLong(value));
            } else {
                return OptionalLong.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalDouble} describing (as if by
         * {@link OptionalDouble#of}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code OptionalDouble}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).mapToDouble(val -> 1.0);  // returns OptionalDouble with 1.0
         * OptionalBoolean.empty().mapToDouble(val -> 1.0);   // returns empty OptionalDouble
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to a value, if present
         * @return an {@code OptionalDouble} describing the result of applying a mapping
         *         function to the value of this {@code OptionalBoolean}, if a value is
         *         present, otherwise an empty {@code OptionalDouble}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalDouble mapToDouble(final Throwables.ToDoubleFunction<? super Boolean, E> mapper)
                throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalDouble.of(mapper.applyAsDouble(value));
            } else {
                return OptionalDouble.empty();
            }
        }

        /**
         * If a value is present, returns an {@code Optional} describing (as if by
         * {@link Optional#ofNullable(Object)}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code Optional}.
         * If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).mapToObj(val -> "Result: " + val);  // returns Optional with result
         * OptionalBoolean.empty().mapToObj(val -> "Result: " + val);   // returns empty Optional
         * }</pre>
         *
         * @param <T> the type of the value returned from the mapping function
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to a value, if present
         * @return an {@code Optional} describing the result of applying a mapping
         *         function to the value of this {@code OptionalBoolean}, if a value is
         *         present, otherwise an empty {@code Optional}.
         *         If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <T, E extends Exception> Optional<T> mapToObj(final Throwables.BooleanFunction<? extends T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return Optional.ofNullable(mapper.apply(value));
            } else {
                return Optional.empty();
            }
        }

        /**
         * If a value is present, returns the result of applying the given
         * {@code OptionalBoolean}-bearing mapping function to the value, otherwise returns
         * an empty {@code OptionalBoolean}.
         *
         * <p>This method is similar to {@link #map(Throwables.BooleanUnaryOperator)}, but the mapping
         * function is one whose result is already an {@code OptionalBoolean}, and if
         * invoked, {@code flatMap} does not wrap it within an additional
         * {@code OptionalBoolean}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).flatMap(val -> OptionalBoolean.of(false));  // returns OptionalBoolean with false
         * OptionalBoolean.empty().flatMap(val -> OptionalBoolean.of(false));   // returns empty OptionalBoolean
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to a value, if present
         * @return the result of applying an {@code OptionalBoolean}-bearing mapping
         *         function to the value of this {@code OptionalBoolean}, if a value is
         *         present, otherwise an empty {@code OptionalBoolean}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws NullPointerException if a value is present and {@code mapper} returns {@code null}
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalBoolean flatMap(final Throwables.BooleanFunction<OptionalBoolean, E> mapper)
                throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return N.requireNonNull(mapper.apply(value), MAPPER_RETURNED_NULL);
            } else {
                return empty();
            }
        }

        /**
         * Returns this {@code OptionalBoolean} if a value is present; otherwise returns
         * the {@code OptionalBoolean} produced by the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).or(() -> OptionalBoolean.of(false));  // returns OptionalBoolean with true
         * OptionalBoolean.empty().or(() -> OptionalBoolean.of(false));   // returns OptionalBoolean with false
         * }</pre>
         *
         * @param supplier the supplying function that produces the alternative
         *        {@code OptionalBoolean} to be returned; it must not return {@code null}
         * @return this {@code OptionalBoolean} if a value is present; otherwise the
         *         supplied {@code OptionalBoolean}
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code supplier} returns {@code null}
         */
        public OptionalBoolean or(final Supplier<OptionalBoolean> supplier) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent) {
                return this;
            } else {
                return N.requireNonNull(supplier.get(), SUPPLIER_RETURNED_NULL);
            }
        }

        /**
         * Returns the contained value if present; otherwise returns {@code false}.
         *
         * <p>This is a convenience method equivalent to:</p>
         * <pre>{@code
         * return optional.orElse(false);
         * }</pre>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).orElseFalse();  // returns true
         * OptionalBoolean.empty().orElseFalse();   // returns false
         * }</pre>
         *
         * @return the contained value if present; otherwise {@code false}
         * @see #orElse(boolean)
         */
        @Beta
        public boolean orElseFalse() {
            return isPresent ? value : false;
        }

        /**
         * Returns the contained value if present; otherwise returns {@code true}.
         *
         * <p>This is a convenience method equivalent to:</p>
         * <pre>{@code
         * return optional.orElse(true);
         * }</pre>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(false).orElseTrue();  // returns false
         * OptionalBoolean.empty().orElseTrue();    // returns true
         * }</pre>
         *
         * @return the contained value if present; otherwise {@code true}
         * @see #orElse(boolean)
         */
        @Beta
        public boolean orElseTrue() {
            return isPresent ? value : true;
        }

        /**
         * If a value is present, returns the value, otherwise returns {@code other}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).orElse(false);  // returns true
         * OptionalBoolean.empty().orElse(false);   // returns false
         * }</pre>
         *
         * @param other the value to be returned, if no value is present
         * @return the value, if present, otherwise {@code other}
         */
        public boolean orElse(final boolean other) {
            return isPresent ? value : other;
        }

        /**
         * Returns the contained value if present; otherwise returns the result produced
         * by the supplied {@code BooleanSupplier}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).orElseGet(() -> false);  // returns true
         * OptionalBoolean.empty().orElseGet(() -> false);   // returns false
         * }</pre>
         *
         * @param supplier the supplier whose result is returned if no value is present
         * @return the contained value if present; otherwise the supplied value
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         */
        public boolean orElseGet(final BooleanSupplier supplier) throws IllegalArgumentException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent) {
                return value;
            } else {
                return supplier.getAsBoolean();
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).orElseThrow();  // returns true
         * OptionalBoolean.empty().orElseThrow();   // throws NoSuchElementException
         * }</pre>
         *
         * @return the value described by this {@code OptionalBoolean}
         * @throws NoSuchElementException if no value is present
         */
        public boolean orElseThrow() throws NoSuchElementException {
            if (isPresent) {
                return value;
            } else {
                throw new NoSuchElementException(NO_VALUE_PRESENT);
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException} with the given error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).orElseThrow("No value present");  // returns true
         * OptionalBoolean.empty().orElseThrow("No value present");   // throws NoSuchElementException("No value present")
         * }</pre>
         *
         * @param errorMessage the message to be used in the exception, if no value is present
         * @return the value described by this {@code OptionalBoolean}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public boolean orElseThrow(final String errorMessage) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(errorMessage);
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException} with an error message formatted using the given message and parameter.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).orElseThrow("No value for key: {}", "id");  // returns the present value
         * OptionalBoolean.empty().orElseThrow("No value for key: {}", "id");   // throws NoSuchElementException("No value for key: id")
         * }</pre>
         *
         * @param errorMessage the error message template, which can contain a placeholder for the parameter
         * @param param the parameter to be used in formatting the error message
         * @return the value described by this {@code OptionalBoolean}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public boolean orElseThrow(final String errorMessage, final Object param) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param));
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException} with an error message formatted using the given message and parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).orElseThrow("No value at [{}, {}]", "x", "y");  // returns the present value
         * OptionalBoolean.empty().orElseThrow("No value at [{}, {}]", "x", "y");   // throws NoSuchElementException("No value at [x, y]")
         * }</pre>
         *
         * @param errorMessage the error message template, which can contain placeholders for the parameters
         * @param param1 the first parameter to be used in formatting the error message
         * @param param2 the second parameter to be used in formatting the error message
         * @return the value described by this {@code OptionalBoolean}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public boolean orElseThrow(final String errorMessage, final Object param1, final Object param2) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2));
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException} with an error message formatted using the given message and parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).orElseThrow("No value for {}/{}/{}", "a", "b", "c");  // returns the present value
         * OptionalBoolean.empty().orElseThrow("No value for {}/{}/{}", "a", "b", "c");   // throws NoSuchElementException("No value for a/b/c")
         * }</pre>
         *
         * @param errorMessage the error message template, which can contain placeholders for the parameters
         * @param param1 the first parameter to be used in formatting the error message
         * @param param2 the second parameter to be used in formatting the error message
         * @param param3 the third parameter to be used in formatting the error message
         * @return the value described by this {@code OptionalBoolean}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public boolean orElseThrow(final String errorMessage, final Object param1, final Object param2, final Object param3) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2, param3));
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException} with an error message formatted using the given message and parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");  // returns the present value
         * OptionalBoolean.empty().orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");   // throws NoSuchElementException("No value for a/b/c/d")
         * }</pre>
         *
         * @param errorMessage the error message template, which can contain placeholders for the parameters
         * @param params the parameters to be used in formatting the error message
         * @return the value described by this {@code OptionalBoolean}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public final boolean orElseThrow(final String errorMessage, final Object... params) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, params));
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws an exception
         * produced by the exception supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).orElseThrow(() -> new IllegalStateException("missing"));  // returns true
         * OptionalBoolean.empty().orElseThrow(() -> new IllegalStateException("missing"));   // throws IllegalStateException
         * }</pre>
         *
         * @param <E> the type of the exception to be thrown
         * @param exceptionSupplier the supplying function that produces an exception to be thrown
         * @return the value if present
         * @throws IllegalArgumentException if {@code exceptionSupplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code exceptionSupplier} returns {@code null}
         * @throws E if no value is present; the non-null throwable produced by {@code exceptionSupplier} is thrown
         */
        public <E extends Throwable> boolean orElseThrow(final Supplier<? extends E> exceptionSupplier)
                throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

            if (isPresent) {
                return value;
            } else {
                throw exceptionSupplier.get();
            }
        }

        /**
         * If a value is present, returns a sequential {@link Stream} containing
         * only that value, otherwise returns an empty {@code Stream}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).stream().count();  // returns 1
         * OptionalBoolean.empty().stream().count();   // returns 0
         * }</pre>
         *
         * @return the optional value as a {@code Stream}
         */
        public Stream<Boolean> stream() {
            if (isPresent) {
                return Stream.of(value);
            } else {
                return Stream.empty();
            }
        }

        /**
         * If a value is present, returns a {@code List} containing only
         * that value, otherwise returns an empty {@code List}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).toList();  // returns [true]
         * OptionalBoolean.empty().toList();   // returns []
         * }</pre>
         *
         * @return a {@code List} containing the value if present, otherwise an empty {@code List}
         */
        public List<Boolean> toList() {
            if (isPresent) {
                final List<Boolean> list = new ArrayList<>(1);
                list.add(value);
                return list;
            } else {
                return new ArrayList<>();
            }
        }

        /**
         * If a value is present, returns a {@code Set} containing only
         * that value, otherwise returns an empty {@code Set}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).toSet();  // returns [true]
         * OptionalBoolean.empty().toSet();   // returns []
         * }</pre>
         *
         * @return a {@code Set} containing the value if present, otherwise an empty {@code Set}
         */
        public Set<Boolean> toSet() {
            if (isPresent) {
                final Set<Boolean> set = N.newHashSet(1);
                set.add(value);
                return set;
            } else {
                return N.newHashSet();
            }
        }

        /**
         * If a value is present, returns an {@code ImmutableList} containing only
         * that value, otherwise returns an empty {@code ImmutableList}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).toImmutableList();  // returns [true]
         * OptionalBoolean.empty().toImmutableList();   // returns []
         * }</pre>
         *
         * @return an {@code ImmutableList} containing the value if present, otherwise an empty {@code ImmutableList}
         */
        public ImmutableList<Boolean> toImmutableList() {
            if (isPresent()) {
                return ImmutableList.of(value);
            } else {
                return ImmutableList.empty();
            }
        }

        /**
         * If a value is present, returns an {@code ImmutableSet} containing only
         * that value, otherwise returns an empty {@code ImmutableSet}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).toImmutableSet();  // returns [true]
         * OptionalBoolean.empty().toImmutableSet();   // returns []
         * }</pre>
         *
         * @return an {@code ImmutableSet} containing the value if present, otherwise an empty {@code ImmutableSet}
         */
        public ImmutableSet<Boolean> toImmutableSet() {
            if (isPresent()) {
                return ImmutableSet.of(value);
            } else {
                return ImmutableSet.empty();
            }
        }

        /**
         * If a value is present, returns an {@code Optional} containing the value,
         * otherwise returns an empty {@code Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).boxed().get();       // returns true
         * OptionalBoolean.empty().boxed().isPresent();  // returns false
         * }</pre>
         *
         * @return an {@code Optional} containing the value if present, otherwise an empty {@code Optional}
         */
        public Optional<Boolean> boxed() {
            if (isPresent) {
                return Optional.of(value);
            } else {
                return Optional.empty();
            }
        }

        /**
         * Compares this {@code OptionalBoolean} with another {@code OptionalBoolean}.
         *
         * <p>Empty instances are ordered before present instances. If both instances are
         * present, their values are compared using {@link Boolean#compare(boolean, boolean)}.
         * A {@code null} argument is rejected, as required by {@link Comparable}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).compareTo(OptionalBoolean.of(false));  // returns positive (true > false)
         * OptionalBoolean.empty().compareTo(OptionalBoolean.of(false));   // returns negative (empty first)
         * OptionalBoolean.empty().compareTo(OptionalBoolean.empty());     // returns 0
         * }</pre>
         *
         * @param optional the {@code OptionalBoolean} to compare with, must not be {@code null}
         * @return a negative integer, zero, or a positive integer as this instance is
         *         less than, equal to, or greater than {@code optional}
         * @throws NullPointerException if {@code optional} is {@code null}
         */
        @Override
        public int compareTo(final OptionalBoolean optional) throws NullPointerException {
            // N.requireNonNull, as OptionalInt/Long/Float/Double do: message "'optional' cannot be null" (r151: "optional";
            // review 2026-11-26 nit I5e).
            N.requireNonNull(optional, cs.optional);

            if (!optional.isPresent) {
                return isPresent ? 1 : 0;
            }

            if (!isPresent) {
                return -1;
            }

            return Boolean.compare(value, optional.value);
        }

        /**
         * Indicates whether another object is equal to this {@code OptionalBoolean}.
         *
         * <p>Two {@code OptionalBoolean} instances are equal if they are both empty, or
         * if they are both present and contain the same boolean value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).equals(OptionalBoolean.of(true));   // returns true
         * OptionalBoolean.of(true).equals(OptionalBoolean.of(false));  // returns false
         * OptionalBoolean.of(true).equals(OptionalBoolean.empty());    // returns false
         * OptionalBoolean.empty().equals(OptionalBoolean.empty());     // returns true
         * }</pre>
         *
         * @param obj the object to compare with
         * @return {@code true} if {@code obj} is equal to this instance; otherwise
         *         {@code false}
         */
        @SuppressFBWarnings
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof OptionalBoolean other) {
                return (isPresent && other.isPresent) ? value == other.value : isPresent == other.isPresent;
            }

            return false;
        }

        /**
         * Returns a hash code based on the presence and value (derived from the value's hash code) if present, otherwise returns {@code 0} (zero).
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).hashCode();  // returns hash code based on presence and value
         * OptionalBoolean.empty().hashCode();   // returns 0
         * }</pre>
         *
         * @return a hash code based on the presence and value if present, otherwise {@code 0}
         */
        @Override
        public int hashCode() {
            return isPresent ? 1 + N.hashCode(value) * 31 : 0;
        }

        /**
         * Returns a non-empty string representation of this {@code OptionalBoolean} suitable for debugging.
         * If a value is present, the result is {@code "OptionalBoolean["} followed by the value and {@code "]"}.
         * If no value is present, the result is {@code "OptionalBoolean.empty"}.
         * The exact format is unspecified and may vary between versions.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalBoolean.of(true).toString();  // returns e.g. "OptionalBoolean[true]"
         * OptionalBoolean.empty().toString();   // returns e.g. "OptionalBoolean.empty"
         * }</pre>
         *
         * @return the string representation of this instance
         */
        @Override
        public String toString() {
            if (isPresent) {
                return "OptionalBoolean[" + value + "]";
            }

            return "OptionalBoolean.empty";
        }
    }

    /**
     * A container object which may or may not contain a {@code char} value.
     * If a value is present, {@code isPresent()} returns {@code true}. If no
     * value is present, the object is considered <i>empty</i> and
     * {@code isPresent()} returns {@code false}.
     */
    @com.landawn.abacus.annotation.Immutable
    public static final class OptionalChar implements Comparable<OptionalChar>, Immutable {

        /** The singleton empty instance. */
        private static final OptionalChar EMPTY = new OptionalChar();

        /** The minimum character value that is cached (inclusive), corresponding to the {@code null} character {@code '\0'}. */
        private static final char MIN_CACHED_VALUE = 0;

        /** The maximum character value that is cached (inclusive), corresponding to character code {@code 128}. */
        private static final char MAX_CACHED_VALUE = 128;

        /** Pre-allocated cache of {@code OptionalChar} instances for character values 0–128 to avoid redundant allocation. */
        private static final OptionalChar[] cached = new OptionalChar[MAX_CACHED_VALUE - MIN_CACHED_VALUE + 1];

        static {
            for (int i = 0; i < cached.length; i++) {
                cached[i] = new OptionalChar((char) (i + MIN_CACHED_VALUE));
            }
        }

        private final char value;

        private final boolean isPresent;

        private OptionalChar() {
            value = 0;
            isPresent = false;
        }

        private OptionalChar(final char value) {
            this.value = value;
            isPresent = true;
        }

        /**
         * Returns an empty {@code OptionalChar} instance. No value is present for this {@code OptionalChar}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar empty = OptionalChar.empty();
         * empty.isPresent();   // returns false
         * }</pre>
         *
         * @return an empty {@code OptionalChar}
         */
        public static OptionalChar empty() {
            return EMPTY;
        }

        /**
         * Returns an {@code OptionalChar} with the specified value present.
         * For values between {@code 0} and {@code 128} inclusive, cached instances are returned.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar optChar = OptionalChar.of('A');
         * optChar.get();   // returns 'A'
         * }</pre>
         *
         * @param value the value to describe
         * @return an {@code OptionalChar} with the value present
         */
        public static OptionalChar of(final char value) {
            //noinspection ConstantValue
            return value >= MIN_CACHED_VALUE && value <= MAX_CACHED_VALUE ? cached[value - MIN_CACHED_VALUE] : new OptionalChar(value);
        }

        /**
         * Returns an {@code OptionalChar} describing the given value, if
         * {@code non-null}, otherwise returns an empty {@code OptionalChar}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Character nullChar = null;
         * OptionalChar.ofNullable(nullChar);  // returns empty OptionalChar
         * OptionalChar.ofNullable('B');       // returns OptionalChar with 'B'
         * }</pre>
         *
         * @param value the possibly-null value to describe
         * @return an {@code OptionalChar} with a present value if the specified value
         *         is {@code non-null}, otherwise an empty {@code OptionalChar}
         */
        public static OptionalChar ofNullable(final Character value) {
            if (value == null) {
                return empty();
            } else {
                return of(value);
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').get();  // returns 'A'
         * OptionalChar.empty().get();  // throws NoSuchElementException
         * }</pre>
         *
         * @return the value described by this {@code OptionalChar}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public char get() throws NoSuchElementException {
            return orElseThrow();
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').getAsChar();  // returns 'A'
         * OptionalChar.empty().getAsChar();  // throws NoSuchElementException
         * }</pre>
         *
         * @return the value described by this {@code OptionalChar}
         * @throws NoSuchElementException if no value is present
         * @see #get()
         */
        @Beta
        public char getAsChar() throws NoSuchElementException { // For AI
            return orElseThrow();
        }

        /**
         * If a value is present, returns {@code true}, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').isPresent();  // returns true
         * OptionalChar.empty().isPresent();  // returns false
         * }</pre>
         *
         * @return {@code true} if a value is present, otherwise {@code false}
         */
        public boolean isPresent() {
            return isPresent;
        }

        /**
         * If no value is present, returns {@code true}, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.empty().isEmpty();  // returns true
         * OptionalChar.of('A').isEmpty();  // returns false
         * }</pre>
         *
         * @return {@code true} if no value is present, otherwise {@code false}
         */
        public boolean isEmpty() {
            return !isPresent;
        }

        /**
         * If a value is present, performs the given action with the value,
         * otherwise does nothing.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').ifPresent(val -> System.out.println("Value: " + val));  // prints "Value: A"
         * OptionalChar.empty().ifPresent(val -> System.out.println("Value: " + val));  // does nothing
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param action the action to be performed, if a value is present
         * @return this {@code OptionalChar}
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         */
        public <E extends Exception> OptionalChar ifPresent(final Throwables.CharConsumer<E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (isPresent()) {
                action.accept(value);
            }

            return this;
        }

        /**
         * If a value is present, performs the given action with the value,
         * otherwise performs the given empty-based action.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').ifPresentOrElse(
         *     val -> System.out.println("Value: " + val),
         *     () -> System.out.println("No value")
         * );
         *
         * OptionalChar.empty().ifPresentOrElse(
         *     val -> System.out.println("Value: " + val),
         *     () -> System.out.println("No value")
         * );
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param <E2> the type of exception that the empty action may throw
         * @param action the action to be performed, if a value is present
         * @param emptyAction the empty-based action to be performed, if no value is present
         * @return this {@code OptionalChar}
         * @throws IllegalArgumentException if any of {@code action}, {@code emptyAction} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         * @throws E2 if no value is present and {@code emptyAction} throws
         */
        public <E extends Exception, E2 extends Exception> OptionalChar ifPresentOrElse(final Throwables.CharConsumer<E> action,
                final Throwables.Runnable<E2> emptyAction) throws IllegalArgumentException, E, E2 {
            N.checkArgNotNull(action, cs.action);
            N.checkArgNotNull(emptyAction, cs.emptyAction);

            if (isPresent()) {
                action.accept(value);
            } else {
                emptyAction.run();
            }

            return this;
        }

        /**
         * If a value is present, and the value matches the given predicate,
         * returns an {@code OptionalChar} describing the value, otherwise returns an
         * empty {@code OptionalChar}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').filter(ch -> Character.isUpperCase(ch));  // returns OptionalChar with 'A'
         * OptionalChar.of('a').filter(ch -> Character.isUpperCase(ch));  // returns empty OptionalChar
         * }</pre>
         *
         * @param <E> the type of exception that the predicate may throw
         * @param predicate the predicate to apply to a value, if present
         * @return an {@code OptionalChar} describing the value of this
         *         {@code OptionalChar}, if a value is present and the value matches the
         *         given predicate, otherwise an empty {@code OptionalChar}
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws E if a value is present and {@code predicate} throws while testing it
         */
        public <E extends Exception> OptionalChar filter(final Throwables.CharPredicate<E> predicate) throws IllegalArgumentException, E {
            N.checkArgNotNull(predicate, cs.predicate);

            if (isPresent() && predicate.test(value)) {
                return this;
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalChar} describing (as if by
         * {@link #of}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code OptionalChar}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').map(val -> (char) (val + 1));  // returns OptionalChar with incremented value
         * OptionalChar.empty().map(val -> val);               // returns empty OptionalChar
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to a value, if present
         * @return an {@code OptionalChar} describing the result of applying a mapping
         *         function to the value of this {@code OptionalChar}, if a value is
         *         present, otherwise an empty {@code OptionalChar}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalChar map(final Throwables.CharUnaryOperator<E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalChar.of(mapper.applyAsChar(value));
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalBoolean} describing (as if by
         * {@link OptionalBoolean#of}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code OptionalBoolean}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').mapToBoolean(val -> val == 'A');  // returns OptionalBoolean of true
         * OptionalChar.empty().mapToBoolean(val -> true);        // returns empty OptionalBoolean
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to a value, if present
         * @return an {@code OptionalBoolean} describing the result of applying a mapping
         *         function to the value of this {@code OptionalChar}, if a value is
         *         present, otherwise an empty {@code OptionalBoolean}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalBoolean mapToBoolean(final Throwables.ToBooleanFunction<? super Character, E> mapper)
                throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalBoolean.of(mapper.applyAsBoolean(value));
            } else {
                return OptionalBoolean.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalInt} describing (as if by
         * {@link OptionalInt#of}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').mapToInt(val -> 1);  // returns OptionalInt with 1
         * OptionalChar.empty().mapToInt(val -> 1);  // returns empty OptionalInt
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to a value, if present
         * @return an {@code OptionalInt} describing the result of applying a mapping
         *         function to the value of this {@code OptionalChar}, if a value is
         *         present, otherwise an empty {@code OptionalInt}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalInt mapToInt(final Throwables.ToIntFunction<? super Character, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalInt.of(mapper.applyAsInt(value));
            } else {
                return OptionalInt.empty();
            }
        }

        /**
         * If a value is present, returns an {@code Optional} describing (as if by
         * {@link Optional#ofNullable(Object)}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code Optional}.
         * If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').mapToObj(val -> "Result: " + val);  // returns Optional with result
         * OptionalChar.empty().mapToObj(val -> "Result: " + val);  // returns empty Optional
         * }</pre>
         *
         * @param <T> the type of the value returned from the mapping function
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to a value, if present
         * @return an {@code Optional} describing the result of applying a mapping
         *         function to the value of this {@code OptionalChar}, if a value is
         *         present, otherwise an empty {@code Optional}.
         *         If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <T, E extends Exception> Optional<T> mapToObj(final Throwables.CharFunction<? extends T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return Optional.ofNullable(mapper.apply(value));
            } else {
                return Optional.empty();
            }
        }

        /**
         * If a value is present, returns the result of applying the given
         * {@code OptionalChar}-bearing mapping function to the value, otherwise returns
         * an empty {@code OptionalChar}.
         *
         * <p>This method is similar to {@link #map(Throwables.CharUnaryOperator)}, but the mapping
         * function is one whose result is already an {@code OptionalChar}, and if
         * invoked, {@code flatMap} does not wrap it within an additional
         * {@code OptionalChar}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').flatMap(val -> OptionalChar.of('B'));  // returns OptionalChar with 'B'
         * OptionalChar.empty().flatMap(val -> OptionalChar.of('B'));  // returns empty OptionalChar
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to a value, if present
         * @return the result of applying an {@code OptionalChar}-bearing mapping
         *         function to the value of this {@code OptionalChar}, if a value is
         *         present, otherwise an empty {@code OptionalChar}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws NullPointerException if a value is present and {@code mapper} returns {@code null}
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalChar flatMap(final Throwables.CharFunction<OptionalChar, E> mapper)
                throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return N.requireNonNull(mapper.apply(value), MAPPER_RETURNED_NULL);
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, returns this {@code OptionalChar}, otherwise
         * returns the {@code OptionalChar} produced by the supplying function.
         *
         * <p>This method is useful for chaining alternative {@code OptionalChar} sources,
         * allowing fallback to another optional value when the current one is empty.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').or(() -> OptionalChar.of('B'));  // returns OptionalChar with 'A'
         * OptionalChar.empty().or(() -> OptionalChar.of('B'));  // returns OptionalChar with 'B'
         * }</pre>
         *
         * @param supplier the supplying function that produces an {@code OptionalChar}
         *        to be returned
         * @return this {@code OptionalChar}, if a value is present, otherwise the
         *         {@code OptionalChar} produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code supplier} returns {@code null}
         */
        public OptionalChar or(final Supplier<OptionalChar> supplier) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent()) {
                return this;
            } else {
                return N.requireNonNull(supplier.get(), SUPPLIER_RETURNED_NULL);
            }
        }

        /**
         * If a value is present, returns the value, otherwise returns the {@code null} character (<code>'&#92;u0000'</code>).
         *
         * <p>This is a convenience method equivalent to {@code orElse((char) 0)}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').orElseZero();  // returns 'A'
         * OptionalChar.empty().orElseZero();  // returns '\0'
         * }</pre>
         *
         * @return the value if present, otherwise the {@code null} character (<code>'&#92;u0000'</code>)
         */
        @Beta
        public char orElseZero() {
            return isPresent() ? value : 0;
        }

        /**
         * If a value is present, returns the value, otherwise returns {@code other}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').orElse('Z');  // returns 'A'
         * OptionalChar.empty().orElse('Z');  // returns 'Z'
         * }</pre>
         *
         * @param other the value to be returned, if no value is present
         * @return the value, if present, otherwise {@code other}
         */
        public char orElse(final char other) {
            return isPresent() ? value : other;
        }

        /**
         * If a value is present, returns the value, otherwise returns the result
         * produced by the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').orElseGet(() -> 'B');  // returns 'A'
         * OptionalChar.empty().orElseGet(() -> 'B');  // returns 'B'
         * }</pre>
         *
         * @param supplier a {@code CharSupplier} whose result is returned if no value is present
         * @return the value if present, otherwise the result produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         */
        public char orElseGet(final CharSupplier supplier) throws IllegalArgumentException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent()) {
                return value;
            } else {
                return supplier.getAsChar();
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').orElseThrow();  // returns 'A'
         * OptionalChar.empty().orElseThrow();  // throws NoSuchElementException
         * }</pre>
         *
         * @return the value described by this {@code OptionalChar}
         * @throws NoSuchElementException if no value is present
         */
        public char orElseThrow() throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(NO_VALUE_PRESENT);
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException} with the given error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').orElseThrow("No value present");  // returns the present value
         * OptionalChar.empty().orElseThrow("No value present");  // throws NoSuchElementException("No value present")
         * }</pre>
         *
         * @param errorMessage the message to be used in the exception, if no value is present
         * @return the value described by this {@code OptionalChar}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public char orElseThrow(final String errorMessage) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(errorMessage);
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException} with an error message formatted using the given message and parameter.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').orElseThrow("No value for key: {}", "id");  // returns the present value
         * OptionalChar.empty().orElseThrow("No value for key: {}", "id");  // throws NoSuchElementException("No value for key: id")
         * }</pre>
         *
         * @param errorMessage the error message template, which can contain a placeholder for the parameter
         * @param param the parameter to be used in formatting the error message
         * @return the value described by this {@code OptionalChar}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public char orElseThrow(final String errorMessage, final Object param) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param));
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException} with an error message formatted using the given message and parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').orElseThrow("No value at [{}, {}]", "x", "y");  // returns the present value
         * OptionalChar.empty().orElseThrow("No value at [{}, {}]", "x", "y");  // throws NoSuchElementException("No value at [x, y]")
         * }</pre>
         *
         * @param errorMessage the error message template, which can contain placeholders for the parameters
         * @param param1 the first parameter to be used in formatting the error message
         * @param param2 the second parameter to be used in formatting the error message
         * @return the value described by this {@code OptionalChar}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public char orElseThrow(final String errorMessage, final Object param1, final Object param2) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2));
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException} with an error message formatted using the given message and parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').orElseThrow("No value for {}/{}/{}", "a", "b", "c");  // returns the present value
         * OptionalChar.empty().orElseThrow("No value for {}/{}/{}", "a", "b", "c");  // throws NoSuchElementException("No value for a/b/c")
         * }</pre>
         *
         * @param errorMessage the error message template, which can contain placeholders for the parameters
         * @param param1 the first parameter to be used in formatting the error message
         * @param param2 the second parameter to be used in formatting the error message
         * @param param3 the third parameter to be used in formatting the error message
         * @return the value described by this {@code OptionalChar}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public char orElseThrow(final String errorMessage, final Object param1, final Object param2, final Object param3) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2, param3));
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException} with an error message formatted using the given message and parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");  // returns the present value
         * OptionalChar.empty().orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");  // throws NoSuchElementException("No value for a/b/c/d")
         * }</pre>
         *
         * @param errorMessage the error message template, which can contain placeholders for the parameters
         * @param params the parameters to be used in formatting the error message
         * @return the value described by this {@code OptionalChar}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public final char orElseThrow(final String errorMessage, final Object... params) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, params));
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws an exception
         * produced by the exception supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').orElseThrow(() -> new IllegalStateException("missing"));  // returns 'A'
         * OptionalChar.empty().orElseThrow(() -> new IllegalStateException("missing"));  // throws IllegalStateException
         * }</pre>
         *
         * @param <E> the type of the exception to be thrown
         * @param exceptionSupplier the supplying function that produces an exception to be thrown
         * @return the value if present
         * @throws IllegalArgumentException if {@code exceptionSupplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code exceptionSupplier} returns {@code null}
         * @throws E if no value is present; the non-null throwable produced by {@code exceptionSupplier} is thrown
         */
        public <E extends Throwable> char orElseThrow(final Supplier<? extends E> exceptionSupplier) throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

            if (isPresent()) {
                return value;
            } else {
                throw exceptionSupplier.get();
            }
        }

        /**
         * If a value is present, returns a sequential {@link CharStream} containing
         * only that value, otherwise returns an empty {@code CharStream}.
         *
         * <p>This method allows {@code OptionalChar} to be seamlessly integrated into
         * stream processing pipelines, enabling functional-style operations on optional values.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').stream().count();  // returns 1
         * OptionalChar.empty().stream().count();  // returns 0
         * }</pre>
         *
         * @return the optional value as a {@code CharStream}
         */
        public CharStream stream() {
            if (isPresent) {
                return CharStream.of(value);
            } else {
                return CharStream.empty();
            }
        }

        /**
         * If a value is present, returns a {@code List} containing only
         * that value, otherwise returns an empty {@code List}.
         *
         * <p>The returned list is mutable and can be freely modified without affecting this {@code OptionalChar}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('a').toList();  // returns [a]
         * OptionalChar.empty().toList();  // returns []
         * }</pre>
         *
         * @return a {@code List} containing the value if present, otherwise an empty {@code List}
         */
        public List<Character> toList() {
            if (isPresent) {
                final List<Character> list = new ArrayList<>(1);
                list.add(value);
                return list;
            } else {
                return new ArrayList<>();
            }
        }

        /**
         * If a value is present, returns a {@code Set} containing only
         * that value, otherwise returns an empty {@code Set}.
         *
         * <p>The returned set is mutable and can be freely modified without affecting this {@code OptionalChar}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('a').toSet();  // returns [a]
         * OptionalChar.empty().toSet();  // returns []
         * }</pre>
         *
         * @return a {@code Set} containing the value if present, otherwise an empty {@code Set}
         */
        public Set<Character> toSet() {
            if (isPresent) {
                final Set<Character> set = N.newHashSet(1);
                set.add(value);
                return set;
            } else {
                return N.newHashSet();
            }
        }

        /**
         * If a value is present, returns an {@code ImmutableList} containing only
         * that value, otherwise returns an empty {@code ImmutableList}.
         *
         * <p>The returned list is immutable and cannot be modified. Any attempt to modify it will throw an exception.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('a').toImmutableList();  // returns [a]
         * OptionalChar.empty().toImmutableList();  // returns []
         * }</pre>
         *
         * @return an {@code ImmutableList} containing the value if present, otherwise an empty {@code ImmutableList}
         */
        public ImmutableList<Character> toImmutableList() {
            if (isPresent()) {
                return ImmutableList.of(value);
            } else {
                return ImmutableList.empty();
            }
        }

        /**
         * If a value is present, returns an {@code ImmutableSet} containing only
         * that value, otherwise returns an empty {@code ImmutableSet}.
         *
         * <p>The returned set is immutable and cannot be modified. Any attempt to modify it will throw an exception.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('a').toImmutableSet();  // returns [a]
         * OptionalChar.empty().toImmutableSet();  // returns []
         * }</pre>
         *
         * @return an {@code ImmutableSet} containing the value if present, otherwise an empty {@code ImmutableSet}
         */
        public ImmutableSet<Character> toImmutableSet() {
            if (isPresent()) {
                return ImmutableSet.of(value);
            } else {
                return ImmutableSet.empty();
            }
        }

        /**
         * Returns an {@code Optional} containing the boxed {@code Character} value if present, otherwise returns an empty {@code Optional}.
         *
         * <p>This method converts the primitive {@code OptionalChar} to this library's object-based {@link Optional}.
         * Call {@code boxed().toJdkOptional()} when interfacing with APIs that expect {@link java.util.Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('a').boxed().get();        // returns 'a'
         * OptionalChar.empty().boxed().isPresent();  // returns false
         * }</pre>
         *
         * @return an {@code Optional} containing the boxed {@code Character} value if present, otherwise an empty {@code Optional}
         */
        public Optional<Character> boxed() {
            if (isPresent()) {
                return Optional.of(value);
            } else {
                return Optional.empty();
            }
        }

        /**
         * Compares this {@code OptionalChar} to another {@code OptionalChar}.
         * The comparison is first based on presence of values. An empty {@code OptionalChar}
         * is considered less than a non-empty one. If both are non-empty, the contained
         * values are compared using {@link Character#compare}.
         * A {@code null} argument is rejected, as required by {@link Comparable}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').compareTo(OptionalChar.of('B'));  // returns negative ('A' < 'B')
         * OptionalChar.empty().compareTo(OptionalChar.of('A'));  // returns negative (empty first)
         * OptionalChar.empty().compareTo(OptionalChar.empty());  // returns 0
         * }</pre>
         *
         * @param optional the {@code OptionalChar} to compare to, must not be {@code null}
         * @return a negative integer, zero, or a positive integer as this
         *         {@code OptionalChar} is less than, equal to, or greater than the
         *         specified {@code OptionalChar}
         * @throws NullPointerException if {@code optional} is {@code null}
         */
        @Override
        public int compareTo(final OptionalChar optional) throws NullPointerException {
            // N.requireNonNull, as OptionalInt/Long/Float/Double do: message "'optional' cannot be null" (r151: "optional";
            // review 2026-11-26 nit I5e).
            N.requireNonNull(optional, cs.optional);

            if (!optional.isPresent) {
                return isPresent ? 1 : 0;
            }

            if (!isPresent) {
                return -1;
            }

            return Character.compare(value, optional.value);
        }

        /**
         * Indicates whether some other object is "equal to" this {@code OptionalChar}.
         *
         * <p>Two {@code OptionalChar} instances are equal if they are both empty, or if they are both
         * present and hold the same {@code char} value. A present instance is never equal to an empty one,
         * and no object of any other type is equal to this one.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').equals(OptionalChar.of('A'));  // returns true
         * OptionalChar.of('A').equals(OptionalChar.of('B'));  // returns false
         * OptionalChar.of('A').equals(OptionalChar.empty());  // returns false
         * OptionalChar.empty().equals(OptionalChar.empty());  // returns true
         * }</pre>
         *
         * @param obj an object to be tested for equality
         * @return {@code true} if the other object is "equal to" this object, otherwise {@code false}
         */
        @SuppressFBWarnings
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof OptionalChar other) {
                return (isPresent && other.isPresent) ? value == other.value : isPresent == other.isPresent;
            }

            return false;
        }

        /**
         * Returns a hash code based on the presence and value (derived from the value's hash code) if present, otherwise returns {@code 0} (zero).
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').hashCode();  // returns hash code based on presence and value
         * OptionalChar.empty().hashCode();  // returns 0
         * }</pre>
         *
         * @return a hash code based on the presence and value if present, otherwise {@code 0}
         */
        @Override
        public int hashCode() {
            return isPresent ? 1 + N.hashCode(value) * 31 : 0;
        }

        /**
         * Returns a non-empty string representation of this {@code OptionalChar} suitable for debugging.
         * If a value is present, the result is {@code "OptionalChar["} followed by the value and {@code "]"}.
         * If no value is present, the result is {@code "OptionalChar.empty"}.
         * The exact format is unspecified and may vary between versions.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalChar.of('A').toString();  // returns e.g. "OptionalChar[A]"
         * OptionalChar.empty().toString();  // returns e.g. "OptionalChar.empty"
         * }</pre>
         *
         * @return the string representation of this instance
         */
        @Override
        public String toString() {
            if (isPresent()) {
                return "OptionalChar[" + value + "]";
            }

            return "OptionalChar.empty";
        }
    }

    /**
     * A container object which may or may not contain a byte value.
     * If a value is present, {@code isPresent()} returns {@code true} and
     * {@code get()} returns the value.
     */
    @com.landawn.abacus.annotation.Immutable
    public static final class OptionalByte implements Comparable<OptionalByte>, Immutable {

        /** The singleton empty instance. */
        private static final OptionalByte EMPTY = new OptionalByte();

        /** The minimum byte value that is cached (inclusive), equal to {@link Byte#MIN_VALUE} ({@code -128}). */
        private static final byte MIN_CACHED_VALUE = Byte.MIN_VALUE;

        /** The maximum byte value that is cached (inclusive), equal to {@link Byte#MAX_VALUE} ({@code 127}). */
        private static final byte MAX_CACHED_VALUE = Byte.MAX_VALUE;

        /** Pre-allocated cache of {@code OptionalByte} instances covering all possible byte values (-128 to 127). */
        private static final OptionalByte[] cached = new OptionalByte[MAX_CACHED_VALUE - MIN_CACHED_VALUE + 1];

        static {
            for (int i = 0; i < cached.length; i++) {
                cached[i] = new OptionalByte((byte) (i + MIN_CACHED_VALUE));
            }
        }

        private final byte value;

        private final boolean isPresent;

        private OptionalByte() {
            value = 0;
            isPresent = false;
        }

        private OptionalByte(final byte value) {
            this.value = value;
            isPresent = true;
        }

        /**
         * Returns an empty {@code OptionalByte} instance. No value is present for this
         * {@code OptionalByte}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte empty = OptionalByte.empty();
         * empty.isPresent();   // returns false
         * }</pre>
         *
         * @return an empty {@code OptionalByte}
         */
        public static OptionalByte empty() {
            return EMPTY;
        }

        /**
         * Returns an {@code OptionalByte} with the specified value present.
         * Cached instances are returned for all byte values.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte opt = OptionalByte.of((byte) 42);
         * opt.get();   // returns (byte) 42
         * }</pre>
         *
         * @param value the byte value to be present
         * @return an {@code OptionalByte} with the value present
         */
        public static OptionalByte of(final byte value) {
            return cached[value - MIN_CACHED_VALUE];
        }

        /**
         * Returns an {@code OptionalByte} describing the specified value, if {@code non-null},
         * otherwise returns an empty {@code OptionalByte}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.ofNullable(null);                     // returns empty OptionalByte
         * OptionalByte.ofNullable(Byte.valueOf((byte) 42));  // returns OptionalByte with (byte) 42
         * }</pre>
         *
         * @param value the possibly-null value to describe
         * @return an {@code OptionalByte} with a present value if the specified value
         *         is {@code non-null}, otherwise an empty {@code OptionalByte}
         */
        public static OptionalByte ofNullable(final Byte value) {
            if (value == null) {
                return empty();
            } else {
                return OptionalByte.of(value);
            }
        }

        /**
         * Returns the byte value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).get();  // returns (byte) 42
         * OptionalByte.empty().get();        // throws NoSuchElementException
         * }</pre>
         *
         * @return the byte value held by this {@code OptionalByte}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public byte get() throws NoSuchElementException {
            return orElseThrow();
        }

        /**
         * Returns the byte value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).getAsByte();  // returns (byte) 42
         * OptionalByte.empty().getAsByte();        // throws NoSuchElementException
         * }</pre>
         *
         * @return the byte value held by this {@code OptionalByte}
         * @throws NoSuchElementException if no value is present
         * @see #get()
         */
        @Beta
        public byte getAsByte() throws NoSuchElementException { // For AI
            return orElseThrow();
        }

        /**
         * Returns {@code true} if a value is present, otherwise {@code false}.
         *
         * <p>This method is typically used to conditionally execute actions based on the presence of a value,
         * although {@link #ifPresent(Throwables.ByteConsumer)} or {@link #ifPresentOrElse(Throwables.ByteConsumer, Throwables.Runnable)}
         * are often more appropriate for such cases.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte opt = OptionalByte.of((byte) 42);
         * if (opt.isPresent()) {
         *     System.out.println("Value: " + opt.get());
         * }
         *
         * OptionalByte empty = OptionalByte.empty();
         * if (empty.isPresent()) {
         *     // This block will not execute
         * }
         * }</pre>
         *
         * @return {@code true} if a value is present, otherwise {@code false}
         */
        public boolean isPresent() {
            return isPresent;
        }

        /**
         * Returns {@code true} if no value is present, otherwise {@code false}.
         *
         * <p>This method is the negation of {@link #isPresent()} and is provided as a convenience
         * for improved code readability when checking for absent values.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte opt = OptionalByte.empty();
         * if (opt.isEmpty()) {
         *     System.out.println("No value present");
         * }
         *
         * OptionalByte withValue = OptionalByte.of((byte) 42);
         * if (withValue.isEmpty()) {
         *     // This block will not execute
         * }
         * }</pre>
         *
         * @return {@code true} if no value is present, otherwise {@code false}
         */
        public boolean isEmpty() {
            return !isPresent;
        }

        /**
         * If a value is present, performs the given action with the value,
         * otherwise does nothing.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).ifPresent(val -> System.out.println("Value: " + val));  // prints "Value: 42"
         * OptionalByte.empty().ifPresent(val -> System.out.println("Value: " + val));        // does nothing
         * }</pre>
         *
         * @param <E> the type of exception the action may throw
         * @param action the action to be performed if a value is present
         * @return this {@code OptionalByte}
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         */
        public <E extends Exception> OptionalByte ifPresent(final Throwables.ByteConsumer<E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (isPresent) {
                action.accept(value);
            }

            return this;
        }

        /**
         * If a value is present, performs the given action with the value,
         * otherwise performs the given empty-based action.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));  // prints "Present: 42"
         * OptionalByte.empty().ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));        // prints "Empty"
         * }</pre>
         *
         * @param <E> the type of exception the action may throw
         * @param <E2> the type of exception the empty action may throw
         * @param action the action to be performed if a value is present
         * @param emptyAction the empty-based action to be performed if no value is present
         * @return this {@code OptionalByte}
         * @throws IllegalArgumentException if any of {@code action}, {@code emptyAction} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         * @throws E2 if no value is present and {@code emptyAction} throws
         */
        public <E extends Exception, E2 extends Exception> OptionalByte ifPresentOrElse(final Throwables.ByteConsumer<E> action,
                final Throwables.Runnable<E2> emptyAction) throws IllegalArgumentException, E, E2 {
            N.checkArgNotNull(action, cs.action);
            N.checkArgNotNull(emptyAction, cs.emptyAction);

            if (isPresent) {
                action.accept(value);
            } else {
                emptyAction.run();
            }

            return this;
        }

        /**
         * If a value is present, and the value matches the given predicate,
         * returns an {@code OptionalByte} describing the value, otherwise returns an
         * empty {@code OptionalByte}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).filter(val -> val > 0);  // returns OptionalByte with (byte) 42
         * OptionalByte.of((byte) 42).filter(val -> val < 0);  // returns empty OptionalByte
         * }</pre>
         *
         * @param <E> the type of exception the predicate may throw
         * @param predicate the predicate to apply to the value, if present
         * @return an {@code OptionalByte} describing the value of this
         *         {@code OptionalByte} if a value is present and the value matches the
         *         given predicate, otherwise an empty {@code OptionalByte}
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws E if a value is present and {@code predicate} throws while testing it
         */
        public <E extends Exception> OptionalByte filter(final Throwables.BytePredicate<E> predicate) throws IllegalArgumentException, E {
            N.checkArgNotNull(predicate, cs.predicate);

            if (isPresent && predicate.test(value)) {
                return this;
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, applies the provided mapping function to it,
         * and returns an {@code OptionalByte} describing the result.
         * Otherwise returns an empty {@code OptionalByte}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).map(val -> (byte) (val + 1));  // returns OptionalByte with incremented value
         * OptionalByte.empty().map(val -> val);                     // returns empty OptionalByte
         * }</pre>
         *
         * @param <E> the type of exception the mapping function may throw
         * @param mapper the mapping function to apply to the value, if present
         * @return an {@code OptionalByte} describing the result of applying the mapping
         *         function to the value of this {@code OptionalByte}, if a value is
         *         present, otherwise an empty {@code OptionalByte}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalByte map(final Throwables.ByteUnaryOperator<E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalByte.of(mapper.applyAsByte(value));
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, applies the provided {@code Byte}-to-{@code int} mapping
         * function to the boxed value, and returns an {@code OptionalInt} describing the result.
         * Otherwise returns an empty {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).mapToInt(val -> 1);  // returns OptionalInt with 1
         * OptionalByte.empty().mapToInt(val -> 1);        // returns empty OptionalInt
         * }</pre>
         *
         * @param <E> the type of exception the mapping function may throw
         * @param mapper the mapping function to apply to the value, if present
         * @return an {@code OptionalInt} describing the result of applying the mapping
         *         function to the value of this {@code OptionalByte}, if a value is
         *         present, otherwise an empty {@code OptionalInt}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalInt mapToInt(final Throwables.ToIntFunction<? super Byte, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalInt.of(mapper.applyAsInt(value));
            } else {
                return OptionalInt.empty();
            }
        }

        /**
         * If a value is present, returns an {@code Optional} describing (as if by
         * {@link Optional#ofNullable(Object)}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code Optional}.
         * If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).mapToObj(val -> "Result: " + val);  // returns Optional with result
         * OptionalByte.empty().mapToObj(val -> "Result: " + val);        // returns empty Optional
         * }</pre>
         *
         * @param <T> the type of the result of the mapping function
         * @param <E> the type of exception the mapping function may throw
         * @param mapper the mapping function to apply to the value, if present
         * @return an {@code Optional} describing the result of applying a mapping
         *         function to the value of this {@code OptionalByte}, if a value is
         *         present, otherwise an empty {@code Optional}.
         *         If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <T, E extends Exception> Optional<T> mapToObj(final Throwables.ByteFunction<? extends T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return Optional.ofNullable(mapper.apply(value));
            } else {
                return Optional.empty();
            }
        }

        /**
         * If a value is present, applies the provided {@code OptionalByte}-bearing
         * mapping function to it, and returns the result. Otherwise returns an
         * empty {@code OptionalByte}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).flatMap(val -> OptionalByte.of((byte) 10));  // returns OptionalByte with (byte) 10
         * OptionalByte.empty().flatMap(val -> OptionalByte.of((byte) 10));        // returns empty OptionalByte
         * }</pre>
         *
         * @param <E> the type of exception the mapping function may throw
         * @param mapper the mapping function to apply to the value, if present
         * @return the result of applying an {@code OptionalByte}-bearing mapping
         *         function to the value of this {@code OptionalByte}, if a value is
         *         present, otherwise an empty {@code OptionalByte}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws NullPointerException if a value is present and {@code mapper} returns {@code null}
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalByte flatMap(final Throwables.ByteFunction<OptionalByte, E> mapper)
                throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return N.requireNonNull(mapper.apply(value), MAPPER_RETURNED_NULL);
            } else {
                return empty();
            }
        }

        /**
         * If no value is present, returns an {@code OptionalByte} produced by the
         * supplying function. Otherwise returns this {@code OptionalByte}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).or(() -> OptionalByte.of((byte) 10));  // returns OptionalByte with (byte) 42
         * OptionalByte.empty().or(() -> OptionalByte.of((byte) 10));        // returns OptionalByte with (byte) 10
         * }</pre>
         *
         * @param supplier the supplying function that produces an {@code OptionalByte}
         *        to be returned
         * @return this {@code OptionalByte} if a value is present, otherwise an
         *         {@code OptionalByte} produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code supplier} returns {@code null}
         */
        public OptionalByte or(final Supplier<OptionalByte> supplier) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent) {
                return this;
            } else {
                return N.requireNonNull(supplier.get(), SUPPLIER_RETURNED_NULL);
            }
        }

        /**
         * Returns the value if present, otherwise returns zero.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).orElseZero();  // returns (byte) 42
         * OptionalByte.empty().orElseZero();        // returns (byte) 0
         * }</pre>
         *
         * @return the value if present, otherwise {@code 0}
         */
        @Beta
        public byte orElseZero() {
            return isPresent ? value : 0;
        }

        /**
         * Returns the value if present, otherwise returns {@code other}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).orElse((byte) 10);  // returns (byte) 42
         * OptionalByte.empty().orElse((byte) 10);        // returns (byte) 10
         * }</pre>
         *
         * @param other the value to be returned if no value is present
         * @return the value if present, otherwise {@code other}
         */
        public byte orElse(final byte other) {
            return isPresent ? value : other;
        }

        /**
         * Returns the value if present, otherwise returns the result produced by the
         * supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).orElseGet(() -> (byte) 10);  // returns (byte) 42
         * OptionalByte.empty().orElseGet(() -> (byte) 10);        // returns (byte) 10
         * }</pre>
         *
         * @param supplier a supplying function to be invoked to produce a value to be returned
         * @return the value if present, otherwise the result produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         */
        public byte orElseGet(final ByteSupplier supplier) throws IllegalArgumentException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent) {
                return value;
            } else {
                return supplier.getAsByte();
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).orElseThrow();  // returns (byte) 42
         * OptionalByte.empty().orElseThrow();        // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        public byte orElseThrow() throws NoSuchElementException {
            if (isPresent) {
                return value;
            } else {
                throw new NoSuchElementException(NO_VALUE_PRESENT);
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}
         * with the specified error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).orElseThrow("No value present");  // returns the present value
         * OptionalByte.empty().orElseThrow("No value present");        // throws NoSuchElementException("No value present")
         * }</pre>
         *
         * @param errorMessage the error message to use if no value is present
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public byte orElseThrow(final String errorMessage) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(errorMessage);
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}
         * with the specified error message formatted with the provided parameter.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).orElseThrow("No value for key: {}", "id");  // returns the present value
         * OptionalByte.empty().orElseThrow("No value for key: {}", "id");        // throws NoSuchElementException("No value for key: id")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param param the parameter to be substituted into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public byte orElseThrow(final String errorMessage, final Object param) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}
         * with the specified error message formatted with the provided parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).orElseThrow("No value at [{}, {}]", "x", "y");  // returns the present value
         * OptionalByte.empty().orElseThrow("No value at [{}, {}]", "x", "y");        // throws NoSuchElementException("No value at [x, y]")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param param1 the first parameter to be substituted into the error message
         * @param param2 the second parameter to be substituted into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public byte orElseThrow(final String errorMessage, final Object param1, final Object param2) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}
         * with the specified error message formatted with the provided parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).orElseThrow("No value for {}/{}/{}", "a", "b", "c");  // returns the present value
         * OptionalByte.empty().orElseThrow("No value for {}/{}/{}", "a", "b", "c");        // throws NoSuchElementException("No value for a/b/c")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param param1 the first parameter to be substituted into the error message
         * @param param2 the second parameter to be substituted into the error message
         * @param param3 the third parameter to be substituted into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public byte orElseThrow(final String errorMessage, final Object param1, final Object param2, final Object param3) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2, param3));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}
         * with the specified error message formatted with the provided parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");  // returns the present value
         * OptionalByte.empty().orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");        // throws NoSuchElementException("No value for a/b/c/d")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param params the parameters to be substituted into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public final byte orElseThrow(final String errorMessage, final Object... params) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, params));
            }
        }

        /**
         * Returns the value if present, otherwise throws an exception produced by the
         * exception supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).orElseThrow(() -> new IllegalStateException("missing"));  // returns (byte) 42
         * OptionalByte.empty().orElseThrow(() -> new IllegalStateException("missing"));        // throws IllegalStateException
         * }</pre>
         *
         * @param <E> the type of the exception to be thrown
         * @param exceptionSupplier the supplying function that produces an exception to be thrown
         * @return the value if present
         * @throws IllegalArgumentException if {@code exceptionSupplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code exceptionSupplier} returns {@code null}
         * @throws E if no value is present; the non-null throwable produced by {@code exceptionSupplier} is thrown
         */
        public <E extends Throwable> byte orElseThrow(final Supplier<? extends E> exceptionSupplier) throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

            if (isPresent) {
                return value;
            } else {
                throw exceptionSupplier.get();
            }
        }

        /**
         * Returns a {@code ByteStream} containing only the value if present,
         * otherwise returns an empty {@code ByteStream}.
         *
         * <p>This method is useful for converting the optional value into a stream for further processing
         * with stream operations like filtering, mapping, or collecting.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte opt = OptionalByte.of((byte) 42);
         * ByteStream stream = opt.stream();
         * stream.forEach(System.out::println);  // prints 42
         *
         * OptionalByte empty = OptionalByte.empty();
         * ByteStream emptyStream = empty.stream();
         * // emptyStream contains no elements
         * }</pre>
         *
         * @return the optional value as a {@code ByteStream}
         */
        public ByteStream stream() {
            if (isPresent) {
                return ByteStream.of(value);
            } else {
                return ByteStream.empty();
            }
        }

        /**
         * Returns a {@code List} containing only the value if present,
         * otherwise returns an empty {@code List}.
         *
         * <p>The returned list is mutable and can be modified after creation.
         * This method is useful for integrating optional values with APIs that expect collections.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte opt = OptionalByte.of((byte) 42);
         * List<Byte> list = opt.toList();
         * System.out.println(list);  // prints [42]
         *
         * OptionalByte empty = OptionalByte.empty();
         * List<Byte> emptyList = empty.toList();
         * System.out.println(emptyList);  // prints []
         * }</pre>
         *
         * @return a {@code List} containing the optional value if present, otherwise an empty list
         */
        public List<Byte> toList() {
            if (isPresent) {
                final List<Byte> list = new ArrayList<>(1);
                list.add(value);
                return list;
            } else {
                return new ArrayList<>();
            }
        }

        /**
         * Returns a {@code Set} containing only the value if present,
         * otherwise returns an empty {@code Set}.
         *
         * <p>The returned set is mutable and can be modified after creation.
         * This method is useful for integrating optional values with APIs that expect set collections.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte opt = OptionalByte.of((byte) 42);
         * Set<Byte> set = opt.toSet();
         * System.out.println(set);  // prints [42]
         *
         * OptionalByte empty = OptionalByte.empty();
         * Set<Byte> emptySet = empty.toSet();
         * System.out.println(emptySet);  // prints []
         * }</pre>
         *
         * @return a {@code Set} containing the optional value if present, otherwise an empty set
         */
        public Set<Byte> toSet() {
            if (isPresent) {
                final Set<Byte> set = N.newHashSet(1);
                set.add(value);
                return set;
            } else {
                return N.newHashSet();
            }
        }

        /**
         * Returns an {@code ImmutableList} containing only the value if present,
         * otherwise returns an empty {@code ImmutableList}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).toImmutableList();  // returns [42]
         * OptionalByte.empty().toImmutableList();        // returns []
         * }</pre>
         *
         * @return an {@code ImmutableList} containing the optional value if present, otherwise an empty immutable list
         */
        public ImmutableList<Byte> toImmutableList() {
            if (isPresent()) {
                return ImmutableList.of(value);
            } else {
                return ImmutableList.empty();
            }
        }

        /**
         * Returns an {@code ImmutableSet} containing only the value if present,
         * otherwise returns an empty {@code ImmutableSet}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).toImmutableSet();  // returns [42]
         * OptionalByte.empty().toImmutableSet();        // returns []
         * }</pre>
         *
         * @return an {@code ImmutableSet} containing the optional value if present, otherwise an empty immutable set
         */
        public ImmutableSet<Byte> toImmutableSet() {
            if (isPresent()) {
                return ImmutableSet.of(value);
            } else {
                return ImmutableSet.empty();
            }
        }

        /**
         * Returns an {@code Optional} containing the boxed {@code Byte} value if present, otherwise returns an empty {@code Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).boxed().get();  // returns (byte) 42
         * OptionalByte.empty().boxed().isPresent();  // returns false
         * }</pre>
         *
         * @return an {@code Optional} containing the boxed {@code Byte} value if present, otherwise an empty {@code Optional}
         */
        public Optional<Byte> boxed() {
            if (isPresent) {
                return Optional.of(value);
            } else {
                return Optional.empty();
            }
        }

        /**
         * Compares this {@code OptionalByte} to the specified {@code OptionalByte}.
         * The comparison is first based on the presence of a value; an {@code OptionalByte}
         * with a value is considered greater than an empty {@code OptionalByte}.
         * If both are present, the comparison is based on the contained values.
         * A {@code null} argument is rejected, as required by {@link Comparable}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).compareTo(OptionalByte.of((byte) 10));  // returns positive (42 > 10)
         * OptionalByte.empty().compareTo(OptionalByte.of((byte) 10));        // returns negative (empty first)
         * OptionalByte.empty().compareTo(OptionalByte.empty());              // returns 0
         * }</pre>
         *
         * @param optional the {@code OptionalByte} to be compared, must not be {@code null}
         * @return a negative integer, zero, or a positive integer as this
         *         {@code OptionalByte} is less than, equal to, or greater than the
         *         specified {@code OptionalByte}
         * @throws NullPointerException if {@code optional} is {@code null}
         */
        @Override
        public int compareTo(final OptionalByte optional) throws NullPointerException {
            // N.requireNonNull, as OptionalInt/Long/Float/Double do: message "'optional' cannot be null" (r151: "optional";
            // review 2026-11-26 nit I5e).
            N.requireNonNull(optional, cs.optional);

            if (!optional.isPresent) {
                return isPresent ? 1 : 0;
            }

            if (!isPresent) {
                return -1;
            }

            return Byte.compare(value, optional.value);
        }

        /**
         * Indicates whether some other object is "equal to" this {@code OptionalByte}.
         *
         * <p>Two {@code OptionalByte} instances are equal if they are both empty, or if they are both
         * present and hold the same {@code byte} value. A present instance is never equal to an empty one,
         * and no object of any other type is equal to this one.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).equals(OptionalByte.of((byte) 42));  // returns true
         * OptionalByte.of((byte) 42).equals(OptionalByte.of((byte) 10));  // returns false
         * OptionalByte.of((byte) 42).equals(OptionalByte.empty());        // returns false
         * OptionalByte.empty().equals(OptionalByte.empty());              // returns true
         * }</pre>
         *
         * @param obj an object to be tested for equality
         * @return {@code true} if the other object is "equal to" this object, otherwise {@code false}
         */
        @SuppressFBWarnings
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof OptionalByte other) {
                return (isPresent && other.isPresent) ? value == other.value : isPresent == other.isPresent;
            }

            return false;
        }

        /**
         * Returns a hash code based on the presence and value (derived from the value's hash code) if present, otherwise returns {@code 0} (zero).
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).hashCode();  // returns hash code based on presence and value
         * OptionalByte.empty().hashCode();        // returns 0
         * }</pre>
         *
         * @return a hash code based on the presence and value if present, otherwise {@code 0}
         */
        @Override
        public int hashCode() {
            return isPresent ? 1 + N.hashCode(value) * 31 : 0;
        }

        /**
         * Returns a non-empty string representation of this {@code OptionalByte} suitable for debugging.
         * If a value is present, the result is {@code "OptionalByte["} followed by the value and {@code "]"}.
         * If no value is present, the result is {@code "OptionalByte.empty"}.
         * The exact format is unspecified and may vary between versions.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalByte.of((byte) 42).toString();  // returns e.g. "OptionalByte[42]"
         * OptionalByte.empty().toString();        // returns e.g. "OptionalByte.empty"
         * }</pre>
         *
         * @return the string representation of this instance
         */
        @Override
        public String toString() {
            if (isPresent) {
                return "OptionalByte[" + value + "]";
            }

            return "OptionalByte.empty";
        }
    }

    /**
     * A container object which may or may not contain a short value.
     * If a value is present, {@code isPresent()} returns {@code true} and
     * {@code get()} returns the value.
     */
    @com.landawn.abacus.annotation.Immutable
    public static final class OptionalShort implements Comparable<OptionalShort>, Immutable {

        /** The singleton empty instance. */
        private static final OptionalShort EMPTY = new OptionalShort();

        /** The minimum short value that is cached (inclusive): {@code -128}. */
        private static final short MIN_CACHED_VALUE = -128;

        /** The maximum short value that is cached (inclusive): {@code 256}. */
        private static final short MAX_CACHED_VALUE = 256;

        /** Pre-allocated cache of {@code OptionalShort} instances for values in the range [{@code -128}, {@code 256}]. */
        private static final OptionalShort[] cached = new OptionalShort[MAX_CACHED_VALUE - MIN_CACHED_VALUE + 1];

        static {
            for (int i = 0; i < cached.length; i++) {
                cached[i] = new OptionalShort((short) (i + MIN_CACHED_VALUE));
            }
        }

        private final short value;

        private final boolean isPresent;

        private OptionalShort() {
            value = 0;
            isPresent = false;
        }

        private OptionalShort(final short value) {
            this.value = value;
            isPresent = true;
        }

        /**
         * Returns an empty {@code OptionalShort} instance. No value is present for this
         * {@code OptionalShort}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort empty = OptionalShort.empty();
         * empty.isPresent();   // returns false
         * }</pre>
         *
         * @return an empty {@code OptionalShort}
         */
        public static OptionalShort empty() {
            return EMPTY;
        }

        /**
         * Returns an {@code OptionalShort} with the specified value present.
         * For values between {@code -128} and {@code 256} inclusive, cached instances are returned.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort opt = OptionalShort.of((short) 42);
         * opt.get();   // returns (short) 42
         * }</pre>
         *
         * @param value the short value to be present
         * @return an {@code OptionalShort} with the value present
         */
        public static OptionalShort of(final short value) {
            return value >= MIN_CACHED_VALUE && value <= MAX_CACHED_VALUE ? cached[value - MIN_CACHED_VALUE] : new OptionalShort(value);
        }

        /**
         * Returns an {@code OptionalShort} describing the specified value, if {@code non-null},
         * otherwise returns an empty {@code OptionalShort}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.ofNullable(null);                       // returns empty OptionalShort
         * OptionalShort.ofNullable(Short.valueOf((short) 42));  // returns OptionalShort with (short) 42
         * }</pre>
         *
         * @param value the possibly-null value to describe
         * @return an {@code OptionalShort} with a present value if the specified value
         *         is {@code non-null}, otherwise an empty {@code OptionalShort}
         */
        public static OptionalShort ofNullable(final Short value) {
            if (value == null) {
                return empty();
            } else {
                return OptionalShort.of(value);
            }
        }

        /**
         * Returns the short value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).get();  // returns (short) 42
         * OptionalShort.empty().get();         // throws NoSuchElementException
         * }</pre>
         *
         * @return the short value held by this {@code OptionalShort}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public short get() throws NoSuchElementException {
            return orElseThrow();
        }

        /**
         * Returns the short value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).getAsShort();  // returns (short) 42
         * OptionalShort.empty().getAsShort();         // throws NoSuchElementException
         * }</pre>
         *
         * @return the short value held by this {@code OptionalShort}
         * @throws NoSuchElementException if no value is present
         * @see #get()
         */
        @Beta
        public short getAsShort() throws NoSuchElementException { // For AI
            return orElseThrow();
        }

        /**
         * Returns {@code true} if a value is present, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).isPresent();  // returns true
         * OptionalShort.empty().isPresent();         // returns false
         * }</pre>
         *
         * @return {@code true} if a value is present, otherwise {@code false}
         */
        public boolean isPresent() {
            return isPresent;
        }

        /**
         * Returns {@code true} if no value is present, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.empty().isEmpty();         // returns true
         * OptionalShort.of((short) 42).isEmpty();  // returns false
         * }</pre>
         *
         * @return {@code true} if no value is present, otherwise {@code false}
         */
        public boolean isEmpty() {
            return !isPresent;
        }

        /**
         * If a value is present, performs the given action with the value,
         * otherwise does nothing.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).ifPresent(val -> System.out.println("Value: " + val));  // prints "Value: 42"
         * OptionalShort.empty().ifPresent(val -> System.out.println("Value: " + val));         // does nothing
         * }</pre>
         *
         * @param <E> the type of exception the action may throw
         * @param action the action to be performed if a value is present
         * @return this {@code OptionalShort}
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         */
        public <E extends Exception> OptionalShort ifPresent(final Throwables.ShortConsumer<E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (isPresent) {
                action.accept(value);
            }

            return this;
        }

        /**
         * If a value is present, performs the given action with the value,
         * otherwise performs the given empty-based action.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));  // prints "Present: 42"
         * OptionalShort.empty().ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));         // prints "Empty"
         * }</pre>
         *
         * @param <E> the type of exception the action may throw
         * @param <E2> the type of exception the empty action may throw
         * @param action the action to be performed if a value is present
         * @param emptyAction the empty-based action to be performed if no value is present
         * @return this {@code OptionalShort}
         * @throws IllegalArgumentException if any of {@code action}, {@code emptyAction} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         * @throws E2 if no value is present and {@code emptyAction} throws
         */
        public <E extends Exception, E2 extends Exception> OptionalShort ifPresentOrElse(final Throwables.ShortConsumer<E> action,
                final Throwables.Runnable<E2> emptyAction) throws IllegalArgumentException, E, E2 {
            N.checkArgNotNull(action, cs.action);
            N.checkArgNotNull(emptyAction, cs.emptyAction);

            if (isPresent) {
                action.accept(value);
            } else {
                emptyAction.run();
            }

            return this;
        }

        /**
         * If a value is present, and the value matches the given predicate,
         * returns an {@code OptionalShort} describing the value, otherwise returns an
         * empty {@code OptionalShort}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).filter(val -> val > 0);  // returns OptionalShort with (short) 42
         * OptionalShort.of((short) 42).filter(val -> val < 0);  // returns empty OptionalShort
         * }</pre>
         *
         * @param <E> the type of exception the predicate may throw
         * @param predicate the predicate to apply to the value, if present
         * @return an {@code OptionalShort} describing the value of this
         *         {@code OptionalShort} if a value is present and the value matches the
         *         given predicate, otherwise an empty {@code OptionalShort}
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws E if a value is present and {@code predicate} throws while testing it
         */
        public <E extends Exception> OptionalShort filter(final Throwables.ShortPredicate<E> predicate) throws IllegalArgumentException, E {
            N.checkArgNotNull(predicate, cs.predicate);

            if (isPresent && predicate.test(value)) {
                return this;
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, applies the provided mapping function to it,
         * and returns an {@code OptionalShort} describing the result.
         * Otherwise returns an empty {@code OptionalShort}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).map(val -> (short) (val + 1));  // returns OptionalShort with incremented value
         * OptionalShort.empty().map(val -> val);                       // returns empty OptionalShort
         * }</pre>
         *
         * @param <E> the type of exception the mapping function may throw
         * @param mapper the mapping function to apply to the value, if present
         * @return an {@code OptionalShort} describing the result of applying the mapping
         *         function to the value of this {@code OptionalShort}, if a value is
         *         present, otherwise an empty {@code OptionalShort}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalShort map(final Throwables.ShortUnaryOperator<E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalShort.of(mapper.applyAsShort(value));
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, applies the provided {@code Short}-to-{@code int} mapping
         * function to the boxed value, and returns an {@code OptionalInt} describing the result.
         * Otherwise returns an empty {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).mapToInt(val -> 1);  // returns OptionalInt with 1
         * OptionalShort.empty().mapToInt(val -> 1);         // returns empty OptionalInt
         * }</pre>
         *
         * @param <E> the type of exception the mapping function may throw
         * @param mapper the mapping function to apply to the value, if present
         * @return an {@code OptionalInt} describing the result of applying the mapping
         *         function to the value of this {@code OptionalShort}, if a value is
         *         present, otherwise an empty {@code OptionalInt}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalInt mapToInt(final Throwables.ToIntFunction<? super Short, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalInt.of(mapper.applyAsInt(value));
            } else {
                return OptionalInt.empty();
            }
        }

        /**
         * If a value is present, returns an {@code Optional} describing (as if by
         * {@link Optional#ofNullable(Object)}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code Optional}.
         * If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).mapToObj(val -> "Result: " + val);  // returns Optional with result
         * OptionalShort.empty().mapToObj(val -> "Result: " + val);         // returns empty Optional
         * }</pre>
         *
         * @param <T> the type of the result of the mapping function
         * @param <E> the type of exception the mapping function may throw
         * @param mapper the mapping function to apply to the value, if present
         * @return an {@code Optional} describing the result of applying a mapping
         *         function to the value of this {@code OptionalShort}, if a value is
         *         present, otherwise an empty {@code Optional}.
         *         If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <T, E extends Exception> Optional<T> mapToObj(final Throwables.ShortFunction<? extends T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return Optional.ofNullable(mapper.apply(value));
            } else {
                return Optional.empty();
            }
        }

        /**
         * If a value is present, applies the provided {@code OptionalShort}-bearing
         * mapping function to it, and returns the result. Otherwise returns an
         * empty {@code OptionalShort}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).flatMap(val -> OptionalShort.of((short) 10));  // returns OptionalShort with (short) 10
         * OptionalShort.empty().flatMap(val -> OptionalShort.of((short) 10));         // returns empty OptionalShort
         * }</pre>
         *
         * @param <E> the type of exception the mapping function may throw
         * @param mapper the mapping function to apply to the value, if present
         * @return the result of applying an {@code OptionalShort}-bearing mapping
         *         function to the value of this {@code OptionalShort}, if a value is
         *         present, otherwise an empty {@code OptionalShort}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws NullPointerException if a value is present and {@code mapper} returns {@code null}
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalShort flatMap(final Throwables.ShortFunction<OptionalShort, E> mapper)
                throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return N.requireNonNull(mapper.apply(value), MAPPER_RETURNED_NULL);
            } else {
                return empty();
            }
        }

        /**
         * If no value is present, returns an {@code OptionalShort} produced by the
         * supplying function. Otherwise returns this {@code OptionalShort}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).or(() -> OptionalShort.of((short) 10));  // returns OptionalShort with (short) 42
         * OptionalShort.empty().or(() -> OptionalShort.of((short) 10));         // returns OptionalShort with (short) 10
         * }</pre>
         *
         * @param supplier the supplying function that produces an {@code OptionalShort}
         *        to be returned
         * @return this {@code OptionalShort} if a value is present, otherwise an
         *         {@code OptionalShort} produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code supplier} returns {@code null}
         */
        public OptionalShort or(final Supplier<OptionalShort> supplier) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent) {
                return this;
            } else {
                return N.requireNonNull(supplier.get(), SUPPLIER_RETURNED_NULL);
            }
        }

        /**
         * Returns the value if present, otherwise returns zero.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).orElseZero();  // returns (short) 42
         * OptionalShort.empty().orElseZero();         // returns (short) 0
         * }</pre>
         *
         * @return the value if present, otherwise {@code 0}
         */
        @Beta
        public short orElseZero() {
            return isPresent ? value : 0;
        }

        /**
         * Returns the value if present, otherwise returns {@code other}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).orElse((short) 10);  // returns (short) 42
         * OptionalShort.empty().orElse((short) 10);         // returns (short) 10
         * }</pre>
         *
         * @param other the value to be returned if no value is present
         * @return the value if present, otherwise {@code other}
         */
        public short orElse(final short other) {
            return isPresent ? value : other;
        }

        /**
         * Returns the value if present, otherwise returns the result produced by the
         * supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).orElseGet(() -> (short) 10);  // returns (short) 42
         * OptionalShort.empty().orElseGet(() -> (short) 10);         // returns (short) 10
         * }</pre>
         *
         * @param supplier a supplying function to be invoked to produce a value to be returned
         * @return the value if present, otherwise the result produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         */
        public short orElseGet(final ShortSupplier supplier) throws IllegalArgumentException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent) {
                return value;
            } else {
                return supplier.getAsShort();
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).orElseThrow();  // returns (short) 42
         * OptionalShort.empty().orElseThrow();         // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        public short orElseThrow() throws NoSuchElementException {
            if (isPresent) {
                return value;
            } else {
                throw new NoSuchElementException(NO_VALUE_PRESENT);
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}
         * with the specified error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).orElseThrow("No value present");  // returns the present value
         * OptionalShort.empty().orElseThrow("No value present");         // throws NoSuchElementException("No value present")
         * }</pre>
         *
         * @param errorMessage the error message to use if no value is present
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public short orElseThrow(final String errorMessage) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(errorMessage);
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}
         * with the specified error message formatted with the provided parameter.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).orElseThrow("No value for key: {}", "id");  // returns the present value
         * OptionalShort.empty().orElseThrow("No value for key: {}", "id");         // throws NoSuchElementException("No value for key: id")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param param the parameter to be substituted into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public short orElseThrow(final String errorMessage, final Object param) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}
         * with the specified error message formatted with the provided parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).orElseThrow("No value at [{}, {}]", "x", "y");  // returns the present value
         * OptionalShort.empty().orElseThrow("No value at [{}, {}]", "x", "y");         // throws NoSuchElementException("No value at [x, y]")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param param1 the first parameter to be substituted into the error message
         * @param param2 the second parameter to be substituted into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public short orElseThrow(final String errorMessage, final Object param1, final Object param2) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}
         * with the specified error message formatted with the provided parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).orElseThrow("No value for {}/{}/{}", "a", "b", "c");  // returns the present value
         * OptionalShort.empty().orElseThrow("No value for {}/{}/{}", "a", "b", "c");         // throws NoSuchElementException("No value for a/b/c")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param param1 the first parameter to be substituted into the error message
         * @param param2 the second parameter to be substituted into the error message
         * @param param3 the third parameter to be substituted into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public short orElseThrow(final String errorMessage, final Object param1, final Object param2, final Object param3) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2, param3));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}
         * with the specified error message formatted with the provided parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");  // returns the present value
         * OptionalShort.empty().orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");         // throws NoSuchElementException("No value for a/b/c/d")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param params the parameters to be substituted into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public final short orElseThrow(final String errorMessage, final Object... params) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, params));
            }
        }

        /**
         * Returns the value if present, otherwise throws an exception produced by the
         * exception supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).orElseThrow(() -> new IllegalStateException("missing"));  // returns (short) 42
         * OptionalShort.empty().orElseThrow(() -> new IllegalStateException("missing"));         // throws IllegalStateException
         * }</pre>
         *
         * @param <E> the type of the exception to be thrown
         * @param exceptionSupplier the supplying function that produces an exception to be thrown
         * @return the value if present
         * @throws IllegalArgumentException if {@code exceptionSupplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code exceptionSupplier} returns {@code null}
         * @throws E if no value is present; the non-null throwable produced by {@code exceptionSupplier} is thrown
         */
        public <E extends Throwable> short orElseThrow(final Supplier<? extends E> exceptionSupplier) throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

            if (isPresent) {
                return value;
            } else {
                throw exceptionSupplier.get();
            }
        }

        /**
         * Returns a {@code ShortStream} containing only the value if present,
         * otherwise returns an empty {@code ShortStream}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).stream().count();  // returns 1
         * OptionalShort.empty().stream().count();         // returns 0
         * }</pre>
         *
         * @return the optional value as a {@code ShortStream}
         */
        public ShortStream stream() {
            if (isPresent) {
                return ShortStream.of(value);
            } else {
                return ShortStream.empty();
            }
        }

        /**
         * Returns a {@code List} containing only the value if present,
         * otherwise returns an empty {@code List}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).toList();  // returns [42]
         * OptionalShort.empty().toList();         // returns []
         * }</pre>
         *
         * @return a {@code List} containing the optional value if present, otherwise an empty list
         */
        public List<Short> toList() {
            if (isPresent) {
                final List<Short> list = new ArrayList<>(1);
                list.add(value);
                return list;
            } else {
                return new ArrayList<>();
            }
        }

        /**
         * Returns a {@code Set} containing only the value if present,
         * otherwise returns an empty {@code Set}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).toSet();  // returns [42]
         * OptionalShort.empty().toSet();         // returns []
         * }</pre>
         *
         * @return a {@code Set} containing the optional value if present, otherwise an empty set
         */
        public Set<Short> toSet() {
            if (isPresent) {
                final Set<Short> set = N.newHashSet(1);
                set.add(value);
                return set;
            } else {
                return N.newHashSet();
            }
        }

        /**
         * Returns an {@code ImmutableList} containing only the value if present,
         * otherwise returns an empty {@code ImmutableList}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).toImmutableList();  // returns [42]
         * OptionalShort.empty().toImmutableList();         // returns []
         * }</pre>
         *
         * @return an {@code ImmutableList} containing the optional value if present, otherwise an empty immutable list
         */
        public ImmutableList<Short> toImmutableList() {
            if (isPresent()) {
                return ImmutableList.of(value);
            } else {
                return ImmutableList.empty();
            }
        }

        /**
         * Returns an {@code ImmutableSet} containing only the value if present,
         * otherwise returns an empty {@code ImmutableSet}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).toImmutableSet();  // returns [42]
         * OptionalShort.empty().toImmutableSet();         // returns []
         * }</pre>
         *
         * @return an {@code ImmutableSet} containing the optional value if present, otherwise an empty immutable set
         */
        public ImmutableSet<Short> toImmutableSet() {
            if (isPresent()) {
                return ImmutableSet.of(value);
            } else {
                return ImmutableSet.empty();
            }
        }

        /**
         * Returns an {@code Optional} containing the boxed {@code Short} value if present, otherwise returns an empty {@code Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).boxed().get();  // returns (short) 42
         * OptionalShort.empty().boxed().isPresent();   // returns false
         * }</pre>
         *
         * @return an {@code Optional} containing the boxed {@code Short} value if present, otherwise an empty {@code Optional}
         */
        public Optional<Short> boxed() {
            if (isPresent) {
                return Optional.of(value);
            } else {
                return Optional.empty();
            }
        }

        /**
         * Compares this {@code OptionalShort} to the specified {@code OptionalShort}.
         * The comparison is first based on the presence of a value; an {@code OptionalShort}
         * with a value is considered greater than an empty {@code OptionalShort}.
         * If both are present, the comparison is based on the contained values.
         * A {@code null} argument is rejected, as required by {@link Comparable}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).compareTo(OptionalShort.of((short) 10));  // returns positive (42 > 10)
         * OptionalShort.empty().compareTo(OptionalShort.of((short) 10));         // returns negative (empty first)
         * OptionalShort.empty().compareTo(OptionalShort.empty());                // returns 0
         * }</pre>
         *
         * @param optional the {@code OptionalShort} to be compared, must not be {@code null}
         * @return a negative integer, zero, or a positive integer as this
         *         {@code OptionalShort} is less than, equal to, or greater than the
         *         specified {@code OptionalShort}
         * @throws NullPointerException if {@code optional} is {@code null}
         */
        @Override
        public int compareTo(final OptionalShort optional) throws NullPointerException {
            // N.requireNonNull, as OptionalInt/Long/Float/Double do: message "'optional' cannot be null" (r151: "optional";
            // review 2026-11-26 nit I5e).
            N.requireNonNull(optional, cs.optional);

            if (!optional.isPresent) {
                return isPresent ? 1 : 0;
            }

            if (!isPresent) {
                return -1;
            }

            return Short.compare(value, optional.value);
        }

        /**
         * Indicates whether some other object is "equal to" this {@code OptionalShort}.
         *
         * <p>Two {@code OptionalShort} instances are equal if they are both empty, or if they are both
         * present and hold the same {@code short} value. A present instance is never equal to an empty one,
         * and no object of any other type is equal to this one.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).equals(OptionalShort.of((short) 42));  // returns true
         * OptionalShort.of((short) 42).equals(OptionalShort.of((short) 10));  // returns false
         * OptionalShort.of((short) 42).equals(OptionalShort.empty());         // returns false
         * OptionalShort.empty().equals(OptionalShort.empty());                // returns true
         * }</pre>
         *
         * @param obj an object to be tested for equality
         * @return {@code true} if the other object is "equal to" this object, otherwise {@code false}
         */
        @SuppressFBWarnings
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof OptionalShort other) {
                return (isPresent && other.isPresent) ? value == other.value : isPresent == other.isPresent;
            }

            return false;
        }

        /**
         * Returns a hash code based on the presence and value (derived from the value's hash code) if present, otherwise returns {@code 0} (zero).
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).hashCode();  // returns hash code based on presence and value
         * OptionalShort.empty().hashCode();         // returns 0
         * }</pre>
         *
         * @return a hash code based on the presence and value if present, otherwise {@code 0}
         */
        @Override
        public int hashCode() {
            return isPresent ? 1 + N.hashCode(value) * 31 : 0;
        }

        /**
         * Returns a non-empty string representation of this {@code OptionalShort} suitable for debugging.
         * If a value is present, the result is {@code "OptionalShort["} followed by the value and {@code "]"}.
         * If no value is present, the result is {@code "OptionalShort.empty"}.
         * The exact format is unspecified and may vary between versions.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalShort.of((short) 42).toString();  // returns e.g. "OptionalShort[42]"
         * OptionalShort.empty().toString();         // returns e.g. "OptionalShort.empty"
         * }</pre>
         *
         * @return the string representation of this instance
         */
        @Override
        public String toString() {
            if (isPresent) {
                return "OptionalShort[" + value + "]";
            }

            return "OptionalShort.empty";
        }
    }

    /**
     * A container object which may or may not contain an int value.
     * If a value is present, {@code isPresent()} returns {@code true} and
     * {@code get()} returns the value.
     *
     * <h2>Comparison with {@link java.util.OptionalInt}</h2>
     *
     * <p>This class is an alternative to the JDK's {@link java.util.OptionalInt} that adds a fuller
     * functional API while remaining interoperable with it (see {@link #from(java.util.OptionalInt)}
     * and {@link #toJdkOptional()}). The main differences are summarized below:</p>
     *
     * <table>
     *   <caption>{@code u.OptionalInt} vs. {@code java.util.OptionalInt}</caption>
     *   <tr>
     *     <th>Aspect</th>
     *     <th>{@code u.OptionalInt} (Abacus)</th>
     *     <th>{@code java.util.OptionalInt} (JDK)</th>
     *   </tr>
     *   <tr>
     *     <td>Functional transforms</td>
     *     <td>{@code filter}, {@code map}, {@code mapToXxx}, {@code mapToObj}, {@code flatMap}</td>
     *     <td>None (only {@code ifPresent}/{@code ifPresentOrElse})</td>
     *   </tr>
     *   <tr>
     *     <td>Alternative supplier</td>
     *     <td>{@code or(Supplier)} returns another {@code OptionalInt}</td>
     *     <td>Not available</td>
     *   </tr>
     *   <tr>
     *     <td>Default-value accessors</td>
     *     <td>{@code orElse}, {@code orElseGet}, {@code orElseZero()}, and {@code orElseThrow(...)} overloads with custom messages</td>
     *     <td>{@code orElse}, {@code orElseGet}, {@code orElseThrow()}, {@code orElseThrow(Supplier)}</td>
     *   </tr>
     *   <tr>
     *     <td>Null-tolerant factory</td>
     *     <td>{@code ofNullable(Integer)}</td>
     *     <td>Not available</td>
     *   </tr>
     *   <tr>
     *     <td>Collection / stream views</td>
     *     <td>{@code stream()}, {@code toList()}, {@code toSet()}, {@code toImmutableList()}, {@code toImmutableSet()}, {@code boxed()}</td>
     *     <td>Only {@code stream()}</td>
     *   </tr>
     *   <tr>
     *     <td>Ordering</td>
     *     <td>Implements {@link Comparable} (an empty optional sorts before any present value)</td>
     *     <td>Not {@code Comparable}</td>
     *   </tr>
     *   <tr>
     *     <td>Checked exceptions</td>
     *     <td>The {@code filter}, {@code map}, {@code mapToXxx}, {@code mapToObj}, {@code flatMap},
     *         {@code ifPresent} and {@code ifPresentOrElse} arguments are {@code Throwables.*} types, so
     *         those lambdas may throw checked exceptions. {@code or(Supplier)},
     *         {@code orElseGet(IntSupplier)} and {@code orElseThrow(Supplier)} take the standard
     *         {@code java.util.function} suppliers, whose bodies may not (though
     *         {@code orElseThrow(Supplier)} still throws the checked exception its supplier returns)</td>
     *     <td>Functional arguments are the standard {@code java.util.function} types</td>
     *   </tr>
     *   <tr>
     *     <td>Value accessor</td>
     *     <td>Both {@code get()} and {@code getAsInt()}</td>
     *     <td>Only {@code getAsInt()}</td>
     *   </tr>
     *   <tr>
     *     <td>JDK interoperability</td>
     *     <td>{@code from(java.util.OptionalInt)} and {@code toJdkOptional()}</td>
     *     <td>&mdash;</td>
     *   </tr>
     * </table>
     *
     * @see java.util.OptionalInt
     * @see Optional
     * @see OptionalLong
     * @see OptionalDouble
     */
    @com.landawn.abacus.annotation.Immutable
    public static final class OptionalInt implements Comparable<OptionalInt>, Immutable {

        /** The singleton empty instance. */
        private static final OptionalInt EMPTY = new OptionalInt();

        /** The minimum int value that is cached (inclusive): {@code -256}. */
        private static final int MIN_CACHED_VALUE = -256;

        /** The maximum int value that is cached (inclusive): {@code 1024}. */
        private static final int MAX_CACHED_VALUE = 1024;

        /** Pre-allocated cache of {@code OptionalInt} instances for values in the range [{@code -256}, {@code 1024}]. */
        private static final OptionalInt[] cached = new OptionalInt[MAX_CACHED_VALUE - MIN_CACHED_VALUE + 1];

        static {
            for (int i = 0; i < cached.length; i++) {
                cached[i] = new OptionalInt(i + MIN_CACHED_VALUE);
            }
        }

        private final int value;

        private final boolean isPresent;

        private OptionalInt() {
            value = 0;
            isPresent = false;
        }

        private OptionalInt(final int value) {
            this.value = value;
            isPresent = true;
        }

        /**
         * Returns an empty {@code OptionalInt} instance. No value is present for this
         * {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt empty = OptionalInt.empty();
         * empty.isPresent();   // returns false
         * }</pre>
         *
         * @return an empty {@code OptionalInt}
         */
        public static OptionalInt empty() {
            return EMPTY;
        }

        /**
         * Returns an {@code OptionalInt} with the specified value present.
         * For values between {@code -256} and {@code 1024} inclusive, cached instances are returned.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt opt = OptionalInt.of(42);
         * opt.get();   // returns 42
         * }</pre>
         *
         * @param value the int value to be present
         * @return an {@code OptionalInt} with the value present
         */
        public static OptionalInt of(final int value) {
            return value >= MIN_CACHED_VALUE && value <= MAX_CACHED_VALUE ? cached[value - MIN_CACHED_VALUE] : new OptionalInt(value);
        }

        /**
         * Returns an {@code OptionalInt} describing the specified value, if {@code non-null},
         * otherwise returns an empty {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Integer nullInt = null;
         * OptionalInt.ofNullable(nullInt);  // returns empty OptionalInt
         * OptionalInt.ofNullable(100);      // returns OptionalInt with 100
         * }</pre>
         *
         * @param value the possibly-null value to describe
         * @return an {@code OptionalInt} with a present value if the specified value
         *         is {@code non-null}, otherwise an empty {@code OptionalInt}
         */
        public static OptionalInt ofNullable(final Integer value) {
            if (value == null) {
                return empty();
            } else {
                return OptionalInt.of(value);
            }
        }

        /**
         * Converts a non-null {@code java.util.OptionalInt} to {@code OptionalInt}.
         * An empty container produces an empty result; a missing container is rejected.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.from(java.util.OptionalInt.of(42));   // contains 42
         * OptionalInt.from(java.util.OptionalInt.empty());  // empty
         * OptionalInt.from(null);                           // throws IllegalArgumentException
         * }</pre>
         *
         * @param optional the non-null container to convert
         * @return a result containing the source value when present, otherwise an empty result
         * @throws IllegalArgumentException if {@code optional} is {@code null}
         */
        public static OptionalInt from(final java.util.OptionalInt optional) throws IllegalArgumentException {
            N.checkArgNotNull(optional, cs.optional);

            if (optional.isEmpty()) {
                return empty();
            } else {
                return of(optional.getAsInt());
            }
        }

        /**
         * Returns the int value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).get();   // returns 42
         * OptionalInt.empty().get();  // throws NoSuchElementException
         * }</pre>
         *
         * @return the int value held by this {@code OptionalInt}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public int get() throws NoSuchElementException {
            return orElseThrow();
        }

        /**
         * Returns the int value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).getAsInt();   // returns 42
         * OptionalInt.empty().getAsInt();  // throws NoSuchElementException
         * }</pre>
         *
         * @return the int value held by this {@code OptionalInt}
         * @throws NoSuchElementException if no value is present
         * @see #get()
         */
        @Beta
        public int getAsInt() throws NoSuchElementException {
            return orElseThrow();
        }

        /**
         * Returns {@code true} if a value is present, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).isPresent();   // returns true
         * OptionalInt.empty().isPresent();  // returns false
         * }</pre>
         *
         * @return {@code true} if a value is present, otherwise {@code false}
         */
        public boolean isPresent() {
            return isPresent;
        }

        /**
         * Returns {@code true} if no value is present, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.empty().isEmpty();  // returns true
         * OptionalInt.of(42).isEmpty();   // returns false
         * }</pre>
         *
         * @return {@code true} if no value is present, otherwise {@code false}
         */
        public boolean isEmpty() {
            return !isPresent;
        }

        /**
         * If a value is present, performs the given action with the value,
         * otherwise does nothing.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).ifPresent(val -> System.out.println("Value: " + val));   // prints "Value: 42"
         * OptionalInt.empty().ifPresent(val -> System.out.println("Value: " + val));  // does nothing
         * }</pre>
         *
         * @param <E> the type of exception the action may throw
         * @param action the action to be performed if a value is present
         * @return this {@code OptionalInt}
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         */
        public <E extends Exception> OptionalInt ifPresent(final Throwables.IntConsumer<E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (isPresent) {
                action.accept(value);
            }

            return this;
        }

        /**
         * If a value is present, performs the given action with the value,
         * otherwise performs the given empty-based action.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));   // prints "Present: 42"
         * OptionalInt.empty().ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));  // prints "Empty"
         * }</pre>
         *
         * @param <E> the type of exception the action may throw
         * @param <E2> the type of exception the empty action may throw
         * @param action the action to be performed if a value is present
         * @param emptyAction the empty-based action to be performed if no value is present
         * @return this {@code OptionalInt}
         * @throws IllegalArgumentException if any of {@code action}, {@code emptyAction} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         * @throws E2 if no value is present and {@code emptyAction} throws
         */
        public <E extends Exception, E2 extends Exception> OptionalInt ifPresentOrElse(final Throwables.IntConsumer<E> action,
                final Throwables.Runnable<E2> emptyAction) throws IllegalArgumentException, E, E2 {
            N.checkArgNotNull(action, cs.action);
            N.checkArgNotNull(emptyAction, cs.emptyAction);

            if (isPresent) {
                action.accept(value);
            } else {
                emptyAction.run();
            }

            return this;
        }

        /**
         * If a value is present, and the value matches the given predicate,
         * returns an {@code OptionalInt} describing the value, otherwise returns an
         * empty {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).filter(val -> val > 0);  // returns OptionalInt with 42
         * OptionalInt.of(42).filter(val -> val < 0);  // returns empty OptionalInt
         * }</pre>
         *
         * @param <E> the type of exception the predicate may throw
         * @param predicate the predicate to apply to the value, if present
         * @return an {@code OptionalInt} describing the value of this
         *         {@code OptionalInt} if a value is present and the value matches the
         *         given predicate, otherwise an empty {@code OptionalInt}
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws E if a value is present and {@code predicate} throws while testing it
         */
        public <E extends Exception> OptionalInt filter(final Throwables.IntPredicate<E> predicate) throws IllegalArgumentException, E {
            N.checkArgNotNull(predicate, cs.predicate);

            if (isPresent && predicate.test(value)) {
                return this;
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, applies the given mapping function to it and returns an {@code OptionalInt} describing the result,
         * otherwise returns an empty {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).map(val -> val + 1);  // returns OptionalInt with 43
         * OptionalInt.empty().map(val -> val);     // returns empty OptionalInt
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalInt} describing the result of applying the mapping function to the value if present,
         *         otherwise an empty {@code OptionalInt}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalInt map(final Throwables.IntUnaryOperator<E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalInt.of(mapper.applyAsInt(value));
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, applies the given mapping function to it and returns an {@code OptionalBoolean} describing the result,
         * otherwise returns an empty {@code OptionalBoolean}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).mapToBoolean(val -> val > 0);  // returns OptionalBoolean of true
         * OptionalInt.empty().mapToBoolean(val -> true);    // returns empty OptionalBoolean
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalBoolean} describing the result of applying the mapping function to the value if present,
         *         otherwise an empty {@code OptionalBoolean}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalBoolean mapToBoolean(final Throwables.ToBooleanFunction<? super Integer, E> mapper)
                throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalBoolean.of(mapper.applyAsBoolean(value));
            } else {
                return OptionalBoolean.empty();
            }
        }

        /**
         * If a value is present, applies the given mapping function to it and returns an {@code OptionalChar} describing the result,
         * otherwise returns an empty {@code OptionalChar}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).mapToChar(val -> 'A');   // returns OptionalChar with 'A'
         * OptionalInt.empty().mapToChar(val -> 'B');  // returns empty OptionalChar
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalChar} describing the result of applying the mapping function to the value if present,
         *         otherwise an empty {@code OptionalChar}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalChar mapToChar(final Throwables.ToCharFunction<? super Integer, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalChar.of(mapper.applyAsChar(value));
            } else {
                return OptionalChar.empty();
            }
        }

        /**
         * If a value is present, applies the given mapping function to it and returns an {@code OptionalLong} describing the result,
         * otherwise returns an empty {@code OptionalLong}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).mapToLong(val -> 1L);   // returns OptionalLong with 1L
         * OptionalInt.empty().mapToLong(val -> 1L);  // returns empty OptionalLong
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalLong} describing the result of applying the mapping function to the value if present,
         *         otherwise an empty {@code OptionalLong}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalLong mapToLong(final Throwables.ToLongFunction<? super Integer, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalLong.of(mapper.applyAsLong(value));
            } else {
                return OptionalLong.empty();
            }
        }

        /**
         * If a value is present, applies the given mapping function to it and returns an {@code OptionalFloat} describing the result,
         * otherwise returns an empty {@code OptionalFloat}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).mapToFloat(val -> 1.0f);   // returns OptionalFloat with 1.0f
         * OptionalInt.empty().mapToFloat(val -> 1.0f);  // returns empty OptionalFloat
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalFloat} describing the result of applying the mapping function to the value if present,
         *         otherwise an empty {@code OptionalFloat}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalFloat mapToFloat(final Throwables.ToFloatFunction<? super Integer, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalFloat.of(mapper.applyAsFloat(value));
            } else {
                return OptionalFloat.empty();
            }
        }

        /**
         * If a value is present, applies the given mapping function to it and returns an {@code OptionalDouble} describing the result,
         * otherwise returns an empty {@code OptionalDouble}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).mapToDouble(val -> 1.0);   // returns OptionalDouble with 1.0
         * OptionalInt.empty().mapToDouble(val -> 1.0);  // returns empty OptionalDouble
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalDouble} describing the result of applying the mapping function to the value if present,
         *         otherwise an empty {@code OptionalDouble}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalDouble mapToDouble(final Throwables.ToDoubleFunction<? super Integer, E> mapper)
                throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalDouble.of(mapper.applyAsDouble(value));
            } else {
                return OptionalDouble.empty();
            }
        }

        /**
         * If a value is present, returns an {@code Optional} describing (as if by
         * {@link Optional#ofNullable(Object)}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code Optional}.
         * If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).mapToObj(val -> "Result: " + val);   // returns Optional with result
         * OptionalInt.empty().mapToObj(val -> "Result: " + val);  // returns empty Optional
         * }</pre>
         *
         * @param <T> the type of the result of the mapper function
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapper function to apply to the value if present
         * @return an {@code Optional} describing the result of applying a mapping
         *         function to the value of this {@code OptionalInt}, if a value is
         *         present, otherwise an empty {@code Optional}.
         *         If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <T, E extends Exception> Optional<T> mapToObj(final Throwables.IntFunction<? extends T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return Optional.ofNullable(mapper.apply(value));
            } else {
                return Optional.empty();
            }
        }

        /**
         * If a value is present, returns the result of applying the given {@code OptionalInt}-bearing mapping function
         * to the value, otherwise returns an empty {@code OptionalInt}.
         *
         * <p>This method is similar to {@link #map(Throwables.IntUnaryOperator)}, but the mapping
         * function is one whose result is already an {@code OptionalInt}, and if invoked,
         * {@code flatMap} does not wrap it within an additional {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).flatMap(val -> OptionalInt.of(10));   // returns OptionalInt with 10
         * OptionalInt.empty().flatMap(val -> OptionalInt.of(10));  // returns empty OptionalInt
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return the result of applying an {@code OptionalInt}-bearing mapping function to the value of this {@code OptionalInt},
         *         if a value is present, otherwise an empty {@code OptionalInt}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws NullPointerException if a value is present and {@code mapper} returns {@code null}
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalInt flatMap(final Throwables.IntFunction<OptionalInt, E> mapper)
                throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return N.requireNonNull(mapper.apply(value), MAPPER_RETURNED_NULL);
            } else {
                return empty();
            }
        }

        /**
         * Returns this {@code OptionalInt} if a value is present, otherwise returns the {@code OptionalInt} produced by the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).or(() -> OptionalInt.of(10));   // returns OptionalInt with 42
         * OptionalInt.empty().or(() -> OptionalInt.of(10));  // returns OptionalInt with 10
         * }</pre>
         *
         * @param supplier the supplying function that produces an {@code OptionalInt} to be returned
         * @return this {@code OptionalInt} if a value is present, otherwise the result of the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code supplier} returns {@code null}
         */
        public OptionalInt or(final Supplier<OptionalInt> supplier) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent) {
                return this;
            } else {
                return N.requireNonNull(supplier.get(), SUPPLIER_RETURNED_NULL);
            }
        }

        /**
         * Returns the value if present, otherwise returns {@code 0}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).orElseZero();   // returns 42
         * OptionalInt.empty().orElseZero();  // returns 0
         * }</pre>
         *
         * @return the value if present, otherwise {@code 0}
         */
        @Beta
        public int orElseZero() {
            return isPresent ? value : 0;
        }

        /**
         * Returns the value if present, otherwise returns the given default value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).orElse(10);   // returns 42
         * OptionalInt.empty().orElse(10);  // returns 10
         * }</pre>
         *
         * @param other the value to be returned if no value is present
         * @return the value if present, otherwise {@code other}
         */
        public int orElse(final int other) {
            return isPresent ? value : other;
        }

        /**
         * Returns the value if present, otherwise returns the result of the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).orElseGet(() -> 10);   // returns 42
         * OptionalInt.empty().orElseGet(() -> 10);  // returns 10
         * }</pre>
         *
         * @param supplier the supplying function that produces a value to be returned
         * @return the value if present, otherwise the result of the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         */
        public int orElseGet(final IntSupplier supplier) throws IllegalArgumentException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent) {
                return value;
            } else {
                return supplier.getAsInt();
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).orElseThrow();   // returns 42
         * OptionalInt.empty().orElseThrow();  // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        public int orElseThrow() throws NoSuchElementException {
            if (isPresent) {
                return value;
            } else {
                throw new NoSuchElementException(NO_VALUE_PRESENT);
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with the given error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).orElseThrow("No value present");   // returns the present value
         * OptionalInt.empty().orElseThrow("No value present");  // throws NoSuchElementException("No value present")
         * }</pre>
         *
         * @param errorMessage the error message to be used in the exception
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public int orElseThrow(final String errorMessage) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(errorMessage);
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with an error message formatted with the given parameter.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).orElseThrow("No value for key: {}", "id");   // returns the present value
         * OptionalInt.empty().orElseThrow("No value for key: {}", "id");  // throws NoSuchElementException("No value for key: id")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param param the parameter for formatting the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public int orElseThrow(final String errorMessage, final Object param) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with an error message formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).orElseThrow("No value at [{}, {}]", "x", "y");   // returns the present value
         * OptionalInt.empty().orElseThrow("No value at [{}, {}]", "x", "y");  // throws NoSuchElementException("No value at [x, y]")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param param1 the first parameter for formatting the error message
         * @param param2 the second parameter for formatting the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public int orElseThrow(final String errorMessage, final Object param1, final Object param2) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with an error message formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).orElseThrow("No value for {}/{}/{}", "a", "b", "c");   // returns the present value
         * OptionalInt.empty().orElseThrow("No value for {}/{}/{}", "a", "b", "c");  // throws NoSuchElementException("No value for a/b/c")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param param1 the first parameter for formatting the error message
         * @param param2 the second parameter for formatting the error message
         * @param param3 the third parameter for formatting the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public int orElseThrow(final String errorMessage, final Object param1, final Object param2, final Object param3) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2, param3));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with an error message formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");   // returns the present value
         * OptionalInt.empty().orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");  // throws NoSuchElementException("No value for a/b/c/d")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param params the parameters for formatting the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public final int orElseThrow(final String errorMessage, final Object... params) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, params));
            }
        }

        /**
         * Returns the value if present, otherwise throws an exception produced by the exception supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).orElseThrow(() -> new IllegalStateException("missing"));   // returns 42
         * OptionalInt.empty().orElseThrow(() -> new IllegalStateException("missing"));  // throws IllegalStateException
         * }</pre>
         *
         * @param <E> the type of the exception to be thrown
         * @param exceptionSupplier the supplying function that produces an exception to be thrown
         * @return the value if present
         * @throws IllegalArgumentException if {@code exceptionSupplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code exceptionSupplier} returns {@code null}
         * @throws E if no value is present; the non-null throwable produced by {@code exceptionSupplier} is thrown
         */
        public <E extends Throwable> int orElseThrow(final Supplier<? extends E> exceptionSupplier) throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

            if (isPresent) {
                return value;
            } else {
                throw exceptionSupplier.get();
            }
        }

        /**
         * Returns an IntStream containing the value if present, otherwise returns an empty IntStream.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).stream().count();   // returns 1
         * OptionalInt.empty().stream().count();  // returns 0
         * }</pre>
         *
         * @return an IntStream containing the value if present, otherwise an empty IntStream
         */
        public IntStream stream() {
            if (isPresent) {
                return IntStream.of(value);
            } else {
                return IntStream.empty();
            }
        }

        /**
         * Returns a List containing the value if present, otherwise returns an empty List.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).toList();   // returns [42]
         * OptionalInt.empty().toList();  // returns []
         * }</pre>
         *
         * @return a List containing the value if present, otherwise an empty List
         */
        public List<Integer> toList() {
            if (isPresent) {
                final List<Integer> list = new ArrayList<>(1);
                list.add(value);
                return list;
            } else {
                return new ArrayList<>();
            }
        }

        /**
         * Returns a Set containing the value if present, otherwise returns an empty Set.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).toSet();   // returns [42]
         * OptionalInt.empty().toSet();  // returns []
         * }</pre>
         *
         * @return a Set containing the value if present, otherwise an empty Set
         */
        public Set<Integer> toSet() {
            if (isPresent) {
                final Set<Integer> set = N.newHashSet(1);
                set.add(value);
                return set;
            } else {
                return N.newHashSet();
            }
        }

        /**
         * Returns an ImmutableList containing the value if present, otherwise returns an empty ImmutableList.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).toImmutableList();   // returns [42]
         * OptionalInt.empty().toImmutableList();  // returns []
         * }</pre>
         *
         * @return an ImmutableList containing the value if present, otherwise an empty ImmutableList
         */
        public ImmutableList<Integer> toImmutableList() {
            if (isPresent()) {
                return ImmutableList.of(value);
            } else {
                return ImmutableList.empty();
            }
        }

        /**
         * Returns an ImmutableSet containing the value if present, otherwise returns an empty ImmutableSet.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).toImmutableSet();   // returns [42]
         * OptionalInt.empty().toImmutableSet();  // returns []
         * }</pre>
         *
         * @return an ImmutableSet containing the value if present, otherwise an empty ImmutableSet
         */
        public ImmutableSet<Integer> toImmutableSet() {
            if (isPresent()) {
                return ImmutableSet.of(value);
            } else {
                return ImmutableSet.empty();
            }
        }

        /**
         * Returns an {@code Optional} containing the boxed {@code Integer} value if present, otherwise returns an empty {@code Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).boxed().get();         // returns 42
         * OptionalInt.empty().boxed().isPresent();  // returns false
         * }</pre>
         *
         * @return an {@code Optional} containing the boxed {@code Integer} value if present, otherwise an empty {@code Optional}
         */
        public Optional<Integer> boxed() {
            if (isPresent) {
                return Optional.of(value);
            } else {
                return Optional.empty();
            }
        }

        /**
         * Converts this {@code OptionalInt} to a {@code java.util.OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).toJdkOptional().getAsInt();    // returns 42
         * OptionalInt.empty().toJdkOptional().isPresent();  // returns false
         * }</pre>
         *
         * @return a {@code java.util.OptionalInt} containing the value if present, otherwise an empty {@code java.util.OptionalInt}
         */
        public java.util.OptionalInt toJdkOptional() {
            if (isPresent) {
                return java.util.OptionalInt.of(value);
            } else {
                return java.util.OptionalInt.empty();
            }
        }

        /**
         * Compares this {@code OptionalInt} with another {@code OptionalInt} for ordering.
         * Empty instances are considered less than non-empty ones.
         * Two empty instances are considered equal.
         * Two non-empty instances are compared by their contained values.
         * A {@code null} argument is rejected, as required by {@link Comparable}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).compareTo(OptionalInt.of(10));    // returns positive (42 > 10)
         * OptionalInt.empty().compareTo(OptionalInt.of(10));   // returns negative (empty first)
         * OptionalInt.empty().compareTo(OptionalInt.empty());  // returns 0
         * }</pre>
         *
         * @param optional the {@code OptionalInt} to be compared, must not be {@code null}
         * @return a negative integer, zero, or a positive integer as this {@code OptionalInt} is less than, equal to,
         *         or greater than the specified {@code OptionalInt}
         * @throws NullPointerException if {@code optional} is {@code null}
         */
        @Override
        public int compareTo(final OptionalInt optional) throws NullPointerException {
            N.requireNonNull(optional, cs.optional);

            if (!optional.isPresent) {
                return isPresent ? 1 : 0;
            }

            if (!isPresent) {
                return -1;
            }

            return Integer.compare(value, optional.value);
        }

        /**
         * Indicates whether some other object is "equal to" this {@code OptionalInt}.
         *
         * <p>Two {@code OptionalInt} instances are equal if they are both empty, or if they are both
         * present and hold the same {@code int} value. A present instance is never equal to an empty one,
         * and no object of any other type is equal to this one.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).equals(OptionalInt.of(42));    // returns true
         * OptionalInt.of(42).equals(OptionalInt.of(10));    // returns false
         * OptionalInt.of(42).equals(OptionalInt.empty());   // returns false
         * OptionalInt.empty().equals(OptionalInt.empty());  // returns true
         * }</pre>
         *
         * @param obj an object to be tested for equality
         * @return {@code true} if the other object is "equal to" this object, otherwise {@code false}
         */
        @SuppressFBWarnings
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof OptionalInt other) {
                return (isPresent && other.isPresent) ? value == other.value : isPresent == other.isPresent;
            }

            return false;
        }

        /**
         * Returns a hash code based on the presence and value (derived from the value's hash code) if present, otherwise returns {@code 0} (zero).
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).hashCode();   // returns hash code based on presence and value
         * OptionalInt.empty().hashCode();  // returns 0
         * }</pre>
         *
         * @return a hash code based on the presence and value if present, otherwise {@code 0}
         */
        @Override
        public int hashCode() {
            return isPresent ? 1 + N.hashCode(value) * 31 : 0;
        }

        /**
         * Returns a non-empty string representation of this {@code OptionalInt} suitable for debugging.
         * If a value is present, the result is {@code "OptionalInt["} followed by the value and {@code "]"}.
         * If no value is present, the result is {@code "OptionalInt.empty"}.
         * The exact format is unspecified and may vary between versions.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalInt.of(42).toString();   // returns e.g. "OptionalInt[42]"
         * OptionalInt.empty().toString();  // returns e.g. "OptionalInt.empty"
         * }</pre>
         *
         * @return the string representation of this instance
         */
        @Override
        public String toString() {
            if (isPresent) {
                return "OptionalInt[" + value + "]";
            }

            return "OptionalInt.empty";
        }
    }

    /**
     * A container object which may or may not contain a long value.
     * If a value is present, {@code isPresent()} returns {@code true} and
     * {@code get()} returns the value.
     *
     * <h2>Comparison with {@link java.util.OptionalLong}</h2>
     *
     * <p>This class is an alternative to the JDK's {@link java.util.OptionalLong} that adds a fuller
     * functional API while remaining interoperable with it (see {@link #from(java.util.OptionalLong)}
     * and {@link #toJdkOptional()}). The main differences are summarized below:</p>
     *
     * <table>
     *   <caption>{@code u.OptionalLong} vs. {@code java.util.OptionalLong}</caption>
     *   <tr>
     *     <th>Aspect</th>
     *     <th>{@code u.OptionalLong} (Abacus)</th>
     *     <th>{@code java.util.OptionalLong} (JDK)</th>
     *   </tr>
     *   <tr>
     *     <td>Functional transforms</td>
     *     <td>{@code filter}, {@code map}, {@code mapToInt}, {@code mapToDouble}, {@code mapToObj}, {@code flatMap}</td>
     *     <td>None (only {@code ifPresent}/{@code ifPresentOrElse})</td>
     *   </tr>
     *   <tr>
     *     <td>Alternative supplier</td>
     *     <td>{@code or(Supplier)} returns another {@code OptionalLong}</td>
     *     <td>Not available</td>
     *   </tr>
     *   <tr>
     *     <td>Default-value accessors</td>
     *     <td>{@code orElse}, {@code orElseGet}, {@code orElseZero()}, and {@code orElseThrow(...)} overloads with custom messages</td>
     *     <td>{@code orElse}, {@code orElseGet}, {@code orElseThrow()}, {@code orElseThrow(Supplier)}</td>
     *   </tr>
     *   <tr>
     *     <td>Null-tolerant factory</td>
     *     <td>{@code ofNullable(Long)}</td>
     *     <td>Not available</td>
     *   </tr>
     *   <tr>
     *     <td>Collection / stream views</td>
     *     <td>{@code stream()}, {@code toList()}, {@code toSet()}, {@code toImmutableList()}, {@code toImmutableSet()}, {@code boxed()}</td>
     *     <td>Only {@code stream()}</td>
     *   </tr>
     *   <tr>
     *     <td>Ordering</td>
     *     <td>Implements {@link Comparable} (an empty optional sorts before any present value)</td>
     *     <td>Not {@code Comparable}</td>
     *   </tr>
     *   <tr>
     *     <td>Checked exceptions</td>
     *     <td>The {@code filter}, {@code map}, {@code mapToInt}, {@code mapToDouble}, {@code mapToObj}, {@code flatMap},
     *         {@code ifPresent} and {@code ifPresentOrElse} arguments are {@code Throwables.*} types, so
     *         those lambdas may throw checked exceptions. {@code or(Supplier)},
     *         {@code orElseGet(LongSupplier)} and {@code orElseThrow(Supplier)} take the standard
     *         {@code java.util.function} suppliers, whose bodies may not (though
     *         {@code orElseThrow(Supplier)} still throws the checked exception its supplier returns)</td>
     *     <td>Functional arguments are the standard {@code java.util.function} types</td>
     *   </tr>
     *   <tr>
     *     <td>Value accessor</td>
     *     <td>Both {@code get()} and {@code getAsLong()}</td>
     *     <td>Only {@code getAsLong()}</td>
     *   </tr>
     *   <tr>
     *     <td>JDK interoperability</td>
     *     <td>{@code from(java.util.OptionalLong)} and {@code toJdkOptional()}</td>
     *     <td>&mdash;</td>
     *   </tr>
     * </table>
     *
     * @see java.util.OptionalLong
     * @see Optional
     * @see OptionalInt
     * @see OptionalDouble
     */
    @com.landawn.abacus.annotation.Immutable
    public static final class OptionalLong implements Comparable<OptionalLong>, Immutable {

        /** The singleton empty instance. */
        private static final OptionalLong EMPTY = new OptionalLong();

        /** The minimum long value that is cached (inclusive): {@code -256}. */
        private static final long MIN_CACHED_VALUE = -256;

        /** The maximum long value that is cached (inclusive): {@code 1024}. */
        private static final long MAX_CACHED_VALUE = 1024;

        /** Pre-allocated cache of {@code OptionalLong} instances for values in the range [{@code -256}, {@code 1024}]. */
        private static final OptionalLong[] cached = new OptionalLong[(int) (MAX_CACHED_VALUE - MIN_CACHED_VALUE + 1)];

        static {
            for (int i = 0; i < cached.length; i++) {
                cached[i] = new OptionalLong(i + MIN_CACHED_VALUE);
            }
        }

        private final long value;

        private final boolean isPresent;

        private OptionalLong() {
            value = 0;
            isPresent = false;
        }

        private OptionalLong(final long value) {
            this.value = value;
            isPresent = true;
        }

        /**
         * Returns an empty {@code OptionalLong} instance. No value is present for this {@code OptionalLong}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong empty = OptionalLong.empty();
         * empty.isPresent();   // returns false
         * }</pre>
         *
         * @return an empty {@code OptionalLong}
         */
        public static OptionalLong empty() {
            return EMPTY;
        }

        /**
         * Returns an {@code OptionalLong} with the specified value present.
         * For values between {@code -256} and {@code 1024} inclusive, cached instances are returned.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong opt = OptionalLong.of(42L);
         * opt.get();   // returns 42L
         * }</pre>
         *
         * @param value the value to be present
         * @return an {@code OptionalLong} with the value present
         */
        public static OptionalLong of(final long value) {
            return value >= MIN_CACHED_VALUE && value <= MAX_CACHED_VALUE ? cached[(int) (value - MIN_CACHED_VALUE)] : new OptionalLong(value);
        }

        /**
         * Returns an {@code OptionalLong} describing the given value, if {@code non-null}, otherwise returns an empty {@code OptionalLong}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.ofNullable(null);               // returns empty OptionalLong
         * OptionalLong.ofNullable(Long.valueOf(42L));  // returns OptionalLong with 42L
         * }</pre>
         *
         * @param value the possibly-null value
         * @return an {@code OptionalLong} with a present value if the specified value is {@code non-null}, otherwise an empty {@code OptionalLong}
         */
        public static OptionalLong ofNullable(final Long value) {
            if (value == null) {
                return empty();
            } else {
                return OptionalLong.of(value);
            }
        }

        /**
         * Converts a non-null {@code java.util.OptionalLong} to {@code OptionalLong}.
         * An empty container produces an empty result; a missing container is rejected.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.from(java.util.OptionalLong.of(42L));  // contains 42L
         * OptionalLong.from(java.util.OptionalLong.empty());  // empty
         * OptionalLong.from(null);                            // throws IllegalArgumentException
         * }</pre>
         *
         * @param optional the non-null container to convert
         * @return a result containing the source value when present, otherwise an empty result
         * @throws IllegalArgumentException if {@code optional} is {@code null}
         */
        public static OptionalLong from(final java.util.OptionalLong optional) throws IllegalArgumentException {
            N.checkArgNotNull(optional, cs.optional);

            if (optional.isEmpty()) {
                return empty();
            } else {
                return of(optional.getAsLong());
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).get();  // returns 42L
         * OptionalLong.empty().get();  // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public long get() throws NoSuchElementException {
            return orElseThrow();
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).getAsLong();  // returns 42L
         * OptionalLong.empty().getAsLong();  // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         * @see #get()
         */
        @Beta
        public long getAsLong() throws NoSuchElementException {
            return orElseThrow();
        }

        /**
         * Returns {@code true} if a value is present, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).isPresent();  // returns true
         * OptionalLong.empty().isPresent();  // returns false
         * }</pre>
         *
         * @return {@code true} if a value is present, otherwise {@code false}
         */
        public boolean isPresent() {
            return isPresent;
        }

        /**
         * Returns {@code true} if no value is present, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.empty().isEmpty();  // returns true
         * OptionalLong.of(42L).isEmpty();  // returns false
         * }</pre>
         *
         * @return {@code true} if no value is present, otherwise {@code false}
         */
        public boolean isEmpty() {
            return !isPresent;
        }

        /**
         * If a value is present, performs the given action with the value, otherwise does nothing.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).ifPresent(val -> System.out.println("Value: " + val));  // prints "Value: 42"
         * OptionalLong.empty().ifPresent(val -> System.out.println("Value: " + val));  // does nothing
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param action the action to be performed if a value is present
         * @return this {@code OptionalLong}
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         */
        public <E extends Exception> OptionalLong ifPresent(final Throwables.LongConsumer<E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (isPresent) {
                action.accept(value);
            }

            return this;
        }

        /**
         * If a value is present, performs the given action with the value, otherwise performs the given empty-based action.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));  // prints "Present: 42"
         * OptionalLong.empty().ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));  // prints "Empty"
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param <E2> the type of exception that the empty action may throw
         * @param action the action to be performed if a value is present
         * @param emptyAction the empty-based action to be performed if no value is present
         * @return this {@code OptionalLong}
         * @throws IllegalArgumentException if any of {@code action}, {@code emptyAction} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         * @throws E2 if no value is present and {@code emptyAction} throws
         */
        public <E extends Exception, E2 extends Exception> OptionalLong ifPresentOrElse(final Throwables.LongConsumer<E> action,
                final Throwables.Runnable<E2> emptyAction) throws IllegalArgumentException, E, E2 {
            N.checkArgNotNull(action, cs.action);
            N.checkArgNotNull(emptyAction, cs.emptyAction);

            if (isPresent) {
                action.accept(value);
            } else {
                emptyAction.run();
            }

            return this;
        }

        /**
         * If a value is present, and the value matches the given predicate, returns an {@code OptionalLong} describing the value,
         * otherwise returns an empty {@code OptionalLong}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).filter(val -> val > 0);  // returns OptionalLong with 42L
         * OptionalLong.of(42L).filter(val -> val < 0);  // returns empty OptionalLong
         * }</pre>
         *
         * @param <E> the type of exception that the predicate may throw
         * @param predicate the predicate to apply to the value if present
         * @return an {@code OptionalLong} describing the value if a value is present and matches the predicate,
         *         otherwise an empty {@code OptionalLong}
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws E if a value is present and {@code predicate} throws while testing it
         */
        public <E extends Exception> OptionalLong filter(final Throwables.LongPredicate<E> predicate) throws IllegalArgumentException, E {
            N.checkArgNotNull(predicate, cs.predicate);

            if (isPresent && predicate.test(value)) {
                return this;
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, applies the given mapping function to it and returns an {@code OptionalLong} describing the result,
         * otherwise returns an empty {@code OptionalLong}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).map(val -> val + 1);  // returns OptionalLong with 43L
         * OptionalLong.empty().map(val -> val);      // returns empty OptionalLong
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalLong} describing the result of applying the mapping function to the value if present,
         *         otherwise an empty {@code OptionalLong}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalLong map(final Throwables.LongUnaryOperator<E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalLong.of(mapper.applyAsLong(value));
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, applies the given mapping function to it and returns an {@code OptionalInt} describing the result,
         * otherwise returns an empty {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).mapToInt(val -> 1);  // returns OptionalInt with 1
         * OptionalLong.empty().mapToInt(val -> 1);  // returns empty OptionalInt
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalInt} describing the result of applying the mapping function to the value if present,
         *         otherwise an empty {@code OptionalInt}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalInt mapToInt(final Throwables.ToIntFunction<? super Long, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalInt.of(mapper.applyAsInt(value));
            } else {
                return OptionalInt.empty();
            }
        }

        /**
         * If a value is present, applies the given mapping function to it and returns an {@code OptionalDouble} describing the result,
         * otherwise returns an empty {@code OptionalDouble}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).mapToDouble(val -> 1.0);  // returns OptionalDouble with 1.0
         * OptionalLong.empty().mapToDouble(val -> 1.0);  // returns empty OptionalDouble
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalDouble} describing the result of applying the mapping function to the value if present,
         *         otherwise an empty {@code OptionalDouble}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalDouble mapToDouble(final Throwables.ToDoubleFunction<? super Long, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalDouble.of(mapper.applyAsDouble(value));
            } else {
                return OptionalDouble.empty();
            }
        }

        /**
         * If a value is present, returns an {@code Optional} describing (as if by
         * {@link Optional#ofNullable(Object)}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code Optional}.
         * If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).mapToObj(val -> "Result: " + val);  // returns Optional with result
         * OptionalLong.empty().mapToObj(val -> "Result: " + val);  // returns empty Optional
         * }</pre>
         *
         * @param <T> the type of the result of the mapper function
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapper function to apply to the value if present
         * @return an {@code Optional} describing the result of applying a mapping
         *         function to the value of this {@code OptionalLong}, if a value is
         *         present, otherwise an empty {@code Optional}.
         *         If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <T, E extends Exception> Optional<T> mapToObj(final Throwables.LongFunction<? extends T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return Optional.ofNullable(mapper.apply(value));
            } else {
                return Optional.empty();
            }
        }

        /**
         * If a value is present, returns the result of applying the given {@code OptionalLong}-bearing mapping function
         * to the value, otherwise returns an empty {@code OptionalLong}.
         *
         * <p>This method is similar to {@link #map(Throwables.LongUnaryOperator)}, but the mapping
         * function is one whose result is already an {@code OptionalLong}, and if invoked,
         * {@code flatMap} does not wrap it within an additional {@code OptionalLong}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).flatMap(val -> OptionalLong.of(10L));  // returns OptionalLong with 10L
         * OptionalLong.empty().flatMap(val -> OptionalLong.of(10L));  // returns empty OptionalLong
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return the result of applying an {@code OptionalLong}-bearing mapping function to the value of this {@code OptionalLong},
         *         if a value is present, otherwise an empty {@code OptionalLong}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws NullPointerException if a value is present and {@code mapper} returns {@code null}
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalLong flatMap(final Throwables.LongFunction<OptionalLong, E> mapper)
                throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return N.requireNonNull(mapper.apply(value), MAPPER_RETURNED_NULL);
            } else {
                return empty();
            }
        }

        /**
         * Returns this {@code OptionalLong} if a value is present, otherwise returns the {@code OptionalLong} produced by the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).or(() -> OptionalLong.of(10L));  // returns OptionalLong with 42L
         * OptionalLong.empty().or(() -> OptionalLong.of(10L));  // returns OptionalLong with 10L
         * }</pre>
         *
         * @param supplier the supplying function that produces an {@code OptionalLong} to be returned
         * @return this {@code OptionalLong} if a value is present, otherwise the result of the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code supplier} returns {@code null}
         */
        public OptionalLong or(final Supplier<OptionalLong> supplier) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent) {
                return this;
            } else {
                return N.requireNonNull(supplier.get(), SUPPLIER_RETURNED_NULL);
            }
        }

        /**
         * Returns the value if present, otherwise returns {@code 0}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).orElseZero();  // returns 42L
         * OptionalLong.empty().orElseZero();  // returns 0L
         * }</pre>
         *
         * @return the value if present, otherwise {@code 0}
         */
        @Beta
        public long orElseZero() {
            return isPresent ? value : 0;
        }

        /**
         * Returns the value if present, otherwise returns the given default value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).orElse(10L);  // returns 42L
         * OptionalLong.empty().orElse(10L);  // returns 10L
         * }</pre>
         *
         * @param other the value to be returned if no value is present
         * @return the value if present, otherwise {@code other}
         */
        public long orElse(final long other) {
            return isPresent ? value : other;
        }

        /**
         * Returns the value if present, otherwise returns the result of the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).orElseGet(() -> 10L);  // returns 42L
         * OptionalLong.empty().orElseGet(() -> 10L);  // returns 10L
         * }</pre>
         *
         * @param supplier the supplying function that produces a value to be returned
         * @return the value if present, otherwise the result of the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         */
        public long orElseGet(final LongSupplier supplier) throws IllegalArgumentException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent) {
                return value;
            } else {
                return supplier.getAsLong();
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).orElseThrow();  // returns 42L
         * OptionalLong.empty().orElseThrow();  // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        public long orElseThrow() throws NoSuchElementException {
            if (isPresent) {
                return value;
            } else {
                throw new NoSuchElementException(NO_VALUE_PRESENT);
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with the given error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).orElseThrow("No value present");  // returns the present value
         * OptionalLong.empty().orElseThrow("No value present");  // throws NoSuchElementException("No value present")
         * }</pre>
         *
         * @param errorMessage the error message to be used in the exception
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public long orElseThrow(final String errorMessage) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(errorMessage);
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with an error message formatted with the given parameter.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).orElseThrow("No value for key: {}", "id");  // returns the present value
         * OptionalLong.empty().orElseThrow("No value for key: {}", "id");  // throws NoSuchElementException("No value for key: id")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param param the parameter for formatting the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public long orElseThrow(final String errorMessage, final Object param) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with an error message formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).orElseThrow("No value at [{}, {}]", "x", "y");  // returns the present value
         * OptionalLong.empty().orElseThrow("No value at [{}, {}]", "x", "y");  // throws NoSuchElementException("No value at [x, y]")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param param1 the first parameter for formatting the error message
         * @param param2 the second parameter for formatting the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public long orElseThrow(final String errorMessage, final Object param1, final Object param2) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with an error message formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).orElseThrow("No value for {}/{}/{}", "a", "b", "c");  // returns the present value
         * OptionalLong.empty().orElseThrow("No value for {}/{}/{}", "a", "b", "c");  // throws NoSuchElementException("No value for a/b/c")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param param1 the first parameter for formatting the error message
         * @param param2 the second parameter for formatting the error message
         * @param param3 the third parameter for formatting the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public long orElseThrow(final String errorMessage, final Object param1, final Object param2, final Object param3) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2, param3));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with an error message formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");  // returns the present value
         * OptionalLong.empty().orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");  // throws NoSuchElementException("No value for a/b/c/d")
         * }</pre>
         *
         * @param errorMessage the error message format string
         * @param params the parameters for formatting the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public final long orElseThrow(final String errorMessage, final Object... params) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, params));
            }
        }

        /**
         * Returns the value if present, otherwise throws an exception produced by the exception supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).orElseThrow(() -> new IllegalStateException("missing"));  // returns 42L
         * OptionalLong.empty().orElseThrow(() -> new IllegalStateException("missing"));  // throws IllegalStateException
         * }</pre>
         *
         * @param <E> the type of the exception to be thrown
         * @param exceptionSupplier the supplying function that produces an exception to be thrown
         * @return the value if present
         * @throws IllegalArgumentException if {@code exceptionSupplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code exceptionSupplier} returns {@code null}
         * @throws E if no value is present; the non-null throwable produced by {@code exceptionSupplier} is thrown
         */
        public <E extends Throwable> long orElseThrow(final Supplier<? extends E> exceptionSupplier) throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

            if (isPresent) {
                return value;
            } else {
                throw exceptionSupplier.get();
            }
        }

        /**
         * Returns a LongStream containing the value if present, otherwise returns an empty LongStream.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).stream().count();  // returns 1
         * OptionalLong.empty().stream().count();  // returns 0
         * }</pre>
         *
         * @return a LongStream containing the value if present, otherwise an empty LongStream
         */
        public LongStream stream() {
            if (isPresent) {
                return LongStream.of(value);
            } else {
                return LongStream.empty();
            }
        }

        /**
         * Returns a List containing the value if present, otherwise returns an empty List.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).toList();  // returns [42]
         * OptionalLong.empty().toList();  // returns []
         * }</pre>
         *
         * @return a List containing the value if present, otherwise an empty List
         */
        public List<Long> toList() {
            if (isPresent) {
                final List<Long> list = new ArrayList<>(1);
                list.add(value);
                return list;
            } else {
                return new ArrayList<>();
            }
        }

        /**
         * Returns a Set containing the value if present, otherwise returns an empty Set.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).toSet();  // returns [42]
         * OptionalLong.empty().toSet();  // returns []
         * }</pre>
         *
         * @return a Set containing the value if present, otherwise an empty Set
         */
        public Set<Long> toSet() {
            if (isPresent) {
                final Set<Long> set = N.newHashSet(1);
                set.add(value);
                return set;
            } else {
                return N.newHashSet();
            }
        }

        /**
         * Returns an ImmutableList containing the value if present, otherwise returns an empty ImmutableList.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).toImmutableList();  // returns [42]
         * OptionalLong.empty().toImmutableList();  // returns []
         * }</pre>
         *
         * @return an ImmutableList containing the value if present, otherwise an empty ImmutableList
         */
        public ImmutableList<Long> toImmutableList() {
            if (isPresent()) {
                return ImmutableList.of(value);
            } else {
                return ImmutableList.empty();
            }
        }

        /**
         * Returns an ImmutableSet containing the value if present, otherwise returns an empty ImmutableSet.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).toImmutableSet();  // returns [42]
         * OptionalLong.empty().toImmutableSet();  // returns []
         * }</pre>
         *
         * @return an ImmutableSet containing the value if present, otherwise an empty ImmutableSet
         */
        public ImmutableSet<Long> toImmutableSet() {
            if (isPresent()) {
                return ImmutableSet.of(value);
            } else {
                return ImmutableSet.empty();
            }
        }

        /**
         * Returns an {@code Optional} containing the boxed {@code Long} value if present, otherwise returns an empty {@code Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).boxed().get();        // returns 42L
         * OptionalLong.empty().boxed().isPresent();  // returns false
         * }</pre>
         *
         * @return an {@code Optional} containing the boxed {@code Long} value if present, otherwise an empty {@code Optional}
         */
        public Optional<Long> boxed() {
            if (isPresent) {
                return Optional.of(value);
            } else {
                return Optional.empty();
            }
        }

        /**
         * Converts this {@code OptionalLong} to a {@code java.util.OptionalLong}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).toJdkOptional().getAsLong();  // returns 42L
         * OptionalLong.empty().toJdkOptional().isPresent();  // returns false
         * }</pre>
         *
         * @return a {@code java.util.OptionalLong} containing the value if present, otherwise an empty {@code java.util.OptionalLong}
         */
        public java.util.OptionalLong toJdkOptional() {
            if (isPresent) {
                return java.util.OptionalLong.of(value);
            } else {
                return java.util.OptionalLong.empty();
            }
        }

        /**
         * Compares this {@code OptionalLong} with another {@code OptionalLong} for ordering.
         * Empty instances are considered less than non-empty ones.
         * Two empty instances are considered equal.
         * Two non-empty instances are compared by their contained values.
         * A {@code null} argument is rejected, as required by {@link Comparable}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).compareTo(OptionalLong.of(10L));  // returns positive (42 > 10)
         * OptionalLong.empty().compareTo(OptionalLong.of(10L));  // returns negative (empty first)
         * OptionalLong.empty().compareTo(OptionalLong.empty());  // returns 0
         * }</pre>
         *
         * @param optional the {@code OptionalLong} to be compared, must not be {@code null}
         * @return a negative integer, zero, or a positive integer as this {@code OptionalLong} is less than, equal to,
         *         or greater than the specified {@code OptionalLong}
         * @throws NullPointerException if {@code optional} is {@code null}
         */
        @Override
        public int compareTo(final OptionalLong optional) throws NullPointerException {
            N.requireNonNull(optional, cs.optional);

            if (!optional.isPresent) {
                return isPresent ? 1 : 0;
            }

            if (!isPresent) {
                return -1;
            }

            return Long.compare(value, optional.value);
        }

        /**
         * Indicates whether some other object is "equal to" this {@code OptionalLong}.
         *
         * <p>Two {@code OptionalLong} instances are equal if they are both empty, or if they are both
         * present and hold the same {@code long} value. A present instance is never equal to an empty one,
         * and no object of any other type is equal to this one.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).equals(OptionalLong.of(42L));  // returns true
         * OptionalLong.of(42L).equals(OptionalLong.of(10L));  // returns false
         * OptionalLong.of(42L).equals(OptionalLong.empty());  // returns false
         * OptionalLong.empty().equals(OptionalLong.empty());  // returns true
         * }</pre>
         *
         * @param obj an object to be tested for equality
         * @return {@code true} if the other object is "equal to" this object, otherwise {@code false}
         */
        @SuppressFBWarnings
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof OptionalLong other) {
                return (isPresent && other.isPresent) ? value == other.value : isPresent == other.isPresent;
            }

            return false;
        }

        /**
         * Returns a hash code based on the presence and value (derived from the value's hash code) if present, otherwise returns {@code 0} (zero).
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).hashCode();  // returns hash code based on presence and value
         * OptionalLong.empty().hashCode();  // returns 0
         * }</pre>
         *
         * @return a hash code based on the presence and value if present, otherwise {@code 0}
         */
        @Override
        public int hashCode() {
            return isPresent ? 1 + N.hashCode(value) * 31 : 0;
        }

        /**
         * Returns a non-empty string representation of this {@code OptionalLong} suitable for debugging.
         * If a value is present, the result is {@code "OptionalLong["} followed by the value and {@code "]"}.
         * If no value is present, the result is {@code "OptionalLong.empty"}.
         * The exact format is unspecified and may vary between versions.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalLong.of(42L).toString();  // returns e.g. "OptionalLong[42]"
         * OptionalLong.empty().toString();  // returns e.g. "OptionalLong.empty"
         * }</pre>
         *
         * @return the string representation of this instance
         */
        @Override
        public String toString() {
            if (isPresent) {
                return "OptionalLong[" + value + "]";
            }

            return "OptionalLong.empty";
        }
    }

    /**
     * A container object which may or may not contain a {@code float} value.
     * If a value is present, {@code isPresent()} returns {@code true} and
     * {@code get()} (or {@code getAsFloat()}) returns the value.
     * If no value is present, the object is considered empty and {@code isPresent()} returns {@code false}.
     *
     * <p>The JDK does not provide a primitive {@code OptionalFloat}; this class fills that gap and
     * mirrors the functional API of the sibling primitive optionals {@link OptionalInt},
     * {@link OptionalLong}, and {@link OptionalDouble}. Notable capabilities include:</p>
     *
     * <ul>
     *   <li>Functional transforms: {@code filter}, {@code map}, {@code mapToInt}, {@code mapToDouble},
     *       {@code mapToObj}, and {@code flatMap}.</li>
     *   <li>Conditional actions: {@code ifPresent} and {@code ifPresentOrElse}.</li>
     *   <li>Alternative supplier: {@code or(Supplier)} returns another {@code OptionalFloat}.</li>
     *   <li>Default-value accessors: {@code orElse}, {@code orElseGet}, {@code orElseZero()}, and the
     *       {@code orElseThrow(...)} overloads with custom messages or an exception supplier.</li>
     *   <li>Null-tolerant factory: {@code ofNullable(Float)}.</li>
     *   <li>Collection / stream views: {@code stream()}, {@code toList()}, {@code toSet()},
     *       {@code toImmutableList()}, {@code toImmutableSet()}, and {@code boxed()}.</li>
     *   <li>Ordering: implements {@link Comparable} (an empty optional sorts before any present value).</li>
     *   <li>Checked exceptions: the {@code filter}, {@code map}, {@code mapToInt}, {@code mapToDouble},
     *       {@code mapToObj}, {@code flatMap}, {@code ifPresent} and {@code ifPresentOrElse} arguments
     *       are {@code Throwables.*} types, so those lambdas may throw checked exceptions.
     *       {@code or(Supplier)} and {@code orElseThrow(Supplier)} take
     *       {@link java.util.function.Supplier}, and {@code orElseGet(FloatSupplier)} takes
     *       {@link com.landawn.abacus.util.function.FloatSupplier} (itself pinned to
     *       {@code RuntimeException}); none of those three lambda bodies may throw a checked exception
     *       (though {@code orElseThrow(Supplier)} still throws the checked exception its supplier
     *       returns).</li>
     * </ul>
     *
     * @see Optional
     * @see OptionalInt
     * @see OptionalLong
     * @see OptionalDouble
     */
    @com.landawn.abacus.annotation.Immutable
    public static final class OptionalFloat implements Comparable<OptionalFloat>, Immutable {

        /** The singleton empty instance. */
        private static final OptionalFloat EMPTY = new OptionalFloat();

        /** Pre-allocated instance for the common value {@code 0.0f}. */
        private static final OptionalFloat ZERO = new OptionalFloat(0f);

        private final float value;

        private final boolean isPresent;

        private OptionalFloat() {
            value = 0;
            isPresent = false;
        }

        private OptionalFloat(final float value) {
            this.value = value;
            isPresent = true;
        }

        /**
         * Returns an empty {@code OptionalFloat} instance. No value is present for this {@code OptionalFloat}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat empty = OptionalFloat.empty();
         * empty.isPresent();   // returns false
         * }</pre>
         *
         * @return an empty {@code OptionalFloat}
         */
        public static OptionalFloat empty() {
            return EMPTY;
        }

        /**
         * Returns an {@code OptionalFloat} with the specified value present.
         * For positive zero ({@code +0.0f}), a cached instance is returned; {@code -0.0f} is preserved in a distinct instance.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat opt = OptionalFloat.of(3.14f);
         * opt.get();   // returns 3.14f
         * }</pre>
         *
         * @param value the value to be present
         * @return an {@code OptionalFloat} with the value present
         */
        public static OptionalFloat of(final float value) {
            return Float.compare(value, 0f) == 0 ? ZERO : new OptionalFloat(value);
        }

        /**
         * Returns an {@code OptionalFloat} describing the given value, if {@code non-null}, otherwise returns an empty {@code OptionalFloat}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.ofNullable(null);                  // returns empty OptionalFloat
         * OptionalFloat.ofNullable(Float.valueOf(3.14f));  // returns OptionalFloat with 3.14f
         * }</pre>
         *
         * @param value the possibly-null value
         * @return an {@code OptionalFloat} with a present value if the specified value is {@code non-null}, otherwise an empty {@code OptionalFloat}
         */
        public static OptionalFloat ofNullable(final Float value) {
            if (value == null) {
                return empty();
            } else {
                return OptionalFloat.of(value);
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).get();  // returns 3.14f
         * OptionalFloat.empty().get();    // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public float get() throws NoSuchElementException {
            return orElseThrow();
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).getAsFloat();  // returns 3.14f
         * OptionalFloat.empty().getAsFloat();    // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         * @see #get()
         */
        @Beta
        public float getAsFloat() throws NoSuchElementException { // For AI
            return orElseThrow();
        }

        /**
         * Returns {@code true} if a value is present, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).isPresent();  // returns true
         * OptionalFloat.empty().isPresent();    // returns false
         * }</pre>
         *
         * @return {@code true} if a value is present, otherwise {@code false}
         */
        public boolean isPresent() {
            return isPresent;
        }

        /**
         * Returns {@code true} if no value is present, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.empty().isEmpty();    // returns true
         * OptionalFloat.of(3.14f).isEmpty();  // returns false
         * }</pre>
         *
         * @return {@code true} if no value is present, otherwise {@code false}
         */
        public boolean isEmpty() {
            return !isPresent;
        }

        /**
         * If a value is present, performs the given action with the value, otherwise does nothing.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).ifPresent(val -> System.out.println("Value: " + val));  // prints "Value: 3.14"
         * OptionalFloat.empty().ifPresent(val -> System.out.println("Value: " + val));    // does nothing
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param action the action to be performed if a value is present
         * @return this {@code OptionalFloat}
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         */
        public <E extends Exception> OptionalFloat ifPresent(final Throwables.FloatConsumer<E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (isPresent) {
                action.accept(value);
            }

            return this;
        }

        /**
         * If a value is present, performs the given action with the value, otherwise performs the given empty-based action.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));  // prints "Present: 3.14"
         * OptionalFloat.empty().ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));    // prints "Empty"
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param <E2> the type of exception that the empty action may throw
         * @param action the action to be performed if a value is present
         * @param emptyAction the empty-based action to be performed if no value is present
         * @return this {@code OptionalFloat}
         * @throws IllegalArgumentException if any of {@code action}, {@code emptyAction} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         * @throws E2 if no value is present and {@code emptyAction} throws
         */
        public <E extends Exception, E2 extends Exception> OptionalFloat ifPresentOrElse(final Throwables.FloatConsumer<E> action,
                final Throwables.Runnable<E2> emptyAction) throws IllegalArgumentException, E, E2 {
            N.checkArgNotNull(action, cs.action);
            N.checkArgNotNull(emptyAction, cs.emptyAction);

            if (isPresent) {
                action.accept(value);
            } else {
                emptyAction.run();
            }

            return this;
        }

        /**
         * If a value is present, and the value matches the given predicate, returns an {@code OptionalFloat} describing the value,
         * otherwise returns an empty {@code OptionalFloat}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).filter(val -> val > 0);  // returns OptionalFloat with 3.14f
         * OptionalFloat.of(3.14f).filter(val -> val < 0);  // returns empty OptionalFloat
         * }</pre>
         *
         * @param <E> the type of exception that the predicate may throw
         * @param predicate the predicate to apply to the value if present
         * @return an {@code OptionalFloat} describing the value of this {@code OptionalFloat} if a value is present and matches the predicate,
         *         otherwise an empty {@code OptionalFloat}
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws E if a value is present and {@code predicate} throws while testing it
         */
        public <E extends Exception> OptionalFloat filter(final Throwables.FloatPredicate<E> predicate) throws IllegalArgumentException, E {
            N.checkArgNotNull(predicate, cs.predicate);

            if (isPresent && predicate.test(value)) {
                return this;
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, applies the given mapping function to it and returns an {@code OptionalFloat} describing the result,
         * otherwise returns an empty {@code OptionalFloat}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.5f).map(val -> val + 1);   // returns OptionalFloat with 4.5f
         * OptionalFloat.empty().map(val -> val);        // returns empty OptionalFloat
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalFloat} describing the result of applying the mapping function to the value if present,
         *         otherwise an empty {@code OptionalFloat}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalFloat map(final Throwables.FloatUnaryOperator<E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalFloat.of(mapper.applyAsFloat(value));
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, applies the given mapping function to it and returns an {@code OptionalInt} describing the result,
         * otherwise returns an empty {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).mapToInt(val -> 1);  // returns OptionalInt with 1
         * OptionalFloat.empty().mapToInt(val -> 1);    // returns empty OptionalInt
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalInt} describing the result of applying the mapping function to the value if present,
         *         otherwise an empty {@code OptionalInt}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalInt mapToInt(final Throwables.ToIntFunction<? super Float, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalInt.of(mapper.applyAsInt(value));
            } else {
                return OptionalInt.empty();
            }
        }

        /**
         * If a value is present, applies the given mapping function to it and returns an {@code OptionalDouble} describing the result,
         * otherwise returns an empty {@code OptionalDouble}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).mapToDouble(val -> 1.0);  // returns OptionalDouble with 1.0
         * OptionalFloat.empty().mapToDouble(val -> 1.0);    // returns empty OptionalDouble
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalDouble} describing the result of applying the mapping function to the value if present,
         *         otherwise an empty {@code OptionalDouble}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalDouble mapToDouble(final Throwables.ToDoubleFunction<? super Float, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalDouble.of(mapper.applyAsDouble(value));
            } else {
                return OptionalDouble.empty();
            }
        }

        /**
         * If a value is present, returns an {@code Optional} describing (as if by
         * {@link Optional#ofNullable(Object)}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code Optional}.
         * If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).mapToObj(val -> "Result: " + val);  // returns Optional with result
         * OptionalFloat.empty().mapToObj(val -> "Result: " + val);    // returns empty Optional
         * }</pre>
         *
         * @param <T> the type of the result of the mapper function
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapper function to apply to the value if present
         * @return an {@code Optional} describing the result of applying a mapping
         *         function to the value of this {@code OptionalFloat}, if a value is
         *         present, otherwise an empty {@code Optional}.
         *         If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <T, E extends Exception> Optional<T> mapToObj(final Throwables.FloatFunction<? extends T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return Optional.ofNullable(mapper.apply(value));
            } else {
                return Optional.empty();
            }
        }

        /**
         * If a value is present, returns the result of applying the given {@code OptionalFloat}-bearing mapping function
         * to the value, otherwise returns an empty {@code OptionalFloat}.
         *
         * <p>This method is similar to {@link #map(Throwables.FloatUnaryOperator)}, but the mapping
         * function is one whose result is already an {@code OptionalFloat}, and if invoked,
         * {@code flatMap} does not wrap it within an additional {@code OptionalFloat}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).flatMap(val -> OptionalFloat.of(1.0f));  // returns OptionalFloat with 1.0f
         * OptionalFloat.empty().flatMap(val -> OptionalFloat.of(1.0f));    // returns empty OptionalFloat
         * }</pre>
         *
         * @param <E> the type of exception that the mapper may throw
         * @param mapper the mapping function to apply to the value if present
         * @return the result of applying an {@code OptionalFloat}-bearing mapping function to the value of this {@code OptionalFloat},
         *         if a value is present, otherwise an empty {@code OptionalFloat}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws NullPointerException if a value is present and {@code mapper} returns {@code null}
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalFloat flatMap(final Throwables.FloatFunction<OptionalFloat, E> mapper)
                throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return N.requireNonNull(mapper.apply(value), MAPPER_RETURNED_NULL);
            } else {
                return empty();
            }
        }

        /**
         * Returns this {@code OptionalFloat} if a value is present, otherwise returns the {@code OptionalFloat} produced by the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).or(() -> OptionalFloat.of(1.0f));  // returns OptionalFloat with 3.14f
         * OptionalFloat.empty().or(() -> OptionalFloat.of(1.0f));    // returns OptionalFloat with 1.0f
         * }</pre>
         *
         * @param supplier the supplying function that produces an {@code OptionalFloat} to be returned
         * @return this {@code OptionalFloat} if a value is present, otherwise the result of the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code supplier} returns {@code null}
         */
        public OptionalFloat or(final Supplier<OptionalFloat> supplier) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent) {
                return this;
            } else {
                return N.requireNonNull(supplier.get(), SUPPLIER_RETURNED_NULL);
            }
        }

        /**
         * Returns the value if present, otherwise returns {@code 0.0f}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).orElseZero();  // returns 3.14f
         * OptionalFloat.empty().orElseZero();    // returns 0.0f
         * }</pre>
         *
         * @return the value if present, otherwise {@code 0.0f}
         */
        @Beta
        public float orElseZero() {
            return isPresent ? value : 0;
        }

        /**
         * Returns the value if present, otherwise returns the given default value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).orElse(1.0f);  // returns 3.14f
         * OptionalFloat.empty().orElse(1.0f);    // returns 1.0f
         * }</pre>
         *
         * @param other the value to be returned if no value is present
         * @return the value if present, otherwise {@code other}
         */
        public float orElse(final float other) {
            return isPresent ? value : other;
        }

        /**
         * Returns the value if present, otherwise returns the result produced by the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).orElseGet(() -> 1.0f);  // returns 3.14f
         * OptionalFloat.empty().orElseGet(() -> 1.0f);    // returns 1.0f
         * }</pre>
         *
         * @param supplier a {@code FloatSupplier} whose result is returned if no value is present
         * @return the value if present, otherwise the result produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         */
        public float orElseGet(final FloatSupplier supplier) throws IllegalArgumentException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent) {
                return value;
            } else {
                return supplier.getAsFloat();
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).orElseThrow();  // returns 3.14f
         * OptionalFloat.empty().orElseThrow();    // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        public float orElseThrow() throws NoSuchElementException {
            if (isPresent) {
                return value;
            } else {
                throw new NoSuchElementException(NO_VALUE_PRESENT);
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with the specified error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).orElseThrow("No value present");  // returns the present value
         * OptionalFloat.empty().orElseThrow("No value present");    // throws NoSuchElementException("No value present")
         * }</pre>
         *
         * @param errorMessage the error message to use if no value is present
         * @return the value if present
         * @throws NoSuchElementException if no value is present, with the specified error message
         */
        @Beta
        public float orElseThrow(final String errorMessage) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(errorMessage);
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with a formatted error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).orElseThrow("No value for key: {}", "id");  // returns the present value
         * OptionalFloat.empty().orElseThrow("No value for key: {}", "id");    // throws NoSuchElementException("No value for key: id")
         * }</pre>
         *
         * @param errorMessage the error message template to use if no value is present
         * @param param the parameter to be substituted into the error message template
         * @return the value if present
         * @throws NoSuchElementException if no value is present, with the formatted error message
         */
        @Beta
        public float orElseThrow(final String errorMessage, final Object param) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with a formatted error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).orElseThrow("No value at [{}, {}]", "x", "y");  // returns the present value
         * OptionalFloat.empty().orElseThrow("No value at [{}, {}]", "x", "y");    // throws NoSuchElementException("No value at [x, y]")
         * }</pre>
         *
         * @param errorMessage the error message template to use if no value is present
         * @param param1 the first parameter to be substituted into the error message template
         * @param param2 the second parameter to be substituted into the error message template
         * @return the value if present
         * @throws NoSuchElementException if no value is present, with the formatted error message
         */
        @Beta
        public float orElseThrow(final String errorMessage, final Object param1, final Object param2) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with a formatted error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).orElseThrow("No value for {}/{}/{}", "a", "b", "c");  // returns the present value
         * OptionalFloat.empty().orElseThrow("No value for {}/{}/{}", "a", "b", "c");    // throws NoSuchElementException("No value for a/b/c")
         * }</pre>
         *
         * @param errorMessage the error message template to use if no value is present
         * @param param1 the first parameter to be substituted into the error message template
         * @param param2 the second parameter to be substituted into the error message template
         * @param param3 the third parameter to be substituted into the error message template
         * @return the value if present
         * @throws NoSuchElementException if no value is present, with the formatted error message
         */
        @Beta
        public float orElseThrow(final String errorMessage, final Object param1, final Object param2, final Object param3) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2, param3));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with a formatted error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");  // returns the present value
         * OptionalFloat.empty().orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");    // throws NoSuchElementException("No value for a/b/c/d")
         * }</pre>
         *
         * @param errorMessage the error message template to use if no value is present
         * @param params the parameters to be substituted into the error message template
         * @return the value if present
         * @throws NoSuchElementException if no value is present, with the formatted error message
         */
        @Beta
        public final float orElseThrow(final String errorMessage, final Object... params) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, params));
            }
        }

        /**
         * Returns the value if present, otherwise throws an exception produced by the exception supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).orElseThrow(() -> new IllegalStateException("missing"));  // returns 3.14f
         * OptionalFloat.empty().orElseThrow(() -> new IllegalStateException("missing"));    // throws IllegalStateException
         * }</pre>
         *
         * @param <E> the type of the exception to be thrown
         * @param exceptionSupplier the supplying function that produces an exception to be thrown
         * @return the value if present
         * @throws IllegalArgumentException if {@code exceptionSupplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code exceptionSupplier} returns {@code null}
         * @throws E if no value is present; the non-null throwable produced by {@code exceptionSupplier} is thrown
         */
        public <E extends Throwable> float orElseThrow(final Supplier<? extends E> exceptionSupplier) throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

            if (isPresent) {
                return value;
            } else {
                throw exceptionSupplier.get();
            }
        }

        /**
         * Returns a {@code FloatStream} containing the value if present, otherwise returns an empty stream.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).stream().count();  // returns 1
         * OptionalFloat.empty().stream().count();    // returns 0
         * }</pre>
         *
         * @return a {@code FloatStream} containing the value if present, otherwise an empty stream
         */
        public FloatStream stream() {
            if (isPresent) {
                return FloatStream.of(value);
            } else {
                return FloatStream.empty();
            }
        }

        /**
         * Returns a {@code List} containing the value if present, otherwise returns an empty list.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).toList();  // returns [3.14]
         * OptionalFloat.empty().toList();    // returns []
         * }</pre>
         *
         * @return a {@code List} containing the value if present, otherwise an empty list
         */
        public List<Float> toList() {
            if (isPresent) {
                final List<Float> list = new ArrayList<>(1);
                list.add(value);
                return list;
            } else {
                return new ArrayList<>();
            }
        }

        /**
         * Returns a {@code Set} containing the value if present, otherwise returns an empty set.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).toSet();  // returns [3.14]
         * OptionalFloat.empty().toSet();    // returns []
         * }</pre>
         *
         * @return a {@code Set} containing the value if present, otherwise an empty set
         */
        public Set<Float> toSet() {
            if (isPresent) {
                final Set<Float> set = N.newHashSet(1);
                set.add(value);
                return set;
            } else {
                return N.newHashSet();
            }
        }

        /**
         * Returns an {@code ImmutableList} containing the value if present, otherwise returns an empty {@code ImmutableList}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).toImmutableList();  // returns [3.14]
         * OptionalFloat.empty().toImmutableList();    // returns []
         * }</pre>
         *
         * @return an {@code ImmutableList} containing the value if present, otherwise an empty {@code ImmutableList}
         */
        public ImmutableList<Float> toImmutableList() {
            if (isPresent()) {
                return ImmutableList.of(value);
            } else {
                return ImmutableList.empty();
            }
        }

        /**
         * Returns an {@code ImmutableSet} containing the value if present, otherwise returns an empty {@code ImmutableSet}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).toImmutableSet();  // returns [3.14]
         * OptionalFloat.empty().toImmutableSet();    // returns []
         * }</pre>
         *
         * @return an {@code ImmutableSet} containing the value if present, otherwise an empty {@code ImmutableSet}
         */
        public ImmutableSet<Float> toImmutableSet() {
            if (isPresent()) {
                return ImmutableSet.of(value);
            } else {
                return ImmutableSet.empty();
            }
        }

        /**
         * Returns an {@code Optional} containing the boxed {@code Float} value if present, otherwise returns an empty {@code Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).boxed().get();      // returns 3.14f
         * OptionalFloat.empty().boxed().isPresent();  // returns false
         * }</pre>
         *
         * @return an {@code Optional} containing the boxed {@code Float} value if present, otherwise an empty {@code Optional}
         */
        public Optional<Float> boxed() {
            if (isPresent) {
                return Optional.of(value);
            } else {
                return Optional.empty();
            }
        }

        /**
         * Compares this {@code OptionalFloat} with the specified {@code OptionalFloat} for order.
         * Empty {@code OptionalFloat}s are considered less than non-empty ones.
         * If both are non-empty, their values are compared using {@link Float#compare(float, float)}.
         * A {@code null} argument is rejected, as required by {@link Comparable}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).compareTo(OptionalFloat.of(1.0f));  // returns positive (3.14 > 1.0)
         * OptionalFloat.empty().compareTo(OptionalFloat.of(1.0f));    // returns negative (empty first)
         * OptionalFloat.empty().compareTo(OptionalFloat.empty());     // returns 0
         * }</pre>
         *
         * @param optional the {@code OptionalFloat} to be compared, must not be {@code null}
         * @return a negative integer, zero, or a positive integer as this {@code OptionalFloat}
         *         is less than, equal to, or greater than the specified {@code OptionalFloat}
         * @throws NullPointerException if {@code optional} is {@code null}
         */
        @Override
        public int compareTo(final OptionalFloat optional) throws NullPointerException {
            N.requireNonNull(optional, cs.optional);

            if (!optional.isPresent) {
                return isPresent ? 1 : 0;
            }

            if (!isPresent) {
                return -1;
            }

            return Float.compare(value, optional.value);
        }

        /**
         * Indicates whether some other object is "equal to" this {@code OptionalFloat}.
         *
         * <p>Two {@code OptionalFloat} instances are equal if they are both empty, or if they are both
         * present and hold values that compare equal under {@link Float#compare(float, float)}. A present
         * instance is never equal to an empty one, and no object of any other type is equal to this one.
         *
         * <p>Because comparison goes through {@code Float.compare}, two {@code NaN} values <i>are</i> equal
         * to each other and {@code 0.0f} is <i>not</i> equal to {@code -0.0f}. This keeps {@code equals} and
         * {@link #compareTo(OptionalFloat)} consistent, and matches how {@code java.util.OptionalDouble}
         * compares its own values.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).equals(OptionalFloat.of(3.14f));  // returns true
         * OptionalFloat.of(3.14f).equals(OptionalFloat.of(1.0f));   // returns false
         * OptionalFloat.of(3.14f).equals(OptionalFloat.empty());    // returns false
         * OptionalFloat.empty().equals(OptionalFloat.empty());      // returns true
         * }</pre>
         *
         * @param obj an object to be tested for equality
         * @return {@code true} if the other object is "equal to" this object, otherwise {@code false}
         */
        @SuppressFBWarnings
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof OptionalFloat other) {
                return (isPresent && other.isPresent) ? N.equals(value, other.value) : isPresent == other.isPresent;
            }

            return false;
        }

        /**
         * Returns a hash code based on the presence and value (derived from the value's hash code) if present, otherwise returns {@code 0} (zero).
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).hashCode();  // returns hash code based on presence and value
         * OptionalFloat.empty().hashCode();    // returns 0
         * }</pre>
         *
         * @return a hash code based on the presence and value if present, otherwise {@code 0}
         */
        @Override
        public int hashCode() {
            return isPresent ? 1 + N.hashCode(value) * 31 : 0;
        }

        /**
         * Returns a non-empty string representation of this {@code OptionalFloat} suitable for debugging.
         * If a value is present, the result is {@code "OptionalFloat["} followed by the value and {@code "]"}.
         * If no value is present, the result is {@code "OptionalFloat.empty"}.
         * The exact format is unspecified and may vary between versions.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalFloat.of(3.14f).toString();  // returns e.g. "OptionalFloat[3.14]"
         * OptionalFloat.empty().toString();    // returns e.g. "OptionalFloat.empty"
         * }</pre>
         *
         * @return the string representation of this instance
         */
        @Override
        public String toString() {
            if (isPresent) {
                return "OptionalFloat[" + value + "]";
            }

            return "OptionalFloat.empty";
        }
    }

    /**
     * A container object which may or may not contain a double value.
     * If a value is present, {@code isPresent()} returns {@code true} and
     * {@code get()} returns the value.
     * If no value is present, the object is considered empty and {@code isPresent()} returns {@code false}.
     *
     * <h2>Comparison with {@link java.util.OptionalDouble}</h2>
     *
     * <p>This class is an alternative to the JDK's {@link java.util.OptionalDouble} that adds a fuller
     * functional API while remaining interoperable with it (see {@link #from(java.util.OptionalDouble)}
     * and {@link #toJdkOptional()}). The main differences are summarized below:</p>
     *
     * <table>
     *   <caption>{@code u.OptionalDouble} vs. {@code java.util.OptionalDouble}</caption>
     *   <tr>
     *     <th>Aspect</th>
     *     <th>{@code u.OptionalDouble} (Abacus)</th>
     *     <th>{@code java.util.OptionalDouble} (JDK)</th>
     *   </tr>
     *   <tr>
     *     <td>Functional transforms</td>
     *     <td>{@code filter}, {@code map}, {@code mapToInt}, {@code mapToLong}, {@code mapToObj}, {@code flatMap}</td>
     *     <td>None (only {@code ifPresent}/{@code ifPresentOrElse})</td>
     *   </tr>
     *   <tr>
     *     <td>Alternative supplier</td>
     *     <td>{@code or(Supplier)} returns another {@code OptionalDouble}</td>
     *     <td>Not available</td>
     *   </tr>
     *   <tr>
     *     <td>Default-value accessors</td>
     *     <td>{@code orElse}, {@code orElseGet}, {@code orElseZero()}, and {@code orElseThrow(...)} overloads with custom messages</td>
     *     <td>{@code orElse}, {@code orElseGet}, {@code orElseThrow()}, {@code orElseThrow(Supplier)}</td>
     *   </tr>
     *   <tr>
     *     <td>Null-tolerant factory</td>
     *     <td>{@code ofNullable(Double)}</td>
     *     <td>Not available</td>
     *   </tr>
     *   <tr>
     *     <td>Collection / stream views</td>
     *     <td>{@code stream()}, {@code toList()}, {@code toSet()}, {@code toImmutableList()}, {@code toImmutableSet()}, {@code boxed()}</td>
     *     <td>Only {@code stream()}</td>
     *   </tr>
     *   <tr>
     *     <td>Ordering</td>
     *     <td>Implements {@link Comparable} (an empty optional sorts before any present value)</td>
     *     <td>Not {@code Comparable}</td>
     *   </tr>
     *   <tr>
     *     <td>Checked exceptions</td>
     *     <td>The {@code filter}, {@code map}, {@code mapToInt}, {@code mapToLong}, {@code mapToObj}, {@code flatMap},
     *         {@code ifPresent} and {@code ifPresentOrElse} arguments are {@code Throwables.*} types, so
     *         those lambdas may throw checked exceptions. {@code or(Supplier)},
     *         {@code orElseGet(DoubleSupplier)} and {@code orElseThrow(Supplier)} take the standard
     *         {@code java.util.function} suppliers, whose bodies may not (though
     *         {@code orElseThrow(Supplier)} still throws the checked exception its supplier returns)</td>
     *     <td>Functional arguments are the standard {@code java.util.function} types</td>
     *   </tr>
     *   <tr>
     *     <td>Value accessor</td>
     *     <td>Both {@code get()} and {@code getAsDouble()}</td>
     *     <td>Only {@code getAsDouble()}</td>
     *   </tr>
     *   <tr>
     *     <td>JDK interoperability</td>
     *     <td>{@code from(java.util.OptionalDouble)} and {@code toJdkOptional()}</td>
     *     <td>&mdash;</td>
     *   </tr>
     * </table>
     *
     * @see java.util.OptionalDouble
     * @see Optional
     * @see OptionalInt
     * @see OptionalLong
     */
    @com.landawn.abacus.annotation.Immutable
    public static final class OptionalDouble implements Comparable<OptionalDouble>, Immutable {

        /** The singleton empty instance. */
        private static final OptionalDouble EMPTY = new OptionalDouble();

        /** Pre-allocated instance for the common value {@code 0.0d}. */
        private static final OptionalDouble ZERO = new OptionalDouble(0d);

        private final double value;

        private final boolean isPresent;

        private OptionalDouble() {
            value = 0;
            isPresent = false;
        }

        private OptionalDouble(final double value) {
            this.value = value;
            isPresent = true;
        }

        /**
         * Returns an empty {@code OptionalDouble} instance. No value is present for this {@code OptionalDouble}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble empty = OptionalDouble.empty();
         * empty.isPresent();   // returns false
         * }</pre>
         *
         * @return an empty {@code OptionalDouble}
         */
        public static OptionalDouble empty() {
            return EMPTY;
        }

        /**
         * Returns an {@code OptionalDouble} containing the specified value.
         *
         * <p><b>Note:</b> This method caches positive zero ({@code +0.0}) for performance optimization;
         * {@code -0.0} is preserved in a distinct instance.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble opt = OptionalDouble.of(3.14);
         * opt.get();   // returns 3.14
         * }</pre>
         *
         * @param value the value to store
         * @return an {@code OptionalDouble} containing the specified value
         */
        public static OptionalDouble of(final double value) {
            return Double.compare(value, 0d) == 0 ? ZERO : new OptionalDouble(value);
        }

        /**
         * Returns an {@code OptionalDouble} containing the specified {@code Double} value, or an empty {@code OptionalDouble} if the value is {@code null}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.ofNullable(null);                  // returns empty OptionalDouble
         * OptionalDouble.ofNullable(Double.valueOf(3.14));  // returns OptionalDouble with 3.14
         * }</pre>
         *
         * @param value the {@code Double} value to store, possibly {@code null}
         * @return an {@code OptionalDouble} containing the specified value if {@code non-null}, otherwise an empty {@code OptionalDouble}
         */
        public static OptionalDouble ofNullable(final Double value) {
            if (value == null) {
                return empty();
            } else {
                return OptionalDouble.of(value);
            }
        }

        /**
         * Converts a non-null {@code java.util.OptionalDouble} to {@code OptionalDouble}.
         * An empty container produces an empty result; a missing container is rejected.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.from(java.util.OptionalDouble.of(3.14));  // contains 3.14
         * OptionalDouble.from(java.util.OptionalDouble.empty());   // empty
         * OptionalDouble.from(null);                               // throws IllegalArgumentException
         * }</pre>
         *
         * @param optional the non-null container to convert
         * @return a result containing the source value when present, otherwise an empty result
         * @throws IllegalArgumentException if {@code optional} is {@code null}
         */
        public static OptionalDouble from(final java.util.OptionalDouble optional) throws IllegalArgumentException {
            N.checkArgNotNull(optional, cs.optional);

            if (optional.isEmpty()) {
                return empty();
            } else {
                return of(optional.getAsDouble());
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).get();  // returns 3.14
         * OptionalDouble.empty().get();   // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public double get() throws NoSuchElementException {
            return orElseThrow();
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).getAsDouble();  // returns 3.14
         * OptionalDouble.empty().getAsDouble();   // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         * @see #get()
         */
        @Beta
        public double getAsDouble() throws NoSuchElementException {
            return orElseThrow();
        }

        /**
         * Returns {@code true} if a value is present, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).isPresent();  // returns true
         * OptionalDouble.empty().isPresent();   // returns false
         * }</pre>
         *
         * @return {@code true} if a value is present, otherwise {@code false}
         */
        public boolean isPresent() {
            return isPresent;
        }

        /**
         * Returns {@code true} if no value is present, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.empty().isEmpty();   // returns true
         * OptionalDouble.of(3.14).isEmpty();  // returns false
         * }</pre>
         *
         * @return {@code true} if no value is present, otherwise {@code false}
         */
        public boolean isEmpty() {
            return !isPresent;
        }

        /**
         * If a value is present, performs the given action with the value, otherwise does nothing.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).ifPresent(val -> System.out.println("Value: " + val));  // prints "Value: 3.14"
         * OptionalDouble.empty().ifPresent(val -> System.out.println("Value: " + val));   // does nothing
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param action the action to be performed if a value is present
         * @return this {@code OptionalDouble}
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         */
        public <E extends Exception> OptionalDouble ifPresent(final Throwables.DoubleConsumer<E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (isPresent) {
                action.accept(value);
            }

            return this;
        }

        /**
         * If a value is present, performs the given action with the value, otherwise performs the given empty-based action.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));  // prints "Present: 3.14"
         * OptionalDouble.empty().ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));   // prints "Empty"
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param <E2> the type of exception that the empty action may throw
         * @param action the action to be performed if a value is present
         * @param emptyAction the empty-based action to be performed if no value is present
         * @return this {@code OptionalDouble}
         * @throws IllegalArgumentException if any of {@code action}, {@code emptyAction} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         * @throws E2 if no value is present and {@code emptyAction} throws
         */
        public <E extends Exception, E2 extends Exception> OptionalDouble ifPresentOrElse(final Throwables.DoubleConsumer<E> action,
                final Throwables.Runnable<E2> emptyAction) throws IllegalArgumentException, E, E2 {
            N.checkArgNotNull(action, cs.action);
            N.checkArgNotNull(emptyAction, cs.emptyAction);

            if (isPresent) {
                action.accept(value);
            } else {
                emptyAction.run();
            }

            return this;
        }

        /**
         * If a value is present, and the value matches the given predicate, returns an {@code OptionalDouble} describing the value, otherwise returns an empty {@code OptionalDouble}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(5.0).filter(x -> x > 3.0);  // returns OptionalDouble[5.0]
         * OptionalDouble.of(2.0).filter(x -> x > 3.0);  // returns OptionalDouble.empty
         * OptionalDouble.empty().filter(x -> x > 3.0);  // returns OptionalDouble.empty
         * }</pre>
         *
         * @param <E> the type of exception that the predicate may throw
         * @param predicate the predicate to apply to the value if present
         * @return an {@code OptionalDouble} describing the value if present and matching the predicate, otherwise an empty {@code OptionalDouble}
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws E if a value is present and {@code predicate} throws while testing it
         */
        public <E extends Exception> OptionalDouble filter(final Throwables.DoublePredicate<E> predicate) throws IllegalArgumentException, E {
            N.checkArgNotNull(predicate, cs.predicate);

            if (isPresent && predicate.test(value)) {
                return this;
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalDouble} describing the result of applying the given mapping function to the value, otherwise returns an empty {@code OptionalDouble}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(5.0).map(x -> x * 2);  // returns OptionalDouble[10.0]
         * OptionalDouble.empty().map(x -> x * 2);  // returns OptionalDouble.empty
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalDouble} describing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalDouble}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalDouble map(final Throwables.DoubleUnaryOperator<E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalDouble.of(mapper.applyAsDouble(value));
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalInt} describing the result of applying the given mapping function to the value, otherwise returns an empty {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).mapToInt(val -> 1);  // returns OptionalInt with 1
         * OptionalDouble.empty().mapToInt(val -> 1);   // returns empty OptionalInt
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalInt} describing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalInt}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalInt mapToInt(final Throwables.ToIntFunction<? super Double, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalInt.of(mapper.applyAsInt(value));
            } else {
                return OptionalInt.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalLong} describing the result of applying the given mapping function to the value, otherwise returns an empty {@code OptionalLong}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).mapToLong(val -> 1L);  // returns OptionalLong with 1L
         * OptionalDouble.empty().mapToLong(val -> 1L);   // returns empty OptionalLong
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalLong} describing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalLong}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalLong mapToLong(final Throwables.ToLongFunction<? super Double, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return OptionalLong.of(mapper.applyAsLong(value));
            } else {
                return OptionalLong.empty();
            }
        }

        /**
         * If a value is present, returns an {@code Optional} describing (as if by
         * {@link Optional#ofNullable(Object)}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code Optional}.
         * If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).mapToObj(String::valueOf);  // returns Optional[3.14]
         * OptionalDouble.empty().mapToObj(String::valueOf);   // returns Optional.empty
         * }</pre>
         *
         * @param <T> the type of the value returned from the mapping function
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code Optional} describing the result of applying a mapping
         *         function to the value of this {@code OptionalDouble}, if a value is
         *         present, otherwise an empty {@code Optional}.
         *         If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <T, E extends Exception> Optional<T> mapToObj(final Throwables.DoubleFunction<? extends T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return Optional.ofNullable(mapper.apply(value));
            } else {
                return Optional.empty();
            }
        }

        /**
         * If a value is present, returns the result of applying the given {@code OptionalDouble}-bearing mapping function to the value, otherwise returns an empty {@code OptionalDouble}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(5.0).flatMap(x -> x > 0 ? OptionalDouble.of(Math.sqrt(x)) : OptionalDouble.empty());
         * // Returns OptionalDouble[2.23606797749979]
         * OptionalDouble.empty().flatMap(x -> OptionalDouble.of(Math.sqrt(x)));
         * // Returns OptionalDouble.empty
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalDouble}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws NullPointerException if a value is present and {@code mapper} returns {@code null}
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalDouble flatMap(final Throwables.DoubleFunction<OptionalDouble, E> mapper)
                throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent) {
                return N.requireNonNull(mapper.apply(value), MAPPER_RETURNED_NULL);
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, returns this {@code OptionalDouble}, otherwise returns the {@code OptionalDouble} produced by the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).or(() -> OptionalDouble.of(2.71));  // returns OptionalDouble[3.14]
         * OptionalDouble.empty().or(() -> OptionalDouble.of(2.71));   // returns OptionalDouble[2.71]
         * }</pre>
         *
         * @param supplier the supplying function that produces an {@code OptionalDouble} to be returned
         * @return this {@code OptionalDouble} if a value is present, otherwise the {@code OptionalDouble} produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code supplier} returns {@code null}
         */
        public OptionalDouble or(final Supplier<OptionalDouble> supplier) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent) {
                return this;
            } else {
                return N.requireNonNull(supplier.get(), SUPPLIER_RETURNED_NULL);
            }
        }

        /**
         * Returns the value if present, otherwise returns {@code 0.0}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).orElseZero();  // returns 3.14
         * OptionalDouble.empty().orElseZero();   // returns 0.0
         * }</pre>
         *
         * @return the value if present, otherwise {@code 0.0}
         */
        @Beta
        public double orElseZero() {
            return isPresent ? value : 0;
        }

        /**
         * Returns the value if present, otherwise returns the specified default value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).orElse(0.0);  // returns 3.14
         * OptionalDouble.empty().orElse(0.0);   // returns 0.0
         * }</pre>
         *
         * @param other the value to be returned if no value is present
         * @return the value if present, otherwise {@code other}
         */
        public double orElse(final double other) {
            return isPresent ? value : other;
        }

        /**
         * Returns the value if present, otherwise returns the result produced by the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).orElseGet(() -> 1.0);  // returns 3.14
         * OptionalDouble.empty().orElseGet(() -> 1.0);   // returns 1.0
         * }</pre>
         *
         * @param supplier a {@code DoubleSupplier} whose result is returned if no value is present
         * @return the value if present, otherwise the result produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         */
        public double orElseGet(final DoubleSupplier supplier) throws IllegalArgumentException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent) {
                return value;
            } else {
                return supplier.getAsDouble();
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).orElseThrow();  // returns 3.14
         * OptionalDouble.empty().orElseThrow();   // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        public double orElseThrow() throws NoSuchElementException {
            if (isPresent) {
                return value;
            } else {
                throw new NoSuchElementException(NO_VALUE_PRESENT);
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with the specified error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).orElseThrow("No value present");  // returns the present value
         * OptionalDouble.empty().orElseThrow("No value present");   // throws NoSuchElementException("No value present")
         * }</pre>
         *
         * @param errorMessage the error message to use if no value is present
         * @return the value if present
         * @throws NoSuchElementException if no value is present, with the specified error message
         */
        @Beta
        public double orElseThrow(final String errorMessage) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(errorMessage);
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with a formatted error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).orElseThrow("No value for key: {}", "id");  // returns the present value
         * OptionalDouble.empty().orElseThrow("No value for key: {}", "id");   // throws NoSuchElementException("No value for key: id")
         * }</pre>
         *
         * @param errorMessage the error message template to use if no value is present
         * @param param the parameter to be substituted into the error message template
         * @return the value if present
         * @throws NoSuchElementException if no value is present, with the formatted error message
         */
        @Beta
        public double orElseThrow(final String errorMessage, final Object param) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with a formatted error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).orElseThrow("No value at [{}, {}]", "x", "y");  // returns the present value
         * OptionalDouble.empty().orElseThrow("No value at [{}, {}]", "x", "y");   // throws NoSuchElementException("No value at [x, y]")
         * }</pre>
         *
         * @param errorMessage the error message template to use if no value is present
         * @param param1 the first parameter to be substituted into the error message template
         * @param param2 the second parameter to be substituted into the error message template
         * @return the value if present
         * @throws NoSuchElementException if no value is present, with the formatted error message
         */
        @Beta
        public double orElseThrow(final String errorMessage, final Object param1, final Object param2) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with a formatted error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).orElseThrow("No value for {}/{}/{}", "a", "b", "c");  // returns the present value
         * OptionalDouble.empty().orElseThrow("No value for {}/{}/{}", "a", "b", "c");   // throws NoSuchElementException("No value for a/b/c")
         * }</pre>
         *
         * @param errorMessage the error message template to use if no value is present
         * @param param1 the first parameter to be substituted into the error message template
         * @param param2 the second parameter to be substituted into the error message template
         * @param param3 the third parameter to be substituted into the error message template
         * @return the value if present
         * @throws NoSuchElementException if no value is present, with the formatted error message
         */
        @Beta
        public double orElseThrow(final String errorMessage, final Object param1, final Object param2, final Object param3) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2, param3));
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException} with a formatted error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");  // returns the present value
         * OptionalDouble.empty().orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");   // throws NoSuchElementException("No value for a/b/c/d")
         * }</pre>
         *
         * @param errorMessage the error message template to use if no value is present
         * @param params the parameters to be substituted into the error message template
         * @return the value if present
         * @throws NoSuchElementException if no value is present, with the formatted error message
         */
        @Beta
        public final double orElseThrow(final String errorMessage, final Object... params) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, params));
            }
        }

        /**
         * Returns the value if present, otherwise throws an exception produced by the exception supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).orElseThrow(() -> new IllegalStateException("No value"));
         * // Returns 3.14
         * OptionalDouble.empty().orElseThrow(() -> new IllegalStateException("No value"));
         * // Throws IllegalStateException
         * }</pre>
         *
         * @param <E> the type of the exception to be thrown
         * @param exceptionSupplier the supplying function that produces an exception to be thrown
         * @return the value if present
         * @throws IllegalArgumentException if {@code exceptionSupplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code exceptionSupplier} returns {@code null}
         * @throws E if no value is present; the non-null throwable produced by {@code exceptionSupplier} is thrown
         */
        public <E extends Throwable> double orElseThrow(final Supplier<? extends E> exceptionSupplier)
                throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

            if (isPresent) {
                return value;
            } else {
                throw exceptionSupplier.get();
            }
        }

        /**
         * Returns a {@code DoubleStream} containing the value if present, otherwise returns an empty stream.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).stream().count();  // returns 1
         * OptionalDouble.empty().stream().count();   // returns 0
         * }</pre>
         *
         * @return a {@code DoubleStream} containing the value if present, otherwise an empty stream
         */
        public DoubleStream stream() {
            if (isPresent) {
                return DoubleStream.of(value);
            } else {
                return DoubleStream.empty();
            }
        }

        /**
         * Returns a {@code List} containing the value if present, otherwise returns an empty list.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).toList();  // returns [3.14]
         * OptionalDouble.empty().toList();   // returns []
         * }</pre>
         *
         * @return a {@code List} containing the value if present, otherwise an empty list
         */
        public List<Double> toList() {
            if (isPresent) {
                final List<Double> list = new ArrayList<>(1);
                list.add(value);
                return list;
            } else {
                return new ArrayList<>();
            }
        }

        /**
         * Returns a {@code Set} containing the value if present, otherwise returns an empty set.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).toSet();  // returns [3.14]
         * OptionalDouble.empty().toSet();   // returns []
         * }</pre>
         *
         * @return a {@code Set} containing the value if present, otherwise an empty set
         */
        public Set<Double> toSet() {
            if (isPresent) {
                final Set<Double> set = N.newHashSet(1);
                set.add(value);
                return set;
            } else {
                return N.newHashSet();
            }
        }

        /**
         * Returns an {@code ImmutableList} containing the value if present, otherwise returns an empty {@code ImmutableList}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).toImmutableList();  // returns [3.14]
         * OptionalDouble.empty().toImmutableList();   // returns []
         * }</pre>
         *
         * @return an {@code ImmutableList} containing the value if present, otherwise an empty {@code ImmutableList}
         */
        public ImmutableList<Double> toImmutableList() {
            if (isPresent()) {
                return ImmutableList.of(value);
            } else {
                return ImmutableList.empty();
            }
        }

        /**
         * Returns an {@code ImmutableSet} containing the value if present, otherwise returns an empty {@code ImmutableSet}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).toImmutableSet();  // returns [3.14]
         * OptionalDouble.empty().toImmutableSet();   // returns []
         * }</pre>
         *
         * @return an {@code ImmutableSet} containing the value if present, otherwise an empty {@code ImmutableSet}
         */
        public ImmutableSet<Double> toImmutableSet() {
            if (isPresent()) {
                return ImmutableSet.of(value);
            } else {
                return ImmutableSet.empty();
            }
        }

        /**
         * Returns an {@code Optional} containing the boxed {@code Double} value if present, otherwise returns an empty {@code Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).boxed().get();       // returns 3.14
         * OptionalDouble.empty().boxed().isPresent();  // returns false
         * }</pre>
         *
         * @return an {@code Optional} containing the boxed {@code Double} value if present, otherwise an empty {@code Optional}
         */
        public Optional<Double> boxed() {
            if (isPresent) {
                return Optional.of(value);
            } else {
                return Optional.empty();
            }
        }

        /**
         * Converts this {@code OptionalDouble} to a {@code java.util.OptionalDouble}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).toJdkOptional().getAsDouble();  // returns 3.14
         * OptionalDouble.empty().toJdkOptional().isPresent();     // returns false
         * }</pre>
         *
         * @return a {@code java.util.OptionalDouble} containing the value if present, otherwise an empty {@code java.util.OptionalDouble}
         */
        public java.util.OptionalDouble toJdkOptional() {
            if (isPresent) {
                return java.util.OptionalDouble.of(value);
            } else {
                return java.util.OptionalDouble.empty();
            }
        }

        /**
         * Compares this {@code OptionalDouble} with the specified {@code OptionalDouble} for order.
         * Empty {@code OptionalDouble}s are considered less than non-empty ones.
         * If both are non-empty, their values are compared using {@link Double#compare(double, double)}.
         * A {@code null} argument is rejected, as required by {@link Comparable}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).compareTo(OptionalDouble.of(1.0));  // returns positive (3.14 > 1.0)
         * OptionalDouble.empty().compareTo(OptionalDouble.of(1.0));   // returns negative (empty first)
         * OptionalDouble.empty().compareTo(OptionalDouble.empty());   // returns 0
         * }</pre>
         *
         * @param optional the {@code OptionalDouble} to be compared, must not be {@code null}
         * @return a negative integer, zero, or a positive integer as this {@code OptionalDouble}
         *         is less than, equal to, or greater than the specified {@code OptionalDouble}
         * @throws NullPointerException if {@code optional} is {@code null}
         */
        @Override
        public int compareTo(final OptionalDouble optional) throws NullPointerException {
            N.requireNonNull(optional, cs.optional);

            if (!optional.isPresent) {
                return isPresent ? 1 : 0;
            }

            if (!isPresent) {
                return -1;
            }

            return Double.compare(value, optional.value);
        }

        /**
         * Indicates whether some other object is "equal to" this {@code OptionalDouble}.
         *
         * <p>Two {@code OptionalDouble} instances are equal if they are both empty, or if they are both
         * present and hold values that compare equal under {@link Double#compare(double, double)}. A present
         * instance is never equal to an empty one, and no object of any other type is equal to this one.
         *
         * <p>Because comparison goes through {@code Double.compare}, two {@code NaN} values <i>are</i> equal
         * to each other and {@code 0.0d} is <i>not</i> equal to {@code -0.0d}. This keeps {@code equals} and
         * {@link #compareTo(OptionalDouble)} consistent, and is the same rule
         * {@link java.util.OptionalDouble#equals(Object)} follows.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).equals(OptionalDouble.of(3.14));  // returns true
         * OptionalDouble.of(3.14).equals(OptionalDouble.of(1.0));   // returns false
         * OptionalDouble.of(3.14).equals(OptionalDouble.empty());   // returns false
         * OptionalDouble.empty().equals(OptionalDouble.empty());    // returns true
         * }</pre>
         *
         * @param obj an object to be tested for equality
         * @return {@code true} if the other object is "equal to" this object, otherwise {@code false}
         */
        @SuppressFBWarnings
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof OptionalDouble other) {
                return (isPresent && other.isPresent) ? N.equals(value, other.value) : isPresent == other.isPresent;
            }

            return false;
        }

        /**
         * Returns a hash code based on the presence and value (derived from the value's hash code) if present, otherwise returns {@code 0} (zero).
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).hashCode();  // returns hash code based on presence and value
         * OptionalDouble.empty().hashCode();   // returns 0
         * }</pre>
         *
         * @return a hash code based on the presence and value if present, otherwise {@code 0}
         */
        @Override
        public int hashCode() {
            return isPresent ? 1 + N.hashCode(value) * 31 : 0;
        }

        /**
         * Returns a non-empty string representation of this {@code OptionalDouble} suitable for debugging.
         * If a value is present, the result is {@code "OptionalDouble["} followed by the value and {@code "]"}.
         * If no value is present, the result is {@code "OptionalDouble.empty"}.
         * The exact format is unspecified and may vary between versions.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * OptionalDouble.of(3.14).toString();  // returns e.g. "OptionalDouble[3.14]"
         * OptionalDouble.empty().toString();   // returns e.g. "OptionalDouble.empty"
         * }</pre>
         *
         * @return the string representation of this instance
         */
        @Override
        public String toString() {
            if (isPresent) {
                return "OptionalDouble[" + value + "]";
            }

            return "OptionalDouble.empty";
        }
    }

    /**
     * A container object which may or may not contain a {@code non-null} value.
     * If a value is present, {@code isPresent()} returns {@code true}.
     * If no value is present, the object is considered empty and {@code isPresent()} returns {@code false}.
     *
     * <p>A present value is, by construction, never {@code null}: {@link #of(Object)} throws
     * {@code NullPointerException} for a {@code null} value, and {@link #ofNullable(Object)} returns
     * {@link #empty()} for one. This mirrors the contract of {@link java.util.Optional}.
     *
     * <p><b>Passing a bare {@code null} literal:</b> {@code Optional.of(null)} and
     * {@code Optional.ofNullable(null)} do <i>not</i> reach the generic overloads above. The
     * {@code String} overloads ({@link #of(String)}, {@link #ofNullable(String)}) are more specific and
     * win, so the expression has static type {@code Optional<String>} and will not compile against any
     * other target type - and an explicit type witness such as {@code Optional.<Integer>of(null)} does
     * not change that (a non-generic method stays applicable when type arguments are supplied). Cast the
     * argument instead: {@code Optional.of((Integer) null)}. Behaviour is unaffected either way -
     * {@code of} throws {@code NullPointerException} and {@code ofNullable} returns {@code empty()}
     * on every route.
     *
     * <p>The same precedence applies to <i>every</i> {@code String} argument, not only to
     * {@code null}: {@code Optional<Object> o = Optional.of("abc");} does not compile, because the
     * expression has static type {@code Optional<String>}. Cast the argument -
     * {@code Optional.of((Object) "abc")} - whenever a wider element type is required.
     *
     * <p>Container immutability is shallow: the value is not defensively copied. Mutating a contained
     * object can change what callers observe and can change this container's equality and hash code.
     * Thread-safe sharing therefore depends on the contained value.
     *
     * <p><b>Comparison with related containers</b></p>
     * <p>This library exposes two "may-be-missing" containers — {@code Optional} and {@link Nullable} —
     * and also interoperates with {@link java.util.Optional}. The three differ in whether {@code null}
     * is a representable <i>present</i> value:</p>
     *
     * <table>
     *   <caption>Optional vs {@code Nullable} vs java.util.Optional</caption>
     *   <tr>
     *     <th>Aspect</th>
     *     <th>{@code u.Optional<T>}</th>
     *     <th>{@link u.Nullable}</th>
     *     <th>{@link java.util.Optional}</th>
     *   </tr>
     *   <tr>
     *     <td>Allows a present {@code null}</td>
     *     <td>No — {@code of(null)} throws NPE</td>
     *     <td><b>Yes</b> — {@code of(null)} is valid; the {@code null} is "present"</td>
     *     <td>No — {@code of(null)} throws NPE</td>
     *   </tr>
     *   <tr>
     *     <td>States</td>
     *     <td>{@code empty} | {@code present(non-null)}</td>
     *     <td>{@code empty} | {@code present(null)} | {@code present(non-null)}</td>
     *     <td>{@code empty} | {@code present(non-null)}</td>
     *   </tr>
     *   <tr>
     *     <td>{@code isPresent()} when value is {@code null}</td>
     *     <td>n/a (cannot hold {@code null})</td>
     *     <td>{@code true} — use {@link Nullable#isNull()}/{@link Nullable#isNotNull()} to discriminate</td>
     *     <td>n/a (cannot hold {@code null})</td>
     *   </tr>
     *   <tr>
     *     <td>{@code orElse(other)} semantics</td>
     *     <td>Returns the held value when present; otherwise {@code other}</td>
     *     <td>Returns the held value when present — <b>even if that value is {@code null}</b>;
     *         returns {@code other} only when absent</td>
     *     <td>Returns the held value when present; otherwise {@code other}</td>
     *   </tr>
     *   <tr>
     *     <td>Use when</td>
     *     <td>Result is either absent or a meaningful {@code non-null} value (most cases)</td>
     *     <td>{@code null} itself is a meaningful value — e.g. a SQL column that exists but is NULL,
     *         a {@code Map} key that maps to {@code null}</td>
     *     <td>Interop with the JDK / external APIs</td>
     *   </tr>
     * </table>
     *
     * <p>Conversion helpers are provided in both directions: {@link #from(java.util.Optional)},
     * {@link #toJdkOptional()}, {@link Nullable#from(Optional)}, and {@link Nullable#toOptional()}.
     *
     * <p><b>Usage Example</b></p>
     * <pre>{@code
     * Optional<User> user = repo.findById(id);          // returns empty if not found
     * String displayName = user.map(User::getName)
     *                          .orElse("(anonymous)");
     * }</pre>
     *
     * @param <T> the type of value
     * @see com.landawn.abacus.util.u.Nullable
     * @see java.util.Optional
     * @see com.landawn.abacus.util.Holder
     * @see com.landawn.abacus.util.Result
     * @see com.landawn.abacus.util.Pair
     * @see com.landawn.abacus.util.Triple
     * @see com.landawn.abacus.util.Tuple
     */
    @com.landawn.abacus.annotation.Immutable
    public static final class Optional<T> implements Immutable {

        /** Cached instance representing {@code Boolean.TRUE}. */
        public static final Optional<Boolean> TRUE = new Optional<>(Boolean.TRUE);

        /** Cached instance representing {@code Boolean.FALSE}. */
        public static final Optional<Boolean> FALSE = new Optional<>(Boolean.FALSE);

        /** Pre-allocated instance for the common value of an empty {@link String}. */
        private static final Optional<String> EMPTY_STRING = new Optional<>(Strings.EMPTY);

        /** The singleton empty (absent) instance. */
        private static final Optional<?> EMPTY = new Optional<>();

        private final T value;

        private Optional() {
            value = null;
        }

        /**
         * Constructs a new {@code Optional} with the specified {@code non-null} value.
         *
         * @param value the value to be present, already validated as {@code non-null} by callers
         */
        private Optional(final T value) {
            this.value = value;
        }

        /**
         * Returns an empty {@code Optional} instance. No value is present for this {@code Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional<String> empty = Optional.empty();
         * empty.isPresent();   // returns false
         * }</pre>
         *
         * @param <T> the type of the non-existent value
         * @return an empty {@code Optional}
         */
        @SuppressWarnings("unchecked")
        public static <T> Optional<T> empty() {
            return (Optional<T>) EMPTY;
        }

        /**
         * Returns an {@code Optional} containing the specified {@code non-null} value.
         * Empty strings reuse a pre-allocated instance.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional<String> opt = Optional.of("Hello");
         * opt.get();   // returns "Hello"
         * }</pre>
         *
         * <p><b>Note:</b> this overload is more specific than {@link #of(Object)}, so a bare {@code null}
         * literal binds here and the expression has static type {@code Optional<String>}. See the
         * class javadoc for the details and the cast that works around it.
         *
         * @param value the {@code non-null} value to store
         * @return an {@code Optional} containing the specified value
         * @throws NullPointerException if {@code value} is {@code null}
         */
        @Beta
        public static Optional<String> of(final String value) throws NullPointerException {
            Objects.requireNonNull(value);

            if (value.isEmpty()) {
                return EMPTY_STRING;
            }

            return new Optional<>(value);
        }

        /**
         * Returns an {@code Optional} containing the specified {@code non-null} value.
         * Canonical Boolean values and empty strings reuse pre-allocated instances.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional<Integer> opt = Optional.of(42);
         * opt.get();   // returns 42
         * }</pre>
         *
         * @param <T> the type of the value
         * @param value the {@code non-null} value to store
         * @return an {@code Optional} containing the specified value
         * @throws NullPointerException if {@code value} is {@code null}
         */
        @SuppressWarnings("unchecked")
        public static <T> Optional<T> of(final T value) throws NullPointerException {
            Objects.requireNonNull(value);

            if (value == Boolean.TRUE) {
                return (Optional<T>) TRUE;
            } else if (value == Boolean.FALSE) {
                return (Optional<T>) FALSE;
            } else if (value instanceof String str && str.isEmpty()) {
                return (Optional<T>) EMPTY_STRING;
            }

            return new Optional<>(value);
        }

        /**
         * Returns an {@code Optional} containing the specified {@code String} value if {@code non-null}, otherwise returns an empty {@code Optional}.
         * Special handling for empty strings: returns a cached instance for empty strings.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.ofNullable("abc").get();                // returns "abc"
         * Optional.ofNullable("").get();                   // returns ""
         * Optional.ofNullable((String) null).isPresent();  // returns false
         * }</pre>
         *
         * <p><b>Note:</b> this overload is more specific than {@link #ofNullable(Object)}, so a bare {@code null}
         * literal binds here and the expression has static type {@code Optional<String>}. See the
         * class javadoc for the details and the cast that works around it.
         *
         * @param value the possibly-null value to store
         * @return an {@code Optional} containing the specified value if {@code non-null}, otherwise an empty {@code Optional}
         */
        @Beta
        public static Optional<String> ofNullable(final String value) {
            if (value == null) {
                return empty();
            } else if (value.isEmpty()) {
                return EMPTY_STRING;
            }

            return new Optional<>(value);
        }

        /**
         * Returns an {@code Optional} containing the specified value if {@code non-null}, otherwise returns an empty {@code Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.ofNullable((Integer) null);  // returns empty Optional
         * Optional.ofNullable(42);              // returns Optional with 42
         * }</pre>
         *
         * @param <T> the type of the value
         * @param value the possibly-null value to store
         * @return an {@code Optional} containing the specified value if {@code non-null}, otherwise an empty {@code Optional}
         */
        public static <T> Optional<T> ofNullable(final T value) {
            if (value == null) {
                return empty();
            }

            return of(value);
        }

        /**
         * Returns an {@code Optional} containing the value from the specified {@code java.util.Optional} if present, otherwise returns an empty {@code Optional}.
         *
         * <p>The JDK Optional container must be non-null, consistently with the primitive JDK Optional
         * conversions. An empty container produces an empty result; a missing container is rejected.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.from(java.util.Optional.of("test"));  // returns Optional with "test"
         * Optional.from(java.util.Optional.empty());     // returns empty Optional
         * Optional.from(null);                           // throws IllegalArgumentException
         * }</pre>
         *
         * @param <T> the type of the value
         * @param optional the non-null {@code java.util.Optional} to convert
         * @return an {@code Optional} containing the value from the specified {@code java.util.Optional} if present, otherwise an empty {@code Optional}
         * @throws IllegalArgumentException if {@code optional} is {@code null}
         */
        public static <T> Optional<T> from(final java.util.Optional<? extends T> optional) throws IllegalArgumentException {
            N.checkArgNotNull(optional, cs.optional);

            if (optional.isEmpty()) {
                return empty();
            } else {
                return of(optional.get());
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").get();  // returns "test"
         * Optional.empty().get();     // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        public T get() throws NoSuchElementException {
            return orElseThrow();
        }

        /**
         * Returns {@code true} if a value is present, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").isPresent();  // returns true
         * Optional.empty().isPresent();     // returns false
         * }</pre>
         *
         * @return {@code true} if a value is present, otherwise {@code false}
         */
        public boolean isPresent() {
            return value != null;
        }

        /**
         * Returns {@code true} if no value is present, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.empty().isEmpty();     // returns true
         * Optional.of("test").isEmpty();  // returns false
         * }</pre>
         *
         * @return {@code true} if no value is present, otherwise {@code false}
         */
        public boolean isEmpty() {
            return value == null;
        }

        /**
         * If a value is present, performs the given action with the value, otherwise does nothing.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").ifPresent(val -> System.out.println("Value: " + val));  // prints "Value: test"
         * Optional.empty().ifPresent(val -> System.out.println("Value: " + val));     // does nothing
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param action the action to be performed if a value is present
         * @return this {@code Optional}
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         */
        public <E extends Exception> Optional<T> ifPresent(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (isPresent()) {
                action.accept(value);
            }

            return this;
        }

        /**
         * If a value is present, performs the given action with the value, otherwise performs the given empty-based action.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));  // prints "Present: test"
         * Optional.empty().ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));     // prints "Empty"
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param <E2> the type of exception that the empty action may throw
         * @param action the action to be performed if a value is present
         * @param emptyAction the empty-based action to be performed if no value is present
         * @return this {@code Optional}
         * @throws IllegalArgumentException if any of {@code action}, {@code emptyAction} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         * @throws E2 if no value is present and {@code emptyAction} throws
         */
        public <E extends Exception, E2 extends Exception> Optional<T> ifPresentOrElse(final Throwables.Consumer<? super T, E> action,
                final Throwables.Runnable<E2> emptyAction) throws IllegalArgumentException, E, E2 {
            N.checkArgNotNull(action, cs.action);
            N.checkArgNotNull(emptyAction, cs.emptyAction);

            if (isPresent()) {
                action.accept(value);
            } else {
                emptyAction.run();
            }

            return this;
        }

        /**
         * If a value is present, and the value matches the given predicate, returns an {@code Optional} describing the value, otherwise returns an empty {@code Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").filter(val -> val != null);  // returns Optional with "test"
         * Optional.empty().filter(val -> true);            // returns empty Optional
         * }</pre>
         *
         * @param <E> the type of exception that the predicate may throw
         * @param predicate the predicate to apply to the value if present
         * @return an {@code Optional} describing the value if present and matching the predicate, otherwise an empty {@code Optional}
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws E if a value is present and {@code predicate} throws while testing it
         */
        public <E extends Exception> Optional<T> filter(final Throwables.Predicate<? super T, E> predicate) throws IllegalArgumentException, E {
            N.checkArgNotNull(predicate, cs.predicate);

            if (isPresent() && predicate.test(value)) {
                return this;
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, returns an {@code Optional} describing (as if by
         * {@link Optional#ofNullable(Object)}) the result of applying the given mapping function to
         * the value, otherwise returns an empty {@code Optional}.
         * If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").map(val -> val.toUpperCase());  // returns Optional with transformed value
         * Optional.empty().map(val -> val.toString());        // returns empty Optional
         * }</pre>
         *
         * @param <U> the type of the value returned from the mapping function
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code Optional} describing the result of applying a mapping
         *         function to the value of this {@code Optional}, if a value is
         *         present, otherwise an empty {@code Optional}.
         *         If the mapping function returns a {@code null} result, an empty {@code Optional} is returned.
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <U, E extends Exception> Optional<U> map(final Throwables.Function<? super T, ? extends U, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return Optional.ofNullable(mapper.apply(value));
            } else {
                return Optional.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalBoolean} describing the result of applying the given mapping function to the value, otherwise returns an empty {@code OptionalBoolean}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").mapToBoolean(val -> val != null);  // returns OptionalBoolean with result
         * Optional.empty().mapToBoolean(val -> true);            // returns empty OptionalBoolean
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalBoolean} describing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalBoolean}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalBoolean mapToBoolean(final Throwables.ToBooleanFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalBoolean.of(mapper.applyAsBoolean(value));
            } else {
                return OptionalBoolean.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalChar} describing the result of applying the given mapping function to the value, otherwise returns an empty {@code OptionalChar}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").mapToChar(val -> 'A');  // returns OptionalChar with 'A'
         * Optional.empty().mapToChar(val -> 'B');     // returns empty OptionalChar
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalChar} describing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalChar}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalChar mapToChar(final Throwables.ToCharFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalChar.of(mapper.applyAsChar(value));
            } else {
                return OptionalChar.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalByte} describing the result of applying the given mapping function to the value, otherwise returns an empty {@code OptionalByte}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").mapToByte(val -> 1);  // returns OptionalByte with 1
         * Optional.empty().mapToByte(val -> 1);     // returns empty OptionalByte
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalByte} describing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalByte}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalByte mapToByte(final Throwables.ToByteFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalByte.of(mapper.applyAsByte(value));
            } else {
                return OptionalByte.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalShort} describing the result of applying the given mapping function to the value, otherwise returns an empty {@code OptionalShort}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").mapToShort(val -> 1);  // returns OptionalShort with 1
         * Optional.empty().mapToShort(val -> 1);     // returns empty OptionalShort
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalShort} describing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalShort}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalShort mapToShort(final Throwables.ToShortFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalShort.of(mapper.applyAsShort(value));
            } else {
                return OptionalShort.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalInt} describing the result of applying the given mapping function to the value, otherwise returns an empty {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").mapToInt(val -> 1);  // returns OptionalInt with 1
         * Optional.empty().mapToInt(val -> 1);     // returns empty OptionalInt
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalInt} describing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalInt}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalInt mapToInt(final Throwables.ToIntFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalInt.of(mapper.applyAsInt(value));
            } else {
                return OptionalInt.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalLong} describing the result of applying the given mapping function to the value, otherwise returns an empty {@code OptionalLong}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").mapToLong(val -> 1L);  // returns OptionalLong with 1L
         * Optional.empty().mapToLong(val -> 1L);     // returns empty OptionalLong
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalLong} describing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalLong}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalLong mapToLong(final Throwables.ToLongFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalLong.of(mapper.applyAsLong(value));
            } else {
                return OptionalLong.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalFloat} describing the result of applying the given mapping function to the value, otherwise returns an empty {@code OptionalFloat}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").mapToFloat(val -> 1.0f);  // returns OptionalFloat with 1.0f
         * Optional.empty().mapToFloat(val -> 1.0f);     // returns empty OptionalFloat
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalFloat} describing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalFloat}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalFloat mapToFloat(final Throwables.ToFloatFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalFloat.of(mapper.applyAsFloat(value));
            } else {
                return OptionalFloat.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalDouble} describing the result of applying the given mapping function to the value, otherwise returns an empty {@code OptionalDouble}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").mapToDouble(val -> 1);  // returns OptionalDouble with 1.0
         * Optional.empty().mapToDouble(val -> 1);     // returns empty OptionalDouble
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalDouble} describing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalDouble}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalDouble mapToDouble(final Throwables.ToDoubleFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalDouble.of(mapper.applyAsDouble(value));
            } else {
                return OptionalDouble.empty();
            }
        }

        /**
         * If a value is present, returns the result of applying the given {@code Optional}-bearing mapping function to the value, otherwise returns an empty {@code Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").flatMap(val -> Optional.of("hello"));  // returns Optional with "hello"
         * Optional.empty().flatMap(val -> Optional.of("hello"));     // returns empty Optional
         * }</pre>
         *
         * <p>The mapper may return an {@code Optional} of any subtype of {@code U}: a function returning
         * {@code Optional<Dog>} is accepted where {@code Optional<Animal>} is required, matching
         * {@link #map(Throwables.Function)}, {@link #or(Supplier)} and {@link java.util.Optional#flatMap}.
         *
         * @param <U> the type of value of the {@code Optional} returned by the mapping function
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return the result of applying the mapping function to the value if present, otherwise an empty {@code Optional}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws NullPointerException if a value is present and {@code mapper} returns {@code null}
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        @SuppressWarnings("unchecked")
        public <U, E extends Exception> Optional<U> flatMap(final Throwables.Function<? super T, ? extends Optional<? extends U>, E> mapper)
                throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                // Safe: Optional is immutable and read-only, so an Optional<? extends U> can only ever hand
                // back a U. java.util.Optional.flatMap casts for the same reason.
                return N.requireNonNull((Optional<U>) mapper.apply(value), MAPPER_RETURNED_NULL);
            } else {
                return empty();
            }
        }

        /**
         * Returns {@code true} if a value is present and the value equals the specified value, otherwise {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").contains("test");   // returns true
         * Optional.of("test").contains("hello");  // returns false
         * Optional.empty().contains("test");      // returns false
         * }</pre>
         *
         * <p>Equality is {@code N.equals()}, the same comparison {@link #equals(Object)} uses, so an
         * array value compares by identity: {@code Optional.of(new int[] { 1, 2 }).contains(new int[] { 1, 2 })}
         * is {@code false}.
         *
         * @param valueToFind the value to check for equality
         * @return {@code true} if a value is present and equals the specified value via {@code N.equals()}
         *         (array values use identity semantics), otherwise {@code false}
         */
        public boolean contains(final T valueToFind) {
            return isPresent() && N.equals(value, valueToFind);
        }

        /**
         * If a value is present, returns this {@code Optional}, otherwise returns the {@code Optional} produced by the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("a").or(() -> Optional.of("b")).get();                // returns "a"
         * Optional.<String>empty().or(() -> Optional.of("b")).get();        // returns "b"
         * Optional.<String>empty().or(() -> Optional.empty()).isPresent();  // returns false
         * }</pre>
         *
         * @param supplier the supplying function that produces an {@code Optional} to be returned
         * @return this {@code Optional} if a value is present, otherwise the {@code Optional} produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code supplier} returns {@code null}
         */
        @SuppressWarnings("unchecked")
        public Optional<T> or(final Supplier<? extends Optional<? extends T>> supplier) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent()) {
                return this;
            } else {
                final Optional<T> ret = (Optional<T>) supplier.get();
                return N.requireNonNull(ret, SUPPLIER_RETURNED_NULL);
            }
        }

        /**
         * Returns the value if present, otherwise returns {@code null}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").orElseNull();  // returns "test"
         * Optional.empty().orElseNull();     // returns null
         * }</pre>
         *
         * @return the value if present, otherwise {@code null}
         */
        @Beta
        public T orElseNull() {
            return isPresent() ? value : null;
        }

        /**
         * Returns the value if present, otherwise returns the specified default value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").orElse("hello");  // returns "test"
         * Optional.empty().orElse("hello");     // returns "hello"
         * }</pre>
         *
         * @param other the value to be returned if no value is present
         * @return the value if present, otherwise {@code other}
         */
        public T orElse(final T other) {
            return isPresent() ? value : other;
        }

        /**
         * Returns the value if present, otherwise returns the result produced by the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").orElseGet(() -> "hello");  // returns "test"
         * Optional.empty().orElseGet(() -> "hello");     // returns "hello"
         * }</pre>
         *
         * @param supplier the supplying function that produces a value to be returned
         * @return the value if present, otherwise the result produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         */
        public T orElseGet(final Supplier<? extends T> supplier) throws IllegalArgumentException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent()) {
                return value;
            } else {
                return supplier.get();
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").orElseThrow();  // returns "test"
         * Optional.empty().orElseThrow();     // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        public T orElseThrow() throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }
        }

        /**
         * If a value is present, returns the value, otherwise throws
         * {@code NoSuchElementException} with the given error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").orElseThrow("No value present");  // returns the present value
         * Optional.empty().orElseThrow("No value present");     // throws NoSuchElementException("No value present")
         * }</pre>
         *
         * @param errorMessage the message to be used in the exception, if no value is present
         * @return the value described by this {@code Optional}
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public T orElseThrow(final String errorMessage) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(errorMessage);
            }
        }

        /**
         * Returns the value if present, otherwise throws a {@code NoSuchElementException} with the specified error message
         * formatted with the given parameter.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").orElseThrow("No value for key: {}", "id");  // returns the present value
         * Optional.empty().orElseThrow("No value for key: {}", "id");     // throws NoSuchElementException("No value for key: id")
         * }</pre>
         *
         * @param errorMessage the error message template to use if no value is present
         * @param param the parameter to format into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public T orElseThrow(final String errorMessage, final Object param) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param));
            }
        }

        /**
         * Returns the value if present, otherwise throws a {@code NoSuchElementException} with the specified error message
         * formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").orElseThrow("No value at [{}, {}]", "x", "y");  // returns the present value
         * Optional.empty().orElseThrow("No value at [{}, {}]", "x", "y");     // throws NoSuchElementException("No value at [x, y]")
         * }</pre>
         *
         * @param errorMessage the error message template to use if no value is present
         * @param param1 the first parameter to format into the error message
         * @param param2 the second parameter to format into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public T orElseThrow(final String errorMessage, final Object param1, final Object param2) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2));
            }
        }

        /**
         * Returns the value if present, otherwise throws a {@code NoSuchElementException} with the specified error message
         * formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").orElseThrow("No value for {}/{}/{}", "a", "b", "c");  // returns the present value
         * Optional.empty().orElseThrow("No value for {}/{}/{}", "a", "b", "c");     // throws NoSuchElementException("No value for a/b/c")
         * }</pre>
         *
         * @param errorMessage the error message template to use if no value is present
         * @param param1 the first parameter to format into the error message
         * @param param2 the second parameter to format into the error message
         * @param param3 the third parameter to format into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public T orElseThrow(final String errorMessage, final Object param1, final Object param2, final Object param3) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2, param3));
            }
        }

        /**
         * Returns the value if present, otherwise throws a {@code NoSuchElementException} with the specified error message
         * formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");  // returns the present value
         * Optional.empty().orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");     // throws NoSuchElementException("No value for a/b/c/d")
         * }</pre>
         *
         * @param errorMessage the error message template to use if no value is present
         * @param params the parameters to format into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public final T orElseThrow(final String errorMessage, final Object... params) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, params));
            }
        }

        /**
         * Returns the value if present, otherwise throws an exception produced by the exception supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").orElseThrow(IllegalStateException::new);  // returns "test"
         * Optional.empty().orElseThrow(IllegalStateException::new);     // throws IllegalStateException
         * }</pre>
         *
         * @param <E> the type of exception to be thrown
         * @param exceptionSupplier the supplying function that produces an exception to be thrown
         * @return the value if present
         * @throws IllegalArgumentException if {@code exceptionSupplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code exceptionSupplier} returns {@code null}
         * @throws E if no value is present; the non-null throwable produced by {@code exceptionSupplier} is thrown
         */
        public <E extends Throwable> T orElseThrow(final Supplier<? extends E> exceptionSupplier) throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

            if (isPresent()) {
                return value;
            } else {
                throw exceptionSupplier.get();
            }
        }

        /**
         * Returns a {@code Stream} containing only the value if present, otherwise returns an empty {@code Stream}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").stream().count();  // returns 1
         * Optional.empty().stream().count();     // returns 0
         * }</pre>
         *
         * @return a {@code Stream} containing the value if present, otherwise an empty {@code Stream}
         */
        public Stream<T> stream() {
            if (isPresent()) {
                return Stream.of(value);
            } else {
                return Stream.empty();
            }
        }

        /**
         * Returns a {@code List} containing the value if present, otherwise returns an empty {@code List}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").toList();  // returns [test]
         * Optional.empty().toList();     // returns []
         * }</pre>
         *
         * @return a {@code List} containing the value if present, otherwise an empty {@code List}
         */
        public List<T> toList() {
            if (isPresent()) {
                final List<T> list = new ArrayList<>(1);
                list.add(value);
                return list;
            } else {
                return new ArrayList<>();
            }
        }

        /**
         * Returns a {@code Set} containing the value if present, otherwise returns an empty {@code Set}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").toSet();  // returns [test]
         * Optional.empty().toSet();     // returns []
         * }</pre>
         *
         * @return a {@code Set} containing the value if present, otherwise an empty {@code Set}
         */
        public Set<T> toSet() {
            if (isPresent()) {
                final Set<T> set = N.newHashSet(1);
                set.add(value);
                return set;
            } else {
                return N.newHashSet();
            }
        }

        /**
         * Returns an {@code ImmutableList} containing the value if present, otherwise returns an empty {@code ImmutableList}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").toImmutableList();  // returns [test]
         * Optional.empty().toImmutableList();     // returns []
         * }</pre>
         *
         * @return an {@code ImmutableList} containing the value if present, otherwise an empty {@code ImmutableList}
         */
        public ImmutableList<T> toImmutableList() {
            if (isPresent()) {
                return ImmutableList.of(value);
            } else {
                return ImmutableList.empty();
            }
        }

        /**
         * Returns an {@code ImmutableSet} containing the value if present, otherwise returns an empty {@code ImmutableSet}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").toImmutableSet();  // returns [test]
         * Optional.empty().toImmutableSet();     // returns []
         * }</pre>
         *
         * @return an {@code ImmutableSet} containing the value if present, otherwise an empty {@code ImmutableSet}
         */
        public ImmutableSet<T> toImmutableSet() {
            if (isPresent()) {
                return ImmutableSet.of(value);
            } else {
                return ImmutableSet.empty();
            }
        }

        /**
         * Converts this {@code Optional} to a {@code java.util.Optional} containing the value if present,
         * otherwise to an empty {@code java.util.Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").toJdkOptional().get();     // returns "test"
         * Optional.empty().toJdkOptional().isPresent();  // returns false
         * }</pre>
         *
         * @return a {@code java.util.Optional} containing the value if present, otherwise an empty {@code java.util.Optional}
         */
        public java.util.Optional<T> toJdkOptional() {
            if (isPresent()) {
                return java.util.Optional.of(value);
            } else {
                return java.util.Optional.empty();
            }
        }

        /**
         * Indicates whether some other object is "equal to" this {@code Optional}.
         *
         * <p>Two {@code Optional} instances are equal if they are both empty, or if they are both present
         * and their values are "equal to" each other via {@code N.equals()} (array values use identity
         * semantics). A present instance is never equal to an empty one.
         *
         * <p>A {@link Nullable} is never equal to an {@code Optional}, even when both hold the same value;
         * the two are unrelated types. Use {@link Nullable#toOptional()} to compare across them.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").equals(Optional.of("test"));   // returns true
         * Optional.of("test").equals(Optional.of("hello"));  // returns false
         * Optional.of("test").equals(Optional.empty());      // returns false
         * Optional.empty().equals(Optional.empty());         // returns true
         * }</pre>
         *
         * @param obj an object to be tested for equality
         * @return {@code true} if the other object is "equal to" this object, otherwise {@code false}
         */
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof Optional<?> other) {
                return N.equals(value, other.value);
            }

            return false;
        }

        /**
         * Returns a hash code based on the presence and value (derived from the value's hash code) if present, otherwise returns {@code 0} (zero).
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").hashCode();  // returns hash code based on presence and value
         * Optional.empty().hashCode();     // returns 0
         * }</pre>
         *
         * @return a hash code based on the presence and value if present, otherwise {@code 0}
         */
        @Override
        public int hashCode() {
            return isPresent() ? 1 + N.hashCode(value) * 31 : 0;
        }

        /**
         * Returns a non-empty string representation of this {@code Optional} suitable for debugging.
         * If a value is present, the result is {@code "Optional["} followed by the string representation of the value and {@code "]"}.
         * If no value is present, the result is {@code "Optional.empty"}.
         * The exact format is unspecified and may vary between versions.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Optional.of("test").toString();  // returns e.g. "Optional[test]"
         * Optional.empty().toString();     // returns e.g. "Optional.empty"
         * }</pre>
         *
         * @return the string representation of this instance
         */
        @Override
        public String toString() {
            if (isPresent()) {
                return "Optional[" + N.toString(value) + "]";
            }

            return "Optional.empty";
        }
    }

    /**
     * A container object that may hold either a {@code null} or {@code non-null} value.
     * Unlike {@link Optional}, this class allows {@code null} values to be present.
     * <p>
     * If a value has been explicitly set (even if it is {@code null}), {@link #isPresent()} returns {@code true}.
     * If no value has been set, the object is considered empty, {@link #isPresent()} returns {@code false} and {@link #isNotPresent()} returns {@code true}.
     * </p>
     *
     * <p>A {@code Nullable} therefore has <b>three</b> distinguishable states rather than two:
     * <i>absent</i>, <i>present-and-null</i>, and <i>present-and-non-null</i>. Use
     * {@link #isPresent()} to discriminate absent from present, and {@link #isNull()} /
     * {@link #isNotNull()} to discriminate {@code null} from {@code non-null} within the present case.
     *
     * <p><b>Passing a bare {@code null} literal:</b> {@code Nullable.of(null)} does <i>not</i> reach
     * {@link #of(Object)}. The {@code String} overload {@link #of(String)} is more specific and wins, so
     * the expression has static type {@code Nullable<String>} and will not compile against any other
     * target type - and an explicit type witness such as {@code Nullable.<Integer>of(null)} does not
     * change that (a non-generic method stays applicable when type arguments are supplied). Cast the
     * argument instead: {@code Nullable.of((Integer) null)}. Behaviour is identical on either route -
     * both return the shared present-{@code null} instance.
     *
     * <p>The same precedence applies to <i>every</i> {@code String} argument, not only to
     * {@code null}: {@code Nullable<Object> n = Nullable.of("abc");} does not compile, because the
     * expression has static type {@code Nullable<String>}. Cast the argument -
     * {@code Nullable.of((Object) "abc")} - whenever a wider element type is required.
     *
     * <p>Container immutability is shallow: the value is not defensively copied. Mutating a contained
     * object can change what callers observe and can change this container's equality and hash code.
     * Thread-safe sharing therefore depends on the contained value.
     *
     * <p><b>Why {@code Nullable}?</b></p>
     *
     * <p><b>Logical Meaning of {@code null}</b></p>
     * {@code null} does not always represent "nonexistent."
     * For example, a collection may contain {@code null} elements, which does not mean the collection itself is empty.
     * Similarly, when retrieving a column value from a database record, the value may be {@code null}
     * even though the record itself exists.
     * In such cases, allowing {@code null} as a valid value is both useful and necessary.
     *
     * <p><b>Limited and Optional Usage</b></p>
     * <p>{@code Nullable} is intended for APIs that must distinguish absence from a present {@code null}.
     * For APIs where {@code null} has no distinct meaning, prefer {@link Optional} or a non-null-returning alternative.</p>
     * <p>For example:</p>
     * <ul>
     *   <li>{@code N.findFirstNonNull/N.findLastNonNull} as alternatives to {@code N.findFirst/N.findLast}</li>
     *   <li>{@code AbstractQuery.queryForSingleNonNull/queryForUniqueNonNull} as alternatives to {@code AbstractQuery.queryForSingleValue/queryForUniqueValue}</li>
     * </ul>
     * <p>
     * Outside of this library, whether to use {@code Nullable} is entirely up to you — the API is flexible enough to support both preferences.
     * </p>
     *
     * <p><b>Comparison with {@link Optional} and {@link java.util.Optional}</b></p>
     * <table>
     *   <caption>Nullable vs Optional vs java.util.Optional</caption>
     *   <tr>
     *     <th>Aspect</th>
     *     <th>{@code u.Nullable<T>}</th>
     *     <th>{@link Optional u.Optional}</th>
     *     <th>{@link java.util.Optional}</th>
     *   </tr>
     *   <tr>
     *     <td>Allows a present {@code null}</td>
     *     <td><b>Yes</b> — {@code of(null)} produces a present-but-null instance</td>
     *     <td>No — {@code of(null)} throws NPE</td>
     *     <td>No — {@code of(null)} throws NPE</td>
     *   </tr>
     *   <tr>
     *     <td>States</td>
     *     <td>{@code empty} | {@code present(null)} | {@code present(non-null)}</td>
     *     <td>{@code empty} | {@code present(non-null)}</td>
     *     <td>{@code empty} | {@code present(non-null)}</td>
     *   </tr>
     *   <tr>
     *     <td>{@code orElse(other)} semantics</td>
     *     <td>Returns the held value when present — <b>even if that value is {@code null}</b>;
     *         returns {@code other} only when absent</td>
     *     <td>Returns the held value when present; otherwise {@code other}</td>
     *     <td>Returns the held value when present; otherwise {@code other}</td>
     *   </tr>
     *   <tr>
     *     <td>Discriminate {@code null} from absent</td>
     *     <td>{@link #isPresent()} + {@link #isNull()} / {@link #isNotNull()}</td>
     *     <td>Not needed — {@code present} implies {@code non-null}</td>
     *     <td>Not needed — {@code present} implies {@code non-null}</td>
     *   </tr>
     *   <tr>
     *     <td>Use when</td>
     *     <td>{@code null} is a meaningful, distinct outcome — e.g. a SQL column that exists but is NULL,
     *         a {@code Map} key that is mapped to {@code null}, "found but value unknown"</td>
     *     <td>Result is either absent or a meaningful {@code non-null} value (most cases)</td>
     *     <td>Interop with the JDK / external APIs</td>
     *   </tr>
     * </table>
     *
     * <p>Conversion helpers are provided in both directions: {@link #from(Optional)},
     * {@link #from(java.util.Optional)}, {@link #toOptional()}, and {@link #toJdkOptional()}.
     *
     * <p><b>Usage Example</b></p>
     * <pre>{@code
     * // Map lookup where the key may map to null OR be absent
     * Map<String, String> map = new HashMap<>();
     * map.put("key1", null);
     *
     * Nullable<String> v1 = Nullable.of("value");          // returns present(non-null)
     * Nullable<String> v2 = Nullable.of(map.get("key1"));  // returns present(null)
     * Nullable<String> v3 = Nullable.empty();              // returns absent
     *
     * v2.isPresent();  // returns true
     * v2.isNull();     // returns true
     * v2.orElse("x");  // returns null (NOT "x") — the null IS the value
     * v3.orElse("x");  // returns "x"
     * }</pre>
     *
     * @param <T> the type of value
     * @see com.landawn.abacus.util.u.Optional
     * @see java.util.Optional
     * @see com.landawn.abacus.util.Holder
     * @see com.landawn.abacus.util.Result
     * @see com.landawn.abacus.util.Pair
     * @see com.landawn.abacus.util.Triple
     * @see com.landawn.abacus.util.Tuple
     */
    @com.landawn.abacus.annotation.Immutable
    public static final class Nullable<T> implements Immutable {

        /** Cached instance representing {@code Boolean.TRUE}. */
        public static final Nullable<Boolean> TRUE = new Nullable<>(Boolean.TRUE);

        /** Cached instance representing {@code Boolean.FALSE}. */
        public static final Nullable<Boolean> FALSE = new Nullable<>(Boolean.FALSE);

        /** Pre-allocated wildcard instance representing a present {@code null} value, shared by typed {@code null} constants. */
        private static final Nullable<?> NULL_VALUE = new Nullable<>(null);

        /**
         * Pre-allocated instance representing a {@code null} {@code String} value. This is the very same
         * object as {@link #NULL_VALUE}, re-typed: a present {@code null} carries no element type, so one
         * instance serves every {@code Nullable<?>} holding {@code null}.
         */
        @SuppressWarnings("unchecked")
        private static final Nullable<String> NULL_STRING = (Nullable<String>) NULL_VALUE;

        /** Pre-allocated instance for the common value of an empty {@link String}. */
        private static final Nullable<String> EMPTY_STRING = new Nullable<>(Strings.EMPTY);

        /** The singleton instance representing an absent (unset) value. */
        private static final Nullable<?> EMPTY = new Nullable<>();

        private final T value;

        private final boolean isPresent;

        private Nullable() {
            value = null;
            isPresent = false;
        }

        private Nullable(final T value) {
            this.value = value;
            isPresent = true;
        }

        /**
         * Returns an empty {@code Nullable} instance. No value is present for this {@code Nullable}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable<String> empty = Nullable.empty();
         * empty.isPresent();  // returns false
         * empty.isNull();     // returns true
         * }</pre>
         *
         * @param <T> the type of the non-existent value
         * @return an empty {@code Nullable}
         */
        @SuppressWarnings("unchecked")
        public static <T> Nullable<T> empty() {
            return (Nullable<T>) EMPTY;
        }

        /**
         * Returns a {@code Nullable} containing the specified {@code String} value.
         * Special handling is provided for {@code null} and empty strings to return singleton instances.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable<String> nullable = Nullable.of("Hello");
         * Nullable<String> nullValue = Nullable.of((String) null);
         * nullable.isPresent();   // returns true
         * nullValue.isPresent();  // returns true
         * nullValue.isNull();     // returns true
         * }</pre>
         *
         * <p><b>Note:</b> this overload is more specific than {@link #of(Object)}, so a bare {@code null}
         * literal binds here and the expression has static type {@code Nullable<String>}. See the
         * class javadoc for the details and the cast that works around it.
         *
         * @param value the value to be present, which may be {@code null}
         * @return a {@code Nullable} containing the value
         */
        @Beta
        public static Nullable<String> of(final String value) {
            if (value == null) {
                return NULL_STRING;
            } else if (value.isEmpty()) {
                return EMPTY_STRING;
            }

            return new Nullable<>(value);
        }

        /**
         * Returns a {@code Nullable} containing the specified value.
         * Canonical Boolean values and empty strings reuse pre-allocated instances.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable<Integer> nullable = Nullable.of(42);
         * Nullable<Integer> nullValue = Nullable.of((Integer) null);
         * nullable.orElse(0);         // returns 42
         * nullValue.orElse(0);        // returns null (present null is kept; use orElseIfNull for a default)
         * nullValue.orElseIfNull(0);  // returns 0
         * }</pre>
         *
         * @param <T> the type of the value
         * @param value the value to be present, which may be {@code null}
         * @return a {@code Nullable} containing the value
         */
        @SuppressWarnings("unchecked")
        public static <T> Nullable<T> of(final T value) {
            if (value == null) {
                return (Nullable<T>) NULL_VALUE;
            } else if (value == Boolean.TRUE) {
                return (Nullable<T>) TRUE;
            } else if (value == Boolean.FALSE) {
                return (Nullable<T>) FALSE;
            } else if (value instanceof String str && str.isEmpty()) {
                return (Nullable<T>) EMPTY_STRING;
            }

            return new Nullable<>(value);
        }

        /**
         * Returns a {@code Nullable} containing the value from the specified {@code Optional} if present,
         * otherwise returns an empty {@code Nullable}.
         *
         * <p>The source container must be non-null. An empty container produces an empty result;
         * a missing container is rejected, consistently with {@link #from(java.util.Optional)}.
         *
         * <p><b>Note on overload resolution:</b> {@code Nullable.from(null)} does not compile - a bare
         * {@code null} is ambiguous between this method and {@link #from(java.util.Optional)}. Cast the
         * argument ({@code Nullable.from((Optional<String>) null)}) to select this overload; both overloads
         * reject a null container.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.from(Optional.of("test"));      // returns Nullable with "test"
         * Nullable.from(Optional.empty());         // returns empty Nullable
         * Nullable.from((Optional<String>) null);  // throws IllegalArgumentException
         * }</pre>
         *
         * @param <T> the type of the value
         * @param optional the non-null {@code Optional} to convert
         * @return a {@code Nullable} containing the value if present in the {@code Optional}, otherwise an empty {@code Nullable}
         * @throws IllegalArgumentException if {@code optional} is {@code null}
         */
        public static <T> Nullable<T> from(final Optional<? extends T> optional) throws IllegalArgumentException {
            N.checkArgNotNull(optional, cs.optional);

            if (optional.isEmpty()) {
                return Nullable.empty();
            } else {
                return Nullable.of(optional.get());
            }
        }

        /**
         * Converts a non-null {@code java.util.Optional<? extends T>} to {@code Nullable}.
         * An empty container produces an empty result; a missing container is rejected.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.from(java.util.Optional.of("test"));      // contains "test"
         * Nullable.from(java.util.Optional.empty());         // empty
         * Nullable.from((java.util.Optional<String>) null);  // throws IllegalArgumentException
         * }</pre>
         *
         * @param <T> the type of the value
         * @param optional the non-null container to convert
         * @return a result containing the source value when present, otherwise an empty result
         * @throws IllegalArgumentException if {@code optional} is {@code null}
         */
        public static <T> Nullable<T> from(final java.util.Optional<? extends T> optional) throws IllegalArgumentException {
            N.checkArgNotNull(optional, cs.optional);

            if (optional.isEmpty()) {
                return Nullable.empty();
            } else {
                return Nullable.of(optional.get());
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p>"Present" includes a present {@code null}, so this returns {@code null} rather than
         * throwing for a {@code Nullable} holding {@code null}. Use {@link #orElseThrowIfNull()} to
         * reject that case too.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").get();         // returns "test"
         * Nullable.of((String) null).get();  // returns null - does NOT throw
         * Nullable.empty().get();            // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         * @see #orElseThrowIfNull()
         */
        public T get() throws NoSuchElementException {
            return orElseThrow();
        }

        /**
         * Returns {@code true} if a value has been set (even if {@code null}), otherwise returns {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").isPresent();  // returns true
         * Nullable.empty().isPresent();     // returns false
         * }</pre>
         *
         * @return {@code true} if a value is present, otherwise {@code false}
         */
        public boolean isPresent() {
            return isPresent;
        }

        /**
         * Returns {@code true} if no value has been set, otherwise returns {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.empty().isNotPresent();     // returns true
         * Nullable.of("test").isNotPresent();  // returns false
         * }</pre>
         *
         * @return {@code true} if no value is present, otherwise {@code false}
         */
        public boolean isNotPresent() {
            return !isPresent;
        }

        /**
         * Returns {@code true} if no value has been set, otherwise returns {@code false}.
         * This method is exactly equivalent to {@link #isNotPresent()}.
         *
         * <p><b>Why this spelling is discouraged:</b> on {@code Optional} and the primitive optionals
         * "empty" is the only way a value can be missing, so {@code isEmpty()} reads unambiguously there.
         * A {@code Nullable} has three states, and {@code isEmpty()} answers only the <i>absent</i> one:
         * {@code Nullable.of(null).isEmpty()} is {@code false}, which surprises most readers.
         * {@link #isNotPresent()} names that same question without inviting the misreading, and
         * {@link #isNull()} - {@code true} for both absent and present-{@code null} - is what callers
         * asking "is there a usable value here?" usually want.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.empty().isEmpty();            // returns true
         * Nullable.of("test").isEmpty();         // returns false
         * Nullable.of((String) null).isEmpty();  // returns false - a null IS present
         * }</pre>
         *
         * @return {@code true} if no value is present, otherwise {@code false}
         * @deprecated in {@code Nullable} this name reads as "has no usable value", which it does not
         *             answer; use {@link #isNotPresent()} for "no value was set" or {@link #isNull()}
         *             for "absent, or present but {@code null}"
         */
        @Deprecated
        public boolean isEmpty() {
            return !isPresent;
        }

        /**
         * Returns {@code true} if no value is present or the value is present but is {@code null}, otherwise returns {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of((String) null).isNull();  // returns true
         * Nullable.of("test").isNull();         // returns false
         * Nullable.empty().isNull();            // returns true (absent also reports as null)
         * }</pre>
         *
         * <p><b>Note:</b> this method returns {@code true} both when no value is present (absent)
         * and when a value is present but is {@code null} (present-null); the two states are not
         * distinguished here. Call {@link #isPresent()} first if you need to tell them apart, or use
         * {@link #isNotNull()} for the complementary "present and non-null" test.</p>
         *
         * @return {@code true} if the value is {@code null} or not present, otherwise {@code false}
         */
        public boolean isNull() {
            return value == null;
        }

        /**
         * Returns {@code true} if a value is present and it is not {@code null}, otherwise returns {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").isNotNull();         // returns true
         * Nullable.of((String) null).isNotNull();  // returns false
         * }</pre>
         *
         * @return {@code true} if a {@code non-null} value is present, otherwise {@code false}
         */
        public boolean isNotNull() {
            return value != null;
        }

        /**
         * If a value is present, performs the given action with the value, otherwise does nothing.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").ifPresent(val -> System.out.println("Value: " + val));  // prints "Value: test"
         * Nullable.empty().ifPresent(val -> System.out.println("Value: " + val));     // does nothing
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param action the action to be performed if a value is present
         * @return this {@code Nullable} instance
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         */
        public <E extends Exception> Nullable<T> ifPresent(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (isPresent()) {
                action.accept(value);
            }

            return this;
        }

        /**
         * If a value is present, performs the given action with the value, otherwise performs the given empty-based action.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));  // prints "Present: test"
         * Nullable.empty().ifPresentOrElse(val -> System.out.println("Present: " + val), () -> System.out.println("Empty"));     // prints "Empty"
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param <E2> the type of exception that the empty action may throw
         * @param action the action to be performed if a value is present
         * @param emptyAction the empty-based action to be performed if no value is present
         * @return this {@code Nullable} instance
         * @throws IllegalArgumentException if any of {@code action}, {@code emptyAction} is {@code null}.
         * @throws E if a value is present and {@code action} throws while processing it
         * @throws E2 if no value is present and {@code emptyAction} throws
         */
        public <E extends Exception, E2 extends Exception> Nullable<T> ifPresentOrElse(final Throwables.Consumer<? super T, E> action,
                final Throwables.Runnable<E2> emptyAction) throws IllegalArgumentException, E, E2 {
            N.checkArgNotNull(action, cs.action);
            N.checkArgNotNull(emptyAction, cs.emptyAction);

            if (isPresent()) {
                action.accept(value);
            } else {
                emptyAction.run();
            }

            return this;
        }

        /**
         * If a value is present and is not {@code null}, performs the given action with the value, otherwise does nothing.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").ifNotNull(val -> System.out.println("Value: " + val));         // prints "Value: test"
         * Nullable.of((String) null).ifNotNull(val -> System.out.println("Value: " + val));  // does nothing
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param action the action to be performed if a {@code non-null} value is present
         * @return this {@code Nullable} instance
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if the value is non-null and {@code action} throws while processing it
         */
        public <E extends Exception> Nullable<T> ifNotNull(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (isNotNull()) {
                action.accept(value);
            }

            return this;
        }

        /**
         * If a value is present and is not {@code null}, performs the given action with the value,
         * otherwise performs the given empty-based action.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").ifNotNullOrElse(val -> System.out.println("Value: " + val), () -> System.out.println("Null"));         // prints "Value: test"
         * Nullable.of((String) null).ifNotNullOrElse(val -> System.out.println("Value: " + val), () -> System.out.println("Null"));  // prints "Null"
         * }</pre>
         *
         * @param <E> the type of exception that the action may throw
         * @param <E2> the type of exception that the empty action may throw
         * @param action the action to be performed if a {@code non-null} value is present
         * @param emptyAction the empty-based action to be performed if the value is {@code null} or not present
         * @return this {@code Nullable} instance
         * @throws IllegalArgumentException if any of {@code action}, {@code emptyAction} is {@code null}.
         * @throws E if the value is non-null and {@code action} throws while processing it
         * @throws E2 if this is empty or contains {@code null} and {@code emptyAction} throws
         */
        public <E extends Exception, E2 extends Exception> Nullable<T> ifNotNullOrElse(final Throwables.Consumer<? super T, E> action,
                final Throwables.Runnable<E2> emptyAction) throws IllegalArgumentException, E, E2 {
            N.checkArgNotNull(action, cs.action);
            N.checkArgNotNull(emptyAction, cs.emptyAction);

            if (isNotNull()) {
                action.accept(value);
            } else {
                emptyAction.run();
            }

            return this;
        }

        /**
         * If a value is present and matches the given predicate, returns this {@code Nullable},
         * otherwise returns an empty {@code Nullable}.
         *
         * <p>The predicate is invoked for a present {@code null} too, so it must tolerate a {@code null}
         * argument. Use {@link #filterIfNotNull(Throwables.Predicate)} to skip the predicate for a
         * {@code null} value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").filter(val -> val != null);         // returns Nullable with "test"
         * Nullable.empty().filter(val -> true);                   // returns empty Nullable
         * Nullable.of((String) null).filter(val -> val == null);  // predicate sees null; returns Nullable[null]
         * }</pre>
         *
         * @param <E> the type of exception that the predicate may throw
         * @param predicate the predicate to apply to the value if present
         * @return this {@code Nullable} if the value is present and matches the predicate, otherwise an empty {@code Nullable}
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws E if a value is present and {@code predicate} throws while testing it
         */
        public <E extends Exception> Nullable<T> filter(final Throwables.Predicate<? super T, E> predicate) throws IllegalArgumentException, E {
            N.checkArgNotNull(predicate, cs.predicate);

            if (isPresent() && predicate.test(value)) {
                return this;
            } else {
                return empty();
            }
        }

        /**
         * If a value is present and is not {@code null}, and matches the given predicate,
         * returns an {@code Optional} containing the value, otherwise returns an empty {@code Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").filterIfNotNull(val -> val.length() > 2);  // returns Optional with "test"
         * Nullable.of((String) null).filterIfNotNull(val -> true);       // returns empty Optional
         * }</pre>
         *
         * @param <E> the type of exception that the predicate may throw
         * @param predicate the predicate to apply to the value if it is not {@code null}
         * @return an {@code Optional} containing the value if it is not {@code null} and matches the predicate, otherwise an empty {@code Optional}
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         * @throws E if the value is non-null and {@code predicate} throws while testing it
         */
        public <E extends Exception> Optional<T> filterIfNotNull(final Throwables.Predicate<? super T, E> predicate) throws IllegalArgumentException, E {
            N.checkArgNotNull(predicate, cs.predicate);

            if (isNotNull() && predicate.test(value)) {
                return Optional.of(value);
            } else {
                return Optional.empty();
            }
        }

        /**
         * If a value is present, returns a {@code Nullable} containing the result of applying the given mapping function to the value,
         * otherwise returns an empty {@code Nullable}.
         *
         * <p>Unlike {@link Optional#map(Throwables.Function)}, a {@code null} result from {@code mapper} does
         * <i>not</i> produce an empty {@code Nullable}: it produces a <i>present</i> {@code Nullable} holding
         * {@code null}, so {@code isPresent()} returns {@code true}. This is the {@code Optional}-versus-
         * {@code Nullable} distinction described in this class's javadoc.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").map(val -> val.toUpperCase());  // returns Nullable with transformed value
         * Nullable.empty().map(val -> val.toString());        // returns empty Nullable
         * Nullable.of("test").map(val -> null);               // returns a PRESENT Nullable holding null
         * }</pre>
         *
         * @param <U> the type of the value returned from the mapping function
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return a {@code Nullable} containing the result of applying the mapping function to the value if
         *         present — including a present {@code Nullable} holding {@code null} when the mapper returns
         *         {@code null} — otherwise an empty {@code Nullable}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <U, E extends Exception> Nullable<U> map(final Throwables.Function<? super T, ? extends U, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return Nullable.of(mapper.apply(value));
            } else {
                return empty();
            }
        }

        /**
         * If a value is present, returns an {@code Optional} containing the result of applying the given mapping function to the value,
         * otherwise returns an empty {@code Optional}.
         * The mapping function must not return {@code null}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToNonNull(val -> val.toUpperCase());  // returns Optional with transformed value
         * Nullable.empty().mapToNonNull(val -> val);                   // returns empty Optional
         * }</pre>
         *
         * <p>"Present" includes a present {@code null}, so the mapper is invoked with {@code null} for a
         * {@code Nullable} holding {@code null} and must tolerate it - a lambda such as
         * {@code val -> val.toString()} throws {@code NullPointerException} there. Use
         * {@link #mapToNonNullIfNotNull(Throwables.Function)} to skip the mapper for a {@code null} value.
         *
         * @param <U> the type of the value returned from the mapping function
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present, must not return {@code null}
         * @return an {@code Optional} containing the result of applying the mapping function to the value if present, otherwise an empty {@code Optional}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         * @throws NullPointerException if a value is present and {@code mapper} returns {@code null}
         */
        public <U, E extends Exception> Optional<U> mapToNonNull(final Throwables.Function<? super T, ? extends U, E> mapper)
                throws IllegalArgumentException, E, NullPointerException {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                // N.requireNonNull (NullPointerException, the uniform rule for a callback returning null in
                // this class) rather than Optional.of's bare Objects.requireNonNull, so the message names what was null.
                return Optional.of(N.requireNonNull(mapper.apply(value), MAPPER_RETURNED_NULL));
            } else {
                return Optional.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalBoolean} containing the result of applying
         * the given boolean-valued mapping function to the value, otherwise returns an empty {@code OptionalBoolean}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToBoolean(val -> val != null);  // returns OptionalBoolean with result
         * Nullable.empty().mapToBoolean(val -> true);            // returns empty OptionalBoolean
         * }</pre>
         *
         * <p>"Present" includes a present {@code null}, so the mapper is invoked with {@code null} for a
         * {@code Nullable} holding {@code null} and must tolerate it - a lambda such as
         * {@code val -> val.booleanValue()} throws {@code NullPointerException} there. Use
         * {@link #mapToBooleanIfNotNull(Throwables.ToBooleanFunction)} to skip the mapper for a {@code null} value.
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalBoolean} containing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalBoolean}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalBoolean mapToBoolean(final Throwables.ToBooleanFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalBoolean.of(mapper.applyAsBoolean(value));
            } else {
                return OptionalBoolean.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalChar} containing the result of applying
         * the given char-valued mapping function to the value, otherwise returns an empty {@code OptionalChar}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToChar(val -> 'A');  // returns OptionalChar with 'A'
         * Nullable.empty().mapToChar(val -> 'B');     // returns empty OptionalChar
         * }</pre>
         *
         * <p>"Present" includes a present {@code null}, so the mapper is invoked with {@code null} for a
         * {@code Nullable} holding {@code null} and must tolerate it - a lambda such as
         * {@code val -> val.charValue()} throws {@code NullPointerException} there. Use
         * {@link #mapToCharIfNotNull(Throwables.ToCharFunction)} to skip the mapper for a {@code null} value.
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalChar} containing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalChar}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalChar mapToChar(final Throwables.ToCharFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalChar.of(mapper.applyAsChar(value));
            } else {
                return OptionalChar.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalByte} containing the result of applying
         * the given byte-valued mapping function to the value, otherwise returns an empty {@code OptionalByte}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToByte(val -> 1);  // returns OptionalByte with 1
         * Nullable.empty().mapToByte(val -> 1);     // returns empty OptionalByte
         * }</pre>
         *
         * <p>"Present" includes a present {@code null}, so the mapper is invoked with {@code null} for a
         * {@code Nullable} holding {@code null} and must tolerate it - a lambda such as
         * {@code val -> val.byteValue()} throws {@code NullPointerException} there. Use
         * {@link #mapToByteIfNotNull(Throwables.ToByteFunction)} to skip the mapper for a {@code null} value.
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalByte} containing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalByte}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalByte mapToByte(final Throwables.ToByteFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalByte.of(mapper.applyAsByte(value));
            } else {
                return OptionalByte.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalShort} containing the result of applying
         * the given short-valued mapping function to the value, otherwise returns an empty {@code OptionalShort}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToShort(val -> 1);  // returns OptionalShort with 1
         * Nullable.empty().mapToShort(val -> 1);     // returns empty OptionalShort
         * }</pre>
         *
         * <p>"Present" includes a present {@code null}, so the mapper is invoked with {@code null} for a
         * {@code Nullable} holding {@code null} and must tolerate it - a lambda such as
         * {@code val -> val.shortValue()} throws {@code NullPointerException} there. Use
         * {@link #mapToShortIfNotNull(Throwables.ToShortFunction)} to skip the mapper for a {@code null} value.
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalShort} containing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalShort}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalShort mapToShort(final Throwables.ToShortFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalShort.of(mapper.applyAsShort(value));
            } else {
                return OptionalShort.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalInt} containing the result of applying
         * the given int-valued mapping function to the value, otherwise returns an empty {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToInt(val -> 1);  // returns OptionalInt with 1
         * Nullable.empty().mapToInt(val -> 1);     // returns empty OptionalInt
         * }</pre>
         *
         * <p>"Present" includes a present {@code null}, so the mapper is invoked with {@code null} for a
         * {@code Nullable} holding {@code null} and must tolerate it - a lambda such as
         * {@code val -> val.intValue()} throws {@code NullPointerException} there. Use
         * {@link #mapToIntIfNotNull(Throwables.ToIntFunction)} to skip the mapper for a {@code null} value.
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalInt} containing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalInt}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalInt mapToInt(final Throwables.ToIntFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalInt.of(mapper.applyAsInt(value));
            } else {
                return OptionalInt.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalLong} containing the result of applying
         * the given long-valued mapping function to the value, otherwise returns an empty {@code OptionalLong}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToLong(val -> 1L);  // returns OptionalLong with 1L
         * Nullable.empty().mapToLong(val -> 1L);     // returns empty OptionalLong
         * }</pre>
         *
         * <p>"Present" includes a present {@code null}, so the mapper is invoked with {@code null} for a
         * {@code Nullable} holding {@code null} and must tolerate it - a lambda such as
         * {@code val -> val.longValue()} throws {@code NullPointerException} there. Use
         * {@link #mapToLongIfNotNull(Throwables.ToLongFunction)} to skip the mapper for a {@code null} value.
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalLong} containing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalLong}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalLong mapToLong(final Throwables.ToLongFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalLong.of(mapper.applyAsLong(value));
            } else {
                return OptionalLong.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalFloat} containing the result of applying
         * the given float-valued mapping function to the value, otherwise returns an empty {@code OptionalFloat}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToFloat(val -> 1.0f);  // returns OptionalFloat with 1.0f
         * Nullable.empty().mapToFloat(val -> 1.0f);     // returns empty OptionalFloat
         * }</pre>
         *
         * <p>"Present" includes a present {@code null}, so the mapper is invoked with {@code null} for a
         * {@code Nullable} holding {@code null} and must tolerate it - a lambda such as
         * {@code val -> val.floatValue()} throws {@code NullPointerException} there. Use
         * {@link #mapToFloatIfNotNull(Throwables.ToFloatFunction)} to skip the mapper for a {@code null} value.
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalFloat} containing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalFloat}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalFloat mapToFloat(final Throwables.ToFloatFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalFloat.of(mapper.applyAsFloat(value));
            } else {
                return OptionalFloat.empty();
            }
        }

        /**
         * If a value is present, returns an {@code OptionalDouble} containing the result of applying
         * the given double-valued mapping function to the value, otherwise returns an empty {@code OptionalDouble}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToDouble(val -> 1);  // returns OptionalDouble with 1.0
         * Nullable.empty().mapToDouble(val -> 1);     // returns empty OptionalDouble
         * }</pre>
         *
         * <p>"Present" includes a present {@code null}, so the mapper is invoked with {@code null} for a
         * {@code Nullable} holding {@code null} and must tolerate it - a lambda such as
         * {@code val -> val.doubleValue()} throws {@code NullPointerException} there. Use
         * {@link #mapToDoubleIfNotNull(Throwables.ToDoubleFunction)} to skip the mapper for a {@code null} value.
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return an {@code OptionalDouble} containing the result of applying the mapping function to the value if present, otherwise an empty {@code OptionalDouble}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalDouble mapToDouble(final Throwables.ToDoubleFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                return OptionalDouble.of(mapper.applyAsDouble(value));
            } else {
                return OptionalDouble.empty();
            }
        }

        /**
         * If a value is present and is not {@code null}, returns a {@code Nullable} containing the result of applying
         * the given mapping function to the value, otherwise returns an empty {@code Nullable}.
         *
         * <p>"Empty" here refers to the <i>receiver</i>. As in {@link #map(Throwables.Function)}, a
         * {@code null} <i>result</i> from {@code mapper} produces a <b>present</b> {@code Nullable}
         * holding {@code null}, not an empty one.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapIfNotNull(val -> val.toUpperCase());         // returns Nullable with transformed value
         * Nullable.of("test").mapIfNotNull(val -> null);                      // returns a PRESENT Nullable holding null
         * Nullable.of((String) null).mapIfNotNull(val -> val.toUpperCase());  // returns empty Nullable
         * }</pre>
         *
         * @param <U> the type of the value returned from the mapping function
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if it is not {@code null}
         * @return a {@code Nullable} containing the result of applying the mapping function to the value if it is not {@code null}, otherwise an empty {@code Nullable}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if the value is non-null and {@code mapper} throws while mapping it
         */
        public <U, E extends Exception> Nullable<U> mapIfNotNull(final Throwables.Function<? super T, ? extends U, E> mapper)
                throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isNotNull()) {
                return Nullable.of(mapper.apply(value));
            } else {
                return empty();
            }
        }

        /**
         * If a value is present and is not {@code null}, returns an {@code Optional} containing the result of applying
         * the given mapping function to the value, otherwise returns an empty {@code Optional}.
         * The mapping function must not return {@code null}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToNonNullIfNotNull(val -> val.toUpperCase());         // returns Optional with transformed value
         * Nullable.of((String) null).mapToNonNullIfNotNull(val -> val.toUpperCase());  // returns empty Optional
         * }</pre>
         *
         * @param <U> the type of the value returned from the mapping function
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if it is not {@code null}, must not return {@code null}
         * @return an {@code Optional} containing the result of applying the mapping function to the value if it is not {@code null}, otherwise an empty {@code Optional}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if the value is non-null and {@code mapper} throws while mapping it
         * @throws NullPointerException if the value is non-null and {@code mapper} returns {@code null}
         */
        public <U, E extends Exception> Optional<U> mapToNonNullIfNotNull(final Throwables.Function<? super T, ? extends U, E> mapper)
                throws IllegalArgumentException, E, NullPointerException {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isNotNull()) {
                // See mapToNonNull(..).
                return Optional.of(N.requireNonNull(mapper.apply(value), MAPPER_RETURNED_NULL));
            } else {
                return Optional.empty();
            }
        }

        /**
         * If a value is present and is not {@code null}, returns an {@code OptionalBoolean} containing the result of applying
         * the given boolean-valued mapping function to the value, otherwise returns an empty {@code OptionalBoolean}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToBooleanIfNotNull(val -> val != null);  // returns OptionalBoolean with true
         * Nullable.of((String) null).mapToBooleanIfNotNull(val -> true);  // returns empty OptionalBoolean
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if it is not {@code null}
         * @return an {@code OptionalBoolean} containing the result of applying the mapping function to the value if it is not {@code null}, otherwise an empty {@code OptionalBoolean}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if the value is non-null and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalBoolean mapToBooleanIfNotNull(final Throwables.ToBooleanFunction<? super T, E> mapper)
                throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isNotNull()) {
                return OptionalBoolean.of(mapper.applyAsBoolean(value));
            } else {
                return OptionalBoolean.empty();
            }
        }

        /**
         * If a value is present and is not {@code null}, returns an {@code OptionalChar} containing the result of applying
         * the given char-valued mapping function to the value, otherwise returns an empty {@code OptionalChar}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToCharIfNotNull(val -> 'A');         // returns OptionalChar with 'A'
         * Nullable.of((String) null).mapToCharIfNotNull(val -> 'B');  // returns empty OptionalChar
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if it is not {@code null}
         * @return an {@code OptionalChar} containing the result of applying the mapping function to the value if it is not {@code null}, otherwise an empty {@code OptionalChar}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if the value is non-null and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalChar mapToCharIfNotNull(final Throwables.ToCharFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isNotNull()) {
                return OptionalChar.of(mapper.applyAsChar(value));
            } else {
                return OptionalChar.empty();
            }
        }

        /**
         * If a value is present and is not {@code null}, returns an {@code OptionalByte} containing the result of applying
         * the given byte-valued mapping function to the value, otherwise returns an empty {@code OptionalByte}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToByteIfNotNull(val -> (byte) 1);         // returns OptionalByte with 1
         * Nullable.of((String) null).mapToByteIfNotNull(val -> (byte) 1);  // returns empty OptionalByte
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if it is not {@code null}
         * @return an {@code OptionalByte} containing the result of applying the mapping function to the value if it is not {@code null}, otherwise an empty {@code OptionalByte}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if the value is non-null and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalByte mapToByteIfNotNull(final Throwables.ToByteFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isNotNull()) {
                return OptionalByte.of(mapper.applyAsByte(value));
            } else {
                return OptionalByte.empty();
            }
        }

        /**
         * If a value is present and is not {@code null}, returns an {@code OptionalShort} containing the result of applying
         * the given short-valued mapping function to the value, otherwise returns an empty {@code OptionalShort}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToShortIfNotNull(val -> (short) 1);         // returns OptionalShort with 1
         * Nullable.of((String) null).mapToShortIfNotNull(val -> (short) 1);  // returns empty OptionalShort
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if it is not {@code null}
         * @return an {@code OptionalShort} containing the result of applying the mapping function to the value if it is not {@code null}, otherwise an empty {@code OptionalShort}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if the value is non-null and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalShort mapToShortIfNotNull(final Throwables.ToShortFunction<? super T, E> mapper)
                throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isNotNull()) {
                return OptionalShort.of(mapper.applyAsShort(value));
            } else {
                return OptionalShort.empty();
            }
        }

        /**
         * If a value is present and is not {@code null}, returns an {@code OptionalInt} containing the result of applying
         * the given int-valued mapping function to the value, otherwise returns an empty {@code OptionalInt}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToIntIfNotNull(val -> val.length());         // returns OptionalInt with length
         * Nullable.of((String) null).mapToIntIfNotNull(val -> val.length());  // returns empty OptionalInt
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if it is not {@code null}
         * @return an {@code OptionalInt} containing the result of applying the mapping function to the value if it is not {@code null}, otherwise an empty {@code OptionalInt}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if the value is non-null and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalInt mapToIntIfNotNull(final Throwables.ToIntFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isNotNull()) {
                return OptionalInt.of(mapper.applyAsInt(value));
            } else {
                return OptionalInt.empty();
            }
        }

        /**
         * If a value is present and is not {@code null}, returns an {@code OptionalLong} containing the result of applying
         * the given long-valued mapping function to the value, otherwise returns an empty {@code OptionalLong}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToLongIfNotNull(val -> (long) val.length());         // returns OptionalLong with length
         * Nullable.of((String) null).mapToLongIfNotNull(val -> (long) val.length());  // returns empty OptionalLong
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if it is not {@code null}
         * @return an {@code OptionalLong} containing the result of applying the mapping function to the value if it is not {@code null}, otherwise an empty {@code OptionalLong}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if the value is non-null and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalLong mapToLongIfNotNull(final Throwables.ToLongFunction<? super T, E> mapper) throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isNotNull()) {
                return OptionalLong.of(mapper.applyAsLong(value));
            } else {
                return OptionalLong.empty();
            }
        }

        /**
         * If a value is present and is not {@code null}, returns an {@code OptionalFloat} containing the result of applying
         * the given float-valued mapping function to the value, otherwise returns an empty {@code OptionalFloat}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToFloatIfNotNull(val -> (float) val.length());         // returns OptionalFloat with length
         * Nullable.of((String) null).mapToFloatIfNotNull(val -> (float) val.length());  // returns empty OptionalFloat
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if it is not {@code null}
         * @return an {@code OptionalFloat} containing the result of applying the mapping function to the value if it is not {@code null}, otherwise an empty {@code OptionalFloat}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if the value is non-null and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalFloat mapToFloatIfNotNull(final Throwables.ToFloatFunction<? super T, E> mapper)
                throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isNotNull()) {
                return OptionalFloat.of(mapper.applyAsFloat(value));
            } else {
                return OptionalFloat.empty();
            }
        }

        /**
         * If a value is present and is not {@code null}, returns an {@code OptionalDouble} containing the result of applying
         * the given double-valued mapping function to the value, otherwise returns an empty {@code OptionalDouble}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").mapToDoubleIfNotNull(val -> (double) val.length());         // returns OptionalDouble with length
         * Nullable.of((String) null).mapToDoubleIfNotNull(val -> (double) val.length());  // returns empty OptionalDouble
         * }</pre>
         *
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if it is not {@code null}
         * @return an {@code OptionalDouble} containing the result of applying the mapping function to the value if it is not {@code null}, otherwise an empty {@code OptionalDouble}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws E if the value is non-null and {@code mapper} throws while mapping it
         */
        public <E extends Exception> OptionalDouble mapToDoubleIfNotNull(final Throwables.ToDoubleFunction<? super T, E> mapper)
                throws IllegalArgumentException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isNotNull()) {
                return OptionalDouble.of(mapper.applyAsDouble(value));
            } else {
                return OptionalDouble.empty();
            }
        }

        /**
         * If a value is present, applies the {@code Nullable}-bearing mapping function to it,
         * and returns that result, otherwise returns an empty {@code Nullable}.
         * This method is similar to {@link #map(Throwables.Function)}, but the mapping function is one whose result is already a {@code Nullable},
         * and if invoked, {@code flatMap} does not wrap it within an additional {@code Nullable}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").flatMap(val -> Nullable.of("hello"));  // returns Nullable with "hello"
         * Nullable.empty().flatMap(val -> Nullable.of("hello"));     // returns empty Nullable
         * }</pre>
         *
         * <p>The mapper may return a {@code Nullable} of any subtype of {@code U}: a function returning
         * {@code Nullable<Dog>} is accepted where {@code Nullable<Animal>} is required, matching
         * {@link #map(Throwables.Function)} and {@link #or(Supplier)}.
         *
         * <p>"Present" includes a present {@code null}, so the mapper is invoked with {@code null} for a
         * {@code Nullable} holding {@code null} and must tolerate it. Use
         * {@link #flatMapIfNotNull(Throwables.Function)} to skip the mapper for a {@code null} value.
         *
         * @param <U> the type of value of the {@code Nullable} returned by the mapping function
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if present
         * @return the result of applying a {@code Nullable}-bearing mapping function to the value of this {@code Nullable}, if a value is present, otherwise an empty {@code Nullable}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws NullPointerException if a value is present and {@code mapper} returns {@code null}
         * @throws E if a value is present and {@code mapper} throws while mapping it
         */
        @SuppressWarnings("unchecked")
        public <U, E extends Exception> Nullable<U> flatMap(final Throwables.Function<? super T, ? extends Nullable<? extends U>, E> mapper)
                throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isPresent()) {
                // Safe: Nullable is immutable and read-only, so a Nullable<? extends U> can only ever hand back a U.
                return N.requireNonNull((Nullable<U>) mapper.apply(value), MAPPER_RETURNED_NULL);
            } else {
                return empty();
            }
        }

        /**
         * If a value is present and is not {@code null}, applies the {@code Nullable}-bearing mapping function to it,
         * and returns that result, otherwise returns an empty {@code Nullable}.
         * This method is similar to {@link #mapIfNotNull(Throwables.Function)}, but the mapping function is one whose result is already a {@code Nullable},
         * and if invoked, {@code flatMapIfNotNull} does not wrap it within an additional {@code Nullable}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").flatMapIfNotNull(val -> Nullable.of(val.toUpperCase()));  // returns Nullable with transformed value
         * Nullable.of((String) null).flatMapIfNotNull(val -> Nullable.of(val));         // returns empty Nullable
         * }</pre>
         *
         * @param <U> the type of value of the {@code Nullable} returned by the mapping function
         * @param <E> the type of exception that the mapping function may throw
         * @param mapper the mapping function to apply to the value if it is not {@code null}
         * @return the result of applying a {@code Nullable}-bearing mapping function to the value of this {@code Nullable}, if the value is not {@code null}, otherwise an empty {@code Nullable}
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         * @throws NullPointerException if the value is non-null and {@code mapper} returns {@code null}
         * @throws E if the value is non-null and {@code mapper} throws while mapping it
         */
        @SuppressWarnings("unchecked")
        public <U, E extends Exception> Nullable<U> flatMapIfNotNull(final Throwables.Function<? super T, ? extends Nullable<? extends U>, E> mapper)
                throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(mapper, cs.mapper);

            if (isNotNull()) {
                // Safe: see flatMap(..).
                return N.requireNonNull((Nullable<U>) mapper.apply(value), MAPPER_RETURNED_NULL);
            } else {
                return empty();
            }
        }

        /**
         * Returns {@code true} if a value is present and equals the specified value, otherwise returns {@code false}.
         *
         * <p>A present {@code null} counts as a value, so {@code Nullable.of(null).contains(null)} is
         * {@code true} while {@code Nullable.empty().contains(null)} is {@code false} - this is the one
         * place the absent/present-{@code null} distinction is observable through {@code contains}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").contains("test");       // returns true
         * Nullable.of("test").contains("hello");      // returns false
         * Nullable.empty().contains("test");          // returns false
         * Nullable.of((String) null).contains(null);  // returns true
         * Nullable.empty().contains(null);            // returns false
         * }</pre>
         *
         * <p>Equality is {@code N.equals()}, the same comparison {@link #equals(Object)} uses, so an
         * array value compares by identity: {@code Nullable.of(new int[] { 1, 2 }).contains(new int[] { 1, 2 })}
         * is {@code false}.
         *
         * @param valueToFind the value to check for equality, which may be {@code null}
         * @return {@code true} if a value is present and equals the specified value via {@code N.equals()}
         *         (array values use identity semantics), otherwise {@code false}
         */
        public boolean contains(final T valueToFind) {
            return isPresent() && N.equals(value, valueToFind);
        }

        /**
         * Returns this {@code Nullable} if a value is present, otherwise returns the {@code Nullable} produced by the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("a").or(() -> Nullable.of("b")).get();           // returns "a"
         * Nullable.of((String) null).or(() -> Nullable.of("b")).get(); // returns null (a present null is kept)
         * Nullable.<String>empty().or(() -> Nullable.of("b")).get();   // returns "b"
         * }</pre>
         *
         * @param supplier the supplier used to produce a fallback {@code Nullable}; must not be {@code null}
         * @return this {@code Nullable} if a value is present, otherwise the {@code Nullable} produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code supplier} returns {@code null}
         */
        @SuppressWarnings("unchecked")
        public Nullable<T> or(final Supplier<? extends Nullable<? extends T>> supplier) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent()) {
                return this;
            } else {
                final Nullable<T> ret = (Nullable<T>) supplier.get();
                return N.requireNonNull(ret, SUPPLIER_RETURNED_NULL);
            }
        }

        /**
         * Returns this {@code Nullable} if a {@code non-null} value is present, otherwise returns the {@code Nullable} produced by the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("a").orIfNull(() -> Nullable.of("b")).get();           // returns "a"
         * Nullable.of((String) null).orIfNull(() -> Nullable.of("b")).get(); // returns "b" (a present null is replaced)
         * Nullable.<String>empty().orIfNull(() -> Nullable.of("b")).get();   // returns "b"
         * }</pre>
         *
         * @param supplier the supplier used to produce a fallback {@code Nullable}; must not be {@code null}
         * @return this {@code Nullable} if a {@code non-null} value is present, otherwise the {@code Nullable} produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         * @throws NullPointerException if this is empty or contains {@code null} and {@code supplier} returns {@code null}
         */
        @SuppressWarnings("unchecked")
        public Nullable<T> orIfNull(final Supplier<? extends Nullable<? extends T>> supplier) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isNotNull()) {
                return this;
            } else {
                return N.requireNonNull((Nullable<T>) supplier.get(), SUPPLIER_RETURNED_NULL);
            }
        }

        /**
         * Returns the value if present, otherwise returns {@code null}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseNull();         // returns "test"
         * Nullable.of((String) null).orElseNull();  // returns null
         * Nullable.empty().orElseNull();            // returns null
         * }</pre>
         *
         * <p><b>Note:</b> a present-{@code null} value and an absent value both return {@code null}
         * from this method, so the two states are indistinguishable at the call site. Use
         * {@link #isPresent()} beforehand if that distinction matters.</p>
         *
         * @return the value if present, otherwise {@code null}
         * @see #orElse(Object)
         */
        @Beta
        public T orElseNull() {
            return isPresent() ? value : null;
        }

        /**
         * Returns the value if present, otherwise returns the specified default value.
         *
         * <p>"Present" includes a present {@code null}, so a {@code Nullable} holding {@code null}
         * returns that {@code null} rather than {@code other}. Use {@link #orElseIfNull(Object)} when
         * a {@code null} value should also fall back to the default.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElse("hello");         // returns "test"
         * Nullable.empty().orElse("hello");            // returns "hello"
         * Nullable.of((String) null).orElse("hello");  // returns null, NOT "hello"
         * }</pre>
         *
         * @param other the value to be returned if no value is present
         * @return the value if present - including a present {@code null} - otherwise the specified default value
         * @see #orElseIfNull(Object)
         */
        public T orElse(final T other) {
            return isPresent() ? value : other;
        }

        /**
         * Returns the value if a {@code non-null} value is present, otherwise returns the specified default value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseIfNull("hello");         // returns "test"
         * Nullable.of((String) null).orElseIfNull("hello");  // returns "hello"
         * Nullable.<String>empty().orElseIfNull("hello");    // returns "hello"
         * }</pre>
         *
         * @param other the value to be returned if this {@code Nullable} is empty or contains {@code null}
         * @return the value if a {@code non-null} value is present, otherwise the specified default value
         */
        public T orElseIfNull(final T other) {
            return isNotNull() ? value : other;
        }

        /**
         * Returns the value if present, otherwise returns the result produced by the supplying function.
         *
         * <p>"Present" includes a present {@code null}, so a {@code Nullable} holding {@code null} returns
         * that {@code null} rather than the supplied value. Use {@link #orElseGetIfNull(Supplier)} when a
         * {@code null} value should fall back as well.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseGet(() -> "hello");         // returns "test"
         * Nullable.of((String) null).orElseGet(() -> "hello");  // returns null, NOT "hello"
         * Nullable.empty().orElseGet(() -> "hello");            // returns "hello"
         * }</pre>
         *
         * @param supplier the supplying function that produces a value to be returned
         * @return the value if present, otherwise the result produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         * @see #orElseGetIfNull(Supplier)
         */
        public T orElseGet(final Supplier<? extends T> supplier) throws IllegalArgumentException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isPresent()) {
                return value;
            } else {
                return supplier.get();
            }
        }

        /**
         * Returns the value if a {@code non-null} value is present, otherwise returns the result produced by the supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseGetIfNull(() -> "hello");         // returns "test"
         * Nullable.of((String) null).orElseGetIfNull(() -> "hello");  // returns "hello"
         * Nullable.<String>empty().orElseGetIfNull(() -> "hello");    // returns "hello"
         * }</pre>
         *
         * @param supplier the supplying function that produces a value to be returned if this {@code Nullable} is empty or contains {@code null}
         * @return the value if a {@code non-null} value is present, otherwise the result produced by the supplying function
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         */
        public T orElseGetIfNull(final Supplier<? extends T> supplier) throws IllegalArgumentException {
            N.checkArgNotNull(supplier, cs.supplier);

            if (isNotNull()) {
                return value;
            } else {
                return supplier.get();
            }
        }

        /**
         * Returns the value if present, otherwise throws {@code NoSuchElementException}.
         *
         * <p>"Present" includes a present {@code null}, so this returns {@code null} rather than
         * throwing for a {@code Nullable} holding {@code null}. Use {@link #orElseThrowIfNull()} to
         * reject that case too.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseThrow();         // returns "test"
         * Nullable.of((String) null).orElseThrow();  // returns null - does NOT throw
         * Nullable.empty().orElseThrow();            // throws NoSuchElementException
         * }</pre>
         *
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         * @see #orElseThrowIfNull()
         */
        public T orElseThrow() throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }
        }

        /**
         * Returns the value if present, otherwise throws a {@code NoSuchElementException} with the specified error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseThrow("No value present");  // returns the present value
         * Nullable.empty().orElseThrow("No value present");     // throws NoSuchElementException("No value present")
         * }</pre>
         *
         * <p>A present {@code null} is returned as-is, not thrown for; use
         * {@link #orElseThrowIfNull(String)} to reject it too.
         *
         * @param errorMessage the error message to use if no value is present
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public T orElseThrow(final String errorMessage) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(errorMessage);
            }
        }

        /**
         * Returns the value if present, otherwise throws a {@code NoSuchElementException} with the specified error message
         * formatted with the given parameter.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseThrow("No value for key: {}", "id");  // returns the present value
         * Nullable.empty().orElseThrow("No value for key: {}", "id");     // throws NoSuchElementException("No value for key: id")
         * }</pre>
         *
         * <p>A present {@code null} is returned as-is, not thrown for; use
         * {@link #orElseThrowIfNull(String, Object)} to reject it too.
         *
         * @param errorMessage the error message template to use if no value is present
         * @param param the parameter to format into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public T orElseThrow(final String errorMessage, final Object param) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param));
            }
        }

        /**
         * Returns the value if present, otherwise throws a {@code NoSuchElementException} with the specified error message
         * formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseThrow("No value at [{}, {}]", "x", "y");  // returns the present value
         * Nullable.empty().orElseThrow("No value at [{}, {}]", "x", "y");     // throws NoSuchElementException("No value at [x, y]")
         * }</pre>
         *
         * <p>A present {@code null} is returned as-is, not thrown for; use
         * {@link #orElseThrowIfNull(String, Object, Object)} to reject it too.
         *
         * @param errorMessage the error message template to use if no value is present
         * @param param1 the first parameter to format into the error message
         * @param param2 the second parameter to format into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public T orElseThrow(final String errorMessage, final Object param1, final Object param2) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2));
            }
        }

        /**
         * Returns the value if present, otherwise throws a {@code NoSuchElementException} with the specified error message
         * formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseThrow("No value for {}/{}/{}", "a", "b", "c");  // returns the present value
         * Nullable.empty().orElseThrow("No value for {}/{}/{}", "a", "b", "c");     // throws NoSuchElementException("No value for a/b/c")
         * }</pre>
         *
         * <p>A present {@code null} is returned as-is, not thrown for; use
         * {@link #orElseThrowIfNull(String, Object, Object, Object)} to reject it too.
         *
         * @param errorMessage the error message template to use if no value is present
         * @param param1 the first parameter to format into the error message
         * @param param2 the second parameter to format into the error message
         * @param param3 the third parameter to format into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public T orElseThrow(final String errorMessage, final Object param1, final Object param2, final Object param3) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2, param3));
            }
        }

        /**
         * Returns the value if present, otherwise throws a {@code NoSuchElementException} with the specified error message
         * formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");  // returns the present value
         * Nullable.empty().orElseThrow("No value for {}/{}/{}/{}", "a", "b", "c", "d");     // throws NoSuchElementException("No value for a/b/c/d")
         * }</pre>
         *
         * <p>A present {@code null} is returned as-is, not thrown for; use
         * {@link #orElseThrowIfNull(String, Object...)} to reject it too.
         *
         * @param errorMessage the error message template to use if no value is present
         * @param params the parameters to format into the error message
         * @return the value if present
         * @throws NoSuchElementException if no value is present
         */
        @Beta
        public final T orElseThrow(final String errorMessage, final Object... params) throws NoSuchElementException {
            if (isPresent()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, params));
            }
        }

        /**
         * Returns the value if present, otherwise throws an exception produced by the exception supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseThrow(IllegalStateException::new);  // returns "test"
         * Nullable.empty().orElseThrow(IllegalStateException::new);     // throws IllegalStateException
         * }</pre>
         *
         * <p>A present {@code null} is returned as-is, not thrown for; use
         * {@link #orElseThrowIfNull(Supplier)} to reject it too.
         *
         * @param <E> the type of exception to be thrown
         * @param exceptionSupplier the supplying function that produces an exception to be thrown
         * @return the value if present
         * @throws IllegalArgumentException if {@code exceptionSupplier} is {@code null}.
         * @throws NullPointerException if no value is present and {@code exceptionSupplier} returns {@code null}
         * @throws E if no value is present; the non-null throwable produced by {@code exceptionSupplier} is thrown
         */
        public <E extends Throwable> T orElseThrow(final Supplier<? extends E> exceptionSupplier) throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

            if (isPresent()) {
                return value;
            } else {
                throw exceptionSupplier.get();
            }
        }

        /**
         * Returns the value if a {@code non-null} value is present, otherwise throws {@code NoSuchElementException}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseThrowIfNull();         // returns "test"
         * Nullable.of((String) null).orElseThrowIfNull();  // throws NoSuchElementException
         * }</pre>
         *
         * @return the present {@code non-null} value
         * @throws NoSuchElementException if this is empty or contains {@code null}
         */
        public T orElseThrowIfNull() throws NoSuchElementException {
            if (isNotNull()) {
                return value;
            } else {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NULL_ELEMENT_EX);
            }
        }

        /**
         * Returns the value if a {@code non-null} value is present, otherwise throws a {@code NoSuchElementException} with the specified error message.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseThrowIfNull("No value present");         // returns "test"
         * Nullable.of((String) null).orElseThrowIfNull("No value present");  // throws NoSuchElementException("No value present")
         * }</pre>
         *
         * @param errorMessage the error message to use if this {@code Nullable} is empty or contains {@code null}
         * @return the present {@code non-null} value
         * @throws NoSuchElementException if this is empty or contains {@code null}
         */
        @Beta
        public T orElseThrowIfNull(final String errorMessage) throws NoSuchElementException {
            if (isNotNull()) {
                return value;
            } else {
                throw new NoSuchElementException(errorMessage);
            }
        }

        /**
         * Returns the value if a {@code non-null} value is present, otherwise throws a {@code NoSuchElementException} with the specified error message
         * formatted with the given parameter.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseThrowIfNull("Missing {}", "value");         // returns "test"
         * Nullable.of((String) null).orElseThrowIfNull("Missing {}", "value");  // throws NoSuchElementException("Missing value")
         * }</pre>
         *
         * @param errorMessage the error message template to use if this {@code Nullable} is empty or contains {@code null}
         * @param param the parameter to format into the error message
         * @return the present {@code non-null} value
         * @throws NoSuchElementException if this is empty or contains {@code null}
         */
        @Beta
        public T orElseThrowIfNull(final String errorMessage, final Object param) throws NoSuchElementException {
            if (isNotNull()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param));
            }
        }

        /**
         * Returns the value if a {@code non-null} value is present, otherwise throws a {@code NoSuchElementException} with the specified error message
         * formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseThrowIfNull("Missing {} for {}", "value", "id");         // returns "test"
         * Nullable.of((String) null).orElseThrowIfNull("Missing {} for {}", "value", "id");  // throws NoSuchElementException("Missing value for id")
         * }</pre>
         *
         * @param errorMessage the error message template to use if this {@code Nullable} is empty or contains {@code null}
         * @param param1 the first parameter to format into the error message
         * @param param2 the second parameter to format into the error message
         * @return the present {@code non-null} value
         * @throws NoSuchElementException if this is empty or contains {@code null}
         */
        @Beta
        public T orElseThrowIfNull(final String errorMessage, final Object param1, final Object param2) throws NoSuchElementException {
            if (isNotNull()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2));
            }
        }

        /**
         * Returns the value if a {@code non-null} value is present, otherwise throws a {@code NoSuchElementException} with the specified error message
         * formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseThrowIfNull("{}/{}/{} missing", "a", "b", "c");         // returns "test"
         * Nullable.of((String) null).orElseThrowIfNull("{}/{}/{} missing", "a", "b", "c");  // throws NoSuchElementException("a/b/c missing")
         * }</pre>
         *
         * @param errorMessage the error message template to use if this {@code Nullable} is empty or contains {@code null}
         * @param param1 the first parameter to format into the error message
         * @param param2 the second parameter to format into the error message
         * @param param3 the third parameter to format into the error message
         * @return the present {@code non-null} value
         * @throws NoSuchElementException if this is empty or contains {@code null}
         */
        @Beta
        public T orElseThrowIfNull(final String errorMessage, final Object param1, final Object param2, final Object param3) throws NoSuchElementException {
            if (isNotNull()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, param1, param2, param3));
            }
        }

        /**
         * Returns the value if a {@code non-null} value is present, otherwise throws a {@code NoSuchElementException} with the specified error message
         * formatted with the given parameters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseThrowIfNull("Missing {}/{}/{}/{}", "a", "b", "c", "d");         // returns "test"
         * Nullable.of((String) null).orElseThrowIfNull("Missing {}/{}/{}/{}", "a", "b", "c", "d");  // throws NoSuchElementException("Missing a/b/c/d")
         * }</pre>
         *
         * @param errorMessage the error message template to use if this {@code Nullable} is empty or contains {@code null}
         * @param params the parameters to format into the error message
         * @return the present {@code non-null} value
         * @throws NoSuchElementException if this is empty or contains {@code null}
         */
        @Beta
        public final T orElseThrowIfNull(final String errorMessage, final Object... params) throws NoSuchElementException {
            if (isNotNull()) {
                return value;
            } else {
                throw new NoSuchElementException(N.format(errorMessage, params));
            }
        }

        /**
         * Returns the value if a {@code non-null} value is present, otherwise throws an exception produced by the exception supplying function.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").orElseThrowIfNull(() -> new IllegalStateException("No value"));         // returns "test"
         * Nullable.of((String) null).orElseThrowIfNull(() -> new IllegalStateException("No value"));  // throws IllegalStateException("No value")
         * }</pre>
         *
         * @param <E> the type of exception to be thrown
         * @param exceptionSupplier the supplying function that produces an exception to be thrown
         * @return the present {@code non-null} value
         * @throws IllegalArgumentException if {@code exceptionSupplier} is {@code null}.
         * @throws NullPointerException if this is empty or contains {@code null} and {@code exceptionSupplier} returns {@code null}
         * @throws E if this is empty or contains {@code null}; the non-null throwable produced by {@code exceptionSupplier} is thrown
         */
        public <E extends Throwable> T orElseThrowIfNull(final Supplier<? extends E> exceptionSupplier)
                throws IllegalArgumentException, NullPointerException, E {
            N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

            if (isNotNull()) {
                return value;
            } else {
                throw exceptionSupplier.get();
            }
        }

        /**
         * Returns a {@code Stream} containing the value of this {@code Nullable} if a value is present,
         * otherwise returns an empty {@code Stream}.
         * <p>
         * This method creates a stream with zero or one element depending on whether a value is present.
         * If the {@code Nullable} is empty (not present), an empty stream is returned.
         * If the {@code Nullable} contains a value (including {@code null}), a stream containing that single value is returned.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").stream().count();         // returns 1
         * Nullable.of((String) null).stream().count();  // returns 1 (a present null is streamed)
         * Nullable.empty().stream().count();            // returns 0
         * }</pre>
         *
         * @return a {@code Stream} containing the value if present, otherwise an empty {@code Stream}
         */
        public Stream<T> stream() {
            if (isPresent()) {
                return Stream.of(value);
            } else {
                return Stream.empty();
            }
        }

        /**
         * Returns a {@code Stream} containing the value of this {@code Nullable} if the value is not {@code null},
         * otherwise returns an empty {@code Stream}.
         * <p>
         * This method differs from {@link #stream()} in that it returns an empty stream both when the {@code Nullable}
         * is empty and when it contains a {@code null} value. A stream with the value is only returned when
         * the {@code Nullable} contains a {@code non-null} value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").streamIfNotNull().count();         // returns 1
         * Nullable.of((String) null).streamIfNotNull().count();  // returns 0 (a present null is skipped)
         * Nullable.empty().streamIfNotNull().count();            // returns 0
         * }</pre>
         *
         * @return a {@code Stream} containing the value if not {@code null}, otherwise an empty {@code Stream}
         */
        public Stream<T> streamIfNotNull() {
            if (isNotNull()) {
                return Stream.of(value);
            } else {
                return Stream.empty();
            }
        }

        /**
         * Returns a {@code List} containing the value of this {@code Nullable} if a value is present,
         * otherwise returns an empty {@code List}.
         * <p>
         * If the {@code Nullable} contains a value (including {@code null}), returns a list containing that single value.
         * If the {@code Nullable} is empty (not present), returns an empty {@code ArrayList}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").toList();         // returns [test]
         * Nullable.of((String) null).toList();  // returns [null] (a present null is included)
         * Nullable.empty().toList();            // returns []
         * }</pre>
         *
         * @return a {@code List} containing the value if present, otherwise an empty {@code List}
         */
        public List<T> toList() {
            if (isPresent()) {
                final List<T> list = new ArrayList<>(1);
                list.add(value);
                return list;
            } else {
                return new ArrayList<>();
            }
        }

        /**
         * Returns a {@code List} containing the value of this {@code Nullable} if the value is not {@code null},
         * otherwise returns an empty {@code List}.
         * <p>
         * This method differs from {@link #toList()} in that it returns an empty list both when the {@code Nullable}
         * is empty and when it contains a {@code null} value. A list with the value is only returned when
         * the {@code Nullable} contains a {@code non-null} value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").toListIfNotNull();         // returns [test]
         * Nullable.of((String) null).toListIfNotNull();  // returns [] (a present null is skipped)
         * Nullable.empty().toListIfNotNull();            // returns []
         * }</pre>
         *
         * @return a {@code List} containing the value if not {@code null}, otherwise an empty {@code List}
         */
        public List<T> toListIfNotNull() {
            if (isNotNull()) {
                final List<T> list = new ArrayList<>(1);
                list.add(value);
                return list;
            } else {
                return new ArrayList<>();
            }
        }

        /**
         * Returns a {@code Set} containing the value of this {@code Nullable} if a value is present,
         * otherwise returns an empty {@code Set}.
         * <p>
         * If the {@code Nullable} contains a value (including {@code null}), returns a set containing that single value.
         * If the {@code Nullable} is empty (not present), returns an empty {@code HashSet}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").toSet();         // returns [test]
         * Nullable.of((String) null).toSet();  // returns [null] (a present null is included)
         * Nullable.empty().toSet();            // returns []
         * }</pre>
         *
         * @return a {@code Set} containing the value if present, otherwise an empty {@code Set}
         */
        public Set<T> toSet() {
            if (isPresent()) {
                final Set<T> set = N.newHashSet(1);
                set.add(value);
                return set;
            } else {
                return N.newHashSet();
            }
        }

        /**
         * Returns a {@code Set} containing the value of this {@code Nullable} if the value is not {@code null},
         * otherwise returns an empty {@code Set}.
         * <p>
         * This method differs from {@link #toSet()} in that it returns an empty set both when the {@code Nullable}
         * is empty and when it contains a {@code null} value. A set with the value is only returned when
         * the {@code Nullable} contains a {@code non-null} value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").toSetIfNotNull();         // returns [test]
         * Nullable.of((String) null).toSetIfNotNull();  // returns [] (a present null is skipped)
         * Nullable.empty().toSetIfNotNull();            // returns []
         * }</pre>
         *
         * @return a {@code Set} containing the value if not {@code null}, otherwise an empty {@code Set}
         */
        public Set<T> toSetIfNotNull() {
            if (isNotNull()) {
                final Set<T> set = N.newHashSet(1);
                set.add(value);
                return set;
            } else {
                return N.newHashSet();
            }
        }

        /**
         * Returns an {@code ImmutableList} containing the value of this {@code Nullable} if a value is present,
         * otherwise returns an empty {@code ImmutableList}.
         * <p>
         * If the {@code Nullable} contains a value (including {@code null}), returns an immutable list containing that single value.
         * If the {@code Nullable} is empty (not present), returns an empty {@code ImmutableList}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").toImmutableList();         // returns [test]
         * Nullable.of((String) null).toImmutableList();  // returns [null] (a present null is included)
         * Nullable.empty().toImmutableList();            // returns []
         * }</pre>
         *
         * @return an {@code ImmutableList} containing the value if present, otherwise an empty {@code ImmutableList}
         */
        public ImmutableList<T> toImmutableList() {
            if (isPresent()) {
                return ImmutableList.of(value);
            } else {
                return ImmutableList.empty();
            }
        }

        /**
         * Returns an {@code ImmutableList} containing the value of this {@code Nullable} if the value is not {@code null},
         * otherwise returns an empty {@code ImmutableList}.
         * <p>
         * This method differs from {@link #toImmutableList()} in that it returns an empty immutable list both when
         * the {@code Nullable} is empty and when it contains a {@code null} value. An immutable list with the value
         * is only returned when the {@code Nullable} contains a {@code non-null} value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").toImmutableListIfNotNull();         // returns [test]
         * Nullable.of((String) null).toImmutableListIfNotNull();  // returns [] (a present null is skipped)
         * Nullable.empty().toImmutableListIfNotNull();            // returns []
         * }</pre>
         *
         * @return an {@code ImmutableList} containing the value if not {@code null}, otherwise an empty {@code ImmutableList}
         */
        public ImmutableList<T> toImmutableListIfNotNull() {
            if (isNotNull()) {
                return ImmutableList.of(value);
            } else {
                return ImmutableList.empty();
            }
        }

        /**
         * Returns an {@code ImmutableSet} containing the value of this {@code Nullable} if a value is present,
         * otherwise returns an empty {@code ImmutableSet}.
         * <p>
         * If the {@code Nullable} contains a value (including {@code null}), returns an immutable set containing that single value.
         * If the {@code Nullable} is empty (not present), returns an empty {@code ImmutableSet}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").toImmutableSet();         // returns [test]
         * Nullable.of((String) null).toImmutableSet();  // returns [null] (a present null is included)
         * Nullable.empty().toImmutableSet();            // returns []
         * }</pre>
         *
         * @return an {@code ImmutableSet} containing the value if present, otherwise an empty {@code ImmutableSet}
         */
        public ImmutableSet<T> toImmutableSet() {
            if (isPresent()) {
                return ImmutableSet.of(value);
            } else {
                return ImmutableSet.empty();
            }
        }

        /**
         * Returns an {@code ImmutableSet} containing the value of this {@code Nullable} if the value is not {@code null},
         * otherwise returns an empty {@code ImmutableSet}.
         * <p>
         * This method differs from {@link #toImmutableSet()} in that it returns an empty immutable set both when
         * the {@code Nullable} is empty and when it contains a {@code null} value. An immutable set with the value
         * is only returned when the {@code Nullable} contains a {@code non-null} value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").toImmutableSetIfNotNull();         // returns [test]
         * Nullable.of((String) null).toImmutableSetIfNotNull();  // returns [] (a present null is skipped)
         * Nullable.empty().toImmutableSetIfNotNull();            // returns []
         * }</pre>
         *
         * @return an {@code ImmutableSet} containing the value if not {@code null}, otherwise an empty {@code ImmutableSet}
         */
        public ImmutableSet<T> toImmutableSetIfNotNull() {
            if (isNotNull()) {
                return ImmutableSet.of(value);
            } else {
                return ImmutableSet.empty();
            }
        }

        /**
         * Converts this {@code Nullable} to an {@code Optional}.
         * <p>
         * If this {@code Nullable} contains a {@code non-null} value, returns an {@code Optional} containing that value.
         * If this {@code Nullable} is empty or contains a {@code null} value, returns an empty {@code Optional}.
         * <p>
         * Note that this conversion loses the distinction between an empty {@code Nullable} and a {@code Nullable}
         * containing {@code null}, as both are mapped to an empty {@code Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").toOptional().get();               // returns "test"
         * Nullable.of((String) null).toOptional().isPresent();  // returns false (null maps to empty)
         * Nullable.empty().toOptional().isPresent();            // returns false
         * }</pre>
         *
         * @return an {@code Optional} containing the value if present and not {@code null}, otherwise an empty {@code Optional}
         */
        public Optional<T> toOptional() {
            if (value == null) {
                return Optional.empty();
            } else {
                return Optional.of(value);
            }
        }

        /**
         * Converts this {@code Nullable} to a {@code java.util.Optional}.
         * <p>
         * If this {@code Nullable} contains a {@code non-null} value, returns a {@code java.util.Optional} containing that value.
         * If this {@code Nullable} is empty or contains a {@code null} value, returns an empty {@code java.util.Optional}.
         * <p>
         * Note that this conversion loses the distinction between an empty {@code Nullable} and a {@code Nullable}
         * containing {@code null}, as both are mapped to an empty {@code java.util.Optional}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").toJdkOptional().get();               // returns "test"
         * Nullable.of((String) null).toJdkOptional().isPresent();  // returns false (null maps to empty)
         * Nullable.empty().toJdkOptional().isPresent();            // returns false
         * }</pre>
         *
         * @return a {@code java.util.Optional} containing the value if present and not {@code null}, otherwise an empty {@code java.util.Optional}
         */
        public java.util.Optional<T> toJdkOptional() {
            if (value == null) {
                return java.util.Optional.empty();
            } else {
                return java.util.Optional.of(value);
            }
        }

        /**
         * Indicates whether some other object is "equal to" this {@code Nullable}.
         * <p>
         * Two {@code Nullable} instances are considered equal if:</p>
         * <ul>
         * <li>Both are empty (not present), or</li>
         * <li>Both are present and their values are "equal to" each other via {@code N.equals()} (array values use identity semantics)</li>
         * </ul>
         * <p>
         * Note that a {@code Nullable} containing {@code null} is not equal to an empty {@code Nullable},
         * as they represent different states.
         * <p>
         * An {@link Optional} is never equal to a {@code Nullable}, even when both hold the same value;
         * the two are unrelated types. Use {@link #toOptional()} to compare across them.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").equals(Nullable.of("test"));   // returns true
         * Nullable.of("test").equals(Nullable.of("hello"));  // returns false
         * Nullable.of("test").equals(Nullable.empty());      // returns false
         * Nullable.empty().equals(Nullable.empty());         // returns true
         * }</pre>
         *
         * @param obj the object to be tested for equality
         * @return {@code true} if the other object is a {@code Nullable} and both instances have the same presence state
         *         and equal values; {@code false} otherwise
         */
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof Nullable<?> other) {
                return isPresent == other.isPresent && N.equals(value, other.value);
            }

            return false;
        }

        /**
         * Returns the hash code of this {@code Nullable}.
         * <p>
         * The hash code is computed based on both the presence state and the value.
         * If the {@code Nullable} is empty, the hash code is based only on the presence state.
         * If the {@code Nullable} contains a value (including {@code null}), the hash code combines
         * the presence state and the value's hash code.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").hashCode();  // returns hash code based on presence and value
         * Nullable.empty().hashCode();     // returns 0
         * }</pre>
         *
         * @return the hash code value for this {@code Nullable}
         */
        @Override
        public int hashCode() {
            return isPresent ? 1 + N.hashCode(value) * 31 : 0;
        }

        /**
         * Returns a string representation of this {@code Nullable}.
         * <p>
         * The string representation varies based on the state:</p>
         * <ul>
         * <li>If empty (not present): returns "Nullable.empty"</li>
         * <li>If present with {@code null} value: returns "Nullable[null]"</li>
         * <li>If present with {@code non-null} value: returns "Nullable[value]" where value is the string representation of the contained value</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Nullable.of("test").toString();  // returns e.g. "Nullable[test]"
         * Nullable.empty().toString();     // returns e.g. "Nullable.empty"
         * }</pre>
         *
         * @return a string representation of this {@code Nullable}
         */
        @Override
        public String toString() {
            if (value == null) {
                return isPresent ? "Nullable[null]" : "Nullable.empty";
            } else {
                return "Nullable[" + N.toString(value) + "]";
            }
        }
    }
}
