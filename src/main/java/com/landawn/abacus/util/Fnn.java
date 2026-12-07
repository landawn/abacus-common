/*
 * Copyright (c) 2025, Haiyang Li.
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

import java.io.IOException;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.Stateful;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.Tuple.Tuple1;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.function.BiConsumer;
import com.landawn.abacus.util.function.BiFunction;
import com.landawn.abacus.util.function.BiPredicate;
import com.landawn.abacus.util.function.BinaryOperator;
import com.landawn.abacus.util.function.Callable;
import com.landawn.abacus.util.function.Consumer;
import com.landawn.abacus.util.function.Function;
import com.landawn.abacus.util.function.Predicate;
import com.landawn.abacus.util.function.Runnable;
import com.landawn.abacus.util.function.TriConsumer;
import com.landawn.abacus.util.function.TriFunction;
import com.landawn.abacus.util.function.TriPredicate;
import com.landawn.abacus.util.stream.Stream;

/**
 * A comprehensive utility class providing static factory methods for creating and manipulating
 * {@link Throwables} functional interfaces that can throw checked exceptions. This final class
 * serves as the primary toolkit for exception-throwing functional programming constructs, offering
 * utilities for memoization, conversion, synchronization, rate limiting, and common
 * functional operations with robust error handling capabilities.
 *
 * <p>Fnn extends the functionality of standard Java functional interfaces by providing versions
 * that can throw checked exceptions, along with sophisticated utilities to convert between standard
 * and throwable variants. The class bridges the gap between traditional exception handling and
 * modern functional programming paradigms, enabling elegant composition of exception-prone operations
 * within functional pipelines and stream processing.</p>
 *
 * <p><b>Key Features:</b></p>
 * <ul>
 *   <li><b>Exception-Safe Functional Interfaces:</b> Complete set of throwable versions of standard functional interfaces</li>
 *   <li><b>Memoization Support:</b> Result caching, supplier expiration, and thread-safe access</li>
 *   <li><b>Conversion Utilities:</b> Seamless conversion between standard Java and Throwables interfaces</li>
 *   <li><b>Synchronization Wrappers:</b> Serialized predicate, consumer, and function adapters</li>
 *   <li><b>Rate Limiting:</b> Built-in rate limiting for consumer operations</li>
 *   <li><b>Null Safety:</b> Comprehensive {@code null} checking predicates and functions</li>
 *   <li><b>Map Entry Operations:</b> Specialized functions for key-value pair manipulation</li>
 *   <li><b>Tuple Creation:</b> Factory methods for creating pairs and tuples from function results</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b></p>
 * <ul>
 *   <li><b>Exception Handling:</b> Wrapping checked exceptions in functional programming contexts</li>
 *   <li><b>Stream Processing:</b> Using exception-throwing functions in stream operations</li>
 *   <li><b>Resource Management:</b> Consumers for closing resources with propagated or suppressed failures</li>
 *   <li><b>API Integration:</b> Calling external APIs that throw checked exceptions from functional pipelines</li>
 *   <li><b>Data Validation:</b> Complex validation logic with exception reporting</li>
 *   <li><b>Performance Optimization:</b> Memoized expensive operations with configurable caching strategies</li>
 *   <li><b>Concurrent Programming:</b> Thread-safe functional operations with synchronization</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Memoized supplier with expiration for expensive operations
 * Throwables.Supplier<Config, IOException> configSupplier =
 *     Fnn.memoizeWithExpiration(() -> loadConfig(), 5, TimeUnit.MINUTES);
 *
 * // Synchronized function for thread-safe operations
 * Object mutex = new Object();
 * Throwables.Function<String, String, IOException> safeProcessor =
 *     Fnn.sf(mutex, data -> processFile(data));
 *
 * // Convert consumer to function for pipeline compatibility
 * Throwables.Function<String, Void, Exception> logFunction =
 *     Fnn.c2f(message -> logger.info(message));
 *
 * // Exception-safe predicates for filtering
 * Seq<String, Exception> validData = dataSeq
 *     .filter(Fnn.notNull())
 *     .filter(Fnn.p(data -> validateData(data)));
 *
 * // Rate-limited operations
 * Throwables.Consumer<ApiRequest, IOException> rateLimitedApi =
 *     Fnn.rateLimiter(10.0);   // limits to 10 requests per second
 *
 * // Map entry manipulation (Seq accepts Throwables functional interfaces; java.util streams do not)
 * Seq<Map.Entry<String, Integer>, Exception> entrySeq = Seq.of(N.asMap("a", 1, "b", 2));
 * Map<String, Integer> scores = entrySeq.toMap(Fnn.key(), Fnn.value());
 * }</pre>
 *
 * <p><b>Naming Convention:</b>
 * {@code Fnn} is {@link Fn} for {@link Throwables} interfaces: most factories here mirror the {@code Fn} factory of
 * the same name, but produce (and accept) the exception-declaring {@code Throwables.*} variant instead of the
 * unchecked {@code com.landawn.abacus.util.function.*} one. Use {@code Fn} with
 * {@link com.landawn.abacus.util.stream.Stream} and {@code Fnn} with {@link Seq}.</p>
 *
 * <p>The double-letter adapters {@code pp()}, {@code cc()}, {@code ff()} and {@code rr()} (including
 * {@code cc(Callable)}) are the exception: they go the <i>opposite</i> way. {@code Fn.pp}/{@code cc}/{@code ff}/{@code rr}
 * accept a {@code Throwables.*} delegate and return an unchecked abacus interface that converts checked exceptions;
 * {@code Fnn.pp}/{@code cc}/{@code ff}/{@code rr} accept an unchecked abacus (or, for partial application, JDK)
 * interface and return it as - or wrap it in - a {@code Throwables.*} interface, with no exception conversion.
 * So a lambda that throws a checked exception can be passed to {@code Fn.pp(..)} but not to {@code Fnn.pp(..)}; use
 * {@link #p(Throwables.Predicate)}, {@link #c(Throwables.Consumer)}, {@link #f(Throwables.Function)} or
 * {@link #r(Throwables.Runnable)} for that. {@code r2jr()}, {@code c2jc()} and {@code throwIOException()} have no
 * {@code Fn} counterpart.</p>
 *
 * <p><b>Method Categories:</b></p>
 * <ul>
 *   <li><b>Memoization:</b> {@code memoize(Supplier)}, {@code memoize(Function)}, {@code memoizeWithExpiration()}</li>
 *   <li><b>Standard Functional:</b> {@code identity()}, {@code alwaysTrue()}, {@code alwaysFalse()}</li>
 *   <li><b>Identity Casts:</b> {@code p()}, {@code c()}, {@code f()}, {@code s()}, {@code o()} return the given Predicate/Consumer/Function/Supplier/Operator unchanged (the {@code c()} and {@code cc()} families also have a Callable sense)</li>
 *   <li><b>Interface Conversion:</b> {@code pp()}, {@code cc()}, {@code ff()} for Predicate/Consumer/Function</li>
 *   <li><b>Synchronization:</b> {@code sp()}, {@code sc()}, {@code sf()} for synchronized variants</li>
 *   <li><b>Type Conversion:</b> {@code c2f()}, {@code f2c()}, {@code r2c()}, {@code c2r()}</li>
 *   <li><b>Java Interop:</b> {@code jr2r()}, {@code r2jr()}, {@code jc2c()}, {@code c2jc()}</li>
 *   <li><b>Null Safety:</b> {@code isNull()}, {@code notNull()}, {@code isEmpty()}, {@code isBlank()}, {@code notEmpty()}, {@code notBlank()}</li>
 *   <li><b>Map Operations:</b> {@code key()}, {@code value()}, {@code invert()}</li>
 *   <li><b>Utility Functions:</b> {@code pair()}, {@code triple()}, {@code tuple1()}, {@code tuple2()}, {@code tuple3()}</li>
 * </ul>
 *
 * <p id="conversion-method-naming"><b>Conversion Method Naming:</b></p>
 * <p>The type-conversion shorthands use a compact {@code <source>2<target>} notation operating on
 * {@link Throwables} interfaces. The letters are not globally unique — {@code c} means
 * {@link Throwables.Consumer} in {@code c2f}/{@code f2c} but {@link Throwables.Callable} in
 * {@code c2r}/{@code r2c} — and a leading {@code j} marks the JDK (Java standard library) variant of
 * the source or target type. The following table maps each shorthand to its full descriptive name:</p>
 * <table border="1">
 *   <caption>Conversion method shorthand mapping</caption>
 *   <tr>
 *     <th>Shorthand</th>
 *     <th>Conversion</th>
 *     <th>Full name</th>
 *   </tr>
 *   <tr>
 *     <td>{@code c2f}</td>
 *     <td>{@link Throwables.Consumer} to {@link Throwables.Function}</td>
 *     <td>{@code consumerToFunction}</td>
 *   </tr>
 *   <tr>
 *     <td>{@code f2c}</td>
 *     <td>{@link Throwables.Function} to {@link Throwables.Consumer}</td>
 *     <td>{@code functionToConsumer}</td>
 *   </tr>
 *   <tr>
 *     <td>{@code r2c}</td>
 *     <td>{@link Throwables.Runnable} to {@link Throwables.Callable}</td>
 *     <td>{@code runnableToCallable}</td>
 *   </tr>
 *   <tr>
 *     <td>{@code c2r}</td>
 *     <td>{@link Throwables.Callable} to {@link Throwables.Runnable}</td>
 *     <td>{@code callableToRunnable}</td>
 *   </tr>
 *   <tr>
 *     <td>{@code jr2r}</td>
 *     <td>{@link java.lang.Runnable} to {@link Throwables.Runnable}</td>
 *     <td>{@code jdkRunnableToThrowableRunnable}</td>
 *   </tr>
 *   <tr>
 *     <td>{@code r2jr}</td>
 *     <td>{@link Throwables.Runnable} to {@link java.lang.Runnable}</td>
 *     <td>{@code throwableRunnableToJdkRunnable}</td>
 *   </tr>
 *   <tr>
 *     <td>{@code jc2c}</td>
 *     <td>{@link java.util.concurrent.Callable} to {@link Throwables.Callable}</td>
 *     <td>{@code jdkCallableToThrowableCallable}</td>
 *   </tr>
 *   <tr>
 *     <td>{@code c2jc}</td>
 *     <td>{@link Throwables.Callable} to {@link java.util.concurrent.Callable}</td>
 *     <td>{@code throwableCallableToJdkCallable}</td>
 *   </tr>
 * </table>
 *
 * <p><b>Memoization Features:</b></p>
 * <ul>
 *   <li><b>Simple Memoization:</b> Cache single result with lazy initialization</li>
 *   <li><b>Expiration Support:</b> Time-based cache invalidation with configurable duration</li>
 *   <li><b>Key-Based Caching:</b> Function result caching based on input parameters</li>
 *   <li><b>Thread Safety:</b> Concurrent access protection for memoized operations</li>
 * </ul>
 *
 * <p><b>Exception Handling Strategy:</b></p>
 * <ul>
 *   <li><b>Checked Exception Propagation:</b> All Throwables interfaces can throw checked exceptions</li>
 *   <li><b>Type Safety:</b> Generic exception types provide compile-time safety</li>
 *   <li><b>Interface Adaptation:</b> Utilities convert between standard and throwable interfaces</li>
 *   <li><b>Error Context:</b> Preserve original exception information through functional chains</li>
 * </ul>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li>Memoization: O(1) lookup after initial computation, configurable cache overhead</li>
 *   <li>Synchronization: Minimal overhead using efficient locking strategies</li>
 *   <li>Conversion operations: O(1) wrapper creation with a small delegation cost when a wrapper is required</li>
 *   <li>Rate limiting: O(1) permit acquisition, excluding any blocking wait</li>
 * </ul>
 *
 * <p><b>Thread Safety:</b></p>
 * <ul>
 *   <li>Static methods have no shared mutable state</li>
 *   <li>Adapters that invoke a caller-supplied delegate inherit that delegate's thread-safety</li>
 *   <li>Memoized functions use concurrent data structures for safe caching</li>
 *   <li>Synchronized wrappers provide explicit thread-safety for functional operations</li>
 *   <li>{@link Stateful} indicates retained state; consult each method for its concurrency policy</li>
 * </ul>
 *
 * <p><b>Integration with Standard APIs:</b></p>
 * <ul>
 *   <li><b>Seq API:</b> Throwables functional interfaces work directly with {@link Seq}; JDK streams require adaptation</li>
 *   <li><b>Collections:</b> Safe operations on collections with exception-throwing predicates</li>
 *   <li><b>Standard Functions:</b> Adapters convert between JDK and throwable functional interfaces</li>
 * </ul>
 *
 * <p><b>Rate Limiting Implementation:</b></p>
 * <ul>
 *   <li><b>Default Policy:</b> {@link #rateLimiter(double)} uses the smooth-bursty policy created by {@link RateLimiter#create(double)}</li>
 *   <li><b>Permit Use:</b> Each invocation acquires one permit and ignores the accepted value</li>
 *   <li><b>Backpressure:</b> {@link RateLimiter#acquire()} blocks until a permit is available</li>
 *   <li><b>Thread Safety:</b> Concurrent rate limiting across multiple threads</li>
 * </ul>
 *
 * <p><b>Null Safety Utilities:</b></p>
 * <ul>
 *   <li><b>Comprehensive Checking:</b> Null, empty, and blank string detection</li>
 *   <li><b>Collection Support:</b> Empty collection and array checking</li>
 *   <li><b>Type Safety:</b> Generic {@code null} checking with type preservation</li>
 *   <li><b>Predicate Chaining:</b> Composable null-safe predicates for complex conditions</li>
 * </ul>
 *
 * <p><b>Map Entry Operations:</b></p>
 * <ul>
 *   <li><b>Key/Value Extraction:</b> Direct extraction of map entry components</li>
 *   <li><b>Entry Transformation:</b> Convert between different map entry types</li>
 *   <li><b>Inverse Operations:</b> Swap keys and values in map entries</li>
 *   <li><b>Null Handling:</b> Entry keys and values may be {@code null}; the entry object itself must be non-null unless a method says otherwise</li>
 * </ul>
 *
 * <p><b>Functional Interface Conversions:</b>
 * The class provides comprehensive conversion utilities:</p>
 * <ul>
 *   <li><b>Consumer ↔ Function:</b> Convert consumers to functions returning {@code null} or specific values</li>
 *   <li><b>Runnable ↔ Callable:</b> Convert between runnable and callable interfaces</li>
 *   <li><b>Standard ↔ Throwables:</b> Adapt between standard Java and throwable interfaces</li>
 *   <li><b>Arity Conversion:</b> Convert between different parameter counts (unary, binary, ternary)</li>
 * </ul>
 *
 * <p><b>Error Handling:</b></p>
 * <ul>
 *   <li>Required parameters are validated as documented by each factory method</li>
 *   <li>Preserves original exception types and stack traces through functional chains</li>
 *   <li>Provides clear error messages for invalid usage patterns</li>
 *   <li>Handles edge cases gracefully with documented behavior</li>
 * </ul>
 *
 * <p><b>Best Practices:</b></p>
 * <ul>
 *   <li>Use appropriate memoization strategies based on access patterns and memory constraints</li>
 *   <li>Prefer specific exception types over generic Exception for better error handling</li>
 *   <li>Use synchronization wrappers only when necessary to avoid unnecessary overhead</li>
 *   <li>Cache frequently used functional interfaces to reduce object allocation</li>
 *   <li>Choose appropriate rate limiting strategies based on throughput requirements</li>
 * </ul>
 *
 * <p><b>Memory Management:</b></p>
 * <ul>
 *   <li>Memoized functions hold strong references to every cached result; none of them supports weak or soft values,
 *       so use an external cache with weak/soft values when large results must remain collectable</li>
 *   <li>Rate limiters maintain shared timing state and must be reused when invocations should share one rate</li>
 *   <li>Synchronized wrappers add minimal overhead but may prevent some JVM optimizations</li>
 *   <li>Function memoization is unbounded; use a bounded external cache when the key space is unbounded</li>
 * </ul>
 *
 * <p><b>The exception-type parameter {@code E} has two different bounds.</b>
 * The factories that <i>adapt a lambda you supply</i> - {@code f}, {@code p}, {@code c}, {@code s},
 * {@code testByKey}, the {@code memoize*} wrappers, the synchronized wrappers {@code sp}/{@code sc}/{@code sf}, and so on - are declared
 * {@code <E extends Throwable>}. Most <i>constant</i> factories are declared {@code <E extends Exception>}:
 * {@code identity()}, {@code alwaysTrue()}/{@code alwaysFalse()}, {@code isNull()}/{@code notNull()},
 * {@code isEmpty*()}/{@code notEmpty*()}, {@code isBlank()}/{@code notBlank()}, {@code toStr()},
 * {@code key()}/{@code value()}/{@code entry()}/{@code pair()}/{@code triple()}/{@code tuple1()}..{@code tuple3()},
 * {@code invert()}, {@code doNothing()}, {@code emptyAction()}, {@code println(..)}, {@code sleep(..)},
 * {@code sleepUninterruptibly(..)}, {@code rateLimiter(..)}, {@code throwException(Supplier)},
 * {@code closeQuietly()} and the three {@code *Merger()} factories.</p>
 *
 * <p>The exceptions are {@code atMost(int)} and eight constant binary operators that are declared {@code <E extends Throwable>}:
 * {@code selectFirst()}, {@code selectSecond()}, {@code min()}, {@code max()}, {@code minByKey()},
 * {@code minByValue()}, {@code maxByKey()} and {@code maxByValue()}. Note that {@code selectFirst()} behaves like
 * {@code ignoringMerger()} and {@code selectSecond()} like {@code replacingMerger()}, but only the {@code select*}
 * spelling can be used where a {@code Throwable}-bounded operator is expected.</p>
 *
 * <p>Passing one of the {@code Exception}-bounded factories where a {@code Throwable}-bounded function is
 * expected does <b>not</b> compile - {@code javac} reports
 * {@code inference variable E has incompatible bounds}. Write the lambda directly, or route it through one
 * of the {@code Throwable}-bounded adapters:</p>
 * <pre>{@code
 * Throwables.Iterator<String, Throwable> it = Throwables.Iterator.of(N.asList("a", "b"));
 * it.map(v -> v);         // ok - a lambda infers E from the target
 * it.map(Fnn.f(v -> v));  // ok - f(..) is <E extends Throwable>
 *
 * Throwables.Iterator<String, Exception> checked = Throwables.Iterator.of(N.asList("a", "b"));
 * checked.map(Fnn.<String, Exception> identity());   // ok - the pipeline's own bound is Exception
 * }</pre>
 *
 * <p>A second group fixes the exception type outright rather than bounding a type parameter:
 * {@link #close()}, {@link #jc2c(java.util.concurrent.Callable)} and {@link #throwException(String)} are
 * {@code Exception}, {@link #throwIOException(String)} is {@code IOException}, and
 * {@link #throwRuntimeException(String)} is {@code RuntimeException}. These are likewise unusable in a
 * {@code Throwable}-bounded pipeline, but because there is no inference variable to bound, {@code javac}
 * reports a plain {@code incompatible types: ... conforms to ...} mismatch instead of the message above.</p>
 *
 * <p>The narrower bound is deliberate and is <b>not</b> widened to {@code Throwable}. Wherever such a call
 * has no target type - a factory used as the receiver of a chained call, as in
 * {@code Fnn.doNothing().accept(x)} - {@code E} is inferred from the bound alone, so widening it makes that
 * expression throw {@code Throwable} and every existing caller that declares {@code throws Exception} stops
 * compiling. {@link Throwables.Iterator} records the same divergence for the same reason.</p>
 *
 * <p><b>Comparison with Related Classes:</b></p>
 * <ul>
 *   <li><b>vs {@link Fn}:</b> Fnn handles checked exceptions while Fn works with standard interfaces</li>
 *   <li><b>vs {@link Throwables}:</b> Fnn provides factory methods while Throwables defines interface types</li>
 *   <li><b>vs Standard Functional:</b> Enhanced with exception handling, memoization, and synchronization</li>
 * </ul>
 *
 * <p><b>Related classes in this package</b> - non-throwing sibling factories of {@link Fn}
 * (not nested in {@code Fnn}): {@link Predicates}, {@link BiPredicates}, {@link TriPredicates},
 * {@link Consumers}, {@link BiConsumers}, {@link Functions}, {@link BiFunctions},
 * {@link UnaryOperators}, {@link BinaryOperators}, {@link Suppliers}, {@link LongSuppliers},
 * {@link IntFunctions}. {@link TriConsumers} and {@link TriFunctions} are siblings too, but are
 * currently empty placeholders.</p>
 *
 * @see Throwables
 * @see Fn
 * @see Consumers
 * @see BiConsumers
 * @see TriConsumers
 * @see Functions
 * @see BiFunctions
 * @see TriFunctions
 * @see Predicates
 * @see BiPredicates
 * @see TriPredicates
 * @see UnaryOperators
 * @see BinaryOperators
 * @see Suppliers
 * @see IntFunctions
 * @see LongSuppliers
 * @see java.util.function
 * @see java.util.concurrent
 * @see Stream
 * @see java.util.Optional
 */
public final class Fnn {

    private Fnn() {
        // Utility class; do not instantiate.
    }

    /**
     * Returns a memoized Supplier that caches the first successful result, including {@code null},
     * and returns that result on subsequent calls without re-executing the underlying supplier logic.
     * This is particularly useful for expensive initialization operations that should only execute once.
     *
     * <p>The returned supplier is <b>thread-safe</b> and guarantees that the underlying supplier is called
     * at most once successfully, even when accessed concurrently from multiple threads. If the supplier
     * throws, the failure is not cached and a later call retries initialization. Re-entering {@code get()}
     * from within the delegate throws {@link IllegalStateException}; that failure is not cached and a later
     * call may retry once the recursive attempt has unwound. The implementation uses double-checked locking
     * to ensure thread safety with minimal synchronization overhead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Read and cache immutable configuration text on first use
     * Throwables.Supplier<String, IOException> schemaSupplier = Fnn.memoize(
     *     () -> java.nio.file.Files.readString(java.nio.file.Path.of("schema.sql")));
     * String schema1 = schemaSupplier.get();  // reads the file
     * String schema2 = schemaSupplier.get();  // returns the same cached text
     * }</pre>
     *
     * @param <T> the type of results supplied by this supplier
     * @param <E> the type of exception that may be thrown by the supplier
     * @param supplier the supplier whose result should be memoized
     * @return a memoized version of the supplier that caches the result after the first successful call
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @see #memoizeWithExpiration(Throwables.Supplier, long, TimeUnit)
     * @see N#lazyInitChecked(Throwables.Supplier)
     */
    @SuppressWarnings("unchecked")
    public static <T, E extends Throwable> Throwables.Supplier<T, E> memoize(final Throwables.Supplier<? extends T, E> supplier)
            throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        return Throwables.LazyInitializer.of((Throwables.Supplier<T, E>) supplier);
    }

    /**
     * Returns a memoized Supplier with time-based expiration that caches the supplied value for a specified duration.
     * The returned supplier caches the result from the first successful invocation and returns the cached value on subsequent
     * calls until the specified time has elapsed. After expiration, the next call triggers a fresh computation,
     * which is then cached for another duration period. This is ideal for expensive operations where stale data
     * is acceptable for a limited time window.
     *
     * <p><b>Thread Safety:</b> The returned supplier is <b>thread-safe</b> and uses double-checked locking with
     * volatile variables to ensure correct behavior under concurrent access. Multiple threads may safely call
     * {@code get()} simultaneously. Refreshes are serialized on a private monitor, not on the returned supplier
     * itself. Locking the returned supplier does not acquire the refresh monitor or coordinate with
     * refreshes.</p>
     *
     * <p><b>Exception Handling:</b> If the underlying supplier throws an exception, the value is not cached and
     * subsequent calls will retry the computation. The memoization only occurs upon successful completion,
     * ensuring that transient failures don't permanently cache error states. Re-entering {@code get()} from
     * within the delegate throws {@link IllegalStateException}; that failure is not cached and a later call may
     * retry once the recursive attempt has unwound.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Cache expensive API call results for 5 minutes
     * Throwables.Supplier<ApiResponse, IOException> apiSupplier =
     *     Fnn.memoizeWithExpiration(() -> fetchFromAPI(), 5, TimeUnit.MINUTES);
     *
     * // Refresh configuration periodically
     * Throwables.Supplier<Config, Exception> configSupplier =
     *     Fnn.memoizeWithExpiration(() -> loadConfig(), 1, TimeUnit.HOURS);
     * }</pre>
     *
     * <p><b>Note:</b> This implementation is inspired by Google Guava's memoization utilities
     * (Apache License 2.0) and adapted for exception-throwing suppliers.</p>
     *
     * @param <T> the type of results supplied by this supplier
     * @param <E> the type of exception that may be thrown by the supplier
     * @param supplier the delegate supplier whose results should be memoized
     * @param duration the length of time after a refresh starts before its value expires and must be recomputed;
     *                 must be positive
     * @param unit the time unit for the duration parameter; must not be {@code null}
     * @return a supplier that caches results with time-based expiration
     * @throws IllegalArgumentException if {@code supplier} is {@code null}, {@code duration} is not positive,
     *         or {@code unit} is {@code null}.
     * @see #memoize(Throwables.Supplier)
     * @see #memoize(Throwables.Function)
     * @see TimeUnit
     * @see <a href="http://en.wikipedia.org/wiki/Memoization">Memoization on Wikipedia</a>
     */
    public static <T, E extends Throwable> Throwables.Supplier<T, E> memoizeWithExpiration(final Throwables.Supplier<? extends T, E> supplier,
            final long duration, final TimeUnit unit) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);
        N.checkArgPositive(duration, cs.duration);
        N.checkArgNotNull(unit, cs.unit);

        return new Throwables.Supplier<>() {
            private final Throwables.Supplier<? extends T, E> delegate = supplier;
            private final long durationNanos = unit.toNanos(duration);
            // A private monitor rather than `this`: the returned supplier is handed to the caller, and a caller
            // doing `synchronized (memoizedSupplier) { ... }` does not acquire the monitor used for a
            // refresh. Same reason memoize(Function) uses its own resultMapLock.
            private final Object lock = new Object();
            private volatile T value;
            // The special value 0 means "not yet initialized".
            private volatile long expirationNanos = 0;
            private boolean computing = false;
            private IllegalStateException recursiveFailure = null;

            @Override
            public T get() throws E {
                // Another variant of Double-Checked Locking.
                //
                // We use two volatile reads. We could reduce this to one by
                // putting our fields into a holder class, but (at least on x86)
                // the extra memory consumption and indirection are more
                // expensive than the extra volatile reads.
                long nanos = expirationNanos;
                if (nanos == 0 || System.nanoTime() - nanos >= 0) {
                    synchronized (lock) {
                        if (nanos == expirationNanos) { // recheck for lost race
                            if (computing) {
                                if (recursiveFailure == null) {
                                    recursiveFailure = new IllegalStateException("Recursive computation of memoized value");
                                }

                                throw recursiveFailure;
                            }

                            computing = true;
                            // Capture refresh start after acquiring lock so threads waiting behind a failed refresh get the full TTL.
                            final long refreshStartNanos = System.nanoTime();

                            try {
                                final T t = delegate.get();

                                // A delegate may catch the recursive-access exception. Do not cache
                                // a value from a refresh attempt that already recursed.
                                if (recursiveFailure != null) {
                                    throw recursiveFailure;
                                }

                                value = t;
                                nanos = refreshStartNanos + durationNanos;
                                // In the very unlikely event that nanos is 0, set it to 1;
                                // no one will notice 1 ns of tardiness.
                                expirationNanos = (nanos == 0) ? 1 : nanos;
                                return t;
                            } finally {
                                computing = false;
                                recursiveFailure = null;
                            }
                        }
                    }
                }

                // This is safe because we checked `expirationNanos`.
                return value;
            }
        };
    }

    /**
     * Returns a memoized (caching) version of the given exception-throwing supplier whose cached value
     * expires after the specified {@link Duration}. This is a convenience overload of
     * {@link #memoizeWithExpiration(Throwables.Supplier, long, TimeUnit)} that accepts a {@code Duration}
     * instead of a {@code (long, TimeUnit)} pair.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // note: Duration here is com.landawn.abacus.util.Duration, not java.time.Duration
     * Throwables.Supplier<Config, IOException> config =
     *     Fnn.memoizeWithExpiration(() -> loadConfig(), Duration.ofMinutes(10));
     * }</pre>
     *
     * @param <T> the type of results supplied by this supplier
     * @param <E> the type of exception that may be thrown by the supplier
     * @param supplier the delegate supplier whose results should be memoized
     * @param duration the length of time after a refresh starts that its value should remain in
     *                 the cache before expiring. Must represent a positive duration when
     *                 converted to milliseconds. After this duration passes, the next call
     *                 to {@code get()} will invoke the delegate supplier again
     * @return a supplier that caches results with time-based expiration
     * @throws IllegalArgumentException if {@code supplier} or {@code duration} is {@code null}, or if
     *         {@code duration} is not positive when converted to milliseconds.
     * @see #memoizeWithExpiration(Throwables.Supplier, long, TimeUnit)
     * @see Duration
     * @see Fn#memoizeWithExpiration(java.util.function.Supplier, Duration)
     */
    public static <T, E extends Throwable> Throwables.Supplier<T, E> memoizeWithExpiration(final Throwables.Supplier<? extends T, E> supplier,
            final Duration duration) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);
        N.checkArgNotNull(duration, cs.duration);

        return memoizeWithExpiration(supplier, duration.toMillis(), TimeUnit.MILLISECONDS);
    }

    /**
     * Returns a memoized version of the input Function that caches results for each distinct input value.
     * The returned function maintains an internal cache mapping input values to their computed results,
     * caching the first successful result for each unique input, including {@code null}. Subsequent calls
     * with the same input return the cached result immediately without re-executing the function logic.
     * This is particularly valuable for expensive computations or I/O operations with deterministic results.
     *
     * <p><b>Thread Safety:</b> The returned function is <b>thread-safe</b> and stores cached results in a
     * {@link ConcurrentHashMap}, so concurrent <i>hits</i> are lock-free. Concurrent <i>misses</i> are not: every
     * invocation of the underlying function is serialized on a single lock owned by the returned function, so two
     * threads computing two <i>different</i> keys still wait for one another, and the underlying function runs while
     * that lock is held. Do not memoize a function that blocks waiting on another thread through this method.</p>
     *
     * <p><b>Deadlock hazard:</b> because the lock is held for the whole computation, a function that calls back into
     * the <i>same</i> memoized function from <i>other</i> threads and waits for them - for example through a parallel
     * stream inside the function - <b>hangs forever</b>: the worker threads block on the lock the calling thread holds
     * while it waits for them. Nothing is thrown and nothing is logged. Recursion on the calling thread itself is
     * fine (the lock is reentrant); only cross-thread re-entry deadlocks.</p>
     *
     * <p><b>Null Handling:</b> The function correctly handles {@code null} input values and {@code null}
     * return values. {@code null} inputs are cached separately from {@code non-null} inputs, and {@code null} results are
     * distinguished from cache misses using a sentinel value.</p>
     *
     * <p><b>Exception Handling:</b> If the function throws for an input, no result is cached for that
     * attempt and a later invocation with the same input retries the function.</p>
     *
     * <p><b>Recursion:</b> A function that re-enters the memoized function with the <i>same</i> input throws
     * {@link IllegalStateException}. That input stays poisoned for the rest of the enclosing computation, so a
     * function that swallows the exception still cannot publish a value for it: the call for that input fails and
     * no value is cached <i>for it</i>. Poisoning is per input, not per computation: <i>other</i> inputs the same
     * function computes are unaffected, and recursion on a different input is supported. In a cycle across two
     * inputs (a computation of {@code A} asks for {@code B}, whose computation asks for {@code A} again and
     * swallows the failure) only {@code A} fails - {@code B} is computed and cached as usual, and because the
     * cached {@code B} no longer re-enters {@code A}, retrying {@code A} then <i>succeeds</i>. Treat the
     * exception as a defect report about the function, not as a stable outcome to depend on.</p>
     *
     * <p><b>Memory Considerations:</b> The cache grows unbounded as new distinct inputs are encountered.
     * For applications with a large or unbounded input space, consider the memory implications or use
     * alternative caching strategies with size limits or expiration.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expensive computation with memoization
     * Throwables.Function<Integer, BigInteger, Exception> factorial =
     *     Fnn.memoize(n -> calculateFactorial(n));
     *
     * // Database lookup with caching
     * Throwables.Function<String, User, SQLException> userLookup =
     *     Fnn.memoize(id -> database.findUserById(id));
     * }</pre>
     *
     * @param <T> the type of the input to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that may be thrown by the function
     * @param function the function to memoize
     * @return a memoized version of the function that caches results by input value
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see #memoize(Throwables.Supplier)
     * @see #memoizeWithExpiration(Throwables.Supplier, long, TimeUnit)
     * @see ConcurrentHashMap
     */
    public static <T, R, E extends Throwable> Throwables.Function<T, R, E> memoize(final Throwables.Function<? super T, ? extends R, E> function)
            throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return new Throwables.Function<>() {
            private final R none = (R) Fn.NONE;
            private final Map<T, R> resultMap = new ConcurrentHashMap<>();
            // One lock for every key, mirroring Fn.memoize(Function): ConcurrentHashMap.computeIfAbsent rejects a
            // recursive computation of a *distinct* key that hashes into the same bin ("Recursive update"), so a
            // reentrant lock is what lets a legitimately recursive function compute other keys while still
            // publishing each key exactly once. The price is that cache misses do not run concurrently.
            private final Object resultMapLock = new Object();
            private volatile R resultForNull = none; //NOSONAR
            // Guarded by resultMapLock (all misses are serialized on it, so no ThreadLocals are needed).
            // Depth-1 misses use activeKey directly with zero auxiliary allocations; nested distinct-key
            // recursion promotes lazily to nestedKeysInProgress.
            private boolean hasActiveKey = false;
            private T activeKey = null;
            private int activeKeyHash = 0;
            private Set<T> nestedKeysInProgress = null;
            // Poisoned inputs of the computations currently running under resultMapLock, keyed by input:
            // a recursion on one input must not fail an unrelated input computed by the same delegate.
            private Map<T, IllegalStateException> recursiveFailures = null;

            @SuppressFBWarnings("NP_LOAD_OF_KNOWN_NULL_VALUE")
            @Override
            public R apply(final T t) throws E {
                R result = null;

                if (t == null) {
                    result = resultForNull;

                    if (result == none) {
                        synchronized (resultMapLock) {
                            if (resultForNull == none) {
                                resultForNull = compute(null);
                            }

                            result = resultForNull;
                        }
                    }
                } else {
                    result = resultMap.get(t);

                    if (result == null) {
                        synchronized (resultMapLock) {
                            result = resultMap.get(t);
                            if (result == null) {
                                result = compute(t);
                                resultMap.put(t, result == null ? none : result);
                            }
                        }
                    }
                }

                return result == none ? null : result;
            }

            /**
             * @throws IllegalStateException if computing {@code key} recursively requests the same memoized value
             * @throws E if the memoized function throws while computing {@code key}
             */
            private R compute(final T key) throws IllegalStateException, E {
                if (isActiveKey(key) || (nestedKeysInProgress != null && nestedKeysInProgress.contains(key))) {
                    throw recordRecursiveFailure(key);
                }

                final boolean isRootKey = !hasActiveKey;

                if (isRootKey) {
                    // Cache hashCode once on root entry to match HashSet.add/contains semantics in isActiveKey.
                    activeKeyHash = key == null ? 0 : key.hashCode();
                    activeKey = key;
                    hasActiveKey = true;
                } else {
                    if (nestedKeysInProgress == null) {
                        nestedKeysInProgress = new HashSet<>();
                    }

                    nestedKeysInProgress.add(key);
                }

                try {
                    final R computed = function.apply(key);
                    final IllegalStateException failure = recursiveFailures == null ? null : recursiveFailures.get(key);

                    if (failure != null) {
                        throw failure;
                    }

                    return computed;
                } finally {
                    if (isRootKey) {
                        hasActiveKey = false;
                        activeKey = null;
                        activeKeyHash = 0;
                    } else {
                        nestedKeysInProgress.remove(key);

                        if (nestedKeysInProgress.isEmpty()) {
                            nestedKeysInProgress = null;
                        }
                    }

                    if (recursiveFailures != null) {
                        recursiveFailures.remove(key);

                        if (recursiveFailures.isEmpty()) {
                            recursiveFailures = null;
                        }
                    }
                }
            }

            /**
             * Matches {@code HashSet.contains(key)} against the single-element set {@code {activeKey}}
             * (same cached hash check and {@code key.equals(activeKey)} direction as {@code Fn.memoize(Function)}),
             * keeping recursion detection consistent with {@code recursiveFailures} lookups even for keys with
             * asymmetric {@code equals} or inconsistent {@code hashCode}.
             */
            private boolean isActiveKey(final T key) {
                if (!hasActiveKey) {
                    return false;
                }

                final int keyHash = key == null ? 0 : key.hashCode();

                return keyHash == activeKeyHash && (activeKey == key || (key != null && key.equals(activeKey)));
            }

            private IllegalStateException recordRecursiveFailure(final T key) {
                if (recursiveFailures == null) {
                    recursiveFailures = new HashMap<>();
                }

                IllegalStateException failure = recursiveFailures.get(key);

                if (failure == null) {
                    failure = new IllegalStateException("Recursive computation of memoized value");
                    recursiveFailures.put(key, failure);
                }

                return failure;
            }
        };
    }

    /**
     * Returns the identity Function that always returns its input argument unchanged.
     * This is the identity transformation {@code f(x) = x}, useful as a placeholder or default
     * function in functional compositions where no transformation is desired.
     *
     * <p>The identity function is a fundamental building block in functional programming, often
     * used as a neutral element in function composition or as a default mapping function.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use as default mapper
     * Throwables.Function<String, String, IOException> mapper =
     *     shouldTransform ? Fnn.ff(customTransform) : Fnn.identity();
     *
     * // In Seq operations (Fnn is meant for Seq; use Fn with Stream)
     * Seq<String, IOException> seq = Seq.of("a", "b");
     * seq.map(Fnn.identity());   // No-op transformation
     * }</pre>
     *
     * @param <T> the type of the input and output of the function
     * @param <E> the type of exception that may be thrown
     * @return a function that always returns its input argument unchanged
     * @see java.util.function.Function#identity()
     */
    @SuppressWarnings("unchecked")
    public static <T, E extends Exception> Throwables.Function<T, T, E> identity() {
        return (Throwables.Function<T, T, E>) Fn.IDENTITY;
    }

    /**
     * Returns a Predicate that always evaluates to {@code true} regardless of the input.
     * This constant predicate accepts all values and never throws exceptions (despite the generic exception type).
     * It's useful as a default or placeholder predicate when all elements should pass a filter.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Conditional filtering
     * Throwables.Predicate<String, IOException> filter =
     *     enableFiltering ? Fnn.pp(customFilter) : Fnn.alwaysTrue();
     *
     * // Accept all elements of a Seq (Fnn is meant for Seq; use Fn with Stream)
     * Seq<String, IOException> seq = Seq.of("a", "b");
     * seq.filter(Fnn.alwaysTrue());
     * }</pre>
     *
     * @param <T> the type of the input to the predicate
     * @param <E> the type of exception that may be thrown (though none will be)
     * @return a predicate that always returns {@code true}
     * @see #alwaysFalse()
     */
    public static <T, E extends Exception> Throwables.Predicate<T, E> alwaysTrue() {
        return Fn.ALWAYS_TRUE;
    }

    /**
     * Returns a Predicate that always evaluates to {@code false} regardless of the input.
     * This constant predicate rejects all values and never throws exceptions (despite the generic exception type).
     * It's useful as a default or placeholder predicate when all elements should be filtered out.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Conditional filtering
     * Throwables.Predicate<String, IOException> filter =
     *     enableFiltering ? Fnn.pp(customFilter) : Fnn.alwaysFalse();
     *
     * // Reject all elements of a Seq (Fnn is meant for Seq; use Fn with Stream)
     * Seq<String, IOException> seq = Seq.of("a", "b");
     * seq.filter(Fnn.alwaysFalse());   // Results in an empty Seq
     * }</pre>
     *
     * @param <T> the type of the input to the predicate
     * @param <E> the type of exception that may be thrown (though none will be)
     * @return a predicate that always returns {@code false}
     * @see #alwaysTrue()
     */
    public static <T, E extends Exception> Throwables.Predicate<T, E> alwaysFalse() {
        return Fn.ALWAYS_FALSE;
    }

    /**
     * Returns a Function that converts its input to a String representation using {@link N#toString(Object)}.
     * This function handles {@code null} inputs safely, returning the string {@code "null"} for {@code null} input.
     * The adapter adds no checked exceptions; failures from the input's string conversion propagate unchanged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert stream elements to strings
     * Seq<Object, IOException> objects = Seq.of(1, "a", null);
     * Seq<String, IOException> strings = objects.map(Fnn.toStr());
     *
     * // Use in exception-throwing context
     * Throwables.Function<Integer, String, SQLException> converter = Fnn.toStr();
     * }</pre>
     *
     * @param <T> the type of the input to the function
     * @param <E> the declared checked-exception type; the adapter itself adds none
     * @return a function that converts its input to a String using {@link N#toString(Object)}, propagating conversion failures
     * @see N#toString(Object)
     */
    public static <T, E extends Exception> Throwables.Function<T, String, E> toStr() {
        return Fn.TO_STRING;
    }

    /**
     * Returns a Function that extracts the key component from a {@link Map.Entry}.
     * This function applies {@link Map.Entry#getKey()} to transform an entry into its key.
     * It's particularly useful in stream operations for extracting keys from entry collections.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Extract keys from map entries
     * Seq<Map.Entry<String, Integer>, Exception> entries = Seq.of(N.asMap("a", 1, "b", 2));
     * Seq<String, Exception> keys = entries.map(Fnn.key());
     *
     * // Use in exception-throwing context
     * Seq<Map.Entry<String, Integer>, IOException> ioEntries = Seq.of(new java.util.AbstractMap.SimpleEntry<>("a", 1));
     * Seq<String, IOException> entryKeys = ioEntries.map(Fnn.key());
     * }</pre>
     *
     * @param <K> the type of keys in the entry
     * @param <V> the type of values in the entry
     * @param <E> the type of exception that may be thrown (though none will be)
     * @return a function that extracts and returns the key from a Map.Entry
     * @see Map.Entry#getKey()
     * @see #value()
     */
    @SuppressWarnings("rawtypes")
    public static <K, V, E extends Exception> Throwables.Function<Map.Entry<K, V>, K, E> key() {
        return (Throwables.Function) Fn.KEY;
    }

    /**
     * Returns a Function that extracts the value component from a {@link Map.Entry}.
     * This function applies {@link Map.Entry#getValue()} to transform an entry into its value.
     * It's particularly useful in stream operations for extracting values from entry collections.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Extract values from map entries
     * Seq<Map.Entry<String, Integer>, Exception> entries = Seq.of(N.asMap("a", 1, "b", 2));
     * Seq<Integer, Exception> values = entries.map(Fnn.value());
     *
     * // Use in exception-throwing context
     * Seq<Map.Entry<String, Integer>, IOException> ioEntries = Seq.of(new java.util.AbstractMap.SimpleEntry<>("a", 1));
     * Seq<Integer, IOException> entryValues = ioEntries.map(Fnn.value());
     * }</pre>
     *
     * @param <K> the type of keys in the entry
     * @param <V> the type of values in the entry
     * @param <E> the type of exception that may be thrown (though none will be)
     * @return a function that extracts and returns the value from a Map.Entry
     * @see Map.Entry#getValue()
     * @see #key()
     */
    @SuppressWarnings("rawtypes")
    public static <K, V, E extends Exception> Throwables.Function<Map.Entry<K, V>, V, E> value() {
        return (Throwables.Function) Fn.VALUE;
    }

    /**
     * Returns a Function that inverts a {@link Map.Entry} by swapping its key and value.
     * The returned function transforms {@code Entry<K, V>} into {@code Entry<V, K>}, creating
     * a new entry where the original value becomes the key and the original key becomes the value.
     * This is useful for reversing map relationships or creating inverted indices.
     *
     * <p>The returned entry is an immutable {@link ImmutableEntry}:
     * {@link Map.Entry#setValue(Object) setValue} throws {@link UnsupportedOperationException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create inverted map
     * Map<String, Integer> original = N.asMap("a", 1, "b", 2);
     * Map<Integer, String> inverted = Seq.<String, Integer, Exception> of(original)
     *     .map(Fnn.invert())
     *     .toMap(Map.Entry::getKey, Map.Entry::getValue);
     *
     * // Reverse lookup
     * Seq<Entry<Integer, String>, Exception> entries = Seq.of(new java.util.AbstractMap.SimpleEntry<>(1, "Alice"));
     * Seq<Entry<String, Integer>, Exception> invertedEntries = entries.map(Fnn.invert());
     * }</pre>
     *
     * @param <K> the type of keys in the original entry (becomes value type in result)
     * @param <V> the type of values in the original entry (becomes key type in result)
     * @param <E> the type of exception that may be thrown (though none will be)
     * @return a function that returns a new Entry with key and value swapped
     * @see Map.Entry
     * @see ImmutableEntry
     * @see #key()
     * @see #value()
     */
    @SuppressWarnings("rawtypes")
    public static <K, V, E extends Exception> Throwables.Function<Entry<K, V>, Entry<V, K>, E> invert() {
        return (Throwables.Function) Fn.INVERT;
    }

    /**
     * Returns a BiFunction that creates a {@link Map.Entry} from a key and value pair.
     * This factory function combines two separate values into a single Map.Entry, useful
     * for constructing entries in stream operations or when building maps programmatically.
     *
     * <p>The returned entry is an immutable {@link ImmutableEntry}:
     * {@link Map.Entry#setValue(Object) setValue} throws {@link UnsupportedOperationException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create entries from parallel lists
     * List<String> keys = N.asList("a", "b");
     * List<Integer> values = N.asList(1, 2);
     * Map<String, Integer> map = IntStream.range(0, keys.size())
     *     .mapToObj(i -> Fnn.<String, Integer, RuntimeException>entry()
     *         .apply(keys.get(i), values.get(i)))
     *     .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
     * }</pre>
     *
     * @param <K> the type of keys in the entry
     * @param <V> the type of values in the entry
     * @param <E> the type of exception that may be thrown (though none will be)
     * @return a BiFunction that creates a Map.Entry from a key and value
     * @see Map.Entry
     * @see ImmutableEntry
     */
    @SuppressWarnings("rawtypes")
    public static <K, V, E extends Exception> Throwables.BiFunction<K, V, Map.Entry<K, V>, E> entry() {
        return (Throwables.BiFunction) Fn.ENTRY;
    }

    /**
     * Returns a BiFunction that creates a {@link Pair} from two values.
     * This factory function combines a left and right value into a Pair tuple, useful for
     * pairing related values in functional operations while maintaining type safety. The returned Pair is mutable;
     * use {@link #tuple2()} for a shallow immutable grouping.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create pairs from stream elements
     * Seq<String, Exception> names = Seq.of("a", "bb", "ccc");
     * Seq<Pair<String, Integer>, Exception> namesWithLengths = names
     *     .map(name -> Fnn.<String, Integer, Exception>pair()
     *         .apply(name, name.length()));
     *
     * // Combine two streams
     * List<Pair<String, Integer>> pairs = Stream.of("a", "b", "c")
     *     .map(s -> Fnn.<String, Integer, RuntimeException>pair()
     *         .apply(s, s.length()))
     *     .collect(Collectors.toList());
     * }</pre>
     *
     * @param <L> the type of the left (first) element in the pair
     * @param <R> the type of the right (second) element in the pair
     * @param <E> the type of exception that may be thrown (though none will be)
     * @return a BiFunction that creates a Pair from left and right values
     * @see Pair
     * @see #triple()
     * @see #entry()
     */
    @SuppressWarnings("rawtypes")
    public static <L, R, E extends Exception> Throwables.BiFunction<L, R, Pair<L, R>, E> pair() {
        return (Throwables.BiFunction) Fn.PAIR;
    }

    /**
     * Returns a TriFunction that creates a {@link Triple} from three values.
     * This factory function combines left, middle, and right values into a Triple tuple,
     * useful for grouping three related values in functional operations while maintaining
     * type safety. The returned Triple is mutable; use {@link #tuple3()} for a shallow immutable grouping.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create triples from stream elements
     * List<Triple<String, Integer, Boolean>> triples =
     *     Stream.of("a", "b", "c")
     *         .map(s -> Fnn.<String, Integer, Boolean, RuntimeException>triple()
     *             .apply(s, s.length(), s.isEmpty()))
     *         .collect(Collectors.toList());
     * }</pre>
     *
     * @param <L> the type of the left (first) element in the triple
     * @param <M> the type of the middle (second) element in the triple
     * @param <R> the type of the right (third) element in the triple
     * @param <E> the type of exception that may be thrown (though none will be)
     * @return a TriFunction that creates a Triple from left, middle, and right values
     * @see Triple
     * @see #pair()
     * @see #tuple3()
     */
    @SuppressWarnings("rawtypes")
    public static <L, M, R, E extends Exception> Throwables.TriFunction<L, M, R, Triple<L, M, R>, E> triple() {
        return (Throwables.TriFunction) Fn.TRIPLE;
    }

    /**
     * Returns a Function that wraps a single value in a {@link Tuple1}.
     * This factory function creates a single-element tuple, useful for maintaining consistency
     * in APIs that work with tuples of various arities.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Wrap values in Tuple1
     * List<Tuple1<String>> tuples = Stream.of("a", "b", "c")
     *     .map(s -> Fnn.<String, RuntimeException>tuple1().apply(s))
     *     .collect(Collectors.toList());
     * }</pre>
     *
     * @param <T> the type of the element
     * @param <E> the type of exception that may be thrown (though none will be)
     * @return a Function that creates a Tuple1 from a single value
     * @see Tuple1
     * @see #tuple2()
     * @see #tuple3()
     */
    @SuppressWarnings("rawtypes")
    public static <T, E extends Exception> Throwables.Function<T, Tuple1<T>, E> tuple1() {
        return (Throwables.Function) Fn.TUPLE_1;
    }

    /**
     * Returns a BiFunction that wraps two values in a {@link Tuple2}.
     * This factory function combines two values into a two-element tuple, providing an
     * alternative to {@link Pair} with indexed access semantics.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create Tuple2 from two values
     * List<Tuple2<String, Integer>> tuples = Stream.of("a", "b", "c")
     *     .map(s -> Fnn.<String, Integer, RuntimeException>tuple2()
     *         .apply(s, s.length()))
     *     .collect(Collectors.toList());
     * }</pre>
     *
     * @param <T> the type of the first element
     * @param <U> the type of the second element
     * @param <E> the type of exception that may be thrown (though none will be)
     * @return a BiFunction that creates a Tuple2 from two values
     * @see Tuple2
     * @see #tuple1()
     * @see #tuple3()
     * @see #pair()
     */
    @SuppressWarnings("rawtypes")
    public static <T, U, E extends Exception> Throwables.BiFunction<T, U, Tuple2<T, U>, E> tuple2() {
        return (Throwables.BiFunction) Fn.TUPLE_2;
    }

    /**
     * Returns a TriFunction that wraps three values in a {@link Tuple3}.
     * This factory function combines three values into a three-element tuple, providing an
     * alternative to {@link Triple} with indexed access semantics.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create Tuple3 from three values
     * List<Tuple3<String, Integer, Boolean>> tuples = Stream.of("a", "b", "c")
     *     .map(s -> Fnn.<String, Integer, Boolean, RuntimeException>tuple3()
     *         .apply(s, s.length(), s.isEmpty()))
     *     .collect(Collectors.toList());
     * }</pre>
     *
     * @param <A> the type of the first element
     * @param <B> the type of the second element
     * @param <C> the type of the third element
     * @param <E> the type of exception that may be thrown (though none will be)
     * @return a TriFunction that creates a Tuple3 from three values
     * @see Tuple3
     * @see #tuple1()
     * @see #tuple2()
     * @see #triple()
     */
    @SuppressWarnings("rawtypes")
    public static <A, B, C, E extends Exception> Throwables.TriFunction<A, B, C, Tuple3<A, B, C>, E> tuple3() {
        return (Throwables.TriFunction) Fn.TUPLE_3;
    }

    /**
     * Returns a no-op Runnable that performs no operation when executed.
     * This empty action is useful as a placeholder or default operation in contexts where
     * a Runnable is required but no action is needed. The runnable never throws exceptions
     * despite the generic exception type parameter.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use as default callback
     * Throwables.Runnable<IOException> callback =
     *     needsCallback ? Fnn.r(actualCallback) : Fnn.emptyAction();
     * callback.run();   // does nothing when needsCallback is false
     *
     * // Placeholder for an optional hook
     * Throwables.Runnable<IOException> onClose = Fnn.emptyAction();
     * onClose.run();    // does nothing, never throws
     * }</pre>
     *
     * @param <E> the type of exception that may be thrown (though none will be)
     * @return a Runnable that performs no operation
     * @see #doNothing()
     */
    public static <E extends Exception> Throwables.Runnable<E> emptyAction() {
        return (Throwables.Runnable<E>) Fn.EMPTY_ACTION;
    }

    /**
     * Returns a no-op Consumer that performs no operation on its input.
     * This empty consumer ignores its input and never throws exceptions despite the generic
     * exception type parameter. It's useful as a placeholder or default consumer when an
     * operation is required but no action should be taken.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Conditional processing
     * Throwables.Consumer<String, IOException> processor =
     *     enableProcessing ? Fnn.cc(actualProcessor) : Fnn.doNothing();
     *
     * // No-op in Seq operations (Fnn is meant for Seq; use Fn with Stream)
     * Seq<String, IOException> seq = Seq.of("a", "b");
     * seq.forEach(Fnn.doNothing());
     * }</pre>
     *
     * <p>Note the asymmetry with {@link Fn}: {@code Fn.doNothing()} is deprecated in favour of
     * {@link Fn#emptyConsumer()}, but {@code Fnn} has no {@code emptyConsumer} alias, so this method
     * is the supported spelling on the {@code Throwables} side and is not deprecated.</p>
     *
     * @param <T> the type of the input to the consumer
     * @param <E> the type of exception that may be thrown (though none will be)
     * @return a Consumer that performs no operation
     * @see #emptyAction()
     * @see Fn#emptyConsumer()
     */
    public static <T, E extends Exception> Throwables.Consumer<T, E> doNothing() {
        return Fn.EMPTY_CONSUMER;
    }

    /**
     * Returns a Throwables.Consumer that throws a RuntimeException with the specified error message.
     * The consumer ignores its input and always throws. This is useful as a terminal handler in
     * functional pipelines to signal unexpected or invalid states.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Fail on unexpected elements in a Seq
     * Seq<String, RuntimeException> seq = Seq.empty();
     * seq.forEach(Fnn.throwRuntimeException("Unexpected element encountered"));
     *
     * // Use as a fallback consumer
     * Throwables.Consumer<String, RuntimeException> handler = condition ? normalHandler : Fnn.throwRuntimeException("Not supported");
     * }</pre>
     *
     * @param <T> the type of the input to the consumer
     * @param errorMessage the error message for the RuntimeException
     * @return a Consumer that always throws a RuntimeException with the specified message
     * @see #throwIOException(String)
     * @see #throwException(String)
     * @see #throwException(Supplier)
     */
    public static <T> Throwables.Consumer<T, RuntimeException> throwRuntimeException(final String errorMessage) {
        return t -> {
            throw new RuntimeException(errorMessage);
        };
    }

    /**
     * Returns a Throwables.Consumer that throws an IOException with the specified error message.
     * The consumer ignores its input and always throws. This is useful in I/O functional pipelines
     * to signal unexpected or invalid states.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Fail on invalid file paths
     * Throwables.Consumer<Path, IOException> handler = Fnn.throwIOException("Invalid path");
     * }</pre>
     *
     * @param <T> the type of the input to the consumer
     * @param errorMessage the error message for the IOException
     * @return a Consumer that always throws an IOException with the specified message
     * @see #throwRuntimeException(String)
     * @see #throwException(String)
     */
    public static <T> Throwables.Consumer<T, IOException> throwIOException(final String errorMessage) {
        return t -> {
            throw new IOException(errorMessage);
        };
    }

    /**
     * Returns a Throwables.Consumer that throws a checked Exception with the specified error message.
     * The consumer ignores its input and always throws.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Fail on unexpected elements
     * Throwables.Consumer<String, Exception> handler = Fnn.throwException("Unsupported operation");
     * }</pre>
     *
     * @param <T> the type of the input to the consumer
     * @param errorMessage the error message for the Exception
     * @return a Consumer that always throws an Exception with the specified message
     * @see #throwRuntimeException(String)
     * @see #throwIOException(String)
     * @see #throwException(Supplier)
     */
    public static <T> Throwables.Consumer<T, Exception> throwException(final String errorMessage) {
        return t -> {
            throw new Exception(errorMessage);
        };
    }

    /**
     * Returns a {@code Throwables.Consumer} that throws the exception provided by the given supplier.
     * The consumer ignores its input and, on each invocation, obtains an exception instance from
     * the supplier and throws it. This is useful as a terminal handler in functional pipelines where
     * a custom exception type or message should be raised.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Consumer<String, IllegalStateException> handler =
     *     Fnn.throwException(() -> new IllegalStateException("Unexpected state"));
     * }</pre>
     *
     * <p>The supplier must produce a {@code non-null} exception. If it returns {@code null}, the returned consumer
     * fails with a {@link NullPointerException} instead of throwing the intended exception.</p>
     *
     * @param <T> the type of the input to the consumer
     * @param <E> the type of exception that may be thrown
     * @param exceptionSupplier the supplier that provides the exception instance to throw; must not return {@code null}
     * @return a Consumer that always throws the exception supplied by {@code exceptionSupplier}
     * @throws IllegalArgumentException if {@code exceptionSupplier} is {@code null}.
     * @see #throwException(String)
     * @see #throwRuntimeException(String)
     */
    public static <T, E extends Exception> Throwables.Consumer<T, E> throwException(final java.util.function.Supplier<? extends E> exceptionSupplier)
            throws IllegalArgumentException {
        N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

        return t -> {
            throw exceptionSupplier.get();
        };
    }

    /**
     * Returns a {@code Throwables.Consumer} that sleeps for the specified number of milliseconds.
     * The consumer ignores its input and calls {@link N#sleep(long)}. If the sleeping thread is
     * interrupted, the interrupt flag is restored and a {@link RuntimeException} is thrown.
     * A zero or negative {@code millis} results in no sleep.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Consumer<String, Exception> sleeper = Fnn.sleep(100);
     * sleeper.accept("hello");    // sleeps 100ms, returns normally
     * Fnn.sleep(0).accept(null);  // no sleep, returns immediately
     * }</pre>
     *
     * @param <T> the type of the input to the consumer
     * @param <E> the type of exception that may be thrown
     * @param millis the number of milliseconds to sleep; zero or negative results in no sleep
     * @return a Consumer that sleeps for {@code millis} milliseconds on each invocation
     * @see N#sleep(long)
     * @see #sleepUninterruptibly(long)
     */
    public static <T, E extends Exception> Throwables.Consumer<T, E> sleep(final long millis) {
        return t -> N.sleep(millis);
    }

    /**
     * Returns a {@code Throwables.Consumer} that sleeps uninterruptibly for the specified number of milliseconds.
     * The consumer ignores its input and calls {@link N#sleepUninterruptibly(long)}.
     * Unlike {@link #sleep(long)}, interruptions are suppressed and the sleep continues for the full duration.
     * The interrupt flag is restored before returning if an interruption occurred.
     * A zero or negative {@code millis} results in no sleep.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Consumer<String, Exception> sleeper = Fnn.sleepUninterruptibly(100);
     * sleeper.accept("hello");                   // sleeps 100ms uninterruptibly
     * Fnn.sleepUninterruptibly(0).accept(null);  // no sleep, returns immediately
     * }</pre>
     *
     * @param <T> the type of the input to the consumer
     * @param <E> the type of exception that may be thrown
     * @param millis the number of milliseconds to sleep; zero or negative results in no sleep
     * @return a Consumer that sleeps uninterruptibly for {@code millis} milliseconds on each invocation
     * @see N#sleepUninterruptibly(long)
     * @see #sleep(long)
     */
    public static <T, E extends Exception> Throwables.Consumer<T, E> sleepUninterruptibly(final long millis) {
        return t -> N.sleepUninterruptibly(millis);
    }

    /**
     * Returns a stateful Throwables.Consumer that rate limits execution to the specified permits per second.
     * The consumer calls {@link RateLimiter#acquire()} before allowing execution to proceed, blocking
     * until a permit is available. Reuse the returned consumer for all invocations that should share
     * the specified rate. The underlying {@link RateLimiter} supports concurrent callers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Consumer<String, Exception> limiter = Fnn.rateLimiter(10.0);
     * limiter.accept("request1");  // acquires permit, may block
     * limiter.accept("request2");  // acquires permit, may block
     * }</pre>
     *
     * @param <T> the type of the input to the consumer
     * @param <E> the type of exception that may be thrown
     * @param permitsPerSecond the desired throughput in permits per second; must be positive
     * @return a stateful Consumer that rate limits execution to {@code permitsPerSecond} invocations per second
     * @throws IllegalArgumentException if {@code permitsPerSecond} is not positive or is NaN.
     * @see RateLimiter#create(double)
     * @see #rateLimiter(RateLimiter)
     */
    @Stateful
    public static <T, E extends Exception> Throwables.Consumer<T, E> rateLimiter(final double permitsPerSecond) throws IllegalArgumentException {
        return rateLimiter(RateLimiter.create(permitsPerSecond));
    }

    /**
     * Returns a stateful Throwables.Consumer that rate limits execution using the provided RateLimiter.
     * The consumer calls {@link RateLimiter#acquire()} before allowing each invocation to proceed,
     * blocking until a permit is available. Reuse the returned consumer for all invocations that should
     * share the provided limiter. The underlying {@link RateLimiter} supports concurrent callers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * RateLimiter limiter = RateLimiter.create(10.0);
     * Throwables.Consumer<String, Exception> consumer = Fnn.rateLimiter(limiter);
     * consumer.accept("request1"); // acquires permit from provided limiter
     * }</pre>
     *
     * @param <T> the type of the input to the consumer
     * @param <E> the type of exception that may be thrown
     * @param rateLimiter the RateLimiter to acquire a permit from before each invocation; must not be null
     * @return a stateful Consumer that acquires a permit from {@code rateLimiter} before each invocation
     * @throws IllegalArgumentException if {@code rateLimiter} is {@code null}.
     * @see RateLimiter#acquire()
     * @see #rateLimiter(double)
     */
    @Stateful
    public static <T, E extends Exception> Throwables.Consumer<T, E> rateLimiter(final RateLimiter rateLimiter) throws IllegalArgumentException {
        N.checkArgNotNull(rateLimiter, cs.rateLimiter);

        return t -> rateLimiter.acquire();
    }

    private static final Throwables.Consumer<AutoCloseable, Exception> CLOSE = closeable -> {
        if (closeable != null) {
            closeable.close();
        }
    };

    /**
     * Returns a {@code Throwables.Consumer} that closes an {@link AutoCloseable} resource.
     * The consumer calls {@link AutoCloseable#close()} on the resource if it is not {@code null};
     * a {@code null} input is silently ignored. Any exception thrown by {@code close()} is propagated.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Consumer<AutoCloseable, Exception> closer = Fnn.close();
     * closer.accept(new StringReader("data"));  // closes the reader
     * closer.accept(null);                      // no-op, does not throw
     * }</pre>
     *
     * @param <T> the type of {@code AutoCloseable} accepted by the consumer
     * @return a Consumer that closes the {@code AutoCloseable} resource, propagating any exception from {@code close()}
     * @see #closeQuietly()
     * @see AutoCloseable#close()
     */
    public static <T extends AutoCloseable> Throwables.Consumer<T, Exception> close() {
        return (Throwables.Consumer<T, Exception>) CLOSE;
    }

    /**
     * Returns a {@code Throwables.Consumer} that closes an {@link AutoCloseable} resource quietly.
     * The consumer closes the resource (if not {@code null}), suppressing and logging {@link Exception}
     * from {@code close()}. It restores the interrupt flag for {@link InterruptedException}; {@link Error} propagates.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Consumer<AutoCloseable, Exception> closer = Fnn.closeQuietly();
     * closer.accept(new StringReader("data"));  // closes quietly, any exception suppressed
     * closer.accept(null);                      // no-op, does not throw
     * }</pre>
     *
     * @param <T> the type of {@code AutoCloseable} accepted by the consumer
     * @param <E> the declared checked-exception type; Exceptions from close are suppressed
     * @return a Consumer that closes the {@code AutoCloseable} resource, suppressing Exceptions but allowing Errors to propagate
     * @see #close()
     * @see IOUtil#closeQuietly(AutoCloseable)
     */
    public static <T extends AutoCloseable, E extends Exception> Throwables.Consumer<T, E> closeQuietly() {
        return (Throwables.Consumer<T, E>) Fn.CLOSE_QUIETLY;
    }

    /**
     * Returns a Throwables.Consumer that prints its input to standard output using {@code N.println()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Debug: print each element in a Seq (Fnn is meant for Seq; use Fn with Stream)
     * Seq<String, IOException> seq = Seq.of("a", "b");
     * seq.forEach(Fnn.println());
     * }</pre>
     *
     * @param <T> the type of the input to the consumer
     * @param <E> the type of exception that may be thrown
     * @return a Consumer that prints each input value to standard output followed by a newline
     * @see #println(String)
     */
    public static <T, E extends Exception> Throwables.Consumer<T, E> println() {
        return Fn.PRINTLN;
    }

    /**
     * Returns a Throwables.BiConsumer that prints its two inputs to standard output separated by the given string.
     * The output format is {@code "first<separator>second"} followed by a newline.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Print map entries as "key=value" (Map.forEach itself requires a JDK BiConsumer; use Fn.println for plain maps)
     * Seq.of(map).forEach(entry -> Fnn.<String, Integer, Exception> println("=").accept(entry.getKey(), entry.getValue()));
     * }</pre>
     *
     * @param <T> the type of the first input to the consumer
     * @param <U> the type of the second input to the consumer
     * @param <E> the type of exception that may be thrown
     * @param separator the separator string to place between the two values in the output; must not be {@code null}
     * @return a BiConsumer that prints two values with the specified separator to standard output
     * @throws IllegalArgumentException if {@code separator} is {@code null}.
     * @see #println()
     * @see Fn#println(String)
     */
    public static <T, U, E extends Exception> Throwables.BiConsumer<T, U, E> println(final String separator) throws IllegalArgumentException {
        return cc(Fn.println(separator));
    }

    /**
     * Returns a Throwables.Predicate that tests if its input is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Keep only the null elements of a Seq (Fnn is meant for Seq; use Fn with Stream)
     * Seq<String, IOException> seq = Seq.of("a", null, "b");
     * seq.filter(Fnn.isNull());   // Seq of [null]
     *
     * // Compose with other predicates
     * Throwables.Predicate<String, Exception> isNullOrEmpty = t -> t == null || t.isEmpty();
     * }</pre>
     *
     * <p><b>Marked {@link Beta}:</b> only this {@code Throwables} spelling is provisional; the equivalent
     * {@link Fn#isNull()} is not marked. Both factories return the same shared predicate instance, so the
     * marker applies to this declaration rather than to the predicate's behaviour.</p>
     *
     * @param <T> the type of the input to the predicate
     * @param <E> the type of exception that may be thrown
     * @return a Predicate that returns {@code true} if the input is {@code null}
     * @see #notNull()
     * @see #isEmpty()
     * @see #isBlank()
     */
    @Beta
    public static <T, E extends Exception> Throwables.Predicate<T, E> isNull() {
        return Fn.IS_NULL;
    }

    /**
     * Returns a Throwables.Predicate that tests if a CharSequence is empty (length 0) or {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Filter out empty strings in a Seq pipeline (Fnn is meant for Seq; use Fn with Stream)
     * Seq<String, IOException> seq = Seq.of("a", "", "b");
     * seq.filter(Fnn.<String, IOException>isEmpty().negate());   // Seq of ["a", "b"]
     * }</pre>
     *
     * @param <T> the type of CharSequence
     * @param <E> the type of exception that may be thrown
     * @return a Predicate that returns {@code true} if the CharSequence is {@code null} or has length 0
     * @see #isBlank()
     * @see #isNull()
     */
    public static <T extends CharSequence, E extends Exception> Throwables.Predicate<T, E> isEmpty() {
        return (Throwables.Predicate<T, E>) Fn.IS_EMPTY;
    }

    /**
     * Returns a Throwables.Predicate that tests if a CharSequence is blank.
     * The predicate returns {@code true} if the CharSequence is {@code null}, empty, or contains only
     * whitespace characters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<CharSequence, Exception>isBlank().test("");       // returns true
     * Fnn.<CharSequence, Exception>isBlank().test("  ");     // returns true
     * Fnn.<CharSequence, Exception>isBlank().test(null);     // returns true
     * Fnn.<CharSequence, Exception>isBlank().test("hello");  // returns false
     * }</pre>
     *
     * @param <T> the type of CharSequence
     * @param <E> the type of exception that may be thrown
     * @return a Predicate that returns {@code true} if the CharSequence is {@code null}, empty, or whitespace-only
     * @see #isEmpty()
     * @see #notBlank()
     */
    public static <T extends CharSequence, E extends Exception> Throwables.Predicate<T, E> isBlank() {
        return (Throwables.Predicate<T, E>) Fn.IS_BLANK;
    }

    /**
     * Returns a Throwables.Predicate that tests if an array is empty.
     * The predicate returns {@code true} if the array is {@code null} or has length 0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Exception>isEmptyArray().test(new String[]{});     // returns true
     * Fnn.<String, Exception>isEmptyArray().test(null);               // returns true
     * Fnn.<String, Exception>isEmptyArray().test(new String[]{"a"});  // returns false
     * }</pre>
     *
     * @param <T> the component type of the array
     * @param <E> the type of exception that may be thrown
     * @return a Predicate that returns {@code true} if the array is {@code null} or has length 0
     * @see #notEmptyArray()
     */
    @Beta
    @SuppressWarnings("rawtypes")
    public static <T, E extends Exception> Throwables.Predicate<T[], E> isEmptyArray() {
        return (Throwables.Predicate) Fn.IS_EMPTY_ARRAY;
    }

    /**
     * Returns a Throwables.Predicate that tests if a Collection is empty.
     * The predicate returns {@code true} if the Collection is {@code null} or has size 0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<Collection<?>, Exception>isEmptyCollection().test(new ArrayList<>());  // returns true
     * Fnn.<Collection<?>, Exception>isEmptyCollection().test(null);               // returns true
     * Fnn.<Collection<?>, Exception>isEmptyCollection().test(List.of("a"));       // returns false
     * }</pre>
     *
     * @param <T> the type of Collection
     * @param <E> the type of exception that may be thrown
     * @return a Predicate that returns {@code true} if the Collection is {@code null} or empty
     * @see #notEmptyCollection()
     */
    @Beta
    @SuppressWarnings("rawtypes")
    public static <T extends Collection, E extends Exception> Throwables.Predicate<T, E> isEmptyCollection() {
        return (Throwables.Predicate<T, E>) Fn.IS_EMPTY_COLLECTION;
    }

    /**
     * Returns a Throwables.Predicate that tests if a Map is empty.
     * The predicate returns {@code true} if the Map is {@code null} or has size 0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<Map<?, ?>, Exception>isEmptyMap().test(new HashMap<>());  // returns true
     * Fnn.<Map<?, ?>, Exception>isEmptyMap().test(null);             // returns true
     * Fnn.<Map<?, ?>, Exception>isEmptyMap().test(Map.of("a", 1));   // returns false
     * }</pre>
     *
     * @param <T> the type of Map
     * @param <E> the type of exception that may be thrown
     * @return a Predicate that returns {@code true} if the Map is {@code null} or empty
     * @see #notEmptyMap()
     */
    @Beta
    @SuppressWarnings("rawtypes")
    public static <T extends Map, E extends Exception> Throwables.Predicate<T, E> isEmptyMap() {
        return (Throwables.Predicate<T, E>) Fn.IS_EMPTY_MAP;
    }

    /**
     * Returns a Predicate that tests whether its input is not {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Exception>notNull().test("hello");  // returns true
     * Fnn.<String, Exception>notNull().test(null);     // returns false
     * }</pre>
     *
     * <p><b>Marked {@link Beta}:</b> only this {@code Throwables} spelling is provisional; the equivalent
     * {@link Fn#notNull()} is not marked. Both factories return the same shared predicate instance, so the
     * marker applies to this declaration rather than to the predicate's behaviour.</p>
     *
     * @param <T> the type of the input to the predicate
     * @param <E> the type of the exception that may be thrown
     * @return a Predicate that returns {@code true} if the input is not {@code null}, {@code false} otherwise
     * @see #isNull()
     * @see java.util.Objects#nonNull(Object)
     */
    @Beta
    public static <T, E extends Exception> Throwables.Predicate<T, E> notNull() {
        return Fn.NOT_NULL;
    }

    /**
     * Returns a Predicate that tests whether a CharSequence is not empty.
     * A CharSequence is considered not empty if it is not {@code null} and has a length greater than 0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Exception>notEmpty().test("hello");  // returns true
     * Fnn.<String, Exception>notEmpty().test("");       // returns false
     * Fnn.<String, Exception>notEmpty().test(null);     // returns false
     * }</pre>
     *
     * @param <T> the type of the CharSequence to test
     * @param <E> the type of the exception that may be thrown
     * @return a Predicate that returns {@code true} if the input CharSequence is not empty, {@code false} otherwise
     * @see #isEmpty()
     * @see CharSequence#length()
     */
    public static <T extends CharSequence, E extends Exception> Throwables.Predicate<T, E> notEmpty() {
        return (Throwables.Predicate<T, E>) Fn.IS_NOT_EMPTY;
    }

    /**
     * Returns a Predicate that tests whether a CharSequence is not blank.
     * A CharSequence is considered not blank if it is not {@code null}, not empty,
     * and contains at least one non-whitespace character.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Exception>notBlank().test("hello");  // returns true
     * Fnn.<String, Exception>notBlank().test("  ");     // returns false
     * Fnn.<String, Exception>notBlank().test("");       // returns false
     * Fnn.<String, Exception>notBlank().test(null);     // returns false
     * }</pre>
     *
     * @param <T> the type of the CharSequence to test
     * @param <E> the type of the exception that may be thrown
     * @return a Predicate that returns {@code true} if the input CharSequence is not blank, {@code false} otherwise
     * @see #isBlank()
     * @see Character#isWhitespace(char)
     */
    public static <T extends CharSequence, E extends Exception> Throwables.Predicate<T, E> notBlank() {
        return (Throwables.Predicate<T, E>) Fn.IS_NOT_BLANK;
    }

    /**
     * Returns a Predicate that tests whether an array is not empty.
     * An array is considered not empty if it is not {@code null} and has a length greater than 0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Exception>notEmptyArray().test(new String[]{"a"});  // returns true
     * Fnn.<String, Exception>notEmptyArray().test(new String[]{});     // returns false
     * Fnn.<String, Exception>notEmptyArray().test(null);               // returns false
     * }</pre>
     *
     * @param <T> the component type of the array
     * @param <E> the type of the exception that may be thrown
     * @return a Predicate that returns {@code true} if the input array is not empty, {@code false} otherwise
     * @see #isEmptyArray()
     */
    @Beta
    @SuppressWarnings("rawtypes")
    public static <T, E extends Exception> Throwables.Predicate<T[], E> notEmptyArray() {
        return (Throwables.Predicate) Fn.NOT_EMPTY_ARRAY;
    }

    /**
     * Returns a Predicate that tests whether a Collection is not empty.
     * A Collection is considered not empty if it is not {@code null} and has a size greater than 0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<Collection<?>, Exception>notEmptyCollection().test(List.of("a"));       // returns true
     * Fnn.<Collection<?>, Exception>notEmptyCollection().test(new ArrayList<>());  // returns false
     * Fnn.<Collection<?>, Exception>notEmptyCollection().test(null);               // returns false
     * }</pre>
     *
     * @param <T> the type of the Collection to test
     * @param <E> the type of the exception that may be thrown
     * @return a Predicate that returns {@code true} if the input Collection is not empty, {@code false} otherwise
     * @see #isEmptyCollection()
     * @see Collection#isEmpty()
     */
    @Beta
    @SuppressWarnings("rawtypes")
    public static <T extends Collection, E extends Exception> Throwables.Predicate<T, E> notEmptyCollection() {
        return (Throwables.Predicate<T, E>) Fn.NOT_EMPTY_COLLECTION;
    }

    /**
     * Returns a Predicate that tests whether a Map is not empty.
     * A Map is considered not empty if it is not {@code null} and has a size greater than 0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<Map<?, ?>, Exception>notEmptyMap().test(Map.of("a", 1));   // returns true
     * Fnn.<Map<?, ?>, Exception>notEmptyMap().test(new HashMap<>());  // returns false
     * Fnn.<Map<?, ?>, Exception>notEmptyMap().test(null);             // returns false
     * }</pre>
     *
     * @param <T> the type of the Map to test
     * @param <E> the type of the exception that may be thrown
     * @return a Predicate that returns {@code true} if the input Map is not empty, {@code false} otherwise
     * @see #isEmptyMap()
     * @see Map#isEmpty()
     */
    @Beta
    @SuppressWarnings("rawtypes")
    public static <T extends Map, E extends Exception> Throwables.Predicate<T, E> notEmptyMap() {
        return (Throwables.Predicate<T, E>) Fn.NOT_EMPTY_MAP;
    }

    /**
     * Returns a BinaryOperator that throws an {@link IllegalStateException} when invoked, indicating
     * that duplicate keys are not allowed. This merger can be used in {@code Seq.toMap(keyMapper, valueMapper, mergeFunction)}
     * when duplicate keys should cause an immediate failure rather than silent merging.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.BinaryOperator<String, Exception> merger = Fnn.throwingMerger();
     * merger.apply("a", "b");  // throws IllegalStateException
     * }</pre>
     *
     * @param <T> the type of the operands and result of the operator
     * @param <E> the type of the exception that may be thrown
     * @return a BinaryOperator that always throws {@code IllegalStateException} with a message describing the duplicate values
     * @see #ignoringMerger()
     * @see #replacingMerger()
     * @see Seq#toMap(Throwables.Function, Throwables.Function, Throwables.BinaryOperator)
     */
    public static <T, E extends Exception> Throwables.BinaryOperator<T, E> throwingMerger() {
        return BinaryOperators.THROWING_MERGER;
    }

    /**
     * Returns a BinaryOperator that ignores the second value and returns the first value.
     * This merger can be used in {@code Seq.toMap(keyMapper, valueMapper, mergeFunction)} when keeping the first occurrence
     * of duplicate keys is the desired behavior.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.BinaryOperator<String, Exception> merger = Fnn.ignoringMerger();
     * merger.apply("first", "second");  // returns "first"
     * merger.apply("a", "b");           // returns "a"
     * }</pre>
     *
     * @param <T> the type of the operands and result of the operator
     * @param <E> the type of the exception that may be thrown
     * @return a BinaryOperator that always returns the first operand, discarding the second
     * @see #throwingMerger()
     * @see #replacingMerger()
     * @see Seq#toMap(Throwables.Function, Throwables.Function, Throwables.BinaryOperator)
     */
    public static <T, E extends Exception> Throwables.BinaryOperator<T, E> ignoringMerger() {
        return BinaryOperators.IGNORING_MERGER;
    }

    /**
     * Returns a BinaryOperator that replaces the first value with the second value.
     * This merger can be used in {@code Seq.toMap(keyMapper, valueMapper, mergeFunction)} when keeping the last occurrence
     * of duplicate keys is the desired behavior.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.BinaryOperator<String, Exception> merger = Fnn.replacingMerger();
     * merger.apply("first", "second");  // returns "second"
     * merger.apply("a", "b");           // returns "b"
     * }</pre>
     *
     * @param <T> the type of the operands and result of the operator
     * @param <E> the type of the exception that may be thrown
     * @return a BinaryOperator that always returns the second operand, discarding the first
     * @see #throwingMerger()
     * @see #ignoringMerger()
     * @see Seq#toMap(Throwables.Function, Throwables.Function, Throwables.BinaryOperator)
     */
    public static <T, E extends Exception> Throwables.BinaryOperator<T, E> replacingMerger() {
        return BinaryOperators.REPLACING_MERGER;
    }

    /**
     * Returns a Predicate that tests Map.Entry objects by applying the given predicate to the entry's key.
     * The returned predicate extracts the key from the Map.Entry and applies the provided key predicate to it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Integer, Exception>testByKey(k -> k.startsWith("a")).test(new AbstractMap.SimpleEntry<>("apple", 1));  // returns true
     * Fnn.<String, Integer, Exception>testByKey(k -> k.length() > 3).test(Map.entry("hello", 1));                         // returns true
     * Fnn.<String, Integer, Exception>testByKey(k -> k.length() > 3).test(Map.entry("hi", 2));                            // returns false
     * }</pre>
     *
     * @param <K> the type of the key
     * @param <V> the type of the value
     * @param <E> the type of the exception that may be thrown
     * @param predicate the predicate to apply to the entry's key
     * @return a Predicate that tests Map.Entry objects by their keys
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see Map.Entry#getKey()
     */
    public static <K, V, E extends Throwable> Throwables.Predicate<Map.Entry<K, V>, E> testByKey(final Throwables.Predicate<? super K, E> predicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return entry -> predicate.test(entry.getKey());
    }

    /**
     * Returns a Predicate that tests Map.Entry objects by applying the given predicate to the entry's value.
     * The returned predicate extracts the value from the Map.Entry and applies the provided value predicate to it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Integer, Exception>testByValue(v -> v > 0).test(Map.entry("a", 5));   // returns true
     * Fnn.<String, Integer, Exception>testByValue(v -> v > 0).test(Map.entry("a", -1));  // returns false
     * }</pre>
     *
     * @param <K> the type of the key
     * @param <V> the type of the value
     * @param <E> the type of the exception that may be thrown
     * @param predicate the predicate to apply to the entry's value
     * @return a Predicate that tests Map.Entry objects by their values
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see Map.Entry#getValue()
     */
    public static <K, V, E extends Throwable> Throwables.Predicate<Map.Entry<K, V>, E> testByValue(final Throwables.Predicate<? super V, E> predicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return entry -> predicate.test(entry.getValue());
    }

    /**
     * Returns a Consumer that accepts Map.Entry objects and applies the given consumer to the entry's key.
     * The returned consumer extracts the key from the Map.Entry and passes it to the provided key consumer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> keys = new ArrayList<>();
     * Fnn.<String, Integer, Exception>acceptByKey(keys::add).accept(Map.entry("a", 1));   // keys now contains "a"
     * }</pre>
     *
     * @param <K> the type of the key
     * @param <V> the type of the value
     * @param <E> the type of the exception that may be thrown
     * @param consumer the consumer to apply to the entry's key
     * @return a Consumer that processes Map.Entry objects by their keys
     * @throws IllegalArgumentException if {@code consumer} is {@code null}.
     * @see Map.Entry#getKey()
     */
    public static <K, V, E extends Throwable> Throwables.Consumer<Map.Entry<K, V>, E> acceptByKey(final Throwables.Consumer<? super K, E> consumer)
            throws IllegalArgumentException {
        N.checkArgNotNull(consumer, cs.consumer);

        return entry -> consumer.accept(entry.getKey());
    }

    /**
     * Returns a Consumer that accepts Map.Entry objects and applies the given consumer to the entry's value.
     * The returned consumer extracts the value from the Map.Entry and passes it to the provided value consumer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> values = new ArrayList<>();
     * Fnn.<String, Integer, Exception>acceptByValue(values::add).accept(Map.entry("a", 1));   // values now contains 1
     * }</pre>
     *
     * @param <K> the type of the key
     * @param <V> the type of the value
     * @param <E> the type of the exception that may be thrown
     * @param consumer the consumer to apply to the entry's value
     * @return a Consumer that processes Map.Entry objects by their values
     * @throws IllegalArgumentException if {@code consumer} is {@code null}.
     * @see Map.Entry#getValue()
     */
    public static <K, V, E extends Throwable> Throwables.Consumer<Map.Entry<K, V>, E> acceptByValue(final Throwables.Consumer<? super V, E> consumer)
            throws IllegalArgumentException {
        N.checkArgNotNull(consumer, cs.consumer);

        return entry -> consumer.accept(entry.getValue());
    }

    /**
     * Returns a Function that applies the given function to a Map.Entry's key.
     * The returned function extracts the key from the Map.Entry and applies the provided key function to it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Integer, Integer, Exception>applyByKey(k -> k.length()).apply(Map.entry("hello", 1));   // returns 5
     * Fnn.<String, Integer, String, Exception>applyByKey(String::toUpperCase).apply(Map.entry("abc", 2));  // returns "ABC"
     * }</pre>
     *
     * @param <K> the type of the key
     * @param <V> the type of the value
     * @param <R> the type of the result
     * @param <E> the type of the exception that may be thrown
     * @param function the function to apply to the entry's key
     * @return a Function that transforms Map.Entry objects by applying a function to their keys
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see Map.Entry#getKey()
     */
    public static <K, V, R, E extends Throwable> Throwables.Function<Map.Entry<K, V>, R, E> applyByKey(
            final Throwables.Function<? super K, ? extends R, E> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return entry -> function.apply(entry.getKey());
    }

    /**
     * Returns a Function that applies the given function to a Map.Entry's value.
     * The returned function extracts the value from the Map.Entry and applies the provided value function to it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Integer, String, Exception>applyByValue(v -> "val:" + v).apply(Map.entry("a", 42));  // returns "val:42"
     * Fnn.<String, Integer, Integer, Exception>applyByValue(v -> v * 2).apply(Map.entry("a", 5));       // returns 10
     * }</pre>
     *
     * @param <K> the type of the key
     * @param <V> the type of the value
     * @param <R> the type of the result
     * @param <E> the type of the exception that may be thrown
     * @param function the function to apply to the entry's value
     * @return a Function that transforms Map.Entry objects by applying a function to their values
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see Map.Entry#getValue()
     */
    public static <K, V, R, E extends Throwable> Throwables.Function<Map.Entry<K, V>, R, E> applyByValue(
            final Throwables.Function<? super V, ? extends R, E> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return entry -> function.apply(entry.getValue());
    }

    /** The Constant RETURN_FIRST. */
    private static final Throwables.BinaryOperator<Object, Throwable> RETURN_FIRST = (t, u) -> t;

    /**
     * Returns a BinaryOperator that always returns the first of its two operands.
     * This operator ignores the second operand and returns the first operand unchanged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Exception>selectFirst().apply("a", "b");  // returns "a"
     * Fnn.<Integer, Exception>selectFirst().apply(1, 2);     // returns 1
     * }</pre>
     *
     * @param <T> the type of the operands and result of the operator
     * @param <E> the type of the exception that may be thrown
     * @return a BinaryOperator that returns the first operand
     * @see BinaryOperator
     */
    @SuppressWarnings("rawtypes")
    public static <T, E extends Throwable> Throwables.BinaryOperator<T, E> selectFirst() {
        return (Throwables.BinaryOperator) RETURN_FIRST;
    }

    /** The Constant RETURN_SECOND. */
    private static final Throwables.BinaryOperator<Object, Throwable> RETURN_SECOND = (t, u) -> u;

    /**
     * Returns a BinaryOperator that always returns the second of its two operands.
     * This operator ignores the first operand and returns the second operand unchanged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Exception>selectSecond().apply("a", "b");  // returns "b"
     * Fnn.<Integer, Exception>selectSecond().apply(1, 2);     // returns 2
     * }</pre>
     *
     * @param <T> the type of the operands and result of the operator
     * @param <E> the type of the exception that may be thrown
     * @return a BinaryOperator that returns the second operand
     * @see BinaryOperator
     */
    @SuppressWarnings("rawtypes")
    public static <T, E extends Throwable> Throwables.BinaryOperator<T, E> selectSecond() {
        return (Throwables.BinaryOperator) RETURN_SECOND;
    }

    /** The Constant MIN. */
    @SuppressWarnings("rawtypes")
    private static final Throwables.BinaryOperator<Comparable, Throwable> MIN = (t, u) -> Comparators.NULL_LAST_COMPARATOR.compare(t, u) <= 0 ? t : u;

    /**
     * Returns a BinaryOperator that returns the minimum of two Comparable values.
     * The comparison is performed using the natural ordering of the Comparable type.
     *
     * <p>Null values are considered greater than {@code non-null} values, so a {@code non-null} value
     * will always be chosen over {@code null} when comparing. If the values are equal, the first value is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<Integer, Exception>min().apply(3, 5);     // returns 3
     * Fnn.<String, Exception>min().apply("a", "b");  // returns "a"
     * }</pre>
     *
     * @param <T> the type of the Comparable operands and result
     * @param <E> the type of the exception that may be thrown
     * @return a BinaryOperator that returns the smaller of two Comparable values
     * @see Comparable#compareTo(Object)
     */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public static <T extends Comparable<? super T>, E extends Throwable> Throwables.BinaryOperator<T, E> min() {
        return (Throwables.BinaryOperator) MIN;
    }

    /**
     * Returns a BinaryOperator that returns the minimum of two values according to the specified Comparator.
     * If the comparator indicates the values are equal, the first value is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<Integer, Exception> min(Comparator.<Integer> naturalOrder()).apply(3, 5);  // returns 3
     * Fnn.<Integer, Exception> min(Comparator.<Integer> reverseOrder()).apply(3, 5);  // returns 5
     * }</pre>
     *
     * @param <T> the type of the operands and result of the operator
     * @param <E> the type of the exception that may be thrown
     * @param comparator the Comparator to use for comparing values
     * @return a BinaryOperator that returns the smaller of two values according to the comparator
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @see Comparator#compare(Object, Object)
     */
    public static <T, E extends Throwable> Throwables.BinaryOperator<T, E> min(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return (t, u) -> comparator.compare(t, u) <= 0 ? t : u;
    }

    /**
     * Returns a BinaryOperator that returns the minimum of two values by comparing the results of applying a key extractor function.
     * The key extractor function is applied to both operands and the resulting Comparable values are compared.
     *
     * <p>Null keys are considered greater than {@code non-null} keys, so the operand with a {@code non-null}
     * key will always be chosen over one with a {@code null} key. If the extracted keys are equal, the first operand is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Exception>minBy(String::length).apply("hi", "hello");  // returns "hi"
     * Fnn.<String, Exception>minBy(String::length).apply("ab", "cd");     // returns "ab" (equal length, first returned)
     * }</pre>
     *
     * @param <T> the type of the operands and result of the operator
     * @param <E> the type of the exception that may be thrown
     * @param keyExtractor the function to extract a Comparable key from each operand
     * @return a BinaryOperator that returns the operand with the smaller extracted key
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @see Comparable#compareTo(Object)
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static <T, E extends Throwable> Throwables.BinaryOperator<T, E> minBy(final Throwables.Function<? super T, ? extends Comparable, E> keyExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (t, u) -> Comparators.NULL_LAST_COMPARATOR.compare(keyExtractor.apply(t), keyExtractor.apply(u)) <= 0 ? t : u;
    }

    /** The Constant MIN_BY_KEY. */
    @SuppressWarnings("rawtypes")
    private static final Throwables.BinaryOperator<Map.Entry<Comparable, Object>, Throwable> MIN_BY_KEY = (t,
            u) -> Comparators.NULL_LAST_COMPARATOR.compare(t.getKey(), u.getKey()) <= 0 ? t : u;

    /**
     * Returns a BinaryOperator that returns the minimum of two Map.Entry objects by comparing their keys.
     * The keys must be Comparable and are compared using their natural ordering.
     *
     * <p>Null keys are considered greater than {@code non-null} keys, so the entry with a {@code non-null}
     * key will always be chosen over one with a {@code null} key. If the keys are equal, the first entry is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the entry with the smallest key in a map
     * Seq<Map.Entry<String, Integer>, Exception> entrySeq = Seq.of(N.asMap("b", 2, "a", 1));
     * Nullable<Map.Entry<String, Integer>> minEntry = entrySeq.reduce(Fnn.minByKey());   // Nullable of a=1
     * }</pre>
     *
     * @param <K> the type of the Comparable key
     * @param <V> the type of the value
     * @param <E> the type of the exception that may be thrown
     * @return a BinaryOperator that returns the Map.Entry with the smaller key
     * @see #minByValue()
     * @see #maxByKey()
     */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public static <K extends Comparable<? super K>, V, E extends Throwable> Throwables.BinaryOperator<Map.Entry<K, V>, E> minByKey() {
        return (Throwables.BinaryOperator) MIN_BY_KEY;
    }

    /** The Constant MIN_BY_VALUE. */
    @SuppressWarnings("rawtypes")
    private static final Throwables.BinaryOperator<Map.Entry<Object, Comparable>, Throwable> MIN_BY_VALUE = (t,
            u) -> Comparators.NULL_LAST_COMPARATOR.compare(t.getValue(), u.getValue()) <= 0 ? t : u;

    /**
     * Returns a BinaryOperator that returns the minimum of two Map.Entry objects by comparing their values.
     * The values must be Comparable and are compared using their natural ordering.
     *
     * <p>Null values are considered greater than {@code non-null} values, so the entry with a {@code non-null}
     * value will always be chosen over one with a {@code null} value. If the values are equal, the first entry is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the entry with the smallest value in a map
     * Seq<Map.Entry<String, Integer>, Exception> entrySeq = Seq.of(N.asMap("a", 2, "b", 1));
     * Nullable<Map.Entry<String, Integer>> minEntry = entrySeq.reduce(Fnn.minByValue());   // Nullable of b=1
     * }</pre>
     *
     * @param <K> the type of the key
     * @param <V> the type of the Comparable value
     * @param <E> the type of the exception that may be thrown
     * @return a BinaryOperator that returns the Map.Entry with the smaller value
     * @see #minByKey()
     * @see #maxByValue()
     */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public static <K, V extends Comparable<? super V>, E extends Throwable> Throwables.BinaryOperator<Map.Entry<K, V>, E> minByValue() {
        return (Throwables.BinaryOperator) MIN_BY_VALUE;
    }

    /** The Constant MAX. */
    @SuppressWarnings("rawtypes")
    private static final Throwables.BinaryOperator<Comparable, Throwable> MAX = (t, u) -> N.compare(t, u) >= 0 ? t : u;

    /**
     * Returns a BinaryOperator that returns the maximum of two Comparable values.
     * The comparison is performed using the natural ordering of the Comparable type.
     *
     * <p>Null values are considered less than {@code non-null} values, so a {@code non-null} value
     * will always be chosen over {@code null} when comparing. If the values are equal, the first value is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<Integer, Exception>max().apply(3, 5);     // returns 5
     * Fnn.<String, Exception>max().apply("a", "b");  // returns "b"
     * }</pre>
     *
     * @param <T> the type of the Comparable operands and result
     * @param <E> the type of the exception that may be thrown
     * @return a BinaryOperator that returns the larger of two Comparable values
     * @see Comparable#compareTo(Object)
     */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public static <T extends Comparable<? super T>, E extends Throwable> Throwables.BinaryOperator<T, E> max() {
        return (Throwables.BinaryOperator) MAX;
    }

    /**
     * Returns a BinaryOperator that returns the maximum of two values according to the specified Comparator.
     * If the comparator indicates the values are equal, the first value is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<Integer, Exception> max(Comparator.<Integer> naturalOrder()).apply(3, 5);  // returns 5
     * Fnn.<Integer, Exception> max(Comparator.<Integer> reverseOrder()).apply(3, 5);  // returns 3
     * }</pre>
     *
     * @param <T> the type of the operands and result of the operator
     * @param <E> the type of the exception that may be thrown
     * @param comparator the Comparator to use for comparing values
     * @return a BinaryOperator that returns the larger of two values according to the comparator
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @see Comparator#compare(Object, Object)
     */
    public static <T, E extends Throwable> Throwables.BinaryOperator<T, E> max(final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        return (t, u) -> comparator.compare(t, u) >= 0 ? t : u;
    }

    /**
     * Returns a BinaryOperator that returns the maximum of two values by comparing the results of applying a key extractor function.
     * The key extractor function is applied to both operands and the resulting Comparable values are compared.
     *
     * <p>Null keys are considered less than {@code non-null} keys, so the operand with a {@code non-null}
     * key will always be chosen over one with a {@code null} key. If the extracted keys are equal, the first operand is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Exception>maxBy(String::length).apply("hi", "hello");  // returns "hello"
     * Fnn.<String, Exception>maxBy(String::length).apply("ab", "cd");     // returns "ab" (equal length, first returned)
     * }</pre>
     *
     * @param <T> the type of the operands and result of the operator
     * @param <E> the type of the exception that may be thrown
     * @param keyExtractor the function to extract a Comparable key from each operand
     * @return a BinaryOperator that returns the operand with the larger extracted key
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @see Comparable#compareTo(Object)
     */
    @SuppressWarnings("rawtypes")
    public static <T, E extends Throwable> Throwables.BinaryOperator<T, E> maxBy(final Throwables.Function<? super T, ? extends Comparable, E> keyExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return (t, u) -> N.compare(keyExtractor.apply(t), keyExtractor.apply(u)) >= 0 ? t : u;
    }

    /** The Constant MAX_BY_KEY. */
    @SuppressWarnings("rawtypes")
    private static final Throwables.BinaryOperator<Map.Entry<Comparable, Object>, Throwable> MAX_BY_KEY = (t, u) -> N.compare(t.getKey(), u.getKey()) >= 0 ? t
            : u;

    /**
     * Returns a BinaryOperator that returns the maximum of two Map.Entry objects by comparing their keys.
     * The keys must be Comparable and are compared using their natural ordering.
     *
     * <p>Null keys are considered less than {@code non-null} keys, so the entry with a {@code non-null}
     * key will always be chosen over one with a {@code null} key. If the keys are equal, the first entry is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Integer, Exception>maxByKey().apply(Map.entry("a", 1), Map.entry("b", 2));  // returns Entry("b",2)
     * Fnn.<String, Integer, Exception>maxByKey().apply(Map.entry("x", 1), Map.entry("x", 2));  // returns Entry("x",1)
     * }</pre>
     *
     * @param <K> the type of the Comparable key
     * @param <V> the type of the value
     * @param <E> the type of the exception that may be thrown
     * @return a BinaryOperator that returns the Map.Entry with the larger key
     * @see Map.Entry#getKey()
     * @see Comparable#compareTo(Object)
     */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public static <K extends Comparable<? super K>, V, E extends Throwable> Throwables.BinaryOperator<Map.Entry<K, V>, E> maxByKey() {
        return (Throwables.BinaryOperator) MAX_BY_KEY;
    }

    /** The Constant MAX_BY_VALUE. */
    @SuppressWarnings("rawtypes")
    private static final Throwables.BinaryOperator<Map.Entry<Object, Comparable>, Throwable> MAX_BY_VALUE = (t,
            u) -> N.compare(t.getValue(), u.getValue()) >= 0 ? t : u;

    /**
     * Returns a BinaryOperator that returns the maximum of two Map.Entry objects by comparing their values.
     * The values must be Comparable and are compared using their natural ordering.
     *
     * <p>Null values are considered less than {@code non-null} values, so the entry with a {@code non-null}
     * value will always be chosen over one with a {@code null} value. If the values are equal, the first entry is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.<String, Integer, Exception>maxByValue().apply(Map.entry("a", 1), Map.entry("b", 2));  // returns Entry("b",2)
     * Fnn.<String, Integer, Exception>maxByValue().apply(Map.entry("a", 5), Map.entry("b", 5));  // returns Entry("a",5)
     * }</pre>
     *
     * @param <K> the type of the key
     * @param <V> the type of the Comparable value
     * @param <E> the type of the exception that may be thrown
     * @return a BinaryOperator that returns the Map.Entry with the larger value
     * @see Map.Entry#getValue()
     * @see Comparable#compareTo(Object)
     */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public static <K, V extends Comparable<? super V>, E extends Throwable> Throwables.BinaryOperator<Map.Entry<K, V>, E> maxByValue() {
        return (Throwables.BinaryOperator) MAX_BY_VALUE;
    }

    /**
     * Returns a Predicate that represents the logical negation of the given predicate.
     * When evaluated, the returned predicate returns {@code true} if the given predicate returns {@code false}, and vice versa.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.not((Throwables.Predicate<String, Exception>) s -> s.isEmpty()).test("");       // returns false
     * Fnn.not((Throwables.Predicate<String, Exception>) s -> s.isEmpty()).test("hello");  // returns true
     * }</pre>
     *
     * @param <T> the type of the input to the predicate
     * @param <E> the type of the exception that may be thrown
     * @param predicate the predicate to negate
     * @return a Predicate that represents the logical negation of the given predicate
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see Predicate#negate()
     */
    public static <T, E extends Throwable> Throwables.Predicate<T, E> not(final Throwables.Predicate<? super T, E> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return t -> !predicate.test(t);
    }

    /**
     * Returns a BiPredicate that represents the logical negation of the given bi-predicate.
     * When evaluated, the returned bi-predicate returns {@code true} if the given bi-predicate returns {@code false}, and vice versa.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.not((Throwables.BiPredicate<String, Integer, Exception>) (s, i) -> s.length() > i).test("hi", 5);     // returns true
     * Fnn.not((Throwables.BiPredicate<String, Integer, Exception>) (s, i) -> s.length() > i).test("hello", 3);  // returns false
     * }</pre>
     *
     * @param <T> the type of the first argument to the predicate
     * @param <U> the type of the second argument to the predicate
     * @param <E> the type of the exception that may be thrown
     * @param biPredicate the bi-predicate to negate
     * @return a BiPredicate that represents the logical negation of the given bi-predicate
     * @throws IllegalArgumentException if {@code biPredicate} is {@code null}.
     * @see BiPredicate#negate()
     */
    public static <T, U, E extends Throwable> Throwables.BiPredicate<T, U, E> not(final Throwables.BiPredicate<? super T, ? super U, E> biPredicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(biPredicate, cs.biPredicate);

        return (t, u) -> !biPredicate.test(t, u);
    }

    /**
     * Returns a TriPredicate that represents the logical negation of the given tri-predicate.
     * When evaluated, the returned tri-predicate returns {@code true} if the given tri-predicate returns {@code false}, and vice versa.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Fnn.not((Throwables.TriPredicate<String, Integer, Boolean, Exception>) (s, i, b) -> s.length() > i && b)
     *     .test("hi", 5, true);                                                      // returns true (negation of false && true)
     * }</pre>
     *
     * @param <A> the type of the first argument to the predicate
     * @param <B> the type of the second argument to the predicate
     * @param <C> the type of the third argument to the predicate
     * @param <E> the type of the exception that may be thrown
     * @param triPredicate the tri-predicate to negate
     * @return a TriPredicate that represents the logical negation of the given tri-predicate
     * @throws IllegalArgumentException if {@code triPredicate} is {@code null}.
     */
    public static <A, B, C, E extends Throwable> Throwables.TriPredicate<A, B, C, E> not(
            final Throwables.TriPredicate<? super A, ? super B, ? super C, E> triPredicate) throws IllegalArgumentException {
        N.checkArgNotNull(triPredicate, cs.triPredicate);

        return (a, b, c) -> !triPredicate.test(a, b, c);
    }

    /**
     * Returns a stateful Predicate that returns {@code true} for at most the specified number of evaluations.
     * The predicate maintains an internal counter that decrements with each test, returning {@code true}
     * while the counter is positive and {@code false} once it reaches zero. Its atomic counter prevents
     * concurrent evaluations from exceeding the limit. In a parallel stream, the accepted elements are
     * selected by invocation order and are not guaranteed to be the first elements in encounter order.
     *
     * <p><b>Note:</b> This predicate is stateful and should not be saved or cached for reuse.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Predicate<String, Exception> pred = Fnn.atMost(2);
     * pred.test("a");  // returns true (first call)
     * pred.test("b");  // returns true (second call)
     * pred.test("c");  // returns false (count exhausted)
     * Fnn.atMost(-1);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param <T> the type of the input to the predicate
     * @param <E> the type of the exception that may be thrown
     * @param count the maximum number of times the predicate should return {@code true}; must not be negative
     * @return a stateful Predicate that returns {@code true} for the first {@code count} evaluations,
     *         then {@code false} for all subsequent evaluations
     * @throws IllegalArgumentException if {@code count} is negative.
     */
    @Beta
    @Stateful
    public static <T, E extends Throwable> Throwables.Predicate<T, E> atMost(final int count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        return new Throwables.Predicate<>() {
            private final AtomicInteger counter = new AtomicInteger(count);

            @Override
            public boolean test(final T t) {
                // The counter never grows, so once it reads 0 the answer is final: a plain volatile read
                // avoids a CAS (and, in parallel use, cache-line contention) on every exhausted call.
                return counter.get() > 0 && counter.getAndUpdate(i -> i > 0 ? i - 1 : 0) > 0;
            }
        };
    }

    /**
     * Converts a standard Java Supplier to a Throwables.Supplier.
     * If the input is already a Throwables.Supplier, it is returned as-is.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.util.function.Supplier<String> javaSupplier = () -> "hello";
     * Throwables.Supplier<String, Exception> throwableSupplier = Fnn.from(javaSupplier);
     * throwableSupplier.get();  // returns "hello"
     * }</pre>
     *
     * @param <T> the type of results supplied by the supplier
     * @param <E> the type of the exception that may be thrown
     * @param supplier the Java Supplier to convert
     * @return a Throwables.Supplier that delegates to the given supplier
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @see java.util.function.Supplier
     */
    @Beta
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static <T, E extends Throwable> Throwables.Supplier<T, E> from(final java.util.function.Supplier<? extends T> supplier)
            throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        return supplier instanceof Throwables.Supplier ? ((Throwables.Supplier) supplier) : supplier::get;
    }

    /**
     * Converts a standard Java IntFunction to a Throwables.IntFunction.
     * If the input is already a Throwables.IntFunction, it is returned as-is.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.util.function.IntFunction<String> javaFunc = i -> "value" + i;
     * Throwables.IntFunction<String, Exception> throwableFunc = Fnn.from(javaFunc);
     * throwableFunc.apply(5);  // returns "value5"
     * }</pre>
     *
     * @param <T> the type of the result of the function
     * @param <E> the type of the exception that may be thrown
     * @param function the Java IntFunction to convert
     * @return a Throwables.IntFunction that delegates to the given function
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see java.util.function.IntFunction
     */
    @Beta
    @SuppressWarnings("rawtypes")
    public static <T, E extends Throwable> Throwables.IntFunction<T, E> from(final java.util.function.IntFunction<? extends T> function)
            throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return function instanceof Throwables.IntFunction ? ((Throwables.IntFunction) function) : function::apply;
    }

    /**
     * Converts a standard Java Predicate to a Throwables.Predicate.
     * If the input is already a Throwables.Predicate, it is returned as-is.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.util.function.Predicate<String> javaPred = s -> s.length() > 3;
     * Throwables.Predicate<String, Exception> throwablePred = Fnn.from(javaPred);
     * throwablePred.test("hello");  // returns true
     * }</pre>
     *
     * @param <T> the type of the input to the predicate
     * @param <E> the type of the exception that may be thrown
     * @param predicate the Java Predicate to convert
     * @return a Throwables.Predicate that delegates to the given predicate
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see java.util.function.Predicate
     */
    @Beta
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static <T, E extends Throwable> Throwables.Predicate<T, E> from(final java.util.function.Predicate<? super T> predicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return predicate instanceof Throwables.Predicate ? ((Throwables.Predicate) predicate) : predicate::test;
    }

    /**
     * Converts a standard Java BiPredicate to a Throwables.BiPredicate.
     * If the input is already a Throwables.BiPredicate, it is returned as-is.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.util.function.BiPredicate<String, Integer> javaPred = (s, i) -> s.length() > i;
     * Throwables.BiPredicate<String, Integer, Exception> throwablePred = Fnn.from(javaPred);
     * throwablePred.test("hello", 3);  // returns true
     * }</pre>
     *
     * @param <T> the type of the first argument to the predicate
     * @param <U> the type of the second argument to the predicate
     * @param <E> the type of the exception that may be thrown
     * @param predicate the Java BiPredicate to convert
     * @return a Throwables.BiPredicate that delegates to the given predicate
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see java.util.function.BiPredicate
     */
    @Beta
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static <T, U, E extends Throwable> Throwables.BiPredicate<T, U, E> from(final java.util.function.BiPredicate<? super T, ? super U> predicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return predicate instanceof Throwables.BiPredicate ? ((Throwables.BiPredicate) predicate) : predicate::test;
    }

    /**
     * Converts a standard Java Consumer to a Throwables.Consumer.
     * If the input is already a Throwables.Consumer, it is returned as-is.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.util.function.Consumer<String> javaConsumer = s -> System.out.println(s);
     * Throwables.Consumer<String, Exception> throwableConsumer = Fnn.from(javaConsumer);
     * throwableConsumer.accept("hello");  // prints "hello"
     * }</pre>
     *
     * @param <T> the type of the input to the consumer
     * @param <E> the type of the exception that may be thrown
     * @param consumer the Java Consumer to convert
     * @return a Throwables.Consumer that delegates to the given consumer
     * @throws IllegalArgumentException if {@code consumer} is {@code null}.
     * @see java.util.function.Consumer
     */
    @Beta
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static <T, E extends Throwable> Throwables.Consumer<T, E> from(final java.util.function.Consumer<? super T> consumer)
            throws IllegalArgumentException {
        N.checkArgNotNull(consumer, cs.consumer);

        return consumer instanceof Throwables.Consumer ? ((Throwables.Consumer) consumer) : consumer::accept;
    }

    /**
     * Converts a standard Java BiConsumer to a Throwables.BiConsumer.
     * If the input is already a Throwables.BiConsumer, it is returned as-is.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.util.function.BiConsumer<String, Integer> javaBiConsumer = (s, i) -> System.out.println(s + "=" + i);
     * Throwables.BiConsumer<String, Integer, Exception> throwableBiConsumer = Fnn.from(javaBiConsumer);
     * throwableBiConsumer.accept("count", 5);  // prints "count=5"
     * }</pre>
     *
     * @param <T> the type of the first argument to the consumer
     * @param <U> the type of the second argument to the consumer
     * @param <E> the type of the exception that may be thrown
     * @param consumer the Java BiConsumer to convert
     * @return a Throwables.BiConsumer that delegates to the given consumer
     * @throws IllegalArgumentException if {@code consumer} is {@code null}.
     * @see java.util.function.BiConsumer
     */
    @Beta
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static <T, U, E extends Throwable> Throwables.BiConsumer<T, U, E> from(final java.util.function.BiConsumer<? super T, ? super U> consumer)
            throws IllegalArgumentException {
        N.checkArgNotNull(consumer, cs.consumer);

        return consumer instanceof Throwables.BiConsumer ? ((Throwables.BiConsumer) consumer) : consumer::accept;
    }

    /**
     * Converts a standard Java Function to a Throwables.Function.
     * If the input is already a Throwables.Function, it is returned as-is.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.util.function.Function<String, Integer> javaFunc = String::length;
     * Throwables.Function<String, Integer, Exception> throwableFunc = Fnn.from(javaFunc);
     * throwableFunc.apply("hello");  // returns 5
     * }</pre>
     *
     * @param <T> the type of the input to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of the exception that may be thrown
     * @param function the Java Function to convert
     * @return a Throwables.Function that delegates to the given function
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see java.util.function.Function
     */
    @Beta
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static <T, R, E extends Throwable> Throwables.Function<T, R, E> from(final java.util.function.Function<? super T, ? extends R> function)
            throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return function instanceof Throwables.Function ? ((Throwables.Function) function) : function::apply;
    }

    /**
     * Converts a standard Java BiFunction to a Throwables.BiFunction.
     * If the input is already a Throwables.BiFunction, it is returned as-is.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.util.function.BiFunction<String, Integer, String> javaFunc = (s, i) -> s + i;
     * Throwables.BiFunction<String, Integer, String, Exception> throwableFunc = Fnn.from(javaFunc);
     * throwableFunc.apply("val", 5);  // returns "val5"
     * }</pre>
     *
     * @param <T> the type of the first argument to the function
     * @param <U> the type of the second argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of the exception that may be thrown
     * @param function the Java BiFunction to convert
     * @return a Throwables.BiFunction that delegates to the given function
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see java.util.function.BiFunction
     */
    @Beta
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static <T, U, R, E extends Throwable> Throwables.BiFunction<T, U, R, E> from(
            final java.util.function.BiFunction<? super T, ? super U, ? extends R> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return function instanceof Throwables.BiFunction ? ((Throwables.BiFunction) function) : function::apply;
    }

    /**
     * Converts a standard Java UnaryOperator to a Throwables.UnaryOperator.
     * If the input is already a Throwables.UnaryOperator, it is returned as-is.
     * This allows seamless integration of standard Java operators in contexts requiring exception-throwing operators.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * UnaryOperator<String> javaOp = String::toUpperCase;
     * Throwables.UnaryOperator<String, IOException> throwableOp = Fnn.from(javaOp);
     * }</pre>
     *
     * @param <T> the type of the operand and result of the operator
     * @param <E> the type of the exception that may be thrown
     * @param operator the Java UnaryOperator to convert
     * @return a Throwables.UnaryOperator that delegates to the given operator
     * @throws IllegalArgumentException if {@code operator} is {@code null}.
     * @see java.util.function.UnaryOperator
     */
    @Beta
    @SuppressWarnings("rawtypes")
    public static <T, E extends Throwable> Throwables.UnaryOperator<T, E> from(final java.util.function.UnaryOperator<T> operator)
            throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        return operator instanceof Throwables.UnaryOperator ? ((Throwables.UnaryOperator) operator) : operator::apply;
    }

    /**
     * Converts a standard Java BinaryOperator to a Throwables.BinaryOperator.
     * If the input is already a Throwables.BinaryOperator, it is returned as-is.
     * This allows seamless integration of standard Java operators in contexts requiring exception-throwing operators.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BinaryOperator<Integer> javaOp = Integer::sum;
     * Throwables.BinaryOperator<Integer, IOException> throwableOp = Fnn.from(javaOp);
     * }</pre>
     *
     * @param <T> the type of the operands and result of the operator
     * @param <E> the type of the exception that may be thrown
     * @param operator the Java BinaryOperator to convert
     * @return a Throwables.BinaryOperator that delegates to the given operator
     * @throws IllegalArgumentException if {@code operator} is {@code null}.
     * @see java.util.function.BinaryOperator
     */
    @Beta
    @SuppressWarnings("rawtypes")
    public static <T, E extends Throwable> Throwables.BinaryOperator<T, E> from(final java.util.function.BinaryOperator<T> operator)
            throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        return operator instanceof Throwables.BinaryOperator ? ((Throwables.BinaryOperator) operator) : operator::apply;
    }

    /**
     * Returns the provided Throwables.Supplier as-is.
     * This is a shorthand identity method that can help with type inference in certain contexts,
     * particularly when passing lambda expressions or method references to generic methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Supplier<String, IOException> supplier = Fnn.s(() -> readFromFile());
     * }</pre>
     *
     * @param <T> the type of results supplied by the supplier
     * @param <E> the type of the exception that may be thrown
     * @param supplier the supplier to return
     * @return the supplier unchanged
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    @Beta
    public static <T, E extends Throwable> Throwables.Supplier<T, E> s(final Throwables.Supplier<T, E> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        return supplier;
    }

    /**
     * Creates a Throwables.Supplier by partially applying a function to a fixed argument.
     * The returned supplier will invoke the function with the provided argument when called.
     * This is useful for converting a function with a known argument into a parameterless supplier.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Function<Integer, String, IOException> func = i -> readLine(i);
     * Throwables.Supplier<String, IOException> supplier = Fnn.s(5, func); // returns a supplier that reads line 5
     * }</pre>
     *
     * @param <A> the type of the fixed argument
     * @param <T> the type of the result
     * @param <E> the type of the exception that may be thrown
     * @param a the fixed argument to apply to the function
     * @param function the function to partially apply
     * @return a Supplier that applies the function to the fixed argument
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     */
    @Beta
    public static <A, T, E extends Throwable> Throwables.Supplier<T, E> s(final A a, final Throwables.Function<? super A, ? extends T, E> function)
            throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return () -> function.apply(a);
    }

    /**
     * Returns the provided Throwables.Predicate as-is.
     * This is a shorthand identity method that can help with type inference in certain contexts,
     * particularly when passing lambda expressions or method references to generic methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Predicate<String, IOException> predicate = Fnn.p(s -> validateWithIO(s));
     * }</pre>
     *
     * @param <T> the type of the input to the predicate
     * @param <E> the type of the exception that may be thrown
     * @param predicate the predicate to return
     * @return the predicate unchanged
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #from(java.util.function.Predicate)
     */
    @Beta
    public static <T, E extends Throwable> Throwables.Predicate<T, E> p(final Throwables.Predicate<T, E> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return predicate;
    }

    /**
     * Creates a Throwables.Predicate by partially applying a BiPredicate to a fixed first argument.
     * The returned predicate will invoke the bi-predicate with the fixed argument and the test input.
     * This is useful for creating specialized predicates from more general bi-predicates.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.BiPredicate<String, Integer, IOException> biPred = (prefix, len) -> checkLength(prefix, len);
     * Throwables.Predicate<Integer, IOException> pred = Fnn.p("test", biPred); // predicate with first argument fixed to "test"
     * }</pre>
     *
     * @param <A> the type of the fixed first argument
     * @param <T> the type of the input to the resulting predicate
     * @param <E> the type of the exception that may be thrown
     * @param a the fixed first argument to apply to the bi-predicate
     * @param biPredicate the bi-predicate to partially apply
     * @return a Predicate that applies the bi-predicate with the fixed first argument
     * @throws IllegalArgumentException if {@code biPredicate} is {@code null}.
     */
    @Beta
    public static <A, T, E extends Throwable> Throwables.Predicate<T, E> p(final A a, final Throwables.BiPredicate<? super A, ? super T, E> biPredicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(biPredicate, cs.biPredicate);

        return t -> biPredicate.test(a, t);
    }

    /**
     * Creates a Throwables.Predicate by partially applying a TriPredicate to fixed first and second arguments.
     * The returned predicate will invoke the tri-predicate with the fixed arguments and the test input.
     * This enables converting a three-argument predicate into a single-argument predicate by fixing two parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.TriPredicate<String, Integer, String, IOException> triPred = (prefix, len, str) -> validate(prefix, len, str);
     * Throwables.Predicate<String, IOException> pred = Fnn.p("prefix", 10, triPred);
     * }</pre>
     *
     * @param <A> the type of the fixed first argument
     * @param <B> the type of the fixed second argument
     * @param <T> the type of the input to the resulting predicate
     * @param <E> the type of the exception that may be thrown
     * @param a the fixed first argument to apply to the tri-predicate
     * @param b the fixed second argument to apply to the tri-predicate
     * @param triPredicate the tri-predicate to partially apply
     * @return a Predicate that applies the tri-predicate with the fixed arguments
     * @throws IllegalArgumentException if {@code triPredicate} is {@code null}.
     */
    @Beta
    public static <A, B, T, E extends Throwable> Throwables.Predicate<T, E> p(final A a, final B b,
            final Throwables.TriPredicate<? super A, ? super B, ? super T, E> triPredicate) throws IllegalArgumentException {
        N.checkArgNotNull(triPredicate, cs.triPredicate);

        return t -> triPredicate.test(a, b, t);
    }

    /**
     * Returns the provided Throwables.BiPredicate as-is.
     * This is a shorthand identity method that can help with type inference in certain contexts,
     * particularly when passing lambda expressions or method references to generic methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.BiPredicate<String, Integer, IOException> biPred = Fnn.p((s, i) -> checkWithIO(s, i));
     * }</pre>
     *
     * @param <T> the type of the first argument to the predicate
     * @param <U> the type of the second argument to the predicate
     * @param <E> the type of the exception that may be thrown
     * @param biPredicate the bi-predicate to return
     * @return the bi-predicate unchanged
     * @throws IllegalArgumentException if {@code biPredicate} is {@code null}.
     * @see #from(java.util.function.BiPredicate)
     */
    @Beta
    public static <T, U, E extends Throwable> Throwables.BiPredicate<T, U, E> p(final Throwables.BiPredicate<T, U, E> biPredicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(biPredicate, cs.biPredicate);

        return biPredicate;
    }

    /**
     * Creates a Throwables.BiPredicate by partially applying a TriPredicate to a fixed first argument.
     * The returned bi-predicate will invoke the tri-predicate with the fixed argument and the two test inputs.
     * This is useful for creating specialized bi-predicates from more general tri-predicates.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.TriPredicate<String, Integer, String, IOException> triPred = (prefix, len, suffix) -> validate(prefix, len, suffix);
     * Throwables.BiPredicate<Integer, String, IOException> biPred = Fnn.p("prefix", triPred);
     * }</pre>
     *
     * @param <A> the type of the fixed first argument
     * @param <T> the type of the first argument to the resulting bi-predicate
     * @param <U> the type of the second argument to the resulting bi-predicate
     * @param <E> the type of the exception that may be thrown
     * @param a the fixed first argument to apply to the tri-predicate
     * @param triPredicate the tri-predicate to partially apply
     * @return a BiPredicate that applies the tri-predicate with the fixed first argument
     * @throws IllegalArgumentException if {@code triPredicate} is {@code null}.
     */
    @Beta
    public static <A, T, U, E extends Throwable> Throwables.BiPredicate<T, U, E> p(final A a,
            final Throwables.TriPredicate<? super A, ? super T, ? super U, E> triPredicate) throws IllegalArgumentException {
        N.checkArgNotNull(triPredicate, cs.triPredicate);

        return (t, u) -> triPredicate.test(a, t, u);
    }

    /**
     * Returns the provided Throwables.TriPredicate as-is.
     * This is a shorthand identity method that can help with type inference in certain contexts,
     * particularly when passing lambda expressions or method references to generic methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.TriPredicate<String, Integer, Boolean, IOException> triPred = Fnn.p((s, i, b) -> checkWithIO(s, i, b));
     * }</pre>
     *
     * @param <A> the type of the first argument to the predicate
     * @param <B> the type of the second argument to the predicate
     * @param <C> the type of the third argument to the predicate
     * @param <E> the type of the exception that may be thrown
     * @param triPredicate the tri-predicate to return
     * @return the tri-predicate unchanged
     * @throws IllegalArgumentException if {@code triPredicate} is {@code null}.
     */
    @Beta
    public static <A, B, C, E extends Throwable> Throwables.TriPredicate<A, B, C, E> p(final Throwables.TriPredicate<A, B, C, E> triPredicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(triPredicate, cs.triPredicate);

        return triPredicate;
    }

    /**
     * Returns the provided Throwables.Consumer as-is.
     * This is a shorthand identity method that can help with type inference in certain contexts,
     * particularly when passing lambda expressions or method references to generic methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Consumer<String, IOException> consumer = Fnn.c(s -> writeToFile(s));
     * }</pre>
     *
     * @param <T> the type of the input to the consumer
     * @param <E> the type of the exception that may be thrown
     * @param consumer the consumer to return
     * @return the consumer unchanged
     * @throws IllegalArgumentException if {@code consumer} is {@code null}.
     * @see #from(java.util.function.Consumer)
     */
    @Beta
    public static <T, E extends Throwable> Throwables.Consumer<T, E> c(final Throwables.Consumer<T, E> consumer) throws IllegalArgumentException {
        N.checkArgNotNull(consumer, cs.consumer);

        return consumer;
    }

    /**
     * Creates a Throwables.Consumer by partially applying a BiConsumer to a fixed first argument.
     * The returned consumer will invoke the bi-consumer with the fixed argument and the consumed input.
     * This is useful for creating specialized consumers from more general bi-consumers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.BiConsumer<String, Integer, IOException> biCons = (prefix, num) -> write(prefix, num);
     * Throwables.Consumer<Integer, IOException> cons = Fnn.c("Log:", biCons); // consumer with first argument fixed to "Log:"
     * }</pre>
     *
     * @param <A> the type of the fixed first argument
     * @param <T> the type of the input to the resulting consumer
     * @param <E> the type of the exception that may be thrown
     * @param a the fixed first argument to apply to the bi-consumer
     * @param biConsumer the bi-consumer to partially apply
     * @return a Consumer that applies the bi-consumer with the fixed first argument
     * @throws IllegalArgumentException if {@code biConsumer} is {@code null}.
     */
    @Beta
    public static <A, T, E extends Throwable> Throwables.Consumer<T, E> c(final A a, final Throwables.BiConsumer<? super A, ? super T, E> biConsumer)
            throws IllegalArgumentException {
        N.checkArgNotNull(biConsumer, cs.biConsumer);

        return t -> biConsumer.accept(a, t);
    }

    /**
     * Creates a Throwables.Consumer by partially applying a TriConsumer to fixed first and second arguments.
     * The returned consumer will invoke the tri-consumer with the fixed arguments and the consumed input.
     * This enables converting a three-argument consumer into a single-argument consumer by fixing two parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.TriConsumer<String, Integer, String, IOException> triCons = (prefix, level, msg) -> log(prefix, level, msg);
     * Throwables.Consumer<String, IOException> cons = Fnn.c("APP", 1, triCons);
     * }</pre>
     *
     * @param <A> the type of the fixed first argument
     * @param <B> the type of the fixed second argument
     * @param <T> the type of the input to the resulting consumer
     * @param <E> the type of the exception that may be thrown
     * @param a the fixed first argument to apply to the tri-consumer
     * @param b the fixed second argument to apply to the tri-consumer
     * @param triConsumer the tri-consumer to partially apply
     * @return a Consumer that applies the tri-consumer with the fixed arguments
     * @throws IllegalArgumentException if {@code triConsumer} is {@code null}.
     */
    @Beta
    public static <A, B, T, E extends Throwable> Throwables.Consumer<T, E> c(final A a, final B b,
            final Throwables.TriConsumer<? super A, ? super B, ? super T, E> triConsumer) throws IllegalArgumentException {
        N.checkArgNotNull(triConsumer, cs.triConsumer);

        return t -> triConsumer.accept(a, b, t);
    }

    /**
     * Returns the provided Throwables.BiConsumer as-is.
     * This is a shorthand identity method that can help with type inference in certain contexts,
     * particularly when passing lambda expressions or method references to generic methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.BiConsumer<String, Integer, IOException> biCons = Fnn.c((s, i) -> writeWithIO(s, i));
     * }</pre>
     *
     * @param <T> the type of the first argument to the consumer
     * @param <U> the type of the second argument to the consumer
     * @param <E> the type of the exception that may be thrown
     * @param biConsumer the bi-consumer to return
     * @return the bi-consumer unchanged
     * @throws IllegalArgumentException if {@code biConsumer} is {@code null}.
     * @see #from(java.util.function.BiConsumer)
     */
    @Beta
    public static <T, U, E extends Throwable> Throwables.BiConsumer<T, U, E> c(final Throwables.BiConsumer<T, U, E> biConsumer)
            throws IllegalArgumentException {
        N.checkArgNotNull(biConsumer, cs.biConsumer);

        return biConsumer;
    }

    /**
     * Creates a Throwables.BiConsumer by partially applying a TriConsumer to a fixed first argument.
     * The returned bi-consumer will invoke the tri-consumer with the fixed argument and the two consumed inputs.
     * This is useful for creating specialized bi-consumers from more general tri-consumers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.TriConsumer<String, Integer, String, IOException> triCons = (prefix, level, msg) -> log(prefix, level, msg);
     * Throwables.BiConsumer<Integer, String, IOException> biCons = Fnn.c("APP", triCons);
     * }</pre>
     *
     * @param <A> the type of the fixed first argument
     * @param <T> the type of the first argument to the resulting bi-consumer
     * @param <U> the type of the second argument to the resulting bi-consumer
     * @param <E> the type of the exception that may be thrown
     * @param a the fixed first argument to apply to the tri-consumer
     * @param triConsumer the tri-consumer to partially apply
     * @return a BiConsumer that applies the tri-consumer with the fixed first argument
     * @throws IllegalArgumentException if {@code triConsumer} is {@code null}.
     */
    @Beta
    public static <A, T, U, E extends Throwable> Throwables.BiConsumer<T, U, E> c(final A a,
            final Throwables.TriConsumer<? super A, ? super T, ? super U, E> triConsumer) throws IllegalArgumentException {
        N.checkArgNotNull(triConsumer, cs.triConsumer);

        return (t, u) -> triConsumer.accept(a, t, u);
    }

    /**
     * Returns the provided Throwables.TriConsumer as-is.
     * This is a shorthand identity method that can help with type inference in certain contexts,
     * particularly when passing lambda expressions or method references to generic methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.TriConsumer<String, Integer, Boolean, IOException> triCons = Fnn.c((s, i, b) -> processWithIO(s, i, b));
     * }</pre>
     *
     * @param <A> the type of the first argument to the consumer
     * @param <B> the type of the second argument to the consumer
     * @param <C> the type of the third argument to the consumer
     * @param <E> the type of the exception that may be thrown
     * @param triConsumer the tri-consumer to return
     * @return the tri-consumer unchanged
     * @throws IllegalArgumentException if {@code triConsumer} is {@code null}.
     */
    @Beta
    public static <A, B, C, E extends Throwable> Throwables.TriConsumer<A, B, C, E> c(final Throwables.TriConsumer<A, B, C, E> triConsumer)
            throws IllegalArgumentException {
        N.checkArgNotNull(triConsumer, cs.triConsumer);

        return triConsumer;
    }

    /**
     * Returns the provided Throwables.Function as-is.
     * This is a shorthand identity method that can help with type inference in certain contexts,
     * particularly when passing lambda expressions or method references to generic methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Function<String, Integer, IOException> func = Fnn.f(s -> parseWithIO(s));
     * }</pre>
     *
     * @param <T> the type of the input to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of the exception that may be thrown
     * @param function the function to return
     * @return the function unchanged
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see #from(java.util.function.Function)
     */
    @Beta
    public static <T, R, E extends Throwable> Throwables.Function<T, R, E> f(final Throwables.Function<T, R, E> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return function;
    }

    /**
     * Creates a Throwables.Function by partially applying a BiFunction to a fixed first argument.
     * The returned function will invoke the bi-function with the fixed argument and the function input.
     * This is useful for creating specialized functions from more general bi-functions.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.BiFunction<String, Integer, String, IOException> biFunc = (prefix, num) -> format(prefix, num);
     * Throwables.Function<Integer, String, IOException> func = Fnn.f("Value:", biFunc);
     * }</pre>
     *
     * @param <A> the type of the fixed first argument
     * @param <T> the type of the input to the resulting function
     * @param <R> the type of the result of the function
     * @param <E> the type of the exception that may be thrown
     * @param a the fixed first argument to apply to the bi-function
     * @param biFunction the bi-function to partially apply
     * @return a Function that applies the bi-function with the fixed first argument
     * @throws IllegalArgumentException if {@code biFunction} is {@code null}.
     */
    @Beta
    public static <A, T, R, E extends Throwable> Throwables.Function<T, R, E> f(final A a,
            final Throwables.BiFunction<? super A, ? super T, ? extends R, E> biFunction) throws IllegalArgumentException {
        N.checkArgNotNull(biFunction, cs.biFunction);

        return t -> biFunction.apply(a, t);
    }

    /**
     * Creates a Throwables.Function by partially applying a TriFunction to fixed first and second arguments.
     * The returned function will invoke the tri-function with the fixed arguments and the function input.
     * This enables converting a three-argument function into a single-argument function by fixing two parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.TriFunction<String, Integer, String, String, IOException> triFunc = (prefix, num, suffix) -> format(prefix, num, suffix);
     * Throwables.Function<String, String, IOException> func = Fnn.f("Start:", 42, triFunc);
     * }</pre>
     *
     * @param <A> the type of the fixed first argument
     * @param <B> the type of the fixed second argument
     * @param <T> the type of the input to the resulting function
     * @param <R> the type of the result of the function
     * @param <E> the type of the exception that may be thrown
     * @param a the fixed first argument to apply to the tri-function
     * @param b the fixed second argument to apply to the tri-function
     * @param triFunction the tri-function to partially apply
     * @return a Function that applies the tri-function with the fixed arguments
     * @throws IllegalArgumentException if {@code triFunction} is {@code null}.
     */
    @Beta
    public static <A, B, T, R, E extends Throwable> Throwables.Function<T, R, E> f(final A a, final B b,
            final Throwables.TriFunction<? super A, ? super B, ? super T, ? extends R, E> triFunction) throws IllegalArgumentException {
        N.checkArgNotNull(triFunction, cs.triFunction);

        return t -> triFunction.apply(a, b, t);
    }

    /**
     * Returns the provided Throwables.BiFunction as-is.
     * This is a shorthand identity method that can help with type inference in certain contexts,
     * particularly when passing lambda expressions or method references to generic methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.BiFunction<String, Integer, String, IOException> biFunc = Fnn.f((s, i) -> combineWithIO(s, i));
     * }</pre>
     *
     * @param <T> the type of the first argument to the function
     * @param <U> the type of the second argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of the exception that may be thrown
     * @param biFunction the bi-function to return
     * @return the bi-function unchanged
     * @throws IllegalArgumentException if {@code biFunction} is {@code null}.
     * @see #from(java.util.function.BiFunction)
     */
    @Beta
    public static <T, U, R, E extends Throwable> Throwables.BiFunction<T, U, R, E> f(final Throwables.BiFunction<T, U, R, E> biFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(biFunction, cs.biFunction);

        return biFunction;
    }

    /**
     * Creates a Throwables.BiFunction by partially applying a TriFunction to a fixed first argument.
     * The returned bi-function will invoke the tri-function with the fixed argument and the two function inputs.
     * This is useful for creating specialized bi-functions from more general tri-functions.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.TriFunction<String, Integer, String, String, IOException> triFunc = (prefix, num, suffix) -> format(prefix, num, suffix);
     * Throwables.BiFunction<Integer, String, String, IOException> biFunc = Fnn.f("Start:", triFunc);
     * }</pre>
     *
     * @param <A> the type of the fixed first argument
     * @param <T> the type of the first argument to the resulting bi-function
     * @param <U> the type of the second argument to the resulting bi-function
     * @param <R> the type of the result of the function
     * @param <E> the type of the exception that may be thrown
     * @param a the fixed first argument to apply to the tri-function
     * @param triFunction the tri-function to partially apply
     * @return a BiFunction that applies the tri-function with the fixed first argument
     * @throws IllegalArgumentException if {@code triFunction} is {@code null}.
     */
    @Beta
    public static <A, T, U, R, E extends Throwable> Throwables.BiFunction<T, U, R, E> f(final A a,
            final Throwables.TriFunction<? super A, ? super T, ? super U, ? extends R, E> triFunction) throws IllegalArgumentException {
        N.checkArgNotNull(triFunction, cs.triFunction);

        return (t, u) -> triFunction.apply(a, t, u);
    }

    /**
     * Returns the provided Throwables.TriFunction as-is.
     * This is a shorthand identity method that can help with type inference in certain contexts,
     * particularly when passing lambda expressions or method references to generic methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.TriFunction<String, Integer, Boolean, String, IOException> triFunc = Fnn.f((s, i, b) -> processWithIO(s, i, b));
     * }</pre>
     *
     * @param <A> the type of the first argument to the function
     * @param <B> the type of the second argument to the function
     * @param <C> the type of the third argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of the exception that may be thrown
     * @param triFunction the tri-function to return
     * @return the tri-function unchanged
     * @throws IllegalArgumentException if {@code triFunction} is {@code null}.
     */
    @Beta
    public static <A, B, C, R, E extends Throwable> Throwables.TriFunction<A, B, C, R, E> f(final Throwables.TriFunction<A, B, C, R, E> triFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(triFunction, cs.triFunction);

        return triFunction;
    }

    /**
     * Returns the provided Throwables.UnaryOperator as-is.
     * This is a shorthand identity method that can help with type inference in certain contexts,
     * particularly when passing lambda expressions or method references to generic methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.UnaryOperator<String, IOException> op = Fnn.o(s -> transformWithIO(s));
     * }</pre>
     *
     * @param <T> the type of the operand and result of the operator
     * @param <E> the type of the exception that may be thrown
     * @param unaryOperator the unary operator to return
     * @return the unary operator unchanged
     * @throws IllegalArgumentException if {@code unaryOperator} is {@code null}.
     */
    @Beta
    public static <T, E extends Throwable> Throwables.UnaryOperator<T, E> o(final Throwables.UnaryOperator<T, E> unaryOperator)
            throws IllegalArgumentException {
        N.checkArgNotNull(unaryOperator, cs.unaryOperator);

        return unaryOperator;
    }

    /**
     * Returns the provided Throwables.BinaryOperator as-is.
     * This is a shorthand identity method that can help with type inference in certain contexts,
     * particularly when passing lambda expressions or method references to generic methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.BinaryOperator<Integer, IOException> op = Fnn.o((a, b) -> addWithIO(a, b));
     * }</pre>
     *
     * @param <T> the type of the operands and result of the operator
     * @param <E> the type of the exception that may be thrown
     * @param binaryOperator the binary operator to return
     * @return the binary operator unchanged
     * @throws IllegalArgumentException if {@code binaryOperator} is {@code null}.
     */
    @Beta
    public static <T, E extends Throwable> Throwables.BinaryOperator<T, E> o(final Throwables.BinaryOperator<T, E> binaryOperator)
            throws IllegalArgumentException {
        N.checkArgNotNull(binaryOperator, cs.binaryOperator);

        return binaryOperator;
    }

    /**
     * Returns the provided Throwables.BiConsumer as-is.
     * This is a shorthand identity method for a mapper that can help with type inference in certain contexts,
     * particularly when used with stream operations like mapMulti.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Using mc() to help with type inference in a stream operation
     * Seq<List<String>, Exception> seq = Seq.of(N.asList("a", "b"), N.asList("c"));
     * Seq<String, Exception> flatSeq = seq.mapMulti(
     *     Fnn.mc((List<String> list, java.util.function.Consumer<String> consumer) -> {
     *         for (String item : list) {
     *             if (item != null && !item.isEmpty()) {
     *                 consumer.accept(item);
     *             }
     *         }
     *     }));
     * }</pre>
     *
     * @param <T> the type of the first argument to the consumer
     * @param <U> the type of elements to be accepted by the result consumer
     * @param <E> the type of the exception that may be thrown
     * @param mapper the mapping bi-consumer to return
     * @return the bi-consumer unchanged
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see Seq#mapMulti(Throwables.BiConsumer)
     * @see Stream#mapMulti(java.util.function.BiConsumer)
     * @see Fn#mc(java.util.function.BiConsumer)
     */
    @Beta
    public static <T, U, E extends Throwable> Throwables.BiConsumer<T, java.util.function.Consumer<U>, E> mc(
            final Throwables.BiConsumer<? super T, ? super java.util.function.Consumer<U>, E> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        return (Throwables.BiConsumer<T, java.util.function.Consumer<U>, E>) mapper;
    }

    /**
     * Casts an abacus functional {@link Predicate} (which is already a
     * {@code Throwables.Predicate<T, RuntimeException>}) to a {@code Throwables.Predicate} with a
     * wider exception type. This method performs an unchecked cast; since the predicate will never
     * actually throw a checked exception, the cast is safe at runtime.
     * It enables using non-throwing predicates in contexts that expect exception-throwing predicates.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * com.landawn.abacus.util.function.Predicate<String> pred = String::isEmpty;
     * Throwables.Predicate<String, IOException> throwablePred = Fnn.pp(pred);
     * }</pre>
     *
     * @param <T> the type of the input to the predicate
     * @param <E> the type of the exception that may be thrown
     * @param predicate the abacus {@link Predicate} to cast
     * @return the {@code predicate} cast to {@code Throwables.Predicate}
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #from(java.util.function.Predicate)
     */
    @Beta
    public static <T, E extends Throwable> Throwables.Predicate<T, E> pp(final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return (Throwables.Predicate<T, E>) predicate;
    }

    /**
     * Creates a Throwables.Predicate by partially applying a standard Java BiPredicate to a fixed first argument.
     * The returned predicate will invoke the bi-predicate with the fixed argument and the test input.
     * This enables creating specialized predicates from standard Java bi-predicates.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiPredicate<String, Integer> javaBiPred = (s, len) -> s.length() > len;
     * Throwables.Predicate<Integer, IOException> pred = Fnn.pp("test", javaBiPred);
     * }</pre>
     *
     * @param <A> the type of the fixed first argument
     * @param <T> the type of the input to the resulting predicate
     * @param <E> the type of the exception that may be thrown
     * @param a the fixed first argument to apply to the bi-predicate
     * @param biPredicate the Java BiPredicate to partially apply
     * @return a Throwables.Predicate that applies the bi-predicate with the fixed first argument
     * @throws IllegalArgumentException if {@code biPredicate} is {@code null}.
     */
    @Beta
    public static <A, T, E extends Throwable> Throwables.Predicate<T, E> pp(final A a, final java.util.function.BiPredicate<? super A, ? super T> biPredicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(biPredicate, cs.biPredicate);

        return t -> biPredicate.test(a, t);
    }

    /**
     * Creates a Throwables.Predicate by partially applying a {@link TriPredicate} to fixed first and second arguments.
     * The returned predicate will invoke the tri-predicate with the fixed arguments and the test input.
     * This enables converting a three-argument {@code TriPredicate} into a single-argument predicate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriPredicate<String, Integer, String> triPred = (prefix, len, str) -> str.startsWith(prefix) && str.length() > len;
     * Throwables.Predicate<String, IOException> pred = Fnn.pp("test", 5, triPred);
     * }</pre>
     *
     * @param <A> the type of the fixed first argument
     * @param <B> the type of the fixed second argument
     * @param <T> the type of the input to the resulting predicate
     * @param <E> the type of the exception that may be thrown
     * @param a the fixed first argument to apply to the tri-predicate
     * @param b the fixed second argument to apply to the tri-predicate
     * @param triPredicate the TriPredicate to partially apply
     * @return a Throwables.Predicate that applies the tri-predicate with the fixed arguments
     * @throws IllegalArgumentException if {@code triPredicate} is {@code null}.
     */
    @Beta
    public static <A, B, T, E extends Throwable> Throwables.Predicate<T, E> pp(final A a, final B b,
            final TriPredicate<? super A, ? super B, ? super T> triPredicate) throws IllegalArgumentException {
        N.checkArgNotNull(triPredicate, cs.triPredicate);

        return t -> triPredicate.test(a, b, t);
    }

    /**
     * Casts an abacus functional {@link BiPredicate} (which is already a
     * {@code Throwables.BiPredicate<T, U, RuntimeException>}) to a {@code Throwables.BiPredicate}
     * with a wider exception type. This method performs an unchecked cast; since the bi-predicate
     * will never actually throw a checked exception, the cast is safe at runtime.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * com.landawn.abacus.util.function.BiPredicate<String, Integer> biPred = (s, len) -> s.length() == len;
     * Throwables.BiPredicate<String, Integer, IOException> throwablePred = Fnn.pp(biPred);
     * throwablePred.test("hello", 5);  // returns true
     * throwablePred.test("hello", 3);  // returns false
     * }</pre>
     *
     * @param <T> the type of the first argument to the predicate
     * @param <U> the type of the second argument to the predicate
     * @param <E> the type of the checked exception that the returned predicate may throw
     * @param biPredicate the abacus {@link BiPredicate} to cast
     * @return the {@code biPredicate} cast to {@code Throwables.BiPredicate}
     * @throws IllegalArgumentException if {@code biPredicate} is {@code null}.
     * @see #from(java.util.function.BiPredicate)
     */
    @Beta
    public static <T, U, E extends Throwable> Throwables.BiPredicate<T, U, E> pp(final BiPredicate<? super T, ? super U> biPredicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(biPredicate, cs.biPredicate);

        return (Throwables.BiPredicate<T, U, E>) biPredicate;
    }

    /**
     * Returns a BiPredicate that partially applies the first argument to a TriPredicate.
     * The returned BiPredicate will test its two arguments along with the pre-supplied
     * first argument against the original TriPredicate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriPredicate<String, String, String> triPred = (a, t, u) -> (a + t).equals(u);
     * Throwables.BiPredicate<String, String, IOException> biPred = Fnn.pp("foo", triPred);
     * biPred.test("bar", "foobar");  // returns true
     * biPred.test("bar", "foobaz");  // returns false
     * }</pre>
     *
     * @param <A> the type of the first argument to the TriPredicate
     * @param <T> the type of the second argument to the TriPredicate (first argument to the returned BiPredicate)
     * @param <U> the type of the third argument to the TriPredicate (second argument to the returned BiPredicate)
     * @param <E> the type of the checked exception that the returned predicate may throw
     * @param a the first argument to be partially applied to the TriPredicate
     * @param triPredicate the TriPredicate to be partially applied
     * @return a Throwables.BiPredicate that partially applies the first argument to the TriPredicate
     * @throws IllegalArgumentException if {@code triPredicate} is {@code null}.
     */
    @Beta
    public static <A, T, U, E extends Throwable> Throwables.BiPredicate<T, U, E> pp(final A a, final TriPredicate<? super A, ? super T, ? super U> triPredicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(triPredicate, cs.triPredicate);

        return (t, u) -> triPredicate.test(a, t, u);
    }

    /**
     * Casts an abacus functional {@link TriPredicate} (which is already a
     * {@code Throwables.TriPredicate<A, B, C, RuntimeException>}) to a {@code Throwables.TriPredicate}
     * with a wider exception type. This method performs an unchecked cast; since the tri-predicate
     * will never actually throw a checked exception, the cast is safe at runtime.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriPredicate<Integer, Integer, Integer> triPred = (a, b, c) -> a + b == c;
     * Throwables.TriPredicate<Integer, Integer, Integer, IOException> throwablePred = Fnn.pp(triPred);
     * throwablePred.test(2, 3, 5);  // returns true
     * throwablePred.test(2, 3, 6);  // returns false
     * }</pre>
     *
     * @param <A> the type of the first argument to the predicate
     * @param <B> the type of the second argument to the predicate
     * @param <C> the type of the third argument to the predicate
     * @param <E> the type of the checked exception that the returned predicate may throw
     * @param triPredicate the abacus {@link TriPredicate} to cast
     * @return the {@code triPredicate} cast to {@code Throwables.TriPredicate}
     * @throws IllegalArgumentException if {@code triPredicate} is {@code null}.
     */
    @Beta
    public static <A, B, C, E extends Throwable> Throwables.TriPredicate<A, B, C, E> pp(final TriPredicate<? super A, ? super B, ? super C> triPredicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(triPredicate, cs.triPredicate);

        return (Throwables.TriPredicate<A, B, C, E>) triPredicate;
    }

    /**
     * Casts an abacus functional {@link Consumer} (which is already a
     * {@code Throwables.Consumer<T, RuntimeException>}) to a {@code Throwables.Consumer} with a
     * wider exception type. This method performs an unchecked cast; since the consumer will never
     * actually throw a checked exception, the cast is safe at runtime.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * com.landawn.abacus.util.function.Consumer<String> consumer = s -> System.out.println(s);
     * Throwables.Consumer<String, IOException> throwableConsumer = Fnn.cc(consumer);
     * throwableConsumer.accept("hello");   // prints "hello"
     * }</pre>
     *
     * @param <T> the type of the input to the consumer
     * @param <E> the type of the checked exception that the returned consumer may throw
     * @param consumer the abacus {@link Consumer} to cast
     * @return the {@code consumer} cast to {@code Throwables.Consumer}
     * @throws IllegalArgumentException if {@code consumer} is {@code null}.
     * @see #from(java.util.function.Consumer)
     */
    @Beta
    public static <T, E extends Throwable> Throwables.Consumer<T, E> cc(final Consumer<? super T> consumer) throws IllegalArgumentException {
        N.checkArgNotNull(consumer, cs.consumer);

        return (Throwables.Consumer<T, E>) consumer;
    }

    /**
     * Returns a Consumer that partially applies the first argument to a BiConsumer.
     * The returned Consumer will accept its argument along with the pre-supplied
     * first argument to the original BiConsumer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> sink = new ArrayList<>();
     * Throwables.Consumer<String, IOException> consumer = Fnn.cc(sink, (list, s) -> list.add(s));
     * consumer.accept("a");  // adds "a" to sink
     * consumer.accept("b");  // adds "b" to sink, sink is now [a, b]
     * }</pre>
     *
     * @param <A> the type of the first argument to the BiConsumer
     * @param <T> the type of the second argument to the BiConsumer (argument to the returned Consumer)
     * @param <E> the type of the checked exception that the returned consumer may throw
     * @param a the first argument to be partially applied to the BiConsumer
     * @param biConsumer the BiConsumer to be partially applied
     * @return a Throwables.Consumer that partially applies the first argument to the BiConsumer
     * @throws IllegalArgumentException if {@code biConsumer} is {@code null}.
     */
    @Beta
    public static <A, T, E extends Throwable> Throwables.Consumer<T, E> cc(final A a, final java.util.function.BiConsumer<? super A, ? super T> biConsumer)
            throws IllegalArgumentException {
        N.checkArgNotNull(biConsumer, cs.biConsumer);

        return t -> biConsumer.accept(a, t);
    }

    /**
     * Returns a Consumer that partially applies the first two arguments to a TriConsumer.
     * The returned Consumer will accept its argument along with the pre-supplied
     * first two arguments to the original TriConsumer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> sink = new HashMap<>();
     * Throwables.Consumer<String, IOException> consumer = Fnn.cc(sink, "key", (map, k, v) -> map.put(k, v));
     * consumer.accept("value");  // puts ("key", "value") into sink
     * }</pre>
     *
     * @param <A> the type of the first argument to the TriConsumer
     * @param <B> the type of the second argument to the TriConsumer
     * @param <T> the type of the third argument to the TriConsumer (argument to the returned Consumer)
     * @param <E> the type of the checked exception that the returned consumer may throw
     * @param a the first argument to be partially applied to the TriConsumer
     * @param b the second argument to be partially applied to the TriConsumer
     * @param triConsumer the TriConsumer to be partially applied
     * @return a Throwables.Consumer that partially applies the first two arguments to the TriConsumer
     * @throws IllegalArgumentException if {@code triConsumer} is {@code null}.
     */
    @Beta
    public static <A, B, T, E extends Throwable> Throwables.Consumer<T, E> cc(final A a, final B b,
            final TriConsumer<? super A, ? super B, ? super T> triConsumer) throws IllegalArgumentException {
        N.checkArgNotNull(triConsumer, cs.triConsumer);

        return t -> triConsumer.accept(a, b, t);
    }

    /**
     * Casts an abacus functional {@link BiConsumer} (which is already a
     * {@code Throwables.BiConsumer<T, U, RuntimeException>}) to a {@code Throwables.BiConsumer}
     * with a wider exception type. This method performs an unchecked cast; since the bi-consumer
     * will never actually throw a checked exception, the cast is safe at runtime.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> sink = new HashMap<>();
     * com.landawn.abacus.util.function.BiConsumer<String, Integer> biConsumer = sink::put;
     * Throwables.BiConsumer<String, Integer, IOException> throwableConsumer = Fnn.cc(biConsumer);
     * throwableConsumer.accept("a", 1);             // puts ("a", 1) into sink
     * }</pre>
     *
     * @param <T> the type of the first argument to the consumer
     * @param <U> the type of the second argument to the consumer
     * @param <E> the type of the checked exception that the returned consumer may throw
     * @param biConsumer the abacus {@link BiConsumer} to cast
     * @return the {@code biConsumer} cast to {@code Throwables.BiConsumer}
     * @throws IllegalArgumentException if {@code biConsumer} is {@code null}.
     * @see #from(java.util.function.BiConsumer)
     */
    @Beta
    public static <T, U, E extends Throwable> Throwables.BiConsumer<T, U, E> cc(final BiConsumer<? super T, ? super U> biConsumer)
            throws IllegalArgumentException {
        N.checkArgNotNull(biConsumer, cs.biConsumer);

        return (Throwables.BiConsumer<T, U, E>) biConsumer;
    }

    /**
     * Returns a BiConsumer that partially applies the first argument to a TriConsumer.
     * The returned BiConsumer will accept its two arguments along with the pre-supplied
     * first argument to the original TriConsumer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> sink = new HashMap<>();
     * Throwables.BiConsumer<String, Integer, IOException> biConsumer = Fnn.cc(sink, (map, k, v) -> map.put(k, v));
     * biConsumer.accept("a", 1);  // puts ("a", 1) into sink
     * biConsumer.accept("b", 2);  // puts ("b", 2) into sink
     * }</pre>
     *
     * @param <A> the type of the first argument to the TriConsumer
     * @param <T> the type of the second argument to the TriConsumer (first argument to the returned BiConsumer)
     * @param <U> the type of the third argument to the TriConsumer (second argument to the returned BiConsumer)
     * @param <E> the type of the checked exception that the returned consumer may throw
     * @param a the first argument to be partially applied to the TriConsumer
     * @param triConsumer the TriConsumer to be partially applied
     * @return a Throwables.BiConsumer that partially applies the first argument to the TriConsumer
     * @throws IllegalArgumentException if {@code triConsumer} is {@code null}.
     */
    @Beta
    public static <A, T, U, E extends Throwable> Throwables.BiConsumer<T, U, E> cc(final A a, final TriConsumer<? super A, ? super T, ? super U> triConsumer)
            throws IllegalArgumentException {
        N.checkArgNotNull(triConsumer, cs.triConsumer);

        return (t, u) -> triConsumer.accept(a, t, u);
    }

    /**
     * Casts an abacus functional {@link TriConsumer} (which is already a
     * {@code Throwables.TriConsumer<A, B, C, RuntimeException>}) to a {@code Throwables.TriConsumer}
     * with a wider exception type. This method performs an unchecked cast; since the tri-consumer
     * will never actually throw a checked exception, the cast is safe at runtime.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> sink = new ArrayList<>();
     * TriConsumer<Integer, Integer, Integer> triConsumer = (a, b, c) -> sink.add(a + b + c);
     * Throwables.TriConsumer<Integer, Integer, Integer, IOException> throwableConsumer = Fnn.cc(triConsumer);
     * throwableConsumer.accept(1, 2, 3);  // adds 6 to sink
     * }</pre>
     *
     * @param <A> the type of the first argument to the consumer
     * @param <B> the type of the second argument to the consumer
     * @param <C> the type of the third argument to the consumer
     * @param <E> the type of the checked exception that the returned consumer may throw
     * @param triConsumer the abacus {@link TriConsumer} to cast
     * @return the {@code triConsumer} cast to {@code Throwables.TriConsumer}
     * @throws IllegalArgumentException if {@code triConsumer} is {@code null}.
     */
    @Beta
    public static <A, B, C, E extends Throwable> Throwables.TriConsumer<A, B, C, E> cc(final TriConsumer<? super A, ? super B, ? super C> triConsumer)
            throws IllegalArgumentException {
        N.checkArgNotNull(triConsumer, cs.triConsumer);

        return (Throwables.TriConsumer<A, B, C, E>) triConsumer;
    }

    /**
     * Casts an abacus functional {@link Function} (which is already a
     * {@code Throwables.Function<T, R, RuntimeException>}) to a {@code Throwables.Function} with a
     * wider exception type. This method performs an unchecked cast; since the function will never
     * actually throw a checked exception, the cast is safe at runtime.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * com.landawn.abacus.util.function.Function<String, Integer> func = String::length;
     * Throwables.Function<String, Integer, IOException> throwableFunc = Fnn.ff(func);
     * throwableFunc.apply("hello");               // returns 5
     * }</pre>
     *
     * @param <T> the type of the input to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of the checked exception that the returned function may throw
     * @param function the abacus {@link Function} to cast
     * @return the {@code function} cast to {@code Throwables.Function}
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see #from(java.util.function.Function)
     */
    @Beta
    public static <T, R, E extends Throwable> Throwables.Function<T, R, E> ff(final Function<? super T, ? extends R> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return (Throwables.Function<T, R, E>) function;
    }

    /**
     * Returns a Function that partially applies the first argument to a BiFunction.
     * The returned Function will apply its argument along with the pre-supplied
     * first argument to the original BiFunction.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Function<Integer, Integer, IOException> func = Fnn.ff(10, (a, t) -> a + t);
     * func.apply(5);   // returns 15
     * func.apply(20);  // returns 30
     * }</pre>
     *
     * @param <A> the type of the first argument to the BiFunction
     * @param <T> the type of the second argument to the BiFunction (argument to the returned Function)
     * @param <R> the type of the result of the function
     * @param <E> the type of the checked exception that the returned function may throw
     * @param a the first argument to be partially applied to the BiFunction
     * @param biFunction the BiFunction to be partially applied
     * @return a Throwables.Function that partially applies the first argument to the BiFunction
     * @throws IllegalArgumentException if {@code biFunction} is {@code null}.
     */
    @Beta
    public static <A, T, R, E extends Throwable> Throwables.Function<T, R, E> ff(final A a,
            final java.util.function.BiFunction<? super A, ? super T, ? extends R> biFunction) throws IllegalArgumentException {
        N.checkArgNotNull(biFunction, cs.biFunction);

        return t -> biFunction.apply(a, t);
    }

    /**
     * Returns a Function that partially applies the first two arguments to a TriFunction.
     * The returned Function will apply its argument along with the pre-supplied
     * first two arguments to the original TriFunction.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Function<Integer, Integer, IOException> func = Fnn.ff(10, 20, (a, b, t) -> a + b + t);
     * func.apply(5);  // returns 35
     * func.apply(0);  // returns 30
     * }</pre>
     *
     * @param <A> the type of the first argument to the TriFunction
     * @param <B> the type of the second argument to the TriFunction
     * @param <T> the type of the third argument to the TriFunction (argument to the returned Function)
     * @param <R> the type of the result of the function
     * @param <E> the type of the checked exception that the returned function may throw
     * @param a the first argument to be partially applied to the TriFunction
     * @param b the second argument to be partially applied to the TriFunction
     * @param triFunction the TriFunction to be partially applied
     * @return a Throwables.Function that partially applies the first two arguments to the TriFunction
     * @throws IllegalArgumentException if {@code triFunction} is {@code null}.
     */
    @Beta
    public static <A, B, T, R, E extends Throwable> Throwables.Function<T, R, E> ff(final A a, final B b,
            final TriFunction<? super A, ? super B, ? super T, ? extends R> triFunction) throws IllegalArgumentException {
        N.checkArgNotNull(triFunction, cs.triFunction);

        return t -> triFunction.apply(a, b, t);
    }

    /**
     * Casts an abacus functional {@link BiFunction} (which is already a
     * {@code Throwables.BiFunction<T, U, R, RuntimeException>}) to a {@code Throwables.BiFunction}
     * with a wider exception type. This method performs an unchecked cast; since the bi-function
     * will never actually throw a checked exception, the cast is safe at runtime.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * com.landawn.abacus.util.function.BiFunction<Integer, Integer, Integer> biFunc = (a, b) -> a + b;
     * Throwables.BiFunction<Integer, Integer, Integer, IOException> throwableFunc = Fnn.ff(biFunc);
     * throwableFunc.apply(2, 3);                              // returns 5
     * }</pre>
     *
     * @param <T> the type of the first argument to the function
     * @param <U> the type of the second argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of the checked exception that the returned function may throw
     * @param biFunction the abacus {@link BiFunction} to cast
     * @return the {@code biFunction} cast to {@code Throwables.BiFunction}
     * @throws IllegalArgumentException if {@code biFunction} is {@code null}.
     * @see #from(java.util.function.BiFunction)
     */
    @Beta
    public static <T, U, R, E extends Throwable> Throwables.BiFunction<T, U, R, E> ff(final BiFunction<? super T, ? super U, ? extends R> biFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(biFunction, cs.biFunction);

        return (Throwables.BiFunction<T, U, R, E>) biFunction;
    }

    /**
     * Returns a BiFunction that partially applies the first argument to a TriFunction.
     * The returned BiFunction will apply its two arguments along with the pre-supplied
     * first argument to the original TriFunction.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.BiFunction<Integer, Integer, Integer, IOException> biFunc = Fnn.ff(100, (a, t, u) -> a + t + u);
     * biFunc.apply(2, 3);  // returns 105
     * biFunc.apply(0, 0);  // returns 100
     * }</pre>
     *
     * @param <A> the type of the first argument to the TriFunction
     * @param <T> the type of the second argument to the TriFunction (first argument to the returned BiFunction)
     * @param <U> the type of the third argument to the TriFunction (second argument to the returned BiFunction)
     * @param <R> the type of the result of the function
     * @param <E> the type of the checked exception that the returned function may throw
     * @param a the first argument to be partially applied to the TriFunction
     * @param triFunction the TriFunction to be partially applied
     * @return a Throwables.BiFunction that partially applies the first argument to the TriFunction
     * @throws IllegalArgumentException if {@code triFunction} is {@code null}.
     */
    @Beta
    public static <A, T, U, R, E extends Throwable> Throwables.BiFunction<T, U, R, E> ff(final A a,
            final TriFunction<? super A, ? super T, ? super U, ? extends R> triFunction) throws IllegalArgumentException {
        N.checkArgNotNull(triFunction, cs.triFunction);

        return (t, u) -> triFunction.apply(a, t, u);
    }

    /**
     * Casts an abacus functional {@link TriFunction} (which is already a
     * {@code Throwables.TriFunction<A, B, C, R, RuntimeException>}) to a {@code Throwables.TriFunction}
     * with a wider exception type. This method performs an unchecked cast; since the tri-function
     * will never actually throw a checked exception, the cast is safe at runtime.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriFunction<Integer, Integer, Integer, Integer> triFunc = (a, b, c) -> a + b + c;
     * Throwables.TriFunction<Integer, Integer, Integer, Integer, IOException> throwableFunc = Fnn.ff(triFunc);
     * throwableFunc.apply(1, 2, 3);  // returns 6
     * }</pre>
     *
     * @param <A> the type of the first argument to the function
     * @param <B> the type of the second argument to the function
     * @param <C> the type of the third argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of the checked exception that the returned function may throw
     * @param triFunction the abacus {@link TriFunction} to cast
     * @return the {@code triFunction} cast to {@code Throwables.TriFunction}
     * @throws IllegalArgumentException if {@code triFunction} is {@code null}.
     */
    @Beta
    public static <A, B, C, R, E extends Throwable> Throwables.TriFunction<A, B, C, R, E> ff(
            final TriFunction<? super A, ? super B, ? super C, ? extends R> triFunction) throws IllegalArgumentException {
        N.checkArgNotNull(triFunction, cs.triFunction);

        return (Throwables.TriFunction<A, B, C, R, E>) triFunction;
    }

    /**
     * Returns a synchronized Predicate that executes the provided predicate within a synchronized block.
     * All calls to the returned predicate's test method will be synchronized on the specified mutex object.
     * This is useful for making predicates thread-safe when accessing shared mutable state.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object lock = new Object();
     * Throwables.Predicate<String, IOException> syncPred = Fnn.sp(lock, s -> sharedState.check(s));
     * }</pre>
     *
     * @param <T> the type of the input to the predicate
     * @param <E> the type of the checked exception that the predicate may throw
     * @param mutex the object to synchronize on
     * @param predicate the predicate to be executed within the synchronized block
     * @return a Throwables.Predicate that synchronizes on the mutex before executing the predicate
     * @throws IllegalArgumentException if {@code mutex} is {@code null}, or if {@code predicate} is {@code null}.
     */
    @Beta
    public static <T, E extends Throwable> Throwables.Predicate<T, E> sp(final Object mutex, final Throwables.Predicate<? super T, E> predicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(mutex, cs.mutex);
        N.checkArgNotNull(predicate, cs.predicate);

        return t -> {
            synchronized (mutex) {
                return predicate.test(t);
            }
        };
    }

    /**
     * Returns a synchronized Predicate that partially applies the first argument to a BiPredicate
     * and executes it within a synchronized block. All calls to the returned predicate's test method
     * will be synchronized on the specified mutex object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object lock = new Object();
     * Throwables.Predicate<Integer, IOException> pred = Fnn.sp(lock, 10, (a, t) -> t > a);
     * pred.test(15);  // returns true
     * pred.test(5);   // returns false
     * }</pre>
     *
     * @param <A> the type of the first argument to the BiPredicate
     * @param <T> the type of the second argument to the BiPredicate (argument to the returned Predicate)
     * @param <E> the type of the checked exception that the predicate may throw
     * @param mutex the object to synchronize on
     * @param a the first argument to be partially applied to the BiPredicate
     * @param biPredicate the BiPredicate to be partially applied and executed within the synchronized block
     * @return a Throwables.Predicate that synchronizes on the mutex before executing the partially applied BiPredicate
     * @throws IllegalArgumentException if {@code mutex} is {@code null}, or if {@code biPredicate} is {@code null}.
     */
    @Beta
    public static <A, T, E extends Throwable> Throwables.Predicate<T, E> sp(final Object mutex, final A a,
            final Throwables.BiPredicate<? super A, ? super T, E> biPredicate) throws IllegalArgumentException {
        N.checkArgNotNull(mutex, cs.mutex);
        N.checkArgNotNull(biPredicate, cs.biPredicate);

        return t -> {
            synchronized (mutex) {
                return biPredicate.test(a, t);
            }
        };
    }

    /**
     * Returns a synchronized BiPredicate that executes the provided BiPredicate within a synchronized block.
     * All calls to the returned BiPredicate's test method will be synchronized on the specified mutex object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object lock = new Object();
     * Throwables.BiPredicate<String, Integer, IOException> pred = Fnn.sp(lock, (s, len) -> s.length() == len);
     * pred.test("hello", 5);  // returns true
     * pred.test("hello", 3);  // returns false
     * }</pre>
     *
     * @param <T> the type of the first argument to the predicate
     * @param <U> the type of the second argument to the predicate
     * @param <E> the type of the checked exception that the predicate may throw
     * @param mutex the object to synchronize on
     * @param biPredicate the BiPredicate to be executed within the synchronized block
     * @return a Throwables.BiPredicate that synchronizes on the mutex before executing the BiPredicate
     * @throws IllegalArgumentException if {@code mutex} is {@code null}, or if {@code biPredicate} is {@code null}.
     */
    @Beta
    public static <T, U, E extends Throwable> Throwables.BiPredicate<T, U, E> sp(final Object mutex,
            final Throwables.BiPredicate<? super T, ? super U, E> biPredicate) throws IllegalArgumentException {
        N.checkArgNotNull(mutex, cs.mutex);
        N.checkArgNotNull(biPredicate, cs.biPredicate);

        return (t, u) -> {
            synchronized (mutex) {
                return biPredicate.test(t, u);
            }
        };
    }

    /**
     * Returns a synchronized Consumer that executes the provided consumer within a synchronized block.
     * All calls to the returned consumer's accept method will be synchronized on the specified mutex object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> sink = new ArrayList<>();
     * Object lock = sink;
     * Throwables.Consumer<String, IOException> consumer = Fnn.sc(lock, (String s) -> sink.add(s));
     * consumer.accept("a");  // adds "a" to sink (synchronized on lock)
     * consumer.accept("b");  // adds "b" to sink, sink is now [a, b]
     * }</pre>
     *
     * @param <T> the type of the input to the consumer
     * @param <E> the type of the checked exception that the consumer may throw
     * @param mutex the object to synchronize on
     * @param consumer the consumer to be executed within the synchronized block
     * @return a Throwables.Consumer that synchronizes on the mutex before executing the consumer
     * @throws IllegalArgumentException if {@code mutex} is {@code null}, or if {@code consumer} is {@code null}.
     */
    @Beta
    public static <T, E extends Throwable> Throwables.Consumer<T, E> sc(final Object mutex, final Throwables.Consumer<? super T, E> consumer)
            throws IllegalArgumentException {
        N.checkArgNotNull(mutex, cs.mutex);
        N.checkArgNotNull(consumer, cs.consumer);

        return t -> {
            synchronized (mutex) {
                consumer.accept(t);
            }
        };
    }

    /**
     * Returns a synchronized Consumer that partially applies the first argument to a BiConsumer
     * and executes it within a synchronized block. All calls to the returned consumer's accept method
     * will be synchronized on the specified mutex object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> sink = new ArrayList<>();
     * Object lock = new Object();
     * Throwables.Consumer<String, IOException> consumer = Fnn.sc(lock, sink, (list, s) -> list.add(s));
     * consumer.accept("a");  // adds "a" to sink (synchronized on lock)
     * consumer.accept("b");  // adds "b" to sink, sink is now [a, b]
     * }</pre>
     *
     * @param <A> the type of the first argument to the BiConsumer
     * @param <T> the type of the second argument to the BiConsumer (argument to the returned Consumer)
     * @param <E> the type of the checked exception that the consumer may throw
     * @param mutex the object to synchronize on
     * @param a the first argument to be partially applied to the BiConsumer
     * @param biConsumer the BiConsumer to be partially applied and executed within the synchronized block
     * @return a Throwables.Consumer that synchronizes on the mutex before executing the partially applied BiConsumer
     * @throws IllegalArgumentException if {@code mutex} is {@code null}, or if {@code biConsumer} is {@code null}.
     */
    @Beta
    public static <A, T, E extends Throwable> Throwables.Consumer<T, E> sc(final Object mutex, final A a,
            final Throwables.BiConsumer<? super A, ? super T, E> biConsumer) throws IllegalArgumentException {
        N.checkArgNotNull(mutex, cs.mutex);
        N.checkArgNotNull(biConsumer, cs.biConsumer);

        return t -> {
            synchronized (mutex) {
                biConsumer.accept(a, t);
            }
        };
    }

    /**
     * Returns a synchronized BiConsumer that executes the provided BiConsumer within a synchronized block.
     * All calls to the returned BiConsumer's accept method will be synchronized on the specified mutex object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> sink = new HashMap<>();
     * Object lock = new Object();
     * Throwables.BiConsumer<String, Integer, IOException> consumer = Fnn.sc(lock, sink::put);
     * consumer.accept("a", 1);  // puts ("a", 1) into sink (synchronized on lock)
     * consumer.accept("b", 2);  // puts ("b", 2) into sink
     * }</pre>
     *
     * @param <T> the type of the first argument to the consumer
     * @param <U> the type of the second argument to the consumer
     * @param <E> the type of the checked exception that the consumer may throw
     * @param mutex the object to synchronize on
     * @param biConsumer the BiConsumer to be executed within the synchronized block
     * @return a Throwables.BiConsumer that synchronizes on the mutex before executing the BiConsumer
     * @throws IllegalArgumentException if {@code mutex} is {@code null}, or if {@code biConsumer} is {@code null}.
     */
    @Beta
    public static <T, U, E extends Throwable> Throwables.BiConsumer<T, U, E> sc(final Object mutex,
            final Throwables.BiConsumer<? super T, ? super U, E> biConsumer) throws IllegalArgumentException {
        N.checkArgNotNull(mutex, cs.mutex);
        N.checkArgNotNull(biConsumer, cs.biConsumer);

        return (t, u) -> {
            synchronized (mutex) {
                biConsumer.accept(t, u);
            }
        };
    }

    /**
     * Returns a synchronized Function that executes the provided function within a synchronized block.
     * All calls to the returned function's apply method will be synchronized on the specified mutex object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object lock = new Object();
     * Throwables.Function<String, Integer, IOException> func = Fnn.sf(lock, String::length);
     * func.apply("hello");  // returns 5
     * func.apply("");       // returns 0
     * }</pre>
     *
     * @param <T> the type of the input to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of the checked exception that the function may throw
     * @param mutex the object to synchronize on
     * @param function the function to be executed within the synchronized block
     * @return a Throwables.Function that synchronizes on the mutex before executing the function
     * @throws IllegalArgumentException if {@code mutex} is {@code null}, or if {@code function} is {@code null}.
     */
    @Beta
    public static <T, R, E extends Throwable> Throwables.Function<T, R, E> sf(final Object mutex, final Throwables.Function<? super T, ? extends R, E> function)
            throws IllegalArgumentException {
        N.checkArgNotNull(mutex, cs.mutex);
        N.checkArgNotNull(function, cs.function);

        return t -> {
            synchronized (mutex) {
                return function.apply(t);
            }
        };
    }

    /**
     * Returns a synchronized Function that partially applies the first argument to a BiFunction
     * and executes it within a synchronized block. All calls to the returned function's apply method
     * will be synchronized on the specified mutex object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object lock = new Object();
     * Throwables.Function<Integer, Integer, IOException> func = Fnn.sf(lock, 10, (a, t) -> a + t);
     * func.apply(5);   // returns 15
     * func.apply(20);  // returns 30
     * }</pre>
     *
     * @param <A> the type of the first argument to the BiFunction
     * @param <T> the type of the second argument to the BiFunction (argument to the returned Function)
     * @param <R> the type of the result of the function
     * @param <E> the type of the checked exception that the function may throw
     * @param mutex the object to synchronize on
     * @param a the first argument to be partially applied to the BiFunction
     * @param biFunction the BiFunction to be partially applied and executed within the synchronized block
     * @return a Throwables.Function that synchronizes on the mutex before executing the partially applied BiFunction
     * @throws IllegalArgumentException if {@code mutex} is {@code null}, or if {@code biFunction} is {@code null}.
     */
    @Beta
    public static <A, T, R, E extends Throwable> Throwables.Function<T, R, E> sf(final Object mutex, final A a,
            final Throwables.BiFunction<? super A, ? super T, ? extends R, E> biFunction) throws IllegalArgumentException {
        N.checkArgNotNull(mutex, cs.mutex);
        N.checkArgNotNull(biFunction, cs.biFunction);

        return t -> {
            synchronized (mutex) {
                return biFunction.apply(a, t);
            }
        };
    }

    /**
     * Returns a synchronized BiFunction that executes the provided BiFunction within a synchronized block.
     * All calls to the returned BiFunction's apply method will be synchronized on the specified mutex object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object lock = new Object();
     * Throwables.BiFunction<Integer, Integer, Integer, IOException> func = Fnn.sf(lock, (a, b) -> a + b);
     * func.apply(2, 3);    // returns 5
     * func.apply(10, 20);  // returns 30
     * }</pre>
     *
     * @param <T> the type of the first argument to the function
     * @param <U> the type of the second argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of the checked exception that the function may throw
     * @param mutex the object to synchronize on
     * @param biFunction the BiFunction to be executed within the synchronized block
     * @return a Throwables.BiFunction that synchronizes on the mutex before executing the BiFunction
     * @throws IllegalArgumentException if {@code mutex} is {@code null}, or if {@code biFunction} is {@code null}.
     */
    @Beta
    public static <T, U, R, E extends Throwable> Throwables.BiFunction<T, U, R, E> sf(final Object mutex,
            final Throwables.BiFunction<? super T, ? super U, ? extends R, E> biFunction) throws IllegalArgumentException {
        N.checkArgNotNull(mutex, cs.mutex);
        N.checkArgNotNull(biFunction, cs.biFunction);

        return (t, u) -> {
            synchronized (mutex) {
                return biFunction.apply(t, u);
            }
        };
    }

    /**
     * Converts a Consumer to a Function that returns {@code null} after executing the consumer.
     * The returned function will execute the consumer's accept method on its input
     * and then return {@code null}. This is useful when you need a function interface but only have side effects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Consumer<String, IOException> consumer = s -> writeToFile(s);
     * Throwables.Function<String, Void, IOException> func = Fnn.c2f(consumer);
     * }</pre>
     *
     * @param <T> the type of the input to the consumer/function
     * @param <E> the type of the checked exception that may be thrown
     * @param consumer the consumer to convert to a function
     * @return a Throwables.Function that executes the consumer and returns {@code null}
     * @throws IllegalArgumentException if {@code consumer} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     */
    @Beta
    public static <T, E extends Throwable> Throwables.Function<T, Void, E> c2f(final Throwables.Consumer<? super T, E> consumer)
            throws IllegalArgumentException {
        N.checkArgNotNull(consumer, cs.consumer);

        return t -> {
            consumer.accept(t);

            return null;
        };
    }

    /**
     * Converts a Consumer to a Function that returns a specified value after executing the consumer.
     * The returned function will execute the consumer's accept method on its input
     * and then return the specified value. This is useful for chaining operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Consumer<String, IOException> consumer = s -> writeToFile(s);
     * Throwables.Function<String, Boolean, IOException> func = Fnn.c2f(consumer, true);
     * }</pre>
     *
     * @param <T> the type of the input to the consumer/function
     * @param <R> the type of the result of the function
     * @param <E> the type of the checked exception that may be thrown
     * @param consumer the consumer to convert to a function
     * @param valueToReturn the value to return after executing the consumer
     * @return a Throwables.Function that executes the consumer and returns the specified value
     * @throws IllegalArgumentException if {@code consumer} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     */
    @Beta
    public static <T, R, E extends Throwable> Throwables.Function<T, R, E> c2f(final Throwables.Consumer<? super T, E> consumer, final R valueToReturn)
            throws IllegalArgumentException {
        N.checkArgNotNull(consumer, cs.consumer);

        return t -> {
            consumer.accept(t);

            return valueToReturn;
        };
    }

    /**
     * Converts a BiConsumer to a BiFunction that returns {@code null} after executing the consumer.
     * The returned function will execute the consumer's accept method on its inputs
     * and then return {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.BiConsumer<String, Integer, IOException> biCons = (s, i) -> writeToFile(s, i);
     * Throwables.BiFunction<String, Integer, Void, IOException> func = Fnn.c2f(biCons);
     * func.apply("data", 42);   // returns null (side effect: writes to file)
     * }</pre>
     *
     * @param <T> the type of the first argument to the consumer/function
     * @param <U> the type of the second argument to the consumer/function
     * @param <E> the type of the checked exception that may be thrown
     * @param biConsumer the BiConsumer to convert to a BiFunction
     * @return a Throwables.BiFunction that executes the BiConsumer and returns {@code null}
     * @throws IllegalArgumentException if {@code biConsumer} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     */
    @Beta
    public static <T, U, E extends Throwable> Throwables.BiFunction<T, U, Void, E> c2f(final Throwables.BiConsumer<? super T, ? super U, E> biConsumer)
            throws IllegalArgumentException {
        N.checkArgNotNull(biConsumer, cs.biConsumer);

        return (t, u) -> {
            biConsumer.accept(t, u);

            return null;
        };
    }

    /**
     * Converts a BiConsumer to a BiFunction that returns a specified value after executing the consumer.
     * The returned function will execute the consumer's accept method on its inputs
     * and then return the specified value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.BiConsumer<String, Integer, IOException> biCons = (s, i) -> writeToFile(s, i);
     * Throwables.BiFunction<String, Integer, Boolean, IOException> func = Fnn.c2f(biCons, true);
     * func.apply("data", 42);   // returns true (side effect: writes to file)
     * }</pre>
     *
     * @param <T> the type of the first argument to the consumer/function
     * @param <U> the type of the second argument to the consumer/function
     * @param <R> the type of the result of the function
     * @param <E> the type of the checked exception that may be thrown
     * @param biConsumer the BiConsumer to convert to a BiFunction
     * @param valueToReturn the value to return after executing the BiConsumer
     * @return a Throwables.BiFunction that executes the BiConsumer and returns the specified value
     * @throws IllegalArgumentException if {@code biConsumer} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     */
    @Beta
    public static <T, U, R, E extends Throwable> Throwables.BiFunction<T, U, R, E> c2f(final Throwables.BiConsumer<? super T, ? super U, E> biConsumer,
            final R valueToReturn) throws IllegalArgumentException {
        N.checkArgNotNull(biConsumer, cs.biConsumer);

        return (t, u) -> {
            biConsumer.accept(t, u);

            return valueToReturn;
        };
    }

    /**
     * Converts a TriConsumer to a TriFunction that returns {@code null} after executing the consumer.
     * The returned function will execute the consumer's accept method on its inputs
     * and then return {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.TriConsumer<String, Integer, Boolean, IOException> triCons = (s, i, b) -> log(s, i, b);
     * Throwables.TriFunction<String, Integer, Boolean, Void, IOException> func = Fnn.c2f(triCons);
     * func.apply("msg", 1, true);   // returns null (side effect: logs)
     * }</pre>
     *
     * @param <A> the type of the first argument to the consumer/function
     * @param <B> the type of the second argument to the consumer/function
     * @param <C> the type of the third argument to the consumer/function
     * @param <E> the type of the checked exception that may be thrown
     * @param triConsumer the TriConsumer to convert to a TriFunction
     * @return a Throwables.TriFunction that executes the TriConsumer and returns {@code null}
     * @throws IllegalArgumentException if {@code triConsumer} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     */
    @Beta
    public static <A, B, C, E extends Throwable> Throwables.TriFunction<A, B, C, Void, E> c2f(
            final Throwables.TriConsumer<? super A, ? super B, ? super C, E> triConsumer) throws IllegalArgumentException {
        N.checkArgNotNull(triConsumer, cs.triConsumer);

        return (a, b, c) -> {
            triConsumer.accept(a, b, c);

            return null;
        };
    }

    /**
     * Converts a TriConsumer to a TriFunction that returns a specified value after executing the consumer.
     * The returned function will execute the consumer's accept method on its inputs
     * and then return the specified value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.TriConsumer<String, Integer, Boolean, IOException> triCons = (s, i, b) -> log(s, i, b);
     * Throwables.TriFunction<String, Integer, Boolean, Boolean, IOException> func = Fnn.c2f(triCons, true);
     * func.apply("msg", 1, true);   // returns true (side effect: logs)
     * }</pre>
     *
     * @param <A> the type of the first argument to the consumer/function
     * @param <B> the type of the second argument to the consumer/function
     * @param <C> the type of the third argument to the consumer/function
     * @param <R> the type of the result of the function
     * @param <E> the type of the checked exception that may be thrown
     * @param triConsumer the TriConsumer to convert to a TriFunction
     * @param valueToReturn the value to return after executing the TriConsumer
     * @return a Throwables.TriFunction that executes the TriConsumer and returns the specified value
     * @throws IllegalArgumentException if {@code triConsumer} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     */
    @Beta
    public static <A, B, C, R, E extends Throwable> Throwables.TriFunction<A, B, C, R, E> c2f(
            final Throwables.TriConsumer<? super A, ? super B, ? super C, E> triConsumer, final R valueToReturn) throws IllegalArgumentException {
        N.checkArgNotNull(triConsumer, cs.triConsumer);

        return (a, b, c) -> {
            triConsumer.accept(a, b, c);

            return valueToReturn;
        };
    }

    /**
     * Converts a Function to a Consumer that ignores the function's return value.
     * The returned consumer will execute the function's apply method on its input
     * and discard the result. This is useful when you need a consumer interface but have a function.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Function<String, Integer, IOException> func = s -> parseAndSave(s);
     * Throwables.Consumer<String, IOException> consumer = Fnn.f2c(func);
     * }</pre>
     *
     * @param <T> the type of the input to the function/consumer
     * @param <E> the type of the checked exception that may be thrown
     * @param function the function to convert to a consumer
     * @return a Throwables.Consumer that executes the function and ignores its result
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     */
    @Beta
    public static <T, E extends Throwable> Throwables.Consumer<T, E> f2c(final Throwables.Function<? super T, ?, E> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return function::apply;
    }

    /**
     * Converts a BiFunction to a BiConsumer that ignores the function's return value.
     * The returned consumer will execute the function's apply method on its inputs
     * and discard the result.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.BiFunction<String, Integer, String, IOException> func = (s, i) -> s + i;
     * Throwables.BiConsumer<String, Integer, IOException> consumer = Fnn.f2c(func);
     * consumer.accept("val", 5);   // executes function, discards "val5"
     * }</pre>
     *
     * @param <T> the type of the first argument to the function/consumer
     * @param <U> the type of the second argument to the function/consumer
     * @param <E> the type of the checked exception that may be thrown
     * @param function the BiFunction to convert to a BiConsumer
     * @return a Throwables.BiConsumer that executes the BiFunction and ignores its result
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     */
    @Beta
    public static <T, U, E extends Throwable> Throwables.BiConsumer<T, U, E> f2c(final Throwables.BiFunction<? super T, ? super U, ?, E> function)
            throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return function::apply;
    }

    /**
     * Converts a TriFunction to a TriConsumer that ignores the function's return value.
     * The returned consumer will execute the function's apply method on its inputs
     * and discard the result.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.TriFunction<String, Integer, Boolean, String, IOException> func = (s, i, b) -> s + i;
     * Throwables.TriConsumer<String, Integer, Boolean, IOException> consumer = Fnn.f2c(func);
     * consumer.accept("val", 5, true);   // executes function, discards result
     * }</pre>
     *
     * @param <A> the type of the first argument to the function/consumer
     * @param <B> the type of the second argument to the function/consumer
     * @param <C> the type of the third argument to the function/consumer
     * @param <E> the type of the checked exception that may be thrown
     * @param function the TriFunction to convert to a TriConsumer
     * @return a Throwables.TriConsumer that executes the TriFunction and ignores its result
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     */
    @Beta
    public static <A, B, C, E extends Throwable> Throwables.TriConsumer<A, B, C, E> f2c(
            final Throwables.TriFunction<? super A, ? super B, ? super C, ?, E> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return function::apply;
    }

    /**
     * Returns the provided Runnable as a Throwables.Runnable.
     * This is an identity function that simply returns the input runnable.
     * This helps with type inference when passing runnables to generic methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Runnable<IOException> runnable = Fnn.r(() -> performIOOperation());
     * }</pre>
     *
     * @param <E> the type of the checked exception that the runnable may throw
     * @param runnable the runnable to return
     * @return the same Throwables.Runnable that was provided
     * @throws IllegalArgumentException if {@code runnable} is {@code null}.
     */
    public static <E extends Throwable> Throwables.Runnable<E> r(final Throwables.Runnable<E> runnable) throws IllegalArgumentException {
        N.checkArgNotNull(runnable, cs.runnable);

        return runnable;
    }

    /**
     * Returns the provided Callable as a Throwables.Callable.
     * This is an identity function that simply returns the input callable.
     * This helps with type inference when passing callables to generic methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Callable<String, IOException> callable = Fnn.c(() -> readFromFile());
     * }</pre>
     *
     * @param <R> the type of the result of the callable
     * @param <E> the type of the checked exception that the callable may throw
     * @param callable the callable to return
     * @return the same Throwables.Callable that was provided
     * @throws IllegalArgumentException if {@code callable} is {@code null}.
     */
    public static <R, E extends Throwable> Throwables.Callable<R, E> c(final Throwables.Callable<? extends R, E> callable) throws IllegalArgumentException {
        N.checkArgNotNull(callable, cs.callable);

        return (Throwables.Callable<R, E>) callable;
    }

    /**
     * Converts a Runnable to a Callable that returns {@code null} after executing the runnable.
     * The returned callable will execute the runnable's run method and then return {@code null}.
     * This is useful for adapting runnables to callable interfaces.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Runnable<IOException> runnable = () -> writeToFile();
     * Throwables.Callable<Void, IOException> callable = Fnn.r2c(runnable);
     * }</pre>
     *
     * @param <E> the type of the checked exception that may be thrown
     * @param runnable the runnable to convert to a callable
     * @return a Throwables.Callable that executes the runnable and returns {@code null}
     * @throws IllegalArgumentException if {@code runnable} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     */
    public static <E extends Throwable> Throwables.Callable<Void, E> r2c(final Throwables.Runnable<E> runnable) throws IllegalArgumentException {
        N.checkArgNotNull(runnable, cs.runnable);

        return () -> {
            runnable.run();
            return null;
        };
    }

    /**
     * Converts a Runnable to a Callable that returns a specified value after executing the runnable.
     * The returned callable will execute the runnable's run method and then return the specified value.
     * This is useful for adapting runnables to callables when you need a specific return value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Runnable<IOException> runnable = () -> writeToFile();
     * Throwables.Callable<Boolean, IOException> callable = Fnn.r2c(runnable, true);
     * }</pre>
     *
     * @param <R> the type of the result of the callable
     * @param <E> the type of the checked exception that may be thrown
     * @param runnable the runnable to convert to a callable
     * @param valueToReturn the value to return after executing the runnable
     * @return a Throwables.Callable that executes the runnable and returns the specified value
     * @throws IllegalArgumentException if {@code runnable} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     */
    public static <R, E extends Throwable> Throwables.Callable<R, E> r2c(final Throwables.Runnable<E> runnable, final R valueToReturn)
            throws IllegalArgumentException {
        N.checkArgNotNull(runnable, cs.runnable);

        return () -> {
            runnable.run();
            return valueToReturn;
        };
    }

    /**
     * Converts a Callable to a Runnable that ignores the callable's return value.
     * The returned runnable will execute the callable's call method and discard the result.
     * This is useful for adapting callables to runnable interfaces when you don't need the return value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Callable<String, IOException> callable = () -> readFromFile();
     * Throwables.Runnable<IOException> runnable = Fnn.c2r(callable);
     * }</pre>
     *
     * @param <E> the type of the checked exception that may be thrown
     * @param callable the callable to convert to a runnable
     * @return a Throwables.Runnable that executes the callable and ignores its result
     * @throws IllegalArgumentException if {@code callable} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     */
    public static <E extends Throwable> Throwables.Runnable<E> c2r(final Throwables.Callable<?, E> callable) throws IllegalArgumentException {
        N.checkArgNotNull(callable, cs.callable);

        return callable::call;
    }

    /**
     * Casts an abacus functional {@link Runnable} (which is already a {@code Throwables.Runnable<RuntimeException>})
     * to a {@code Throwables.Runnable} with a wider exception type. This method performs an unchecked cast;
     * since the runnable will never actually throw a checked exception, the cast is safe at runtime.
     * Use {@link #jr2r(java.lang.Runnable)} to wrap a plain {@code java.lang.Runnable} without a cast.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * com.landawn.abacus.util.function.Runnable runnable = () -> System.out.println("Hello");
     * Throwables.Runnable<IOException> throwableRunnable = Fnn.rr(runnable);
     * }</pre>
     *
     * @param <E> the type of the checked exception that the returned runnable may throw
     * @param runnable the abacus {@link Runnable} to cast; must not be {@code null}
     * @return the {@code runnable} cast to {@code Throwables.Runnable}
     * @throws IllegalArgumentException if {@code runnable} is {@code null}.
     * @see #jr2r(java.lang.Runnable)
     */
    public static <E extends Throwable> Throwables.Runnable<E> rr(final Runnable runnable) throws IllegalArgumentException {
        N.checkArgNotNull(runnable, cs.runnable);

        return (Throwables.Runnable<E>) runnable;
    }

    /**
     * Casts an abacus functional {@link com.landawn.abacus.util.function.Callable} (which is already a
     * {@code Throwables.Callable<R, RuntimeException>}) to a {@code Throwables.Callable} with a wider
     * exception type. This method performs an unchecked cast that is safe at runtime.
     * Use {@link #jc2c(java.util.concurrent.Callable)} to wrap a plain {@code java.util.concurrent.Callable} without a cast.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * com.landawn.abacus.util.function.Callable<String> callable = () -> "result";
     * Throwables.Callable<String, IOException> throwableCallable = Fnn.cc(callable);
     * }</pre>
     *
     * @param <R> the type of the result of the callable
     * @param <E> the type of the checked exception that the returned callable may throw
     * @param callable the abacus {@link Callable} to cast; must not be {@code null}
     * @return the {@code callable} cast to {@code Throwables.Callable}
     * @throws IllegalArgumentException if {@code callable} is {@code null}.
     * @see #jc2c(java.util.concurrent.Callable)
     */
    public static <R, E extends Throwable> Throwables.Callable<R, E> cc(final Callable<? extends R> callable) throws IllegalArgumentException {
        N.checkArgNotNull(callable, cs.callable);

        return (Throwables.Callable<R, E>) callable;
    }

    /**
     * Converts a standard java.lang.Runnable to a Throwables.Runnable that can throw checked exceptions.
     * If the input is already a Throwables.Runnable, it is returned as-is.
     * Otherwise, a new Throwables.Runnable is created that wraps the standard Runnable.
     * This provides safe conversion between standard and exception-throwing runnables.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Runnable javaRunnable = () -> System.out.println("Hello");
     * Throwables.Runnable<IOException> throwableRunnable = Fnn.jr2r(javaRunnable);
     * }</pre>
     *
     * @param <E> the type of the checked exception that the returned runnable may throw
     * @param runnable the standard Runnable to convert
     * @return a Throwables.Runnable that wraps the provided Runnable
     * @throws IllegalArgumentException if {@code runnable} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     */
    public static <E extends Throwable> Throwables.Runnable<E> jr2r(final java.lang.Runnable runnable) throws IllegalArgumentException {
        N.checkArgNotNull(runnable, cs.runnable);

        if (runnable instanceof Throwables.Runnable) {
            return (Throwables.Runnable<E>) runnable;
        }

        return runnable::run;
    }

    /**
     * Converts a {@code Throwables.Runnable} to a standard {@link java.lang.Runnable}.
     * If the input is already a {@code java.lang.Runnable}, it is returned as-is.
     * Otherwise, a new {@code java.lang.Runnable} is created that wraps the {@code Throwables.Runnable}
     * and converts any thrown {@code Throwable} (checked or unchecked) to a {@code RuntimeException}
     * via {@link ExceptionUtil#toRuntimeException(Throwable, boolean)}.
     * This enables using exception-throwing runnables in standard Java contexts.
     *
     * <p><b>Conversion happens only when a wrapper is created.</b> If {@code runnable} already is a
     * {@code java.lang.Runnable} - in particular an abacus {@link Runnable}, i.e. any lambda whose static type is
     * {@code com.landawn.abacus.util.function.Runnable} - it is returned as is, and whatever it throws reaches the
     * caller with <b>no</b> conversion: an {@code AssertionError} stays an {@code AssertionError}, and an
     * {@code UndeclaredThrowableException} wrapping an {@code IOException} stays an
     * {@code UndeclaredThrowableException}.</p>
     *
     * <p>For any other {@code runnable}, <b>an {@link Error} is wrapped too:</b> an {@code AssertionError},
     * {@code StackOverflowError} or {@code OutOfMemoryError} thrown by the runnable reaches the caller as a plain
     * {@code RuntimeException} whose cause is the {@code Error}, exactly as with {@link Throwables.Runnable#unchecked()}.
     * An ordinary {@code RuntimeException} is rethrown unchanged unless a mapper has been registered for its class with
     * {@link ExceptionUtil#registerRuntimeExceptionMapper(Class, java.util.function.Function)} (then the mapper's result
     * is thrown), and a wrapper such as {@code UndeclaredThrowableException} is unwrapped first. When the runnable throws
     * only {@code Exception}s and {@code Error}s must propagate unchanged, use {@link Fn#rr(Throwables.Runnable)}
     * instead, which catches only {@code Exception} and always wraps.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Runnable<IOException> throwableRunnable = () -> writeToFile();
     * java.lang.Runnable javaRunnable = Fnn.r2jr(throwableRunnable);
     * executor.execute(javaRunnable);
     * }</pre>
     *
     * @param runnable the Throwables.Runnable to convert
     * @return a standard {@code java.lang.Runnable} that wraps the provided {@code Throwables.Runnable},
     *         re-throwing any exception as an unchecked {@code RuntimeException}
     * @throws IllegalArgumentException if {@code runnable} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     * @see Throwables.Runnable#unchecked()
     * @see Fn#rr(Throwables.Runnable)
     */
    public static java.lang.Runnable r2jr(final Throwables.Runnable<?> runnable) throws IllegalArgumentException {
        N.checkArgNotNull(runnable, cs.runnable);

        if (runnable instanceof java.lang.Runnable) {
            return (java.lang.Runnable) runnable;
        }

        return () -> {
            try {
                runnable.run();
            } catch (final Throwable e) { // NOSONAR
                throw ExceptionUtil.toRuntimeException(e, true);
            }
        };
    }

    /**
     * Converts a standard {@link java.util.concurrent.Callable} to a {@code Throwables.Callable<R, Exception>}.
     * If the input is already a {@code Throwables.Callable}, it is returned as-is (cast to
     * {@code Throwables.Callable<R, Exception>}). Otherwise, a new {@code Throwables.Callable} is created
     * that delegates to the standard {@code Callable}. This provides safe conversion between standard
     * and exception-throwing callables.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.util.concurrent.Callable<String> javaCallable = () -> "result";
     * Throwables.Callable<String, Exception> throwableCallable = Fnn.jc2c(javaCallable);
     * }</pre>
     *
     * @param <R> the type of the result of the callable
     * @param callable the standard {@code java.util.concurrent.Callable} to convert
     * @return a {@code Throwables.Callable<R, Exception>} that delegates to the provided callable
     * @throws IllegalArgumentException if {@code callable} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     * @see #c2jc(Throwables.Callable)
     */
    public static <R> Throwables.Callable<R, Exception> jc2c(final java.util.concurrent.Callable<? extends R> callable) throws IllegalArgumentException {
        N.checkArgNotNull(callable, cs.callable);

        if (callable instanceof Throwables.Callable) {
            return (Throwables.Callable<R, Exception>) callable;
        }

        return callable::call;
    }

    /**
     * Converts a Throwables.Callable to a standard java.util.concurrent.Callable.
     * If the input is already a java.util.concurrent.Callable, it is returned as-is.
     * Otherwise, a new java.util.concurrent.Callable is created that wraps the Throwables.Callable.
     * This enables using exception-throwing callables in standard Java contexts.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Callable<String, IOException> throwableCallable = () -> readFromFile();
     * java.util.concurrent.Callable<String> javaCallable = Fnn.c2jc(throwableCallable);
     * executor.submit(javaCallable);
     * }</pre>
     *
     * @param <R> the type of the result of the callable
     * @param callable the Throwables.Callable to convert
     * @return a standard {@code java.util.concurrent.Callable} that delegates to the provided callable
     * @throws IllegalArgumentException if {@code callable} is {@code null}.
     * @see <a href="#conversion-method-naming">Conversion Method Naming table</a>
     * @see #jc2c(java.util.concurrent.Callable)
     */
    public static <R> java.util.concurrent.Callable<R> c2jc(final Throwables.Callable<? extends R, ? extends Exception> callable)
            throws IllegalArgumentException {
        N.checkArgNotNull(callable, cs.callable);

        if (callable instanceof java.util.concurrent.Callable) {
            return (java.util.concurrent.Callable<R>) callable;
        }

        return callable::call;
    }
}
