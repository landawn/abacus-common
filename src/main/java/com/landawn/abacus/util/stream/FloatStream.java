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

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.BinaryOperator;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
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
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.FloatSummaryStatistics;
import com.landawn.abacus.util.Fn.FF;
import com.landawn.abacus.util.IndexedFloat;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Percentage;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.function.FloatBiFunction;
import com.landawn.abacus.util.function.FloatBiPredicate;
import com.landawn.abacus.util.function.FloatBinaryOperator;
import com.landawn.abacus.util.function.FloatConsumer;
import com.landawn.abacus.util.function.FloatFunction;
import com.landawn.abacus.util.function.FloatNFunction;
import com.landawn.abacus.util.function.FloatPredicate;
import com.landawn.abacus.util.function.FloatSupplier;
import com.landawn.abacus.util.function.FloatTernaryOperator;
import com.landawn.abacus.util.function.FloatToDoubleFunction;
import com.landawn.abacus.util.function.FloatToIntFunction;
import com.landawn.abacus.util.function.FloatToLongFunction;
import com.landawn.abacus.util.function.FloatTriPredicate;
import com.landawn.abacus.util.function.FloatUnaryOperator;
import com.landawn.abacus.util.function.ObjFloatConsumer;
import com.landawn.abacus.util.function.ToFloatFunction;
import com.landawn.abacus.util.function.TriFunction;

/**
 * A specialized stream implementation for processing sequences of primitive {@code float} values with functional-style operations.
 * This abstract class extends {@link StreamBase} and provides comprehensive float-specific operations including
 * filtering, mapping, reduction, and collection operations optimized for float data types.
 *
 * <p>FloatStream represents a sequence of float elements supporting sequential and parallel aggregate operations.
 * It provides a more efficient alternative to generic {@link Stream} when working specifically with float values,
 * avoiding boxing/unboxing overhead and offering float-specific utility methods for numerical computations.
 *
 * <p><b>Floating-point special values:</b> Elements may include {@link Float#NaN},
 * {@link Float#POSITIVE_INFINITY}, {@link Float#NEGATIVE_INFINITY}, and negative zero ({@code -0.0f}).
 * Aggregate operations such as {@link #sum()}, {@link #average()}, {@link #min()}, and {@link #max()}
 * follow IEEE 754 semantics: any {@code NaN} element propagates to the result as {@code NaN}
 * (because {@link #min()}/{@link #max()} use {@link Math#min(float, float)}/{@link Math#max(float, float)}).
 * Ordering operations (such as {@link #sorted()}, {@link #kthLargest(int)}, and {@link #top(int)}) instead use
 * {@link Float#compare(float, float)}, which treats {@code NaN} as greater than any
 * other value (including positive infinity) and considers {@code -0.0f} less than {@code +0.0f}.
 * {@link #distinct()} and {@link #toSet()} compare with {@link Float#equals(Object)}: every {@code NaN}
 * (whatever its bit pattern) is one value, while {@code -0.0f} and {@code 0.0f} stay distinct.
 *
 * <p>Write any selector or comparator you pass to {@code merge(...)} in those same terms:
 * {@code Float.compare(x, y) <= 0}, not {@code x <= y}. The two disagree on {@code NaN} and on
 * signed zero, and a {@code <=} selector silently produces an unsorted result when merging sorted
 * inputs &mdash; for example merging {@code [2.0f, 3.0f]} with {@code [1.0f, NaN]} yields
 * {@code [1.0, NaN, 2.0, 3.0]}, because every comparison against {@code NaN} is {@code false}.
 *
 * <p><b>Set operations:</b> {@link #intersection(Collection)} and {@link #difference(Collection)} match
 * elements by boxed {@code equals} (so, as for {@code distinct()}, {@code NaN} matches {@code NaN} and
 * {@code -0.0f} does not match {@code 0.0f}), and the collection must hold {@code Float} values.
 * {@code FloatStream.of(1.5f, 2.5f).intersection(Arrays.asList(1.5, 2.5))} is empty (and {@code difference}
 * keeps every element), because {@code Arrays.asList(1.5, 2.5)} is a {@code List<Double>} and a {@code Double}
 * never equals a {@code Float}; pass {@code Arrays.asList(1.5f, 2.5f)} instead.
 *
 * <p><b>Parallel streams and order:</b> parallel stages such as {@code map}/{@code filter}/{@code flatMap}/{@code onEach}
 * emit results in completion order, so encounter order is <b>not</b> guaranteed after them. Parallel {@code collect} and
 * {@code reduce} need commutative functions, and the {@code mergeFunction} of {@code toMap} and the downstream collector of
 * {@code groupTo} receive the values of a key in an unspecified order. Sort the result or stay sequential when order matters.
 *
 * <p><b>Argument and callback validation:</b> a {@code null} function argument (mapper, predicate, comparator,
 * collector, supplier or action) of a stream operation is rejected with {@link IllegalArgumentException}, and the
 * stream is closed before the exception propagates, whether or not the individual method's Javadoc repeats it.
 * A callback that returns {@code null} where a value is required (for example a {@code mapPartial} mapper, a
 * {@code mapFactory} or a {@code collect} supplier) fails with {@link NullPointerException}.
 *
 * <p><b>Key Features:</b>
 * <ul>
 *   <li><b>Type Safety:</b> Strongly typed for float operations, preventing ClassCastException</li>
 *   <li><b>Performance:</b> Optimized for float primitives, avoiding boxing overhead</li>
 *   <li><b>Numerical Operations:</b> Specialized methods for mathematical computations and statistical analysis</li>
 *   <li><b>Parallel Support:</b> Efficient parallel processing capabilities for large numerical datasets</li>
 *   <li><b>Resource Management:</b> Automatic resource cleanup and proper stream lifecycle management</li>
 * </ul>
 *
 * <p><b>⚠️ IMPORTANT - one thread, one pipeline:</b></p>
 * <ol>
 *   <li><b>A stream must not be used by more than one thread.</b> {@code FloatStream} is not thread-safe: create it,
 *       call its operations and consume it on a single thread. A parallel {@code FloatStream} ({@code parallel(..)})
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
 *   <li><b>Graphics Programming:</b> Processing coordinates, color values, transformation matrices</li>
 *   <li><b>Performance Analysis:</b> Processing measurement data, metrics analysis</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Basic float stream operations
 * FloatStream.of(1.5f, 2.7f, 3.1f, 4.9f, 5.2f)
 *     .filter(f -> f > 3.0f)  // keeps values > 3.0
 *     .map(f -> f * 2)        // maps each value to its double
 *     .sum();                 // returns approximately 26.4
 *
 * // Statistical operations
 * FloatSummaryStatistics stats = FloatStream.of(temperatureReadings)
 *     .filter(temp -> temp > 0)  // filters valid temperatures
 *     .summaryStatistics();      // gets min, max, avg, count
 *
 * // Mathematical operations with parallel processing
 * double result = FloatStream.iterate(1.0f, f -> f * 1.1f)
 *     .limit(1000)              // keeps 1000 values
 *     .parallel()               // switches to parallel processing
 *     .filter(f -> f < 100)     // filters values < 100
 *     .mapToDouble(Math::sqrt)  // maps via square root
 *     .average()                // returns average
 *     .orElse(0.0);             // returns 0.0 if empty
 *
 * // Integration with other stream types
 * IntStream counts = FloatStream.of(coordinates)
 *     .mapToInt(coord -> (int) Math.ceil(coord))  // maps to ceiling integers
 *     .distinct();                                // removes duplicates
 *
 * // Processing a sequence of float values
 * FloatStream.of(1.5f, 2.5f, 3.5f)
 *     .takeWhile(f -> f >= 0)         // keeps values until negative number
 *     .mapToObj(String::valueOf)      // maps to strings
 *     .forEach(System.out::println);  // prints each value
 * }</pre>
 *
 * <p><b>Float-Specific Operations:</b>
 * <ul>
 *   <li>{@code filter(FloatPredicate)} - Filter floats based on conditions</li>
 *   <li>{@code map(FloatUnaryOperator)} - Transform float values</li>
 *   <li>{@code reduce(FloatBinaryOperator)} - Reduce to single float value</li>
 *   <li>{@code sum()} (returns {@code double}), {@code average()} (returns {@code OptionalDouble}),
 *       {@code min()}, {@code max()} - Mathematical aggregations. Note: {@code sum()} and
 *       {@code average()} return {@code double}/{@code OptionalDouble} (not {@code float}) for
 *       precision; use {@link #asDoubleStream()} when a {@link DoubleStream} is needed.</li>
 *   <li>{@code mapToInt()}, {@code mapToLong()}, {@code mapToDouble()} - Convert to other primitive streams</li>
 *   <li>{@code boxed()} - Convert to Stream&lt;Float&gt;</li>
 * </ul>
 *
 * <p><b>Performance Considerations:</b>
 * <ul>
 *   <li>Use FloatStream instead of {@code Stream<Float>} to avoid boxing overhead</li>
 *   <li>The benefit of parallel processing depends on input size, operation cost, and available processors; benchmark representative workloads</li>
 *   <li>Sequential processing is more efficient for small datasets and simple operations</li>
 *   <li>Most intermediate operations defer processing until traversal; consult each operation for eager evaluation or buffering</li>
 * </ul>
 *
 * @see StreamBase
 * @see IntStream
 * @see LongStream
 * @see DoubleStream
 * @see Stream
 * @see FloatIterator
 * @see FloatList
 * @see FloatSummaryStatistics
 * @see OptionalFloat
 *
 * @see <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/stream/package-summary.html">Java Stream API</a>
 * @see <a href="https://gee.cs.oswego.edu/dl/html/StreamParallelGuidance.html">When to use parallel streams</a>
 */
@LazyEvaluation
public abstract class FloatStream extends StreamBase<Float, float[], FloatPredicate, FloatConsumer, OptionalFloat, IndexedFloat, FloatIterator, FloatStream> {

    // Unboxes the result of an N-ary zip function; a null result is a bug in the function, not a 0 value,
    // so it is rejected (house rule: a function returning null -> NullPointerException).
    private static final ToFloatFunction<Float> UNBOX_ZIP_RESULT = r -> N.requireNonNull(r, "zipFunction returned null");

    FloatStream(final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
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
     * FloatStream.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f)
     *       .filter(x -> x > 3.0f)
     *       .toArray();   // returns [4.0f, 5.0f]
     *
     * FloatStream.of(1.0f, Float.NaN, 3.0f, Float.NaN, 5.0f)
     *       .filter(x -> !Float.isNaN(x))
     *       .toArray();   // returns [1.0f, 3.0f, 5.0f]
     *
     * FloatStream.empty().filter(x -> x > 0).toArray();   // returns []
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
    public abstract FloatStream filter(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException;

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
     * FloatStream.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 2.0f, 1.0f)
     *       .takeWhile(x -> x < 4.0f)
     *       .toArray();   // returns [1.0f, 2.0f, 3.0f]
     *
     * FloatStream.of(Float.NaN, 1.0f, 2.0f)
     *       .takeWhile(x -> !Float.isNaN(x))
     *       .toArray();   // returns [] (NaN fails predicate immediately)
     *
     * FloatStream.empty().takeWhile(x -> true).toArray();   // returns []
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
    public abstract FloatStream takeWhile(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException;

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
     * FloatStream.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 2.0f, 1.0f)
     *       .dropWhile(x -> x < 4.0f)
     *       .toArray();   // returns [4.0f, 5.0f, 2.0f, 1.0f]
     *
     * FloatStream.of(1.0f, 2.0f, 3.0f)
     *       .dropWhile(x -> x > 10.0f)
     *       .toArray();   // returns [1.0f, 2.0f, 3.0f] (nothing dropped)
     *
     * FloatStream.empty().dropWhile(x -> true).toArray();   // returns []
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
    public abstract FloatStream dropWhile(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a FloatStream consisting of the results of applying the given function to the elements of this stream.
     * This is an intermediate operation that transforms each float element using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream.of(1.0f, 2.0f, 3.0f, 4.0f)
     *       .map(x -> x * 2.0f)
     *       .toArray();   // returns [2.0f, 4.0f, 6.0f, 8.0f]
     *
     * FloatStream.of(Float.NaN, 2.0f, 3.0f)
     *       .map(x -> Float.isNaN(x) ? 0.0f : x * 2.0f)
     *       .toArray();   // returns [0.0f, 4.0f, 6.0f]
     *
     * FloatStream.empty().map(x -> x * 2.0f).toArray();   // returns []
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from float to float
     * @return a new FloatStream consisting of the results of applying the mapper function to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#map(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream map(FloatUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an IntStream consisting of the results of applying the given
     * function to the elements of this stream. This is an intermediate operation
     * that transforms each float element to an int value using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert floats to ints (with truncation)
     * FloatStream.of(1.9f, 2.5f, 3.1f, 4.7f)
     *       .mapToInt(f -> (int) f)
     *       .toArray();   // returns [1, 2, 3, 4]
     *
     * // Round floats to nearest int
     * FloatStream.of(1.5f, 2.5f, 3.5f)
     *       .mapToInt(Math::round)
     *       .toArray();   // returns [2, 3, 4]
     *
     * // Convert NaN to 0
     * FloatStream.of(Float.NaN, 2.5f, 3.0f)
     *       .mapToInt(f -> Float.isNaN(f) ? 0 : (int) f)
     *       .toArray();   // returns [0, 2, 3]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from float to int
     * @return a new IntStream consisting of the results of applying the mapper function to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(FloatUnaryOperator)
     * @see #mapToObj(FloatFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream mapToInt(FloatToIntFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a LongStream consisting of the results of applying the given
     * function to the elements of this stream. This is an intermediate operation
     * that transforms each float element to a long value using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert floats to longs (with truncation)
     * FloatStream.of(1.9f, 2.5f, 3.1f, 4.7f)
     *       .mapToLong(f -> (long) f)
     *       .toArray();   // returns [1L, 2L, 3L, 4L]
     *
     * // Scale and convert to long
     * FloatStream.of(1.5f, 2.7f, 3.9f)
     *       .mapToLong(f -> (long) (f * 1000))
     *       .toArray();   // returns [1500L, 2700L, 3900L]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from float to long
     * @return a new LongStream consisting of the results of applying the mapper function to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(FloatUnaryOperator)
     * @see #mapToDouble(FloatToDoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream mapToLong(FloatToLongFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a DoubleStream consisting of the results of applying the given
     * function to the elements of this stream. This is an intermediate operation
     * that transforms each float element to a double value using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert floats to doubles for higher precision
     * FloatStream.of(1.0f, 2.0f, 3.0f, 4.0f)
     *       .mapToDouble(f -> (double) f)
     *       .toArray();   // returns [1.0, 2.0, 3.0, 4.0]
     *
     * // Apply mathematical functions requiring double precision
     * FloatStream.of(1.0f, 4.0f, 9.0f, 16.0f)
     *       .mapToDouble(Math::sqrt)
     *       .toArray();   // returns [1.0, 2.0, 3.0, 4.0]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from float to double
     * @return a new DoubleStream consisting of the results of applying the mapper function to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(FloatUnaryOperator)
     * @see #mapToLong(FloatToLongFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream mapToDouble(FloatToDoubleFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an object-valued Stream consisting of the results of applying the
     * given function to the elements of this stream. This is an intermediate operation
     * that transforms each float element to an object of type T using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert floats to strings
     * FloatStream.of(1.5f, 2.7f, 3.9f, 4.2f)
     *       .mapToObj(String::valueOf)
     *       .toList();   // returns ["1.5", "2.7", "3.9", "4.2"]
     *
     * // Format floats as currency
     * FloatStream.of(19.99f, 29.99f, 39.99f)
     *       .mapToObj(f -> String.format(Locale.ROOT, "$%.2f", f))
     *       .toList();   // returns ["$19.99", "$29.99", "$39.99"]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element from float to T
     * @return a new Stream of objects resulting from applying the mapper function to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(FloatUnaryOperator)
     * @see #mapToInt(FloatToIntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> mapToObj(FloatFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element. Each non-null mapped stream is
     * closed after its contents are consumed or when the resulting stream is closed.
     * A null mapped stream is treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand each number to include its double
     * FloatStream.of(1.0f, 2.0f, 3.0f)
     *       .flatMap(f -> FloatStream.of(f, f * 2))
     *       .toFloatList();   // returns [1.0, 2.0, 2.0, 4.0, 3.0, 6.0]
     *
     * // Duplicate each element
     * FloatStream.of(1.5f, 2.5f, 3.5f)
     *       .flatMap(f -> FloatStream.of(f, f))
     *       .toFloatList();   // returns [1.5, 1.5, 2.5, 2.5, 3.5, 3.5]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from float to FloatStream
     * @return a new {@link FloatStream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns this stream or the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#flatMap(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream flatMap(FloatFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of replacing each element of this stream with the contents
     * of a mapped {@link java.util.Collection Collection} produced by applying the provided mapping function to each element.
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for different {@code flatMap} variants:</p>
     * <ul>
     *   <li>{@link #flatMap(FloatFunction) flatMap} (uppercase 'M') - transforms each element into a {@link FloatStream}.</li>
     *   <li>{@link #flatmap(FloatFunction) flatmap} (this method, lowercase 'm') - transforms each element into a {@link java.util.Collection Collection} of {@link Float}.</li>
     *   <li>{@link #flatMapArray(FloatFunction) flatMapArray} - transforms each element into a {@code float[]}.</li>
     * </ul>
     *
     * <p>Each element is transformed into a collection, and all resulting collections are flattened
     * into a single {@code FloatStream}. If the mapper returns {@code null} or an empty collection
     * for a given element, that element contributes no values to the resulting stream.
     *
     * <p><b>Null elements within a collection</b> returned by the mapper are <em>not</em> propagated as
     * exceptions. Each {@code null} {@link Float} entry is replaced with the primitive default value
     * {@code 0f} so that this operation never throws {@link NullPointerException} when unboxing.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream.of(1f, 2f)
     *            .flatmap(x -> Arrays.asList(x, x * 10f))
     *            .toArray();   // [1.0, 10.0, 2.0, 20.0]
     *
     * // null elements in a returned collection become 0f
     * FloatStream.of(1f)
     *            .flatmap(x -> Arrays.asList((Float) null, 7f))
     *            .toArray();   // [0.0, 7.0]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from float to {@code Collection<Float>}
     * @return a new {@code FloatStream} consisting of the flattened contents of the collections produced by the mapper
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(FloatFunction)
     * @see #flatMapArray(FloatFunction)
     * @see Stream#flatmap(java.util.function.Function)
     */
    // @ai-ignore flatmap/flatMap naming - intentional: flatMap maps to FloatStream, flatmap maps to Collection<Float>, flatMapArray maps to float[]. Do not suggest renaming.
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream flatmap(FloatFunction<? extends Collection<Float>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Returns a stream consisting of the results of replacing each element of this stream with the contents
     * of the array produced by applying the provided mapping function to each element.
     * A {@code null} array returned by the mapper is treated as empty.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand each number to array of multiples
     * FloatStream.of(2.0f, 3.0f)
     *       .flatMapArray(f -> new float[] {f, f * 10, f * 100})
     *       .toFloatList();   // returns [2.0, 20.0, 200.0, 3.0, 30.0, 300.0]
     *
     * // Generate sequences based on each number
     * FloatStream.of(1.0f, 2.0f, 3.0f)
     *       .flatMapArray(f -> new float[] {f, f + 10})
     *       .toFloatList();   // returns [1.0, 11.0, 2.0, 12.0, 3.0, 13.0]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from float to float[]
     * @return a new {@code FloatStream} consisting of the flattened contents of the arrays produced by the mapper
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(FloatFunction)
     * @see #flatMapToInt(FloatFunction)
     * @see #flatMapToObj(FloatFunction)
     */
    // @ai-ignore flatMapArray/flatMap naming - intentional: flatMap maps to FloatStream, flatMapArray maps to float[]. Do not suggest renaming.
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream flatMapArray(FloatFunction<float[]> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Returns an IntStream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element. Each non-null mapped stream is
     * closed after its contents are consumed or when the resulting stream is closed.
     * A null mapped stream is treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each float to floor and ceiling integers
     * FloatStream.of(1.5f, 2.5f, 3.5f)
     *       .flatMapToInt(f -> IntStream.of((int) f, (int) Math.ceil(f)))
     *       .toIntList();   // returns [1, 2, 2, 3, 3, 4]
     *
     * // Generate integer range based on float value
     * FloatStream.of(2.0f, 3.0f)
     *       .flatMapToInt(f -> IntStream.range(0, (int) f))
     *       .toIntList();   // returns [0, 1, 0, 1, 2]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from float to IntStream
     * @return a new {@link IntStream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream flatMapToInt(FloatFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a LongStream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element. Each non-null mapped stream is
     * closed after its contents are consumed or when the resulting stream is closed.
     * A null mapped stream is treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each float to floor and ceiling longs
     * FloatStream.of(1.5f, 2.5f, 3.5f)
     *       .flatMapToLong(f -> LongStream.of((long) f, (long) Math.ceil(f)))
     *       .toLongList();   // returns [1, 2, 2, 3, 3, 4]
     *
     * // Scale and generate range
     * FloatStream.of(2.5f, 3.0f)
     *       .flatMapToLong(f -> LongStream.range(0, (long) f))
     *       .toLongList();   // returns [0, 1, 0, 1, 2]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from float to LongStream
     * @return a new {@link LongStream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream flatMapToLong(FloatFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a DoubleStream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element. Each non-null mapped stream is
     * closed after its contents are consumed or when the resulting stream is closed.
     * A null mapped stream is treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each float to double with transformations
     * FloatStream.of(1.5f, 2.5f, 3.5f)
     *       .flatMapToDouble(f -> DoubleStream.of(f, f * 2.0))
     *       .toDoubleList();   // returns [1.5, 3.0, 2.5, 5.0, 3.5, 7.0]
     *
     * // Generate double range from float
     * FloatStream.of(2.0f, 3.0f)
     *       .flatMapToDouble(f -> DoubleStream.of(f, f + 0.5, f + 1.0))
     *       .toDoubleList();   // returns [2.0, 2.5, 3.0, 3.0, 3.5, 4.0]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from float to DoubleStream
     * @return a new {@link DoubleStream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream flatMapToDouble(FloatFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an object-valued Stream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element. Each non-null mapped stream is
     * closed after its contents are consumed or when the resulting stream is closed.
     * A null mapped stream is treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each float to multiple string representations
     * FloatStream.of(1.5f, 2.5f, 3.5f)
     *       .flatMapToObj(f -> Stream.of(String.valueOf(f), String.valueOf(f * 2)))
     *       .toList();   // returns ["1.5", "3.0", "2.5", "5.0", "3.5", "7.0"]
     *
     * // Generate objects based on float values
     * FloatStream.of(1.0f, 2.0f)
     *       .flatMapToObj(f -> Stream.of("Value: " + f, "Double: " + (f * 2)))
     *       .toList();   // returns ["Value: 1.0", "Double: 2.0", "Value: 2.0", "Double: 4.0"]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element from float to Stream
     * @return a new object-valued {@link Stream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapToObj(FloatFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Returns an object-valued Stream consisting of the results of replacing each element of
     * this stream with the contents of a mapped collection produced by applying
     * the provided mapping function to each element. A {@code null} collection returned by the mapper is treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each float to collection of strings
     * FloatStream.of(1.5f, 2.5f, 3.5f)
     *       .flatmapToObj(f -> Arrays.asList(String.valueOf(f), String.valueOf(f * 2)))
     *       .toList();   // returns ["1.5", "3.0", "2.5", "5.0", "3.5", "7.0"]
     *
     * // Generate multiple objects from each float
     * FloatStream.of(1.0f, 2.0f)
     *       .flatmapToObj(f -> List.of("Val:" + f, "x2:" + (f * 2)))
     *       .toList();   // returns ["Val:1.0", "x2:2.0", "Val:2.0", "x2:4.0"]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element from float to Collection
     * @return a new object-valued {@link Stream} consisting of the flattened contents of the collections produced by the mapper
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatmapToObj(FloatFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Returns an object-valued Stream consisting of the results of replacing each element of
     * this stream with the contents of a mapped array produced by applying
     * the provided mapping function to each element. A {@code null} array returned by the mapper is treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each float to array of strings
     * FloatStream.of(1.5f, 2.5f, 3.5f)
     *       .flatMapArrayToObj(f -> new String[] { String.valueOf(f), String.valueOf(f * 2) })
     *       .toList();   // returns ["1.5", "3.0", "2.5", "5.0", "3.5", "7.0"]
     *
     * // Generate multiple objects from each float
     * FloatStream.of(1.0f, 2.0f)
     *       .flatMapArrayToObj(f -> new String[] {"Value: " + f, "Doubled: " + (f * 2)})
     *       .toList();   // returns ["Value: 1.0", "Doubled: 2.0", "Value: 2.0", "Doubled: 4.0"]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element from float to T[]
     * @return a new object-valued {@link Stream} consisting of the flattened contents of the arrays produced by the mapper
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapArrayToObj(FloatFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of applying the given mapper function to the elements of this stream, where the mapper function returns an OptionalFloat.
     * Only non-empty optional values are included in the returned stream.
     *
     * <p>Note: copied from StreamEx: <a href="https://github.com/amaembo/streamex">StreamEx</a>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] safeDivisions = FloatStream.of(10f, 0f, 20f, 5f)
     *     .mapPartial(f -> f != 0 ? OptionalFloat.of(100f / f) : OptionalFloat.empty())
     *     .toArray();   // returns [10.0, 5.0, 20.0] (skips division by zero)
     *
     * float[] validRoots = FloatStream.of(4f, -1f, 9f, -4f, 16f)
     *     .mapPartial(f -> f >= 0 ? OptionalFloat.of((float) Math.sqrt(f)) : OptionalFloat.empty())
     *     .toArray();   // returns [2.0, 3.0, 4.0] (only non-negative inputs)
     * }</pre>
     *
     * <p>The mapper must return an empty optional - never {@code null} - for an element that has no result;
     * a {@code null} return fails with a {@link NullPointerException} when the element is reached.</p>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a function to apply to each element which produces an OptionalFloat. It must return an
     *               empty optional, never {@code null}, for an element with no result
     * @return a new FloatStream with the non-empty mapped elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream mapPartial(FloatFunction<OptionalFloat> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of applying the given mapper function to the first and last element of the ranges in this stream,
     * where elements in a range are determined by the sameRange predicate.
     * The first argument tested by sameRange is the first element of the current range, and the second argument is the next element to check.
     * If {@code true} is returned, the next element belongs to the same range as the first element.
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 3, 10, 11, 20, 21] and the sameRange predicate returns true
     * when the difference between elements is less than 2, the stream will map ranges [1,2], [3,3], [10,11], [20,21].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] ranges = FloatStream.of(1f, 2f, 3f, 10f, 11f, 20f, 21f)
     *     .rangeMap((first, next) -> next - first < 2, (first, last) -> last - first)
     *     .toArray();   // returns [1.0, 0.0, 1.0, 1.0] (range spans)
     *
     * float[] sums = FloatStream.of(1f, 2f, 5f, 6f, 7f, 15f)
     *     .rangeMap((first, next) -> next - first < 3, (first, last) -> first + last)
     *     .toArray();   // returns [3.0, 12.0, 30.0] (first + last of each range)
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
    public abstract FloatStream rangeMap(final FloatBiPredicate sameRange, final FloatBinaryOperator mapper)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of applying the given mapper function to the first and last element of the ranges in this stream,
     * where elements in a range are determined by the sameRange predicate.
     * The first argument tested by sameRange is the first element of the current range, and the second argument is the next element to check.
     * If {@code true} is returned, the next element belongs to the same range as the first element.
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 3, 10, 11, 20, 21] and the sameRange predicate returns true
     * when the difference between elements is less than 2, the stream will map ranges [1,2], [3,3], [10,11], [20,21] to objects
     * using the mapper function.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stream<String> rangeDescriptions = FloatStream.of(1f, 2f, 3f, 10f, 11f, 20f)
     *     .rangeMapToObj((first, next) -> next - first < 2,
     *                    (first, last) -> String.format(Locale.ROOT, "[%.1f-%.1f]", first, last));
     *     // returns Stream of ["[1.0-2.0]", "[3.0-3.0]", "[10.0-11.0]", "[20.0-20.0]"]
     *
     * Stream<Pair<Float, Float>> rangePairs = FloatStream.of(1f, 2f, 5f, 6f, 7f)
     *     .rangeMapToObj((first, next) -> next - first < 3,
     *                    (first, last) -> Pair.of(first, last));
     *     // returns Stream of Pair objects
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
    public abstract <T> Stream<T> rangeMapToObj(final FloatBiPredicate sameRange, final FloatBiFunction<? extends T> mapper)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Collapses consecutive elements in the stream into groups based on a predicate.
     * Elements for which the predicate returns {@code true} when applied to adjacent elements are grouped together into lists.
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 5, 6, 7, 10] and the predicate
     * tests whether the difference between consecutive elements is less than 3,
     * the resulting stream will contain [[1, 2], [5, 6, 7], [10]].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stream<FloatList> groups = FloatStream.of(1f, 2f, 5f, 6f, 7f, 10f)
     *     .collapse((prev, curr) -> curr - prev < 3);
     *     // returns Stream of [[1.0, 2.0], [5.0, 6.0, 7.0], [10.0]]
     *
     * Stream<FloatList> sameValues = FloatStream.of(1f, 1f, 2f, 2f, 2f, 3f)
     *     .collapse((a, b) -> a == b);
     *     // returns Stream of [[1.0, 1.0], [2.0, 2.0, 2.0], [3.0]]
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
    public abstract Stream<FloatList> collapse(final FloatBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collapses consecutive elements in the stream by applying a merge function when elements are collapsible.
     * When adjacent elements satisfy the collapsible predicate, they are merged using the provided merge function.
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 5, 6, 7, 10] and the predicate
     * tests whether the difference between consecutive elements is less than 3,
     * and the merge function sums the elements, the resulting stream will contain [3, 18, 10].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] sums = FloatStream.of(1f, 2f, 5f, 6f, 7f, 10f)
     *     .collapse((prev, curr) -> curr - prev < 3, (a, b) -> a + b)
     *     .toArray();   // returns [3.0, 18.0, 10.0]
     *
     * float[] maxes = FloatStream.of(1f, 3f, 2f, 8f, 7f, 15f)
     *     .collapse((prev, curr) -> curr - prev < 5, Float::max)
     *     .toArray();   // returns [3.0, 8.0, 15.0]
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
    public abstract FloatStream collapse(final FloatBiPredicate collapsible, final FloatBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Collapses consecutive elements in the stream by applying a merge function when elements are collapsible.
     * Elements for which the predicate returns {@code true} when applied with the first and last elements of the group are merged into a single value.
     * The collapsible predicate takes three elements: the first and last elements of the group, and the next element in the stream.
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 5, 6, 7, 10] and the predicate
     * tests whether the difference between the first element of the group and the next element is less than 3,
     * and the merge function sums the elements, the resulting stream will contain [3, 18, 10].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] collapsed = FloatStream.of(1f, 2f, 3f, 10f, 11f, 20f)
     *     .collapse((first, last, next) -> next - first < 5, (a, b) -> a + b)
     *     .toArray();   // returns [6.0, 21.0, 20.0]
     *
     * float[] ranges = FloatStream.of(1f, 2f, 3f, 4f, 10f, 11f)
     *     .collapse((first, last, next) -> next - first <= 5, Float::max)
     *     .toArray();   // returns [4.0, 11.0]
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
    public abstract FloatStream collapse(final FloatTriPredicate collapsible, final FloatBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a scan (also known as prefix sum, cumulative sum, running total, or integral) operation on the elements of the stream.
     * The scan operation takes a binary operator (the accumulator) and applies it cumulatively on the stream elements,
     * successively combining each element in order from the start to produce a stream of accumulated results.
     *
     * For example, given a stream of numbers [1, 2, 3, 4], and an accumulator that performs addition,
     * the output would be a stream of numbers [1, 3, 6, 10].
     *
     * This is an intermediate operation.
     * This operation is sequential only, even when called on a parallel stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] runningSum = FloatStream.of(1f, 2f, 3f, 4f)
     *     .scan((a, b) -> a + b)
     *     .toArray();   // returns [1.0, 3.0, 6.0, 10.0]
     *
     * float[] runningProduct = FloatStream.of(1f, 2f, 3f, 4f)
     *     .scan((a, b) -> a * b)
     *     .toArray();   // returns [1.0, 2.0, 6.0, 24.0]
     *
     * float[] runningMax = FloatStream.of(1f, 5f, 3f, 7f, 2f)
     *     .scan(Float::max)
     *     .toArray();   // returns [1.0, 5.0, 5.0, 7.0, 7.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * <p>The first successfully read source element initializes the result without invoking the accumulator.</p>
     *
     * @param accumulator a {@code FloatBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code FloatStream} consisting of the results of the scan operation on the elements of the original stream.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(BinaryOperator)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract FloatStream scan(final FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a scan (also known as prefix sum, cumulative sum, running total, or integral) operation on the elements of the stream.
     * The scan operation takes an initial value and a binary operator (the accumulator) and applies it cumulatively on the stream elements,
     * successively combining each element in order from the start to produce a stream of accumulated results.
     *
     * For example, given a stream of numbers [1, 2, 3, 4], an initial value of 10, and an accumulator that performs addition,
     * the output would be a stream of numbers [11, 13, 16, 20].
     * This is an intermediate operation.
     * This operation is sequential only, even when called on a parallel stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] withInit = FloatStream.of(1f, 2f, 3f, 4f)
     *     .scan(10f, (a, b) -> a + b)
     *     .toArray();   // returns [11.0, 13.0, 16.0, 20.0]
     *
     * float[] cumulativeWithBase = FloatStream.of(1f, 2f, 3f)
     *     .scan(100f, (a, b) -> a * b)
     *     .toArray();   // returns [100.0, 200.0, 600.0]
     *
     * float[] emptyWithInit = FloatStream.empty()
     *     .scan(10f, (a, b) -> a + b)
     *     .toArray();   // returns [] (empty array, init is not included for empty stream)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @param init the initial value. It's only used once by the accumulator to calculate the first element in the returned stream.
     *        It will be ignored if this stream is empty and won't be the first element of the returned stream.
     * @param accumulator a {@code FloatBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code FloatStream} consisting of the results of the scan operation on the elements of the original stream.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(Object, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract FloatStream scan(final float init, final FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a scan (also known as prefix sum, cumulative sum, running total, or integral) operation on the elements of the stream.
     * The scan operation takes an initial value and a binary operator (the accumulator) and applies it cumulatively on the stream elements,
     * successively combining each element in order from the start to produce a stream of accumulated results.
     *
     * This is an intermediate operation.
     * This operation is sequential only, even when called on a parallel stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] withInitIncluded = FloatStream.of(1f, 2f, 3f)
     *     .scan(10f, true, (a, b) -> a + b)
     *     .toArray();   // returns [10.0, 11.0, 13.0, 16.0] (init value included)
     *
     * float[] withInitNotIncluded = FloatStream.of(1f, 2f, 3f)
     *     .scan(10f, false, (a, b) -> a + b)
     *     .toArray();   // returns [11.0, 13.0, 16.0] (init value not included)
     *
     * float[] emptyIncluded = FloatStream.empty()
     *     .scan(10f, true, (a, b) -> a + b)
     *     .toArray();   // returns [10.0] (only init value)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @param init the initial value used as the starting accumulated value. When {@code initIncluded} is {@code true}, it is also emitted as the first element of the returned stream.
     * @param initIncluded a boolean value that determines if the initial value should be included as the first element in the returned stream.
     * @param accumulator a {@code FloatBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code FloatStream} consisting of the results of the scan operation on the elements of the original stream.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(Object, boolean, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract FloatStream scan(final float init, final boolean initIncluded, final FloatBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the specified elements followed by the elements of this stream.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] result = FloatStream.of(3f, 4f, 5f)
     *     .prepend(1f, 2f)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0]
     *
     * float[] withHeader = FloatStream.of(10f, 20f)
     *     .prepend(0f)
     *     .toArray();   // returns [0.0, 10.0, 20.0]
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
    public abstract FloatStream prepend(final float... a) throws IllegalStateException;

    /**
     * Returns a stream consisting of the elements of this stream with the specified elements appended.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] result = FloatStream.of(1f, 2f, 3f)
     *     .append(4f, 5f)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0]
     *
     * float[] withTrailer = FloatStream.of(10f, 20f)
     *     .append(99f)
     *     .toArray();   // returns [10.0, 20.0, 99.0]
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
    public abstract FloatStream append(final float... a) throws IllegalStateException;

    /**
     * Returns a stream consisting of this stream's elements when it is non-empty, or the specified elements when it is empty.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] nonEmpty = FloatStream.of(1f, 2f, 3f)
     *     .appendIfEmpty(99f, 100f)
     *     .toArray();   // returns [1.0, 2.0, 3.0]
     *
     * float[] empty = FloatStream.empty()
     *     .appendIfEmpty(99f, 100f)
     *     .toArray();   // returns [99.0, 100.0]
     *
     * float[] filtered = FloatStream.of(1f, 2f, 3f)
     *     .filter(f -> f > 10)
     *     .appendIfEmpty(0f)
     *     .toArray();   // returns [0.0] (stream was empty after filtering)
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
    public abstract FloatStream appendIfEmpty(final float... a) throws IllegalStateException;

    /**
     * Returns a FloatStream consisting of the top n elements of this stream, according to the natural order of the elements.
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
     * float[] top3 = FloatStream.of(5f, 2f, 8f, 1f, 9f, 3f)
     *     .top(3)
     *     .toArray();   // returns the 3 largest values: [9.0, 8.0, 5.0] (order not guaranteed)
     *
     * float[] top5 = FloatStream.of(1f, 2f, 3f)
     *     .top(5)
     *     .toArray();   // returns all 3 elements (fewer than n)
     *
     * double sum = FloatStream.of(10f, 20f, 5f, 15f, 30f)
     *     .top(2)
     *     .sum();   // returns 50.0 (sum of top 2: 30 + 20)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; buffers up to {@code n} elements.
     *
     * @param n the number of elements to return
     * @return a new FloatStream containing the top n elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @SequentialOnly
    @IntermediateOp
    public abstract FloatStream top(int n) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a FloatStream consisting of the top n elements of this stream compared by the provided Comparator.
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
     * float[] top3Natural = FloatStream.of(5f, 2f, 8f, 1f, 9f, 3f)
     *     .top(3, Comparator.naturalOrder())
     *     .toArray();   // returns the 3 largest values: [9.0, 8.0, 5.0] (order not guaranteed)
     *
     * float[] top2Reversed = FloatStream.of(5f, 2f, 8f, 1f, 9f)
     *     .top(2, Comparator.reverseOrder())
     *     .toArray();   // returns the 2 smallest values (largest under reverse order): [1.0, 2.0] (order not guaranteed)
     *
     * float[] custom = FloatStream.of(-5f, -2f, 8f, -1f, 9f)
     *     .top(3, Comparator.comparingDouble(Math::abs))
     *     .toArray();   // returns [9.0, 8.0, -5.0] (top 3 by absolute value, order not guaranteed)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; buffers up to {@code n} elements,
     * except that an unsorted array-backed stream may select the result in a copy of all its elements (for
     * {@code Comparators.naturalOrder()} and {@code n > 64}).
     *
     * @param n the number of elements to return
     * @param comparator a comparator to order the elements
     * @return a new FloatStream containing the top n elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative, or if {@code comparator} is {@code null}.
     */
    @SequentialOnly
    @IntermediateOp
    public abstract FloatStream top(final int n, Comparator<? super Float> comparator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a FloatList containing all the elements of this stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatStream.of(1.1f, 2.2f, 3.3f, 4.4f)
     *     .filter(f -> f > 2.0f)
     *     .toFloatList();   // returns FloatList: [2.2, 3.3, 4.4]
     *
     * FloatList emptyList = FloatStream.empty().toFloatList();   // returns empty FloatList
     *
     * FloatList withNaN = FloatStream.of(1.0f, Float.NaN, 3.0f)
     *     .toFloatList();   // returns FloatList: [1.0, NaN, 3.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; buffers all elements in memory.
     *
     * @return a FloatList containing all stream elements
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract FloatList toFloatList() throws IllegalStateException;

    /**
     * Returns a Map where keys are generated by the keyMapper function and values are generated by the valueMapper function.
     *
     * <p>If the mapped keys contain duplicates (according to {@link Object#equals(Object)}), an
     * {@code IllegalStateException} is thrown. Use
     * {@link #toMap(Throwables.FloatFunction, Throwables.FloatFunction, BinaryOperator)} when duplicate keys are possible.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = FloatStream.of(1.5f, 2.7f, 3.9f)
     *     .toMap(f -> "key" + (int)f, f -> (int)(f * 10));
     *     // returns {"key1"=15, "key2"=27, "key3"=39}
     *
     * Map<Integer, String> formatted = FloatStream.of(10.5f, 20.3f, 30.8f)
     *     .toMap(f -> (int)f, f -> String.format(Locale.ROOT, "%.2f", f));
     *     // returns {10="10.50", 20="20.30", 30="30.80"}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of the map keys
     * @param <V> the type of the map values
     * @param <E> the type of exception that the keyMapper may throw
     * @param <E2> the type of exception that the valueMapper may throw
     * @param keyMapper a function to produce keys for the map
     * @param valueMapper a function to produce values for the map
     * @return a Map containing the mapped key-value pairs
     * @throws IllegalStateException if the stream is already closed, or if duplicate keys are encountered
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper} is {@code null}
     * @throws E if the keyMapper throws an exception
     * @throws E2 if the valueMapper throws an exception
     * @see Collectors#toMap(Function, Function)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(Throwables.FloatFunction<? extends K, E> keyMapper,
            Throwables.FloatFunction<? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2;

    /**
     * Returns a Map where keys are generated by the keyMapper function and values are generated by the valueMapper function, using the provided map factory.
     *
     * <p>If the mapped keys contain duplicates (according to the result map's key-equivalence rules), an
     * {@code IllegalStateException} is thrown. Use
     * {@link #toMap(Throwables.FloatFunction, Throwables.FloatFunction, BinaryOperator, Supplier)} when duplicate keys are possible.
     *
     * <p><b>Note:</b> supply {@code mapFactory} as a lambda (or a method call such as {@code Suppliers.ofTreeMap()}),
     * not as a constructor reference. A constructor reference such as {@code LinkedHashMap::new} is <i>inexact</i>, so
     * the compiler cannot choose between this overload and
     * {@link #toMap(Throwables.FloatFunction, Throwables.FloatFunction, BinaryOperator)} and reports
     * {@code reference to toMap is ambiguous}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LinkedHashMap<Integer, String> orderedMap = FloatStream.of(3.5f, 1.2f, 2.8f)
     *     .toMap(f -> (int)f, f -> String.valueOf(f), () -> new LinkedHashMap<Integer, String>());
     *     // returns LinkedHashMap preserving insertion order: {3="3.5", 1="1.2", 2="2.8"}
     *
     * TreeMap<Integer, Double> sortedMap = FloatStream.of(5.5f, 2.2f, 8.8f)
     *     .toMap(f -> (int)f, f -> (double)f, Suppliers.ofTreeMap());
     *     // returns TreeMap with sorted keys and widened float values: {2=2.200000047683716, 5=5.5, 8=8.800000190734863}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of the map keys
     * @param <V> the type of the map values
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception that the keyMapper may throw
     * @param <E2> the type of exception that the valueMapper may throw
     * @param keyMapper a function to produce keys for the map
     * @param valueMapper a function to produce values for the map
     * @param mapFactory a supplier providing a new Map into which the results will be inserted
     * @return a Map containing the mapped key-value pairs
     * @throws IllegalStateException if the stream is already closed, or if duplicate keys are encountered
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mapFactory} is {@code null}
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the keyMapper throws an exception
     * @throws E2 if the valueMapper throws an exception
     * @see Collectors#toMap(Function, Function, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.FloatFunction<? extends K, E> keyMapper,
            Throwables.FloatFunction<? extends V, E2> valueMapper, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Returns a Map where keys are generated by the keyMapper function and values are generated by the valueMapper function, with a merge function to handle duplicate keys.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum values for duplicate keys
     * Map<Integer, Integer> summed = FloatStream.of(1.5f, 1.7f, 2.3f, 2.8f, 1.2f)
     *     .toMap(f -> (int)f, f -> (int)(f * 10), Integer::sum);
     *     // returns {1=44, 2=51} (15+17+12=44, 23+28=51)
     *
     * // Keep maximum value for duplicate keys
     * Map<Integer, Float> maxValues = FloatStream.of(1.5f, 1.9f, 2.3f, 2.1f)
     *     .toMap(f -> (int)f, f -> f, Float::max);
     *     // returns {1=1.9f, 2=2.3f}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of the map keys
     * @param <V> the type of the map values
     * @param <E> the type of exception that the keyMapper may throw
     * @param <E2> the type of exception that the valueMapper may throw
     * @param keyMapper a function to produce keys for the map
     * @param valueMapper a function to produce values for the map
     * @param mergeFunction a function to resolve collisions between values associated with the same key
     * @return a Map containing the mapped key-value pairs
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction} is {@code null}
     * @throws E if the keyMapper throws an exception
     * @throws E2 if the valueMapper throws an exception
     * @see Collectors#toMap(Function, Function, BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(Throwables.FloatFunction<? extends K, E> keyMapper,
            Throwables.FloatFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction)
            throws IllegalStateException, IllegalArgumentException, E, E2;

    /**
     * Returns a Map where keys are generated by the keyMapper function and values are generated by the valueMapper function, with a merge function to handle duplicate keys, using the provided map factory.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum values for duplicate keys in a TreeMap
     * TreeMap<Integer, Integer> sortedSummed = FloatStream.of(3.5f, 1.7f, 2.3f, 3.8f, 1.2f)
     *     .toMap(f -> (int)f, f -> (int)(f * 10), Integer::sum, Suppliers.ofTreeMap());
     *     // returns TreeMap {1=29, 2=23, 3=73}
     *
     * // Keep first occurrence for duplicate keys in LinkedHashMap
     * LinkedHashMap<Integer, Float> firstValues = FloatStream.of(1.5f, 2.3f, 1.9f, 2.1f)
     *     .toMap(f -> (int)f, f -> f, (v1, v2) -> v1, () -> new LinkedHashMap<Integer, Float>());
     *     // returns LinkedHashMap {1=1.5f, 2=2.3f}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of the map keys
     * @param <V> the type of the map values
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception that the keyMapper may throw
     * @param <E2> the type of exception that the valueMapper may throw
     * @param keyMapper a function to produce keys for the map
     * @param valueMapper a function to produce values for the map
     * @param mergeFunction a function to resolve collisions between values associated with the same key
     * @param mapFactory a supplier providing a new Map into which the results will be inserted
     * @return a Map containing the mapped key-value pairs
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction}, {@code mapFactory} is {@code null}
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the keyMapper throws an exception
     * @throws E2 if the valueMapper throws an exception
     * @see Collectors#toMap(Function, Function, BinaryOperator, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.FloatFunction<? extends K, E> keyMapper,
            Throwables.FloatFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Groups the elements of this stream by a classifier function and collects them using the specified downstream collector.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group by integer part and count occurrences
     * Map<Integer, Long> counts = FloatStream.of(1.2f, 1.8f, 2.3f, 2.7f, 3.1f)
     *     .groupTo(f -> (int)f, Collectors.counting());
     *     // returns {1=2, 2=2, 3=1}
     *
     * // Group by range and collect to list
     * Map<String, List<Float>> rangeGroups = FloatStream.of(0.5f, 1.5f, 2.5f, 3.5f, 4.5f)
     *     .groupTo(f -> f < 2 ? "low" : f < 4 ? "mid" : "high",
     *              Collectors.mapping(Float::valueOf, Collectors.toList()));
     *     // returns {"low"=[0.5, 1.5], "mid"=[2.5, 3.5], "high"=[4.5]}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported};
     * maintains a downstream accumulation result for each key; additional buffering depends on the collector.
     *
     * @param <K> the type of the keys
     * @param <D> the result type of the downstream reduction
     * @param <E> the type of exception that the keyMapper may throw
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
    public abstract <K, D, E extends Exception> Map<K, D> groupTo(Throwables.FloatFunction<? extends K, E> keyMapper,
            final Collector<? super Float, ?, D> downstream) throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Groups the elements of this stream by a classifier function and collects them using the specified downstream collector and map factory.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group by integer part into sorted TreeMap with sum of values
     * TreeMap<Integer, Double> sortedSums = FloatStream.of(1.2f, 2.8f, 1.7f, 2.3f)
     *     .groupTo(f -> (int)f,
     *              Collectors.summingDouble(Float::doubleValue),
     *              Suppliers.ofTreeMap());
     *     // returns TreeMap with sums approximately {1=2.9, 2=5.1}
     *
     * // Group into LinkedHashMap preserving encounter order
     * LinkedHashMap<String, Set<Float>> orderedGroups = FloatStream.of(1.1f, 2.2f, 1.5f, 2.8f)
     *     .groupTo(f -> f < 2 ? "small" : "large",
     *              Collectors.mapping(Float::valueOf, Collectors.toSet()),
     *              () -> new LinkedHashMap<String, Set<Float>>());
     *     // returns LinkedHashMap {"small"=[1.1, 1.5], "large"=[2.2, 2.8]} (keys in encounter order; the order within each Set is unspecified)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported};
     * maintains a downstream accumulation result for each key; additional buffering depends on the collector.
     *
     * @param <K> the type of the keys
     * @param <D> the result type of the downstream reduction
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception that the keyMapper may throw
     * @param keyMapper a classifier function mapping input elements to keys; a {@code null} key is allowed
     *        when the map created by {@code mapFactory} permits it
     * @param downstream a Collector implementing the downstream reduction
     * @param mapFactory a supplier providing a new Map into which the results will be inserted
     * @return a Map containing the results of the group-by operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream}, or {@code mapFactory} is {@code null}
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the keyMapper throws an exception
     * @see Collectors#groupingBy(Function, Collector, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, D, M extends Map<K, D>, E extends Exception> M groupTo(Throwables.FloatFunction<? extends K, E> keyMapper,
            final Collector<? super Float, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E;

    /**
     * Performs a reduction on the elements of this stream, using the provided identity value and
     * accumulator function, and returns the reduced value.
     * The accumulator function takes two parameters: the current accumulated value (starting from
     * {@code identity}) and the current stream element.
     *
     * <p>If the stream is empty, {@code identity} is returned. The {@code identity} value must be
     * an identity for the accumulator function, i.e., for all {@code t},
     * {@code accumulator.applyAsFloat(identity, t) == t} (and {@code accumulator.applyAsFloat(t, identity) == t}
     * for parallel streams), because parallel execution seeds each active worker with {@code identity}.
     * The {@code accumulator} function must be associative (and commutative on parallel streams).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float sum = FloatStream.of(1.5f, 2.5f, 3.5f)
     *     .reduce(0f, (a, b) -> a + b);   // returns 7.5f
     *
     * // Empty stream returns identity
     * FloatStream.empty().reduce(0f, (a, b) -> a + b);   // returns 0.0f
     *
     * float product = FloatStream.of(2f, 3f, 4f)
     *     .reduce(1f, (a, b) -> a * b);   // returns 24f
     *
     * float max = FloatStream.of(1.1f, 5.5f, 3.3f)
     *     .reduce(Float.NEGATIVE_INFINITY, Float::max);   // returns 5.5f
     *
     * // NaN propagation: any NaN operand produces NaN
     * FloatStream.of(1.0f, Float.NaN, 3.0f).reduce(Float.NEGATIVE_INFINITY, Float::max);   // returns NaN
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
    public abstract float reduce(float identity, FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a reduction on the elements of this stream, using the provided accumulator function, and returns the reduced value.
     * The accumulator function takes two parameters: the current reduced value and the current stream element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalFloat sum = FloatStream.of(1.5f, 2.5f, 3.5f)
     *     .reduce((a, b) -> a + b);   // returns OptionalFloat.of(7.5f)
     *
     * OptionalFloat min = FloatStream.of(5.5f, 2.2f, 8.8f)
     *     .reduce(Float::min);   // returns OptionalFloat.of(2.2f)
     *
     * OptionalFloat empty = FloatStream.empty()
     *     .reduce((a, b) -> a + b);   // returns OptionalFloat.empty()
     *
     * // NaN propagation
     * FloatStream.of(1.0f, Float.NaN, 3.0f).reduce(Float::max);   // returns OptionalFloat[NaN]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param accumulator the function for combining the current reduced value and the current stream element
     * @return an OptionalFloat describing the result of the reduction. If the stream is empty, an empty {@code OptionalFloat} is returned.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract OptionalFloat reduce(FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a mutable reduction operation on the elements of this stream using a supplier, accumulator, and combiner.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Float> list = FloatStream.of(1.1f, 2.2f, 3.3f)
     *     .collect(ArrayList::new, List::add, List::addAll);   // returns [1.1, 2.2, 3.3]
     *
     * FloatList floatList = FloatStream.of(1.5f, 2.5f, 3.5f)
     *     .collect(FloatList::new, FloatList::add, FloatList::addAll);   // returns FloatList [1.5, 2.5, 3.5]
     *
     * StringBuilder sb = FloatStream.of(1f, 2f, 3f)
     *     .collect(StringBuilder::new,
     *              (builder, f) -> builder.append(f).append(" "),
     *              StringBuilder::append);   // returns "1.0 2.0 3.0 "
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
    public abstract <R> R collect(Supplier<R> supplier, ObjFloatConsumer<? super R> accumulator, BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Performs a mutable reduction operation on the elements of this stream using a supplier and accumulator.
     *
     * <p>Only call this method when the returned type {@code R} is one of these types: {@code Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}.
     * Otherwise, please call {@link #collect(Supplier, ObjFloatConsumer, BiConsumer)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Float> list = FloatStream.of(1.1f, 2.2f, 3.3f)
     *     .collect(ArrayList::new, List::add);   // returns [1.1, 2.2, 3.3]
     *
     * FloatList floatList = FloatStream.of(1.5f, 2.5f, 3.5f)
     *     .collect(FloatList::new, FloatList::add);   // returns FloatList [1.5, 2.5, 3.5]
     *
     * Set<Float> set = FloatStream.of(1f, 2f, 1f, 3f)
     *     .collect(HashSet::new, Set::add);   // returns [1.0, 2.0, 3.0]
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
     *         {@link #collect(Supplier, ObjFloatConsumer, BiConsumer)} with an explicit combiner.
     * @see #collect(Supplier, ObjFloatConsumer, BiConsumer)
     * @see Stream#collect(Supplier, BiConsumer)
     * @see Stream#collect(Supplier, BiConsumer, BiConsumer)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <R> R collect(Supplier<R> supplier, ObjFloatConsumer<? super R> accumulator)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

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
     * FloatStream.of(1.1f, 2.2f, 3.3f, 4.4f, 5.5f)
     *     .forEach(System.out::println);
     * // prints: 1.1, 2.2, 3.3, 4.4, 5.5 (each on a new line)
     *
     * FloatList collected = new FloatList();
     * FloatStream.of(1.0f, 2.0f, 3.0f).forEach(collected::add);
     * collected.toArray();                                // returns [1.0, 2.0, 3.0]
     *
     * FloatStream.empty().forEach(System.out::println);   // prints nothing
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the action may throw
     * @param action a non-interfering action to perform on the elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws E if the action throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> void forEach(final Throwables.FloatConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Performs an action for each element of this stream, passing the element's index as well.
     *
     * <p>This is a terminal operation that closes the stream after execution.
     *
     * <p>The behavior of this operation is explicitly nondeterministic for parallel streams.
     * For parallel stream pipelines, this operation does not guarantee to respect the encounter
     * order of the stream, as doing so would sacrifice the benefit of parallelism.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream.of(10.5f, 20.5f, 30.5f)
     *     .forEachIndexed((index, value) ->
     *         System.out.println("Element at index " + index + ": " + value));
     * // prints:
     * // Element at index 0: 10.5
     * // Element at index 1: 20.5
     * // Element at index 2: 30.5
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the action may throw
     * @param action a non-interfering action to perform on the elements, taking both index and value
     *        &#9888;&#65039; On a parallel stream that index is an invocation counter shared by the
     *        workers, not the element's position; only sequential execution pairs an element with its
     *        true index. It is an {@code int}; if the stream contains more than {@code Integer.MAX_VALUE + 1}
     *        elements, an {@link ArithmeticException} is thrown.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws ArithmeticException if the element index overflows an {@code int}
     * @throws E if the action throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> void forEachIndexed(Throwables.IntFloatConsumer<E> action)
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
     * boolean hasLarge = FloatStream.of(1.1f, 2.2f, 3.3f, 4.4f)
     *     .anyMatch(f -> f > 3.0f);   // returns true
     *
     * boolean hasNegative = FloatStream.of(1f, 2f, 3f)
     *     .anyMatch(f -> f < 0);   // returns false
     *
     * boolean emptyAny = FloatStream.empty()
     *     .anyMatch(f -> true);   // returns false
     *
     * boolean hasNaN = FloatStream.of(1.0f, Float.NaN, 3.0f)
     *     .anyMatch(Float::isNaN);   // returns true
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate that tests each element
     * @return {@code true} if any elements of the stream match the provided predicate,
     *         otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean anyMatch(final Throwables.FloatPredicate<E> predicate)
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
     * boolean allPositive = FloatStream.of(1.1f, 2.2f, 3.3f)
     *     .allMatch(f -> f > 0);   // returns true
     *
     * boolean allLarge = FloatStream.of(1f, 2f, 3f)
     *     .allMatch(f -> f > 5f);   // returns false
     *
     * boolean emptyAll = FloatStream.empty()
     *     .allMatch(f -> false);   // returns true (vacuous truth)
     *
     * // NaN is not less than 0; NaN < 0 evaluates to false
     * boolean allNonNegative = FloatStream.of(1.0f, Float.NaN, 3.0f)
     *     .allMatch(f -> f >= 0);   // returns false (NaN >= 0 is false)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate that tests each element
     * @return {@code true} if either all elements of the stream match the provided predicate or
     *         the stream is empty, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean allMatch(final Throwables.FloatPredicate<E> predicate)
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
     * boolean noNegatives = FloatStream.of(1.1f, 2.2f, 3.3f)
     *     .noneMatch(f -> f < 0);   // returns true
     *
     * boolean noLarge = FloatStream.of(1f, 5f, 3f)
     *     .noneMatch(f -> f > 4f);   // returns false (5f matches)
     *
     * boolean emptyNone = FloatStream.empty()
     *     .noneMatch(f -> true);   // returns true (vacuous truth)
     *
     * // NaN comparisons: Float.isNaN must be used; NaN == NaN is false
     * boolean noNaN = FloatStream.of(1.0f, 2.0f, 3.0f)
     *     .noneMatch(Float::isNaN);   // returns true
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate that tests each element
     * @return {@code true} if either no elements of the stream match the provided predicate or
     *         the stream is empty, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean noneMatch(final Throwables.FloatPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns the first element of this stream wrapped in an {@code OptionalFloat}, or an empty
     * {@code OptionalFloat} if this stream is empty. This is a short-circuiting terminal operation:
     * it stops at the first element without processing the rest of the stream, which is then closed.
     *
     * <p>This method is an alias of {@link #first()} even in parallel: it reads the first element
     * from the current pipeline iterator. Sequential streams preserve encounter order; parallel
     * intermediate operations may already have reordered the original source. The {@code findFirst} name is kept to align with
     * the standard {@link java.util.stream.Stream#findFirst()} API naming conventions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalFloat first = FloatStream.of(1f, 2f, 3f).findFirst();  // returns OptionalFloat.of(1f)
     * OptionalFloat none = FloatStream.empty().findFirst();          // returns OptionalFloat.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return an {@code OptionalFloat} containing the first element of the stream, or an empty {@code OptionalFloat} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #first()
     * @see #findAny()
     * @see #findFirst(Throwables.FloatPredicate)
     * @see #findAny(Throwables.FloatPredicate)
     * @see #last()
     */
    @SequentialOnly
    @TerminalOp
    public OptionalFloat findFirst() throws IllegalStateException {
        assertNotClosed();

        return first();
    }

    /**
     * Returns the first element of this stream wrapped in an {@code OptionalFloat}, or an empty
     * {@code OptionalFloat} if this stream is empty. This is a short-circuiting terminal operation:
     * it stops at the first element without processing the rest of the stream, which is then closed.
     *
     * <p>This method is an alias of {@link #first()} even in parallel: it reads the first element
     * from the current pipeline iterator. Sequential streams preserve encounter order; parallel
     * intermediate operations may already have reordered the original source. Use {@link #findAny(Throwables.FloatPredicate)} for an
     * unordered parallel search. The {@code findAny} name is kept to align with the standard Stream API naming conventions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalFloat any = FloatStream.of(1f, 2f, 3f).findAny();  // returns OptionalFloat.of(1f)
     * OptionalFloat none = FloatStream.empty().findAny();        // returns OptionalFloat.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return an {@code OptionalFloat} containing the first element of the stream, or an empty {@code OptionalFloat} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #first()
     * @see #findFirst()
     * @see #findFirst(Throwables.FloatPredicate)
     * @see #findAny(Throwables.FloatPredicate)
     * @see #last()
     */
    @SequentialOnly
    @TerminalOp
    public OptionalFloat findAny() throws IllegalStateException {
        assertNotClosed();

        return first();
    }

    /**
     * Returns the first element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalFloat}, or an empty {@code OptionalFloat} if no element matches. This is a
     * short-circuiting terminal operation: it stops at the first match, and the stream is then closed.
     *
     * <p>When several elements match, the one at the smallest encounter-order index in the current
     * pipeline wins. Parallel intermediate operations may already have reordered the original source.
     * If that ordering guarantee is not needed,
     * {@link #findAny(Throwables.FloatPredicate)} may find a match faster in parallel.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalFloat firstMatch = FloatStream.of(1.5f, 3.0f, 4.5f, 6.0f)
     *     .findFirst(x -> x > 4);   // returns OptionalFloat.of(4.5f)
     * OptionalFloat none = FloatStream.of(1.0f, 2.0f, 3.0f)
     *     .findFirst(x -> x > 4);   // returns OptionalFloat.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalFloat} containing the first element that matches the predicate, or an empty {@code OptionalFloat} if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #findAny(Throwables.FloatPredicate)
     * @see #findLast(Throwables.FloatPredicate)
     * @see #findFirst()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalFloat findFirst(final Throwables.FloatPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns any element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalFloat}, or an empty {@code OptionalFloat} if no element matches. This is a
     * short-circuiting terminal operation: it stops as soon as a match is found, and the stream is then closed.
     *
     * <p>In sequential streams this behaves exactly like {@link #findFirst(Throwables.FloatPredicate)}. In parallel
     * streams there is no ordering guarantee: the matching element found first by any worker thread is
     * returned, so the result may differ between runs — which is what can make it faster than
     * {@link #findFirst(Throwables.FloatPredicate)} in parallel. (Note the contrast with the no-arg {@link #findAny()},
     * which is an alias of {@link #first()}.)</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalFloat anyMatch = FloatStream.of(1.5f, 3.0f, 4.5f, 6.0f)
     *     .findAny(x -> x > 4);   // returns a matching element, e.g. OptionalFloat.of(4.5f)
     * OptionalFloat none = FloatStream.of(1.0f, 2.0f, 3.0f)
     *     .findAny(x -> x > 4);   // returns OptionalFloat.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalFloat} containing a matching element, or an empty {@code OptionalFloat} if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #findFirst(Throwables.FloatPredicate)
     * @see #findLast(Throwables.FloatPredicate)
     * @see #findAny()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalFloat findAny(final Throwables.FloatPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns the last element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalFloat}, or an empty {@code OptionalFloat} if no element matches. This is a terminal
     * operation, and the stream is then closed.
     *
     * <p>Finding the last match generally requires traversing the source. Array-backed streams may
     * instead search backwards and stop at the first matching element. When several elements match,
     * the one at the largest encounter-order index in the current pipeline wins. Parallel
     * intermediate operations may already have reordered the original source.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalFloat lastMatch = FloatStream.of(1.5f, 3.0f, 4.5f, 6.0f)
     *     .findLast(x -> x > 4);   // returns OptionalFloat.of(6.0f)
     * OptionalFloat none = FloatStream.of(1.0f, 2.0f, 3.0f)
     *     .findLast(x -> x > 4);   // returns OptionalFloat.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalFloat} containing the last element that matches the predicate, or an empty {@code OptionalFloat} if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #findFirst(Throwables.FloatPredicate)
     * @see #findAny(Throwables.FloatPredicate)
     * @see #last()
     */
    @Beta
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalFloat findLast(final Throwables.FloatPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns an OptionalFloat describing the minimum element of this stream, or an empty {@code OptionalFloat} if the stream is empty.
     *
     * <p>If any element is {@code NaN}, the result is {@code NaN} wrapped in a present
     * {@code OptionalFloat}, following {@link Math#min(float, float)} semantics which propagate
     * {@code NaN}. An empty stream returns an empty {@code OptionalFloat}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream.of(5.5f, 2.3f, 8.1f, 1.7f, 9.2f).min();                        // returns OptionalFloat[1.7f]
     *
     * FloatStream.empty().min();                                                 // returns OptionalFloat.empty()
     *
     * // NaN propagates: any NaN makes the result NaN
     * FloatStream.of(1.0f, Float.NaN, 3.0f).min();                               // returns OptionalFloat[NaN]
     *
     * // -0.0f is less than +0.0f (per Math.min semantics)
     * FloatStream.of(-0.0f, 0.0f).min().getAsFloat();                            // returns -0.0f
     *
     * // Safe retrieval with default value
     * float minValue = FloatStream.of(10.5f, 20.3f, 30.8f).min().orElse(0.0f);   // returns 10.5f
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return an {@code OptionalFloat} containing the minimum element, or an empty {@code OptionalFloat} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalFloat min() throws IllegalStateException;

    /**
     * Returns an OptionalFloat describing the maximum element of this stream, or an empty {@code OptionalFloat} if the stream is empty.
     *
     * <p>If any element is {@code NaN}, the result is {@code NaN} wrapped in a present
     * {@code OptionalFloat}, following {@link Math#max(float, float)} semantics which propagate
     * {@code NaN}. An empty stream returns an empty {@code OptionalFloat}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream.of(5.5f, 2.3f, 8.1f, 1.7f, 9.2f).max();                        // returns OptionalFloat[9.2f]
     *
     * FloatStream.empty().max();                                                 // returns OptionalFloat.empty()
     *
     * // NaN propagates: any NaN makes the result NaN
     * FloatStream.of(1.0f, Float.NaN, 3.0f).max();                               // returns OptionalFloat[NaN]
     *
     * // Positive infinity is larger than any finite value; NaN would propagate
     * FloatStream.of(1.0f, Float.POSITIVE_INFINITY).max().getAsFloat();          // returns Float.POSITIVE_INFINITY
     *
     * // Safe retrieval with default value
     * float maxValue = FloatStream.of(10.5f, 20.3f, 30.8f).max().orElse(0.0f);   // returns 30.8f
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return an {@code OptionalFloat} containing the maximum element, or an empty {@code OptionalFloat} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalFloat max() throws IllegalStateException;

    /**
     * Returns the <i>k-th</i> largest element in the stream, using natural ordering consistent
     * with {@link Float#compare(float, float)} (which considers {@code NaN} greater than any
     * other value, including positive infinity).
     * If the stream is empty or the count of elements is less than {@code k}, an empty {@code OptionalFloat} is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the 2nd largest element
     * FloatStream.of(10.5f, 30.2f, 20.8f, 50.1f, 40.7f).kthLargest(2);   // returns OptionalFloat[40.7f]
     *
     * // Find the largest element (same as max)
     * FloatStream.of(5.5f, 2.3f, 8.1f, 1.7f).kthLargest(1);   // returns OptionalFloat[8.1f]
     *
     * // When k exceeds stream size
     * FloatStream.of(1.5f, 2.3f, 3.8f).kthLargest(5);   // returns OptionalFloat.empty()
     *
     * // Empty stream
     * FloatStream.empty().kthLargest(1);   // returns OptionalFloat.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; may buffer up to {@code k} elements,
     * except that an unsorted array-backed stream may select the result in a copy of all its elements.
     *
     * @param k the position (1-based) of the largest element to retrieve; must be positive
     * @return an {@code OptionalFloat} containing the k-th largest element, or an empty {@code OptionalFloat} if the stream is empty or contains fewer than {@code k} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is not positive.
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalFloat kthLargest(int k) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the sum of all elements in this stream as a double. This is a terminal operation.
     *
     * <p>The sum is computed by promoting each {@code float} element to {@code double} and
     * accumulating with compensated (Kahan) summation, which provides better precision than summing
     * in float. If any element is {@code Float.NaN} (promoted to {@code Double.NaN}), the result is
     * {@code NaN}. Returns {@code 0.0} if the stream is empty.
     *
     * <p><b>Note on precision:</b> Floating-point arithmetic may produce rounding errors. The result is returned
     * as a double to provide better precision than float. For exact decimal calculations, consider converting
     * to {@link java.math.BigDecimal}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double total = FloatStream.of(1.5f, 2.5f, 3.5f, 4.5f).sum();   // returns 12.0
     *
     * // Sum of measurements
     * float[] measurements = {10.5f, 20.3f, 30.7f};
     * double sum = FloatStream.of(measurements).sum();   // returns 61.5
     *
     * // NaN propagation
     * FloatStream.of(1.0f, Float.NaN, 3.0f).sum();   // returns NaN
     *
     * // Empty stream
     * FloatStream.empty().sum();   // returns 0.0
     *
     * // Negative zero and positive zero both sum to 0.0
     * FloatStream.of(-0.0f, 0.0f).sum();   // returns 0.0
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the sum of elements in this stream as a double, or {@code 0.0} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #average()
     * @see #reduce(float, FloatBinaryOperator)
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
     * <p>If any element is {@code Float.NaN} (promoted to {@code Double.NaN} during computation),
     * the result is {@code NaN} wrapped in a present {@code OptionalDouble}.
     * An empty stream returns an empty {@code OptionalDouble}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f).average();                  // returns OptionalDouble[3.0]
     *
     * FloatStream.of(10.5f, 20.3f, 30.8f).average();                           // returns a value approximately equal to 20.533333
     *
     * FloatStream.empty().average();                                           // returns OptionalDouble.empty()
     *
     * // NaN propagation
     * FloatStream.of(1.0f, Float.NaN, 3.0f).average();                         // returns OptionalDouble[NaN]
     *
     * // Safe retrieval with default value
     * double avg = FloatStream.of(98.5f, 87.3f).average().orElse(0.0);         // returns approximately 92.9
     *
     * // Infinity is handled
     * FloatStream.of(1.0f, Float.POSITIVE_INFINITY).average().getAsDouble();   // returns Double.POSITIVE_INFINITY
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
     * Returns statistics about the elements of this stream.
     * The statistics include count, sum, min, max, and average.
     *
     * <p>If any element is {@code NaN}, the min, max, sum and average are all {@code NaN}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatSummaryStatistics stats = FloatStream.of(1.5f, 2.3f, 3.7f, 4.2f, 5.8f).summaryStatistics();
     * System.out.println("Count: " + stats.getCount());      // count is 5
     * System.out.println("Sum: " + stats.getSum());          // sum is 17.5
     * System.out.println("Min: " + stats.getMin());          // min is 1.5
     * System.out.println("Max: " + stats.getMax());          // max is 5.8
     * System.out.println("Average: " + stats.getAverage());  // average is 3.5
     *
     * // NaN propagation in statistics
     * FloatStream.of(1f, Float.NaN, 3f).summaryStatistics();   // {min=NaN, max=NaN, count=3, sum=NaN, average=NaN}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a FloatSummaryStatistics containing various statistics about the elements
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract FloatSummaryStatistics summaryStatistics() throws IllegalStateException;

    /**
     * Returns a pair consisting of FloatSummaryStatistics for the elements of this stream,
     * and an Optional containing a map of percentiles if the stream is not empty.
     * To calculate the percentiles of the elements in the stream, all elements will be loaded into memory and sorted
     * (using parallel sort when this stream is parallel) if not already sorted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Pair<FloatSummaryStatistics, Optional<Map<Percentage, Float>>> result =
     *     FloatStream.of(1.5f, 2.3f, 3.7f, 4.2f, 5.8f, 6.1f, 7.9f, 8.5f, 9.2f, 10.0f)
     *         .summaryStatisticsAndPercentiles();
     *
     * FloatSummaryStatistics stats = result.left();
     * System.out.println("Count: " + stats.getCount());      // count is 10
     * System.out.println("Average: " + stats.getAverage());  // average is approximately 5.92
     *
     * Optional<Map<Percentage, Float>> percentiles = result.right();
     * if (percentiles.isPresent()) {
     *     Map<Percentage, Float> map = percentiles.get();
     *     System.out.println("Median (50th percentile): " + map.get(Percentage._50));
     *     System.out.println("90th percentile: " + map.get(Percentage._90));
     * }
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; buffers all elements in memory.
     *
     * @return a Pair where the first element is FloatSummaryStatistics and the second is an Optional containing a map of percentiles
     * @throws IllegalStateException if the stream is already closed
     */
    @ParallelSupported
    @TerminalOp
    public abstract Pair<FloatSummaryStatistics, Optional<Map<Percentage, Float>>> summaryStatisticsAndPercentiles() throws IllegalStateException;

    /**
     * Merges this stream with another FloatStream based on the provided selector function.
     *
     * <p>The merge step runs sequentially, while preserving parallel mode if this stream is parallel.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] merged = FloatStream.of(1f, 3f, 5f)
     *     .mergeWith(FloatStream.of(2f, 4f, 6f),
     *                (a, b) -> Float.compare(a, b) < 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0] (sorted merge)
     *
     * float[] alternate = FloatStream.of(10f, 20f, 30f)
     *     .mergeWith(FloatStream.of(1f, 2f),
     *                (a, b) -> MergeResult.TAKE_FIRST)
     *     .toArray();   // returns [10.0, 20.0, 30.0, 1.0, 2.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly sequential merge} (preserves parallel mode for downstream stages); does not buffer elements in memory.
     *
     * @param b the other FloatStream to merge with ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a new FloatStream containing the merged elements
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract FloatStream mergeWith(final FloatStream b, final FloatBiFunction<MergeResult> nextSelector)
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
     * FloatStream.of(1.0f, 2.0f, 3.0f)
     *            .zipWith(FloatStream.of(10.0f, 20.0f, 30.0f, 40.0f),
     *                     (a, b) -> a + b)
     *            .toArray();   // returns [11.0f, 22.0f, 33.0f]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the FloatStream to be combined with the current FloatStream. Must be {@code non-null}. Will be closed along with this stream.
     * @param zipFunction a FloatBinaryOperator that determines the combination of elements in the combined FloatStream.
     * @return a new FloatStream that is the result of combining the current FloatStream with the given FloatStream
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     * @see #zipWith(FloatStream, float, float, FloatBinaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream zipWith(FloatStream b, FloatBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Zips this stream with two other streams using the provided zip function.
     * This is an intermediate operation that combines elements from three streams.
     *
     * <p>The resulting stream will have the length of the shortest of the three streams.
     * If any stream is longer, its remaining elements are ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream.of(1.0f, 2.0f, 3.0f)
     *            .zipWith(FloatStream.of(10.0f, 20.0f), FloatStream.of(100.0f, 200.0f),
     *                     (a, b, c) -> a + b + c)
     *            .toArray();   // returns [111.0f, 222.0f]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the second FloatStream to be combined with the current FloatStream. Will be closed along with this FloatStream.
     * @param c the third FloatStream to be combined with the current FloatStream. Will be closed along with this FloatStream.
     * @param zipFunction a FloatTernaryOperator that determines the combination of elements in the combined FloatStream.
     * @return a new FloatStream that is the result of combining the current FloatStream with the given FloatStreams
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     * @see #zipWith(FloatStream, FloatStream, float, float, float, FloatTernaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream zipWith(FloatStream b, FloatStream c, FloatTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Zips this stream with the given stream using the provided zip function, with default values for missing elements.
     * This is an intermediate operation that combines elements from two streams pairwise.
     *
     * <p>The resulting stream will have the length of the longer of the two streams.
     * Default values are used when one stream runs out of elements before the other.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream.of(1.0f, 2.0f, 3.0f)
     *            .zipWith(FloatStream.of(10.0f), 0.0f, 0.0f, (a, b) -> a + b)
     *            .toArray();   // returns [11.0f, 2.0f, 3.0f]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the FloatStream to be combined with the current FloatStream. Will be closed along with this FloatStream.
     * @param valueForNoneA the default value to use for the current FloatStream when it runs out of elements
     * @param valueForNoneB the default value to use for the given FloatStream when it runs out of elements
     * @param zipFunction a FloatBinaryOperator that determines the combination of elements in the combined FloatStream.
     * @return a new FloatStream that is the result of combining the current FloatStream with the given FloatStream
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream zipWith(FloatStream b, float valueForNoneA, float valueForNoneB, FloatBinaryOperator zipFunction)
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
     * FloatStream.of(1.0f, 2.0f, 3.0f)
     *            .zipWith(FloatStream.of(10.0f), FloatStream.of(100.0f),
     *                     0.0f, 0.0f, 0.0f,
     *                     (a, b, c) -> a + b + c)
     *            .toArray();   // returns [111.0f, 2.0f, 3.0f]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the second FloatStream to be combined with the current FloatStream. Will be closed along with this FloatStream.
     * @param c the third FloatStream to be combined with the current FloatStream. Will be closed along with this FloatStream.
     * @param valueForNoneA the default value to use for the current FloatStream when it runs out of elements
     * @param valueForNoneB the default value to use for the second FloatStream when it runs out of elements
     * @param valueForNoneC the default value to use for the third FloatStream when it runs out of elements
     * @param zipFunction a FloatTernaryOperator that determines the combination of elements in the combined FloatStream.
     * @return a new FloatStream that is the result of combining the current FloatStream with the given FloatStreams
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream zipWith(FloatStream b, FloatStream c, float valueForNoneA, float valueForNoneB, float valueForNoneC,
            FloatTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Converts this FloatStream to a DoubleStream.
     *
     * <p>This method only runs sequentially, even in a parallel stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream doubleStream = FloatStream.of(1.1f, 2.2f, 3.3f)
     *     .asDoubleStream();   // returns [1.100000023841858, 2.200000047683716, 3.299999952316284]:
     *                          // widening exposes the float value exactly, it does not round to 1.1
     *
     * double sum = FloatStream.of(1f, 2f, 3f)
     *     .asDoubleStream()
     *     .sum();   // returns 6.0 (double)
     *
     * double[] array = FloatStream.of(1.5f, 2.5f, 3.5f)
     *     .asDoubleStream()
     *     .toArray();   // returns double[] {1.5, 2.5, 3.5}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a DoubleStream containing the elements of this stream converted to doubles
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream asDoubleStream() throws IllegalStateException;

    /**
     * Returns a Stream consisting of the elements of this stream, each boxed to a Float.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stream<Float> boxedStream = FloatStream.of(1.1f, 2.2f, 3.3f)
     *     .boxed();   // returns Stream<Float> of [1.1, 2.2, 3.3]
     *
     * List<Float> list = FloatStream.of(1f, 2f, 3f)
     *     .boxed()
     *     .collect(Collectors.toList());   // returns List<Float> [1.0, 2.0, 3.0]
     *
     * Stream<String> strings = FloatStream.of(1.5f, 2.5f, 3.5f)
     *     .boxed()
     *     .map(f -> "Value: " + f);   // returns Stream<String>
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a Stream consisting of the elements of this stream, each boxed to a Float
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<Float> boxed() throws IllegalStateException;

    /**
     * Returns an iterator over the elements of this stream.
     *
     * <p><b>Warning:</b> this method does not close the stream. Close it once the iteration is done - with
     * try-with-resources, as below - or the resources behind it may leak; a warning is logged when the stream has
     * close handlers. Prefer an eager terminal operation such as {@link #toArray()} when lazy pulling is not needed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FloatStream stream = FloatStream.of(1f, 2f, 3f)) {
     *     FloatIterator iter = stream.iterator();
     *
     *     while (iter.hasNext()) {
     *         float value = iter.nextFloat();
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
    public FloatIterator iterator() throws IllegalStateException {
        assertNotClosed();

        if (!isEmptyCloseHandlers(closeHandlers()) && logger.isWarnEnabled()) {
            logger.warn("Remember to close {} after iteration because it has close handlers", ClassUtil.getSimpleClassName(getClass()));
        }

        return iteratorEx();
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    abstract FloatIteratorEx iteratorEx() throws IllegalStateException;

    // private static final FloatStream EMPTY_STREAM = new ArrayFloatStream(N.EMPTY_FLOAT_ARRAY, true, null);

    /**
     * Returns an empty FloatStream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream emptyStream = FloatStream.empty();
     * long count = emptyStream.count();   // returns 0
     *
     * float sum = FloatStream.empty()
     *     .reduce(0f, (a, b) -> a + b);   // returns 0f
     *
     * FloatList list = FloatStream.empty().toFloatList();   // returns empty FloatList
     *
     * OptionalFloat min = FloatStream.empty().min();        // returns OptionalFloat.empty()
     * }</pre>
     *
     * @return an empty FloatStream
     */
    public static FloatStream empty() {
        return new ArrayFloatStream(N.EMPTY_FLOAT_ARRAY, true, null);
    }

    /**
     * Creates a new FloatStream that is supplied by the given supplier.
     * The supplier is invoked at most once, and its outcome is memoized: a successful result is reused, and a failure
     * is final - a later traversal rethrows it. Closing the returned stream never invokes the supplier: it closes the
     * stream the supplier returned, if any, and if the returned stream is closed without ever being traversed (by
     * {@code close()}, or by a terminal operation that needs no element, such as {@code limit(0).toArray()}), the
     * supplier is not invoked at all, so a supplier that opens a resource (a file, a JDBC cursor, &hellip;) opens nothing
     * in that case. Once the returned stream is closed, an iterator obtained from it before reports no further
     * elements, whether or not it had been traversed. A {@code null} result is treated as an empty stream.
     *
     * <p><b>Implementation Note:</b> a supplier that returns the deferred stream itself fails with {@code IllegalStateException}
     * instead of {@code StackOverflowError}; a stream derived from the deferred stream (for example {@code self.map(f)}) is
     * not detected (see {@link Stream#defer(Supplier)}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Lazy evaluation - supplier is called when the stream is consumed, not when it is only closed
     * FloatStream deferred = FloatStream.defer(() -> {
     *     System.out.println("Creating stream...");   // prints when stream is consumed
     *     return FloatStream.of(1.0f, 2.0f, 3.0f);
     * });
     *
     * // Deferring expensive computation
     * FloatStream expensive = FloatStream.defer(() ->
     *     FloatStream.of(computeExpensiveFloatArray()));
     *
     * // The first successfully supplied stream is memoized
     * double sum = deferred.sum();   // "Creating stream..." printed
     * }</pre>
     *
     * @param supplier the supplier that provides the FloatStream
     * @return a new FloatStream supplied by the given supplier
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @see Stream#defer(Supplier)
     */
    public static FloatStream defer(final Supplier<? extends FloatStream> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        // deep review 2026-11-30 (round 6, primitive defer): as Stream.defer (round 5, S-11) - the close handler never
        // invokes the supplier. Closing an untraversed deferred stream (close(), or an ordinary limit(0).toArray()) used
        // to call the supplier only to close what it returned, and a failing supplier made close() throw.
        final DeferredSupplier<FloatStream> deferred = deferredSupplier(supplier);

        final FloatIteratorEx.DeferredIterator iter = FloatIteratorEx.deferEx(() -> {
            final FloatStream source = deferred.get(); // null also when the deferred stream is already closed

            return source == null ? FloatIteratorEx.empty() : source.iteratorEx();
        });

        // deep review 2026-11-30 (round 6, primitive defer): as Stream.defer (round 5, S-12) - the handler also stops the
        // iterator, first, so that it is stopped even if closing the supplied stream fails. An iterator obtained before
        // close() went on delivering the elements of the closed supplied stream (or, first asked after the close, failed
        // with IllegalStateException); it now reports no further elements. Run-once: a derived stage reaches the handler
        // both through its inherited handlers and through the deferred stream's own close().
        final FloatStream result = FloatStream.of(iter).onClose(newCloseHandler((Runnable) () -> {
            iter.stop();
            deferred.closeSupplied();
        }));

        deferred.setDeferredStream(result);

        return result;
    }

    /**
     * Returns a FloatStream containing a single element if the specified value is not {@code null}, otherwise returns an empty FloatStream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Non-null value
     * FloatStream stream1 = FloatStream.ofNullable(3.14f);
     * stream1.count();   // returns 1
     *
     * // Null value
     * FloatStream stream2 = FloatStream.ofNullable(null);
     * stream2.count();   // returns 0
     *
     * // Useful for optional values
     * Float maybeValue = getMaybeFloat();
     * float result = FloatStream.ofNullable(maybeValue)
     *     .findFirst()
     *     .orElse(0.0f);
     * }</pre>
     *
     * @param e the Float value to create a stream from
     * @return a FloatStream containing the element if not {@code null}, otherwise an empty stream
     */
    public static FloatStream ofNullable(final Float e) {
        return e == null ? empty() : of(e);
    }

    /**
     * Returns a FloatStream containing the specified elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream stream = FloatStream.of(1.1f, 2.2f, 3.3f);
     * stream.forEach(System.out::println);   // prints: 1.1, 2.2, 3.3
     *
     * double sum = FloatStream.of(1f, 2f, 3f, 4f, 5f)
     *     .sum();   // returns 15.0 (as double)
     *
     * FloatStream single = FloatStream.of(42.5f);   // stream has a single element
     *
     * FloatStream fromArray = FloatStream.of(new float[]{1.5f, 2.5f, 3.5f});
     *
     * FloatStream empty = FloatStream.of(new float[]{});   // returns empty stream
     * }</pre>
     *
     * @param a the elements to be contained in the stream ({@code null} is treated as empty). The array is not copied:
     *        the stream reads it when it is traversed
     * @return a FloatStream containing the specified elements, or an empty stream if {@code a} is {@code null} or empty
     */
    public static FloatStream of(final float... a) {
        return N.isEmpty(a) ? empty() : new ArrayFloatStream(a);
    }

    /**
     * Returns a FloatStream containing elements from the specified array between the start (inclusive) and end (exclusive) indices.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] array = {1.0f, 2.0f, 3.0f, 4.0f, 5.0f};
     * FloatStream stream = FloatStream.of(array, 1, 4);
     * stream.toArray();   // returns [2.0f, 3.0f, 4.0f]
     *
     * // Process a subrange
     * double sum = FloatStream.of(array, 0, 3).sum();   // returns 6.0 (1.0 + 2.0 + 3.0)
     * }</pre>
     *
     * @param a the array from which to create the stream ({@code null} is treated as an array of length 0). The array
     *        is not copied: the stream reads it when it is traversed
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return a FloatStream containing the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than
     *         the array length, or {@code fromIndex} is greater than {@code toIndex}
     */
    public static FloatStream of(final float[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : new ArrayFloatStream(a, fromIndex, toIndex);
    }

    /**
     * Returns a FloatStream containing the unboxed elements from the specified Float array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Float[] boxedArray = {1.5f, 2.5f, 3.5f, null, 4.5f};
     * FloatStream stream = FloatStream.of(boxedArray);
     * // Note: null values are unboxed to 0f
     *
     * Float[] numbers = {10.5f, 20.3f, 30.8f};
     * double sum = FloatStream.of(numbers).sum();   // returns 61.599998474121094, not exactly 61.6
     * }</pre>
     *
     * @param a the Float array to create a stream from ({@code null} is treated as empty)
     * @return a FloatStream containing the unboxed elements ({@code null} elements are unboxed to {@code 0f})
     */
    public static FloatStream of(final Float[] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).mapToFloat(FF.unbox());
    }

    /**
     * Returns a FloatStream containing the unboxed elements from the specified Float array between the start (inclusive) and end (exclusive) indices.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Float[] boxedArray = {1.5f, 2.5f, 3.5f, 4.5f, 5.5f};
     * FloatStream stream = FloatStream.of(boxedArray, 1, 4);
     * stream.toArray();   // returns [2.5f, 3.5f, 4.5f]
     *
     * // Process a subrange of boxed Floats
     * double avg = FloatStream.of(boxedArray, 0, 3).average().orElse(0.0);   // returns 2.5
     * }</pre>
     *
     * @param a the Float array from which to create the stream ({@code null} is treated as an array of length 0)
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return a FloatStream containing the specified range of unboxed elements ({@code null} elements are unboxed to {@code 0f})
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than
     *         the array length, or {@code fromIndex} is greater than {@code toIndex}
     */
    public static FloatStream of(final Float[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : Stream.of(a, fromIndex, toIndex).mapToFloat(FF.unbox());
    }

    /**
     * Returns a FloatStream containing the unboxed elements from the specified collection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Float> list = Arrays.asList(1.5f, 2.5f, 3.5f, 4.5f);
     * FloatStream stream = FloatStream.of(list);
     * double sum = stream.sum();   // returns 12.0
     *
     * Set<Float> set = new HashSet<>(Arrays.asList(5.5f, 6.5f, 7.5f));
     * float max = FloatStream.of(set).max().orElse(0f);   // returns 7.5f
     * }</pre>
     *
     * @param c the collection of Float values ({@code null} is treated as empty)
     * @return a FloatStream containing the unboxed elements from the collection ({@code null} elements are unboxed to {@code 0f})
     */
    public static FloatStream of(final Collection<? extends Float> c) {
        return N.isEmpty(c) ? empty() : Stream.of(c).mapToFloat(FF.unbox());
    }

    /**
     * Returns a FloatStream with elements from the specified FloatIterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iterator = FloatIterator.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f);
     * FloatStream stream = FloatStream.of(iterator);
     * double sum = stream.sum();   // returns 15.0
     *
     * // From a custom iterator
     * FloatIterator custom = new FloatIterator() {
     *     private int count = 0;
     *     public boolean hasNext() { return count < 3; }
     *     public float nextFloat() { return (++count) * 1.5f; }
     * };
     * FloatStream.of(custom).toArray();   // returns [1.5f, 3.0f, 4.5f]
     * }</pre>
     *
     * @param iterator the FloatIterator to create a stream from (may be {@code null})
     * @return a FloatStream containing elements from the iterator, or an empty stream if iterator is null
     */
    public static FloatStream of(final FloatIterator iterator) {
        return iterator == null ? empty() : new IteratorFloatStream(iterator);
    }

    /**
     * Returns a FloatStream containing elements from the specified {@link FloatBuffer},
     * reading from the buffer's current {@link FloatBuffer#position() position} (inclusive)
     * to its {@link FloatBuffer#limit() limit} (exclusive). Returns an empty stream if
     * {@code buf} is {@code null}.
     *
     * <p>The window {@code [position, limit)} is fixed when this method is called. The elements are read from the
     * buffer when the stream is traversed (directly from its backing array when {@link FloatBuffer#hasArray()} is
     * {@code true}, otherwise by absolute {@code get(int)} on a {@link FloatBuffer#duplicate() duplicate} taken when this
     * method is called), so the stream is a live view of that window: a write to the buffer is seen by elements not
     * yet read. This method never changes the buffer's position or limit, and changing them afterwards (for example
     * with {@code limit(n)}, {@code flip()} or {@code clear()}) does not affect the stream, so the buffer remains
     * usable right away.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatBuffer buffer = FloatBuffer.wrap(new float[]{1.0f, 2.0f, 3.0f, 4.0f, 5.0f});
     * FloatStream stream = FloatStream.of(buffer);
     * double sum = stream.sum();   // returns 15.0
     *
     * // With position and limit
     * FloatBuffer subBuffer = FloatBuffer.wrap(new float[]{1.0f, 2.0f, 3.0f, 4.0f, 5.0f});
     * subBuffer.position(1).limit(4);
     * FloatStream.of(subBuffer).toArray();   // returns [2.0f, 3.0f, 4.0f]
     * }</pre>
     *
     * @param buf the FloatBuffer to create a stream from (may be {@code null})
     * @return a FloatStream over elements in {@code buf} from {@code position} (inclusive)
     *         to {@code limit} (exclusive), or an empty stream if {@code buf} is {@code null}
     */
    public static FloatStream of(final FloatBuffer buf) {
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
            return IntStream.empty().mapToFloat(i -> 0f);
        }

        // Read through a duplicate taken now: it shares the content (so the stream stays a live view) but has its own
        // position and limit, so a later limit(n)/flip()/clear() on the caller's buffer cannot shrink the window under
        // the stream - get(int) checks the CURRENT limit and would throw mid-traversal. The array path above is immune.
        final FloatBuffer view = buf.duplicate();

        // Keep one run-once no-op close handler (not EMPTY_CLOSE_HANDLER, which counts as none) so iterator()'s close
        // warning and onClose()/close() behaviour stay consistent with the original range().map*(view::get) shape.
        final Collection<LocalRunnable> closeHandlers = mergeCloseHandlers(() -> {
            // the internal range stream's close(): nothing to release
        }, null);

        // Local class avoids capturing view/buf in synthetic final fields so the buffer is released on exhaustion.
        final class BufferIterator extends FloatIteratorEx {
            private FloatBuffer buffer;
            private int cursor;
            private final int toIndex;

            BufferIterator(final FloatBuffer buffer) {
                this.buffer = buffer;
                this.cursor = buffer.position();
                this.toIndex = buffer.limit();
            }

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final float ret = buffer.get(cursor++);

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
            public float[] toArray() {
                if (cursor >= toIndex) {
                    return N.EMPTY_FLOAT_ARRAY; // what the inherited toList().trimToSize().internalArray() returned
                }

                final float[] result = new float[toIndex - cursor];
                buffer.get(cursor, result);
                cursor = toIndex;
                buffer = null;
                return result;
            }

            @Override
            public FloatList toList() {
                return FloatList.of(toArray());
            }
        }

        return new IteratorFloatStream(new BufferIterator(view), closeHandlers);
    }

    private static final Function<float[][], FloatStream> flattMapper = FloatStream::flatten;

    /**
     * Returns a FloatStream containing all elements from the two-dimensional array, flattened row by row.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[][] matrix = {{1f, 2f, 3f}, {4f, 5f, 6f}, {7f, 8f, 9f}};
     * float[] flattened = FloatStream.flatten(matrix)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0]
     *
     * float[][] jaggedArray = {{1f, 2f}, {3f, 4f, 5f}, {6f}};
     * double sum = FloatStream.flatten(jaggedArray)
     *     .sum();   // returns 21.0
     * }</pre>
     *
     * @param a the two-dimensional array to flatten; a {@code null} array and {@code null} rows are treated as empty
     * @return a FloatStream containing all elements from the array
     */
    public static FloatStream flatten(final float[][] a) {
        return N.isEmpty(a) ? empty() : concat(a);
    }

    /**
     * Returns a FloatStream containing all elements from the two-dimensional array, flattened either row by row or column by column.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[][] matrix = {{1f, 2f, 3f}, {4f, 5f, 6f}, {7f, 8f, 9f}};
     * float[] horizontal = FloatStream.flatten(matrix, false)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0] (row by row)
     *
     * float[] vertical = FloatStream.flatten(matrix, true)
     *     .toArray();   // returns [1.0, 4.0, 7.0, 2.0, 5.0, 8.0, 3.0, 6.0, 9.0] (column by column)
     * }</pre>
     *
     * @param a the two-dimensional array to flatten; a {@code null} array and {@code null} rows are treated as empty.
     *        Rows may have different lengths: a row that has no element in a column is skipped for that column
     * @param vertically if {@code true}, flattens column by column; if {@code false}, flattens row by row
     * @return a FloatStream containing all elements from the array
     */
    public static FloatStream flatten(final float[][] a, final boolean vertically) {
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

        for (final float[] e : a) {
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

        final FloatIterator iter = new FloatIteratorEx() {
            private int rowNum = 0;
            private int colNum = 0;
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                return cnt < count;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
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

            // The remaining size is known: fill an exactly sized list with the same nextFloat() calls instead of growing
            // one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public FloatList toList() {
                final long remaining = count - cnt;

                if (remaining <= 0) {
                    return new FloatList();
                }

                if (remaining > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                }

                final float[] result = new float[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    result[i] = nextFloat();
                }

                return FloatList.of(result);
            }
        };

        return of(iter);
    }

    /**
     * Column-major iterator over a jagged {@code float[][]} (rows of different lengths, or {@code null} rows) holding
     * {@code count > 0} elements in total. It keeps the indices (in row order) of the rows that have an element in the
     * current column. A row that is too short for one column is too short for every later one, so it is dropped once
     * instead of being rescanned for every column: O(count + rows) in total instead of O(rows * longest row).
     */
    private static FloatIterator flattenJaggedVertically(final float[][] a, final long count, final int nonEmptyRows) {
        return new FloatIteratorEx() {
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
            public float nextFloat() throws NoSuchElementException {
                if (cnt >= count) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cnt++;

                if (activeIndex == activeCount) {
                    nextColumn();
                }

                final float val = a[activeRows[activeIndex++]][colNum];

                if (cnt == count) {
                    activeRows = null;
                }

                return val;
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

            // The remaining size is known: fill an exactly sized list with the same nextFloat() calls instead of growing
            // one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public FloatList toList() {
                final long remaining = count - cnt;

                if (remaining <= 0) {
                    return new FloatList();
                }

                if (remaining > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                }

                final float[] result = new float[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    result[i] = nextFloat();
                }

                return FloatList.of(result);
            }
        };
    }

    /**
     * Returns a FloatStream containing all elements from the two-dimensional array, flattened with alignment.
     * If rows have different lengths, the valueForAlignment is used to pad shorter rows.
     *
     * <p>Every row, a {@code null} row included, is padded to the length of the longest row, so the stream has
     * {@code a.length * longestRowLength} elements. Nothing is padded when there is nothing to align: a single row is
     * returned as it is, and the stream is empty when {@code a} is {@code null} or no row has an element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Jagged array flattened horizontally with 0 padding
     * float[][] jagged = {{1f, 2f}, {3f, 4f, 5f}, {6f}};
     * float[] horizontal = FloatStream.flatten(jagged, 0f, false)
     *     .toArray();   // returns [1.0, 2.0, 0.0, 3.0, 4.0, 5.0, 6.0, 0.0, 0.0]
     *
     * // Jagged array flattened vertically with -1 padding
     * float[] vertical = FloatStream.flatten(jagged, -1f, true)
     *     .toArray();   // returns [1.0, 3.0, 6.0, 2.0, 4.0, -1.0, -1.0, 5.0, -1.0]
     * }</pre>
     *
     * @param a the two-dimensional array to flatten; a {@code null} array is treated as empty, and a {@code null} row is
     *        padded like an empty one
     * @param valueForAlignment the element to append so each row/column has the same number of elements
     * @param vertically if {@code true}, flattens column by column; if {@code false}, flattens row by row
     * @return a FloatStream containing all elements from the array with alignment
     */
    public static FloatStream flatten(final float[][] a, final float valueForAlignment, final boolean vertically) {
        if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            // Sized from the rows at this call, like the vertical walk: a single row is taken here, as is.
            return of(a[0]);
        }

        long n = 0;
        int maxLen = 0;

        for (final float[] e : a) {
            n += N.len(e);
            maxLen = N.max(maxLen, N.len(e));
        }

        if (n == 0) {
            return empty();
        }

        final int rows = N.len(a);
        final int cols = maxLen;
        final long count = (long) rows * cols;
        FloatIterator iter = null;

        if (vertically) {
            iter = new FloatIteratorEx() {
                private int rowNum = 0;
                private int colNum = 0;
                private long cnt = 0;

                @Override
                public boolean hasNext() {
                    return cnt < count;
                }

                @Override
                public float nextFloat() throws NoSuchElementException {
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

                // The remaining size is known: fill an exactly sized list with the same nextFloat() calls instead of
                // growing one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
                @Override
                public FloatList toList() {
                    final long remaining = count - cnt;

                    if (remaining <= 0) {
                        return new FloatList();
                    }

                    if (remaining > Integer.MAX_VALUE - 8) {
                        throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                    }

                    final float[] result = new float[(int) remaining];

                    for (int i = 0; i < result.length; i++) {
                        result[i] = nextFloat();
                    }

                    return FloatList.of(result);
                }
            };

        } else {
            iter = new FloatIteratorEx() {
                private int rowNum = 0;
                private int colNum = 0;
                private long cnt = 0;

                @Override
                public boolean hasNext() {
                    return cnt < count;
                }

                @Override
                public float nextFloat() throws NoSuchElementException {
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
                public FloatList toList() {
                    final long remaining = count - cnt;

                    if (remaining <= 0) {
                        return new FloatList();
                    }

                    if (remaining > Integer.MAX_VALUE - 8) {
                        throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                    }

                    final float[] result = new float[(int) remaining];
                    final boolean fillPadding = Float.floatToRawIntBits(valueForAlignment) != 0;

                    if (colNum >= cols) {
                        colNum = 0;
                        rowNum++;
                    }

                    int pos = 0;
                    int r = rowNum;
                    int startCol = colNum;

                    while (r < rows) {
                        final float[] row = a[r++];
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

                    return FloatList.of(result);
                }
            };
        }

        return of(iter);
    }

    /**
     * Returns a FloatStream containing all elements from the three-dimensional array, flattened.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[][][] cube = {
     *     {{1f, 2f}, {3f, 4f}},
     *     {{5f, 6f}, {7f, 8f}}
     * };
     * float[] flattened = FloatStream.flatten(cube)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0]
     *
     * // Calculate sum of all elements in a 3D array
     * double sum = FloatStream.flatten(cube).sum();   // returns 36.0
     * }</pre>
     *
     * @param a the three-dimensional array to flatten; a {@code null} array, {@code null} two-dimensional arrays and
     *        {@code null} rows are treated as empty
     * @return a FloatStream containing all elements from the array
     */
    public static FloatStream flatten(final float[][][] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).flatMapToFloat(flattMapper);
    }

    /**
     * Returns a FloatStream consisting of n repetitions of the specified element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] fives = FloatStream.repeat(5f, 3)
     *     .toArray();   // returns [5.0, 5.0, 5.0]
     *
     * double sum = FloatStream.repeat(2.5f, 4)
     *     .sum();   // returns 10.0
     *
     * FloatList zeros = FloatStream.repeat(0f, 10)
     *     .toFloatList();   // returns list of 10 zeros
     * }</pre>
     *
     * @param element the element to repeat
     * @param n the number of times to repeat the element
     * @return a FloatStream containing n repetitions of the element
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public static FloatStream repeat(final float element, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return empty();
        } else if (n < 10) {
            return new ArrayFloatStream(Array.repeat(element, (int) n), !Float.isNaN(element), null);
        }

        return new IteratorFloatStream(new FloatIteratorEx() {
            private long cnt = n;

            @Override
            public boolean hasNext() {
                return cnt > 0;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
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
            public float[] toArray() throws IllegalStateException {
                if (cnt == 0) {
                    return N.EMPTY_FLOAT_ARRAY;
                }

                if (cnt > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + cnt);
                }

                final float[] result = new float[(int) cnt];

                if (Float.floatToRawIntBits(element) != 0) {
                    Arrays.fill(result, element);
                }

                cnt = 0;

                return result;
            }

            @Override
            public FloatList toList() throws IllegalStateException {
                if (cnt <= 0) {
                    return new FloatList();
                }

                return FloatList.of(toArray());
            }
        }, !Float.isNaN(element), null);
    }

    /**
     * Returns an effectively unlimited stream of pseudorandom float values, each between 0.0 (inclusive) and 1.0 (exclusive).
     *
     * <p><b>Source of randomness:</b> each value is drawn from
     * {@link java.util.concurrent.ThreadLocalRandom#current()} of the thread that pulls it, so the stream is fast
     * and does not contend across threads. The values are <b>not</b> cryptographically secure and cannot be
     * seeded; callers that need unpredictable values should use {@link java.security.SecureRandom} directly, and
     * callers that need a reproducible sequence can pass their own generator to {@link #generate(FloatSupplier)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate 5 random floats
     * float[] randomValues = FloatStream.random()
     *     .limit(5)
     *     .toArray();   // returns 5 random floats between 0.0 and 1.0
     *
     * // Scale random floats; floating-point rounding may produce max
     * float min = 10.0f, max = 20.0f;
     * float[] rangedRandom = FloatStream.random()
     *     .limit(10)
     *     .map(f -> min + f * (max - min))
     *     .toArray();   // returns 10 random floats between 10.0 and 20.0
     *
     * // Get a single random float
     * float randomFloat = FloatStream.random()
     *     .findFirst()
     *     .orElse(0.0f);   // returns a single random float
     * }</pre>
     *
     * @return a stream of pseudorandom float values
     */
    public static FloatStream random() {
        return generate(() -> ThreadLocalRandom.current().nextFloat());
    }

    /**
     * Creates a stream that iterates using the given <i>hasNext</i> and <i>next</i> suppliers.
     * After the {@code hasNext} supplier first returns {@code false}, the stream remains exhausted
     * and that supplier is not invoked again.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * AtomicInteger counter = new AtomicInteger(0);
     * float[] values = FloatStream.iterate(() -> counter.get() < 5,
     *                                       () -> counter.incrementAndGet() * 1.5f)
     *     .toArray();   // returns [1.5, 3.0, 4.5, 6.0, 7.5]
     *
     * AtomicReference<Float> current = new AtomicReference<>(1f);
     * float[] doubling = FloatStream.iterate(() -> current.get() < 100,
     *                                         () -> {
     *                                             float val = current.get();
     *                                             current.set(val * 2);
     *                                             return val;
     *                                         })
     *     .toArray();   // returns [1.0, 2.0, 4.0, 8.0, 16.0, 32.0, 64.0]
     * }</pre>
     *
     * @param hasNext a BooleanSupplier that returns {@code true} if the iteration should continue
     * @param next a FloatSupplier that provides the next float in the iteration
     * @return a FloatStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code next} is {@code null}.
     * @see Stream#iterate(BooleanSupplier, Supplier)
     */
    public static FloatStream iterate(final BooleanSupplier hasNext, final FloatSupplier next) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(next, cs.next);

        return new IteratorFloatStream(new FloatIteratorEx() {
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
            public float nextFloat() throws NoSuchElementException {
                if (!hasNextVal && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;
                return next.getAsFloat();
            }
        });
    }

    /**
     * Creates a stream that iterates from an initial value, applying a function to generate subsequent values,
     * and continues as long as the {@code hasNext} supplier returns {@code true}.
     * After that supplier first returns {@code false}, the stream remains exhausted and the supplier
     * is not invoked again.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] powers = FloatStream.iterate(1f, () -> true, x -> x * 2)
     *     .limit(5)
     *     .toArray();   // returns [1.0, 2.0, 4.0, 8.0, 16.0]
     *
     * AtomicInteger count = new AtomicInteger(0);
     * float[] limited = FloatStream.iterate(0f, () -> count.incrementAndGet() <= 4, x -> x + 0.5f)
     *     .toArray();   // returns [0.0, 0.5, 1.0, 1.5]
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext a BooleanSupplier that returns {@code true} if the iteration should continue
     * @param f a function to apply to the previous element to generate the next element
     * @return a FloatStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, BooleanSupplier, java.util.function.UnaryOperator)
     */
    public static FloatStream iterate(final float init, final BooleanSupplier hasNext, final FloatUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return new IteratorFloatStream(new FloatIteratorEx() {
            private float cur = 0;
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
            public float nextFloat() throws NoSuchElementException {
                if (!hasNextVal && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;

                if (isFirst) {
                    isFirst = false;
                    cur = init;
                } else {
                    cur = f.applyAsFloat(cur);
                }

                return cur;
            }
        });
    }

    /**
     * Creates a stream that iterates from an initial value, applying a function to generate subsequent values,
     * and continues as long as a predicate is satisfied.
     * The next value is computed when it is requested ({@code hasNext()}), not when the previous one is returned.
     * After the predicate first returns {@code false}, the stream remains exhausted and neither {@code f} nor
     * the predicate is invoked again.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] lessThan10 = FloatStream.iterate(1f, x -> x < 10, x -> x + 1)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0]
     *
     * float[] geometric = FloatStream.iterate(1f, x -> x < 100, x -> x * 2)
     *     .toArray();   // returns [1.0, 2.0, 4.0, 8.0, 16.0, 32.0, 64.0]
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext a predicate that determines if the returned stream has a next element; tested against {@code init} for the first element and {@code f.applyAsFloat(previous)} for subsequent elements.
     * @param f a function to apply to the previous element to generate the next element
     * @return a FloatStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, java.util.function.Predicate, java.util.function.UnaryOperator)
     */
    public static FloatStream iterate(final float init, final FloatPredicate hasNext, final FloatUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return new IteratorFloatStream(new FloatIteratorEx() {
            private float cur = 0;
            private boolean isFirst = true;
            private boolean hasMore = true;
            private boolean hasNextVal = false;
            private float pending;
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
                            pending = f.applyAsFloat(cur);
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
            public float nextFloat() throws NoSuchElementException {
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
     * This creates an infinite stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate powers of 2
     * float[] powers = FloatStream.iterate(1f, x -> x * 2)
     *     .limit(5)
     *     .toArray();   // returns [1.0, 2.0, 4.0, 8.0, 16.0]
     *
     * // Generate arithmetic sequence
     * float[] sequence = FloatStream.iterate(0f, x -> x + 0.5f)
     *     .limit(6)
     *     .toArray();   // returns [0.0, 0.5, 1.0, 1.5, 2.0, 2.5]
     *
     * // Calculate fibonacci-like sequence
     * AtomicReference<Float> prev = new AtomicReference<>(0f);
     * float[] fib = FloatStream.iterate(1f, current -> {
     *     float next = current + prev.get();
     *     prev.set(current);
     *     return next;
     * }).limit(7).toArray();   // returns [1.0, 1.0, 2.0, 3.0, 5.0, 8.0, 13.0]
     * }</pre>
     *
     * @param init the initial value
     * @param f a function to apply to the previous element to generate the next element
     * @return an infinite FloatStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code f} is {@code null}.
     * @see Stream#iterate(Object, java.util.function.UnaryOperator)
     */
    public static FloatStream iterate(final float init, final FloatUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(f, cs.f);

        return new IteratorFloatStream(new FloatIteratorEx() {
            private float cur = 0;
            private boolean isFirst = true;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public float nextFloat() {
                if (isFirst) {
                    isFirst = false;
                    cur = init;
                } else {
                    cur = f.applyAsFloat(cur);
                }

                return cur;
            }
        });
    }

    /**
     * Generates an infinite sequential unordered FloatStream using the provided FloatSupplier.
     * The supplier is invoked independently for each element; use {@link #limit(long)} or a
     * short-circuiting terminal operation to bound the stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] randomValues = FloatStream.generate(() -> (float) Math.random())
     *     .limit(5)
     *     .toArray();   // returns 5 random float values
     *
     * float[] constants = FloatStream.generate(() -> 3.14f)
     *     .limit(3)
     *     .toArray();   // returns [3.14, 3.14, 3.14]
     *
     * AtomicInteger counter = new AtomicInteger(0);
     * float[] sequence = FloatStream.generate(() -> counter.incrementAndGet() * 0.5f)
     *     .limit(4)
     *     .toArray();   // returns [0.5, 1.0, 1.5, 2.0]
     * }</pre>
     *
     * @param s the FloatSupplier that provides the elements of the stream
     * @return a FloatStream generated by the given supplier
     * @throws IllegalArgumentException if {@code s} is {@code null}.
     * @see Stream#generate(Supplier)
     */
    public static FloatStream generate(final FloatSupplier s) throws IllegalArgumentException {
        N.checkArgNotNull(s, cs.s);

        return new IteratorFloatStream(new FloatIteratorEx() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public float nextFloat() {
                return s.getAsFloat();
            }
        });
    }

    /**
     * Concatenates multiple arrays of floats into a single FloatStream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] array1 = {1.0f, 2.0f, 3.0f};
     * float[] array2 = {4.0f, 5.0f};
     * float[] array3 = {6.0f, 7.0f, 8.0f};
     * float[] result = FloatStream.concat(array1, array2, array3)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0]
     *
     * // Concatenate and process
     * double sum = FloatStream.concat(array1, array2)
     *     .sum();   // returns 15.0
     * }</pre>
     *
     * @param a the arrays of floats to concatenate; {@code null} arrays are treated as empty
     * @return a FloatStream containing all the floats from the input arrays
     * @see Stream#concat(Object[][])
     */
    @SafeVarargs
    public static FloatStream concat(final float[]... a) {
        // No of(a[0]) shortcut for a single row (review 2026-11-26): rows are read when they are traversed, as in
        // r148, so a row replaced in the outer array before traversal is the one returned.
        if (N.isEmpty(a)) {
            return empty();
        }

        return of(new FloatIteratorEx() {
            private int rowIndex = 0;
            private float[] cur = null;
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
            public float nextFloat() throws NoSuchElementException {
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
            public float[] toArray() {
                long total = cur == null ? 0 : cur.length - cursor;

                for (int i = rowIndex; i < a.length; i++) {
                    total += N.len(a[i]);
                }

                if (total == 0) {
                    cur = null;
                    cursor = 0;
                    rowIndex = a.length;
                    return N.EMPTY_FLOAT_ARRAY;
                }

                if (total > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + total);
                }

                final float[] result = new float[(int) total];
                int pos = 0;

                if (cur != null && cursor < cur.length) {
                    final int len = cur.length - cursor;
                    System.arraycopy(cur, cursor, result, 0, len);
                    pos = len;
                }

                while (rowIndex < a.length) {
                    final float[] row = a[rowIndex++];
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
            public FloatList toList() {
                return FloatList.of(toArray());
            }
        });
    }

    /**
     * Concatenates multiple FloatIterators into a single FloatStream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter1 = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * FloatIterator iter2 = FloatIterator.of(4.0f, 5.0f);
     * FloatIterator iter3 = FloatIterator.of(6.0f, 7.0f, 8.0f);
     * float[] result = FloatStream.concat(iter1, iter2, iter3)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0]
     *
     * // Concatenate and process fresh iterators
     * double sum = FloatStream.concat(
     *     FloatIterator.of(1.0f, 2.0f, 3.0f),
     *     FloatIterator.of(4.0f, 5.0f)).sum();   // returns 15.0
     * }</pre>
     *
     * @param a the FloatIterators to concatenate; {@code null} iterators are treated as empty
     * @return a FloatStream containing all the floats from the input FloatIterators in order
     * @see Stream#concat(Iterator[])
     */
    @SafeVarargs
    public static FloatStream concat(final FloatIterator... a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        return concatIterators(Array.asList(a));
    }

    /**
     * Concatenates multiple FloatStreams into a single FloatStream.
     *
     * <p>The resulting stream will automatically close all input streams when it is closed.
     * As each input stream is exhausted during iteration, it is immediately closed before moving to the next stream
     * (the last one included). A failure thrown while closing an exhausted input
     * is thrown by the resulting stream's iteration, so a terminal operation ends there; a manual traversal that
     * catches it and continues goes on with the next input.
     *
     * <p>The inputs are opened lazily, one after another. An input that is already closed is therefore not rejected by
     * this method: the {@code IllegalStateException} is thrown when the traversal reaches that input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream stream1 = FloatStream.of(1.0f, 2.0f, 3.0f);
     * FloatStream stream2 = FloatStream.of(4.0f, 5.0f);
     * FloatStream stream3 = FloatStream.of(6.0f, 7.0f, 8.0f);
     * float[] result = FloatStream.concat(stream1, stream2, stream3)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0]
     *
     * // Concatenate filtered streams
     * FloatStream positive = FloatStream.of(-1.0f, 2.0f, -3.0f).filter(f -> f > 0);
     * FloatStream negatives = FloatStream.of(1.0f, -4.0f, 5.0f).filter(f -> f < 0);
     * FloatStream.concat(positive, negatives).toArray();   // returns [2.0, -4.0]
     * }</pre>
     *
     * @param a the FloatStreams to concatenate; {@code null} streams are treated as empty
     * @return a FloatStream containing all the floats from the input FloatStreams in order
     * @see Stream#concat(Stream[])
     */
    @SafeVarargs
    public static FloatStream concat(final FloatStream... a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        return concat(Array.asList(a));
    }

    /**
     * Concatenates a list of float arrays into a single FloatStream.
     *
     * <p>The list is not copied: it is read, while the stream is traversed, through an iterator obtained when this
     * method is called. It must therefore not be structurally modified between this call and the end of the traversal
     * (a change in between may fail the traversal with {@code ConcurrentModificationException}, or be seen by it: an
     * {@code ArrayList} cleared before the traversal gives an empty stream).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<float[]> arrays = Arrays.asList(
     *     new float[]{1.0f, 2.0f, 3.0f},
     *     new float[]{4.0f, 5.0f},
     *     new float[]{6.0f, 7.0f, 8.0f}
     * );
     * float[] result = FloatStream.concat(arrays)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0]
     *
     * // Useful for building streams from multiple sources
     * List<float[]> measurements = collectMeasurements();
     * double average = FloatStream.concat(measurements).average().orElse(0.0);
     * }</pre>
     *
     * @param c the list of float arrays to concatenate; a {@code null} list and {@code null} arrays are treated as empty.
     *        Unlike {@link #concat(Collection)} and {@link #concatIterators(Collection)}, the list is not snapshotted
     *        (see above)
     * @return a FloatStream containing all the floats from the input arrays in order
     * @see Stream#concat(Object[][])
     */
    @Beta
    public static FloatStream concat(final List<float[]> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        return of(new FloatIteratorEx() {
            private final Iterator<float[]> iter = c.iterator();
            private float[] cur;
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
            public float nextFloat() throws NoSuchElementException {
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
            public FloatList toList() {
                FloatList result = null;

                while (true) {
                    final int len = N.len(cur);

                    if (cursor < len) {
                        if (result == null && cursor > 0 && len - cursor >= 16 && len - cursor <= Integer.MAX_VALUE - 8) {
                            result = FloatList.of(N.copyOfRange(cur, cursor, len));
                        } else {
                            if (result == null) {
                                result = new FloatList();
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

                return result == null ? new FloatList() : result;
            }
        });
    }

    /**
     * Concatenates a collection of FloatStream into a single FloatStream.
     * The collection's membership and encounter order are snapshotted when this method is called.
     * Closing the returned stream closes every snapshotted input stream.
     *
     * <p>As each input stream is exhausted during iteration, it is immediately closed before moving to the next stream
     * (the last one included). A failure thrown while closing an exhausted input
     * is thrown by the resulting stream's iteration, so a terminal operation ends there; a manual traversal that
     * catches it and continues goes on with the next input.
     *
     * <p>The inputs are opened lazily, one after another. An input that is already closed is therefore not rejected by
     * this method: the {@code IllegalStateException} is thrown when the traversal reaches that input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<FloatStream> streams = Arrays.asList(
     *     FloatStream.of(1.0f, 2.0f, 3.0f),
     *     FloatStream.of(4.0f, 5.0f),
     *     FloatStream.of(6.0f, 7.0f, 8.0f)
     * );
     * float[] result = FloatStream.concat(streams)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0]
     *
     * // Concatenate dynamically generated streams
     * Set<FloatStream> streamSet = generateStreams();
     * double sum = FloatStream.concat(streamSet).sum();
     * }</pre>
     *
     * @param streams the collection of FloatStream to concatenate; {@code null} elements are treated as empty streams
     * @return a FloatStream containing all the floats from the input collection of FloatStream
     * @see Stream#concat(Collection)
     */
    public static FloatStream concat(final Collection<? extends FloatStream> streams) {
        if (N.isEmpty(streams)) {
            return empty();
        }

        final List<? extends FloatStream> sources = new ArrayList<>(streams);

        // deep review 2026-11-30 G34: a named local class instead of an anonymous one, so that count()/toList() below can
        // recognize the iterator of a nested concat (a.append(b).append(c) is concat(concat(a, b), c)).
        final class ConcatIterator extends FloatIteratorEx {
            private final ListIterator<? extends FloatStream> iterators = sources.listIterator();
            private FloatStream cur;
            private FloatIterator iter;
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
                        final FloatStream toClose = cur;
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
            public float nextFloat() throws NoSuchElementException {
                if (closed || (!hasNextVal && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;
                return iter.nextFloat();
            }

            // deep review 2026-11-30 G34: count() and toList() (which the inherited toArray() uses) take the rest of an
            // array-backed input in one step - an O(1) count or one array copy - instead of one hasNext()/nextFloat() pair
            // per element (measured about 10x faster for of(a).append(b).toArray() with two arrays of 1M elements). Only
            // two kinds of input are taken that way, because for them the result is exactly the element-wise one: an
            // array-backed stream, whose iterator runs no callback (so nothing can close this stream in the middle of the
            // step), and a nested concat without further stages, whose own count()/toList() follow this same rule and
            // which is closed, and so stopped, together with this stream. Every other input is still read element by
            // element, with the same hasNext()/nextFloat() calls as the inherited implementations.
            private boolean isBulkInput() {
                return cur instanceof ArrayFloatStream || iter instanceof ConcatIterator;
            }

            @Override
            public long count() {
                long result = 0;

                while (hasNext()) {
                    if (isBulkInput()) {
                        hasNextVal = false;
                        result += iter.count();
                    } else {
                        nextFloat();
                        result++;
                    }
                }

                return result;
            }

            @Override
            public FloatList toList() {
                FloatList result = null;

                while (hasNext()) {
                    if (isBulkInput()) {
                        hasNextVal = false;
                        final float[] part = iter.toArray();

                        if (result == null) {
                            result = FloatList.of(part);
                        } else {
                            result.addAll(part);
                        }
                    } else {
                        if (result == null) {
                            result = new FloatList();
                        }

                        result.add(nextFloat());
                    }
                }

                return result == null ? new FloatList() : result;
            }

            @Override
            public void closeResource() {
                closed = true;
            }
        }

        final ConcatIterator concatIter = new ConcatIterator();

        return new IteratorFloatStream(concatIter).onClose(concatIter::closeResource).onClose(newCloseHandler(sources));
    }

    /**
     * Concatenates a collection of FloatIterator into a single FloatStream.
     *
     * <p>The collection's membership and encounter order are snapshotted when this method is called, so later
     * changes to the collection are not seen by the returned stream. Snapshotting does not traverse the supplied
     * iterators or modify the supplied collection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter1 = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * FloatIterator iter2 = FloatIterator.of(4.0f, 5.0f);
     * FloatIterator iter3 = FloatIterator.of(6.0f, 7.0f, 8.0f);
     *
     * float[] result = FloatStream.concatIterators(Arrays.asList(iter1, iter2, iter3))
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0]
     *
     * // Concatenate and process fresh iterators
     * List<FloatIterator> iterators = Arrays.asList(
     *     FloatIterator.of(1.0f, 2.0f, 3.0f),
     *     FloatIterator.of(4.0f, 5.0f));
     * double sum = FloatStream.concatIterators(iterators).sum();   // returns 15.0
     * }</pre>
     *
     * @param floatIterators the collection of FloatIterator to concatenate; {@code null} iterators are treated as empty
     * @return a FloatStream containing all the floats from the input collection of FloatIterator
     * @see Stream#concatIterators(Collection)
     */
    @Beta
    public static FloatStream concatIterators(final Collection<? extends FloatIterator> floatIterators) {
        if (N.isEmpty(floatIterators)) {
            return empty();
        }

        // Snapshot the collection now: it used to be iterated lazily, so a later change by the caller either
        // leaked into the stream or raised ConcurrentModificationException during traversal.
        final List<FloatIterator> sources = new ArrayList<>(floatIterators);

        if (sources.isEmpty()) {
            return empty();
        }

        return new IteratorFloatStream(new FloatIteratorEx() {
            private final ListIterator<FloatIterator> iter = sources.listIterator();
            private FloatIterator cur;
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
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return cur.nextFloat();
            }
        });
    }

    /**
     * Zips two float arrays into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from both arrays into a single stream using the provided
     * zip function. The stream ends when the shorter array runs out of values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] a = {1.0f, 2.0f, 3.0f};
     * float[] b = {4.0f, 5.0f, 6.0f};
     * FloatStream.zip(a, b, (x, y) -> x + y)
     *         .toFloatList();   // returns [5.0f, 7.0f, 9.0f]
     * }</pre>
     *
     * @param a the first float array ({@code null} is treated as empty)
     * @param b the second float array ({@code null} is treated as empty)
     * @param zipFunction the function to combine elements from both arrays.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Object[], Object[], BiFunction)
     */
    public static FloatStream zip(final float[] a, final float[] b, final FloatBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) || N.isEmpty(b)) {
            return empty();
        }

        return new IteratorFloatStream(new FloatIteratorEx() {
            private final int len = N.min(N.len(a), N.len(b));
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return zipFunction.applyAsFloat(a[cursor], b[cursor++]);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextFloat() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public FloatList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final float[] result = new float[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return FloatList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextFloat();
                }

                return FloatList.of(result);
            }
        });
    }

    /**
     * Zips three float arrays into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from all three arrays into a single stream using the provided
     * zip function. The stream ends when the shortest array runs out of values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] a = {1.0f, 2.0f, 3.0f};
     * float[] b = {4.0f, 5.0f, 6.0f};
     * float[] c = {7.0f, 8.0f, 9.0f};
     * FloatStream.zip(a, b, c, (x, y, z) -> x + y + z)
     *         .toFloatList();   // returns [12.0f, 15.0f, 18.0f]
     * }</pre>
     *
     * @param a the first float array ({@code null} is treated as empty)
     * @param b the second float array ({@code null} is treated as empty)
     * @param c the third float array ({@code null} is treated as empty)
     * @param zipFunction the function to combine elements from all three arrays.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Object[], Object[], Object[], TriFunction)
     */
    public static FloatStream zip(final float[] a, final float[] b, final float[] c, final FloatTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) || N.isEmpty(b) || N.isEmpty(c)) {
            return empty();
        }

        return new IteratorFloatStream(new FloatIteratorEx() {
            private final int len = N.min(N.len(a), N.len(b), N.len(c));
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return zipFunction.applyAsFloat(a[cursor], b[cursor], c[cursor++]);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextFloat() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public FloatList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final float[] result = new float[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return FloatList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextFloat();
                }

                return FloatList.of(result);
            }
        });
    }

    /**
     * Zips two float iterators into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from both iterators into a single stream using the provided
     * zip function. The stream ends when the shorter iterator runs out of values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator a = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * FloatIterator b = FloatIterator.of(4.0f, 5.0f, 6.0f);
     * FloatStream.zip(a, b, (x, y) -> x + y)
     *         .toFloatList();   // returns [5.0f, 7.0f, 9.0f]
     * }</pre>
     *
     * @param a the first float iterator ({@code null} is treated as empty)
     * @param b the second float iterator ({@code null} is treated as empty)
     * @param zipFunction the function to combine elements from both iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Iterator, Iterator, BiFunction)
     */
    public static FloatStream zip(final FloatIterator a, final FloatIterator b, final FloatBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorFloatStream(new FloatIteratorEx() {
            private final FloatIterator iterA = a == null ? FloatIterator.empty() : a;
            private final FloatIterator iterB = b == null ? FloatIterator.empty() : b;
            // Cache the hasNext() result and guard nextFloat() with it: without the guard, nextFloat() on an exhausted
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
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return zipFunction.applyAsFloat(iterA.nextFloat(), iterB.nextFloat());
            }
        });
    }

    /**
     * Zips three float iterators into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from all three iterators into a single stream using the provided
     * zip function. The stream ends when the shortest iterator runs out of values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator a = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * FloatIterator b = FloatIterator.of(4.0f, 5.0f, 6.0f);
     * FloatIterator c = FloatIterator.of(7.0f, 8.0f, 9.0f);
     * FloatStream.zip(a, b, c, (x, y, z) -> x + y + z)
     *         .toFloatList();   // returns [12.0f, 15.0f, 18.0f]
     * }</pre>
     *
     * @param a the first float iterator ({@code null} is treated as empty)
     * @param b the second float iterator ({@code null} is treated as empty)
     * @param c the third float iterator ({@code null} is treated as empty)
     * @param zipFunction the function to combine elements from all three iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Iterator, Iterator, Iterator, TriFunction)
     */
    public static FloatStream zip(final FloatIterator a, final FloatIterator b, final FloatIterator c, final FloatTernaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorFloatStream(new FloatIteratorEx() {
            private final FloatIterator iterA = a == null ? FloatIterator.empty() : a;
            private final FloatIterator iterB = b == null ? FloatIterator.empty() : b;
            private final FloatIterator iterC = c == null ? FloatIterator.empty() : c;
            // Cache the hasNext() result and guard nextFloat() with it: without the guard, nextFloat() on an exhausted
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
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return zipFunction.applyAsFloat(iterA.nextFloat(), iterB.nextFloat(), iterC.nextFloat());
            }
        });
    }

    /**
     * Zips two float streams into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from both streams into a single stream using the provided
     * zip function. The stream ends when the shorter stream runs out of values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream a = FloatStream.of(1.0f, 2.0f, 3.0f);
     * FloatStream b = FloatStream.of(4.0f, 5.0f, 6.0f);
     * FloatStream.zip(a, b, (x, y) -> x + y)
     *         .toFloatList();   // returns [5.0f, 7.0f, 9.0f]
     * }</pre>
     *
     * @param a the first float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param zipFunction the function to combine elements from both streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see Stream#zip(Stream, Stream, BiFunction)
     */
    public static FloatStream zip(final FloatStream a, final FloatStream b, final FloatBinaryOperator zipFunction)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b), (ia, ib) -> zip(ia, ib, zipFunction).onClose(newCloseHandler(a, b)));
    }

    /**
     * Zips three float streams into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from all three streams into a single stream using the provided
     * zip function. The stream ends when the shortest stream runs out of values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream a = FloatStream.of(1.0f, 2.0f, 3.0f);
     * FloatStream b = FloatStream.of(4.0f, 5.0f, 6.0f);
     * FloatStream c = FloatStream.of(7.0f, 8.0f, 9.0f);
     * FloatStream.zip(a, b, c, (x, y, z) -> x + y + z)
     *         .toFloatList();   // returns [12.0f, 15.0f, 18.0f]
     * }</pre>
     *
     * @param a the first float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param c the third float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param zipFunction the function to combine elements from all three streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Stream, Stream, Stream, TriFunction)
     */
    public static FloatStream zip(final FloatStream a, final FloatStream b, final FloatStream c, final FloatTernaryOperator zipFunction)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, c, () -> iterate(a), () -> iterate(b), () -> iterate(c),
                (ia, ib, ic) -> zip(ia, ib, ic, zipFunction).onClose(newCloseHandler(Array.asList(a, b, c))));
    }

    /**
     * Zips multiple float streams into a single stream until any of them run out of values.
     * This is a static factory method that combines elements from all streams into a single stream using the provided
     * zip function. The stream ends when any of the input streams runs out of values.
     *
     * <p><b>Note:</b> this overload allocates a {@code float[]} for every combined element and boxes each result:
     * {@code zipFunction} returns a {@link Float}, which is then unboxed back to {@code float}. Prefer the two-stream /
     * three-stream overloads, which take a {@link FloatBinaryOperator} / {@link FloatTernaryOperator}, on hot paths.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream a = FloatStream.of(1.0f, 2.0f);
     * FloatStream b = FloatStream.of(3.0f, 4.0f);
     * FloatStream c = FloatStream.of(5.0f, 6.0f);
     * FloatStream.zip(Arrays.asList(a, b, c), floats -> floats[0] + floats[1] + floats[2])
     *         .toFloatList();   // returns [9.0f, 12.0f]
     * }</pre>
     *
     * @param streams the collection of float streams to zip; its contents are snapshotted, and {@code null} streams are treated as empty
     * @param zipFunction the function to combine elements from all the streams; must not return {@code null}
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Collection, FloatNFunction)
     */
    public static FloatStream zip(final Collection<? extends FloatStream> streams, final FloatNFunction<Float> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        //noinspection resource
        return Stream.zip(streams, zipFunction).mapToFloat(UNBOX_ZIP_RESULT);
    }

    /**
     * Zips two float arrays into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from both arrays into a single stream using the provided
     * zip function. The stream ends when both arrays run out of values. If one array runs out of values before the other,
     * the specified default value is used for the shorter array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] a = {1.0f, 2.0f};
     * float[] b = {4.0f, 5.0f, 6.0f};
     * FloatStream.zip(a, b, 0.0f, 0.0f, (x, y) -> x + y)
     *         .toFloatList();   // returns [5.0f, 7.0f, 6.0f]
     * }</pre>
     *
     * <p>A pair on which {@code zipFunction} throws is consumed: a retried {@code next()} returns the following pair.
     *
     * @param a the first float array ({@code null} is treated as empty)
     * @param b the second float array ({@code null} is treated as empty)
     * @param valueForNoneA the default value to use if the first array is shorter
     * @param valueForNoneB the default value to use if the second array is shorter
     * @param zipFunction the function to combine elements from both arrays.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Object[], Object[], Object, Object, BiFunction)
     */
    public static FloatStream zip(final float[] a, final float[] b, final float valueForNoneA, final float valueForNoneB, final FloatBinaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) && N.isEmpty(b)) {
            return empty();
        }

        return new IteratorFloatStream(new FloatIteratorEx() {
            private final int aLen = N.len(a), bLen = N.len(b), len = N.max(aLen, bLen);
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-12-04 coordinator (from G21): the cursor moves first, so a pair on which zipFunction
                // throws is dropped, as in every other zip of Stream and Seq (it used to be retried by the next call).
                final int idx = cursor++;

                return zipFunction.applyAsFloat(idx < aLen ? a[idx] : valueForNoneA, idx < bLen ? b[idx] : valueForNoneB);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextFloat() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public FloatList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final float[] result = new float[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return FloatList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextFloat();
                }

                return FloatList.of(result);
            }
        });
    }

    /**
     * Zips three float arrays into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from all three arrays into a single stream using the provided
     * zip function. The stream ends when all arrays run out of values. If one array runs out of values before the others,
     * the specified default value is used for the shorter array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] a = {1.0f, 2.0f};
     * float[] b = {3.0f, 4.0f, 5.0f};
     * float[] c = {6.0f, 7.0f};
     * FloatStream.zip(a, b, c, 0.0f, 0.0f, 0.0f, (x, y, z) -> x + y + z)
     *         .toFloatList();   // returns [10.0f, 13.0f, 5.0f]
     * }</pre>
     *
     * <p>A triple on which {@code zipFunction} throws is consumed: a retried {@code next()} returns the following triple.
     *
     * @param a the first float array ({@code null} is treated as empty)
     * @param b the second float array ({@code null} is treated as empty)
     * @param c the third float array ({@code null} is treated as empty)
     * @param valueForNoneA the default value to use if the first array is shorter
     * @param valueForNoneB the default value to use if the second array is shorter
     * @param valueForNoneC the default value to use if the third array is shorter
     * @param zipFunction the function to combine elements from all three arrays.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Object[], Object[], Object[], Object, Object, Object, TriFunction)
     */
    public static FloatStream zip(final float[] a, final float[] b, final float[] c, final float valueForNoneA, final float valueForNoneB,
            final float valueForNoneC, final FloatTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) && N.isEmpty(b) && N.isEmpty(c)) {
            return empty();
        }

        return new IteratorFloatStream(new FloatIteratorEx() {
            private final int aLen = N.len(a), bLen = N.len(b), cLen = N.len(c), len = N.max(aLen, bLen, cLen);
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-12-04 coordinator (from G21): the cursor moves first, so a triple on which zipFunction
                // throws is dropped, as in every other zip of Stream and Seq (it used to be retried by the next call).
                final int idx = cursor++;

                return zipFunction.applyAsFloat(idx < aLen ? a[idx] : valueForNoneA, idx < bLen ? b[idx] : valueForNoneB, idx < cLen ? c[idx] : valueForNoneC);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextFloat() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public FloatList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final float[] result = new float[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return FloatList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextFloat();
                }

                return FloatList.of(result);
            }
        });
    }

    /**
     * Zips two float iterators into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from both iterators into a single stream using the provided
     * zip function. The stream ends when both iterators run out of values. If one iterator runs out of values before the other,
     * the specified default value is used for the shorter iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator a = FloatIterator.of(1.0f, 2.0f);
     * FloatIterator b = FloatIterator.of(4.0f, 5.0f, 6.0f);
     * FloatStream.zip(a, b, 0.0f, 0.0f, (x, y) -> x + y)
     *         .toFloatList();   // returns [5.0f, 7.0f, 6.0f]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current pair are kept: the next call completes that pair from the failed input on,
     * so no element is lost and the later pairs are not shifted.</p>
     *
     * @param a the first float iterator ({@code null} is treated as empty)
     * @param b the second float iterator ({@code null} is treated as empty)
     * @param valueForNoneA the default value to use if the first iterator is shorter
     * @param valueForNoneB the default value to use if the second iterator is shorter
     * @param zipFunction the function to combine elements from both iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Iterator, Iterator, Object, Object, BiFunction)
     */
    public static FloatStream zip(final FloatIterator a, final FloatIterator b, final float valueForNoneA, final float valueForNoneB,
            final FloatBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorFloatStream(new FloatIteratorEx() {
            private FloatIterator iterA = a == null ? FloatIterator.empty() : a; // not final: see pushBackA
            private final FloatIterator iterB = b == null ? FloatIterator.empty() : b;

            @Override
            public boolean hasNext() {
                return iterA.hasNext() || iterB.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                // deep review 2026-11-30 (round 8, Z-1): the inputs are asked and read in the r169 order (iterA, then
                // iterB). If iterB fails after iterA was read, that element is pushed back in front of iterA
                // (pushBackA) and the exception is passed on: the next call reads it again, asks iterB again and so
                // completes the interrupted pair, so no element is lost and the later pairs are not shifted (the result
                // after a retry is that of Seq.zip). The normal path is the r169 code: a try/catch costs nothing until
                // something throws, whereas a per-tuple test of an "interrupted" field measured up to +20% per tuple in
                // the N-ary zip. An element whose next() failed counts as not read, and the number of hasNext() calls
                // is unchanged.
                if (iterA.hasNext()) {
                    final float nextA = iterA.nextFloat();
                    final float nextB;

                    try {
                        nextB = iterB.hasNext() ? iterB.nextFloat() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        throw e;
                    }

                    return zipFunction.applyAsFloat(nextA, nextB);
                } else if (iterB.hasNext()) {
                    return zipFunction.applyAsFloat(valueForNoneA, iterB.nextFloat());
                } else {
                    // All inputs exhausted: this branch used to delegate to the last iterator's nextFloat(), so the
                    // outcome depended on that iterator instead of always being NoSuchElementException.
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
            }

            // Puts the element read from iterA for a pair that a failure of iterB interrupted back in front of iterA:
            // the next call reads it again.
            private void pushBackA(final float element) {
                final FloatIterator input = iterA;

                iterA = new FloatIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public float nextFloat() {
                        iterA = input;
                        return element;
                    }
                };
            }
        });
    }

    /**
     * Zips three float iterators into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from all three iterators into a single stream using the provided
     * zip function. The stream ends when all iterators run out of values. If one iterator runs out of values before the others,
     * the specified default value is used for the shorter iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator a = FloatIterator.of(1.0f, 2.0f);
     * FloatIterator b = FloatIterator.of(3.0f, 4.0f, 5.0f);
     * FloatIterator c = FloatIterator.of(6.0f, 7.0f);
     * FloatStream.zip(a, b, c, 0.0f, 0.0f, 0.0f, (x, y, z) -> x + y + z)
     *         .toFloatList();   // returns [10.0f, 13.0f, 5.0f]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current triple are kept: the next call completes that triple from the failed input
     * on, so no element is lost and the later triples are not shifted.</p>
     *
     * @param a the first float iterator ({@code null} is treated as empty)
     * @param b the second float iterator ({@code null} is treated as empty)
     * @param c the third float iterator ({@code null} is treated as empty)
     * @param valueForNoneA the default value to use if the first iterator is shorter
     * @param valueForNoneB the default value to use if the second iterator is shorter
     * @param valueForNoneC the default value to use if the third iterator is shorter
     * @param zipFunction the function to combine elements from all three iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Iterator, Iterator, Iterator, Object, Object, Object, TriFunction)
     */
    public static FloatStream zip(final FloatIterator a, final FloatIterator b, final FloatIterator c, final float valueForNoneA, final float valueForNoneB,
            final float valueForNoneC, final FloatTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorFloatStream(new FloatIteratorEx() {
            private FloatIterator iterA = a == null ? FloatIterator.empty() : a; // not final: see pushBackA
            private FloatIterator iterB = b == null ? FloatIterator.empty() : b; // not final: see pushBackB
            private final FloatIterator iterC = c == null ? FloatIterator.empty() : c;

            @Override
            public boolean hasNext() {
                return iterA.hasNext() || iterB.hasNext() || iterC.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                // deep review 2026-11-30 (round 8, Z-1): the inputs are asked and read in the r169 order (iterA, iterB,
                // iterC). If a later input fails after earlier ones were read, their elements are pushed back in front
                // of their inputs (pushBackA, pushBackB) and the exception is passed on: the next call reads them
                // again, asks the failed input again and so completes the interrupted triple, so no element is lost and
                // the later triples are not shifted (the result after a retry is that of Seq.zip). The normal path is
                // the r169 code: a try/catch costs nothing until something throws, whereas a per-tuple test of an
                // "interrupted" field measured up to +20% per tuple in the N-ary zip. An element whose next() failed
                // counts as not read, and the number of hasNext() calls is unchanged.
                if (iterA.hasNext()) {
                    final float nextA = iterA.nextFloat();
                    final float nextB;

                    try {
                        nextB = iterB.hasNext() ? iterB.nextFloat() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        throw e;
                    }

                    final float nextC;

                    try {
                        nextC = iterC.hasNext() ? iterC.nextFloat() : valueForNoneC;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        pushBackB(nextB);
                        throw e;
                    }

                    return zipFunction.applyAsFloat(nextA, nextB, nextC);
                } else if (iterB.hasNext()) {
                    final float nextB = iterB.nextFloat();
                    final float nextC;

                    try {
                        nextC = iterC.hasNext() ? iterC.nextFloat() : valueForNoneC;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackB(nextB);
                        throw e;
                    }

                    return zipFunction.applyAsFloat(valueForNoneA, nextB, nextC);
                } else if (iterC.hasNext()) {
                    return zipFunction.applyAsFloat(valueForNoneA, valueForNoneB, iterC.nextFloat());
                } else {
                    // All inputs exhausted: this branch used to delegate to the last iterator's nextFloat(), so the
                    // outcome depended on that iterator instead of always being NoSuchElementException.
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
            }

            // Puts the element read from iterA for a triple that a failure of iterB or iterC interrupted back in front of iterA:
            // the next call reads it again.
            private void pushBackA(final float element) {
                final FloatIterator input = iterA;

                iterA = new FloatIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public float nextFloat() {
                        iterA = input;
                        return element;
                    }
                };
            }

            // Puts the element read from iterB for a triple that a failure of iterC interrupted back in front of iterB:
            // the next call reads it again.
            private void pushBackB(final float element) {
                final FloatIterator input = iterB;

                iterB = new FloatIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public float nextFloat() {
                        iterB = input;
                        return element;
                    }
                };
            }
        });
    }

    /**
     * Zips two float streams into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from both streams into a single stream using the provided
     * zip function. The stream ends when both streams run out of values. If one stream runs out of values before the other,
     * the specified default value is used for the shorter stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream a = FloatStream.of(1.0f, 2.0f);
     * FloatStream b = FloatStream.of(4.0f, 5.0f, 6.0f);
     * FloatStream.zip(a, b, 0.0f, 0.0f, (x, y) -> x + y)
     *         .toFloatList();   // returns [5.0f, 7.0f, 6.0f]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current pair are kept: the next call completes that pair from the failed input on,
     * so no element is lost and the later pairs are not shifted.</p>
     *
     * @param a the first float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param valueForNoneA the default value to use if the first stream is shorter
     * @param valueForNoneB the default value to use if the second stream is shorter
     * @param zipFunction the function to combine elements from both streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see Stream#zip(Stream, Stream, Object, Object, BiFunction)
     */
    public static FloatStream zip(final FloatStream a, final FloatStream b, final float valueForNoneA, final float valueForNoneB,
            final FloatBinaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b),
                (ia, ib) -> zip(ia, ib, valueForNoneA, valueForNoneB, zipFunction).onClose(newCloseHandler(a, b)));
    }

    /**
     * Zips three float streams into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from all three streams into a single stream using the provided
     * zip function. The stream ends when all streams run out of values. If one stream runs out of values before the others,
     * the specified default value is used for the shorter stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream a = FloatStream.of(1.0f, 2.0f);
     * FloatStream b = FloatStream.of(3.0f, 4.0f, 5.0f);
     * FloatStream c = FloatStream.of(6.0f, 7.0f);
     * FloatStream.zip(a, b, c, 0.0f, 0.0f, 0.0f, (x, y, z) -> x + y + z)
     *         .toFloatList();   // returns [10.0f, 13.0f, 5.0f]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current triple are kept: the next call completes that triple from the failed input
     * on, so no element is lost and the later triples are not shifted.</p>
     *
     * @param a the first float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param c the third float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param valueForNoneA the default value to use if the first stream is shorter
     * @param valueForNoneB the default value to use if the second stream is shorter
     * @param valueForNoneC the default value to use if the third stream is shorter
     * @param zipFunction the function to combine elements from all three streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Stream, Stream, Stream, Object, Object, Object, TriFunction)
     */
    public static FloatStream zip(final FloatStream a, final FloatStream b, final FloatStream c, final float valueForNoneA, final float valueForNoneB,
            final float valueForNoneC, final FloatTernaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, c, () -> iterate(a), () -> iterate(b), () -> iterate(c),
                (ia, ib, ic) -> zip(ia, ib, ic, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction).onClose(newCloseHandler(Array.asList(a, b, c))));
    }

    /**
     * Zips multiple float streams into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from all streams into a single stream using the provided
     * zip function. The stream ends when all input streams run out of values. If one stream runs out of values before the others,
     * the specified default value is used for the shorter stream.
     *
     * <p><b>Note:</b> this overload allocates a {@code float[]} for every combined element and boxes each result:
     * {@code zipFunction} returns a {@link Float}, which is then unboxed back to {@code float}. Prefer the two-stream /
     * three-stream overloads, which take a {@link FloatBinaryOperator} / {@link FloatTernaryOperator}, on hot paths.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream a = FloatStream.of(1.0f, 2.0f);
     * FloatStream b = FloatStream.of(3.0f, 4.0f, 5.0f);
     * FloatStream c = FloatStream.of(6.0f, 7.0f);
     * float[] defaults = {0.0f, 0.0f, 0.0f};
     * FloatStream.zip(Arrays.asList(a, b, c), defaults, floats -> floats[0] + floats[1] + floats[2])
     *         .toFloatList();   // returns [10.0f, 13.0f, 5.0f]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current tuple are kept: the next call completes that tuple from the failed input
     * on, so no element is lost and the later tuples are not shifted.</p>
     *
     * @param streams the collection of float streams to zip; its contents are snapshotted, and {@code null} streams are treated as empty
     * @param valuesForNone the default values to use if the corresponding stream is shorter; the array is copied when
     *        this method is called
     * @param zipFunction the function to combine elements from all the streams; must not return {@code null}
     * @return a stream of combined values
     * @throws IllegalArgumentException if the size of {@code valuesForNone} doesn't match the size of the streams
     *         collection, or if {@code zipFunction} is {@code null}.
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Collection, float[], FloatNFunction)
     */
    public static FloatStream zip(final Collection<? extends FloatStream> streams, final float[] valuesForNone, final FloatNFunction<Float> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        //noinspection resource
        return Stream.zip(streams, valuesForNone, zipFunction).mapToFloat(UNBOX_ZIP_RESULT);
    }

    /**
     * Merges two float arrays into a single FloatStream based on the provided nextSelector function.
     * The nextSelector function determines which element to take next from the two arrays.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two sorted arrays in ascending order
     * float[] a = {1.0f, 3.0f, 5.0f};
     * float[] b = {2.0f, 4.0f, 6.0f};
     * float[] merged = FloatStream.merge(a, b, (x, y) -> Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0]
     *
     * // Always take from first array first
     * float[] firstPriority = FloatStream.merge(a, b, (x, y) -> MergeResult.TAKE_FIRST)
     *     .toArray();   // returns [1.0, 3.0, 5.0, 2.0, 4.0, 6.0]
     * }</pre>
     *
     * @param a the first float array ({@code null} is treated as empty)
     * @param b the second float array ({@code null} is treated as empty)
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a FloatStream containing the merged elements from the two input arrays
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Object[], Object[], BiFunction)
     */
    public static FloatStream merge(final float[] a, final float[] b, final FloatBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        if (N.isEmpty(a)) {
            return of(b);
        } else if (N.isEmpty(b)) {
            return of(a);
        }

        return new IteratorFloatStream(new FloatIteratorEx() {
            private final int lenA = a.length;
            private final int lenB = b.length;
            private int cursorA = 0;
            private int cursorB = 0;

            @Override
            public boolean hasNext() {
                return cursorA < lenA || cursorB < lenB;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (cursorA < lenA) {
                    if (cursorB >= lenB) {
                        return a[cursorA++];
                    }

                    final float aVal = a[cursorA];
                    final float bVal = b[cursorB];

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

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextFloat() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public FloatList toList() {
                final long remaining = (long) (lenA - cursorA) + (lenB - cursorB);

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final float[] result = new float[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    if (!hasNext()) {
                        return FloatList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextFloat();
                }

                return FloatList.of(result);
            }
        });
    }

    /**
     * Merges three float arrays into a single FloatStream based on the provided nextSelector function.
     * The nextSelector function determines which element to take next from the three arrays.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge three sorted arrays in ascending order
     * float[] a = {1.0f, 4.0f, 7.0f};
     * float[] b = {2.0f, 5.0f, 8.0f};
     * float[] c = {3.0f, 6.0f, 9.0f};
     * float[] merged = FloatStream.merge(a, b, c, (x, y) -> Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0]
     * }</pre>
     *
     * @param a the first float array ({@code null} is treated as empty)
     * @param b the second float array ({@code null} is treated as empty)
     * @param c the third float array ({@code null} is treated as empty)
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a FloatStream containing the merged elements from the three input arrays
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Object[], Object[], Object[], BiFunction)
     */
    public static FloatStream merge(final float[] a, final float[] b, final float[] c, final FloatBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        //noinspection resource
        return merge(merge(a, b, nextSelector).iteratorEx(), FloatIteratorEx.of(c), nextSelector);
    }

    /**
     * Merges two FloatIterators into a single FloatStream based on the provided nextSelector function.
     * The nextSelector function determines which element to take next from the two iterators.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two iterators in ascending order
     * FloatIterator a = FloatIterator.of(1.0f, 3.0f, 5.0f);
     * FloatIterator b = FloatIterator.of(2.0f, 4.0f, 6.0f);
     * float[] merged = FloatStream.merge(a, b, (x, y) -> Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0]
     *
     * // Custom merge logic
     * FloatIterator iter1 = FloatIterator.of(10.0f, 20.0f, 30.0f);
     * FloatIterator iter2 = FloatIterator.of(15.0f, 25.0f, 35.0f);
     * float[] custom = FloatStream.merge(iter1, iter2, (x, y) -> Float.compare(x, y) < 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [10.0, 15.0, 20.0, 25.0, 30.0, 35.0]
     * }</pre>
     *
     * @param a the first FloatIterator ({@code null} is treated as empty)
     * @param b the second FloatIterator ({@code null} is treated as empty)
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a FloatStream containing the merged elements from the two input iterators
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, BiFunction)
     */
    public static FloatStream merge(final FloatIterator a, final FloatIterator b, final FloatBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        // Local class avoids capturing a/b in synthetic final fields so exhausted subtrees can be collected and pruned in O(1).
        final class MergeIterator extends FloatIteratorEx {
            private FloatIterator iterA;
            private FloatIterator iterB;
            private float nextA = 0;
            private float nextB = 0;
            private boolean hasNextA = false;
            private boolean hasNextB = false;

            MergeIterator(final FloatIterator iterA, final FloatIterator iterB) {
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
            public float nextFloat() throws NoSuchElementException {
                // Peek both heads before calling the selector so a throwing selector retries the same values.
                if (!hasNextA && iterA != null) {
                    if (iterA.hasNext()) {
                        nextA = iterA.nextFloat();
                        hasNextA = true;
                    } else {
                        iterA = null;
                    }
                }

                if (!hasNextB && iterB != null) {
                    if (iterB.hasNext()) {
                        nextB = iterB.nextFloat();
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

        return new IteratorFloatStream(new MergeIterator(a, b));
    }

    /**
     * Merges three FloatIterators into a single FloatStream based on the provided nextSelector function.
     * The nextSelector function determines which element to take next from the three iterators.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge three iterators in ascending order
     * FloatIterator a = FloatIterator.of(1.0f, 4.0f, 7.0f);
     * FloatIterator b = FloatIterator.of(2.0f, 5.0f, 8.0f);
     * FloatIterator c = FloatIterator.of(3.0f, 6.0f, 9.0f);
     * float[] merged = FloatStream.merge(a, b, c, (x, y) -> Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0]
     * }</pre>
     *
     * @param a the first FloatIterator ({@code null} is treated as empty)
     * @param b the second FloatIterator ({@code null} is treated as empty)
     * @param c the third FloatIterator ({@code null} is treated as empty)
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a FloatStream containing the merged elements from the three input iterators
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, Iterator, BiFunction)
     */
    public static FloatStream merge(final FloatIterator a, final FloatIterator b, final FloatIterator c, final FloatBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        //noinspection resource
        return merge(merge(a, b, nextSelector).iteratorEx(), c, nextSelector);
    }

    /**
     * Merges two FloatStreams into a single FloatStream based on the provided nextSelector function.
     * The nextSelector function determines which element to take next from the two streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two sorted streams in ascending order
     * FloatStream a = FloatStream.of(1.0f, 3.0f, 5.0f);
     * FloatStream b = FloatStream.of(2.0f, 4.0f, 6.0f);
     * float[] merged = FloatStream.merge(a, b, (x, y) -> Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0]
     *
     * // Merge with custom logic (take smaller absolute value)
     * FloatStream s1 = FloatStream.of(-5.0f, -3.0f, -1.0f);
     * FloatStream s2 = FloatStream.of(-4.0f, -2.0f, 0.0f);
     * float[] byAbs = FloatStream.merge(s1, s2, (x, y) -> Math.abs(x) <= Math.abs(y) ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [-4.0, -2.0, 0.0, -5.0, -3.0, -1.0]
     * }</pre>
     *
     * @param a the first FloatStream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second FloatStream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a FloatStream containing the merged elements from the two input streams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Stream, Stream, BiFunction)
     */
    public static FloatStream merge(final FloatStream a, final FloatStream b, final FloatBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b), (ia, ib) -> merge(ia, ib, nextSelector).onClose(newCloseHandler(a, b)));
    }

    /**
     * Merges three FloatStreams into a single FloatStream based on the provided nextSelector function.
     * The nextSelector function determines which element to take next from the three streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge three sorted streams in ascending order
     * FloatStream a = FloatStream.of(1.0f, 4.0f, 7.0f);
     * FloatStream b = FloatStream.of(2.0f, 5.0f, 8.0f);
     * FloatStream c = FloatStream.of(3.0f, 6.0f, 9.0f);
     * float[] merged = FloatStream.merge(a, b, c, (x, y) -> Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0]
     * }</pre>
     *
     * @param a the first FloatStream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second FloatStream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param c the third FloatStream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a FloatStream containing the merged elements from the three input streams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Stream, Stream, Stream, BiFunction)
     */
    public static FloatStream merge(final FloatStream a, final FloatStream b, final FloatStream c, final FloatBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return merge(merge(a, b, nextSelector), c, nextSelector);
    }

    /**
     * Merges a collection of FloatStream into a single FloatStream based on the provided nextSelector function.
     * The nextSelector function determines which element to take next from the multiple streams.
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
     * // Merge multiple sorted streams in ascending order
     * List<FloatStream> streams = Arrays.asList(
     *     FloatStream.of(1.0f, 4.0f, 7.0f),
     *     FloatStream.of(2.0f, 5.0f, 8.0f),
     *     FloatStream.of(3.0f, 6.0f, 9.0f)
     * );
     * float[] merged = FloatStream.merge(streams, (x, y) -> Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0]
     *
     * // Merge dynamic set of streams
     * Set<FloatStream> streamSet = generateFloatStreams();
     * FloatStream combined = FloatStream.merge(streamSet, (a, b) -> Float.compare(a, b) < 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
     * }</pre>
     *
     * @param streams the collection of FloatStream instances to merge; a {@code null} collection and {@code null} elements are treated as empty
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a FloatStream containing the merged elements from the input FloatStreams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws IllegalStateException if {@code streams} contains more than one stream and any of them is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Collection, BiFunction)
     */
    public static FloatStream merge(final Collection<? extends FloatStream> streams, final FloatBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        if (N.isEmpty(streams)) {
            return empty();
        }

        // The pairs are taken straight from the collection's iterator - no up-front copy: the collection must not
        // change during this call.
        Iterator<? extends FloatStream> iter = streams.iterator();
        int size = streams.size();

        if (size == 1) {
            final FloatStream stream = iter.next();
            return stream == null ? empty() : stream;
        } else if (size == 2) {
            final FloatStream a = iter.next();
            final FloatStream b;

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
        final List<FloatStream> created = new ArrayList<>(size - 1);

        try {
            while (size > 1) {
                final List<FloatStream> nextLevel = new ArrayList<>((size + 1) / 2);

                for (int i = 0; i + 1 < size; i += 2) {
                    final FloatStream a = iter.next();
                    final FloatStream b;

                    try {
                        b = iter.next();
                    } catch (final RuntimeException | Error e) {
                        closeOpenedSource(a, e);
                        throw e;
                    }

                    final FloatStream merged = merge(a, b, nextSelector);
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
     * Abstract extension of {@code FloatStream}, reserved for internal use by the stream framework.
     *
     * <p>Its only constructor is private, so it cannot be subclassed outside {@code FloatStream}; it currently has no
     * subclasses (the internal implementations extend {@code FloatStream} through {@code AbstractFloatStream}).
     */
    public abstract static class FloatStreamEx extends FloatStream {
        private FloatStreamEx(final boolean sorted, final Collection<LocalRunnable> closeHandlers) { //NOSONAR
            super(sorted, closeHandlers);
            // Factory class.
        }
    }
}
