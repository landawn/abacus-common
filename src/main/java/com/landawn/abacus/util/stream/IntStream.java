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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.IntSummaryStatistics;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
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
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Fn.FI;
import com.landawn.abacus.util.IndexedInt;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.InternalUtil;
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
 * A specialized stream implementation for processing sequences of integer values with functional-style operations.
 * This abstract class extends {@link StreamBase} and provides comprehensive integer-specific operations including
 * filtering, mapping, reduction, and collection operations optimized for int data types.
 *
 * <p>IntStream represents a sequence of integer elements supporting sequential and parallel aggregate operations.
 * It provides a more efficient alternative to generic {@link Stream} when working specifically with integer values,
 * avoiding boxing/unboxing overhead and offering integer-specific utility methods for numerical computations.
 *
 * <p><b>Key Features:</b>
 * <ul>
 *   <li><b>Primitive Specialization:</b> Compile-time {@code int} operations without boxing</li>
 *   <li><b>Performance:</b> Optimized for int primitives, avoiding boxing overhead</li>
 *   <li><b>Numerical Operations:</b> Specialized methods for mathematical computations and statistical analysis</li>
 *   <li><b>Range Generation:</b> Built-in support for generating integer ranges and sequences</li>
 *   <li><b>Parallel Support:</b> Efficient parallel processing capabilities for large integer datasets</li>
 *   <li><b>Resource Management:</b> Automatic resource cleanup and proper stream lifecycle management</li>
 * </ul>
 *
 * <p><b>IMPORTANT - one thread, one pipeline:</b></p>
 * <ol>
 *   <li><b>A stream must not be used by more than one thread.</b> {@code IntStream} is not thread-safe: create it, call
 *       its operations and consume it on a single thread. A parallel {@code IntStream} ({@code parallel(..)}) runs its
 *       stages on worker threads. That concurrency is internal to the stream; it does not make the stream itself safe
 *       to be called from several threads. The one exception is {@code close()}, which may be called from another
 *       thread to stop a traversal under way.</li>
 *   <li><b>A stream is a one-off data pipeline.</b> It must not be reused, and it must not be used to create more than
 *       one downstream branch: call at most one intermediate or terminal operation on a stream, and continue with the
 *       stream that operation returns. (Calling {@code close()} on it afterwards, as try-with-resources does, is always
 *       allowed.) Two streams derived from the same stream share its one source, so what either of them sees is
 *       undefined; create a new stream for each pipeline.</li>
 * </ol>
 *
 * <p><b>IMPORTANT - Stream Lifecycle:</b>
 * <ul>
 *   <li>A stream can only be consumed <b>ONCE</b> - after a terminal operation, the stream is closed</li>
 *   <li>Attempting to reuse a closed stream throws {@code IllegalStateException}</li>
 *   <li>Streams are automatically closed after terminal operations complete</li>
 *   <li>Use try-with-resources for streams created from I/O sources</li>
 *   <li>Underlying sources and input collections or arrays passed to stream operations should not be modified during stream construction or traversal; otherwise, unexpected behavior or results may occur</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b>
 * <ul>
 *   <li><b>Mathematical Computations:</b> Numerical analysis, statistical calculations, aggregations</li>
 *   <li><b>Data Processing:</b> Processing large datasets of integer numbers</li>
 *   <li><b>Range Operations:</b> Generating sequences, loops, and iterative computations</li>
 *   <li><b>Array Processing:</b> Efficient processing of integer arrays and collections</li>
 *   <li><b>Index Operations:</b> Working with array indices and position-based computations</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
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
 * IntSummaryStatistics stats = IntStream.of(scores)
 *     .filter(score -> score >= 0)  // filters valid scores
 *     .summaryStatistics();         // gets min, max, avg, count
 *
 * // Parallel processing for large datasets
 * long result = IntStream.range(1, 1_000_000)
 *     .parallel()                    // uses parallel processing
 *     .filter(this::isPrime)         // filters prime numbers
 *     .mapToLong(i -> (long) i * i)  // squares in long precision
 *     .sum();                        // sums the squares
 *
 * // Integration with other stream types
 * DoubleStream averages = IntStream.of(data)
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
 * <p><b>Performance Considerations:</b>
 * <ul>
 *   <li>Use IntStream instead of {@code Stream<Integer>} to avoid boxing overhead</li>
 *   <li>The benefit of parallel processing depends on input size, operation cost, and available processors; benchmark representative workloads</li>
 *   <li>Sequential processing is more efficient for small datasets and simple operations</li>
 *   <li>Most intermediate operations defer processing until traversal; consult each operation for eager evaluation or buffering</li>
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
 *       <td><b><i>abacus</i></b>: traverses the pipeline, so an upstream {@code peek}/{@code filter} still runs. The one exception is a stream created by {@code from(java.util.stream.*)} with no abacus operation after it other than {@code skip}: that delegates {@code count()} (after the skip) straight to the wrapped JDK stream, which may skip its own {@code peek} &middot; &#9888;&#65039; <b><i>JDK</i></b> (9+): may return the count without traversal when the element count is already known</td>
 *     </tr>
 *     <tr>
 *       <td>{@code peek}/{@code onEach}</td>
 *       <td><b><i>abacus</i></b>: always invokes the action for every element pulled &middot; &#9888;&#65039; <b><i>JDK</i></b>: the action "may not be invoked" for elements it optimizes away (e.g. under a short-circuiting {@code count()})</td>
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
 * <p><b>Set operations:</b> {@code intersection(Collection)} and {@code difference(Collection)} accept any
 * {@code Collection<?>} and compare each element as a boxed {@code Integer} using {@code equals}, so a collection of
 * another box type silently matches nothing: {@code IntStream.of(1, 2).intersection(List.of(1L, 2L))} (a {@code List<Long>}) is empty.
 *
 * @see StreamBase
 * @see LongStream
 * @see DoubleStream
 * @see FloatStream
 * @see Stream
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
     * Returns a stream consisting of the elements of this stream that match the given predicate.
     * This is an intermediate operation that filters elements based on the provided condition.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The predicate should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(1, 2, 3, 4, 5)
     *       .filter(x -> x > 3)
     *       .toArray();   // returns [4, 5]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param predicate a non-interfering, stateless predicate that tests each element to determine if it should be included
     * @return a new stream consisting of the elements that match the given predicate
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see Stream#filter(Predicate)
     */
    @ParallelSupported
    @IntermediateOp
    @Override
    public abstract IntStream filter(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the longest prefix of elements from this stream
     * that satisfy the given predicate. As soon as an element fails the predicate test,
     * no further elements are processed for inclusion. This is an intermediate operation.
     *
     * <p>The returned stream stops once it encounters an element for which the predicate returns {@code false}.
     * For sorted data, this acts as a logical "take while condition is true" operation.
     *
     * <p><b>Notes on parallel streams:</b><br>
     * ⚠️ In a parallel stream, elements after the first unmatched element (the first element for which
     * the predicate returns {@code false}) may still be processed and included in the result if they
     * individually satisfy the predicate.<br>
     * There is no guarantee of encounter-order prefix semantics in parallel streams.
     *
     * <p>Parallel-stream behavior of these related operations:</p>
     * <pre>
     * ┌─────────────────┬─────────────────────────┬────────────────────────────────────────────────────────────────┐
     * │     Method      │        Boundary         │                            Warning                             │
     * ├─────────────────┼─────────────────────────┼────────────────────────────────────────────────────────────────┤
     * │ takeWhile       │ first unmatched         │ elements after it may still be processed and included if they  │
     * │                 │ (predicate false)       │ individually satisfy the predicate                             │
     * ├─────────────────┼─────────────────────────┼────────────────────────────────────────────────────────────────┤
     * │ dropWhile (+    │ first unmatched         │ prefix boundary is preserved: only the leading run is          │
     * │ onDrop)         │ (predicate false)       │ dropped (predicate checks are serialized). Downstream          │
     * │                 │                         │ encounter order is unspecified                                 │
     * ├─────────────────┼─────────────────────────┼────────────────────────────────────────────────────────────────┤
     * │ skipUntil       │ first matched           │ prefix boundary is preserved: only the leading run is          │
     * │                 │ (predicate true)        │ skipped (it is dropWhile(not predicate)). Downstream           │
     * │                 │                         │ encounter order is unspecified                                 │
     * └─────────────────┴─────────────────────────┴────────────────────────────────────────────────────────────────┘
     * </pre>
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param predicate a non-interfering, stateless predicate that tests each element to determine when to stop taking elements
     * @return a new stream consisting of elements from this stream until an element is encountered that doesn't match the predicate
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see Stream#takeWhile(Predicate)
     */
    @ParallelSupported
    @IntermediateOp
    @Override
    public abstract IntStream takeWhile(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the remaining elements of this stream after
     * discarding elements from the start while the given predicate evaluates to
     * {@code true}. Once an element fails the predicate test, all subsequent elements
     * are included without further filtering. This is an intermediate operation.
     *
     * <p>The resulting stream begins with the first element for which the predicate
     * returns {@code false}, effectively performing a "drop while condition is true"
     * operation that preserves encounter order in sequential streams.
     *
     * <p><b>Notes on parallel streams:</b> The initial matching prefix is determined in the order this
     * operation's <i>immediate upstream</i> hands it elements: the predicate checks are serialized (made one
     * at a time, in the order the elements are taken), so exactly the leading run of that arrival order is dropped. That is
     * source encounter order only when no parallel stage precedes this one. An upstream parallel stage
     * merges its workers' output in completion order, so the prefix dropped here can differ from the
     * source-order prefix, and elements that follow the source-order boundary can be dropped with it.
     * Once the predicate first returns {@code false}, that element and all later elements are retained
     * without further predicate checks. Parallel downstream processing may reorder the retained elements.
     *
     * <p>Parallel-stream behavior of these related operations:</p>
     * <ul>
     *   <li>{@code takeWhile}: elements after the first predicate failure may still be included
     *       if they individually satisfy the predicate.</li>
     *   <li>{@code dropWhile}, including the {@code onDrop} overload: drops only the initial
     *       matching prefix; the first nonmatching element and all later elements are retained.</li>
     *   <li>{@code skipUntil}: skips only the initial nonmatching prefix; the first matching
     *       element and all later elements are retained.</li>
     * </ul>
     * <p>Parallel processing does not guarantee the encounter order of the retained elements.</p>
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param predicate a non-interfering, stateless predicate that tests each element to determine when to stop dropping elements
     * @return a new stream consisting of the remaining elements of this stream after dropping elements
     *         while the given predicate returns {@code true}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see Stream#dropWhile(Predicate)
     */
    @ParallelSupported
    @IntermediateOp
    @Override
    public abstract IntStream dropWhile(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an IntStream consisting of the results of applying the given function to the elements of this stream.
     * This is an intermediate operation that transforms each int element using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(1, 2, 3, 4)
     *       .map(x -> x * 2)
     *       .toArray();   // returns [2, 4, 6, 8]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from int to int
     * @return a new IntStream consisting of the results of applying the mapper function to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#map(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream map(IntUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a CharStream consisting of the results of applying the given
     * function to the elements of this stream. This is an intermediate operation
     * that transforms each int element to a char value using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from int to char
     * @return a new CharStream consisting of the results of applying the mapper function to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(IntUnaryOperator)
     * @see #mapToObj(IntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream mapToChar(IntToCharFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a ByteStream consisting of the results of applying the given
     * function to the elements of this stream. This is an intermediate operation
     * that transforms each int element to a byte value using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from int to byte
     * @return a new ByteStream consisting of the results of applying the mapper function to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(IntUnaryOperator)
     * @see #mapToObj(IntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream mapToByte(IntToByteFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a ShortStream consisting of the results of applying the given
     * function to the elements of this stream. This is an intermediate operation
     * that transforms each int element to a short value using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from int to short
     * @return a new ShortStream consisting of the results of applying the mapper function to each element of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(IntUnaryOperator)
     * @see #mapToObj(IntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ShortStream mapToShort(IntToShortFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a LongStream consisting of the results of applying the given
     * function to the elements of this stream. This is an intermediate operation
     * that transforms each int element to a long value using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from int to long
     * @return a new LongStream consisting of the results of applying the mapper function to each element of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(IntUnaryOperator)
     * @see #mapToObj(IntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream mapToLong(IntToLongFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a FloatStream consisting of the results of applying the given
     * function to the elements of this stream. This is an intermediate operation
     * that transforms each int element to a float value using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from int to float
     * @return a new FloatStream consisting of the results of applying the mapper function to each element of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(IntUnaryOperator)
     * @see #mapToDouble(IntToDoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream mapToFloat(IntToFloatFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a DoubleStream consisting of the results of applying the given
     * function to the elements of this stream. This is an intermediate operation
     * that transforms each int element to a double value using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from int to double
     * @return a new DoubleStream consisting of the results of applying the mapper function to each element of this stream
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
     * Returns an object-valued Stream consisting of the results of applying the
     * given function to the elements of this stream. This is an intermediate operation
     * that transforms each int element to an object of type T using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert integers to strings
     * IntStream.of(1, 2, 3, 4)
     *       .mapToObj(String::valueOf)
     *       .toList();   // returns ["1", "2", "3", "4"]
     *
     * // Create objects from integers
     * IntStream.range(0, 3)
     *       .mapToObj(i -> new Point(i, i * 2))
     *       .toList();   // returns [Point(0,0), Point(1,2), Point(2,4)]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element from int to T
     * @return a new Stream of objects resulting from applying the mapper function to each element of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(IntUnaryOperator)
     * @see java.util.stream.IntStream#mapToObj(IntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> mapToObj(IntFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element. Each non-null mapped stream is
     * closed after its contents are consumed or when the resulting stream is closed.
     * A null mapped stream is treated as empty.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from int to IntStream
     * @return a new {@link IntStream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns this stream or the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#flatMap(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream flatMap(IntFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of replacing each element of this stream with the contents
     * of a mapped {@link java.util.Collection Collection} produced by applying the provided mapping function to each element.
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
     * <p>Each element is transformed into a collection, and all resulting collections are flattened
     * into a single {@code IntStream}. If the mapper returns {@code null} or an empty collection
     * for a given element, that element contributes no values to the resulting stream.
     *
     * <p><b>Null elements within a collection</b> returned by the mapper are <em>not</em> propagated as
     * exceptions. Each {@code null} {@link Integer} entry is replaced with the primitive default value
     * {@code 0} so that this operation never throws {@link NullPointerException} when unboxing.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from int to {@code Collection<Integer>}
     * @return a new {@code IntStream} consisting of the flattened contents of the collections produced by the mapper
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
     * Returns a stream consisting of the results of replacing each element of this stream with the contents
     * of the array produced by applying the provided mapping function to each element.
     * A {@code null} mapped array is treated as empty.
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
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from int to int[]
     * @return a new {@code IntStream} consisting of the flattened contents of the arrays produced by the mapper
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
     * Returns a stream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element. The mapped streams are
     * standard JDK IntStreams.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>Each non-null mapped JDK stream is closed after its contents are consumed or when the resulting
     * stream is closed. A null mapped stream is treated as empty.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to a JDK IntStream
     * @return a new {@code IntStream} consisting of the flattened contents of the mapped JDK {@code IntStream} instances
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@link IntStream} consisting of the flattened contents of the mapped JDK streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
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
     * Returns a CharStream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>Each non-null mapped stream is closed after its contents are consumed or when the resulting
     * stream is closed. A null mapped stream is treated as empty.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to a CharStream
     * @return a new {@link CharStream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream flatMapToChar(IntFunction<? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a ByteStream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to multiple bytes
     * IntStream.of(1, 2)
     *       .flatMapToByte(i -> ByteStream.of((byte) i, (byte) (i * 10)))
     *       .toByteList();   // returns [1, 10, 2, 20]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>Each non-null mapped stream is closed after its contents are consumed or when the resulting
     * stream is closed. A null mapped stream is treated as empty.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to a ByteStream
     * @return a new {@link ByteStream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream flatMapToByte(IntFunction<? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a ShortStream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to multiple shorts
     * IntStream.of(100, 200)
     *       .flatMapToShort(i -> ShortStream.of((short) i, (short) (i + 1)))
     *       .toShortList();   // returns [100, 101, 200, 201]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>Each non-null mapped stream is closed after its contents are consumed or when the resulting
     * stream is closed. A null mapped stream is treated as empty.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to a ShortStream
     * @return a new {@link ShortStream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ShortStream flatMapToShort(IntFunction<? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a LongStream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to multiple longs
     * IntStream.of(1, 2)
     *       .flatMapToLong(i -> LongStream.of(i, i * 100L))
     *       .toLongList();   // returns [1L, 100L, 2L, 200L]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>Each non-null mapped stream is closed after its contents are consumed or when the resulting
     * stream is closed. A null mapped stream is treated as empty.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to a LongStream
     * @return a new {@link LongStream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream flatMapToLong(IntFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a FloatStream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to multiple floats
     * IntStream.of(1, 2)
     *       .flatMapToFloat(i -> FloatStream.of(i, i + 0.5f))
     *       .toFloatList();   // returns [1.0f, 1.5f, 2.0f, 2.5f]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>Each non-null mapped stream is closed after its contents are consumed or when the resulting
     * stream is closed. A null mapped stream is treated as empty.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to a FloatStream
     * @return a new {@link FloatStream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream flatMapToFloat(IntFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a DoubleStream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to multiple doubles
     * IntStream.of(1, 2)
     *       .flatMapToDouble(i -> DoubleStream.of(i, i + 0.5))
     *       .toDoubleList();   // returns [1.0, 1.5, 2.0, 2.5]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>Each non-null mapped stream is closed after its contents are consumed or when the resulting
     * stream is closed. A null mapped stream is treated as empty.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to a DoubleStream
     * @return a new {@link DoubleStream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream flatMapToDouble(IntFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an object-valued Stream consisting of the results of replacing each element of this stream
     * with the contents of a mapped stream produced by applying the provided mapping function to each element.
     * <p>Each non-null mapped stream is closed after its contents are consumed or when the resulting
     * stream is closed. A null mapped stream is treated as empty.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to multiple strings
     * IntStream.of(1, 2)
     *       .flatMapToObj(i -> Stream.of(String.valueOf(i), "num" + i))
     *       .toList();   // returns ["1", "num1", "2", "num2"]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element to a Stream
     * @return a new object-valued {@link Stream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(IntFunction)
     * @see #flatmapToObj(IntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapToObj(IntFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an object-valued Stream consisting of the results of replacing each element of this stream
     * with the contents of a collection produced by applying the provided mapping function to each element.
     * A {@code null} mapped collection is treated as empty.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each int to collection of strings
     * IntStream.of(1, 2)
     *       .flatmapToObj(i -> Arrays.asList(String.valueOf(i), "x" + i))
     *       .toList();   // returns ["1", "x1", "2", "x2"]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element to a Collection
     * @return a new object-valued {@link Stream} consisting of the flattened contents of the collections produced by the mapper
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapToObj(IntFunction)
     * @see #flatMapArrayToObj(IntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatmapToObj(IntFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Returns an object-valued Stream consisting of the results of replacing each element of this stream
     * with the contents of an array produced by applying the provided mapping function to each element.
     * A {@code null} mapped array is treated as empty.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Flatten arrays using array mapper
     * IntStream.of(1, 2)
     *       .flatMapArrayToObj(i -> new String[] {String.valueOf(i), "x" + i})
     *       .toList();   // returns ["1", "x1", "2", "x2"]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element to an array
     * @return a new object-valued {@link Stream} consisting of the flattened contents of the arrays produced by the mapper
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
     * Returns a stream consisting of the results of applying the given
     * multi-mapping function to each element. The multi-mapping function
     * can map each element to zero, one, or multiple output elements.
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
     * <p>This is an intermediate operation.
     *
     * <p>The consumer handed to {@code mapper} is valid only during that call; keeping it and calling it later is not
     * supported. If {@code mapper} throws, none of the values it emitted during that call reach the result.</p>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported};
     * buffers the values emitted for one input element before exposing them downstream.
     *
     * @param mapper a non-interfering, stateless function that generates zero or more
     *               output values for each input value
     * @return a new {@link IntStream} consisting of the elements generated by the mapper
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream mapMulti(IntMapMultiConsumer mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream containing the values from the non-empty optional results produced by the
     * mapping function. Empty optional results contribute no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map only when condition is met
     * IntStream.of(1, 2, 3, 4, 5)
     *       .mapPartial(value -> value % 2 == 0 ? OptionalInt.of(value * 10) : OptionalInt.empty())
     *       .toIntList();   // returns [20, 40]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p>Note: copied from StreamEx: <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License 2.0 and may be modified.
     *
     * <p>The mapper must return an empty optional - never {@code null} - for an element that has no result; a {@code null}
     * return fails with a {@link NullPointerException} when the element is reached.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to an OptionalInt
     * @return a new {@link IntStream} consisting of the present values from the non-empty {@code OptionalInt} results produced by the mapper
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream mapPartial(IntFunction<OptionalInt> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream containing the values from the non-empty optional results produced by the
     * mapping function. Empty optional results contribute no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Conditional mapping with JDK style
     * IntStream.of(1, 2, 3, 4)
     *       .mapPartialJdk(value -> value > 2 ? java.util.OptionalInt.of(value * 2) : java.util.OptionalInt.empty())
     *       .toIntList();   // returns [6, 8]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p>Note: copied from StreamEx: <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License 2.0 and may be modified.
     *
     * <p>The mapper must return an empty optional - never {@code null} - for an element that has no result; a {@code null}
     * return fails with a {@link NullPointerException} when the element is reached.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to a JDK OptionalInt
     * @return a new {@link IntStream} consisting of the present values from the non-empty {@code java.util.OptionalInt} results produced by the mapper
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream mapPartialJdk(IntFunction<java.util.OptionalInt> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of applying the given mapper function to the first and last element of the ranges in this stream,
     * where elements in a range are determined by the sameRange predicate.
     * The first argument tested by sameRange is the first element of the current range, and the second argument is the next element to check.
     * If {@code true} is returned, the next element belongs to the same range as the first element.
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
     * <p>During manual iteration, lookahead is cached only after a successful source read. A failed later read does not
     * replay elements already incorporated into the unfinished group; a successfully read candidate remains cached if
     * the grouping predicate throws.</p>
     *
     * @param sameRange a predicate that determines if the next element belongs to the same range as the first element of the current range.
     *              The first argument tested by sameRange is the first (not the last) element of the current range, and the second argument is the next element to check.
     *              If {@code true} is returned, the next element belongs to the same range as the first element.
     * @param mapper a function that maps a range (defined by its first and last element) to an output element
     * @return a new stream consisting of the results of applying the mapper function to each range of elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code sameRange}, {@code mapper} is {@code null}
     * @see Stream#rangeMap(BiPredicate, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream rangeMap(final IntBiPredicate sameRange, final IntBinaryOperator mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of applying the given mapper function to the first and last element of the ranges in this stream,
     * where elements in a range are determined by the sameRange predicate.
     * The first argument tested by sameRange is the first element of the current range, and the second argument is the next element to check.
     * If {@code true} is returned, the next element belongs to the same range as the first element.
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
     * <p>During manual iteration, lookahead is cached only after a successful source read. A failed later read does not
     * replay elements already incorporated into the unfinished group; a successfully read candidate remains cached if
     * the grouping predicate throws.</p>
     *
     * @param <T> the element type of the new stream
     * @param sameRange a predicate that determines if the next element belongs to the same range as the first element of the current range.
     *              The first argument tested by sameRange is the first (not the last) element of the current range, and the second argument is the next element to check.
     *              If {@code true} is returned, the next element belongs to the same range as the first element.
     * @param mapper a function that maps a range (defined by its first and last element) to an output object of type T
     * @return a new stream consisting of the results of applying the mapper function to each range of elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code sameRange}, {@code mapper} is {@code null}
     * @see Stream#rangeMap(BiPredicate, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract <T> Stream<T> rangeMapToObj(final IntBiPredicate sameRange, final IntBiFunction<? extends T> mapper)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Collapses consecutive elements in the stream into groups based on a predicate.
     * Elements for which the predicate returns {@code true} when applied to adjacent elements are grouped together into lists.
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
     * <p>During manual iteration, lookahead is cached only after a successful source read. A failed later read does not
     * replay elements already incorporated into the unfinished group; a successfully read candidate remains cached if
     * the grouping predicate throws.</p>
     *
     * @param collapsible a predicate that determines if two consecutive elements should be collapsed into the same group.
     *        The first parameter is the last(not the first) element of the current group, and the second parameter is the next element to check.
     * @return a stream of lists, each containing a sequence of consecutive elements that are collapsible with each other
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code collapsible} is {@code null}
     * @see Stream#collapse(BiPredicate)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<IntList> collapse(final IntBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collapses consecutive elements in the stream by applying a merge function when elements are collapsible.
     * When adjacent elements satisfy the collapsible predicate, they are merged using the provided merge function.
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
     * <p>During manual iteration, lookahead is cached only after a successful source read. A failed later read does not
     * replay elements already incorporated into the unfinished group; a successfully read candidate remains cached if
     * the grouping predicate throws.</p>
     *
     * @param collapsible a predicate that determines if two consecutive elements should be collapsed into the same group.
     *        The first parameter is the last(not the first) element of the current group, and the second parameter is the next element to check.
     * @param mergeFunction a function to merge two collapsible elements into one
     * @return a stream of merged elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code collapsible}, {@code mergeFunction} is {@code null}
     * @see Stream#collapse(BiPredicate, BinaryOperator)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream collapse(final IntBiPredicate collapsible, final IntBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Collapses consecutive elements in the stream by applying a merge function when elements are collapsible.
     * Elements for which the predicate returns {@code true} when applied to the first and last elements of the group and the next element are merged using the provided merge function.
     * The collapsible predicate takes three elements: the first and last elements of the group, and the next element in the stream.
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
     * <p>During manual iteration, lookahead is cached only after a successful source read. A failed later read does not
     * replay elements already incorporated into the unfinished group; a successfully read candidate remains cached if
     * the grouping predicate throws.</p>
     *
     * @param collapsible a predicate that determines if the next element from this stream should be collapsed with the first and last elements of the current group.
     *          The collapsible predicate takes three elements: the first and last elements of the current group, and the next element to check.
     * @param mergeFunction a function to merge two collapsible elements into one
     * @return a stream of merged elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code collapsible}, {@code mergeFunction} is {@code null}
     * @see Stream#collapse(com.landawn.abacus.util.function.TriPredicate, BinaryOperator)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream collapse(final IntTriPredicate collapsible, final IntBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a scan (also known as prefix sum, cumulative sum, running total, or integral) operation on the elements of the stream.
     * The scan operation takes a binary operator (the accumulator) and applies it cumulatively on the stream elements,
     * successively combining each element in order from the start to produce a stream of accumulated results.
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
     * @param accumulator an {@code IntBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code IntStream} consisting of the results of the scan operation on the elements of the original stream.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(BinaryOperator)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream scan(final IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a scan (also known as prefix sum, cumulative sum, running total, or integral) operation on the elements of the stream.
     * The scan operation takes an initial value and a binary operator (the accumulator) and applies it cumulatively on the stream elements,
     * successively combining each element in order from the start to produce a stream of accumulated results.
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
     * @param init the initial value. It's only used once by the accumulator to calculate the first element in the returned stream.
     *        It will be ignored if this stream is empty and won't be the first element of the returned stream.
     * @param accumulator an {@code IntBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code IntStream} consisting of the results of the scan operation on the elements of the original stream.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(Object, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream scan(final int init, final IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a scan (also known as prefix sum, cumulative sum, running total, or integral) operation on the elements of the stream.
     * The scan operation takes an initial value and a binary operator (the accumulator) and applies it cumulatively on the stream elements,
     * successively combining each element in order from the start to produce a stream of accumulated results.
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
     * @param init the seed. If {@code initIncluded} is {@code false}, used once to compute the first
     *        output element and omitted if this stream is empty. If {@code initIncluded} is {@code true},
     *        {@code init} is the first output element (even when this stream is empty) and is then fed
     *        to {@code accumulator} for subsequent elements.
     * @param initIncluded a boolean value that determines if the initial value should be included as the first element in the returned stream.
     * @param accumulator an {@code IntBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code IntStream} consisting of the results of the scan operation on the elements of the original stream.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(Object, boolean, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream scan(final int init, final boolean initIncluded, final IntBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the specified elements followed by the elements of this stream.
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
     * @param a the elements to prepend to this stream
     * @return a stream with the specified elements prepended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream prepend(final int... a) throws IllegalStateException;

    /**
     * Returns a stream consisting of the elements of this stream with the specified elements appended.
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
     * @param a the elements to append to this stream
     * @return a stream with the specified elements appended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream append(final int... a) throws IllegalStateException;

    /**
     * Returns a stream consisting of this stream's elements when it is non-empty, or the specified elements when it is empty.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @param a the elements to append if this stream is empty
     * @return a stream containing this stream's elements if it is non-empty, otherwise the specified elements;
     *         this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream appendIfEmpty(final int... a) throws IllegalStateException;

    /**
     * Returns an IntStream consisting of the top n elements of this stream, according to the natural order of the elements.
     * If this stream contains fewer elements than {@code n}, all elements are returned.
     * There is no guarantee on the order of the returned elements.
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
     * <p>This method only runs sequentially, even in parallel stream.
     *
     * <p>For positive {@code n}, an iterator-backed stream reads all its elements when the returned stream is first
     * traversed and is closed at that point, before the returned stream returns its first element, as by
     * {@link #sorted()}. If that read fails, this stream is not closed then: a retried traversal resumes the read, and
     * closing the returned stream closes this stream.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; buffers up to {@code n} elements.
     *
     * @param n the number of elements to return
     * @return a new {@link IntStream} consisting of the top {@code n} elements; the order of the returned elements is not guaranteed
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream top(int n) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an IntStream consisting of the top n elements of this stream compared by the provided Comparator.
     * If this stream contains fewer elements than {@code n}, all elements are returned.
     * There is no guarantee on the order of the returned elements.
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
     * <p>This method only runs sequentially, even in parallel stream.
     *
     * <p>For positive {@code n}, an iterator-backed stream reads all its elements when the returned stream is first
     * traversed and is closed at that point, before the returned stream returns its first element, as by
     * {@link #sorted()}. If that read fails, this stream is not closed then: a retried traversal resumes the read, and
     * closing the returned stream closes this stream.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; buffers up to {@code n} elements,
     * except that an unsorted array-backed stream may select the result in a copy of all its elements (for
     * {@code Comparators.naturalOrder()} and {@code n > 64}).
     *
     * @param n the number of elements to return
     * @param comparator a non-interfering, stateless Comparator to be used to compare stream elements
     * @return a new {@link IntStream} consisting of the top {@code n} elements as determined by the comparator; the order of the returned elements is not guaranteed
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative, or if {@code comparator} is {@code null}.
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream top(final int n, Comparator<? super Integer> comparator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an IntList containing all the elements of this stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntList list = IntStream.of(1, 2, 3, 4, 5)
     *       .filter(x -> x > 2)
     *       .toIntList();   // returns IntList [3, 4, 5]
     * }</pre>
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; buffers all elements in memory.
     *
     * @return an IntList containing all stream elements
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract IntList toIntList() throws IllegalStateException;

    /**
     * Returns a Map containing the results of applying the given functions to the elements of this stream.
     * The keys are produced by applying the key mapper function and values by applying the value mapper function
     * to each element. If the mapped keys contain duplicates, an IllegalStateException is thrown.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = IntStream.of(1, 2, 3)
     *       .toMap(i -> "key" + i, i -> i * 10);
     * // returns {"key1"=10, "key2"=20, "key3"=30}
     * }</pre>
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of the map keys
     * @param <V> the type of the map values
     * @param <E> the type of exception thrown by the key mapper
     * @param <E2> the type of exception thrown by the value mapper
     * @param keyMapper a non-interfering, stateless function to apply to each element to produce keys
     * @param valueMapper a non-interfering, stateless function to apply to each element to produce values
     * @return a Map whose keys and values are the result of applying the mapper functions to the input elements
     * @throws IllegalStateException if the stream is already closed, or if duplicate keys are encountered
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
     * Returns a Map containing the results of applying the given functions to the elements of this stream.
     * The keys are produced by applying the key mapper function and values by applying the value mapper function
     * to each element. The Map is created by the provided supplier function.
     *
     * <p>This is a terminal operation.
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
     * @return a Map whose keys and values are the result of applying the mapper functions to the input elements
     * @throws IllegalStateException if the stream is already closed, or if duplicate keys are encountered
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
     * Returns a Map containing the results of applying the given functions to the elements of this stream.
     * The keys are produced by applying the key mapper function and values by applying the value mapper function
     * to each element. If the mapped keys contain duplicates, the values are merged using the provided merging function.
     *
     * <p>On a parallel stream the values of a key reach {@code mergeFunction} in an unspecified order, so an
     * order-sensitive merge function (such as keeping the first value, as in the sequential examples below) can give a
     * different result.
     *
     * <p>This is a terminal operation.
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
     * @return a Map whose keys and values are the result of applying the mapper functions to the input elements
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
     * Returns a Map containing the results of applying the given functions to the elements of this stream.
     * The keys are produced by applying the key mapper function and values by applying the value mapper function
     * to each element. If the mapped keys contain duplicates, the values are merged using the provided merging function.
     * The Map is created by the provided supplier function.
     *
     * <p>On a parallel stream the values of a key reach {@code mergeFunction} in an unspecified order, so an
     * order-sensitive merge function (such as keeping the first value) can give a different result.
     *
     * <p>This is a terminal operation.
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
     * @return a Map whose keys and values are the result of applying the mapper functions to the input elements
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
     * Groups the elements of this stream according to a classification function and performs a reduction
     * on the values associated with each key using the specified downstream Collector.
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
     * <p>This is a terminal operation.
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
     * @return a Map containing the results of the group-by operation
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
     * Groups the elements of this stream according to a classification function and performs a reduction
     * on the values associated with each key using the specified downstream Collector. The Map is created
     * by the provided supplier function.
     *
     * <p>On a parallel stream the downstream collector receives the elements of a key in an unspecified order, so an
     * order-sensitive downstream such as {@code toList()} holds a permutation of them.
     *
     * <p>This is a terminal operation.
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
     * @param <K> the type of the keys
     * @param <D> the result type of the downstream reduction
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception thrown by the classifier
     * @param keyMapper a classifier function mapping input elements to keys; a {@code null} key is allowed
     *        when the map created by {@code mapFactory} permits it
     * @param downstream a Collector implementing the downstream reduction
     * @param mapFactory a supplier which returns a new, empty Map into which the results will be inserted
     * @return a Map containing the results of the group-by operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream}, or {@code mapFactory} is {@code null}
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
     * Performs a reduction on the elements of this stream, using the provided identity value and an
     * associative accumulation function, and returns the reduced value.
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
     * @return the result of the reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(Object, BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract int reduce(int identity, IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a reduction on the elements of this stream, using an associative accumulation
     * function, and returns an OptionalInt describing the reduced value, if any.
     *
     * <p>This is a terminal operation.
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
     * @return an OptionalInt describing the result of the reduction, or an empty OptionalInt if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract OptionalInt reduce(IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a mutable reduction operation on the elements of this stream using explicit supplier,
     * accumulator, and combiner functions.
     * A mutable reduction collects input elements into a mutable result container, such as a
     * Collection or Map.
     *
     * <p>This is a terminal operation.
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
     * @param supplier a function that creates a new result container. For a parallel execution,
     *                 this function may be called multiple times and must return a fresh value each time.
     * @param accumulator an associative, non-interfering, stateless function for incorporating an
     *                    additional element into a result
     * @param combiner an associative, non-interfering, stateless function for combining two values,
     *                 which must be compatible with the accumulator function. It's unnecessary to specify
     *                 {@code combiner} if {@code R} is a {@code Map/Collection/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}.
     * @return the result of the reduction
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
     * Performs a mutable reduction operation on the elements of this stream using explicit supplier
     * and accumulator functions, without requiring a combiner.
     * A mutable reduction collects input elements into a mutable result container, such as a
     * Collection or Map.
     *
     * <p>This is a terminal operation.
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
     * @param supplier a function that creates a new result container. For a parallel execution,
     *                 this function may be called multiple times and must return a fresh value each time.
     * @param accumulator an associative, non-interfering, stateless function for incorporating an
     *                    additional element into a result
     * @return the result of the reduction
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
     * Performs an action for each element of this stream.
     * This is a convenience method that delegates to {@link #forEach(Throwables.IntConsumer)}.
     *
     * <p>This is a terminal operation that closes the stream after execution.
     *
     * <p>The behavior of this operation is explicitly nondeterministic for parallel streams.
     * For parallel stream pipelines, this operation does not guarantee to respect the encounter
     * order of the stream, as doing so would sacrifice the benefit of parallelism.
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
     * @param action a non-interfering action to perform on the elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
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
     * Performs an action for each element of this stream.
     *
     * <p>This is a terminal operation that closes the stream after execution.
     *
     * <p>The behavior of this operation is explicitly nondeterministic for parallel streams.
     * For parallel stream pipelines, this operation does not guarantee to respect the encounter
     * order of the stream, as doing so would sacrifice the benefit of parallelism.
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
     * @param <E> the type of exception thrown by the action
     * @param action a non-interfering action to perform on the elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws E if the action throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> void forEach(final Throwables.IntConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Performs an action for each element of this stream, providing the element index to the action.
     *
     * <p>This is a terminal operation that closes the stream after execution.
     *
     * <p>The behavior of this operation is explicitly nondeterministic for parallel streams.
     * For parallel stream pipelines, this operation does not guarantee to respect the encounter
     * order of the stream, as doing so would sacrifice the benefit of parallelism.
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
     * @param <E> the type of exception thrown by the action
     * @param action a non-interfering action to perform on the elements. The first parameter is the
     *               element index and the second parameter is the element value. &#9888;&#65039; On a
     *               parallel stream the first parameter is an invocation counter shared by the
     *               workers, not the element's position; only sequential execution pairs an element
     *               with its true index. It is an {@code int}; an {@link ArithmeticException} is thrown if it exceeds {@code Integer.MAX_VALUE}.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws ArithmeticException if the element index exceeds {@code Integer.MAX_VALUE}
     * @throws E if the action throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> void forEachIndexed(Throwables.IntIntConsumer<E> action)
            throws IllegalStateException, IllegalArgumentException, ArithmeticException, E;

    /**
     * Returns whether any elements of this stream match the provided predicate.
     * May not evaluate the predicate on all elements if not necessary for determining the result.
     * If the stream is empty then {@code false} is returned and the predicate is not evaluated.
     *
     * <p>This is a short-circuiting terminal operation.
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
     * @param <E> the type of exception thrown by the predicate
     * @param predicate a non-interfering, stateless predicate to apply to elements of this stream
     * @return {@code true} if any elements of the stream match the provided predicate,
     *         otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean anyMatch(final Throwables.IntPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns whether all elements of this stream match the provided predicate.
     * May not evaluate the predicate on all elements if not necessary for determining the result.
     * If the stream is empty then {@code true} is returned and the predicate is not evaluated.
     *
     * <p>This is a short-circuiting terminal operation.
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
     * @param <E> the type of exception thrown by the predicate
     * @param predicate a non-interfering, stateless predicate to apply to elements of this stream
     * @return {@code true} if either all elements of the stream match the provided predicate or
     *         the stream is empty, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean allMatch(final Throwables.IntPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns whether no elements of this stream match the provided predicate.
     * May not evaluate the predicate on all elements if not necessary for determining the result.
     * If the stream is empty then {@code true} is returned and the predicate is not evaluated.
     *
     * <p>This is a short-circuiting terminal operation.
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
     * @param <E> the type of exception thrown by the predicate
     * @param predicate a non-interfering, stateless predicate to apply to elements of this stream
     * @return {@code true} if either no elements of the stream match the provided predicate or
     *         the stream is empty, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean noneMatch(final Throwables.IntPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns the first element of this stream wrapped in an {@code OptionalInt}, or an empty
     * {@code OptionalInt} if this stream is empty. This is a short-circuiting terminal operation:
     * it stops at the first element without processing the rest of the stream, which is then closed.
     *
     * <p>This method is an alias of {@link #first()} even in parallel: it does not race workers at the
     * terminal. Sequential streams return the encounter-order first element. Parallel streams return
     * the first element of the current pipeline iterator after any upstream reordering.
     * Use {@link #findAny(Throwables.IntPredicate)} for unordered parallel search. The {@code findFirst} name is kept to align with
     * the standard {@link java.util.stream.IntStream#findFirst()} API.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalInt first = IntStream.of(1, 2, 3, 4, 5).findFirst();  // returns OptionalInt.of(1)
     * OptionalInt none = IntStream.empty().findFirst();             // returns OptionalInt.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return an {@code OptionalInt} containing the first element of the stream, or an empty {@code OptionalInt} if the stream is empty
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
     * Returns the first element of this stream wrapped in an {@code OptionalInt}, or an empty
     * {@code OptionalInt} if this stream is empty. This is a short-circuiting terminal operation:
     * it stops at the first element without processing the rest of the stream, which is then closed.
     *
     * <p>This method is an alias of {@link #first()} even in parallel: it does not race workers at the
     * terminal. Sequential streams return the encounter-order first element. Parallel streams return
     * the first element of the current pipeline iterator after any upstream reordering.
     * Use {@link #findAny(Throwables.IntPredicate)} for unordered parallel search. The {@code findAny} name is kept to align with the standard Stream API naming conventions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalInt any = IntStream.of(1, 2, 3, 4, 5).findAny();  // returns OptionalInt.of(1)
     * OptionalInt none = IntStream.empty().findAny();           // returns OptionalInt.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return an {@code OptionalInt} containing the first element of the stream, or an empty {@code OptionalInt} if the stream is empty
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
     * Returns the first element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalInt}, or an empty {@code OptionalInt} if no element matches. This is a
     * short-circuiting terminal operation: it stops at the first match, and the stream is then closed.
     *
     * <p>When several elements match, the one at the smallest encounter-order index in the current
     * pipeline wins. Parallel intermediate operations may already have reordered the original source.
     * If that ordering guarantee is not needed,
     * {@link #findAny(Throwables.IntPredicate)} may find a match faster in parallel.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalInt firstEven = IntStream.of(1, 3, 4, 6, 8).findFirst(x -> x % 2 == 0);  // returns OptionalInt.of(4)
     * OptionalInt none = IntStream.of(1, 3, 5).findFirst(x -> x % 2 == 0);             // returns OptionalInt.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalInt} containing the first element that matches the predicate, or an empty {@code OptionalInt} if no element matches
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
     * Returns any element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalInt}, or an empty {@code OptionalInt} if no element matches. This is a
     * short-circuiting terminal operation: it stops as soon as a match is found, and the stream is then closed.
     *
     * <p>In sequential streams this behaves exactly like {@link #findFirst(Throwables.IntPredicate)}. In parallel
     * streams there is no ordering guarantee: the matching element found first by any worker thread is
     * returned, so the result may differ between runs — which is what can make it faster than
     * {@link #findFirst(Throwables.IntPredicate)} in parallel. (Note the contrast with the no-arg {@link #findAny()},
     * which is an alias of {@link #first()}.)</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalInt anyEven = IntStream.of(1, 3, 4, 6, 8).findAny(x -> x % 2 == 0);  // returns a matching element, e.g. OptionalInt.of(4)
     * OptionalInt none = IntStream.of(1, 3, 5).findAny(x -> x % 2 == 0);           // returns OptionalInt.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalInt} containing a matching element, or an empty {@code OptionalInt} if no element matches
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
     * Returns the last element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalInt}, or an empty {@code OptionalInt} if no element matches. This is a terminal
     * operation, and the stream is then closed.
     *
     * <p>Finding the last match generally requires traversing the source. Array-backed streams may
     * instead search backwards and stop at the first matching element. When several elements match,
     * the one at the largest encounter-order index in the current pipeline wins. Parallel
     * intermediate operations may already have reordered the original source.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalInt lastEven = IntStream.of(1, 3, 4, 6, 8).findLast(x -> x % 2 == 0);  // returns OptionalInt.of(8)
     * OptionalInt none = IntStream.of(1, 3, 5).findLast(x -> x % 2 == 0);            // returns OptionalInt.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalInt} containing the last element that matches the predicate, or an empty {@code OptionalInt} if no element matches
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
     * Returns an OptionalInt describing the minimum element of this stream,
     * or an empty optional if this stream is empty.
     *
     * <p>This is a terminal operation.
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
     * @return an OptionalInt containing the minimum element of this stream,
     *         or an empty OptionalInt if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalInt min() throws IllegalStateException;

    /**
     * Returns an OptionalInt describing the maximum element of this stream,
     * or an empty optional if this stream is empty.
     *
     * <p>This is a terminal operation.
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
     * @return an OptionalInt containing the maximum element of this stream,
     *         or an empty OptionalInt if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalInt max() throws IllegalStateException;

    /**
     * Returns the <i>k-th</i> largest element in the stream.
     * If the stream is empty or the count of elements is less than k, an empty OptionalInt is returned.
     *
     * <p>This is a terminal operation.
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
     * @param k the position (1-based) of the largest element to retrieve; must be positive
     * @return an OptionalInt containing the k-th largest element, or an empty OptionalInt if the stream is empty or the count of elements is less than k
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is not positive.
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalInt kthLargest(int k) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the sum of elements in this stream. This is a special case of a reduction.
     *
     * <p>This is a terminal operation.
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
     * @return the sum of elements in this stream. Returns 0 if the stream is empty.
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the sum overflows the {@code int} range
     * @see #average()
     * @see #reduce(int, IntBinaryOperator)
     */
    @SequentialOnly
    @TerminalOp
    public abstract int sum() throws IllegalStateException, ArithmeticException;

    /**
     * Returns an OptionalDouble describing the arithmetic mean of elements of this stream,
     * or an empty optional if this stream is empty.
     *
     * <p>This is a terminal operation.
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
     * @return an OptionalDouble containing the arithmetic mean of elements of this stream,
     *         or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalDouble average() throws IllegalStateException;

    /**
     * Returns an IntSummaryStatistics describing various summary data about the elements of this stream.
     * The statistics include count, sum, min, max, and average.
     *
     * <p>This is a terminal operation.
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
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return an IntSummaryStatistics describing various summary data about the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract IntSummaryStatistics summaryStatistics() throws IllegalStateException;

    /**
     * Returns a pair consisting of IntSummaryStatistics for the elements of this stream,
     * and an Optional containing a map of percentiles if the stream is not empty.
     * To calculate the percentiles of the elements in the stream, all elements will be loaded into memory and sorted (using parallel sort when this stream is parallel) if not already sorted.
     *
     * <p>This is a terminal operation.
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
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; buffers all elements in memory.
     *
     * @return a Pair where the first element is IntSummaryStatistics and the second element is
     *         an Optional containing a map from each {@link Percentage} to its corresponding value,
     *         or an empty Optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @ParallelSupported
    @TerminalOp
    public abstract Pair<IntSummaryStatistics, Optional<Map<Percentage, Integer>>> summaryStatisticsAndPercentiles() throws IllegalStateException;

    /**
     * Merges this stream with another stream, selecting elements based on the provided selector function.
     * The selector function determines which element to take from the two streams at each step.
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
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned,
     *                     otherwise the second parameter is selected.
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
     * Zips this stream with the given stream using the provided zip function.
     * The zip function takes elements from this stream and the given stream until either the current stream or the given stream runs out of elements.
     * The resulting stream will have the length of the shorter of the current stream and the given stream.
     * This is an intermediate operation.
     *
     * <p>This operation can be parallelized if the stream supports parallel processing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(1, 2, 3)
     *          .zipWith(IntStream.of(10, 20, 30, 40),
     *                   (a, b) -> a + b)
     *          .toArray();   // returns [11, 22, 33]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the IntStream to be combined with the current IntStream. Must be {@code non-null}. Will be closed along with this stream.
     * @param zipFunction an IntBinaryOperator that determines the combination of elements in the combined IntStream.
     * @return a new IntStream that is the result of combining the current IntStream with the given IntStream
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     * @see #zipWith(IntStream, int, int, IntBinaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream zipWith(IntStream b, IntBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Zips this stream with two other streams using the provided zip function.
     * This is an intermediate operation that combines elements from three streams.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the second IntStream to be combined with the current IntStream. Will be closed along with this IntStream.
     * @param c the third IntStream to be combined with the current IntStream. Will be closed along with this IntStream.
     * @param zipFunction an IntTernaryOperator that determines the combination of elements in the combined IntStream.
     * @return a new IntStream that is the result of combining the current IntStream with the given IntStreams
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     * @see #zipWith(IntStream, IntStream, int, int, int, IntTernaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream zipWith(IntStream b, IntStream c, IntTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Zips this stream with the given stream using the provided zip function, with default values for missing elements.
     * This is an intermediate operation that combines elements from two streams pairwise.
     *
     * <p>The resulting stream will have the length of the longer of the two streams.
     * Default values are used when one stream runs out of elements before the other.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntStream.of(1, 2, 3)
     *          .zipWith(IntStream.of(10), 0, 0, (a, b) -> a + b)
     *          .toArray();   // returns [11, 2, 3]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the IntStream to be combined with the current IntStream. Will be closed along with this IntStream.
     * @param valueForNoneA the default value to use for the current IntStream when it runs out of elements
     * @param valueForNoneB the default value to use for the given IntStream when it runs out of elements
     * @param zipFunction an IntBinaryOperator that determines the combination of elements in the combined IntStream.
     * @return a new IntStream that is the result of combining the current IntStream with the given IntStream
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream zipWith(IntStream b, int valueForNoneA, int valueForNoneB, IntBinaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Zips this stream with two other streams using the provided zip function, with default values for missing elements.
     * This is an intermediate operation that combines elements from three streams.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the second IntStream to be combined with the current IntStream. Will be closed along with this IntStream.
     * @param c the third IntStream to be combined with the current IntStream. Will be closed along with this IntStream.
     * @param valueForNoneA the default value to use for the current IntStream when it runs out of elements
     * @param valueForNoneB the default value to use for the second IntStream when it runs out of elements
     * @param valueForNoneC the default value to use for the third IntStream when it runs out of elements
     * @param zipFunction an IntTernaryOperator that determines the combination of elements in the combined IntStream.
     * @return a new IntStream that is the result of combining the current IntStream with the given IntStreams
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream zipWith(IntStream b, IntStream c, int valueForNoneA, int valueForNoneB, int valueForNoneC, IntTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Converts this IntStream to a LongStream by widening each int element to a long element.
     * This is an intermediate operation that transforms the stream type while preserving all values.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a LongStream containing the elements of this stream widened to long
     * @throws IllegalStateException if the stream is already closed
     * @see #asFloatStream()
     * @see #asDoubleStream()
     * @see #mapToLong(IntToLongFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract LongStream asLongStream() throws IllegalStateException;

    /**
     * Converts this IntStream to a FloatStream by converting each int element to a float element.
     * This is an intermediate operation that transforms the stream type to floating-point representation.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a FloatStream containing the elements of this stream converted to float
     * @throws IllegalStateException if the stream is already closed
     * @see #asLongStream()
     * @see #asDoubleStream()
     * @see #mapToFloat(IntToFloatFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract FloatStream asFloatStream() throws IllegalStateException;

    /**
     * Converts this IntStream to a DoubleStream by converting each int element to a double element.
     * This is an intermediate operation that transforms the stream type to double-precision floating-point.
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
     * double stdDev = IntStream.of(scores)
     *     .asDoubleStream()
     *     .map(d -> Math.pow(d - mean, 2))
     *     .average()
     *     .map(Math::sqrt)
     *     .orElse(0.0);
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a DoubleStream containing the elements of this stream converted to double
     * @throws IllegalStateException if the stream is already closed
     * @see #asLongStream()
     * @see #asFloatStream()
     * @see #mapToDouble(IntToDoubleFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream asDoubleStream() throws IllegalStateException;

    /**
     * Returns a Stream consisting of the elements of this stream, each boxed to an Integer.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a Stream consisting of the elements of this stream, each boxed to an Integer
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<Integer> boxed() throws IllegalStateException;

    /**
     * Converts this IntStream to a java.util.stream.IntStream.
     * This allows interoperability with the standard Java Stream API.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>Closing the returned JDK stream closes this stream (even when it has no close handlers) and invokes its close
     * handlers exactly once.</p>
     *
     * <p>JDK terminal operations never close a stream, so the abacus "closed after a terminal operation" guarantee
     * does not carry over: when this stream holds resources (files, readers, close handlers), close the returned
     * JDK stream explicitly, e.g. with try-with-resources.</p>
     *
     * <p>The returned JDK stream preserves this stream's parallel or sequential execution mode.</p>
     *
     * @return a java.util.stream.IntStream containing the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @ParallelSupported
    @IntermediateOp
    public abstract java.util.stream.IntStream toJdkStream() throws IllegalStateException;

    /**
     * Transforms this IntStream using the provided function that operates on java.util.stream.IntStream.
     * This method allows applying standard Java Stream API operations and converting back to IntStream.
     * The transformation is applied immediately (not deferred).
     *
     * <p>The function receives a JDK stream with this stream's current execution mode. The result adopts
     * the execution mode of the JDK stream returned by the function; when both this stream and that JDK stream are
     * parallel, the result also keeps this stream's parallel settings (maximum thread count, split strategy and
     * executor). Closing the result also closes this stream.
     * If the transfer function throws, this stream is closed before the exception propagates.
     * If it returns {@code null}, this stream is closed and {@code NullPointerException} is thrown.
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
     * @param transfer the function to transform the java.util.stream.IntStream
     * @return a new IntStream resulting from the transformation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code transfer} is {@code null}.
     * @throws NullPointerException if {@code transfer} returns {@code null}; this stream is closed
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public IntStream transformViaJdkStream(final Function<? super java.util.stream.IntStream, ? extends java.util.stream.IntStream> transfer)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(transfer, cs.transfer);

        return transformViaJdkStream(transfer, false);
    }

    /**
     * Transforms this IntStream using the provided function that operates on java.util.stream.IntStream.
     * This method allows applying standard Java Stream API operations and converting back to IntStream.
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
     * @param transfer the function to transform the java.util.stream.IntStream
     * @param deferred if {@code true}, the transformation is deferred until the returned stream is first traversed (closing it before that closes this stream without invoking {@code transfer});
     *                 if {@code false}, the transformation is applied immediately
     * @return a new IntStream resulting from the transformation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code transfer} is {@code null}.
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
            final Object lock = new Object();
            final IntStream[] initialized = new IntStream[1];
            final boolean[] closed = { false };

            // As Stream.transformViaJdkStream (review 2026-11-27): closing the result before it is traversed closes this stream
            // without invoking transfer, which would also fail if this stream had been closed first.
            @SuppressWarnings("resource") // the stream taken from initialized[0] is closed here
            final Runnable closeInitialized = () -> {
                final IntStream s;

                synchronized (lock) {
                    closed[0] = true;
                    s = initialized[0];
                    initialized[0] = null;
                }

                if (s != null) {
                    s.close();
                }
            };

            @SuppressWarnings("resource") // the transferred stream is published to initialized[0] (closed by closeInitialized) or closed here
            final IntIteratorEx iter = IntIteratorEx.deferEx(() -> {
                synchronized (lock) {
                    if (closed[0]) {
                        return IntIteratorEx.empty();
                    }
                }

                java.util.stream.IntStream jdkResult = null;
                IntStream s = null;
                final IntIteratorEx resultIter;

                try {
                    // deep review 2026-11-30 (round 12, D3): a null result is a NullPointerException (this stream is
                    // closed below, as on any failure of transfer), as Stream.transform. It used to be an empty stream.
                    jdkResult = N.requireNonNull(transfer.apply(toJdkStream()), "transfer returned null");
                    s = IntStream.from(jdkResult);
                    resultIter = s.iteratorEx();
                } catch (final Throwable e) { // NOSONAR
                    closeOpenedSource(s != null ? s : jdkResult, e);
                    closeAfterFailure(e);
                    throw e;
                }

                final boolean closeNow;

                synchronized (lock) {
                    if (closed[0]) {
                        closeNow = true;
                    } else {
                        initialized[0] = s;
                        closeNow = false;
                    }
                }

                if (closeNow) {
                    s.close();
                    return IntIteratorEx.empty();
                }

                return resultIter;
            });

            return new IteratorIntStream(iter, false, mergeCloseHandlers(closeInitialized, closeHandlersForNewStream(), true));
        } else {
            // The transfer runs eagerly here, so a failure must close this stream (and its source) before propagating,
            // like transform/sps/psp; linkCloseToThisAfter does that and then links close on success.
            return linkCloseToThisAfter(() -> {
                // deep review 2026-11-30 (round 12, D3): a null result is a NullPointerException; see the deferred branch.
                final IntStream result = IntStream.from(N.requireNonNull(transfer.apply(toJdkStream()), "transfer returned null"));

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
     *
     * <p><b>Warning:</b> this method does not close the stream. Close it once the iteration is done - with
     * try-with-resources, as below - or the resources behind it may leak; a warning is logged when the stream has
     * close handlers. Prefer an eager terminal operation such as {@link #toArray()} when lazy pulling is not needed.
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
     * <p><b>Do not iterate the returned iterator after this stream is closed.</b> Closing this stream may not stop the
     * iteration on the returned iterator, but once the stream has been closed, the iterator SHOULD NOT be iterated any
     * further. See {@link BaseStream#iterator()} for how an iterator obtained before {@link #close()} behaves
     * afterwards, including the known limitation behind a {@code flatMap} stage.</p>
     *
     * <p><b>Operation characteristics:</b> {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return an iterator over the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @deprecated advisory only and by design, as {@link BaseStream#iterator()} - this method is fully supported and is
     *             NOT slated for removal. The returned iterator does not auto-close the stream, so it may leak resources
     *             if you forget to close it. Use the try-with-resources form shown above, or prefer an eager terminal
     *             such as {@link #toArray()} when lazy pull semantics are not required. It is intentionally kept
     *             {@code @Deprecated} to nudge callers toward auto-closing usage.
     * @see BaseStream#iterator()
     * @see #toArray()
     */
    @Deprecated
    @SequentialOnly
    @Override
    public IntIterator iterator() throws IllegalStateException {
        assertNotClosed();

        if (!isEmptyCloseHandlers(closeHandlers()) && logger.isWarnEnabled()) {
            logger.warn("Remember to close {} after iteration because it has close handlers", ClassUtil.getSimpleClassName(getClass()));
        }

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

    // private static final IntStream EMPTY_STREAM = new ArrayIntStream(N.EMPTY_INT_ARRAY, true, null);

    /**
     * Returns an empty IntStream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create an empty stream
     * IntStream empty = IntStream.empty();
     * long count = empty.count();   // returns 0
     *
     * // Useful as a default return value
     * public IntStream getNumbers(boolean condition) {
     *     return condition ? IntStream.of(1, 2, 3) : IntStream.empty();
     * }
     * }</pre>
     *
     * @return an empty IntStream
     */
    public static IntStream empty() {
        return new ArrayIntStream(N.EMPTY_INT_ARRAY, true, null);
    }

    /**
     * Returns an IntStream that is lazily populated by an input supplier.
     * This is a static factory method that defers stream creation until the returned stream is first traversed.
     *
     * <p>The supplier is invoked at most once, and its outcome is memoized: a successful result is reused, and a failure
     * is final - a later traversal rethrows it. Closing the returned stream never invokes the supplier: it closes the
     * stream the supplier returned, if any, and if the returned stream is closed without ever being traversed (by
     * {@code close()}, or by a terminal operation that needs no element, such as {@code limit(0).toArray()}), the
     * supplier is not invoked at all, so a supplier that opens a resource (a file, a JDBC cursor, &hellip;) opens nothing
     * in that case. Once the returned stream is closed, an iterator obtained from it before reports no further
     * elements, whether or not it had been traversed. A {@code null} result is treated as an empty stream.
     *
     * <p>The returned stream is sequential, also when the supplied stream is parallel: the stages already attached to
     * the supplied stream keep running in parallel, but operations added to the returned stream run sequentially unless
     * {@code parallel()} is called on it.
     *
     * <p><b>Implementation Note:</b> a supplier that returns the deferred stream itself fails with {@code IllegalStateException}
     * instead of {@code StackOverflowError}; a stream derived from the deferred stream (for example {@code self.map(f)}) is
     * not detected (see {@link Stream#defer(Supplier)}).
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
     * @param supplier the supplier that provides the IntStream
     * @return a new IntStream supplied by the given supplier
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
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
        final IntStream result = IntStream.of(iter).onClose(newCloseHandler((Runnable) () -> {
            iter.stop();
            deferred.closeSupplied();
        }));

        deferred.setDeferredStream(result);

        return result;
    }

    /**
     * Creates an IntStream from a java.util.stream.IntStream.
     * This allows conversion from the standard Java Stream API to this IntStream implementation.
     *
     * <p>The returned IntStream is parallel if the provided java.util.stream.IntStream is parallel. A parallel JDK
     * stream is switched to sequential when this method is called (the caller's JDK stream is modified at call time,
     * even if the returned IntStream is never consumed). The stages already attached to the JDK pipeline therefore
     * run one element at a time on whichever thread pulls the next element of the returned IntStream (the caller, or a
     * worker of a parallel stage added afterwards), not in the JDK common pool; only the stages added to the returned
     * IntStream afterwards are executed in parallel.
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
     * @param stream the java.util.stream.IntStream to convert
     * @return an IntStream containing the elements from the input stream, or empty stream if input is null
     */
    public static IntStream from(final java.util.stream.IntStream stream) {
        if (stream == null) {
            return empty();
        }

        try {
            // Switch the JDK pipeline to sequential so iterator/count/toArray never run on ForkJoinPool.commonPool()
            // when the caller subsequently invokes .sequential() or configures a custom parallel executor.
            final boolean isParallel = stream.isParallel();
            final java.util.stream.IntStream initialSeqStream = isParallel ? stream.sequential() : stream;

            final IntIteratorEx iterEx = new IntIteratorEx() {
                private java.util.stream.IntStream seqStream = initialSeqStream;
                private long pendingSkip = 0;
                private PrimitiveIterator.OfInt iter = null;
                private boolean exhausted = false;

                private java.util.stream.IntStream consumeStreamForTerminal() {
                    // The field is kept (as before pendingSkip existed): a retry after a failing terminal call, e.g. on a JDK
                    // stream already operated upon, fails again with IllegalStateException instead of NullPointerException.
                    if (pendingSkip > 0) {
                        seqStream = seqStream.skip(pendingSkip);
                        pendingSkip = 0;
                    }

                    return seqStream;
                }

                @Override
                public boolean hasNext() {
                    if (exhausted) {
                        return false;
                    }

                    if (iter == null) {
                        iter = consumeStreamForTerminal().iterator();
                    }

                    final boolean ret = iter.hasNext();

                    if (!ret) {
                        exhausted = true;
                        iter = null;
                    }

                    return ret;
                }

                @Override
                public int nextInt() throws NoSuchElementException {
                    if (exhausted) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    if (iter == null) {
                        iter = consumeStreamForTerminal().iterator();
                    }

                    return iter.nextInt();
                }

                @Override
                public long count() {
                    if (exhausted) {
                        return 0;
                    }

                    if (iter == null) {
                        // deep review 2026-11-30 G21: exhausted only once the JDK call returns, as in Stream.from: a retry
                        // after it failed fails again (the JDK stream is consumed) instead of reporting 0.
                        final long ret = consumeStreamForTerminal().count();
                        exhausted = true;
                        return ret;
                    }

                    final long ret = super.count();
                    exhausted = true;
                    iter = null;
                    return ret;
                }

                @Override
                boolean supportsFailureAtomicAdvance() {
                    // Before iter is materialized, advance(n) only adds to pendingSkip and consumes nothing.
                    return iter == null;
                }

                @Override
                public void advance(final long n) {
                    if (n <= 0 || exhausted) {
                        return;
                    }

                    if (iter == null) {
                        if (Long.MAX_VALUE - pendingSkip < n) {
                            seqStream = seqStream.skip(pendingSkip);
                            pendingSkip = n;
                        } else {
                            pendingSkip += n;
                        }
                    } else {
                        super.advance(n);
                    }
                }

                @Override
                public int[] toArray() {
                    if (exhausted) {
                        return N.EMPTY_INT_ARRAY;
                    }

                    if (iter == null) {
                        // deep review 2026-11-30 G21: as in count(), exhausted only once the JDK call returns.
                        final int[] ret = consumeStreamForTerminal().toArray();
                        exhausted = true;
                        return ret;
                    }

                    final int[] ret = super.toArray();
                    exhausted = true;
                    iter = null;
                    return ret;
                }

                @Override
                public IntList toList() {
                    if (exhausted) {
                        return new IntList();
                    }

                    if (iter == null) {
                        return IntList.of(toArray());
                    }

                    final IntList ret = super.toList();
                    exhausted = true;
                    iter = null;
                    return ret;
                }
            };

            final Collection<LocalRunnable> closeHandlers = mergeCloseHandlers(initialSeqStream::close, null);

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
     * Creates an IntStream containing a single Integer element.
     * If the element is {@code null}, returns an empty stream.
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
     * Integer value = getValue();   // value is possibly null
     * IntStream.ofNullable(value).forEach(System.out::println);
     * }</pre>
     *
     * @param e the Integer element (nullable)
     * @return an IntStream containing the element, or empty stream if the element is null
     */
    public static IntStream ofNullable(final Integer e) {
        return e == null ? empty() : of(e);
    }

    /**
     * Creates an IntStream from an array of int values.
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
     * @param a the array of int values ({@code null} gives an empty stream)
     * @return an IntStream containing the elements from the array
     */
    public static IntStream of(final int... a) {
        return N.isEmpty(a) ? empty() : new ArrayIntStream(a);
    }

    /**
     * Creates an IntStream from a portion of an int array.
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
     * @param a the array of int values
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return an IntStream containing the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than
     *         the array length, or {@code fromIndex} is greater than {@code toIndex}
     */
    public static IntStream of(final int[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : new ArrayIntStream(a, fromIndex, toIndex);
    }

    /**
     * Creates an IntStream from an array of Integer objects.
     * Each Integer is unboxed to its primitive int value.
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
     * @param a the array of Integer objects ({@code null} elements are unboxed to {@code 0})
     * @return an IntStream containing the unboxed elements from the array
     */
    public static IntStream of(final Integer[] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).mapToInt(FI.unbox());
    }

    /**
     * Creates an IntStream from a portion of an Integer array.
     * Each Integer is unboxed to its primitive int value.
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
     * @param a the array of Integer objects ({@code null} elements in the range are unboxed to {@code 0})
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return an IntStream containing the unboxed elements from the specified range of the array
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than
     *         the array length, or {@code fromIndex} is greater than {@code toIndex}
     */
    public static IntStream of(final Integer[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : Stream.of(a, fromIndex, toIndex).mapToInt(FI.unbox());
    }

    /**
     * Creates an IntStream from a Collection of Integer objects.
     * Each Integer is unboxed to its primitive int value.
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
     * @param c the Collection of Integer objects ({@code null} elements are unboxed to {@code 0})
     * @return an IntStream containing the unboxed elements from the collection
     */
    public static IntStream of(final Collection<? extends Integer> c) {
        return N.isEmpty(c) ? empty() : Stream.of(c).mapToInt(FI.unbox());
    }

    /**
     * Creates an IntStream from an IntIterator.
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
     * @param iterator the IntIterator providing the elements
     * @return an IntStream containing the elements from the iterator, or empty stream if iterator is null
     */
    public static IntStream of(final IntIterator iterator) {
        return iterator == null ? empty() : new IteratorIntStream(iterator);
    }

    /**
     * Creates an IntStream from an OptionalInt.
     * If the OptionalInt is empty or {@code null}, returns an empty stream.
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
     * @param optional the OptionalInt containing the value
     * @return an IntStream containing the value if present, otherwise empty stream
     */
    public static IntStream of(final OptionalInt optional) {
        return optional == null || optional.isEmpty() ? IntStream.empty() : IntStream.of(optional.get());
    }

    /**
     * Creates an IntStream from a java.util.OptionalInt.
     * If the OptionalInt is empty or {@code null}, returns an empty stream.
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
     * @param optional the {@link java.util.OptionalInt} containing the value (may be {@code null})
     * @return an IntStream containing the value if present, otherwise empty stream
     */
    public static IntStream of(final java.util.OptionalInt optional) {
        return optional == null || optional.isEmpty() ? IntStream.empty() : IntStream.of(optional.getAsInt());
    }

    /**
     * Creates an IntStream from an {@link IntBuffer}, reading elements from the buffer's
     * current {@link IntBuffer#position() position} (inclusive) to its
     * {@link IntBuffer#limit() limit} (exclusive). Returns an empty stream if {@code buf}
     * is {@code null}.
     *
     * <p>The window {@code [position, limit)} is fixed when this method is called. The elements are read from the
     * buffer when the stream is traversed (directly from its backing array when {@link IntBuffer#hasArray()} is
     * {@code true}, otherwise by absolute {@code get(int)} on a {@link IntBuffer#duplicate() duplicate} taken when this
     * method is called), so the stream is a live view of that window: a write to the buffer is seen by elements not
     * yet read. This method never changes the buffer's position or limit, and changing them afterwards (for example
     * with {@code limit(n)}, {@code flip()} or {@code clear()}) does not affect the stream, so the buffer remains
     * usable right away.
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
     * @param buf the IntBuffer to read from (may be {@code null})
     * @return an IntStream over elements in {@code buf} from {@code position} (inclusive)
     *         to {@code limit} (exclusive), or an empty stream if {@code buf} is {@code null}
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
        final IntBuffer view = buf.duplicate();

        // Keep one run-once no-op close handler (not EMPTY_CLOSE_HANDLER, which counts as none) so iterator()'s close
        // warning and onClose()/close() behaviour stay consistent with the original range().map*(view::get) shape.
        final Collection<LocalRunnable> closeHandlers = mergeCloseHandlers(() -> {
            // the internal range stream's close(): nothing to release
        }, null);

        // Local class avoids capturing view/buf in synthetic final fields so the buffer is released on exhaustion.
        final class BufferIterator extends IntIteratorEx {
            private IntBuffer buffer;
            private int cursor;
            private final int toIndex;

            BufferIterator(final IntBuffer buffer) {
                this.buffer = buffer;
                this.cursor = buffer.position();
                this.toIndex = buffer.limit();
            }

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int ret = buffer.get(cursor++);

                if (cursor == toIndex) {
                    buffer = null;
                }

                return ret;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || cursor >= toIndex) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + (int) n : toIndex;

                if (cursor == toIndex) {
                    buffer = null;
                }
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor;
                cursor = toIndex;
                buffer = null;
                return ret;
            }

            @Override
            public int[] toArray() {
                if (cursor >= toIndex) {
                    return N.EMPTY_INT_ARRAY; // what the inherited toList().trimToSize().internalArray() returned
                }

                final int[] result = new int[toIndex - cursor];
                buffer.get(cursor, result);
                cursor = toIndex;
                buffer = null;
                return result;
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
            }
        }

        return new IteratorIntStream(new BufferIterator(view), closeHandlers);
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
        final int biggerSize = totalSize % maxChunkCount == 0 ? totalSize / maxChunkCount : totalSize / maxChunkCount + 1;
        final int biggerCount = totalSize % maxChunkCount;
        final int smallerSize = Math.max(totalSize / maxChunkCount, 1);
        final int smallerCount = count - biggerCount;

        IntIterator iter = null;

        if (sizeSmallerFirst) {
            iter = new IntIteratorEx() {
                private int cnt = 0;
                private int cursor = 0;

                @Override
                public boolean hasNext() {
                    return cursor < totalSize;
                }

                @Override
                public int nextInt() throws NoSuchElementException {
                    if (cursor >= totalSize) {
                        throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    return mapper.applyAsInt(cursor, cursor = (cnt++ < smallerCount ? cursor + smallerSize : cursor + biggerSize));
                }

                @Override
                boolean supportsFailureAtomicAdvance() {
                    return true;
                }

                @Override
                public void advance(long n) {
                    if (n > 0) {
                        cnt += (int) Math.min(n, count - cnt);
                        // The skipped prefix has at most two chunk sizes; jump directly to its end without invoking the mapper.
                        cursor = Math.min(cnt, smallerCount) * smallerSize + Math.max(0, cnt - smallerCount) * biggerSize;
                    }
                }

                @Override
                public long count() {
                    final long ret = count - cnt;
                    cnt = count;
                    cursor = totalSize;
                    return ret;
                }
            };
        } else {
            iter = new IntIteratorEx() {
                private int cnt = 0;
                private int cursor = 0;

                @Override
                public boolean hasNext() {
                    return cursor < totalSize;
                }

                @Override
                public int nextInt() throws NoSuchElementException {
                    if (cursor >= totalSize) {
                        throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    return mapper.applyAsInt(cursor, cursor = (cnt++ < biggerCount ? cursor + biggerSize : cursor + smallerSize));
                }

                @Override
                boolean supportsFailureAtomicAdvance() {
                    return true;
                }

                @Override
                public void advance(long n) {
                    if (n > 0) {
                        cnt += (int) Math.min(n, count - cnt);
                        // The skipped prefix has at most two chunk sizes; jump directly to its end without invoking the mapper.
                        cursor = Math.min(cnt, biggerCount) * biggerSize + Math.max(0, cnt - biggerCount) * smallerSize;
                    }
                }

                @Override
                public long count() {
                    final long ret = count - cnt;
                    cnt = count;
                    cursor = totalSize;
                    return ret;
                }
            };
        }

        return IntStream.of(iter);
    }

    /**
     * Flattens a two-dimensional int array into a single IntStream.
     * Elements are read row by row (horizontally).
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
     * @param a the two-dimensional int array to flatten ({@code null} rows are treated as empty)
     * @return an IntStream containing all elements from the array in row-major order
     */
    public static IntStream flatten(final int[][] a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        return concat(a);
    }

    /**
     * Flattens a two-dimensional int array into a single IntStream.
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
     * @param a the two-dimensional int array to flatten ({@code null} rows are treated as empty)
     * @param vertically if {@code true}, elements are read column by column; if {@code false}, row by row
     * @return an IntStream containing all elements from the array
     */
    public static IntStream flatten(final int[][] a, final boolean vertically) {
        if (N.isEmpty(a)) {
            return empty();
        } else if (!vertically) {
            return concat(a);
        } else if (a.length == 1) {
            // The vertical walk below sizes itself from the rows at this call, so a single row is taken here too: a row
            // replaced before traversal could otherwise disagree with that size (wrong output, or a walk that never ends).
            return of(a[0]);
        }

        long n = 0;
        int maxLen = 0;
        int nonEmptyRows = 0;

        for (final int[] e : a) {
            final int len = N.len(e);

            if (len > 0) {
                n += len;
                nonEmptyRows++;

                if (len > maxLen) {
                    maxLen = len;
                }
            }
        }

        if (n == 0) {
            return empty();
        }

        // No of(row) shortcut for a single non-empty row (review 2026-11-26): the walks below read the rows when they
        // are traversed, as in r148, so a row replaced in the outer array before traversal is the one returned.

        final int rows = N.len(a);
        final long count = n;

        // The walk below checks about rows * maxLen positions, rescanning null or too short rows in every later column.
        // It is the fastest per element, so it is kept unless most of those positions are empty (jagged input such as
        // one long row among many short ones), where it would be up to 'rows' times slower than the elements it returns.
        if (((long) rows * maxLen) >>> 2 > n) {
            return of(flattenJaggedVertically(a, count, nonEmptyRows));
        }

        final IntIterator iter = new IntIteratorEx() {
            private int rowNum = 0;
            private int colNum = 0;
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                return cnt < count;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (cnt >= count) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cnt++;

                if (rowNum == rows) {
                    rowNum = 0;
                    colNum++;
                }

                while (a[rowNum] == null || colNum >= a[rowNum].length) {
                    if (rowNum < rows - 1) {
                        rowNum++;
                    } else {
                        rowNum = 0;
                        colNum++;
                    }
                }

                return a[rowNum++][colNum];
            }

            @Override
            public long count() {
                final long ret = count - cnt;
                cnt = count;
                return ret;
            }

            // The remaining size is known: fill an exactly sized list with the same nextInt() calls instead of growing
            // one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public IntList toList() {
                final long remaining = count - cnt;

                if (remaining <= 0) {
                    return new IntList();
                }

                if (remaining > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                }

                final int[] result = new int[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    result[i] = nextInt();
                }

                return IntList.of(result);
            }
        };

        return of(iter);
    }

    /**
     * Column-major iterator over a jagged {@code int[][]} (rows of different lengths, or {@code null} rows) holding
     * {@code count > 0} elements in total. It keeps the indices (in row order) of the rows that have an element in the
     * current column. A row that is too short for one column is too short for every later one, so it is dropped once
     * instead of being rescanned for every column: O(count + rows) in total instead of O(rows * longest row).
     */
    private static IntIterator flattenJaggedVertically(final int[][] a, final long count, final int nonEmptyRows) {
        return new IntIteratorEx() {
            private int[] activeRows = null;
            private int activeCount = 0;
            private int activeIndex = 0;
            private int colNum = 0;
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                return cnt < count;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (cnt >= count) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cnt++;

                if (activeIndex == activeCount) {
                    nextColumn();
                }

                final int ret = a[activeRows[activeIndex++]][colNum];

                if (cnt == count) {
                    activeRows = null;
                }

                return ret;
            }

            // Moves to the next column (the first one on the first call), keeping only the rows that have an element in it.
            private void nextColumn() {
                if (activeRows == null) {
                    activeRows = new int[nonEmptyRows];

                    for (int rowNum = 0; rowNum < a.length; rowNum++) {
                        if (a[rowNum] != null && a[rowNum].length > 0) {
                            if (activeCount == activeRows.length) {
                                activeRows = Arrays.copyOf(activeRows, Math.max(activeRows.length * 2, 16));
                            }

                            activeRows[activeCount++] = rowNum;
                        }
                    }
                } else {
                    colNum++;

                    int kept = 0;

                    for (int i = 0; i < activeCount; i++) {
                        if (colNum < a[activeRows[i]].length) {
                            activeRows[kept++] = activeRows[i];
                        }
                    }

                    activeCount = kept;
                }

                activeIndex = 0;
            }

            @Override
            public long count() {
                final long ret = count - cnt;
                cnt = count;
                activeRows = null;
                return ret;
            }

            // The remaining size is known: fill an exactly sized list with the same nextInt() calls instead of growing
            // one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public IntList toList() {
                final long remaining = count - cnt;

                if (remaining <= 0) {
                    return new IntList();
                }

                if (remaining > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                }

                final int[] result = new int[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    result[i] = nextInt();
                }

                return IntList.of(result);
            }
        };
    }

    /**
     * Flattens a two-dimensional int array into a single IntStream with alignment.
     * If arrays have different lengths, shorter arrays are padded with the specified value.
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
     * @param a the two-dimensional int array to flatten (a {@code null} row is treated as an empty row, so it is padded entirely)
     * @param valueForAlignment the element to append so each row/column has the same number of elements
     * @param vertically if {@code true}, elements are read column by column; if {@code false}, row by row
     * @return an IntStream containing all elements from the array with alignment padding
     */
    public static IntStream flatten(final int[][] a, final int valueForAlignment, final boolean vertically) {
        if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            // Sized from the rows at this call, like the vertical walk: a single row is taken here, as is.
            return of(a[0]);
        }

        long n = 0;
        int maxLen = 0;

        for (final int[] e : a) {
            n += N.len(e);
            maxLen = N.max(maxLen, N.len(e));
        }

        if (n == 0) {
            return empty();
        }

        final int rows = N.len(a);
        final int cols = maxLen;
        final long count = (long) rows * cols;
        IntIterator iter = null;

        if (vertically) {
            iter = new IntIteratorEx() {
                private int rowNum = 0;
                private int colNum = 0;
                private long cnt = 0;

                @Override
                public boolean hasNext() {
                    return cnt < count;
                }

                @Override
                public int nextInt() throws NoSuchElementException {
                    if (cnt >= count) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    cnt++;

                    if (rowNum == rows) {
                        rowNum = 0;
                        colNum++;
                    }

                    if (a[rowNum] == null || colNum >= a[rowNum].length) {
                        rowNum++;
                        return valueForAlignment;
                    } else {
                        return a[rowNum++][colNum];
                    }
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

                    if (n >= count - cnt) {
                        cnt = count;
                        return;
                    }

                    cnt += n;
                    colNum = (int) (cnt / rows);
                    rowNum = (int) (cnt % rows);
                }

                @Override
                public long count() {
                    final long ret = count - cnt;
                    cnt = count;
                    return ret;
                }

                // The remaining size is known: fill an exactly sized list with the same nextInt() calls instead of
                // growing one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
                @Override
                public IntList toList() {
                    final long remaining = count - cnt;

                    if (remaining <= 0) {
                        return new IntList();
                    }

                    if (remaining > Integer.MAX_VALUE - 8) {
                        throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                    }

                    final int[] result = new int[(int) remaining];

                    for (int i = 0; i < result.length; i++) {
                        result[i] = nextInt();
                    }

                    return IntList.of(result);
                }
            };

        } else {
            iter = new IntIteratorEx() {

                private int rowNum = 0;
                private int colNum = 0;
                private long cnt = 0;

                @Override
                public boolean hasNext() {
                    return cnt < count;
                }

                @Override
                public int nextInt() throws NoSuchElementException {
                    if (cnt >= count) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    cnt++;

                    if (colNum >= cols) {
                        colNum = 0;
                        rowNum++;
                    }

                    if (a[rowNum] == null || colNum >= a[rowNum].length) {
                        colNum++;
                        return valueForAlignment;
                    } else {
                        return a[rowNum][colNum++];
                    }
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

                    if (n >= count - cnt) {
                        cnt = count;
                        return;
                    }

                    cnt += n;
                    rowNum = (int) (cnt / cols);
                    colNum = (int) (cnt % cols);
                }

                @Override
                public long count() {
                    final long ret = count - cnt;
                    cnt = count;
                    return ret;
                }

                // The remaining size is known: fill row-by-row with System.arraycopy and Arrays.fill instead of
                // growing one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
                @Override
                public IntList toList() {
                    final long remaining = count - cnt;

                    if (remaining <= 0) {
                        return new IntList();
                    }

                    if (remaining > Integer.MAX_VALUE - 8) {
                        throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                    }

                    final int[] result = new int[(int) remaining];
                    final boolean fillPadding = valueForAlignment != 0;

                    if (colNum >= cols) {
                        colNum = 0;
                        rowNum++;
                    }

                    int pos = 0;
                    int r = rowNum;
                    int startCol = colNum;

                    while (r < rows) {
                        final int[] row = a[r++];
                        final int rowLen = N.len(row);
                        final int copyLen = rowLen > startCol ? Math.min(rowLen, cols) - startCol : 0;

                        if (copyLen > 0) {
                            System.arraycopy(row, startCol, result, pos, copyLen);
                            pos += copyLen;
                        }

                        final int padLen = cols - startCol - copyLen;

                        if (padLen > 0) {
                            if (fillPadding) {
                                Arrays.fill(result, pos, pos + padLen, valueForAlignment);
                            }

                            pos += padLen;
                        }

                        startCol = 0;
                    }

                    cnt = count;
                    rowNum = rows;
                    colNum = 0;

                    return IntList.of(result);
                }
            };
        }

        return of(iter);
    }

    /**
     * Flattens a three-dimensional int array into a single IntStream.
     * Elements are read in the order: array[i][j][k] for all valid indices.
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
     * @param a the three-dimensional int array to flatten ({@code null} sub-arrays at any level are treated as empty)
     * @return an IntStream containing all elements from the array
     */
    public static IntStream flatten(final int[][][] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).flatMapToInt(flattMapper);
    }

    /**
     * Creates an IntStream of sequential integers from startInclusive (inclusive) to endExclusive (exclusive).
     * If startInclusive &gt;= endExclusive, an empty stream is returned.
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
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the ending value (exclusive)
     * @return an IntStream of sequential integers
     */
    public static IntStream range(final int startInclusive, final int endExclusive) {
        if (startInclusive >= endExclusive) {
            return empty();
        }

        // Flagged sorted (strictly ascending, distinct): sorted()/distinct()/min()/top() take their sorted fast paths,
        // as JDK IntStream.range reports SORTED.
        return new IteratorIntStream(new IntIteratorEx() {
            private int next = startInclusive;
            private long cnt = (long) endExclusive - startInclusive;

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
                return next++;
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
                next = (int) (next + n);
            }

            @Override
            public long count() {
                final long ret = cnt;
                cnt = 0;
                return ret;
            }

            /**
             * @throws IllegalStateException if the number of remaining elements exceeds {@code Integer.MAX_VALUE - 8} (MAX_ARRAY_SIZE).
             */
            @Override
            public int[] toArray() throws IllegalStateException {
                // Same limit as toList() and every other sized toArray(): a count in (MAX_ARRAY_SIZE, Integer.MAX_VALUE]
                // used to attempt the allocation and fail with OutOfMemoryError (review 2026-11-26 nit I4g).
                if (cnt == 0) {
                    return N.EMPTY_INT_ARRAY;
                }

                if (cnt > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + cnt);
                }

                final int[] result = new int[(int) cnt];
                int value = next;

                // deep review 2026-11-30 G21: a local value and an int bound (the array length) instead of the 'next' and
                // long 'cnt' fields make this a plain counted loop for the JIT (measured about 1.8x faster for 4M elements).
                for (int i = 0; i < result.length; i++) {
                    result[i] = value++;
                }

                next = value;
                cnt = 0;

                return result;
            }

            // toIntList() reads this: wrap the exactly sized toArray() result instead of growing a list element by element.
            // An empty remainder returns an empty list, and an over-limit remainder (> MAX_ARRAY_SIZE) throws IllegalStateException immediately.
            @Override
            public IntList toList() {
                return cnt <= 0 ? new IntList() : IntList.of(toArray()); // toArray() rejects an over-limit cnt first
            }
        }, true, null);
    }

    /**
     * Creates an IntStream of integers from startInclusive (inclusive) to endExclusive (exclusive) with the specified step.
     * The step can be positive or negative but cannot be zero.
     * An ascending range ({@code by > 0}) is known to be sorted, and {@code toArray()}/{@code toIntList()} are size-limited as described in {@link #range(int, int)}.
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
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the ending value (exclusive)
     * @param by the step value
     * @return an IntStream of integers with the specified step
     * @throws IllegalArgumentException if {@code by} is zero.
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

        // An ascending range (by > 0) is flagged sorted so the sorted fast paths apply; a descending one is not.
        return new IteratorIntStream(new IntIteratorEx() {
            private int next = startInclusive;
            private long cnt = ((long) endExclusive - startInclusive) / by + (((long) endExclusive - startInclusive) % by == 0 ? 0 : 1);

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

            /**
             * @throws IllegalStateException if the number of remaining elements exceeds {@code Integer.MAX_VALUE - 8} (MAX_ARRAY_SIZE).
             */
            @Override
            public int[] toArray() throws IllegalStateException {
                // Same limit as toList() and every other sized toArray(): a count in (MAX_ARRAY_SIZE, Integer.MAX_VALUE]
                // used to attempt the allocation and fail with OutOfMemoryError (review 2026-11-26 nit I4g).
                if (cnt == 0) {
                    return N.EMPTY_INT_ARRAY;
                }

                if (cnt > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + cnt);
                }

                final int[] result = new int[(int) cnt];
                int value = next;

                // deep review 2026-11-30 G21: plain counted loop over locals, see range(int, int).
                for (int i = 0; i < result.length; i++, value += by) {
                    result[i] = value;
                }

                next = value;
                cnt = 0;

                return result;
            }

            // toIntList() reads this: wrap the exactly sized toArray() result instead of growing a list element by element.
            // An empty remainder returns an empty list, and an over-limit remainder (> MAX_ARRAY_SIZE) throws IllegalStateException immediately.
            @Override
            public IntList toList() {
                return cnt <= 0 ? new IntList() : IntList.of(toArray()); // toArray() rejects an over-limit cnt first
            }
        }, by > 0, null);
    }

    /**
     * Creates an IntStream of sequential integers from startInclusive (inclusive) to endInclusive (inclusive).
     * If startInclusive &gt; endInclusive, an empty stream is returned.
     * The stream is known to be sorted, and {@code toArray()}/{@code toIntList()} are size-limited as described in {@link #range(int, int)}.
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
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the ending value (inclusive)
     * @return an IntStream of sequential integers
     */
    public static IntStream rangeClosed(final int startInclusive, final int endInclusive) {
        if (startInclusive > endInclusive) {
            return empty();
        } else if (startInclusive == endInclusive) {
            return new ArrayIntStream(new int[] { startInclusive }, true, null); // one element: trivially sorted
        }

        // Flagged sorted (strictly ascending, distinct); see range(int, int).
        return new IteratorIntStream(new IntIteratorEx() {
            private int next = startInclusive;
            private long cnt = (long) endInclusive - startInclusive + 1;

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
                return next++;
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
                next = (int) (next + n);
            }

            @Override
            public long count() {
                final long ret = cnt;
                cnt = 0;
                return ret;
            }

            /**
             * @throws IllegalStateException if the number of remaining elements exceeds {@code Integer.MAX_VALUE - 8} (MAX_ARRAY_SIZE).
             */
            @Override
            public int[] toArray() throws IllegalStateException {
                // Same limit as toList() and every other sized toArray(): a count in (MAX_ARRAY_SIZE, Integer.MAX_VALUE]
                // used to attempt the allocation and fail with OutOfMemoryError (review 2026-11-26 nit I4g).
                if (cnt == 0) {
                    return N.EMPTY_INT_ARRAY;
                }

                if (cnt > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + cnt);
                }

                final int[] result = new int[(int) cnt];
                int value = next;

                // deep review 2026-11-30 G21: plain counted loop over locals, see range(int, int).
                for (int i = 0; i < result.length; i++) {
                    result[i] = value++;
                }

                next = value;
                cnt = 0;

                return result;
            }

            // toIntList() reads this: wrap the exactly sized toArray() result instead of growing a list element by element.
            // An empty remainder returns an empty list, and an over-limit remainder (> MAX_ARRAY_SIZE) throws IllegalStateException immediately.
            @Override
            public IntList toList() {
                return cnt <= 0 ? new IntList() : IntList.of(toArray()); // toArray() rejects an over-limit cnt first
            }
        }, true, null);
    }

    /**
     * Creates an IntStream of integers from startInclusive (inclusive) to endInclusive (inclusive) with the specified step.
     * The step can be positive or negative but cannot be zero.
     * An ascending range ({@code by > 0}) is known to be sorted, and {@code toArray()}/{@code toIntList()} are size-limited as described in {@link #range(int, int)}.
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
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the ending value (inclusive)
     * @param by the step value
     * @return an IntStream of integers with the specified step
     * @throws IllegalArgumentException if {@code by} is zero.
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

        // An ascending range (by > 0) is flagged sorted so the sorted fast paths apply; a descending one is not.
        return new IteratorIntStream(new IntIteratorEx() {
            private int next = startInclusive;
            private long cnt = ((long) endInclusive - startInclusive) / by + 1;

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

            /**
             * @throws IllegalStateException if the number of remaining elements exceeds {@code Integer.MAX_VALUE - 8} (MAX_ARRAY_SIZE).
             */
            @Override
            public int[] toArray() throws IllegalStateException {
                // Same limit as toList() and every other sized toArray(): a count in (MAX_ARRAY_SIZE, Integer.MAX_VALUE]
                // used to attempt the allocation and fail with OutOfMemoryError (review 2026-11-26 nit I4g).
                if (cnt == 0) {
                    return N.EMPTY_INT_ARRAY;
                }

                if (cnt > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + cnt);
                }

                final int[] result = new int[(int) cnt];
                int value = next;

                // deep review 2026-11-30 G21: plain counted loop over locals, see range(int, int).
                for (int i = 0; i < result.length; i++, value += by) {
                    result[i] = value;
                }

                next = value;
                cnt = 0;

                return result;
            }

            // toIntList() reads this: wrap the exactly sized toArray() result instead of growing a list element by element.
            // An empty remainder returns an empty list, and an over-limit remainder (> MAX_ARRAY_SIZE) throws IllegalStateException immediately.
            @Override
            public IntList toList() {
                return cnt <= 0 ? new IntList() : IntList.of(toArray()); // toArray() rejects an over-limit cnt first
            }
        }, by > 0, null);
    }

    /**
     * Creates an IntStream that repeats the specified element for the given number of times.
     *
     * <p>{@code n} may exceed {@code Integer.MAX_VALUE}: traversal, {@code skip}, {@code limit} and {@code count()} handle
     * that exactly, but {@code toArray()} and {@code toIntList()} throw {@link IllegalStateException} up front, without
     * allocating, when more than {@code Integer.MAX_VALUE - 8} (the maximum array size) elements remain.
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
     * @param element the int value to repeat
     * @param n the number of times to repeat the element
     * @return an IntStream containing n copies of the element
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public static IntStream repeat(final int element, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return empty();
        } else if (n < 10) {
            return new ArrayIntStream(Array.repeat(element, (int) n), true, null);
        }

        return new IteratorIntStream(new IntIteratorEx() {
            private long cnt = n;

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
        }, true, null);
    }

    /**
     * Creates an infinite IntStream of random integers.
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
     * @return an infinite IntStream of random integers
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
     * @see N#len(CharSequence)
     * @see N#len(int[])
     * @see N#len(Object[])
     * @see N#size(Collection)
     * @see N#size(Map)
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
     * @see N#len(CharSequence)
     * @see N#len(int[])
     * @see N#len(Object[])
     * @see N#size(Collection)
     * @see N#size(Map)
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
     * @throws IllegalArgumentException if {@code indexFunction} is {@code null}.
     * @see #ofIndices(Object, int, int, ObjIntFunction)
     */
    @Beta
    public static <AC> IntStream ofIndices(final AC source, final ObjIntFunction<? super AC, Integer> indexFunction) throws IllegalArgumentException {
        N.checkArgNotNull(indexFunction, cs.indexFunction);

        return ofIndices(source, 0, indexFunction);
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
        N.checkArgNotNegative(fromIndex, cs.fromIndex);
        N.checkArgNotNull(indexFunction, cs.indexFunction);

        return ofIndices(source, fromIndex, 1, indexFunction);
    }

    /**
     * Creates an IntStream of indices from the given source starting from the specified index,
     * advancing by the specified increment, using the provided index function.
     * A positive increment iterates forward; a negative increment iterates backward.
     * If an index lookup fails during manual iteration, the next pull retries that lookup from the same starting index.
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

        // Lazy, like every other factory: both the initial lookup and the live source length are read during
        // traversal rather than when the stream is built, so mutable sources (List, StringBuilder) are not truncated.
        return of(new IntIteratorEx() {
            private boolean started = false;
            private boolean hasNextVal = false;
            private int cur = N.INDEX_NOT_FOUND;

            @Override
            public boolean hasNext() {
                if (!hasNextVal) {
                    if (!started) {
                        final Integer idx = indexFunction.apply(source, fromIndex);
                        cur = idx == null ? N.INDEX_NOT_FOUND : idx;
                        started = true;
                    } else if (cur >= 0) {
                        final long nextIndex = (long) cur + increment;

                        if (nextIndex < 0 || (increment > 0 && nextIndex >= sourceLength(source))) {
                            cur = N.INDEX_NOT_FOUND;
                        } else {
                            final Integer idx = indexFunction.apply(source, (int) nextIndex);
                            cur = idx == null ? N.INDEX_NOT_FOUND : idx;
                        }
                    }

                    hasNextVal = cur >= 0;
                }

                return hasNextVal;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;

                return cur;
            }
        });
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
     * Creates a stream that iterates using the given <i>hasNext</i> and <i>next</i> suppliers.
     * After the {@code hasNext} supplier first returns {@code false}, the stream remains exhausted
     * and that supplier is not invoked again.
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
     * @param hasNext a BooleanSupplier that returns {@code true} if the iteration should continue
     * @param next an IntSupplier that provides the next int in the iteration
     * @return an IntStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code next} is {@code null}.
     * @see Stream#iterate(BooleanSupplier, Supplier)
     */
    public static IntStream iterate(final BooleanSupplier hasNext, final IntSupplier next) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(next, cs.next);

        return new IteratorIntStream(new IntIteratorEx() {
            private boolean hasMore = true;
            private boolean hasNextVal = false;

            @Override
            public boolean hasNext() {
                if (!hasNextVal && hasMore) {
                    hasNextVal = hasNext.getAsBoolean();

                    if (!hasNextVal) {
                        hasMore = false;
                    }
                }

                return hasNextVal;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (!hasNextVal && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;
                return next.getAsInt();
            }
        });
    }

    /**
     * Creates a stream that iterates from an initial value, applying a function to generate subsequent values,
     * and continues as long as the hasNext supplier returns {@code true}.
     * After the {@code hasNext} supplier first returns {@code false}, the stream remains exhausted
     * and that supplier is not invoked again.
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
     * @param hasNext a BooleanSupplier that returns {@code true} if the iteration should continue
     * @param f a function to apply to the previous element to generate the next element
     * @return an IntStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, BooleanSupplier, java.util.function.UnaryOperator)
     */
    public static IntStream iterate(final int init, final BooleanSupplier hasNext, final IntUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return new IteratorIntStream(new IntIteratorEx() {
            private int cur = 0;
            private boolean isFirst = true;
            private boolean hasMore = true;
            private boolean hasNextVal = false;

            @Override
            public boolean hasNext() {
                if (!hasNextVal && hasMore) {
                    hasNextVal = hasNext.getAsBoolean();

                    if (!hasNextVal) {
                        hasMore = false;
                    }
                }

                return hasNextVal;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (!hasNextVal && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;

                if (isFirst) {
                    isFirst = false;
                    cur = init;
                } else {
                    cur = f.applyAsInt(cur);
                }

                return cur;
            }
        });
    }

    /**
     * Creates a stream that iterates from an initial value, applying a function to generate subsequent values,
     * and continues as long as a predicate is satisfied.
     * After the {@code hasNext} predicate first returns {@code false}, the stream remains exhausted
     * and neither {@code hasNext} nor {@code f} is invoked again.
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
     * @param hasNext a predicate that determines if the returned stream has next by testing hasNext.test(init) for first time and hasNext.test(f.applyAsInt(previous)) for remaining elements
     * @param f a function to apply to the previous element to generate the next element
     * @return an IntStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, java.util.function.Predicate, java.util.function.UnaryOperator)
     */
    public static IntStream iterate(final int init, final IntPredicate hasNext, final IntUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return new IteratorIntStream(new IntIteratorEx() {
            private int cur = 0;
            private boolean isFirst = true;
            private boolean hasMore = true;
            private boolean hasNextVal = false;
            private int pending;
            private boolean hasPending = false;

            @Override
            public boolean hasNext() {
                if (!hasNextVal && hasMore) {
                    if (isFirst) {
                        hasNextVal = hasNext.test(init);
                        if (hasNextVal) {
                            isFirst = false;
                            cur = init;
                        }
                    } else {
                        if (!hasPending) {
                            pending = f.applyAsInt(cur);
                            hasPending = true;
                        }
                        hasNextVal = hasNext.test(pending);
                        hasPending = false;
                        if (hasNextVal) {
                            cur = pending;
                        }
                    }

                    if (!hasNextVal) {
                        hasMore = false;
                    }
                }

                return hasNextVal;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (!hasNextVal && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;
                return cur;
            }
        });
    }

    /**
     * Creates a stream that iterates from an initial value, applying a function to generate subsequent values.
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
     * @param f a function to apply to the previous element to generate the next element
     * @return an IntStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code f} is {@code null}.
     * @see Stream#iterate(Object, java.util.function.UnaryOperator)
     */
    public static IntStream iterate(final int init, final IntUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(f, cs.f);

        return new IteratorIntStream(new IntIteratorEx() {
            private int cur = 0;
            private boolean isFirst = true;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                if (isFirst) {
                    isFirst = false;
                    cur = init;
                } else {
                    cur = f.applyAsInt(cur);
                }

                return cur;
            }
        });
    }

    /**
     * Generates an IntStream using the provided IntSupplier.
     * The supplier is used to generate each element of the stream.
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
     * @param s the IntSupplier that provides the elements of the stream
     * @return an IntStream generated by the given supplier
     * @throws IllegalArgumentException if {@code s} is {@code null}.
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
     * Concatenates multiple arrays of ints into a single IntStream.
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
     * @param a the arrays of ints to concatenate ({@code null} arrays are treated as empty)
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

        return of(new IntIteratorEx() {
            private int rowIndex = 0;
            private int[] cur = null;
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                while (cur == null || cursor >= cur.length) {
                    if (rowIndex >= a.length) {
                        cur = null;
                        cursor = 0;
                        return false;
                    }

                    cur = a[rowIndex++];
                    cursor = 0;
                }

                return true;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if ((cur == null || cursor >= cur.length) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur[cursor++];
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                long remaining = n;

                while (remaining > 0 && hasNext()) {
                    final int step = (int) Math.min(remaining, cur.length - cursor);
                    cursor += step;
                    remaining -= step;
                }
            }

            @Override
            public long count() {
                long result = cur == null ? 0 : cur.length - cursor;
                cur = null;
                cursor = 0;

                while (rowIndex < a.length) {
                    result += N.len(a[rowIndex++]);
                }

                return result;
            }

            @Override
            public int[] toArray() {
                long total = cur == null ? 0 : cur.length - cursor;

                for (int i = rowIndex; i < a.length; i++) {
                    total += N.len(a[i]);
                }

                if (total == 0) {
                    cur = null;
                    cursor = 0;
                    rowIndex = a.length;
                    return N.EMPTY_INT_ARRAY;
                }

                if (total > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + total);
                }

                final int[] result = new int[(int) total];
                int pos = 0;

                if (cur != null && cursor < cur.length) {
                    final int len = cur.length - cursor;
                    System.arraycopy(cur, cursor, result, 0, len);
                    pos = len;
                }

                while (rowIndex < a.length) {
                    final int[] row = a[rowIndex++];
                    final int len = N.len(row);

                    if (len > 0) {
                        System.arraycopy(row, 0, result, pos, len);
                        pos += len;
                    }
                }

                cur = null;
                cursor = 0;
                return result;
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
            }
        });
    }

    /**
     * Concatenates multiple IntIterators into a single IntStream.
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
     * Concatenates multiple IntStreams into a single IntStream.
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
     * Concatenates a list of int arrays into a single IntStream.
     *
     * <p>The list is not copied: it is read, while the stream is traversed, through an iterator obtained when this
     * method is called. It must therefore not be structurally modified between this call and the end of the traversal
     * (a change in between may fail the traversal with {@code ConcurrentModificationException}, or be seen by it: an
     * {@code ArrayList} cleared before the traversal gives an empty stream).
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

        return of(new IntIteratorEx() {
            private final Iterator<int[]> iter = c.iterator();
            private int[] cur;
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                while (N.isEmpty(cur) || cursor >= cur.length) {
                    cur = null;
                    cursor = 0;

                    if (!iter.hasNext()) {
                        return false;
                    }

                    cur = iter.next();
                }

                return true;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if ((cur == null || cursor >= cur.length) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur[cursor++];
            }

            // Do not override supportsFailureAtomicAdvance(): c.iterator() is caller-supplied and may throw
            // on a later chunk after earlier chunks have already been consumed.
            @Override
            public void advance(final long n) {
                long remaining = n;

                while (remaining > 0 && hasNext()) {
                    final int step = (int) Math.min(remaining, cur.length - cursor);
                    cursor += step;
                    remaining -= step;
                }
            }

            @Override
            public long count() {
                long result = cur == null ? 0 : cur.length - cursor;
                cur = null;
                cursor = 0;

                while (iter.hasNext()) {
                    result += N.len(iter.next());
                }

                return result;
            }

            @Override
            public IntList toList() {
                IntList result = null;

                while (true) {
                    final int len = N.len(cur);

                    if (cursor < len) {
                        if (result == null && cursor > 0 && len - cursor >= 16 && len - cursor <= Integer.MAX_VALUE - 8) {
                            result = IntList.of(N.copyOfRange(cur, cursor, len));
                        } else {
                            if (result == null) {
                                result = new IntList();
                            }

                            if (len - cursor < 16 || len - cursor > Integer.MAX_VALUE - 8 - result.size()) {
                                for (int i = cursor; i < len; i++) {
                                    result.add(cur[i]);
                                }
                            } else {
                                result.addAll(cur);
                            }
                        }

                        cursor = len;
                    }

                    if (!iter.hasNext()) {
                        cur = null;
                        cursor = 0;
                        break;
                    }

                    cur = null;
                    cursor = 0;
                    cur = iter.next();
                }

                return result == null ? new IntList() : result;
            }
        });
    }

    /**
     * Concatenates a collection of IntStreams into a single IntStream.
     * The collection's membership and encounter order are snapshotted when this method is called.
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

        final List<? extends IntStream> sources = new ArrayList<>(streams);

        // deep review 2026-11-30 G21: a named local class instead of an anonymous one, so that count()/toList() below can
        // recognize the iterator of a nested concat (a.append(b).append(c) is concat(concat(a, b), c)).
        final class ConcatIterator extends IntIteratorEx {
            private final ListIterator<? extends IntStream> iterators = sources.listIterator();
            private IntStream cur;
            private IntIterator iter;
            private boolean hasNextVal = false;
            // Set by closeResource(), first among the close handlers: once the combined stream is closed - also from a callback
            // of one of its inputs - this iterator reports no further elements instead of opening the next, already closed,
            // input (previously IllegalStateException "already terminated"; review 2026-11-26 #15). A plain field, as in the
            // other closed flags: a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                // Cache availability so nested concat/append chains probe each child once (O(d), not O(2^d)).
                while (!hasNextVal && (iter == null || !iter.hasNext())) {
                    if (closed) {
                        return false; // closed by a callback of the input just polled
                    }

                    if (cur != null) {
                        // deep review 2026-11-30 (round 12, D4a): the last input is closed when it is exhausted too, as the
                        // earlier ones are (and as Seq.concat does), not only when this stream is closed; the loop then
                        // finds no further input and returns false.

                        // Clear cur/iter and snapshot slot before close(): a close handler that re-enters this
                        // iterator may advance iterators onto a later stream, which the loop must re-check.
                        final int index = iterators.previousIndex();
                        final IntStream toClose = cur;
                        cur = null;
                        iter = null;
                        // Drop the closed input from the private snapshot (the close handler skips a closed stream anyway):
                        // otherwise it keeps whatever the exhausted input still references, such as the array of a
                        // sorted() input, reachable until this stream itself is unreachable.
                        sources.set(index, null);
                        toClose.close();
                        continue;
                    }

                    if (!iterators.hasNext()) {
                        return false;
                    }

                    cur = iterators.next();
                    iter = cur == null ? null : cur.iteratorEx();
                }

                if (closed) {
                    return false; // closed by the callback that produced this element
                }

                hasNextVal = true;
                return true;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (closed || (!hasNextVal && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;
                return iter.nextInt();
            }

            // deep review 2026-11-30 G21: count() and toList() (which the inherited toArray() uses) take the rest of an
            // array-backed input in one step - an O(1) count or one array copy - instead of one hasNext()/nextInt() pair per
            // element (measured about 10x faster for of(a).append(b).toArray() with two arrays of 1M elements). Only two
            // kinds of input are taken that way, because for them the result is exactly the element-wise one: an
            // array-backed stream, whose iterator runs no callback (so nothing can close this stream in the middle of the
            // step), and a nested concat without further stages, whose own count()/toList() follow this same rule and
            // which is closed, and so stopped, together with this stream. Every other input is still read element by
            // element, with the same hasNext()/nextInt() calls as the inherited implementations.
            private boolean isBulkInput() {
                return cur instanceof ArrayIntStream || iter instanceof ConcatIterator;
            }

            @Override
            public long count() {
                long result = 0;

                while (hasNext()) {
                    if (isBulkInput()) {
                        hasNextVal = false;
                        result += iter.count();
                    } else {
                        nextInt();
                        result++;
                    }
                }

                return result;
            }

            @Override
            public IntList toList() {
                IntList result = null;

                while (hasNext()) {
                    if (isBulkInput()) {
                        hasNextVal = false;
                        final int[] part = iter.toArray();

                        if (result == null) {
                            result = IntList.of(part);
                        } else {
                            result.addAll(part);
                        }
                    } else {
                        if (result == null) {
                            result = new IntList();
                        }

                        result.add(nextInt());
                    }
                }

                return result == null ? new IntList() : result;
            }

            @Override
            public void closeResource() {
                closed = true;
            }
        }

        final ConcatIterator concatIter = new ConcatIterator();

        return new IteratorIntStream(concatIter).onClose(concatIter::closeResource).onClose(newCloseHandler(sources));
    }

    /**
     * Concatenates a collection of IntIterators into a single IntStream.
     *
     * <p>The collection's membership and encounter order are snapshotted when this method is called, so later
     * changes to the collection are not seen by the returned stream. Snapshotting does not traverse the supplied
     * iterators or modify the supplied collection.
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

        // Snapshot the collection now: it used to be iterated lazily, so a later change by the caller either
        // leaked into the stream or raised ConcurrentModificationException during traversal.
        final List<IntIterator> sources = new ArrayList<>(intIterators);

        if (sources.isEmpty()) {
            return empty();
        }

        return new IteratorIntStream(new IntIteratorEx() {
            private final ListIterator<IntIterator> iter = sources.listIterator();
            private IntIterator cur;
            private boolean hasNext;

            @Override
            public boolean hasNext() {
                if (hasNext) {
                    return true;
                }

                while (cur == null || !cur.hasNext()) {
                    if (!iter.hasNext()) {
                        cur = null;
                        return false;
                    }

                    cur = iter.next();
                    iter.set(null);
                }

                hasNext = true;
                return true;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return cur.nextInt();
            }
        });
    }

    /**
     * Zips two int arrays into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from two int arrays using a zip function.
     *
     * <p>The operation stops when either array runs out of values. No default values are used
     * for the shorter array.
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
     * @param zipFunction the function to combine pairs of values from the arrays.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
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
     * Zips three int arrays into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from three int arrays using a zip function.
     *
     * <p>The operation stops when any array runs out of values. No default values are used
     * for the shorter arrays.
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
     * @param zipFunction the function to combine triples of values from the arrays.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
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
     * Zips two int iterators into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from two int iterators using a zip function.
     *
     * <p>The operation stops when either iterator runs out of values. No default values are used
     * for the shorter iterator. Null iterators are treated as empty iterators.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator a = IntIterator.of(1, 2, 3);
     * IntIterator b = IntIterator.of(4, 5);
     * IntStream.zip(a, b, (x, y) -> x * y)
     *       .toIntList();   // returns [4, 10]
     * }</pre>
     *
     * @param a the first int iterator. Can be {@code null} (treated as empty)
     * @param b the second int iterator. Can be {@code null} (treated as empty)
     * @param zipFunction the function to combine pairs of values from the iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see #zip(IntIterator, IntIterator, int, int, IntBinaryOperator)
     */
    public static IntStream zip(final IntIterator a, final IntIterator b, final IntBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorIntStream(new IntIteratorEx() {
            private final IntIterator iterA = a == null ? IntIterator.empty() : a;
            private final IntIterator iterB = b == null ? IntIterator.empty() : b;
            // Cache the hasNext() result and guard nextInt() with it: without the guard, nextInt() on an exhausted
            // zip consumed an element of the longer iterator before the shorter one threw NoSuchElementException.
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                if (!hasNext) {
                    hasNext = iterA.hasNext() && iterB.hasNext();
                }

                return hasNext;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return zipFunction.applyAsInt(iterA.nextInt(), iterB.nextInt());
            }
        });
    }

    /**
     * Zips three int iterators into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from three int iterators using a zip function.
     *
     * <p>The operation stops when any iterator runs out of values. No default values are used
     * for the shorter iterators. Null iterators are treated as empty iterators.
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
     * @param a the first int iterator. Can be {@code null} (treated as empty)
     * @param b the second int iterator. Can be {@code null} (treated as empty)
     * @param c the third int iterator. Can be {@code null} (treated as empty)
     * @param zipFunction the function to combine triples of values from the iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see #zip(IntIterator, IntIterator, IntIterator, int, int, int, IntTernaryOperator)
     */
    public static IntStream zip(final IntIterator a, final IntIterator b, final IntIterator c, final IntTernaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorIntStream(new IntIteratorEx() {
            private final IntIterator iterA = a == null ? IntIterator.empty() : a;
            private final IntIterator iterB = b == null ? IntIterator.empty() : b;
            private final IntIterator iterC = c == null ? IntIterator.empty() : c;
            // Cache the hasNext() result and guard nextInt() with it: without the guard, nextInt() on an exhausted
            // zip consumed an element of the longer iterator before the shorter one threw NoSuchElementException.
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                if (!hasNext) {
                    hasNext = iterA.hasNext() && iterB.hasNext() && iterC.hasNext();
                }

                return hasNext;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return zipFunction.applyAsInt(iterA.nextInt(), iterB.nextInt(), iterC.nextInt());
            }
        });
    }

    /**
     * Zips two int streams into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from two int streams using a zip function.
     *
     * <p>The operation stops when either stream runs out of values. No default values are used
     * for the shorter stream. The resulting stream will automatically close both input streams when it is closed.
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
     * @param zipFunction the function to combine pairs of values from the streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see #zip(IntStream, IntStream, int, int, IntBinaryOperator)
     */
    public static IntStream zip(final IntStream a, final IntStream b, final IntBinaryOperator zipFunction)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b), (ia, ib) -> zip(ia, ib, zipFunction).onClose(newCloseHandler(a, b)));
    }

    /**
     * Zips three int streams into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from three int streams using a zip function.
     *
     * <p>The operation stops when any stream runs out of values. No default values are used
     * for the shorter streams. The resulting stream will automatically close all input streams when it is closed.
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
     * @param zipFunction the function to combine triples of values from the streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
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
     * Zips multiple int streams into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from a collection of int streams using a zip function.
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
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if any stream in {@code streams} is already closed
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
     * Zips two int arrays into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from two int arrays using a zip function.
     *
     * <p>The operation continues until both arrays are exhausted. When one array runs out of values,
     * the specified default value (valueForNoneA or valueForNoneB) is used for that array.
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
     * @param valueForNoneA the default value to use when the first array runs out of values
     * @param valueForNoneB the default value to use when the second array runs out of values
     * @param zipFunction the function to combine pairs of values from the arrays.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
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
     * Zips three int arrays into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from three int arrays using a zip function.
     *
     * <p>The operation continues until all arrays are exhausted. When one array runs out of values,
     * the specified default value (valueForNoneA, valueForNoneB, or valueForNoneC) is used for that array.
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
     * @param valueForNoneA the default value to use when the first array runs out of values
     * @param valueForNoneB the default value to use when the second array runs out of values
     * @param valueForNoneC the default value to use when the third array runs out of values
     * @param zipFunction the function to combine triples of values from the arrays.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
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
     * Zips two int iterators into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from two int iterators using a zip function.
     *
     * <p>The operation continues until both iterators are exhausted. When one iterator runs out of values,
     * the specified default value (valueForNoneA or valueForNoneB) is used for that iterator.
     * Null iterators are treated as empty iterators.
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
     * so no element is lost and the later pairs are not shifted.</p>
     *
     * @param a the first int iterator, may be {@code null} (treated as empty)
     * @param b the second int iterator, may be {@code null} (treated as empty)
     * @param valueForNoneA the default value to use when the first iterator runs out of values
     * @param valueForNoneB the default value to use when the second iterator runs out of values
     * @param zipFunction the function to combine pairs of values from the iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see #zip(IntIterator, IntIterator, IntBinaryOperator)
     */
    public static IntStream zip(final IntIterator a, final IntIterator b, final int valueForNoneA, final int valueForNoneB, final IntBinaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorIntStream(new IntIteratorEx() {
            private IntIterator iterA = a == null ? IntIterator.empty() : a; // not final: see pushBackA
            private final IntIterator iterB = b == null ? IntIterator.empty() : b;

            @Override
            public boolean hasNext() {
                return iterA.hasNext() || iterB.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                // deep review 2026-11-30 (round 8, Z-1): the inputs are asked and read in the r169 order (iterA, then
                // iterB). If iterB fails after iterA was read, that element is pushed back in front of iterA
                // (pushBackA) and the exception is passed on: the next call reads it again, asks iterB again and so
                // completes the interrupted pair, so no element is lost and the later pairs are not shifted (the result
                // after a retry is that of Seq.zip). The normal path is the r169 code: a try/catch costs nothing until
                // something throws, whereas a per-tuple test of an "interrupted" field measured up to +20% per tuple in
                // the N-ary zip. An element whose next() failed counts as not read, and the number of hasNext() calls
                // is unchanged.
                if (iterA.hasNext()) {
                    final int nextA = iterA.nextInt();
                    final int nextB;

                    try {
                        nextB = iterB.hasNext() ? iterB.nextInt() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        throw e;
                    }

                    return zipFunction.applyAsInt(nextA, nextB);
                } else if (iterB.hasNext()) {
                    return zipFunction.applyAsInt(valueForNoneA, iterB.nextInt());
                } else {
                    // All inputs exhausted: this branch used to delegate to the last iterator's nextInt(), so the
                    // outcome depended on that iterator instead of always being NoSuchElementException.
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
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
        });
    }

    /**
     * Zips three int iterators into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from three int iterators using a zip function.
     *
     * <p>The operation continues until all iterators are exhausted. When one iterator runs out of values,
     * the specified default value (valueForNoneA, valueForNoneB, or valueForNoneC) is used for that iterator.
     * Null iterators are treated as empty iterators.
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
     * on, so no element is lost and the later triples are not shifted.</p>
     *
     * @param a the first int iterator, may be {@code null} (treated as empty)
     * @param b the second int iterator, may be {@code null} (treated as empty)
     * @param c the third int iterator, may be {@code null} (treated as empty)
     * @param valueForNoneA the default value to use when the first iterator runs out of values
     * @param valueForNoneB the default value to use when the second iterator runs out of values
     * @param valueForNoneC the default value to use when the third iterator runs out of values
     * @param zipFunction the function to combine triples of values from the iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see #zip(IntIterator, IntIterator, IntIterator, IntTernaryOperator)
     */
    public static IntStream zip(final IntIterator a, final IntIterator b, final IntIterator c, final int valueForNoneA, final int valueForNoneB,
            final int valueForNoneC, final IntTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorIntStream(new IntIteratorEx() {
            private IntIterator iterA = a == null ? IntIterator.empty() : a; // not final: see pushBackA
            private IntIterator iterB = b == null ? IntIterator.empty() : b; // not final: see pushBackB
            private final IntIterator iterC = c == null ? IntIterator.empty() : c;

            @Override
            public boolean hasNext() {
                return iterA.hasNext() || iterB.hasNext() || iterC.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                // deep review 2026-11-30 (round 8, Z-1): the inputs are asked and read in the r169 order (iterA, iterB,
                // iterC). If a later input fails after earlier ones were read, their elements are pushed back in front
                // of their inputs (pushBackA, pushBackB) and the exception is passed on: the next call reads them
                // again, asks the failed input again and so completes the interrupted triple, so no element is lost and
                // the later triples are not shifted (the result after a retry is that of Seq.zip). The normal path is
                // the r169 code: a try/catch costs nothing until something throws, whereas a per-tuple test of an
                // "interrupted" field measured up to +20% per tuple in the N-ary zip. An element whose next() failed
                // counts as not read, and the number of hasNext() calls is unchanged.
                if (iterA.hasNext()) {
                    final int nextA = iterA.nextInt();
                    final int nextB;

                    try {
                        nextB = iterB.hasNext() ? iterB.nextInt() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        throw e;
                    }

                    final int nextC;

                    try {
                        nextC = iterC.hasNext() ? iterC.nextInt() : valueForNoneC;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        pushBackB(nextB);
                        throw e;
                    }

                    return zipFunction.applyAsInt(nextA, nextB, nextC);
                } else if (iterB.hasNext()) {
                    final int nextB = iterB.nextInt();
                    final int nextC;

                    try {
                        nextC = iterC.hasNext() ? iterC.nextInt() : valueForNoneC;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackB(nextB);
                        throw e;
                    }

                    return zipFunction.applyAsInt(valueForNoneA, nextB, nextC);
                } else if (iterC.hasNext()) {
                    return zipFunction.applyAsInt(valueForNoneA, valueForNoneB, iterC.nextInt());
                } else {
                    // All inputs exhausted: this branch used to delegate to the last iterator's nextInt(), so the
                    // outcome depended on that iterator instead of always being NoSuchElementException.
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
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
        });
    }

    /**
     * Zips two int streams into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from two int streams using a zip function.
     *
     * <p>The operation continues until both streams are exhausted. When one stream runs out of values,
     * the specified default value (valueForNoneA or valueForNoneB) is used for that stream.
     * The returned stream will handle closing of the input streams when it is closed.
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
     * so no element is lost and the later pairs are not shifted.</p>
     *
     * @param a the first int stream ({@code null} is treated as an empty stream)
     * @param b the second int stream ({@code null} is treated as an empty stream)
     * @param valueForNoneA the default value to use when the first stream runs out of values
     * @param valueForNoneB the default value to use when the second stream runs out of values
     * @param zipFunction the function to combine pairs of values from the streams.
     * @return a stream of combined values that will close the input streams when closed
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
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
     * Zips three int streams into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from three int streams using a zip function.
     *
     * <p>The operation continues until all streams are exhausted. When one stream runs out of values,
     * the specified default value (valueForNoneA, valueForNoneB, or valueForNoneC) is used for that stream.
     * The returned stream will handle closing of the input streams when it is closed.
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
     * on, so no element is lost and the later triples are not shifted.</p>
     *
     * @param a the first int stream ({@code null} is treated as an empty stream)
     * @param b the second int stream ({@code null} is treated as an empty stream)
     * @param c the third int stream ({@code null} is treated as an empty stream)
     * @param valueForNoneA the default value to use when the first stream runs out of values
     * @param valueForNoneB the default value to use when the second stream runs out of values
     * @param valueForNoneC the default value to use when the third stream runs out of values
     * @param zipFunction the function to combine triples of values from the streams.
     * @return a stream of combined values that will close the input streams when closed
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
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
     * Zips multiple int streams into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from a collection of int streams using a zip function.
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
     * @throws IllegalStateException if any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see #zip(Collection, IntNFunction)
     */
    public static IntStream zip(final Collection<? extends IntStream> streams, final int[] valuesForNone, final IntNFunction<Integer> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        //noinspection resource
        return Stream.zip(streams, valuesForNone, zipFunction).mapToInt(UNBOX_ZIP_RESULT);
    }

    /**
     * Merges two int arrays into a single IntStream by selecting elements based on the provided selector function.
     * The selector function determines which element to take next from the two arrays.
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
     * @param nextSelector a function that determines which element to select next. It receives the next elements from both sources
     *                     and returns {@code MergeResult.TAKE_FIRST} to select the first or {@code MergeResult.TAKE_SECOND} to select
     *                     the second
     * @return a new IntStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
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
     * Merges three int arrays into a single IntStream by selecting elements based on the provided selector function.
     * The selector function determines which element to take next from pairs of elements.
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
     * @param nextSelector a function that determines which element to select next from pairs of elements
     * @return a new IntStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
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
     * Merges two IntIterators into a single IntStream by selecting elements based on the provided selector function.
     * The selector function determines which element to take next from the two iterators.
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
     * @param nextSelector a function that determines which element to select next. It receives the next elements from both sources
     *                     and returns {@code MergeResult.TAKE_FIRST} to select the first or {@code MergeResult.TAKE_SECOND} to select
     *                     the second
     * @return a new IntStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see #merge(IntIterator, IntIterator, IntIterator, IntBiFunction)
     * @see Stream#merge(Iterator, Iterator, BiFunction)
     */
    public static IntStream merge(final IntIterator a, final IntIterator b, final IntBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        // Local class avoids capturing a/b in synthetic final fields so exhausted subtrees can be collected and pruned in O(1).
        final class MergeIterator extends IntIteratorEx {
            private IntIterator iterA;
            private IntIterator iterB;
            private int nextA = 0;
            private int nextB = 0;
            private boolean hasNextA = false;
            private boolean hasNextB = false;

            MergeIterator(final IntIterator iterA, final IntIterator iterB) {
                this.iterA = iterA;
                this.iterB = iterB;
            }

            @Override
            public boolean hasNext() {
                // A buffered head already proves availability; latch exhausted inputs to prune subtrees in k-way merge.
                if (hasNextA || hasNextB) {
                    return true;
                }

                if (iterA != null) {
                    if (iterA.hasNext()) {
                        return true;
                    }

                    iterA = null;
                }

                if (iterB != null) {
                    if (iterB.hasNext()) {
                        return true;
                    }

                    iterB = null;
                }

                return false;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                // Peek both heads before calling the selector so a throwing selector retries the same values.
                if (!hasNextA && iterA != null) {
                    if (iterA.hasNext()) {
                        nextA = iterA.nextInt();
                        hasNextA = true;
                    } else {
                        iterA = null;
                    }
                }

                if (!hasNextB && iterB != null) {
                    if (iterB.hasNext()) {
                        nextB = iterB.nextInt();
                        hasNextB = true;
                    } else {
                        iterB = null;
                    }
                }

                if (hasNextA && hasNextB) {
                    if (N.requireNonNull(nextSelector.apply(nextA, nextB), "nextSelector returned null") == MergeResult.TAKE_FIRST) {
                        hasNextA = false;
                        return nextA;
                    } else {
                        hasNextB = false;
                        return nextB;
                    }
                } else if (hasNextA) {
                    hasNextA = false;
                    return nextA;
                } else if (hasNextB) {
                    hasNextB = false;
                    return nextB;
                } else {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
            }
        }

        return new IteratorIntStream(new MergeIterator(a, b));
    }

    /**
     * Merges three IntIterators into a single IntStream by selecting elements based on the provided selector function.
     * The selector function determines which element to take next from pairs of elements.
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
     * @param nextSelector a function that determines which element to select next from pairs of elements
     * @return a new IntStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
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
     * Merges two IntStreams into a single IntStream by selecting elements based on the provided selector function.
     * The selector function determines which element to take next from the two streams.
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
     * @param nextSelector a function that determines which element to select next. It receives the next elements from both sources
     *                     and returns {@code MergeResult.TAKE_FIRST} to select the first or {@code MergeResult.TAKE_SECOND} to select
     *                     the second
     * @return a new IntStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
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
     * Merges three IntStreams into a single IntStream by selecting elements based on the provided selector function.
     * The selector function determines which element to take next from pairs of elements.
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
     * @param nextSelector a function that determines which element to select next from pairs of elements
     * @return a new IntStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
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
     * Merges multiple IntStreams into a single IntStream by selecting elements based on the provided selector function.
     * The selector function determines which element to take next from pairs of elements.
     *
     * <p>The streams are merged lazily as a balanced tree of pairwise merges of <i>adjacent</i> streams, so each
     * element passes through about {@code log2(k)} selector calls for {@code k} streams (when more than one stream is
     * supplied, the tree is built and every stream is opened when this method is called; a single stream is returned as-is).
     * All streams should provide elements in pre-sorted order
     * according to the same ordering that the nextSelector function expects; for a {@code nextSelector} that returns
     * {@code TAKE_FIRST} on ties, elements it treats as equal keep their source order, and the result is the same as
     * merging the streams one after another from left to right.
     * The returned stream will automatically close all input streams when it is closed. If an input stream is found
     * to be already closed, the streams that precede it in the collection are closed, the ones after it are left
     * untouched, and the exception is rethrown.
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
     * @param nextSelector a function that determines which element to select next from pairs of elements
     * @return a new IntStream containing the merged elements, or an empty stream if the collection is empty
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws IllegalStateException if {@code streams} contains more than one stream and any of them is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see #merge(IntStream, IntStream, IntBiFunction)
     * @see Stream#merge(Collection, BiFunction)
     */
    public static IntStream merge(final Collection<? extends IntStream> streams, final IntBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        if (N.isEmpty(streams)) {
            return empty();
        }

        // The pairs are taken straight from the collection's iterator - no up-front copy: the collection must not
        // change during this call.
        Iterator<? extends IntStream> iter = streams.iterator();
        int size = streams.size();

        if (size == 1) {
            final IntStream stream = iter.next();
            return stream == null ? empty() : stream;
        } else if (size == 2) {
            final IntStream a = iter.next();
            final IntStream b;

            try {
                b = iter.next();
            } catch (final RuntimeException | Error e) {
                closeOpenedSource(a, e);
                throw e;
            }

            return merge(a, b, nextSelector);
        }

        // Merge adjacent pairs level by level - a balanced tree, as Stream.merge(Collection) does (C-104) - instead of
        // folding left. The left fold merge(merge(merge(s1, s2), s3), ...) is k - 1 merges deep: an element of an early
        // source passed through up to k - 1 selector calls (O(n * k) in total), and every hasNext()/next()/close()
        // recursed through all levels (StackOverflowError, with sources left open, at about 2,000 sources). The tree is
        // ceil(log2(k)) deep. Merging adjacent runs keeps elements that a TAKE_FIRST-on-ties selector treats as equal in
        // source order, so for such a selector the result is exactly the left fold's.
        final List<IntStream> created = new ArrayList<>(size - 1);

        try {
            while (size > 1) {
                final List<IntStream> nextLevel = new ArrayList<>((size + 1) / 2);

                for (int i = 0; i + 1 < size; i += 2) {
                    final IntStream a = iter.next();
                    final IntStream b;

                    try {
                        b = iter.next();
                    } catch (final RuntimeException | Error e) {
                        closeOpenedSource(a, e);
                        throw e;
                    }

                    final IntStream merged = merge(a, b, nextSelector);
                    created.add(merged);
                    nextLevel.add(merged);
                }

                if (size % 2 == 1) {
                    nextLevel.add(iter.next());
                }

                iter = nextLevel.iterator();
                size = nextLevel.size();
            }
        } catch (final RuntimeException | Error e) {
            // As in each pairwise merge, close only what has been opened: every merge created so far (which closes
            // the sources it consumed; closing twice is a no-op). Sources not reached yet are left untouched.
            for (int i = created.size() - 1; i >= 0; i--) {
                closeOpenedSource(created.get(i), e);
            }

            throw e;
        }

        return iter.next();
    }

    /**
     * Abstract extension of {@code IntStream}, reserved for internal use by the stream framework.
     *
     * <p>Its only constructor is private, so it cannot be subclassed outside {@code IntStream}; it currently has no
     * subclasses (the internal implementations extend {@code IntStream} through {@code AbstractIntStream}).
     */
    public abstract static class IntStreamEx extends IntStream {
        private IntStreamEx(final boolean sorted, final Collection<LocalRunnable> closeHandlers) { //NOSONAR
            super(sorted, closeHandlers);
            // Factory class.
        }
    }
}
