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
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.DoubleSummaryStatistics;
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
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.Fn.FD;
import com.landawn.abacus.util.IndexedDouble;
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
 * A stream of primitive {@code double} values.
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
 * <h2>Working with {@code double} values</h2>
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
 * <h2>Usage examples</h2>
 * <pre>{@code
 * // Basic double stream operations
 * DoubleStream.of(1.5, 2.7, 3.1, 4.9, 5.2)
 *     .filter(d -> d > 3.0)  // keeps values > 3.0
 *     .map(d -> d * 2)       // doubles each value
 *     .sum();                // returns 26.400000000000002 (binary floating-point, not exactly 26.4)
 *
 * // Statistical operations
 * DoubleSummaryStatistics stats = DoubleStream.of(-3.0, 18.5, 21.0)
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
 * IntStream counts = DoubleStream.of(2.5, 2.7, 4.0)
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
 * @see BaseStream
 * @see Stream
 * @see EntryStream
 * @see ByteStream
 * @see CharStream
 * @see ShortStream
 * @see IntStream
 * @see LongStream
 * @see FloatStream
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
     * Returns a stream of the elements that match {@code predicate}.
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
    public abstract DoubleStream filter(final DoublePredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the longest matching prefix of a sequential stream.
     * The first element for which {@code predicate} returns {@code false} is excluded.
     *
     * <p>In parallel, workers can test and emit matching elements beyond the first
     * nonmatching element. Use a sequential pipeline when the exact prefix matters.</p>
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
    public abstract DoubleStream takeWhile(final DoublePredicate predicate) throws IllegalStateException, IllegalArgumentException;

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
    public abstract DoubleStream dropWhile(final DoublePredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code double} values produced by applying {@code mapper} to each element.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code double} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#map(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream map(DoubleUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code int} values produced by applying {@code mapper} to each element.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code int} values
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
     * Returns a stream of the {@code long} values produced by applying {@code mapper} to each element.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code long} values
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
     * Returns a stream of the {@code float} values produced by applying {@code mapper} to each element.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code float} values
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
     * Returns a stream of the elements produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.5, 2.7, 3.2)
     *       .mapToObj(String::valueOf)
     *       .collect(Collectors.toList());   // returns ["1.5", "2.7", "3.2"]
     *
     * record Product(String name, double price) {}
     * DoubleStream.of(10.99, 20.49, 15.00)
     *       .mapToObj(price -> new Product("Item", price))
     *       .forEach(System.out::println);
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
     * @see #mapToInt(DoubleToIntFunction)
     * @see #mapToLong(DoubleToLongFunction)
     * @see #mapToFloat(DoubleToFloatFunction)
     * @see #boxed()
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> mapToObj(DoubleFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code double} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code double} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns this stream, the result itself, or a view sharing either iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapArray(DoubleFunction)
     * @see #flatMapToInt(DoubleFunction)
     * @see #flatMapToLong(DoubleFunction)
     * @see #flatMapToObj(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream flatMap(DoubleFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting collections
     * into a single stream of {@code double} values. A {@code null} result contributes no elements.
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for different {@code flatMap} variants:</p>
     * <ul>
     *   <li>{@link #flatMap(DoubleFunction) flatMap} (uppercase 'M') - transforms each element into a {@link DoubleStream}.</li>
     *   <li>{@link #flatmap(DoubleFunction) flatmap} (this method, lowercase 'm') - transforms each element into a {@link java.util.Collection Collection} of {@link Double}.</li>
     *   <li>{@link #flatMapArray(DoubleFunction) flatMapArray} - transforms each element into a {@code double[]}.</li>
     * </ul>
     *
     * <p><b>Null elements within a collection</b> returned by the mapper are <em>not</em> propagated as
     * exceptions. Each {@code null} {@link Double} entry is replaced with the primitive default value
     * {@code 0d} so that this operation never throws {@link NullPointerException} when unboxing.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a collection
     * @return a stream of the {@code double} values from the mapped collections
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
     * Applies {@code mapper} to each element and flattens the resulting arrays
     * into a single stream of {@code double} values. A {@code null} result contributes no elements.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to an array
     * @return a stream of the {@code double} values from the mapped arrays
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
     * Applies {@code mapper} to each element and flattens the resulting JDK streams
     * into a single stream of {@code double} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a JDK stream
     * @return a stream of the {@code double} values from the mapped JDK streams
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@link DoubleStream} consisting of the flattened contents of the mapped JDK streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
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
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code int} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code int} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapToLong(DoubleFunction)
     * @see #flatMapToFloat(DoubleFunction)
     * @see #flatMapToObj(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream flatMapToInt(DoubleFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code long} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code long} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapToInt(DoubleFunction)
     * @see #flatMapToFloat(DoubleFunction)
     * @see #flatMapToObj(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract LongStream flatMapToLong(DoubleFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code float} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code float} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapToInt(DoubleFunction)
     * @see #flatMapToLong(DoubleFunction)
     * @see #flatMapToObj(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract FloatStream flatMapToFloat(DoubleFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of elements. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.5, 2.7)
     *       .flatMapToObj(d -> Stream.of(String.valueOf(d), String.valueOf(d * 2)))
     *       .collect(Collectors.toList());   // returns ["1.5", "3.0", "2.7", "5.4"]
     *
     * record Product(String name, double price) {}
     * DoubleStream.of(10.0, 20.0)
     *       .flatMapToObj(price -> Stream.of(
     *           new Product("Item", price),
     *           new Product("Item with tax", price * 1.1)))
     *       .forEach(System.out::println);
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
     * @see #flatMapToInt(DoubleFunction)
     * @see #flatMapToLong(DoubleFunction)
     * @see #flatmapToObj(DoubleFunction)
     * @see #mapToObj(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapToObj(DoubleFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting collections
     * into a single stream of elements. A {@code null} result contributes no elements.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param <T> the element type of the new stream
     * @param mapper a stateless, non-interfering function that maps each element to a collection
     * @return a stream of the elements from the mapped collections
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
     * Applies {@code mapper} to each element and flattens the resulting arrays
     * into a single stream of elements. A {@code null} result contributes no elements.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param <T> the element type of the new stream
     * @param mapper a stateless, non-interfering function that maps each element to an array
     * @return a stream of the elements from the mapped arrays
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
     * Returns a stream of the elements emitted by {@code mapper}.
     * For each input element, the mapper can pass zero or more output elements
     * to the supplied consumer.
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
     * <p>During sequential traversal, a source callback or mapper that recursively probes or reads
     * the same open result iterator receives an {@link IllegalStateException}. The callback can
     * still close the result.</p>
     *
     * <p>The consumer handed to {@code mapper} is valid only during that call; keeping it and calling it later is not
     * supported. If {@code mapper} throws, none of the values it emitted during that call reach the result.</p>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; buffers the values emitted for one input element before exposing them downstream.
     *
     * @param mapper a stateless, non-interfering function that emits zero or more elements per input
     * @return a stream of the emitted elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(DoubleFunction)
     * @see #flatMapArray(DoubleFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream mapMulti(DoubleMapMultiConsumer mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and returns a stream of the
     * values present in the resulting optionals. Empty optionals contribute no elements.
     *
     * <p>Note: copied from StreamEx: <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License 2.0 and may be modified.</p>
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
    public abstract DoubleStream mapPartial(DoubleFunction<OptionalDouble> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and returns a stream of the
     * values present in the resulting JDK optionals. Empty optionals contribute no elements.
     *
     * <p>Note: copied from StreamEx: <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License 2.0 and may be modified.</p>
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
    public abstract DoubleStream mapPartialJdk(DoubleFunction<java.util.OptionalDouble> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Maps each consecutive range to one result using its first and last elements.
     * The first element starts a range. For each candidate, {@code sameRange} compares
     * the first element of the current range with the candidate. A failed test starts
     * a new range at that candidate. For a one-element range, {@code mapper} receives
     * the same element twice.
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
    public abstract DoubleStream rangeMap(final DoubleBiPredicate sameRange, final DoubleBinaryOperator mapper)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Maps each consecutive range to one result using its first and last elements.
     * The first element starts a range. For each candidate, {@code sameRange} compares
     * the first element of the current range with the candidate. A failed test starts
     * a new range at that candidate. For a one-element range, {@code mapper} receives
     * the same element twice.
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
    public abstract <T> Stream<T> rangeMapToObj(final DoubleBiPredicate sameRange, final DoubleBiFunction<? extends T> mapper)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements into lists.
     * The predicate {@code collapsible} tests each pair of adjacent input elements.
     * A failed test starts a new group at the second element of the pair.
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
    public abstract Stream<DoubleList> collapse(final DoubleBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements and reduces each group to a single value.
     * The predicate {@code collapsible} tests each pair of adjacent input elements.
     * A failed test starts a new group at the second element of the pair.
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
    public abstract DoubleStream collapse(final DoubleBiPredicate collapsible, final DoubleBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements and reduces each group to a single value.
     * For each candidate, {@code collapsible} tests the first and last elements of the
     * current group together with the candidate.
     * A failed test starts a new group at the candidate.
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
    public abstract DoubleStream collapse(final DoubleTriPredicate collapsible, final DoubleBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the running results of combining the elements in encounter order.
     * The first element becomes the first result without invoking {@code accumulator}.
     * An empty stream produces no results.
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
    public abstract DoubleStream scan(final DoubleBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the running results of combining each element with the preceding result,
     * starting with {@code init}. The initial value is not emitted. An empty stream produces
     * no results.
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
    public abstract DoubleStream scan(final double init, final DoubleBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the running results of combining each element with the preceding result,
     * starting with {@code init}. If {@code initIncluded} is {@code true}, the stream emits
     * {@code init} before reading any elements, even if the input is empty.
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
    public abstract DoubleStream scan(final double init, final boolean initIncluded, final DoubleBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream with the values in {@code a} before the elements of this stream.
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
     * @param a the values to prepend, or {@code null} for no values
     * @return a stream with the specified elements prepended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream prepend(final double... a) throws IllegalStateException;

    /**
     * Returns a stream with the values in {@code a} after the elements of this stream.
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
     * @param a the values to append, or {@code null} for no values
     * @return a stream with the specified elements appended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract DoubleStream append(final double... a) throws IllegalStateException;

    /**
     * Returns a stream of the elements of this stream, or the values in {@code a} if this stream is empty.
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
     * DoubleStream.of(-2.5, 0.0)
     *       .filter(d -> d > 0)
     *       .appendIfEmpty(-1.0) // -1.0 if no positive values
     *       .forEach(System.out::println);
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
    public abstract DoubleStream appendIfEmpty(final double... a) throws IllegalStateException;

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
     * // Get top 3 largest values
     * DoubleStream.of(5.0, 2.0, 8.0, 1.0, 9.0, 3.0)
     *       .top(3)
     *       .toArray();   // returns [9.0, 8.0, 5.0] (order not guaranteed)
     *
     * // Get top values from measurements
     * DoubleStream.of(12.1, 25.0, 23.3, 22.0, 19.2, 24.0)
     *       .top(5)
     *       .average();   // returns average of top 5 temperatures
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
    public abstract DoubleStream top(int n) throws IllegalStateException, IllegalArgumentException;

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
    public abstract DoubleStream top(final int n, Comparator<? super Double> comparator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collects the elements of this stream into a {@link DoubleList} without boxing.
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
     * @return a list containing the elements of this stream
     * @throws IllegalStateException if the stream is already closed or the result is known to contain more than
     *         {@code Integer.MAX_VALUE - 8} elements
     */
    @SequentialOnly
    @TerminalOp
    public abstract DoubleList toDoubleList() throws IllegalStateException;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value.
     * Duplicate keys cause an {@link IllegalStateException}.
     *
     * <p>If the mapped keys contain duplicates (according to {@link Object#equals(Object)}),
     * an {@code IllegalStateException} is thrown when the collection operation is performed.
     * If the mapped keys may have duplicates, use {@link #toMap(Throwables.DoubleFunction, Throwables.DoubleFunction, BinaryOperator)} instead.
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
     * @return a map of the resulting keys and values
     * @throws IllegalStateException if the stream is already closed or duplicate keys are encountered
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
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value. The {@code mapFactory} creates the result map.
     * Duplicate keys cause an {@link IllegalStateException}.
     *
     * <p>If the mapped keys contain duplicates (according to the result map's key-equivalence rules),
     * an {@code IllegalStateException} is thrown when the collection operation is performed.
     * If the mapped keys may have duplicates, use {@link #toMap(Throwables.DoubleFunction, Throwables.DoubleFunction, BinaryOperator, Supplier)} instead.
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
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.DoubleFunction<? extends K, E> keyMapper,
            Throwables.DoubleFunction<? extends V, E2> valueMapper, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value.
     * For duplicate keys, {@code mergeFunction} combines the values.
     *
     * <p>If the mapped keys contain duplicates (according to {@link Object#equals(Object)}),
     * the values are merged using the provided merging function.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group by integer part and sum duplicates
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
     * @return a map of the resulting keys and values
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
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value. The {@code mapFactory} creates the result map.
     * For duplicate keys, {@code mergeFunction} combines the values.
     *
     * <p>If the mapped keys contain duplicates (according to the result map's key-equivalence rules),
     * the values are merged using the provided merging function.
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
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.DoubleFunction<? extends K, E> keyMapper,
            Throwables.DoubleFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Groups the elements by the keys returned by {@code keyMapper}.
     * The {@code downstream} collector reduces each group to a single result.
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
     * @return a map from each key to the result of the downstream reduction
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
     * Groups the elements by the keys returned by {@code keyMapper}.
     * The {@code downstream} collector reduces each group to a single result. The {@code mapFactory} creates the result map.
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
     * <p>During reduction, the supplied map can temporarily hold intermediate values whose type differs
     * from the final result type. If the downstream collector changes the type, use a map that permits
     * those values. A runtime type check on values can otherwise cause a {@link ClassCastException}.</p>
     *
     * @param <K> the type of keys
     * @param <D> the result type of the downstream reduction
     * @param <M> the type of the resulting {@code Map}
     * @param <E> the type of exception thrown by the classification function
     * @param keyMapper a non-interfering, stateless function to be used for classifying elements; a {@code null} key is allowed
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
    public abstract <K, D, M extends Map<K, D>, E extends Exception> M groupTo(Throwables.DoubleFunction<? extends K, E> keyMapper,
            final Collector<? super Double, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E;

    /**
     * Combines the elements of this stream using {@code accumulator}.
     * The reduction starts with {@code identity}, which is also the result for an empty stream.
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
     * @return the reduced value, or {@code identity} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(Object, BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract double reduce(double identity, DoubleBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines the elements of this stream using {@code accumulator}.
     * The first element supplies the initial value. An empty stream produces an empty optional.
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
     * @return the reduced value, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract OptionalDouble reduce(DoubleBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collects the elements into a mutable result container.
     * The {@code supplier} creates a fresh container and {@code accumulator} adds each element.
     * In parallel, workers can create separate containers. The {@code combiner} merges the
     * second container into the first. It must be associative and compatible with the accumulator.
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
    public abstract <R> R collect(Supplier<R> supplier, ObjDoubleConsumer<? super R> accumulator, BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Collects the elements into a mutable result container.
     * The {@code supplier} creates a fresh container and {@code accumulator} adds each element.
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
     * Applies {@code action} to each element. This is a convenience method for
     * {@link #forEach(Throwables.DoubleConsumer)}.
     *
     * <p>Parallel workers can invoke the action concurrently and in any order.
     * The action must coordinate access to any shared mutable state.</p>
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
     * @param action the action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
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
     * Applies {@code action} to each element.
     *
     * <p>Parallel workers can invoke the action concurrently and in any order.
     * The action must coordinate access to any shared mutable state.</p>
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
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws E if the action throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> void forEach(final Throwables.DoubleConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E;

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
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on the index and value of each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws ArithmeticException if the index exceeds {@code Integer.MAX_VALUE}
     * @throws E if the action throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> void forEachIndexed(Throwables.IntDoubleConsumer<E> action)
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
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return {@code true} if at least one element matches, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean anyMatch(final Throwables.DoublePredicate<E> predicate)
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
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return {@code true} if every element matches, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean allMatch(final Throwables.DoublePredicate<E> predicate)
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
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return {@code true} if no element matches, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean noneMatch(final Throwables.DoublePredicate<E> predicate)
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
     * OptionalDouble first = DoubleStream.of(1.1, 2.2, 3.3).findFirst();  // returns OptionalDouble.of(1.1)
     * OptionalDouble none = DoubleStream.empty().findFirst();             // returns OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return the first element, or an empty optional if the stream is empty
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
     * Returns the first element, or an empty optional if the stream is empty.
     *
     * <p>This is an alias for {@link #first()}, even on a parallel stream. It reads the first
     * element of the current pipeline. For a parallel search that can return any match,
     * use {@code findAny(predicate)}.
     * Parallel stages upstream may already have reordered the elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalDouble any = DoubleStream.of(1.1, 2.2, 3.3).findAny();  // returns OptionalDouble.of(1.1)
     * OptionalDouble none = DoubleStream.empty().findAny();           // returns OptionalDouble.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return the first element, or an empty optional if the stream is empty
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
     * Returns the first matching element, or an empty optional if no element matches.
     *
     * <p>The first match is the one with the lowest index in the current pipeline.
     * Parallel workers may test later elements before the result is known. Use
     * {@code findAny(predicate)} when any match will do.
     * Parallel stages upstream may already have reordered the elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalDouble firstLarge = DoubleStream.of(1.5, 3.0, 4.5, 6.0).findFirst(x -> x > 4);  // returns OptionalDouble.of(4.5)
     * OptionalDouble none = DoubleStream.of(1.0, 2.0, 3.0).findFirst(x -> x > 4);             // returns OptionalDouble.empty()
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
     * @see #findAny(Throwables.DoublePredicate)
     * @see #findLast(Throwables.DoublePredicate)
     * @see #findFirst()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalDouble findFirst(final Throwables.DoublePredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns a matching element, or an empty optional if no element matches.
     *
     * <p>A sequential search returns the first match. A parallel search can return any
     * match, so repeated searches over the same source may give different results.</p>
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
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return a matching element, or an empty optional if no element matches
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
     * Returns the last matching element, or an empty optional if no element matches.
     *
     * <p>The last match is the one with the highest index in the current pipeline.
     * Iterator-backed streams generally traverse the remaining elements. An array-backed
     * stream can search backwards and stop at the first match it encounters.
     * Parallel stages upstream may already have reordered the elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalDouble lastLarge = DoubleStream.of(1.5, 3.0, 4.5, 6.0).findLast(x -> x > 4);  // returns OptionalDouble.of(6.0)
     * OptionalDouble none = DoubleStream.of(1.0, 2.0, 3.0).findLast(x -> x > 4);            // returns OptionalDouble.empty()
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
     * Returns the minimum element, or an empty optional if the stream is empty.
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
     * @return the minimum element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalDouble min() throws IllegalStateException;

    /**
     * Returns the maximum element, or an empty optional if the stream is empty.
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
     * @return the maximum element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalDouble max() throws IllegalStateException;

    /**
     * Returns the {@code k}th largest element, or an empty optional if the stream contains
     * fewer than {@code k} elements. The largest element has rank one.
     * Ordering follows {@link Double#compare(double, double)}. In particular, {@code NaN} ranks above positive infinity.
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
     * @param k the one-based rank in descending order
     * @return the {@code k}th largest element, or an empty optional if there are fewer than {@code k} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is not positive.
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalDouble kthLargest(int k) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the sum of the elements as a {@code double}, or {@code 0} if the stream is empty.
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
     * @return the sum of the elements, or zero if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract double sum() throws IllegalStateException;

    /**
     * Returns the arithmetic mean of the elements, or an empty optional if the stream is empty.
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
     * @return the arithmetic mean of the elements, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalDouble average() throws IllegalStateException;

    /**
     * Returns the count, sum, minimum, maximum, and average of the elements in this stream.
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
     * @return the summary statistics for the elements
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract DoubleSummaryStatistics summaryStatistics() throws IllegalStateException;

    /**
     * Returns the summary statistics and an optional map of percentiles for this stream.
     * For an empty stream, the statistics have a count of zero and the optional is empty.
     *
     * <p>To calculate the percentiles of the elements in the stream, all elements will be loaded into memory and sorted (using parallel sort when this stream is parallel) if not already sorted.</p>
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
     * @return a pair of summary statistics and an optional map from each {@link Percentage} to its value
     * @throws IllegalStateException if the stream is already closed
     */
    @ParallelSupported
    @TerminalOp
    public abstract Pair<DoubleSummaryStatistics, Optional<Map<Percentage, Double>>> summaryStatisticsAndPercentiles() throws IllegalStateException;

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.0, 2.0, 3.0)
     *             .zipWith(DoubleStream.of(10.0, 20.0, 30.0, 40.0),
     *                      (a, b) -> a + b)
     *             .toArray();   // returns [11.0, 22.0, 33.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the DoubleStream to be combined with the current DoubleStream. Must be {@code non-null}. Will be closed along with this stream.
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     * @see #zipWith(DoubleStream, double, double, DoubleBinaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream zipWith(DoubleStream b, DoubleBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the second DoubleStream to be combined with the current DoubleStream. Will be closed along with this DoubleStream.
     * @param c the third DoubleStream to be combined with the current DoubleStream. Will be closed along with this DoubleStream.
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream.of(1.0, 2.0, 3.0)
     *             .zipWith(DoubleStream.of(10.0), 0.0, 0.0, (a, b) -> a + b)
     *             .toArray();   // returns [11.0, 2.0, 3.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the DoubleStream to be combined with the current DoubleStream. Will be closed along with this DoubleStream.
     * @param valueForNoneA the default value after this stream is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract DoubleStream zipWith(DoubleStream b, double valueForNoneA, double valueForNoneB, DoubleBinaryOperator zipFunction)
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
     * DoubleStream.of(1.0, 2.0, 3.0)
     *             .zipWith(DoubleStream.of(10.0), DoubleStream.of(100.0),
     *                      0.0, 0.0, 0.0,
     *                      (a, b, c) -> a + b + c)
     *             .toArray();   // returns [111.0, 2.0, 3.0]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the second DoubleStream to be combined with the current DoubleStream. Will be closed along with this DoubleStream.
     * @param c the third DoubleStream to be combined with the current DoubleStream. Will be closed along with this DoubleStream.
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
    public abstract DoubleStream zipWith(DoubleStream b, DoubleStream c, double valueForNoneA, double valueForNoneB, double valueForNoneC,
            DoubleTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream in which each {@code double} value is boxed as a {@link Double}.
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
     * @return a stream of the boxed values
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<Double> boxed() throws IllegalStateException;

    /**
     * Returns a {@link java.util.stream.DoubleStream} over the elements of this stream.
     * The JDK stream has the same execution mode and uses the current pipeline order,
     * which upstream parallel stages may already have changed.
     *
     * <p>JDK terminal operations leave the stream open. Use try-with-resources to
     * close the returned JDK stream. Closing it also closes this stream and runs
     * its close handlers exactly once.</p>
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * The conversion preserves the execution mode and does not materialize the input.
     *
     * @return a JDK stream over the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @ParallelSupported
    @IntermediateOp
    public abstract java.util.stream.DoubleStream toJdkStream() throws IllegalStateException;

    /**
     * Applies {@code transfer} to a JDK stream view of this stream and wraps the resulting
     * JDK stream as a {@link DoubleStream}. The transformation runs immediately.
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
     * <p>The JDK input view is closed with the result or on failure to construct it. This runs
     * handlers registered on that view even if the function returns an unrelated pipeline.</p>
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
    public DoubleStream transformViaJdkStream(final Function<? super java.util.stream.DoubleStream, ? extends java.util.stream.DoubleStream> transfer)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        return transformViaJdkStream(transfer, false);
    }

    /**
     * Applies {@code transfer} to a JDK stream view of this stream and wraps the resulting
     * JDK stream as a {@link DoubleStream}. If {@code deferred} is {@code true}, the transformation runs
     * when traversal needs the input. Closing the result before then closes this stream
     * without calling {@code transfer}. Otherwise the transformation runs immediately.
     *
     * <p>This is useful when you need to leverage specific JDK DoubleStream operations that are not
     * directly available in this stream implementation.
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
     * <p>The JDK input view is closed with the result or on failure to construct it. This runs
     * handlers registered on that view even if the function returns an unrelated pipeline.</p>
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
     * @param transfer a function that transforms the JDK stream view and returns a non-null JDK stream
     * @param deferred whether to defer the transformation until traversal needs the input
     * @return a stream over the transformed elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code transfer} is {@code null}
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
            final DeferredTransfer<DoubleStream, DoubleIteratorEx> deferredTransfer = new DeferredTransfer<>(this,
                    () -> transferJdkInput(toJdkStream(), transfer, DoubleStream::from, "transfer returned null"), DoubleStream::iteratorEx,
                    DoubleIteratorEx.empty());
            final DoubleIteratorEx iter = DoubleIteratorEx.deferEx(deferredTransfer);

            return new IteratorDoubleStream(iter, false, mergeCloseHandlers(deferredTransfer, closeHandlersForNewStream(), true));
        } else {
            // The transfer runs eagerly here, so a failure must close this stream (and its source) before propagating,
            // like transform/sps/psp; linkCloseToThisAfter does that and then links close on success.
            return linkCloseToThisAfter(() -> {
                final DoubleStream result = transferJdkInput(toJdkStream(), transfer, DoubleStream::from, "transfer returned null");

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
    public DoubleIterator iterator() throws IllegalStateException {
        assertNotClosed();

        warnIfCloseHandlers();

        return iteratorEx();
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    abstract DoubleIteratorEx iteratorEx() throws IllegalStateException;

    // Internal traversal must not mark a private cycle as retained. Preserve acquisition
    // hooks on custom streams and leave any previously exposed cursor marked.
    final DoubleIteratorEx iteratorForPipeline() {
        if (getClass() == IteratorDoubleStream.class || this instanceof ParallelIteratorDoubleStream) {
            assertNotClosed();
            return ((IteratorDoubleStream) this).elements;
        }
        return iteratorEx();
    }

    /**
     * Returns an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleStream empty = DoubleStream.empty();
     * empty.count();   // returns 0
     *
     * // Use as default when no data available
     * double[] data = {};
     * DoubleStream stream = data.length > 0 ? DoubleStream.of(data) : DoubleStream.empty();
     * }</pre>
     *
     * @return an empty stream
     */
    public static DoubleStream empty() {
        return new ArrayDoubleStream(N.EMPTY_DOUBLE_ARRAY, true, null);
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
     * AtomicInteger loads = new AtomicInteger();
     * DoubleStream deferred = DoubleStream.defer(() -> {
     *     loads.incrementAndGet();
     *     return DoubleStream.of(1.5, 2.5);
     * });
     * loads.get();        // returns 0
     * deferred.sum();     // returns 4.0
     * loads.get();        // returns 1
     *
     * boolean useCachedData = true;
     * DoubleStream conditionalStream = DoubleStream.defer(() ->
     *     useCachedData ? DoubleStream.of(1.5) : DoubleStream.empty()
     * );
     * }</pre>
     *
     * @param supplier the supplier of the input stream
     * @return a sequential stream that obtains its input on demand
     * @throws IllegalArgumentException if {@code supplier} is {@code null}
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
        final DoubleStream result = DoubleStream.of(iter).onClose(deferred.closeHandler(iter));

        deferred.setDeferredStream(result);

        return result;
    }

    /**
     * Wraps a {@link java.util.stream.DoubleStream} in a stream with the same execution mode.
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
     * @param stream the JDK stream to wrap, which may be {@code null}
     * @return a stream over the elements of the JDK stream
     */
    public static DoubleStream from(final java.util.stream.DoubleStream stream) {
        if (stream == null) {
            return empty();
        }

        try {
            // Pull the JDK pipeline sequentially. Only stages added to the adapter use our parallel settings.
            final boolean isParallel = stream.isParallel();
            final JdkInput<java.util.stream.DoubleStream, PrimitiveIterator.OfDouble> input = new JdkInput<>(isParallel ? stream.sequential() : stream,
                    java.util.stream.DoubleStream::skip, java.util.stream.DoubleStream::iterator);
            final DoubleIteratorEx iterEx = new DoubleIteratorEx() {
                @Override
                public boolean hasNext() {
                    return input.hasNext();
                }

                @Override
                public double nextDouble() throws NoSuchElementException {
                    return input.requireIterator().nextDouble();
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
                public double[] toArray() {
                    final var source = input.direct();
                    if (source == null) {
                        return input.hasIterator() ? super.toArray() : N.EMPTY_DOUBLE_ARRAY;
                    }

                    final double[] result = source.toArray();
                    input.finish();
                    return result;
                }

                @Override
                public DoubleList toList() {
                    final var source = input.direct();
                    if (source == null) {
                        return input.hasIterator() ? super.toList() : new DoubleList();
                    }

                    final DoubleList result = DoubleList.of(source.toArray());
                    input.finish();
                    return result;
                }
            };

            final Collection<LocalRunnable> closeHandlers = mergeCloseHandlers(input, null);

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
     * Returns a stream containing the unboxed value of {@code e}, or an empty stream if {@code e} is {@code null}.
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
     * Double value = Map.of("a", 1.0).get("b");
     * DoubleStream.ofNullable(value)
     *       .forEach(System.out::println);   // prints only if value is non-null
     * }</pre>
     *
     * @param e the element to include, or {@code null} for an empty stream
     * @return a stream containing zero or one element
     */
    public static DoubleStream ofNullable(final Double e) {
        return e == null ? empty() : of(e);
    }

    /**
     * Returns a stream over the array in index order.
     * A {@code null} or empty array produces an empty stream.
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
     * @param a the source array, which may be {@code null}
     * @return a stream of the values in the array
     */
    public static DoubleStream of(final double... a) {
        return N.isEmpty(a) ? empty() : new ArrayDoubleStream(a);
    }

    /**
     * Returns a stream over the specified array range, from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). A {@code null} array has length zero.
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
     * @param a the source array, which may be {@code null}
     * @param fromIndex the inclusive start index
     * @param toIndex the exclusive end index
     * @return a stream of the values in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex} exceeds the array length, or {@code fromIndex > toIndex}
     */
    public static DoubleStream of(final double[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : new ArrayDoubleStream(a, fromIndex, toIndex);
    }

    /**
     * Returns a stream over the array in index order.
     * A {@code null} or empty array produces an empty stream.
     * Each {@code null} element contributes {@code 0}.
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
     * @param a the source array, which may be {@code null}
     * @return a stream of the unboxed values in the array
     */
    public static DoubleStream of(final Double[] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).mapToDouble(FD.unbox());
    }

    /**
     * Returns a stream over the specified array range, from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). A {@code null} array has length zero.
     * Each {@code null} element contributes {@code 0}.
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
     * @param a the source array, which may be {@code null}
     * @param fromIndex the inclusive start index
     * @param toIndex the exclusive end index
     * @return a stream of the unboxed values in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex} exceeds the array length, or {@code fromIndex > toIndex}
     */
    public static DoubleStream of(final Double[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : Stream.of(a, fromIndex, toIndex).mapToDouble(FD.unbox());
    }

    /**
     * Returns a stream over the collection in iteration order.
     * A {@code null} or empty collection produces an empty stream.
     * Each {@code null} element contributes {@code 0}.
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
     * @param c the source collection, which may be {@code null}
     * @return a stream of the unboxed values in the collection
     */
    public static DoubleStream of(final Collection<? extends Double> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        final List<?> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            final Object value = copies.getFirst();
            if (value == null || value instanceof Double) {
                return repeat(value == null ? 0 : (Double) value, copies.size());
            }
        }

        return Stream.of(ObjIteratorEx.ofCollectionIterator(c)).mapToDouble(FD.unbox());
    }

    /**
     * Returns a stream over the remaining elements of {@code iterator}.
     * A {@code null} iterator produces an empty stream. Traversal advances the supplied
     * iterator, so do not use it independently while the stream is open. A short-circuiting
     * operation may leave elements unread. Closing the stream does not drain the iterator.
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
     *     public double nextDouble() {
     *         if (!hasNext()) {
     *             throw new NoSuchElementException();
     *         }
     *         count++;
     *         value *= 2;
     *         return value;
     *     }
     * };
     * DoubleStream.of(customIterator)
     *     .toArray();   // returns [2.0, 4.0, 8.0, 16.0, 32.0]
     * }</pre>
     *
     * @param iterator the source iterator, which may be {@code null}
     * @return a stream over the remaining elements
     */
    public static DoubleStream of(final DoubleIterator iterator) {
        return iterator == null ? empty() : new IteratorDoubleStream(iterator);
    }

    /**
     * Returns a stream over the remaining values of {@code buf}, from its current
     * position (inclusive) to its limit (exclusive). A {@code null} buffer produces an empty stream.
     *
     * <p>The window {@code [position, limit)} is fixed when this method is called. The elements are read from the
     * buffer when the stream is traversed (directly from its backing array when {@link DoubleBuffer#hasArray()} is
     * {@code true}, otherwise by absolute {@code get(int)} on a {@link DoubleBuffer#duplicate() duplicate} taken when this
     * method is called), so the stream is a live view of that window: a write to the buffer is seen by elements not
     * yet read. This method never changes the buffer's position or limit, and changing them afterwards (for example
     * with {@code limit(n)}, {@code flip()} or {@code clear()}) does not affect the stream, so the buffer remains
     * usable right away. For a buffer without an accessible backing array, exhaustion or stream closure
     * releases the stream's reference to the duplicate.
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
     * @param buf the source buffer, which may be {@code null}
     * @return a stream over the remaining values in the buffer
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
        final BufferWindow<DoubleBuffer> window = new BufferWindow<>(buf.duplicate());

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            @Override
            public boolean hasNext() {
                return window.view() != null;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                final double result = window.current().get(window.position());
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
            public double[] toArray() {
                final DoubleBuffer current = window.view();
                if (current == null) {
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                final double[] result = new double[current.limit() - window.position()];
                current.get(window.position(), result);
                window.run();
                return result;
            }

            @Override
            public DoubleList toList() {
                return DoubleList.of(toArray());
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
     * @param optional the optional to read, which may be {@code null}
     * @return a stream containing zero or one element
     */
    public static DoubleStream of(final OptionalDouble optional) {
        return optional == null || optional.isEmpty() ? DoubleStream.empty() : DoubleStream.of(optional.get());
    }

    /**
     * Returns a stream containing the value of {@code optional} if present.
     * A {@code null} or empty optional produces an empty stream.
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
     * @param optional the optional to read, which may be {@code null}
     * @return a stream containing zero or one element
     */
    public static DoubleStream of(final java.util.OptionalDouble optional) {
        return optional == null || optional.isEmpty() ? DoubleStream.empty() : DoubleStream.of(optional.getAsDouble());
    }

    private static final Function<double[][], DoubleStream> flattMapper = DoubleStream::flatten;

    /**
     * Returns a stream of the array elements in row order.
     * A {@code null} array produces an empty stream. Null rows are treated as empty.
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
     * @param a the two-dimensional array to flatten
     * @return a stream of the flattened elements
     */
    public static DoubleStream flatten(final double[][] a) {
        return concat(a);
    }

    /**
     * Returns a stream of the array elements in row order or column order.
     * Skips missing positions in shorter rows.
     * A {@code null} array produces an empty stream. Null rows are treated as empty.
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
     * <p>Horizontal traversal obtains each row when needed. Vertical traversal fixes the element count
     * at this call and binds a single row immediately. Keep row lengths stable during vertical traversal.
     * Shortening a row may cause a {@link java.util.ConcurrentModificationException}.
     * A direct vertical skip over a rectangular array takes constant time.
     *
     * @param a the two-dimensional array to flatten
     * @param vertically {@code true} to read column by column, {@code false} to read row by row
     * @return a stream of the flattened elements
     */
    public static DoubleStream flatten(final double[][] a, final boolean vertically) {
        if (!vertically) {
            return concat(a);
        } else if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            return of(a[0]);
        }

        final VerticalCursor<double[]> cursor = new VerticalCursor<>(a);
        if (!cursor.hasNext()) {
            return empty();
        }

        return of(new DoubleIteratorEx() {
            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            @Override
            public double nextDouble() {
                final double[] row = cursor.nextRow();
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
            public DoubleList toList() {
                if (!cursor.hasNext()) {
                    return new DoubleList();
                }

                final double[] result = new double[checkedArraySize(cursor.remaining)];
                for (int i = 0; i < result.length; i++) {
                    result[i] = nextDouble();
                }
                cursor.count();
                return DoubleList.of(result);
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
     * <p>The width is fixed at this call. A single row is bound immediately. A direct skip or count
     * after construction takes constant time in either traversal order.
     *
     * @param a the two-dimensional array to flatten
     * @param valueForAlignment the value to use for missing positions in shorter rows
     * @param vertically {@code true} to read column by column, {@code false} to read row by row
     * @return a stream of the flattened elements
     */
    public static DoubleStream flatten(final double[][] a, final double valueForAlignment, final boolean vertically) {
        if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            // Sized from the rows at this call, like the vertical walk: a single row is taken here, as is.
            return of(a[0]);
        }

        final PaddedCursor<double[]> cursor = new PaddedCursor<>(a, vertically);
        if (!cursor.hasNext()) {
            return empty();
        }

        return of(new DoubleIteratorEx() {
            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            @Override
            public double nextDouble() {
                final double[] row = cursor.nextRow();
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
            public DoubleList toList() {
                if (!cursor.hasNext()) {
                    return new DoubleList();
                }

                final double[] result = new double[checkedArraySize(cursor.remaining)];
                if (!vertically) {
                    // The sign bit distinguishes -0.0 from the default array value.
                    cursor.copyRows(result,
                            Double.doubleToRawLongBits(valueForAlignment) == 0L ? null : (from, to) -> Arrays.fill(result, from, to, valueForAlignment));
                } else {
                    for (int i = 0; i < result.length; i++) {
                        result[i] = nextDouble();
                    }
                }
                cursor.count();
                return DoubleList.of(result);
            }
        });
    }

    /**
     * Returns a stream of the elements of the three-dimensional array in nested index order.
     * A {@code null} array produces an empty stream. Null subarrays at any level are treated as empty.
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
     * @param a the three-dimensional array to flatten
     * @return a stream of the flattened elements
     */
    public static DoubleStream flatten(final double[][][] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).flatMapToDouble(flattMapper);
    }

    /**
     * Returns a stream containing {@code n} copies of {@code element}.
     * A count of zero produces an empty stream.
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
     * <p>On this source, {@code min()}, {@code max()}, {@code last()}, {@code kthLargest(k)}, {@code distinct()}, {@code toSet()}
     * and {@code toMultiset()} take constant time and space. If more than {@link Integer#MAX_VALUE} elements
     * remain, {@code toMultiset()} consumes the first excess element and throws {@link IllegalArgumentException}.</p>
     *
     * @param element the element to repeat
     * @param n the number of copies, which must be nonnegative
     * @return a stream containing {@code n} copies of {@code element}
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public static DoubleStream repeat(final double element, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return empty();
        } else if (n < 10) {
            return new ArrayDoubleStream(Array.repeat(element, (int) n), !Double.isNaN(element), null);
        }

        class RepeatIterator extends DoubleIteratorEx implements DoubleIteratorEx.Repeated {
            private long cnt = n;

            @Override
            RepeatedPrimitive<Double> repeatedSource() {
                return this;
            }

            @Override
            public double repeatedValue() {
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
            public double nextDouble() throws NoSuchElementException {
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
        }

        return new IteratorDoubleStream(new RepeatIterator(), !Double.isNaN(element), null);
    }

    /**
     * Returns an infinite stream of uniformly distributed pseudorandom {@code double} values
     * from {@code 0.0} (inclusive) to {@code 1.0} (exclusive). The source uses {@link java.util.concurrent.ThreadLocalRandom}.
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
     * // Scale to [10, 20], allowing for rounding at the upper limit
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
     * @return an infinite stream of pseudorandom {@code double} values
     */
    public static DoubleStream random() {
        return generate(() -> ThreadLocalRandom.current().nextDouble());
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
     * final Iterator<Double> source = List.of(1.0, 2.5, 3.0).iterator();
     * DoubleStream.iterate(source::hasNext, () -> source.next())
     *     .sum();
     * }</pre>
     *
     * @param hasNext a supplier that determines whether to produce another element
     * @param next the supplier of successive elements
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code next} is {@code null}.
     * @see Stream#iterate(BooleanSupplier, Supplier)
     */
    public static DoubleStream iterate(final BooleanSupplier hasNext, final DoubleSupplier next) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(next, cs.next);

        return of(DoubleIterator.generate(hasNext, next));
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
     * @param hasNext a supplier that determines whether to produce another element
     * @param f a function that computes the next candidate from the preceding value
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, BooleanSupplier, java.util.function.UnaryOperator)
     */
    public static DoubleStream iterate(final double init, final BooleanSupplier hasNext, final DoubleUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return of(DoubleIterator.generate(hasNext, new DoubleSupplier() {
            private double value = init;
            private boolean first = true;

            @Override
            public double getAsDouble() {
                if (first) {
                    first = false;
                } else {
                    value = f.applyAsDouble(value);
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
     * @param hasNext a predicate that tests each candidate before it is emitted
     * @param f a function that computes the next candidate from the preceding value
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, java.util.function.Predicate, java.util.function.UnaryOperator)
     */
    public static DoubleStream iterate(final double init, final DoublePredicate hasNext, final DoubleUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        final class ConditionalIterator extends DoubleIteratorEx {
            private DoublePredicate condition;
            private DoubleUnaryOperator step;
            private double candidate;
            private byte state = UNTESTED;

            ConditionalIterator(final double seed, final DoublePredicate condition, final DoubleUnaryOperator step) {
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
                        candidate = step.applyAsDouble(candidate);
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
            public double nextDouble() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return candidate;
            }
        }

        return new IteratorDoubleStream(new ConditionalIterator(init, hasNext, f));
    }

    /**
     * Returns an infinite stream starting with {@code init}. Each subsequent element is
     * the result of applying {@code f} to the preceding element.
     *
     * <p>Calling this iterator's {@code nextDouble()} from {@code f} throws {@link IllegalStateException}.</p>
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
     * @param f a function that computes the next candidate from the preceding value
     * @return an infinite stream of the generated elements
     * @throws IllegalArgumentException if {@code f} is {@code null}
     * @see Stream#iterate(Object, java.util.function.UnaryOperator)
     */
    public static DoubleStream iterate(final double init, final DoubleUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(f, cs.f);

        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private double cur = init;
            // The seed is already available. Only later reads need a call to the step function.
            private byte state = BUFFERED;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public double nextDouble() {
                if (state == UNBUFFERED) {
                    state = SELECTING;
                    try {
                        cur = f.applyAsDouble(cur);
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
     * @param s the supplier of successive elements
     * @return an infinite stream of the supplied elements
     * @throws IllegalArgumentException if {@code s} is {@code null}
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
     * Returns a stream that traverses the supplied arrays in order, one at a time.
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
     * @param a the arrays of doubles to concatenate; {@code null} arrays are skipped.
     *        The arrays are not copied. Each row is selected when traversal reaches it.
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

        // A constructor argument avoids retaining the caller's outer array in a synthetic
        // field. Once the last row is selected, only that row is needed.
        final class Rows extends DoubleIteratorEx {
            private double[][] rows;
            private double[] current;
            private int next;
            private int cursor;
            private int length;

            Rows(final double[][] rows) {
                this.rows = rows;
            }

            @Override
            public boolean hasNext() {
                return cursor < length || nextRow();
            }

            private boolean nextRow() {
                while (rows != null) {
                    final double[] row = rows[next++];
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
            public double nextDouble() throws NoSuchElementException {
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
                        final double[] row = rows[next++];
                        if (row != null) {
                            result.addAll(row);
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
            public double[] toArray() {
                final long total = remainingCount();
                if (total > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + total);
                }

                final double[] result = total == 0 ? N.EMPTY_DOUBLE_ARRAY : new double[(int) total];
                int pos = length - cursor;

                if (pos > 0) {
                    System.arraycopy(current, cursor, result, 0, pos);
                }

                if (rows != null) {
                    for (int i = next; i < rows.length; i++) {
                        final double[] row = rows[i];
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
            public DoubleList toList() {
                return DoubleList.of(toArray());
            }
        }

        return of(new Rows(a));
    }

    /**
     * Returns a stream that traverses the supplied iterators in order, one at a time.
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
     * Returns a stream that traverses the supplied streams in order, one at a time.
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

        final List<?> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            final Object row = copies.getFirst();
            if (row == null) {
                return empty();
            }
            if (row instanceof double[] values) {
                if (values.length == 0) {
                    return empty();
                }

                return new IteratorDoubleStream(new ArrayDoubleStream.ArrayCycleIterator(values, 0, values.length, copies.size()));
            }
        }

        final ArrayChunks<double[]> chunks = new ArrayChunks<>(c, a -> a.length);

        return of(new DoubleIteratorEx() {
            @Override
            public boolean hasNext() {
                return chunks.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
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
            public DoubleList toList() {
                if (!chunks.hasNext()) {
                    return new DoubleList();
                }

                final int size = chunks.stableSize();
                if (size >= 0) {
                    final double[] result = new double[size];
                    int offset = chunks.current.length - chunks.cursor;
                    System.arraycopy(chunks.current, chunks.cursor, result, 0, offset);
                    chunks.discardRow();

                    for (double[] next = chunks.nextRow(); next != null; next = chunks.nextRow()) {
                        if (next.length == 1) {
                            result[offset++] = next[0];
                        } else {
                            System.arraycopy(next, 0, result, offset, next.length);
                            offset += next.length;
                        }
                    }

                    return DoubleList.of(result);
                }

                final DoubleList values = DoubleList.of(Arrays.copyOfRange(chunks.current, chunks.cursor, chunks.current.length));
                chunks.discardRow();

                for (double[] next = chunks.nextRow(); next != null; next = chunks.nextRow()) {
                    checkedArraySize((long) values.size() + next.length);
                    values.addAll(next);
                }

                return values;
            }
        });
    }

    /**
     * Returns a stream that traverses the supplied streams in order, one at a time.
     * The input streams will be closed when the returned stream is closed.
     * The collection's membership and encounter order are snapshotted when this method is called.
     * The snapshot stores one reference per run for {@link java.util.Collections#nCopies(int, Object) nCopies}
     * and {@link com.landawn.abacus.util.Multiset Multiset}. A repeated stream still fails when opened after its first close.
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

        final ConcatSources<DoubleStream> sources = new ConcatSources<>(streams);
        final class ConcatIterator extends DoubleIteratorEx implements Concatenated {
            private ConcatCursor<DoubleStream, DoubleIteratorEx> owner;

            ConcatIterator(final ConcatSources<DoubleStream> inputs) {
                owner = new ConcatCursor<>(inputs, DoubleStream::iteratorForPipeline);
            }

            @Override
            public ConcatCursor<?, ?> cursor() {
                return owner;
            }

            @Override
            public boolean hasNext() {
                final ConcatCursor<DoubleStream, DoubleIteratorEx> state = owner;
                return state != null && state.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                final ConcatCursor<DoubleStream, DoubleIteratorEx> state = owner;
                if (state == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                return state.nextInput().input.nextDouble();
            }

            @Override
            public long count() {
                final ConcatCursor<DoubleStream, DoubleIteratorEx> state = owner;
                long result = 0;
                while (state != null && state.hasNext()) {
                    final ConcatCursor<DoubleStream, DoubleIteratorEx> leaf = state.nextInput();
                    // A known size allows bulk counting without omitting any source callbacks.
                    if (leaf.input.remainingForCount() >= 0) {
                        result = Math.addExact(result, leaf.input.count());
                    } else {
                        leaf.input.nextDouble();
                        result = Math.incrementExact(result);
                    }
                }
                return result;
            }

            @Override
            public DoubleList toList() {
                final ConcatCursor<DoubleStream, DoubleIteratorEx> state = owner;
                DoubleList result = null;
                while (state != null && state.hasNext()) {
                    final ConcatCursor<DoubleStream, DoubleIteratorEx> leaf = state.nextInput();

                    if (leaf.source instanceof ArrayDoubleStream) {
                        final double[] part = leaf.input.toArray();
                        if (result == null) {
                            result = DoubleList.of(part);
                        } else {
                            result.addAll(part);
                        }
                    } else {
                        if (result == null) {
                            result = new DoubleList();
                        }
                        result.add(leaf.input.nextDouble());
                    }
                }
                return result == null ? new DoubleList() : result;
            }

            @Override
            public void closeResource() {
                // Detach the whole path. A buffered producer may still hold its local cursor.
                final ConcatCursor<DoubleStream, DoubleIteratorEx> state = owner;
                if (state != null) {
                    state.closed = true;
                    owner = null;
                }
            }
        }

        final ConcatIterator concatIter = new ConcatIterator(sources);
        return new IteratorDoubleStream(concatIter).onClose(concatIter::closeResource).onClose(newCloseHandler(sources));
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

        final BorrowedIterators<DoubleIterator> inputs = new BorrowedIterators<>(doubleIterators);
        return new IteratorDoubleStream(new DoubleIteratorEx() {
            @Override
            public boolean hasNext() {
                return inputs.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                return inputs.nextInput().nextDouble();
            }
        });
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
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
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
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
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines pairs of {@code double} values in iterator order using {@code zipFunction}.
     * Stops when an input cannot complete the next row. A {@code null} iterator is empty.
     *
     * <p>When the same iterator occurs more than once, its columns draw successive values. A call to
     * {@code hasNext()} may consume an incomplete final group from that iterator. Distinct iterators
     * must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iter1 = DoubleIterator.of(1.0, 2.0, 3.0);
     * DoubleIterator iter2 = DoubleIterator.of(4.0, 5.0, 6.0);
     * DoubleStream.zip(iter1, iter2, (x, y) -> x + y)
     *       .toDoubleList();   // returns [5.0, 7.0, 9.0]
     * }</pre>
     *
     * <p>When iterating manually, if a later input throws, a retry keeps the values already read for that
     * pair. An exception from the zip function consumes the complete pair.
     * Once any input reports its end, the iterator stops probing all inputs.
     * Recursively probing or reading the result iterator from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first double iterator ({@code null} is treated as empty)
     * @param b the second double iterator ({@code null} is treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, BiFunction)
     */
    public static DoubleStream zip(final DoubleIterator a, final DoubleIterator b, final DoubleBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor arguments avoid retaining exhausted inputs in synthetic capture fields.
        class ZipIterator extends DoubleIteratorEx {
            private DoubleIterator iterA;
            private DoubleIterator iterB;
            private byte state;
            private byte filled;
            private double valueA;

            ZipIterator(final DoubleIterator iterA, final DoubleIterator iterB) {
                final ZipInputs<DoubleIterator> shared = ZipInputs.aliases(iterA, iterB, null, false, StreamBase::zipDoubleColumn);
                this.iterA = shared == null ? (iterA == null ? DoubleIterator.empty() : iterA) : shared.first();
                this.iterB = shared == null ? (iterB == null ? DoubleIterator.empty() : iterB) : shared.second();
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
            public double nextDouble() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final double valueB;
                state = SELECTING;
                try {
                    if (filled == 0) {
                        valueA = iterA.nextDouble();
                        filled = 1;
                    }

                    valueB = iterB.nextDouble();
                } finally {
                    state = UNBUFFERED;
                }

                // Only input failures leave the tuple pending. A failing zip function consumes it.
                filled = 0;
                return zipFunction.applyAsDouble(valueA, valueB);
            }
        }

        return new IteratorDoubleStream(new ZipIterator(a, b));
    }

    /**
     * Combines triples of {@code double} values in iterator order using {@code zipFunction}.
     * Stops when an input cannot complete the next row. A {@code null} iterator is empty.
     *
     * <p>When the same iterator occurs more than once, its columns draw successive values. A call to
     * {@code hasNext()} may consume an incomplete final group from that iterator. Distinct iterators
     * must advance independently.</p>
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
     * <p>When iterating manually, if a later input throws, a retry keeps the values already read for that
     * triple. An exception from the zip function consumes the complete triple.
     * Once any input reports its end, the iterator stops probing all inputs.
     * Recursively probing or reading the result iterator from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first double iterator ({@code null} is treated as empty)
     * @param b the second double iterator ({@code null} is treated as empty)
     * @param c the third double iterator ({@code null} is treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, Iterator, TriFunction)
     */
    public static DoubleStream zip(final DoubleIterator a, final DoubleIterator b, final DoubleIterator c, final DoubleTernaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor arguments avoid retaining exhausted inputs in synthetic capture fields.
        class ZipIterator extends DoubleIteratorEx {
            private DoubleIterator iterA;
            private DoubleIterator iterB;
            private DoubleIterator iterC;
            private byte state;
            private byte filled;
            private double valueA;
            private double valueB;

            ZipIterator(final DoubleIterator iterA, final DoubleIterator iterB, final DoubleIterator iterC) {
                final ZipInputs<DoubleIterator> shared = iterA == null || iterB == null || iterC == null ? null
                        : ZipInputs.aliases(iterA, iterB, iterC, false, StreamBase::zipDoubleColumn);
                this.iterA = shared == null ? (iterA == null ? DoubleIterator.empty() : iterA) : shared.first();
                this.iterB = shared == null ? (iterB == null ? DoubleIterator.empty() : iterB) : shared.second();
                this.iterC = shared == null ? (iterC == null ? DoubleIterator.empty() : iterC) : shared.third();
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
            public double nextDouble() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final double valueC;
                state = SELECTING;
                try {
                    if (filled == 0) {
                        valueA = iterA.nextDouble();
                        filled = 1;
                    }

                    if (filled == 1) {
                        valueB = iterB.nextDouble();
                        filled = 2;
                    }

                    valueC = iterC.nextDouble();
                } finally {
                    state = UNBUFFERED;
                }

                // Only input failures leave the tuple pending. A failing zip function consumes it.
                filled = 0;
                return zipFunction.applyAsDouble(valueA, valueB, valueC);
            }
        }

        return new IteratorDoubleStream(new ZipIterator(a, b, c));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     * Closing the result closes the input streams.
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
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see Stream#zip(Stream, Stream, BiFunction)
     */
    public static DoubleStream zip(final DoubleStream a, final DoubleStream b, final DoubleBinaryOperator zipFunction)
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
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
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
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if there are more than {@code Integer.MAX_VALUE - 8} columns or any stream in {@code streams} is already closed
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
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
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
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
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines pairs of {@code double} values in iterator order using {@code zipFunction}.
     * Uses each column's default for missing values until all inputs end. A {@code null} iterator is empty.
     *
     * <p>Repeated columns draw successive values from the same iterator and share its first end signal.
     * Distinct iterators must advance independently.</p>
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
     * so no element is lost and the later pairs are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining input drains. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first double iterator ({@code null} is treated as empty)
     * @param b the second double iterator ({@code null} is treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, Object, Object, BiFunction)
     */
    public static DoubleStream zip(final DoubleIterator a, final DoubleIterator b, final double valueForNoneA, final double valueForNoneB,
            final DoubleBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor parameters avoid hidden captures that would retain each input after its field is cleared.
        class ZipIterator extends DoubleIteratorEx {
            private DoubleIterator iterA;
            private DoubleIterator iterB;
            private boolean reading;

            ZipIterator(final DoubleIterator iterA, final DoubleIterator iterB) {
                final ZipInputs<DoubleIterator> shared = ZipInputs.aliases(iterA, iterB, null, true, StreamBase::zipDoubleColumn);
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
            public double nextDouble() throws NoSuchElementException {
                checkSelection(reading);
                final double nextA;
                final double nextB;

                // Only a successfully read input needs to be replayed after a later failure.
                reading = true;
                try {
                    nextA = hasA() ? iterA.nextDouble() : valueForNoneA;

                    try {
                        nextB = hasB() ? iterB.nextDouble() : valueForNoneB;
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

                return zipFunction.applyAsDouble(nextA, nextB);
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
        }

        return new IteratorDoubleStream(new ZipIterator(a, b));
    }

    /**
     * Combines triples of {@code double} values in iterator order using {@code zipFunction}.
     * Uses each column's default for missing values until all inputs end. A {@code null} iterator is empty.
     *
     * <p>Repeated columns draw successive values from the same iterator and share its first end signal.
     * Distinct iterators must advance independently.</p>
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
     * on, so no element is lost and the later triples are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining inputs drain. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first double iterator ({@code null} is treated as empty)
     * @param b the second double iterator ({@code null} is treated as empty)
     * @param c the third double iterator ({@code null} is treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, Iterator, Object, Object, Object, TriFunction)
     */
    public static DoubleStream zip(final DoubleIterator a, final DoubleIterator b, final DoubleIterator c, final double valueForNoneA,
            final double valueForNoneB, final double valueForNoneC, final DoubleTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor parameters avoid hidden captures that would retain each input after its field is cleared.
        class ZipIterator extends DoubleIteratorEx {
            private DoubleIterator iterA;
            private DoubleIterator iterB;
            private DoubleIterator iterC;
            private boolean reading;

            ZipIterator(final DoubleIterator iterA, final DoubleIterator iterB, final DoubleIterator iterC) {
                final ZipInputs<DoubleIterator> shared = ZipInputs.aliases(iterA, iterB, iterC, true, StreamBase::zipDoubleColumn);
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
            public double nextDouble() throws NoSuchElementException {
                checkSelection(reading);
                final double nextA;
                final double nextB;
                final double nextC;

                // Only a successfully read input needs to be replayed after a later failure.
                reading = true;
                try {
                    nextA = hasA() ? iterA.nextDouble() : valueForNoneA;

                    try {
                        nextB = hasB() ? iterB.nextDouble() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        if (iterA != null) {
                            pushBackA(nextA);
                        }
                        throw e;
                    }

                    try {
                        nextC = hasC() ? iterC.nextDouble() : valueForNoneC;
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

                return zipFunction.applyAsDouble(nextA, nextB, nextC);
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
        }

        return new IteratorDoubleStream(new ZipIterator(a, b, c));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     * Closing the result closes the input streams.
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
     * so no element is lost and the later pairs are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining input drains. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     * Closing the result closes the input streams.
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
     * on, so no element is lost and the later triples are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining inputs drain. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param b the second double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param c the third double stream ({@code null} is treated as an empty stream); closed when the returned stream is closed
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
    public static DoubleStream zip(final DoubleStream a, final DoubleStream b, final DoubleStream c, final double valueForNoneA, final double valueForNoneB,
            final double valueForNoneC, final DoubleTernaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, c, () -> iterate(a), () -> iterate(b), () -> iterate(c),
                (ia, ib, ic) -> zip(ia, ib, ic, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction).onClose(newCloseHandler(Array.asList(a, b, c))));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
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
     * @throws IllegalStateException if there are more than {@code Integer.MAX_VALUE - 8} columns or any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Collection, double[], DoubleNFunction)
     */
    public static DoubleStream zip(final Collection<? extends DoubleStream> streams, final double[] valuesForNone, final DoubleNFunction<Double> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        //noinspection resource
        return Stream.zip(streams, valuesForNone, zipFunction).mapToDouble(UNBOX_ZIP_RESULT);
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a DoubleStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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

            @Override
            public long count() {
                long result = 0;
                while (cursorA < lenA && cursorB < lenB) {
                    nextDouble();
                    result++;
                }

                // No selector runs on the remaining suffix. Use the current cursors after any nested reads.
                result += lenA - cursorA;
                result += lenB - cursorB;
                cursorA = lenA;
                cursorB = lenB;
                return result;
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
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a DoubleStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a DoubleStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, BiFunction)
     */
    public static DoubleStream merge(final DoubleIterator a, final DoubleIterator b, final DoubleBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return new IteratorDoubleStream(new MergeIterator(a, b, nextSelector));
    }

    private static final class MergeIterator extends DoubleIteratorEx {
        private DoubleIterator iterA;
        private DoubleIterator iterB;
        private DoubleBiFunction<MergeResult> selector;
        private double nextA;
        private double nextB;
        private boolean hasNextA;
        private boolean hasNextB;
        private boolean reading;

        MergeIterator(final DoubleIterator iterA, final DoubleIterator iterB, final DoubleBiFunction<MergeResult> selector) {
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
        public double nextDouble() throws NoSuchElementException {
            // Mark each head pending before probing the other input. A failed comparison
            // retries both heads, and a recursive read cannot take the selected one twice.
            checkSelection(reading);
            reading = true;
            try {
                if (!hasNextA && availableA()) {
                    nextA = iterA.nextDouble();
                    hasNextA = true;
                }
                if (!hasNextB && availableB()) {
                    nextB = iterB.nextDouble();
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a DoubleStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a DoubleStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a DoubleStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a DoubleStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code streams} contains more than one stream and any of them is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Collection, BiFunction)
     */
    public static DoubleStream merge(final Collection<? extends DoubleStream> streams, final DoubleBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        final DoubleStream result = StreamBase.<DoubleStream> mergeBalanced(streams, (left, right) -> merge(left, right, nextSelector));
        return result == null ? empty() : result;
    }

    /**
     * Provides access to the static factories of {@link DoubleStream} through the name
     * {@code DoubleStreamEx}, for example {@code DoubleStreamEx.empty()}. This class declares
     * no additional operations. Its private constructor prevents external subclassing.
     */
    public abstract static class DoubleStreamEx extends DoubleStream {
        private DoubleStreamEx(final boolean sorted, final Collection<LocalRunnable> closeHandlers) { //NOSONAR
            super(sorted, closeHandlers);
            // Factory class.
        }
    }
}
