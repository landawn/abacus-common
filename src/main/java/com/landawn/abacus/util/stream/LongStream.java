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

import java.math.BigInteger;
import java.nio.LongBuffer;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.PrimitiveIterator;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.BinaryOperator;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongBinaryOperator;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;
import java.util.function.LongToDoubleFunction;
import java.util.function.LongToIntFunction;
import java.util.function.LongUnaryOperator;
import java.util.function.ObjLongConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collector;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.IntermediateOp;
import com.landawn.abacus.annotation.LazyEvaluation;
import com.landawn.abacus.annotation.ParallelSupported;
import com.landawn.abacus.annotation.SequentialOnly;
import com.landawn.abacus.annotation.TerminalOp;
import com.landawn.abacus.util.Array;
import com.landawn.abacus.util.BiConsumers;
import com.landawn.abacus.util.Fn.FL;
import com.landawn.abacus.util.IndexedLong;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.InternalUtil.ConcatSources;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Percentage;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.function.LongBiFunction;
import com.landawn.abacus.util.function.LongBiPredicate;
import com.landawn.abacus.util.function.LongMapMultiConsumer;
import com.landawn.abacus.util.function.LongNFunction;
import com.landawn.abacus.util.function.LongTernaryOperator;
import com.landawn.abacus.util.function.LongToFloatFunction;
import com.landawn.abacus.util.function.LongTriPredicate;
import com.landawn.abacus.util.function.ToLongFunction;

/**
 * A stream of primitive {@code long} values.
 * Sequential and parallel operations such as {@code filter}, {@code map}, and {@code reduce}
 * pass values directly to primitive callbacks without boxing.
 *
 * <h2>Using a stream</h2>
 * <p>Create, configure, and consume a pipeline on one thread. Each stream supports a single
 * traversal. Continue with the stream returned by each intermediate operation. To branch or
 * repeat a computation, create a fresh stream. Unless a method documents a snapshot, keep
 * the source and other inputs unchanged until traversal finishes or the stream closes.</p>
 *
 * <p>Most intermediate operations are lazy. A terminal operation consumes the pipeline and
 * closes it on success or failure. For manual traversal with {@link #iterator()}, use
 * try-with-resources to close the stream. Repeated calls to {@link #close()} are safe.
 * A closed stream rejects further processing with {@link IllegalStateException}.</p>
 *
 * <p>Parallel stages use workers internally. This does not make a stream thread-safe.
 * Another thread can request cancellation with {@code close()}, subject to the restrictions
 * on subscriber handoff described in {@link Stream}.</p>
 *
 * <h2>Parallel execution and order</h2>
 * <p>Parallel stages such as {@code map}, {@code filter}, and {@code flatMap} can emit results
 * in completion order. Stay sequential when encounter order matters. Switching back to
 * {@code sequential()} does not restore an order lost upstream.</p>
 *
 * <p>Use associative, commutative operations for parallel reductions. When several
 * elements map to the same key, {@code toMap} can merge their values in any order and
 * {@code groupTo} can pass them to the downstream collector in any order.</p>
 *
 * <h2>Working with {@code long} values</h2>
 * <p><b>Set operations:</b> {@code intersection(Collection)} and {@code difference(Collection)} accept any
 * {@code Collection<?>} and compare each element as a boxed {@code Long} using {@code equals}, so a collection of
 * another box type silently matches nothing: {@code LongStream.of(1, 2).intersection(List.of(1, 2))} (a {@code List<Integer>}) is empty; use {@code List.of(1L, 2L)}.
 *
 * <h2>Usage examples</h2>
 * <pre>{@code
 * // Basic long stream operations
 * LongStream.of(1L, 2L, 3L, 4L, 5L)
 *     .filter(l -> l > 2)  // keeps values > 2
 *     .map(l -> l * 2)     // maps each value to double its value
 *     .sum();              // returns 24
 *
 * // Range-based operations for large sequences
 * LongStream.range(1L, 1_000_001L)  // contains numbers 1 to 1,000,000
 *     .filter(l -> l % 2 == 0)      // keeps even numbers only
 *     .limit(10)                    // keeps first 10 even numbers
 *     .toArray();                   // [2L, 4L, 6L, 8L, 10L, 12L, 14L, 16L, 18L, 20L]
 *
 * // Statistical operations
 * LongSummaryStatistics stats = LongStream.of(1_000L, 1_025L, 1_040L)
 *     .filter(time -> time > 0)  // filters valid timestamps
 *     .summaryStatistics();      // gets min, max, avg, count
 *
 * // Parallel processing for large datasets
 * long result = LongStream.range(1L, 1_000_000L)
 *     .parallel()             // switches to parallel processing
 *     .filter(l -> l % 2 == 0)  // keeps even numbers
 *     .map(l -> l * l)        // maps each value to its square
 *     .sum();                 // returns the sum of squares
 *
 * // Integration with other stream types
 * DoubleStream percentages = LongStream.of(35L, 80L)
 *     .mapToDouble(l -> l / 100.0)  // maps to percentages
 *     .filter(d -> d > 0.5);        // keeps values > 50%
 * }</pre>
 *
 * <p><b>Long-Specific Operations:</b>
 * <ul>
 *   <li>{@code filter(LongPredicate)} - Filter longs based on conditions</li>
 *   <li>{@code map(LongUnaryOperator)} - Transform long values</li>
 *   <li>{@code reduce(LongBinaryOperator)} - Reduce to single long value</li>
 *   <li>{@code sum()}, {@code average()}, {@code min()}, {@code max()} - Mathematical aggregations</li>
 *   <li>{@code range()}, {@code rangeClosed()} - Generate long sequences</li>
 *   <li>{@code mapToInt()}, {@code mapToDouble()}, {@code mapToObj()} - Convert to other stream types</li>
 *   <li>{@code boxed()} - Convert to Stream&lt;Long&gt;</li>
 * </ul>
 *
 * <p><b>abacus {@code LongStream} vs. {@link java.util.stream.LongStream JDK LongStream} &mdash; how they differ:</b>
 * This {@code LongStream} mirrors the JDK's {@link java.util.stream.LongStream} (the same lazy, single-use,
 * primitive-{@code long} pipeline) but adds a much larger operation set and a few behavioral differences,
 * paralleling the relationship between the abacus and JDK object {@link Stream}s:
 *
 * <table border="1">
 *   <caption>abacus {@code LongStream} compared with {@code java.util.stream.LongStream}</caption>
 *   <tr><th>Aspect</th><th>abacus {@code LongStream}</th><th>JDK {@code java.util.stream.LongStream}</th></tr>
 *   <tr>
 *     <td>Operation set</td>
 *     <td>Much larger &mdash; e.g. {@code takeWhile}/{@code dropWhile} (independent of the JDK version),
 *         {@code collapse}, {@code scan}, {@code step}, {@code zipWith}/{@code mergeWith}, plus convenient
 *         terminals and {@link LongList} conversions.</td>
 *     <td>The standard, smaller set defined by {@code java.util.stream}.</td>
 *   </tr>
 *   <tr>
 *     <td>Companion primitive streams</td>
 *     <td>One of a full family: {@link ByteStream}, {@link CharStream}, {@link ShortStream}, {@link IntStream},
 *         {@code LongStream}, {@link FloatStream}, {@link DoubleStream}.</td>
 *     <td>Only {@code IntStream}, {@code LongStream}, {@code DoubleStream} exist.</td>
 *   </tr>
 *   <tr>
 *     <td>Resource lifecycle</td>
 *     <td>Closed automatically when a terminal operation completes.</td>
 *     <td>A terminal operation does not close the stream.</td>
 *   </tr>
 *   <tr>
 *     <td>Parallelism</td>
 *     <td>{@code parallel()} plus overloads taking an explicit thread count and a
 *         {@link java.util.concurrent.Executor}.</td>
 *     <td>{@code parallel()} on the shared common ForkJoinPool.</td>
 *   </tr>
 * </table>
 *
 * <p>Beyond those high-level differences, a few <i>same-named</i> operations behave differently from the JDK
 * &mdash; worth knowing when porting code; each point where the {@code JDK} differs is flagged with &#9888;&#65039;:</p>
 * <table border="1">
 *   <caption>How selected {@code LongStream} operations differ from JDK</caption>
 *   <thead>
 *     <tr><th>Operation</th><th>Behavior difference</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr>
 *       <td>{@code min}/{@code max}/{@code reduce}/{@code findFirst}/{@code findAny}/{@code average}</td>
 *       <td><b><i>abacus</i></b>: returns {@code u.OptionalLong} (and {@code u.OptionalDouble} for {@code average()}) &middot; &#9888;&#65039; <b><i>JDK</i></b>: returns {@code java.util.OptionalLong}/{@code OptionalDouble}</td>
 *     </tr>
 *     <tr>
 *       <td><b>null function arguments</b> to stream operations</td>
 *       <td><b><i>abacus</i></b>: throws {@link IllegalArgumentException} (via {@code checkArgNotNull}),
 *           and the stream is <b>closed</b> before the exception propagates &middot; &#9888;&#65039;
 *           <b><i>JDK</i></b>: throws {@link NullPointerException} and leaves the stream open.
 *           This applies throughout: a {@code null} mapper, predicate, comparator, collector,
 *           supplier or action is rejected with {@code IllegalArgumentException} naming the
 *           parameter, whether or not the individual method's javadoc repeats it.</td>
 *     </tr>
 *     <tr>
 *       <td>parallel streams ({@link #parallel()} and its overloads)</td>
 *       <td><b><i>abacus</i></b>: parallel stages such as {@code map}/{@code filter}/{@code flatMap}/{@code onEach}
 *           emit results in completion order, so encounter order is <b>not</b> guaranteed after them (for example
 *           {@code LongStream.of(array).parallel(4).map(x -> x).toArray()} may return the elements in a different order),
 *           and parallel {@code collect}/{@code reduce} need commutative functions; sort the result or stay sequential
 *           when order matters &middot; &#9888;&#65039; <b><i>JDK</i></b>: ordered parallel streams preserve encounter
 *           order for such operations.</td>
 *     </tr>
 *     <tr>
 *       <td>{@code average()}</td>
 *       <td><b><i>abacus</i></b>: computes the mean from the exact total, so a sum outside the {@code long} range does not
 *           wrap: {@code LongStream.of(Long.MAX_VALUE, Long.MAX_VALUE).average()} returns {@code 9.223372036854776E18}
 *           &middot; &#9888;&#65039; <b><i>JDK</i></b>: sums in a {@code long} that wraps silently and returns {@code -1.0}
 *           for the same input. {@code sum()} wraps in both.</td>
 *     </tr>
 *     <tr>
 *       <td>{@code count()}</td>
 *       <td><b><i>abacus</i></b> evaluates upstream abacus {@code peek} and {@code filter} stages.
 *           A known source size may avoid other traversal. In particular, {@code from(java.util.stream.*)}
 *           can delegate directly to the JDK, including after a skip, so JDK stages follow JDK rules.
 *           &middot; &#9888;&#65039; <b><i>JDK</i></b> may return the count without traversal when the size is known.</td>
 *     </tr>
 *     <tr>
 *       <td>{@code peek}/{@code onEach}</td>
 *       <td><b><i>abacus</i></b>: always invokes the action for every element pulled &middot; &#9888;&#65039; <b><i>JDK</i></b>: the action "may not be invoked" for elements it optimizes away (e.g. when {@code count()} uses the known size)</td>
 *     </tr>
 *     <tr>
 *       <td>{@code iterator()}</td>
 *       <td><b><i>abacus</i></b>: returns an extended {@code LongIterator} (and is deprecated) that does not auto-close the stream &middot; &#9888;&#65039; <b><i>JDK</i></b>: returns a {@code java.util.PrimitiveIterator.OfLong}</td>
 *     </tr>
 *   </tbody>
 * </table>
 *
 * <p><b>Prefer the abacus {@code LongStream} when:</b> you want the expanded operation set, the additional
 * primitive stream types, automatic closing of I/O-backed pipelines, or tight interop with the abacus
 * {@link Stream} / {@link LongList} ecosystem.
 *
 * <p><b>Prefer the JDK {@link java.util.stream.LongStream} when:</b> you want to avoid an extra dependency,
 * or the surrounding code is standardized on {@code java.util.stream} and must exchange JDK stream types
 * across its API boundaries.
 *
 * <p>The two convert directly: {@link #from(java.util.stream.LongStream)} wraps a JDK {@code LongStream} and
 * {@link #toJdkStream()} returns one, while {@link #boxed()} bridges to the object stream and
 * {@link #asDoubleStream()} bridges to {@code double}, which can round long values beyond 2<sup>53</sup> in magnitude.
 * {@link #asFloatStream()} has less precision and is deprecated.
 *
 * @see BaseStream
 * @see Stream
 * @see EntryStream
 * @see ByteStream
 * @see CharStream
 * @see ShortStream
 * @see IntStream
 * @see FloatStream
 * @see DoubleStream
 * @see LongIterator
 * @see LongList
 * @see LongSummaryStatistics
 * @see java.util.stream.LongStream
 * @see OptionalLong
 *
 * @see <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/stream/package-summary.html">Java Stream API</a>
 * @see <a href="https://gee.cs.oswego.edu/dl/html/StreamParallelGuidance.html">When to use parallel streams</a>
 */
@LazyEvaluation
public abstract class LongStream extends StreamBase<Long, long[], LongPredicate, LongConsumer, OptionalLong, IndexedLong, LongIterator, LongStream> {

    // Unboxes the result of an N-ary zip function; a null result is a bug in the function, not a 0 value,
    // so it is rejected (house rule: a function returning null -> NullPointerException).
    private static final ToLongFunction<Long> UNBOX_ZIP_RESULT = r -> N.requireNonNull(r, "zipFunction returned null");

    LongStream(final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, null, closeHandlers);
    }

    /**
     * Returns a stream of the elements that match {@code predicate}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L, 4L, 5L)
     *       .filter(x -> x > 3L)
     *       .toArray();   // returns [4L, 5L]
     *
     * // Filter to keep even numbers
     * LongStream.of(1L, 2L, 3L, 4L, 5L)
     *       .filter(x -> x % 2 == 0)
     *       .toArray();   // returns [2L, 4L]
     *
     * // Filter with no matches returns empty stream
     * LongStream.of(1L, 2L, 3L)
     *       .filter(x -> x > 100L)
     *       .count();   // returns 0
     *
     * // Filter on empty stream returns empty stream
     * LongStream.empty()
     *       .filter(x -> x > 0)
     *       .count();   // returns 0
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return a stream of the matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see Stream#filter(Predicate)
     */
    @ParallelSupported
    @IntermediateOp
    @Override
    public abstract LongStream filter(final LongPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the longest matching prefix of a sequential stream.
     * The first element for which {@code predicate} returns {@code false} is excluded.
     *
     * <p>In parallel, workers can test and emit matching elements beyond the first
     * nonmatching element. Use a sequential pipeline when the exact prefix matters.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L, 4L, 5L, 2L, 1L)
     *       .takeWhile(x -> x < 4L)
     *       .toArray();   // returns [1L, 2L, 3L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return a stream of matching elements subject to the parallel ordering rules above
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see Stream#takeWhile(Predicate)
     */
    @ParallelSupported
    @IntermediateOp
    @Override
    public abstract LongStream takeWhile(final LongPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Skips the leading elements while {@code predicate} returns {@code true}.
     * The first nonmatching element and all subsequent elements are retained
     * without further predicate checks.
     *
     * <p>Parallel workers take and test each element under the same lock. This preserves
     * the prefix boundary, although retained elements may be emitted out of order.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L, 4L, 5L, 2L, 1L)
     *       .dropWhile(x -> x < 4L)
     *       .toArray();   // returns [4L, 5L, 2L, 1L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return a stream of the elements following the skipped prefix
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see Stream#dropWhile(Predicate)
     */
    @ParallelSupported
    @IntermediateOp
    @Override
    public abstract LongStream dropWhile(final LongPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code long} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L, 4L)
     *       .map(x -> x * 2)
     *       .toArray();   // returns [2L, 4L, 6L, 8L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code long} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#map(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream map(LongUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code int} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert longs to ints (with potential truncation)
     * LongStream.of(100L, 200L, 300L)
     *       .mapToInt(l -> (int) l)
     *       .toArray();   // returns [100, 200, 300]
     *
     * // Extract lower 32 bits from longs
     * LongStream.of(0x123456789ABCDEFL)
     *       .mapToInt(l -> (int) (l & 0xFFFFFFFFL))
     *       .toArray();   // returns [-1985229329] (bit pattern 0x89ABCDEF)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code int} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(LongUnaryOperator)
     * @see #mapToObj(LongFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream mapToInt(LongToIntFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code float} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert longs to floats
     * LongStream.of(1L, 2L, 3L, 4L)
     *       .mapToFloat(l -> (float) l)
     *       .toArray();   // returns [1.0f, 2.0f, 3.0f, 4.0f]
     *
     * // Calculate percentages
     * LongStream.of(25L, 50L, 75L, 100L)
     *       .mapToFloat(l -> l / 100.0f)
     *       .toArray();   // returns [0.25f, 0.5f, 0.75f, 1.0f]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code float} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(LongUnaryOperator)
     * @see #mapToDouble(LongToDoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream mapToFloat(LongToFloatFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code double} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert longs to doubles
     * LongStream.of(1L, 2L, 3L, 4L)
     *       .mapToDouble(l -> (double) l)
     *       .toArray();   // returns [1.0, 2.0, 3.0, 4.0]
     *
     * // Calculate square roots
     * LongStream.of(1L, 4L, 9L, 16L)
     *       .mapToDouble(Math::sqrt)
     *       .toArray();   // returns [1.0, 2.0, 3.0, 4.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code double} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(LongUnaryOperator)
     * @see #mapToFloat(LongToFloatFunction)
     * @see java.util.stream.LongStream#mapToDouble(LongToDoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream mapToDouble(LongToDoubleFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the elements produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert longs to strings
     * LongStream.of(1L, 2L, 3L, 4L)
     *       .mapToObj(String::valueOf)
     *       .toList();   // returns ["1", "2", "3", "4"]
     *
     * // Convert timestamps to Date objects
     * LongStream.of(1609459200000L, 1612137600000L)
     *       .mapToObj(Date::new)
     *       .toList();   // returns Date objects
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param <T> the element type of the new stream
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(LongUnaryOperator)
     * @see java.util.stream.LongStream#mapToObj(LongFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> mapToObj(LongFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code long} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand each number to a range
     * LongStream.of(1L, 2L, 3L)
     *       .flatMap(n -> LongStream.range(0, n))
     *       .toLongList();   // returns [0, 0, 1, 0, 1, 2]
     *
     * // Duplicate each element
     * LongStream.of(1L, 2L, 3L)
     *       .flatMap(n -> LongStream.of(n, n))
     *       .toLongList();   // returns [1, 1, 2, 2, 3, 3]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code long} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns this stream, the result itself, or a view sharing either iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#flatMap(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream flatMap(LongFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting collections
     * into a single stream of {@code long} values. A {@code null} result contributes no elements.
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for different {@code flatMap} variants:</p>
     * <ul>
     *   <li>{@link #flatMap(LongFunction) flatMap} (uppercase 'M') - transforms each element into a {@link LongStream}.</li>
     *   <li>{@link #flatmap(LongFunction) flatmap} (this method, lowercase 'm') - transforms each element into a {@link java.util.Collection Collection} of {@link Long}.</li>
     *   <li>{@link #flatMapArray(LongFunction) flatMapArray} - transforms each element into a {@code long[]}.</li>
     * </ul>
     *
     * <p><b>Null elements within a collection</b> returned by the mapper are <em>not</em> propagated as
     * exceptions. Each {@code null} {@link Long} entry is replaced with the primitive default value
     * {@code 0L} so that this operation never throws {@link NullPointerException} when unboxing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L)
     *           .flatmap(x -> Arrays.asList(x, x * 10L))
     *           .toArray();   // [1, 10, 2, 20]
     *
     * // null elements in a returned collection become 0L
     * LongStream.of(1L)
     *           .flatmap(x -> Arrays.asList((Long) null, 7L))
     *           .toArray();   // [0, 7]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a collection
     * @return a stream of the {@code long} values from the mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(LongFunction)
     * @see #flatMapArray(LongFunction)
     * @see Stream#flatmap(java.util.function.Function)
     */
    // @ai-ignore flatmap/flatMap naming - intentional: flatMap maps to LongStream, flatmap maps to Collection<Long>, flatMapArray maps to long[]. Do not suggest renaming.
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream flatmap(LongFunction<? extends Collection<Long>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Applies {@code mapper} to each element and flattens the resulting arrays
     * into a single stream of {@code long} values. A {@code null} result contributes no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand each number to array of multiples
     * LongStream.of(2L, 3L)
     *       .flatMapArray(n -> new long[] {n, n * 10, n * 100})
     *       .toLongList();   // returns [2, 20, 200, 3, 30, 300]
     *
     * // Generate sequences based on each number
     * LongStream.of(1L, 2L, 3L)
     *       .flatMapArray(n -> new long[] {n, n + 10})
     *       .toLongList();   // returns [1, 11, 2, 12, 3, 13]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to an array
     * @return a stream of the {@code long} values from the mapped arrays
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(LongFunction)
     * @see #flattMap(LongFunction)
     * @see #flatMapToInt(LongFunction)
     * @see #flatMapToObj(LongFunction)
     */
    // @ai-ignore flatMapArray/flatMap/flattMap naming - intentional: flatMap maps to LongStream, flatMapArray maps to long[], flattMap maps to JDK java.util.stream.LongStream. Do not suggest renaming.
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream flatMapArray(LongFunction<long[]> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * This method is deprecated and not supported.
     * Returns a stream consisting of the results of replacing each element of
     * this stream with the contents of a mapped collection produced by applying
     * the provided mapping function to each element.
     *
     * <p>This method does not create a stream; it always throws before processing elements.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to a Collection
     *               (parameter is not used as this method always throws)
     * @return the new stream (this method never returns as it always throws)
     * @throws IllegalStateException if the stream is already closed
     * @throws UnsupportedOperationException if the stream is open; this method is not supported.
     * @deprecated This method is not supported. Use {@link #flatmap(LongFunction)} instead
     * @see #flatmap(LongFunction)
     */
    @Deprecated
    @ParallelSupported
    @IntermediateOp
    LongStream flattmap(@SuppressWarnings("unused") final LongFunction<? extends Collection<Long>> mapper)
            throws IllegalStateException, UnsupportedOperationException { // NOSONAR
        assertNotClosed();

        final UnsupportedOperationException ex = new UnsupportedOperationException(
                "Method 'flattmap' is deprecated and unsupported; use 'flatmap' or 'flatMap' instead");
        closeAfterFailure(ex);
        throw ex;
    }

    /**
     * Applies {@code mapper} to each element and flattens the resulting JDK streams
     * into a single stream of {@code long} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert custom stream to JDK stream within flatMap
     * LongStream.of(1L, 3L, 5L)
     *       .flattMap(n -> java.util.stream.LongStream.range(n, n + 2))
     *       .toArray();   // returns [1L, 2L, 3L, 4L, 5L, 6L]
     *
     * // Integrate with JDK stream operations
     * LongStream.of(2L, 4L)
     *       .flattMap(n -> java.util.stream.LongStream.of(n, n * 2, n * 3))
     *       .toArray();   // returns [2L, 4L, 6L, 4L, 8L, 12L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a JDK stream
     * @return a stream of the {@code long} values from the mapped JDK streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(LongFunction)
     * @see #flatMapArray(LongFunction)
     */
    // @ai-ignore flatMapArray/flatMap/flattMap naming - intentional: flatMap maps to LongStream, flatMapArray maps to long[], flattMap maps to JDK java.util.stream.LongStream. Do not suggest renaming.
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream flattMap(LongFunction<? extends java.util.stream.LongStream> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Alias for {@link #flattMap(LongFunction)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1, 2, 3)
     *       .flatMapJdkStream(n -> java.util.stream.LongStream.range(0, n))
     *       .toLongList();   // returns [0, 0, 1, 0, 1, 2]
     *
     * LongStream.of(5, 10)
     *       .flatMapJdkStream(n -> java.util.stream.LongStream.of(n, n * 2))
     *       .toLongList();   // returns [5, 10, 10, 20]
     *
     * LongStream.empty()
     *       .flatMapJdkStream(n -> java.util.stream.LongStream.of(n))
     *       .toLongList();   // returns []
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@link LongStream} consisting of the flattened contents of the mapped JDK streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public LongStream flatMapJdkStream(final LongFunction<? extends java.util.stream.LongStream> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return flattMap(mapper);
    }

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code int} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Extract int digits from long numbers
     * LongStream.of(123L, 456L)
     *       .flatMapToInt(n -> IntStream.of(
     *           (int)(n / 100), (int)((n / 10) % 10), (int)(n % 10)))
     *       .toArray();   // returns [1, 2, 3, 4, 5, 6]
     *
     * // Convert longs to int ranges
     * LongStream.of(2L, 3L)
     *       .flatMapToInt(n -> IntStream.range(0, (int)n))
     *       .toArray();   // returns [0, 1, 0, 1, 2]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code int} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream flatMapToInt(LongFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code float} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate fractional values from longs
     * LongStream.of(1L, 2L)
     *       .flatMapToFloat(n -> FloatStream.of(n * 0.1f, n * 0.5f, n * 1.0f))
     *       .toArray();   // returns [0.1f, 0.5f, 1.0f, 0.2f, 1.0f, 2.0f]
     *
     * // Convert timestamps to normalized time ranges
     * LongStream.of(100L, 200L)
     *       .flatMapToFloat(n -> FloatStream.of(n / 100.0f, n / 50.0f))
     *       .toArray();   // returns [1.0f, 2.0f, 2.0f, 4.0f]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code float} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream flatMapToFloat(LongFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code double} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate precision values from longs
     * LongStream.of(1L, 2L)
     *       .flatMapToDouble(n -> DoubleStream.of(n, n + 0.5, n + 1.0))
     *       .toArray();   // returns [1.0, 1.5, 2.0, 2.0, 2.5, 3.0]
     *
     * // Create mathematical series
     * LongStream.of(2L, 3L)
     *       .flatMapToDouble(n -> DoubleStream.of(Math.sqrt(n), Math.pow(n, 2)))
     *       .toArray();   // returns [1.414..., 4.0, 1.732..., 9.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code double} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream flatMapToDouble(LongFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of elements. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert numbers to strings with variations
     * LongStream.of(1L, 2L)
     *       .flatMapToObj(n -> Stream.of("Number: " + n, "Value: " + n))
     *       .toList();   // returns ["Number: 1", "Value: 1", "Number: 2", "Value: 2"]
     *
     * // Generate object sequences from numbers
     * LongStream.of(2L, 3L)
     *       .flatMapToObj(n -> Stream.generate(() -> "Item-" + n).limit(n))
     *       .toList();   // returns ["Item-2", "Item-2", "Item-3", "Item-3", "Item-3"]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param <T> the element type of the new stream
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the elements from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(LongFunction)
     * @see #flatmapToObj(LongFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapToObj(LongFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting collections
     * into a single stream of elements. A {@code null} result contributes no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Flatten collections generated from longs
     * LongStream.of(2L, 3L)
     *       .flatmapToObj(n -> Arrays.asList("A" + n, "B" + n))
     *       .toList();   // returns ["A2", "B2", "A3", "B3"]
     *
     * // Generate dynamic lists from numbers
     * LongStream.of(1L, 2L)
     *       .flatmapToObj(n -> Collections.nCopies((int)n, "X"))
     *       .toList();   // returns ["X", "X", "X"]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param <T> the element type of the new stream
     * @param mapper a stateless, non-interfering function that maps each element to a collection
     * @return a stream of the elements from the mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapToObj(LongFunction)
     * @see #flatMapArrayToObj(LongFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatmapToObj(LongFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Applies {@code mapper} to each element and flattens the resulting arrays
     * into a single stream of elements. A {@code null} result contributes no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert longs to string arrays
     * LongStream.of(1L, 2L)
     *       .flatMapArrayToObj(n -> new String[]{"#" + n, "*" + n})
     *       .toList();   // returns ["#1", "*1", "#2", "*2"]
     *
     * // Generate object arrays dynamically
     * LongStream.of(10L, 20L)
     *       .flatMapArrayToObj(n -> new Integer[]{(int)n, (int)(n * 2)})
     *       .toList();   // returns [10, 20, 20, 40]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param <T> the element type of the new stream
     * @param mapper a stateless, non-interfering function that maps each element to an array
     * @return a stream of the elements from the mapped arrays
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapToObj(LongFunction)
     * @see #flatmapToObj(LongFunction)
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapArrayToObj(LongFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the elements emitted by {@code mapper}.
     * For each input element, the mapper can pass zero or more output elements
     * to the supplied consumer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map each element to multiple values
     * LongStream.of(1L, 2L)
     *       .mapMulti((n, consumer) -> {
     *           consumer.accept(n);
     *           consumer.accept(n * 10);
     *           consumer.accept(n * 100);
     *       })
     *       .toArray();   // returns [1L, 10L, 100L, 2L, 20L, 200L]
     *
     * // Conditionally emit multiple values
     * LongStream.of(1L, 2L, 3L, 4L)
     *       .mapMulti((n, consumer) -> {
     *           if (n % 2 == 0) {
     *               consumer.accept(n);
     *               consumer.accept(n / 2);
     *           }
     *       })
     *       .toArray();   // returns [2L, 1L, 4L, 2L]
     * }</pre>
     *
     * <p>During sequential traversal, a source callback or mapper that recursively probes or reads
     * the same open result iterator receives an {@link IllegalStateException}. The callback can
     * still close the result.</p>
     *
     * <p>The consumer handed to {@code mapper} is valid only during that call; keeping it and calling it later is not
     * supported. If {@code mapper} throws, none of the values it emitted during that call reach the result.</p>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported};
     * buffers the values emitted for one input element before exposing them downstream.
     *
     * @param mapper a stateless, non-interfering function that emits zero or more elements per input
     * @return a stream of the emitted elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream mapMulti(LongMapMultiConsumer mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and returns a stream of the
     * values present in the resulting optionals. Empty optionals contribute no elements.
     *
     * <p>Note: copied from StreamEx: <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License 2.0 and may be modified.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Filter and transform in one operation
     * LongStream.of(1L, 2L, 3L, 4L, 5L)
     *       .mapPartial(n -> n % 2 == 0 ? OptionalLong.of(n * 10) : OptionalLong.empty())
     *       .toArray();   // returns [20L, 40L]
     *
     * // Safe division with partial mapping
     * LongStream.of(10L, 0L, 20L, 0L, 30L)
     *       .mapPartial(n -> n != 0 ? OptionalLong.of(100 / n) : OptionalLong.empty())
     *       .toArray();   // returns [10L, 5L, 3L]
     * }</pre>
     *
     * <p>The mapper must return an empty optional - never {@code null} - for an element that has no result; a {@code null}
     * return fails with a {@link NullPointerException} when the element is reached.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a non-null optional
     * @return a stream of the values present in the mapped optionals
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream mapPartial(LongFunction<OptionalLong> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and returns a stream of the
     * values present in the resulting JDK optionals. Empty optionals contribute no elements.
     *
     * <p>Note: copied from StreamEx: <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License 2.0 and may be modified.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Filter and transform using JDK OptionalLong
     * LongStream.of(1L, 2L, 3L, 4L, 5L)
     *       .mapPartialJdk(n -> n > 2 ? java.util.OptionalLong.of(n * 2) : java.util.OptionalLong.empty())
     *       .toArray();   // returns [6L, 8L, 10L]
     *
     * // Integration with JDK APIs returning OptionalLong
     * LongStream.of(5L, -1L, 10L)
     *       .mapPartialJdk(n -> n > 0 ? java.util.OptionalLong.of(n) : java.util.OptionalLong.empty())
     *       .toArray();   // returns [5L, 10L]
     * }</pre>
     *
     * <p>The mapper must return an empty optional - never {@code null} - for an element that has no result; a {@code null}
     * return fails with a {@link NullPointerException} when the element is reached.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a non-null optional
     * @return a stream of the values present in the mapped optionals
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream mapPartialJdk(LongFunction<java.util.OptionalLong> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Maps each consecutive range to one result using its first and last elements.
     * The first element starts a range. For each candidate, {@code sameRange} compares
     * the first element of the current range with the candidate. A failed test starts
     * a new range at that candidate. For a one-element range, {@code mapper} receives
     * the same element twice.
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 3, 10, 11, 20, 21] and the sameRange predicate returns true
     * when the difference between elements is less than 2, the stream will map ranges [1,2], [3,3], [10,11], [20,21].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate range sums for consecutive numbers
     * LongStream.of(1L, 2L, 3L, 10L, 11L, 20L)
     *       .rangeMap((first, next) -> next - first <= 1, (first, last) -> first + last)
     *       .toArray();   // returns [3L, 6L, 21L, 40L] - (first+last) of ranges [1,2], [3,3], [10,11], [20,20]
     *
     * // Group by proximity threshold
     * LongStream.of(100L, 102L, 105L, 200L, 202L)
     *       .rangeMap((first, next) -> next - first < 5, (first, last) -> last - first)
     *       .toArray();   // returns [2L, 0L, 2L] - (last-first) of ranges [100,102], [105,105], [200,202]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * <p>During manual iteration, a failed source read does not replay earlier group members.
     * A successfully read candidate remains cached if the grouping predicate throws.
     * Recursively probing or reading this result iterator from the source or while building
     * a group throws {@link IllegalStateException}. The range mapper runs after the group is complete.</p>
     *
     * @param sameRange a predicate that tests the first element of a range and the next candidate
     * @param mapper a function that maps the first and last elements of a range to a result
     * @return a stream containing one result per range
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code sameRange}, {@code mapper} is {@code null}
     * @see Stream#rangeMap(BiPredicate, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract LongStream rangeMap(final LongBiPredicate sameRange, final LongBinaryOperator mapper)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Maps each consecutive range to one result using its first and last elements.
     * The first element starts a range. For each candidate, {@code sameRange} compares
     * the first element of the current range with the candidate. A failed test starts
     * a new range at that candidate. For a one-element range, {@code mapper} receives
     * the same element twice.
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 3, 10, 11, 20, 21] and the sameRange predicate returns true
     * when the difference between elements is less than 2, the stream will map ranges [1,2], [3,3], [10,11], [20,21] to objects
     * using the mapper function.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create range descriptions
     * LongStream.of(1L, 2L, 3L, 10L, 11L, 20L)
     *       .rangeMapToObj((first, next) -> next - first <= 1,
     *                      (first, last) -> first + "-" + last)
     *       .toList();   // returns ["1-2", "3-3", "10-11", "20-20"]
     *
     * // Map ranges to custom objects
     * LongStream.of(100L, 101L, 200L, 201L, 202L)
     *       .rangeMapToObj((first, next) -> next - first == 1,
     *                      Pair::of)
     *       .toList();   // returns [(100, 101), (200, 201), (202, 202)]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * <p>During manual iteration, a failed source read does not replay earlier group members.
     * A successfully read candidate remains cached if the grouping predicate throws.
     * Recursively probing or reading this result iterator from the source or while building
     * a group throws {@link IllegalStateException}. The range mapper runs after the group is complete.</p>
     *
     * @param <T> the element type of the new stream
     * @param sameRange a predicate that tests the first element of a range and the next candidate
     * @param mapper a function that maps the first and last elements of a range to a result
     * @return a stream containing one result per range
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code sameRange}, {@code mapper} is {@code null}
     * @see Stream#rangeMap(BiPredicate, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract <T> Stream<T> rangeMapToObj(final LongBiPredicate sameRange, final LongBiFunction<? extends T> mapper)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements into lists.
     * The predicate {@code collapsible} tests each pair of adjacent input elements.
     * A failed test starts a new group at the second element of the pair.
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 5, 6, 7, 10] and the predicate
     * tests whether the difference between consecutive elements is less than 3,
     * the resulting stream will contain [[1, 2], [5, 6, 7], [10]].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group consecutive numbers
     * LongStream.of(1L, 2L, 3L, 10L, 11L, 20L)
     *       .collapse((last, next) -> next - last == 1)
     *       .map(LongList::toArray)
     *       .toList();   // returns [[1, 2, 3], [10, 11], [20]]
     *
     * // Group by proximity threshold
     * LongStream.of(100L, 101L, 105L, 106L, 200L)
     *       .collapse((last, next) -> next - last < 3)
     *       .map(LongList::toArray)
     *       .toList();   // returns [[100, 101], [105, 106], [200]]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential};
     * buffers the current group in a {@link LongList}.
     *
     * <p>During manual iteration, a failed source read does not replay earlier group members.
     * A successfully read candidate remains cached if the grouping predicate throws.
     * Recursively probing or reading this result iterator from the source or while building
     * a group throws {@link IllegalStateException}.</p>
     *
     * @param collapsible a predicate that tests whether adjacent elements belong to the same group
     * @return a stream containing one list per group
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code collapsible} is {@code null}
     * @see Stream#collapse(BiPredicate)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<LongList> collapse(final LongBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements and reduces each group to a single value.
     * The predicate {@code collapsible} tests each pair of adjacent input elements.
     * A failed test starts a new group at the second element of the pair.
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 5, 6, 7, 10] and the predicate
     * tests whether the difference between consecutive elements is less than 3,
     * and the merge function sums the elements, the resulting stream will contain [3, 18, 10].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum consecutive numbers
     * LongStream.of(1L, 2L, 3L, 10L, 11L, 20L)
     *       .collapse((last, next) -> next - last == 1, Long::sum)
     *       .toArray();   // returns [6L, 21L, 20L] - sums of [1,2,3], [10,11], [20]
     *
     * // Keep maximum within groups
     * LongStream.of(5L, 3L, 8L, 100L, 99L, 200L)
     *       .collapse((last, next) -> Math.abs(next - last) < 10, Long::max)
     *       .toArray();   // returns [8L, 100L, 200L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * <p>During manual iteration, a failed source read does not replay earlier group members.
     * A successfully read candidate remains cached if the grouping predicate throws.
     * Recursively probing or reading this result iterator from the source or while building
     * a group throws {@link IllegalStateException}.</p>
     *
     * @param collapsible a predicate that tests whether adjacent elements belong to the same group
     * @param mergeFunction a function that combines the current result with the next element of the group
     * @return a stream containing one result per group
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code collapsible}, {@code mergeFunction} is {@code null}
     * @see Stream#collapse(BiPredicate, BinaryOperator)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract LongStream collapse(final LongBiPredicate collapsible, final LongBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements and reduces each group to a single value.
     * For each candidate, {@code collapsible} tests the first and last elements of the
     * current group together with the candidate.
     * A failed test starts a new group at the candidate.
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 5, 6, 7, 10] and the predicate
     * tests whether the difference between the first element of the group and the next element is less than 5,
     * and the merge function sums the elements, the resulting stream will contain [8, 23].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collapse based on range from first to next element
     * LongStream.of(1L, 2L, 5L, 6L, 7L, 10L)
     *       .collapse((first, last, next) -> next - first < 5, Long::sum)
     *       .toArray();   // returns [8L, 23L] - sums of groups [1,2,5] and [6,7,10] where span from first element is < 5
     *
     * // Advanced grouping with first/last tracking
     * LongStream.of(100L, 105L, 110L, 200L, 205L)
     *       .collapse((first, last, next) -> (next - first) <= 20, Long::sum)
     *       .toArray();   // returns [315L, 405L] - sums of groups [100,105,110] and [200,205] where span from first element is <= 20
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * <p>During manual iteration, a failed source read does not replay earlier group members.
     * A successfully read candidate remains cached if the grouping predicate throws.
     * Recursively probing or reading this result iterator from the source or while building
     * a group throws {@link IllegalStateException}.</p>
     *
     * @param collapsible a predicate that tests the first and last group elements and the next candidate
     * @param mergeFunction a function that combines the current result with the next element of the group
     * @return a stream containing one result per group
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code collapsible}, {@code mergeFunction} is {@code null}
     * @see Stream#collapse(com.landawn.abacus.util.function.TriPredicate, BinaryOperator)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract LongStream collapse(final LongTriPredicate collapsible, final LongBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the running results of combining the elements in encounter order.
     * The first element becomes the first result without invoking {@code accumulator}.
     * An empty stream produces no results.
     *
     * For example, given a stream of numbers [1, 2, 3, 4], and an accumulator that performs addition,
     * the output would be a stream of numbers [1, 3, 6, 10].
     *
     * This is an intermediate operation.
     * This operation is sequential only, even when called on a parallel stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate running sum (prefix sum)
     * LongStream.of(1L, 2L, 3L, 4L)
     *       .scan(Long::sum)
     *       .toArray();   // returns [1L, 3L, 6L, 10L]
     *
     * // Calculate running product
     * LongStream.of(2L, 3L, 4L)
     *       .scan((a, b) -> a * b)
     *       .toArray();   // returns [2L, 6L, 24L]
     *
     * // Running maximum
     * LongStream.of(5L, 2L, 8L, 1L, 9L)
     *       .scan(Long::max)
     *       .toArray();   // returns [5L, 5L, 8L, 8L, 9L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * <p>The first successfully read source element initializes the result without invoking the accumulator.</p>
     *
     * <p>A recursive read of this result iterator from the source or accumulator throws {@link IllegalStateException}.
     * If the accumulator fails, the input stays consumed and the previous result is retained.</p>
     *
     * @param accumulator a function that combines the preceding result with the next element
     * @return a stream of the running results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(BinaryOperator)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract LongStream scan(final LongBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the running results of combining each element with the preceding result,
     * starting with {@code init}. The initial value is not emitted. An empty stream produces
     * no results.
     *
     * For example, given a stream of numbers [1, 2, 3, 4], an initial value of 10, and an accumulator that performs addition,
     * the output would be a stream of numbers [11, 13, 16, 20].
     * This is an intermediate operation.
     * This operation is sequential only, even when called on a parallel stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Running sum with initial value
     * LongStream.of(1L, 2L, 3L)
     *       .scan(10L, Long::sum)
     *       .toArray();   // returns [11L, 13L, 16L]
     *
     * // Running product with multiplier
     * LongStream.of(2L, 3L, 4L)
     *       .scan(5L, (a, b) -> a * b)
     *       .toArray();   // returns [10L, 30L, 120L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * <p>A recursive read of this result iterator from the source or accumulator throws {@link IllegalStateException}.
     * If the accumulator fails, the input stays consumed and the previous result is retained.</p>
     *
     * @param init the initial value of the accumulator
     * @param accumulator a function that combines the preceding result with the next element
     * @return a stream of the running results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(Object, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract LongStream scan(final long init, final LongBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the running results of combining each element with the preceding result,
     * starting with {@code init}. If {@code initIncluded} is {@code true}, the stream emits
     * {@code init} before reading any elements, even if the input is empty.
     *
     * This is an intermediate operation.
     * This operation is sequential only, even when called on a parallel stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Include initial value in output
     * LongStream.of(1L, 2L, 3L)
     *       .scan(0L, true, Long::sum)
     *       .toArray();   // returns [0L, 1L, 3L, 6L]
     *
     * // Exclude initial value (like scan(init, accumulator))
     * LongStream.of(1L, 2L, 3L)
     *       .scan(10L, false, Long::sum)
     *       .toArray();   // returns [11L, 13L, 16L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * <p>A recursive read of this result iterator from the source or accumulator throws {@link IllegalStateException}.
     * If the accumulator fails, the input stays consumed and the previous result is retained.</p>
     *
     * @param init the initial value of the accumulator
     * @param initIncluded whether to emit {@code init} before the first accumulated result
     * @param accumulator a function that combines the preceding result with the next element
     * @return a stream of the running results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(Object, boolean, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract LongStream scan(final long init, final boolean initIncluded, final LongBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream with the values in {@code a} before the elements of this stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Add header values to stream
     * LongStream.of(3L, 4L, 5L)
     *       .prepend(1L, 2L)
     *       .toArray();   // returns [1L, 2L, 3L, 4L, 5L]
     *
     * // Add default values at the beginning
     * LongStream.of(100L, 200L)
     *       .prepend(0L)
     *       .toArray();   // returns [0L, 100L, 200L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly sequential} source pull (preserves parallel mode for downstream stages); does not buffer elements in memory.
     *
     * @param a the values to prepend, or {@code null} for no values
     * @return a stream with the specified elements prepended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract LongStream prepend(final long... a) throws IllegalStateException;

    /**
     * Returns a stream with the values in {@code a} after the elements of this stream.
     *
     * <p>This is an intermediate operation. Source pull is sequential, while preserving parallel mode if this stream is parallel.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Add footer values to stream
     * LongStream.of(1L, 2L, 3L)
     *       .append(4L, 5L)
     *       .toArray();   // returns [1L, 2L, 3L, 4L, 5L]
     *
     * // Add terminator value
     * LongStream.of(100L, 200L)
     *       .append(-1L)
     *       .toArray();   // returns [100L, 200L, -1L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly sequential} source pull (preserves parallel mode for downstream stages); does not buffer elements in memory.
     *
     * @param a the values to append, or {@code null} for no values
     * @return a stream with the specified elements appended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract LongStream append(final long... a) throws IllegalStateException;

    /**
     * Returns a stream of the elements of this stream, or the values in {@code a} if this stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Empty stream gets default values
     * LongStream.empty()
     *       .appendIfEmpty(1L, 2L, 3L)
     *       .toArray();   // returns [1L, 2L, 3L]
     *
     * // Non-empty stream keeps its elements
     * LongStream.of(100L, 200L)
     *       .appendIfEmpty(999L)
     *       .toArray();   // returns [100L, 200L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @param a the values to use if this stream is empty, or {@code null} for no values
     * @return a stream containing this stream's elements if it is non-empty, otherwise the specified elements;
     *         this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract LongStream appendIfEmpty(final long... a) throws IllegalStateException;

    /**
     * Selects up to {@code n} of the greatest elements in natural order.
     * If the stream contains fewer than {@code n} elements, all are selected.
     * The order of the selected elements is unspecified.
     *
     * <p>Selection runs sequentially, even for a parallel stream. For positive {@code n}, the first
     * traversal consumes and closes an iterator-backed source before returning any value.
     * With the built-in natural order, a direct range or repetition can skip positions that cannot
     * affect the result, even after a reversal or rotation.</p>
     *
     * <p>If a source read fails, the source remains open. Retrying resumes selection,
     * and closing the result closes the source.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get top 3 largest numbers
     * LongStream.of(1L, 5L, 3L, 9L, 2L, 8L)
     *       .top(3)
     *       .sorted()
     *       .toArray();   // returns [5L, 8L, 9L]
     *
     * // Request more than available
     * LongStream.of(10L, 20L)
     *       .top(5)
     *       .toArray();   // returns [10L, 20L] or [20L, 10L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; buffers up to {@code n} elements.
     *
     * <p>A source or comparison callback that recursively traverses the same result iterator while it is
     * selecting candidates receives an {@link IllegalStateException}.</p>
     *
     * @param n the maximum number of elements to select, which must be nonnegative
     * @return a stream of the selected elements in unspecified order
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @SequentialOnly
    @IntermediateOp
    public abstract LongStream top(int n) throws IllegalStateException, IllegalArgumentException;

    /**
     * Selects up to {@code n} of the greatest elements according to {@code comparator}.
     * If the stream contains fewer than {@code n} elements, all are selected.
     * The order of the selected elements is unspecified.
     *
     * <p>Selection runs sequentially, even for a parallel stream. For positive {@code n}, the first
     * traversal consumes and closes an iterator-backed source before returning any value.
     * With the built-in natural order, a direct range or repetition can skip positions that cannot
     * affect the result, even after a reversal or rotation.</p>
     *
     * <p>If a source read fails, the source remains open. Retrying resumes selection,
     * and closing the result closes the source.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get top 3 smallest numbers (reverse order)
     * LongStream.of(1L, 5L, 3L, 9L, 2L, 8L)
     *       .top(3, Comparator.reverseOrder())
     *       .sorted()
     *       .toArray();   // returns [1L, 2L, 3L] (sorted ascending)
     *
     * // Custom comparator (e.g., by absolute value)
     * LongStream.of(-100L, 50L, -75L, 25L)
     *       .top(2, Comparator.comparingLong(Math::abs))
     *       .toArray();   // returns [-100L, -75L] or similar
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; buffers up to {@code n} elements,
     * except that an unsorted array-backed stream may select the result in a copy of all its elements (for
     * {@code Comparators.naturalOrder()} and {@code n > 64}).
     *
     * <p>During manual iteration over an iterator-backed source, a failed comparison leaves earlier
     * candidates intact. A retry resumes after the element whose comparison failed.</p>
     *
     * <p>A source or comparison callback that recursively traverses the same result iterator while it is
     * selecting candidates receives an {@link IllegalStateException}.</p>
     *
     * @param n the maximum number of elements to select, which must be nonnegative
     * @param comparator the comparator that determines which elements are greatest
     * @return a stream of the selected elements in unspecified order
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative, or if {@code comparator} is {@code null}.
     */
    @SequentialOnly
    @IntermediateOp
    public abstract LongStream top(final int n, Comparator<? super Long> comparator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collects the elements of this stream into a {@link LongList} without boxing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L, 4L, 5L)
     *     .filter(x -> x > 2)
     *     .toLongList();   // returns LongList [3, 4, 5]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; buffers all elements in memory.
     *
     * @return a list containing the elements of this stream
     * @throws IllegalStateException if the stream is already closed or the result is known to contain more than
     *         {@code Integer.MAX_VALUE - 8} elements
     */
    @SequentialOnly
    @TerminalOp
    public abstract LongList toLongList() throws IllegalStateException;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value.
     * Duplicate keys cause an {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L)
     *     .toMap(n -> "key" + n, n -> n * 10);
     *     // Result: {key1=10, key2=20, key3=30}
     *
     * LongStream.range(1, 4)
     *     .toMap(n -> n, n -> String.valueOf(n));
     *     // Result: {1="1", 2="2", 3="3"}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <E> the type of exception thrown by the key mapping function
     * @param <E2> the type of exception thrown by the value mapping function
     * @param keyMapper a non-interfering, stateless function to apply to each element to get the keys
     * @param valueMapper a non-interfering, stateless function to apply to each element to get the values
     * @return a map of the resulting keys and values
     * @throws IllegalStateException if the stream is already closed or duplicate keys are encountered
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper} is {@code null}
     * @throws E if the key mapping function throws an exception
     * @throws E2 if the value mapping function throws an exception
     * @see Collectors#toMap(Function, Function)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(Throwables.LongFunction<? extends K, E> keyMapper,
            Throwables.LongFunction<? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value. The {@code mapFactory} creates the result map.
     * Duplicate keys cause an {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(3L, 1L, 2L)
     *     .toMap(n -> n, n -> "value" + n, () -> new LinkedHashMap<Long, String>());
     *     // Result: LinkedHashMap {3="value3", 1="value1", 2="value2"} (insertion order preserved)
     *
     * LongStream.of(5L, 3L, 8L)
     *     .toMap(n -> n, n -> n * n, () -> new TreeMap<Long, Long>());
     *     // Result: TreeMap {3=9, 5=25, 8=64} (sorted by keys)
     * }</pre>
     *
     * <p><b>Note:</b> supply {@code mapFactory} as a lambda, not as a constructor reference. A
     * constructor reference such as {@code LinkedHashMap::new} is <i>inexact</i>, so the compiler
     * cannot choose between this overload and
     * {@link #toMap(Throwables.LongFunction, Throwables.LongFunction, BinaryOperator)} and reports
     * {@code reference to toMap is ambiguous}.
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <M> the type of the resulting {@code Map}
     * @param <E> the type of exception thrown by the key mapping function
     * @param <E2> the type of exception thrown by the value mapping function
     * @param keyMapper a non-interfering, stateless function to apply to each element to get the keys
     * @param valueMapper a non-interfering, stateless function to apply to each element to get the values
     * @param mapFactory a supplier providing a new empty {@code Map} into which the results will be inserted
     * @return a map of the resulting keys and values
     * @throws IllegalStateException if the stream is already closed or duplicate keys are encountered
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mapFactory} is {@code null}
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the key mapping function throws an exception
     * @throws E2 if the value mapping function throws an exception
     * @see Collectors#toMap(Function, Function, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.LongFunction<? extends K, E> keyMapper,
            Throwables.LongFunction<? extends V, E2> valueMapper, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value.
     * For duplicate keys, {@code mergeFunction} combines the values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L, 11L, 12L)
     *     .toMap(n -> n / 10, n -> n, Long::sum);
     *     // Result: {0=6, 1=23} (keys: 0 for 1,2,3 summed to 6; 1 for 11,12 summed to 23)
     *
     * LongStream.of(5L, 15L, 25L, 35L)
     *     .toMap(n -> n % 10, n -> n, Long::max);
     *     // Result: {5=35} (all map to key 5, max value is 35)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <E> the type of exception thrown by the key mapping function
     * @param <E2> the type of exception thrown by the value mapping function
     * @param keyMapper a non-interfering, stateless function to apply to each element to get the keys
     * @param valueMapper a non-interfering, stateless function to apply to each element to get the values
     * @param mergeFunction a merge function, used to resolve collisions between values associated with the same key
     * @return a map of the resulting keys and values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction} is {@code null}
     * @throws E if the key mapping function throws an exception
     * @throws E2 if the value mapping function throws an exception
     * @see Collectors#toMap(Function, Function, BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(Throwables.LongFunction<? extends K, E> keyMapper,
            Throwables.LongFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction)
            throws IllegalStateException, IllegalArgumentException, E, E2;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value. The {@code mapFactory} creates the result map.
     * For duplicate keys, {@code mergeFunction} combines the values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(10L, 20L, 30L, 15L, 25L)
     *     .toMap(n -> n / 10, n -> n, Long::min, Suppliers.ofTreeMap());
     *     // Result: TreeMap {1=10, 2=20, 3=30} (sorted keys, min values for duplicates)
     *
     * LongStream.of(100L, 200L, 150L)
     *     .toMap(n -> n / 100, n -> String.valueOf(n), (a, b) -> a + "," + b, Suppliers.ofLinkedHashMap());
     *     // Result: LinkedHashMap {1="100,150", 2="200"} (concatenated values in insertion order)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <M> the type of the resulting {@code Map}
     * @param <E> the type of exception thrown by the key mapping function
     * @param <E2> the type of exception thrown by the value mapping function
     * @param keyMapper a non-interfering, stateless function to apply to each element to get the keys
     * @param valueMapper a non-interfering, stateless function to apply to each element to get the values
     * @param mergeFunction a merge function, used to resolve collisions between values associated with the same key
     * @param mapFactory a supplier providing a new empty {@code Map} into which the results will be inserted
     * @return a map of the resulting keys and values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction}, {@code mapFactory} is {@code null}
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the key mapping function throws an exception
     * @throws E2 if the value mapping function throws an exception
     * @see Collectors#toMap(Function, Function, BinaryOperator, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.LongFunction<? extends K, E> keyMapper,
            Throwables.LongFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Groups the elements by the keys returned by {@code keyMapper}.
     * The {@code downstream} collector reduces each group to a single result.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L, 11L, 12L, 13L)
     *     .groupTo(n -> n / 10, Collectors.counting());
     *     // Result: {0=3, 1=3} (count of elements in each group)
     *
     * LongStream.of(5L, 10L, 15L, 20L, 25L)
     *     .groupTo(n -> n / 10, Collectors.summingLong(Long::longValue));
     *     // Result: {0=5, 1=25, 2=45} (sum of elements in each group)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported};
     * maintains a downstream accumulation result for each key; additional buffering depends on the collector.
     *
     * @param <K> the type of the keys
     * @param <D> the result type of the downstream reduction
     * @param <E> the type of exception thrown by the classification function
     * @param keyMapper a classifier function mapping input elements to keys; {@code null} keys are permitted
     * @param downstream a {@code Collector} implementing the downstream reduction
     * @return a map from each key to the result of the downstream reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper} or {@code downstream} is {@code null}
     * @throws E if the classification function throws an exception
     * @see Collectors#groupingBy(Function, Collector)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, D, E extends Exception> Map<K, D> groupTo(Throwables.LongFunction<? extends K, E> keyMapper,
            final Collector<? super Long, ?, D> downstream) throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Groups the elements by the keys returned by {@code keyMapper}.
     * The {@code downstream} collector reduces each group to a single result. The {@code mapFactory} creates the result map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(8L, 3L, 5L, 18L, 13L, 15L)
     *     .groupTo(n -> n / 10, Collectors.toList(), Suppliers.ofTreeMap());
     *     // Result: TreeMap {0=[8, 3, 5], 1=[18, 13, 15]} (sorted keys, values in encounter order)
     *
     * LongStream.of(100L, 200L, 150L, 250L)
     *     .groupTo(n -> n / 100, Collectors.averagingLong(Long::longValue), Suppliers.ofLinkedHashMap());
     *     // Result: LinkedHashMap {1=125.0, 2=225.0} (insertion order preserved)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported};
     * maintains a downstream accumulation result for each key; additional buffering depends on the collector.
     *
     * <p>During reduction, the supplied map can temporarily hold intermediate values whose type differs
     * from the final result type. If the downstream collector changes the type, use a map that permits
     * those values. A runtime type check on values can otherwise cause a {@link ClassCastException}.</p>
     *
     * @param <K> the type of the keys
     * @param <D> the result type of the downstream reduction
     * @param <M> the type of the resulting {@code Map}
     * @param <E> the type of exception thrown by the classification function
     * @param keyMapper a classifier function mapping input elements to keys; a {@code null} key is allowed
     *        when the map created by {@code mapFactory} permits it
     * @param downstream a {@code Collector} implementing the downstream reduction
     * @param mapFactory a supplier of a fresh map, either empty or containing only keys mapped to {@code null}.
     *        Each unseen key retains its {@code null} placeholder, which is passed to any non-identity finisher.
     * @return a map from each key to the result of the downstream reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream}, or {@code mapFactory} is {@code null},
     *         or if {@code mapFactory} returns a map with a non-null value
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the classification function throws an exception
     * @see Collectors#groupingBy(Function, Collector, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, D, M extends Map<K, D>, E extends Exception> M groupTo(Throwables.LongFunction<? extends K, E> keyMapper,
            final Collector<? super Long, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E;

    /**
     * Combines the elements of this stream using {@code accumulator}.
     * The reduction starts with {@code identity}, which is also the result for an empty stream.
     *
     * <p>The {@code identity} value must be an identity for the {@code accumulator} function, meaning that for all
     * {@code x}, {@code accumulator.applyAsLong(identity, x) == x} (and {@code accumulator.applyAsLong(x, identity) == x}
     * for parallel streams), because parallel execution seeds each active worker with {@code identity} (and returns
     * {@code identity} when the stream is empty). The {@code accumulator} function must be associative (and commutative
     * on parallel streams).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long sum = LongStream.of(1L, 2L, 3L, 4L)
     *     .reduce(0L, Long::sum);
     *     // Result: 10
     *
     * long product = LongStream.of(2L, 3L, 4L)
     *     .reduce(1L, (a, b) -> a * b);
     *     // Result: 24
     *
     * long max = LongStream.of(5L, 2L, 8L, 1L)
     *     .reduce(Long.MIN_VALUE, Long::max);
     *     // Result: 8
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param identity the identity value for the accumulating function (and the value returned when the stream is empty)
     * @param accumulator an associative (and, for parallel streams, commutative), non-interfering, stateless function for combining two values
     * @return the reduced value, or {@code identity} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(Object, BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract long reduce(long identity, LongBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines the elements of this stream using {@code accumulator}.
     * The first element supplies the initial value. An empty stream produces an empty optional.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalLong result = LongStream.of(10L, 20L, 30L)
     *     .reduce(Long::sum);
     *     // Result: OptionalLong[60]
     *
     * OptionalLong empty = LongStream.empty()
     *     .reduce(Long::sum);
     *     // Result: OptionalLong.empty()
     *
     * OptionalLong min = LongStream.of(5L, 2L, 8L, 1L)
     *     .reduce(Long::min);
     *     // Result: OptionalLong[1]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return the reduced value, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract OptionalLong reduce(LongBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collects the elements into a mutable result container.
     * The {@code supplier} creates a fresh container and {@code accumulator} adds each element.
     * In parallel, workers can create separate containers. The {@code combiner} merges the
     * second container into the first. It must be associative and compatible with the accumulator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect longs into a custom container
     * LongStream.of(1L, 2L, 3L, 4L, 5L)
     *     .collect(
     *         () -> new long[1],                  // creates accumulator (Supplier)
     *         (arr, value) -> arr[0] += value,    // adds value to accumulator (ObjLongConsumer)
     *         (arr1, arr2) -> arr1[0] += arr2[0]  // adds one accumulator into the other (BiConsumer)
     *     );                                      // returns long[]{15}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported};
     * memory use is determined by the supplied result container and accumulator.
     *
     * @param <R> the type of the mutable result container
     * @param supplier a function that creates a fresh, non-null result container on each call
     * @param accumulator a stateless, non-interfering function that adds an element to a container
     * @param combiner an associative function that merges the second result container into the first
     * @return the populated result container
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, {@code combiner} is {@code null}
     * @throws NullPointerException if {@code supplier} returns {@code null} (checked for every container it creates,
     *         also on an empty stream; the stream is closed)
     * @see Stream#collect(Supplier, BiConsumer, BiConsumer)
     * @see BiConsumers#ofAddAll()
     * @see BiConsumers#ofPutAll()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <R> R collect(Supplier<R> supplier, ObjLongConsumer<? super R> accumulator, BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Collects the elements into a mutable result container.
     * The {@code supplier} creates a fresh container and {@code accumulator} adds each element.
     *
     * <p>Only call this method when the returned type {@code R} is one of these types: {@code Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}.
     * Otherwise, please call {@link #collect(Supplier, ObjLongConsumer, BiConsumer)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect into a LongList (combiner auto-detected)
     * LongStream.of(1L, 2L, 3L, 4L, 5L)
     *     .collect(LongList::new, LongList::add);   // returns LongList [1, 2, 3, 4, 5]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported};
     * memory use is determined by the supplied result container and accumulator.
     *
     * @param <R> The type of the result. It must be {@code Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}.
     * @param supplier a function that creates a fresh, non-null result container on each call
     * @param accumulator a stateless, non-interfering function that adds an element to a container
     * @return the populated result container
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator} is {@code null}
     * @throws NullPointerException if {@code supplier} returns {@code null} (checked for every container it creates,
     *         also on an empty stream; the stream is closed)
     * @throws IllegalArgumentException if this stream is parallel and the container type cannot be combined by default
     *         (the result type {@code R} is not one of
     *         {@code Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}; message
     *         "... cannot be combined by default ..."), and two per-thread containers actually have to be combined.
     *         The check is made by the default combiner, so it fails only <i>after</i> the workers have accumulated their
     *         elements, and whether containers have to be combined depends on the source and the number of workers:
     *         a very small parallel stream can succeed while a larger one fails.
     *         Sequential streams never combine and perform no such check. For any other result type, call
     *         {@link #collect(Supplier, ObjLongConsumer, BiConsumer)} with an explicit combiner.
     * @see #collect(Supplier, ObjLongConsumer, BiConsumer)
     * @see Stream#collect(Supplier, BiConsumer)
     * @see Stream#collect(Supplier, BiConsumer, BiConsumer)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <R> R collect(Supplier<R> supplier, ObjLongConsumer<? super R> accumulator)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Applies {@code action} to each element. This is a convenience method for
     * {@link #forEach(Throwables.LongConsumer)}.
     *
     * <p>Parallel workers can invoke the action concurrently and in any order.
     * The action must coordinate access to any shared mutable state.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L, 4L, 5L)
     *     .foreach(System.out::println);
     * // prints: 1, 2, 3, 4, 5 (each on a new line)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param action the action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @see #forEach(Throwables.LongConsumer)
     */
    @ParallelSupported
    @TerminalOp
    public void foreach(final LongConsumer action) throws IllegalStateException, IllegalArgumentException { // NOSONAR
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        forEach(action::accept);
    }

    /**
     * Applies {@code action} to each element.
     *
     * <p>Parallel workers can invoke the action concurrently and in any order.
     * The action must coordinate access to any shared mutable state.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L, 4L, 5L)
     *     .forEach(System.out::println);
     * // prints: 1, 2, 3, 4, 5 (each on a new line)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws E if the action throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> void forEach(final Throwables.LongConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Applies {@code action} to the index and value of each element.
     * On a sequential stream, the zero-based index is the position in the current pipeline.
     * On a parallel stream, workers share an invocation counter. Use {@link #indexed()}
     * before processing if each element must retain its pipeline position.
     * An index above {@link Integer#MAX_VALUE} causes an {@link ArithmeticException}.
     *
     * <p>Parallel workers can invoke the action concurrently and in any order.
     * The action must coordinate access to any shared mutable state.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(100L, 200L, 300L)
     *     .forEachIndexed((index, value) ->
     *         System.out.println("Element at index " + index + ": " + value));
     * // prints:
     * // Element at index 0: 100
     * // Element at index 1: 200
     * // Element at index 2: 300
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on the index and value of each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws ArithmeticException if the index exceeds {@code Integer.MAX_VALUE}
     * @throws E if the action throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> void forEachIndexed(Throwables.IntLongConsumer<E> action)
            throws IllegalStateException, IllegalArgumentException, ArithmeticException, E;

    /**
     * Returns whether at least one element matches {@code predicate}.
     * An empty stream returns {@code false} without invoking the predicate.
     *
     * <p>This terminal operation short-circuits on the first matching element.
     * Parallel workers may already be testing other elements when the result is known.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Check if any element is greater than 100
     * boolean hasLarge = LongStream.of(10L, 50L, 150L)
     *     .anyMatch(n -> n > 100);   // returns true
     *
     * // Check if any element is negative
     * boolean hasNegative = LongStream.of(1L, 2L, 3L)
     *     .anyMatch(n -> n < 0);   // returns false
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return {@code true} if at least one element matches, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean anyMatch(final Throwables.LongPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns whether every element matches {@code predicate}.
     * An empty stream returns {@code true} without invoking the predicate.
     *
     * <p>This terminal operation short-circuits on the first nonmatching element.
     * Parallel workers may already be testing other elements when the result is known.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Check if all elements are positive
     * boolean allPositive = LongStream.of(1L, 2L, 3L, 4L)
     *     .allMatch(n -> n > 0);   // returns true
     *
     * // Check if all elements are greater than 10
     * boolean allLarge = LongStream.of(5L, 15L, 20L)
     *     .allMatch(n -> n > 10);   // returns false
     *
     * // Empty stream returns true
     * boolean empty = LongStream.empty()
     *     .allMatch(n -> n < 0);   // returns true
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return {@code true} if every element matches, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean allMatch(final Throwables.LongPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns whether no element matches {@code predicate}.
     * An empty stream returns {@code true} without invoking the predicate.
     *
     * <p>This terminal operation short-circuits on the first matching element.
     * Parallel workers may already be testing other elements when the result is known.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Check if no elements are negative
     * boolean noNegatives = LongStream.of(1L, 2L, 3L, 4L)
     *     .noneMatch(n -> n < 0);   // returns true
     *
     * // Check if no elements are greater than 100
     * boolean noLarge = LongStream.of(10L, 50L, 150L)
     *     .noneMatch(n -> n > 100);   // returns false
     *
     * // Empty stream returns true
     * boolean empty = LongStream.empty()
     *     .noneMatch(n -> n > 0);   // returns true
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return {@code true} if no element matches, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean noneMatch(final Throwables.LongPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns the first element, or an empty optional if the stream is empty.
     *
     * <p>This is an alias for {@link #first()}, even on a parallel stream. It reads the first
     * element of the current pipeline. For a parallel search that can return any match,
     * use {@code findAny(predicate)}.
     * Parallel stages upstream may already have reordered the elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalLong first = LongStream.of(1, 2, 3, 4, 5).findFirst();  // returns OptionalLong.of(1)
     * OptionalLong none = LongStream.empty().findFirst();             // returns OptionalLong.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return the first element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #first()
     * @see #findAny()
     * @see #findFirst(Throwables.LongPredicate)
     * @see #findAny(Throwables.LongPredicate)
     * @see #last()
     */
    @SequentialOnly
    @TerminalOp
    public OptionalLong findFirst() throws IllegalStateException {
        assertNotClosed();

        return first();
    }

    /**
     * Returns the first element, or an empty optional if the stream is empty.
     *
     * <p>This is an alias for {@link #first()}, even on a parallel stream. It reads the first
     * element of the current pipeline. For a parallel search that can return any match,
     * use {@code findAny(predicate)}.
     * Parallel stages upstream may already have reordered the elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalLong any = LongStream.of(1, 2, 3, 4, 5).findAny();  // returns OptionalLong.of(1)
     * OptionalLong none = LongStream.empty().findAny();           // returns OptionalLong.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return the first element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #first()
     * @see #findFirst()
     * @see #findFirst(Throwables.LongPredicate)
     * @see #findAny(Throwables.LongPredicate)
     * @see #last()
     */
    @SequentialOnly
    @TerminalOp
    public OptionalLong findAny() throws IllegalStateException {
        assertNotClosed();

        return first();
    }

    /**
     * Returns the first matching element, or an empty optional if no element matches.
     *
     * <p>The first match is the one with the lowest index in the current pipeline.
     * Parallel workers may test later elements before the result is known. Use
     * {@code findAny(predicate)} when any match will do.
     * Parallel stages upstream may already have reordered the elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalLong firstEven = LongStream.of(1, 3, 4, 6, 8).findFirst(x -> x % 2 == 0);  // returns OptionalLong.of(4)
     * OptionalLong none = LongStream.of(1, 3, 5).findFirst(x -> x % 2 == 0);             // returns OptionalLong.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return the first matching element, or an empty optional if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #findAny(Throwables.LongPredicate)
     * @see #findLast(Throwables.LongPredicate)
     * @see #findFirst()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalLong findFirst(final Throwables.LongPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns a matching element, or an empty optional if no element matches.
     *
     * <p>A sequential search returns the first match. A parallel search can return any
     * match, so repeated searches over the same source may give different results.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalLong anyEven = LongStream.of(1, 3, 4, 6, 8)
     *     .findAny(x -> x % 2 == 0);                                        // returns a matching element, e.g. OptionalLong.of(4)
     * OptionalLong none = LongStream.of(1, 3, 5).findAny(x -> x % 2 == 0);  // returns OptionalLong.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return a matching element, or an empty optional if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #findFirst(Throwables.LongPredicate)
     * @see #findLast(Throwables.LongPredicate)
     * @see #findAny()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalLong findAny(final Throwables.LongPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns the last matching element, or an empty optional if no element matches.
     *
     * <p>The last match is the one with the highest index in the current pipeline.
     * Iterator-backed streams generally traverse the remaining elements. An array-backed
     * stream can search backwards and stop at the first match it encounters.
     * Parallel stages upstream may already have reordered the elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalLong lastEven = LongStream.of(1, 3, 4, 6, 8).findLast(x -> x % 2 == 0);  // returns OptionalLong.of(8)
     * OptionalLong none = LongStream.of(1, 3, 5).findLast(x -> x % 2 == 0);            // returns OptionalLong.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return the last matching element, or an empty optional if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #findFirst(Throwables.LongPredicate)
     * @see #findAny(Throwables.LongPredicate)
     * @see #last()
     */
    @Beta
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalLong findLast(final Throwables.LongPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns the minimum element, or an empty optional if the stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(5L, 2L, 8L, 1L, 9L).min();                         // returns OptionalLong[1L]
     *
     * LongStream.empty().min();                                        // returns OptionalLong.empty()
     *
     * // Safe retrieval with default value
     * long minValue = LongStream.of(10L, 20L, 30L).min().orElse(0L);   // returns 10L
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the minimum element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalLong min() throws IllegalStateException;

    /**
     * Returns the maximum element, or an empty optional if the stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(5L, 2L, 8L, 1L, 9L).max();                         // returns OptionalLong[9L]
     *
     * LongStream.empty().max();                                        // returns OptionalLong.empty()
     *
     * // Safe retrieval with default value
     * long maxValue = LongStream.of(10L, 20L, 30L).max().orElse(0L);   // returns 30L
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the maximum element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalLong max() throws IllegalStateException;

    /**
     * Returns the {@code k}th largest element, or an empty optional if the stream contains
     * fewer than {@code k} elements. The largest element has rank one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the 2nd largest element
     * LongStream.of(10L, 30L, 20L, 50L, 40L).kthLargest(2);   // returns OptionalLong[40L]
     *
     * // Find the largest element (same as max)
     * LongStream.of(5L, 2L, 8L, 1L).kthLargest(1);   // returns OptionalLong[8L]
     *
     * // When k exceeds stream size
     * LongStream.of(1L, 2L, 3L).kthLargest(5);   // returns OptionalLong.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; buffers up to {@code k} elements,
     * except that an unsorted array-backed stream may select the result in a copy of all its elements.
     *
     * @param k the one-based rank in descending order
     * @return the {@code k}th largest element, or an empty optional if there are fewer than {@code k} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is not positive.
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalLong kthLargest(int k) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the sum of the elements as a {@code long}, or {@code 0} if the stream is empty.
     *
     * <p>This operation is equivalent to {@code reduce(0L, Long::sum)}. An empty stream returns zero.</p>
     *
     * <p><b>Note on overflow:</b> the sum is accumulated in a {@code long} and, as in
     * {@code java.util.stream.LongStream.sum()}, silently wraps around when the true total is outside the {@code long}
     * range: no {@link ArithmeticException} is thrown, unlike {@link IntStream#sum()}. Because {@code long} addition is
     * modular, intermediate wrap-arounds cancel out, so a true total that fits in a {@code long} is returned exactly
     * ({@code LongStream.of(Long.MAX_VALUE, 1L, -1L).sum()} is {@code Long.MAX_VALUE}). When the total may exceed the
     * {@code long} range, add {@link BigInteger}s as shown below; {@link #average()} computes its mean from the exact total.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long total = LongStream.of(1L, 2L, 3L, 4L, 5L).sum();   // returns 15L
     *
     * long wrapped = LongStream.of(Long.MAX_VALUE, 1L).sum();   // returns Long.MIN_VALUE (wrapped)
     *
     * // Handling potential overflow with BigInteger
     * BigInteger safeSum = LongStream.of(Long.MAX_VALUE, 1L)
     *     .mapToObj(BigInteger::valueOf)
     *     .reduce(BigInteger.ZERO, BigInteger::add);   // returns 9223372036854775808
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the sum of the elements, or zero if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #average()
     * @see #reduce(long, LongBinaryOperator)
     */
    @SequentialOnly
    @TerminalOp
    public abstract long sum() throws IllegalStateException;

    /**
     * Returns the arithmetic mean of the elements, or an empty optional if the stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L, 4L, 5L).average();                    // returns OptionalDouble[3.0]
     *
     * LongStream.of(10L, 20L, 30L).average();                         // returns OptionalDouble[20.0]
     *
     * LongStream.empty().average();                                   // returns OptionalDouble.empty()
     *
     * // Safe retrieval with default value
     * double avg = LongStream.of(100L, 200L).average().orElse(0.0);   // returns 150.0
     * }</pre>
     *
     * <p>The sum is exact even when a running total exceeds the {@code long} range.
     * The quotient is rounded once to the nearest {@code double}, with ties to even.
     * The result is independent of the source type and encounter order. For example,
     * {@code LongStream.of(Long.MAX_VALUE, Long.MAX_VALUE).average()} holds {@code 9.223372036854776E18}.</p>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the arithmetic mean of the elements, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalDouble average() throws IllegalStateException;

    /**
     * Returns the count, sum, minimum, maximum, and average of the elements in this stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongSummaryStatistics stats = LongStream.of(1L, 2L, 3L, 4L, 5L).summaryStatistics();
     * System.out.println("Count: " + stats.getCount());      // prints Count: 5
     * System.out.println("Sum: " + stats.getSum());          // prints Sum: 15
     * System.out.println("Min: " + stats.getMin());          // prints Min: 1
     * System.out.println("Max: " + stats.getMax());          // prints Max: 5
     * System.out.println("Average: " + stats.getAverage());  // prints Average: 3.0
     * }</pre>
     *
     * <p><b>Note on overflow:</b> {@link LongSummaryStatistics} keeps its sum in a {@code long}, so
     * {@code getSum()} and {@code getAverage()} silently wrap when the true sum is outside the {@code long} range, like
     * {@link #sum()}. For example, {@code LongStream.of(Long.MAX_VALUE, Long.MAX_VALUE).summaryStatistics()} reports
     * {@code sum=-2, average=-1.0}. {@link #average()} computes the mean from the exact sum and returns
     * {@code 9.223372036854776E18} for the same data.
     *
     * <p>For a direct range or {@link #repeat(long, long)} source, this operation computes the statistics
     * from the remaining values in constant time. After a reversal, rotation or sort,
     * each remaining arithmetic run contributes its endpoints and length. The count must fit in a signed {@code long}, even when the sum wraps.</p>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the summary statistics for the elements
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if there are more than {@link Long#MAX_VALUE} elements
     */
    @SequentialOnly
    @TerminalOp
    public abstract LongSummaryStatistics summaryStatistics() throws IllegalStateException;

    /**
     * Returns the summary statistics and an optional map of percentiles for this stream.
     * For an empty stream, the statistics have a count of zero and the optional is empty.
     *
     * <p>Direct ranges and repetitions, including their sequential reversed, rotated and sorted views,
     * compute statistics and percentile ranks without buffering every value.
     * Other sources are collected into an array and sorted when necessary, in parallel for parallel streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Pair<LongSummaryStatistics, Optional<Map<Percentage, Long>>> result =
     *     LongStream.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L)
     *         .summaryStatisticsAndPercentiles();
     *
     * LongSummaryStatistics stats = result.left();
     * stats.getCount();    // 10
     * stats.getSum();      // 55
     * stats.getAverage();  // 5.5
     *
     * Map<Percentage, Long> percentiles = result.right().get();
     * percentiles.get(Percentage._50);  // returns the median value
     * percentiles.get(Percentage._95);  // 95th percentile
     * }</pre>
     *
     * <p><b>Note on overflow:</b> as with {@link #summaryStatistics()}, the statistics' {@code getSum()} and
     * {@code getAverage()} silently wrap when the true sum is outside the {@code long} range; use {@link #average()}
     * for a mean computed from the exact total.
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; may buffer all elements in memory.
     *
     * @return a pair of summary statistics and an optional map from each {@link Percentage} to its value
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the count exceeds {@link Long#MAX_VALUE}
     */
    @ParallelSupported
    @TerminalOp
    public abstract Pair<LongSummaryStatistics, Optional<Map<Percentage, Long>>> summaryStatisticsAndPercentiles() throws IllegalStateException;

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two sorted streams maintaining sort order
     * LongStream stream1 = LongStream.of(1L, 3L, 5L, 7L);
     * LongStream stream2 = LongStream.of(2L, 4L, 6L, 8L);
     * stream1.mergeWith(stream2, (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L]
     *
     * // Merge with custom selection logic
     * LongStream.of(10L, 20L, 30L)
     *     .mergeWith(LongStream.of(15L, 25L, 35L),
     *         (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [10L, 15L, 20L, 25L, 30L, 35L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; merge step is sequential, while preserving parallel mode if this stream is parallel; does not buffer elements in memory.
     *
     * @param b the stream to merge with ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return the new merged stream
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract LongStream mergeWith(final LongStream b, final LongBiFunction<MergeResult> nextSelector)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L)
     *           .zipWith(LongStream.of(10L, 20L, 30L, 40L),
     *                    (a, b) -> a + b)
     *           .toArray();   // returns [11L, 22L, 33L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the LongStream to be combined with the current LongStream. Must be {@code non-null}. Will be closed along with this LongStream.
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     * @see #zipWith(LongStream, long, long, LongBinaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream zipWith(LongStream b, LongBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p>The resulting stream will have the length of the shortest of the three streams.
     * If any stream is longer, its remaining elements are ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L)
     *           .zipWith(LongStream.of(10L, 20L), LongStream.of(110L, 120L),
     *                    (a, b, c) -> a + b + c)
     *           .toArray();   // returns [121L, 142L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the second LongStream to be combined with the current LongStream. Will be closed along with this LongStream.
     * @param c the third LongStream to be combined with the current LongStream. Will be closed along with this LongStream.
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     * @see #zipWith(LongStream, LongStream, long, long, long, LongTernaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream zipWith(LongStream b, LongStream c, LongTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L)
     *           .zipWith(LongStream.of(10L), 0L, 0L, (a, b) -> a + b)
     *           .toArray();   // returns [11L, 2L, 3L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the LongStream to be combined with the current LongStream. Will be closed along with this LongStream.
     * @param valueForNoneA the default value after this stream is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream zipWith(LongStream b, long valueForNoneA, long valueForNoneB, LongBinaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p>The resulting stream will have the length of the longest of the three streams.
     * Default values are used when any stream runs out of elements before the others.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L)
     *           .zipWith(LongStream.of(10L), LongStream.of(100L),
     *                    0L, 0L, 0L,
     *                    (a, b, c) -> a + b + c)
     *           .toArray();   // returns [111L, 2L, 3L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the second LongStream to be combined with the current LongStream. Will be closed along with this LongStream.
     * @param c the third LongStream to be combined with the current LongStream. Will be closed along with this LongStream.
     * @param valueForNoneA the default value after this stream is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream zipWith(LongStream b, LongStream c, long valueForNoneA, long valueForNoneB, long valueForNoneC, LongTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream in which each {@code long} value is converted to {@code float}.
     * Values that cannot be represented exactly are rounded.
     *
     * <p><b>Precision Warning:</b> This conversion may lose precision because float uses only 24 bits
     * for the significand (mantissa), while long uses 64 bits. Long values outside the range
     * [-2^24, 2^24] may not be represented exactly as floats. For greater precision,
     * consider {@link #asDoubleStream()}, which represents every long value from -2^53 through 2^53
     * exactly; values outside that range may still be rounded.
     *
     * <p><b>Range Considerations:</b>
     * <ul>
     *   <li>Long values within [-16777216, 16777216] ([-2^24, 2^24]) can be represented exactly</li>
     *   <li>Values outside that range may be rounded; some larger values, such as powers of two, remain exact</li>
     *   <li>Every finite {@code long} value is within the finite range of {@code float}, so this conversion cannot produce infinity</li>
     *   <li>The conversion is always safe (no overflow exceptions), but may lose precision</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Basic conversion - small values retain precision
     * LongStream.of(1L, 2L, 3L, 4L)
     *     .asFloatStream()
     *     .toArray();   // returns [1.0f, 2.0f, 3.0f, 4.0f]
     *
     * // Convert for percentage calculations
     * LongStream.of(25L, 50L, 75L, 100L)
     *     .asFloatStream()
     *     .map(f -> f / 100.0f)
     *     .toArray();   // returns [0.25f, 0.5f, 0.75f, 1.0f]
     *
     * // Precision loss with large values
     * long largeValue = 16777217L;  // 2^24 + 1
     * float converted = LongStream.of(largeValue)
     *     .asFloatStream()
     *     .findFirst()
     *     .orElse(0f);   // returns 16777216.0f because 2^24 + 1 is rounded
     *
     * // Combining with float arithmetic
     * LongStream.of(10L, 20L, 30L)
     *     .asFloatStream()
     *     .map(f -> f * 1.5f)
     *     .toArray();   // returns [15.0f, 30.0f, 45.0f]
     * }</pre>
     *
     * <p><b>Comparison with alternatives:</b>
     * <pre>{@code
     * // Using asFloatStream (direct conversion)
     * FloatStream floats1 = LongStream.of(1L, 2L, 3L).asFloatStream();
     *
     * // Using mapToFloat (explicit mapping)
     * FloatStream floats2 = LongStream.of(1L, 2L, 3L).mapToFloat(l -> (float) l);
     *
     * // Using asDoubleStream for better precision
     * DoubleStream doubles = LongStream.of(1L, 2L, 3L).asDoubleStream();
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a stream of the converted {@code float} values
     * @throws IllegalStateException if the stream is already closed
     * @see #asDoubleStream()
     * @see #mapToFloat(LongToFloatFunction)
     * @see #mapToDouble(LongToDoubleFunction)
     * @deprecated {@code long}-to-{@code float} is lossy — {@code float} has only a 24-bit significand, so {@code long}
     *             values larger than 2<sup>24</sup> in magnitude may lose precision. Prefer {@link #asDoubleStream()} for
     *             greater precision, or {@link #mapToFloat(LongToFloatFunction)} for an explicit conversion.
     */
    @SequentialOnly
    @IntermediateOp
    @Deprecated
    public abstract FloatStream asFloatStream() throws IllegalStateException;

    /**
     * Returns a stream in which each {@code long} value is converted to {@code double}.
     * Values that cannot be represented exactly are rounded.
     *
     * <p>This method performs a widening primitive conversion from long to double,
     * which is always safe and does not lose magnitude information, though it may
     * lose precision for very large long values (beyond 2^53).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert longs to doubles for mathematical operations
     * LongStream.of(1L, 2L, 3L, 4L)
     *     .asDoubleStream()
     *     .map(d -> d / 2.0)
     *     .toArray();   // returns [0.5, 1.0, 1.5, 2.0]
     *
     * // Calculate average as double
     * double avg = LongStream.of(10L, 20L, 30L)
     *     .asDoubleStream()
     *     .average()
     *     .orElse(0.0);   // returns 20.0
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a stream of the converted {@code double} values
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream asDoubleStream() throws IllegalStateException;

    /**
     * Returns a stream in which each {@code long} value is boxed as a {@link Long}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L, 4L, 5L)
     *     .boxed()
     *     .collect(Collectors.toList());   // returns List<Long> [1L, 2L, 3L, 4L, 5L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a stream of the boxed values
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<Long> boxed() throws IllegalStateException;

    /**
     * Returns a {@link java.util.stream.LongStream} over the elements of this stream.
     * The JDK stream has the same execution mode and uses the current pipeline order,
     * which upstream parallel stages may already have changed.
     *
     * <p>JDK terminal operations leave the stream open. Use try-with-resources to
     * close the returned JDK stream. Closing it also closes this stream and runs
     * its close handlers exactly once.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L, 4L, 5L)
     *     .toJdkStream()
     *     .filter(x -> x > 2)
     *     .sum();   // returns 12L (3 + 4 + 5)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * The conversion preserves the execution mode and does not materialize the input.
     *
     * @return a JDK stream over the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @ParallelSupported
    @IntermediateOp
    public abstract java.util.stream.LongStream toJdkStream() throws IllegalStateException;

    /**
     * Applies {@code transfer} to a JDK stream view of this stream and wraps the resulting
     * JDK stream as a {@link LongStream}. The transformation runs immediately.
     *
     * <p>This method converts the stream to a {@code java.util.stream.LongStream}, applies the transformation,
     * and converts back to an abacus-common {@code LongStream}.
     *
     * <p>The function receives a JDK stream with this stream's current execution mode. The result adopts
     * the execution mode of the JDK stream returned by the function; when both this stream and that JDK stream are
     * parallel, the result also keeps this stream's parallel settings (maximum thread count, split strategy and
     * executor). Closing the result also closes this stream.
     * If the transfer function throws, this stream is closed before the exception propagates.
     * If it returns {@code null}, this stream is closed and {@code NullPointerException} is thrown.
     *
     * <p>The JDK input view is closed with the result or on failure to construct it. This runs
     * handlers registered on that view even if the function returns an unrelated pipeline.</p>
     *
     * <p>The JDK pipeline returned by {@code transfer} is never traversed in parallel, not even when it is parallel: the
     * result is built with {@link #from(java.util.stream.LongStream)}, which switches a parallel JDK pipeline to sequential,
     * so its stages (for example a {@code map} added by {@code transfer}) run one element at a time, on whichever thread
     * pulls the next element of the result, never in the JDK common pool. Only the operations added to the result
     * afterwards run in parallel.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L, 4L)
     *     .transformViaJdkStream(s -> s.map(x -> x * 2).sorted())
     *     .toArray();   // returns [2L, 4L, 6L, 8L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation. The transfer function is invoked immediately;
     * buffering and traversal behavior depend on the returned JDK pipeline.
     *
     * @param transfer a function that transforms the JDK stream view and returns a non-null JDK stream
     * @return a stream over the transformed elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code transfer} is {@code null}
     * @throws NullPointerException if {@code transfer} returns {@code null}; this stream is closed
     * @see #transformViaJdkStream(Function, boolean)
     * @see #toJdkStream()
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public LongStream transformViaJdkStream(final Function<? super java.util.stream.LongStream, ? extends java.util.stream.LongStream> transfer)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        return transformViaJdkStream(transfer, false);
    }

    /**
     * Applies {@code transfer} to a JDK stream view of this stream and wraps the resulting
     * JDK stream as a {@link LongStream}. If {@code deferred} is {@code true}, the transformation runs
     * when traversal needs the input. Closing the result before then closes this stream
     * without calling {@code transfer}. Otherwise the transformation runs immediately.
     *
     * <p>When {@code deferred} is {@code true}, the transformation is not applied until the returned stream is first traversed,
     * allowing for lazy initialization and dynamic stream generation based on runtime conditions.
     *
     * <p>The function receives a JDK stream with this stream's current execution mode. Without deferral,
     * the result adopts the returned JDK pipeline's mode, and when both this stream and that pipeline are parallel
     * it also keeps this stream's parallel settings (maximum thread count, split strategy and executor); with
     * deferral, the outer stream starts sequential.
     * Closing the result also closes this stream. If the transfer function throws, this stream is closed before the
     * exception propagates: at this call when {@code deferred == false}, or at the first traversal of the result when
     * {@code deferred == true}. A {@code null} result of the transfer function fails the same way, with
     * {@code NullPointerException}.
     *
     * <p>In both modes the JDK pipeline returned by {@code transfer} is traversed sequentially, one element at a time, never
     * in the JDK common pool (see {@link #transformViaJdkStream(Function)}).
     *
     * <p>The JDK input view is closed with the result or on failure to construct it. This runs
     * handlers registered on that view even if the function returns an unrelated pipeline.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.of(1L, 2L, 3L, 4L)
     *     .transformViaJdkStream(s -> s.map(x -> x * 2).sorted(), true)
     *     .toArray();   // transforms only when toArray() is called
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation. The transfer function is invoked on first traversal (never by a close before it) when
     * {@code deferred} is {@code true}, and immediately otherwise; buffering and traversal behavior depend on the returned JDK pipeline.
     *
     * @param transfer a function that transforms the JDK stream view and returns a non-null JDK stream
     * @param deferred whether to defer the transformation until traversal needs the input
     * @return a stream over the transformed elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code transfer} is {@code null}
     * @throws NullPointerException if {@code transfer} returns {@code null}; this stream is closed
     * @see #transformViaJdkStream(Function)
     * @see #defer(Supplier)
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public LongStream transformViaJdkStream(final Function<? super java.util.stream.LongStream, ? extends java.util.stream.LongStream> transfer,
            final boolean deferred) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(transfer, cs.transfer);

        if (deferred) {
            final DeferredTransfer<LongStream, LongIteratorEx> deferredTransfer = new DeferredTransfer<>(this,
                    () -> transferJdkInput(toJdkStream(), transfer, LongStream::from, "transfer returned null"), LongStream::iteratorEx,
                    LongIteratorEx.empty());
            final LongIteratorEx iter = LongIteratorEx.deferEx(deferredTransfer);

            return new IteratorLongStream(iter, false, mergeCloseHandlers(deferredTransfer, closeHandlersForNewStream(), true));
        } else {
            // The transfer runs eagerly here, so a failure must close this stream (and its source) before propagating,
            // like transform/sps/psp; linkCloseToThisAfter does that and then links close on success.
            return linkCloseToThisAfter(() -> {
                final LongStream result = transferJdkInput(toJdkStream(), transfer, LongStream::from, "transfer returned null");

                // from(jdk) switches to parallel() with the DEFAULT settings when the JDK stream is parallel. Carry this
                // stream's maxThreadNum/splitStrategy/executor/cancel flag over instead, as every other conversion does,
                // so a bounded or custom-executor pipeline is not silently moved to the shared default pool.
                return isParallel() && result.isParallel() ? result.parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads())
                        : result;
            });
        }
    }

    /**
     * Returns an iterator over the elements of this stream.
     * The iterator does not close the stream, even when it reaches the end.
     * Use try-with-resources to close the stream after traversal.
     *
     * <p>Stop using the iterator when the stream closes. An iterator may still return
     * values after closure, but its underlying resources may already have been released.
     * See {@link BaseStream#iterator()} for details.</p>
     *
     * <p>If this stream has close handlers, requesting an iterator logs a warning.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (LongStream stream = LongStream.of(1L, 2L, 3L)) {
     *     LongIterator iter = stream.iterator();
     *
     *     while (iter.hasNext()) {
     *         long value = iter.nextLong();
     *         // process value
     *     }
     * } // closes the stream
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return an iterator over the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @deprecated This method remains supported with no plans for removal. Manual traversal
     *             requires explicit closure. Prefer an auto-closing terminal operation such as
     *             {@link #toArray()} when manual traversal is unnecessary.
     * @see BaseStream#iterator()
     * @see #toArray()
     */
    @Deprecated
    @SequentialOnly
    @Override
    public LongIterator iterator() throws IllegalStateException {
        assertNotClosed();

        warnIfCloseHandlers();

        return iteratorEx();
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    abstract LongIteratorEx iteratorEx() throws IllegalStateException;

    // Internal traversal must not mark a private cycle as retained. Preserve acquisition
    // hooks on custom streams and leave any previously exposed cursor marked.
    final LongIteratorEx iteratorForPipeline() {
        if (getClass() == IteratorLongStream.class || this instanceof ParallelIteratorLongStream) {
            assertNotClosed();
            return ((IteratorLongStream) this).elements;
        }
        return iteratorEx();
    }

    /**
     * Returns an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Basic empty stream
     * LongStream.empty()
     *     .count();   // returns 0
     *
     * // Conditional stream creation
     * boolean includeValues = true;
     * LongStream stream = includeValues ? LongStream.of(1L, 2L, 3L) : LongStream.empty();
     *
     * // Use as fallback in optional operations
     * OptionalLong result = LongStream.empty().findFirst();   // returns OptionalLong.empty()
     *
     * // Empty stream with terminal operations
     * long sum = LongStream.empty().sum();          // returns 0
     * OptionalLong max = LongStream.empty().max();  // returns OptionalLong.empty()
     *
     * // Combining with other streams
     * LongStream combined = LongStream.concat(
     *     LongStream.empty(),
     *     LongStream.of(1L, 2L, 3L)
     * );   // returns a stream with elements [1L, 2L, 3L]
     * }</pre>
     *
     * @return an empty stream
     */
    public static LongStream empty() {
        return new ArrayLongStream(N.EMPTY_LONG_ARRAY, true, null);
    }

    /**
     * Returns a sequential stream that calls {@code supplier} only when traversal needs input.
     * A {@code null} result is treated as an empty stream.
     *
     * <p>The supplier runs at most once. The stream remembers the supplied stream or
     * the failure, so retrying a failed initialization rethrows the same exception.
     * Stages already attached to a parallel input keep their execution mode.</p>
     *
     * <p>Closing the returned stream closes the supplied stream if one was obtained.
     * Closing alone never invokes the supplier. An iterator obtained before closure
     * then reports no more elements.</p>
     *
     * <p>Recursive initialization and cycles of deferred or fallback streams throw
     * {@link IllegalStateException} during traversal. Do not return a pipeline derived
     * from the deferred stream itself. Ordinary mapping stages allow cycle detection,
     * but other adapters can hide a cycle.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Lazy stream creation - supplier called when stream is consumed
     * LongStream stream = LongStream.defer(() -> LongStream.of(1L, 2L, 3L));
     * stream.toArray();   // returns [1L, 2L, 3L]
     *
     * AtomicInteger loads = new AtomicInteger();
     * LongStream deferred = LongStream.defer(() -> {
     *     loads.incrementAndGet();
     *     return LongStream.range(0L, 1000L);
     * });
     * loads.get();        // returns 0
     * deferred.count();   // returns 1000
     * loads.get();        // returns 1
     *
     * // Empty stream from defer
     * LongStream emptyDeferred = LongStream.defer(() -> LongStream.empty());
     * emptyDeferred.count();   // returns 0
     *
     * // Defer with conditional logic
     * boolean useLargeData = false;
     * LongStream conditional = LongStream.defer(() ->
     *     useLargeData ? LongStream.range(0L, 1000L) : LongStream.of(1L, 2L));
     * conditional.toArray();   // returns [1L, 2L]
     * }</pre>
     *
     * @param supplier the supplier of the input stream
     * @return a sequential stream that obtains its input on demand
     * @throws IllegalArgumentException if {@code supplier} is {@code null}
     * @see Stream#defer(Supplier)
     */
    public static LongStream defer(final Supplier<? extends LongStream> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        // deep review 2026-11-30 (round 6, primitive defer): as Stream.defer (round 5, S-11) - the close handler never
        // invokes the supplier. Closing an untraversed deferred stream (close(), or an ordinary limit(0).toArray()) used
        // to call the supplier only to close what it returned, and a failing supplier made close() throw.
        final DeferredSupplier<LongStream> deferred = deferredSupplier(supplier);

        final LongIteratorEx.DeferredIterator iter = LongIteratorEx.deferEx(() -> {
            final LongStream source = deferred.get(); // null also when the deferred stream is already closed

            return source == null ? LongIteratorEx.empty() : source.iteratorEx();
        });

        // deep review 2026-11-30 (round 6, primitive defer): as Stream.defer (round 5, S-12) - the handler also stops the
        // iterator, first, so that it is stopped even if closing the supplied stream fails. An iterator obtained before
        // close() went on delivering the elements of the closed supplied stream (or, first asked after the close, failed
        // with IllegalStateException); it now reports no further elements. Run-once: a derived stage reaches the handler
        // both through its inherited handlers and through the deferred stream's own close().
        final LongStream result = LongStream.of(iter).onClose(deferred.closeHandler(iter));

        deferred.setDeferredStream(result);

        return result;
    }

    /**
     * Wraps a {@link java.util.stream.LongStream} in a stream with the same execution mode.
     * A {@code null} input produces an empty stream. Closing the returned stream also
     * closes the JDK stream.
     *
     * <p>This method immediately switches a parallel JDK input to sequential mode,
     * even if the result is never consumed. The existing JDK stages run on the thread
     * that requests the next element. Stages added to the returned stream can still
     * run in parallel.</p>
     *
     * <p>The adapter owns the input. If wrapping fails, the input is closed and a close failure is suppressed
     * on the original exception. Closing the adapter releases its reference to the JDK pipeline and stops
     * further iteration. A direct count can delegate to the JDK, including after a skip, so the JDK may
     * omit its own {@code peek} callbacks when the size is known.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert JDK stream to abacus stream
     * LongStream stream = LongStream.from(java.util.stream.LongStream.of(1L, 2L, 3L));
     * stream.toArray();   // returns [1L, 2L, 3L]
     *
     * // Convert with pipeline operations
     * long[] result = LongStream.from(
     *         java.util.stream.LongStream.of(10L, 20L, 30L).filter(n -> n > 15L)
     *     ).toArray();   // returns [20L, 30L]
     *
     * // Null input returns empty stream
     * LongStream empty = LongStream.from((java.util.stream.LongStream) null);
     * empty.count();   // returns 0
     *
     * // Convert range from JDK stream
     * long[] range = LongStream.from(java.util.stream.LongStream.rangeClosed(1L, 5L))
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L]
     * }</pre>
     *
     * @param stream the JDK stream to wrap, which may be {@code null}
     * @return a stream over the elements of the JDK stream
     */
    public static LongStream from(final java.util.stream.LongStream stream) {
        if (stream == null) {
            return empty();
        }

        try {
            // Pull the JDK pipeline sequentially. Only stages added to the adapter use our parallel settings.
            final boolean isParallel = stream.isParallel();
            final JdkInput<java.util.stream.LongStream, PrimitiveIterator.OfLong> input = new JdkInput<>(isParallel ? stream.sequential() : stream,
                    java.util.stream.LongStream::skip, java.util.stream.LongStream::iterator);
            final LongIteratorEx iterEx = new LongIteratorEx() {
                @Override
                public boolean hasNext() {
                    return input.hasNext();
                }

                @Override
                public long nextLong() throws NoSuchElementException {
                    return input.requireIterator().nextLong();
                }

                @Override
                public long count() {
                    final var source = input.direct();
                    if (source == null) {
                        return input.hasIterator() ? super.count() : 0;
                    }

                    final long result = source.count();
                    input.finish();
                    return result;
                }

                @Override
                boolean supportsFailureAtomicAdvance() {
                    return !input.hasIterator();
                }

                @Override
                public void advance(final long n) {
                    if (n > 0 && !input.deferSkip(n)) {
                        super.advance(n);
                    }
                }

                @Override
                public long[] toArray() {
                    final var source = input.direct();
                    if (source == null) {
                        return input.hasIterator() ? super.toArray() : N.EMPTY_LONG_ARRAY;
                    }

                    final long[] result = source.toArray();
                    input.finish();
                    return result;
                }

                @Override
                public LongList toList() {
                    final var source = input.direct();
                    if (source == null) {
                        return input.hasIterator() ? super.toList() : new LongList();
                    }

                    final LongList result = LongList.of(source.toArray());
                    input.finish();
                    return result;
                }
            };

            final Collection<LocalRunnable> closeHandlers = mergeCloseHandlers(input, null);

            return isParallel
                    ? new ParallelIteratorLongStream(iterEx, false, checkMaxThreadNum(DEFAULT_MAX_THREAD_NUM, DEFAULT_ASYNC_EXECUTOR), DEFAULT_SPLIT_STRATEGY,
                            DEFAULT_ASYNC_EXECUTOR, false, closeHandlers)
                    : new IteratorLongStream(iterEx, false, closeHandlers);
        } catch (final Throwable e) {
            closeOpenedSource(stream, e);
            throw e;
        }
    }

    /**
     * Returns a stream containing the unboxed value of {@code e}, or an empty stream if {@code e} is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Basic usage with non-null value
     * LongStream.ofNullable(42L)
     *     .toArray();   // returns [42L]
     *
     * // Null value produces empty stream
     * LongStream.ofNullable(null)
     *     .count();   // returns 0
     *
     * Map<String, Long> map = Map.of("key1", 1L, "key3", 3L);
     * Long dbValue = map.get("count");  // value is possibly null
     * long result = LongStream.ofNullable(dbValue)
     *     .findFirst()
     *     .orElse(0L);
     *
     * // Combining multiple nullable values
     * Long val1 = map.get("key1");  // value is possibly null
     * Long val2 = map.get("key2");  // value is possibly null
     * Long val3 = map.get("key3");  // value is possibly null
     *
     * long sum = LongStream.concat(
     *     LongStream.ofNullable(val1),
     *     LongStream.ofNullable(val2),
     *     LongStream.ofNullable(val3)
     * ).sum();   // returns the sum of non-null values
     *
     * // Conditional stream operations
     * Long threshold = map.get("threshold");  // value is possibly null
     * LongStream.ofNullable(threshold)
     *     .forEach(System.out::println);   // prints only a present threshold
     *
     * // Flat-mapping nullable values
     * List<Long> nullableValues = Arrays.asList(1L, null, 3L, null, 5L);
     * long[] nonNullValues = Stream.of(nullableValues)
     *     .flatMapToLong(LongStream::ofNullable)
     *     .toArray();   // returns [1L, 3L, 5L]
     * }</pre>
     *
     * <p><b>Comparison with alternatives:</b>
     * <pre>{@code
     * Long value = Map.of("a", 1L).get("b");
     *
     * // Using ofNullable (concise)
     * LongStream stream1 = LongStream.ofNullable(value);
     *
     * // Manual null check (verbose)
     * LongStream stream2 = value != null ? LongStream.of(value) : LongStream.empty();
     *
     * // Using Optional (more verbose)
     * LongStream stream3 = Optional.ofNullable(value)
     *     .map(LongStream::of)
     *     .orElseGet(LongStream::empty);
     * }</pre>
     *
     * @param e the element to include, or {@code null} for an empty stream
     * @return a stream containing zero or one element
     * @see #of(long...)
     * @see #empty()
     * @see Optional#ofNullable(Object)
     */
    public static LongStream ofNullable(final Long e) {
        return e == null ? empty() : of(e);
    }

    /**
     * Returns a stream over the array in index order.
     * A {@code null} or empty array produces an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Varargs usage with literal values
     * LongStream.of(1L, 2L, 3L, 4L, 5L)
     *     .sum();   // returns 15L
     *
     * // From an existing array
     * long[] numbers = {10L, 20L, 30L, 40L};
     * long max = LongStream.of(numbers)
     *     .max()
     *     .orElse(0L);   // returns 40L
     *
     * // Empty array produces empty stream
     * long[] empty = new long[0];
     * LongStream.of(empty).count();   // returns 0
     *
     * // Single element
     * LongStream.of(42L)
     *     .findFirst();   // returns OptionalLong[42L]
     *
     * // Processing data
     * long[] timestamps = {1609459200000L, 1612137600000L, 1614556800000L};
     * LongStream.of(timestamps)
     *     .filter(t -> t > 1610000000000L)
     *     .count();   // returns the count of timestamps after a certain date
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @return a stream of the values in the array
     * @see #of(long[], int, int)
     * @see #empty()
     */
    public static LongStream of(final long... a) {
        return N.isEmpty(a) ? empty() : new ArrayLongStream(a);
    }

    /**
     * Returns a stream over the specified array range, from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). A {@code null} array has length zero.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Process a subrange of an array
     * long[] numbers = {1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L};
     * LongStream.of(numbers, 2, 7)
     *     .toArray();   // returns [3L, 4L, 5L, 6L, 7L]
     *
     * // Sum elements in a specific range
     * long[] data = {10L, 20L, 30L, 40L, 50L};
     * long sum = LongStream.of(data, 1, 4)
     *     .sum();   // returns 90L (20 + 30 + 40)
     *
     * // Filter and process subarray
     * long[] values = {100L, 200L, 300L, 400L, 500L, 600L};
     * long max = LongStream.of(values, 2, 5)
     *     .filter(v -> v > 250)
     *     .max()
     *     .orElse(0L);   // returns 500L
     *
     * // Empty range produces empty stream
     * LongStream.of(numbers, 3, 3)
     *     .count();   // returns 0
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @param fromIndex the inclusive start index
     * @param toIndex the exclusive end index
     * @return a stream of the values in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex} exceeds the array length, or {@code fromIndex > toIndex}
     * @see #of(long...)
     * @see #of(Long[], int, int)
     */
    public static LongStream of(final long[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : new ArrayLongStream(a, fromIndex, toIndex);
    }

    /**
     * Returns a stream over the array in index order.
     * A {@code null} or empty array produces an empty stream.
     * Each {@code null} element contributes {@code 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from boxed Long array
     * Long[] boxedArray = {1L, 2L, 3L, 4L, 5L};
     * LongStream.of(boxedArray)
     *     .sum();   // returns 15L
     *
     * // Process database results or API responses
     * Long[] timestamps = { 1_000L, 1_025L, 1_040L };
     * long maxTimestamp = LongStream.of(timestamps)
     *     .max()
     *     .orElse(0L);
     *
     * // Filter and transform boxed values
     * Long[] counts = {10L, 20L, 30L, 40L, 50L};
     * long[] doubled = LongStream.of(counts)
     *     .filter(c -> c > 20)
     *     .map(c -> c * 2)
     *     .toArray();   // returns [60L, 80L, 100L]
     *
     * // Empty array produces empty stream
     * Long[] empty = new Long[0];
     * LongStream.of(empty).count();   // returns 0
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @return a stream of the unboxed values in the array
     * @see #of(long...)
     * @see #of(Long[], int, int)
     * @see #of(Collection)
     */
    public static LongStream of(final Long[] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).mapToLong(FL.unbox());
    }

    /**
     * Returns a stream over the specified array range, from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). A {@code null} array has length zero.
     * Each {@code null} element contributes {@code 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Process a subrange of a boxed array
     * Long[] boxedNumbers = {10L, 20L, 30L, 40L, 50L, 60L, 70L};
     * LongStream.of(boxedNumbers, 2, 5)
     *     .toArray();   // returns [30L, 40L, 50L]
     *
     * // Sum elements in a specific range of boxed array
     * Long[] values = {100L, 200L, 300L, 400L, 500L};
     * long sum = LongStream.of(values, 1, 4)
     *     .sum();   // returns 900L (200 + 300 + 400)
     *
     * // Process API response subrange
     * Long[] apiResults = { 5L, 10L, 15L };
     * double average = LongStream.of(apiResults, 0, Math.min(10, apiResults.length))
     *     .average()
     *     .orElse(0.0);   // returns 10.0 (the average of up to 10 elements)
     *
     * // Empty range produces empty stream
     * LongStream.of(boxedNumbers, 3, 3)
     *     .count();   // returns 0
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @param fromIndex the inclusive start index
     * @param toIndex the exclusive end index
     * @return a stream of the unboxed values in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex} exceeds the array length, or {@code fromIndex > toIndex}
     * @see #of(Long[])
     * @see #of(long[], int, int)
     */
    public static LongStream of(final Long[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : Stream.of(a, fromIndex, toIndex).mapToLong(FL.unbox());
    }

    /**
     * Returns a stream over the collection in iteration order.
     * A {@code null} or empty collection produces an empty stream.
     * Each {@code null} element contributes {@code 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from a List
     * List<Long> list = Arrays.asList(1L, 2L, 3L, 4L, 5L);
     * LongStream.of(list)
     *     .sum();   // returns 15L
     *
     * // Process Set elements
     * Set<Long> uniqueIds = new HashSet<>(Arrays.asList(100L, 200L, 300L, 200L));
     * long[] sortedIds = LongStream.of(uniqueIds)
     *     .sorted()
     *     .toArray();   // returns [100L, 200L, 300L]
     *
     * // Transform collection data
     * Collection<Long> timestamps = List.of(1_000L, 1_025L, 1_040L);
     * long maxTimestamp = LongStream.of(timestamps)
     *     .max()
     *     .orElse(0L);
     *
     * // Filter and count
     * List<Long> counts = Arrays.asList(10L, 20L, 30L, 40L, 50L);
     * long largeCount = LongStream.of(counts)
     *     .filter(c -> c > 25)
     *     .count();   // returns 3
     *
     * // Empty collection produces empty stream
     * Collection<Long> empty = Collections.emptyList();
     * LongStream.of(empty).count();   // returns 0
     * }</pre>
     *
     * @param c the source collection, which may be {@code null}
     * @return a stream of the unboxed values in the collection
     * @see #of(Long[])
     * @see #of(LongIterator)
     * @see Stream#of(Collection)
     */
    public static LongStream of(final Collection<? extends Long> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        final List<?> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            final Object value = copies.getFirst();
            if (value == null || value instanceof Long) {
                return repeat(value == null ? 0 : (Long) value, copies.size());
            }
        }

        return Stream.of(ObjIteratorEx.ofCollectionIterator(c)).mapToLong(FL.unbox());
    }

    /**
     * Returns a stream over the remaining elements of {@code iterator}.
     * A {@code null} iterator produces an empty stream. Traversal advances the supplied
     * iterator, so do not use it independently while the stream is open. A short-circuiting
     * operation may leave elements unread. Closing the stream does not drain the iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from a custom iterator
     * LongIterator iterator = new LongIterator() {
     *     private long current = 0;
     *     public boolean hasNext() { return current < 5; }
     *     public long nextLong() {
     *         if (!hasNext()) {
     *             throw new NoSuchElementException();
     *         }
     *         return current++;
     *     }
     * };
     * LongStream.of(iterator)
     *     .toArray();   // returns [0L, 1L, 2L, 3L, 4L]
     *
     * // Process data from an iterator-based source
     * LongIterator dataIterator = LongIterator.of(-1L, 0L, 2L);
     * long sum = LongStream.of(dataIterator)
     *     .filter(n -> n > 0)
     *     .sum();
     *
     * // Convert LongList iterator to stream
     * LongList list = LongList.of(10L, 20L, 30L, 40L);
     * long max = LongStream.of(list.iterator())
     *     .max()
     *     .orElse(0L);   // returns 40L
     *
     * // Null iterator produces empty stream
     * LongStream.of((LongIterator) null)
     *     .count();   // returns 0
     * }</pre>
     *
     * @param iterator the source iterator, which may be {@code null}
     * @return a stream over the remaining elements
     * @see #of(long[])
     * @see #of(Collection)
     * @see LongIterator
     */
    public static LongStream of(final LongIterator iterator) {
        return iterator == null ? empty() : new IteratorLongStream(iterator);
    }

    /**
     * Returns a stream over the remaining values of {@code buf}, from its current
     * position (inclusive) to its limit (exclusive). A {@code null} buffer produces an empty stream.
     *
     * <p>The window {@code [position, limit)} is fixed when this method is called. The elements are read from the
     * buffer when the stream is traversed (directly from its backing array when {@link LongBuffer#hasArray()} is
     * {@code true}, otherwise by absolute {@code get(int)} on a {@link LongBuffer#duplicate() duplicate} taken when this
     * method is called), so the stream is a live view of that window: a write to the buffer is seen by elements not
     * yet read. This method never changes the buffer's position or limit, and changing them afterwards (for example
     * with {@code limit(n)}, {@code flip()} or {@code clear()}) does not affect the stream, so the buffer remains
     * usable right away. For a buffer without an accessible backing array, exhaustion or stream closure
     * releases the stream's reference to the duplicate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from a LongBuffer
     * LongBuffer buffer = LongBuffer.allocate(5);
     * buffer.put(new long[]{1L, 2L, 3L, 4L, 5L});
     * buffer.flip();
     * LongStream.of(buffer)
     *     .sum();   // returns 15L
     *
     * // Filter buffer contents
     * LongBuffer dataBuffer = LongBuffer.wrap(new long[]{10L, 20L, 30L, 40L, 50L});
     * long[] filtered = LongStream.of(dataBuffer)
     *     .filter(n -> n > 25)
     *     .toArray();   // returns [30L, 40L, 50L]
     *
     * // Process buffer slice
     * buffer.rewind();
     * buffer.position(2);
     * LongBuffer slice = buffer.slice();
     * long count = LongStream.of(slice).count();   // returns 3
     *
     * // Null buffer produces empty stream
     * LongStream.of((LongBuffer) null)
     *     .count();   // returns 0
     * }</pre>
     *
     * @param buf the source buffer, which may be {@code null}
     * @return a stream over the remaining values in the buffer
     * @see #of(long[])
     * @see java.nio.LongBuffer
     */
    public static LongStream of(final LongBuffer buf) {
        if (buf == null) {
            return empty();
        }

        if (buf.hasArray()) {
            // Same live view of the same backing array, but array-backed: O(1) count/skip and the array fast paths.
            final int offset = buf.arrayOffset();

            return of(buf.array(), offset + buf.position(), offset + buf.limit());
        }

        if (!buf.hasRemaining()) {
            // An empty window keeps the original empty stream (its toArray() returns a new empty array) without pinning buf.
            //noinspection resource
            return IntStream.empty().mapToLong(i -> 0L);
        }

        // Read through a duplicate taken now: it shares the content (so the stream stays a live view) but has its own
        // position and limit, so a later limit(n)/flip()/clear() on the caller's buffer cannot shrink the window under
        // the stream - get(int) checks the CURRENT limit and would throw mid-traversal. The array path above is immune.
        final BufferWindow<LongBuffer> window = new BufferWindow<>(buf.duplicate());

        return new IteratorLongStream(new LongIteratorEx() {
            @Override
            public boolean hasNext() {
                return window.view() != null;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                final long result = window.current().get(window.position());
                window.consumed();
                return result;
            }

            @Override
            long remainingForCount() {
                return window.remaining();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                window.advance(n);
            }

            @Override
            public long count() {
                return window.count();
            }

            @Override
            public long[] toArray() {
                final LongBuffer current = window.view();
                if (current == null) {
                    return N.EMPTY_LONG_ARRAY;
                }

                final long[] result = new long[current.limit() - window.position()];
                current.get(window.position(), result);
                window.run();
                return result;
            }

            @Override
            public LongList toList() {
                return LongList.of(toArray());
            }

            @Override
            public void closeResource() {
                window.run();
            }
        }, mergeCloseHandlers(window, null));
    }

    /**
     * Returns a stream containing the value of {@code optional} if present.
     * A {@code null} or empty optional produces an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert present optional to stream
     * OptionalLong optional = OptionalLong.of(42L);
     * LongStream.of(optional)
     *     .toArray();   // returns [42L]
     *
     * // Empty optional produces empty stream
     * OptionalLong empty = OptionalLong.empty();
     * LongStream.of(empty)
     *     .count();   // returns 0
     *
     * // Chain optional operations with streams
     * OptionalLong result = LongStream.of(1L, 2L).max();
     * long processed = LongStream.of(result)
     *     .map(n -> n * 2)
     *     .findFirst()
     *     .orElse(0L);
     *
     * // Combine multiple optionals
     * long sum = LongStream.concat(
     *     LongStream.of(OptionalLong.of(10L)),
     *     LongStream.of(OptionalLong.empty()),
     *     LongStream.of(OptionalLong.of(20L))
     * ).sum();   // returns 30L
     *
     * // Null optional produces empty stream
     * LongStream.of((OptionalLong) null)
     *     .count();   // returns 0
     * }</pre>
     *
     * @param optional the optional to read, which may be {@code null}
     * @return a stream containing zero or one element
     * @see #ofNullable(Long)
     * @see OptionalLong
     */
    public static LongStream of(final OptionalLong optional) {
        return optional == null || optional.isEmpty() ? LongStream.empty() : LongStream.of(optional.get());
    }

    /**
     * Returns a stream containing the value of {@code optional} if present.
     * A {@code null} or empty optional produces an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert JDK optional to stream
     * java.util.OptionalLong optional = java.util.OptionalLong.of(100L);
     * LongStream.of(optional)
     *     .toArray();   // returns [100L]
     *
     * // Empty JDK optional produces empty stream
     * java.util.OptionalLong empty = java.util.OptionalLong.empty();
     * LongStream.of(empty)
     *     .count();   // returns 0
     *
     * // Integrate JDK stream results with Abacus streams
     * java.util.stream.LongStream jdkStream = java.util.stream.LongStream.of(1L, 2L, 3L);
     * java.util.OptionalLong jdkMax = jdkStream.max();
     * long result = LongStream.of(jdkMax)
     *     .map(n -> n * 2)
     *     .findFirst()
     *     .orElse(0L);   // returns 6L
     *
     * // Process method results returning JDK OptionalLong
     * java.util.OptionalLong dbResult = java.util.OptionalLong.of(42L);
     * long nextId = LongStream.of(dbResult)
     *     .map(id -> id + 1)
     *     .findFirst()
     *     .orElse(1L);
     *
     * // Null optional produces empty stream
     * LongStream.of((java.util.OptionalLong) null)
     *     .count();   // returns 0
     * }</pre>
     *
     * @param optional the optional to read, which may be {@code null}
     * @return a stream containing zero or one element
     * @see #of(OptionalLong)
     * @see #ofNullable(Long)
     * @see java.util.OptionalLong
     */
    public static LongStream of(final java.util.OptionalLong optional) {
        return optional == null || optional.isEmpty() ? LongStream.empty() : LongStream.of(optional.getAsLong());
    }

    private static final Function<long[][], LongStream> flattMapper = LongStream::flatten;

    /**
     * Returns a stream of the array elements in row order.
     * A {@code null} array produces an empty stream. Null rows are treated as empty.
     *
     * <p>This is a static factory method that provides a convenient way to convert nested array structures
     * into a flat stream for processing. The method handles {@code null} or empty arrays gracefully by returning an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Flatten a 2D array horizontally (row-major order)
     * long[][] matrix = {
     *     {1L, 2L, 3L},
     *     {4L, 5L, 6L},
     *     {7L, 8L, 9L}
     * };
     * LongStream.flatten(matrix)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L]
     *
     * // Sum all elements in a 2D array
     * long[][] data = {{10L, 20L}, {30L, 40L}, {50L, 60L}};
     * long sum = LongStream.flatten(data)
     *     .sum();   // returns 210L
     *
     * // Process jagged arrays (different row lengths)
     * long[][] jagged = {{1L, 2L}, {3L, 4L, 5L}, {6L}};
     * LongStream.flatten(jagged)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L, 6L]
     *
     * // Filter flattened elements
     * long[][] values = {{1L, 2L, 3L}, {4L, 5L, 6L}};
     * long[] even = LongStream.flatten(values)
     *     .filter(n -> n % 2 == 0)
     *     .toArray();   // returns [2L, 4L, 6L]
     *
     * // Empty array produces empty stream
     * LongStream.flatten(new long[0][])
     *     .count();   // returns 0
     * }</pre>
     *
     * @param a the two-dimensional array to flatten
     * @return a stream of the flattened elements
     * @see #flatten(long[][], boolean)
     * @see #flatten(long[][][])
     */
    public static LongStream flatten(final long[][] a) {
        return concat(a);
    }

    /**
     * Returns a stream of the array elements in row order or column order.
     * Skips missing positions in shorter rows.
     * A {@code null} array produces an empty stream. Null rows are treated as empty.
     *
     * <p>This method provides flexibility in how 2D data structures are linearized, which is useful for
     * matrix operations, image processing, or any scenario where the traversal order matters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[][] matrix = {
     *     {1L, 2L, 3L},
     *     {4L, 5L, 6L},
     *     {7L, 8L, 9L}
     * };
     *
     * // Flatten horizontally (row by row)
     * LongStream.flatten(matrix, false)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L]
     *
     * // Flatten vertically (column by column)
     * LongStream.flatten(matrix, true)
     *     .toArray();   // returns [1L, 4L, 7L, 2L, 5L, 8L, 3L, 6L, 9L]
     *
     * // Process jagged array vertically (handles different row lengths)
     * long[][] jagged = {
     *     {1L, 2L, 3L},
     *     {4L, 5L},
     *     {6L, 7L, 8L, 9L}
     * };
     * LongStream.flatten(jagged, true)
     *     .toArray();   // returns [1L, 4L, 6L, 2L, 5L, 7L, 3L, 8L, 9L]
     *
     * // Sum each column: vertical flattening of a rectangular array lists the columns one after another
     * long[][] data = {{10L, 20L}, {30L, 40L}, {50L, 60L}};
     * LongStream.flatten(data, true)
     *     .boxed()
     *     .split(data.length, Collectors.summingLong(e -> e))
     *     .toList();   // returns [90, 120]
     * }</pre>
     *
     * <p>Horizontal traversal obtains each row when needed. Vertical traversal fixes the element count
     * at this call and binds a single row immediately. Keep row lengths stable during vertical traversal.
     * Shortening a row may cause a {@link java.util.ConcurrentModificationException}.
     * A direct vertical skip over a rectangular array takes constant time.
     *
     * @param a the two-dimensional array to flatten
     * @param vertically {@code true} to read column by column, {@code false} to read row by row
     * @return a stream of the flattened elements
     * @see #flatten(long[][])
     * @see #flatten(long[][], long, boolean)
     */
    public static LongStream flatten(final long[][] a, final boolean vertically) {
        if (!vertically) {
            return concat(a);
        } else if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            return of(a[0]);
        }

        final VerticalCursor<long[]> cursor = new VerticalCursor<>(a);
        if (!cursor.hasNext()) {
            return empty();
        }

        return of(new LongIteratorEx() {
            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            @Override
            public long nextLong() {
                final long[] row = cursor.nextRow();
                return row[cursor.column];
            }

            @Override
            long remainingForCount() {
                return cursor.remaining;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                cursor.advance(n);
            }

            @Override
            public long count() {
                return cursor.count();
            }

            @Override
            public LongList toList() {
                if (!cursor.hasNext()) {
                    return new LongList();
                }

                final long[] result = new long[checkedArraySize(cursor.remaining)];
                for (int i = 0; i < result.length; i++) {
                    result[i] = nextLong();
                }
                cursor.count();
                return LongList.of(result);
            }
        });
    }

    /**
     * Returns a stream of the array elements in row order or column order.
     * Pads shorter rows to the length of the longest row using {@code valueForAlignment}.
     * A {@code null} array produces an empty stream. A {@code null} row receives only padding.
     *
     * <p>This method is particularly useful when working with irregular data structures that need to be
     * normalized or when processing matrix-like data where consistent dimensions are required. The alignment
     * ensures that all rows have the same effective length during flattening.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[][] jagged = {
     *     {1L, 2L, 3L},
     *     {4L, 5L},         // row is shorter
     *     {6L, 7L, 8L, 9L}  // row is the longest
     * };
     *
     * // Flatten horizontally with alignment (pad with 0)
     * LongStream.flatten(jagged, 0L, false)
     *     .toArray();   // returns [1L, 2L, 3L, 0L, 4L, 5L, 0L, 0L, 6L, 7L, 8L, 9L]
     *                   // Each row padded to length 4 (longest row)
     *
     * // Flatten vertically with alignment (pad with -1)
     * LongStream.flatten(jagged, -1L, true)
     *     .toArray();   // returns [1L, 4L, 6L, 2L, 5L, 7L, 3L, -1L, 8L, -1L, -1L, 9L]
     *                   // Columns aligned with -1 for missing values
     *
     * // Normalize data tables with missing values
     * long[][] dataTable = {
     *     {100L, 200L, 300L},
     *     {400L},       // row is missing values
     *     {500L, 600L}  // row is missing one value
     * };
     * long[] normalized = LongStream.flatten(dataTable, 0L, false)
     *     .toArray();   // returns [100L, 200L, 300L, 400L, 0L, 0L, 500L, 600L, 0L]
     *
     * // Sum each column of a jagged array: padding with 0 gives every column one value per row
     * long[][] matrix = {{1L, 2L}, {3L, 4L, 5L}, {6L}};
     * LongStream.flatten(matrix, 0L, true)
     *     .boxed()
     *     .split(matrix.length, Collectors.summingLong(e -> e))
     *     .toList();   // returns [10, 6, 5]
     * }</pre>
     *
     * <p>The width is fixed at this call. A single row is bound immediately. A direct skip or count
     * after construction takes constant time in either traversal order.
     *
     * @param a the two-dimensional array to flatten
     * @param valueForAlignment the value to use for missing positions in shorter rows
     * @param vertically {@code true} to read column by column, {@code false} to read row by row
     * @return a stream of the flattened elements
     * @see #flatten(long[][], boolean)
     * @see #flatten(long[][])
     */
    public static LongStream flatten(final long[][] a, final long valueForAlignment, final boolean vertically) {
        if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            // Sized from the rows at this call, like the vertical walk: a single row is taken here, as is.
            return of(a[0]);
        }

        final PaddedCursor<long[]> cursor = new PaddedCursor<>(a, vertically);
        if (!cursor.hasNext()) {
            return empty();
        }

        return of(new LongIteratorEx() {
            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            @Override
            public long nextLong() {
                final long[] row = cursor.nextRow();
                return cursor.column < N.len(row) ? row[cursor.column] : valueForAlignment;
            }

            @Override
            long remainingForCount() {
                return cursor.remaining;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                cursor.advance(n);
            }

            @Override
            public long count() {
                return cursor.count();
            }

            @Override
            public LongList toList() {
                if (!cursor.hasNext()) {
                    return new LongList();
                }

                final long[] result = new long[checkedArraySize(cursor.remaining)];
                if (!vertically) {
                    cursor.copyRows(result, valueForAlignment == 0 ? null : (from, to) -> Arrays.fill(result, from, to, valueForAlignment));
                } else {
                    for (int i = 0; i < result.length; i++) {
                        result[i] = nextLong();
                    }
                }
                cursor.count();
                return LongList.of(result);
            }
        });
    }

    /**
     * Returns a stream of the elements of the three-dimensional array in nested index order.
     * A {@code null} array produces an empty stream. Null subarrays at any level are treated as empty.
     *
     * <p>This is a static factory method that provides a convenient way to convert 3D nested array structures
     * into a flat stream for processing. This is useful for volumetric data, 3D matrices, or nested data structures.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Flatten a 3D array (2x2x2 cube)
     * long[][][] cube = {
     *     {{1L, 2L}, {3L, 4L}},
     *     {{5L, 6L}, {7L, 8L}}
     * };
     * LongStream.flatten(cube)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L]
     *
     * // Sum all elements in 3D array
     * long[][][] data = {
     *     {{1L, 2L}, {3L, 4L}},
     *     {{5L, 6L}, {7L, 8L}},
     *     {{9L, 10L}, {11L, 12L}}
     * };
     * long sum = LongStream.flatten(data)
     *     .sum();   // returns 78L
     *
     * // Filter elements from 3D structure
     * long[][][] values = {{{1L, 2L, 3L}}, {{4L, 5L, 6L}}};
     * long[] even = LongStream.flatten(values)
     *     .filter(n -> n % 2 == 0)
     *     .toArray();   // returns [2L, 4L, 6L]
     *
     * // Process 3D image/voxel data
     * long maxIntensity = LongStream.flatten(cube)
     *     .max()
     *     .orElse(0L);
     *
     * // Empty array produces empty stream
     * LongStream.flatten(new long[0][][])
     *     .count();   // returns 0
     * }</pre>
     *
     * @param a the three-dimensional array to flatten
     * @return a stream of the flattened elements
     * @see #flatten(long[][])
     * @see #flatten(long[][], boolean)
     */
    public static LongStream flatten(final long[][][] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).flatMapToLong(flattMapper);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code 1}.
     * The stream stops before {@code endExclusive}.
     * The stream is empty if {@code startInclusive >= endExclusive}.
     *
     * <p>On any unmodified {@code range} or {@code rangeClosed}, {@code min()}, {@code max()},
     * {@code last()} and {@code kthLargest(k)} take constant time and space for either step direction.</p>
     *
     * <p>Like the JDK's {@code LongStream.range}, the returned stream is known to be sorted, so {@code sorted()} returns it as is
     * and {@code distinct()}, {@code min()} and {@code top(n)} use their streaming sorted paths instead of buffering or hashing.
     * The same holds for {@link #rangeClosed(long, long)} and for the ascending ({@code by > 0}) {@code range}/{@code rangeClosed} overloads.
     *
     * <p>Spans of more than {@link Long#MAX_VALUE} elements are supported for traversal, {@code skip} and {@code limit}, but
     * {@link #count()} and {@link #summaryStatistics()} on such a stream throw {@link ArithmeticException}.
     * Materializing more than {@code Integer.MAX_VALUE - 8} elements with {@link #toArray()} or
     * {@link #toList()} throws {@link IllegalStateException}. On a direct range, {@link #reversed()}
     * and {@link #sorted()} can traverse the values by position without building an array.
     * Direct calls to {@link #sum()} and {@link #average()} on the returned stream take constant time,
     * even when the number of elements exceeds {@code Long.MAX_VALUE}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.range(1, 5).toArray();
     *     // Result: [1, 2, 3, 4]
     *
     * LongStream.range(0, 3)
     *     .map(n -> n * n)
     *     .toArray();
     *     // Result: [0, 1, 4]
     *
     * LongStream.range(5, 5).toArray();
     *     // Result: [] (empty stream)
     * }</pre>
     *
     * @param startInclusive the first value of a nonempty range
     * @param endExclusive the exclusive end of the range
     * @return a stream of values in the specified range
     */
    public static LongStream range(final long startInclusive, final long endExclusive) {
        if (startInclusive >= endExclusive) {
            return empty();
        }

        // endExclusive - startInclusive is the element count as an UNSIGNED long (it wraps negative for spans of
        // 2^63 or more, e.g. range(Long.MIN_VALUE, Long.MAX_VALUE)); the shared iterator treats it as unsigned.
        return rangeStream(startInclusive, 1, endExclusive - startInclusive, false);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code by}.
     * The stream stops before {@code endExclusive}.
     * A step pointing away from the end produces an empty stream.
     * Equal bounds produce an empty stream.
     *
     * <p>An ascending range ({@code by > 0}) is known to be sorted; see {@link #range(long, long)}.</p>
     *
     * <p>Spans of more than {@link Long#MAX_VALUE} elements are supported for traversal, {@code skip} and {@code limit}, but
     * {@link #count()} and {@link #summaryStatistics()} on such a stream throw {@link ArithmeticException}.
     * Materializing more than {@code Integer.MAX_VALUE - 8} elements with {@link #toArray()} or
     * {@link #toList()} throws {@link IllegalStateException}. On a direct range, {@link #reversed()}
     * and {@link #sorted()} can traverse the values by position without building an array.
     * Direct calls to {@link #sum()} and {@link #average()} on the returned stream take constant time,
     * even when the number of elements exceeds {@code Long.MAX_VALUE}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.range(0, 10, 2).toArray();
     *     // Result: [0, 2, 4, 6, 8] (even numbers)
     *
     * LongStream.range(10, 0, -2).toArray();
     *     // Result: [10, 8, 6, 4, 2] (descending)
     *
     * LongStream.range(1, 20, 5).toArray();
     *     // Result: [1, 6, 11, 16]
     * }</pre>
     *
     * @param startInclusive the first value of a nonempty range
     * @param endExclusive the exclusive end of the range
     * @param by the nonzero step between successive values, positive for ascending ranges and negative for descending ranges
     * @return a stream of values in the specified range
     * @throws IllegalArgumentException if {@code by} is zero
     */
    public static LongStream range(final long startInclusive, final long endExclusive, final long by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("'by' cannot be zero");
        }

        if (endExclusive == startInclusive || endExclusive > startInclusive != by > 0) {
            return empty();
        }

        // |span| and |by| as unsigned longs (Math.abs(Long.MIN_VALUE) is 2^63 when read unsigned), so the step
        // count ceil(|span| / |by|) is exact for every span up to 2^64 - 1.
        final long span = by > 0 ? endExclusive - startInclusive : startInclusive - endExclusive;
        final long steps = Long.divideUnsigned(span - 1, Math.abs(by)) + 1;

        return rangeStream(startInclusive, by, steps, false);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code 1}.
     * The stream includes {@code endInclusive} if a step lands on it.
     * The stream is empty if {@code startInclusive > endInclusive}.
     *
     * <p>The stream is known to be sorted; see {@link #range(long, long)}.</p>
     *
     * <p>Spans of more than {@link Long#MAX_VALUE} elements (up to 2<sup>64</sup> for
     * {@code rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE)}) are supported for traversal, {@code skip} and {@code limit}, but
     * {@link #count()} and {@link #summaryStatistics()} on such a stream throw {@link ArithmeticException}.
     * Materializing more than {@code Integer.MAX_VALUE - 8} elements with {@link #toArray()} or
     * {@link #toList()} throws {@link IllegalStateException}. On a direct range, {@link #reversed()}
     * and {@link #sorted()} can traverse the values by position without building an array.
     * Direct calls to {@link #sum()} and {@link #average()} on the returned stream take constant time,
     * even when the number of elements exceeds {@code Long.MAX_VALUE}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.rangeClosed(1L, 5L)
     *     .toArray();   // returns [1, 2, 3, 4, 5]
     *
     * LongStream.rangeClosed(10L, 15L)
     *     .sum();   // returns 75 (10 + 11 + 12 + 13 + 14 + 15)
     * }</pre>
     *
     * @param startInclusive the first value of a nonempty range
     * @param endInclusive the inclusive end of the range
     * @return a stream of values in the specified range
     */
    public static LongStream rangeClosed(final long startInclusive, final long endInclusive) {
        if (startInclusive > endInclusive) {
            return empty();
        }

        // endInclusive - startInclusive (unsigned) elements plus the end itself; rangeClosed(MIN_VALUE, MAX_VALUE)
        // has 2^64 elements, which even an unsigned long cannot hold, hence the separate "plus one" flag.
        return rangeStream(startInclusive, 1, endInclusive - startInclusive, true);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code by}.
     * The stream includes {@code endInclusive} if a step lands on it.
     * A step pointing away from the end produces an empty stream.
     * Equal bounds produce one element.
     *
     * <p>An ascending range ({@code by > 0}) is known to be sorted; see {@link #range(long, long)}.</p>
     *
     * <p>Spans of more than {@link Long#MAX_VALUE} elements are supported for traversal, {@code skip} and {@code limit}, but
     * {@link #count()} and {@link #summaryStatistics()} on such a stream throw {@link ArithmeticException}.
     * Materializing more than {@code Integer.MAX_VALUE - 8} elements with {@link #toArray()} or
     * {@link #toList()} throws {@link IllegalStateException}. On a direct range, {@link #reversed()}
     * and {@link #sorted()} can traverse the values by position without building an array.
     * Direct calls to {@link #sum()} and {@link #average()} on the returned stream take constant time,
     * even when the number of elements exceeds {@code Long.MAX_VALUE}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream.rangeClosed(0L, 10L, 2L)
     *     .toArray();   // returns [0, 2, 4, 6, 8, 10]
     *
     * LongStream.rangeClosed(10L, 1L, -2L)
     *     .toArray();   // returns [10, 8, 6, 4, 2]
     * }</pre>
     *
     * @param startInclusive the first value of a nonempty range
     * @param endInclusive the inclusive end of the range
     * @param by the nonzero step between successive values, positive for ascending ranges and negative for descending ranges
     * @return a stream of values in the specified range
     * @throws IllegalArgumentException if {@code by} is zero
     */
    public static LongStream rangeClosed(final long startInclusive, final long endInclusive, final long by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("'by' cannot be zero");
        }

        if (endInclusive == startInclusive) {
            return new ArrayLongStream(new long[] { startInclusive }, true, null); // one element: trivially sorted
        } else if (endInclusive > startInclusive != by > 0) {
            return empty();
        }

        // floor(|span| / |by|) steps after the start, plus the start itself (unsigned arithmetic, see range(long, long, long)).
        final long span = by > 0 ? endInclusive - startInclusive : startInclusive - endInclusive;

        return rangeStream(startInclusive, by, Long.divideUnsigned(span, Math.abs(by)), true);
    }

    /**
     * Backs every {@code range}/{@code rangeClosed} overload with a single iterator whose remaining element count
     * is kept as an <b>unsigned</b> long, so that spans of {@code 2^63} elements or more (for example
     * {@code range(Long.MIN_VALUE, Long.MAX_VALUE)}) support constant-time {@code advance} and {@code count}, with immediate rejection of oversized
     * {@code toArray} requests. Creating an array still takes time proportional to the remaining element count.
     *
     * @param start the first element
     * @param by the step, never zero
     * @param count the number of elements, read as an unsigned long
     * @param plusOne {@code true} to emit one more element after {@code count} steps (the {@code rangeClosed} end);
     *                needed because {@code rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE)} has {@code 2^64} elements
     * @return the stream
     */
    private static LongStream rangeStream(final long start, final long by, final long count, final boolean plusOne) {
        // Only ascending ranges qualify for sorted fast paths.
        return new IteratorLongStream(new RangeIterator(start, by, count, plusOne), by > 0, null);
    }

    static final class RangeIterator extends LongIteratorEx implements PrimitiveSeries<Long>, AbstractStream.WidePosition {
        private final long by;
        private long next;
        private long cnt; // unsigned
        private boolean extra;

        private RangeIterator(final long start, final long by, final long count, final boolean plusOne) {
            this.next = start;
            this.by = by;
            // Keep the extra element separate only for a full 2^64-element range.
            extra = plusOne && count == -1L;
            cnt = plusOne && !extra ? count + 1 : count;
        }

        @Override
        public Long boxedAt(final long index) {
            return rawAt(index);
        }

        long rawAt(final long index) {
            // Modular multiplication and addition also handle unsigned indices.
            return next + index * by;
        }

        void copyBoxed(final Object[] target, final int from, final int to) {
            long value = rawAt(from);
            for (int i = from; i < to; i++, value += by) {
                target[i] = value;
            }
        }

        RangeIterator detachPositions() {
            final RangeIterator result = new RangeIterator(next, by, cnt, extra);
            drainSize();
            return result;
        }

        static RangeIterator positions(final SeriesInput<?> input) {
            return input instanceof RangeIterator range ? new RangeIterator(0, 1, range.cnt, range.extra)
                    : new RangeIterator(0, 1, ObjIteratorEx.wrappedSize(input), false);
        }

        @Override
        public boolean descending() {
            return by < 0;
        }

        @Override
        public void retainRank(final int rank, final boolean fromEnd) {
            // The unsigned count can represent up to 2^64 elements including the extra end point.
            // The saturated hint suffices for an int rank. Subtract before multiplying so that
            // modular arithmetic gives the exact in-range element even across the sign boundary.
            if (remainingForCount() < rank) {
                drainSize();
                return;
            }

            retainIndex(fromEnd ? remainingBits() - rank : rank - 1L);
        }

        // The caller has checked that this unsigned offset is inside the unread range.
        void retainIndex(final long offset) {
            next += offset * by;
            cnt = 1;
            extra = false;
        }

        long firstValue() {
            return next;
        }

        @Override
        public boolean hasNext() {
            return cnt != 0 || extra;
        }

        @Override
        public long nextLong() throws NoSuchElementException {
            if (cnt == 0) {
                if (!extra) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                extra = false;
            } else {
                cnt--;
            }

            final long result = next;
            next += by;
            return result;
        }

        @Override
        long remainingForCount() {
            // cnt is unsigned. The extra end point can take it from Long.MAX_VALUE to 2^63.
            if (cnt < 0 || (extra && cnt == Long.MAX_VALUE)) {
                return Long.MAX_VALUE;
            }

            return extra ? cnt + 1 : cnt;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long n) {
            if (n <= 0) {
                return;
            }

            // Modular arithmetic is exact here: the target position is an element of the range (or its end),
            // so the true value of next + n * by always fits in a long.
            if (Long.compareUnsigned(n, cnt) < 0) {
                cnt -= n;
                next += n * by;
            } else if (extra && n == cnt) {
                next += n * by;
                cnt = 0;
            } else {
                cnt = 0;
                extra = false;
            }
        }

        /**
         * @throws ArithmeticException if the number of remaining elements exceeds {@link Long#MAX_VALUE}.
         */
        @Override
        public long count() throws ArithmeticException {
            // remaining = cnt (unsigned) + (extra ? 1 : 0); representable iff it is at most Long.MAX_VALUE
            if (cnt < 0 || (extra && cnt == Long.MAX_VALUE)) {
                throw new ArithmeticException("The number of remaining elements exceeds Long.MAX_VALUE: " + remainingDescription());
            }

            return drainSize();
        }

        // A pair of long skips can reduce even the unsigned size of a range into the signed
        // count domain. Keep the extra endpoint of a full-domain range in this calculation.
        BigInteger exactRemaining() {
            final BigInteger unsigned = cnt < 0 ? BigInteger.valueOf(cnt & Long.MAX_VALUE).setBit(Long.SIZE - 1) : BigInteger.valueOf(cnt);
            return extra ? unsigned.add(BigInteger.ONE) : unsigned;
        }

        @Override
        public BigInteger wideSize() {
            return remainingForCount() == Long.MAX_VALUE ? exactRemaining() : null;
        }

        @Override
        public void advanceWide(final BigInteger count) {
            if (count.bitLength() < Long.SIZE) {
                advance(count.longValue());
            } else if (count.compareTo(exactRemaining()) >= 0) {
                drainSize();
            } else {
                // The low 64 bits give the exact unsigned distance within this range.
                final long distance = count.longValue();
                cnt -= distance;
                next += distance * by;
            }
        }

        String remainingDescription() {
            return Long.toUnsignedString(cnt) + (extra ? " + 1" : "");
        }

        // Read unsigned. Zero means either an empty range or the full 2^64-element domain.
        long remainingBits() {
            return extra ? cnt + 1 : cnt;
        }

        long drainSize() {
            final long size = remainingBits();
            cnt = 0;
            extra = false;
            return size;
        }

        LongSummaryStatistics drainStatistics() {
            if (!hasNext()) {
                return new LongSummaryStatistics();
            }

            if (cnt < 0 || (extra && cnt == Long.MAX_VALUE)) {
                // Stop after the first value that would make the signed count overflow.
                // An unsigned range can still have values left at that point.
                advance(Long.MAX_VALUE);
                nextLong();
                throw new ArithmeticException("The number of elements exceeds Long.MAX_VALUE");
            }

            final long size = drainSize();
            final long last = next + (size - 1) * by;
            return new LongSummaryStatistics(size, Math.min(next, last), Math.max(next, last), total(next, last, size));
        }

        long drainSum() {
            if (!hasNext()) {
                return 0;
            }

            final long size = drainSize();
            return total(next, next + (size - 1) * by, size);
        }

        // Called only for a nonempty range. Even for 2^64 elements the exact mean
        // is half the sum of the endpoints, so no count or prefix sum needs to fit in a long.
        double drainMean() {
            final long size = drainSize();
            return endpointMean(next, next + (size - 1) * by);
        }

        static double endpointMean(final long first, final long last) {
            // Halving a rounded endpoint sum changes only its exponent.
            final long pair = first + last;
            return ((first ^ pair) & (last ^ pair)) < 0 ? exactMean(first < 0 ? -1 : 1, pair, 2) : pair * 0.5;
        }

        static long total(final long first, final long last, final long size) {
            // Divide the even factor first. The remaining multiplication intentionally wraps,
            // as in LongStream.sum(). Half the full domain is 2^63, represented by Long.MIN_VALUE.
            if ((size & 1) == 0) {
                return (size == 0 ? Long.MIN_VALUE : size >>> 1) * (first + last);
            }

            return size * midpoint(first, last);
        }

        private static long midpoint(final long first, final long last) {
            // Odd size means the endpoints have the same parity. Halve their sum without overflowing.
            return (first & last) + ((first ^ last) >> 1);
        }

        /**
         * @throws IllegalStateException if the number of remaining elements exceeds {@code Integer.MAX_VALUE - 8} (MAX_ARRAY_SIZE).
         */
        @Override
        public long[] toArray() throws IllegalStateException {
            // remaining = cnt (unsigned) + (extra ? 1 : 0) must not exceed MAX_ARRAY_SIZE, the limit toList() and every other
            // sized toArray() use: a remainder in (MAX_ARRAY_SIZE, Integer.MAX_VALUE] used to attempt the allocation and fail
            // with OutOfMemoryError (review 2026-11-26 nit I4g).
            if (Long.compareUnsigned(cnt, extra ? Integer.MAX_VALUE - 9 : Integer.MAX_VALUE - 8) > 0) {
                throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remainingDescription());
            }

            final long[] result = new long[(int) cnt + (extra ? 1 : 0)];

            for (int i = 0; i < result.length; i++, next += by) {
                result[i] = next;
            }

            cnt = 0;
            extra = false;

            return result;
        }

        @Override
        public LongList toList() throws IllegalStateException {
            // Let toArray() enforce the same unsigned size bound for both materialization paths.
            return hasNext() ? LongList.of(toArray()) : new LongList();
        }
    }

    /**
     * Returns a stream containing {@code n} copies of {@code element}.
     * A count of zero produces an empty stream.
     *
     * <p>This method is useful for initializing arrays or collections with a default value,
     * padding data structures, or generating test data. For n=0, an empty stream is returned.
     *
     * <p><b>Performance Note:</b> For small n values (less than 10), this method uses an
     * array-based implementation for better performance. For larger values, it uses a
     * lazy iterator-based approach to avoid excessive memory allocation.
     *
     * <p>On the returned sequential stream, {@link #sum()} and {@link #average()} take constant time, even for large counts.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create array of repeated values
     * LongStream.repeat(5L, 3L)
     *     .toArray();   // returns [5L, 5L, 5L]
     *
     * // Calculate sum of repeated elements
     * LongStream.repeat(100L, 5L)
     *     .sum();   // returns 500L
     *
     * // Initialize with default value
     * long[] defaults = LongStream.repeat(0L, 10L).toArray();   // [0L, 0L, ..., 0L]
     *
     * // Combine with other operations
     * LongStream.repeat(2L, 4L)
     *     .map(x -> x * x)
     *     .toArray();   // returns [4L, 4L, 4L, 4L]
     *
     * // Empty stream when n is 0
     * LongStream.repeat(99L, 0L).count();   // returns 0
     *
     * // Padding data with repeated values
     * LongStream combined = LongStream.concat(
     *     LongStream.of(1L, 2L, 3L),
     *     LongStream.repeat(0L, 5L)
     * );   // returns [1L, 2L, 3L, 0L, 0L, 0L, 0L, 0L]
     * }</pre>
     *
     * <p>On this source, {@code min()}, {@code max()}, {@code last()}, {@code kthLargest(k)}, {@code distinct()}, {@code toSet()}
     * and {@code toMultiset()} take constant time and space. If more than {@link Integer#MAX_VALUE} elements
     * remain, {@code toMultiset()} consumes the first excess element and throws {@link IllegalArgumentException}.</p>
     *
     * @param element the element to repeat
     * @param n the number of copies, which must be nonnegative
     * @return a stream containing {@code n} copies of {@code element}
     * @throws IllegalArgumentException if {@code n} is negative.
     * @see #generate(LongSupplier)
     * @see #iterate(long, LongUnaryOperator)
     */
    public static LongStream repeat(final long element, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return empty();
        } else if (n < 10) {
            return new ArrayLongStream(Array.repeat(element, (int) n), true, null);
        }

        class RepeatIterator extends LongIteratorEx implements RepeatedIntegral, RepeatedPrimitive<Long> {
            private long cnt = n;

            @Override
            RepeatedPrimitive<Long> repeatedSource() {
                return this;
            }

            @Override
            public Long boxedAt(final long index) {
                return element;
            }

            @Override
            public void retainRank(final int rank, final boolean fromEnd) {
                cnt = cnt >= rank ? 1 : 0;
            }

            @Override
            public long repeatedValue() {
                return element;
            }

            @Override
            public boolean hasNext() {
                return cnt > 0;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (cnt <= 0) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cnt--;
                return element;
            }

            @Override
            long remainingForCount() {
                return cnt;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cnt = n >= cnt ? 0 : cnt - n;
            }

            @Override
            public long count() {
                final long ret = cnt;
                cnt = 0;
                return ret;
            }

            /**
             * @throws IllegalStateException if the number of remaining elements exceeds {@code Integer.MAX_VALUE - 8}.
             */
            @Override
            public long[] toArray() throws IllegalStateException {
                if (cnt == 0) {
                    return N.EMPTY_LONG_ARRAY;
                }

                if (cnt > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + cnt);
                }

                final long[] result = new long[(int) cnt];

                if (element != 0L) {
                    Arrays.fill(result, element);
                }

                cnt = 0;

                return result;
            }

            @Override
            public LongList toList() throws IllegalStateException {
                if (cnt <= 0) {
                    return new LongList();
                }

                return LongList.of(toArray());
            }
        }

        return new IteratorLongStream(new RepeatIterator(), true, null);
    }

    /**
     * Returns an infinite stream of uniformly distributed pseudorandom {@code long} values
     * over the full range of the type. The source uses {@link java.util.concurrent.ThreadLocalRandom}.
     *
     * <p>The stream is infinite by nature and will continue to generate random values indefinitely.
     * Always use a limiting operation such as {@link #limit(long)}, {@link #takeWhile(LongPredicate)},
     * or a short-circuiting terminal operation to prevent infinite loops.
     *
     * <p><b>Source of randomness:</b> each value is drawn from
     * {@link java.util.concurrent.ThreadLocalRandom#current()} of the thread that pulls it, so the stream is fast
     * and does not contend across threads. The values are <b>not</b> cryptographically secure and cannot be
     * seeded; callers that need unpredictable values should use {@link java.security.SecureRandom} directly, and
     * callers that need a reproducible sequence can pass their own generator to {@link #generate(LongSupplier)}.
     *
     * <p><b>Thread Safety:</b> every draw uses the generator of the thread that pulls the element, so the
     * stream is safe for parallel operations; like any unseeded random source, runs are not reproducible.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate 10 random long values
     * long[] randomLongs = LongStream.random()
     *     .limit(10)
     *     .toArray();
     *
     * // Generate random non-negative longs (Math.abs(Long.MIN_VALUE) is still negative)
     * long[] nonNegativeLongs = LongStream.random()
     *     .map(n -> n & Long.MAX_VALUE)
     *     .limit(5)
     *     .toArray();
     *
     * // Generate random longs in a specific range [0, 100)
     * long[] rangedRandoms = LongStream.random()
     *     .map(n -> Math.floorMod(n, 100))
     *     .limit(20)
     *     .toArray();
     *
     * // Find first random even number
     * OptionalLong firstEven = LongStream.random()
     *     .filter(n -> n % 2 == 0)
     *     .findFirst();
     *
     * // Generate random IDs
     * List<Long> randomIds = LongStream.random()
     *     .map(n -> n & Long.MAX_VALUE)
     *     .distinct()
     *     .limit(1000)
     *     .boxed()
     *     .collect(Collectors.toList());
     *
     * // Statistical analysis of random values
     * LongSummaryStatistics stats = LongStream.random()
     *     .limit(10000)
     *     .summaryStatistics();
     * }</pre>
     *
     * <p><b>Warning:</b> Never consume this stream without a limiting operation:
     * <pre>{@code
     * // DON'T DO THIS - will run forever!
     * // LongStream.random().forEach(System.out::println);
     *
     * // DO THIS instead:
     * LongStream.random().limit(100).forEach(System.out::println);
     * }</pre>
     *
     * @return an infinite stream of pseudorandom {@code long} values
     * @see #generate(LongSupplier)
     * @see java.util.concurrent.ThreadLocalRandom
     * @see java.util.Random#longs()
     */
    public static LongStream random() {
        return generate(() -> ThreadLocalRandom.current().nextLong());
    }

    /**
     * Generates an infinite LongStream that emits timestamp values at fixed intervals.
     * The first value is scheduled for the moment this method is called, and the stream continues indefinitely.
     *
     * <p>The schedule is anchored when this factory method is invoked, not on first consumption, so a delay between
     * building the stream and consuming it produces an immediate burst of already-due elements carrying their original
     * (scheduled) timestamps.
     *
     * <p><b>Interruption:</b> each wait is uninterruptible ({@link N#sleepUninterruptibly(long)}): an interrupt does not
     * end the wait or the traversal, and the thread's interrupt status is restored after the wait. To make a
     * traversal cancellable, add {@code takeWhile(t -> !Thread.currentThread().isInterrupted())}, which stops within
     * one interval after the interrupt, or bound it with {@link #limit(long)}. Closing the stream from another thread
     * does not stop a traversal that is in progress.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Emit timestamps every 100ms, take first 3
     * long[] timestamps = LongStream.interval(100)
     *     .limit(3)
     *     .toArray();   // returns 3 timestamps 100ms apart
     *
     * // Empty result when limited to 0
     * LongStream.interval(50).limit(0).count();   // returns 0
     * }</pre>
     *
     * @param intervalInMillis the time interval in milliseconds between emissions
     * @return an infinite LongStream that emits timestamp values at the specified intervals
     * @throws IllegalArgumentException if {@code intervalInMillis} is not positive.
     * @see #interval(long, long, TimeUnit)
     * @see N#sleepUninterruptibly(long)
     * @see System#currentTimeMillis()
     */
    @Beta
    public static LongStream interval(final long intervalInMillis) throws IllegalArgumentException {
        return interval(0, intervalInMillis);
    }

    /**
     * Generates an infinite LongStream that emits timestamp values at fixed intervals after an initial delay.
     *
     * <p>The schedule is anchored when this factory method is invoked, not on first consumption, so a delay between
     * building the stream and consuming it produces an immediate burst of already-due elements carrying their original
     * (scheduled) timestamps.
     *
     * <p><b>Interruption:</b> each wait is uninterruptible ({@link N#sleepUninterruptibly(long)}): an interrupt does not
     * end the wait or the traversal, and the thread's interrupt status is restored after the wait. To make a
     * traversal cancellable, add {@code takeWhile(t -> !Thread.currentThread().isInterrupted())}, which stops within
     * one interval after the interrupt, or bound it with {@link #limit(long)}. Closing the stream from another thread
     * does not stop a traversal that is in progress.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Emit timestamps with 200ms delay then 100ms interval, take first 2
     * long[] timestamps = LongStream.interval(200, 100)
     *     .limit(2)
     *     .toArray();   // returns 2 timestamps
     *
     * // Zero delay starts immediately
     * long[] immediate = LongStream.interval(0, 50)
     *     .limit(3)
     *     .toArray();   // returns 3 timestamps 50ms apart
     * }</pre>
     *
     * @param delayInMillis the initial delay in milliseconds before the first emission
     * @param intervalInMillis the time interval in milliseconds between subsequent emissions
     * @return an infinite LongStream that emits timestamp values at the specified intervals after the delay
     * @throws IllegalArgumentException if {@code delayInMillis} is negative or {@code intervalInMillis} is not
     *         positive.
     * @see #interval(long, long, TimeUnit)
     * @see N#sleepUninterruptibly(long)
     * @see System#currentTimeMillis()
     */
    @Beta
    public static LongStream interval(final long delayInMillis, final long intervalInMillis) throws IllegalArgumentException {
        return interval(delayInMillis, intervalInMillis, TimeUnit.MILLISECONDS);
    }

    /**
     * Generates an infinite LongStream that emits timestamp values at fixed intervals with a custom time unit.
     * <p>
     * This method creates a time-based stream that emits values representing timestamps at regular intervals.
     * The stream starts after an initial delay and continues indefinitely, making it suitable for periodic
     * operations, scheduling, or time-based data generation.
     * </p>
     *
     * <p>Implementation details:</p>
     * <ul>
     *   <li>The stream emits timestamp values (in milliseconds since epoch) at each interval</li>
     *   <li>Uses {@link N#sleepUninterruptibly(long)} to wait until each scheduled emission time</li>
     *   <li>The iterator blocks the calling thread until the next scheduled emission time</li>
     *   <li>Each emitted value represents the scheduled time for that emission</li>
     * </ul>
     *
     * <p>Timing behavior:</p>
     * <ul>
     *   <li><strong>Anchoring:</strong> The schedule is anchored when this factory method is invoked, not on first
     *       consumption, so a delay between building the stream and consuming it produces an immediate burst of
     *       already-due elements carrying their original (scheduled) timestamps</li>
     *   <li><strong>Initial delay:</strong> The first value is scheduled {@code delay} after this method is called</li>
     *   <li><strong>Subsequent intervals:</strong> Values are scheduled at fixed intervals from the first scheduled time</li>
     *   <li><strong>Drift compensation:</strong> Uses absolute scheduled times so processing delays are not added to later schedules</li>
     *   <li><strong>Thread blocking:</strong> The consuming thread sleeps until the next scheduled time if it is still in the future</li>
     * </ul>
     * Actual emission can be late because of thread scheduling, system load, or wall-clock adjustments;
     * emitted values are the scheduled epoch-millisecond timestamps.
     *
     * <p><b>Interruption:</b> each wait is uninterruptible ({@link N#sleepUninterruptibly(long)}): an interrupt does not
     * end the wait or the traversal, and the thread's interrupt status is restored after the wait. To make a
     * traversal cancellable, add {@code takeWhile(t -> !Thread.currentThread().isInterrupted())}, which stops within
     * one interval after the interrupt, or bound it with {@link #limit(long)}. Closing the stream from another thread
     * does not stop a traversal that is in progress.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Emit every 5 seconds after 2 second delay
     * LongStream.interval(2, 5, TimeUnit.SECONDS)
     *     .limit(3)
     *     .forEach(timestamp -> System.out.println("Tick: " + timestamp));
     *
     * // Emit every 100 milliseconds immediately
     * LongStream.interval(0, 100, TimeUnit.MILLISECONDS)
     *     .limit(10)
     *     .map(t -> System.currentTimeMillis() - t) // maps to the actual delay
     *     .forEach(delay -> System.out.println("Delay: " + delay + "ms"));
     * }</pre>
     *
     * <p><strong>Thread safety:</strong> This stream is designed for single-threaded consumption.
     * Multiple threads consuming the same stream may lead to unpredictable timing behavior.</p>
     *
     * <p><strong>Resource management:</strong> Since this creates an infinite stream, always use operations
     * like {@link #limit(long)} or conditions that will terminate the stream to prevent infinite loops.</p>
     *
     * <p><strong>Performance considerations:</strong></p>
     * <ul>
     *   <li>Each emission blocks the consuming thread until the scheduled time</li>
     *   <li>Very short intervals may impact performance due to frequent sleeping/waking</li>
     *   <li>Very short intervals and system load can make actual emission later than its scheduled timestamp</li>
     * </ul>
     *
     * @param delay the initial delay before the first emission
     * @param interval the time interval between subsequent emissions; both values are converted to whole
     *                 milliseconds and any sub-millisecond remainder is truncated (for example
     *                 {@code 1999 MICROSECONDS} schedules emissions 1 ms apart)
     * @param unit the time unit for both delay and interval parameters
     * @return an infinite LongStream that emits timestamp values at the specified intervals
     * @throws IllegalArgumentException if {@code delay} is negative, {@code interval} is not positive, {@code unit} is {@code null}, or a positive
     *         interval is shorter than one millisecond after conversion.
     * @see #interval(long)
     * @see #interval(long, long)
     * @see N#sleepUninterruptibly(long)
     * @see System#currentTimeMillis()
     */
    @Beta
    public static LongStream interval(final long delay, final long interval, final TimeUnit unit) throws IllegalArgumentException {
        final long intervalInMillis = checkedIntervalMillis(delay, interval, unit);
        return intervalMillis(unit.toMillis(delay), intervalInMillis);
    }

    // Check time arguments before a Stream.interval callback, without converting or validating them twice.
    static long checkedIntervalMillis(final long delay, final long interval, final TimeUnit unit) {
        N.checkArgNotNegative(delay, cs.delay);
        N.checkArgPositive(interval, cs.interval);
        N.checkArgNotNull(unit, cs.unit);

        final long intervalInMillis = unit.toMillis(interval);

        if (intervalInMillis <= 0) {
            throw new IllegalArgumentException("'interval' converts to zero milliseconds: " + interval + " " + unit);
        }

        return intervalInMillis;
    }

    static LongStream intervalMillis(final long delayInMillis, final long intervalInMillis) {
        return of(new LongIteratorEx() {
            private long nextTime = addDelay(System.currentTimeMillis(), delayInMillis);

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public long nextLong() {
                final long now = System.currentTimeMillis();

                if (now < nextTime) {
                    N.sleepUninterruptibly(nextTime - now);
                }

                final long ret = nextTime;

                nextTime = addDelay(nextTime, intervalInMillis);
                return ret;
            }

            private static long addDelay(final long time, final long millis) {
                return time > Long.MAX_VALUE - millis ? Long.MAX_VALUE : time + millis;
            }
        });
    }

    /**
     * Returns a stream that calls {@code next} for each element while {@code hasNext} returns {@code true}.
     * Once {@code hasNext} returns {@code false}, the stream remains exhausted.
     *
     * <p>When iterating manually, a successful {@code hasNext} check is kept until {@code next}
     * produces a value. A retry after a transient failure invokes only {@code next}. Avoid retrying
     * a supplier that may already have consumed its input before throwing.
     *
     * <p>Recursively consuming the same iterator from either callback throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Read values from an external source with a condition
     * AtomicLong counter = new AtomicLong(0);
     * LongStream.iterate(() -> counter.get() < 5, () -> counter.getAndIncrement())
     *     .toArray();   // returns [0L, 1L, 2L, 3L, 4L]
     *
     * // Empty stream when hasNext returns false immediately
     * LongStream.iterate(() -> false, () -> 42L)
     *     .toArray();   // returns []
     *
     * // Generate values with external termination
     * AtomicLong src = new AtomicLong(10L);
     * LongStream.iterate(() -> src.get() > 0, () -> src.getAndDecrement())
     *     .toArray();   // returns [10L, 9L, 8L, 7L, 6L, 5L, 4L, 3L, 2L, 1L]
     * }</pre>
     *
     * @param hasNext a supplier that determines whether to produce another element
     * @param next the supplier of successive elements
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code next} is {@code null}.
     * @see Stream#iterate(BooleanSupplier, Supplier)
     */
    public static LongStream iterate(final BooleanSupplier hasNext, final LongSupplier next) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(next, cs.next);

        return of(LongIterator.generate(hasNext, next));
    }

    /**
     * Returns a stream that checks {@code hasNext} before producing each element.
     * The first element is {@code init}. Each subsequent element is the result of applying
     * {@code f} to the preceding element. Once {@code hasNext} returns {@code false}, the stream remains exhausted.
     *
     * <p>When iterating manually, a failed call to {@code f} can be retried with the same previous
     * value. The successful {@code hasNext} check is kept until that step produces a value.
     *
     * <p>Recursively consuming the same iterator from either callback throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate values with external termination condition
     * AtomicLong counter = new AtomicLong(5);
     * LongStream.iterate(0L, () -> counter.getAndDecrement() > 0, n -> n + 1)
     *     .toArray();   // returns [0L, 1L, 2L, 3L, 4L] (5 iterations)
     *
     * // Empty stream when BooleanSupplier returns false immediately
     * LongStream.iterate(10L, () -> false, n -> n * 2)
     *     .toArray();   // returns []
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext a supplier that determines whether to produce another element
     * @param f a function that computes the next candidate from the preceding value
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, BooleanSupplier, java.util.function.UnaryOperator)
     */
    public static LongStream iterate(final long init, final BooleanSupplier hasNext, final LongUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return of(LongIterator.generate(hasNext, new LongSupplier() {
            private long value = init;
            private boolean first = true;

            @Override
            public long getAsLong() {
                if (first) {
                    first = false;
                } else {
                    value = f.applyAsLong(value);
                }
                return value;
            }
        }));
    }

    /**
     * Returns a stream that tests {@code init} and each successive value produced by {@code f}.
     * The first candidate that fails {@code hasNext} is excluded. Once {@code hasNext} returns {@code false}, the stream remains exhausted.
     *
     * <p>This method is useful for generating sequences where the termination condition depends on the
     * value itself, such as mathematical series, countdowns, or converging sequences. The predicate is
     * evaluated on each generated value before it is emitted, allowing for dynamic termination.
     * The stream is unbounded if the predicate never returns {@code false}.
     *
     * <p><b>Iteration Behavior:</b>
     * <ul>
     *   <li>The initial value is tested with the predicate first</li>
     *   <li>If the predicate returns {@code true}, the value is emitted and the function is applied</li>
     *   <li>The process continues until the predicate returns {@code false}</li>
     *   <li>The value that fails the predicate is NOT included in the stream</li>
     * </ul>
     *
     * <p>When iterating manually, a retry after a transient predicate failure tests the same
     * candidate again. If {@code f} throws, a retry applies it to the same previous value.
     *
     * <p>A recursive read of the same iterator from the predicate or step function throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate powers of 2 less than 100
     * LongStream.iterate(1L, n -> n < 100, n -> n * 2)
     *     .toArray();   // returns [1L, 2L, 4L, 8L, 16L, 32L, 64L]
     *
     * // Countdown from 10 to 1
     * LongStream.iterate(10L, n -> n > 0, n -> n - 1)
     *     .forEach(System.out::println);   // prints 10, 9, 8, ..., 1
     *
     * // Generate sequence with custom termination
     * LongStream.iterate(100L, n -> n >= 10, n -> n / 2)
     *     .toArray();   // returns [100L, 50L, 25L, 12L]
     *
     * // Empty stream when initial value fails predicate
     * LongStream.iterate(100L, n -> n < 50, n -> n * 2)
     *     .count();   // returns 0
     *
     * // Collatz conjecture sequence
     * long start = 27L;
     * LongStream.iterate(start, n -> n != 1, n -> n % 2 == 0 ? n / 2 : 3 * n + 1)
     *     .forEach(System.out::println);   // prints the Collatz values before the terminal 1
     * }</pre>
     *
     * <p><b>Comparison with alternatives:</b>
     * <pre>{@code
     * // Using iterate with predicate (concise, declarative)
     * LongStream.iterate(1L, n -> n < 10, n -> n * 2).toArray();
     *
     * // Using infinite iterate + takeWhile (similar but different)
     * LongStream.iterate(1L, n -> n * 2).takeWhile(n -> n < 10).toArray();
     *
     * // Using iterate with BooleanSupplier (when you need external state)
     * AtomicLong counter = new AtomicLong(0);
     * LongStream.iterate(() -> counter.get() < 5, () -> counter.getAndIncrement());
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext a predicate that tests each candidate before it is emitted
     * @param f a function that computes the next candidate from the preceding value
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see #iterate(long, LongUnaryOperator)
     * @see #iterate(BooleanSupplier, LongSupplier)
     * @see #takeWhile(LongPredicate)
     * @see java.util.stream.LongStream#iterate(long, java.util.function.LongPredicate, java.util.function.LongUnaryOperator)
     */
    public static LongStream iterate(final long init, final LongPredicate hasNext, final LongUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        final class ConditionalIterator extends LongIteratorEx {
            private LongPredicate condition;
            private LongUnaryOperator step;
            private long candidate;
            private byte state = UNTESTED;

            ConditionalIterator(final long seed, final LongPredicate condition, final LongUnaryOperator step) {
                candidate = seed;
                this.condition = condition;
                this.step = step;
            }

            @Override
            public boolean hasNext() {
                // A failed step needs its predecessor. A failed test needs the untested candidate.
                if (state == UNBUFFERED) {
                    state = SELECTING;
                    try {
                        candidate = step.applyAsLong(candidate);
                    } catch (final Throwable failure) {
                        state = UNBUFFERED;
                        throw failure;
                    }
                } else if (state == UNTESTED) {
                    state = SELECTING;
                } else {
                    checkSelection(state == SELECTING);
                    return state == BUFFERED;
                }

                try {
                    if (condition.test(candidate)) {
                        state = BUFFERED;
                        return true;
                    }

                    condition = null;
                    step = null;
                    state = EXHAUSTED;
                    return false;
                } catch (final Throwable failure) {
                    state = UNTESTED;
                    throw failure;
                }
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return candidate;
            }
        }

        return new IteratorLongStream(new ConditionalIterator(init, hasNext, f));
    }

    /**
     * Returns an infinite stream starting with {@code init}. Each subsequent element is
     * the result of applying {@code f} to the preceding element.
     *
     * <p>The stream is infinite by nature and will continue to generate values indefinitely unless
     * limited by operations such as {@link #limit(long)}, {@link #takeWhile(LongPredicate)}, or
     * short-circuiting terminal operations. Always ensure you have a termination condition to prevent
     * infinite loops.
     *
     * <p>This method is ideal for generating mathematical sequences, iterative calculations, or
     * any scenario where each value depends on the previous one according to a fixed rule.
     *
     * <p>Calling this iterator's {@code nextLong()} from {@code f} throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate first 10 powers of 2
     * LongStream.iterate(1L, n -> n * 2)
     *     .limit(10)
     *     .toArray();   // returns [1L, 2L, 4L, 8L, 16L, 32L, 64L, 128L, 256L, 512L]
     *
     * // Generate arithmetic sequence
     * LongStream.iterate(5L, n -> n + 3)
     *     .limit(5)
     *     .toArray();   // returns [5L, 8L, 11L, 14L, 17L]
     *
     * // Generate factorial sequence
     * long[] factorials = LongStream.iterate(1L, n -> n + 1)
     *     .limit(10)
     *     .map(n -> {
     *         long fact = 1;
     *         for (long i = 2; i <= n; i++) fact *= i;
     *         return fact;
     *     })
     *     .toArray();
     *
     * // Find first value in sequence satisfying a condition
     * OptionalLong firstOver1000 = LongStream.iterate(1L, n -> n * 3)
     *     .filter(n -> n > 1000)
     *     .findFirst();   // returns OptionalLong[2187L]
     *
     * // Generate with conditional termination using takeWhile
     * LongStream.iterate(2L, n -> n * 2)
     *     .takeWhile(n -> n < 1000)
     *     .toArray();   // returns [2L, 4L, 8L, 16L, 32L, 64L, 128L, 256L, 512L]
     *
     * // Constant sequence (identity function)
     * LongStream.iterate(42L, n -> n)
     *     .limit(5)
     *     .toArray();   // returns [42L, 42L, 42L, 42L, 42L]
     * }</pre>
     *
     * <p><b>Warning:</b> Never consume this stream without a limiting operation:
     * <pre>{@code
     * // DON'T DO THIS - will run forever!
     * // LongStream.iterate(0L, n -> n + 1).forEach(System.out::println);
     *
     * // DO THIS instead:
     * LongStream.iterate(0L, n -> n + 1).limit(100).forEach(System.out::println);
     * }</pre>
     *
     * <p><b>Comparison with alternatives:</b>
     * <pre>{@code
     * // Infinite iterate (simple, state is in the value)
     * LongStream.iterate(1L, n -> n * 2).limit(10);
     *
     * // Iterate with predicate (terminates automatically)
     * LongStream.iterate(1L, n -> n < 1024, n -> n * 2);
     *
     * // Generate (when values don't depend on previous)
     * Random random = new Random(42);
     * LongStream.generate(() -> random.nextLong()).limit(10);
     *
     * // Range (for simple sequences)
     * LongStream.range(0L, 10L);
     * }</pre>
     *
     * @param init the initial value
     * @param f a function that computes the next candidate from the preceding value
     * @return an infinite stream of the generated elements
     * @throws IllegalArgumentException if {@code f} is {@code null}
     * @see #iterate(long, LongPredicate, LongUnaryOperator)
     * @see #generate(LongSupplier)
     * @see #limit(long)
     * @see #takeWhile(LongPredicate)
     * @see java.util.stream.LongStream#iterate(long, java.util.function.LongUnaryOperator)
     */
    public static LongStream iterate(final long init, final LongUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(f, cs.f);

        return new IteratorLongStream(new LongIteratorEx() {
            private long cur = init;
            // The seed is already available. Only later reads need a call to the step function.
            private byte state = BUFFERED;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public long nextLong() {
                if (state == UNBUFFERED) {
                    state = SELECTING;
                    try {
                        cur = f.applyAsLong(cur);
                    } finally {
                        state = UNBUFFERED;
                    }
                } else {
                    checkSelection(state == SELECTING);
                    state = UNBUFFERED;
                }

                return cur;
            }
        });
    }

    /**
     * Returns an infinite stream that obtains each element from {@code s} on demand.
     * Use {@link #limit(long)} or a short-circuiting operation to bound traversal.
     *
     * <p>The supplier is invoked to generate each element of the stream on-demand. Unlike
     * {@link #iterate(long, LongUnaryOperator)}, where each value depends on the previous one,
     * {@code generate} produces values independently. This makes it suitable for random values,
     * constant values, or values that depend on external state.
     *
     * <p>The stream is infinite by nature and will continue to generate values indefinitely.
     * Always use a limiting operation such as {@link #limit(long)}, {@link #takeWhile(LongPredicate)},
     * or a short-circuiting terminal operation to prevent infinite loops.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate 10 random long values
     * Random random = new Random();
     * LongStream.generate(random::nextLong)
     *     .limit(10)
     *     .toArray();
     *
     * // Generate constant value stream
     * LongStream.generate(() -> 42L)
     *     .limit(5)
     *     .toArray();   // returns [42L, 42L, 42L, 42L, 42L]
     *
     * // Generate timestamps
     * LongStream.generate(System::currentTimeMillis)
     *     .limit(3)
     *     .forEach(System.out::println);   // prints current timestamps
     *
     * // Generate random non-negative longs in range
     * LongStream.generate(() -> random.nextLong(100))
     *     .limit(20)
     *     .toArray();   // 20 random values between 0 and 99
     *
     * // Generate with external state (counter)
     * AtomicLong counter = new AtomicLong(0);
     * LongStream.generate(counter::getAndIncrement)
     *     .limit(10)
     *     .toArray();   // returns [0L, 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L]
     *
     * // Generate values from a collection cyclically
     * long[] values = {10L, 20L, 30L};
     * AtomicInteger index = new AtomicInteger(0);
     * LongStream.generate(() -> values[index.getAndIncrement() % values.length])
     *     .limit(8)
     *     .toArray();   // returns [10L, 20L, 30L, 10L, 20L, 30L, 10L, 20L]
     *
     * // Generate Gaussian distributed values
     * LongStream.generate(() -> (long) (random.nextGaussian() * 100))
     *     .limit(1000)
     *     .toArray();
     * }</pre>
     *
     * <p><b>Warning:</b> Never consume this stream without a limiting operation:
     * <pre>{@code
     * // DON'T DO THIS - will run forever!
     * // LongStream.generate(() -> 42L).forEach(System.out::println);
     *
     * // DO THIS instead:
     * LongStream.generate(() -> 42L).limit(100).forEach(System.out::println);
     * }</pre>
     *
     * <p><b>Comparison with alternatives:</b>
     * <pre>{@code
     * // Generate (for independent values or external state)
     * Random random = new Random(42);
     * LongStream.generate(random::nextLong).limit(10);
     *
     * // Iterate (when each value depends on previous)
     * LongStream.iterate(1L, n -> n * 2).limit(10);
     *
     * // Random (built-in random generator)
     * LongStream.random().limit(10);
     *
     * // Repeat (for constant values)
     * LongStream.repeat(42L, 10);
     * }</pre>
     *
     * <p><b>Thread Safety:</b> If the supplier accesses mutable state, ensure proper synchronization
     * for thread safety, especially when using parallel streams.
     *
     * @param s the supplier of successive elements
     * @return an infinite stream of the supplied elements
     * @throws IllegalArgumentException if {@code s} is {@code null}
     * @see #iterate(long, LongUnaryOperator)
     * @see #random()
     * @see #repeat(long, long)
     * @see java.util.stream.LongStream#generate(java.util.function.LongSupplier)
     */
    public static LongStream generate(final LongSupplier s) throws IllegalArgumentException {
        N.checkArgNotNull(s, cs.s);

        return new IteratorLongStream(new LongIteratorEx() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public long nextLong() {
                return s.getAsLong();
            }
        });
    }

    /**
     * Returns a stream that traverses the supplied arrays in order, one at a time.
     * This is a static factory method that creates a sequential stream by concatenating
     * all provided arrays in the order they are specified.
     *
     * <p>The resulting stream contains all elements from the first array, followed by all elements
     * from the second array, and so on. Empty or {@code null} arrays are handled gracefully. If all arrays
     * are empty or the varargs parameter is empty, an empty stream is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate multiple arrays
     * long[] arr1 = {1L, 2L, 3L};
     * long[] arr2 = {4L, 5L, 6L};
     * long[] arr3 = {7L, 8L, 9L};
     * LongStream.concat(arr1, arr2, arr3)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L]
     *
     * // Concatenate with empty arrays
     * LongStream.concat(new long[]{1L, 2L}, new long[]{}, new long[]{3L})
     *     .toArray();   // returns [1L, 2L, 3L]
     *
     * // Combine header, body, and footer
     * long[] header = {0L};
     * long[] data = {10L, 20L, 30L};
     * long[] footer = {-1L};
     * LongStream.concat(header, data, footer)
     *     .sum();   // returns 59L
     *
     * // Single array
     * LongStream.concat(new long[]{1L, 2L, 3L})
     *     .count();   // returns 3
     *
     * // Concatenate generated arrays
     * long[] evens = {2L, 4L, 6L};
     * long[] odds = {1L, 3L, 5L};
     * LongStream.concat(evens, odds)
     *     .sorted()
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L, 6L]
     * }</pre>
     *
     * @param a the arrays of longs to concatenate; may be empty or contain empty arrays.
     *        The arrays are not copied. Each row is selected when traversal reaches it.
     * @return a LongStream containing all the longs from the input arrays in order, or an empty stream if no arrays provided
     * @see #concat(LongStream...)
     * @see #concat(List)
     */
    @SafeVarargs
    public static LongStream concat(final long[]... a) {
        // No of(a[0]) shortcut for a single row (review 2026-11-26): rows are read when they are traversed, as in
        // r148, so a row replaced in the outer array before traversal is the one returned.
        if (N.isEmpty(a)) {
            return empty();
        }

        // A constructor argument avoids retaining the caller's outer array in a synthetic
        // field. Once the last row is selected, only that row is needed.
        final class Rows extends LongIteratorEx {
            private long[][] rows;
            private long[] current;
            private int next;
            private int cursor;
            private int length;

            Rows(final long[][] rows) {
                this.rows = rows;
            }

            @Override
            public boolean hasNext() {
                return cursor < length || nextRow();
            }

            private boolean nextRow() {
                while (rows != null) {
                    final long[] row = rows[next++];
                    if (next == rows.length) {
                        rows = null;
                    }

                    if (row != null && row.length > 0) {
                        current = row;
                        cursor = 0;
                        length = row.length;
                        return true;
                    }
                }

                // Release the final row on the first end probe, as in IteratorEx.of(array).
                current = null;
                return false;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (cursor >= length && !nextRow()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return current[cursor++];
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                long remaining = n;

                while (remaining > 0 && hasNext()) {
                    final int step = length - cursor;
                    if (remaining < step) {
                        cursor += (int) remaining;
                        return;
                    }

                    cursor = length;
                    remaining -= step;
                }

                if (cursor == length && rows == null) {
                    current = null;
                }
            }

            private long remainingCount() {
                long size = length - cursor;
                if (rows != null) {
                    for (int i = next; i < rows.length; i++) {
                        size += N.len(rows[i]);
                    }
                }

                return size;
            }

            @Override
            long remainingForCount() {
                return remainingCount();
            }

            private void finish() {
                rows = null;
                current = null;
                cursor = length;
            }

            @Override
            public long count() {
                final long result = remainingCount();
                finish();
                return result;
            }

            @Override
            public long[] toArray() {
                final long total = remainingCount();
                if (total > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + total);
                }

                final long[] result = total == 0 ? N.EMPTY_LONG_ARRAY : new long[(int) total];
                int pos = length - cursor;

                if (pos > 0) {
                    System.arraycopy(current, cursor, result, 0, pos);
                }

                if (rows != null) {
                    for (int i = next; i < rows.length; i++) {
                        final long[] row = rows[i];
                        if (row != null && row.length > 0) {
                            System.arraycopy(row, 0, result, pos, row.length);
                            pos += row.length;
                        }
                    }
                }

                finish();
                return result;
            }

            @Override
            public LongList toList() {
                return LongList.of(toArray());
            }
        }

        return of(new Rows(a));
    }

    /**
     * Returns a stream that traverses the supplied iterators in order, one at a time.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter1 = LongIterator.of(1L, 2L, 3L);
     * LongIterator iter2 = LongIterator.of(4L, 5L);
     * LongStream.concat(iter1, iter2)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L]
     *
     * // Null iterator treated as empty
     * LongStream.concat((LongIterator) null, LongIterator.of(10L, 20L))
     *     .toArray();   // returns [10L, 20L]
     *
     * // Single iterator
     * LongStream.concat(LongIterator.of(7L))
     *     .toArray();   // returns [7L]
     * }</pre>
     *
     * @param a the LongIterators to concatenate ({@code null} iterators are treated as empty)
     * @return a LongStream containing all the longs from the input iterators in order
     * @see Stream#concat(Iterator[])
     */
    @SafeVarargs
    public static LongStream concat(final LongIterator... a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        return concatIterators(Array.asList(a));
    }

    /**
     * Returns a stream that traverses the supplied streams in order, one at a time.
     *
     * <p>The resulting stream will automatically close all input streams when it is closed.
     * As each input stream is exhausted during iteration, it is immediately closed before moving to the next stream
     * (the last one included). A failure thrown while closing an exhausted input
     * is thrown by the resulting stream's iteration, so a terminal operation ends there; a manual traversal that
     * catches it and continues goes on with the next input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream stream1 = LongStream.of(1L, 2L, 3L);
     * LongStream stream2 = LongStream.of(4L, 5L);
     * LongStream.concat(stream1, stream2)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L]
     *
     * // Single stream
     * LongStream.concat(LongStream.of(10L, 20L))
     *     .toArray();   // returns [10L, 20L]
     *
     * // Empty stream in concatenation
     * LongStream.concat(LongStream.empty(), LongStream.of(5L))
     *     .toArray();   // returns [5L]
     * }</pre>
     *
     * @param a the LongStreams to concatenate ({@code null} streams are treated as empty)
     * @return a LongStream containing all the longs from the input streams in order
     * @see Stream#concat(Stream[])
     */
    @SafeVarargs
    public static LongStream concat(final LongStream... a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        return concat(Array.asList(a));
    }

    /**
     * Returns a stream that traverses the supplied arrays in order, one at a time.
     *
     * <p>For an ordinary list, this method obtains the iterator immediately. Avoid structural changes
     * until traversal finishes. They may affect the result or cause a {@code ConcurrentModificationException}.
     * A list created by {@link java.util.Collections#nCopies(int, Object)} can be traversed by indexing the
     * repeated array directly. Changes to array contents remain visible in either case.
     *
     * <p>A list iterator that recursively reads this stream while fetching a row gets an {@code IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<long[]> arrays = Arrays.asList(new long[]{1L, 2L}, new long[]{3L, 4L, 5L});
     * LongStream.concat(arrays)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L]
     *
     * // Empty list returns empty stream
     * LongStream.concat(Collections.<long[]> emptyList())
     *     .count();   // returns 0
     *
     * // List with empty arrays
     * List<long[]> withEmpty = Arrays.asList(new long[]{1L}, new long[0], new long[]{2L});
     * LongStream.concat(withEmpty)
     *     .toArray();   // returns [1L, 2L]
     * }</pre>
     *
     * @param c the list of long arrays to concatenate ({@code null} arrays are treated as empty)
     * @return a LongStream containing all the longs from the input arrays in order
     * @see #concat(long[]...)
     */
    @Beta
    public static LongStream concat(final List<long[]> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        final List<?> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            final Object row = copies.getFirst();
            if (row == null) {
                return empty();
            }
            if (row instanceof long[] values) {
                if (values.length == 0) {
                    return empty();
                }

                return new IteratorLongStream(new ArrayLongStream.ArrayCycleIterator(values, 0, values.length, copies.size()));
            }
        }

        final ArrayChunks<long[]> chunks = new ArrayChunks<>(c, a -> a.length);

        return of(new LongIteratorEx() {
            @Override
            public boolean hasNext() {
                return chunks.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (!chunks.hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return chunks.current[chunks.cursor++];
            }

            @Override
            public void advance(final long n) {
                chunks.advance(n, null);
            }

            @Override
            void advanceResumably(final long n, final long[] left) {
                chunks.advance(n, left);
            }

            @Override
            public long count() {
                return chunks.count();
            }

            @Override
            public LongList toList() {
                if (!chunks.hasNext()) {
                    return new LongList();
                }

                final int size = chunks.stableSize();
                if (size >= 0) {
                    final long[] result = new long[size];
                    int offset = chunks.current.length - chunks.cursor;
                    System.arraycopy(chunks.current, chunks.cursor, result, 0, offset);
                    chunks.discardRow();

                    for (long[] next = chunks.nextRow(); next != null; next = chunks.nextRow()) {
                        if (next.length == 1) {
                            result[offset++] = next[0];
                        } else {
                            System.arraycopy(next, 0, result, offset, next.length);
                            offset += next.length;
                        }
                    }

                    return LongList.of(result);
                }

                final LongList values = LongList.of(Arrays.copyOfRange(chunks.current, chunks.cursor, chunks.current.length));
                chunks.discardRow();

                for (long[] next = chunks.nextRow(); next != null; next = chunks.nextRow()) {
                    checkedArraySize((long) values.size() + next.length);
                    values.addAll(next);
                }

                return values;
            }
        });
    }

    /**
     * Returns a stream that traverses the supplied streams in order, one at a time.
     * The collection's membership and encounter order are snapshotted when this method is called.
     * The snapshot stores one reference per run for {@link java.util.Collections#nCopies(int, Object) nCopies}
     * and {@link com.landawn.abacus.util.Multiset Multiset}. A repeated stream still fails when opened after its first close.
     * Closing the returned stream closes every snapshotted input stream.
     *
     * <p>As each input stream is exhausted during iteration, it is immediately closed before moving to the next stream
     * (the last one included). A failure thrown while closing an exhausted input
     * is thrown by the resulting stream's iteration, so a terminal operation ends there; a manual traversal that
     * catches it and continues goes on with the next input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<LongStream> streams = Arrays.asList(
     *     LongStream.of(1L, 2L),
     *     LongStream.of(3L, 4L),
     *     LongStream.of(5L)
     * );
     * LongStream.concat(streams)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L]
     *
     * // Empty collection returns empty stream
     * LongStream.concat(Collections.<LongStream> emptyList())
     *     .count();   // returns 0
     *
     * // Collection with empty stream
     * List<LongStream> withEmpty = Arrays.asList(LongStream.empty(), LongStream.of(10L));
     * LongStream.concat(withEmpty)
     *     .toArray();   // returns [10L]
     * }</pre>
     *
     * @param streams the collection of LongStreams to concatenate; {@code null} elements are treated as empty streams
     * @return a LongStream containing all the longs from the input streams in order
     * @see Stream#concat(Collection)
     */
    public static LongStream concat(final Collection<? extends LongStream> streams) {
        if (N.isEmpty(streams)) {
            return empty();
        }

        final ConcatSources<LongStream> sources = new ConcatSources<>(streams);
        final class ConcatIterator extends LongIteratorEx implements Concatenated {
            private ConcatCursor<LongStream, LongIteratorEx> owner;

            ConcatIterator(final ConcatSources<LongStream> inputs) {
                owner = new ConcatCursor<>(inputs, LongStream::iteratorForPipeline);
            }

            @Override
            public ConcatCursor<?, ?> cursor() {
                return owner;
            }

            @Override
            public boolean hasNext() {
                final ConcatCursor<LongStream, LongIteratorEx> state = owner;
                return state != null && state.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                final ConcatCursor<LongStream, LongIteratorEx> state = owner;
                if (state == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                return state.nextInput().input.nextLong();
            }

            @Override
            public long count() {
                final ConcatCursor<LongStream, LongIteratorEx> state = owner;
                long result = 0;
                while (state != null && state.hasNext()) {
                    final ConcatCursor<LongStream, LongIteratorEx> leaf = state.nextInput();
                    // A known size allows bulk counting without omitting any source callbacks.
                    if (leaf.input.remainingForCount() >= 0) {
                        result = Math.addExact(result, leaf.input.count());
                    } else {
                        leaf.input.nextLong();
                        result = Math.incrementExact(result);
                    }
                }
                return result;
            }

            @Override
            public LongList toList() {
                final ConcatCursor<LongStream, LongIteratorEx> state = owner;
                LongList result = null;
                while (state != null && state.hasNext()) {
                    final ConcatCursor<LongStream, LongIteratorEx> leaf = state.nextInput();

                    if (leaf.source instanceof ArrayLongStream) {
                        final long[] part = leaf.input.toArray();
                        if (result == null) {
                            result = LongList.of(part);
                        } else {
                            result.addAll(part);
                        }
                    } else {
                        if (result == null) {
                            result = new LongList();
                        }
                        result.add(leaf.input.nextLong());
                    }
                }
                return result == null ? new LongList() : result;
            }

            @Override
            public void closeResource() {
                // Detach the whole path. A buffered producer may still hold its local cursor.
                final ConcatCursor<LongStream, LongIteratorEx> state = owner;
                if (state != null) {
                    state.closed = true;
                    owner = null;
                }
            }
        }

        final ConcatIterator concatIter = new ConcatIterator(sources);
        return new IteratorLongStream(concatIter).onClose(concatIter::closeResource).onClose(newCloseHandler(sources));
    }

    /**
     * Returns a stream that traverses the supplied iterators in order, one at a time.
     *
     * <p>The collection's membership and encounter order are snapshotted when this method is called, so later
     * changes to the collection are not seen by the returned stream. Snapshotting does not traverse the supplied
     * iterators or modify the supplied collection.
     * Each occurrence of a repeated iterator continues from the same cursor position.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<LongIterator> iters = Arrays.asList(
     *     LongIterator.of(1L, 2L),
     *     LongIterator.of(3L, 4L)
     * );
     * LongStream.concatIterators(iters)
     *     .toArray();   // returns [1L, 2L, 3L, 4L]
     *
     * // Empty collection returns empty stream
     * LongStream.concatIterators(Collections.emptyList())
     *     .count();   // returns 0
     *
     * // Collection with null iterator
     * List<LongIterator> withNull = Arrays.asList(null, LongIterator.of(5L));
     * LongStream.concatIterators(withNull)
     *     .toArray();   // returns [5L]
     * }</pre>
     *
     * @param longIterators the collection of LongIterators to concatenate ({@code null} iterators are treated as empty)
     * @return a LongStream containing all the longs from the input iterators in order
     * @see Stream#concatIterators(Collection)
     */
    @Beta
    public static LongStream concatIterators(final Collection<? extends LongIterator> longIterators) {
        if (N.isEmpty(longIterators)) {
            return empty();
        }

        final BorrowedIterators<LongIterator> inputs = new BorrowedIterators<>(longIterators);
        return new IteratorLongStream(new LongIteratorEx() {
            @Override
            public boolean hasNext() {
                return inputs.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                return inputs.nextInput().nextLong();
            }
        });
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] a = {1L, 2L, 3L};
     * long[] b = {4L, 5L};
     * LongStream.zip(a, b, (x, y) -> x + y)
     *       .toLongList();   // returns [5L, 7L]
     * }</pre>
     *
     * @param a the first long array ({@code null} is treated as empty)
     * @param b the second long array ({@code null} is treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     */
    public static LongStream zip(final long[] a, final long[] b, final LongBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) || N.isEmpty(b)) {
            return empty();
        }

        return new IteratorLongStream(new LongIteratorEx() {
            private final int len = N.min(N.len(a), N.len(b));
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int idx = cursor++;
                return zipFunction.applyAsLong(a[idx], b[idx]);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextLong() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public LongList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final long[] result = new long[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return LongList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextLong();
                }

                return LongList.of(result);
            }
        });
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] a = {1L, 2L, 3L};
     * long[] b = {4L, 5L};
     * long[] c = {7L, 8L};
     * LongStream.zip(a, b, c, (x, y, z) -> x + y + z)
     *       .toLongList();   // returns [12L, 15L]
     * }</pre>
     *
     * @param a the first long array ({@code null} is treated as empty)
     * @param b the second long array ({@code null} is treated as empty)
     * @param c the third long array ({@code null} is treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     */
    public static LongStream zip(final long[] a, final long[] b, final long[] c, final LongTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) || N.isEmpty(b) || N.isEmpty(c)) {
            return empty();
        }

        return new IteratorLongStream(new LongIteratorEx() {
            private final int len = N.min(N.len(a), N.len(b), N.len(c));
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int idx = cursor++;
                return zipFunction.applyAsLong(a[idx], b[idx], c[idx]);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextLong() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public LongList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final long[] result = new long[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return LongList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextLong();
                }

                return LongList.of(result);
            }
        });
    }

    /**
     * Combines pairs of {@code long} values in iterator order using {@code zipFunction}.
     * Stops when an input cannot complete the next row. A {@code null} iterator is empty.
     *
     * <p>When the same iterator occurs more than once, its columns draw successive values. A call to
     * {@code hasNext()} may consume an incomplete final group from that iterator. Distinct iterators
     * must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator a = LongIterator.of(1L, 2L, 3L);
     * LongIterator b = LongIterator.of(4L, 5L);
     * LongStream.zip(a, b, (x, y) -> x * y)
     *       .toLongList();   // returns [4L, 10L]
     * }</pre>
     *
     * <p>When iterating manually, if a later input throws, a retry keeps the values already read for that
     * pair. An exception from the zip function consumes the complete pair.
     * Once any input reports its end, the iterator stops probing all inputs.
     * Recursively probing or reading the result iterator from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first long iterator. Can be {@code null} (treated as empty)
     * @param b the second long iterator. Can be {@code null} (treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     */
    public static LongStream zip(final LongIterator a, final LongIterator b, final LongBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor arguments avoid retaining exhausted inputs in synthetic capture fields.
        class ZipIterator extends LongIteratorEx {
            private LongIterator iterA;
            private LongIterator iterB;
            private byte state;
            private byte filled;
            private long valueA;

            ZipIterator(final LongIterator iterA, final LongIterator iterB) {
                final ZipInputs<LongIterator> shared = ZipInputs.aliases(iterA, iterB, null, false, StreamBase::zipLongColumn);
                this.iterA = shared == null ? (iterA == null ? LongIterator.empty() : iterA) : shared.first();
                this.iterB = shared == null ? (iterB == null ? LongIterator.empty() : iterB) : shared.second();
            }

            @Override
            public boolean hasNext() {
                if (state != UNBUFFERED) {
                    checkSelection(state == SELECTING);
                    return state == BUFFERED;
                }

                state = SELECTING;
                try {
                    if ((filled >= 1 || iterA.hasNext()) && iterB.hasNext()) {
                        state = BUFFERED;
                        return true;
                    }
                } catch (final Throwable e) { // NOSONAR
                    state = UNBUFFERED;
                    throw e;
                }

                state = EXHAUSTED;
                iterA = null;
                iterB = null;
                return false;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final long valueB;
                state = SELECTING;
                try {
                    if (filled == 0) {
                        valueA = iterA.nextLong();
                        filled = 1;
                    }

                    valueB = iterB.nextLong();
                } finally {
                    state = UNBUFFERED;
                }

                // Only input failures leave the tuple pending. A failing zip function consumes it.
                filled = 0;
                return zipFunction.applyAsLong(valueA, valueB);
            }
        }

        return new IteratorLongStream(new ZipIterator(a, b));
    }

    /**
     * Combines triples of {@code long} values in iterator order using {@code zipFunction}.
     * Stops when an input cannot complete the next row. A {@code null} iterator is empty.
     *
     * <p>When the same iterator occurs more than once, its columns draw successive values. A call to
     * {@code hasNext()} may consume an incomplete final group from that iterator. Distinct iterators
     * must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator a = LongIterator.of(1L, 2L, 3L);
     * LongIterator b = LongIterator.of(4L, 5L);
     * LongIterator c = LongIterator.of(7L, 8L);
     * LongStream.zip(a, b, c, (x, y, z) -> x + y + z)
     *       .toLongList();   // returns [12L, 15L]
     * }</pre>
     *
     * <p>When iterating manually, if a later input throws, a retry keeps the values already read for that
     * triple. An exception from the zip function consumes the complete triple.
     * Once any input reports its end, the iterator stops probing all inputs.
     * Recursively probing or reading the result iterator from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first long iterator. Can be {@code null} (treated as empty)
     * @param b the second long iterator. Can be {@code null} (treated as empty)
     * @param c the third long iterator. Can be {@code null} (treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     */
    public static LongStream zip(final LongIterator a, final LongIterator b, final LongIterator c, final LongTernaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor arguments avoid retaining exhausted inputs in synthetic capture fields.
        class ZipIterator extends LongIteratorEx {
            private LongIterator iterA;
            private LongIterator iterB;
            private LongIterator iterC;
            private byte state;
            private byte filled;
            private long valueA;
            private long valueB;

            ZipIterator(final LongIterator iterA, final LongIterator iterB, final LongIterator iterC) {
                final ZipInputs<LongIterator> shared = iterA == null || iterB == null || iterC == null ? null
                        : ZipInputs.aliases(iterA, iterB, iterC, false, StreamBase::zipLongColumn);
                this.iterA = shared == null ? (iterA == null ? LongIterator.empty() : iterA) : shared.first();
                this.iterB = shared == null ? (iterB == null ? LongIterator.empty() : iterB) : shared.second();
                this.iterC = shared == null ? (iterC == null ? LongIterator.empty() : iterC) : shared.third();
            }

            @Override
            public boolean hasNext() {
                if (state != UNBUFFERED) {
                    checkSelection(state == SELECTING);
                    return state == BUFFERED;
                }

                state = SELECTING;
                try {
                    if ((filled >= 1 || iterA.hasNext()) && (filled >= 2 || iterB.hasNext()) && iterC.hasNext()) {
                        state = BUFFERED;
                        return true;
                    }
                } catch (final Throwable e) { // NOSONAR
                    state = UNBUFFERED;
                    throw e;
                }

                state = EXHAUSTED;
                iterA = null;
                iterB = null;
                iterC = null;
                return false;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final long valueC;
                state = SELECTING;
                try {
                    if (filled == 0) {
                        valueA = iterA.nextLong();
                        filled = 1;
                    }

                    if (filled == 1) {
                        valueB = iterB.nextLong();
                        filled = 2;
                    }

                    valueC = iterC.nextLong();
                } finally {
                    state = UNBUFFERED;
                }

                // Only input failures leave the tuple pending. A failing zip function consumes it.
                filled = 0;
                return zipFunction.applyAsLong(valueA, valueB, valueC);
            }
        }

        return new IteratorLongStream(new ZipIterator(a, b, c));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     * Closing the result closes the input streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream a = LongStream.of(1L, 2L, 3L);
     * LongStream b = LongStream.of(10L, 20L);
     * LongStream.zip(a, b, (x, y) -> x + y)
     *       .toLongList();   // returns [11L, 22L]
     * }</pre>
     *
     * @param a the first LongStream ({@code null} is treated as an empty stream)
     * @param b the second LongStream ({@code null} is treated as an empty stream)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     */
    public static LongStream zip(final LongStream a, final LongStream b, final LongBinaryOperator zipFunction)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b), (ia, ib) -> zip(ia, ib, zipFunction).onClose(newCloseHandler(a, b)));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     * Closing the result closes the input streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream a = LongStream.of(1L, 2L, 3L);
     * LongStream b = LongStream.of(4L, 5L);
     * LongStream c = LongStream.of(7L, 8L);
     * LongStream.zip(a, b, c, (x, y, z) -> x * y * z)
     *       .toLongList();   // returns [28L, 80L]
     * }</pre>
     *
     * @param a the first LongStream ({@code null} is treated as an empty stream)
     * @param b the second LongStream ({@code null} is treated as an empty stream)
     * @param c the third LongStream ({@code null} is treated as an empty stream)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     */
    public static LongStream zip(final LongStream a, final LongStream b, final LongStream c, final LongTernaryOperator zipFunction)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, c, () -> iterate(a), () -> iterate(b), () -> iterate(c),
                (ia, ib, ic) -> zip(ia, ib, ic, zipFunction).onClose(newCloseHandler(Array.asList(a, b, c))));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p>The operation stops when any stream runs out of values. No default values are used
     * for the shorter streams. The zip function receives an array containing one element from each stream.
     * The resulting stream will automatically close all input streams when it is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<LongStream> streams = Arrays.asList(
     *     LongStream.of(1L, 2L, 3L),
     *     LongStream.of(4L, 5L),
     *     LongStream.of(7L, 8L)
     * );
     * LongStream.zip(streams, values -> LongStream.of(values).sum())
     *       .toLongList();   // returns [12L, 15L]
     * }</pre>
     *
     * <p><b>Note:</b> This overload boxes each combined value: {@code zipFunction} returns a boxed
     * {@link Long} which is then unboxed back to {@code long}. For performance-critical paths prefer
     * the typed two-stream / three-stream overloads (which use {@link LongBinaryOperator} /
     * {@link LongTernaryOperator} and avoid boxing).
     *
     * @param streams the collection of long streams to zip; its contents are snapshotted, and {@code null} streams are treated as empty
     * @param zipFunction the function to combine arrays of values from the streams; it must not return {@code null}
     * @return a stream of combined values. Empty if the collection is empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if there are more than {@code Integer.MAX_VALUE - 8} columns or any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     */
    public static LongStream zip(final Collection<? extends LongStream> streams, final LongNFunction<Long> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        //noinspection resource
        return Stream.zip(streams, zipFunction).mapToLong(UNBOX_ZIP_RESULT);
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] a = {1L, 2L, 3L};
     * long[] b = {4L, 5L};
     * LongStream.zip(a, b, 0L, 10L, (x, y) -> x + y)
     *       .toLongList();   // returns [5L, 7L, 13L]
     * }</pre>
     *
     * <p>A pair on which {@code zipFunction} throws is consumed: a retried {@code next()} returns the following pair.
     *
     * @param a the first long array ({@code null} is treated as empty)
     * @param b the second long array ({@code null} is treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     */
    public static LongStream zip(final long[] a, final long[] b, final long valueForNoneA, final long valueForNoneB, final LongBinaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) && N.isEmpty(b)) {
            return empty();
        }

        return new IteratorLongStream(new LongIteratorEx() {
            private final int aLen = N.len(a), bLen = N.len(b), len = N.max(aLen, bLen);
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-12-04 coordinator (from G21): the cursor moves first, so a pair on which zipFunction
                // throws is dropped, as in every other zip of Stream and Seq (it used to be retried by the next call).
                final int idx = cursor++;

                return zipFunction.applyAsLong(idx < aLen ? a[idx] : valueForNoneA, idx < bLen ? b[idx] : valueForNoneB);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextLong() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public LongList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final long[] result = new long[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return LongList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextLong();
                }

                return LongList.of(result);
            }
        });
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] a = {1L, 2L, 3L};
     * long[] b = {4L, 5L};
     * long[] c = {7L};
     * LongStream.zip(a, b, c, 0L, 10L, 20L, (x, y, z) -> x + y + z)
     *       .toLongList();   // returns [12L, 27L, 33L]
     * }</pre>
     *
     * <p>A triple on which {@code zipFunction} throws is consumed: a retried {@code next()} returns the following triple.
     *
     * @param a the first long array ({@code null} is treated as empty)
     * @param b the second long array ({@code null} is treated as empty)
     * @param c the third long array ({@code null} is treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     */
    public static LongStream zip(final long[] a, final long[] b, final long[] c, final long valueForNoneA, final long valueForNoneB, final long valueForNoneC,
            final LongTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) && N.isEmpty(b) && N.isEmpty(c)) {
            return empty();
        }

        return new IteratorLongStream(new LongIteratorEx() {
            private final int aLen = N.len(a), bLen = N.len(b), cLen = N.len(c), len = N.max(aLen, bLen, cLen);
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-12-04 coordinator (from G21): the cursor moves first, so a triple on which zipFunction
                // throws is dropped, as in every other zip of Stream and Seq (it used to be retried by the next call).
                final int idx = cursor++;

                return zipFunction.applyAsLong(idx < aLen ? a[idx] : valueForNoneA, idx < bLen ? b[idx] : valueForNoneB, idx < cLen ? c[idx] : valueForNoneC);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextLong() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public LongList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final long[] result = new long[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return LongList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextLong();
                }

                return LongList.of(result);
            }
        });
    }

    /**
     * Combines pairs of {@code long} values in iterator order using {@code zipFunction}.
     * Uses each column's default for missing values until all inputs end. A {@code null} iterator is empty.
     *
     * <p>Repeated columns draw successive values from the same iterator and share its first end signal.
     * Distinct iterators must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator a = LongIterator.of(1L, 2L, 3L);
     * LongIterator b = LongIterator.of(4L, 5L);
     * LongStream.zip(a, b, 0L, 10L, (x, y) -> x + y)
     *       .toLongList();   // returns [5L, 7L, 13L]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current pair are kept: the next call completes that pair from the failed input on,
     * so no element is lost and the later pairs are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining input drains. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first long iterator, may be {@code null} (treated as empty)
     * @param b the second long iterator, may be {@code null} (treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     */
    public static LongStream zip(final LongIterator a, final LongIterator b, final long valueForNoneA, final long valueForNoneB,
            final LongBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor parameters avoid hidden captures that would retain each input after its field is cleared.
        class ZipIterator extends LongIteratorEx {
            private LongIterator iterA;
            private LongIterator iterB;
            private boolean reading;

            ZipIterator(final LongIterator iterA, final LongIterator iterB) {
                final ZipInputs<LongIterator> shared = ZipInputs.aliases(iterA, iterB, null, true, StreamBase::zipLongColumn);
                this.iterA = shared == null ? iterA : shared.first();
                this.iterB = shared == null ? iterB : shared.second();
            }

            // Stop polling a finished input while the others drain. A thrown probe leaves the input available for retry.
            private boolean hasA() {
                if (iterA != null && iterA.hasNext()) {
                    return true;
                }
                iterA = null;
                return false;
            }

            private boolean hasB() {
                if (iterB != null && iterB.hasNext()) {
                    return true;
                }
                iterB = null;
                return false;
            }

            @Override
            public boolean hasNext() {
                checkSelection(reading);
                reading = true;
                try {
                    return hasA() || hasB();
                } finally {
                    reading = false;
                }
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                checkSelection(reading);
                final long nextA;
                final long nextB;

                // Only a successfully read input needs to be replayed after a later failure.
                reading = true;
                try {
                    nextA = hasA() ? iterA.nextLong() : valueForNoneA;

                    try {
                        nextB = hasB() ? iterB.nextLong() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        if (iterA != null) {
                            pushBackA(nextA);
                        }
                        throw e;
                    }

                    if (iterA == null && iterB == null) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                } finally {
                    reading = false;
                }

                return zipFunction.applyAsLong(nextA, nextB);
            }

            // Puts the element read from iterA for a pair that a failure of iterB interrupted back in front of iterA:
            // the next call reads it again.
            private void pushBackA(final long element) {
                final LongIterator input = iterA;

                iterA = new LongIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public long nextLong() {
                        iterA = input;
                        return element;
                    }
                };
            }
        }

        return new IteratorLongStream(new ZipIterator(a, b));
    }

    /**
     * Combines triples of {@code long} values in iterator order using {@code zipFunction}.
     * Uses each column's default for missing values until all inputs end. A {@code null} iterator is empty.
     *
     * <p>Repeated columns draw successive values from the same iterator and share its first end signal.
     * Distinct iterators must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator a = LongIterator.of(1L, 2L, 3L);
     * LongIterator b = LongIterator.of(4L, 5L);
     * LongIterator c = LongIterator.of(7L);
     * LongStream.zip(a, b, c, 0L, 10L, 20L, (x, y, z) -> x + y + z)
     *       .toLongList();   // returns [12L, 27L, 33L]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current triple are kept: the next call completes that triple from the failed input
     * on, so no element is lost and the later triples are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining inputs drain. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first long iterator, may be {@code null} (treated as empty)
     * @param b the second long iterator, may be {@code null} (treated as empty)
     * @param c the third long iterator, may be {@code null} (treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     */
    public static LongStream zip(final LongIterator a, final LongIterator b, final LongIterator c, final long valueForNoneA, final long valueForNoneB,
            final long valueForNoneC, final LongTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor parameters avoid hidden captures that would retain each input after its field is cleared.
        class ZipIterator extends LongIteratorEx {
            private LongIterator iterA;
            private LongIterator iterB;
            private LongIterator iterC;
            private boolean reading;

            ZipIterator(final LongIterator iterA, final LongIterator iterB, final LongIterator iterC) {
                final ZipInputs<LongIterator> shared = ZipInputs.aliases(iterA, iterB, iterC, true, StreamBase::zipLongColumn);
                this.iterA = shared == null ? iterA : shared.first();
                this.iterB = shared == null ? iterB : shared.second();
                this.iterC = shared == null ? iterC : shared.third();
            }

            // Stop polling a finished input while the others drain. A thrown probe leaves the input available for retry.
            private boolean hasA() {
                if (iterA != null && iterA.hasNext()) {
                    return true;
                }
                iterA = null;
                return false;
            }

            private boolean hasB() {
                if (iterB != null && iterB.hasNext()) {
                    return true;
                }
                iterB = null;
                return false;
            }

            private boolean hasC() {
                if (iterC != null && iterC.hasNext()) {
                    return true;
                }
                iterC = null;
                return false;
            }

            @Override
            public boolean hasNext() {
                checkSelection(reading);
                reading = true;
                try {
                    return hasA() || hasB() || hasC();
                } finally {
                    reading = false;
                }
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                checkSelection(reading);
                final long nextA;
                final long nextB;
                final long nextC;

                // Only a successfully read input needs to be replayed after a later failure.
                reading = true;
                try {
                    nextA = hasA() ? iterA.nextLong() : valueForNoneA;

                    try {
                        nextB = hasB() ? iterB.nextLong() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        if (iterA != null) {
                            pushBackA(nextA);
                        }
                        throw e;
                    }

                    try {
                        nextC = hasC() ? iterC.nextLong() : valueForNoneC;
                    } catch (final Throwable e) { // NOSONAR
                        if (iterA != null) {
                            pushBackA(nextA);
                        }
                        if (iterB != null) {
                            pushBackB(nextB);
                        }
                        throw e;
                    }

                    if (iterA == null && iterB == null && iterC == null) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                } finally {
                    reading = false;
                }

                return zipFunction.applyAsLong(nextA, nextB, nextC);
            }

            // Puts the element read from iterA for a triple that a failure of iterB or iterC interrupted back in front of iterA:
            // the next call reads it again.
            private void pushBackA(final long element) {
                final LongIterator input = iterA;

                iterA = new LongIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public long nextLong() {
                        iterA = input;
                        return element;
                    }
                };
            }

            // Puts the element read from iterB for a triple that a failure of iterC interrupted back in front of iterB:
            // the next call reads it again.
            private void pushBackB(final long element) {
                final LongIterator input = iterB;

                iterB = new LongIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public long nextLong() {
                        iterB = input;
                        return element;
                    }
                };
            }
        }

        return new IteratorLongStream(new ZipIterator(a, b, c));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     * Closing the result closes the input streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream a = LongStream.of(1L, 2L, 3L);
     * LongStream b = LongStream.of(4L, 5L);
     * LongStream.zip(a, b, 0L, 10L, (x, y) -> x + y)
     *       .toLongList();   // returns [5L, 7L, 13L]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current pair are kept: the next call completes that pair from the failed input on,
     * so no element is lost and the later pairs are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining input drains. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first long stream ({@code null} is treated as an empty stream)
     * @param b the second long stream ({@code null} is treated as an empty stream)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of combined values that will close the input streams when closed
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     */
    public static LongStream zip(final LongStream a, final LongStream b, final long valueForNoneA, final long valueForNoneB,
            final LongBinaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b),
                (ia, ib) -> zip(ia, ib, valueForNoneA, valueForNoneB, zipFunction).onClose(newCloseHandler(a, b)));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     * Closing the result closes the input streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream a = LongStream.of(1L, 2L, 3L);
     * LongStream b = LongStream.of(4L, 5L);
     * LongStream c = LongStream.of(7L);
     * LongStream.zip(a, b, c, 0L, 10L, 20L, (x, y, z) -> x + y + z)
     *       .toLongList();   // returns [12L, 27L, 33L]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current triple are kept: the next call completes that triple from the failed input
     * on, so no element is lost and the later triples are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining inputs drain. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first long stream ({@code null} is treated as an empty stream)
     * @param b the second long stream ({@code null} is treated as an empty stream)
     * @param c the third long stream ({@code null} is treated as an empty stream)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of combined values that will close the input streams when closed
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     */
    public static LongStream zip(final LongStream a, final LongStream b, final LongStream c, final long valueForNoneA, final long valueForNoneB,
            final long valueForNoneC, final LongTernaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, c, () -> iterate(a), () -> iterate(b), () -> iterate(c),
                (ia, ib, ic) -> zip(ia, ib, ic, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction).onClose(newCloseHandler(Array.asList(a, b, c))));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p>The operation continues until all streams are exhausted. When one stream runs out of values,
     * the corresponding default value from valuesForNone is used for that stream.
     * The zip function receives an array containing one element from each stream.
     * The returned stream will handle closing of all input streams when it is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<LongStream> streams = Arrays.asList(
     *     LongStream.of(1L, 2L, 3L),
     *     LongStream.of(4L, 5L),
     *     LongStream.of(7L)
     * );
     * long[] defaults = {0L, 10L, 20L};
     * LongStream.zip(streams, defaults, values -> LongStream.of(values).sum())
     *       .toLongList();   // returns [12L, 27L, 33L]
     * }</pre>
     *
     * <p><b>Note:</b> This overload boxes each combined value: {@code zipFunction} returns a boxed
     * {@link Long} which is then unboxed back to {@code long}. For performance-critical paths prefer
     * the typed two-stream / three-stream overloads (which use {@link LongBinaryOperator} /
     * {@link LongTernaryOperator} and avoid boxing).
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current tuple are kept: the next call completes that tuple from the failed input
     * on, so no element is lost and the later tuples are not shifted.</p>
     *
     * @param streams the collection of long streams to zip; its contents are snapshotted, and {@code null} streams are treated as empty
     * @param valuesForNone array of default values, must have same size as streams collection.
     *        It is copied when this method is called; later changes to it are not seen
     * @param zipFunction the function to combine arrays of values from the streams; it must not return {@code null}
     * @return a stream of combined values that will close all input streams when closed
     * @throws IllegalArgumentException if the size of valuesForNone doesn't match the size of streams collection, or if
     *         {@code zipFunction} is {@code null}.
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if there are more than {@code Integer.MAX_VALUE - 8} columns or any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     */
    public static LongStream zip(final Collection<? extends LongStream> streams, final long[] valuesForNone, final LongNFunction<Long> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        //noinspection resource
        return Stream.zip(streams, valuesForNone, zipFunction).mapToLong(UNBOX_ZIP_RESULT);
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two sorted arrays maintaining sort order
     * long[] a = {1L, 3L, 5L};
     * long[] b = {2L, 4L, 6L};
     * LongStream.merge(a, b, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L, 6L]
     *
     * // Always take from first array
     * LongStream.merge(new long[]{10L, 20L}, new long[]{15L, 25L},
     *         (x, y) -> MergeResult.TAKE_FIRST)
     *     .toArray();   // returns [10L, 20L, 15L, 25L]
     *
     * // Empty first array
     * LongStream.merge(new long[]{}, new long[]{5L, 10L},
     *         (x, y) -> MergeResult.TAKE_FIRST)
     *     .toArray();   // returns [5L, 10L]
     *
     * // Empty second array
     * LongStream.merge(new long[]{5L, 10L}, new long[]{},
     *         (x, y) -> MergeResult.TAKE_FIRST)
     *     .toArray();   // returns [5L, 10L]
     * }</pre>
     *
     * @param a the first long array ({@code null} is treated as empty)
     * @param b the second long array ({@code null} is treated as empty)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a LongStream containing the merged elements from the two input arrays
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Object[], Object[], BiFunction)
     */
    public static LongStream merge(final long[] a, final long[] b, final LongBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        if (N.isEmpty(a)) {
            return of(b);
        } else if (N.isEmpty(b)) {
            return of(a);
        }

        return new IteratorLongStream(new LongIteratorEx() {
            private final int lenA = a.length;
            private final int lenB = b.length;
            private int cursorA = 0;
            private int cursorB = 0;

            @Override
            public boolean hasNext() {
                return cursorA < lenA || cursorB < lenB;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (cursorA < lenA) {
                    if (cursorB >= lenB) {
                        return a[cursorA++];
                    }

                    final long aVal = a[cursorA];
                    final long bVal = b[cursorB];

                    // Re-check bounds after nextSelector.apply(...), which may re-entrantly advance or drain this iterator.
                    if (N.requireNonNull(nextSelector.apply(aVal, bVal), "nextSelector returned null") == MergeResult.TAKE_FIRST) {
                        return cursorA < lenA ? a[cursorA++] : aVal;
                    } else {
                        return cursorB < lenB ? b[cursorB++] : bVal;
                    }
                } else if (cursorB < lenB) {
                    return b[cursorB++];
                } else {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
            }

            @Override
            public long count() {
                long result = 0;
                while (cursorA < lenA && cursorB < lenB) {
                    nextLong();
                    result++;
                }

                // No selector runs on the remaining suffix. Use the current cursors after any nested reads.
                result += lenA - cursorA;
                result += lenB - cursorB;
                cursorA = lenA;
                cursorB = lenB;
                return result;
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextLong() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public LongList toList() {
                final long remaining = (long) (lenA - cursorA) + (lenB - cursorB);

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final long[] result = new long[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    if (!hasNext()) {
                        return LongList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextLong();
                }

                return LongList.of(result);
            }
        });
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] a = {1L, 5L, 9L};
     * long[] b = {2L, 6L, 10L};
     * long[] c = {3L, 7L, 11L};
     * LongStream.merge(a, b, c, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns sorted merge [1L, 2L, 3L, 5L, 6L, 7L, 9L, 10L, 11L]
     *
     * // One empty array
     * LongStream.merge(new long[]{1L}, new long[]{}, new long[]{2L},
     *         (x, y) -> MergeResult.TAKE_FIRST)
     *     .count();   // returns 2
     * }</pre>
     *
     * @param a the first long array ({@code null} is treated as empty)
     * @param b the second long array ({@code null} is treated as empty)
     * @param c the third long array ({@code null} is treated as empty)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a LongStream containing the merged elements from the three input arrays
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Object[], Object[], Object[], BiFunction)
     */
    public static LongStream merge(final long[] a, final long[] b, final long[] c, final LongBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        //noinspection resource
        return merge(merge(a, b, nextSelector).iteratorEx(), LongIteratorEx.of(c), nextSelector);
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p>A failed comparison leaves both values pending for a retry by a manual iterator.
     * A source or selector that recursively advances the same merged iterator receives
     * an {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator a = LongIterator.of(1L, 3L, 5L);
     * LongIterator b = LongIterator.of(2L, 4L, 6L);
     * LongStream.merge(a, b, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L, 6L]
     *
     * // Null iterator treated as empty
     * LongStream.merge(null, LongIterator.of(10L, 20L),
     *         (x, y) -> MergeResult.TAKE_FIRST)
     *     .toArray();   // returns [10L, 20L]
     * }</pre>
     *
     * @param a the first LongIterator ({@code null} is treated as an empty iterator)
     * @param b the second LongIterator ({@code null} is treated as an empty iterator)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a LongStream containing the merged elements from the two input iterators
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, BiFunction)
     */
    public static LongStream merge(final LongIterator a, final LongIterator b, final LongBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return new IteratorLongStream(new MergeIterator(a, b, nextSelector));
    }

    private static final class MergeIterator extends LongIteratorEx {
        private LongIterator iterA;
        private LongIterator iterB;
        private LongBiFunction<MergeResult> selector;
        private long nextA;
        private long nextB;
        private boolean hasNextA;
        private boolean hasNextB;
        private boolean reading;

        MergeIterator(final LongIterator iterA, final LongIterator iterB, final LongBiFunction<MergeResult> selector) {
            this.iterA = iterA;
            this.iterB = iterB;
            this.selector = selector;
        }

        // Once a source ends its subtree and the selector are no longer needed.
        private boolean availableA() {
            if (iterA != null && iterA.hasNext()) {
                return true;
            }
            iterA = null;
            selector = null;
            return false;
        }

        private boolean availableB() {
            if (iterB != null && iterB.hasNext()) {
                return true;
            }
            iterB = null;
            selector = null;
            return false;
        }

        @Override
        public boolean hasNext() {
            if (hasNextA || hasNextB) {
                return true;
            }
            checkSelection(reading);
            reading = true;
            try {
                return availableA() || availableB();
            } finally {
                reading = false;
            }
        }

        @Override
        public long nextLong() throws NoSuchElementException {
            // Mark each head pending before probing the other input. A failed comparison
            // retries both heads, and a recursive read cannot take the selected one twice.
            checkSelection(reading);
            reading = true;
            try {
                if (!hasNextA && availableA()) {
                    nextA = iterA.nextLong();
                    hasNextA = true;
                }
                if (!hasNextB && availableB()) {
                    nextB = iterB.nextLong();
                    hasNextB = true;
                }

                if (hasNextA && (!hasNextB || N.requireNonNull(selector.apply(nextA, nextB), "nextSelector returned null") == MergeResult.TAKE_FIRST)) {
                    hasNextA = false;
                    return nextA;
                }
                if (hasNextB) {
                    hasNextB = false;
                    return nextB;
                }
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            } finally {
                reading = false;
            }
        }
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator a = LongIterator.of(1L, 4L);
     * LongIterator b = LongIterator.of(2L, 5L);
     * LongIterator c = LongIterator.of(3L, 6L);
     * LongStream.merge(a, b, c, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L, 6L]
     * }</pre>
     *
     * @param a the first LongIterator ({@code null} is treated as an empty iterator)
     * @param b the second LongIterator ({@code null} is treated as an empty iterator)
     * @param c the third LongIterator ({@code null} is treated as an empty iterator)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a LongStream containing the merged elements from the three input iterators
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, Iterator, BiFunction)
     */
    public static LongStream merge(final LongIterator a, final LongIterator b, final LongIterator c, final LongBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        //noinspection resource
        return merge(merge(a, b, nextSelector).iteratorEx(), c, nextSelector);
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     * The input streams will be closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream s1 = LongStream.of(1L, 3L, 5L);
     * LongStream s2 = LongStream.of(2L, 4L, 6L);
     * LongStream.merge(s1, s2, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L, 6L]
     *
     * // Always prefer second stream
     * LongStream.merge(LongStream.of(10L), LongStream.of(20L),
     *         (x, y) -> MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [20L, 10L]
     * }</pre>
     *
     * @param a the first LongStream ({@code null} is treated as an empty stream)
     * @param b the second LongStream ({@code null} is treated as an empty stream)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a LongStream containing the merged elements from the two input streams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Stream, Stream, BiFunction)
     */
    public static LongStream merge(final LongStream a, final LongStream b, final LongBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b), (ia, ib) -> merge(ia, ib, nextSelector).onClose(newCloseHandler(a, b)));
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     * The input streams will be closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongStream s1 = LongStream.of(1L, 5L, 9L);
     * LongStream s2 = LongStream.of(2L, 6L, 10L);
     * LongStream s3 = LongStream.of(3L, 7L, 11L);
     * LongStream.merge(s1, s2, s3, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1L, 2L, 3L, 5L, 6L, 7L, 9L, 10L, 11L]
     * }</pre>
     *
     * @param a the first LongStream ({@code null} is treated as an empty stream)
     * @param b the second LongStream ({@code null} is treated as an empty stream)
     * @param c the third LongStream ({@code null} is treated as an empty stream)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a LongStream containing the merged elements from the three input streams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Stream, Stream, Stream, BiFunction)
     */
    public static LongStream merge(final LongStream a, final LongStream b, final LongStream c, final LongBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return merge(merge(a, b, nextSelector), c, nextSelector);
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p>The streams are merged lazily as a balanced tree of pairwise merges of <i>adjacent</i> streams, so each
     * element passes through about {@code log2(k)} selector calls for {@code k} streams (when more than one stream is
     * supplied, the tree is built and every stream is opened when this method is called; a single stream is returned as-is).
     * All streams should provide elements in pre-sorted order
     * according to the same ordering that the nextSelector function expects; for a {@code nextSelector} that returns
     * {@code TAKE_FIRST} on ties, elements it treats as equal keep their source order, and the result is the same as
     * merging the streams one after another from left to right.
     *
     * <p>Closing the result closes all inputs. The collection must remain stable during construction.
     * If fetching a source fails, the sources already obtained are closed. If an input is already
     * closed, only its predecessors are closed. In either case the original failure is rethrown
     * with distinct cleanup failures suppressed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<LongStream> streams = Arrays.asList(
     *     LongStream.of(1L, 4L, 7L),
     *     LongStream.of(2L, 5L, 8L),
     *     LongStream.of(3L, 6L, 9L)
     * );
     * LongStream.merge(streams, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L]
     *
     * // Empty collection returns empty stream
     * LongStream.merge(Collections.emptyList(),
     *         (x, y) -> MergeResult.TAKE_FIRST)
     *     .count();   // returns 0
     * }</pre>
     *
     * @param streams the collection of LongStream instances to merge; a {@code null} collection and {@code null} elements are treated as empty
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a LongStream containing the merged elements from the input LongStreams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code streams} contains more than one stream and any of them is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Collection, BiFunction)
     */
    public static LongStream merge(final Collection<? extends LongStream> streams, final LongBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        final LongStream result = StreamBase.<LongStream> mergeBalanced(streams, (left, right) -> merge(left, right, nextSelector));
        return result == null ? empty() : result;
    }

    /**
     * Provides access to the static factories of {@link LongStream} through the name
     * {@code LongStreamEx}, for example {@code LongStreamEx.empty()}. This class declares
     * no additional operations. Its private constructor prevents external subclassing.
     */
    public abstract static class LongStreamEx extends LongStream {
        private LongStreamEx(final boolean sorted, final Collection<LocalRunnable> closeHandlers) { //NOSONAR
            super(sorted, closeHandlers);
            // Factory class.
        }
    }
}
