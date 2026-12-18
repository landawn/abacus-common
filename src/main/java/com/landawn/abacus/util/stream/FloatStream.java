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
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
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
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.FloatSummaryStatistics;
import com.landawn.abacus.util.Fn.FF;
import com.landawn.abacus.util.IndexedFloat;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.InternalUtil.ConcatSources;
import com.landawn.abacus.util.KahanSummation;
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
 * A stream of primitive {@code float} values.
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
 * <h2>Working with {@code float} values</h2>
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
 * <p><b>Argument and callback validation:</b> a {@code null} function argument (mapper, predicate, comparator,
 * collector, supplier or action) of a stream operation is rejected with {@link IllegalArgumentException}, and the
 * stream is closed before the exception propagates, whether or not the individual method's Javadoc repeats it.
 * A callback that returns {@code null} where a value is required (for example a {@code mapPartial} mapper, a
 * {@code mapFactory} or a {@code collect} supplier) fails with {@link NullPointerException}.
 *
 * <h2>Usage examples</h2>
 * <pre>{@code
 * // Basic float stream operations
 * FloatStream.of(1.5f, 2.7f, 3.1f, 4.9f, 5.2f)
 *     .filter(f -> f > 3.0f)  // keeps values > 3.0
 *     .map(f -> f * 2)        // maps each value to its double
 *     .sum();                 // returns approximately 26.4
 *
 * // Statistical operations
 * FloatSummaryStatistics stats = FloatStream.of(-3.0f, 18.5f, 21.0f)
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
 * IntStream counts = FloatStream.of(2.5f, 2.7f, 4.0f)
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
 * @see BaseStream
 * @see Stream
 * @see EntryStream
 * @see ByteStream
 * @see CharStream
 * @see ShortStream
 * @see IntStream
 * @see LongStream
 * @see DoubleStream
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
     * Returns a stream of the elements that match {@code predicate}.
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
    public abstract FloatStream filter(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the longest matching prefix of a sequential stream.
     * The first element for which {@code predicate} returns {@code false} is excluded.
     *
     * <p>In parallel, workers can test and emit matching elements beyond the first
     * nonmatching element. Use a sequential pipeline when the exact prefix matters.</p>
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
    public abstract FloatStream takeWhile(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException;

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
    public abstract FloatStream dropWhile(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code float} values produced by applying {@code mapper} to each element.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code float} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#map(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream map(FloatUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code int} values produced by applying {@code mapper} to each element.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code int} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(FloatUnaryOperator)
     * @see #mapToObj(FloatFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream mapToInt(FloatToIntFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code long} values produced by applying {@code mapper} to each element.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code long} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(FloatUnaryOperator)
     * @see #mapToDouble(FloatToDoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream mapToLong(FloatToLongFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code double} values produced by applying {@code mapper} to each element.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code double} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(FloatUnaryOperator)
     * @see #mapToLong(FloatToLongFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream mapToDouble(FloatToDoubleFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the elements produced by applying {@code mapper} to each element.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param <T> the element type of the new stream
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(FloatUnaryOperator)
     * @see #mapToInt(FloatToIntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> mapToObj(FloatFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code float} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code float} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns this stream, the result itself, or a view sharing either iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#flatMap(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream flatMap(FloatFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting collections
     * into a single stream of {@code float} values. A {@code null} result contributes no elements.
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for different {@code flatMap} variants:</p>
     * <ul>
     *   <li>{@link #flatMap(FloatFunction) flatMap} (uppercase 'M') - transforms each element into a {@link FloatStream}.</li>
     *   <li>{@link #flatmap(FloatFunction) flatmap} (this method, lowercase 'm') - transforms each element into a {@link java.util.Collection Collection} of {@link Float}.</li>
     *   <li>{@link #flatMapArray(FloatFunction) flatMapArray} - transforms each element into a {@code float[]}.</li>
     * </ul>
     *
     * <p><b>Null elements within a collection</b> returned by the mapper are <em>not</em> propagated as
     * exceptions. Each {@code null} {@link Float} entry is replaced with the primitive default value
     * {@code 0f} so that this operation never throws {@link NullPointerException} when unboxing.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a collection
     * @return a stream of the {@code float} values from the mapped collections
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
     * Applies {@code mapper} to each element and flattens the resulting arrays
     * into a single stream of {@code float} values. A {@code null} result contributes no elements.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to an array
     * @return a stream of the {@code float} values from the mapped arrays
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
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code int} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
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
    public abstract IntStream flatMapToInt(FloatFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code long} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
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
    public abstract LongStream flatMapToLong(FloatFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code double} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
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
    public abstract DoubleStream flatMapToDouble(FloatFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of elements. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param <T> the element type of the new stream
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the elements from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapToObj(FloatFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Applies {@code mapper} to each element and flattens the resulting collections
     * into a single stream of elements. A {@code null} result contributes no elements.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param <T> the element type of the new stream
     * @param mapper a stateless, non-interfering function that maps each element to a collection
     * @return a stream of the elements from the mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatmapToObj(FloatFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Applies {@code mapper} to each element and flattens the resulting arrays
     * into a single stream of elements. A {@code null} result contributes no elements.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param <T> the element type of the new stream
     * @param mapper a stateless, non-interfering function that maps each element to an array
     * @return a stream of the elements from the mapped arrays
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapArrayToObj(FloatFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and returns a stream of the
     * values present in the resulting optionals. Empty optionals contribute no elements.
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
    public abstract FloatStream mapPartial(FloatFunction<OptionalFloat> mapper) throws IllegalStateException, IllegalArgumentException;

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
    public abstract FloatStream rangeMap(final FloatBiPredicate sameRange, final FloatBinaryOperator mapper)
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
    public abstract <T> Stream<T> rangeMapToObj(final FloatBiPredicate sameRange, final FloatBiFunction<? extends T> mapper)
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
    public abstract Stream<FloatList> collapse(final FloatBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException;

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
    public abstract FloatStream collapse(final FloatBiPredicate collapsible, final FloatBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements and reduces each group to a single value.
     * For each candidate, {@code collapsible} tests the first and last elements of the
     * current group together with the candidate.
     * A failed test starts a new group at the candidate.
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
    public abstract FloatStream collapse(final FloatTriPredicate collapsible, final FloatBinaryOperator mergeFunction)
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
    public abstract FloatStream scan(final FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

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
    public abstract FloatStream scan(final float init, final FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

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
    public abstract FloatStream scan(final float init, final boolean initIncluded, final FloatBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream with the values in {@code a} before the elements of this stream.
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
     * @param a the values to prepend, or {@code null} for no values
     * @return a stream with the specified elements prepended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract FloatStream prepend(final float... a) throws IllegalStateException;

    /**
     * Returns a stream with the values in {@code a} after the elements of this stream.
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
     * @param a the values to append, or {@code null} for no values
     * @return a stream with the specified elements appended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract FloatStream append(final float... a) throws IllegalStateException;

    /**
     * Returns a stream of the elements of this stream, or the values in {@code a} if this stream is empty.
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
     * @param a the values to use if this stream is empty, or {@code null} for no values
     * @return a stream containing this stream's elements if it is non-empty, otherwise the specified elements;
     *         this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract FloatStream appendIfEmpty(final float... a) throws IllegalStateException;

    /**
     * Selects up to {@code n} of the greatest elements in natural order.
     * If the stream contains fewer than {@code n} elements, all are selected.
     * The order of the selected elements is unspecified.
     *
     * <p>Selection runs sequentially, even for a parallel stream. For positive {@code n}, the first
     * traversal consumes and closes an iterator-backed source before returning any value.
     * With the built-in natural order, a direct repetition can skip positions that cannot
     * affect the result, even after a reversal or rotation.</p>
     *
     * <p>If a source read fails, the source remains open. Retrying resumes selection,
     * and closing the result closes the source.</p>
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
    public abstract FloatStream top(int n) throws IllegalStateException, IllegalArgumentException;

    /**
     * Selects up to {@code n} of the greatest elements according to {@code comparator}.
     * If the stream contains fewer than {@code n} elements, all are selected.
     * The order of the selected elements is unspecified.
     *
     * <p>Selection runs sequentially, even for a parallel stream. For positive {@code n}, the first
     * traversal consumes and closes an iterator-backed source before returning any value.
     * With the built-in natural order, a direct repetition can skip positions that cannot
     * affect the result, even after a reversal or rotation.</p>
     *
     * <p>If a source read fails, the source remains open. Retrying resumes selection,
     * and closing the result closes the source.</p>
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
    public abstract FloatStream top(final int n, Comparator<? super Float> comparator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collects the elements of this stream into a {@link FloatList} without boxing.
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
     * @return a list containing the elements of this stream
     * @throws IllegalStateException if the stream is already closed or the result is known to contain more than
     *         {@code Integer.MAX_VALUE - 8} elements
     */
    @SequentialOnly
    @TerminalOp
    public abstract FloatList toFloatList() throws IllegalStateException;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value.
     * Duplicate keys cause an {@link IllegalStateException}.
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
     * @return a map of the resulting keys and values
     * @throws IllegalStateException if the stream is already closed or duplicate keys are encountered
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
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value. The {@code mapFactory} creates the result map.
     * Duplicate keys cause an {@link IllegalStateException}.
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
     * @return a map of the resulting keys and values
     * @throws IllegalStateException if the stream is already closed or duplicate keys are encountered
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
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value.
     * For duplicate keys, {@code mergeFunction} combines the values.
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
     * @return a map of the resulting keys and values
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
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value. The {@code mapFactory} creates the result map.
     * For duplicate keys, {@code mergeFunction} combines the values.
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
     * @return a map of the resulting keys and values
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
     * Groups the elements by the keys returned by {@code keyMapper}.
     * The {@code downstream} collector reduces each group to a single result.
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
     * @return a map from each key to the result of the downstream reduction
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
     * Groups the elements by the keys returned by {@code keyMapper}.
     * The {@code downstream} collector reduces each group to a single result. The {@code mapFactory} creates the result map.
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
     * <p>During reduction, the supplied map can temporarily hold intermediate values whose type differs
     * from the final result type. If the downstream collector changes the type, use a map that permits
     * those values. A runtime type check on values can otherwise cause a {@link ClassCastException}.</p>
     *
     * @param <K> the type of the keys
     * @param <D> the result type of the downstream reduction
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception that the keyMapper may throw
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
    public abstract <K, D, M extends Map<K, D>, E extends Exception> M groupTo(Throwables.FloatFunction<? extends K, E> keyMapper,
            final Collector<? super Float, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E;

    /**
     * Combines the elements of this stream using {@code accumulator}.
     * The reduction starts with {@code identity}, which is also the result for an empty stream.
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
     * @return the reduced value, or {@code identity} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(Object, BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract float reduce(float identity, FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines the elements of this stream using {@code accumulator}.
     * The first element supplies the initial value. An empty stream produces an empty optional.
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
     * @return the reduced value, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract OptionalFloat reduce(FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collects the elements into a mutable result container.
     * The {@code supplier} creates a fresh container and {@code accumulator} adds each element.
     * In parallel, workers can create separate containers. The {@code combiner} merges the
     * second container into the first. It must be associative and compatible with the accumulator.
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
    public abstract <R> R collect(Supplier<R> supplier, ObjFloatConsumer<? super R> accumulator, BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Collects the elements into a mutable result container.
     * The {@code supplier} creates a fresh container and {@code accumulator} adds each element.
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
     * Applies {@code action} to each element.
     *
     * <p>Parallel workers can invoke the action concurrently and in any order.
     * The action must coordinate access to any shared mutable state.</p>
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
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws E if the action throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> void forEach(final Throwables.FloatConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E;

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
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on the index and value of each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws ArithmeticException if the index exceeds {@code Integer.MAX_VALUE}
     * @throws E if the action throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> void forEachIndexed(Throwables.IntFloatConsumer<E> action)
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
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return {@code true} if at least one element matches, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean anyMatch(final Throwables.FloatPredicate<E> predicate)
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
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return {@code true} if every element matches, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean allMatch(final Throwables.FloatPredicate<E> predicate)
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
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return {@code true} if no element matches, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean noneMatch(final Throwables.FloatPredicate<E> predicate)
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
     * OptionalFloat first = FloatStream.of(1f, 2f, 3f).findFirst();  // returns OptionalFloat.of(1f)
     * OptionalFloat none = FloatStream.empty().findFirst();          // returns OptionalFloat.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return the first element, or an empty optional if the stream is empty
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
     * Returns the first element, or an empty optional if the stream is empty.
     *
     * <p>This is an alias for {@link #first()}, even on a parallel stream. It reads the first
     * element of the current pipeline. For a parallel search that can return any match,
     * use {@code findAny(predicate)}.
     * Parallel stages upstream may already have reordered the elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalFloat any = FloatStream.of(1f, 2f, 3f).findAny();  // returns OptionalFloat.of(1f)
     * OptionalFloat none = FloatStream.empty().findAny();        // returns OptionalFloat.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return the first element, or an empty optional if the stream is empty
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
     * Returns the first matching element, or an empty optional if no element matches.
     *
     * <p>The first match is the one with the lowest index in the current pipeline.
     * Parallel workers may test later elements before the result is known. Use
     * {@code findAny(predicate)} when any match will do.
     * Parallel stages upstream may already have reordered the elements.</p>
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
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return the first matching element, or an empty optional if no element matches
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
     * Returns a matching element, or an empty optional if no element matches.
     *
     * <p>A sequential search returns the first match. A parallel search can return any
     * match, so repeated searches over the same source may give different results.</p>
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
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return a matching element, or an empty optional if no element matches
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
     * Returns the last matching element, or an empty optional if no element matches.
     *
     * <p>The last match is the one with the highest index in the current pipeline.
     * Iterator-backed streams generally traverse the remaining elements. An array-backed
     * stream can search backwards and stop at the first match it encounters.
     * Parallel stages upstream may already have reordered the elements.</p>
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
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return the last matching element, or an empty optional if no element matches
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
     * Returns the minimum element, or an empty optional if the stream is empty.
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
     * @return the minimum element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalFloat min() throws IllegalStateException;

    /**
     * Returns the maximum element, or an empty optional if the stream is empty.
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
     * @return the maximum element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalFloat max() throws IllegalStateException;

    /**
     * Returns the {@code k}th largest element, or an empty optional if the stream contains
     * fewer than {@code k} elements. The largest element has rank one.
     * Ordering follows {@link Float#compare(float, float)}. In particular, {@code NaN} ranks above positive infinity.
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
     * @param k the one-based rank in descending order
     * @return the {@code k}th largest element, or an empty optional if there are fewer than {@code k} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is not positive.
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalFloat kthLargest(int k) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the sum of the elements as a {@code double}, or {@code 0} if the stream is empty.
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
     * @return the sum of the elements, or zero if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #average()
     * @see #reduce(float, FloatBinaryOperator)
     */
    @SequentialOnly
    @TerminalOp
    public abstract double sum() throws IllegalStateException;

    /**
     * Returns the arithmetic mean of the elements, or an empty optional if the stream is empty.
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
     * @return the arithmetic mean of the elements, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalDouble average() throws IllegalStateException;

    /**
     * Returns the count, sum, minimum, maximum, and average of the elements in this stream.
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
     * @return the summary statistics for the elements
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract FloatSummaryStatistics summaryStatistics() throws IllegalStateException;

    /**
     * Returns the summary statistics and an optional map of percentiles for this stream.
     * For an empty stream, the statistics have a count of zero and the optional is empty.
     *
     * <p>To calculate the percentiles of the elements in the stream, all elements will be loaded into memory and sorted
     * (using parallel sort when this stream is parallel) if not already sorted.</p>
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
     * @return a pair of summary statistics and an optional map from each {@link Percentage} to its value
     * @throws IllegalStateException if the stream is already closed
     */
    @ParallelSupported
    @TerminalOp
    public abstract Pair<FloatSummaryStatistics, Optional<Map<Percentage, Float>>> summaryStatisticsAndPercentiles() throws IllegalStateException;

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream.of(1.0f, 2.0f, 3.0f)
     *            .zipWith(FloatStream.of(10.0f, 20.0f, 30.0f, 40.0f),
     *                     (a, b) -> a + b)
     *            .toArray();   // returns [11.0f, 22.0f, 33.0f]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the FloatStream to be combined with the current FloatStream. Must be {@code non-null}. Will be closed along with this stream.
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     * @see #zipWith(FloatStream, float, float, FloatBinaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream zipWith(FloatStream b, FloatBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the second FloatStream to be combined with the current FloatStream. Will be closed along with this FloatStream.
     * @param c the third FloatStream to be combined with the current FloatStream. Will be closed along with this FloatStream.
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     * @see #zipWith(FloatStream, FloatStream, float, float, float, FloatTernaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream zipWith(FloatStream b, FloatStream c, FloatTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatStream.of(1.0f, 2.0f, 3.0f)
     *            .zipWith(FloatStream.of(10.0f), 0.0f, 0.0f, (a, b) -> a + b)
     *            .toArray();   // returns [11.0f, 2.0f, 3.0f]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the FloatStream to be combined with the current FloatStream. Will be closed along with this FloatStream.
     * @param valueForNoneA the default value after this stream is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream zipWith(FloatStream b, float valueForNoneA, float valueForNoneB, FloatBinaryOperator zipFunction)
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
     * FloatStream.of(1.0f, 2.0f, 3.0f)
     *            .zipWith(FloatStream.of(10.0f), FloatStream.of(100.0f),
     *                     0.0f, 0.0f, 0.0f,
     *                     (a, b, c) -> a + b + c)
     *            .toArray();   // returns [111.0f, 2.0f, 3.0f]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the second FloatStream to be combined with the current FloatStream. Will be closed along with this FloatStream.
     * @param c the third FloatStream to be combined with the current FloatStream. Will be closed along with this FloatStream.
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
    public abstract FloatStream zipWith(FloatStream b, FloatStream c, float valueForNoneA, float valueForNoneB, float valueForNoneC,
            FloatTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream in which each {@code float} value is converted to {@code double}.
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
     * @return a stream of the converted {@code double} values
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream asDoubleStream() throws IllegalStateException;

    /**
     * Returns a stream in which each {@code float} value is boxed as a {@link Float}.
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
     * @return a stream of the boxed values
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<Float> boxed() throws IllegalStateException;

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
    public FloatIterator iterator() throws IllegalStateException {
        assertNotClosed();

        warnIfCloseHandlers();

        return iteratorEx();
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    abstract FloatIteratorEx iteratorEx() throws IllegalStateException;

    // Internal traversal must not mark a private cycle as retained. Preserve acquisition
    // hooks on custom streams and leave any previously exposed cursor marked.
    final FloatIteratorEx iteratorForPipeline() {
        if (getClass() == IteratorFloatStream.class || this instanceof ParallelIteratorFloatStream) {
            assertNotClosed();
            return ((IteratorFloatStream) this).elements;
        }
        return iteratorEx();
    }

    /**
     * Returns an empty stream.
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
     * @return an empty stream
     */
    public static FloatStream empty() {
        return new ArrayFloatStream(N.EMPTY_FLOAT_ARRAY, true, null);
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
     * // Lazy evaluation - supplier is called when the stream is consumed, not when it is only closed
     * FloatStream deferred = FloatStream.defer(() -> {
     *     System.out.println("Creating stream...");   // prints when stream is consumed
     *     return FloatStream.of(1.0f, 2.0f, 3.0f);
     * });
     *
     * double sum = deferred.sum();   // prints "Creating stream..." and returns 6.0
     *
     * // Closing without consuming the stream skips the allocation.
     * FloatStream unused = FloatStream.defer(() -> FloatStream.of(new float[1_000]));
     * unused.close();
     * }</pre>
     *
     * @param supplier the supplier of the input stream
     * @return a sequential stream that obtains its input on demand
     * @throws IllegalArgumentException if {@code supplier} is {@code null}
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
        final FloatStream result = FloatStream.of(iter).onClose(deferred.closeHandler(iter));

        deferred.setDeferredStream(result);

        return result;
    }

    /**
     * Returns a stream containing the unboxed value of {@code e}, or an empty stream if {@code e} is {@code null}.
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
     * Float maybeValue = Map.of("a", 1.0f).get("b");
     * float result = FloatStream.ofNullable(maybeValue)
     *     .findFirst()
     *     .orElse(0.0f);
     * }</pre>
     *
     * @param e the element to include, or {@code null} for an empty stream
     * @return a stream containing zero or one element
     */
    public static FloatStream ofNullable(final Float e) {
        return e == null ? empty() : of(e);
    }

    /**
     * Returns a stream over the array in index order.
     * A {@code null} or empty array produces an empty stream.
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
     * @param a the source array, which may be {@code null}
     * @return a stream of the values in the array
     */
    public static FloatStream of(final float... a) {
        return N.isEmpty(a) ? empty() : new ArrayFloatStream(a);
    }

    /**
     * Returns a stream over the specified array range, from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). A {@code null} array has length zero.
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
     * @param a the source array, which may be {@code null}
     * @param fromIndex the inclusive start index
     * @param toIndex the exclusive end index
     * @return a stream of the values in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex} exceeds the array length, or {@code fromIndex > toIndex}
     */
    public static FloatStream of(final float[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : new ArrayFloatStream(a, fromIndex, toIndex);
    }

    /**
     * Returns a stream over the array in index order.
     * A {@code null} or empty array produces an empty stream.
     * Each {@code null} element contributes {@code 0}.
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
     * @param a the source array, which may be {@code null}
     * @return a stream of the unboxed values in the array
     */
    public static FloatStream of(final Float[] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).mapToFloat(FF.unbox());
    }

    /**
     * Returns a stream over the specified array range, from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). A {@code null} array has length zero.
     * Each {@code null} element contributes {@code 0}.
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
     * @param a the source array, which may be {@code null}
     * @param fromIndex the inclusive start index
     * @param toIndex the exclusive end index
     * @return a stream of the unboxed values in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex} exceeds the array length, or {@code fromIndex > toIndex}
     */
    public static FloatStream of(final Float[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : Stream.of(a, fromIndex, toIndex).mapToFloat(FF.unbox());
    }

    /**
     * Returns a stream over the collection in iteration order.
     * A {@code null} or empty collection produces an empty stream.
     * Each {@code null} element contributes {@code 0}.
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
     * @param c the source collection, which may be {@code null}
     * @return a stream of the unboxed values in the collection
     */
    public static FloatStream of(final Collection<? extends Float> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        final List<?> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            final Object value = copies.getFirst();
            if (value == null || value instanceof Float) {
                return repeat(value == null ? 0 : (Float) value, copies.size());
            }
        }

        return Stream.of(ObjIteratorEx.ofCollectionIterator(c)).mapToFloat(FF.unbox());
    }

    /**
     * Returns a stream over the remaining elements of {@code iterator}.
     * A {@code null} iterator produces an empty stream. Traversal advances the supplied
     * iterator, so do not use it independently while the stream is open. A short-circuiting
     * operation may leave elements unread. Closing the stream does not drain the iterator.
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
     *     public float nextFloat() {
     *         if (!hasNext()) {
     *             throw new NoSuchElementException();
     *         }
     *         return ++count * 1.5f;
     *     }
     * };
     * FloatStream.of(custom).toArray();   // returns [1.5f, 3.0f, 4.5f]
     * }</pre>
     *
     * @param iterator the source iterator, which may be {@code null}
     * @return a stream over the remaining elements
     */
    public static FloatStream of(final FloatIterator iterator) {
        return iterator == null ? empty() : new IteratorFloatStream(iterator);
    }

    /**
     * Returns a stream over the remaining values of {@code buf}, from its current
     * position (inclusive) to its limit (exclusive). A {@code null} buffer produces an empty stream.
     *
     * <p>The window {@code [position, limit)} is fixed when this method is called. The elements are read from the
     * buffer when the stream is traversed (directly from its backing array when {@link FloatBuffer#hasArray()} is
     * {@code true}, otherwise by absolute {@code get(int)} on a {@link FloatBuffer#duplicate() duplicate} taken when this
     * method is called), so the stream is a live view of that window: a write to the buffer is seen by elements not
     * yet read. This method never changes the buffer's position or limit, and changing them afterwards (for example
     * with {@code limit(n)}, {@code flip()} or {@code clear()}) does not affect the stream, so the buffer remains
     * usable right away. For a buffer without an accessible backing array, exhaustion or stream closure
     * releases the stream's reference to the duplicate.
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
     * @param buf the source buffer, which may be {@code null}
     * @return a stream over the remaining values in the buffer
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
        final BufferWindow<FloatBuffer> window = new BufferWindow<>(buf.duplicate());

        return new IteratorFloatStream(new FloatIteratorEx() {
            @Override
            public boolean hasNext() {
                return window.view() != null;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                final float result = window.current().get(window.position());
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
            public float[] toArray() {
                final FloatBuffer current = window.view();
                if (current == null) {
                    return N.EMPTY_FLOAT_ARRAY;
                }

                final float[] result = new float[current.limit() - window.position()];
                current.get(window.position(), result);
                window.run();
                return result;
            }

            @Override
            public FloatList toList() {
                return FloatList.of(toArray());
            }

            @Override
            public void closeResource() {
                window.run();
            }
        }, mergeCloseHandlers(window, null));
    }

    private static final Function<float[][], FloatStream> flattMapper = FloatStream::flatten;

    /**
     * Returns a stream of the array elements in row order.
     * A {@code null} array produces an empty stream. Null rows are treated as empty.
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
     * @param a the two-dimensional array to flatten
     * @return a stream of the flattened elements
     */
    public static FloatStream flatten(final float[][] a) {
        return concat(a);
    }

    /**
     * Returns a stream of the array elements in row order or column order.
     * Skips missing positions in shorter rows.
     * A {@code null} array produces an empty stream. Null rows are treated as empty.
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
     * <p>Horizontal traversal obtains each row when needed. Vertical traversal fixes the element count
     * at this call and binds a single row immediately. Keep row lengths stable during vertical traversal.
     * Shortening a row may cause a {@link java.util.ConcurrentModificationException}.
     * A direct vertical skip over a rectangular array takes constant time.
     *
     * @param a the two-dimensional array to flatten
     * @param vertically {@code true} to read column by column, {@code false} to read row by row
     * @return a stream of the flattened elements
     */
    public static FloatStream flatten(final float[][] a, final boolean vertically) {
        if (!vertically) {
            return concat(a);
        } else if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            return of(a[0]);
        }

        final VerticalCursor<float[]> cursor = new VerticalCursor<>(a);
        if (!cursor.hasNext()) {
            return empty();
        }

        return of(new FloatIteratorEx() {
            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            @Override
            public float nextFloat() {
                final float[] row = cursor.nextRow();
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
            public FloatList toList() {
                if (!cursor.hasNext()) {
                    return new FloatList();
                }

                final float[] result = new float[checkedArraySize(cursor.remaining)];
                for (int i = 0; i < result.length; i++) {
                    result[i] = nextFloat();
                }
                cursor.count();
                return FloatList.of(result);
            }
        });
    }

    /**
     * Returns a stream of the array elements in row order or column order.
     * Pads shorter rows to the length of the longest row using {@code valueForAlignment}.
     * A {@code null} array produces an empty stream. A {@code null} row receives only padding.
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
     * <p>The width is fixed at this call. A single row is bound immediately. A direct skip or count
     * after construction takes constant time in either traversal order.
     *
     * @param a the two-dimensional array to flatten
     * @param valueForAlignment the value to use for missing positions in shorter rows
     * @param vertically {@code true} to read column by column, {@code false} to read row by row
     * @return a stream of the flattened elements
     */
    public static FloatStream flatten(final float[][] a, final float valueForAlignment, final boolean vertically) {
        if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            // Sized from the rows at this call, like the vertical walk: a single row is taken here, as is.
            return of(a[0]);
        }

        final PaddedCursor<float[]> cursor = new PaddedCursor<>(a, vertically);
        if (!cursor.hasNext()) {
            return empty();
        }

        return of(new FloatIteratorEx() {
            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            @Override
            public float nextFloat() {
                final float[] row = cursor.nextRow();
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
            public FloatList toList() {
                if (!cursor.hasNext()) {
                    return new FloatList();
                }

                final float[] result = new float[checkedArraySize(cursor.remaining)];
                if (!vertically) {
                    // The sign bit distinguishes -0.0 from the default array value.
                    cursor.copyRows(result,
                            Float.floatToRawIntBits(valueForAlignment) == 0 ? null : (from, to) -> Arrays.fill(result, from, to, valueForAlignment));
                } else {
                    for (int i = 0; i < result.length; i++) {
                        result[i] = nextFloat();
                    }
                }
                cursor.count();
                return FloatList.of(result);
            }
        });
    }

    /**
     * Returns a stream of the elements of the three-dimensional array in nested index order.
     * A {@code null} array produces an empty stream. Null subarrays at any level are treated as empty.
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
     * @param a the three-dimensional array to flatten
     * @return a stream of the flattened elements
     */
    public static FloatStream flatten(final float[][][] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).flatMapToFloat(flattMapper);
    }

    /**
     * Returns a stream containing {@code n} copies of {@code element}.
     * A count of zero produces an empty stream.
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
     * <p>On this source, {@code min()}, {@code max()}, {@code last()}, {@code kthLargest(k)}, {@code distinct()}, {@code toSet()}
     * and {@code toMultiset()} take constant time and space. If more than {@link Integer#MAX_VALUE} elements
     * remain, {@code toMultiset()} consumes the first excess element and throws {@link IllegalArgumentException}.</p>
     *
     * @param element the element to repeat
     * @param n the number of copies, which must be nonnegative
     * @return a stream containing {@code n} copies of {@code element}
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public static FloatStream repeat(final float element, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return empty();
        } else if (n < 10) {
            return new ArrayFloatStream(Array.repeat(element, (int) n), !Float.isNaN(element), null);
        }

        class RepeatIterator extends FloatIteratorEx implements FloatIteratorEx.Repeated {
            private long cnt = n;

            @Override
            RepeatedPrimitive<Float> repeatedSource() {
                return this;
            }

            @Override
            public float repeatedValue() {
                return element;
            }

            @Override
            public void retainRank(final int rank, final boolean fromEnd) {
                cnt = cnt >= rank ? 1 : 0;
            }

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
        }

        return new IteratorFloatStream(new RepeatIterator(), !Float.isNaN(element), null);
    }

    /**
     * Returns an infinite stream of uniformly distributed pseudorandom {@code float} values
     * from {@code 0.0} (inclusive) to {@code 1.0} (exclusive). The source uses {@link java.util.concurrent.ThreadLocalRandom}.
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
     * @return an infinite stream of pseudorandom {@code float} values
     */
    public static FloatStream random() {
        return generate(() -> ThreadLocalRandom.current().nextFloat());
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
     * @param hasNext a supplier that determines whether to produce another element
     * @param next the supplier of successive elements
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code next} is {@code null}.
     * @see Stream#iterate(BooleanSupplier, Supplier)
     */
    public static FloatStream iterate(final BooleanSupplier hasNext, final FloatSupplier next) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(next, cs.next);

        return of(FloatIterator.generate(hasNext, next));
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
     * @param hasNext a supplier that determines whether to produce another element
     * @param f a function that computes the next candidate from the preceding value
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, BooleanSupplier, java.util.function.UnaryOperator)
     */
    public static FloatStream iterate(final float init, final BooleanSupplier hasNext, final FloatUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return of(FloatIterator.generate(hasNext, new FloatSupplier() {
            private float value = init;
            private boolean first = true;

            @Override
            public float getAsFloat() {
                if (first) {
                    first = false;
                } else {
                    value = f.applyAsFloat(value);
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
     * float[] lessThan10 = FloatStream.iterate(1f, x -> x < 10, x -> x + 1)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0]
     *
     * float[] geometric = FloatStream.iterate(1f, x -> x < 100, x -> x * 2)
     *     .toArray();   // returns [1.0, 2.0, 4.0, 8.0, 16.0, 32.0, 64.0]
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext a predicate that tests each candidate before it is emitted
     * @param f a function that computes the next candidate from the preceding value
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, java.util.function.Predicate, java.util.function.UnaryOperator)
     */
    public static FloatStream iterate(final float init, final FloatPredicate hasNext, final FloatUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        final class ConditionalIterator extends FloatIteratorEx {
            private FloatPredicate condition;
            private FloatUnaryOperator step;
            private float candidate;
            private byte state = UNTESTED;

            ConditionalIterator(final float seed, final FloatPredicate condition, final FloatUnaryOperator step) {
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
                        candidate = step.applyAsFloat(candidate);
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
            public float nextFloat() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return candidate;
            }
        }

        return new IteratorFloatStream(new ConditionalIterator(init, hasNext, f));
    }

    /**
     * Returns an infinite stream starting with {@code init}. Each subsequent element is
     * the result of applying {@code f} to the preceding element.
     *
     * <p>Calling this iterator's {@code nextFloat()} from {@code f} throws {@link IllegalStateException}.</p>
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
     * @param f a function that computes the next candidate from the preceding value
     * @return an infinite stream of the generated elements
     * @throws IllegalArgumentException if {@code f} is {@code null}
     * @see Stream#iterate(Object, java.util.function.UnaryOperator)
     */
    public static FloatStream iterate(final float init, final FloatUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(f, cs.f);

        return new IteratorFloatStream(new FloatIteratorEx() {
            private float cur = init;
            // The seed is already available. Only later reads need a call to the step function.
            private byte state = BUFFERED;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public float nextFloat() {
                if (state == UNBUFFERED) {
                    state = SELECTING;
                    try {
                        cur = f.applyAsFloat(cur);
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
     * @param s the supplier of successive elements
     * @return an infinite stream of the supplied elements
     * @throws IllegalArgumentException if {@code s} is {@code null}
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
     * Returns a stream that traverses the supplied arrays in order, one at a time.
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
     * @param a the arrays of floats to concatenate; {@code null} arrays are treated as empty.
     *        The arrays are not copied. Each row is selected when traversal reaches it.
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

        // A constructor argument avoids retaining the caller's outer array in a synthetic
        // field. Once the last row is selected, only that row is needed.
        final class Rows extends FloatIteratorEx {
            private float[][] rows;
            private float[] current;
            private int next;
            private int cursor;
            private int length;

            Rows(final float[][] rows) {
                this.rows = rows;
            }

            @Override
            public boolean hasNext() {
                return cursor < length || nextRow();
            }

            private boolean nextRow() {
                while (rows != null) {
                    final float[] row = rows[next++];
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
            public float nextFloat() throws NoSuchElementException {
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
            KahanSummation drainSummation() {
                // Preserve the accumulator across rows. Combining per-row sums changes rounding.
                final KahanSummation result = new KahanSummation();
                while (cursor < length) {
                    result.add(current[cursor++]);
                }

                if (rows != null) {
                    while (next < rows.length) {
                        final float[] row = rows[next++];
                        if (row != null) {
                            for (final float value : row) {
                                result.add(value);
                            }
                        }
                    }
                }

                finish();

                return result;
            }

            @Override
            public long count() {
                final long result = remainingCount();
                finish();
                return result;
            }

            @Override
            public float[] toArray() {
                final long total = remainingCount();
                if (total > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + total);
                }

                final float[] result = total == 0 ? N.EMPTY_FLOAT_ARRAY : new float[(int) total];
                int pos = length - cursor;

                if (pos > 0) {
                    System.arraycopy(current, cursor, result, 0, pos);
                }

                if (rows != null) {
                    for (int i = next; i < rows.length; i++) {
                        final float[] row = rows[i];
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
            public FloatList toList() {
                return FloatList.of(toArray());
            }
        }

        return of(new Rows(a));
    }

    /**
     * Returns a stream that traverses the supplied iterators in order, one at a time.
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
     * Returns a stream that traverses the supplied streams in order, one at a time.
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
     * List<float[]> arrays = Arrays.asList(
     *     new float[]{1.0f, 2.0f, 3.0f},
     *     new float[]{4.0f, 5.0f},
     *     new float[]{6.0f, 7.0f, 8.0f}
     * );
     * float[] result = FloatStream.concat(arrays)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0]
     *
     * // Useful for building streams from multiple sources
     * double average = FloatStream.concat(arrays).average().orElse(0.0);   // returns 4.5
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

        final List<?> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            final Object row = copies.getFirst();
            if (row == null) {
                return empty();
            }
            if (row instanceof float[] values) {
                if (values.length == 0) {
                    return empty();
                }

                return new IteratorFloatStream(new ArrayFloatStream.ArrayCycleIterator(values, 0, values.length, copies.size()));
            }
        }

        final ArrayChunks<float[]> chunks = new ArrayChunks<>(c, a -> a.length);

        return of(new FloatIteratorEx() {
            @Override
            public boolean hasNext() {
                return chunks.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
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
            public FloatList toList() {
                if (!chunks.hasNext()) {
                    return new FloatList();
                }

                final int size = chunks.stableSize();
                if (size >= 0) {
                    final float[] result = new float[size];
                    int offset = chunks.current.length - chunks.cursor;
                    System.arraycopy(chunks.current, chunks.cursor, result, 0, offset);
                    chunks.discardRow();

                    for (float[] next = chunks.nextRow(); next != null; next = chunks.nextRow()) {
                        if (next.length == 1) {
                            result[offset++] = next[0];
                        } else {
                            System.arraycopy(next, 0, result, offset, next.length);
                            offset += next.length;
                        }
                    }

                    return FloatList.of(result);
                }

                final FloatList values = FloatList.of(Arrays.copyOfRange(chunks.current, chunks.cursor, chunks.current.length));
                chunks.discardRow();

                for (float[] next = chunks.nextRow(); next != null; next = chunks.nextRow()) {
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
     * // Concatenate a set of streams
     * Set<FloatStream> streamSet = Set.of(FloatStream.of(1f), FloatStream.of(2f, 3f));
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

        final ConcatSources<FloatStream> sources = new ConcatSources<>(streams);
        final class ConcatIterator extends FloatIteratorEx implements Concatenated {
            private ConcatCursor<FloatStream, FloatIteratorEx> owner;

            ConcatIterator(final ConcatSources<FloatStream> inputs) {
                owner = new ConcatCursor<>(inputs, FloatStream::iteratorForPipeline);
            }

            @Override
            public ConcatCursor<?, ?> cursor() {
                return owner;
            }

            @Override
            public boolean hasNext() {
                final ConcatCursor<FloatStream, FloatIteratorEx> state = owner;
                return state != null && state.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                final ConcatCursor<FloatStream, FloatIteratorEx> state = owner;
                if (state == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                return state.nextInput().input.nextFloat();
            }

            @Override
            public long count() {
                final ConcatCursor<FloatStream, FloatIteratorEx> state = owner;
                long result = 0;
                while (state != null && state.hasNext()) {
                    final ConcatCursor<FloatStream, FloatIteratorEx> leaf = state.nextInput();
                    // A known size allows bulk counting without omitting any source callbacks.
                    if (leaf.input.remainingForCount() >= 0) {
                        result = Math.addExact(result, leaf.input.count());
                    } else {
                        leaf.input.nextFloat();
                        result = Math.incrementExact(result);
                    }
                }
                return result;
            }

            @Override
            public FloatList toList() {
                final ConcatCursor<FloatStream, FloatIteratorEx> state = owner;
                FloatList result = null;
                while (state != null && state.hasNext()) {
                    final ConcatCursor<FloatStream, FloatIteratorEx> leaf = state.nextInput();

                    if (leaf.source instanceof ArrayFloatStream) {
                        final float[] part = leaf.input.toArray();
                        if (result == null) {
                            result = FloatList.of(part);
                        } else {
                            result.addAll(part);
                        }
                    } else {
                        if (result == null) {
                            result = new FloatList();
                        }
                        result.add(leaf.input.nextFloat());
                    }
                }
                return result == null ? new FloatList() : result;
            }

            @Override
            public void closeResource() {
                // Detach the whole path. A buffered producer may still hold its local cursor.
                final ConcatCursor<FloatStream, FloatIteratorEx> state = owner;
                if (state != null) {
                    state.closed = true;
                    owner = null;
                }
            }
        }

        final ConcatIterator concatIter = new ConcatIterator(sources);
        return new IteratorFloatStream(concatIter).onClose(concatIter::closeResource).onClose(newCloseHandler(sources));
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

        final BorrowedIterators<FloatIterator> inputs = new BorrowedIterators<>(floatIterators);
        return new IteratorFloatStream(new FloatIteratorEx() {
            @Override
            public boolean hasNext() {
                return inputs.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                return inputs.nextInput().nextFloat();
            }
        });
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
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
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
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
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines pairs of {@code float} values in iterator order using {@code zipFunction}.
     * Stops when an input cannot complete the next row. A {@code null} iterator is empty.
     *
     * <p>When the same iterator occurs more than once, its columns draw successive values. A call to
     * {@code hasNext()} may consume an incomplete final group from that iterator. Distinct iterators
     * must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator a = FloatIterator.of(1.0f, 2.0f, 3.0f);
     * FloatIterator b = FloatIterator.of(4.0f, 5.0f, 6.0f);
     * FloatStream.zip(a, b, (x, y) -> x + y)
     *         .toFloatList();   // returns [5.0f, 7.0f, 9.0f]
     * }</pre>
     *
     * <p>When iterating manually, if a later input throws, a retry keeps the values already read for that
     * pair. An exception from the zip function consumes the complete pair.
     * Once any input reports its end, the iterator stops probing all inputs.
     * Recursively probing or reading the result iterator from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first float iterator ({@code null} is treated as empty)
     * @param b the second float iterator ({@code null} is treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, BiFunction)
     */
    public static FloatStream zip(final FloatIterator a, final FloatIterator b, final FloatBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor arguments avoid retaining exhausted inputs in synthetic capture fields.
        class ZipIterator extends FloatIteratorEx {
            private FloatIterator iterA;
            private FloatIterator iterB;
            private byte state;
            private byte filled;
            private float valueA;

            ZipIterator(final FloatIterator iterA, final FloatIterator iterB) {
                final ZipInputs<FloatIterator> shared = ZipInputs.aliases(iterA, iterB, null, false, StreamBase::zipFloatColumn);
                this.iterA = shared == null ? (iterA == null ? FloatIterator.empty() : iterA) : shared.first();
                this.iterB = shared == null ? (iterB == null ? FloatIterator.empty() : iterB) : shared.second();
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
            public float nextFloat() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final float valueB;
                state = SELECTING;
                try {
                    if (filled == 0) {
                        valueA = iterA.nextFloat();
                        filled = 1;
                    }

                    valueB = iterB.nextFloat();
                } finally {
                    state = UNBUFFERED;
                }

                // Only input failures leave the tuple pending. A failing zip function consumes it.
                filled = 0;
                return zipFunction.applyAsFloat(valueA, valueB);
            }
        }

        return new IteratorFloatStream(new ZipIterator(a, b));
    }

    /**
     * Combines triples of {@code float} values in iterator order using {@code zipFunction}.
     * Stops when an input cannot complete the next row. A {@code null} iterator is empty.
     *
     * <p>When the same iterator occurs more than once, its columns draw successive values. A call to
     * {@code hasNext()} may consume an incomplete final group from that iterator. Distinct iterators
     * must advance independently.</p>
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
     * <p>When iterating manually, if a later input throws, a retry keeps the values already read for that
     * triple. An exception from the zip function consumes the complete triple.
     * Once any input reports its end, the iterator stops probing all inputs.
     * Recursively probing or reading the result iterator from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first float iterator ({@code null} is treated as empty)
     * @param b the second float iterator ({@code null} is treated as empty)
     * @param c the third float iterator ({@code null} is treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, Iterator, TriFunction)
     */
    public static FloatStream zip(final FloatIterator a, final FloatIterator b, final FloatIterator c, final FloatTernaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor arguments avoid retaining exhausted inputs in synthetic capture fields.
        class ZipIterator extends FloatIteratorEx {
            private FloatIterator iterA;
            private FloatIterator iterB;
            private FloatIterator iterC;
            private byte state;
            private byte filled;
            private float valueA;
            private float valueB;

            ZipIterator(final FloatIterator iterA, final FloatIterator iterB, final FloatIterator iterC) {
                final ZipInputs<FloatIterator> shared = iterA == null || iterB == null || iterC == null ? null
                        : ZipInputs.aliases(iterA, iterB, iterC, false, StreamBase::zipFloatColumn);
                this.iterA = shared == null ? (iterA == null ? FloatIterator.empty() : iterA) : shared.first();
                this.iterB = shared == null ? (iterB == null ? FloatIterator.empty() : iterB) : shared.second();
                this.iterC = shared == null ? (iterC == null ? FloatIterator.empty() : iterC) : shared.third();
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
            public float nextFloat() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final float valueC;
                state = SELECTING;
                try {
                    if (filled == 0) {
                        valueA = iterA.nextFloat();
                        filled = 1;
                    }

                    if (filled == 1) {
                        valueB = iterB.nextFloat();
                        filled = 2;
                    }

                    valueC = iterC.nextFloat();
                } finally {
                    state = UNBUFFERED;
                }

                // Only input failures leave the tuple pending. A failing zip function consumes it.
                filled = 0;
                return zipFunction.applyAsFloat(valueA, valueB, valueC);
            }
        }

        return new IteratorFloatStream(new ZipIterator(a, b, c));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     * Closing the result closes the input streams.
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
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see Stream#zip(Stream, Stream, BiFunction)
     */
    public static FloatStream zip(final FloatStream a, final FloatStream b, final FloatBinaryOperator zipFunction)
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
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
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
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if there are more than {@code Integer.MAX_VALUE - 8} columns or any stream in {@code streams} is already closed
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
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
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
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
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines pairs of {@code float} values in iterator order using {@code zipFunction}.
     * Uses each column's default for missing values until all inputs end. A {@code null} iterator is empty.
     *
     * <p>Repeated columns draw successive values from the same iterator and share its first end signal.
     * Distinct iterators must advance independently.</p>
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
     * so no element is lost and the later pairs are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining input drains. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first float iterator ({@code null} is treated as empty)
     * @param b the second float iterator ({@code null} is treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, Object, Object, BiFunction)
     */
    public static FloatStream zip(final FloatIterator a, final FloatIterator b, final float valueForNoneA, final float valueForNoneB,
            final FloatBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor parameters avoid hidden captures that would retain each input after its field is cleared.
        class ZipIterator extends FloatIteratorEx {
            private FloatIterator iterA;
            private FloatIterator iterB;
            private boolean reading;

            ZipIterator(final FloatIterator iterA, final FloatIterator iterB) {
                final ZipInputs<FloatIterator> shared = ZipInputs.aliases(iterA, iterB, null, true, StreamBase::zipFloatColumn);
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
            public float nextFloat() throws NoSuchElementException {
                checkSelection(reading);
                final float nextA;
                final float nextB;

                // Only a successfully read input needs to be replayed after a later failure.
                reading = true;
                try {
                    nextA = hasA() ? iterA.nextFloat() : valueForNoneA;

                    try {
                        nextB = hasB() ? iterB.nextFloat() : valueForNoneB;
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

                return zipFunction.applyAsFloat(nextA, nextB);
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
        }

        return new IteratorFloatStream(new ZipIterator(a, b));
    }

    /**
     * Combines triples of {@code float} values in iterator order using {@code zipFunction}.
     * Uses each column's default for missing values until all inputs end. A {@code null} iterator is empty.
     *
     * <p>Repeated columns draw successive values from the same iterator and share its first end signal.
     * Distinct iterators must advance independently.</p>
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
     * on, so no element is lost and the later triples are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining inputs drain. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first float iterator ({@code null} is treated as empty)
     * @param b the second float iterator ({@code null} is treated as empty)
     * @param c the third float iterator ({@code null} is treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, Iterator, Object, Object, Object, TriFunction)
     */
    public static FloatStream zip(final FloatIterator a, final FloatIterator b, final FloatIterator c, final float valueForNoneA, final float valueForNoneB,
            final float valueForNoneC, final FloatTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor parameters avoid hidden captures that would retain each input after its field is cleared.
        class ZipIterator extends FloatIteratorEx {
            private FloatIterator iterA;
            private FloatIterator iterB;
            private FloatIterator iterC;
            private boolean reading;

            ZipIterator(final FloatIterator iterA, final FloatIterator iterB, final FloatIterator iterC) {
                final ZipInputs<FloatIterator> shared = ZipInputs.aliases(iterA, iterB, iterC, true, StreamBase::zipFloatColumn);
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
            public float nextFloat() throws NoSuchElementException {
                checkSelection(reading);
                final float nextA;
                final float nextB;
                final float nextC;

                // Only a successfully read input needs to be replayed after a later failure.
                reading = true;
                try {
                    nextA = hasA() ? iterA.nextFloat() : valueForNoneA;

                    try {
                        nextB = hasB() ? iterB.nextFloat() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        if (iterA != null) {
                            pushBackA(nextA);
                        }
                        throw e;
                    }

                    try {
                        nextC = hasC() ? iterC.nextFloat() : valueForNoneC;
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

                return zipFunction.applyAsFloat(nextA, nextB, nextC);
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
        }

        return new IteratorFloatStream(new ZipIterator(a, b, c));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     * Closing the result closes the input streams.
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
     * so no element is lost and the later pairs are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining input drains. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     * Closing the result closes the input streams.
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
     * on, so no element is lost and the later triples are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining inputs drain. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param c the third float stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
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
     * @throws IllegalStateException if there are more than {@code Integer.MAX_VALUE - 8} columns or any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Collection, float[], FloatNFunction)
     */
    public static FloatStream zip(final Collection<? extends FloatStream> streams, final float[] valuesForNone, final FloatNFunction<Float> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        //noinspection resource
        return Stream.zip(streams, valuesForNone, zipFunction).mapToFloat(UNBOX_ZIP_RESULT);
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a FloatStream containing the merged elements from the two input arrays
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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

            @Override
            public long count() {
                long result = 0;
                while (cursorA < lenA && cursorB < lenB) {
                    nextFloat();
                    result++;
                }

                // No selector runs on the remaining suffix. Use the current cursors after any nested reads.
                result += lenA - cursorA;
                result += lenB - cursorB;
                cursorA = lenA;
                cursorB = lenB;
                return result;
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
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a FloatStream containing the merged elements from the three input arrays
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a FloatStream containing the merged elements from the two input iterators
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, BiFunction)
     */
    public static FloatStream merge(final FloatIterator a, final FloatIterator b, final FloatBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return new IteratorFloatStream(new MergeIterator(a, b, nextSelector));
    }

    private static final class MergeIterator extends FloatIteratorEx {
        private FloatIterator iterA;
        private FloatIterator iterB;
        private FloatBiFunction<MergeResult> selector;
        private float nextA;
        private float nextB;
        private boolean hasNextA;
        private boolean hasNextB;
        private boolean reading;

        MergeIterator(final FloatIterator iterA, final FloatIterator iterB, final FloatBiFunction<MergeResult> selector) {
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
        public float nextFloat() throws NoSuchElementException {
            // Mark each head pending before probing the other input. A failed comparison
            // retries both heads, and a recursive read cannot take the selected one twice.
            checkSelection(reading);
            reading = true;
            try {
                if (!hasNextA && availableA()) {
                    nextA = iterA.nextFloat();
                    hasNextA = true;
                }
                if (!hasNextB && availableB()) {
                    nextB = iterB.nextFloat();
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a FloatStream containing the merged elements from the three input iterators
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a FloatStream containing the merged elements from the two input streams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a FloatStream containing the merged elements from the three input streams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p>The streams are merged lazily as a balanced tree of pairwise merges of <i>adjacent</i> streams, so each
     * element passes through about {@code log2(k)} selector calls for {@code k} streams (for two or more streams, the tree
     * is built and every stream is opened when this method is called; a single non-null stream is returned directly).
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
     * // Merge multiple sorted streams in ascending order
     * List<FloatStream> streams = Arrays.asList(
     *     FloatStream.of(1.0f, 4.0f, 7.0f),
     *     FloatStream.of(2.0f, 5.0f, 8.0f),
     *     FloatStream.of(3.0f, 6.0f, 9.0f)
     * );
     * float[] merged = FloatStream.merge(streams, (x, y) -> Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0]
     *
     * // Merge a set of sorted streams
     * Set<FloatStream> streamSet = Set.of(FloatStream.of(1f, 3f), FloatStream.of(2f, 4f));
     * FloatStream combined = FloatStream.merge(streamSet, (a, b) -> Float.compare(a, b) < 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
     * }</pre>
     *
     * @param streams the collection of FloatStream instances to merge; a {@code null} collection and {@code null} elements are treated as empty
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a FloatStream containing the merged elements from the input FloatStreams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code streams} contains more than one stream and any of them is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Collection, BiFunction)
     */
    public static FloatStream merge(final Collection<? extends FloatStream> streams, final FloatBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        final FloatStream result = StreamBase.<FloatStream> mergeBalanced(streams, (left, right) -> merge(left, right, nextSelector));
        return result == null ? empty() : result;
    }

    /**
     * Provides access to the static factories of {@link FloatStream} through the name
     * {@code FloatStreamEx}, for example {@code FloatStreamEx.empty()}. This class declares
     * no additional operations. Its private constructor prevents external subclassing.
     */
    public abstract static class FloatStreamEx extends FloatStream {
        private FloatStreamEx(final boolean sorted, final Collection<LocalRunnable> closeHandlers) { //NOSONAR
            super(sorted, closeHandlers);
            // Factory class.
        }
    }
}
