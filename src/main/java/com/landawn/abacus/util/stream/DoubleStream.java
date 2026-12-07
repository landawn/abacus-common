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

import java.nio.DoubleBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.DoubleSummaryStatistics;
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
import java.util.function.DoubleBinaryOperator;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.DoublePredicate;
import java.util.function.DoubleSupplier;
import java.util.function.DoubleToIntFunction;
import java.util.function.DoubleToLongFunction;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Function;
import java.util.function.ObjDoubleConsumer;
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
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.Fn.FD;
import com.landawn.abacus.util.IndexedDouble;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Percentage;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.DoubleBiFunction;
import com.landawn.abacus.util.function.DoubleBiPredicate;
import com.landawn.abacus.util.function.DoubleMapMultiConsumer;
import com.landawn.abacus.util.function.DoubleNFunction;
import com.landawn.abacus.util.function.DoubleTernaryOperator;
import com.landawn.abacus.util.function.DoubleToFloatFunction;
import com.landawn.abacus.util.function.DoubleTriPredicate;
import com.landawn.abacus.util.function.ToDoubleFunction;
import com.landawn.abacus.util.function.TriFunction;

/**
 * A specialized stream implementation for processing sequences of primitive {@code double} values with functional-style operations.
 * This abstract class extends {@link StreamBase} and provides comprehensive double-specific operations including
 * filtering, mapping, reduction, and collection operations optimized for double data types.
 *
 * <p>DoubleStream represents a sequence of double elements supporting sequential and parallel aggregate operations.
 * It provides a more efficient alternative to generic {@link Stream} when working specifically with double values,
 * avoiding boxing/unboxing overhead and offering double-specific utility methods for numerical computations.
 *
 * <p><b>Floating-point special values:</b> Elements may include {@link Double#NaN},
 * {@link Double#POSITIVE_INFINITY}, {@link Double#NEGATIVE_INFINITY}, and negative zero ({@code -0.0}).
 * Aggregate operations such as {@link #sum()}, {@link #average()}, {@link #min()}, and {@link #max()} propagate
 * {@code NaN}: any {@code NaN} element makes the result {@code NaN}
 * ({@link #min()}/{@link #max()} use {@link Math#min(double, double)}/{@link Math#max(double, double)}, which also
 * treat {@code -0.0} as less than {@code 0.0}).
 *
 * <p>Ordering operations (such as {@link #sorted()}, {@link #kthLargest(int)}, and {@link #top(int)}) instead use
 * {@link Double#compare(double, double)}, which treats {@code NaN} as greater than any
 * other value (including positive infinity) and considers {@code -0.0} less than {@code +0.0}.
 * {@link #distinct()} and {@link #toSet()} compare with {@link Double#equals(Object)}: every {@code NaN}
 * (whatever its bit pattern) is one value, while {@code -0.0} and {@code 0.0} stay distinct.
 *
 * <p>Write any selector or comparator you pass to {@code merge(...)} in those same terms:
 * {@code Double.compare(x, y) <= 0}, not {@code x <= y}. The two disagree on {@code NaN} and on
 * signed zero, and a {@code <=} selector silently produces an unsorted result when merging sorted
 * inputs &mdash; for example merging {@code [2.0, 3.0]} with {@code [1.0, NaN]} yields
 * {@code [1.0, NaN, 2.0, 3.0]}, because every comparison against {@code NaN} is {@code false}.
 *
 * <p>{@link #sum()}, {@link #average()} and {@link #summaryStatistics()} all use compensated summation, as the
 * JDK does, so none of them is a plain left-to-right {@code reduce(0.0, Double::sum)}:
 * {@code DoubleStream.of(1e16, 1.0, 1.0).sum()} is {@code 1.0000000000000002E16}, while the plain reduction
 * gives {@code 1.0E16}. {@link #sum()} and {@link #average()} use Neumaier's variant (Kahan-Babuska), which also
 * keeps a small term added before a larger one: {@code DoubleStream.of(1.0, 1e100, 1.0, -1e100).sum()} is
 * {@code 2.0}, where classic Kahan summation, and so the JDK and {@code summaryStatistics().getSum()}, give
 * {@code 0.0}.
 *
 * <p>&#9888;&#65039; {@link #sum()} and {@link #average()} are overflow-safe, so they deliberately do <b>not</b>
 * follow IEEE 754 left-to-right evaluation on finite overflow. For
 * {@code DoubleStream.of(Double.MAX_VALUE, Double.MAX_VALUE)}, {@code sum()} is {@code +Infinity} (the true total is
 * out of range) but {@code average()} is {@code Double.MAX_VALUE}; the JDK returns {@code Infinity} for both. Later
 * cancellation is not lost: {@code DoubleStream.of(MAX, MAX, -MAX, -MAX).sum()} is {@code 0.0}, as is
 * {@code average()}. If an element is infinite or {@code NaN}, the non-finite elements alone decide the result, so
 * {@code (MAX, MAX, -Infinity)} gives {@code -Infinity} in any order. {@code summaryStatistics()} returns a JDK
 * {@link DoubleSummaryStatistics}, whose {@code getSum()} and {@code getAverage()} have none of this, so they can
 * differ from {@code sum()} and {@code average()} for the same stream.
 *
 * <p><b>Set operations:</b> {@link #intersection(Collection)} and {@link #difference(Collection)} match
 * elements by boxed {@code equals} (so {@code NaN} matches {@code NaN} and {@code -0.0} does not match
 * {@code 0.0}), and the collection must hold {@code Double} values.
 * {@code DoubleStream.of(1.0, 2.0, 3.0).intersection(Arrays.asList(1, 2))} is empty (and {@code difference}
 * keeps every element), because {@code Arrays.asList(1, 2)} is a {@code List<Integer>} and an {@code Integer}
 * never equals a {@code Double}; pass {@code Arrays.asList(1.0, 2.0)} instead.
 *
 * <p><b>Key Features:</b>
 * <ul>
 *   <li><b>Type Safety:</b> Strongly typed for double operations, preventing ClassCastException</li>
 *   <li><b>Performance:</b> Optimized for double primitives, avoiding boxing overhead</li>
 *   <li><b>Numerical Operations:</b> Specialized methods for mathematical computations and statistical analysis</li>
 *   <li><b>Parallel Support:</b> Efficient parallel processing capabilities for large numerical datasets</li>
 *   <li><b>Resource Management:</b> Automatic resource cleanup and proper stream lifecycle management</li>
 * </ul>
 *
 * <p><b>⚠️ IMPORTANT - one thread, one pipeline:</b></p>
 * <ol>
 *   <li><b>A stream must not be used by more than one thread.</b> {@code DoubleStream} is not thread-safe: create it,
 *       call its operations and consume it on a single thread. A parallel {@code DoubleStream} ({@code parallel(..)})
 *       runs its stages on worker threads. That concurrency is internal to the stream; it does not make the stream
 *       itself safe to be called from several threads. The one exception is {@code close()}, which may be called from
 *       another thread to stop a traversal under way.</li>
 *   <li><b>A stream is a one-off data pipeline.</b> It must not be reused, and it must not be used to create more than
 *       one downstream branch: call at most one intermediate or terminal operation on a stream, and continue with the
 *       stream that operation returns. (Calling {@code close()} on it afterwards, as try-with-resources does, is always
 *       allowed.) Two streams derived from the same stream share its one source, so what either of them sees is
 *       undefined; create a new stream for each pipeline.</li>
 * </ol>
 *
 * <p><b>⚠️ IMPORTANT - Stream Lifecycle:</b>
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
 *   <li><b>Data Processing:</b> Processing large datasets of floating-point numbers</li>
 *   <li><b>Scientific Computing:</b> Mathematical simulations, data analysis</li>
 *   <li><b>Financial Calculations:</b> Processing monetary values, financial computations</li>
 *   <li><b>Performance Analysis:</b> Processing measurement data, metrics analysis</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Basic double stream operations
 * DoubleStream.of(1.5, 2.7, 3.1, 4.9, 5.2)
 *     .filter(d -> d > 3.0)  // keeps values > 3.0
 *     .map(d -> d * 2)       // doubles each value
 *     .sum();                // returns 26.400000000000002 (binary floating-point, not exactly 26.4)
 *
 * // Statistical operations
 * DoubleSummaryStatistics stats = DoubleStream.of(temperatureReadings)
 *     .filter(temp -> temp > 0)  // filters valid temperatures
 *     .summaryStatistics();      // gets min, max, avg, count
 *
 * // Mathematical operations with parallel processing
 * double result = DoubleStream.iterate(1.0, d -> d * 1.1)
 *     .limit(1000)           // keeps 1000 values
 *     .parallel()            // uses parallel processing
 *     .filter(d -> d < 100)  // filters values < 100
 *     .map(Math::sqrt)       // maps via square root
 *     .average()             // returns average
 *     .orElse(0.0);          // returns default if empty
 *
 * // Integration with other stream types
 * IntStream counts = DoubleStream.of(prices)
 *     .mapToInt(price -> (int) Math.ceil(price))  // maps to ceiling integers
 *     .distinct();                                // removes duplicates
 *
 * // Processing a sequence of double values
 * DoubleStream.of(1.5, 2.5, 3.5)
 *     .takeWhile(d -> d >= 0)         // processes until negative number
 *     .mapToObj(String::valueOf)      // maps to strings
 *     .forEach(System.out::println);  // prints each value
 * }</pre>
 *
 * <p><b>Double-Specific Operations:</b>
 * <ul>
 *   <li>{@code filter(DoublePredicate)} - Filter doubles based on conditions</li>
 *   <li>{@code map(DoubleUnaryOperator)} - Transform double values</li>
 *   <li>{@code reduce(DoubleBinaryOperator)} - Reduce to single double value</li>
 *   <li>{@code sum()}, {@code average()}, {@code min()}, {@code max()} - Mathematical aggregations</li>
 *   <li>{@code mapToInt()}, {@code mapToLong()}, {@code mapToFloat()} - Convert to other primitive streams</li>
 *   <li>{@code boxed()} - Convert to Stream&lt;Double&gt;</li>
 * </ul>
 *
 * <p><b>Performance Considerations:</b>
 * <ul>
 *   <li>Use DoubleStream instead of {@code Stream<Double>} to avoid boxing overhead</li>
 *   <li>The benefit of parallel processing depends on input size, operation cost, and available processors; benchmark representative workloads</li>
 *   <li>Sequential processing is more efficient for small datasets and simple operations</li>
 *   <li>Most intermediate operations defer processing until traversal; consult each operation for eager evaluation or buffering</li>
 * </ul>
 *
 * <p><b>abacus {@code DoubleStream} vs. {@link java.util.stream.DoubleStream JDK DoubleStream} &mdash; how they differ:</b>
 * This {@code DoubleStream} mirrors the JDK's {@link java.util.stream.DoubleStream} (the same lazy, single-use,
 * primitive-{@code double} pipeline) but adds a much larger operation set and a few behavioral differences,
 * paralleling the relationship between the abacus and JDK object {@link Stream}s:
 *
 * <table border="1">
 *   <caption>abacus {@code DoubleStream} compared with {@code java.util.stream.DoubleStream}</caption>
 *   <tr><th>Aspect</th><th>abacus {@code DoubleStream}</th><th>JDK {@code java.util.stream.DoubleStream}</th></tr>
 *   <tr>
 *     <td>Operation set</td>
 *     <td>Much larger &mdash; e.g. {@code takeWhile}/{@code dropWhile} (independent of the JDK version),
 *         {@code collapse}, {@code scan}, {@code step}, {@code zipWith}/{@code mergeWith}, plus convenient
 *         terminals and {@link DoubleList} conversions.</td>
 *     <td>The standard, smaller set defined by {@code java.util.stream}.</td>
 *   </tr>
 *   <tr>
 *     <td>Companion primitive streams</td>
 *     <td>One of a full family: {@link ByteStream}, {@link CharStream}, {@link ShortStream}, {@link IntStream},
 *         {@link LongStream}, {@link FloatStream}, {@code DoubleStream}.</td>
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
 *   <caption>How selected {@code DoubleStream} operations differ from JDK</caption>
 *   <thead>
 *     <tr><th>Operation</th><th>Behavior difference</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr>
 *       <td>{@code min}/{@code max}/{@code reduce}/{@code findFirst}/{@code findAny}/{@code average}</td>
 *       <td><b><i>abacus</i></b>: returns {@code u.OptionalDouble} &middot; &#9888;&#65039; <b><i>JDK</i></b>: returns {@code java.util.OptionalDouble}</td>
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
 *           {@code DoubleStream.of(array).parallel(4).map(x -> x).toArray()} may return the elements in a different order),
 *           and parallel {@code collect}/{@code reduce} need commutative functions; sort the result or stay sequential
 *           when order matters &middot; &#9888;&#65039; <b><i>JDK</i></b>: ordered parallel streams preserve encounter
 *           order for such operations.</td>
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
 *       <td><b><i>abacus</i></b>: returns an extended {@code DoubleIterator} (and is deprecated) that does not auto-close the stream &middot; &#9888;&#65039; <b><i>JDK</i></b>: returns a {@code java.util.PrimitiveIterator.OfDouble}</td>
 *     </tr>
 *   </tbody>
 * </table>
 *
 * <p><b>Prefer the abacus {@code DoubleStream} when:</b> you want the expanded operation set, the additional
 * primitive stream types, automatic closing of I/O-backed pipelines, or tight interop with the abacus
 * {@link Stream} / {@link DoubleList} ecosystem.
 *
 * <p><b>Prefer the JDK {@link java.util.stream.DoubleStream} when:</b> you want to avoid an extra dependency,
 * or the surrounding code is standardized on {@code java.util.stream} and must exchange JDK stream types
 * across its API boundaries.
 *
 * <p>The two convert directly: {@link #from(java.util.stream.DoubleStream)} wraps a JDK {@code DoubleStream}
 * and {@link #toJdkStream()} returns one, while {@link #boxed()} bridges to the object stream and
 * {@code mapToInt}/{@code mapToLong}/{@code mapToFloat} narrow to other primitive streams.
 *
 * @see StreamBase
 * @see IntStream
 * @see LongStream
 * @see FloatStream
 * @see Stream
 * @see DoubleIterator
 * @see DoubleList
 * @see DoubleSummaryStatistics
 * @see java.util.stream.DoubleStream
 * @see OptionalDouble
 *
 * @see <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/stream/package-summary.html">Java Stream API</a>
 * @see <a href="https://gee.cs.oswego.edu/dl/html/StreamParallelGuidance.html">When to use parallel streams</a>
 */
@LazyEvaluation
public abstract class DoubleStream
        extends StreamBase<Double, double[], DoublePredicate, DoubleConsumer, OptionalDouble, IndexedDouble, DoubleIterator, DoubleStream> {

    // Unboxes the result of an N-ary zip function; a null result is a bug in the function, not a 0 value,
    // so it is rejected (house rule: a function returning null -> NullPointerException).
    private static final ToDoubleFunction<Double> UNBOX_ZIP_RESULT = r -> N.requireNonNull(r, "zipFunction returned null");

    DoubleStream(final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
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
     * DoubleStream.of(1.0, 2.0, 3.0, 4.0, 5.0)
     *       .filter(x -> x > 3.0)
     *       .toArray();   // returns [4.0, 5.0]
     *
     * // Filter out NaN values
     * DoubleStream.of(1.0, Double.NaN, 3.0, Double.NaN, 5.0)
     *       .filter(d -> !Double.isNaN(d))
     *       .toArray();   // returns [1.0, 3.0, 5.0]
     *
     * // Filter finite values
     * DoubleStream.of(1.0, Double.POSITIVE_INFINITY, -0.0, Double.NEGATIVE_INFINITY, 5.0)
     *       .filter(d -> Double.isFinite(d))
     *       .toArray();   // returns [1.0, -0.0, 5.0]
     *
     * // Empty stream filter returns empty
     * DoubleStream.empty().filter(x -> true).toArray();   // returns []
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
    public abstract DoubleStream filter(final DoublePredicate predicate) throws IllegalStateException, IllegalArgumentException;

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
     * DoubleStream.of(1.0, 2.0, 3.0, 4.0, 5.0, 2.0, 1.0)
     *       .takeWhile(x -> x < 4.0)
     *       .toArray();   // returns [1.0, 2.0, 3.0]
     *
     * // Empty stream returns empty
     * DoubleStream.empty().takeWhile(x -> true).toArray();   // returns []
     *
     * // No elements match predicate from start
     * DoubleStream.of(5.0, 6.0, 7.0).takeWhile(x -> x < 3.0).toArray();   // returns []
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
    public abstract DoubleStream takeWhile(final DoublePredicate predicate) throws IllegalStateException, IllegalArgumentException;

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
     * DoubleStream.of(1.0, 2.0, 3.0, 4.0, 5.0, 2.0, 1.0)
     *       .dropWhile(x -> x < 4.0)
     *       .toArray();   // returns [4.0, 5.0, 2.0, 1.0]
     *
     * // Empty stream returns empty
     * DoubleStream.empty().dropWhile(x -> true).toArray();   // returns []
     *
     * // All elements match: all dropped
     * DoubleStream.of(1.0, 2.0, 3.0).dropWhile(x -> x < 10.0).toArray();   // returns []
     *
     * // No elements match predicate: all preserved
     * DoubleStream.of(5.0, 6.0, 7.0).dropWhile(x -> x < 3.0).toArray();   // returns [5.0, 6.0, 7.0]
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
    public abstract DoubleStream dropWhile(final DoublePredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a DoubleStream consisting of the results of applying the given function to the elements of this stream.
     * This is an intermediate operation that transforms each double element using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.0, 2.0, 3.0, 4.0)
     *       .map(x -> x * 2.0)
     *       .toArray();   // returns [2.0, 4.0, 6.0, 8.0]
     *
     * // Map with NaN (NaN operations propagate NaN)
     * DoubleStream.of(1.0, Double.NaN, 3.0)
     *       .map(d -> d * 2.0)
     *       .toArray();   // returns [2.0, NaN, 6.0]
     *
     * // Map with square root
     * DoubleStream.of(4.0, 9.0, 16.0)
     *       .map(Math::sqrt)
     *       .toArray();   // returns [2.0, 3.0, 4.0]
     *
     * // Empty stream returns empty
     * DoubleStream.empty().map(x -> x * 2).toArray();   // returns []
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from double to double
     * @return a new DoubleStream consisting of the results of applying the mapper function to the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#map(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream map(DoubleUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an {@code IntStream} consisting of the results of applying the given function to the elements of this stream.
     * This is an intermediate operation that converts each double element to an int using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.5, 2.7, 3.2, 4.9)
     *       .mapToInt(d -> (int) d)
     *       .toArray();   // returns [1, 2, 3, 4]
     *
     * // Converting prices to dollar amounts
     * DoubleStream.of(10.99, 20.49, 15.00)
     *       .mapToInt(price -> (int) Math.round(price))
     *       .sum();   // returns 46
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from double to int
     * @return a new IntStream consisting of the results of applying the mapper function to the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #mapToLong(DoubleToLongFunction)
     * @see #mapToFloat(DoubleToFloatFunction)
     * @see #mapToObj(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream mapToInt(DoubleToIntFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a {@code LongStream} consisting of the results of applying the given function to the elements of this stream.
     * This is an intermediate operation that converts each double element to a long using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.5, 2.7, 3.2, 4.9)
     *       .mapToLong(d -> (long) d)
     *       .toArray();   // returns [1L, 2L, 3L, 4L]
     *
     * // Converting timestamps with fractional seconds
     * DoubleStream.of(1609459200.5, 1609459260.8, 1609459320.2)
     *       .mapToLong(timestamp -> (long) (timestamp * 1000))
     *       .toArray();   // returns millisecond timestamps
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from double to long
     * @return a new LongStream consisting of the results of applying the mapper function to the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #mapToInt(DoubleToIntFunction)
     * @see #mapToFloat(DoubleToFloatFunction)
     * @see #mapToObj(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream mapToLong(DoubleToLongFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a {@code FloatStream} consisting of the results of applying the given function to the elements of this stream.
     * This is an intermediate operation that converts each double element to a float using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.5, 2.7, 3.2, 4.9)
     *       .mapToFloat(d -> (float) d)
     *       .toArray();   // returns [1.5f, 2.7f, 3.2f, 4.9f]
     *
     * // Downcast to float for memory efficiency
     * DoubleStream.of(10.123456789, 20.987654321, 30.555555555)
     *       .mapToFloat(d -> (float) d)
     *       .forEach(System.out::println);
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from double to float
     * @return a new FloatStream consisting of the results of applying the mapper function to the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #mapToInt(DoubleToIntFunction)
     * @see #mapToLong(DoubleToLongFunction)
     * @see #mapToObj(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream mapToFloat(DoubleToFloatFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an object-valued {@code Stream} consisting of the results of applying the given function to the elements of this stream.
     * This is an intermediate operation that converts each double element to an object using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.5, 2.7, 3.2)
     *       .mapToObj(String::valueOf)
     *       .collect(Collectors.toList());   // returns ["1.5", "2.7", "3.2"]
     *
     * // Convert to custom objects
     * DoubleStream.of(10.99, 20.49, 15.00)
     *       .mapToObj(price -> new Product("Item", price))
     *       .forEach(System.out::println);
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element from double to T
     * @return a new Stream consisting of the results of applying the mapper function to the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #mapToInt(DoubleToIntFunction)
     * @see #mapToLong(DoubleToLongFunction)
     * @see #mapToFloat(DoubleToFloatFunction)
     * @see #boxed()
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> mapToObj(DoubleFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of replacing each element of this stream with the contents of
     * a mapped stream produced by applying the provided mapping function to each element.
     * <p>Each non-null mapped stream is closed after its contents are consumed or when the resulting
     * stream is closed. A null mapped stream is treated as empty.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.0, 2.0, 3.0)
     *       .flatMap(d -> DoubleStream.of(d, d * 2))
     *       .toArray();   // returns [1.0, 2.0, 2.0, 4.0, 3.0, 6.0]
     *
     * // Generate range for each element
     * DoubleStream.of(2.0, 3.0)
     *       .flatMap(d -> IntStream.range(1, (int) d + 1).asDoubleStream())
     *       .toArray();   // returns [1.0, 2.0, 1.0, 2.0, 3.0]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to a DoubleStream
     * @return a new DoubleStream consisting of the flattened contents of all mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns this stream or the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapArray(DoubleFunction)
     * @see #flatMapToInt(DoubleFunction)
     * @see #flatMapToLong(DoubleFunction)
     * @see #flatMapToObj(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream flatMap(DoubleFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException;

    // public abstract DoubleStream flatmap(DoubleFunction<DoubleIterator> mapper);

    /**
     * Returns a stream consisting of the results of replacing each element of this stream with the contents
     * of a mapped {@link java.util.Collection Collection} produced by applying the provided mapping function to each element.
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for different {@code flatMap} variants:</p>
     * <ul>
     *   <li>{@link #flatMap(DoubleFunction) flatMap} (uppercase 'M') - transforms each element into a {@link DoubleStream}.</li>
     *   <li>{@link #flatmap(DoubleFunction) flatmap} (this method, lowercase 'm') - transforms each element into a {@link java.util.Collection Collection} of {@link Double}.</li>
     *   <li>{@link #flatMapArray(DoubleFunction) flatMapArray} - transforms each element into a {@code double[]}.</li>
     * </ul>
     *
     * <p>Each element is transformed into a collection, and all resulting collections are flattened
     * into a single {@code DoubleStream}. If the mapper returns {@code null} or an empty collection
     * for a given element, that element contributes no values to the resulting stream.
     *
     * <p><b>Null elements within a collection</b> returned by the mapper are <em>not</em> propagated as
     * exceptions. Each {@code null} {@link Double} entry is replaced with the primitive default value
     * {@code 0d} so that this operation never throws {@link NullPointerException} when unboxing.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.0, 2.0)
     *             .flatmap(d -> Arrays.asList(d, d * 10))
     *             .toArray();   // [1.0, 10.0, 2.0, 20.0]
     *
     * // null elements in a returned collection become 0d
     * DoubleStream.of(1.0)
     *             .flatmap(d -> Arrays.asList((Double) null, 7.5))
     *             .toArray();   // [0.0, 7.5]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from double to {@code Collection<Double>}
     * @return a new {@code DoubleStream} consisting of the flattened contents of the collections produced by the mapper
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(DoubleFunction)
     * @see #flatMapArray(DoubleFunction)
     * @see Stream#flatmap(java.util.function.Function)
     */
    // @ai-ignore flatmap/flatMap naming - intentional: flatMap maps to DoubleStream, flatmap maps to Collection<Double>, flatMapArray maps to double[]. Do not suggest renaming.
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream flatmap(DoubleFunction<? extends Collection<Double>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Returns a stream consisting of the results of replacing each element of this stream with the contents
     * of a mapped array produced by applying the provided mapping function to each element.
     * A {@code null} mapped array is treated as empty.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.0, 2.0, 3.0)
     *       .flatMapArray(d -> new double[]{d, d * 2})
     *       .toArray();   // returns [1.0, 2.0, 2.0, 4.0, 3.0, 6.0]
     *
     * // Generate multiples for each element
     * DoubleStream.of(2.0, 3.0)
     *       .flatMapArray(d -> new double[]{d, d * 10, d * 100})
     *       .toArray();   // returns [2.0, 20.0, 200.0, 3.0, 30.0, 300.0]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to a double array
     * @return a new DoubleStream consisting of the flattened contents of all mapped arrays
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(DoubleFunction)
     * @see #flatMapToInt(DoubleFunction)
     * @see #flatMapToLong(DoubleFunction)
     */
    // @ai-ignore flatMapArray/flatMap/flattMap naming - intentional: flatMap maps to DoubleStream, flatMapArray maps to double[], flattMap maps to JDK java.util.stream.DoubleStream. Do not suggest renaming.
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream flatMapArray(DoubleFunction<double[]> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Returns a stream consisting of the results of replacing each element of this stream with the contents
     * of a mapped JDK DoubleStream produced by applying the provided mapping function to each element.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     * This method is useful when integrating with standard Java Stream API.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.0, 2.0, 3.0)
     *       .flattMap(d -> java.util.stream.DoubleStream.of(d, d * 2))
     *       .toArray();   // returns [1.0, 2.0, 2.0, 4.0, 3.0, 6.0]
     *
     * // Integration with JDK streams
     * DoubleStream.of(5.0, 10.0)
     *       .flattMap(d -> java.util.stream.DoubleStream.iterate(d, i -> i - 1).limit(3))
     *       .toArray();   // returns [5.0, 4.0, 3.0, 10.0, 9.0, 8.0]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>Each non-null mapped JDK stream is closed after its contents are consumed or when the resulting
     * stream is closed. A null mapped stream is treated as empty.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to a JDK DoubleStream
     * @return a new DoubleStream consisting of the flattened contents of all mapped JDK streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(DoubleFunction)
     * @see #flatMapArray(DoubleFunction)
     */
    // @ai-ignore flatMapArray/flatMap/flattMap naming - intentional: flatMap maps to DoubleStream, flatMapArray maps to double[], flattMap maps to JDK java.util.stream.DoubleStream. Do not suggest renaming.
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream flattMap(DoubleFunction<? extends java.util.stream.DoubleStream> mapper)
            throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Alias for {@link #flattMap(DoubleFunction)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1, 2, 3)
     *       .flatMapJdkStream(d -> java.util.stream.DoubleStream.of(d, d * 2))
     *       .toDoubleList();   // returns [1.0, 2.0, 2.0, 4.0, 3.0, 6.0]
     *
     * DoubleStream.of(5, 10)
     *       .flatMapJdkStream(d -> java.util.stream.DoubleStream.iterate(d, x -> x - 1).limit(3))
     *       .toDoubleList();   // returns [5.0, 4.0, 3.0, 10.0, 9.0, 8.0]
     *
     * DoubleStream.empty()
     *       .flatMapJdkStream(d -> java.util.stream.DoubleStream.of(d))
     *       .toDoubleList();   // returns []
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@link DoubleStream} consisting of the flattened contents of the mapped JDK streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public DoubleStream flatMapJdkStream(final DoubleFunction<? extends java.util.stream.DoubleStream> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return flattMap(mapper);
    }

    /**
     * Returns an {@code IntStream} consisting of the results of replacing each element of this stream with the contents
     * of a mapped stream produced by applying the provided mapping function to each element.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(2.5, 3.7)
     *       .flatMapToInt(d -> IntStream.of((int) d, (int) (d * 2)))
     *       .toArray();   // returns [2, 5, 3, 7]
     *
     * // Generate integer range for each double
     * DoubleStream.of(2.0, 3.0)
     *       .flatMapToInt(d -> IntStream.range(0, (int) d))
     *       .toArray();   // returns [0, 1, 0, 1, 2]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>Each non-null mapped stream is closed after its contents are consumed or when the resulting
     * stream is closed. A null mapped stream is treated as empty.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to an IntStream
     * @return a new IntStream consisting of the flattened contents of all mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapToLong(DoubleFunction)
     * @see #flatMapToFloat(DoubleFunction)
     * @see #flatMapToObj(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream flatMapToInt(DoubleFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a {@code LongStream} consisting of the results of replacing each element of this stream with the contents
     * of a mapped stream produced by applying the provided mapping function to each element.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(2.5, 3.7)
     *       .flatMapToLong(d -> LongStream.of((long) d, (long) (d * 2)))
     *       .toArray();   // returns [2L, 5L, 3L, 7L]
     *
     * // Generate long range for each double
     * DoubleStream.of(2.0, 3.0)
     *       .flatMapToLong(d -> LongStream.range(0, (long) d))
     *       .toArray();   // returns [0L, 1L, 0L, 1L, 2L]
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
     * @return a new LongStream consisting of the flattened contents of all mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapToInt(DoubleFunction)
     * @see #flatMapToFloat(DoubleFunction)
     * @see #flatMapToObj(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream flatMapToLong(DoubleFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a {@code FloatStream} consisting of the results of replacing each element of this stream with the contents
     * of a mapped stream produced by applying the provided mapping function to each element.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(2.5, 3.7)
     *       .flatMapToFloat(d -> FloatStream.of((float) d, (float) (d * 2)))
     *       .toArray();   // returns [2.5f, 5.0f, 3.7f, 7.4f]
     *
     * // Generate float values for each double
     * DoubleStream.of(10.0, 20.0)
     *       .flatMapToFloat(d -> FloatStream.of((float) d, (float) d / 2))
     *       .toArray();   // returns [10.0f, 5.0f, 20.0f, 10.0f]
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
     * @return a new FloatStream consisting of the flattened contents of all mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapToInt(DoubleFunction)
     * @see #flatMapToLong(DoubleFunction)
     * @see #flatMapToObj(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream flatMapToFloat(DoubleFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an object-valued {@code Stream} consisting of the results of replacing each element of this stream
     * with the contents of a mapped stream produced by applying the provided mapping function to each element.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.5, 2.7)
     *       .flatMapToObj(d -> Stream.of(String.valueOf(d), String.valueOf(d * 2)))
     *       .collect(Collectors.toList());   // returns ["1.5", "3.0", "2.7", "5.4"]
     *
     * // Generate multiple objects for each double
     * DoubleStream.of(10.0, 20.0)
     *       .flatMapToObj(price -> Stream.of(
     *           new Product("Item", price),
     *           new Product("Item with tax", price * 1.1)))
     *       .forEach(System.out::println);
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>Each non-null mapped stream is closed after its contents are consumed or when the resulting
     * stream is closed. A null mapped stream is treated as empty.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element to a Stream
     * @return a new Stream consisting of the flattened contents of all mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapToInt(DoubleFunction)
     * @see #flatMapToLong(DoubleFunction)
     * @see #flatmapToObj(DoubleFunction)
     * @see #mapToObj(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapToObj(DoubleFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an object-valued {@code Stream} consisting of the results of replacing each element of this stream
     * with the contents of a mapped collection produced by applying the provided mapping function to each element.
     * A {@code null} mapped collection is treated as empty.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.5, 2.7)
     *       .flatmapToObj(d -> Arrays.asList(String.valueOf(d), String.valueOf(d * 2)))
     *       .collect(Collectors.toList());   // returns ["1.5", "3.0", "2.7", "5.4"]
     *
     * // Generate list of objects for each double
     * DoubleStream.of(10.0, 20.0)
     *       .flatmapToObj(price -> List.of(
     *           "Price: $" + price,
     *           "With Tax: $" + (price * 1.1)))
     *       .forEach(System.out::println);
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element to a Collection
     * @return a new Stream consisting of the flattened contents of all mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapToObj(DoubleFunction)
     * @see #flatMapArrayToObj(DoubleFunction)
     * @see #mapToObj(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatmapToObj(DoubleFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Returns an object-valued {@code Stream} consisting of the results of replacing each element of this stream
     * with the contents of a mapped array produced by applying the provided mapping function to each element.
     * A {@code null} mapped array is treated as empty.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.5, 2.7)
     *       .flatMapArrayToObj(d -> new String[]{String.valueOf(d), String.valueOf(d * 2)})
     *       .collect(Collectors.toList());   // returns ["1.5", "3.0", "2.7", "5.4"]
     *
     * // Generate array of objects for each double
     * DoubleStream.of(10.0, 20.0)
     *       .flatMapArrayToObj(price -> new String[]{
     *           "Price: $" + price,
     *           "With Tax: $" + (price * 1.1)})
     *       .forEach(System.out::println);
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element to a {@code T[]}
     * @return a new Stream consisting of the flattened contents of all mapped arrays
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapToObj(DoubleFunction)
     * @see #flatmapToObj(DoubleFunction)
     * @see #mapToObj(DoubleFunction)
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapArrayToObj(DoubleFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of applying the given multi-mapping function to the elements of this stream.
     * The mapper function accepts a DoubleConsumer which can be invoked multiple times to accept multiple values.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.0, 2.0, 3.0)
     *       .mapMulti((d, consumer) -> {
     *           consumer.accept(d);
     *           consumer.accept(d * 2);
     *       })
     *       .toArray();   // returns [1.0, 2.0, 2.0, 4.0, 3.0, 6.0]
     *
     * // Conditional multi-mapping
     * DoubleStream.of(1.5, 2.5, 3.5)
     *       .mapMulti((d, consumer) -> {
     *           consumer.accept(d);
     *           if (d > 2.0) {
     *               consumer.accept(d * 10);
     *           }
     *       })
     *       .toArray();   // returns [1.5, 2.5, 25.0, 3.5, 35.0]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p>The consumer handed to {@code mapper} is valid only during that call; keeping it and calling it later is not
     * supported. If {@code mapper} throws, none of the values it emitted during that call reach the result.</p>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; buffers the values emitted for one input element before exposing them downstream.
     *
     * @param mapper a non-interfering, stateless function that generates zero or more output values for each input value
     * @return a new DoubleStream consisting of the results of applying the mapper function
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(DoubleFunction)
     * @see #flatMapArray(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream mapMulti(DoubleMapMultiConsumer mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the non-empty results of applying the given function to the elements of this stream.
     * If the mapper function returns an empty {@code OptionalDouble} for an element, that element is not included in the result stream.
     *
     * <p>Note: copied from StreamEx: <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License 2.0 and may be modified.</p>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Filter and transform in one step - only include positive square roots
     * DoubleStream.of(-4.0, 16.0, -9.0, 25.0)
     *       .mapPartial(d -> d >= 0 ? OptionalDouble.of(Math.sqrt(d)) : OptionalDouble.empty())
     *       .toArray();   // returns [4.0, 5.0]
     *
     * // Safe division - skip division by zero
     * DoubleStream.of(10.0, 0.0, 20.0, 5.0)
     *       .mapPartial(d -> d != 0 ? OptionalDouble.of(100.0 / d) : OptionalDouble.empty())
     *       .toArray();   // returns [10.0, 5.0, 20.0]
     * }</pre>
     *
     * <p>The mapper must return an empty optional - never {@code null} - for an element that has no result;
     * a {@code null} return fails with a {@link NullPointerException} when the element is reached.</p>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to an OptionalDouble. It must return an
     *               empty optional, never {@code null}, for an element with no result
     * @return a new stream containing only the values from non-empty OptionalDoubles
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream mapPartial(DoubleFunction<OptionalDouble> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the non-empty results of applying the given function to the elements of this stream.
     * If the mapper function returns an empty {@code java.util.OptionalDouble} for an element, that element is not included in the result stream.
     *
     * <p>Note: copied from StreamEx: <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License 2.0 and may be modified.</p>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Filter and transform using JDK OptionalDouble
     * DoubleStream.of(-4.0, 16.0, -9.0, 25.0)
     *       .mapPartialJdk(d -> d >= 0 ? java.util.OptionalDouble.of(Math.sqrt(d)) : java.util.OptionalDouble.empty())
     *       .toArray();   // returns [4.0, 5.0]
     *
     * // Integration with JDK stream operations
     * DoubleStream.of(10.0, 0.0, 20.0, 5.0)
     *       .mapPartialJdk(d -> d != 0 ? java.util.OptionalDouble.of(100.0 / d) : java.util.OptionalDouble.empty())
     *       .toArray();   // returns [10.0, 5.0, 20.0]
     * }</pre>
     *
     * <p>The mapper must return an empty optional - never {@code null} - for an element that has no result;
     * a {@code null} return fails with a {@link NullPointerException} when the element is reached.</p>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to a JDK {@code java.util.OptionalDouble}. It must return an
     *               empty optional, never {@code null}, for an element with no result
     * @return a new stream containing only the values from non-empty {@code java.util.OptionalDouble}s
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream mapPartialJdk(DoubleFunction<java.util.OptionalDouble> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of applying the given mapper function to the first and last element of the ranges in this stream,
     * where elements in a range are determined by the sameRange predicate.
     * The first argument tested by sameRange is the first element of the current range, and the second argument is the next element to check.
     * If {@code true} is returned, the next element belongs to the same range as the first element.
     *
     * <p>
     * For example, if this stream contains elements [1, 2, 3, 10, 11, 20, 21] and the sameRange predicate returns true
     * when the difference between elements is less than 2, the stream will map ranges [1,2], [3,3], [10,11], [20,21].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map consecutive ranges to their sums
     * DoubleStream.of(1.0, 2.0, 3.0, 10.0, 11.0, 20.0, 21.0)
     *       .rangeMap((first, next) -> next - first < 2, (first, last) -> first + last)
     *       .toArray();   // returns [3.0, 6.0, 21.0, 41.0] (ranges: [1,2], [3], [10,11], [20,21])
     *
     * // Calculate range differences
     * DoubleStream.of(1.0, 1.5, 2.0, 5.0, 5.5, 10.0)
     *       .rangeMap((first, next) -> next - first <= 1, (first, last) -> last - first)
     *       .toArray();   // returns [1.0, 0.5, 0.0] (range differences)
     * }</pre>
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
    public abstract DoubleStream rangeMap(final DoubleBiPredicate sameRange, final DoubleBinaryOperator mapper)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of applying the given mapper function to the first and last element of the ranges in this stream,
     * where elements in a range are determined by the sameRange predicate.
     * The first argument tested by sameRange is the first element of the current range, and the second argument is the next element to check.
     * If {@code true} is returned, the next element belongs to the same range as the first element.
     *
     * <p>
     * For example, if this stream contains elements [1, 2, 3, 10, 11, 20, 21] and the sameRange predicate returns true
     * when the difference between elements is less than 2, the stream will map ranges [1,2], [3,3], [10,11], [20,21] to objects
     * using the mapper function.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map ranges to String descriptions
     * DoubleStream.of(1.0, 2.0, 3.0, 10.0, 11.0, 20.0)
     *       .rangeMapToObj((first, next) -> next - first < 2,
     *                      (first, last) -> String.format(Locale.ROOT, "[%.1f-%.1f]", first, last))
     *       .collect(Collectors.toList());   // returns ["[1.0-2.0]", "[3.0-3.0]", "[10.0-11.0]", "[20.0-20.0]"]
     *
     * // Create custom objects from ranges
     * DoubleStream.of(1.5, 2.5, 5.0, 6.0, 10.0)
     *       .rangeMapToObj((first, next) -> next - first <= 1.5,
     *                      (first, last) -> Range.closed(first, last))
     *       .forEach(System.out::println);
     * }</pre>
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
    public abstract <T> Stream<T> rangeMapToObj(final DoubleBiPredicate sameRange, final DoubleBiFunction<? extends T> mapper)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Collapses consecutive elements in the stream into groups based on a predicate.
     * Elements for which the predicate returns {@code true} when applied to adjacent elements are grouped together into lists.
     *
     * <p>
     * For example, if this stream contains elements [1, 2, 5, 6, 7, 10] and the predicate
     * tests whether the difference between consecutive elements is less than 3,
     * the resulting stream will contain [[1, 2], [5, 6, 7], [10]].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group consecutive numbers with difference < 3
     * DoubleStream.of(1.0, 2.0, 5.0, 6.0, 7.0, 10.0)
     *       .collapse((last, next) -> next - last < 3)
     *       .forEach(System.out::println);
     * // Output: [1.0, 2.0], [5.0, 6.0, 7.0], [10.0]
     *
     * // Group similar values (within 0.1 tolerance)
     * DoubleStream.of(1.0, 1.05, 1.08, 2.0, 2.02, 5.0)
     *       .collapse((last, next) -> Math.abs(next - last) < 0.1)
     *       .map(l -> l.stream().average().orElse(0.0))
     *       .forEach(System.out::println);   // prints average of each group
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; buffers each consecutive group in a list before emitting it.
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
    public abstract Stream<DoubleList> collapse(final DoubleBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collapses consecutive elements in the stream by applying a merge function when elements are collapsible.
     * When adjacent elements satisfy the collapsible predicate, they are merged using the provided merge function.
     *
     * <p>
     * For example, if this stream contains elements [1, 2, 5, 6, 7, 10] and the predicate
     * tests whether the difference between consecutive elements is less than 3,
     * and the merge function sums the elements, the resulting stream will contain [3, 18, 10].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum consecutive numbers with difference < 3
     * DoubleStream.of(1.0, 2.0, 5.0, 6.0, 7.0, 10.0)
     *       .collapse((last, next) -> next - last < 3, Double::sum)
     *       .toArray();   // returns [3.0, 18.0, 10.0]
     *
     * // Find max in each group of similar values
     * DoubleStream.of(1.0, 1.5, 2.0, 5.0, 5.2, 5.1, 10.0)
     *       .collapse((last, next) -> Math.abs(next - last) < 1.0, Math::max)
     *       .toArray();   // returns [2.0, 5.2, 10.0]
     *
     * // Repeatedly average each accumulated result with the next value (not the group mean)
     * DoubleStream.of(1.0, 2.0, 3.0, 10.0, 11.0)
     *       .collapse((last, next) -> next - last < 2, (a, b) -> (a + b) / 2)
     *       .toArray();   // returns [2.25, 10.5]
     * }</pre>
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
    public abstract DoubleStream collapse(final DoubleBiPredicate collapsible, final DoubleBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Collapses consecutive elements in the stream by applying a merge function when elements are collapsible.
     * Elements for which the predicate returns {@code true} when applied with the first and last elements of the current group and the next element are merged together.
     * The collapsible predicate takes three elements: the first and last elements of the group, and the next element in the stream.
     *
     * <p>
     * For example, if this stream contains elements [1.0, 2.0, 3.0, 10.0, 11.0, 20.0] and the predicate
     * tests whether the difference between the first element of the current group and the next element is less than 5,
     * and the merge function sums the elements, the resulting stream will contain [6.0, 21.0, 20.0].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collapse with range-based condition (first to next difference < 5)
     * DoubleStream.of(1.0, 2.0, 3.0, 10.0, 11.0, 20.0)
     *       .collapse((first, last, next) -> next - first < 5, Double::sum)
     *       .toArray();   // returns [6.0, 21.0, 20.0]
     *
     * // Group values within a total range
     * DoubleStream.of(1.0, 1.5, 2.0, 10.0, 10.5, 20.0)
     *       .collapse((first, last, next) -> next - first < 2.0, Math::max)
     *       .toArray();   // returns maximum values in each range
     * }</pre>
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
    public abstract DoubleStream collapse(final DoubleTriPredicate collapsible, final DoubleBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a scan (also known as prefix sum, cumulative sum, running total, or integral) operation on the elements of the stream.
     * The scan operation takes a binary operator (the accumulator) and applies it cumulatively on the stream elements,
     * successively combining each element in order from the start to produce a stream of accumulated results.
     *
     * <p>For example, given a stream of numbers [1, 2, 3, 4], and an accumulator that performs addition,
     * the output would be a stream of numbers [1, 3, 6, 10].
     *
     * <p>This is an intermediate operation.
     * This operation is sequential only, even when called on a parallel stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate running sum (cumulative sum)
     * DoubleStream.of(1.0, 2.0, 3.0, 4.0)
     *       .scan(Double::sum)
     *       .toArray();   // returns [1.0, 3.0, 6.0, 10.0]
     *
     * // Calculate running product
     * DoubleStream.of(2.0, 3.0, 4.0)
     *       .scan((a, b) -> a * b)
     *       .toArray();   // returns [2.0, 6.0, 24.0]
     *
     * // Running maximum
     * DoubleStream.of(3.0, 1.0, 4.0, 1.0, 5.0, 9.0)
     *       .scan(Math::max)
     *       .toArray();   // returns [3.0, 3.0, 4.0, 4.0, 5.0, 9.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * <p>The first successfully read source element initializes the result without invoking the accumulator.</p>
     *
     * @param accumulator a {@code DoubleBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code DoubleStream} consisting of the results of the scan operation on the elements of the original stream.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(BinaryOperator)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream scan(final DoubleBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a scan (also known as prefix sum, cumulative sum, running total, or integral) operation on the elements of the stream.
     * The scan operation takes an initial value and a binary operator (the accumulator) and applies it cumulatively on the stream elements,
     * successively combining each element in order from the start to produce a stream of accumulated results.
     *
     * <p>For example, given a stream of numbers [1, 2, 3, 4], an initial value of 10, and an accumulator that performs addition,
     * the output would be a stream of numbers [11, 13, 16, 20].
     *
     * <p>This is an intermediate operation.
     * This operation is sequential only, even when called on a parallel stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Calculate running sum starting from 10
     * DoubleStream.of(1.0, 2.0, 3.0, 4.0)
     *       .scan(10.0, Double::sum)
     *       .toArray();   // returns [11.0, 13.0, 16.0, 20.0]
     *
     * // Running product starting from 2
     * DoubleStream.of(3.0, 4.0, 5.0)
     *       .scan(2.0, (a, b) -> a * b)
     *       .toArray();   // returns [6.0, 24.0, 120.0]
     *
     * // Account balance tracking
     * DoubleStream.of(100.0, -50.0, 200.0, -30.0)
     *       .scan(1000.0, Double::sum)
     *       .toArray();   // returns [1100.0, 1050.0, 1250.0, 1220.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @param init the initial value. It's only used once by the accumulator to calculate the first element in the returned stream.
     *        It will be ignored if this stream is empty and won't be the first element of the returned stream.
     * @param accumulator a {@code DoubleBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code DoubleStream} consisting of the results of the scan operation on the elements of the original stream.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(Object, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream scan(final double init, final DoubleBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a scan (also known as prefix sum, cumulative sum, running total, or integral) operation on the elements of the stream.
     * The scan operation takes an initial value and a binary operator (the accumulator) and applies it cumulatively on the stream elements,
     * successively combining each element in order from the start to produce a stream of accumulated results.
     *
     * <p>This is an intermediate operation.
     * This operation is sequential only, even when called on a parallel stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Include initial value in output
     * DoubleStream.of(1.0, 2.0, 3.0, 4.0)
     *       .scan(10.0, true, Double::sum)
     *       .toArray();   // returns [10.0, 11.0, 13.0, 16.0, 20.0]
     *
     * // Exclude initial value (same as scan(init, accumulator))
     * DoubleStream.of(1.0, 2.0, 3.0, 4.0)
     *       .scan(10.0, false, Double::sum)
     *       .toArray();   // returns [11.0, 13.0, 16.0, 20.0]
     *
     * // Balance tracking with initial balance shown
     * DoubleStream.of(100.0, -50.0, 200.0)
     *       .scan(1000.0, true, Double::sum)
     *       .toArray();   // returns [1000.0, 1100.0, 1050.0, 1250.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @param init the initial value used as the starting accumulated value. When {@code initIncluded} is {@code true}, it is also emitted as the first element of the returned stream.
     * @param initIncluded a boolean value that determines if the initial value should be included as the first element in the returned stream.
     * @param accumulator a {@code DoubleBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code DoubleStream} consisting of the results of the scan operation on the elements of the original stream.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(Object, boolean, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream scan(final double init, final boolean initIncluded, final DoubleBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the specified elements followed by the elements of this stream.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(3.0, 4.0, 5.0)
     *       .prepend(1.0, 2.0)
     *       .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0]
     *
     * // Add header values
     * DoubleStream.of(10.5, 20.3, 30.7)
     *       .prepend(0.0)
     *       .forEach(System.out::println);
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly sequential} source pull (preserves parallel mode for downstream stages); does not buffer elements in memory.
     *
     * @param a the elements to prepend to this stream
     * @return a stream with the specified elements prepended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream prepend(final double... a) throws IllegalStateException;

    /**
     * Returns a stream consisting of the elements of this stream with the specified elements appended.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.0, 2.0, 3.0)
     *       .append(4.0, 5.0)
     *       .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0]
     *
     * // Add footer values
     * DoubleStream.of(10.5, 20.3, 30.7)
     *       .append(0.0)
     *       .forEach(System.out::println);
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly sequential} source pull (preserves parallel mode for downstream stages); does not buffer elements in memory.
     *
     * @param a the elements to append to this stream
     * @return a stream with the specified elements appended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream append(final double... a) throws IllegalStateException;

    /**
     * Returns a stream consisting of this stream's elements when it is non-empty, or the specified elements when it is empty.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Non-empty stream keeps its elements
     * DoubleStream.of(1.0, 2.0, 3.0)
     *       .appendIfEmpty(99.0)
     *       .toArray();   // returns [1.0, 2.0, 3.0]
     *
     * // Empty stream gets default values
     * DoubleStream.empty()
     *       .appendIfEmpty(0.0, 0.0)
     *       .toArray();   // returns [0.0, 0.0]
     *
     * // Provide fallback data
     * DoubleStream.of(dataArray)
     *       .filter(d -> d > 0)
     *       .appendIfEmpty(-1.0) // -1.0 if no positive values
     *       .forEach(System.out::println);
     * }</pre>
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
    public abstract DoubleStream appendIfEmpty(final double... a) throws IllegalStateException;

    /**
     * Returns a DoubleStream consisting of the top n elements of this stream, according to the natural order of the elements.
     * If this stream contains fewer elements than {@code n}, all elements are returned.
     * There is no guarantee on the order of the returned elements.
     *
     * <p>This method only runs sequentially, even in a parallel stream.
     *
     * <p>For positive {@code n}, an iterator-backed stream reads all its elements when the returned stream is first
     * traversed and is closed at that point, before the returned stream returns its first element, as by
     * {@link #sorted()}. If that read fails, this stream is not closed then: a retried traversal resumes the read, and
     * closing the returned stream closes this stream.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get top 3 largest values
     * DoubleStream.of(5.0, 2.0, 8.0, 1.0, 9.0, 3.0)
     *       .top(3)
     *       .toArray();   // returns [9.0, 8.0, 5.0] (order not guaranteed)
     *
     * // Get top values from measurements
     * DoubleStream.of(temperatureReadings)
     *       .top(5)
     *       .average();   // returns average of top 5 temperatures
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; buffers up to {@code n} elements.
     *
     * @param n the number of elements to select
     * @return a new stream consisting of the top {@code n} elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream top(int n) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a DoubleStream consisting of the top n elements of this stream compared by the provided Comparator.
     * If this stream contains fewer elements than {@code n}, all elements are returned.
     * There is no guarantee on the order of the returned elements.
     *
     * <p>This method only runs sequentially, even in a parallel stream.
     *
     * <p>For positive {@code n}, an iterator-backed stream reads all its elements when the returned stream is first
     * traversed and is closed at that point, before the returned stream returns its first element, as by
     * {@link #sorted()}. If that read fails, this stream is not closed then: a retried traversal resumes the read, and
     * closing the returned stream closes this stream.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get top 3 smallest values (reverse order)
     * DoubleStream.of(5.0, 2.0, 8.0, 1.0, 9.0, 3.0)
     *       .top(3, Comparator.reverseOrder())
     *       .toArray();   // returns [1.0, 2.0, 3.0] (order not guaranteed)
     *
     * // Get farthest values from a target
     * double target = 5.0;
     * DoubleStream.of(1.0, 4.5, 7.0, 5.2, 3.0, 6.0)
     *       .top(3, Comparator.comparingDouble(d -> Math.abs(d - target)))
     *       .forEach(System.out::println);   // prints farthest 3 from 5.0 (largest |d - 5.0|)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; buffers up to {@code n} elements,
     * except that an unsorted array-backed stream may select the result in a copy of all its elements (for
     * {@code Comparators.naturalOrder()} and {@code n > 64}).
     *
     * @param n the number of elements to select
     * @param comparator a non-interfering, stateless comparator to compare elements of this stream; must not be {@code null}
     * @return a new stream consisting of the top {@code n} elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative, or if {@code comparator} is {@code null}.
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream top(final int n, Comparator<? super Double> comparator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a {@code DoubleList} containing all the elements of this stream.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleStream.of(1.0, 2.0, 3.0, 4.0, 5.0)
     *       .filter(d -> d > 2.0)
     *       .toDoubleList();   // returns DoubleList[3.0, 4.0, 5.0]
     *
     * // Collect transformed results
     * DoubleList squares = IntStream.range(1, 6)
     *       .asDoubleStream()
     *       .map(d -> d * d)
     *       .toDoubleList();
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; buffers all elements in memory.
     *
     * @return a {@code DoubleList} containing all the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract DoubleList toDoubleList() throws IllegalStateException;

    /**
     * Returns a {@code Map} where the keys and values are the results of applying the provided
     * mapping functions to the input elements.
     *
     * <p>If the mapped keys contain duplicates (according to {@link Object#equals(Object)}),
     * an {@code IllegalStateException} is thrown when the collection operation is performed.
     * If the mapped keys may have duplicates, use {@link #toMap(Throwables.DoubleFunction, Throwables.DoubleFunction, BinaryOperator)} instead.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map index to value
     * Map<Integer, Double> map = DoubleStream.of(1.5, 2.7, 3.2)
     *       .toMap(d -> (int) d, d -> d * 2);
     * // Result: {1=3.0, 2=5.4, 3=6.4}
     *
     * // Create lookup map
     * Map<String, Double> grades = DoubleStream.of(85.5, 92.3, 78.9)
     *       .toMap(d -> "Grade-" + (int) d, d -> d);
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of keys
     * @param <V> the type of values
     * @param <E> the type of exception thrown by the key mapping function
     * @param <E2> the type of exception thrown by the value mapping function
     * @param keyMapper a non-interfering, stateless function to apply to each element to derive the key
     * @param valueMapper a non-interfering, stateless function to apply to each element to derive the value
     * @return a {@code Map} whose keys and values are the results of applying the mapping functions to the input elements
     * @throws IllegalStateException if the stream is already closed, or if duplicate keys are encountered
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper} is {@code null}
     * @throws E if the key mapping function throws an exception
     * @throws E2 if the value mapping function throws an exception
     * @see Collectors#toMap(Function, Function)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(Throwables.DoubleFunction<? extends K, E> keyMapper,
            Throwables.DoubleFunction<? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2;

    /**
     * Returns a {@code Map} where the keys and values are the results of applying the provided
     * mapping functions to the input elements.
     *
     * <p>If the mapped keys contain duplicates (according to the result map's key-equivalence rules),
     * an {@code IllegalStateException} is thrown when the collection operation is performed.
     * If the mapped keys may have duplicates, use {@link #toMap(Throwables.DoubleFunction, Throwables.DoubleFunction, BinaryOperator, Supplier)} instead.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create LinkedHashMap to maintain insertion order
     * LinkedHashMap<Integer, String> orderedMap = DoubleStream.of(3.5, 1.2, 2.7)
     *       .toMap(d -> (int) d, d -> "Value: " + d, () -> new LinkedHashMap<Integer, String>());
     * // Result: {3=Value: 3.5, 1=Value: 1.2, 2=Value: 2.7} (insertion order preserved)
     *
     * // Create TreeMap for sorted keys
     * TreeMap<String, Double> sortedMap = DoubleStream.of(85.5, 92.3, 78.9)
     *       .toMap(d -> "Score-" + (int) d, d -> d, () -> new TreeMap<String, Double>());
     * // Keys sorted alphabetically: Score-78, Score-85, Score-92
     * }</pre>
     *
     * <p><b>Note:</b> supply {@code mapFactory} as a lambda, not as a constructor reference. A
     * constructor reference such as {@code LinkedHashMap::new} is <i>inexact</i>, so the compiler
     * cannot choose between this overload and
     * {@link #toMap(Throwables.DoubleFunction, Throwables.DoubleFunction, BinaryOperator)} and
     * reports {@code reference to toMap is ambiguous}.
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of keys
     * @param <V> the type of values
     * @param <M> the type of the resulting {@code Map}
     * @param <E> the type of exception thrown by the key mapping function
     * @param <E2> the type of exception thrown by the value mapping function
     * @param keyMapper a non-interfering, stateless function to apply to each element to derive the key
     * @param valueMapper a non-interfering, stateless function to apply to each element to derive the value
     * @param mapFactory a supplier providing a new empty {@code Map} into which the results will be inserted
     * @return a {@code Map} whose keys and values are the results of applying the mapping functions to the input elements
     * @throws IllegalStateException if the stream is already closed, or if duplicate keys are encountered
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mapFactory} is {@code null}
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the key mapping function throws an exception
     * @throws E2 if the value mapping function throws an exception
     * @see Collectors#toMap(Function, Function, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.DoubleFunction<? extends K, E> keyMapper,
            Throwables.DoubleFunction<? extends V, E2> valueMapper, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Returns a {@code Map} where the keys and values are the results of applying the provided
     * mapping functions to the input elements.
     *
     * <p>If the mapped keys contain duplicates (according to {@link Object#equals(Object)}),
     * the values are merged using the provided merging function.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group by category (rounded value) and sum duplicates
     * Map<Integer, Double> sumByCategory = DoubleStream.of(1.5, 1.7, 2.3, 2.8, 3.1)
     *       .toMap(d -> (int) d, d -> d, Double::sum);
     * // Result: {1=3.2, 2=5.1, 3=3.1}
     *
     * // Keep first value when duplicates occur
     * Map<String, Double> firstValues = DoubleStream.of(85.5, 92.3, 85.7, 78.9)
     *       .toMap(d -> "Range-" + ((int) d / 10) * 10, d -> d, (v1, v2) -> v1);
     * // Result: {Range-70=78.9, Range-80=85.5, Range-90=92.3} (a HashMap: iteration order is unspecified)
     *
     * // Keep maximum value for duplicates
     * Map<Integer, Double> maxValues = DoubleStream.of(1.5, 1.9, 2.3, 1.2)
     *       .toMap(d -> (int) d, d -> d, Math::max);
     * // Result: {1=1.9, 2=2.3}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of keys
     * @param <V> the type of values
     * @param <E> the type of exception thrown by the key mapping function
     * @param <E2> the type of exception thrown by the value mapping function
     * @param keyMapper a non-interfering, stateless function to apply to each element to derive the key
     * @param valueMapper a non-interfering, stateless function to apply to each element to derive the value
     * @param mergeFunction a merge function, used to resolve collisions between values associated with the same key
     * @return a {@code Map} whose keys and values are the results of applying the mapping functions to the input elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction} is {@code null}
     * @throws E if the key mapping function throws an exception
     * @throws E2 if the value mapping function throws an exception
     * @see Collectors#toMap(Function, Function, BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(Throwables.DoubleFunction<? extends K, E> keyMapper,
            Throwables.DoubleFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction)
            throws IllegalStateException, IllegalArgumentException, E, E2;

    /**
     * Returns a {@code Map} where the keys and values are the results of applying the provided
     * mapping functions to the input elements.
     *
     * <p>If the mapped keys contain duplicates (according to the result map's key-equivalence rules),
     * the values are merged using the provided merging function.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create sorted map with duplicate handling
     * TreeMap<Integer, Double> sortedSums = DoubleStream.of(1.5, 1.7, 2.3, 2.8, 3.1)
     *       .toMap(d -> (int) d, d -> d, Double::sum, Suppliers.ofTreeMap());
     * // Result: TreeMap with sorted keys {1=3.2, 2=5.1, 3=3.1}
     *
     * // Create LinkedHashMap maintaining insertion order with max values
     * LinkedHashMap<String, Double> orderedMax = DoubleStream.of(85.5, 92.3, 85.7, 78.9, 92.8)
     *       .toMap(d -> "Range-" + ((int) d / 10) * 10,
     *              d -> d,
     *              Math::max,
     *              () -> new LinkedHashMap<String, Double>());
     * // Result: {Range-80=85.7, Range-90=92.8, Range-70=78.9} (insertion order preserved)
     *
     * // Create concurrent map for parallel processing
     * ConcurrentHashMap<Integer, Double> concurrentSums = DoubleStream.of(1.5, 1.7, 2.3, 2.8)
     *       .parallel()
     *       .toMap(d -> (int) d, d -> d, Double::sum, Suppliers.ofConcurrentHashMap());
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of keys
     * @param <V> the type of values
     * @param <M> the type of the resulting {@code Map}
     * @param <E> the type of exception thrown by the key mapping function
     * @param <E2> the type of exception thrown by the value mapping function
     * @param keyMapper a non-interfering, stateless function to apply to each element to derive the key
     * @param valueMapper a non-interfering, stateless function to apply to each element to derive the value
     * @param mergeFunction a merge function, used to resolve collisions between values associated with the same key
     * @param mapFactory a supplier providing a new empty {@code Map} into which the results will be inserted
     * @return a {@code Map} whose keys and values are the results of applying the mapping functions to the input elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction}, {@code mapFactory} is {@code null}
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the key mapping function throws an exception
     * @throws E2 if the value mapping function throws an exception
     * @see Collectors#toMap(Function, Function, BinaryOperator, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.DoubleFunction<? extends K, E> keyMapper,
            Throwables.DoubleFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Groups the elements of this stream according to a classification function and collects the results
     * using the specified downstream collector.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group by range and count elements in each range
     * Map<String, Long> countsByRange = DoubleStream.of(1.5, 2.7, 3.2, 1.9, 2.1, 3.8)
     *       .groupTo(d -> "Range-" + ((int) d / 10) * 10, Collectors.counting());
     * // Result: {Range-0=6}
     *
     * // Group by integer part and collect to list
     * Map<Integer, List<Double>> grouped = DoubleStream.of(1.5, 2.7, 1.9, 3.2, 2.1)
     *       .groupTo(d -> (int) d, Collectors.toList());
     * // Result: {1=[1.5, 1.9], 2=[2.7, 2.1], 3=[3.2]}
     *
     * // Group and calculate average per group
     * Map<String, Double> averages = DoubleStream.of(85.5, 92.3, 78.9, 88.7, 95.1)
     *       .groupTo(d -> d >= 90 ? "A" : (d >= 80 ? "B" : "C"),
     *                Collectors.averagingDouble(Double::doubleValue));
     * // Result: {A=93.69999999999999, B=87.1, C=78.9} (binary floating-point: A is not exactly 93.7)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported};
     * maintains a downstream accumulation result for each key; additional buffering depends on the collector.
     *
     * @param <K> the type of keys
     * @param <D> the result type of the downstream reduction
     * @param <E> the type of exception thrown by the classification function
     * @param keyMapper a non-interfering, stateless function to be used for classifying elements; {@code null} keys are permitted
     * @param downstream a {@code Collector} implementing the downstream reduction
     * @return a {@code Map} containing the results of the group-by operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper} or {@code downstream} is {@code null}
     * @throws E if the classification function throws an exception
     * @see Collectors#groupingBy(Function, Collector)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, D, E extends Exception> Map<K, D> groupTo(Throwables.DoubleFunction<? extends K, E> keyMapper,
            final Collector<? super Double, ?, D> downstream) throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Groups the elements of this stream according to a classification function and collects the results
     * using the specified downstream collector into the specified map factory.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group into sorted TreeMap with lists
     * TreeMap<Integer, List<Double>> sortedGroups = DoubleStream.of(1.5, 2.7, 1.9, 3.2, 2.1)
     *       .groupTo(d -> (int) d, Collectors.toList(), Suppliers.ofTreeMap());
     * // Result: TreeMap with sorted keys {1=[1.5, 1.9], 2=[2.7, 2.1], 3=[3.2]}
     *
     * // Group into LinkedHashMap preserving insertion order with sums
     * LinkedHashMap<String, Double> orderedSums = DoubleStream.of(85.5, 92.3, 78.9, 88.7)
     *       .groupTo(d -> d >= 90 ? "Excellent" : (d >= 80 ? "Good" : "Fair"),
     *                Collectors.summingDouble(Double::doubleValue),
     *                () -> new LinkedHashMap<String, Double>());
     * // Result: {Good=174.2, Excellent=92.3, Fair=78.9} (insertion order preserved)
     *
     * // Group with concurrent map for parallel processing
     * ConcurrentHashMap<Integer, Long> concurrentCounts = DoubleStream.of(1.5, 2.7, 1.9, 2.1)
     *       .parallel()
     *       .groupTo(d -> (int) d, Collectors.counting(), Suppliers.ofConcurrentHashMap());
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported};
     * maintains a downstream accumulation result for each key; additional buffering depends on the collector.
     *
     * @param <K> the type of keys
     * @param <D> the result type of the downstream reduction
     * @param <M> the type of the resulting {@code Map}
     * @param <E> the type of exception thrown by the classification function
     * @param keyMapper a non-interfering, stateless function to be used for classifying elements; a {@code null} key is allowed
     *        when the map created by {@code mapFactory} permits it
     * @param downstream a {@code Collector} implementing the downstream reduction
     * @param mapFactory a supplier providing a new empty {@code Map} into which the results will be inserted
     * @return a {@code Map} containing the results of the group-by operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream}, or {@code mapFactory} is {@code null}
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the classification function throws an exception
     * @see Collectors#groupingBy(Function, Collector, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, D, M extends Map<K, D>, E extends Exception> M groupTo(Throwables.DoubleFunction<? extends K, E> keyMapper,
            final Collector<? super Double, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E;

    /**
     * Performs a reduction on the elements of this stream, using the provided identity value and
     * accumulator function, and returns the reduced value.
     * The accumulator function takes two parameters: the current accumulated value (starting from
     * {@code identity}) and the current stream element.
     *
     * <p>If the stream is empty, {@code identity} is returned. The {@code identity} value must be
     * an identity for the accumulator function, i.e., for all {@code t},
     * {@code accumulator.applyAsDouble(identity, t) == t} (and {@code accumulator.applyAsDouble(t, identity) == t}
     * for parallel streams), because parallel execution seeds each active worker with {@code identity}.
     * The {@code accumulator} function must be associative (and commutative on parallel streams).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum all elements starting from 0
     * double sum = DoubleStream.of(1.0, 2.0, 3.0, 4.0)
     *       .reduce(0.0, Double::sum);   // returns 10.0
     *
     * // Empty stream returns identity
     * double emptySum = DoubleStream.empty().reduce(0.0, Double::sum);   // returns 0.0
     *
     * // Product of all elements
     * double product = DoubleStream.of(2.0, 3.0, 4.0)
     *       .reduce(1.0, (a, b) -> a * b);   // returns 24.0
     *
     * // Find maximum with initial value
     * double max = DoubleStream.of(5.0, 2.0, 8.0, 1.0)
     *       .reduce(Double.NEGATIVE_INFINITY, Math::max);   // returns 8.0
     *
     * // NaN propagation: any NaN operand makes the whole reduction NaN
     * DoubleStream.of(1.0, Double.NaN, 3.0).reduce(0.0, Double::sum);   // returns NaN
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param identity the identity value for the accumulator function, and the value returned when the stream is empty
     * @param accumulator an associative (and, for parallel streams, commutative) function for combining the current accumulated value and the current stream element
     * @return the result of the reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(Object, BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract double reduce(double identity, DoubleBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a reduction on the elements of this stream, using the provided accumulator function, and returns the reduced value.
     * The accumulator function takes two parameters: the current reduced value and the current stream element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum all elements
     * OptionalDouble sum = DoubleStream.of(1.0, 2.0, 3.0, 4.0)
     *       .reduce(Double::sum);   // returns OptionalDouble[10.0]
     *
     * // Product of all elements
     * OptionalDouble product = DoubleStream.of(2.0, 3.0, 4.0)
     *       .reduce((a, b) -> a * b);   // returns OptionalDouble[24.0]
     *
     * // Empty stream returns empty Optional
     * OptionalDouble empty = DoubleStream.empty()
     *       .reduce(Double::sum);   // returns OptionalDouble.empty()
     *
     * // Single element stream returns that element
     * OptionalDouble single = DoubleStream.of(42.0)
     *       .reduce(Double::sum);   // returns OptionalDouble[42.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param accumulator the function for combining the current reduced value and the current stream element
     * @return an OptionalDouble describing the result of the reduction. If the stream is empty, an empty {@code OptionalDouble} is returned.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract OptionalDouble reduce(DoubleBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a mutable reduction operation on the elements of this stream using the provided supplier, accumulator, and combiner.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect into DoubleList
     * DoubleList list = DoubleStream.of(1.5, 2.7, 3.2, 4.9)
     *       .collect(DoubleList::new, DoubleList::add, DoubleList::addAll);
     * // Result: [1.5, 2.7, 3.2, 4.9]
     *
     * // Collect into ArrayList<Double>
     * ArrayList<Double> arrayList = DoubleStream.of(1.5, 2.7, 3.2)
     *       .collect(ArrayList::new,
     *                ArrayList::add,
     *                ArrayList::addAll);
     *
     * // Collect into custom container
     * StringBuilder sb = DoubleStream.of(1.0, 2.0, 3.0)
     *       .collect(StringBuilder::new,
     *                (builder, d) -> builder.append(d).append(", "),
     *                StringBuilder::append);
     * // Result: "1.0, 2.0, 3.0, "
     *
     * // Parallel collection with combiner
     * Set<Double> set = DoubleStream.of(1.5, 2.7, 1.5, 3.2, 2.7)
     *       .parallel()
     *       .collect(HashSet::new, HashSet::add, HashSet::addAll);
     * // Result: {1.5, 2.7, 3.2}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; memory use is determined by the supplied result container and accumulator.
     *
     * @param <R> The type of the result
     * @param supplier a function that creates a new result container. For a parallel execution, this function may be called multiple times and must return a fresh value each time.
     * @param accumulator an associative, non-interfering, stateless function for incorporating an additional element into a result
     * @param combiner an associative, non-interfering, stateless function for combining two values, which must be compatible with the accumulator function.
     *                It is unnecessary to specify {@code combiner} if {@code R} is a {@code Map/Collection/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}.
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
    public abstract <R> R collect(Supplier<R> supplier, ObjDoubleConsumer<? super R> accumulator, BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Performs a mutable reduction operation on the elements of this stream using the provided supplier and accumulator.
     *
     * <p>Only call this method when the returned type {@code R} is one of these types: {@code Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}.
     * Otherwise, please call {@link #collect(Supplier, ObjDoubleConsumer, BiConsumer)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect into DoubleList (combiner automatically inferred)
     * DoubleList list = DoubleStream.of(1.5, 2.7, 3.2, 4.9)
     *       .collect(DoubleList::new, DoubleList::add);
     * // Result: [1.5, 2.7, 3.2, 4.9]
     *
     * // Collect into ArrayList (combiner automatically inferred)
     * ArrayList<Double> arrayList = DoubleStream.of(1.5, 2.7, 3.2)
     *       .collect(ArrayList::new, ArrayList::add);
     *
     * // Collect into HashSet (combiner automatically inferred)
     * HashSet<Double> set = DoubleStream.of(1.5, 2.7, 1.5, 3.2)
     *       .collect(HashSet::new, HashSet::add);
     * // Result: {1.5, 2.7, 3.2}
     *
     * // Collect into StringBuilder (combiner automatically inferred)
     * StringBuilder sb = DoubleStream.of(1.0, 2.0, 3.0)
     *       .collect(StringBuilder::new,
     *                (builder, d) -> builder.append(d).append(" "));
     * // Result: "1.0 2.0 3.0 "
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; memory use is determined by the supplied result container and accumulator.
     *
     * @param <R> The type of the result. It must be {@code Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}.
     * @param supplier a function that creates a new result container. For a parallel execution, this function may be called multiple times and must return a fresh value each time.
     * @param accumulator an associative, non-interfering, stateless function for incorporating an additional element into a result.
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
     *         {@link #collect(Supplier, ObjDoubleConsumer, BiConsumer)} with an explicit combiner.
     * @see #collect(Supplier, ObjDoubleConsumer, BiConsumer)
     * @see Stream#collect(Supplier, BiConsumer)
     * @see Stream#collect(Supplier, BiConsumer, BiConsumer)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <R> R collect(Supplier<R> supplier, ObjDoubleConsumer<? super R> accumulator)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Performs an action for each element of this stream.
     * This is a convenience method that delegates to {@link #forEach(Throwables.DoubleConsumer)}.
     *
     * <p>This is a terminal operation that closes the stream after execution.
     *
     * <p>The behavior of this operation is explicitly nondeterministic for parallel streams.
     * For parallel stream pipelines, this operation does not guarantee to respect the encounter
     * order of the stream, as doing so would sacrifice the benefit of parallelism.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.0, 2.0, 3.0, 4.0, 5.0)
     *     .foreach(System.out::println);
     * // prints: 1.0, 2.0, 3.0, 4.0, 5.0 (each on a new line)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param action a non-interfering action to perform on the elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @see #forEach(Throwables.DoubleConsumer)
     */
    @ParallelSupported
    @TerminalOp
    public void foreach(final DoubleConsumer action) throws IllegalStateException, IllegalArgumentException { // NOSONAR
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
     * DoubleStream.of(1.5, 2.5, 3.5, 4.5, 5.5)
     *     .forEach(System.out::println);
     * // prints: 1.5, 2.5, 3.5, 4.5, 5.5 (each on a new line)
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
    public abstract <E extends Exception> void forEach(final Throwables.DoubleConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Performs an action for each element of this stream, providing access to both the element and its index.
     *
     * <p>This is a terminal operation that closes the stream after execution.
     *
     * <p>The behavior of this operation is explicitly nondeterministic for parallel streams.
     * For parallel stream pipelines, this operation does not guarantee to respect the encounter
     * order of the stream, as doing so would sacrifice the benefit of parallelism.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.1, 2.2, 3.3)
     *     .forEachIndexed((index, value) ->
     *         System.out.println("Element at index " + index + ": " + value));
     * // prints:
     * // Element at index 0: 1.1
     * // Element at index 1: 2.2
     * // Element at index 2: 3.3
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception thrown by the action
     * @param action a non-interfering action to perform on the elements, accepting the index and the element
     *        &#9888;&#65039; On a parallel stream that index is an invocation counter shared by the
     *        workers, not the element's position; only sequential execution pairs an element with its
     *        true index. If the stream contains more than {@code Integer.MAX_VALUE + 1} elements, an
     *        {@link ArithmeticException} is thrown.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws ArithmeticException if the element index overflows an {@code int}
     * @throws E if the action throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> void forEachIndexed(Throwables.IntDoubleConsumer<E> action)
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
     * // Check if any element is greater than 5
     * boolean hasLarge = DoubleStream.of(1.5, 2.7, 3.2, 4.9)
     *       .anyMatch(d -> d > 5.0);   // returns false
     *
     * // Check if any element is negative
     * boolean hasNegative = DoubleStream.of(1.5, -2.7, 3.2)
     *       .anyMatch(d -> d < 0);   // returns true (short-circuits at -2.7)
     *
     * // Empty stream always returns false
     * boolean anyInEmpty = DoubleStream.empty()
     *       .anyMatch(d -> true);   // returns false
     *
     * // Check if any grade is passing
     * boolean hasPassing = DoubleStream.of(45.5, 55.3, 68.9)
     *       .anyMatch(grade -> grade >= 60.0);   // returns true
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception thrown by the predicate
     * @param predicate a non-interfering, stateless predicate that tests each element
     * @return {@code true} if any elements of the stream match the provided predicate, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean anyMatch(final Throwables.DoublePredicate<E> predicate)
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
     * boolean allPositive = DoubleStream.of(1.5, 2.7, 3.2, 4.9)
     *       .allMatch(d -> d > 0);   // returns true
     *
     * // Check if all elements are greater than 5
     * boolean allLarge = DoubleStream.of(1.5, 6.7, 3.2)
     *       .allMatch(d -> d > 5.0);   // returns false (short-circuits at 1.5)
     *
     * // Empty stream always returns true
     * boolean allInEmpty = DoubleStream.empty()
     *       .allMatch(d -> false);   // returns true
     *
     * // Check if all grades are passing
     * boolean allPassing = DoubleStream.of(85.5, 92.3, 78.9, 88.7)
     *       .allMatch(grade -> grade >= 60.0);   // returns true
     *
     * // Validate all values are within range
     * boolean inRange = DoubleStream.of(0.5, 0.7, 0.9)
     *       .allMatch(d -> d >= 0.0 && d <= 1.0);   // returns true
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception thrown by the predicate
     * @param predicate a non-interfering, stateless predicate that tests each element
     * @return {@code true} if either all elements of the stream match the provided predicate or the stream is empty, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean allMatch(final Throwables.DoublePredicate<E> predicate)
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
     * boolean noNegatives = DoubleStream.of(1.5, 2.7, 3.2, 4.9)
     *       .noneMatch(d -> d < 0);   // returns true
     *
     * // Check if no elements are greater than 10
     * boolean noneAboveTen = DoubleStream.of(1.5, 2.7, 11.2)
     *       .noneMatch(d -> d > 10.0);   // returns false (short-circuits at 11.2)
     *
     * // Empty stream always returns true
     * boolean noneInEmpty = DoubleStream.empty()
     *       .noneMatch(d -> true);   // returns true
     *
     * // Validate no grades are failing
     * boolean noFailures = DoubleStream.of(85.5, 92.3, 78.9, 88.7)
     *       .noneMatch(grade -> grade < 60.0);   // returns true
     *
     * // Check no NaN values present
     * boolean noNaN = DoubleStream.of(1.5, 2.7, 3.2)
     *       .noneMatch(Double::isNaN);   // returns true
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception thrown by the predicate
     * @param predicate a non-interfering, stateless predicate that tests each element
     * @return {@code true} if either no elements of the stream match the provided predicate or the stream is empty, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean noneMatch(final Throwables.DoublePredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns the first element of this stream wrapped in an {@code OptionalDouble}, or an empty
     * {@code OptionalDouble} if this stream is empty. This is a short-circuiting terminal operation:
     * it stops at the first element without processing the rest of the stream, which is then closed.
     *
     * <p>This method is an alias of {@link #first()} even in parallel: it reads the first element
     * from the current pipeline iterator. Sequential streams preserve encounter order; parallel
     * intermediate operations may already have reordered the original source. The {@code findFirst} name is kept to align with
     * the standard {@link java.util.stream.DoubleStream#findFirst()} API.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalDouble first = DoubleStream.of(1.1, 2.2, 3.3).findFirst();  // returns OptionalDouble.of(1.1)
     * OptionalDouble none = DoubleStream.empty().findFirst();             // returns OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return an {@code OptionalDouble} containing the first element of the stream, or an empty {@code OptionalDouble} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #first()
     * @see #findAny()
     * @see #findFirst(Throwables.DoublePredicate)
     * @see #findAny(Throwables.DoublePredicate)
     * @see #last()
     */
    @SequentialOnly
    @TerminalOp
    public OptionalDouble findFirst() throws IllegalStateException {
        assertNotClosed();

        return first();
    }

    /**
     * Returns the first element of this stream wrapped in an {@code OptionalDouble}, or an empty
     * {@code OptionalDouble} if this stream is empty. This is a short-circuiting terminal operation:
     * it stops at the first element without processing the rest of the stream, which is then closed.
     *
     * <p>This method is an alias of {@link #first()} even in parallel: it reads the first element
     * from the current pipeline iterator. Sequential streams preserve encounter order; parallel
     * intermediate operations may already have reordered the original source. Use {@link #findAny(Throwables.DoublePredicate)} for an
     * unordered parallel search. The {@code findAny} name is kept to align with the standard Stream API naming conventions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalDouble any = DoubleStream.of(1.1, 2.2, 3.3).findAny();  // returns OptionalDouble.of(1.1)
     * OptionalDouble none = DoubleStream.empty().findAny();           // returns OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return an {@code OptionalDouble} containing the first element of the stream, or an empty {@code OptionalDouble} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #first()
     * @see #findFirst()
     * @see #findFirst(Throwables.DoublePredicate)
     * @see #findAny(Throwables.DoublePredicate)
     * @see #last()
     */
    @SequentialOnly
    @TerminalOp
    public OptionalDouble findAny() throws IllegalStateException {
        assertNotClosed();

        return first();
    }

    /**
     * Returns the first element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalDouble}, or an empty {@code OptionalDouble} if no element matches. This is a
     * short-circuiting terminal operation: it stops at the first match, and the stream is then closed.
     *
     * <p>When several elements match, the one at the smallest encounter-order index in the current
     * pipeline wins. Parallel intermediate operations may already have reordered the original source.
     * If that ordering guarantee is not needed,
     * {@link #findAny(Throwables.DoublePredicate)} may find a match faster in parallel.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalDouble firstLarge = DoubleStream.of(1.5, 3.0, 4.5, 6.0).findFirst(x -> x > 4);  // returns OptionalDouble.of(4.5)
     * OptionalDouble none = DoubleStream.of(1.0, 2.0, 3.0).findFirst(x -> x > 4);             // returns OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalDouble} containing the first element that matches the predicate, or an empty {@code OptionalDouble} if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #findAny(Throwables.DoublePredicate)
     * @see #findLast(Throwables.DoublePredicate)
     * @see #findFirst()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalDouble findFirst(final Throwables.DoublePredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns any element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalDouble}, or an empty {@code OptionalDouble} if no element matches. This is a
     * short-circuiting terminal operation: it stops as soon as a match is found, and the stream is then closed.
     *
     * <p>In sequential streams this behaves exactly like {@link #findFirst(Throwables.DoublePredicate)}. In
     * parallel streams there is no ordering guarantee: the matching element found first by any worker thread
     * is returned, so the result may differ between runs — which is what can make it faster than
     * {@link #findFirst(Throwables.DoublePredicate)} in parallel. (Note the contrast with the no-arg
     * {@link #findAny()}, which is an alias of {@link #first()}.)</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalDouble anyLarge = DoubleStream.of(1.5, 3.0, 4.5, 6.0)
     *       .findAny(x -> x > 4);                                                // returns a matching element, e.g. OptionalDouble.of(4.5)
     * OptionalDouble none = DoubleStream.of(1.0, 2.0, 3.0).findAny(x -> x > 4);  // returns OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalDouble} containing a matching element, or an empty {@code OptionalDouble} if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #findFirst(Throwables.DoublePredicate)
     * @see #findLast(Throwables.DoublePredicate)
     * @see #findAny()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalDouble findAny(final Throwables.DoublePredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns the last element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalDouble}, or an empty {@code OptionalDouble} if no element matches. This is a terminal
     * operation, and the stream is then closed.
     *
     * <p>Finding the last match generally requires traversing the source. Array-backed streams may
     * instead search backwards and stop at the first matching element. When several elements match,
     * the one at the largest encounter-order index in the current pipeline wins. Parallel
     * intermediate operations may already have reordered the original source.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalDouble lastLarge = DoubleStream.of(1.5, 3.0, 4.5, 6.0).findLast(x -> x > 4);  // returns OptionalDouble.of(6.0)
     * OptionalDouble none = DoubleStream.of(1.0, 2.0, 3.0).findLast(x -> x > 4);            // returns OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalDouble} containing the last element that matches the predicate, or an empty {@code OptionalDouble} if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #findFirst(Throwables.DoublePredicate)
     * @see #findAny(Throwables.DoublePredicate)
     * @see #last()
     */
    @Beta
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalDouble findLast(final Throwables.DoublePredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns an {@code OptionalDouble} describing the minimum element of this stream,
     * or an empty optional if this stream is empty.
     *
     * <p>This is a terminal operation.
     *
     * <p>If any element is {@code NaN}, the result is {@code NaN} wrapped in a present
     * {@code OptionalDouble}, because {@link Math#min(double, double)} propagates {@code NaN}.
     * An empty stream returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(5.5, 2.3, 8.1, 1.7, 9.2).min();                          // returns OptionalDouble[1.7]
     *
     * DoubleStream.empty().min();                                              // returns OptionalDouble.empty()
     *
     * // Safe retrieval with default value
     * double minValue = DoubleStream.of(10.5, 20.3, 30.8).min().orElse(0.0);   // returns 10.5
     *
     * // NaN propagation: any NaN element causes the result to be NaN
     * DoubleStream.of(5.0, Double.NaN, 3.0).min();                             // returns OptionalDouble[NaN]
     *
     * // -0.0 is less than +0.0 (per Math.min semantics)
     * DoubleStream.of(-0.0, 0.0).min().getAsDouble();                          // returns -0.0
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return an {@code OptionalDouble} containing the minimum element of this stream, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalDouble min() throws IllegalStateException;

    /**
     * Returns an {@code OptionalDouble} describing the maximum element of this stream,
     * or an empty optional if this stream is empty.
     *
     * <p>This is a terminal operation.
     *
     * <p>If any element is {@code NaN}, the result is {@code NaN} wrapped in a present
     * {@code OptionalDouble}, because {@link Math#max(double, double)} propagates {@code NaN}.
     * An empty stream returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(5.5, 2.3, 8.1, 1.7, 9.2).max();                          // returns OptionalDouble[9.2]
     *
     * DoubleStream.empty().max();                                              // returns OptionalDouble.empty()
     *
     * // Safe retrieval with default value
     * double maxValue = DoubleStream.of(10.5, 20.3, 30.8).max().orElse(0.0);   // returns 30.8
     *
     * // NaN propagation: any NaN element causes the result to be NaN
     * DoubleStream.of(5.0, Double.NaN, 3.0).max();                              // returns OptionalDouble[NaN]
     *
     * // Positive infinity is larger than any finite value (a NaN element would still make the result NaN, see above)
     * DoubleStream.of(1.0, Double.POSITIVE_INFINITY, 3.0).max().getAsDouble();  // returns Double.POSITIVE_INFINITY
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return an {@code OptionalDouble} containing the maximum element of this stream, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalDouble max() throws IllegalStateException;

    /**
     * Returns the <i>k-th</i> largest element in the stream, using natural ordering consistent
     * with {@link Double#compare(double, double)} (which considers {@code NaN} greater than any
     * other value, including positive infinity).
     * If the stream is empty or the count of elements is less than {@code k}, an empty {@code OptionalDouble} is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the 2nd largest element
     * DoubleStream.of(10.5, 30.2, 20.8, 50.1, 40.7).kthLargest(2);   // returns OptionalDouble[40.7]
     *
     * // Find the largest element (same as max)
     * DoubleStream.of(5.5, 2.3, 8.1, 1.7).kthLargest(1);   // returns OptionalDouble[8.1]
     *
     * // When k exceeds stream size
     * DoubleStream.of(1.5, 2.3, 3.8).kthLargest(5);   // returns OptionalDouble.empty()
     *
     * // Empty stream
     * DoubleStream.empty().kthLargest(1);   // returns OptionalDouble.empty()
     *
     * // NaN is considered larger than any other value (including positive infinity)
     * DoubleStream.of(1.0, Double.NaN, 5.0, 3.0).kthLargest(1);   // returns OptionalDouble[NaN]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; may buffer up to {@code k} elements,
     * except that an unsorted array-backed stream may select the result in a copy of all its elements.
     *
     * @param k the position (1-based) of the largest element to retrieve; must be positive
     * @return an {@code OptionalDouble} containing the k-th largest element, or an empty {@code OptionalDouble} if the stream is empty or contains fewer than {@code k} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is not positive.
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalDouble kthLargest(int k) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the sum of elements in this stream.
     *
     * <p>This is a terminal operation.
     *
     * <p>If any element is {@code NaN}, the result is {@code NaN}. If the stream is empty,
     * {@code 0.0} is returned. The sum is computed using compensated (Kahan-Babuska) summation for improved
     * numerical accuracy, so it can differ from {@code reduce(0.0, Double::sum)} in the last bits.
     *
     * <p>Like {@link #average()}, the sum is overflow-safe: once a value or the running sum reaches {@code 2^960} in
     * magnitude, well before it can overflow, the values are also accumulated exactly and the total is rounded once, so the result is infinite only when the
     * total is outside the {@code double} range. {@code DoubleStream.of(MAX, MAX, -MAX).sum()} and
     * {@code DoubleStream.of(MAX, -MAX, MAX).sum()} are both {@code Double.MAX_VALUE} ({@code MAX} being
     * {@link Double#MAX_VALUE}); the JDK returns {@code Infinity} for the first. If an element is infinite or
     * {@code NaN}, the non-finite elements alone decide the result, so {@code (MAX, MAX, -Infinity)} gives
     * {@code -Infinity} in any order, where the JDK gives {@code NaN}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double total = DoubleStream.of(1.5, 2.3, 3.7, 4.2, 5.8).sum();   // returns 17.5
     *
     * DoubleStream.empty().sum();                                      // returns 0.0
     *
     * // NaN propagation: the result is NaN when any element is NaN
     * DoubleStream.of(1.0, Double.NaN, 3.0).sum();                     // returns NaN
     *
     * // Infinity handling
     * DoubleStream.of(1.0, Double.POSITIVE_INFINITY, 3.0).sum();       // returns Double.POSITIVE_INFINITY
     *
     * // Single element
     * double single = DoubleStream.of(42.0).sum();   // returns 42.0
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the sum of elements in this stream, or {@code 0.0} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract double sum() throws IllegalStateException;

    /**
     * Returns an OptionalDouble describing the arithmetic mean of elements of this stream,
     * or an empty optional if this stream is empty.
     *
     * <p>This is a terminal operation.
     *
     * <p>If any element is {@code NaN}, the result is {@code NaN} wrapped in a present
     * {@code OptionalDouble}. If the stream is empty, an empty {@code OptionalDouble} is returned.
     *
     * <p>The mean is computed with the same compensated (Kahan-Babuska) summation as {@link #sum()}.
     * Unlike the JDK, it is overflow-safe when every element is finite: once a value or the running sum reaches {@code 2^960} in magnitude, an exact total is used
     * instead, so
     * {@code DoubleStream.of(MAX, MAX).average()} is {@code Double.MAX_VALUE} (the JDK returns {@code Infinity})
     * and {@code DoubleStream.of(MAX, MAX, -MAX, -MAX).average()} is {@code 0.0} ({@code MAX} being
     * {@link Double#MAX_VALUE}). When non-finite elements are present, the non-finite elements alone decide the
     * result, because finite values cannot change an infinite or {@code NaN} total, so it does not depend on
     * encounter order: {@code (MAX, MAX, -Infinity)} and {@code (-Infinity, MAX, MAX)} both give
     * {@code -Infinity} (the JDK gives {@code NaN} for the first), while {@code (Infinity, -Infinity)} gives
     * {@code NaN}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.0, 2.0, 3.0, 4.0, 5.0).average();   // returns OptionalDouble[3.0]
     *
     * DoubleStream.of(10.5, 20.3, 30.8).average();          // returns OptionalDouble[20.533333...]
     *
     * DoubleStream.empty().average();                       // returns OptionalDouble.empty()
     *
     * // NaN propagation
     * DoubleStream.of(1.0, Double.NaN, 3.0).average();       // returns OptionalDouble[NaN]
     *
     * // Safe retrieval with default value
     * double avg = DoubleStream.of(98.5, 87.3).average().orElse(0.0);   // returns 92.9
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return an OptionalDouble containing the average of elements of this stream,
     *         or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalDouble average() throws IllegalStateException;

    /**
     * Returns a {@code DoubleSummaryStatistics} describing various summary data about the elements of this stream.
     * The statistics include count, sum, min, max, and average.
     *
     * <p>This is a terminal operation.
     *
     * <p>The result is a JDK {@link DoubleSummaryStatistics}: its sum is compensated, but with the JDK's own
     * algorithm and without the overflow-safe and non-finite handling of {@link #sum()}, and its
     * {@code getAverage()} is {@code getSum() / getCount()} without {@link #average()}'s overflow-safe fallback, so
     * for {@code DoubleStream.of(Double.MAX_VALUE, Double.MAX_VALUE)} it returns {@code Infinity} while
     * {@code average()} returns {@code Double.MAX_VALUE}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleSummaryStatistics stats = DoubleStream.of(1.5, 2.3, 3.7, 4.2, 5.8).summaryStatistics();
     * System.out.println("Count: " + stats.getCount());      // prints Count: 5
     * System.out.println("Sum: " + stats.getSum());          // prints Sum: 17.5
     * System.out.println("Min: " + stats.getMin());          // prints Min: 1.5
     * System.out.println("Max: " + stats.getMax());          // prints Max: 5.8
     * System.out.println("Average: " + stats.getAverage());  // prints Average: 3.5
     *
     * // Empty stream returns count=0, sum=0
     * DoubleSummaryStatistics emptyStats = DoubleStream.empty().summaryStatistics();
     * System.out.println(emptyStats.getCount());   // 0
     *
     * // NaN propagation in statistics
     * DoubleSummaryStatistics nanStats = DoubleStream.of(1.0, Double.NaN, 3.0).summaryStatistics();
     * System.out.println(nanStats.getAverage());   // prints NaN (NaN propagates into the statistics)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a {@code DoubleSummaryStatistics} describing various summary data about the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract DoubleSummaryStatistics summaryStatistics() throws IllegalStateException;

    /**
     * Returns a pair consisting of DoubleSummaryStatistics for the elements of this stream,
     * and an Optional containing a map of percentiles if the stream is not empty.
     * To calculate the percentiles of the elements in the stream, all elements will be loaded into memory and sorted (using parallel sort when this stream is parallel) if not already sorted.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Caution:</b> because every element is buffered into memory (and sorted) to compute the percentiles, this
     * operation is unsuitable for very large or unbounded streams and may exhaust available memory.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Pair<DoubleSummaryStatistics, Optional<Map<Percentage, Double>>> result =
     *       DoubleStream.of(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0)
     *             .summaryStatisticsAndPercentiles();
     *
     * DoubleSummaryStatistics stats = result.left();
     * System.out.println("Count: " + stats.getCount());      // 10
     * System.out.println("Average: " + stats.getAverage());  // 5.5
     *
     * result.right().ifPresent(percentiles -> {
     *     // Access percentile data if available
     *     percentiles.forEach((pct, val) ->
     *         System.out.println(pct + ": " + val));
     * });
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; buffers all elements in memory.
     *
     * @return a {@code Pair} containing the {@code DoubleSummaryStatistics} and an optional map of percentile values
     * @throws IllegalStateException if the stream is already closed
     */
    @ParallelSupported
    @TerminalOp
    public abstract Pair<DoubleSummaryStatistics, Optional<Map<Percentage, Double>>> summaryStatisticsAndPercentiles() throws IllegalStateException;

    /**
     * Merges this stream with another stream according to the provided {@code nextSelector} function.
     * The {@code nextSelector} determines which element to take next from the two streams.
     *
     * <p>The merge step runs sequentially, while preserving parallel mode if this stream is parallel.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two sorted streams in ascending order
     * DoubleStream.of(1.0, 3.0, 5.0, 7.0)
     *       .mergeWith(DoubleStream.of(2.0, 4.0, 6.0, 8.0),
     *                  (a, b) -> Double.compare(a, b) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *       .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0]
     *
     * // Merge with custom selection logic
     * DoubleStream.of(10.0, 20.0, 30.0)
     *       .mergeWith(DoubleStream.of(15.0, 25.0, 35.0),
     *                  (a, b) -> Math.abs(a) < Math.abs(b) ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *       .forEach(System.out::println);
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly sequential merge} (preserves parallel mode for downstream stages); does not buffer elements in memory.
     *
     * @param b the other stream to merge with this stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return the new merged stream
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream mergeWith(final DoubleStream b, final DoubleBiFunction<MergeResult> nextSelector)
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
     * DoubleStream.of(1.0, 2.0, 3.0)
     *             .zipWith(DoubleStream.of(10.0, 20.0, 30.0, 40.0),
     *                      (a, b) -> a + b)
     *             .toArray();   // returns [11.0, 22.0, 33.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the DoubleStream to be combined with the current DoubleStream. Must be {@code non-null}. Will be closed along with this stream.
     * @param zipFunction a DoubleBinaryOperator that determines the combination of elements in the combined DoubleStream.
     * @return a new DoubleStream that is the result of combining the current DoubleStream with the given DoubleStream
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     * @see #zipWith(DoubleStream, double, double, DoubleBinaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream zipWith(DoubleStream b, DoubleBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Zips this stream with two other streams using the provided zip function.
     * This is an intermediate operation that combines elements from three streams.
     *
     * <p>The resulting stream will have the length of the shortest of the three streams.
     * If any stream is longer, its remaining elements are ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.0, 2.0, 3.0)
     *             .zipWith(DoubleStream.of(10.0, 20.0), DoubleStream.of(100.0, 200.0),
     *                      (a, b, c) -> a + b + c)
     *             .toArray();   // returns [111.0, 222.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the second DoubleStream to be combined with the current DoubleStream. Will be closed along with this DoubleStream.
     * @param c the third DoubleStream to be combined with the current DoubleStream. Will be closed along with this DoubleStream.
     * @param zipFunction a DoubleTernaryOperator that determines the combination of elements in the combined DoubleStream.
     * @return a new DoubleStream that is the result of combining the current DoubleStream with the given DoubleStreams
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     * @see #zipWith(DoubleStream, DoubleStream, double, double, double, DoubleTernaryOperator)
     * @see #zipWith(DoubleStream, DoubleBinaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream zipWith(DoubleStream b, DoubleStream c, DoubleTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Zips this stream with the given stream using the provided zip function, with default values for missing elements.
     * This is an intermediate operation that combines elements from two streams pairwise.
     *
     * <p>The resulting stream will have the length of the longer of the two streams.
     * Default values are used when one stream runs out of elements before the other.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.0, 2.0, 3.0)
     *             .zipWith(DoubleStream.of(10.0), 0.0, 0.0, (a, b) -> a + b)
     *             .toArray();   // returns [11.0, 2.0, 3.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the DoubleStream to be combined with the current DoubleStream. Will be closed along with this DoubleStream.
     * @param valueForNoneA the default value to use for the current DoubleStream when it runs out of elements
     * @param valueForNoneB the default value to use for the given DoubleStream when it runs out of elements
     * @param zipFunction a DoubleBinaryOperator that determines the combination of elements in the combined DoubleStream.
     * @return a new DoubleStream that is the result of combining the current DoubleStream with the given DoubleStream
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream zipWith(DoubleStream b, double valueForNoneA, double valueForNoneB, DoubleBinaryOperator zipFunction)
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
     * DoubleStream.of(1.0, 2.0, 3.0)
     *             .zipWith(DoubleStream.of(10.0), DoubleStream.of(100.0),
     *                      0.0, 0.0, 0.0,
     *                      (a, b, c) -> a + b + c)
     *             .toArray();   // returns [111.0, 2.0, 3.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the second DoubleStream to be combined with the current DoubleStream. Will be closed along with this DoubleStream.
     * @param c the third DoubleStream to be combined with the current DoubleStream. Will be closed along with this DoubleStream.
     * @param valueForNoneA the default value to use for the current DoubleStream when it runs out of elements
     * @param valueForNoneB the default value to use for the second DoubleStream when it runs out of elements
     * @param valueForNoneC the default value to use for the third DoubleStream when it runs out of elements
     * @param zipFunction a DoubleTernaryOperator that determines the combination of elements in the combined DoubleStream.
     * @return a new DoubleStream that is the result of combining the current DoubleStream with the given DoubleStreams
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream zipWith(DoubleStream b, DoubleStream c, double valueForNoneA, double valueForNoneB, double valueForNoneC,
            DoubleTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a Stream consisting of the elements of this stream, each boxed to a Double.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert to Stream<Double> for use with object-based operations
     * Stream<Double> boxed = DoubleStream.of(1.0, 2.0, 3.0, 4.0, 5.0)
     *       .boxed();
     *
     * // Collect to List<Double>
     * List<Double> list = DoubleStream.of(10.5, 20.3, 30.7)
     *       .boxed()
     *       .collect(Collectors.toList());
     *
     * // Use with operations requiring objects
     * DoubleStream.of(1.5, 2.7, 3.2)
     *       .boxed()
     *       .forEach(d -> System.out.println("Value: " + d));
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a Stream consisting of the elements of this stream, each boxed to a Double
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<Double> boxed() throws IllegalStateException;

    /**
     * Converts this stream to a JDK {@code DoubleStream}.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert to JDK DoubleStream for compatibility
     * java.util.stream.DoubleStream jdkStream = DoubleStream.of(1.0, 2.0, 3.0, 4.0, 5.0)
     *       .toJdkStream();
     *
     * // Use JDK stream operations
     * double[] sorted = DoubleStream.of(5.0, 2.0, 8.0, 1.0)
     *       .toJdkStream()
     *       .sorted()
     *       .toArray();
     *
     * // Integrate with JDK stream APIs
     * java.util.DoubleSummaryStatistics stats = DoubleStream.of(10.5, 20.3, 30.7)
     *       .toJdkStream()
     *       .summaryStatistics();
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
     * @return a JDK {@code DoubleStream} consisting of the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @ParallelSupported
    @IntermediateOp
    public abstract java.util.stream.DoubleStream toJdkStream() throws IllegalStateException;

    /**
     * Transforms this stream using the provided transfer function that operates on the JDK stream representation.
     * This method provides a bridge to use JDK stream operations on this library's DoubleStream.
     * The function receives this stream as a JDK DoubleStream and returns a transformed JDK DoubleStream,
     * which is then converted back to this library's DoubleStream type.
     *
     * <p>This is useful when you need to leverage specific JDK DoubleStream operations that are not
     * directly available in this stream implementation, or when integrating with third-party libraries
     * that work with JDK streams.
     *
     * <p>This is an intermediate operation with immediate transformation (non-deferred).
     *
     * <p>The function receives a JDK stream with this stream's current execution mode. The result adopts
     * the execution mode of the JDK stream returned by the function; when both this stream and that JDK stream are
     * parallel, the result also keeps this stream's parallel settings (maximum thread count, split strategy and
     * executor). Closing the result also closes this stream.
     * If the transfer function throws, this stream is closed before the exception propagates.
     * If it returns {@code null}, this stream is closed and {@code NullPointerException} is thrown.
     *
     * <p>The JDK pipeline returned by {@code transfer} is never traversed in parallel, not even when it is parallel: the
     * result is built with {@link #from(java.util.stream.DoubleStream)}, which switches a parallel JDK pipeline to sequential,
     * so its stages (for example a {@code map} added by {@code transfer}) run one element at a time, on whichever thread
     * pulls the next element of the result, never in the JDK common pool. Only the operations added to the result
     * afterwards run in parallel.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(5.0, 1.0, 3.0, 4.0, 2.0)
     *     .transformViaJdkStream(jdkStream -> jdkStream.sorted())
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation. The transfer function is invoked immediately;
     * buffering and traversal behavior depend on the returned JDK pipeline.
     *
     * @param transfer the function to transform the JDK stream.
     * @return the transformed stream as a DoubleStream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code transfer} is {@code null}.
     * @throws NullPointerException if {@code transfer} returns {@code null}; this stream is closed
     * @see #transformViaJdkStream(Function, boolean)
     * @see #toJdkStream()
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public DoubleStream transformViaJdkStream(final Function<? super java.util.stream.DoubleStream, ? extends java.util.stream.DoubleStream> transfer)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(transfer, cs.transfer);

        return transformViaJdkStream(transfer, false);
    }

    /**
     * Transforms this stream using the provided transfer function that operates on the JDK stream representation.
     * This method provides a bridge to use JDK stream operations on this library's DoubleStream.
     * The function receives this stream as a JDK DoubleStream and returns a transformed JDK DoubleStream,
     * which is then converted back to this library's DoubleStream type.
     *
     * <p>This is useful when you need to leverage specific JDK DoubleStream operations that are not
     * directly available in this stream implementation.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Deferred vs Immediate Execution:</b>
     * <ul>
     *   <li>If {@code deferred = false}: The transfer function is applied immediately when this method is called</li>
     *   <li>If {@code deferred = true}: The transfer function is applied when the returned stream is first traversed (closing it before traversal closes this stream without invoking {@code transfer})</li>
     * </ul>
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
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(5.0, 1.0, 3.0, 4.0, 2.0)
     *     .transformViaJdkStream(jdkStream -> jdkStream.sorted())
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0]
     *
     * // Immediate transformation
     * DoubleStream.of(1.0, 2.0, 3.0)
     *     .transformViaJdkStream(jdkStream -> jdkStream.map(x -> x * 2), false)
     *     .toArray();   // returns [2.0, 4.0, 6.0]
     *
     * // Deferred transformation
     * DoubleStream.of(1.0, 2.0, 3.0)
     *     .transformViaJdkStream(jdkStream -> jdkStream.map(x -> x * 2), true)
     *     .toArray();   // returns [2.0, 4.0, 6.0]
     *
     * // Empty stream
     * DoubleStream.empty()
     *     .transformViaJdkStream(jdkStream -> jdkStream.sorted())
     *     .toArray();   // returns []
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation. The transfer function is invoked on first traversal (never by a close before it) when
     * {@code deferred} is {@code true}, and immediately otherwise; buffering and traversal behavior depend on the returned JDK pipeline.
     *
     * @param transfer the function to transform the JDK stream.
     * @param deferred if {@code true}, the transformation is deferred until the returned stream is first traversed (closing it before that closes this stream without invoking {@code transfer});
     *                 if {@code false}, the transformation is applied immediately
     * @return the transformed stream as a DoubleStream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code transfer} is {@code null}.
     * @throws NullPointerException if {@code transfer} returns {@code null}; this stream is closed
     * @see #transformViaJdkStream(Function)
     * @see #toJdkStream()
     * @see DoubleStream#defer(Supplier)
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public DoubleStream transformViaJdkStream(final Function<? super java.util.stream.DoubleStream, ? extends java.util.stream.DoubleStream> transfer,
            final boolean deferred) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(transfer, cs.transfer);

        if (deferred) {
            final Object lock = new Object();
            final DoubleStream[] initialized = new DoubleStream[1];
            final boolean[] closed = { false };

            // As Stream.transformViaJdkStream (review 2026-11-27): closing the result before it is traversed closes this stream
            // without invoking transfer, which would also fail if this stream had been closed first.
            @SuppressWarnings("resource") // the stream taken from initialized[0] is closed here
            final Runnable closeInitialized = () -> {
                final DoubleStream s;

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
            final DoubleIteratorEx iter = DoubleIteratorEx.deferEx(() -> {
                synchronized (lock) {
                    if (closed[0]) {
                        return DoubleIteratorEx.empty();
                    }
                }

                java.util.stream.DoubleStream jdkResult = null;
                DoubleStream s = null;
                final DoubleIteratorEx resultIter;

                try {
                    // deep review 2026-11-30 (round 12, D3): a null result is a NullPointerException (this stream is
                    // closed below, as on any failure of transfer), as Stream.transform. It used to be an empty stream.
                    jdkResult = N.requireNonNull(transfer.apply(toJdkStream()), "transfer returned null");
                    s = DoubleStream.from(jdkResult);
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
                    return DoubleIteratorEx.empty();
                }

                return resultIter;
            });

            return new IteratorDoubleStream(iter, false, mergeCloseHandlers(closeInitialized, closeHandlersForNewStream(), true));
        } else {
            // The transfer runs eagerly here, so a failure must close this stream (and its source) before propagating,
            // like transform/sps/psp; linkCloseToThisAfter does that and then links close on success.
            return linkCloseToThisAfter(() -> {
                // deep review 2026-11-30 (round 12, D3): a null result is a NullPointerException; see the deferred branch.
                final DoubleStream result = DoubleStream.from(N.requireNonNull(transfer.apply(toJdkStream()), "transfer returned null"));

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
     * try (DoubleStream stream = DoubleStream.of(1d, 2d, 3d)) {
     *     DoubleIterator iter = stream.iterator();
     *
     *     while (iter.hasNext()) {
     *         double value = iter.nextDouble();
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
    public DoubleIterator iterator() throws IllegalStateException {
        assertNotClosed();

        if (!isEmptyCloseHandlers(closeHandlers()) && logger.isWarnEnabled()) {
            logger.warn("Remember to close {} after iteration because it has close handlers", ClassUtil.getSimpleClassName(getClass()));
        }

        return iteratorEx();
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    abstract DoubleIteratorEx iteratorEx() throws IllegalStateException;

    // private static final DoubleStream EMPTY_STREAM = new ArrayDoubleStream(N.EMPTY_DOUBLE_ARRAY, true, null);

    /**
     * Returns an empty DoubleStream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream empty = DoubleStream.empty();
     * empty.count();   // returns 0
     *
     * // Use as default when no data available
     * DoubleStream stream = hasData ? DoubleStream.of(data) : DoubleStream.empty();
     * }</pre>
     *
     * @return an empty DoubleStream
     */
    public static DoubleStream empty() {
        return new ArrayDoubleStream(N.EMPTY_DOUBLE_ARRAY, true, null);
    }

    /**
     * Returns a DoubleStream that is lazily populated by an input supplier.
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
     * <p>The returned stream is sequential even when the supplied stream is parallel (unlike
     * {@link #from(java.util.stream.DoubleStream)}, the execution mode cannot be known before the supplier runs);
     * call {@code parallel()} on the returned stream to process its elements in parallel.
     *
     * <p><b>Implementation Note:</b> a supplier that returns the deferred stream itself fails with {@code IllegalStateException}
     * instead of {@code StackOverflowError}; a stream derived from the deferred stream (for example {@code self.map(f)}) is
     * not detected (see {@link Stream#defer(Supplier)}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Defer expensive computation until needed
     * DoubleStream deferred = DoubleStream.defer(() -> {
     *     // This code runs when the stream is consumed, not when it is only closed
     *     double[] expensiveData = loadDataFromDatabase();
     *     return DoubleStream.of(expensiveData);
     * });
     *
     * // Conditional stream creation
     * DoubleStream conditionalStream = DoubleStream.defer(() ->
     *     useCache ? DoubleStream.of(cachedData) : DoubleStream.of(freshData)
     * );
     * }</pre>
     *
     * @param supplier the supplier that provides the DoubleStream
     * @return a new DoubleStream supplied by the given supplier
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @see Stream#defer(Supplier)
     */
    public static DoubleStream defer(final Supplier<? extends DoubleStream> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        // deep review 2026-11-30 (round 6, primitive defer): as Stream.defer (round 5, S-11) - the close handler never
        // invokes the supplier. Closing an untraversed deferred stream (close(), or an ordinary limit(0).toArray()) used
        // to call the supplier only to close what it returned, and a failing supplier made close() throw.
        final DeferredSupplier<DoubleStream> deferred = deferredSupplier(supplier);

        final DoubleIteratorEx.DeferredIterator iter = DoubleIteratorEx.deferEx(() -> {
            final DoubleStream source = deferred.get(); // null also when the deferred stream is already closed

            return source == null ? DoubleIteratorEx.empty() : source.iteratorEx();
        });

        // deep review 2026-11-30 (round 6, primitive defer): as Stream.defer (round 5, S-12) - the handler also stops the
        // iterator, first, so that it is stopped even if closing the supplied stream fails. An iterator obtained before
        // close() went on delivering the elements of the closed supplied stream (or, first asked after the close, failed
        // with IllegalStateException); it now reports no further elements. Run-once: a derived stage reaches the handler
        // both through its inherited handlers and through the deferred stream's own close().
        final DoubleStream result = DoubleStream.of(iter).onClose(newCloseHandler((Runnable) () -> {
            iter.stop();
            deferred.closeSupplied();
        }));

        deferred.setDeferredStream(result);

        return result;
    }

    /**
     * Creates a DoubleStream from a java.util.stream.DoubleStream.
     * The resulting stream will have the same characteristics (sequential/parallel) as the input stream.
     * The input stream will be closed when the returned stream is closed.
     *
     * <p>A parallel java.util.stream.DoubleStream is switched to sequential when this method is called (the caller's
     * JDK stream is modified at call time, even if the returned DoubleStream is never consumed). The stages already
     * attached to the JDK pipeline therefore run on the thread that consumes the returned DoubleStream, not in the
     * JDK common pool; only the stages added to the returned DoubleStream afterwards are executed in parallel.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert JDK DoubleStream to this library's DoubleStream
     * java.util.stream.DoubleStream jdkStream = java.util.stream.DoubleStream.of(1.0, 2.0, 3.0);
     * DoubleStream stream = DoubleStream.from(jdkStream);
     *
     * // Use with JDK stream operations then convert
     * DoubleStream result = DoubleStream.from(
     *     java.util.stream.DoubleStream.iterate(1.0, d -> d * 2).limit(5)
     * );
     * }</pre>
     *
     * @param stream the java.util.stream.DoubleStream to convert
     * @return a new DoubleStream containing the same elements, or empty stream if input is null
     */
    public static DoubleStream from(final java.util.stream.DoubleStream stream) {
        if (stream == null) {
            return empty();
        }

        try {
            final boolean isParallel = stream.isParallel();
            // Force the backing JDK pipeline to sequential so .sequential(), count(), and toArray() never evaluate
            // upstream stages on ForkJoinPool.commonPool(); ParallelIteratorDoubleStream handles parallel dispatch.
            final java.util.stream.DoubleStream initialSeqStream = isParallel ? stream.sequential() : stream;

            final DoubleIteratorEx iterEx = new DoubleIteratorEx() {
                private java.util.stream.DoubleStream seqStream = initialSeqStream;
                private long pendingSkip = 0;
                private PrimitiveIterator.OfDouble iter = null;
                private boolean exhausted = false;

                private java.util.stream.DoubleStream consumeStreamForTerminal() {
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

                    if (iter.hasNext()) {
                        return true;
                    }

                    exhausted = true;
                    iter = null;
                    return false;
                }

                @Override
                public double nextDouble() throws NoSuchElementException {
                    if (exhausted) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    if (iter == null) {
                        iter = consumeStreamForTerminal().iterator();
                    }

                    return iter.nextDouble();
                }

                @Override
                public long count() {
                    if (exhausted) {
                        return 0;
                    }

                    if (iter == null) {
                        // deep review 2026-11-30 G30: exhausted only once the JDK call returns, as in Stream.from: a retry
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
                public double[] toArray() {
                    if (exhausted) {
                        return N.EMPTY_DOUBLE_ARRAY;
                    }

                    if (iter == null) {
                        // deep review 2026-11-30 G30: as count() above - a failed JDK toArray() is not reported as an
                        // empty result by a retry (toList() takes this path too).
                        final double[] ret = consumeStreamForTerminal().toArray();
                        exhausted = true;
                        return ret;
                    }

                    final double[] ret = super.toArray();
                    exhausted = true;
                    iter = null;
                    return ret;
                }

                @Override
                public DoubleList toList() {
                    if (exhausted) {
                        return new DoubleList();
                    }

                    if (iter == null) {
                        return DoubleList.of(toArray());
                    }

                    final DoubleList ret = super.toList();
                    exhausted = true;
                    iter = null;
                    return ret;
                }
            };

            final Collection<LocalRunnable> closeHandlers = mergeCloseHandlers(initialSeqStream::close, null);

            return isParallel
                    ? new ParallelIteratorDoubleStream(iterEx, false, checkMaxThreadNum(DEFAULT_MAX_THREAD_NUM, DEFAULT_ASYNC_EXECUTOR), DEFAULT_SPLIT_STRATEGY,
                            DEFAULT_ASYNC_EXECUTOR, false, closeHandlers)
                    : new IteratorDoubleStream(iterEx, false, closeHandlers);
        } catch (final Throwable e) {
            closeOpenedSource(stream, e);
            throw e;
        }
    }

    /**
     * Creates a DoubleStream containing the specified {@code nullable} Double element.
     * If the element is {@code null}, an empty stream is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Non-null value creates single element stream
     * DoubleStream.ofNullable(5.5).count();   // returns 1
     *
     * // Null value creates empty stream
     * DoubleStream.ofNullable(null).count();   // returns 0
     *
     * // Use when value might be null
     * Double value = getValue();   // returns null possibly
     * DoubleStream.ofNullable(value)
     *       .forEach(System.out::println);   // prints only if value is non-null
     * }</pre>
     *
     * @param e the {@code nullable} Double element
     * @return a DoubleStream containing the element if {@code non-null}, otherwise an empty stream
     */
    public static DoubleStream ofNullable(final Double e) {
        return e == null ? empty() : of(e);
    }

    /**
     * Creates a DoubleStream from the specified double array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from varargs
     * DoubleStream.of(1.5, 2.7, 3.2)
     *     .forEach(System.out::println);   // prints: 1.5, 2.7, 3.2
     *
     * // Create stream from array
     * double[] values = {10.5, 20.3, 30.1};
     * DoubleStream.of(values)
     *     .sum();   // returns 60.900000000000006 (binary floating-point, not exactly 60.9)
     *
     * // Empty array returns empty stream
     * DoubleStream.of()
     *     .count();   // returns 0
     * }</pre>
     *
     * @param a the double array
     * @return a DoubleStream containing the elements of the array, or empty stream if array is {@code null} or empty
     */
    public static DoubleStream of(final double... a) {
        return N.isEmpty(a) ? empty() : new ArrayDoubleStream(a);
    }

    /**
     * Creates a DoubleStream from a portion of the specified double array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] values = {1.0, 2.0, 3.0, 4.0, 5.0};
     *
     * // Stream middle elements (indices 1 to 3)
     * DoubleStream.of(values, 1, 4)
     *     .toArray();   // returns [2.0, 3.0, 4.0]
     *
     * // Stream from beginning
     * DoubleStream.of(values, 0, 3)
     *     .sum();   // returns 6.0 (1.0 + 2.0 + 3.0)
     *
     * // Empty range returns empty stream
     * DoubleStream.of(values, 2, 2)
     *     .count();   // returns 0
     * }</pre>
     *
     * @param a the double array
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return a DoubleStream containing the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than
     *         the array length, or {@code fromIndex} is greater than {@code toIndex}
     */
    public static DoubleStream of(final double[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : new ArrayDoubleStream(a, fromIndex, toIndex);
    }

    /**
     * Creates a DoubleStream from the specified Double array.
     * Null elements will be converted to 0.0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from Double array
     * Double[] values = {1.5, 2.7, 3.2};
     * DoubleStream.of(values)
     *     .forEach(System.out::println);   // prints: 1.5, 2.7, 3.2
     *
     * // Null elements converted to 0.0
     * Double[] withNulls = {1.5, null, 3.2};
     * DoubleStream.of(withNulls)
     *     .toArray();   // returns [1.5, 0.0, 3.2]
     *
     * // Sum ignoring null values (treated as 0.0)
     * Double[] prices = {10.5, null, 20.3};
     * DoubleStream.of(prices)
     *     .sum();   // returns 30.8
     * }</pre>
     *
     * @param a the Double array
     * @return a DoubleStream containing the unboxed elements of the array, or an empty stream if the array is {@code null} or empty
     */
    public static DoubleStream of(final Double[] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).mapToDouble(FD.unbox());
    }

    /**
     * Creates a DoubleStream from a portion of the specified Double array.
     * Null elements will be converted to 0.0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Double[] values = {1.0, 2.0, 3.0, 4.0, 5.0};
     *
     * // Stream middle elements
     * DoubleStream.of(values, 1, 4)
     *     .toArray();   // returns [2.0, 3.0, 4.0]
     *
     * // Handle null values in range
     * Double[] withNulls = {1.0, null, 3.0, null, 5.0};
     * DoubleStream.of(withNulls, 1, 4)
     *     .toArray();   // returns [0.0, 3.0, 0.0]
     * }</pre>
     *
     * @param a the Double array
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return a DoubleStream containing the unboxed elements from the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than
     *         the array length, or {@code fromIndex} is greater than {@code toIndex}
     */
    public static DoubleStream of(final Double[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : Stream.of(a, fromIndex, toIndex).mapToDouble(FD.unbox());
    }

    /**
     * Creates a DoubleStream from the specified Collection of Double.
     * Null elements will be converted to 0.0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from List
     * List<Double> values = Arrays.asList(1.5, 2.7, 3.2);
     * DoubleStream.of(values)
     *     .sum();   // returns 7.4
     *
     * // Handle null values in collection
     * List<Double> withNulls = Arrays.asList(1.5, null, 3.2);
     * DoubleStream.of(withNulls)
     *     .average()
     *     .getAsDouble();   // returns 1.566... (4.7 / 3)
     *
     * // Process Set of Double values
     * Set<Double> uniqueValues = new HashSet<>(Arrays.asList(1.0, 2.0, 3.0));
     * DoubleStream.of(uniqueValues)
     *     .max();   // returns OptionalDouble[3.0]
     * }</pre>
     *
     * @param c the Collection of Double
     * @return a DoubleStream containing the unboxed elements of the collection, or an empty stream if the collection is {@code null} or empty
     */
    public static DoubleStream of(final Collection<? extends Double> c) {
        return N.isEmpty(c) ? empty() : Stream.of(c).mapToDouble(FD.unbox());
    }

    /**
     * Creates a DoubleStream from the specified DoubleIterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from iterator
     * DoubleList list = DoubleList.of(1.5, 2.7, 3.2);
     * DoubleStream.of(list.iterator())
     *     .sum();   // returns 7.4
     *
     * // Custom iterator
     * DoubleIterator customIterator = new DoubleIterator() {
     *     private double value = 1.0;
     *     private int count = 0;
     *     public boolean hasNext() { return count < 5; }
     *     public double nextDouble() { count++; return value *= 2; }
     * };
     * DoubleStream.of(customIterator)
     *     .toArray();   // returns [2.0, 4.0, 8.0, 16.0, 32.0]
     * }</pre>
     *
     * @param iterator the {@link DoubleIterator} to source elements from (may be {@code null})
     * @return a DoubleStream over the elements from {@code iterator}, or an empty stream if {@code iterator} is {@code null}
     */
    public static DoubleStream of(final DoubleIterator iterator) {
        return iterator == null ? empty() : new IteratorDoubleStream(iterator);
    }

    /**
     * Creates a DoubleStream from the specified {@link DoubleBuffer}, reading elements
     * from the buffer's current {@link DoubleBuffer#position() position} (inclusive) to
     * its {@link DoubleBuffer#limit() limit} (exclusive). Returns an empty stream if
     * {@code buf} is {@code null}.
     *
     * <p>The window {@code [position, limit)} is fixed when this method is called. The elements are read from the
     * buffer when the stream is traversed (directly from its backing array when {@link DoubleBuffer#hasArray()} is
     * {@code true}, otherwise by absolute {@code get(int)} on a {@link DoubleBuffer#duplicate() duplicate} taken when this
     * method is called), so the stream is a live view of that window: a write to the buffer is seen by elements not
     * yet read. This method never changes the buffer's position or limit, and changing them afterwards (for example
     * with {@code limit(n)}, {@code flip()} or {@code clear()}) does not affect the stream, so the buffer remains
     * usable right away.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from DoubleBuffer
     * DoubleBuffer buffer = DoubleBuffer.wrap(new double[]{1.5, 2.7, 3.2, 4.9});
     * DoubleStream.of(buffer)
     *     .sum();   // returns 12.3
     *
     * // Stream from positioned buffer
     * DoubleBuffer positioned = DoubleBuffer.wrap(new double[]{1.0, 2.0, 3.0, 4.0, 5.0});
     * positioned.position(2);   // starts from index 2
     * DoubleStream.of(positioned)
     *     .toArray();   // returns [3.0, 4.0, 5.0]
     *
     * // Use with limited buffer
     * DoubleBuffer limited = DoubleBuffer.allocate(10);
     * limited.put(new double[]{1.5, 2.5, 3.5});
     * limited.flip();   // buffer becomes position 0, limit 3
     * DoubleStream.of(limited)
     *     .count();   // returns 3
     * }</pre>
     *
     * @param buf the DoubleBuffer (may be {@code null})
     * @return a DoubleStream over elements in {@code buf} from {@code position} (inclusive)
     *         to {@code limit} (exclusive), or an empty stream if {@code buf} is {@code null}
     */
    public static DoubleStream of(final DoubleBuffer buf) {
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
            return IntStream.empty().mapToDouble(i -> 0d);
        }

        // Read through a duplicate taken now: it shares the content (so the stream stays a live view) but has its own
        // position and limit, so a later limit(n)/flip()/clear() on the caller's buffer cannot shrink the window under
        // the stream - get(int) checks the CURRENT limit and would throw mid-traversal. The array path above is immune.
        final DoubleBuffer view = buf.duplicate();

        // Keep one run-once no-op close handler (not EMPTY_CLOSE_HANDLER, which counts as none) so iterator()'s close
        // warning and onClose()/close() behaviour stay consistent with the original range().map*(view::get) shape.
        final Collection<LocalRunnable> closeHandlers = mergeCloseHandlers(() -> {
            // the internal range stream's close(): nothing to release
        }, null);

        // Local class avoids capturing view/buf in synthetic final fields so the buffer is released on exhaustion.
        final class BufferIterator extends DoubleIteratorEx {
            private DoubleBuffer buffer;
            private int cursor;
            private final int toIndex;

            BufferIterator(final DoubleBuffer buffer) {
                this.buffer = buffer;
                this.cursor = buffer.position();
                this.toIndex = buffer.limit();
            }

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final double ret = buffer.get(cursor++);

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
            public double[] toArray() {
                if (cursor >= toIndex) {
                    return N.EMPTY_DOUBLE_ARRAY; // what the inherited toList().trimToSize().internalArray() returned
                }

                final double[] result = new double[toIndex - cursor];
                buffer.get(cursor, result);
                cursor = toIndex;
                buffer = null;
                return result;
            }

            @Override
            public DoubleList toList() {
                return DoubleList.of(toArray());
            }
        }

        return new IteratorDoubleStream(new BufferIterator(view), closeHandlers);
    }

    /**
     * Creates a DoubleStream from the specified OptionalDouble.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Stream from present OptionalDouble
     * OptionalDouble present = OptionalDouble.of(42.5);
     * DoubleStream.of(present)
     *     .sum();   // returns 42.5
     *
     * // Stream from empty OptionalDouble
     * OptionalDouble empty = OptionalDouble.empty();
     * DoubleStream.of(empty)
     *     .count();   // returns 0
     *
     * // Chain with other operations
     * OptionalDouble value = OptionalDouble.of(10.0);
     * DoubleStream.of(value)
     *     .map(d -> d * 2)
     *     .findFirst();   // returns OptionalDouble[20.0]
     * }</pre>
     *
     * @param optional the {@link OptionalDouble} (may be {@code null})
     * @return a single-element DoubleStream containing {@code optional.get()} if it is present,
     *         or an empty stream if {@code optional} is {@code null} or empty
     */
    public static DoubleStream of(final OptionalDouble optional) {
        return optional == null || optional.isEmpty() ? DoubleStream.empty() : DoubleStream.of(optional.get());
    }

    /**
     * Creates a DoubleStream from the specified java.util.OptionalDouble.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Stream from present java.util.OptionalDouble
     * java.util.OptionalDouble present = java.util.OptionalDouble.of(42.5);
     * DoubleStream.of(present)
     *     .sum();   // returns 42.5
     *
     * // Stream from empty java.util.OptionalDouble
     * java.util.OptionalDouble empty = java.util.OptionalDouble.empty();
     * DoubleStream.of(empty)
     *     .count();   // returns 0
     *
     * // Integration with JDK streams
     * java.util.OptionalDouble max = java.util.stream.DoubleStream.of(1.0, 2.0, 3.0).max();
     * DoubleStream.of(max)
     *     .findFirst();   // returns OptionalDouble[3.0]
     * }</pre>
     *
     * @param optional the {@link java.util.OptionalDouble} (may be {@code null})
     * @return a DoubleStream containing the value if present, otherwise an empty stream
     */
    public static DoubleStream of(final java.util.OptionalDouble optional) {
        return optional == null || optional.isEmpty() ? DoubleStream.empty() : DoubleStream.of(optional.getAsDouble());
    }

    private static final Function<double[][], DoubleStream> flattMapper = DoubleStream::flatten;

    /**
     * Flattens a two-dimensional double array into a single DoubleStream.
     * Elements are read row by row (horizontally).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Flatten 2D array horizontally (row by row)
     * double[][] matrix = {
     *     {1.0, 2.0, 3.0},
     *     {4.0, 5.0, 6.0},
     *     {7.0, 8.0, 9.0}
     * };
     * DoubleStream.flatten(matrix)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0]
     *
     * // Flatten jagged array
     * double[][] jagged = {
     *     {1.0, 2.0},
     *     {3.0, 4.0, 5.0},
     *     {6.0}
     * };
     * DoubleStream.flatten(jagged)
     *     .sum();   // returns 21.0
     * }</pre>
     *
     * @param a the two-dimensional double array; {@code null} rows are skipped
     * @return a DoubleStream containing all elements from the array
     */
    public static DoubleStream flatten(final double[][] a) {
        return N.isEmpty(a) ? empty() : concat(a);
    }

    /**
     * Flattens a two-dimensional double array into a single DoubleStream.
     * Elements can be read either horizontally (row by row) or vertically (column by column).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[][] matrix = {
     *     {1.0, 2.0, 3.0},
     *     {4.0, 5.0, 6.0},
     *     {7.0, 8.0, 9.0}
     * };
     *
     * // Flatten horizontally (row by row)
     * DoubleStream.flatten(matrix, false)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0]
     *
     * // Flatten vertically (column by column)
     * DoubleStream.flatten(matrix, true)
     *     .toArray();   // returns [1.0, 4.0, 7.0, 2.0, 5.0, 8.0, 3.0, 6.0, 9.0]
     *
     * // Vertical flattening with jagged array
     * double[][] jagged = {
     *     {1.0, 2.0, 3.0},
     *     {4.0, 5.0},
     *     {6.0}
     * };
     * DoubleStream.flatten(jagged, true)
     *     .toArray();   // returns [1.0, 4.0, 6.0, 2.0, 5.0, 3.0]
     * }</pre>
     *
     * @param a the two-dimensional double array; {@code null} rows are skipped
     * @param vertically if {@code true}, reads elements column by column; if {@code false}, reads row by row
     * @return a DoubleStream containing all elements from the array
     */
    public static DoubleStream flatten(final double[][] a, final boolean vertically) {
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

        for (final double[] e : a) {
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

        final DoubleIterator iter = new DoubleIteratorEx() {
            private int rowNum = 0;
            private int colNum = 0;
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                return cnt < count;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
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

            // The remaining size is known: fill an exactly sized list with the same nextDouble() calls instead of growing
            // one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public DoubleList toList() {
                final long remaining = count - cnt;

                if (remaining <= 0) {
                    return new DoubleList();
                }

                if (remaining > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                }

                final double[] result = new double[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    result[i] = nextDouble();
                }

                return DoubleList.of(result);
            }
        };

        return of(iter);
    }

    /**
     * Column-major iterator over a jagged {@code double[][]} (rows of different lengths, or {@code null} rows) holding
     * {@code count > 0} elements in total. It keeps the indices (in row order) of the rows that have an element in the
     * current column. A row that is too short for one column is too short for every later one, so it is dropped once
     * instead of being rescanned for every column: O(count + rows) in total instead of O(rows * longest row).
     */
    private static DoubleIterator flattenJaggedVertically(final double[][] a, final long count, final int nonEmptyRows) {
        return new DoubleIteratorEx() {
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
            public double nextDouble() throws NoSuchElementException {
                if (cnt >= count) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (activeIndex == activeCount) {
                    nextColumn();
                }

                final double ret = a[activeRows[activeIndex++]][colNum];

                if (++cnt == count) {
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

            // The remaining size is known: fill an exactly sized list with the same nextDouble() calls instead of growing
            // one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public DoubleList toList() {
                final long remaining = count - cnt;

                if (remaining <= 0) {
                    return new DoubleList();
                }

                if (remaining > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                }

                final double[] result = new double[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    result[i] = nextDouble();
                }

                return DoubleList.of(result);
            }
        };
    }

    /**
     * Flattens a two-dimensional double array into a single DoubleStream with alignment.
     * When arrays have different lengths, shorter arrays are padded with the specified value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[][] jagged = {
     *     {1.0, 2.0, 3.0},
     *     {4.0, 5.0},
     *     {6.0}
     * };
     *
     * // Flatten vertically with padding value 0.0
     * DoubleStream.flatten(jagged, 0.0, true)
     *     .toArray();   // returns [1.0, 4.0, 6.0, 2.0, 5.0, 0.0, 3.0, 0.0, 0.0]
     *
     * // Flatten horizontally with padding value -1.0
     * DoubleStream.flatten(jagged, -1.0, false)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, -1.0, 6.0, -1.0, -1.0]
     *
     * // Use NaN for missing values
     * DoubleStream.flatten(jagged, Double.NaN, true)
     *     .filter(d -> !Double.isNaN(d))
     *     .sum();   // returns 21.0
     * }</pre>
     *
     * @param a the two-dimensional double array; a {@code null} row is padded like an empty one
     * @param valueForAlignment the value to use for padding shorter arrays
     * @param vertically if {@code true}, reads elements column by column; if {@code false}, reads row by row
     * @return a DoubleStream containing all elements from the array with alignment
     */
    public static DoubleStream flatten(final double[][] a, final double valueForAlignment, final boolean vertically) {
        if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            // Sized from the rows at this call, like the vertical walk: a single row is taken here, as is.
            return of(a[0]);
        }

        long n = 0;
        int maxLen = 0;

        for (final double[] e : a) {
            n += N.len(e);
            maxLen = N.max(maxLen, N.len(e));
        }

        if (n == 0) {
            return empty();
        }

        final int rows = N.len(a);
        final int cols = maxLen;
        final long count = (long) rows * cols;
        DoubleIterator iter = null;

        if (vertically) {
            iter = new DoubleIteratorEx() {
                private int rowNum = 0;
                private int colNum = 0;
                private long cnt = 0;

                @Override
                public boolean hasNext() {
                    return cnt < count;
                }

                @Override
                public double nextDouble() throws NoSuchElementException {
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

                // The remaining size is known: fill an exactly sized list with the same nextDouble() calls instead of
                // growing one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
                @Override
                public DoubleList toList() {
                    final long remaining = count - cnt;

                    if (remaining <= 0) {
                        return new DoubleList();
                    }

                    if (remaining > Integer.MAX_VALUE - 8) {
                        throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                    }

                    final double[] result = new double[(int) remaining];

                    for (int i = 0; i < result.length; i++) {
                        result[i] = nextDouble();
                    }

                    return DoubleList.of(result);
                }
            };

        } else {
            iter = new DoubleIteratorEx() {
                private int rowNum = 0;
                private int colNum = 0;
                private long cnt = 0;

                @Override
                public boolean hasNext() {
                    return cnt < count;
                }

                @Override
                public double nextDouble() throws NoSuchElementException {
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
                public DoubleList toList() {
                    final long remaining = count - cnt;

                    if (remaining <= 0) {
                        return new DoubleList();
                    }

                    if (remaining > Integer.MAX_VALUE - 8) {
                        throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                    }

                    final double[] result = new double[(int) remaining];
                    final boolean fillPadding = Double.doubleToRawLongBits(valueForAlignment) != 0L;

                    if (colNum >= cols) {
                        colNum = 0;
                        rowNum++;
                    }

                    int pos = 0;
                    int r = rowNum;
                    int startCol = colNum;

                    while (r < rows) {
                        final double[] row = a[r++];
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

                    return DoubleList.of(result);
                }
            };
        }

        return of(iter);
    }

    /**
     * Flattens a three-dimensional double array into a single DoubleStream.
     * The array is flattened by first flattening each two-dimensional array, then concatenating the results.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Flatten 3D array
     * double[][][] cube = {
     *     {{1.0, 2.0}, {3.0, 4.0}},
     *     {{5.0, 6.0}, {7.0, 8.0}}
     * };
     * DoubleStream.flatten(cube)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0]
     *
     * // Flatten irregular 3D array
     * double[][][] irregular = {
     *     {{1.0}, {2.0, 3.0}},
     *     {{4.0, 5.0, 6.0}}
     * };
     * DoubleStream.flatten(irregular)
     *     .sum();   // returns 21.0
     * }</pre>
     *
     * @param a the three-dimensional double array; {@code null} sub-arrays and rows are skipped
     * @return a DoubleStream containing all elements from the array
     */
    public static DoubleStream flatten(final double[][][] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).flatMapToDouble(flattMapper);
    }

    /**
     * Creates a DoubleStream that repeats the specified element for the given number of times.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Repeat a value 5 times
     * DoubleStream.repeat(3.14, 5)
     *     .toArray();   // returns [3.14, 3.14, 3.14, 3.14, 3.14]
     *
     * // Create array of zeros
     * DoubleStream.repeat(0.0, 10)
     *     .sum();   // returns 0.0
     *
     * // Use in calculations
     * DoubleStream.repeat(2.5, 100)
     *     .limit(50)
     *     .sum();   // returns 125.0 (2.5 * 50)
     *
     * // Empty stream when n is 0
     * DoubleStream.repeat(1.0, 0)
     *     .count();   // returns 0
     * }</pre>
     *
     * @param element the element to repeat
     * @param n the number of times to repeat
     * @return a DoubleStream containing n copies of the element
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public static DoubleStream repeat(final double element, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return empty();
        } else if (n < 10) {
            return new ArrayDoubleStream(Array.repeat(element, (int) n), !Double.isNaN(element), null);
        }

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private long cnt = n;

            @Override
            public boolean hasNext() {
                return cnt > 0;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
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
             * @throws IllegalStateException if the number of remaining elements exceeds the maximum supported array length ({@code Integer.MAX_VALUE - 8}).
             */
            @Override
            public double[] toArray() throws IllegalStateException {
                if (cnt == 0) {
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                if (cnt > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + cnt);
                }

                final double[] result = new double[(int) cnt];

                if (Double.doubleToRawLongBits(element) != 0L) {
                    Arrays.fill(result, element);
                }

                cnt = 0;

                return result;
            }

            @Override
            public DoubleList toList() throws IllegalStateException {
                if (cnt <= 0) {
                    return new DoubleList();
                }

                return DoubleList.of(toArray());
            }
        }, !Double.isNaN(element), null);
    }

    /**
     * Creates an infinite DoubleStream of random double values between 0.0 (inclusive) and 1.0 (exclusive).
     *
     * <p><b>Source of randomness:</b> each value is drawn from
     * {@link java.util.concurrent.ThreadLocalRandom#current()} of the thread that pulls it, so the stream is fast
     * and does not contend across threads. The values are <b>not</b> cryptographically secure and cannot be
     * seeded; callers that need unpredictable values should use {@link java.security.SecureRandom} directly, and
     * callers that need a reproducible sequence can pass their own generator to {@link #generate(DoubleSupplier)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate 5 random doubles
     * DoubleStream.random()
     *     .limit(5)
     *     .toArray();   // returns array like [0.234, 0.789, 0.456, 0.123, 0.901]
     *
     * // Generate random values in range [10, 20)
     * DoubleStream.random()
     *     .map(d -> d * 10 + 10)
     *     .limit(5)
     *     .forEach(System.out::println);
     *
     * // Monte Carlo simulation - estimate pi
     * long insideCircle = DoubleStream.generate(() -> {
     *         double x = Math.random();
     *         double y = Math.random();
     *         return x * x + y * y;
     *     })
     *     .limit(10000)
     *     .filter(d -> d <= 1.0)
     *     .count();
     *
     * // Random statistics
     * DoubleSummaryStatistics stats = DoubleStream.random()
     *     .limit(1000)
     *     .summaryStatistics();
     * }</pre>
     *
     * @return an infinite DoubleStream of random double values
     */
    public static DoubleStream random() {
        return generate(() -> ThreadLocalRandom.current().nextDouble());
    }

    /**
     * Creates a DoubleStream that generates elements using the provided hasNext and next suppliers.
     * The stream continues as long as hasNext returns {@code true}.
     * After the {@code hasNext} supplier first returns {@code false}, the stream remains exhausted
     * and that supplier is not invoked again.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Iterate with external state
     * final double[] state = {1.0};
     * DoubleStream.iterate(() -> state[0] <= 5.0, () -> state[0]++)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0]
     *
     * // Generate Fibonacci-like sequence
     * final double[] fib = {0.0, 1.0};
     * DoubleStream.iterate(() -> fib[1] < 100, () -> {
     *     double next = fib[0] + fib[1];
     *     fib[0] = fib[1];
     *     fib[1] = next;
     *     return fib[0];
     * }).toArray();
     *
     * // Read from external source conditionally
     * final Iterator<Double> source = getDataSource();
     * DoubleStream.iterate(source::hasNext, () -> source.next())
     *     .sum();
     * }</pre>
     *
     * @param hasNext a BooleanSupplier that returns {@code true} if the iteration should continue
     * @param next a DoubleSupplier that provides the next double in the iteration
     * @return a DoubleStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code next} is {@code null}.
     * @see Stream#iterate(BooleanSupplier, Supplier)
     */
    public static DoubleStream iterate(final BooleanSupplier hasNext, final DoubleSupplier next) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(next, cs.next);

        return new IteratorDoubleStream(new DoubleIteratorEx() {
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
            public double nextDouble() throws NoSuchElementException {
                if (!hasNextVal && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;
                return next.getAsDouble();
            }
        });
    }

    /**
     * Creates a DoubleStream that starts with an initial value and generates subsequent values by applying a function.
     * The stream continues as long as hasNext returns {@code true}.
     * After the {@code hasNext} supplier first returns {@code false}, the stream remains exhausted
     * and that supplier is not invoked again.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate the first nine powers of 2 using an external termination condition
     * AtomicInteger remaining = new AtomicInteger(9);
     * DoubleStream.iterate(2.0, () -> remaining.getAndDecrement() > 0, d -> d * 2)
     *     .toArray();   // returns [2.0, 4.0, 8.0, 16.0, 32.0, 64.0, 128.0, 256.0, 512.0]
     *
     * // Countdown with external condition
     * final boolean[] shouldContinue = {true};
     * DoubleStream.iterate(10.0, () -> shouldContinue[0], d -> d - 1)
     *     .limit(5)
     *     .toArray();   // returns [10.0, 9.0, 8.0, 7.0, 6.0]
     *
     * // Generate sequence with dynamic termination
     * final AtomicInteger count = new AtomicInteger(0);
     * DoubleStream.iterate(1.0, () -> count.get() < 5, d -> {
     *     count.incrementAndGet();
     *     return d * 1.5;
     * }).sum();
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext a BooleanSupplier that returns {@code true} if the iteration should continue
     * @param f a function to apply to the previous element to generate the next element
     * @return a DoubleStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, BooleanSupplier, java.util.function.UnaryOperator)
     */
    public static DoubleStream iterate(final double init, final BooleanSupplier hasNext, final DoubleUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private double cur = 0;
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
            public double nextDouble() throws NoSuchElementException {
                if (!hasNextVal && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;

                if (isFirst) {
                    isFirst = false;
                    cur = init;
                } else {
                    cur = f.applyAsDouble(cur);
                }

                return cur;
            }
        });
    }

    /**
     * Creates a DoubleStream that starts with an initial value and generates subsequent values by applying a function.
     * The stream continues as long as the predicate test passes for the current value.
     * After the {@code hasNext} predicate first returns {@code false}, the stream remains exhausted
     * and neither {@code hasNext} nor {@code f} is invoked again.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate values while less than 100
     * DoubleStream.iterate(1.0, d -> d < 100, d -> d * 2)
     *     .toArray();   // returns [1.0, 2.0, 4.0, 8.0, 16.0, 32.0, 64.0]
     *
     * // Countdown from 10 to 1
     * DoubleStream.iterate(10.0, d -> d > 0, d -> d - 1)
     *     .sum();   // returns 55.0
     *
     * // Generate diminishing values
     * DoubleStream.iterate(1000.0, d -> d > 1.0, d -> d / 2)
     *     .toArray();   // returns [1000.0, 500.0, 250.0, 125.0, 62.5, 31.25, 15.625, 7.8125, 3.90625, 1.953125]
     *
     * // Geometric sequence with condition
     * DoubleStream.iterate(0.5, d -> d < 10.0, d -> d * 1.5)
     *     .forEach(System.out::println);
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext predicate to test the current value; stream continues while this returns true
     * @param f a function to apply to the previous element to generate the next element
     * @return a DoubleStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, java.util.function.Predicate, java.util.function.UnaryOperator)
     */
    public static DoubleStream iterate(final double init, final DoublePredicate hasNext, final DoubleUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private double cur = 0;
            private boolean isFirst = true;
            private boolean hasMore = true;
            private boolean hasNextVal = false;
            private double pending;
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
                            pending = f.applyAsDouble(cur);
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
            public double nextDouble() throws NoSuchElementException {
                if (!hasNextVal && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;
                return cur;
            }
        });
    }

    /**
     * Creates an infinite DoubleStream that starts with an initial value and generates subsequent values by applying a function.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate powers of 2 (infinite, use limit)
     * DoubleStream.iterate(1.0, d -> d * 2)
     *     .limit(10)
     *     .toArray();   // returns [1.0, 2.0, 4.0, 8.0, 16.0, 32.0, 64.0, 128.0, 256.0, 512.0]
     *
     * // Natural numbers starting from 1
     * DoubleStream.iterate(1.0, d -> d + 1)
     *     .limit(5)
     *     .sum();   // returns 15.0 (1+2+3+4+5)
     *
     * // Geometric sequence
     * DoubleStream.iterate(2.0, d -> d * 1.5)
     *     .limit(6)
     *     .toArray();   // returns [2.0, 3.0, 4.5, 6.75, 10.125, 15.1875]
     *
     * // Fibonacci-like sequence (single state)
     * DoubleStream.iterate(1.0, d -> d * 1.618) // uses golden ratio approximation
     *     .limit(10)
     *     .forEach(System.out::println);
     * }</pre>
     *
     * @param init the initial value
     * @param f a function to apply to the previous element to generate the next element
     * @return an infinite DoubleStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code f} is {@code null}.
     * @see Stream#iterate(Object, java.util.function.UnaryOperator)
     */
    public static DoubleStream iterate(final double init, final DoubleUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(f, cs.f);

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private double cur = 0;
            private boolean isFirst = true;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public double nextDouble() {
                if (isFirst) {
                    isFirst = false;
                    cur = init;
                } else {
                    cur = f.applyAsDouble(cur);
                }

                return cur;
            }
        });
    }

    /**
     * Creates an infinite DoubleStream that generates elements using the provided DoubleSupplier.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate constant values
     * DoubleStream.generate(() -> 42.0)
     *     .limit(5)
     *     .toArray();   // returns [42.0, 42.0, 42.0, 42.0, 42.0]
     *
     * // Generate random values
     * DoubleStream.generate(Math::random)
     *     .limit(5)
     *     .forEach(System.out::println);
     *
     * // Generate from external state
     * final AtomicInteger counter = new AtomicInteger(0);
     * DoubleStream.generate(() -> counter.incrementAndGet() * 1.5)
     *     .limit(5)
     *     .toArray();   // returns [1.5, 3.0, 4.5, 6.0, 7.5]
     *
     * // Generate timestamps
     * DoubleStream.generate(() -> System.currentTimeMillis() / 1000.0)
     *     .limit(3)
     *     .forEach(System.out::println);
     *
     * // Generate computed values
     * final Random rand = new Random(42);
     * DoubleStream.generate(() -> rand.nextGaussian() * 10 + 100)
     *     .limit(1000)
     *     .average();
     * }</pre>
     *
     * @param s the DoubleSupplier that provides the elements of the stream
     * @return an infinite DoubleStream generated by the given supplier
     * @throws IllegalArgumentException if {@code s} is {@code null}.
     * @see Stream#generate(Supplier)
     */
    public static DoubleStream generate(final DoubleSupplier s) throws IllegalArgumentException {
        N.checkArgNotNull(s, cs.s);

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public double nextDouble() {
                return s.getAsDouble();
            }
        });
    }

    /**
     * Concatenates multiple double arrays into a single DoubleStream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate multiple arrays
     * double[] arr1 = {1.0, 2.0};
     * double[] arr2 = {3.0, 4.0};
     * double[] arr3 = {5.0, 6.0};
     * DoubleStream.concat(arr1, arr2, arr3)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0]
     *
     * // Concatenate with empty arrays
     * DoubleStream.concat(new double[]{1.0}, new double[]{}, new double[]{2.0})
     *     .sum();   // returns 3.0
     *
     * // Concatenate many arrays
     * DoubleStream.concat(
     *     new double[]{1.0, 2.0},
     *     new double[]{3.0, 4.0},
     *     new double[]{5.0, 6.0}
     * ).average().getAsDouble();   // returns 3.5
     * }</pre>
     *
     * @param a the arrays of doubles to concatenate; {@code null} arrays are skipped
     * @return a DoubleStream containing all elements from the input arrays in order
     * @see Stream#concat(Object[][])
     */
    @SafeVarargs
    public static DoubleStream concat(final double[]... a) {
        // No of(a[0]) shortcut for a single row (review 2026-11-26): rows are read when they are traversed, as in
        // r148, so a row replaced in the outer array before traversal is the one returned.
        if (N.isEmpty(a)) {
            return empty();
        }

        return of(new DoubleIteratorEx() {
            private int rowIndex = 0;
            private double[] cur = null;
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
            public double nextDouble() throws NoSuchElementException {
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
            public double[] toArray() {
                long total = cur == null ? 0 : cur.length - cursor;

                for (int i = rowIndex; i < a.length; i++) {
                    total += N.len(a[i]);
                }

                if (total == 0) {
                    cur = null;
                    cursor = 0;
                    rowIndex = a.length;
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                if (total > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + total);
                }

                final double[] result = new double[(int) total];
                int pos = 0;

                if (cur != null && cursor < cur.length) {
                    final int len = cur.length - cursor;
                    System.arraycopy(cur, cursor, result, 0, len);
                    pos = len;
                }

                while (rowIndex < a.length) {
                    final double[] row = a[rowIndex++];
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
            public DoubleList toList() {
                return DoubleList.of(toArray());
            }
        });
    }

    /**
     * Concatenates multiple DoubleIterators into a single DoubleStream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate multiple iterators
     * DoubleIterator iter1 = DoubleIterator.of(1.0, 2.0);
     * DoubleIterator iter2 = DoubleIterator.of(3.0, 4.0);
     * DoubleIterator iter3 = DoubleIterator.of(5.0, 6.0);
     * DoubleStream.concat(iter1, iter2, iter3)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0]
     *
     * // Concatenate from different sources
     * DoubleList list = DoubleList.of(1.0, 2.0);
     * double[] array = {3.0, 4.0};
     * DoubleStream.concat(list.iterator(), DoubleIterator.of(array))
     *     .sum();   // returns 10.0
     * }</pre>
     *
     * @param a the DoubleIterators to concatenate; {@code null} iterators are skipped
     * @return a DoubleStream containing all elements from the input iterators in order
     * @see Stream#concat(Iterator[])
     */
    @SafeVarargs
    public static DoubleStream concat(final DoubleIterator... a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        return concatIterators(Array.asList(a));
    }

    /**
     * Concatenates multiple DoubleStreams into a single DoubleStream.
     * The input streams will be closed when the returned stream is closed.
     *
     * <p>As each input stream is exhausted during iteration, it is immediately closed before moving to the next stream
     * (the last one included). A failure thrown while closing an exhausted input
     * is thrown by the resulting stream's iteration, so a terminal operation ends there; a manual traversal that
     * catches it and continues goes on with the next input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate multiple streams
     * DoubleStream s1 = DoubleStream.of(1.0, 2.0);
     * DoubleStream s2 = DoubleStream.of(3.0, 4.0);
     * DoubleStream s3 = DoubleStream.of(5.0, 6.0);
     * DoubleStream.concat(s1, s2, s3)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0]
     *
     * // Combine filtered streams
     * DoubleStream positives = DoubleStream.of(1.0, 2.0, 3.0);
     * DoubleStream negatives = DoubleStream.of(-1.0, -2.0, -3.0);
     * DoubleStream.concat(positives, negatives)
     *     .sorted()
     *     .toArray();   // returns [-3.0, -2.0, -1.0, 1.0, 2.0, 3.0]
     *
     * // Concatenate with stream operations
     * DoubleStream.concat(
     *     DoubleStream.iterate(1.0, d -> d + 1).limit(3),
     *     DoubleStream.repeat(10.0, 3)
     * ).sum();   // returns 36.0
     * }</pre>
     *
     * @param a the DoubleStreams to concatenate; {@code null} elements are treated as empty streams
     * @return a DoubleStream containing all elements from the input streams in order
     * @see Stream#concat(Stream[])
     */
    @SafeVarargs
    public static DoubleStream concat(final DoubleStream... a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        return concat(Array.asList(a));
    }

    /**
     * Concatenates a list of double arrays into a single DoubleStream.
     *
     * <p>The list is not copied: it is read, while the stream is traversed, through an iterator obtained when this
     * method is called. It must therefore not be structurally modified between this call and the end of the traversal
     * (a change in between may fail the traversal with {@code ConcurrentModificationException}, or be seen by it: an
     * {@code ArrayList} cleared before the traversal gives an empty stream).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate list of arrays
     * List<double[]> arrays = Arrays.asList(
     *     new double[]{1.0, 2.0},
     *     new double[]{3.0, 4.0},
     *     new double[]{5.0, 6.0}
     * );
     * DoubleStream.concat(arrays)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0]
     *
     * // Dynamic array collection
     * List<double[]> dynamicArrays = new ArrayList<>();
     * dynamicArrays.add(new double[]{1.0, 2.0});
     * dynamicArrays.add(new double[]{3.0});
     * DoubleStream.concat(dynamicArrays)
     *     .sum();   // returns 6.0
     * }</pre>
     *
     * @param c the list of double arrays to concatenate; {@code null} arrays are skipped
     * @return a DoubleStream containing all elements from the input arrays in order
     * @see Stream#concat(Object[][])
     */
    @Beta
    public static DoubleStream concat(final List<double[]> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        return of(new DoubleIteratorEx() {
            private final Iterator<double[]> iter = c.iterator();
            private double[] cur;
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
            public double nextDouble() throws NoSuchElementException {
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
            public DoubleList toList() {
                DoubleList result = null;

                while (true) {
                    final int len = N.len(cur);

                    if (cursor < len) {
                        if (result == null && cursor > 0 && len - cursor >= 16 && len - cursor <= Integer.MAX_VALUE - 8) {
                            result = DoubleList.of(N.copyOfRange(cur, cursor, len));
                        } else {
                            if (result == null) {
                                result = new DoubleList();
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

                return result == null ? new DoubleList() : result;
            }
        });
    }

    /**
     * Concatenates a collection of DoubleStreams into a single DoubleStream.
     * The input streams will be closed when the returned stream is closed.
     * The collection's membership and encounter order are snapshotted when this method is called.
     *
     * <p>As each input stream is exhausted during iteration, it is immediately closed before moving to the next stream
     * (the last one included). A failure thrown while closing an exhausted input
     * is thrown by the resulting stream's iteration, so a terminal operation ends there; a manual traversal that
     * catches it and continues goes on with the next input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate collection of streams
     * List<DoubleStream> streams = Arrays.asList(
     *     DoubleStream.of(1.0, 2.0),
     *     DoubleStream.of(3.0, 4.0),
     *     DoubleStream.of(5.0, 6.0)
     * );
     * DoubleStream.concat(streams)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0]
     *
     * // Dynamic stream collection
     * List<DoubleStream> dynamicStreams = new ArrayList<>();
     * dynamicStreams.add(DoubleStream.of(1.0, 2.0, 3.0));
     * dynamicStreams.add(DoubleStream.of(10.0, 20.0));
     * DoubleStream.concat(dynamicStreams)
     *     .sum();   // returns 36.0
     * }</pre>
     *
     * @param streams the collection of DoubleStreams to concatenate; {@code null} elements are treated as empty streams
     * @return a DoubleStream containing all elements from the input streams in order
     * @see Stream#concat(Collection)
     */
    public static DoubleStream concat(final Collection<? extends DoubleStream> streams) {
        if (N.isEmpty(streams)) {
            return empty();
        }

        final List<? extends DoubleStream> sources = new ArrayList<>(streams);

        // deep review 2026-11-30 G30 (as IntStream, G21): a named local class instead of an anonymous one, so that
        // count()/toList() below can recognize the iterator of a nested concat (a.append(b).append(c) is
        // concat(concat(a, b), c)).
        final class ConcatIterator extends DoubleIteratorEx {
            private final ListIterator<? extends DoubleStream> iterators = sources.listIterator();
            private DoubleStream cur;
            private DoubleIterator iter;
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
                        final DoubleStream toClose = cur;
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
            public double nextDouble() throws NoSuchElementException {
                if (closed || (!hasNextVal && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;
                return iter.nextDouble();
            }

            // deep review 2026-11-30 G30 (as IntStream, G21): count() and toList() (which the inherited toArray() uses) take
            // the rest of an array-backed input in one step - an O(1) count or one array copy - instead of one
            // hasNext()/nextDouble() pair per element (measured about 5x faster for of(a).append(b).toArray() with two
            // arrays of 1M elements). Only two kinds of input are taken that way, because for them the result is exactly the
            // element-wise one: an array-backed stream, whose iterator runs no callback (so nothing can close this stream
            // in the middle of the step), and a nested concat without further stages, whose own count()/toList() follow
            // this same rule and which is closed, and so stopped, together with this stream. Every other input is still
            // read element by element, with the same hasNext()/nextDouble() calls as the inherited implementations.
            private boolean isBulkInput() {
                return cur instanceof ArrayDoubleStream || iter instanceof ConcatIterator;
            }

            @Override
            public long count() {
                long result = 0;

                while (hasNext()) {
                    if (isBulkInput()) {
                        hasNextVal = false;
                        result += iter.count();
                    } else {
                        nextDouble();
                        result++;
                    }
                }

                return result;
            }

            @Override
            public DoubleList toList() {
                DoubleList result = null;

                while (hasNext()) {
                    if (isBulkInput()) {
                        hasNextVal = false;
                        final double[] part = iter.toArray(); // a copy of the rest of the input, never the input's own array

                        if (result == null) {
                            result = DoubleList.of(part);
                        } else {
                            result.addAll(part);
                        }
                    } else {
                        if (result == null) {
                            result = new DoubleList();
                        }

                        result.add(nextDouble());
                    }
                }

                return result == null ? new DoubleList() : result;
            }

            @Override
            public void closeResource() {
                closed = true;
            }
        }

        final ConcatIterator concatIter = new ConcatIterator();

        return new IteratorDoubleStream(concatIter).onClose(concatIter::closeResource).onClose(newCloseHandler(sources));
    }

    /**
     * Concatenates a collection of DoubleIterators into a single DoubleStream.
     *
     * <p>The collection's membership and encounter order are snapshotted when this method is called, so later
     * changes to the collection are not seen by the returned stream. Snapshotting does not traverse the supplied
     * iterators or modify the supplied collection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate multiple iterators from a collection
     * List<DoubleIterator> iterators = Arrays.asList(
     *     DoubleIterator.of(1.0, 2.0),
     *     DoubleIterator.of(3.0, 4.0),
     *     DoubleIterator.of(5.0, 6.0)
     * );
     * DoubleStream.concatIterators(iterators)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0]
     *
     * // Combine iterators from different sources
     * List<DoubleIterator> mixed = new ArrayList<>();
     * mixed.add(DoubleList.of(1.5, 2.5).iterator());
     * mixed.add(DoubleIterator.of(new double[]{3.5, 4.5}));
     * DoubleStream.concatIterators(mixed)
     *     .sum();   // returns 12.0
     *
     * // Empty collection returns empty stream
     * DoubleStream.concatIterators(Collections.emptyList())
     *     .count();   // returns 0
     * }</pre>
     *
     * @param doubleIterators the collection of DoubleIterators to concatenate; {@code null} iterators are skipped
     * @return a DoubleStream containing all elements from the input iterators in order
     * @see Stream#concatIterators(Collection)
     * @see #concat(DoubleIterator...)
     */
    @Beta
    public static DoubleStream concatIterators(final Collection<? extends DoubleIterator> doubleIterators) {
        if (N.isEmpty(doubleIterators)) {
            return empty();
        }

        // Snapshot the collection now: it used to be iterated lazily, so a later change by the caller either
        // leaked into the stream or raised ConcurrentModificationException during traversal.
        final List<DoubleIterator> sources = new ArrayList<>(doubleIterators);

        if (sources.isEmpty()) {
            return empty();
        }

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private final ListIterator<DoubleIterator> iter = sources.listIterator();
            private DoubleIterator cur;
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
            public double nextDouble() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return cur.nextDouble();
            }
        });
    }

    /**
     * Zips two double arrays into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from two double arrays using a zip function.
     *
     * <p>The operation stops when either array runs out of values. No default values are used
     * for the shorter array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] a = {1.0, 2.0, 3.0};
     * double[] b = {4.0, 5.0, 6.0};
     * DoubleStream.zip(a, b, (x, y) -> x + y)
     *       .toDoubleList();   // returns [5.0, 7.0, 9.0]
     * }</pre>
     *
     * @param a the first double array ({@code null} is treated as empty)
     * @param b the second double array ({@code null} is treated as empty)
     * @param zipFunction the function to combine pairs of values from the arrays.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Object[], Object[], BiFunction)
     */
    public static DoubleStream zip(final double[] a, final double[] b, final DoubleBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) || N.isEmpty(b)) {
            return empty();
        }

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private final int len = N.min(N.len(a), N.len(b));
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return zipFunction.applyAsDouble(a[cursor], b[cursor++]);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextDouble() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public DoubleList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final double[] result = new double[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return DoubleList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextDouble();
                }

                return DoubleList.of(result);
            }
        });
    }

    /**
     * Zips three double arrays into a single stream until any of them runs out of values.
     * This is a static factory method that combines elements from three double arrays using a zip function.
     *
     * <p>The operation stops when any array runs out of values. No default values are used
     * for the shorter arrays.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] a = {1.0, 2.0, 3.0};
     * double[] b = {4.0, 5.0, 6.0};
     * double[] c = {7.0, 8.0, 9.0};
     * DoubleStream.zip(a, b, c, (x, y, z) -> x + y + z)
     *       .toDoubleList();   // returns [12.0, 15.0, 18.0]
     * }</pre>
     *
     * @param a the first double array ({@code null} is treated as empty)
     * @param b the second double array ({@code null} is treated as empty)
     * @param c the third double array ({@code null} is treated as empty)
     * @param zipFunction the function to combine triples of values from the arrays.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Object[], Object[], Object[], TriFunction)
     */
    public static DoubleStream zip(final double[] a, final double[] b, final double[] c, final DoubleTernaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) || N.isEmpty(b) || N.isEmpty(c)) {
            return empty();
        }

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private final int len = N.min(N.len(a), N.len(b), N.len(c));
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return zipFunction.applyAsDouble(a[cursor], b[cursor], c[cursor++]);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextDouble() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public DoubleList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final double[] result = new double[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return DoubleList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextDouble();
                }

                return DoubleList.of(result);
            }
        });
    }

    /**
     * Zips two double iterators into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from two double iterators using a zip function.
     *
     * <p>The operation stops when either iterator runs out of values. No default values are used
     * for the shorter iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iter1 = DoubleIterator.of(1.0, 2.0, 3.0);
     * DoubleIterator iter2 = DoubleIterator.of(4.0, 5.0, 6.0);
     * DoubleStream.zip(iter1, iter2, (x, y) -> x + y)
     *       .toDoubleList();   // returns [5.0, 7.0, 9.0]
     * }</pre>
     *
     * @param a the first double iterator ({@code null} is treated as empty)
     * @param b the second double iterator ({@code null} is treated as empty)
     * @param zipFunction the function to combine pairs of values from the iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Iterator, Iterator, BiFunction)
     */
    public static DoubleStream zip(final DoubleIterator a, final DoubleIterator b, final DoubleBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private final DoubleIterator iterA = a == null ? DoubleIterator.empty() : a;
            private final DoubleIterator iterB = b == null ? DoubleIterator.empty() : b;
            // Cache the hasNext() result and guard nextDouble() with it: without the guard, nextDouble() on an exhausted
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
            public double nextDouble() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return zipFunction.applyAsDouble(iterA.nextDouble(), iterB.nextDouble());
            }
        });
    }

    /**
     * Zips three double iterators into a single stream until any of them runs out of values.
     * This is a static factory method that combines elements from three double iterators using a zip function.
     *
     * <p>The operation stops when any iterator runs out of values. No default values are used
     * for the shorter iterators.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iter1 = DoubleIterator.of(1.0, 2.0, 3.0);
     * DoubleIterator iter2 = DoubleIterator.of(4.0, 5.0, 6.0);
     * DoubleIterator iter3 = DoubleIterator.of(7.0, 8.0, 9.0);
     * DoubleStream.zip(iter1, iter2, iter3, (x, y, z) -> x + y + z)
     *       .toDoubleList();   // returns [12.0, 15.0, 18.0]
     * }</pre>
     *
     * @param a the first double iterator ({@code null} is treated as empty)
     * @param b the second double iterator ({@code null} is treated as empty)
     * @param c the third double iterator ({@code null} is treated as empty)
     * @param zipFunction the function to combine triples of values from the iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Iterator, Iterator, Iterator, TriFunction)
     */
    public static DoubleStream zip(final DoubleIterator a, final DoubleIterator b, final DoubleIterator c, final DoubleTernaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private final DoubleIterator iterA = a == null ? DoubleIterator.empty() : a;
            private final DoubleIterator iterB = b == null ? DoubleIterator.empty() : b;
            private final DoubleIterator iterC = c == null ? DoubleIterator.empty() : c;
            // Cache the hasNext() result and guard nextDouble() with it: without the guard, nextDouble() on an exhausted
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
            public double nextDouble() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return zipFunction.applyAsDouble(iterA.nextDouble(), iterB.nextDouble(), iterC.nextDouble());
            }
        });
    }

    /**
     * Zips two double streams into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from two double streams using a zip function.
     *
     * <p>The operation stops when either stream runs out of values. No default values are used
     * for the shorter stream. The input streams will be closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream stream1 = DoubleStream.of(1.0, 2.0, 3.0);
     * DoubleStream stream2 = DoubleStream.of(4.0, 5.0, 6.0);
     * DoubleStream.zip(stream1, stream2, (x, y) -> x + y)
     *       .toDoubleList();   // returns [5.0, 7.0, 9.0]
     * }</pre>
     *
     * @param a the first double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param zipFunction the function to combine pairs of values from the streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see Stream#zip(Stream, Stream, BiFunction)
     */
    public static DoubleStream zip(final DoubleStream a, final DoubleStream b, final DoubleBinaryOperator zipFunction)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b), (ia, ib) -> zip(ia, ib, zipFunction).onClose(newCloseHandler(a, b)));
    }

    /**
     * Zips three double streams into a single stream until any of them runs out of values.
     * This is a static factory method that combines elements from three double streams using a zip function.
     *
     * <p>The operation stops when any stream runs out of values. No default values are used
     * for the shorter streams. The input streams will be closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream stream1 = DoubleStream.of(1.0, 2.0, 3.0);
     * DoubleStream stream2 = DoubleStream.of(4.0, 5.0, 6.0);
     * DoubleStream stream3 = DoubleStream.of(7.0, 8.0, 9.0);
     * DoubleStream.zip(stream1, stream2, stream3, (x, y, z) -> x + y + z)
     *       .toDoubleList();   // returns [12.0, 15.0, 18.0]
     * }</pre>
     *
     * @param a the first double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param c the third double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param zipFunction the function to combine triples of values from the streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Stream, Stream, Stream, TriFunction)
     */
    public static DoubleStream zip(final DoubleStream a, final DoubleStream b, final DoubleStream c, final DoubleTernaryOperator zipFunction)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, c, () -> iterate(a), () -> iterate(b), () -> iterate(c),
                (ia, ib, ic) -> zip(ia, ib, ic, zipFunction).onClose(newCloseHandler(Array.asList(a, b, c))));
    }

    /**
     * Zips multiple double streams into a single stream until any of them runs out of values.
     * This is a static factory method that combines elements from multiple double streams using a zip function.
     *
     * <p>The operation stops when any stream runs out of values. No default values are used
     * for the shorter streams. The input streams will be closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream stream1 = DoubleStream.of(1.0, 2.0);
     * DoubleStream stream2 = DoubleStream.of(3.0, 4.0);
     * DoubleStream stream3 = DoubleStream.of(5.0, 6.0);
     * DoubleStream.zip(Arrays.asList(stream1, stream2, stream3),
     *       values -> values[0] + values[1] + values[2])
     *       .toDoubleList();   // returns [9.0, 12.0]
     * }</pre>
     *
     * <p><b>Note:</b> This overload boxes each combined value: {@code zipFunction} returns a boxed
     * {@link Double} which is then unboxed back to {@code double}. For performance-critical paths prefer
     * the typed two-stream / three-stream overloads (which use {@link DoubleBinaryOperator} /
     * {@link DoubleTernaryOperator} and avoid boxing).
     *
     * @param streams the collection of double streams to zip; its contents are snapshotted, and {@code null} streams are treated as empty
     * @param zipFunction the function to combine values from all the streams; it must not return {@code null}
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Collection, DoubleNFunction)
     */
    public static DoubleStream zip(final Collection<? extends DoubleStream> streams, final DoubleNFunction<Double> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        //noinspection resource
        return Stream.zip(streams, zipFunction).mapToDouble(UNBOX_ZIP_RESULT);
    }

    /**
     * Zips two double arrays into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from two double arrays using a zip function,
     * with default values for arrays that run out of values early.
     *
     * <p>The operation continues until all arrays are exhausted. When an array runs out of values,
     * the corresponding default value is used for the remaining iterations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] a = {1.0, 2.0};
     * double[] b = {3.0, 4.0, 5.0};
     * DoubleStream.zip(a, b, 0.0, 0.0, (x, y) -> x + y)
     *       .toDoubleList();   // returns [4.0, 6.0, 5.0]
     * }</pre>
     *
     * <p>A pair on which {@code zipFunction} throws is consumed: a retried {@code next()} returns the following pair.
     *
     * @param a the first double array ({@code null} is treated as empty)
     * @param b the second double array ({@code null} is treated as empty)
     * @param valueForNoneA the default value to use when array a runs out of values
     * @param valueForNoneB the default value to use when array b runs out of values
     * @param zipFunction the function to combine pairs of values from the arrays.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Object[], Object[], Object, Object, BiFunction)
     */
    public static DoubleStream zip(final double[] a, final double[] b, final double valueForNoneA, final double valueForNoneB,
            final DoubleBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) && N.isEmpty(b)) {
            return empty();
        }

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private final int aLen = N.len(a), bLen = N.len(b), len = N.max(aLen, bLen);
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-12-04 coordinator (from G21): the cursor moves first, so a pair on which zipFunction
                // throws is dropped, as in every other zip of Stream and Seq (it used to be retried by the next call).
                final int idx = cursor++;

                return zipFunction.applyAsDouble(idx < aLen ? a[idx] : valueForNoneA, idx < bLen ? b[idx] : valueForNoneB);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextDouble() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public DoubleList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final double[] result = new double[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return DoubleList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextDouble();
                }

                return DoubleList.of(result);
            }
        });
    }

    /**
     * Zips three double arrays into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from three double arrays using a zip function,
     * with default values for arrays that run out of values early.
     *
     * <p>The operation continues until all arrays are exhausted. When an array runs out of values,
     * the corresponding default value is used for the remaining iterations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] a = {1.0, 2.0};
     * double[] b = {3.0, 4.0, 5.0};
     * double[] c = {6.0, 7.0, 8.0, 9.0};
     * DoubleStream.zip(a, b, c, 0.0, 0.0, 0.0, (x, y, z) -> x + y + z)
     *       .toDoubleList();   // returns [10.0, 13.0, 13.0, 9.0]
     * }</pre>
     *
     * <p>A triple on which {@code zipFunction} throws is consumed: a retried {@code next()} returns the following triple.
     *
     * @param a the first double array ({@code null} is treated as empty)
     * @param b the second double array ({@code null} is treated as empty)
     * @param c the third double array ({@code null} is treated as empty)
     * @param valueForNoneA the default value to use when array a runs out of values
     * @param valueForNoneB the default value to use when array b runs out of values
     * @param valueForNoneC the default value to use when array c runs out of values
     * @param zipFunction the function to combine triples of values from the arrays.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Object[], Object[], Object[], Object, Object, Object, TriFunction)
     */
    public static DoubleStream zip(final double[] a, final double[] b, final double[] c, final double valueForNoneA, final double valueForNoneB,
            final double valueForNoneC, final DoubleTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) && N.isEmpty(b) && N.isEmpty(c)) {
            return empty();
        }

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private final int aLen = N.len(a), bLen = N.len(b), cLen = N.len(c), len = N.max(aLen, bLen, cLen);
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-12-04 coordinator (from G21): the cursor moves first, so a triple on which zipFunction
                // throws is dropped, as in every other zip of Stream and Seq (it used to be retried by the next call).
                final int idx = cursor++;

                return zipFunction.applyAsDouble(idx < aLen ? a[idx] : valueForNoneA, idx < bLen ? b[idx] : valueForNoneB, idx < cLen ? c[idx] : valueForNoneC);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextDouble() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public DoubleList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final double[] result = new double[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return DoubleList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextDouble();
                }

                return DoubleList.of(result);
            }
        });
    }

    /**
     * Zips two double iterators into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from two double iterators using a zip function,
     * with default values for iterators that run out of values early.
     *
     * <p>The operation continues until all iterators are exhausted. When an iterator runs out of values,
     * the corresponding default value is used for the remaining iterations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iter1 = DoubleIterator.of(1.0, 2.0);
     * DoubleIterator iter2 = DoubleIterator.of(3.0, 4.0, 5.0);
     * DoubleStream.zip(iter1, iter2, 0.0, 0.0, (x, y) -> x + y)
     *       .toDoubleList();   // returns [4.0, 6.0, 5.0]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current pair are kept: the next call completes that pair from the failed input on,
     * so no element is lost and the later pairs are not shifted.</p>
     *
     * @param a the first double iterator ({@code null} is treated as empty)
     * @param b the second double iterator ({@code null} is treated as empty)
     * @param valueForNoneA the default value to use when iterator a runs out of values
     * @param valueForNoneB the default value to use when iterator b runs out of values
     * @param zipFunction the function to combine pairs of values from the iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Iterator, Iterator, Object, Object, BiFunction)
     */
    public static DoubleStream zip(final DoubleIterator a, final DoubleIterator b, final double valueForNoneA, final double valueForNoneB,
            final DoubleBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private DoubleIterator iterA = a == null ? DoubleIterator.empty() : a; // not final: see pushBackA
            private final DoubleIterator iterB = b == null ? DoubleIterator.empty() : b;

            @Override
            public boolean hasNext() {
                return iterA.hasNext() || iterB.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                // deep review 2026-11-30 (round 8, Z-1): the inputs are asked and read in the r169 order (iterA, then
                // iterB). If iterB fails after iterA was read, that element is pushed back in front of iterA
                // (pushBackA) and the exception is passed on: the next call reads it again, asks iterB again and so
                // completes the interrupted pair, so no element is lost and the later pairs are not shifted (the result
                // after a retry is that of Seq.zip). The normal path is the r169 code: a try/catch costs nothing until
                // something throws, whereas a per-tuple test of an "interrupted" field measured up to +20% per tuple in
                // the N-ary zip. An element whose next() failed counts as not read, and the number of hasNext() calls
                // is unchanged.
                if (iterA.hasNext()) {
                    final double nextA = iterA.nextDouble();
                    final double nextB;

                    try {
                        nextB = iterB.hasNext() ? iterB.nextDouble() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        throw e;
                    }

                    return zipFunction.applyAsDouble(nextA, nextB);
                } else if (iterB.hasNext()) {
                    return zipFunction.applyAsDouble(valueForNoneA, iterB.nextDouble());
                } else {
                    // All inputs exhausted: this branch used to delegate to the last iterator's nextDouble(), so the
                    // outcome depended on that iterator instead of always being NoSuchElementException.
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
            }

            // Puts the element read from iterA for a pair that a failure of iterB interrupted back in front of iterA:
            // the next call reads it again.
            private void pushBackA(final double element) {
                final DoubleIterator input = iterA;

                iterA = new DoubleIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public double nextDouble() {
                        iterA = input;
                        return element;
                    }
                };
            }
        });
    }

    /**
     * Zips three double iterators into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from three double iterators using a zip function,
     * with default values for iterators that run out of values early.
     *
     * <p>The operation continues until all iterators are exhausted. When an iterator runs out of values,
     * the corresponding default value is used for the remaining iterations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iter1 = DoubleIterator.of(1.0, 2.0);
     * DoubleIterator iter2 = DoubleIterator.of(3.0, 4.0, 5.0);
     * DoubleIterator iter3 = DoubleIterator.of(6.0, 7.0, 8.0, 9.0);
     * DoubleStream.zip(iter1, iter2, iter3, 0.0, 0.0, 0.0, (x, y, z) -> x + y + z)
     *       .toDoubleList();   // returns [10.0, 13.0, 13.0, 9.0]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current triple are kept: the next call completes that triple from the failed input
     * on, so no element is lost and the later triples are not shifted.</p>
     *
     * @param a the first double iterator ({@code null} is treated as empty)
     * @param b the second double iterator ({@code null} is treated as empty)
     * @param c the third double iterator ({@code null} is treated as empty)
     * @param valueForNoneA the default value to use when iterator a runs out of values
     * @param valueForNoneB the default value to use when iterator b runs out of values
     * @param valueForNoneC the default value to use when iterator c runs out of values
     * @param zipFunction the function to combine triples of values from the iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Iterator, Iterator, Iterator, Object, Object, Object, TriFunction)
     */
    public static DoubleStream zip(final DoubleIterator a, final DoubleIterator b, final DoubleIterator c, final double valueForNoneA,
            final double valueForNoneB, final double valueForNoneC, final DoubleTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private DoubleIterator iterA = a == null ? DoubleIterator.empty() : a; // not final: see pushBackA
            private DoubleIterator iterB = b == null ? DoubleIterator.empty() : b; // not final: see pushBackB
            private final DoubleIterator iterC = c == null ? DoubleIterator.empty() : c;

            @Override
            public boolean hasNext() {
                return iterA.hasNext() || iterB.hasNext() || iterC.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                // deep review 2026-11-30 (round 8, Z-1): the inputs are asked and read in the r169 order (iterA, iterB,
                // iterC). If a later input fails after earlier ones were read, their elements are pushed back in front
                // of their inputs (pushBackA, pushBackB) and the exception is passed on: the next call reads them
                // again, asks the failed input again and so completes the interrupted triple, so no element is lost and
                // the later triples are not shifted (the result after a retry is that of Seq.zip). The normal path is
                // the r169 code: a try/catch costs nothing until something throws, whereas a per-tuple test of an
                // "interrupted" field measured up to +20% per tuple in the N-ary zip. An element whose next() failed
                // counts as not read, and the number of hasNext() calls is unchanged.
                if (iterA.hasNext()) {
                    final double nextA = iterA.nextDouble();
                    final double nextB;

                    try {
                        nextB = iterB.hasNext() ? iterB.nextDouble() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        throw e;
                    }

                    final double nextC;

                    try {
                        nextC = iterC.hasNext() ? iterC.nextDouble() : valueForNoneC;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        pushBackB(nextB);
                        throw e;
                    }

                    return zipFunction.applyAsDouble(nextA, nextB, nextC);
                } else if (iterB.hasNext()) {
                    final double nextB = iterB.nextDouble();
                    final double nextC;

                    try {
                        nextC = iterC.hasNext() ? iterC.nextDouble() : valueForNoneC;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackB(nextB);
                        throw e;
                    }

                    return zipFunction.applyAsDouble(valueForNoneA, nextB, nextC);
                } else if (iterC.hasNext()) {
                    return zipFunction.applyAsDouble(valueForNoneA, valueForNoneB, iterC.nextDouble());
                } else {
                    // All inputs exhausted: this branch used to delegate to the last iterator's nextDouble(), so the
                    // outcome depended on that iterator instead of always being NoSuchElementException.
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
            }

            // Puts the element read from iterA for a triple that a failure of iterB or iterC interrupted back in front of iterA:
            // the next call reads it again.
            private void pushBackA(final double element) {
                final DoubleIterator input = iterA;

                iterA = new DoubleIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public double nextDouble() {
                        iterA = input;
                        return element;
                    }
                };
            }

            // Puts the element read from iterB for a triple that a failure of iterC interrupted back in front of iterB:
            // the next call reads it again.
            private void pushBackB(final double element) {
                final DoubleIterator input = iterB;

                iterB = new DoubleIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public double nextDouble() {
                        iterB = input;
                        return element;
                    }
                };
            }
        });
    }

    /**
     * Zips two double streams into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from two double streams using a zip function,
     * with default values for streams that run out of values early.
     *
     * <p>The operation continues until all streams are exhausted. When a stream runs out of values,
     * the corresponding default value is used for the remaining iterations. The input streams will be closed
     * when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream stream1 = DoubleStream.of(1.0, 2.0);
     * DoubleStream stream2 = DoubleStream.of(3.0, 4.0, 5.0);
     * DoubleStream.zip(stream1, stream2, 0.0, 0.0, (x, y) -> x + y)
     *       .toDoubleList();   // returns [4.0, 6.0, 5.0]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current pair are kept: the next call completes that pair from the failed input on,
     * so no element is lost and the later pairs are not shifted.</p>
     *
     * @param a the first double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param valueForNoneA the default value to use when stream a runs out of values
     * @param valueForNoneB the default value to use when stream b runs out of values
     * @param zipFunction the function to combine pairs of values from the streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see Stream#zip(Stream, Stream, Object, Object, BiFunction)
     */
    public static DoubleStream zip(final DoubleStream a, final DoubleStream b, final double valueForNoneA, final double valueForNoneB,
            final DoubleBinaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b),
                (ia, ib) -> zip(ia, ib, valueForNoneA, valueForNoneB, zipFunction).onClose(newCloseHandler(a, b)));
    }

    /**
     * Zips three double streams into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from three double streams using a zip function,
     * with default values for streams that run out of values early.
     *
     * <p>The operation continues until all streams are exhausted. When a stream runs out of values,
     * the corresponding default value is used for the remaining iterations. The input streams will be closed
     * when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream stream1 = DoubleStream.of(1.0, 2.0);
     * DoubleStream stream2 = DoubleStream.of(3.0, 4.0, 5.0);
     * DoubleStream stream3 = DoubleStream.of(6.0, 7.0, 8.0, 9.0);
     * DoubleStream.zip(stream1, stream2, stream3, 0.0, 0.0, 0.0, (x, y, z) -> x + y + z)
     *       .toDoubleList();   // returns [10.0, 13.0, 13.0, 9.0]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current triple are kept: the next call completes that triple from the failed input
     * on, so no element is lost and the later triples are not shifted.</p>
     *
     * @param a the first double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param c the third double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param valueForNoneA the default value to use when stream a runs out of values
     * @param valueForNoneB the default value to use when stream b runs out of values
     * @param valueForNoneC the default value to use when stream c runs out of values
     * @param zipFunction the function to combine triples of values from the streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Stream, Stream, Stream, Object, Object, Object, TriFunction)
     */
    public static DoubleStream zip(final DoubleStream a, final DoubleStream b, final DoubleStream c, final double valueForNoneA, final double valueForNoneB,
            final double valueForNoneC, final DoubleTernaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, c, () -> iterate(a), () -> iterate(b), () -> iterate(c),
                (ia, ib, ic) -> zip(ia, ib, ic, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction).onClose(newCloseHandler(Array.asList(a, b, c))));
    }

    /**
     * Zips multiple double streams into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from multiple double streams using a zip function,
     * with default values for streams that run out of values early.
     *
     * <p>The operation continues until all streams are exhausted. When a stream runs out of values,
     * the corresponding default value from the valuesForNone array is used for the remaining iterations.
     * The input streams will be closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream stream1 = DoubleStream.of(1.0, 2.0);
     * DoubleStream stream2 = DoubleStream.of(3.0, 4.0, 5.0);
     * DoubleStream stream3 = DoubleStream.of(6.0, 7.0, 8.0, 9.0);
     * double[] defaults = {0.0, 0.0, 0.0};
     * DoubleStream.zip(Arrays.asList(stream1, stream2, stream3), defaults,
     *       values -> values[0] + values[1] + values[2])
     *       .toDoubleList();   // returns [10.0, 13.0, 13.0, 9.0]
     * }</pre>
     *
     * <p><b>Note:</b> This overload boxes each combined value: {@code zipFunction} returns a boxed
     * {@link Double} which is then unboxed back to {@code double}. For performance-critical paths prefer
     * the typed two-stream / three-stream overloads (which use {@link DoubleBinaryOperator} /
     * {@link DoubleTernaryOperator} and avoid boxing).
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current tuple are kept: the next call completes that tuple from the failed input
     * on, so no element is lost and the later tuples are not shifted.</p>
     *
     * @param streams the collection of double streams to zip; its contents are snapshotted, and {@code null} streams are treated as empty
     * @param valuesForNone the array of default values to use when streams run out of values; its size must match the size of
     *        {@code streams}. It is copied when this method is called; later changes to it are not seen
     * @param zipFunction the function to combine values from all the streams; it must not return {@code null}
     * @return a stream of combined values
     * @throws IllegalArgumentException if the size of {@code valuesForNone} doesn't match the size of the streams
     *         collection, or if {@code zipFunction} is {@code null}.
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Collection, double[], DoubleNFunction)
     */
    public static DoubleStream zip(final Collection<? extends DoubleStream> streams, final double[] valuesForNone, final DoubleNFunction<Double> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        //noinspection resource
        return Stream.zip(streams, valuesForNone, zipFunction).mapToDouble(UNBOX_ZIP_RESULT);
    }

    /**
     * Merges two double arrays into a single DoubleStream based on a selector function.
     * The selector function determines which element to select next from the two arrays.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two sorted arrays maintaining order
     * double[] a = {1.0, 3.0, 5.0};
     * double[] b = {2.0, 4.0, 6.0};
     * DoubleStream.merge(a, b, (x, y) -> Double.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0]
     *
     * // Alternate between arrays
     * double[] arr1 = {1.0, 3.0, 5.0};
     * double[] arr2 = {2.0, 4.0, 6.0};
     * final boolean[] toggle = {false};
     * DoubleStream.merge(arr1, arr2, (x, y) -> {
     *     toggle[0] = !toggle[0];
     *     return toggle[0] ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
     * }).toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0]
     *
     * // Always take larger value
     * DoubleStream.merge(
     *     new double[]{5.0, 3.0, 1.0},
     *     new double[]{4.0, 2.0, 0.0},
     *     (x, y) -> Double.compare(x, y) > 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND
     * ).toArray();   // returns [5.0, 4.0, 3.0, 2.0, 1.0, 0.0]
     * }</pre>
     *
     * @param a the first double array ({@code null} is treated as empty)
     * @param b the second double array ({@code null} is treated as empty)
     * @param nextSelector a function that determines which element should be selected next.
     *                     Returns MergeResult.TAKE_FIRST to select from array a, otherwise selects from array b
     * @return a DoubleStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Object[], Object[], BiFunction)
     */
    public static DoubleStream merge(final double[] a, final double[] b, final DoubleBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        if (N.isEmpty(a)) {
            return of(b);
        } else if (N.isEmpty(b)) {
            return of(a);
        }

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private final int lenA = a.length;
            private final int lenB = b.length;
            private int cursorA = 0;
            private int cursorB = 0;

            @Override
            public boolean hasNext() {
                return cursorA < lenA || cursorB < lenB;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (cursorA < lenA) {
                    if (cursorB >= lenB) {
                        return a[cursorA++];
                    }

                    final double aVal = a[cursorA];
                    final double bVal = b[cursorB];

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

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextDouble() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public DoubleList toList() {
                final long remaining = (long) (lenA - cursorA) + (lenB - cursorB);

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final double[] result = new double[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    if (!hasNext()) {
                        return DoubleList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextDouble();
                }

                return DoubleList.of(result);
            }
        });
    }

    /**
     * Merges three double arrays into a single DoubleStream based on a selector function.
     * The selector function determines which element to select next from the arrays.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge three sorted arrays
     * double[] a = {1.0, 4.0, 7.0};
     * double[] b = {2.0, 5.0, 8.0};
     * double[] c = {3.0, 6.0, 9.0};
     * DoubleStream.merge(a, b, c, (x, y) -> Double.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0]
     *
     * // Merge with custom selection logic
     * DoubleStream.merge(
     *     new double[]{10.0, 20.0},
     *     new double[]{5.0, 15.0},
     *     new double[]{12.0, 18.0},
     *     (x, y) -> Double.compare(x, y) < 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND
     * ).toArray();
     * }</pre>
     *
     * @param a the first double array ({@code null} is treated as empty)
     * @param b the second double array ({@code null} is treated as empty)
     * @param c the third double array ({@code null} is treated as empty)
     * @param nextSelector a function that determines which element should be selected next.
     *                     Returns MergeResult.TAKE_FIRST to select the first parameter, otherwise selects the second
     * @return a DoubleStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Object[], Object[], Object[], BiFunction)
     */
    public static DoubleStream merge(final double[] a, final double[] b, final double[] c, final DoubleBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        //noinspection resource
        return merge(merge(a, b, nextSelector).iteratorEx(), DoubleIteratorEx.of(c), nextSelector);
    }

    /**
     * Merges two DoubleIterators into a single DoubleStream based on a selector function.
     * The selector function determines which element to select next from the two iterators.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two iterators maintaining sorted order
     * DoubleIterator iter1 = DoubleIterator.of(1.0, 3.0, 5.0);
     * DoubleIterator iter2 = DoubleIterator.of(2.0, 4.0, 6.0);
     * DoubleStream.merge(iter1, iter2, (x, y) -> Double.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0]
     *
     * // Merge from different sources
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * double[] array = {4.0, 5.0, 6.0};
     * DoubleStream.merge(
     *     list.iterator(),
     *     DoubleIterator.of(array),
     *     (x, y) -> Double.compare(x, y) < 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND
     * ).sum();   // returns 21.0
     * }</pre>
     *
     * @param a the first DoubleIterator ({@code null} is treated as empty)
     * @param b the second DoubleIterator ({@code null} is treated as empty)
     * @param nextSelector a function that determines which element should be selected next.
     *                     Returns MergeResult.TAKE_FIRST to select from iterator a, otherwise selects from iterator b
     * @return a DoubleStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, BiFunction)
     */
    public static DoubleStream merge(final DoubleIterator a, final DoubleIterator b, final DoubleBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        // Local class avoids capturing a/b in synthetic final fields so exhausted subtrees can be collected and pruned in O(1).
        final class MergeIterator extends DoubleIteratorEx {
            private DoubleIterator iterA;
            private DoubleIterator iterB;
            private double nextA = 0;
            private double nextB = 0;
            private boolean hasNextA = false;
            private boolean hasNextB = false;

            MergeIterator(final DoubleIterator iterA, final DoubleIterator iterB) {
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
            public double nextDouble() throws NoSuchElementException {
                // Peek both heads before calling the selector so a throwing selector retries the same values.
                if (!hasNextA && iterA != null) {
                    if (iterA.hasNext()) {
                        nextA = iterA.nextDouble();
                        hasNextA = true;
                    } else {
                        iterA = null;
                    }
                }

                if (!hasNextB && iterB != null) {
                    if (iterB.hasNext()) {
                        nextB = iterB.nextDouble();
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

        return new IteratorDoubleStream(new MergeIterator(a, b));
    }

    /**
     * Merges three DoubleIterators into a single DoubleStream based on a selector function.
     * The selector function determines which element to select next from the iterators.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge three iterators
     * DoubleIterator iter1 = DoubleIterator.of(1.0, 4.0, 7.0);
     * DoubleIterator iter2 = DoubleIterator.of(2.0, 5.0, 8.0);
     * DoubleIterator iter3 = DoubleIterator.of(3.0, 6.0, 9.0);
     * DoubleStream.merge(iter1, iter2, iter3, (x, y) -> Double.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0]
     * }</pre>
     *
     * @param a the first DoubleIterator ({@code null} is treated as empty)
     * @param b the second DoubleIterator ({@code null} is treated as empty)
     * @param c the third DoubleIterator ({@code null} is treated as empty)
     * @param nextSelector a function that determines which element should be selected next.
     *                     Returns MergeResult.TAKE_FIRST to select the first parameter, otherwise selects the second
     * @return a DoubleStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, Iterator, BiFunction)
     */
    public static DoubleStream merge(final DoubleIterator a, final DoubleIterator b, final DoubleIterator c, final DoubleBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        //noinspection resource
        return merge(merge(a, b, nextSelector).iteratorEx(), c, nextSelector);
    }

    /**
     * Merges two DoubleStreams into a single DoubleStream based on a selector function.
     * The selector function determines which element to select next from the two streams.
     * The input streams will be closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two sorted streams
     * DoubleStream s1 = DoubleStream.of(1.0, 3.0, 5.0);
     * DoubleStream s2 = DoubleStream.of(2.0, 4.0, 6.0);
     * DoubleStream.merge(s1, s2, (x, y) -> Double.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0]
     *
     * // Merge with complex selection logic
     * DoubleStream evens = DoubleStream.iterate(2.0, d -> d + 2).limit(5);
     * DoubleStream odds = DoubleStream.iterate(1.0, d -> d + 2).limit(5);
     * DoubleStream.merge(evens, odds, (x, y) -> Double.compare(x, y) < 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0]
     * }</pre>
     *
     * @param a the first DoubleStream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second DoubleStream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param nextSelector a function that determines which element should be selected next.
     *                     Returns MergeResult.TAKE_FIRST to select from stream a, otherwise selects from stream b
     * @return a DoubleStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Stream, Stream, BiFunction)
     */
    public static DoubleStream merge(final DoubleStream a, final DoubleStream b, final DoubleBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b), (ia, ib) -> merge(ia, ib, nextSelector).onClose(newCloseHandler(a, b)));
    }

    /**
     * Merges three DoubleStreams into a single DoubleStream based on a selector function.
     * The selector function determines which element to select next from the streams.
     * The input streams will be closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge three sorted streams
     * DoubleStream s1 = DoubleStream.of(1.0, 4.0, 7.0);
     * DoubleStream s2 = DoubleStream.of(2.0, 5.0, 8.0);
     * DoubleStream s3 = DoubleStream.of(3.0, 6.0, 9.0);
     * DoubleStream.merge(s1, s2, s3, (x, y) -> Double.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0]
     * }</pre>
     *
     * @param a the first DoubleStream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second DoubleStream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param c the third DoubleStream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param nextSelector a function that determines which element should be selected next.
     *                     Returns MergeResult.TAKE_FIRST to select the first parameter, otherwise selects the second
     * @return a DoubleStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Stream, Stream, Stream, BiFunction)
     */
    public static DoubleStream merge(final DoubleStream a, final DoubleStream b, final DoubleStream c, final DoubleBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return merge(merge(a, b, nextSelector), c, nextSelector);
    }

    /**
     * Merges a collection of DoubleStreams into a single DoubleStream based on a selector function.
     * The selector function determines which element to select next from the streams.
     *
     * <p>The streams are merged lazily as a balanced tree of pairwise merges of <i>adjacent</i> streams, so each
     * element passes through about {@code log2(k)} selector calls for {@code k} streams (for two or more streams, the tree
     * is built and every stream is opened when this method is called; a single non-null stream is returned directly).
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
     * List<DoubleStream> streams = Arrays.asList(
     *     DoubleStream.of(1.0, 4.0, 7.0),
     *     DoubleStream.of(2.0, 5.0, 8.0),
     *     DoubleStream.of(3.0, 6.0, 9.0)
     * );
     * DoubleStream.merge(streams, (x, y) -> Double.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0]
     *
     * // Merge dynamically created streams
     * List<DoubleStream> dynamicStreams = new ArrayList<>();
     * for (int i = 0; i < 3; i++) {
     *     final int idx = i;
     *     dynamicStreams.add(DoubleStream.iterate(idx + 1.0, d -> d + 3).limit(3));
     * }
     * DoubleStream.merge(dynamicStreams, (x, y) -> Double.compare(x, y) < 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();
     * }</pre>
     *
     * @param streams the collection of DoubleStreams to merge; a {@code null} collection and {@code null} elements are treated as empty
     * @param nextSelector a function that determines which element should be selected next.
     *                     Returns MergeResult.TAKE_FIRST to select the first parameter, otherwise selects the second
     * @return a DoubleStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws IllegalStateException if {@code streams} contains more than one stream and any of them is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Collection, BiFunction)
     */
    public static DoubleStream merge(final Collection<? extends DoubleStream> streams, final DoubleBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        if (N.isEmpty(streams)) {
            return empty();
        }

        // The pairs are taken straight from the collection's iterator - no up-front copy: the collection must not
        // change during this call.
        Iterator<? extends DoubleStream> iter = streams.iterator();
        int size = streams.size();

        if (size == 1) {
            final DoubleStream stream = iter.next();
            return stream == null ? empty() : stream;
        } else if (size == 2) {
            final DoubleStream a = iter.next();
            final DoubleStream b;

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
        final List<DoubleStream> created = new ArrayList<>(size - 1);

        try {
            while (size > 1) {
                final List<DoubleStream> nextLevel = new ArrayList<>((size + 1) / 2);

                for (int i = 0; i + 1 < size; i += 2) {
                    final DoubleStream a = iter.next();
                    final DoubleStream b;

                    try {
                        b = iter.next();
                    } catch (final RuntimeException | Error e) {
                        closeOpenedSource(a, e);
                        throw e;
                    }

                    final DoubleStream merged = merge(a, b, nextSelector);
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
     * Abstract extension of {@code DoubleStream}, reserved for internal use by the stream framework.
     *
     * <p>Its only constructor is private, so it cannot be subclassed outside {@code DoubleStream}; it currently has no
     * subclasses (the internal implementations extend {@code DoubleStream} through {@code AbstractDoubleStream}).
     */
    public abstract static class DoubleStreamEx extends DoubleStream {
        private DoubleStreamEx(final boolean sorted, final Collection<LocalRunnable> closeHandlers) { //NOSONAR
            super(sorted, closeHandlers);
            // Factory class.
        }
    }
}
