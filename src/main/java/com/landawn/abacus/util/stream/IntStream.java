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

import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.IntSummaryStatistics;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.PrimitiveIterator;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.BinaryOperator;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.IntBinaryOperator;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;
import java.util.function.IntToDoubleFunction;
import java.util.function.IntToLongFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.ObjIntConsumer;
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
import com.landawn.abacus.util.Fn.FI;
import com.landawn.abacus.util.IndexedInt;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.InternalUtil.ConcatSources;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Percentage;
import com.landawn.abacus.util.PrimitiveList;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.function.IntBiFunction;
import com.landawn.abacus.util.function.IntBiPredicate;
import com.landawn.abacus.util.function.IntMapMultiConsumer;
import com.landawn.abacus.util.function.IntNFunction;
import com.landawn.abacus.util.function.IntTernaryOperator;
import com.landawn.abacus.util.function.IntToByteFunction;
import com.landawn.abacus.util.function.IntToCharFunction;
import com.landawn.abacus.util.function.IntToFloatFunction;
import com.landawn.abacus.util.function.IntToShortFunction;
import com.landawn.abacus.util.function.IntTriPredicate;
import com.landawn.abacus.util.function.ObjIntFunction;
import com.landawn.abacus.util.function.ToIntFunction;

/**
 * A stream of primitive {@code int} values.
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
 * <h2>Working with {@code int} values</h2>
 * <p><b>Set operations:</b> {@code intersection(Collection)} and {@code difference(Collection)} accept any
 * {@code Collection<?>} and compare each element as a boxed {@code Integer} using {@code equals}, so a collection of
 * another box type silently matches nothing: {@code IntStream.of(1, 2).intersection(List.of(1L, 2L))} (a {@code List<Long>}) is empty.
 *
 * <h2>Usage examples</h2>
 * <pre>{@code
 * // Basic integer stream operations
 * IntStream.of(1, 2, 3, 4, 5)
 *     .filter(i -> i > 2)  // keeps values > 2
 *     .map(i -> i * 2)     // doubles each value
 *     .sum();              // sum is 24
 *
 * // Range-based operations
 * IntStream.range(1, 101)       // creates numbers 1 to 100
 *     .filter(i -> i % 2 == 0)  // keeps even numbers only
 *     .limit(10)                // keeps first 10 even numbers
 *     .toArray();               // [2, 4, 6, 8, 10, 12, 14, 16, 18, 20]
 *
 * // Statistical operations
 * IntSummaryStatistics stats = IntStream.of(42, -1, 85)
 *     .filter(score -> score >= 0)  // filters valid scores
 *     .summaryStatistics();         // gets min, max, avg, count
 *
 * // Parallel processing for large datasets
 * long result = IntStream.range(1, 1_000_000)
 *     .parallel()                    // uses parallel processing
 *     .filter(i -> i % 2 == 0)       // keeps even numbers
 *     .mapToLong(i -> (long) i * i)  // squares in long precision
 *     .sum();                        // sums the squares
 *
 * // Integration with other stream types
 * DoubleStream averages = IntStream.of(42, 56, 85)
 *     .mapToDouble(i -> i / 100.0)  // maps to percentages
 *     .filter(d -> d > 0.5);        // keeps values > 50%
 * }</pre>
 *
 * <p><b>Integer-Specific Operations:</b>
 * <ul>
 *   <li>{@code filter(IntPredicate)} - Filter integers based on conditions</li>
 *   <li>{@code map(IntUnaryOperator)} - Transform integer values</li>
 *   <li>{@code reduce(IntBinaryOperator)} - Reduce to single integer value</li>
 *   <li>{@code sum()}, {@code average()}, {@code min()}, {@code max()} - Mathematical aggregations</li>
 *   <li>{@code range()}, {@code rangeClosed()} - Generate integer sequences</li>
 *   <li>{@code mapToLong()}, {@code mapToDouble()}, {@code mapToObj()} - Convert to other stream types</li>
 *   <li>{@code boxed()} - Convert to Stream&lt;Integer&gt;</li>
 * </ul>
 *
 * <p><b>abacus {@code IntStream} vs. {@link java.util.stream.IntStream JDK IntStream} &mdash; how they differ:</b>
 * This {@code IntStream} mirrors the JDK's {@link java.util.stream.IntStream} (the same lazy, single-use,
 * primitive-{@code int} pipeline) but adds a much larger operation set and a few behavioral differences,
 * paralleling the relationship between the abacus and JDK object {@link Stream}s:
 *
 * <table border="1">
 *   <caption>abacus {@code IntStream} compared with {@code java.util.stream.IntStream}</caption>
 *   <tr><th>Aspect</th><th>abacus {@code IntStream}</th><th>JDK {@code java.util.stream.IntStream}</th></tr>
 *   <tr>
 *     <td>Operation set</td>
 *     <td>Much larger &mdash; e.g. {@code takeWhile}/{@code dropWhile} (independent of the JDK version),
 *         {@code collapse}, {@code scan}, {@code step}, {@code zipWith}/{@code mergeWith}, plus convenient
 *         terminals and {@link IntList} conversions.</td>
 *     <td>The standard, smaller set defined by {@code java.util.stream}.</td>
 *   </tr>
 *   <tr>
 *     <td>Companion primitive streams</td>
 *     <td>One of a full family: {@link ByteStream}, {@link CharStream}, {@link ShortStream}, {@code IntStream},
 *         {@link LongStream}, {@link FloatStream}, {@link DoubleStream}.</td>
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
 *   <caption>How selected {@code IntStream} operations differ from JDK</caption>
 *   <thead>
 *     <tr><th>Operation</th><th>Behavior difference</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr>
 *       <td>{@code min}/{@code max}/{@code reduce}/{@code findFirst}/{@code findAny}/{@code average}</td>
 *       <td><b><i>abacus</i></b>: returns {@code u.OptionalInt} (and {@code u.OptionalDouble} for {@code average()}) &middot; &#9888;&#65039; <b><i>JDK</i></b>: returns {@code java.util.OptionalInt}/{@code OptionalDouble}</td>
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
 *           {@code IntStream.of(array).parallel(4).map(x -> x).toArray()} may return the elements in a different order),
 *           and parallel {@code collect}/{@code reduce} need commutative functions; the {@code mergeFunction} of
 *           {@code toMap} and the downstream collector of {@code groupTo} receive the values of a key in an unspecified
 *           order. Sort the result or stay sequential when order matters &middot; &#9888;&#65039; <b><i>JDK</i></b>:
 *           ordered parallel streams preserve encounter order for such operations.</td>
 *     </tr>
 *     <tr>
 *       <td>{@code sum()}</td>
 *       <td><b><i>abacus</i></b>: accumulates in a {@code long} and throws {@link ArithmeticException} if the total
 *           does not fit an {@code int}: {@code IntStream.of(Integer.MAX_VALUE, 1).sum()} throws &middot; &#9888;&#65039;
 *           <b><i>JDK</i></b>: {@code IntStream.sum()} wraps around silently and returns {@code -2147483648} for the
 *           same input. Use {@code asLongStream().sum()} when the total may exceed the {@code int} range.</td>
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
 *       <td><b><i>abacus</i></b>: returns an extended {@code IntIterator} (and is deprecated) that does not auto-close the stream &middot; &#9888;&#65039; <b><i>JDK</i></b>: returns a {@code java.util.PrimitiveIterator.OfInt}</td>
 *     </tr>
 *   </tbody>
 * </table>
 *
 * <p><b>Prefer the abacus {@code IntStream} when:</b> you want the expanded operation set, the additional
 * primitive stream types, automatic closing of I/O-backed pipelines, or tight interop with the abacus
 * {@link Stream} / {@link IntList} ecosystem.
 *
 * <p><b>Prefer the JDK {@link java.util.stream.IntStream} when:</b> you want to avoid an extra dependency,
 * or the surrounding code is standardized on {@code java.util.stream} and must exchange JDK stream types
 * across its API boundaries.
 *
 * <p>The two convert directly: {@link #from(java.util.stream.IntStream)} wraps a JDK {@code IntStream} and
 * {@link #toJdkStream()} returns one, while {@link #boxed()}, {@link #asLongStream()} and
 * {@link #asDoubleStream()} bridge to the object and wider primitive streams.
 *
 * @see BaseStream
 * @see Stream
 * @see EntryStream
 * @see ByteStream
 * @see CharStream
 * @see ShortStream
 * @see LongStream
 * @see FloatStream
 * @see DoubleStream
 * @see IntIterator
 * @see IntList
 * @see IntSummaryStatistics
 * @see java.util.stream.IntStream
 * @see OptionalInt
 *
 * @see <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/stream/package-summary.html">Java Stream API</a>
 * @see <a href="https://gee.cs.oswego.edu/dl/html/StreamParallelGuidance.html">When to use parallel streams</a>
 */
@LazyEvaluation
public abstract class IntStream extends StreamBase<Integer, int[], IntPredicate, IntConsumer, OptionalInt, IndexedInt, IntIterator, IntStream> {

    // Unboxes the result of an N-ary zip function; a null result is a bug in the function, not a 0 value,
    // so it is rejected (house rule: a function returning null -> NullPointerException).
    private static final ToIntFunction<Integer> UNBOX_ZIP_RESULT = r -> N.requireNonNull(r, "zipFunction returned null");

    IntStream(final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, null, closeHandlers);
    }

    /**
     * Returns a stream of the elements that match {@code predicate}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(1, 2, 3, 4, 5)
     *       .filter(x -> x > 3)
     *       .toArray();   // returns [4, 5]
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
    public abstract IntStream filter(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the longest matching prefix of a sequential stream.
     * The first element for which {@code predicate} returns {@code false} is excluded.
     *
     * <p>In parallel, workers can test and emit matching elements beyond the first
     * nonmatching element. Use a sequential pipeline when the exact prefix matters.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(1, 2, 3, 4, 5, 2, 1)
     *       .takeWhile(x -> x < 4)
     *       .toIntList();   // returns [1, 2, 3]
     *
     * // Take while condition is met
     * IntStream.of(2, 4, 6, 8, 3, 10)
     *       .takeWhile(x -> x % 2 == 0)
     *       .toIntList();   // returns [2, 4, 6, 8]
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
    public abstract IntStream takeWhile(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException;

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
     * IntStream.of(1, 2, 3, 4, 5, 2, 1)
     *       .dropWhile(x -> x < 4)
     *       .toIntList();   // returns [4, 5, 2, 1]
     *
     * // Drop while condition is met
     * IntStream.of(2, 4, 6, 8, 3, 10)
     *       .dropWhile(x -> x % 2 == 0)
     *       .toIntList();   // returns [3, 10]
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
    public abstract IntStream dropWhile(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code int} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(1, 2, 3, 4)
     *       .map(x -> x * 2)
     *       .toArray();   // returns [2, 4, 6, 8]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code int} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#map(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream map(IntUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code char} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert ASCII codes to characters
     * IntStream.of(65, 66, 67, 68)
     *       .mapToChar(i -> (char) i)
     *       .toCharList();   // returns ['A', 'B', 'C', 'D']
     *
     * // Map integers to digit characters
     * IntStream.range(0, 5)
     *       .mapToChar(i -> (char) ('0' + i))
     *       .toCharList();   // returns ['0', '1', '2', '3', '4']
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code char} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(IntUnaryOperator)
     * @see #mapToObj(IntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream mapToChar(IntToCharFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code byte} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert integers to bytes (with truncation)
     * IntStream.of(1, 2, 300, 4)
     *       .mapToByte(i -> (byte) i)
     *       .toByteList();   // returns [1, 2, 44, 4] (300 truncated to 44)
     *
     * // Extract low byte from integers
     * IntStream.of(0x1234, 0x5678)
     *       .mapToByte(i -> (byte) (i & 0xFF))
     *       .toByteList();   // returns [52, 120] (bit patterns 0x34 and 0x78)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code byte} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(IntUnaryOperator)
     * @see #mapToObj(IntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream mapToByte(IntToByteFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code short} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert integers to shorts
     * IntStream.of(100, 200, 300)
     *       .mapToShort(i -> (short) i)
     *       .toShortList();   // returns [100, 200, 300]
     *
     * // Extract lower 16 bits from integers
     * IntStream.of(0x12345678, 0xABCDEF01)
     *       .mapToShort(i -> (short) (i & 0xFFFF))
     *       .toShortList();   // returns [22136, -4351] (bit patterns 0x5678 and 0xEF01)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code short} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(IntUnaryOperator)
     * @see #mapToObj(IntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ShortStream mapToShort(IntToShortFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code long} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert integers to longs
     * IntStream.of(1, 2, 3, 4)
     *       .mapToLong(i -> (long) i)
     *       .toArray();   // returns [1L, 2L, 3L, 4L]
     *
     * // Square integers to long to avoid overflow
     * IntStream.of(10000, 20000, 30000)
     *       .mapToLong(i -> (long) i * i)
     *       .toArray();   // returns [100000000L, 400000000L, 900000000L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code long} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(IntUnaryOperator)
     * @see #mapToObj(IntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream mapToLong(IntToLongFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code float} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert integers to floats
     * IntStream.of(1, 2, 3, 4)
     *       .mapToFloat(i -> (float) i)
     *       .toArray();   // returns [1.0f, 2.0f, 3.0f, 4.0f]
     *
     * // Divide integers to get percentages
     * IntStream.of(25, 50, 75, 100)
     *       .mapToFloat(i -> i / 100.0f)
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
     * @see #map(IntUnaryOperator)
     * @see #mapToDouble(IntToDoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream mapToFloat(IntToFloatFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code double} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert integers to doubles
     * IntStream.of(1, 2, 3, 4)
     *       .mapToDouble(i -> (double) i)
     *       .toArray();   // returns [1.0, 2.0, 3.0, 4.0]
     *
     * // Calculate square roots
     * IntStream.of(1, 4, 9, 16)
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
     * @see #map(IntUnaryOperator)
     * @see #mapToFloat(IntToFloatFunction)
     * @see java.util.stream.IntStream#mapToDouble(IntToDoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream mapToDouble(IntToDoubleFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the elements produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert integers to strings
     * IntStream.of(1, 2, 3, 4)
     *       .mapToObj(String::valueOf)
     *       .toList();   // returns ["1", "2", "3", "4"]
     *
     * record Point(int x, int y) {}
     * IntStream.range(0, 3)
     *       .mapToObj(i -> new Point(i, i * 2))
     *       .toList();   // returns [Point[x=0, y=0], Point[x=1, y=2], Point[x=2, y=4]]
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
     * @see #map(IntUnaryOperator)
     * @see java.util.stream.IntStream#mapToObj(IntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> mapToObj(IntFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code int} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for different {@code flatMap} variants:</p>
     * <ul>
     *   <li>{@link #flatMap(IntFunction) flatMap} (this method) - transforms elements into {@link com.landawn.abacus.util.stream.IntStream IntStream} (this library's stream).</li>
     *   <li>{@link #flatmap(IntFunction) flatmap} (lowercase 'm') - transforms elements into a {@link java.util.Collection Collection} of {@link Integer}.</li>
     *   <li>{@link #flatMapArray(IntFunction) flatMapArray} - transforms elements into an {@code int[]} array.</li>
     *   <li>{@link #flattMap(IntFunction) flattMap} (double 't', uppercase 'M') - transforms elements into a standard {@link java.util.stream.IntStream java.util.stream.IntStream} (JDK).</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand each number to a range
     * IntStream.of(1, 2, 3)
     *       .flatMap(n -> IntStream.range(0, n))
     *       .toIntList();   // returns [0, 0, 1, 0, 1, 2]
     *
     * // Duplicate each element
     * IntStream.of(1, 2, 3)
     *       .flatMap(n -> IntStream.of(n, n))
     *       .toIntList();   // returns [1, 1, 2, 2, 3, 3]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code int} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns this stream, the result itself, or a view sharing either iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#flatMap(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream flatMap(IntFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting collections
     * into a single stream of {@code int} values. A {@code null} result contributes no elements.
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for different {@code flatMap} variants:</p>
     * <ul>
     *   <li>{@link #flatMap(IntFunction) flatMap} (uppercase 'M') - transforms each element into an {@link IntStream}.</li>
     *   <li>{@link #flatmap(IntFunction) flatmap} (this method, lowercase 'm') - transforms each element into a {@link java.util.Collection Collection} of {@link Integer}.</li>
     *   <li>{@link #flatMapArray(IntFunction) flatMapArray} - transforms each element into an {@code int[]}.</li>
     *   <li>{@link #flattMap(IntFunction) flattMap} (double 't', uppercase 'M') - transforms each element into a standard {@link java.util.stream.IntStream java.util.stream.IntStream} (JDK).</li>
     * </ul>
     *
     * <p><b>Null elements within a collection</b> returned by the mapper are <em>not</em> propagated as
     * exceptions. Each {@code null} {@link Integer} entry is replaced with the primitive default value
     * {@code 0} so that this operation never throws {@link NullPointerException} when unboxing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(1, 2)
     *          .flatmap(i -> Arrays.asList(i, i * 10))
     *          .toArray();   // [1, 10, 2, 20]
     *
     * // null elements in a returned collection become 0
     * IntStream.of(1)
     *          .flatmap(i -> Arrays.asList((Integer) null, 7))
     *          .toArray();   // [0, 7]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a collection
     * @return a stream of the {@code int} values from the mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(IntFunction)
     * @see #flatMapArray(IntFunction)
     * @see Stream#flatmap(java.util.function.Function)
     */
    // @ai-ignore flatmap/flatMap naming - intentional: flatMap maps to IntStream, flatmap maps to Collection<Integer>, flatMapArray maps to int[]. Do not suggest renaming.
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream flatmap(IntFunction<? extends Collection<Integer>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Applies {@code mapper} to each element and flattens the resulting arrays
     * into a single stream of {@code int} values. A {@code null} result contributes no elements.
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for different {@code flatMap} variants:</p>
     * <ul>
     *   <li>{@link #flatMap(IntFunction) flatMap} (uppercase 'M') - transforms elements into {@link com.landawn.abacus.util.stream.IntStream IntStream} (this library's stream).</li>
     *   <li>{@link #flatmap(IntFunction) flatmap} (lowercase 'm') - transforms elements into a {@link java.util.Collection Collection} of {@link Integer}.</li>
     *   <li>{@link #flatMapArray(IntFunction) flatMapArray} (this method) - transforms elements into an {@code int[]} array.</li>
     *   <li>{@link #flattMap(IntFunction) flattMap} (double 't', uppercase 'M') - transforms elements into a standard {@link java.util.stream.IntStream java.util.stream.IntStream} (JDK).</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand each number to array of multiples
     * IntStream.of(2, 3)
     *       .flatMapArray(n -> new int[] {n, n * 10, n * 100})
     *       .toIntList();   // returns [2, 20, 200, 3, 30, 300]
     *
     * // Generate sequences based on each number
     * IntStream.of(1, 2, 3)
     *       .flatMapArray(n -> new int[] {n, n + 10})
     *       .toIntList();   // returns [1, 11, 2, 12, 3, 13]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to an array
     * @return a stream of the {@code int} values from the mapped arrays
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(IntFunction)
     * @see #flattMap(IntFunction)
     * @see #flatMapToLong(IntFunction)
     * @see #flatMapToObj(IntFunction)
     */
    // @ai-ignore flatMapArray/flatMap/flattMap naming - intentional: flatMap maps to IntStream, flatMapArray maps to int[], flattMap maps to JDK java.util.stream.IntStream. Do not suggest renaming.
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream flatMapArray(IntFunction<int[]> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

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
     * @deprecated This method is not supported. Use {@link #flatmap(IntFunction)} instead
     * @see #flatmap(IntFunction)
     */
    @Deprecated
    @ParallelSupported
    @IntermediateOp
    IntStream flattmap(@SuppressWarnings("unused") final IntFunction<? extends Collection<Integer>> mapper)
            throws IllegalStateException, UnsupportedOperationException { // NOSONAR
        assertNotClosed();

        final UnsupportedOperationException ex = new UnsupportedOperationException(
                "Method 'flattmap' is deprecated and unsupported; use 'flatmap' or 'flatMap' instead");
        closeAfterFailure(ex);
        throw ex;
    }

    /**
     * Applies {@code mapper} to each element and flattens the resulting JDK streams
     * into a single stream of {@code int} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for different {@code flatMap} variants:</p>
     * <ul>
     *   <li>{@link #flatMap(IntFunction) flatMap} (uppercase 'M') - transforms elements into {@link com.landawn.abacus.util.stream.IntStream IntStream} (this library's stream).</li>
     *   <li>{@link #flatmap(IntFunction) flatmap} (lowercase 'm') - transforms elements into a {@link java.util.Collection Collection} of {@link Integer}.</li>
     *   <li>{@link #flatMapArray(IntFunction) flatMapArray} - transforms elements into an {@code int[]} array.</li>
     *   <li>{@link #flattMap(IntFunction) flattMap} (this method) - transforms elements into a standard {@link java.util.stream.IntStream java.util.stream.IntStream} (JDK).</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Interoperate with JDK IntStream
     * IntStream.of(1, 2, 3)
     *       .flattMap(n -> java.util.stream.IntStream.range(0, n))
     *       .toIntList();   // returns [0, 0, 1, 0, 1, 2]
     *
     * // Use JDK stream operations
     * IntStream.of(5, 10)
     *       .flattMap(n -> java.util.stream.IntStream.of(n, n * 2))
     *       .toIntList();   // returns [5, 10, 10, 20]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a JDK stream
     * @return a stream of the {@code int} values from the mapped JDK streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(IntFunction)
     * @see #flatMapArray(IntFunction)
     */
    // @ai-ignore flatMapArray/flatMap/flattMap naming - intentional: flatMap maps to IntStream, flatMapArray maps to int[], flattMap maps to JDK java.util.stream.IntStream. Do not suggest renaming.
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream flattMap(IntFunction<? extends java.util.stream.IntStream> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Alias for {@link #flattMap(IntFunction)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(1, 2, 3)
     *       .flatMapJdkStream(n -> java.util.stream.IntStream.range(0, n))
     *       .toIntList();   // returns [0, 0, 1, 0, 1, 2]
     *
     * IntStream.of(5, 10)
     *       .flatMapJdkStream(n -> java.util.stream.IntStream.of(n, n * 2))
     *       .toIntList();   // returns [5, 10, 10, 20]
     *
     * IntStream.empty()
     *       .flatMapJdkStream(n -> java.util.stream.IntStream.of(n))
     *       .toIntList();   // returns []
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@link IntStream} consisting of the flattened contents of the mapped JDK streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public IntStream flatMapJdkStream(IntFunction<? extends java.util.stream.IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return flattMap(mapper);
    }

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code char} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to multiple chars
     * IntStream.of(65, 97)
     *       .flatMapToChar(i -> CharStream.of((char) i, (char) (i + 1)))
     *       .toCharList();   // returns ['A', 'B', 'a', 'b']
     *
     * // Generate char sequences
     * IntStream.of(3, 2)
     *       .flatMapToChar(n -> CharStream.repeat('*', n))
     *       .toCharList();   // returns ['*', '*', '*', '*', '*']
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code char} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream flatMapToChar(IntFunction<? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code byte} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to multiple bytes
     * IntStream.of(1, 2)
     *       .flatMapToByte(i -> ByteStream.of((byte) i, (byte) (i * 10)))
     *       .toByteList();   // returns [1, 10, 2, 20]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code byte} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream flatMapToByte(IntFunction<? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code short} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to multiple shorts
     * IntStream.of(100, 200)
     *       .flatMapToShort(i -> ShortStream.of((short) i, (short) (i + 1)))
     *       .toShortList();   // returns [100, 101, 200, 201]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code short} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ShortStream flatMapToShort(IntFunction<? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code long} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to multiple longs
     * IntStream.of(1, 2)
     *       .flatMapToLong(i -> LongStream.of(i, i * 100L))
     *       .toLongList();   // returns [1L, 100L, 2L, 200L]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code long} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream flatMapToLong(IntFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code float} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to multiple floats
     * IntStream.of(1, 2)
     *       .flatMapToFloat(i -> FloatStream.of(i, i + 0.5f))
     *       .toFloatList();   // returns [1.0f, 1.5f, 2.0f, 2.5f]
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
    public abstract FloatStream flatMapToFloat(IntFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code double} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to multiple doubles
     * IntStream.of(1, 2)
     *       .flatMapToDouble(i -> DoubleStream.of(i, i + 0.5))
     *       .toDoubleList();   // returns [1.0, 1.5, 2.0, 2.5]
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
    public abstract DoubleStream flatMapToDouble(IntFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of elements. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to multiple strings
     * IntStream.of(1, 2)
     *       .flatMapToObj(i -> Stream.of(String.valueOf(i), "num" + i))
     *       .toList();   // returns ["1", "num1", "2", "num2"]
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
     * @see #flatMap(IntFunction)
     * @see #flatmapToObj(IntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapToObj(IntFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting collections
     * into a single stream of elements. A {@code null} result contributes no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to collection of strings
     * IntStream.of(1, 2)
     *       .flatmapToObj(i -> Arrays.asList(String.valueOf(i), "x" + i))
     *       .toList();   // returns ["1", "x1", "2", "x2"]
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
     * @see #flatMapToObj(IntFunction)
     * @see #flatMapArrayToObj(IntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatmapToObj(IntFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Applies {@code mapper} to each element and flattens the resulting arrays
     * into a single stream of elements. A {@code null} result contributes no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Flatten arrays using array mapper
     * IntStream.of(1, 2)
     *       .flatMapArrayToObj(i -> new String[] {String.valueOf(i), "x" + i})
     *       .toList();   // returns ["1", "x1", "2", "x2"]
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
     * @see #flatMapToObj(IntFunction)
     * @see #flatmapToObj(IntFunction)
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapArrayToObj(IntFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the elements emitted by {@code mapper}.
     * For each input element, the mapper can pass zero or more output elements
     * to the supplied consumer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand elements with multiple values
     * IntStream.of(1, 2, 3)
     *       .mapMulti((value, consumer) -> {
     *           consumer.accept(value);
     *           consumer.accept(value * 10);
     *       })
     *       .toIntList();   // returns [1, 10, 2, 20, 3, 30]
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
    public abstract IntStream mapMulti(IntMapMultiConsumer mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and returns a stream of the
     * values present in the resulting optionals. Empty optionals contribute no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map only when condition is met
     * IntStream.of(1, 2, 3, 4, 5)
     *       .mapPartial(value -> value % 2 == 0 ? OptionalInt.of(value * 10) : OptionalInt.empty())
     *       .toIntList();   // returns [20, 40]
     * }</pre>
     *
     * <p>Note: copied from StreamEx: <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License 2.0 and may be modified.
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
    public abstract IntStream mapPartial(IntFunction<OptionalInt> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and returns a stream of the
     * values present in the resulting JDK optionals. Empty optionals contribute no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Conditional mapping with JDK style
     * IntStream.of(1, 2, 3, 4)
     *       .mapPartialJdk(value -> value > 2 ? java.util.OptionalInt.of(value * 2) : java.util.OptionalInt.empty())
     *       .toIntList();   // returns [6, 8]
     * }</pre>
     *
     * <p>Note: copied from StreamEx: <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License 2.0 and may be modified.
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
    public abstract IntStream mapPartialJdk(IntFunction<java.util.OptionalInt> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Maps each consecutive range to one result using its first and last elements.
     * The first element starts a range. For each candidate, {@code sameRange} compares
     * the first element of the current range with the candidate. A failed test starts
     * a new range at that candidate. For a one-element range, {@code mapper} receives
     * the same element twice.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group numbers into ranges and add the first and the last element of each range
     * IntStream.of(1, 2, 3, 10, 11, 20, 21)
     *       .rangeMap((first, next) -> next - first <= 1, (first, last) -> first + last)
     *       .toIntList();   // returns [3, 6, 21, 41] (1+2, 3+3, 10+11, 20+21)
     * }</pre>
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 3, 10, 11, 20, 21] and the sameRange predicate returns true
     * when the difference between elements is less than 2, the stream will map ranges [1,2], [3,3], [10,11], [20,21].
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
    public abstract IntStream rangeMap(final IntBiPredicate sameRange, final IntBinaryOperator mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Maps each consecutive range to one result using its first and last elements.
     * The first element starts a range. For each candidate, {@code sameRange} compares
     * the first element of the current range with the candidate. A failed test starts
     * a new range at that candidate. For a one-element range, {@code mapper} receives
     * the same element twice.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map ranges to string representations
     * IntStream.of(1, 2, 3, 10, 11, 20, 21)
     *       .rangeMapToObj((first, next) -> next - first <= 1, (first, last) -> first + "-" + last)
     *       .toList();   // returns ["1-2", "3-3", "10-11", "20-21"]
     * }</pre>
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 3, 10, 11, 20, 21] and the sameRange predicate returns true
     * when the difference between elements is less than 2, the stream will map ranges [1,2], [3,3], [10,11], [20,21] to objects
     * using the mapper function.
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
    public abstract <T> Stream<T> rangeMapToObj(final IntBiPredicate sameRange, final IntBiFunction<? extends T> mapper)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements into lists.
     * The predicate {@code collapsible} tests each pair of adjacent input elements.
     * A failed test starts a new group at the second element of the pair.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collapse consecutive elements
     * IntStream.of(1, 1, 2, 2, 2, 3)
     *       .collapse((a, b) -> a == b)
     *       .map(IntList::toString)
     *       .toList();   // returns ["[1, 1]", "[2, 2, 2]", "[3]"]
     * }</pre>
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 5, 6, 7, 10] and the predicate
     * tests whether the difference between consecutive elements is less than 3,
     * the resulting stream will contain [[1, 2], [5, 6, 7], [10]].
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential};
     * buffers the current group in an {@link IntList}.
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
    public abstract Stream<IntList> collapse(final IntBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements and reduces each group to a single value.
     * The predicate {@code collapsible} tests each pair of adjacent input elements.
     * A failed test starts a new group at the second element of the pair.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge consecutive elements by summing
     * IntStream.of(1, 2, 5, 6, 7, 10)
     *       .collapse((a, b) -> b - a < 3, (a, b) -> a + b)
     *       .toIntList();   // returns [3, 18, 10]
     *
     * // Collapse duplicates by keeping first
     * IntStream.of(1, 1, 2, 2, 2, 3)
     *       .collapse((a, b) -> a == b, (a, b) -> a)
     *       .toIntList();   // returns [1, 2, 3]
     *
     * // Single element stream
     * IntStream.of(42)
     *       .collapse((a, b) -> true, (a, b) -> a + b)
     *       .toIntList();   // returns [42]
     *
     * // Empty stream returns empty
     * IntStream.empty()
     *       .collapse((a, b) -> true, (a, b) -> a + b)
     *       .toIntList();   // returns []
     * }</pre>
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 5, 6, 7, 10] and the predicate
     * tests whether the difference between consecutive elements is less than 3,
     * and the merge function sums the elements, the resulting stream will contain [3, 18, 10].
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
    public abstract IntStream collapse(final IntBiPredicate collapsible, final IntBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements and reduces each group to a single value.
     * For each candidate, {@code collapsible} tests the first and last elements of the
     * current group together with the candidate.
     * A failed test starts a new group at the candidate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collapse using tri-predicate (first, last, next) with sum merge
     * IntStream.of(1, 2, 5, 6, 7, 10)
     *       .collapse((first, last, next) -> next - first < 3, (a, b) -> a + b)
     *       .toIntList();   // returns [3, 18, 10]
     *
     * // Empty stream returns empty
     * IntStream.empty()
     *       .collapse((first, last, next) -> true, (a, b) -> a + b)
     *       .toIntList();   // returns []
     *
     * // Single element stream
     * IntStream.of(5)
     *       .collapse((first, last, next) -> true, (a, b) -> a + b)
     *       .toIntList();   // returns [5]
     * }</pre>
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 5, 6, 7, 10] and the predicate
     * tests whether the difference between the first element of the current group and the next element is less than 3,
     * and the merge function sums the elements, the resulting stream will contain [3, 18, 10].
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
    public abstract IntStream collapse(final IntTriPredicate collapsible, final IntBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the running results of combining the elements in encounter order.
     * The first element becomes the first result without invoking {@code accumulator}.
     * An empty stream produces no results.
     *
     * <p>For example, given a stream of numbers [1, 2, 3, 4], and an accumulator that performs addition,
     * the output would be a stream of numbers [1, 3, 6, 10].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Running sum
     * IntStream.of(1, 2, 3, 4)
     *       .scan((a, b) -> a + b)
     *       .toIntList();   // returns [1, 3, 6, 10]
     *
     * // Running product
     * IntStream.of(2, 3, 4)
     *       .scan((a, b) -> a * b)
     *       .toIntList();   // returns [2, 6, 24]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     * This operation is sequential only, even when called on a parallel stream.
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
    public abstract IntStream scan(final IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the running results of combining each element with the preceding result,
     * starting with {@code init}. The initial value is not emitted. An empty stream produces
     * no results.
     *
     * <p>For example, given a stream of numbers [1, 2, 3, 4], an initial value of 10, and an accumulator that performs addition,
     * the output would be a stream of numbers [11, 13, 16, 20].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Running sum with initial value
     * IntStream.of(1, 2, 3, 4)
     *       .scan(10, (a, b) -> a + b)
     *       .toIntList();   // returns [11, 13, 16, 20]
     *
     * // Running product with initial value
     * IntStream.of(2, 3, 4)
     *       .scan(1, (a, b) -> a * b)
     *       .toIntList();   // returns [2, 6, 24]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     * This operation is sequential only, even when called on a parallel stream.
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
    public abstract IntStream scan(final int init, final IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the running results of combining each element with the preceding result,
     * starting with {@code init}. If {@code initIncluded} is {@code true}, the stream emits
     * {@code init} before reading any elements, even if the input is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Running sum with initial value included
     * IntStream.of(1, 2, 3)
     *       .scan(10, true, (a, b) -> a + b)
     *       .toIntList();   // returns [10, 11, 13, 16]
     *
     * // Running sum with initial value not included
     * IntStream.of(1, 2, 3)
     *       .scan(10, false, (a, b) -> a + b)
     *       .toIntList();   // returns [11, 13, 16]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     * This operation is sequential only, even when called on a parallel stream.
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
    public abstract IntStream scan(final int init, final boolean initIncluded, final IntBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream with the values in {@code a} before the elements of this stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Add elements at the beginning
     * IntStream.of(3, 4, 5)
     *       .prepend(1, 2)
     *       .toIntList();   // returns [1, 2, 3, 4, 5]
     * }</pre>
     *
     * <p>This is an intermediate operation. Source pull is sequential, while preserving parallel mode if this stream is parallel.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly sequential} source pull (preserves parallel mode for downstream stages); does not buffer elements in memory.
     *
     * @param a the values to prepend, or {@code null} for no values
     * @return a stream with the specified elements prepended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream prepend(final int... a) throws IllegalStateException;

    /**
     * Returns a stream with the values in {@code a} after the elements of this stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Add elements at the end
     * IntStream.of(1, 2, 3)
     *       .append(4, 5)
     *       .toIntList();   // returns [1, 2, 3, 4, 5]
     * }</pre>
     *
     * <p>This is an intermediate operation. Source pull is sequential, while preserving parallel mode if this stream is parallel.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly sequential} source pull (preserves parallel mode for downstream stages); does not buffer elements in memory.
     *
     * @param a the values to append, or {@code null} for no values
     * @return a stream with the specified elements appended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream append(final int... a) throws IllegalStateException;

    /**
     * Returns a stream of the elements of this stream, or the values in {@code a} if this stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Append only if stream is empty
     * IntStream.empty()
     *       .appendIfEmpty(42, 43)
     *       .toIntList();   // returns [42, 43]
     *
     * IntStream.of(1, 2)
     *       .appendIfEmpty(42, 43)
     *       .toIntList();   // returns [1, 2]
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
    public abstract IntStream appendIfEmpty(final int... a) throws IllegalStateException;

    /**
     * Selects up to {@code n} of the greatest elements in natural order.
     * If the stream contains fewer than {@code n} elements, all are selected.
     * The order of the selected elements is unspecified.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get top 3 largest numbers
     * IntStream.of(5, 2, 8, 1, 9, 3, 7)
     *       .top(3)
     *       .sorted()
     *       .toIntList();   // returns [7, 8, 9] (order not guaranteed without sorted)
     * }</pre>
     *
     * <p>Selection runs sequentially, even for a parallel stream. For positive {@code n}, the first
     * traversal consumes and closes an iterator-backed source before returning any value.
     * With the built-in natural order, a direct range or repetition can skip positions that cannot
     * affect the result, even after a reversal or rotation.</p>
     *
     * <p>If a source read fails, the source remains open. Retrying resumes selection,
     * and closing the result closes the source.</p>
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
    public abstract IntStream top(int n) throws IllegalStateException, IllegalArgumentException;

    /**
     * Selects up to {@code n} of the greatest elements according to {@code comparator}.
     * If the stream contains fewer than {@code n} elements, all are selected.
     * The order of the selected elements is unspecified.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get top 3 smallest numbers using custom comparator
     * IntStream.of(5, 2, 8, 1, 9, 3, 7)
     *       .top(3, Comparator.reverseOrder())
     *       .sorted()
     *       .toIntList();   // returns [1, 2, 3] (order not guaranteed without sorted)
     * }</pre>
     *
     * <p>Selection runs sequentially, even for a parallel stream. For positive {@code n}, the first
     * traversal consumes and closes an iterator-backed source before returning any value.
     * With the built-in natural order, a direct range or repetition can skip positions that cannot
     * affect the result, even after a reversal or rotation.</p>
     *
     * <p>If a source read fails, the source remains open. Retrying resumes selection,
     * and closing the result closes the source.</p>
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
    public abstract IntStream top(final int n, Comparator<? super Integer> comparator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collects the elements of this stream into an {@link IntList} without boxing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntList list = IntStream.of(1, 2, 3, 4, 5)
     *       .filter(x -> x > 2)
     *       .toIntList();   // returns IntList [3, 4, 5]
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
    public abstract IntList toIntList() throws IllegalStateException;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value.
     * Duplicate keys cause an {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = IntStream.of(1, 2, 3)
     *       .toMap(i -> "key" + i, i -> i * 10);
     * // returns {"key1"=10, "key2"=20, "key3"=30}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of the map keys
     * @param <V> the type of the map values
     * @param <E> the type of exception thrown by the key mapper
     * @param <E2> the type of exception thrown by the value mapper
     * @param keyMapper a non-interfering, stateless function to apply to each element to produce keys
     * @param valueMapper a non-interfering, stateless function to apply to each element to produce values
     * @return a map of the resulting keys and values
     * @throws IllegalStateException if the stream is already closed or duplicate keys are encountered
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper} is {@code null}
     * @throws E if the key mapper throws an exception
     * @throws E2 if the value mapper throws an exception
     * @see Collectors#toMap(Function, Function)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(Throwables.IntFunction<? extends K, E> keyMapper,
            Throwables.IntFunction<? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value. The {@code mapFactory} creates the result map.
     * Duplicate keys cause an {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a LinkedHashMap to preserve insertion order
     * LinkedHashMap<String, Integer> orderedMap = IntStream.of(3, 1, 4, 2)
     *     .toMap(i -> "key" + i,
     *            i -> i * 10,
     *            () -> new LinkedHashMap<String, Integer>());   // returns LinkedHashMap preserving order
     *
     * // Create a TreeMap for sorted keys
     * TreeMap<Integer, String> sortedMap = IntStream.of(5, 2, 8, 1)
     *     .toMap(i -> i,
     *            i -> "value" + i,
     *            () -> new TreeMap<Integer, String>());   // returns TreeMap with keys sorted
     * }</pre>
     *
     * <p><b>Note:</b> supply {@code mapFactory} as a lambda, not as a constructor reference. A
     * constructor reference such as {@code LinkedHashMap::new} is <i>inexact</i>, so the compiler
     * cannot choose between this overload and
     * {@link #toMap(Throwables.IntFunction, Throwables.IntFunction, BinaryOperator)} and reports
     * {@code reference to toMap is ambiguous}.
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of the map keys
     * @param <V> the type of the map values
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception thrown by the key mapper
     * @param <E2> the type of exception thrown by the value mapper
     * @param keyMapper a non-interfering, stateless function to apply to each element to produce keys
     * @param valueMapper a non-interfering, stateless function to apply to each element to produce values
     * @param mapFactory a supplier which returns a new, empty Map into which the results will be inserted
     * @return a map of the resulting keys and values
     * @throws IllegalStateException if the stream is already closed or duplicate keys are encountered
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mapFactory} is {@code null}
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the key mapper throws an exception
     * @throws E2 if the value mapper throws an exception
     * @see Collectors#toMap(Function, Function, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.IntFunction<? extends K, E> keyMapper,
            Throwables.IntFunction<? extends V, E2> valueMapper, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value.
     * For duplicate keys, {@code mergeFunction} combines the values.
     *
     * <p>On a parallel stream the values of a key reach {@code mergeFunction} in an unspecified order, so an
     * order-sensitive merge function (such as keeping the first value, as in the sequential examples below) can give a
     * different result.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Handle duplicate keys by summing values
     * Map<String, Integer> map = IntStream.of(1, 2, 3, 2, 1)
     *     .toMap(i -> "key" + (i % 2),
     *            i -> i,
     *            (v1, v2) -> v1 + v2);   // returns {"key1"=5, "key0"=4}
     *
     * // Keep the first value when keys collide
     * Map<String, Integer> firstWins = IntStream.of(10, 20, 30, 40)
     *     .toMap(i -> i % 2 == 0 ? "even" : "odd",
     *            i -> i,
     *            (v1, v2) -> v1);   // returns {"even"=10}
     *
     * // Keep the maximum value when keys collide
     * Map<String, Integer> maxValues = IntStream.of(5, 3, 8, 2)
     *     .toMap(i -> i % 2 == 0 ? "even" : "odd",
     *            i -> i,
     *            Math::max);   // returns {"even"=8, "odd"=5}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of the map keys
     * @param <V> the type of the map values
     * @param <E> the type of exception thrown by the key mapper
     * @param <E2> the type of exception thrown by the value mapper
     * @param keyMapper a non-interfering, stateless function to apply to each element to produce keys
     * @param valueMapper a non-interfering, stateless function to apply to each element to produce values
     * @param mergeFunction a merge function, used to resolve collisions between values associated with the same key
     * @return a map of the resulting keys and values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction} is {@code null}
     * @throws E if the key mapper throws an exception
     * @throws E2 if the value mapper throws an exception
     * @see Collectors#toMap(Function, Function, BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(Throwables.IntFunction<? extends K, E> keyMapper,
            Throwables.IntFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction) throws IllegalStateException, IllegalArgumentException, E, E2;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value. The {@code mapFactory} creates the result map.
     * For duplicate keys, {@code mergeFunction} combines the values.
     *
     * <p>On a parallel stream the values of a key reach {@code mergeFunction} in an unspecified order, so an
     * order-sensitive merge function (such as keeping the first value) can give a different result.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a LinkedHashMap with insertion order, merging duplicates
     * LinkedHashMap<String, Integer> orderedMap = IntStream.of(3, 1, 4, 1, 5)
     *     .toMap(i -> "key" + i,
     *            i -> i,
     *            (v1, v2) -> v1 + v2,
     *            () -> new LinkedHashMap<String, Integer>());   // returns LinkedHashMap with insertion order
     *
     * // Create a TreeMap with natural ordering
     * TreeMap<Integer, String> sortedMap = IntStream.of(5, 2, 8, 2, 1)
     *     .toMap(i -> i,
     *            i -> "value" + i,
     *            (v1, v2) -> v1,
     *            Suppliers.ofTreeMap());   // returns TreeMap sorted by keys
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of the map keys
     * @param <V> the type of the map values
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception thrown by the key mapper
     * @param <E2> the type of exception thrown by the value mapper
     * @param keyMapper a non-interfering, stateless function to apply to each element to produce keys
     * @param valueMapper a non-interfering, stateless function to apply to each element to produce values
     * @param mergeFunction a merge function, used to resolve collisions between values associated with the same key
     * @param mapFactory a supplier which returns a new, empty Map into which the results will be inserted
     * @return a map of the resulting keys and values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction}, {@code mapFactory} is {@code null}
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the key mapper throws an exception
     * @throws E2 if the value mapper throws an exception
     * @see Collectors#toMap(Function, Function, BinaryOperator, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.IntFunction<? extends K, E> keyMapper,
            Throwables.IntFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Groups the elements by the keys returned by {@code keyMapper}.
     * The {@code downstream} collector reduces each group to a single result.
     *
     * <p>On a parallel stream the downstream collector receives the elements of a key in an unspecified order, so an
     * order-sensitive downstream such as {@code toList()} holds a permutation of them.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Long> grouped = IntStream.of(1, 2, 3, 4, 5, 6)
     *       .groupTo(i -> i % 2 == 0 ? "even" : "odd", Collectors.counting());
     * // returns {"even"=3, "odd"=3}
     * }</pre>
     *
     * <p><b>Note:</b> Each {@code int} element is boxed to {@link Integer} before being passed to the
     * downstream collector, since {@link Collector} cannot be parameterized on a primitive type.
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported};
     * maintains a downstream accumulation result for each key; additional buffering depends on the collector.
     *
     * @param <K> the type of the keys
     * @param <D> the result type of the downstream reduction
     * @param <E> the type of exception thrown by the classifier
     * @param keyMapper a classifier function mapping input elements to keys; {@code null} keys are permitted
     * @param downstream a Collector implementing the downstream reduction
     * @return a map from each key to the result of the downstream reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper} or {@code downstream} is {@code null}
     * @throws E if the keyMapper throws an exception
     * @see Collectors#groupingBy(Function, Collector)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, D, E extends Exception> Map<K, D> groupTo(Throwables.IntFunction<? extends K, E> keyMapper,
            final Collector<? super Integer, ?, D> downstream) throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Groups the elements by the keys returned by {@code keyMapper}.
     * The {@code downstream} collector reduces each group to a single result. The {@code mapFactory} creates the result map.
     *
     * <p>On a parallel stream the downstream collector receives the elements of a key in an unspecified order, so an
     * order-sensitive downstream such as {@code toList()} holds a permutation of them.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group with LinkedHashMap to preserve insertion order
     * LinkedHashMap<String, List<Integer>> grouped = IntStream.of(1, 2, 3, 4, 5, 6)
     *     .groupTo(i -> i % 2 == 0 ? "even" : "odd",
     *              Collectors.toList(),
     *              () -> new LinkedHashMap<String, List<Integer>>());
     * // returns LinkedHashMap {"odd"=[1, 3, 5], "even"=[2, 4, 6]}
     *
     * // Group with TreeMap for sorted keys
     * TreeMap<Integer, Long> countByRange = IntStream.range(0, 20)
     *     .groupTo(i -> i / 5,
     *              Collectors.counting(),
     *              Suppliers.ofTreeMap());
     * // returns TreeMap {0=5, 1=5, 2=5, 3=5}
     * }</pre>
     *
     * <p><b>Note:</b> Each {@code int} element is boxed to {@link Integer} before being passed to the
     * downstream collector, since {@link Collector} cannot be parameterized on a primitive type.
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
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception thrown by the classifier
     * @param keyMapper a classifier function mapping input elements to keys; a {@code null} key is allowed
     *        when the map created by {@code mapFactory} permits it
     * @param downstream a Collector implementing the downstream reduction
     * @param mapFactory a supplier of a fresh map, either empty or containing only keys mapped to {@code null}.
     *        Each unseen key retains its {@code null} placeholder, which is passed to any non-identity finisher.
     * @return a map from each key to the result of the downstream reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream}, or {@code mapFactory} is {@code null},
     *         or if {@code mapFactory} returns a map with a non-null value
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the keyMapper throws an exception
     * @see Collectors#groupingBy(Function, Collector, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, D, M extends Map<K, D>, E extends Exception> M groupTo(Throwables.IntFunction<? extends K, E> keyMapper,
            final Collector<? super Integer, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E;

    /**
     * Combines the elements of this stream using {@code accumulator}.
     * The reduction starts with {@code identity}, which is also the result for an empty stream.
     *
     * <p>The {@code identity} value must be an identity for the {@code accumulator} function, meaning that for all
     * {@code x}, {@code accumulator.applyAsInt(identity, x) == x} (and {@code accumulator.applyAsInt(x, identity) == x}
     * for parallel streams), because parallel execution seeds each active worker with {@code identity} (and returns
     * {@code identity} when the stream is empty). The {@code accumulator} function must be associative (and commutative
     * on parallel streams).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum of all elements
     * int sum = IntStream.of(1, 2, 3, 4, 5)
     *     .reduce(0, (a, b) -> a + b);   // returns 15
     *
     * // Product of all elements
     * int product = IntStream.of(2, 3, 4)
     *     .reduce(1, (a, b) -> a * b);   // returns 24
     *
     * // Maximum value
     * int max = IntStream.of(5, 2, 8, 1)
     *     .reduce(Integer.MIN_VALUE, Math::max);   // returns 8
     *
     * // Empty stream returns identity
     * int result = IntStream.empty()
     *     .reduce(0, (a, b) -> a + b);   // returns 0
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
    public abstract int reduce(int identity, IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines the elements of this stream using {@code accumulator}.
     * The first element supplies the initial value. An empty stream produces an empty optional.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum of elements
     * OptionalInt sum = IntStream.of(1, 2, 3, 4, 5)
     *     .reduce((a, b) -> a + b);   // returns OptionalInt[15]
     *
     * // Maximum value using method reference
     * OptionalInt max = IntStream.of(5, 2, 8, 1)
     *     .reduce(Math::max);   // returns OptionalInt[8]
     *
     * // Empty stream returns empty Optional
     * OptionalInt empty = IntStream.empty()
     *     .reduce((a, b) -> a + b);   // returns OptionalInt.empty()
     *
     * // Safe value retrieval
     * int result = IntStream.of(10, 20, 30)
     *     .reduce((a, b) -> a + b)
     *     .orElse(0);   // returns 60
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
    public abstract OptionalInt reduce(IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collects the elements into a mutable result container.
     * The {@code supplier} creates a fresh container and {@code accumulator} adds each element.
     * In parallel, workers can create separate containers. The {@code combiner} merges the
     * second container into the first. It must be associative and compatible with the accumulator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect into a custom container
     * List<Integer> result = IntStream.of(1, 2, 3, 4, 5)
     *     .collect(ArrayList::new,
     *              (list, i) -> list.add(i * 2),
     *              ArrayList::addAll);   // returns [2, 4, 6, 8, 10]
     *
     * // Collect into a StringBuilder
     * String joined = IntStream.of(1, 2, 3)
     *     .collect(StringBuilder::new,
     *              (sb, i) -> sb.append(i).append(','),
     *              StringBuilder::append)
     *     .toString();   // returns "1,2,3,"
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported};
     * memory use is determined by the supplied result container and accumulator.
     *
     * @param <R> the type of the result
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
    public abstract <R> R collect(Supplier<R> supplier, ObjIntConsumer<? super R> accumulator, BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Collects the elements into a mutable result container.
     * The {@code supplier} creates a fresh container and {@code accumulator} adds each element.
     *
     * <p>Only call this method when the returned type {@code R} is one of these types:
     * {@code Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}.
     * Otherwise, please call {@link #collect(Supplier, ObjIntConsumer, BiConsumer)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect into IntList (no combiner needed)
     * IntList list = IntStream.of(1, 2, 3, 4, 5)
     *     .collect(IntList::new, IntList::add);   // returns IntList[1, 2, 3, 4, 5]
     *
     * // Collect into ArrayList (no combiner needed for Collection types)
     * List<Integer> boxedList = IntStream.of(10, 20, 30)
     *     .collect(ArrayList::new, ArrayList::add);   // returns [10, 20, 30]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported};
     * memory use is determined by the supplied result container and accumulator.
     *
     * @param <R> the type of the result. It must be {@code Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}.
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
     *         {@link #collect(Supplier, ObjIntConsumer, BiConsumer)} with an explicit combiner.
     * @see #collect(Supplier, ObjIntConsumer, BiConsumer)
     * @see Stream#collect(Supplier, BiConsumer)
     * @see Stream#collect(Supplier, BiConsumer, BiConsumer)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <R> R collect(Supplier<R> supplier, ObjIntConsumer<? super R> accumulator)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Applies {@code action} to each element. This is a convenience method for
     * {@link #forEach(Throwables.IntConsumer)}.
     *
     * <p>Parallel workers can invoke the action concurrently and in any order.
     * The action must coordinate access to any shared mutable state.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(1, 2, 3, 4, 5)
     *     .foreach(System.out::println);
     * // prints: 1, 2, 3, 4, 5 (each on a new line)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param action the action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @see #forEach(Throwables.IntConsumer)
     */
    @ParallelSupported
    @TerminalOp
    public void foreach(final IntConsumer action) throws IllegalStateException, IllegalArgumentException { // NOSONAR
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
     * IntStream.of(1, 2, 3, 4, 5)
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
    public abstract <E extends Exception> void forEach(final Throwables.IntConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E;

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
     * IntStream.of(10, 20, 30)
     *     .forEachIndexed((index, value) ->
     *         System.out.println("Element at index " + index + ": " + value));
     * // prints:
     * // Element at index 0: 10
     * // Element at index 1: 20
     * // Element at index 2: 30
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
    public abstract <E extends Exception> void forEachIndexed(Throwables.IntIntConsumer<E> action)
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
     * // Check if any element is greater than 10
     * boolean hasLarge = IntStream.of(5, 8, 12, 3)
     *     .anyMatch(x -> x > 10);   // returns true
     *
     * // Check if any element is negative
     * boolean hasNegative = IntStream.of(1, 2, 3, 4)
     *     .anyMatch(x -> x < 0);   // returns false
     *
     * // Empty stream always returns false
     * boolean result = IntStream.empty()
     *     .anyMatch(x -> x > 0);   // returns false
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
    public abstract <E extends Exception> boolean anyMatch(final Throwables.IntPredicate<E> predicate)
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
     * boolean allPositive = IntStream.of(1, 2, 3, 4)
     *     .allMatch(x -> x > 0);   // returns true
     *
     * // Check if all elements are even
     * boolean allEven = IntStream.of(2, 4, 6, 7)
     *     .allMatch(x -> x % 2 == 0);   // returns false
     *
     * // Empty stream always returns true
     * boolean result = IntStream.empty()
     *     .allMatch(x -> x < 0);   // returns true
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
    public abstract <E extends Exception> boolean allMatch(final Throwables.IntPredicate<E> predicate)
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
     * boolean noNegatives = IntStream.of(1, 2, 3, 4)
     *     .noneMatch(x -> x < 0);   // returns true
     *
     * // Check if no elements are even
     * boolean noEvens = IntStream.of(1, 3, 5, 6)
     *     .noneMatch(x -> x % 2 == 0);   // returns false
     *
     * // Empty stream always returns true
     * boolean result = IntStream.empty()
     *     .noneMatch(x -> x > 0);   // returns true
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
    public abstract <E extends Exception> boolean noneMatch(final Throwables.IntPredicate<E> predicate)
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
     * OptionalInt first = IntStream.of(1, 2, 3, 4, 5).findFirst();  // returns OptionalInt.of(1)
     * OptionalInt none = IntStream.empty().findFirst();             // returns OptionalInt.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return the first element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #first()
     * @see #findAny()
     * @see #findFirst(Throwables.IntPredicate)
     * @see #findAny(Throwables.IntPredicate)
     * @see #last()
     */
    @SequentialOnly
    @TerminalOp
    public OptionalInt findFirst() throws IllegalStateException {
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
     * OptionalInt any = IntStream.of(1, 2, 3, 4, 5).findAny();  // returns OptionalInt.of(1)
     * OptionalInt none = IntStream.empty().findAny();           // returns OptionalInt.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return the first element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #first()
     * @see #findFirst()
     * @see #findFirst(Throwables.IntPredicate)
     * @see #findAny(Throwables.IntPredicate)
     * @see #last()
     */
    @SequentialOnly
    @TerminalOp
    public OptionalInt findAny() throws IllegalStateException {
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
     * OptionalInt firstEven = IntStream.of(1, 3, 4, 6, 8).findFirst(x -> x % 2 == 0);  // returns OptionalInt.of(4)
     * OptionalInt none = IntStream.of(1, 3, 5).findFirst(x -> x % 2 == 0);             // returns OptionalInt.empty()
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
     * @see #findAny(Throwables.IntPredicate)
     * @see #findLast(Throwables.IntPredicate)
     * @see #findFirst()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalInt findFirst(final Throwables.IntPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns a matching element, or an empty optional if no element matches.
     *
     * <p>A sequential search returns the first match. A parallel search can return any
     * match, so repeated searches over the same source may give different results.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalInt anyEven = IntStream.of(1, 3, 4, 6, 8).findAny(x -> x % 2 == 0);  // returns a matching element, e.g. OptionalInt.of(4)
     * OptionalInt none = IntStream.of(1, 3, 5).findAny(x -> x % 2 == 0);           // returns OptionalInt.empty()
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
     * @see #findFirst(Throwables.IntPredicate)
     * @see #findLast(Throwables.IntPredicate)
     * @see #findAny()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalInt findAny(final Throwables.IntPredicate<E> predicate)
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
     * OptionalInt lastEven = IntStream.of(1, 3, 4, 6, 8).findLast(x -> x % 2 == 0);  // returns OptionalInt.of(8)
     * OptionalInt none = IntStream.of(1, 3, 5).findLast(x -> x % 2 == 0);            // returns OptionalInt.empty()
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
     * @see #findFirst(Throwables.IntPredicate)
     * @see #findAny(Throwables.IntPredicate)
     * @see #last()
     */
    @Beta
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalInt findLast(final Throwables.IntPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns the minimum element, or an empty optional if the stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(5, 2, 8, 1, 9).min();                         // returns OptionalInt[1]
     *
     * IntStream.empty().min();                                   // returns OptionalInt.empty()
     *
     * // Safe retrieval with default value
     * int minValue = IntStream.of(10, 20, 30).min().orElse(0);   // returns 10
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the minimum element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalInt min() throws IllegalStateException;

    /**
     * Returns the maximum element, or an empty optional if the stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(5, 2, 8, 1, 9).max();                         // returns OptionalInt[9]
     *
     * IntStream.empty().max();                                   // returns OptionalInt.empty()
     *
     * // Safe retrieval with default value
     * int maxValue = IntStream.of(10, 20, 30).max().orElse(0);   // returns 30
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the maximum element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalInt max() throws IllegalStateException;

    /**
     * Returns the {@code k}th largest element, or an empty optional if the stream contains
     * fewer than {@code k} elements. The largest element has rank one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the 2nd largest element
     * IntStream.of(10, 30, 20, 50, 40).kthLargest(2);   // returns OptionalInt[40]
     *
     * // Find the largest element (same as max)
     * IntStream.of(5, 2, 8, 1).kthLargest(1);   // returns OptionalInt[8]
     *
     * // When k exceeds stream size
     * IntStream.of(1, 2, 3).kthLargest(5);   // returns OptionalInt.empty()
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
    public abstract OptionalInt kthLargest(int k) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the sum of the elements as an {@code int}, or {@code 0} if the stream is empty.
     *
     * <p><b>Note on overflow:</b> The sum is accumulated in a {@code long}, and an {@code ArithmeticException}
     * is thrown if the exact total is outside the {@code int} range. The check stays exact for streams of more than
     * 2<sup>32</sup> elements (such as {@code repeat}, {@code generate} or iterator sources), where the {@code long}
     * accumulator itself can wrap: the wraps are tracked, so the result is never silently wrapped, and a total that
     * fits an {@code int} is returned even when an intermediate total left the {@code long} range. For large datasets or when overflow is a concern,
     * consider using {@link #mapToLong(IntToLongFunction)} followed by {@link LongStream#sum()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int total = IntStream.of(1, 2, 3, 4, 5).sum();   // returns 15
     *
     * // Handling potential overflow with long
     * long safeSum = IntStream.of(Integer.MAX_VALUE, 1)
     *     .mapToLong(i -> (long) i)
     *     .sum();
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the sum of the elements, or zero if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the sum is outside the {@code int} range
     * @see #average()
     * @see #reduce(int, IntBinaryOperator)
     */
    @SequentialOnly
    @TerminalOp
    public abstract int sum() throws IllegalStateException, ArithmeticException;

    /**
     * Returns the arithmetic mean of the elements, or an empty optional if the stream is empty.
     *
     * <p>The mean is computed from the exact sum, so it does not overflow even for streams of more than
     * 2<sup>32</sup> elements (unlike {@code java.util.stream.IntStream.average()}, whose {@code long} sum wraps).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(1, 2, 3, 4, 5).average();                       // returns OptionalDouble[3.0]
     *
     * IntStream.of(10, 20, 30).average();                          // returns OptionalDouble[20.0]
     *
     * IntStream.empty().average();                                 // returns OptionalDouble.empty()
     *
     * // Safe retrieval with default value
     * double avg = IntStream.of(100, 200).average().orElse(0.0);   // returns 150.0
     * }</pre>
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
     * IntSummaryStatistics stats = IntStream.of(1, 2, 3, 4, 5).summaryStatistics();
     * System.out.println("Count: " + stats.getCount());      // prints Count: 5
     * System.out.println("Sum: " + stats.getSum());          // prints Sum: 15
     * System.out.println("Min: " + stats.getMin());          // prints Min: 1
     * System.out.println("Max: " + stats.getMax());          // prints Max: 5
     * System.out.println("Average: " + stats.getAverage());  // prints Average: 3.0
     * }</pre>
     *
     * <p><b>Note on overflow:</b> {@link IntSummaryStatistics} keeps its sum in a {@code long} and never checks it, so
     * {@code getSum()} and {@code getAverage()} silently wrap when the true sum leaves the {@code long} range. That can
     * happen only for streams of more than 2<sup>32</sup> elements (for example {@code repeat}, {@code generate} or iterator
     * sources): {@code IntStream.repeat(Integer.MAX_VALUE, (1L << 32) + 4).summaryStatistics()} reports a negative sum and
     * an average of {@code -2.147483645E9}. Unlike this method, {@link #sum()} throws {@code ArithmeticException} instead
     * of wrapping, and {@link #average()} returns the exact mean ({@code 2.147483647E9} for the same data).
     *
     * <p>For a direct range or {@link #repeat(int, long)} source, this operation computes the statistics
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
    public abstract IntSummaryStatistics summaryStatistics() throws IllegalStateException;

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
     * // Get statistics and percentiles for a dataset
     * Pair<IntSummaryStatistics, Optional<Map<Percentage, Integer>>> result =
     *     IntStream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
     *         .summaryStatisticsAndPercentiles();
     *
     * IntSummaryStatistics stats = result.left();
     * System.out.println("Count: " + stats.getCount());      // 10
     * System.out.println("Sum: " + stats.getSum());          // 55
     * System.out.println("Min: " + stats.getMin());          // 1
     * System.out.println("Max: " + stats.getMax());          // 10
     * System.out.println("Average: " + stats.getAverage());  // 5.5
     *
     * // Access individual percentiles (the map covers a fixed set of Percentage keys, 0.0001% through 99.9999%)
     * result.right().ifPresent(percentiles -> {
     *     System.out.println("25th: " + percentiles.get(Percentage._25));  // 3
     *     System.out.println("50th: " + percentiles.get(Percentage._50));  // 6
     *     System.out.println("75th: " + percentiles.get(Percentage._75));  // 8
     * });
     *
     * // Empty stream returns empty percentiles
     * Pair<IntSummaryStatistics, Optional<Map<Percentage, Integer>>> empty =
     *     IntStream.empty().summaryStatisticsAndPercentiles();
     * // empty.right().isPresent() == false
     * }</pre>
     *
     * <p><b>Note on overflow:</b> as with {@link #summaryStatistics()}, the statistics' {@code getSum()} and
     * {@code getAverage()} silently wrap when the true sum leaves the {@code long} range, which takes more than
     * 2<sup>32</sup> elements (for example a large {@link #repeat(int, long)}); use {@link #average()} for a mean
     * computed from the exact total.
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; may buffer all elements in memory.
     *
     * @return a pair of summary statistics and an optional map from each {@link Percentage} to its value
     * @throws IllegalStateException if the stream is already closed
     */
    @ParallelSupported
    @TerminalOp
    public abstract Pair<IntSummaryStatistics, Optional<Map<Percentage, Integer>>> summaryStatisticsAndPercentiles() throws IllegalStateException;

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two sorted streams in order
     * IntStream.of(1, 3, 5)
     *       .mergeWith(IntStream.of(2, 4, 6), (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *       .toIntList();   // returns [1, 2, 3, 4, 5, 6]
     *
     * // Merge with TakeSecond preference
     * IntStream.of(10, 30)
     *       .mergeWith(IntStream.of(20, 40), (a, b) -> MergeResult.TAKE_SECOND)
     *       .toIntList();   // returns [20, 40, 10, 30] (remaining elements are appended)
     *
     * // Merge with empty stream
     * IntStream.of(1, 2, 3)
     *       .mergeWith(IntStream.empty(), (a, b) -> MergeResult.TAKE_FIRST)
     *       .toIntList();   // returns [1, 2, 3]
     * }</pre>
     *
     * <p>This is an intermediate operation. The merge itself pulls elements sequentially, while preserving parallel mode if this stream is parallel.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly sequential merge} (preserves parallel mode for downstream stages); does not buffer elements in memory.
     *
     * @param b the stream to merge with this stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return the merged stream
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream mergeWith(final IntStream b, final IntBiFunction<MergeResult> nextSelector)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(1, 2, 3)
     *          .zipWith(IntStream.of(10, 20, 30, 40),
     *                   (a, b) -> a + b)
     *          .toArray();   // returns [11, 22, 33]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the IntStream to be combined with the current IntStream. Must be {@code non-null}. Will be closed along with this stream.
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     * @see #zipWith(IntStream, int, int, IntBinaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream zipWith(IntStream b, IntBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p>The resulting stream will have the length of the shortest of the three streams.
     * If any stream is longer, its remaining elements are ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(1, 2, 3)
     *          .zipWith(IntStream.of(10, 20), IntStream.of(110, 120),
     *                   (a, b, c) -> a + b + c)
     *          .toArray();   // returns [121, 142]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the second IntStream to be combined with the current IntStream. Will be closed along with this IntStream.
     * @param c the third IntStream to be combined with the current IntStream. Will be closed along with this IntStream.
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     * @see #zipWith(IntStream, IntStream, int, int, int, IntTernaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream zipWith(IntStream b, IntStream c, IntTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(1, 2, 3)
     *          .zipWith(IntStream.of(10), 0, 0, (a, b) -> a + b)
     *          .toArray();   // returns [11, 2, 3]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the IntStream to be combined with the current IntStream. Will be closed along with this IntStream.
     * @param valueForNoneA the default value after this stream is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream zipWith(IntStream b, int valueForNoneA, int valueForNoneB, IntBinaryOperator zipFunction)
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
     * IntStream.of(1, 2, 3)
     *          .zipWith(IntStream.of(10), IntStream.of(100),
     *                   0, 0, 0,
     *                   (a, b, c) -> a + b + c)
     *          .toArray();   // returns [111, 2, 3]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the second IntStream to be combined with the current IntStream. Will be closed along with this IntStream.
     * @param c the third IntStream to be combined with the current IntStream. Will be closed along with this IntStream.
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
    public abstract IntStream zipWith(IntStream b, IntStream c, int valueForNoneA, int valueForNoneB, int valueForNoneC, IntTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream in which each {@code int} value is converted to {@code long}.
     *
     * <p>This operation performs a lossless conversion where each int value is widened to its
     * corresponding long value. This is useful when you need to perform operations that require
     * long precision or when combining with other long streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert to long stream for larger range operations
     * LongStream longStream = IntStream.of(1, 2, 3, 4, 5)
     *     .asLongStream();
     * longStream.forEach(System.out::println);   // prints: 1, 2, 3, 4, 5
     *
     * // Avoid overflow in calculations
     * long sum = IntStream.of(1_000_000, 1_000_000)
     *     .asLongStream()
     *     .map(l -> l * l)  // maps each value to its square as long
     *     .sum();           // returns 2_000_000_000_000L
     *
     * // Combine with long stream
     * LongStream combined = IntStream.range(1, 5)
     *     .asLongStream()
     *     .append(100L, 200L, 300L);
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a stream of the converted {@code long} values
     * @throws IllegalStateException if the stream is already closed
     * @see #asFloatStream()
     * @see #asDoubleStream()
     * @see #mapToLong(IntToLongFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract LongStream asLongStream() throws IllegalStateException;

    /**
     * Returns a stream in which each {@code int} value is converted to {@code float}.
     * Values that cannot be represented exactly are rounded.
     *
     * <p>This operation converts each int value to its float representation. Every value from
     * -2<sup>24</sup> through 2<sup>24</sup> is represented exactly; values outside that range may
     * lose precision because {@code float} has a 24-bit significand.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert integers to floats
     * FloatStream floatStream = IntStream.of(1, 2, 3, 4, 5)
     *     .asFloatStream();
     * floatStream.forEach(System.out::println);   // prints: 1.0, 2.0, 3.0, 4.0, 5.0
     *
     * // Perform floating-point operations
     * double average = IntStream.of(10, 20, 30, 40)
     *     .asFloatStream()
     *     .map(f -> f / 100.0f)     // maps to percentages
     *     .average()
     *     .orElse(0.0);             // returns approximately 0.25
     *
     * // Mix integer and float operations
     * FloatStream results = IntStream.range(1, 6)
     *     .asFloatStream()
     *     .map(f -> f * 1.5f);      // maps each value to itself times 1.5
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a stream of the converted {@code float} values
     * @throws IllegalStateException if the stream is already closed
     * @see #asLongStream()
     * @see #asDoubleStream()
     * @see #mapToFloat(IntToFloatFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract FloatStream asFloatStream() throws IllegalStateException;

    /**
     * Returns a stream in which each {@code int} value is converted to {@code double}.
     *
     * <p>This operation performs a lossless conversion where each int value is converted to its
     * exact double representation. All int values can be represented exactly as doubles since
     * double has 53 bits of precision (more than int's 32 bits).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert integers to doubles
     * DoubleStream doubleStream = IntStream.of(1, 2, 3, 4, 5)
     *     .asDoubleStream();
     * doubleStream.forEach(System.out::println);   // prints: 1.0, 2.0, 3.0, 4.0, 5.0
     *
     * // Calculate precise averages
     * double average = IntStream.of(10, 20, 30, 40, 50)
     *     .asDoubleStream()
     *     .average()
     *     .orElse(0.0);         // returns 30.0
     *
     * // Perform mathematical operations with high precision
     * DoubleStream results = IntStream.range(1, 11)
     *     .asDoubleStream()
     *     .map(Math::sqrt)   // maps each value to its square root
     *     .map(d -> d * 2);  // maps each result to double
     *
     * // Useful for statistical calculations
     * int[] scores = { 42, 56, 85 };
     * double mean = IntStream.of(scores).average().orElse(0.0);
     * double stdDev = IntStream.of(scores)
     *     .asDoubleStream()
     *     .map(d -> Math.pow(d - mean, 2))
     *     .average()
     *     .map(Math::sqrt)
     *     .orElse(0.0);
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a stream of the converted {@code double} values
     * @throws IllegalStateException if the stream is already closed
     * @see #asLongStream()
     * @see #asFloatStream()
     * @see #mapToDouble(IntToDoubleFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream asDoubleStream() throws IllegalStateException;

    /**
     * Returns a stream in which each {@code int} value is boxed as an {@link Integer}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Boxed stream of integers
     * IntStream.of(1, 2, 3)
     *       .boxed()
     *       .toList();   // returns [1, 2, 3]
     *
     * // Use boxed for generic operations
     * IntStream.of(5, 3, 1, 4, 2)
     *       .boxed()
     *       .sorted()
     *       .toList();   // returns [1, 2, 3, 4, 5]
     *
     * // Empty stream
     * IntStream.empty()
     *       .boxed()
     *       .toList();   // returns []
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a stream of the boxed values
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<Integer> boxed() throws IllegalStateException;

    /**
     * Returns a {@link java.util.stream.IntStream} over the elements of this stream.
     * The JDK stream has the same execution mode and uses the current pipeline order,
     * which upstream parallel stages may already have changed.
     *
     * <p>JDK terminal operations leave the stream open. Use try-with-resources to
     * close the returned JDK stream. Closing it also closes this stream and runs
     * its close handlers exactly once.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert to JDK stream for interop
     * java.util.stream.IntStream jdkStream = IntStream.of(1, 2, 3).toJdkStream();
     * jdkStream.sum();   // returns 6
     *
     * // Empty stream conversion
     * java.util.stream.IntStream empty = IntStream.empty().toJdkStream();
     * empty.count();   // returns 0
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
    public abstract java.util.stream.IntStream toJdkStream() throws IllegalStateException;

    /**
     * Applies {@code transfer} to a JDK stream view of this stream and wraps the resulting
     * JDK stream as an {@link IntStream}. The transformation runs immediately.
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
     * result is built with {@link #from(java.util.stream.IntStream)}, which switches a parallel JDK pipeline to sequential,
     * so its stages (for example a {@code map} added by {@code transfer}) run one element at a time, on whichever thread
     * pulls the next element of the result, never in the JDK common pool. Only the operations added to the result
     * afterwards run in parallel.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use JDK IntStream operations
     * IntStream.of(1, 2, 3, 4, 5)
     *     .transformViaJdkStream(s -> s.filter(i -> i % 2 == 0))
     *     .toArray();   // returns [2, 4]
     *
     * // Chain multiple JDK operations
     * IntStream.range(1, 10)
     *     .transformViaJdkStream(s -> s.map(i -> i * 2).limit(3))
     *     .toArray();   // returns [2, 4, 6]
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
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public IntStream transformViaJdkStream(final Function<? super java.util.stream.IntStream, ? extends java.util.stream.IntStream> transfer)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        return transformViaJdkStream(transfer, false);
    }

    /**
     * Applies {@code transfer} to a JDK stream view of this stream and wraps the resulting
     * JDK stream as an {@link IntStream}. If {@code deferred} is {@code true}, the transformation runs
     * when traversal needs the input. Closing the result before then closes this stream
     * without calling {@code transfer}. Otherwise the transformation runs immediately.
     *
     * <p>The function receives a JDK stream with this stream's current execution mode. Without deferral,
     * the result adopts the returned JDK pipeline's mode, and when both this stream and that pipeline are parallel
     * it also keeps this stream's parallel settings (maximum thread count, split strategy and executor); with
     * deferral, the outer stream starts sequential.
     * Closing the result also closes this stream. If the transfer function throws, this stream is closed before the
     * exception propagates: at this call when {@code deferred == false}, or at the first traversal of the result when
     * {@code deferred == true}. A {@code null} result of the transfer function fails the same way, with
     * {@code NullPointerException}.
     * In both modes the JDK pipeline returned by {@code transfer} is traversed sequentially, one element at a time, never
     * in the JDK common pool (see {@link #transformViaJdkStream(Function)}).
     *
     * <p>The JDK input view is closed with the result or on failure to construct it. This runs
     * handlers registered on that view even if the function returns an unrelated pipeline.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Immediate transformation
     * IntStream.of(1, 2, 3, 4, 5)
     *     .transformViaJdkStream(s -> s.filter(i -> i > 2), false)
     *     .toArray();   // returns [3, 4, 5]
     *
     * // Deferred transformation - useful for lazy evaluation
     * IntStream.of(1, 2, 3, 4, 5)
     *     .transformViaJdkStream(s -> s.map(i -> i * 2), true)
     *     .limit(3)
     *     .toArray();   // returns [2, 4, 6]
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
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public IntStream transformViaJdkStream(final Function<? super java.util.stream.IntStream, ? extends java.util.stream.IntStream> transfer,
            final boolean deferred) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(transfer, cs.transfer);

        if (deferred) {
            final DeferredTransfer<IntStream, IntIteratorEx> deferredTransfer = new DeferredTransfer<>(this,
                    () -> transferJdkInput(toJdkStream(), transfer, IntStream::from, "transfer returned null"), IntStream::iteratorEx, IntIteratorEx.empty());
            final IntIteratorEx iter = IntIteratorEx.deferEx(deferredTransfer);

            return new IteratorIntStream(iter, false, mergeCloseHandlers(deferredTransfer, closeHandlersForNewStream(), true));
        } else {
            // The transfer runs eagerly here, so a failure must close this stream (and its source) before propagating,
            // like transform/sps/psp; linkCloseToThisAfter does that and then links close on success.
            return linkCloseToThisAfter(() -> {
                final IntStream result = transferJdkInput(toJdkStream(), transfer, IntStream::from, "transfer returned null");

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
     * try (IntStream stream = IntStream.of(1, 2, 3)) {
     *     IntIterator iter = stream.iterator();
     *
     *     while (iter.hasNext()) {
     *         int value = iter.nextInt();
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
    public IntIterator iterator() throws IllegalStateException {
        assertNotClosed();

        warnIfCloseHandlers();

        return iteratorEx();
    }

    /**
     * Returns an extended IntIterator for this stream with additional functionality.
     * This is an internal method used by the stream framework to provide extended iteration capabilities.
     *
     * @return an IntIteratorEx providing extended iteration capabilities including advance() and count()
     * @throws IllegalStateException if the stream is already closed
     */
    abstract IntIteratorEx iteratorEx() throws IllegalStateException;

    // Internal traversal must not mark a private cycle as retained. Preserve acquisition
    // hooks on custom streams and leave any previously exposed cursor marked.
    final IntIteratorEx iteratorForPipeline() {
        if (getClass() == IteratorIntStream.class || this instanceof ParallelIteratorIntStream) {
            assertNotClosed();
            return ((IteratorIntStream) this).elements;
        }
        return iteratorEx();
    }

    /**
     * Returns an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create an empty stream
     * IntStream empty = IntStream.empty();
     * long count = empty.count();   // returns 0
     *
     * // Use an empty stream to omit optional values.
     * boolean includeExtras = false;
     * IntStream extras = includeExtras ? IntStream.of(2, 3) : IntStream.empty();
     * IntStream.of(1).append(extras).toArray();   // [1]
     * }</pre>
     *
     * @return an empty stream
     */
    public static IntStream empty() {
        return new ArrayIntStream(N.EMPTY_INT_ARRAY, true, null);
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
     * // Defer expensive stream creation
     * IntStream deferred = IntStream.defer(() -> {
     *     // This code runs when the stream is consumed, not when it is only closed
     *     System.out.println("Creating stream...");
     *     return IntStream.range(1, 1000000);
     * });
     *
     * // Stream is created when consumed
     * int sum = deferred.limit(10).sum();   // prints "Creating stream..."
     *
     * // Useful for conditional stream generation
     * AtomicBoolean useSmallRange = new AtomicBoolean(true);
     * IntStream conditional = IntStream.defer(() ->
     *     useSmallRange.get() ? IntStream.of(1, 2, 3) : IntStream.range(1, 100)
     * );
     * }</pre>
     *
     * @param supplier the supplier of the input stream
     * @return a sequential stream that obtains its input on demand
     * @throws IllegalArgumentException if {@code supplier} is {@code null}
     * @see Stream#defer(Supplier)
     */
    public static IntStream defer(final Supplier<? extends IntStream> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        // deep review 2026-11-30 (round 6, primitive defer): as Stream.defer (round 5, S-11) - the close handler never
        // invokes the supplier. Closing an untraversed deferred stream (close(), or an ordinary limit(0).toArray()) used
        // to call the supplier only to close what it returned, and a failing supplier made close() throw.
        final DeferredSupplier<IntStream> deferred = deferredSupplier(supplier);

        final IntIteratorEx.DeferredIterator iter = IntIteratorEx.deferEx(() -> {
            final IntStream source = deferred.get(); // null also when the deferred stream is already closed

            return source == null ? IntIteratorEx.empty() : source.iteratorEx();
        });

        // deep review 2026-11-30 (round 6, primitive defer): as Stream.defer (round 5, S-12) - the handler also stops the
        // iterator, first, so that it is stopped even if closing the supplied stream fails. An iterator obtained before
        // close() went on delivering the elements of the closed supplied stream (or, first asked after the close, failed
        // with IllegalStateException); it now reports no further elements. Run-once: a derived stage reaches the handler
        // both through its inherited handlers and through the deferred stream's own close().
        final IntStream result = IntStream.of(iter).onClose(deferred.closeHandler(iter));

        deferred.setDeferredStream(result);

        return result;
    }

    /**
     * Wraps a {@link java.util.stream.IntStream} in a stream with the same execution mode.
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
     * // Convert from JDK IntStream
     * java.util.stream.IntStream jdkStream = java.util.stream.IntStream.of(1, 2, 3, 4, 5);
     * IntStream stream = IntStream.from(jdkStream);
     * stream.forEach(System.out::println);
     *
     * // Chain with other operations
     * IntStream converted = IntStream.from(java.util.stream.IntStream.range(1, 10))
     *     .filter(i -> i % 2 == 0);
     * }</pre>
     *
     * @param stream the JDK stream to wrap, which may be {@code null}
     * @return a stream over the elements of the JDK stream
     */
    public static IntStream from(final java.util.stream.IntStream stream) {
        if (stream == null) {
            return empty();
        }

        try {
            // Pull the JDK pipeline sequentially. Only stages added to the adapter use our parallel settings.
            final boolean isParallel = stream.isParallel();
            final JdkInput<java.util.stream.IntStream, PrimitiveIterator.OfInt> input = new JdkInput<>(isParallel ? stream.sequential() : stream,
                    java.util.stream.IntStream::skip, java.util.stream.IntStream::iterator);
            final IntIteratorEx iterEx = new IntIteratorEx() {
                @Override
                public boolean hasNext() {
                    return input.hasNext();
                }

                @Override
                public int nextInt() throws NoSuchElementException {
                    return input.requireIterator().nextInt();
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
                public int[] toArray() {
                    final var source = input.direct();
                    if (source == null) {
                        return input.hasIterator() ? super.toArray() : N.EMPTY_INT_ARRAY;
                    }

                    final int[] result = source.toArray();
                    input.finish();
                    return result;
                }

                @Override
                public IntList toList() {
                    final var source = input.direct();
                    if (source == null) {
                        return input.hasIterator() ? super.toList() : new IntList();
                    }

                    final IntList result = IntList.of(source.toArray());
                    input.finish();
                    return result;
                }
            };

            final Collection<LocalRunnable> closeHandlers = mergeCloseHandlers(input, null);

            return isParallel
                    ? new ParallelIteratorIntStream(iterEx, false, checkMaxThreadNum(DEFAULT_MAX_THREAD_NUM, DEFAULT_ASYNC_EXECUTOR), DEFAULT_SPLIT_STRATEGY,
                            DEFAULT_ASYNC_EXECUTOR, false, closeHandlers)
                    : new IteratorIntStream(iterEx, false, closeHandlers);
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
     * // With non-null value
     * IntStream.ofNullable(42).forEach(System.out::println);   // prints 42
     *
     * // With null value
     * IntStream.ofNullable(null).count();   // returns 0
     *
     * // Useful in optional chaining
     * Integer value = Map.of("a", 1).get("b");
     * IntStream.ofNullable(value).forEach(System.out::println);
     * }</pre>
     *
     * @param e the element to include, or {@code null} for an empty stream
     * @return a stream containing zero or one element
     */
    public static IntStream ofNullable(final Integer e) {
        return e == null ? empty() : of(e);
    }

    /**
     * Returns a stream over the array in index order.
     * A {@code null} or empty array produces an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from varargs
     * IntStream.of(1, 2, 3, 4, 5).forEach(System.out::println);
     *
     * // Create stream from array
     * int[] numbers = {10, 20, 30, 40};
     * IntStream.of(numbers).sum();   // returns 100
     *
     * // Empty array
     * IntStream.of().count();   // returns 0
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @return a stream of the values in the array
     */
    public static IntStream of(final int... a) {
        return N.isEmpty(a) ? empty() : new ArrayIntStream(a);
    }

    /**
     * Returns a stream over the specified array range, from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). A {@code null} array has length zero.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] numbers = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
     *
     * // Get elements from index 2 to 5 (exclusive)
     * IntStream.of(numbers, 2, 5).toArray();   // returns [3, 4, 5]
     *
     * // Get first 3 elements
     * IntStream.of(numbers, 0, 3).toArray();   // returns [1, 2, 3]
     *
     * // Get last 3 elements
     * IntStream.of(numbers, 7, 10).toArray();   // returns [8, 9, 10]
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @param fromIndex the inclusive start index
     * @param toIndex the exclusive end index
     * @return a stream of the values in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex} exceeds the array length, or {@code fromIndex > toIndex}
     */
    public static IntStream of(final int[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : new ArrayIntStream(a, fromIndex, toIndex);
    }

    /**
     * Returns a stream over the array in index order.
     * A {@code null} or empty array produces an empty stream.
     * Each {@code null} element contributes {@code 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from Integer array
     * Integer[] values = {1, 2, 3, 4, 5};
     * IntStream.of(values).sum();   // returns 15
     *
     * // Works with boxed integers
     * Integer[] boxed = {Integer.valueOf(10), Integer.valueOf(20)};
     * IntStream.of(boxed).toArray();   // returns [10, 20]
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @return a stream of the unboxed values in the array
     */
    public static IntStream of(final Integer[] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).mapToInt(FI.unbox());
    }

    /**
     * Returns a stream over the specified array range, from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). A {@code null} array has length zero.
     * Each {@code null} element contributes {@code 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] values = {10, 20, 30, 40, 50};
     *
     * // Get middle elements
     * IntStream.of(values, 1, 4).toArray();   // returns [20, 30, 40]
     *
     * // Get first two elements
     * IntStream.of(values, 0, 2).sum();   // returns 30
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @param fromIndex the inclusive start index
     * @param toIndex the exclusive end index
     * @return a stream of the unboxed values in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex} exceeds the array length, or {@code fromIndex > toIndex}
     */
    public static IntStream of(final Integer[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : Stream.of(a, fromIndex, toIndex).mapToInt(FI.unbox());
    }

    /**
     * Returns a stream over the collection in iteration order.
     * A {@code null} or empty collection produces an empty stream.
     * Each {@code null} element contributes {@code 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // From ArrayList
     * List<Integer> list = Arrays.asList(1, 2, 3, 4, 5);
     * IntStream.of(list).sum();   // returns 15
     *
     * // From Set
     * Set<Integer> set = new HashSet<>(Arrays.asList(10, 20, 30));
     * IntStream.of(set).forEach(System.out::println);
     * }</pre>
     *
     * @param c the source collection, which may be {@code null}
     * @return a stream of the unboxed values in the collection
     */
    public static IntStream of(final Collection<? extends Integer> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        final List<?> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            final Object value = copies.getFirst();
            if (value == null || value instanceof Integer) {
                return repeat(value == null ? 0 : (Integer) value, copies.size());
            }
        }

        return Stream.of(ObjIteratorEx.ofCollectionIterator(c)).mapToInt(FI.unbox());
    }

    /**
     * Returns a stream over the remaining elements of {@code iterator}.
     * A {@code null} iterator produces an empty stream. Traversal advances the supplied
     * iterator, so do not use it independently while the stream is open. A short-circuiting
     * operation may leave elements unread. Closing the stream does not drain the iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // From IntIterator
     * IntIterator iterator = IntIterator.of(1, 2, 3, 4, 5);
     * IntStream.of(iterator).forEach(System.out::println);
     *
     * // From IntList iterator
     * IntList intList = IntList.of(10, 20, 30);
     * IntStream.of(intList.iterator()).sum();   // returns 60
     * }</pre>
     *
     * @param iterator the source iterator, which may be {@code null}
     * @return a stream over the remaining elements
     */
    public static IntStream of(final IntIterator iterator) {
        return iterator == null ? empty() : new IteratorIntStream(iterator);
    }

    /**
     * Returns a stream containing the value of {@code optional} if present.
     * A {@code null} or empty optional produces an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // From non-empty OptionalInt
     * OptionalInt opt = OptionalInt.of(42);
     * IntStream.of(opt).forEach(System.out::println);   // prints 42
     *
     * // From empty OptionalInt
     * OptionalInt empty = OptionalInt.empty();
     * IntStream.of(empty).count();   // returns 0
     *
     * // Chain with stream operations
     * IntStream.of(OptionalInt.of(10))
     *     .map(i -> i * 2)
     *     .sum();   // returns 20
     * }</pre>
     *
     * @param optional the optional to read, which may be {@code null}
     * @return a stream containing zero or one element
     */
    public static IntStream of(final OptionalInt optional) {
        return optional == null || optional.isEmpty() ? IntStream.empty() : IntStream.of(optional.get());
    }

    /**
     * Returns a stream containing the value of {@code optional} if present.
     * A {@code null} or empty optional produces an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // From JDK OptionalInt
     * java.util.OptionalInt jdkOpt = java.util.OptionalInt.of(100);
     * IntStream.of(jdkOpt).forEach(System.out::println);   // prints 100
     *
     * // From empty JDK OptionalInt
     * java.util.OptionalInt empty = java.util.OptionalInt.empty();
     * IntStream.of(empty).count();   // returns 0
     * }</pre>
     *
     * @param optional the optional to read, which may be {@code null}
     * @return a stream containing zero or one element
     */
    public static IntStream of(final java.util.OptionalInt optional) {
        return optional == null || optional.isEmpty() ? IntStream.empty() : IntStream.of(optional.getAsInt());
    }

    /**
     * Returns a stream over the remaining values of {@code buf}, from its current
     * position (inclusive) to its limit (exclusive). A {@code null} buffer produces an empty stream.
     *
     * <p>The window {@code [position, limit)} is fixed when this method is called. The elements are read from the
     * buffer when the stream is traversed (directly from its backing array when {@link IntBuffer#hasArray()} is
     * {@code true}, otherwise by absolute {@code get(int)} on a {@link IntBuffer#duplicate() duplicate} taken when this
     * method is called), so the stream is a live view of that window: a write to the buffer is seen by elements not
     * yet read. This method never changes the buffer's position or limit, and changing them afterwards (for example
     * with {@code limit(n)}, {@code flip()} or {@code clear()}) does not affect the stream, so the buffer remains
     * usable right away. For a buffer without an accessible backing array, exhaustion or stream closure
     * releases the stream's reference to the duplicate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // From IntBuffer
     * IntBuffer buffer = IntBuffer.allocate(5);
     * buffer.put(new int[]{1, 2, 3, 4, 5});
     * buffer.flip();               // position is reset to 0
     * IntStream.of(buffer).sum();  // returns 15
     *
     * // With positioned buffer
     * IntBuffer positioned = IntBuffer.wrap(new int[]{10, 20, 30, 40, 50});
     * positioned.position(2);              // starts from index 2
     * IntStream.of(positioned).toArray();  // returns [30, 40, 50]
     * }</pre>
     *
     * @param buf the source buffer, which may be {@code null}
     * @return a stream over the remaining values in the buffer
     */
    public static IntStream of(final IntBuffer buf) {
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
            return empty().map(i -> 0);
        }

        // Read through a duplicate taken now: it shares the content (so the stream stays a live view) but has its own
        // position and limit, so a later limit(n)/flip()/clear() on the caller's buffer cannot shrink the window under
        // the stream - get(int) checks the CURRENT limit and would throw mid-traversal. The array path above is immune.
        final BufferWindow<IntBuffer> window = new BufferWindow<>(buf.duplicate());

        return new IteratorIntStream(new IntIteratorEx() {
            @Override
            public boolean hasNext() {
                return window.view() != null;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                final int result = window.current().get(window.position());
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
            public int[] toArray() {
                final IntBuffer current = window.view();
                if (current == null) {
                    return N.EMPTY_INT_ARRAY;
                }

                final int[] result = new int[current.limit() - window.position()];
                current.get(window.position(), result);
                window.run();
                return result;
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
            }

            @Override
            public void closeResource() {
                window.run();
            }
        }, mergeCloseHandlers(window, null));
    }

    /**
     * Creates an IntStream of Unicode code points from a CharSequence.
     * Surrogate pairs are properly handled and converted to their code point values.
     * An unpaired (malformed) surrogate is neither rejected nor replaced: it is returned as its own {@code char} value,
     * as {@link CharSequence#codePoints()} does (for example, a lone high surrogate U+D83D after {@code 'a'} produces
     * {@code [97, 55357]}).
     * A {@code null} or empty input produces an empty stream.
     *
     * <p>The content is captured when this method is called ({@code str.toString()}, which for a {@code String} is
     * the string itself), so later changes to a mutable sequence such as a {@code StringBuilder} are not reflected.
     * For a non-{@code String} sequence that copy costs O(length) time and memory when this method is called, even if
     * the stream is short-circuited or never traversed. For a very large or computed {@code CharSequence}, use
     * {@code cs.codePoints()} with {@link #from(java.util.stream.IntStream)} instead, which reads lazily (the sequence
     * must then not change while that stream is in use).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Basic ASCII string
     * IntStream.ofCodePoints("Hello").toArray();   // returns [72, 101, 108, 108, 111]
     *
     * // String with emoji (surrogate pairs)
     * IntStream.ofCodePoints("Hello 😀")
     *     .forEach(cp -> System.out.println(cp + " = " + Character.toString(cp)));
     *
     * // Count unique code points
     * long uniqueCount = IntStream.ofCodePoints("programming")
     *     .distinct()
     *     .count();   // returns 8
     * }</pre>
     *
     * @param str the CharSequence to convert to code points; may be {@code null}
     * @return an IntStream containing the Unicode code points from the CharSequence,
     *         or an empty stream if {@code str} is {@code null} or empty
     */
    public static IntStream ofCodePoints(final CharSequence str) {
        if (Strings.isEmpty(str)) {
            return empty();
        }

        // Snapshot now, so emptiness and content are bound at the same moment (CharSequence.codePoints() on a
        // StringBuilder binds late), and walk the immutable copy directly instead of bridging a JDK pipeline.
        final String snapshot = str.toString();
        final int len = snapshot.length();

        return new IteratorIntStream(new IntIteratorEx() {
            private String s;
            private int cursor = 0;

            IntIteratorEx bind(final String initStr) {
                this.s = initStr;
                return this;
            }

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int cp = s.codePointAt(cursor);
                cursor += Character.charCount(cp);
                if (cursor >= len) {
                    s = null;
                }
                return cp;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || cursor >= len) {
                    return;
                }

                if (n >= len - cursor) {
                    cursor = len;
                    s = null;
                    return;
                }

                // Walk at most n code points (O(min(n, remaining chars)), same stepping as nextInt()). Counting the
                // whole remainder with codePointCount first made step(k) / repeated advance quadratic on non-Latin-1 text.
                int pos = cursor;

                for (long k = n; k > 0 && pos < len; k--) {
                    pos += Character.charCount(s.codePointAt(pos));
                }

                cursor = pos;
                if (cursor >= len) {
                    s = null;
                }
            }

            @Override
            public long count() {
                if (cursor >= len) {
                    return 0;
                }

                final long ret = s.codePointCount(cursor, len);
                cursor = len;
                s = null;
                return ret;
            }

            @Override
            public int[] toArray() {
                if (cursor >= len) {
                    return N.EMPTY_INT_ARRAY;
                }

                final int cpCount = s.codePointCount(cursor, len);
                final int[] result = new int[cpCount];

                for (int i = 0; i < cpCount; i++) {
                    final int cp = s.codePointAt(cursor);
                    result[i] = cp;
                    cursor += Character.charCount(cp);
                }

                s = null;
                return result;
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
            }
        }.bind(snapshot));
    }

    private static final Function<int[][], IntStream> flattMapper = IntStream::flatten;

    /**
     * Splits the total size into chunks based on the specified maximum chunk count.
     * <p>
     * The size of the chunks is larger first.
     * <p>
     * The length of returned IntStream may be less than the specified {@code maxChunkCount} if the input {@code totalSize} is less than {@code maxChunkCount}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Split 7 into 5 chunks with larger chunks first; mapper returns chunk size
     * IntStream.splitByChunkCount(7, 5, (fromIndex, toIndex) ->
     *     toIndex - fromIndex).toArray();   // returns [2, 2, 1, 1, 1]
     *
     * // Use the chunk boundaries to process an array
     * final int[] a = Array.rangeClosed(1, 7);
     * IntStream.splitByChunkCount(7, 5, (from, to) ->
     *     IntStream.of(a, from, to).sum()).toArray();   // returns [3, 7, 5, 6, 7] (chunk sums)
     * }</pre>
     *
     * <p>Skipping chunks or counting the remainder can bypass the mapper. A chunk is consumed even if its mapper throws.
     *
     * @param totalSize the total size to be split. It could be the size of an array, list, etc.
     * @param maxChunkCount the maximum number of chunks to split into
     * @param mapper a function that maps a chunk defined by its from index (inclusive) and to index (exclusive) to an int value in the resulting stream
     * @return an IntStream of the mapped chunk values
     * @throws IllegalArgumentException if {@code totalSize} is negative or {@code maxChunkCount} is not positive, or
     *         if {@code mapper} is {@code null}.
     * @see #splitByChunkCount(int, int, boolean, IntBinaryOperator)
     */
    public static IntStream splitByChunkCount(final int totalSize, final int maxChunkCount, final IntBinaryOperator mapper) throws IllegalArgumentException {
        return splitByChunkCount(totalSize, maxChunkCount, false, mapper);
    }

    /**
     * Splits the total size into chunks based on the specified maximum chunk count.
     * <p>
     * The size of the chunks can be either smaller or larger first based on the flag.
     * <p>
     * The length of returned IntStream may be less than the specified {@code maxChunkCount} if the input {@code totalSize} is less than {@code maxChunkCount}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Smaller chunks first: chunk sizes are [1, 1, 1, 2, 2]
     * IntStream.splitByChunkCount(7, 5, true, (fromIndex, toIndex) ->
     *     toIndex - fromIndex).toArray();   // returns [1, 1, 1, 2, 2]
     *
     * // Larger chunks first: chunk sizes are [2, 2, 1, 1, 1]
     * IntStream.splitByChunkCount(7, 5, false, (fromIndex, toIndex) ->
     *     toIndex - fromIndex).toArray();   // returns [2, 2, 1, 1, 1]
     * }</pre>
     *
     * <p>Skipping chunks or counting the remainder can bypass the mapper. A chunk is consumed even if its mapper throws.
     *
     * @param totalSize the total size to be split. It could be the size of an array, list, etc.
     * @param maxChunkCount the maximum number of chunks to split into
     * @param sizeSmallerFirst if {@code true}, smaller chunks will be created first; otherwise, larger chunks will be created first
     * @param mapper a function that maps a chunk defined by its from index (inclusive) and to index (exclusive) to an int value in the resulting stream
     * @return an IntStream of the mapped chunk values
     * @throws IllegalArgumentException if {@code totalSize} is negative or {@code maxChunkCount} is not positive, or
     *         if {@code mapper} is {@code null}.
     * @see Stream#splitByChunkCount(int, int, boolean, IntBiFunction)
     */
    public static IntStream splitByChunkCount(final int totalSize, final int maxChunkCount, final boolean sizeSmallerFirst, final IntBinaryOperator mapper)
            throws IllegalArgumentException {
        N.checkArgNotNegative(totalSize, cs.totalSize);
        N.checkArgPositive(maxChunkCount, cs.maxChunkCount);
        N.checkArgNotNull(mapper, cs.mapper);

        if (totalSize == 0) {
            return IntStream.empty();
        }

        final int count = Math.min(totalSize, maxChunkCount);
        final int largerCount = totalSize % count;
        final int smallerSize = totalSize / count;
        final int largerSize = largerCount == 0 ? smallerSize : smallerSize + 1;
        final int firstCount = sizeSmallerFirst ? count - largerCount : largerCount;
        final int firstSize = sizeSmallerFirst ? smallerSize : largerSize;
        final int secondSize = sizeSmallerFirst ? largerSize : smallerSize;

        return IntStream.of(new IntIteratorEx() {
            private int emitted;
            private int cursor;

            @Override
            public boolean hasNext() {
                return emitted < count;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (emitted >= count) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int start = cursor;
                cursor += emitted++ < firstCount ? firstSize : secondSize;
                return mapper.applyAsInt(start, cursor);
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n > 0) {
                    emitted += (int) Math.min(n, count - emitted);
                    // The skipped prefix spans at most two chunk sizes. Its end never exceeds totalSize.
                    final int first = Math.min(emitted, firstCount);
                    cursor = first * firstSize + (emitted - first) * secondSize;
                }
            }

            @Override
            public long count() {
                final int remaining = count - emitted;
                emitted = count;
                cursor = totalSize;
                return remaining;
            }
        });
    }

    /**
     * Returns a stream of the array elements in row order.
     * A {@code null} array produces an empty stream. Null rows are treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[][] matrix = {
     *     {1, 2, 3},
     *     {4, 5, 6},
     *     {7, 8, 9}
     * };
     * IntStream.flatten(matrix).toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9]
     *
     * // Process all elements in a matrix
     * int sum = IntStream.flatten(matrix).sum();   // returns 45
     * }</pre>
     *
     * @param a the two-dimensional array to flatten
     * @return a stream of the flattened elements
     */
    public static IntStream flatten(final int[][] a) {
        return concat(a);
    }

    /**
     * Returns a stream of the array elements in row order or column order.
     * Skips missing positions in shorter rows.
     * A {@code null} array produces an empty stream. Null rows are treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[][] matrix = {
     *     {1, 2, 3},
     *     {4, 5, 6},
     *     {7, 8, 9}
     * };
     *
     * // Horizontal (row by row)
     * IntStream.flatten(matrix, false).toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9]
     *
     * // Vertical (column by column)
     * IntStream.flatten(matrix, true).toArray();   // returns [1, 4, 7, 2, 5, 8, 3, 6, 9]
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
     */
    public static IntStream flatten(final int[][] a, final boolean vertically) {
        if (!vertically) {
            return concat(a);
        } else if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            return of(a[0]);
        }

        final VerticalCursor<int[]> cursor = new VerticalCursor<>(a);
        if (!cursor.hasNext()) {
            return empty();
        }

        return of(new IntIteratorEx() {
            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            @Override
            public int nextInt() {
                final int[] row = cursor.nextRow();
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
            public IntList toList() {
                if (!cursor.hasNext()) {
                    return new IntList();
                }

                final int[] result = new int[checkedArraySize(cursor.remaining)];
                for (int i = 0; i < result.length; i++) {
                    result[i] = nextInt();
                }
                cursor.count();
                return IntList.of(result);
            }
        });
    }

    /**
     * Returns a stream of the array elements in row order or column order.
     * Pads shorter rows to the length of the longest row using {@code valueForAlignment}.
     * A {@code null} array produces an empty stream. A {@code null} row receives only padding.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Flatten horizontally with padding
     * int[][] jagged = { {1, 2}, {3}, {4, 5, 6} };
     * IntStream.flatten(jagged, 0, false).toArray();   // returns [1, 2, 0, 3, 0, 0, 4, 5, 6]
     *
     * // Flatten vertically with padding
     * int[][] matrix = { {1, 2, 3}, {4, 5}, {6} };
     * IntStream.flatten(matrix, 0, true).toArray();   // returns [1, 4, 6, 2, 5, 0, 3, 0, 0]
     *
     * // Align with custom padding value
     * int[][] data = { {1, 2}, {3} };
     * IntStream.flatten(data, -1, false).toArray();   // returns [1, 2, 3, -1]
     * }</pre>
     *
     * <p>The width is fixed at this call. A single row is bound immediately. A direct skip or count
     * after construction takes constant time in either traversal order.
     *
     * @param a the two-dimensional array to flatten
     * @param valueForAlignment the value to use for missing positions in shorter rows
     * @param vertically {@code true} to read column by column, {@code false} to read row by row
     * @return a stream of the flattened elements
     */
    public static IntStream flatten(final int[][] a, final int valueForAlignment, final boolean vertically) {
        if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            // Sized from the rows at this call, like the vertical walk: a single row is taken here, as is.
            return of(a[0]);
        }

        final PaddedCursor<int[]> cursor = new PaddedCursor<>(a, vertically);
        if (!cursor.hasNext()) {
            return empty();
        }

        return of(new IntIteratorEx() {
            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            @Override
            public int nextInt() {
                final int[] row = cursor.nextRow();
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
            public IntList toList() {
                if (!cursor.hasNext()) {
                    return new IntList();
                }

                final int[] result = new int[checkedArraySize(cursor.remaining)];
                if (!vertically) {
                    cursor.copyRows(result, valueForAlignment == 0 ? null : (from, to) -> Arrays.fill(result, from, to, valueForAlignment));
                } else {
                    for (int i = 0; i < result.length; i++) {
                        result[i] = nextInt();
                    }
                }
                cursor.count();
                return IntList.of(result);
            }
        });
    }

    /**
     * Returns a stream of the elements of the three-dimensional array in nested index order.
     * A {@code null} array produces an empty stream. Null subarrays at any level are treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[][][] cube = {
     *     {{1, 2}, {3, 4}},
     *     {{5, 6}, {7, 8}}
     * };
     * IntStream.flatten(cube).toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8]
     *
     * // Process all elements
     * int sum = IntStream.flatten(cube).sum();   // returns 36
     * }</pre>
     *
     * @param a the three-dimensional array to flatten
     * @return a stream of the flattened elements
     */
    public static IntStream flatten(final int[][][] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).flatMapToInt(flattMapper);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code 1}.
     * The stream stops before {@code endExclusive}.
     * The stream is empty if {@code startInclusive >= endExclusive}.
     *
     * <p>On any unmodified {@code range} or {@code rangeClosed}, {@code min()}, {@code max()},
     * {@code last()} and {@code kthLargest(k)} take constant time and space for either step direction.</p>
     *
     * <p>Like the JDK's {@code IntStream.range}, the returned stream is known to be sorted, so {@code sorted()} returns it as is
     * and {@code distinct()}, {@code min()} and {@code top(n)} use their streaming sorted paths instead of buffering or hashing.
     * The same holds for {@link #rangeClosed(int, int)}, the ascending ({@code by > 0}) {@code range}/{@code rangeClosed}
     * overloads, {@link #ofIndices(int)} and {@link #ofIndices(int, int)} with a positive {@code step} (the {@code ofIndices}
     * overloads that take an {@code indexFunction} are not flagged, since the index function need not be monotone).
     *
     * <p>A range can hold more than {@code Integer.MAX_VALUE} elements (up to 2<sup>32</sup> - 1 for this method, as in
     * {@code range(Integer.MIN_VALUE, Integer.MAX_VALUE)}, and 2<sup>32</sup> for {@code rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE)}):
     * traversal, {@code skip}, {@code limit} and {@code count()} handle that exactly, but {@code toArray()} and {@code toIntList()}
     * of this and the other {@code range}/{@code rangeClosed} overloads throw {@link IllegalStateException} up front, without
     * allocating, when more than {@code Integer.MAX_VALUE - 8} (the maximum array size) elements remain.
     * Direct calls to {@link #sum()} and {@link #average()} on the returned stream take constant time.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate numbers from 0 to 9
     * IntStream.range(0, 10).toArray();   // returns [0, 1, 2, 3, 4, 5, 6, 7, 8, 9]
     *
     * // Use in loop-like operations
     * IntStream.range(1, 6).forEach(i -> System.out.println("Item " + i));
     *
     * // Empty stream when start >= end
     * IntStream.range(5, 5).count();   // returns 0
     * IntStream.range(10, 5).count();  // returns 0
     * }</pre>
     *
     * @param startInclusive the first value of a nonempty range
     * @param endExclusive the exclusive end of the range
     * @return a stream of values in the specified range
     */
    public static IntStream range(final int startInclusive, final int endExclusive) {
        if (startInclusive >= endExclusive) {
            return empty();
        }

        return new IteratorIntStream(new RangeIterator(startInclusive, 1, (long) endExclusive - startInclusive), true, null);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code by}.
     * The stream stops before {@code endExclusive}.
     * A step pointing away from the end produces an empty stream.
     * Equal bounds produce an empty stream.
     *
     * <p>An ascending range ({@code by > 0}) is known to be sorted, and {@code toArray()}/{@code toIntList()} are size-limited as described in {@link #range(int, int)}.
     * Direct calls to {@link #sum()} and {@link #average()} on the returned stream take constant time.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Even numbers from 0 to 10
     * IntStream.range(0, 10, 2).toArray();   // returns [0, 2, 4, 6, 8]
     *
     * // Counting down
     * IntStream.range(10, 0, -2).toArray();   // returns [10, 8, 6, 4, 2]
     *
     * // Every 5th number
     * IntStream.range(5, 25, 5).toArray();   // returns [5, 10, 15, 20]
     * }</pre>
     *
     * @param startInclusive the first value of a nonempty range
     * @param endExclusive the exclusive end of the range
     * @param by the nonzero step between successive values, positive for ascending ranges and negative for descending ranges
     * @return a stream of values in the specified range
     * @throws IllegalArgumentException if {@code by} is zero
     */
    public static IntStream range(final int startInclusive, final int endExclusive, final int by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("'by' cannot be zero");
        }

        if (endExclusive == startInclusive) {
            return empty();
        }

        if ((endExclusive > startInclusive && by < 0) || (endExclusive < startInclusive && by > 0)) {
            return empty();
        }

        final long span = (long) endExclusive - startInclusive;
        final long count = span / by + (span % by == 0 ? 0 : 1);

        return new IteratorIntStream(new RangeIterator(startInclusive, by, count), by > 0, null);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code 1}.
     * The stream includes {@code endInclusive} if a step lands on it.
     * The stream is empty if {@code startInclusive > endInclusive}.
     *
     * <p>The stream is known to be sorted, and {@code toArray()}/{@code toIntList()} are size-limited as described in {@link #range(int, int)}.
     * Direct calls to {@link #sum()} and {@link #average()} on the returned stream take constant time.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate numbers from 1 to 10 (both inclusive)
     * IntStream.rangeClosed(1, 10).toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9, 10]
     *
     * // Single element
     * IntStream.rangeClosed(5, 5).toArray();   // returns [5]
     *
     * // Empty stream when start > end
     * IntStream.rangeClosed(10, 5).count();   // returns 0
     * }</pre>
     *
     * @param startInclusive the first value of a nonempty range
     * @param endInclusive the inclusive end of the range
     * @return a stream of values in the specified range
     */
    public static IntStream rangeClosed(final int startInclusive, final int endInclusive) {
        if (startInclusive > endInclusive) {
            return empty();
        } else if (startInclusive == endInclusive) {
            return new ArrayIntStream(new int[] { startInclusive }, true, null); // one element: trivially sorted
        }

        return new IteratorIntStream(new RangeIterator(startInclusive, 1, (long) endInclusive - startInclusive + 1), true, null);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code by}.
     * The stream includes {@code endInclusive} if a step lands on it.
     * A step pointing away from the end produces an empty stream.
     * Equal bounds produce one element.
     *
     * <p>An ascending range ({@code by > 0}) is known to be sorted, and {@code toArray()}/{@code toIntList()} are size-limited as described in {@link #range(int, int)}.
     * Direct calls to {@link #sum()} and {@link #average()} on the returned stream take constant time.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Even numbers from 0 to 10 (inclusive)
     * IntStream.rangeClosed(0, 10, 2).toArray();   // returns [0, 2, 4, 6, 8, 10]
     *
     * // Counting down (inclusive)
     * IntStream.rangeClosed(10, 0, -2).toArray();   // returns [10, 8, 6, 4, 2, 0]
     *
     * // Every 3rd number
     * IntStream.rangeClosed(3, 15, 3).toArray();   // returns [3, 6, 9, 12, 15]
     * }</pre>
     *
     * @param startInclusive the first value of a nonempty range
     * @param endInclusive the inclusive end of the range
     * @param by the nonzero step between successive values, positive for ascending ranges and negative for descending ranges
     * @return a stream of values in the specified range
     * @throws IllegalArgumentException if {@code by} is zero
     */
    public static IntStream rangeClosed(final int startInclusive, final int endInclusive, final int by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("'by' cannot be zero");
        }

        if (endInclusive == startInclusive) {
            return new ArrayIntStream(new int[] { startInclusive }, true, null); // one element: trivially sorted
        }

        if ((endInclusive > startInclusive && by < 0) || (endInclusive < startInclusive && by > 0)) {
            return empty();
        }

        final long count = ((long) endInclusive - startInclusive) / by + 1;

        return new IteratorIntStream(new RangeIterator(startInclusive, by, count), by > 0, null);
    }

    // The aggregate shortcuts apply only to this cursor, never to a wrapper that may run user code.
    static final class RangeIterator extends IntIteratorEx implements PrimitiveSeries<Integer> {
        private final int by;
        private int next;
        private long cnt;

        private RangeIterator(final int start, final int by, final long count) {
            this.next = start;
            this.by = by;
            this.cnt = count;
        }

        @Override
        public Integer boxedAt(final long index) {
            return rawAt(index);
        }

        int rawAt(final long index) {
            return (int) (next + index * by);
        }

        @Override
        public boolean descending() {
            return by < 0;
        }

        @Override
        public void retainRank(final int rank, final boolean fromEnd) {
            if (cnt < rank) {
                cnt = 0;
                return;
            }

            next = (int) (next + (fromEnd ? cnt - rank : rank - 1L) * by);
            cnt = 1;
        }

        @Override
        public boolean hasNext() {
            return cnt > 0;
        }

        @Override
        public int nextInt() throws NoSuchElementException {
            if (cnt <= 0) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            cnt--;
            final int result = next;
            next += by;
            return result;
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

            if (n >= cnt) {
                cnt = 0;
                return;
            }

            cnt -= n;
            next = (int) (next + n * by);
        }

        @Override
        public long count() {
            final long ret = cnt;
            cnt = 0;
            return ret;
        }

        IntSummaryStatistics drainStatistics() {
            if (cnt == 0) {
                return new IntSummaryStatistics();
            }

            final long size = cnt;
            final int last = (int) (next + (size - 1) * by);
            return new IntSummaryStatistics(size, Math.min(next, last), Math.max(next, last), drainSum());
        }

        long drainSum() {
            final long size = count();

            // Every signed int occurs at most once, so even twice the sum of all the negative
            // values (the largest possible magnitude) fits in a long.
            return size * (2L * next + (size - 1) * by) / 2;
        }

        /**
         * @throws IllegalStateException if the number of remaining elements exceeds {@code Integer.MAX_VALUE - 8} (MAX_ARRAY_SIZE).
         */
        @Override
        public int[] toArray() throws IllegalStateException {
            if (cnt == 0) {
                return N.EMPTY_INT_ARRAY;
            }

            if (cnt > Integer.MAX_VALUE - 8) {
                throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + cnt);
            }

            final int[] result = new int[(int) cnt];
            int value = next;

            // A local value and a fixed array bound let the JIT optimize this as a counted loop.
            for (int i = 0; i < result.length; i++, value += by) {
                result[i] = value;
            }

            next = value;
            cnt = 0;

            return result;
        }

        @Override
        public IntList toList() {
            return hasNext() ? IntList.of(toArray()) : new IntList();
        }
    }

    /**
     * Returns a stream containing {@code n} copies of {@code element}.
     * A count of zero produces an empty stream.
     *
     * <p>{@code n} may exceed {@code Integer.MAX_VALUE}: traversal, {@code skip}, {@code limit} and {@code count()} handle
     * that exactly, but {@code toArray()} and {@code toIntList()} throw {@link IllegalStateException} up front, without
     * allocating, when more than {@code Integer.MAX_VALUE - 8} (the maximum array size) elements remain.
     *
     * <p>On the returned sequential stream, {@link #sum()} and {@link #average()} take constant time, even for large counts.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Repeat a value 5 times
     * IntStream.repeat(42, 5).toArray();   // returns [42, 42, 42, 42, 42]
     *
     * // Initialize an array with default value
     * int[] defaults = IntStream.repeat(0, 10).toArray();   // returns [0, 0, 0, 0, 0, 0, 0, 0, 0, 0]
     *
     * // Create a stream of same values for calculations
     * int sum = IntStream.repeat(10, 5).sum();   // returns 50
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
     */
    public static IntStream repeat(final int element, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return empty();
        } else if (n < 10) {
            return new ArrayIntStream(Array.repeat(element, (int) n), true, null);
        }

        class RepeatIterator extends IntIteratorEx implements RepeatedIntegral, RepeatedPrimitive<Integer> {
            private long cnt = n;

            @Override
            RepeatedPrimitive<Integer> repeatedSource() {
                return this;
            }

            @Override
            public Integer boxedAt(final long index) {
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
            public int nextInt() throws NoSuchElementException {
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
            public int[] toArray() throws IllegalStateException {
                if (cnt == 0) {
                    return N.EMPTY_INT_ARRAY;
                }

                if (cnt > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + cnt);
                }

                final int[] result = new int[(int) cnt];

                if (element != 0) {
                    Arrays.fill(result, element);
                }

                cnt = 0;

                return result;
            }

            @Override
            public IntList toList() {
                return cnt <= 0 ? new IntList() : IntList.of(toArray()); // toArray() rejects an over-limit cnt first
            }
        }

        return new IteratorIntStream(new RepeatIterator(), true, null);
    }

    /**
     * Returns an infinite stream of uniformly distributed pseudorandom {@code int} values
     * over the full range of the type. The source uses {@link java.util.concurrent.ThreadLocalRandom}.
     *
     * <p><b>Source of randomness:</b> each value is drawn from
     * {@link java.util.concurrent.ThreadLocalRandom#current()} of the thread that pulls it, so the stream is fast
     * and does not contend across threads. The values are <b>not</b> cryptographically secure and cannot be
     * seeded; callers that need unpredictable values should use {@link java.security.SecureRandom} directly, and
     * callers that need a reproducible sequence can pass their own generator to {@link #generate(IntSupplier)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate 10 random integers
     * IntStream.random().limit(10).toArray();
     *
     * // Generate random numbers and filter
     * IntStream.random()
     *     .limit(100)
     *     .filter(i -> i > 0)
     *     .limit(10)
     *     .forEach(System.out::println);
     * }</pre>
     *
     * @return an infinite stream of pseudorandom {@code int} values
     */
    public static IntStream random() {
        return generate(() -> ThreadLocalRandom.current().nextInt());
    }

    /**
     * Creates an infinite IntStream of uniformly distributed random integers within the specified range.
     *
     * <p><b>Source of randomness:</b> each value is drawn from
     * {@link java.util.concurrent.ThreadLocalRandom#current()} of the thread that pulls it, so the stream is fast
     * and does not contend across threads. The values are <b>not</b> cryptographically secure and cannot be
     * seeded; callers that need unpredictable values should use {@link java.security.SecureRandom} directly, and
     * callers that need a reproducible sequence can pass their own generator to {@link #generate(IntSupplier)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate random integers between 1 and 100
     * IntStream.random(1, 101).limit(10).toArray();
     *
     * // Generate 5 random dice rolls
     * IntStream.random(1, 7).limit(5).forEach(System.out::println);
     *
     * // Random ages between 18 and 65
     * int[] ages = IntStream.random(18, 66).limit(100).toArray();
     * }</pre>
     *
     * @param startInclusive the lower bound (inclusive)
     * @param endExclusive the upper bound (exclusive)
     * @return an infinite IntStream of random integers in the range [startInclusive, endExclusive)
     * @throws IllegalArgumentException if {@code startInclusive >= endExclusive}.
     */
    public static IntStream random(final int startInclusive, final int endExclusive) throws IllegalArgumentException {
        if (startInclusive >= endExclusive) {
            throw new IllegalArgumentException("'startInclusive' (" + startInclusive + ") must be less than 'endExclusive' (" + endExclusive + ")");
        }

        return generate(() -> ThreadLocalRandom.current().nextInt(startInclusive, endExclusive));
    }

    /**
     * Creates an IntStream of indices from 0 (inclusive) to the specified length or size (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate indices for array iteration
     * int[] array = {10, 20, 30, 40, 50};
     * IntStream.ofIndices(array.length).forEach(i ->
     *     System.out.println("Index " + i + ": " + array[i]));
     *
     * // Process list by indices
     * List<String> list = Arrays.asList("a", "b", "c");
     * IntStream.ofIndices(list.size()).toArray();   // returns [0, 1, 2]
     * }</pre>
     *
     * @param lengthOrSize the length or size of a collection, map, array, CharSequence, etc.
     * @return an IntStream of indices from 0 to {@code lengthOrSize} (exclusive)
     * @throws IllegalArgumentException if {@code lengthOrSize} is negative.
     * @see N#len(CharSequence) N.len(CharSequence)
     * @see N#len(int[]) N.len(int[])
     * @see N#len(Object[]) N.len(Object[])
     * @see N#size(Collection) N.size(Collection)
     * @see N#size(Map) N.size(Map)
     * @see N#forEach(int, int, Throwables.IntConsumer)
     */
    @Beta
    public static IntStream ofIndices(final int lengthOrSize) throws IllegalArgumentException {
        N.checkArgNotNegative(lengthOrSize, cs.lengthOrSize);

        return range(0, lengthOrSize);
    }

    /**
     * Creates an IntStream of indices from 0 to {@code lengthOrSize} (exclusive) with the specified step when {@code step} is positive,
     * or from {@code lengthOrSize} - 1 to 0 (inclusive) with the specified {@code step} when step is negative.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Forward iteration with step
     * IntStream.ofIndices(10, 2).toArray();   // returns [0, 2, 4, 6, 8]
     *
     * // Backward iteration
     * IntStream.ofIndices(5, -1).toArray();   // returns [4, 3, 2, 1, 0]
     *
     * // Process every 3rd element
     * int[] array = {1, 2, 3, 4, 5, 6, 7, 8, 9};
     * IntStream.ofIndices(array.length, 3)
     *     .forEach(i -> System.out.println(array[i]));   // prints 1, 4, 7
     * }</pre>
     *
     * @param lengthOrSize the length or size of a collection, map, array, CharSequence, etc.
     * @param step the increment value for each iteration in the range. It can be positive or negative but not zero.
     * @return an IntStream of indices from 0 to {@code lengthOrSize} (exclusive) with the specified step when it is positive,
     * or from {@code lengthOrSize} - 1 to 0 (inclusive) with the specified step when it is negative.
     * @throws IllegalArgumentException if {@code lengthOrSize} is negative, or if {@code step} is zero.
     * @see N#len(CharSequence) N.len(CharSequence)
     * @see N#len(int[]) N.len(int[])
     * @see N#len(Object[]) N.len(Object[])
     * @see N#size(Collection) N.size(Collection)
     * @see N#size(Map) N.size(Map)
     * @see N#forEach(int, int, int, Throwables.IntConsumer)
     */
    @Beta
    public static IntStream ofIndices(final int lengthOrSize, final int step) throws IllegalArgumentException {
        N.checkArgNotNegative(lengthOrSize, cs.lengthOrSize);
        N.checkArgument(step != 0, "The input parameter 'step' cannot be zero");

        if (step == 1) {
            return range(0, lengthOrSize);
        } else if (step < 0) {
            return range(lengthOrSize - 1, -1, step);
        } else {
            return range(0, lengthOrSize, step);
        }
    }

    /**
     * Creates an IntStream of indices from the given source using the provided index function.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find all occurrences of a value in an array
     * int[] source = { 1, 2, 3, 1, 5, 1 };
     * IntStream.ofIndices(source, (a, fromIndex) -> N.indexOf(a, 1, fromIndex)).toArray();   // returns [0, 3, 5]
     *
     * // Find all indices of a character in a string
     * String str = "hello world";
     * IntStream.ofIndices(str, (s, fromIndex) -> s.indexOf('o', fromIndex)).toArray();   // returns [4, 7]
     *
     * // Find all occurrences in a list
     * List<String> list = Arrays.asList("a", "b", "a", "c", "a");
     * IntStream.ofIndices(list, (l, fromIndex) -> N.indexOf(l, "a", fromIndex)).toArray();   // returns [0, 2, 4]
     * }</pre>
     *
     * @param <AC> the type of the source. It should be {@code array}, {@code Collection}, {@code PrimitiveList} or {@code CharSequence}.
     * @param source the source from which indices are generated; {@code null} gives an empty stream without calling {@code indexFunction}
     * @param indexFunction the function that returns the first index at or after the given start index, or a negative
     *        value (or {@code null}) if there is none, which ends the stream
     * @return an IntStream of indices
     * @throws IllegalArgumentException if {@code indexFunction} is {@code null}
     * @see #ofIndices(Object, int, int, ObjIntFunction)
     */
    @Beta
    public static <AC> IntStream ofIndices(final AC source, final ObjIntFunction<? super AC, Integer> indexFunction) throws IllegalArgumentException {
        return ofIndices(source, 0, 1, indexFunction);
    }

    /**
     * Creates an IntStream of indices from the given source starting from the specified index using the provided index function.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find all occurrences starting from a specific index
     * int[] source = { 1, 2, 3, 1, 5, 1 };
     * IntStream.ofIndices(source, 1, (a, fromIndex) -> N.indexOf(a, 1, fromIndex)).toArray();   // returns [3, 5]
     *
     * // Find indices starting after a position
     * String str = "hello world";
     * IntStream.ofIndices(str, 5, (s, fromIndex) -> s.indexOf('o', fromIndex)).toArray();   // returns [7]
     *
     * // Find occurrences in a list starting from index 2
     * List<String> list = Arrays.asList("a", "b", "a", "c", "a");
     * IntStream.ofIndices(list, 2, (l, fromIndex) -> N.indexOf(l, "a", fromIndex)).toArray();   // returns [2, 4]
     * }</pre>
     *
     * @param <AC> the type of the source. It should be {@code array}, {@code Collection}, {@code PrimitiveList} or {@code CharSequence}.
     * @param source the source from which indices are generated; {@code null} gives an empty stream without calling {@code indexFunction}
     * @param fromIndex the starting index from which to generate indices
     * @param indexFunction the function that returns the first index at or after the given start index, or a negative
     *        value (or {@code null}) if there is none, which ends the stream
     * @return an IntStream of indices
     * @throws IllegalArgumentException if {@code fromIndex} is negative, or if {@code indexFunction} is {@code null}.
     * @see #ofIndices(Object, int, int, ObjIntFunction)
     */
    @Beta
    public static <AC> IntStream ofIndices(final AC source, final int fromIndex, final ObjIntFunction<? super AC, Integer> indexFunction)
            throws IllegalArgumentException {
        return ofIndices(source, fromIndex, 1, indexFunction);
    }

    /**
     * Creates an IntStream of indices from the given source starting from the specified index,
     * advancing by the specified increment, using the provided index function.
     * A positive increment iterates forward; a negative increment iterates backward.
     * If an index lookup fails during manual iteration, the next pull retries that lookup from the same starting index.
     * A lookup or source length check cannot recursively probe or read the same result iterator.
     * Such a call throws {@link IllegalStateException} and leaves the original lookup in progress.
     *
     * <p>The first element is {@code indexFunction.apply(source, fromIndex)}; after an index {@code i} has been returned,
     * the next lookup is {@code indexFunction.apply(source, i + increment)}. The stream ends when the function returns a
     * negative value or {@code null}, when {@code i + increment} is negative, or - for a positive {@code increment} -
     * when {@code i + increment} is not less than the length of the source (a source of another type than the ones
     * listed for {@code AC} is searched up to index {@code Integer.MAX_VALUE}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Forwards:
     * int[] source = { 1, 2, 3, 1, 5, 1};
     * IntStream.ofIndices(source, (a, fromIndex) -> N.indexOf(a, 1, fromIndex)).println();     // [0, 3, 5]
     * IntStream.ofIndices(source, 1, (a, fromIndex) -> N.indexOf(a, 1, fromIndex)).println();  // [3, 5]
     *
     * // Backwards
     * IntStream.ofIndices(source, 5, -1, (a, fromIndex) -> N.lastIndexOf(a, 1, fromIndex)).println();  // [5, 3, 0]
     * IntStream.ofIndices(source, 4, -1, (a, fromIndex) -> N.lastIndexOf(a, 1, fromIndex)).println();  // [3, 0]
     *
     * // Backwards from length - 1 over an empty source: empty, not an exception
     * int[] empty = {};
     * IntStream.ofIndices(empty, empty.length - 1, -1, (a, fromIndex) -> N.lastIndexOf(a, 1, fromIndex)).println();   // []
     * }</pre>
     *
     * <p>With a negative {@code increment}, a negative {@code fromIndex} returns an empty stream without calling {@code indexFunction};
     * with a positive {@code increment}, a negative {@code fromIndex} is rejected.
     *
     * <p>The source is read lazily: the first lookup and the source length (array length, collection/list size or
     * char-sequence length) are read while the stream is traversed, not when it is created, so indices of elements
     * added to a mutable source such as a {@code List}, {@code IntList} or {@code StringBuilder} before or during traversal are found.
     *
     * @param <AC> the type of the source. It should be {@code array}, {@code Collection}, {@code PrimitiveList} or {@code CharSequence}.
     * @param source the source from which indices are generated; {@code null} gives an empty stream without calling {@code indexFunction}
     * @param fromIndex the starting index from which to generate indices
     * @param increment the increment value for generating indices (can be positive or negative but not zero)
     * @param indexFunction the function that returns the first index at or after (for a negative {@code increment}: at or
     *        before) the given start index, or a negative value (or {@code null}) if there is none, which ends the stream
     * @return an IntStream of indices
     * @throws IllegalArgumentException if {@code fromIndex} is negative and {@code increment} is not negative, or if {@code increment} is zero,
     *         or if {@code indexFunction} is {@code null}.
     */
    @Beta
    public static <AC> IntStream ofIndices(final AC source, final int fromIndex, final int increment, final ObjIntFunction<? super AC, Integer> indexFunction)
            throws IllegalArgumentException {
        if (increment >= 0) {
            N.checkArgNotNegative(fromIndex, cs.fromIndex);
        }

        N.checkArgument(increment != 0, "'increment' cannot be zero");
        N.checkArgNotNull(indexFunction, cs.indexFunction);

        // A backward search starting before index 0 - typically fromIndex = length - 1 over an empty source - has
        // nothing to find, like N.lastIndexOf(a, x, -1) and ofIndices(0, -1); return empty instead of rejecting it.
        if (source == null || fromIndex < 0) {
            return IntStream.empty();
        }

        final class IndexIterator extends IntIteratorEx {
            private AC input;
            private ObjIntFunction<? super AC, Integer> lookup;
            private int index;
            private byte state = UNTESTED;

            IndexIterator(final AC input, final int start, final ObjIntFunction<? super AC, Integer> lookup) {
                this.input = input;
                this.index = start;
                this.lookup = lookup;
            }

            @Override
            public boolean hasNext() {
                if (state != UNTESTED && state != UNBUFFERED) {
                    checkSelection(state == SELECTING);
                    return state == BUFFERED;
                }

                // Both size() and the lookup can call back into this iterator. Keep the old position until both return.
                final byte previous = state;
                state = SELECTING;
                try {
                    final long from = previous == UNTESTED ? index : (long) index + increment;
                    if (previous == UNTESTED || (from >= 0 && (increment < 0 || from < sourceLength(input)))) {
                        final Integer match = lookup.apply(input, (int) from);
                        if (match != null && match >= 0) {
                            index = match;
                            state = BUFFERED;
                            return true;
                        }
                    }
                } catch (final Throwable failure) {
                    state = previous;
                    throw failure;
                }

                input = null;
                lookup = null;
                state = EXHAUSTED;
                return false;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return index;
            }
        }

        return new IteratorIntStream(new IndexIterator(source, fromIndex, indexFunction));
    }

    // Returns the exclusive upper bound on valid int indices; unknown source types allow indices up to Integer.MAX_VALUE inclusive.
    private static long sourceLength(final Object source) {
        if (source.getClass().isArray()) {
            return Array.getLength(source);
        } else if (source instanceof Collection<?> c) {
            return c.size();
        } else if (source instanceof PrimitiveList<?, ?, ?> list) {
            return list.size();
        } else if (source instanceof CharSequence seq) {
            return seq.length();
        } else {
            return Integer.MAX_VALUE + 1L;
        }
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
     * // Create a stream with external iteration control
     * final AtomicInteger counter = new AtomicInteger(0);
     * IntStream.iterate(() -> counter.get() < 5, () -> counter.getAndIncrement())
     *     .toArray();   // returns [0, 1, 2, 3, 4]
     *
     * // Read from iterator until empty
     * Iterator<Integer> iter = Arrays.asList(10, 20, 30).iterator();
     * IntStream.iterate(iter::hasNext, () -> iter.next())
     *     .sum();   // returns 60
     * }</pre>
     *
     * @param hasNext a supplier that determines whether to produce another element
     * @param next the supplier of successive elements
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code next} is {@code null}.
     * @see Stream#iterate(BooleanSupplier, Supplier)
     */
    public static IntStream iterate(final BooleanSupplier hasNext, final IntSupplier next) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(next, cs.next);

        return of(IntIterator.generate(hasNext, next));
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
     * // Generate numbers with external control
     * final AtomicBoolean cont = new AtomicBoolean(true);
     * IntStream.iterate(0, () -> cont.get(), i -> i + 1)
     *     .limit(5)
     *     .toArray();   // returns [0, 1, 2, 3, 4]
     *
     * // Conditional generation based on external state
     * AtomicInteger remaining = new AtomicInteger(10);
     * IntStream.iterate(1, () -> remaining.getAndDecrement() > 0, i -> i * 2)
     *     .toArray();
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext a supplier that determines whether to produce another element
     * @param f a function that computes the next candidate from the preceding value
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, BooleanSupplier, java.util.function.UnaryOperator)
     */
    public static IntStream iterate(final int init, final BooleanSupplier hasNext, final IntUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return of(IntIterator.generate(hasNext, new IntSupplier() {
            private int value = init;
            private boolean first = true;

            @Override
            public int getAsInt() {
                if (first) {
                    first = false;
                } else {
                    value = f.applyAsInt(value);
                }
                return value;
            }
        }));
    }

    /**
     * Returns a stream that tests {@code init} and each successive value produced by {@code f}.
     * The first candidate that fails {@code hasNext} is excluded. Once {@code hasNext} returns {@code false}, the stream remains exhausted.
     *
     * <p>When iterating manually, a retry after a transient predicate failure tests the same
     * candidate again. If {@code f} throws, a retry applies it to the same previous value.
     *
     * <p>A recursive read of the same iterator from the predicate or step function throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate powers of 2 less than 100
     * IntStream.iterate(1, i -> i < 100, i -> i * 2)
     *     .toArray();   // returns [1, 2, 4, 8, 16, 32, 64]
     *
     * // Countdown
     * IntStream.iterate(10, i -> i >= 0, i -> i - 1)
     *     .toArray();   // returns [10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0]
     *
     * // Generate multiples of 5 less than 50
     * IntStream.iterate(5, i -> i < 50, i -> i + 5)
     *     .toArray();   // returns [5, 10, 15, 20, 25, 30, 35, 40, 45]
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext a predicate that tests each candidate before it is emitted
     * @param f a function that computes the next candidate from the preceding value
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, java.util.function.Predicate, java.util.function.UnaryOperator)
     */
    public static IntStream iterate(final int init, final IntPredicate hasNext, final IntUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        final class ConditionalIterator extends IntIteratorEx {
            private IntPredicate condition;
            private IntUnaryOperator step;
            private int candidate;
            private byte state = UNTESTED;

            ConditionalIterator(final int seed, final IntPredicate condition, final IntUnaryOperator step) {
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
                        candidate = step.applyAsInt(candidate);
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
            public int nextInt() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return candidate;
            }
        }

        return new IteratorIntStream(new ConditionalIterator(init, hasNext, f));
    }

    /**
     * Returns an infinite stream starting with {@code init}. Each subsequent element is
     * the result of applying {@code f} to the preceding element.
     *
     * <p>Calling this iterator's {@code nextInt()} from {@code f} throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Infinite sequence of powers of 2
     * IntStream.iterate(1, i -> i * 2)
     *     .limit(10)
     *     .toArray();   // returns [1, 2, 4, 8, 16, 32, 64, 128, 256, 512]
     *
     * // Natural numbers starting from 1
     * IntStream.iterate(1, i -> i + 1)
     *     .limit(5)
     *     .toArray();   // returns [1, 2, 3, 4, 5]
     *
     * // Countdown from 10
     * IntStream.iterate(10, i -> i - 1)
     *     .limit(5)
     *     .toArray();   // returns [10, 9, 8, 7, 6]
     * }</pre>
     *
     * @param init the initial value
     * @param f a function that computes the next candidate from the preceding value
     * @return an infinite stream of the generated elements
     * @throws IllegalArgumentException if {@code f} is {@code null}
     * @see Stream#iterate(Object, java.util.function.UnaryOperator)
     */
    public static IntStream iterate(final int init, final IntUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(f, cs.f);

        return new IteratorIntStream(new IntIteratorEx() {
            private int cur = init;
            // The seed is already available. Only later reads need a call to the step function.
            private byte state = BUFFERED;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                if (state == UNBUFFERED) {
                    state = SELECTING;
                    try {
                        cur = f.applyAsInt(cur);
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
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate constant stream
     * IntStream.generate(() -> 42)
     *     .limit(5)
     *     .toArray();   // returns [42, 42, 42, 42, 42]
     *
     * // Generate random numbers
     * Random rand = new Random();
     * IntStream.generate(rand::nextInt)
     *     .limit(10)
     *     .toArray();
     *
     * // Generate from external source
     * final AtomicInteger counter = new AtomicInteger();
     * IntStream.generate(counter::incrementAndGet)
     *     .limit(5)
     *     .toArray();   // returns [1, 2, 3, 4, 5]
     * }</pre>
     *
     * @param s the supplier of successive elements
     * @return an infinite stream of the supplied elements
     * @throws IllegalArgumentException if {@code s} is {@code null}
     * @see Stream#generate(Supplier)
     */
    public static IntStream generate(final IntSupplier s) throws IllegalArgumentException {
        N.checkArgNotNull(s, cs.s);

        return new IteratorIntStream(new IntIteratorEx() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                return s.getAsInt();
            }
        });
    }

    /**
     * Returns a stream that traverses the supplied arrays in order, one at a time.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate multiple int arrays
     * int[] arr1 = {1, 2, 3};
     * int[] arr2 = {4, 5};
     * int[] arr3 = {6, 7, 8};
     * IntStream.concat(arr1, arr2, arr3).toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8]
     *
     * // Concatenate with empty arrays
     * IntStream.concat(new int[]{1, 2}, new int[]{}, new int[]{3}).toArray();   // returns [1, 2, 3]
     * }</pre>
     *
     * @param a the arrays of ints to concatenate ({@code null} arrays are treated as empty).
     *        The arrays are not copied. Each row is selected when traversal reaches it.
     * @return an IntStream containing all the ints from the input arrays
     * @see Stream#concat(Object[][])
     */
    @SafeVarargs
    public static IntStream concat(final int[]... a) {
        // No of(a[0]) shortcut for a single row (review 2026-11-26): rows are read when they are traversed, as in
        // r148, so a row replaced in the outer array before traversal is the one returned.
        if (N.isEmpty(a)) {
            return empty();
        }

        // A constructor argument avoids retaining the caller's outer array in a synthetic
        // field. Once the last row is selected, only that row is needed.
        final class Rows extends IntIteratorEx {
            private int[][] rows;
            private int[] current;
            private int next;
            private int cursor;
            private int length;

            Rows(final int[][] rows) {
                this.rows = rows;
            }

            @Override
            public boolean hasNext() {
                return cursor < length || nextRow();
            }

            private boolean nextRow() {
                while (rows != null) {
                    final int[] row = rows[next++];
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
            public int nextInt() throws NoSuchElementException {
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
            public int[] toArray() {
                final long total = remainingCount();
                if (total > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + total);
                }

                final int[] result = total == 0 ? N.EMPTY_INT_ARRAY : new int[(int) total];
                int pos = length - cursor;

                if (pos > 0) {
                    System.arraycopy(current, cursor, result, 0, pos);
                }

                if (rows != null) {
                    for (int i = next; i < rows.length; i++) {
                        final int[] row = rows[i];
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
            public IntList toList() {
                return IntList.of(toArray());
            }
        }

        return of(new Rows(a));
    }

    /**
     * Returns a stream that traverses the supplied iterators in order, one at a time.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate multiple IntIterators
     * IntIterator iter1 = IntIterator.of(1, 2, 3);
     * IntIterator iter2 = IntIterator.of(4, 5);
     * IntStream.concat(iter1, iter2).toArray();   // returns [1, 2, 3, 4, 5]
     *
     * // Concatenate from different sources
     * IntList list = IntList.of(1, 2);
     * IntIterator iter = IntIterator.of(3, 4);
     * IntStream.concat(list.iterator(), iter).sum();   // returns 10
     * }</pre>
     *
     * @param a the IntIterators to concatenate ({@code null} iterators are treated as empty)
     * @return an IntStream containing all the ints from the input IntIterators in order
     * @see Stream#concat(Iterator[])
     */
    @SafeVarargs
    public static IntStream concat(final IntIterator... a) {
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
     * <p>The inputs are opened lazily, one after the other: an input stream that is already closed is not rejected by
     * this method but fails with {@code IllegalStateException} when the traversal reaches it (unlike {@code zip} and
     * {@code merge}, which open their inputs when they are called). The returned stream is sequential, also when an
     * input stream is parallel.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate multiple IntStreams
     * IntStream stream1 = IntStream.of(1, 2, 3);
     * IntStream stream2 = IntStream.of(4, 5);
     * IntStream stream3 = IntStream.of(6, 7);
     * IntStream.concat(stream1, stream2, stream3).toArray();   // returns [1, 2, 3, 4, 5, 6, 7]
     *
     * // Concatenate range streams
     * IntStream.concat(IntStream.range(1, 3), IntStream.range(10, 12)).toArray();   // returns [1, 2, 10, 11]
     * }</pre>
     *
     * @param a the IntStreams to concatenate ({@code null} streams are treated as empty)
     * @return an IntStream containing all the ints from the input IntStreams in order
     * @see Stream#concat(Stream[])
     */
    @SafeVarargs
    public static IntStream concat(final IntStream... a) {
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
     * // Concatenate a list of int arrays
     * List<int[]> arrays = Arrays.asList(
     *     new int[]{1, 2},
     *     new int[]{3, 4, 5},
     *     new int[]{6}
     * );
     * IntStream.concat(arrays).toArray();   // returns [1, 2, 3, 4, 5, 6]
     *
     * // Concatenate dynamically created arrays
     * List<int[]> chunks = new ArrayList<>();
     * chunks.add(new int[]{1, 2});
     * chunks.add(new int[]{3});
     * IntStream.concat(chunks).sum();   // returns 6
     * }</pre>
     *
     * @param c the list of int arrays to concatenate ({@code null} arrays are treated as empty)
     * @return an IntStream containing all the ints from the input list of int arrays
     * @see Stream#concat(Object[][])
     */
    @Beta
    public static IntStream concat(final List<int[]> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        final List<?> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            final Object row = copies.getFirst();
            if (row == null) {
                return empty();
            }
            if (row instanceof int[] values) {
                if (values.length == 0) {
                    return empty();
                }

                return new IteratorIntStream(new ArrayIntStream.ArrayCycleIterator(values, 0, values.length, copies.size()));
            }
        }

        final ArrayChunks<int[]> chunks = new ArrayChunks<>(c, a -> a.length);

        return of(new IntIteratorEx() {
            @Override
            public boolean hasNext() {
                return chunks.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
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
            public IntList toList() {
                if (!chunks.hasNext()) {
                    return new IntList();
                }

                final int size = chunks.stableSize();
                if (size >= 0) {
                    final int[] result = new int[size];
                    int offset = chunks.current.length - chunks.cursor;
                    System.arraycopy(chunks.current, chunks.cursor, result, 0, offset);
                    chunks.discardRow();

                    for (int[] next = chunks.nextRow(); next != null; next = chunks.nextRow()) {
                        if (next.length == 1) {
                            result[offset++] = next[0];
                        } else {
                            System.arraycopy(next, 0, result, offset, next.length);
                            offset += next.length;
                        }
                    }

                    return IntList.of(result);
                }

                final IntList values = IntList.of(Arrays.copyOfRange(chunks.current, chunks.cursor, chunks.current.length));
                chunks.discardRow();

                for (int[] next = chunks.nextRow(); next != null; next = chunks.nextRow()) {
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
     * <p>The inputs are opened lazily, one after the other: an input stream that is already closed is not rejected by
     * this method but fails with {@code IllegalStateException} when the traversal reaches it (unlike {@code zip} and
     * {@code merge}, which open their inputs when they are called). The returned stream is sequential, also when an
     * input stream is parallel.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate a collection of IntStreams
     * List<IntStream> streams = Arrays.asList(
     *     IntStream.of(1, 2),
     *     IntStream.of(3, 4),
     *     IntStream.of(5)
     * );
     * IntStream.concat(streams).toArray();   // returns [1, 2, 3, 4, 5]
     *
     * // Concatenate dynamically generated streams
     * List<IntStream> rangeStreams = new ArrayList<>();
     * rangeStreams.add(IntStream.range(0, 3));
     * rangeStreams.add(IntStream.range(10, 13));
     * IntStream.concat(rangeStreams).toArray();   // returns [0, 1, 2, 10, 11, 12]
     * }</pre>
     *
     * @param streams the collection of IntStreams to concatenate; {@code null} elements are treated as empty streams
     * @return an IntStream containing all the ints from the input collection of IntStreams
     * @see Stream#concat(Collection)
     */
    public static IntStream concat(final Collection<? extends IntStream> streams) {
        if (N.isEmpty(streams)) {
            return empty();
        }

        final ConcatSources<IntStream> sources = new ConcatSources<>(streams);
        final class ConcatIterator extends IntIteratorEx implements Concatenated {
            private ConcatCursor<IntStream, IntIteratorEx> owner;

            ConcatIterator(final ConcatSources<IntStream> inputs) {
                owner = new ConcatCursor<>(inputs, IntStream::iteratorForPipeline);
            }

            @Override
            public ConcatCursor<?, ?> cursor() {
                return owner;
            }

            @Override
            public boolean hasNext() {
                final ConcatCursor<IntStream, IntIteratorEx> state = owner;
                return state != null && state.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                final ConcatCursor<IntStream, IntIteratorEx> state = owner;
                if (state == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                return state.nextInput().input.nextInt();
            }

            @Override
            public long count() {
                final ConcatCursor<IntStream, IntIteratorEx> state = owner;
                long result = 0;
                while (state != null && state.hasNext()) {
                    final ConcatCursor<IntStream, IntIteratorEx> leaf = state.nextInput();
                    // A known size allows bulk counting without omitting any source callbacks.
                    if (leaf.input.remainingForCount() >= 0) {
                        result = Math.addExact(result, leaf.input.count());
                    } else {
                        leaf.input.nextInt();
                        result = Math.incrementExact(result);
                    }
                }
                return result;
            }

            @Override
            public IntList toList() {
                final ConcatCursor<IntStream, IntIteratorEx> state = owner;
                IntList result = null;
                while (state != null && state.hasNext()) {
                    final ConcatCursor<IntStream, IntIteratorEx> leaf = state.nextInput();

                    if (leaf.source instanceof ArrayIntStream) {
                        final int[] part = leaf.input.toArray();
                        if (result == null) {
                            result = IntList.of(part);
                        } else {
                            result.addAll(part);
                        }
                    } else {
                        if (result == null) {
                            result = new IntList();
                        }
                        result.add(leaf.input.nextInt());
                    }
                }
                return result == null ? new IntList() : result;
            }

            @Override
            public void closeResource() {
                // Detach the whole path. A buffered producer may still hold its local cursor.
                final ConcatCursor<IntStream, IntIteratorEx> state = owner;
                if (state != null) {
                    state.closed = true;
                    owner = null;
                }
            }
        }

        final ConcatIterator concatIter = new ConcatIterator(sources);
        return new IteratorIntStream(concatIter).onClose(concatIter::closeResource).onClose(newCloseHandler(sources));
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
     * // Concatenate a collection of IntIterators
     * List<IntIterator> iterators = Arrays.asList(
     *     IntIterator.of(1, 2),
     *     IntIterator.of(3, 4, 5),
     *     IntIterator.of(6)
     * );
     * IntStream.concatIterators(iterators).toArray();   // returns [1, 2, 3, 4, 5, 6]
     *
     * // Concatenate from mixed sources
     * List<IntIterator> iters = new ArrayList<>();
     * iters.add(IntList.of(1, 2).iterator());
     * iters.add(IntIterator.of(3, 4));
     * IntStream.concatIterators(iters).sum();   // returns 10
     * }</pre>
     *
     * @param intIterators the collection of IntIterators to concatenate ({@code null} iterators are treated as empty)
     * @return an IntStream containing all the ints from the input collection of IntIterators
     * @see Stream#concatIterators(Collection)
     */
    @Beta
    public static IntStream concatIterators(final Collection<? extends IntIterator> intIterators) {
        if (N.isEmpty(intIterators)) {
            return empty();
        }

        final BorrowedIterators<IntIterator> inputs = new BorrowedIterators<>(intIterators);
        return new IteratorIntStream(new IntIteratorEx() {
            @Override
            public boolean hasNext() {
                return inputs.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return inputs.nextInput().nextInt();
            }
        });
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] a = {1, 2, 3};
     * int[] b = {4, 5};
     * IntStream.zip(a, b, (x, y) -> x + y)
     *       .toIntList();   // returns [5, 7]
     * }</pre>
     *
     * @param a the first int array ({@code null} is treated as empty)
     * @param b the second int array ({@code null} is treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see #zip(int[], int[], int, int, IntBinaryOperator)
     */
    public static IntStream zip(final int[] a, final int[] b, final IntBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) || N.isEmpty(b)) {
            return empty();
        }

        return new IteratorIntStream(new IntIteratorEx() {
            private final int len = N.min(N.len(a), N.len(b));
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return zipFunction.applyAsInt(a[cursor], b[cursor++]);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextInt() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public IntList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final int[] result = new int[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return IntList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextInt();
                }

                return IntList.of(result);
            }
        });
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] a = {1, 2, 3};
     * int[] b = {4, 5};
     * int[] c = {7, 8};
     * IntStream.zip(a, b, c, (x, y, z) -> x + y + z)
     *       .toIntList();   // returns [12, 15]
     * }</pre>
     *
     * @param a the first int array ({@code null} is treated as empty)
     * @param b the second int array ({@code null} is treated as empty)
     * @param c the third int array ({@code null} is treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see #zip(int[], int[], int[], int, int, int, IntTernaryOperator)
     */
    public static IntStream zip(final int[] a, final int[] b, final int[] c, final IntTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) || N.isEmpty(b) || N.isEmpty(c)) {
            return empty();
        }

        return new IteratorIntStream(new IntIteratorEx() {
            private final int len = N.min(N.len(a), N.len(b), N.len(c));
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return zipFunction.applyAsInt(a[cursor], b[cursor], c[cursor++]);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextInt() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public IntList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final int[] result = new int[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return IntList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextInt();
                }

                return IntList.of(result);
            }
        });
    }

    /**
     * Combines pairs of {@code int} values in iterator order using {@code zipFunction}.
     * Stops when an input cannot complete the next row. A {@code null} iterator is empty.
     *
     * <p>When the same iterator occurs more than once, its columns draw successive values. A call to
     * {@code hasNext()} may consume an incomplete final group from that iterator. Distinct iterators
     * must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator a = IntIterator.of(1, 2, 3);
     * IntIterator b = IntIterator.of(4, 5);
     * IntStream.zip(a, b, (x, y) -> x * y)
     *       .toIntList();   // returns [4, 10]
     * }</pre>
     *
     * <p>When iterating manually, if a later input throws, a retry keeps the values already read for that
     * pair. An exception from the zip function consumes the complete pair.
     * Once any input reports its end, the iterator stops probing all inputs.
     * Recursively probing or reading the result iterator from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first int iterator. Can be {@code null} (treated as empty)
     * @param b the second int iterator. Can be {@code null} (treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see #zip(IntIterator, IntIterator, int, int, IntBinaryOperator)
     */
    public static IntStream zip(final IntIterator a, final IntIterator b, final IntBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor arguments avoid retaining exhausted inputs in synthetic capture fields.
        class ZipIterator extends IntIteratorEx {
            private IntIterator iterA;
            private IntIterator iterB;
            private byte state;
            private byte filled;
            private int valueA;

            ZipIterator(final IntIterator iterA, final IntIterator iterB) {
                final ZipInputs<IntIterator> shared = ZipInputs.aliases(iterA, iterB, null, false, StreamBase::zipIntColumn);
                this.iterA = shared == null ? (iterA == null ? IntIterator.empty() : iterA) : shared.first();
                this.iterB = shared == null ? (iterB == null ? IntIterator.empty() : iterB) : shared.second();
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
            public int nextInt() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int valueB;
                state = SELECTING;
                try {
                    if (filled == 0) {
                        valueA = iterA.nextInt();
                        filled = 1;
                    }

                    valueB = iterB.nextInt();
                } finally {
                    state = UNBUFFERED;
                }

                // Only input failures leave the tuple pending. A failing zip function consumes it.
                filled = 0;
                return zipFunction.applyAsInt(valueA, valueB);
            }
        }

        return new IteratorIntStream(new ZipIterator(a, b));
    }

    /**
     * Combines triples of {@code int} values in iterator order using {@code zipFunction}.
     * Stops when an input cannot complete the next row. A {@code null} iterator is empty.
     *
     * <p>When the same iterator occurs more than once, its columns draw successive values. A call to
     * {@code hasNext()} may consume an incomplete final group from that iterator. Distinct iterators
     * must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator a = IntIterator.of(1, 2, 3);
     * IntIterator b = IntIterator.of(4, 5);
     * IntIterator c = IntIterator.of(7, 8);
     * IntStream.zip(a, b, c, (x, y, z) -> x + y + z)
     *       .toIntList();   // returns [12, 15]
     * }</pre>
     *
     * <p>When iterating manually, if a later input throws, a retry keeps the values already read for that
     * triple. An exception from the zip function consumes the complete triple.
     * Once any input reports its end, the iterator stops probing all inputs.
     * Recursively probing or reading the result iterator from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first int iterator. Can be {@code null} (treated as empty)
     * @param b the second int iterator. Can be {@code null} (treated as empty)
     * @param c the third int iterator. Can be {@code null} (treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see #zip(IntIterator, IntIterator, IntIterator, int, int, int, IntTernaryOperator)
     */
    public static IntStream zip(final IntIterator a, final IntIterator b, final IntIterator c, final IntTernaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor arguments avoid retaining exhausted inputs in synthetic capture fields.
        class ZipIterator extends IntIteratorEx {
            private IntIterator iterA;
            private IntIterator iterB;
            private IntIterator iterC;
            private byte state;
            private byte filled;
            private int valueA;
            private int valueB;

            ZipIterator(final IntIterator iterA, final IntIterator iterB, final IntIterator iterC) {
                final ZipInputs<IntIterator> shared = iterA == null || iterB == null || iterC == null ? null
                        : ZipInputs.aliases(iterA, iterB, iterC, false, StreamBase::zipIntColumn);
                this.iterA = shared == null ? (iterA == null ? IntIterator.empty() : iterA) : shared.first();
                this.iterB = shared == null ? (iterB == null ? IntIterator.empty() : iterB) : shared.second();
                this.iterC = shared == null ? (iterC == null ? IntIterator.empty() : iterC) : shared.third();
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
            public int nextInt() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int valueC;
                state = SELECTING;
                try {
                    if (filled == 0) {
                        valueA = iterA.nextInt();
                        filled = 1;
                    }

                    if (filled == 1) {
                        valueB = iterB.nextInt();
                        filled = 2;
                    }

                    valueC = iterC.nextInt();
                } finally {
                    state = UNBUFFERED;
                }

                // Only input failures leave the tuple pending. A failing zip function consumes it.
                filled = 0;
                return zipFunction.applyAsInt(valueA, valueB, valueC);
            }
        }

        return new IteratorIntStream(new ZipIterator(a, b, c));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     * Closing the result closes the input streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream a = IntStream.of(1, 2, 3);
     * IntStream b = IntStream.of(10, 20);
     * IntStream.zip(a, b, (x, y) -> x + y)
     *       .toIntList();   // returns [11, 22]
     * }</pre>
     *
     * @param a the first IntStream ({@code null} is treated as an empty stream)
     * @param b the second IntStream ({@code null} is treated as an empty stream)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see #zip(IntStream, IntStream, int, int, IntBinaryOperator)
     */
    public static IntStream zip(final IntStream a, final IntStream b, final IntBinaryOperator zipFunction)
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
     * IntStream a = IntStream.of(1, 2, 3);
     * IntStream b = IntStream.of(4, 5);
     * IntStream c = IntStream.of(7, 8);
     * IntStream.zip(a, b, c, (x, y, z) -> x * y * z)
     *       .toIntList();   // returns [28, 80]
     * }</pre>
     *
     * @param a the first IntStream ({@code null} is treated as an empty stream)
     * @param b the second IntStream ({@code null} is treated as an empty stream)
     * @param c the third IntStream ({@code null} is treated as an empty stream)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @see #zip(IntStream, IntStream, IntStream, int, int, int, IntTernaryOperator)
     */
    public static IntStream zip(final IntStream a, final IntStream b, final IntStream c, final IntTernaryOperator zipFunction)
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
     * List<IntStream> streams = Arrays.asList(
     *     IntStream.of(1, 2, 3),
     *     IntStream.of(4, 5),
     *     IntStream.of(7, 8)
     * );
     * IntStream.zip(streams, values -> IntStream.of(values).sum())
     *       .toIntList();   // returns [12, 15]
     * }</pre>
     *
     * <p><b>Note:</b> This overload boxes each combined value: {@code zipFunction} returns a boxed
     * {@link Integer} which is then unboxed back to {@code int}. For performance-critical paths prefer
     * the typed two-stream / three-stream overloads (which use {@link IntBinaryOperator} /
     * {@link IntTernaryOperator} and avoid boxing).
     *
     * @param streams the collection of int streams to zip; its contents are snapshotted, and {@code null} streams are treated as empty
     * @param zipFunction the function to combine arrays of values from the streams; it must not return {@code null}
     * @return a stream of combined values. Empty if the collection is empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if there are more than {@code Integer.MAX_VALUE - 8} columns or any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see #zip(Collection, int[], IntNFunction)
     */
    public static IntStream zip(final Collection<? extends IntStream> streams, final IntNFunction<Integer> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        //noinspection resource
        return Stream.zip(streams, zipFunction).mapToInt(UNBOX_ZIP_RESULT);
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] a = {1, 2, 3};
     * int[] b = {4, 5};
     * IntStream.zip(a, b, 0, 10, (x, y) -> x + y)
     *       .toIntList();   // returns [5, 7, 13]
     * }</pre>
     *
     * <p>A pair on which {@code zipFunction} throws is consumed: a retried {@code next()} returns the following pair.
     *
     * @param a the first int array ({@code null} is treated as empty)
     * @param b the second int array ({@code null} is treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see #zip(int[], int[], IntBinaryOperator)
     */
    public static IntStream zip(final int[] a, final int[] b, final int valueForNoneA, final int valueForNoneB, final IntBinaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) && N.isEmpty(b)) {
            return empty();
        }

        return new IteratorIntStream(new IntIteratorEx() {
            private final int aLen = N.len(a), bLen = N.len(b), len = N.max(aLen, bLen);
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-12-04 coordinator (from G21): the cursor moves first, so a pair on which zipFunction
                // throws is dropped, as in every other zip of Stream and Seq (it used to be retried by the next call).
                final int idx = cursor++;

                return zipFunction.applyAsInt(idx < aLen ? a[idx] : valueForNoneA, idx < bLen ? b[idx] : valueForNoneB);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextInt() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public IntList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final int[] result = new int[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return IntList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextInt();
                }

                return IntList.of(result);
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
     * int[] a = {1, 2, 3};
     * int[] b = {4, 5};
     * int[] c = {7};
     * IntStream.zip(a, b, c, 0, 10, 20, (x, y, z) -> x + y + z)
     *       .toIntList();   // returns [12, 27, 33]
     * }</pre>
     *
     * <p>A triple on which {@code zipFunction} throws is consumed: a retried {@code next()} returns the following triple.
     *
     * @param a the first int array ({@code null} is treated as empty)
     * @param b the second int array ({@code null} is treated as empty)
     * @param c the third int array ({@code null} is treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see #zip(int[], int[], int[], IntTernaryOperator)
     */
    public static IntStream zip(final int[] a, final int[] b, final int[] c, final int valueForNoneA, final int valueForNoneB, final int valueForNoneC,
            final IntTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) && N.isEmpty(b) && N.isEmpty(c)) {
            return empty();
        }

        return new IteratorIntStream(new IntIteratorEx() {
            private final int aLen = N.len(a), bLen = N.len(b), cLen = N.len(c), len = N.max(aLen, bLen, cLen);
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-12-04 coordinator (from G21): the cursor moves first, so a triple on which zipFunction
                // throws is dropped, as in every other zip of Stream and Seq (it used to be retried by the next call).
                final int idx = cursor++;

                return zipFunction.applyAsInt(idx < aLen ? a[idx] : valueForNoneA, idx < bLen ? b[idx] : valueForNoneB, idx < cLen ? c[idx] : valueForNoneC);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextInt() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public IntList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final int[] result = new int[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return IntList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextInt();
                }

                return IntList.of(result);
            }
        });
    }

    /**
     * Combines pairs of {@code int} values in iterator order using {@code zipFunction}.
     * Uses each column's default for missing values until all inputs end. A {@code null} iterator is empty.
     *
     * <p>Repeated columns draw successive values from the same iterator and share its first end signal.
     * Distinct iterators must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator a = IntIterator.of(1, 2, 3);
     * IntIterator b = IntIterator.of(4, 5);
     * IntStream.zip(a, b, 0, 10, (x, y) -> x + y)
     *       .toIntList();   // returns [5, 7, 13]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current pair are kept: the next call completes that pair from the failed input on,
     * so no element is lost and the later pairs are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining input drains. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first int iterator, may be {@code null} (treated as empty)
     * @param b the second int iterator, may be {@code null} (treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see #zip(IntIterator, IntIterator, IntBinaryOperator)
     */
    public static IntStream zip(final IntIterator a, final IntIterator b, final int valueForNoneA, final int valueForNoneB, final IntBinaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor parameters avoid hidden captures that would retain each input after its field is cleared.
        class ZipIterator extends IntIteratorEx {
            private IntIterator iterA;
            private IntIterator iterB;
            private boolean reading;

            ZipIterator(final IntIterator iterA, final IntIterator iterB) {
                final ZipInputs<IntIterator> shared = ZipInputs.aliases(iterA, iterB, null, true, StreamBase::zipIntColumn);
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
            public int nextInt() throws NoSuchElementException {
                checkSelection(reading);
                final int nextA;
                final int nextB;

                // Only a successfully read input needs to be replayed after a later failure.
                reading = true;
                try {
                    nextA = hasA() ? iterA.nextInt() : valueForNoneA;

                    try {
                        nextB = hasB() ? iterB.nextInt() : valueForNoneB;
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

                return zipFunction.applyAsInt(nextA, nextB);
            }

            // Puts the element read from iterA for a pair that a failure of iterB interrupted back in front of iterA:
            // the next call reads it again.
            private void pushBackA(final int element) {
                final IntIterator input = iterA;

                iterA = new IntIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public int nextInt() {
                        iterA = input;
                        return element;
                    }
                };
            }
        }

        return new IteratorIntStream(new ZipIterator(a, b));
    }

    /**
     * Combines triples of {@code int} values in iterator order using {@code zipFunction}.
     * Uses each column's default for missing values until all inputs end. A {@code null} iterator is empty.
     *
     * <p>Repeated columns draw successive values from the same iterator and share its first end signal.
     * Distinct iterators must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator a = IntIterator.of(1, 2, 3);
     * IntIterator b = IntIterator.of(4, 5);
     * IntIterator c = IntIterator.of(7);
     * IntStream.zip(a, b, c, 0, 10, 20, (x, y, z) -> x + y + z)
     *       .toIntList();   // returns [12, 27, 33]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current triple are kept: the next call completes that triple from the failed input
     * on, so no element is lost and the later triples are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining inputs drain. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first int iterator, may be {@code null} (treated as empty)
     * @param b the second int iterator, may be {@code null} (treated as empty)
     * @param c the third int iterator, may be {@code null} (treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see #zip(IntIterator, IntIterator, IntIterator, IntTernaryOperator)
     */
    public static IntStream zip(final IntIterator a, final IntIterator b, final IntIterator c, final int valueForNoneA, final int valueForNoneB,
            final int valueForNoneC, final IntTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor parameters avoid hidden captures that would retain each input after its field is cleared.
        class ZipIterator extends IntIteratorEx {
            private IntIterator iterA;
            private IntIterator iterB;
            private IntIterator iterC;
            private boolean reading;

            ZipIterator(final IntIterator iterA, final IntIterator iterB, final IntIterator iterC) {
                final ZipInputs<IntIterator> shared = ZipInputs.aliases(iterA, iterB, iterC, true, StreamBase::zipIntColumn);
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
            public int nextInt() throws NoSuchElementException {
                checkSelection(reading);
                final int nextA;
                final int nextB;
                final int nextC;

                // Only a successfully read input needs to be replayed after a later failure.
                reading = true;
                try {
                    nextA = hasA() ? iterA.nextInt() : valueForNoneA;

                    try {
                        nextB = hasB() ? iterB.nextInt() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        if (iterA != null) {
                            pushBackA(nextA);
                        }
                        throw e;
                    }

                    try {
                        nextC = hasC() ? iterC.nextInt() : valueForNoneC;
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

                return zipFunction.applyAsInt(nextA, nextB, nextC);
            }

            // Puts the element read from iterA for a triple that a failure of iterB or iterC interrupted back in front of iterA:
            // the next call reads it again.
            private void pushBackA(final int element) {
                final IntIterator input = iterA;

                iterA = new IntIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public int nextInt() {
                        iterA = input;
                        return element;
                    }
                };
            }

            // Puts the element read from iterB for a triple that a failure of iterC interrupted back in front of iterB:
            // the next call reads it again.
            private void pushBackB(final int element) {
                final IntIterator input = iterB;

                iterB = new IntIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public int nextInt() {
                        iterB = input;
                        return element;
                    }
                };
            }
        }

        return new IteratorIntStream(new ZipIterator(a, b, c));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     * Closing the result closes the input streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream a = IntStream.of(1, 2, 3);
     * IntStream b = IntStream.of(4, 5);
     * IntStream.zip(a, b, 0, 10, (x, y) -> x + y)
     *       .toIntList();   // returns [5, 7, 13]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current pair are kept: the next call completes that pair from the failed input on,
     * so no element is lost and the later pairs are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining input drains. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first int stream ({@code null} is treated as an empty stream)
     * @param b the second int stream ({@code null} is treated as an empty stream)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of combined values that will close the input streams when closed
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see #zip(IntStream, IntStream, IntBinaryOperator)
     */
    public static IntStream zip(final IntStream a, final IntStream b, final int valueForNoneA, final int valueForNoneB, final IntBinaryOperator zipFunction)
            throws IllegalArgumentException, IllegalStateException {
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
     * IntStream a = IntStream.of(1, 2, 3);
     * IntStream b = IntStream.of(4, 5);
     * IntStream c = IntStream.of(7);
     * IntStream.zip(a, b, c, 0, 10, 20, (x, y, z) -> x + y + z)
     *       .toIntList();   // returns [12, 27, 33]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current triple are kept: the next call completes that triple from the failed input
     * on, so no element is lost and the later triples are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining inputs drain. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first int stream ({@code null} is treated as an empty stream)
     * @param b the second int stream ({@code null} is treated as an empty stream)
     * @param c the third int stream ({@code null} is treated as an empty stream)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of combined values that will close the input streams when closed
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @see #zip(IntStream, IntStream, IntStream, IntTernaryOperator)
     */
    public static IntStream zip(final IntStream a, final IntStream b, final IntStream c, final int valueForNoneA, final int valueForNoneB,
            final int valueForNoneC, final IntTernaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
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
     * List<IntStream> streams = Arrays.asList(
     *     IntStream.of(1, 2, 3),
     *     IntStream.of(4, 5),
     *     IntStream.of(7)
     * );
     * int[] defaults = {0, 10, 20};
     * IntStream.zip(streams, defaults, values -> IntStream.of(values).sum())
     *       .toIntList();   // returns [12, 27, 33]
     * }</pre>
     *
     * <p><b>Note:</b> This overload boxes each combined value: {@code zipFunction} returns a boxed
     * {@link Integer} which is then unboxed back to {@code int}. For performance-critical paths prefer
     * the typed two-stream / three-stream overloads (which use {@link IntBinaryOperator} /
     * {@link IntTernaryOperator} and avoid boxing).
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current tuple are kept: the next call completes that tuple from the failed input
     * on, so no element is lost and the later tuples are not shifted.</p>
     *
     * @param streams the collection of int streams to zip; its contents are snapshotted, and {@code null} streams are treated as empty
     * @param valuesForNone array of default values, must have same size as streams collection.
     *        It is copied when this method is called; later changes to it are not seen
     * @param zipFunction the function to combine arrays of values from the streams; it must not return {@code null}
     * @return a stream of combined values that will close all input streams when closed
     * @throws IllegalArgumentException if the size of {@code valuesForNone} doesn't match the size of {@code streams},
     *         or if {@code zipFunction} is {@code null}.
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if there are more than {@code Integer.MAX_VALUE - 8} columns or any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see #zip(Collection, IntNFunction)
     */
    public static IntStream zip(final Collection<? extends IntStream> streams, final int[] valuesForNone, final IntNFunction<Integer> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        //noinspection resource
        return Stream.zip(streams, valuesForNone, zipFunction).mapToInt(UNBOX_ZIP_RESULT);
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p>This method is useful for merging sorted arrays while maintaining order, or for implementing
     * custom merge strategies. The selector is called with the next available elements from both arrays.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two sorted arrays
     * int[] array1 = {1, 3, 5};
     * int[] array2 = {2, 4, 6};
     * IntStream.merge(array1, array2,
     *     (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toIntList();   // returns [1, 2, 3, 4, 5, 6]
     *
     * // Merge with empty array
     * IntStream.merge(new int[]{1, 2}, new int[]{},
     *     (a, b) -> MergeResult.TAKE_FIRST)
     *     .toIntList();   // returns [1, 2]
     * }</pre>
     *
     * @param a the first int array ({@code null} is treated as empty)
     * @param b the second int array ({@code null} is treated as empty)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a new IntStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see #merge(int[], int[], int[], IntBiFunction)
     * @see Stream#merge(Object[], Object[], BiFunction)
     */
    public static IntStream merge(final int[] a, final int[] b, final IntBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        if (N.isEmpty(a)) {
            return of(b);
        } else if (N.isEmpty(b)) {
            return of(a);
        }

        return new IteratorIntStream(new IntIteratorEx() {
            private final int lenA = a.length;
            private final int lenB = b.length;
            private int cursorA = 0;
            private int cursorB = 0;

            @Override
            public boolean hasNext() {
                return cursorA < lenA || cursorB < lenB;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (cursorA < lenA) {
                    if (cursorB >= lenB) {
                        return a[cursorA++];
                    }

                    final int aVal = a[cursorA];
                    final int bVal = b[cursorB];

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
                    nextInt();
                    result++;
                }

                // No selector runs on the remaining suffix. Use the current cursors after any nested reads.
                result += lenA - cursorA;
                result += lenB - cursorB;
                cursorA = lenA;
                cursorB = lenB;
                return result;
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextInt() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public IntList toList() {
                final long remaining = (long) (lenA - cursorA) + (lenB - cursorB);

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final int[] result = new int[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    if (!hasNext()) {
                        return IntList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextInt();
                }

                return IntList.of(result);
            }
        });
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p>This method first merges the first two arrays, then merges the result with the third array.
     * The selector is applied in a pairwise fashion.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge three sorted arrays
     * int[] array1 = {1, 4, 7};
     * int[] array2 = {2, 5, 8};
     * int[] array3 = {3, 6, 9};
     * IntStream.merge(array1, array2, array3,
     *     (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toIntList();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9]
     *
     * // Merge with empty array
     * IntStream.merge(new int[]{1, 2}, new int[]{}, new int[]{3},
     *     (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toIntList();   // returns [1, 2, 3]
     * }</pre>
     *
     * @param a the first int array ({@code null} is treated as empty)
     * @param b the second int array ({@code null} is treated as empty)
     * @param c the third int array ({@code null} is treated as empty)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a new IntStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see #merge(int[], int[], IntBiFunction)
     * @see Stream#merge(Object[], Object[], Object[], BiFunction)
     */
    public static IntStream merge(final int[] a, final int[] b, final int[] c, final IntBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        //noinspection resource
        return merge(merge(a, b, nextSelector).iteratorEx(), IntIteratorEx.of(c), nextSelector);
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
     * <p>This method is useful for merging sorted iterators while maintaining order, or for implementing
     * custom merge strategies. The selector is called with the next available elements from both iterators.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two sorted iterators
     * IntIterator iter1 = IntIterator.of(1, 3, 5);
     * IntIterator iter2 = IntIterator.of(2, 4, 6);
     * IntStream.merge(iter1, iter2,
     *     (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toIntList();   // returns [1, 2, 3, 4, 5, 6]
     *
     * // Merge with null iterator (treated as empty)
     * IntStream.merge(IntIterator.of(1, 2), (IntIterator) null,
     *     (a, b) -> MergeResult.TAKE_FIRST)
     *     .toIntList();   // returns [1, 2]
     * }</pre>
     *
     * @param a the first IntIterator ({@code null} is treated as an empty iterator)
     * @param b the second IntIterator ({@code null} is treated as an empty iterator)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a new IntStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see #merge(IntIterator, IntIterator, IntIterator, IntBiFunction)
     * @see Stream#merge(Iterator, Iterator, BiFunction)
     */
    public static IntStream merge(final IntIterator a, final IntIterator b, final IntBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return new IteratorIntStream(new MergeIterator(a, b, nextSelector));
    }

    private static final class MergeIterator extends IntIteratorEx {
        private IntIterator iterA;
        private IntIterator iterB;
        private IntBiFunction<MergeResult> selector;
        private int nextA;
        private int nextB;
        private boolean hasNextA;
        private boolean hasNextB;
        private boolean reading;

        MergeIterator(final IntIterator iterA, final IntIterator iterB, final IntBiFunction<MergeResult> selector) {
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
        public int nextInt() throws NoSuchElementException {
            // Mark each head pending before probing the other input. A failed comparison
            // retries both heads, and a recursive read cannot take the selected one twice.
            checkSelection(reading);
            reading = true;
            try {
                if (!hasNextA && availableA()) {
                    nextA = iterA.nextInt();
                    hasNextA = true;
                }
                if (!hasNextB && availableB()) {
                    nextB = iterB.nextInt();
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
     * <p>This method first merges the first two iterators, then merges the result with the third iterator.
     * The selector is applied in a pairwise fashion.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge three sorted iterators
     * IntIterator iter1 = IntIterator.of(1, 4, 7);
     * IntIterator iter2 = IntIterator.of(2, 5, 8);
     * IntIterator iter3 = IntIterator.of(3, 6, 9);
     * IntStream.merge(iter1, iter2, iter3,
     *     (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toIntList();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9]
     *
     * // Merge with null iterator
     * IntStream.merge(IntIterator.of(1), IntIterator.of(2), (IntIterator) null,
     *     (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toIntList();   // returns [1, 2]
     * }</pre>
     *
     * @param a the first IntIterator ({@code null} is treated as an empty iterator)
     * @param b the second IntIterator ({@code null} is treated as an empty iterator)
     * @param c the third IntIterator ({@code null} is treated as an empty iterator)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a new IntStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see #merge(IntIterator, IntIterator, IntBiFunction)
     * @see Stream#merge(Iterator, Iterator, Iterator, BiFunction)
     */
    public static IntStream merge(final IntIterator a, final IntIterator b, final IntIterator c, final IntBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        //noinspection resource
        return merge(merge(a, b, nextSelector).iteratorEx(), c, nextSelector);
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p>Both input streams will be automatically closed when the returned stream is closed. This ensures
     * proper resource management when working with streams that hold resources.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two sorted streams
     * IntStream stream1 = IntStream.of(1, 3, 5, 7);
     * IntStream stream2 = IntStream.of(2, 4, 6, 8);
     * IntStream.merge(stream1, stream2,
     *     (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toIntList();   // returns [1, 2, 3, 4, 5, 6, 7, 8]
     *
     * // Merge with empty stream
     * IntStream.merge(IntStream.of(1, 2), IntStream.empty(),
     *     (a, b) -> MergeResult.TAKE_FIRST)
     *     .toIntList();   // returns [1, 2]
     * }</pre>
     *
     * @param a the first IntStream ({@code null} is treated as an empty stream)
     * @param b the second IntStream ({@code null} is treated as an empty stream)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a new IntStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see #merge(IntStream, IntStream, IntStream, IntBiFunction)
     * @see Stream#merge(Stream, Stream, BiFunction)
     */
    public static IntStream merge(final IntStream a, final IntStream b, final IntBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b), (ia, ib) -> merge(ia, ib, nextSelector).onClose(newCloseHandler(a, b)));
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p>All input streams will be automatically closed when the returned stream is closed. This ensures
     * proper resource management when working with streams that hold resources.</p>
     *
     * <p>This method first merges the first two streams, then merges the result with the third stream.
     * The selector is applied in a pairwise fashion.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge three sorted streams
     * IntStream stream1 = IntStream.of(1, 4, 7);
     * IntStream stream2 = IntStream.of(2, 5, 8);
     * IntStream stream3 = IntStream.of(3, 6, 9);
     * IntStream.merge(stream1, stream2, stream3,
     *     (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toIntList();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9]
     *
     * // Merge with empty stream
     * IntStream.merge(IntStream.of(1), IntStream.of(2), IntStream.empty(),
     *     (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toIntList();   // returns [1, 2]
     * }</pre>
     *
     * @param a the first IntStream ({@code null} is treated as an empty stream)
     * @param b the second IntStream ({@code null} is treated as an empty stream)
     * @param c the third IntStream ({@code null} is treated as an empty stream)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a new IntStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see #merge(IntStream, IntStream, IntBiFunction)
     * @see Stream#merge(Stream, Stream, Stream, BiFunction)
     */
    public static IntStream merge(final IntStream a, final IntStream b, final IntStream c, final IntBiFunction<MergeResult> nextSelector)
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
     * // Merge multiple sorted streams
     * List<IntStream> streams = Arrays.asList(
     *     IntStream.of(1, 5, 9),
     *     IntStream.of(2, 6),
     *     IntStream.of(3, 7),
     *     IntStream.of(4, 8)
     * );
     * IntStream.merge(streams,
     *     (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toIntList();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9]
     *
     * // Merge empty collection
     * IntStream.merge(Collections.emptyList(),
     *     (a, b) -> MergeResult.TAKE_FIRST)
     *     .toIntList();   // returns []
     * }</pre>
     *
     * @param streams the collection of IntStreams to merge; a {@code null} collection and {@code null} elements are treated as empty
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return an IntStream containing the merged elements, or an empty stream if the collection is empty
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code streams} contains more than one stream and any of them is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see #merge(IntStream, IntStream, IntBiFunction)
     * @see Stream#merge(Collection, BiFunction)
     */
    public static IntStream merge(final Collection<? extends IntStream> streams, final IntBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        final IntStream result = StreamBase.<IntStream> mergeBalanced(streams, (left, right) -> merge(left, right, nextSelector));
        return result == null ? empty() : result;
    }

    /**
     * Provides access to the static factories of {@link IntStream} through the name
     * {@code IntStreamEx}, for example {@code IntStreamEx.empty()}. This class declares
     * no additional operations. Its private constructor prevents external subclassing.
     */
    public abstract static class IntStreamEx extends IntStream {
        private IntStreamEx(final boolean sorted, final Collection<LocalRunnable> closeHandlers) { //NOSONAR
            super(sorted, closeHandlers);
            // Factory class.
        }
    }
}
