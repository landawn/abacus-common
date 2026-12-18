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

import java.nio.ShortBuffer;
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
import com.landawn.abacus.util.Fn.FS;
import com.landawn.abacus.util.IndexedShort;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.InternalUtil.ConcatSources;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Percentage;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.ShortList;
import com.landawn.abacus.util.ShortSummaryStatistics;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalShort;
import com.landawn.abacus.util.function.ObjShortConsumer;
import com.landawn.abacus.util.function.ShortBiFunction;
import com.landawn.abacus.util.function.ShortBiPredicate;
import com.landawn.abacus.util.function.ShortBinaryOperator;
import com.landawn.abacus.util.function.ShortConsumer;
import com.landawn.abacus.util.function.ShortFunction;
import com.landawn.abacus.util.function.ShortNFunction;
import com.landawn.abacus.util.function.ShortPredicate;
import com.landawn.abacus.util.function.ShortSupplier;
import com.landawn.abacus.util.function.ShortTernaryOperator;
import com.landawn.abacus.util.function.ShortToIntFunction;
import com.landawn.abacus.util.function.ShortTriPredicate;
import com.landawn.abacus.util.function.ShortUnaryOperator;
import com.landawn.abacus.util.function.ToShortFunction;
import com.landawn.abacus.util.function.TriFunction;

/**
 * A stream of primitive {@code short} values in the range {@code -32768} to {@code 32767}.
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
 * <h2>Working with {@code short} values</h2>
 * <p><b>Note on overflow:</b> Arithmetic operations on {@code short} values are subject to overflow
 * since the valid range is {@code [-32768, 32767]}. Operations such as {@code scan}, {@code reduce},
 * and {@code map} that perform arithmetic should account for this. The {@code sum()} method accumulates
 * into a {@code long} and returns an {@code int} via exact conversion, throwing
 * {@link ArithmeticException} if the total is outside the {@code int} range &mdash; which takes as few as
 * 65,539 elements of {@code Short.MAX_VALUE} (or 65,537 of {@code Short.MIN_VALUE}). Use
 * {@code summaryStatistics().getSum()}, which returns a {@code long}, when the total can be that large.
 *
 * <p><b>Set operations:</b> {@link #intersection(Collection)} and {@link #difference(Collection)} match
 * elements by boxed {@code equals}, so the collection must hold {@code Short} values.
 * {@code ShortStream.of((short) 1, (short) 2, (short) 3).intersection(Arrays.asList(1, 2))} is empty (and
 * {@code difference} keeps every element), because {@code Arrays.asList(1, 2)} is a {@code List<Integer>} and an
 * {@code Integer} never equals a {@code Short}; pass {@code Arrays.asList((short) 1, (short) 2)} instead.
 *
 * <h2>Usage examples</h2>
 * <pre>{@code
 * // Basic short stream operations
 * ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5)
 *     .filter(s -> s > 2)         // keeps values > 2
 *     .map(s -> (short) (s * 2))  // maps each value by doubling
 *     .sum();                     // returns 24
 *
 * // Range-based operations
 * ShortStream.range((short) 1, (short) 101)  // numbers are 1 to 100
 *     .filter(s -> s % 2 == 0)               // keeps even numbers only
 *     .limit(10)                             // keeps first 10 even numbers
 *     .toArray();                            // [(short) 2, (short) 4, ...]
 *
 * // Statistical operations
 * short[] scores = { 40, 70, 95 };
 * ShortSummaryStatistics stats = ShortStream.of(scores)
 *     .filter(score -> score >= 0)  // filters valid scores
 *     .summaryStatistics();         // gets min, max, avg, count
 *
 * // Parallel processing for large datasets
 * long result = ShortStream.range((short) 1, (short) 10000)
 *     .parallel()             // uses parallel processing
 *     .filter(s -> s % 2 == 0)  // keeps even numbers
 *     .mapToInt(s -> s * s)   // maps each value to its square
 *     .asLongStream()         // widens before summing to avoid int overflow
 *     .sum();                 // sums the squares
 *
 * // Integration with other stream types
 * DoubleStream percentages = ShortStream.of(scores)
 *     .asIntStream()                // maps to int (widening)
 *     .mapToDouble(s -> s / 100.0)  // maps to percentages
 *     .filter(d -> d > 0.5);        // keeps values > 50%
 * }</pre>
 *
 * <p><b>Short-Specific Operations:</b>
 * <ul>
 *   <li>{@code filter(ShortPredicate)} - Filter shorts based on conditions</li>
 *   <li>{@code map(ShortUnaryOperator)} - Transform short values</li>
 *   <li>{@code reduce(ShortBinaryOperator)} - Reduce to single short value</li>
 *   <li>{@code sum()}, {@code average()}, {@code min()}, {@code max()} - Mathematical aggregations</li>
 *   <li>{@code range()}, {@code rangeClosed()} - Generate short sequences</li>
 *   <li>{@code mapToInt()}, {@code asIntStream()} - Convert to other primitive streams</li>
 *   <li>{@code boxed()} - Convert to Stream&lt;Short&gt;</li>
 * </ul>
 *
 * @see BaseStream
 * @see Stream
 * @see EntryStream
 * @see ByteStream
 * @see CharStream
 * @see IntStream
 * @see LongStream
 * @see FloatStream
 * @see DoubleStream
 * @see ShortIterator
 * @see ShortList
 * @see ShortSummaryStatistics
 * @see OptionalShort
 *
 * @see <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/stream/package-summary.html">Java Stream API</a>
 * @see <a href="https://gee.cs.oswego.edu/dl/html/StreamParallelGuidance.html">When to use parallel streams</a>
 */
@LazyEvaluation
public abstract class ShortStream extends StreamBase<Short, short[], ShortPredicate, ShortConsumer, OptionalShort, IndexedShort, ShortIterator, ShortStream> {

    // Unboxes the result of an N-ary zip function; a null result is a bug in the function, not a 0 value,
    // so it is rejected (house rule: a function returning null -> NullPointerException).
    private static final ToShortFunction<Short> UNBOX_ZIP_RESULT = r -> N.requireNonNull(r, "zipFunction returned null");

    ShortStream(final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, null, closeHandlers);
    }

    /**
     * Returns a stream of the elements that match {@code predicate}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] values = {1, 2, 3, 4};
     * ShortStream.of(values).filter(x -> x % 2 == 0).toArray();   // [2, 4]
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
    public abstract ShortStream filter(final ShortPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the longest matching prefix of a sequential stream.
     * The first element for which {@code predicate} returns {@code false} is excluded.
     *
     * <p>In parallel, workers can test and emit matching elements beyond the first
     * nonmatching element. Use a sequential pipeline when the exact prefix matters.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream.of((short)1, (short)2, (short)3, (short)4, (short)5)
     *       .takeWhile(x -> x < 4)
     *       .toArray();   // returns [(short)1, (short)2, (short)3]
     *
     * // Empty stream returns empty
     * ShortStream.empty().takeWhile(x -> x < 4).toArray();   // returns []
     *
     * // No elements match predicate
     * ShortStream.of((short)5, (short)6, (short)7).takeWhile(x -> x < 3).toArray();   // returns []
     *
     * // All elements match predicate
     * ShortStream.of((short)1, (short)2).takeWhile(x -> x < 10).toArray();   // returns [(short)1, (short)2]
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
    public abstract ShortStream takeWhile(final ShortPredicate predicate) throws IllegalStateException, IllegalArgumentException;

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
     * ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5, (short) 2, (short) 1)
     *       .dropWhile(x -> x < 4)
     *       .toArray();   // returns [(short) 4, (short) 5, (short) 2, (short) 1]
     *
     * // Empty stream returns empty
     * ShortStream.empty().dropWhile(x -> x < 4).toArray();   // returns []
     *
     * // All elements match predicate - all elements dropped
     * ShortStream.of((short)1, (short)2, (short)3).dropWhile(x -> x < 10).toArray();   // returns []
     *
     * // No elements match predicate - none dropped
     * ShortStream.of((short)5, (short)6).dropWhile(x -> x < 3).toArray();   // returns [(short)5, (short)6]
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
    public abstract ShortStream dropWhile(final ShortPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code short} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4)
     *       .map(x -> (short) (x * 2))
     *       .toArray();   // returns [(short) 2, (short) 4, (short) 6, (short) 8]
     *
     * // Empty stream returns empty
     * ShortStream.empty().map(x -> (short) (x * 2)).toArray();   // returns []
     *
     * // Overflow example: (short)(30000 * 2) overflows short range
     * ShortStream.of((short) 3, (short) 30000).map(x -> (short) (x * 2)).toArray();   // returns [(short) 6, (short) -5536]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code short} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#map(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ShortStream map(ShortUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code int} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert shorts to ints
     * ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4)
     *       .mapToInt(s -> (int) s)
     *       .toArray();   // returns [1, 2, 3, 4]
     *
     * // Scale short values to int (avoiding overflow)
     * ShortStream.of((short) 100, (short) 200, (short) 300)
     *       .mapToInt(s -> s * 100)
     *       .toArray();   // returns [10000, 20000, 30000]
     *
     * // Empty stream returns empty int array
     * ShortStream.empty().mapToInt(s -> (int) s).toArray();   // returns []
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code int} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(ShortUnaryOperator)
     * @see #mapToObj(ShortFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream mapToInt(ShortToIntFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the elements produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert shorts to Strings
     * ShortStream.of((short) 1, (short) 2, (short) 3)
     *       .mapToObj(s -> "Value: " + s)
     *       .toList();   // returns ["Value: 1", "Value: 2", "Value: 3"]
     *
     * record Point(short x, short y) {}
     * ShortStream.of((short) 100, (short) 200, (short) 300)
     *       .mapToObj(s -> new Point(s, s))
     *       .toList();   // returns list of Point objects
     *
     * // Empty stream returns empty list
     * ShortStream.empty().mapToObj(s -> "x" + s).toList();   // returns []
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
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> mapToObj(ShortFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code short} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand each element into a range
     * ShortStream.of((short) 2, (short) 3, (short) 4)
     *       .flatMap(s -> ShortStream.range((short) 0, s))
     *       .toArray();   // returns [(short) 0, (short) 1, (short) 0, (short) 1, (short) 2, (short) 0, (short) 1, (short) 2, (short) 3]
     *
     * // Duplicate each element
     * ShortStream.of((short) 1, (short) 2, (short) 3)
     *       .flatMap(s -> ShortStream.of(s, s))
     *       .toArray();   // returns [(short) 1, (short) 1, (short) 2, (short) 2, (short) 3, (short) 3]
     *
     * // Null mapper result produces empty stream for that element
     * ShortStream.of((short) 1, (short) 2).flatMap(s -> s > 1 ? ShortStream.of(s) : null).toArray();   // returns [(short) 2]
     *
     * // Empty stream returns empty
     * ShortStream.empty().flatMap(s -> ShortStream.of(s)).toArray();   // returns []
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code short} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns this stream, the result itself, or a view sharing either iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#flatMap(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ShortStream flatMap(ShortFunction<? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting collections
     * into a single stream of {@code short} values. A {@code null} result contributes no elements.
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for different {@code flatMap} variants:</p>
     * <ul>
     *   <li>{@link #flatMap(ShortFunction) flatMap} (uppercase 'M') - transforms each element into a {@link ShortStream}.</li>
     *   <li>{@link #flatmap(ShortFunction) flatmap} (this method, lowercase 'm') - transforms each element into a {@link java.util.Collection Collection} of {@link Short}.</li>
     *   <li>{@link #flatMapArray(ShortFunction) flatMapArray} - transforms each element into a {@code short[]}.</li>
     * </ul>
     *
     * <p><b>Null elements within a collection</b> returned by the mapper are <em>not</em> propagated as
     * exceptions. Each {@code null} {@link Short} entry is replaced with the primitive default value
     * {@code (short) 0} so that this operation never throws {@link NullPointerException} when unboxing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream.of((short) 1, (short) 2)
     *            .flatmap(x -> Arrays.asList(x, (short) (x * 10)))
     *            .toArray();   // [1, 10, 2, 20]
     *
     * // null elements in a returned collection become (short) 0
     * ShortStream.of((short) 1)
     *            .flatmap(x -> Arrays.asList((Short) null, (short) 7))
     *            .toArray();   // [0, 7]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a collection
     * @return a stream of the {@code short} values from the mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(ShortFunction)
     * @see #flatMapArray(ShortFunction)
     * @see Stream#flatmap(java.util.function.Function)
     */
    // @ai-ignore flatmap/flatMap naming - intentional: flatMap maps to ShortStream, flatmap maps to Collection<Short>, flatMapArray maps to short[]. Do not suggest renaming.
    @ParallelSupported
    @IntermediateOp
    public abstract ShortStream flatmap(ShortFunction<? extends Collection<Short>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Applies {@code mapper} to each element and flattens the resulting arrays
     * into a single stream of {@code short} values. A {@code null} result contributes no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand each element into an array
     * ShortStream.of((short) 1, (short) 2, (short) 3)
     *       .flatMapArray(s -> new short[]{s, (short) (s * 10)})
     *       .toArray();   // returns [(short) 1, (short) 10, (short) 2, (short) 20, (short) 3, (short) 30]
     *
     * // Generate array based on element value
     * ShortStream.of((short) 2, (short) 3)
     *       .flatMapArray(s -> new short[s])
     *       .count();   // returns 5 (array of 2 zeros + array of 3 zeros)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to an array
     * @return a stream of the {@code short} values from the mapped arrays
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(ShortFunction)
     * @see #flatMapToInt(ShortFunction)
     * @see #flatMapToObj(ShortFunction)
     */
    // @ai-ignore flatMapArray/flatMap naming - intentional: flatMap maps to ShortStream, flatMapArray maps to short[]. Do not suggest renaming.
    @ParallelSupported
    @IntermediateOp
    public abstract ShortStream flatMapArray(ShortFunction<short[]> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code int} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand each short to a range of ints
     * ShortStream.of((short) 2, (short) 3)
     *       .flatMapToInt(s -> IntStream.range(0, s))
     *       .toArray();   // returns [0, 1, 0, 1, 2]
     *
     * // Convert and duplicate each short
     * ShortStream.of((short) 10, (short) 20)
     *       .flatMapToInt(s -> IntStream.of(s, s * 2))
     *       .toArray();   // returns [10, 20, 20, 40]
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
    public abstract IntStream flatMapToInt(ShortFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of elements. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand each short to multiple strings
     * ShortStream.of((short) 1, (short) 2)
     *       .flatMapToObj(s -> Stream.of("A" + s, "B" + s))
     *       .toList();   // returns ["A1", "B1", "A2", "B2"]
     *
     * record Point(short x, short y) {}
     * ShortStream.of((short) 2, (short) 3)
     *       .flatMapToObj(s -> Stream.generate(() -> new Point(s, s)).limit(s))
     *       .toList();   // returns list with 2 Point(2,2) and 3 Point(3,3)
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
    public abstract <T> Stream<T> flatMapToObj(ShortFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting collections
     * into a single stream of elements. A {@code null} result contributes no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand each short to a list of strings
     * ShortStream.of((short) 1, (short) 2)
     *       .flatmapToObj(s -> List.of("Item" + s, "Value" + s))
     *       .toList();   // returns ["Item1", "Value1", "Item2", "Value2"]
     *
     * // Map to collections of varying sizes
     * ShortStream.of((short) 2, (short) 3)
     *       .flatmapToObj(s -> Collections.nCopies(s, "X"))
     *       .toList();   // returns ["X", "X", "X", "X", "X"]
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
    public abstract <T> Stream<T> flatmapToObj(ShortFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Applies {@code mapper} to each element and flattens the resulting arrays
     * into a single stream of elements. A {@code null} result contributes no elements.
     *
     * <p><b>Note:</b> This method is marked as {@code @Beta} because it provides a specialized flattening operation
     * for array-returning mappers. The API may evolve based on usage patterns and feedback. Consider using
     * {@link #flatMapToObj(ShortFunction)} with {@code Stream.of(array)} for similar functionality in production code.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand each short to an array of strings
     * ShortStream.of((short) 1, (short) 2)
     *       .flatMapArrayToObj(s -> new String[]{"A" + s, "B" + s})
     *       .toList();   // returns ["A1", "B1", "A2", "B2"]
     *
     * // Create arrays of varying lengths
     * ShortStream.of((short) 2, (short) 3)
     *       .flatMapArrayToObj(s -> new Integer[s])
     *       .toList();   // returns list with 2 nulls followed by 3 nulls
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
    public abstract <T> Stream<T> flatMapArrayToObj(ShortFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and returns a stream of the
     * values present in the resulting optionals. Empty optionals contribute no elements.
     *
     * <p>Note: copied from StreamEx: <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License 2.0 and may be modified.
     *
     * <p><b>Note:</b> This method is marked as {@code @Beta} because it combines filtering and mapping in a single operation,
     * which is a convenience method borrowed from StreamEx. The API design may be refined based on usage patterns.
     * For production code, consider using {@code filter(predicate).map(mapper)} for more explicit operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Filter and transform in one operation
     * ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4)
     *       .mapPartial(s -> s % 2 == 0 ? OptionalShort.of((short) (s * 10)) : OptionalShort.empty())
     *       .toArray();   // returns [(short) 20, (short) 40]
     *
     * // Safe division returning only valid results
     * ShortStream.of((short) 10, (short) 0, (short) 5)
     *       .mapPartial(s -> s != 0 ? OptionalShort.of((short) (100 / s)) : OptionalShort.empty())
     *       .toArray();   // returns [(short) 10, (short) 20]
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
    public abstract ShortStream mapPartial(ShortFunction<OptionalShort> mapper) throws IllegalStateException, IllegalArgumentException;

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
     * // Group elements within 1 of each range start and map to range size
     * ShortStream.of((short) 1, (short) 2, (short) 3, (short) 10, (short) 11, (short) 20)
     *       .rangeMap((first, next) -> next - first == 1, (first, last) -> (short) (last - first + 1))
     *       .toArray();   // returns [(short) 2, (short) 1, (short) 2, (short) 1]
     *
     * // Map each range to sum of first and last element
     * ShortStream.of((short) 1, (short) 2, (short) 5, (short) 6, (short) 7)
     *       .rangeMap((first, next) -> next - first == 1, (first, last) -> (short) (first + last))
     *       .toArray();   // returns [(short) 3, (short) 11, (short) 14]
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
    public abstract ShortStream rangeMap(final ShortBiPredicate sameRange, final ShortBinaryOperator mapper)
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
     * ShortStream.of((short) 1, (short) 2, (short) 3, (short) 10, (short) 11)
     *       .rangeMapToObj((first, next) -> next - first == 1,
     *                      (first, last) -> first + "-" + last)
     *       .toList();   // returns ["1-2", "3-3", "10-11"]
     *
     * // Create custom range objects
     * ShortStream.of((short) 1, (short) 2, (short) 5, (short) 6)
     *       .rangeMapToObj((first, next) -> next - first == 1,
     *                      (first, last) -> Range.closed(first, last))
     *       .toList();   // returns list of Range objects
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
    public abstract <T> Stream<T> rangeMapToObj(final ShortBiPredicate sameRange, final ShortBiFunction<? extends T> mapper)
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
     * ShortStream.of((short) 1, (short) 2, (short) 3, (short) 10, (short) 11, (short) 20)
     *       .collapse((last, next) -> next - last == 1)
     *       .forEach(System.out::println);
     * // Output: [1, 2, 3], [10, 11], [20]
     *
     * // Group elements within a threshold
     * ShortStream.of((short) 1, (short) 2, (short) 5, (short) 6, (short) 7, (short) 10)
     *       .collapse((last, next) -> next - last < 3)
     *       .map(ShortList::size)
     *       .toList();   // returns [2, 3, 1]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; buffers the current group in memory.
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
    public abstract Stream<ShortList> collapse(final ShortBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException;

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
     * ShortStream.of((short) 1, (short) 2, (short) 3, (short) 10, (short) 11, (short) 20)
     *       .collapse((last, next) -> next - last == 1, (a, b) -> (short) (a + b))
     *       .toArray();   // returns [(short) 6, (short) 21, (short) 20]
     *
     * // Get max of consecutive groups
     * ShortStream.of((short) 1, (short) 5, (short) 6, (short) 7, (short) 10)
     *       .collapse((last, next) -> next - last < 3, (a, b) -> (short) Math.max(a, b))
     *       .toArray();   // returns [(short) 1, (short) 7, (short) 10]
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
    public abstract ShortStream collapse(final ShortBiPredicate collapsible, final ShortBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements and reduces each group to a single value.
     * For each candidate, {@code collapsible} tests the first and last elements of the
     * current group together with the candidate.
     * A failed test starts a new group at the candidate.
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 2, 4, 7, 8, 9] and the predicate
     * tests whether the difference between the next element and the first element of the current group is less than 5,
     * and the merge function sums the elements, the resulting stream will contain [7, 24].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collapse based on range from first to next element
     * ShortStream.of((short) 1, (short) 2, (short) 4, (short) 7, (short) 8, (short) 9)
     *       .collapse((first, last, next) -> next - first < 5, (a, b) -> (short) (a + b))
     *       .toArray();   // returns [(short) 7, (short) 24]
     *
     * // Complex grouping logic
     * ShortStream.of((short) 1, (short) 3, (short) 5, (short) 10, (short) 11)
     *       .collapse((first, last, next) -> (next - first) <= 10 && (next - last) <= 3,
     *                 (a, b) -> (short) (a + b))
     *       .toArray();   // returns [(short) 9, (short) 21]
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
    public abstract ShortStream collapse(final ShortTriPredicate collapsible, final ShortBinaryOperator mergeFunction)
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
     * // Running sum (prefix sum)
     * ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4)
     *       .scan((a, b) -> (short) (a + b))
     *       .toArray();   // returns [(short) 1, (short) 3, (short) 6, (short) 10]
     *
     * // Running product
     * ShortStream.of((short) 2, (short) 3, (short) 4)
     *       .scan((a, b) -> (short) (a * b))
     *       .toArray();   // returns [(short) 2, (short) 6, (short) 24]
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
    public abstract ShortStream scan(final ShortBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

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
     * // Running sum with initial value
     * ShortStream.of((short) 1, (short) 2, (short) 3)
     *       .scan((short) 10, (a, b) -> (short) (a + b))
     *       .toArray();   // returns [(short) 11, (short) 13, (short) 16]
     *
     * // Running product with initial multiplier
     * ShortStream.of((short) 2, (short) 3, (short) 4)
     *       .scan((short) 10, (a, b) -> (short) (a * b))
     *       .toArray();   // returns [(short) 20, (short) 60, (short) 240]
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
    public abstract ShortStream scan(final short init, final ShortBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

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
     * // Running sum with initial value included
     * ShortStream.of((short) 1, (short) 2, (short) 3)
     *       .scan((short) 10, true, (a, b) -> (short) (a + b))
     *       .toArray();   // returns [(short) 10, (short) 11, (short) 13, (short) 16]
     *
     * // Running sum with initial value NOT included
     * ShortStream.of((short) 1, (short) 2, (short) 3)
     *       .scan((short) 10, false, (a, b) -> (short) (a + b))
     *       .toArray();   // returns [(short) 11, (short) 13, (short) 16]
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
    public abstract ShortStream scan(final short init, final boolean initIncluded, final ShortBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream with the values in {@code a} before the elements of this stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream.of((short)3, (short)4)
     *     .prepend((short)1, (short)2)
     *     .toArray();   // returns [(short)1, (short)2, (short)3, (short)4]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly sequential} source pull in source order (preserves parallel mode for downstream stages); does not buffer elements in memory.
     *
     * @param a the values to prepend, or {@code null} for no values
     * @return a stream with the specified elements prepended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract ShortStream prepend(final short... a) throws IllegalStateException;

    /**
     * Returns a stream with the values in {@code a} after the elements of this stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream.of((short)1, (short)2)
     *     .append((short)3, (short)4)
     *     .toArray();   // returns [(short)1, (short)2, (short)3, (short)4]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly sequential} source pull in source order (preserves parallel mode for downstream stages); does not buffer elements in memory.
     *
     * @param a the values to append, or {@code null} for no values
     * @return a stream with the specified elements appended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract ShortStream append(final short... a) throws IllegalStateException;

    /**
     * Returns a stream of the elements of this stream, or the values in {@code a} if this stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // With empty stream
     * ShortStream.empty()
     *     .appendIfEmpty((short)1, (short)2)
     *     .toArray();   // returns [(short)1, (short)2]
     *
     * // With non-empty stream
     * ShortStream.of((short)10, (short)20)
     *     .appendIfEmpty((short)1, (short)2)
     *     .toArray();   // returns [(short)10, (short)20]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @param a the values to use if this stream is empty, or {@code null} for no values
     * @return a stream containing this stream's elements if it is non-empty, otherwise the specified elements; this stream
     *         itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract ShortStream appendIfEmpty(final short... a) throws IllegalStateException;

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
     * ShortStream.of((short) 5, (short) 2, (short) 8, (short) 1, (short) 9)
     *       .top(3)
     *       .toArray();   // returns the 3 largest elements: [9, 8, 5] (order not guaranteed)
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
    public abstract ShortStream top(int n) throws IllegalStateException, IllegalArgumentException;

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
     * // Get top 3 elements using custom comparator (reverse order)
     * ShortStream.of((short) 5, (short) 2, (short) 8, (short) 1, (short) 9)
     *       .top(3, Comparator.reverseOrder())
     *       .toArray();   // returns the 3 smallest elements: [1, 2, 5] (order not guaranteed)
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
    public abstract ShortStream top(final int n, Comparator<? super Short> comparator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collects the elements of this stream into a {@link ShortList} without boxing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortStream.of((short)1, (short)2, (short)3).toShortList();
     *
     * // Empty stream returns empty ShortList
     * ShortList emptyList = ShortStream.empty().toShortList();   // returns ShortList with size 0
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
    public abstract ShortList toShortList() throws IllegalStateException;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value.
     * Duplicate keys cause an {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map short values to their string representation
     * Map<Short, String> map = ShortStream.of((short)1, (short)2, (short)3)
     *                                     .toMap(n -> n, n -> "Value: " + n);
     * // Result: {1="Value: 1", 2="Value: 2", 3="Value: 3"}
     *
     * // Map indices to values
     * Map<Long, Short> indexMap = ShortStream.of((short)10, (short)20, (short)30)
     *                                        .indexed()
     *                                        .toMap(IndexedShort::longIndex, IndexedShort::value);
     * // Result: {0=10, 1=20, 2=30}
     *
     * // This will throw IllegalStateException due to duplicate keys
     * try {
     *     ShortStream.of((short)1, (short)2, (short)1)
     *                .toMap(n -> n % 2, n -> n);   // throws on duplicate key: 1
     * } catch (IllegalStateException e) {
     *     // Handle duplicate key
     * }
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <E> the type of exception thrown by the key mapping function
     * @param <E2> the type of exception thrown by the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @return a map of the resulting keys and values
     * @throws IllegalStateException if the stream is already closed or duplicate keys are encountered
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper} is {@code null}
     * @throws E if the key mapping function throws an exception
     * @throws E2 if the value mapping function throws an exception
     * @see Collectors#toMap(Function, Function)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(Throwables.ShortFunction<? extends K, E> keyMapper,
            Throwables.ShortFunction<? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value. The {@code mapFactory} creates the result map.
     * Duplicate keys cause an {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a LinkedHashMap to preserve insertion order
     * LinkedHashMap<Short, String> linkedMap = ShortStream.of((short)3, (short)1, (short)2)
     *                                                     .toMap(n -> n,
     *                                                            n -> "Value: " + n,
     *                                                            () -> new LinkedHashMap<Short, String>());
     * // Result: {3="Value: 3", 1="Value: 1", 2="Value: 2"} (insertion order preserved)
     *
     * // Create a TreeMap for sorted keys
     * TreeMap<Short, Integer> treeMap = ShortStream.of((short)5, (short)2, (short)8)
     *                                              .toMap(n -> n,
     *                                                     n -> (int)(n * 2),
     *                                                     Suppliers.ofTreeMap());
     * // Result: {2=4, 5=10, 8=16} (sorted by key)
     *
     * // Create a ConcurrentHashMap for thread-safe operations
     * ConcurrentHashMap<Short, Short> concurrentMap =
     *     ShortStream.of((short)1, (short)2, (short)3)
     *                .toMap(n -> n, n -> (short)(n * n), Suppliers.ofConcurrentHashMap());
     * // Result: {1=1, 2=4, 3=9}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <M> the type of the resulting {@code Map}
     * @param <E> the type of exception thrown by the key mapping function
     * @param <E2> the type of exception thrown by the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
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
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.ShortFunction<? extends K, E> keyMapper,
            Throwables.ShortFunction<? extends V, E2> valueMapper, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value.
     * For duplicate keys, {@code mergeFunction} combines the values.
     *
     * <p>On a parallel stream the values of a key reach {@code mergeFunction} in an unspecified order, so an
     * order-sensitive merge function (such as keeping the first value, as in the sequential example below) can give a
     * different result.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum values for duplicate keys
     * Map<String, Integer> sumMap = ShortStream.of((short)1, (short)2, (short)3, (short)4)
     *                                          .toMap(n -> n % 2 == 0 ? "even" : "odd",
     *                                                 n -> (int)n,
     *                                                 (v1, v2) -> v1 + v2);
     * // Result: {odd=4, even=6}  (1+3=4, 2+4=6)
     *
     * // Keep the first value when encountering duplicate keys
     * Map<Integer, Short> firstMap = ShortStream.of((short)10, (short)15, (short)20, (short)25)
     *                                           .toMap(n -> n / 10,
     *                                                  n -> n,
     *                                                  (v1, v2) -> v1);
     * // Result: {1=10, 2=20}  (first value wins: 10 over 15, 20 over 25)
     *
     * // Keep the maximum value for duplicate keys
     * Map<Integer, Short> maxMap = ShortStream.of((short)5, (short)2, (short)8, (short)3)
     *                                         .toMap(n -> n % 3,
     *                                                n -> n,
     *                                                (v1, v2) -> v1 > v2 ? v1 : v2);
     * // Result: {0=3, 2=8}  (max of values with same key)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <E> the type of exception thrown by the key mapping function
     * @param <E2> the type of exception thrown by the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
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
    public abstract <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(Throwables.ShortFunction<? extends K, E> keyMapper,
            Throwables.ShortFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction)
            throws IllegalStateException, IllegalArgumentException, E, E2;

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
     * // Create a LinkedHashMap with insertion order and sum duplicate values
     * LinkedHashMap<String, Integer> linkedSumMap =
     *     ShortStream.of((short)1, (short)2, (short)3, (short)4, (short)5)
     *                .toMap(n -> n <= 3 ? "low" : "high",
     *                       n -> (int)n,
     *                       (v1, v2) -> v1 + v2,
     *                       () -> new LinkedHashMap<String, Integer>());
     * // Result: {low=6, high=9} (insertion order preserved, 1+2+3=6, 4+5=9)
     *
     * // Create a TreeMap with sorted keys and keep maximum value
     * TreeMap<Integer, Short> sortedMaxMap =
     *     ShortStream.of((short)15, (short)8, (short)22, (short)19)
     *                .toMap(n -> n / 10,
     *                       n -> n,
     *                       (v1, v2) -> v1 > v2 ? v1 : v2,
     *                       Suppliers.ofTreeMap());
     * // Result: {0=8, 1=19, 2=22} (sorted by key, max values)
     *
     * // Create a ConcurrentHashMap with thread-safe merge operations
     * ConcurrentHashMap<String, Integer> concurrentMap =
     *     ShortStream.of((short)5, (short)10, (short)15, (short)20)
     *                .toMap(n -> n % 2 == 0 ? "even" : "odd",
     *                       n -> (int)n,
     *                       Integer::sum,
     *                       Suppliers.ofConcurrentHashMap());
     * // Result: {odd=20, even=30} (5+15=20, 10+20=30)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <M> the type of the resulting {@code Map}
     * @param <E> the type of exception thrown by the key mapping function
     * @param <E2> the type of exception thrown by the value mapping function
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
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
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.ShortFunction<? extends K, E> keyMapper,
            Throwables.ShortFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction, Supplier<? extends M> mapFactory)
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
     * // Group by parity and collect to list
     * Map<String, List<Short>> parityGroups =
     *     ShortStream.of((short)1, (short)2, (short)3, (short)4, (short)5)
     *                .groupTo(n -> n % 2 == 0 ? "even" : "odd",
     *                         Collectors.toList());
     * // Result: {odd=[1, 3, 5], even=[2, 4]}
     *
     * // Group by range and count elements
     * Map<String, Long> rangeCount =
     *     ShortStream.of((short)5, (short)15, (short)25, (short)35, (short)10)
     *                .groupTo(n -> n < 20 ? "low" : "high",
     *                         Collectors.counting());
     * // Result: {low=3, high=2}
     *
     * // Group by sign and calculate sum
     * Map<String, Integer> signSum =
     *     ShortStream.of((short)-5, (short)10, (short)-3, (short)7, (short)-2)
     *                .groupTo(n -> n < 0 ? "negative" : "positive",
     *                         Collectors.summingInt(Short::intValue));
     * // Result: {negative=-10, positive=17}
     *
     * // Group by range and join as string
     * Map<Integer, String> rangeStrings =
     *     ShortStream.of((short)5, (short)12, (short)8, (short)15, (short)3)
     *                .groupTo(n -> n / 10,
     *                         Collectors.mapping(String::valueOf, Collectors.joining(", ")));
     * // Result: {0="5, 8, 3", 1="12, 15"}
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
    public abstract <K, D, E extends Exception> Map<K, D> groupTo(Throwables.ShortFunction<? extends K, E> keyMapper,
            final Collector<? super Short, ?, D> downstream) throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Groups the elements by the keys returned by {@code keyMapper}.
     * The {@code downstream} collector reduces each group to a single result. The {@code mapFactory} creates the result map.
     *
     * <p>On a parallel stream the downstream collector receives the elements of a key in an unspecified order, so an
     * order-sensitive downstream such as {@code toList()} holds a permutation of them.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group into LinkedHashMap to preserve insertion order
     * LinkedHashMap<String, List<Short>> orderedGroups =
     *     ShortStream.of((short)3, (short)1, (short)4, (short)2, (short)5)
     *                .groupTo(n -> n % 2 == 0 ? "even" : "odd",
     *                         Collectors.toList(),
     *                         () -> new LinkedHashMap<String, List<Short>>());
     * // Result: {odd=[3, 1, 5], even=[4, 2]} (insertion order preserved)
     *
     * // Group into TreeMap for sorted keys with counting
     * TreeMap<Integer, Long> sortedCount =
     *     ShortStream.of((short)15, (short)5, (short)25, (short)12, (short)8)
     *                .groupTo(n -> n / 10,
     *                         Collectors.counting(),
     *                         Suppliers.ofTreeMap());
     * // Result: {0=2, 1=2, 2=1} (sorted by key)
     *
     * // Group into ConcurrentHashMap with averaging
     * ConcurrentHashMap<String, Double> concurrentAvg =
     *     ShortStream.of((short)10, (short)20, (short)15, (short)25, (short)30)
     *                .groupTo(n -> n < 20 ? "low" : "high",
     *                         Collectors.averagingDouble(Short::doubleValue),
     *                         Suppliers.ofConcurrentHashMap());
     * // Result: {low=12.5, high=25.0}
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
    public abstract <K, D, M extends Map<K, D>, E extends Exception> M groupTo(Throwables.ShortFunction<? extends K, E> keyMapper,
            final Collector<? super Short, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E;

    /**
     * Combines the elements of this stream using {@code accumulator}.
     * The reduction starts with {@code identity}, which is also the result for an empty stream.
     *
     * <p>If the stream is empty, {@code identity} is returned. The {@code identity} value must be
     * an identity for the accumulator function, i.e., for all {@code t},
     * {@code accumulator.applyAsShort(identity, t) == t} (and {@code accumulator.applyAsShort(t, identity) == t}
     * for parallel streams), because parallel execution seeds each active worker with {@code identity}.
     * The {@code accumulator} function must be associative (and commutative on parallel streams).</p>
     *
     * <p><b>Note:</b> Arithmetic on {@code short} is subject to overflow when the result exceeds the
     * range {@code [-32768, 32767]}. The caller is responsible for choosing an appropriate
     * {@code identity} value and accumulator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short sum = ShortStream.of((short)1, (short)2, (short)3).reduce((short)0, (a, b) -> (short)(a + b));   // returns 6
     *
     * // Empty stream returns identity
     * ShortStream.empty().reduce((short)0, (a, b) -> (short)(a + b));   // returns 0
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
    public abstract short reduce(short identity, ShortBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines the elements of this stream using {@code accumulator}.
     * The first element supplies the initial value. An empty stream produces an empty optional.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Finding maximum value
     * OptionalShort max = ShortStream.of((short)5, (short)2, (short)8, (short)1)
     *                                .reduce((a, b) -> a > b ? a : b);   // returns OptionalShort[8]
     *
     * // Computing sum without identity
     * OptionalShort sum = ShortStream.of((short)1, (short)2, (short)3)
     *                                .reduce((a, b) -> (short)(a + b));   // returns OptionalShort[6]
     *
     * // Empty stream case
     * OptionalShort empty = ShortStream.empty()
     *                                  .reduce((a, b) -> (short)(a + b));   // returns OptionalShort.empty()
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
    public abstract OptionalShort reduce(ShortBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collects the elements into a mutable result container.
     * The {@code supplier} creates a fresh container and {@code accumulator} adds each element.
     * In parallel, workers can create separate containers. The {@code combiner} merges the
     * second container into the first. It must be associative and compatible with the accumulator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect into a custom container
     * List<Short> list = ShortStream.of((short)1, (short)2, (short)3)
     *                               .collect(ArrayList::new,
     *                                        (c, value) -> c.add(value),
     *                                        List::addAll);
     * // Result: [1, 2, 3]
     *
     * // Collect into StringBuilder
     * String result = ShortStream.of((short)10, (short)20, (short)30)
     *                            .collect(StringBuilder::new,
     *                                     (sb, value) -> sb.append(value).append(","),
     *                                     StringBuilder::append)
     *                            .toString();
     * // Result: "10,20,30,"
     *
     * // Collect statistics into custom object
     * class Stats {
     *     int sum = 0;
     *     int count = 0;
     *     void add(short value) { sum += value; count++; }
     *     void merge(Stats other) { sum += other.sum; count += other.count; }
     * }
     * Stats stats = ShortStream.of((short)5, (short)10, (short)15)
     *                          .collect(Stats::new,
     *                                   (s, value) -> s.add(value),
     *                                   (s1, s2) -> s1.merge(s2));
     * // Result: stats with sum=30, count=3
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; memory use is determined by the supplied result container.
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
    public abstract <R> R collect(Supplier<R> supplier, ObjShortConsumer<? super R> accumulator, BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Collects the elements into a mutable result container.
     * The {@code supplier} creates a fresh container and {@code accumulator} adds each element.
     *
     * <p>Only call this method when the returned type {@code R} is one of these types: {@code Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}.
     * Otherwise, please call {@link #collect(Supplier, ObjShortConsumer, BiConsumer)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect into ArrayList (no combiner needed)
     * List<Short> list = ShortStream.of((short)1, (short)2, (short)3, (short)4)
     *                               .collect(ArrayList::new,
     *                                        (c, value) -> c.add(value));
     * // Result: [1, 2, 3, 4]
     *
     * // Collect into HashSet
     * Set<Short> set = ShortStream.of((short)1, (short)2, (short)2, (short)3)
     *                             .collect(HashSet::new,
     *                                      (c, value) -> c.add(value));
     * // Result: [1, 2, 3]
     *
     * // Collect into StringBuilder
     * StringBuilder sb = ShortStream.of((short)5, (short)10, (short)15)
     *                               .collect(StringBuilder::new,
     *                                        (builder, value) -> builder.append(value).append(" "));
     * // Result: "5 10 15 "
     *
     * // Collect into ShortList (specialized collection)
     * ShortList shortList = ShortStream.of((short)100, (short)200, (short)300)
     *                                  .collect(ShortList::new,
     *                                           ShortList::add);
     * // Result: ShortList[100, 200, 300]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; memory use is determined by the supplied result container.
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
     *         {@link #collect(Supplier, ObjShortConsumer, BiConsumer)} with an explicit combiner.
     * @see #collect(Supplier, ObjShortConsumer, BiConsumer)
     * @see Stream#collect(Supplier, BiConsumer)
     * @see Stream#collect(Supplier, BiConsumer, BiConsumer)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <R> R collect(Supplier<R> supplier, ObjShortConsumer<? super R> accumulator)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Applies {@code action} to each element.
     *
     * <p>Parallel workers can invoke the action concurrently and in any order.
     * The action must coordinate access to any shared mutable state.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream.of((short)1, (short)2, (short)3, (short)4, (short)5)
     *     .forEach(System.out::println);
     * // prints: 1, 2, 3, 4, 5 (each on a new line)
     *
     * // Empty stream - no action performed
     * ShortStream.empty().forEach(System.out::println);   // prints nothing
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
    public abstract <E extends Exception> void forEach(final Throwables.ShortConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E;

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
     * ShortStream.of((short)100, (short)200, (short)300)
     *     .forEachIndexed((index, value) ->
     *         System.out.println("Element at index " + index + ": " + value));
     * // prints:
     * // Element at index 0: 100
     * // Element at index 1: 200
     * // Element at index 2: 300
     *
     * // Empty stream - no action performed
     * ShortStream.empty().forEachIndexed((index, value) -> System.out.println(index));   // prints nothing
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
    public abstract <E extends Exception> void forEachIndexed(Throwables.IntShortConsumer<E> action)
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
     * boolean hasLarge = ShortStream.of((short)5, (short)12, (short)8)
     *                               .anyMatch(n -> n > 10);   // returns true
     *
     * // Check if any element is negative
     * boolean hasNegative = ShortStream.of((short)1, (short)2, (short)3)
     *                                  .anyMatch(n -> n < 0);   // returns false
     *
     * // Check if any element is even
     * boolean hasEven = ShortStream.of((short)1, (short)3, (short)5, (short)6)
     *                              .anyMatch(n -> n % 2 == 0);   // returns true (short-circuits at 6)
     *
     * // Empty stream always returns false
     * boolean empty = ShortStream.empty()
     *                            .anyMatch(n -> n > 0);   // returns false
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
    public abstract <E extends Exception> boolean anyMatch(final Throwables.ShortPredicate<E> predicate)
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
     * boolean allPositive = ShortStream.of((short)1, (short)2, (short)3)
     *                                  .allMatch(n -> n > 0);   // returns true
     *
     * // Check if all elements are even
     * boolean allEven = ShortStream.of((short)2, (short)4, (short)5, (short)6)
     *                              .allMatch(n -> n % 2 == 0);   // returns false (short-circuits at 5)
     *
     * // Check if all elements are within range
     * boolean allInRange = ShortStream.of((short)10, (short)15, (short)20)
     *                                 .allMatch(n -> n >= 10 && n <= 20);   // returns true
     *
     * // Empty stream always returns true
     * boolean empty = ShortStream.empty()
     *                            .allMatch(n -> n > 100);   // returns true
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
    public abstract <E extends Exception> boolean allMatch(final Throwables.ShortPredicate<E> predicate)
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
     * boolean noNegative = ShortStream.of((short)1, (short)2, (short)3)
     *                                 .noneMatch(n -> n < 0);   // returns true
     *
     * // Check if no elements are greater than 100
     * boolean noneAbove100 = ShortStream.of((short)10, (short)20, (short)150)
     *                                   .noneMatch(n -> n > 100);   // returns false (short-circuits at 150)
     *
     * // Check if no elements are even
     * boolean noEven = ShortStream.of((short)1, (short)3, (short)5, (short)7)
     *                             .noneMatch(n -> n % 2 == 0);   // returns true
     *
     * // Empty stream always returns true
     * boolean empty = ShortStream.empty()
     *                            .noneMatch(n -> n > 0);   // returns true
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
    public abstract <E extends Exception> boolean noneMatch(final Throwables.ShortPredicate<E> predicate)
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
     * OptionalShort first = ShortStream.of((short) 1, (short) 2, (short) 3).findFirst();  // returns OptionalShort.of((short) 1)
     * OptionalShort none = ShortStream.empty().findFirst();                               // returns OptionalShort.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return the first element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #first()
     * @see #findAny()
     * @see #findFirst(Throwables.ShortPredicate)
     * @see #findAny(Throwables.ShortPredicate)
     * @see #last()
     */
    @SequentialOnly
    @TerminalOp
    public OptionalShort findFirst() throws IllegalStateException {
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
     * OptionalShort any = ShortStream.of((short) 1, (short) 2, (short) 3).findAny();  // returns OptionalShort.of((short) 1)
     * OptionalShort none = ShortStream.empty().findAny();                             // returns OptionalShort.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return the first element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #first()
     * @see #findFirst()
     * @see #findFirst(Throwables.ShortPredicate)
     * @see #findAny(Throwables.ShortPredicate)
     * @see #last()
     */
    @SequentialOnly
    @TerminalOp
    public OptionalShort findAny() throws IllegalStateException {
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
     * OptionalShort firstEven = ShortStream.of((short) 1, (short) 3, (short) 4, (short) 6)
     *                                      .findFirst(x -> x % 2 == 0);   // returns OptionalShort.of((short) 4)
     * OptionalShort none = ShortStream.of((short) 1, (short) 3, (short) 5)
     *                                 .findFirst(x -> x % 2 == 0);   // returns OptionalShort.empty()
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
     * @see #findAny(Throwables.ShortPredicate)
     * @see #findLast(Throwables.ShortPredicate)
     * @see #findFirst()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalShort findFirst(final Throwables.ShortPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns a matching element, or an empty optional if no element matches.
     *
     * <p>A sequential search returns the first match. A parallel search can return any
     * match, so repeated searches over the same source may give different results.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalShort anyEven = ShortStream.of((short) 1, (short) 3, (short) 4, (short) 6)
     *                                    .findAny(x -> x % 2 == 0);   // returns a matching element, e.g. OptionalShort.of((short) 4)
     * OptionalShort none = ShortStream.of((short) 1, (short) 3, (short) 5)
     *                                 .findAny(x -> x % 2 == 0);   // returns OptionalShort.empty()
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
     * @see #findFirst(Throwables.ShortPredicate)
     * @see #findLast(Throwables.ShortPredicate)
     * @see #findAny()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalShort findAny(final Throwables.ShortPredicate<E> predicate)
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
     * OptionalShort lastEven = ShortStream.of((short) 1, (short) 3, (short) 4, (short) 6)
     *                                     .findLast(x -> x % 2 == 0);   // returns OptionalShort.of((short) 6)
     * OptionalShort none = ShortStream.of((short) 1, (short) 3, (short) 5)
     *                                 .findLast(x -> x % 2 == 0);   // returns OptionalShort.empty()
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
     * @see #findFirst(Throwables.ShortPredicate)
     * @see #findAny(Throwables.ShortPredicate)
     * @see #last()
     */
    @Beta
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalShort findLast(final Throwables.ShortPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns the minimum element, or an empty optional if the stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream.of((short) 5, (short) 2, (short) 8, (short) 1, (short) 9).min();                   // returns OptionalShort[1]
     *
     * ShortStream.empty().min();                                                                     // returns OptionalShort.empty()
     *
     * // Safe retrieval with default value
     * short minValue = ShortStream.of((short) 10, (short) 20, (short) 30).min().orElse((short) 0);   // returns 10
     *
     * // Single element stream
     * ShortStream.of((short) 42).min();                                                              // returns OptionalShort[42]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the minimum element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalShort min() throws IllegalStateException;

    /**
     * Returns the maximum element, or an empty optional if the stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream.of((short) 5, (short) 2, (short) 8, (short) 1, (short) 9).max();                   // returns OptionalShort[9]
     *
     * ShortStream.empty().max();                                                                     // returns OptionalShort.empty()
     *
     * // Safe retrieval with default value
     * short maxValue = ShortStream.of((short) 10, (short) 20, (short) 30).max().orElse((short) 0);   // returns 30
     *
     * // Single element stream
     * ShortStream.of((short) 42).max();                                                              // returns OptionalShort[42]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the maximum element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalShort max() throws IllegalStateException;

    /**
     * Returns the {@code k}th largest element, or an empty optional if the stream contains
     * fewer than {@code k} elements. The largest element has rank one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the 2nd largest element
     * ShortStream.of((short) 10, (short) 30, (short) 20, (short) 50, (short) 40).kthLargest(2);   // returns OptionalShort[40]
     *
     * // Find the largest element (same as max)
     * ShortStream.of((short) 5, (short) 2, (short) 8, (short) 1).kthLargest(1);   // returns OptionalShort[8]
     *
     * // When k exceeds stream size
     * ShortStream.of((short) 1, (short) 2, (short) 3).kthLargest(5);   // returns OptionalShort.empty()
     *
     * // kthLargest(1) on single element
     * ShortStream.of((short) 42).kthLargest(1);   // returns OptionalShort[42]
     *
     * // Non-positive k throws IllegalArgumentException
     * ShortStream.of((short) 1, (short) 2).kthLargest(0);   // throws IllegalArgumentException
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}.
     * A sorted source that supports direct positioning needs no buffer. Other iterators buffer up to {@code k} elements.
     * An unsorted iterator with {@code k > 512}, or a sorted iterator with {@code k > 131072}, may switch to a
     * fixed 256 KiB histogram after the first 4096 elements. An unsorted array may require a copy of all its elements.
     *
     * @param k the one-based rank in descending order
     * @return the {@code k}th largest element, or an empty optional if there are fewer than {@code k} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is not positive.
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalShort kthLargest(int k) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the sum of the elements as an {@code int}, or {@code 0} if the stream is empty.
     *
     * <p>Each {@code short} element is widened and accumulated in a {@code long} before the
     * total is returned as an {@code int}. If the accumulated total is outside the {@code int} range, an
     * {@code ArithmeticException} is thrown. That can happen with as few as 65,539 elements
     * ({@code ShortStream.repeat(Short.MAX_VALUE, 65539).sum()} throws, while 65,538 elements still give
     * {@code 2147483646}); use {@code summaryStatistics().getSum()}, which returns a {@code long}, when the
     * total can leave the {@code int} range. Returns {@code 0} if the stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int total = ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5).sum();   // returns 15
     *
     * ShortStream.empty().sum();                                                                 // returns 0
     *
     * // Sum of short array
     * short[] data = {100, 200, 300, 400};
     * int sum = ShortStream.of(data).sum();   // returns 1000
     *
     * // sum returns int, so the total can exceed the short range
     * ShortStream.range((short) 1, (short) 1001).sum();   // returns 500500
     *
     * // but not the int range
     * ShortStream.repeat(Short.MAX_VALUE, 65539).sum();                         // throws ArithmeticException
     * ShortStream.repeat(Short.MAX_VALUE, 65539).summaryStatistics().getSum();  // returns 2147516413L
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the sum of the elements, or zero if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the sum is outside the {@code int} range
     * @see #summaryStatistics()
     */
    @SequentialOnly
    @TerminalOp
    public abstract int sum() throws IllegalStateException, ArithmeticException;

    /**
     * Returns the arithmetic mean of the elements, or an empty optional if the stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5).average();   // returns OptionalDouble[3.0]
     *
     * ShortStream.of((short) 100, (short) 200, (short) 300).average();                   // returns OptionalDouble[200.0]
     *
     * ShortStream.empty().average();                                                     // returns OptionalDouble.empty()
     *
     * // Safe retrieval with default value
     * double avg = ShortStream.of((short) 1000, (short) 500).average().orElse(0.0);      // returns 750.0
     *
     * // Single element stream
     * ShortStream.of((short) 42).average();                                              // returns OptionalDouble[42.0]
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
     * ShortSummaryStatistics stats = ShortStream.of((short) 10, (short) 20, (short) 30, (short) 40, (short) 50).summaryStatistics();
     * System.out.println("Count: " + stats.getCount());      // prints Count: 5
     * System.out.println("Sum: " + stats.getSum());          // prints Sum: 150
     * System.out.println("Min: " + stats.getMin());          // prints Min: 10
     * System.out.println("Max: " + stats.getMax());          // prints Max: 50
     * System.out.println("Average: " + stats.getAverage());  // prints Average: 30.0
     *
     * // Empty stream statistics
     * ShortSummaryStatistics emptyStats = ShortStream.empty().summaryStatistics();
     * emptyStats.getCount();   // returns 0
     * }</pre>
     *
     * <p>For a direct {@link #repeat(short, long)} source, this operation computes the statistics
     * from the remaining values in constant time. After a reversal, rotation or sort,
     * each remaining arithmetic run contributes its endpoints and length. The running sum must fit in a signed {@code long}.</p>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the summary statistics for the elements
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the running count or sum exceeds the range of a {@code long}
     */
    @SequentialOnly
    @TerminalOp
    public abstract ShortSummaryStatistics summaryStatistics() throws IllegalStateException;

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
     * Pair<ShortSummaryStatistics, Optional<Map<Percentage, Short>>> result =
     *     ShortStream.of((short) 10, (short) 20, (short) 30, (short) 40, (short) 50).summaryStatisticsAndPercentiles();
     * ShortSummaryStatistics stats = result.left();
     * Optional<Map<Percentage, Short>> percentiles = result.right();
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; may buffer all elements in memory.
     *
     * @return a pair of summary statistics and an optional map from each {@link Percentage} to its value
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the running count or sum exceeds the range of a {@code long}
     */
    @ParallelSupported
    @TerminalOp
    public abstract Pair<ShortSummaryStatistics, Optional<Map<Percentage, Short>>> summaryStatisticsAndPercentiles() throws IllegalStateException;

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p>This is an intermediate operation. The merge itself pulls elements sequentially, while preserving parallel mode if this stream is parallel.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream.of((short)1, (short)3, (short)5)
     *     .mergeWith(ShortStream.of((short)2, (short)4, (short)6), (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6]
     *
     * // Merging with empty stream returns original
     * ShortStream.of((short)1, (short)2)
     *     .mergeWith(ShortStream.empty(), (a, b) -> MergeResult.TAKE_FIRST)
     *     .toArray();   // returns [1, 2]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; merge step is sequential, while preserving parallel mode if this stream is parallel; does not buffer elements in memory.
     *
     * @param b the stream to merge with ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return the merged stream
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract ShortStream mergeWith(final ShortStream b, final ShortBiFunction<MergeResult> nextSelector)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream.of((short)1, (short)2, (short)3)
     *            .zipWith(ShortStream.of((short)10, (short)20, (short)30, (short)40),
     *                     (a, b) -> (short)(a + b))
     *            .toArray();   // returns [11, 22, 33]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the ShortStream to be combined with the current ShortStream. Must be {@code non-null}. Will be closed along with this stream.
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     * @see #zipWith(ShortStream, short, short, ShortBinaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ShortStream zipWith(ShortStream b, ShortBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p>The resulting stream will have the length of the shortest of the three streams.
     * If any stream is longer, its remaining elements are ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream.of((short)1, (short)2, (short)3)
     *            .zipWith(ShortStream.of((short)10, (short)20), ShortStream.of((short)100, (short)200),
     *                     (a, b, c) -> (short)(a + b + c))
     *            .toArray();   // returns [111, 222]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the second ShortStream to be combined with the current ShortStream. Will be closed along with this ShortStream.
     * @param c the third ShortStream to be combined with the current ShortStream. Will be closed along with this ShortStream.
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     * @see #zipWith(ShortStream, ShortStream, short, short, short, ShortTernaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ShortStream zipWith(ShortStream b, ShortStream c, ShortTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream.of((short)1, (short)2, (short)3)
     *            .zipWith(ShortStream.of((short)10), (short)0, (short)0, (a, b) -> (short)(a + b))
     *            .toArray();   // returns [11, 2, 3]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the ShortStream to be combined with the current ShortStream. Will be closed along with this ShortStream.
     * @param valueForNoneA the default value after this stream is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ShortStream zipWith(ShortStream b, short valueForNoneA, short valueForNoneB, ShortBinaryOperator zipFunction)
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
     * ShortStream.of((short)1, (short)2, (short)3)
     *            .zipWith(ShortStream.of((short)10), ShortStream.of((short)100),
     *                     (short)0, (short)0, (short)0,
     *                     (a, b, c) -> (short)(a + b + c))
     *            .toArray();   // returns [111, 2, 3]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the second ShortStream to be combined with the current ShortStream. Will be closed along with this ShortStream.
     * @param c the third ShortStream to be combined with the current ShortStream. Will be closed along with this ShortStream.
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
    public abstract ShortStream zipWith(ShortStream b, ShortStream c, short valueForNoneA, short valueForNoneB, short valueForNoneC,
            ShortTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream in which each {@code short} value is converted to {@code int}.
     * The conversion preserves the sign of each value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream.of((short)1, (short)2, (short)3).asIntStream().toArray();   // returns [1, 2, 3]
     *
     * // Negative values are sign-extended
     * ShortStream.of((short)-1, (short)0, (short)32767).asIntStream().toArray();   // returns [-1, 0, 32767]
     *
     * // Empty stream returns empty IntStream
     * ShortStream.empty().asIntStream().toArray();   // returns []
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a stream of the converted {@code int} values
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream asIntStream() throws IllegalStateException;

    /**
     * Returns a stream in which each {@code short} value is boxed as a {@link Short}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert primitive short stream to Stream<Short>
     * Stream<Short> boxed = ShortStream.of((short)1, (short)2, (short)3)
     *                                  .boxed();
     * // Result: Stream<Short> containing [1, 2, 3]
     *
     * // Collect to List<Short>
     * List<Short> list = ShortStream.of((short)10, (short)20, (short)30)
     *                               .boxed()
     *                               .collect(Collectors.toList());
     * // Result: [10, 20, 30]
     *
     * // Use Stream operations requiring Object types
     * Map<Short, String> map = ShortStream.of((short)1, (short)2, (short)3)
     *                                     .boxed()
     *                                     .collect(Collectors.toMap(
     *                                         n -> n,
     *                                         n -> "Value: " + n));
     * // Result: {1="Value: 1", 2="Value: 2", 3="Value: 3"}
     *
     * // Chain with other Stream operations
     * Optional<Short> max = ShortStream.of((short)5, (short)2, (short)8, (short)1)
     *                                  .boxed()
     *                                  .max(Short::compare);
     * // Result: Optional[8]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a stream of the boxed values
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<Short> boxed() throws IllegalStateException;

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
     * try (ShortStream stream = ShortStream.of((short) 1, (short) 2, (short) 3)) {
     *     ShortIterator iter = stream.iterator();
     *
     *     while (iter.hasNext()) {
     *         short value = iter.nextShort();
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
    public ShortIterator iterator() throws IllegalStateException {
        assertNotClosed();

        warnIfCloseHandlers();

        return iteratorEx();
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    abstract ShortIteratorEx iteratorEx() throws IllegalStateException;

    // Internal traversal must not mark a private cycle as retained. Preserve acquisition
    // hooks on custom streams and leave any previously exposed cursor marked.
    final ShortIteratorEx iteratorForPipeline() {
        if (getClass() == IteratorShortStream.class || this instanceof ParallelIteratorShortStream) {
            assertNotClosed();
            return ((IteratorShortStream) this).elements;
        }
        return iteratorEx();
    }

    /**
     * Returns an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use as a default value
     * short[] data = { 1, 2, 3 };
     * ShortStream numbers = data.length > 0 ? ShortStream.of(data) : ShortStream.empty();
     *
     * // Terminal operations on empty stream
     * ShortStream.empty().count();    // returns 0
     * ShortStream.empty().sum();      // returns 0
     * ShortStream.empty().min();      // returns OptionalShort.empty()
     * ShortStream.empty().max();      // returns OptionalShort.empty()
     * ShortStream.empty().average();  // returns OptionalDouble.empty()
     *
     * // Intermediate operations return empty stream
     * ShortStream.empty()
     *     .filter(x -> x > 10)
     *     .map(x -> (short) (x * 2))
     *     .toArray();   // returns empty array: []
     *
     * // Combining with a non-empty stream
     * ShortStream.concat(ShortStream.empty(), ShortStream.of(data)).toArray();   // returns [1, 2, 3]
     *
     * // Predicate operations always return true/false for empty streams
     * ShortStream.empty().allMatch(x -> x > 0);   // returns true (vacuously true)
     * ShortStream.empty().anyMatch(x -> x > 0);   // returns false
     * ShortStream.empty().noneMatch(x -> x > 0);  // returns true
     * }</pre>
     *
     * @return an empty stream
     * @see #of(short...)
     * @see #ofNullable(Short)
     */
    public static ShortStream empty() {
        return new ArrayShortStream(N.EMPTY_SHORT_ARRAY, true, null);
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
     * ShortStream stream = ShortStream.defer(() -> {
     *     System.out.println("Stream created!");   // prints when stream is consumed
     *     return ShortStream.range((short) 1, (short) 10);
     * });
     * // Stream not yet created here (closing it now would not create it either)
     * stream.forEach(System.out::println);   // "Stream created!" is printed, then numbers 1-9
     *
     * // Conditional stream creation
     * boolean includeValues = true;
     * ShortStream conditional = ShortStream.defer(() -> {
     *     if (includeValues) {
     *         return ShortStream.of((short) 1, (short) 2, (short) 3);
     *     } else {
     *         return ShortStream.empty();
     *     }
     * });
     * }</pre>
     *
     * @param supplier the supplier of the input stream
     * @return a sequential stream that obtains its input on demand
     * @throws IllegalArgumentException if {@code supplier} is {@code null}
     * @see Stream#defer(Supplier)
     */
    public static ShortStream defer(final Supplier<? extends ShortStream> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        // deep review 2026-11-30 (round 6, primitive defer): as Stream.defer (round 5, S-11) - the close handler never
        // invokes the supplier. Closing an untraversed deferred stream (close(), or an ordinary limit(0).toArray()) used
        // to call the supplier only to close what it returned, and a failing supplier made close() throw.
        final DeferredSupplier<ShortStream> deferred = deferredSupplier(supplier);

        final ShortIteratorEx.DeferredIterator iter = ShortIteratorEx.deferEx(() -> {
            final ShortStream source = deferred.get(); // null also when the deferred stream is already closed

            return source == null ? ShortIteratorEx.empty() : source.iteratorEx();
        });

        // deep review 2026-11-30 (round 6, primitive defer): as Stream.defer (round 5, S-12) - the handler also stops the
        // iterator, first, so that it is stopped even if closing the supplied stream fails. An iterator obtained before
        // close() went on delivering the elements of the closed supplied stream (or, first asked after the close, failed
        // with IllegalStateException); it now reports no further elements. Run-once: a derived stage reaches the handler
        // both through its inherited handlers and through the deferred stream's own close().
        final ShortStream result = ShortStream.of(iter).onClose(deferred.closeHandler(iter));

        deferred.setDeferredStream(result);

        return result;
    }

    /**
     * Returns a stream containing the unboxed value of {@code e}, or an empty stream if {@code e} is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // With non-null value
     * ShortStream.ofNullable((short) 42)
     *     .forEach(System.out::println);   // prints: 42
     *
     * // With null value
     * ShortStream.ofNullable(null)
     *     .forEach(System.out::println);   // prints nothing (empty stream)
     *
     * // Useful for optional values
     * Short value = Map.of("a", (short) 1).get("b");
     * long count = ShortStream.ofNullable(value).count();  // 0 if null, 1 if non-null
     *
     * // Non-null Short boxing
     * ShortStream.ofNullable(Short.valueOf((short) 5))
     *     .toArray();   // returns [5]
     * }</pre>
     *
     * @param e the element to include, or {@code null} for an empty stream
     * @return a stream containing zero or one element
     */
    public static ShortStream ofNullable(final Short e) {
        return e == null ? empty() : of(e);
    }

    /**
     * Returns a stream over the array in index order.
     * A {@code null} or empty array produces an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from varargs
     * ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5)
     *     .sum();   // returns 15
     *
     * // Create stream from array
     * short[] numbers = {10, 20, 30};
     * ShortStream.of(numbers)
     *     .average();   // returns OptionalDouble[20.0]
     *
     * // Empty array returns empty stream
     * ShortStream.of()
     *     .count();   // returns 0
     *
     * // Single element stream
     * ShortStream.of((short) 42).findFirst();   // returns OptionalShort[42]
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @return a stream of the values in the array
     */
    public static ShortStream of(final short... a) {
        return N.isEmpty(a) ? empty() : new ArrayShortStream(a);
    }

    /**
     * Returns a stream over the specified array range, from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). A {@code null} array has length zero.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] numbers = {10, 20, 30, 40, 50};
     *
     * // Get elements from index 1 to 3 (exclusive)
     * ShortStream.of(numbers, 1, 3)
     *     .toArray();   // returns [20, 30]
     *
     * // Get first three elements
     * ShortStream.of(numbers, 0, 3)
     *     .sum();   // returns 60
     *
     * // Get last two elements
     * ShortStream.of(numbers, 3, 5)
     *     .toArray();   // returns [40, 50]
     *
     * // Empty range returns empty stream
     * ShortStream.of(numbers, 2, 2).count();   // returns 0
     *
     * // Throws IndexOutOfBoundsException for invalid range
     * ShortStream.of(numbers, -1, 3);   // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @param fromIndex the inclusive start index
     * @param toIndex the exclusive end index
     * @return a stream of the values in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex} exceeds the array length, or {@code fromIndex > toIndex}
     */
    public static ShortStream of(final short[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : new ArrayShortStream(a, fromIndex, toIndex);
    }

    /**
     * Returns a stream over the array in index order.
     * A {@code null} or empty array produces an empty stream.
     * Each {@code null} element contributes {@code 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from boxed Short array
     * Short[] boxed = {Short.valueOf((short) 1), Short.valueOf((short) 2), Short.valueOf((short) 3)};
     * ShortStream.of(boxed)
     *     .sum();   // returns 6
     *
     * // Empty array returns empty stream
     * ShortStream.of(new Short[0]).count();   // returns 0
     *
     * // Null elements in the array are unboxed to (short) 0
     * Short[] withNull = {Short.valueOf((short) 10), null, Short.valueOf((short) 20)};
     * ShortStream.of(withNull).sum();   // returns 30
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @return a stream of the unboxed values in the array
     */
    public static ShortStream of(final Short[] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).mapToShort(FS.unbox());
    }

    /**
     * Returns a stream over the specified array range, from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). A {@code null} array has length zero.
     * Each {@code null} element contributes {@code 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Short[] boxed = {Short.valueOf((short) 10), Short.valueOf((short) 20),
     *                  Short.valueOf((short) 30), Short.valueOf((short) 40)};
     *
     * // Get elements from index 1 to 3
     * ShortStream.of(boxed, 1, 3)
     *     .toArray();   // returns [20, 30]
     *
     * // Get first two elements
     * ShortStream.of(boxed, 0, 2)
     *     .average();   // returns OptionalDouble[15.0]
     *
     * // Throws IndexOutOfBoundsException for invalid range
     * ShortStream.of(boxed, -1, 2);   // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @param fromIndex the inclusive start index
     * @param toIndex the exclusive end index
     * @return a stream of the unboxed values in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex} exceeds the array length, or {@code fromIndex > toIndex}
     */
    public static ShortStream of(final Short[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : Stream.of(a, fromIndex, toIndex).mapToShort(FS.unbox());
    }

    /**
     * Returns a stream over the collection in iteration order.
     * A {@code null} or empty collection produces an empty stream.
     * Each {@code null} element contributes {@code 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from List
     * List<Short> list = Arrays.asList((short) 1, (short) 2, (short) 3);
     * ShortStream.of(list)
     *     .sum();   // returns 6
     *
     * // Create stream from Set
     * Set<Short> set = new HashSet<>(Arrays.asList((short) 10, (short) 20, (short) 30));
     * ShortStream.of(set)
     *     .average();   // returns OptionalDouble[20.0]
     *
     * // Null collection returns empty stream
     * ShortStream.of((Collection<Short>) null).count();   // returns 0
     * }</pre>
     *
     * @param c the source collection, which may be {@code null}
     * @return a stream of the unboxed values in the collection
     */
    public static ShortStream of(final Collection<? extends Short> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        final List<?> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            final Object value = copies.getFirst();
            if (value == null || value instanceof Short) {
                return repeat(value == null ? (short) 0 : (Short) value, copies.size());
            }
        }

        return Stream.of(ObjIteratorEx.ofCollectionIterator(c)).mapToShort(FS.unbox());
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * ShortIterator iterator = list.iterator();
     * ShortStream.of(iterator)
     *     .sum();   // returns 6
     *
     * // Null iterator returns empty stream
     * ShortStream.of((ShortIterator) null)
     *     .count();   // returns 0
     * }</pre>
     *
     * @param iterator the source iterator, which may be {@code null}
     * @return a stream over the remaining elements
     */
    public static ShortStream of(final ShortIterator iterator) {
        return iterator == null ? empty() : new IteratorShortStream(iterator);
    }

    /**
     * Returns a stream over the remaining values of {@code buf}, from its current
     * position (inclusive) to its limit (exclusive). A {@code null} buffer produces an empty stream.
     *
     * <p>The window {@code [position, limit)} is fixed when this method is called. The elements are read from the
     * buffer when the stream is traversed (directly from its backing array when {@link ShortBuffer#hasArray()} is
     * {@code true}, otherwise by absolute {@code get(int)} on a {@link ShortBuffer#duplicate() duplicate} taken when this
     * method is called), so the stream is a live view of that window: a write to the buffer is seen by elements not
     * yet read. This method never changes the buffer's position or limit, and changing them afterwards (for example
     * with {@code limit(n)}, {@code flip()} or {@code clear()}) does not affect the stream, so the buffer remains
     * usable right away. For a buffer without an accessible backing array, exhaustion or stream closure
     * releases the stream's reference to the duplicate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create buffer and stream from it
     * ShortBuffer buffer = ShortBuffer.wrap(new short[]{(short) 1, (short) 2, (short) 3});
     * ShortStream.of(buffer)
     *     .sum();   // returns 6
     *
     * // Stream respects buffer position
     * buffer.position(1);   // leaves out first element
     * ShortStream.of(buffer)
     *     .toArray();   // returns [2, 3]
     *
     * // Null buffer returns empty stream
     * ShortStream.of((ShortBuffer) null)
     *     .count();   // returns 0
     *
     * // Empty buffer returns empty stream
     * ShortStream.of(ShortBuffer.allocate(0)).count();   // returns 0
     * }</pre>
     *
     * @param buf the source buffer, which may be {@code null}
     * @return a stream over the remaining values in the buffer
     */
    public static ShortStream of(final ShortBuffer buf) {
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
            return IntStream.empty().mapToShort(i -> (short) 0);
        }

        // Read through a duplicate taken now: it shares the content (so the stream stays a live view) but has its own
        // position and limit, so a later limit(n)/flip()/clear() on the caller's buffer cannot shrink the window under
        // the stream - get(int) checks the CURRENT limit and would throw mid-traversal. The array path above is immune.
        final BufferWindow<ShortBuffer> window = new BufferWindow<>(buf.duplicate());

        return new IteratorShortStream(new ShortIteratorEx() {
            @Override
            public boolean hasNext() {
                return window.view() != null;
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                final short result = window.current().get(window.position());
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
            public short[] toArray() {
                final ShortBuffer current = window.view();
                if (current == null) {
                    return N.EMPTY_SHORT_ARRAY;
                }

                final short[] result = new short[current.limit() - window.position()];
                current.get(window.position(), result);
                window.run();
                return result;
            }

            @Override
            public ShortList toList() {
                return ShortList.of(toArray());
            }

            @Override
            public void closeResource() {
                window.run();
            }
        }, mergeCloseHandlers(window, null));
    }

    private static final Function<short[][], ShortStream> flattMapper = ShortStream::flatten;

    /**
     * Returns a stream of the array elements in row order.
     * A {@code null} array produces an empty stream. Null rows are treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Flatten 2D array
     * short[][] matrix = {{1, 2, 3}, {4, 5}, {6, 7, 8, 9}};
     * ShortStream.flatten(matrix)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9]
     *
     * // Sum all elements
     * ShortStream.flatten(matrix)
     *     .sum();   // returns 45
     *
     * // Empty or null arrays
     * ShortStream.flatten(new short[0][])
     *     .count();   // returns 0
     * }</pre>
     *
     * @param a the two-dimensional array to flatten
     * @return a stream of the flattened elements
     */
    public static ShortStream flatten(final short[][] a) {
        return concat(a);
    }

    /**
     * Returns a stream of the array elements in row order or column order.
     * Skips missing positions in shorter rows.
     * A {@code null} array produces an empty stream. Null rows are treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[][] matrix = {
     *     {1, 2, 3},
     *     {4, 5, 6},
     *     {7, 8, 9}
     * };
     *
     * // Read horizontally (row by row)
     * ShortStream.flatten(matrix, false)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9]
     *
     * // Read vertically (column by column)
     * ShortStream.flatten(matrix, true)
     *     .toArray();   // returns [1, 4, 7, 2, 5, 8, 3, 6, 9]
     *
     * // Jagged array (different row lengths) read vertically
     * short[][] jagged = {{1, 2, 3}, {4, 5}, {6}};
     * ShortStream.flatten(jagged, true)
     *     .toArray();   // returns [1, 4, 6, 2, 5, 3]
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
    public static ShortStream flatten(final short[][] a, final boolean vertically) {
        if (!vertically) {
            return concat(a);
        } else if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            return of(a[0]);
        }

        final VerticalCursor<short[]> cursor = new VerticalCursor<>(a);
        if (!cursor.hasNext()) {
            return empty();
        }

        return of(new ShortIteratorEx() {
            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            @Override
            public short nextShort() {
                final short[] row = cursor.nextRow();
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
            public ShortList toList() {
                if (!cursor.hasNext()) {
                    return new ShortList();
                }

                final short[] result = new short[checkedArraySize(cursor.remaining)];
                for (int i = 0; i < result.length; i++) {
                    result[i] = nextShort();
                }
                cursor.count();
                return ShortList.of(result);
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
     * // Jagged array with alignment value
     * short[][] jagged = {{1, 2, 3}, {4, 5}, {6}};
     *
     * // Read horizontally with 0 padding
     * ShortStream.flatten(jagged, (short) 0, false)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 0, 6, 0, 0]
     *
     * // Read vertically with -1 padding
     * ShortStream.flatten(jagged, (short) -1, true)
     *     .toArray();   // returns [1, 4, 6, 2, 5, -1, 3, -1, -1]
     *
     * // Use alignment to create rectangular matrix
     * short[][] uneven = {{10, 20}, {30, 40, 50, 60}};
     * ShortStream.flatten(uneven, (short) 99, false)
     *     .toArray();   // returns [10, 20, 99, 99, 30, 40, 50, 60]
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
    public static ShortStream flatten(final short[][] a, final short valueForAlignment, final boolean vertically) {
        if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            // Sized from the rows at this call, like the vertical walk: a single row is taken here, as is.
            return of(a[0]);
        }

        final PaddedCursor<short[]> cursor = new PaddedCursor<>(a, vertically);
        if (!cursor.hasNext()) {
            return empty();
        }

        return of(new ShortIteratorEx() {
            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            @Override
            public short nextShort() {
                final short[] row = cursor.nextRow();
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
            public ShortList toList() {
                if (!cursor.hasNext()) {
                    return new ShortList();
                }

                final short[] result = new short[checkedArraySize(cursor.remaining)];
                if (!vertically) {
                    cursor.copyRows(result, valueForAlignment == 0 ? null : (from, to) -> Arrays.fill(result, from, to, valueForAlignment));
                } else {
                    for (int i = 0; i < result.length; i++) {
                        result[i] = nextShort();
                    }
                }
                cursor.count();
                return ShortList.of(result);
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
     * short[][][] cube = {
     *     {{1, 2}, {3, 4}},
     *     {{5, 6}, {7, 8}}
     * };
     * ShortStream.flatten(cube)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8]
     *
     * // Sum all elements in 3D array
     * ShortStream.flatten(cube)
     *     .sum();   // returns 36
     * }</pre>
     *
     * @param a the three-dimensional array to flatten
     * @return a stream of the flattened elements
     */
    public static ShortStream flatten(final short[][][] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).flatMapToShort(flattMapper);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code 1}.
     * The stream stops before {@code endExclusive}.
     * The stream is empty if {@code startInclusive >= endExclusive}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate range from 1 to 10 (exclusive)
     * ShortStream.range((short) 1, (short) 10)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9]
     *
     * // Sum of numbers 1 to 100
     * ShortStream.range((short) 1, (short) 101)
     *     .sum();   // returns 5050
     *
     * // Empty range (start >= end)
     * ShortStream.range((short) 10, (short) 5)
     *     .count();   // returns 0
     *
     * // Single element not included (start == end)
     * ShortStream.range((short) 5, (short) 5).count();   // returns 0
     * }</pre>
     *
     * <p>This range is already sorted. Direct calls to {@link #sum()}, {@link #average()},
     * {@link #summaryStatistics()} and {@link #kthLargest(int)} take constant time.
     *
     * @param startInclusive the first value of a nonempty range
     * @param endExclusive the exclusive end of the range
     * @return a stream of values in the specified range
     */
    public static ShortStream range(final short startInclusive, final short endExclusive) {
        return range(startInclusive, endExclusive, (short) 1);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code by}.
     * The stream stops before {@code endExclusive}.
     * A step pointing away from the end produces an empty stream.
     * Equal bounds produce an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Even numbers from 0 to 10
     * ShortStream.range((short) 0, (short) 10, (short) 2)
     *     .toArray();   // returns [0, 2, 4, 6, 8]
     *
     * // Countdown from 10 to 0 (exclusive)
     * ShortStream.range((short) 10, (short) 0, (short) -2)
     *     .toArray();   // returns [10, 8, 6, 4, 2]
     *
     * // Step of 5
     * ShortStream.range((short) 0, (short) 20, (short) 5)
     *     .toArray();   // returns [0, 5, 10, 15]
     *
     * // Zero step throws IllegalArgumentException
     * ShortStream.range((short) 1, (short) 10, (short) 0);   // throws IllegalArgumentException
     * }</pre>
     *
     * <p>An ascending range is already sorted. Direct calls to {@link #sum()}, {@link #average()},
     * {@link #summaryStatistics()} and {@link #kthLargest(int)} take constant time in either direction.
     *
     * @param startInclusive the first value of a nonempty range
     * @param endExclusive the exclusive end of the range
     * @param by the nonzero step between successive values, positive for ascending ranges and negative for descending ranges
     * @return a stream of values in the specified range
     * @throws IllegalArgumentException if {@code by} is zero
     */
    public static ShortStream range(final short startInclusive, final short endExclusive, final short by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("'by' cannot be zero");
        }

        if (endExclusive == startInclusive || (endExclusive > startInclusive) != (by > 0)) {
            return empty();
        }

        final int span = endExclusive - startInclusive;
        final int count = span / by + (span % by == 0 ? 0 : 1);
        return new IteratorShortStream(new RangeIterator(startInclusive, by, count), by > 0, null);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code 1}.
     * The stream includes {@code endInclusive} if a step lands on it.
     * The stream is empty if {@code startInclusive > endInclusive}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate range from 1 to 10 (inclusive)
     * ShortStream.rangeClosed((short) 1, (short) 10)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9, 10]
     *
     * // Sum of numbers 1 to 100 (inclusive)
     * ShortStream.rangeClosed((short) 1, (short) 100)
     *     .sum();   // returns 5050
     *
     * // Single element range
     * ShortStream.rangeClosed((short) 5, (short) 5)
     *     .toArray();   // returns [5]
     *
     * // Empty range (start > end)
     * ShortStream.rangeClosed((short) 10, (short) 5).count();   // returns 0
     * }</pre>
     *
     * <p>This range is already sorted. Direct calls to {@link #sum()}, {@link #average()},
     * {@link #summaryStatistics()} and {@link #kthLargest(int)} take constant time.
     *
     * @param startInclusive the first value of a nonempty range
     * @param endInclusive the inclusive end of the range
     * @return a stream of values in the specified range
     */
    public static ShortStream rangeClosed(final short startInclusive, final short endInclusive) {
        return rangeClosed(startInclusive, endInclusive, (short) 1);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code by}.
     * The stream includes {@code endInclusive} if a step lands on it.
     * A step pointing away from the end produces an empty stream.
     * Equal bounds produce one element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Even numbers from 0 to 10 (inclusive)
     * ShortStream.rangeClosed((short) 0, (short) 10, (short) 2)
     *     .toArray();   // returns [0, 2, 4, 6, 8, 10]
     *
     * // Countdown from 10 to 0 (inclusive)
     * ShortStream.rangeClosed((short) 10, (short) 0, (short) -2)
     *     .toArray();   // returns [10, 8, 6, 4, 2, 0]
     *
     * // Step of 5 from 0 to 20 (inclusive)
     * ShortStream.rangeClosed((short) 0, (short) 20, (short) 5)
     *     .toArray();   // returns [0, 5, 10, 15, 20]
     *
     * // The end value is included only when a whole number of steps reaches it
     * ShortStream.rangeClosed((short) 0, (short) 10, (short) 3)
     *     .toArray();   // returns [0, 3, 6, 9]
     *
     * // Zero step throws IllegalArgumentException
     * ShortStream.rangeClosed((short) 1, (short) 10, (short) 0);   // throws IllegalArgumentException
     * }</pre>
     *
     * <p>An ascending range is already sorted. Direct calls to {@link #sum()}, {@link #average()},
     * {@link #summaryStatistics()} and {@link #kthLargest(int)} take constant time in either direction.
     *
     * @param startInclusive the first value of a nonempty range
     * @param endInclusive the inclusive end of the range
     * @param by the nonzero step between successive values, positive for ascending ranges and negative for descending ranges
     * @return a stream of values in the specified range
     * @throws IllegalArgumentException if {@code by} is zero
     */
    public static ShortStream rangeClosed(final short startInclusive, final short endInclusive, final short by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("'by' cannot be zero");
        }

        if (endInclusive == startInclusive) {
            return new ArrayShortStream(new short[] { startInclusive }, true, null); // one element: trivially sorted
        } else if ((endInclusive > startInclusive) != (by > 0)) {
            return empty();
        }

        final int count = (endInclusive - startInclusive) / by + 1;
        return new IteratorShortStream(new RangeIterator(startInclusive, by, count), by > 0, null);
    }

    // Only the direct range cursor qualifies. An intermediate operation may need to
    // invoke a user callback for each value even when the endpoints are known.
    static final class RangeIterator extends ShortIteratorEx implements PrimitiveSeries<Short> {
        private final int by;
        private int next;
        private int remaining;

        private RangeIterator(final int start, final int by, final int count) {
            next = start;
            this.by = by;
            remaining = count;
        }

        @Override
        public Short boxedAt(final long index) {
            return rawAt(index);
        }

        short rawAt(final long index) {
            return (short) (next + index * by);
        }

        @Override
        public boolean descending() {
            return by < 0;
        }

        @Override
        public void retainRank(final int rank, final boolean fromEnd) {
            if (remaining < rank) {
                remaining = 0;
            } else {
                next += (fromEnd ? remaining - rank : rank - 1) * by;
                remaining = 1;
            }
        }

        @Override
        public boolean hasNext() {
            return remaining > 0;
        }

        @Override
        public short nextShort() throws NoSuchElementException {
            if (remaining == 0) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final short value = (short) next;
            next += by;
            remaining--;
            return value;
        }

        @Override
        long remainingForCount() {
            return remaining;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long n) {
            if (n >= remaining) {
                remaining = 0;
            } else if (n > 0) {
                // Only an in-range offset is multiplied, so the product fits in int.
                next += (int) n * by;
                remaining -= (int) n;
            }
        }

        @Override
        public long count() {
            final int size = remaining;
            remaining = 0;
            return size;
        }

        long drainSum() {
            // The arithmetic series uses the unread endpoints, even after a partial advance.
            final long size = count();
            return size * (2L * next + (size - 1) * by) / 2;
        }

        ShortSummaryStatistics drainStatistics() {
            if (remaining == 0) {
                return new ShortSummaryStatistics();
            }

            final int size = remaining;
            final short first = (short) next;
            final short last = (short) (next + (size - 1) * by);
            return new ShortSummaryStatistics(size, by > 0 ? first : last, by > 0 ? last : first, drainSum());
        }

        @Override
        public short[] toArray() {
            final short[] result = new short[remaining];
            int value = next;
            for (int i = 0; i < result.length; i++, value += by) {
                result[i] = (short) value;
            }

            remaining = 0;
            return result;
        }

        @Override
        public ShortList toList() {
            return remaining == 0 ? new ShortList() : ShortList.of(toArray());
        }
    }

    /**
     * Returns a stream containing {@code n} copies of {@code element}.
     * A count of zero produces an empty stream.
     *
     * <p>On the returned sequential stream, {@link #sum()} and {@link #average()} take constant time, even for large counts.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Repeat element 5 times
     * ShortStream.repeat((short) 42, 5)
     *     .toArray();   // returns [42, 42, 42, 42, 42]
     *
     * // Create array filled with zeros
     * ShortStream.repeat((short) 0, 10)
     *     .toArray();   // returns [0, 0, 0, 0, 0, 0, 0, 0, 0, 0]
     *
     * // Use in computation
     * ShortStream.repeat((short) 3, 100)
     *     .sum();   // returns 300
     *
     * // Zero count returns empty stream
     * ShortStream.repeat((short) 5, 0).count();   // returns 0
     *
     * // Negative count throws IllegalArgumentException
     * ShortStream.repeat((short) 5, -1);   // throws IllegalArgumentException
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
    public static ShortStream repeat(final short element, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return empty();
        } else if (n < 10) {
            return new ArrayShortStream(Array.repeat(element, (int) n), true, null);
        }

        class RepeatIterator extends ShortIteratorEx implements RepeatedIntegral, RepeatedPrimitive<Short> {
            private long cnt = n;

            @Override
            RepeatedPrimitive<Short> repeatedSource() {
                return this;
            }

            @Override
            public Short boxedAt(final long index) {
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
            public short nextShort() throws NoSuchElementException {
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
             * @throws IllegalStateException if the number of remaining elements exceeds {@code Integer.MAX_VALUE - 8} ({@code MAX_ARRAY_SIZE}).
             */
            @Override
            public short[] toArray() throws IllegalStateException {
                if (cnt == 0) {
                    return N.EMPTY_SHORT_ARRAY;
                }

                if (cnt > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + cnt);
                }

                final short[] result = new short[(int) cnt];

                if (element != 0) {
                    Arrays.fill(result, element);
                }

                cnt = 0;

                return result;
            }

            /**
             * @throws IllegalStateException if the number of remaining elements exceeds {@code Integer.MAX_VALUE - 8} ({@code MAX_ARRAY_SIZE}).
             */
            @Override
            public ShortList toList() throws IllegalStateException {
                // toArray() makes the MAX_ARRAY_SIZE check before allocating.
                return cnt <= 0 ? new ShortList() : ShortList.of(toArray());
            }
        }

        return new IteratorShortStream(new RepeatIterator(), true, null);
    }

    /**
     * Returns an infinite stream of uniformly distributed pseudorandom {@code short} values
     * over the full range of the type. The source uses {@link java.util.concurrent.ThreadLocalRandom}.
     *
     * <p><b>Source of randomness:</b> each value is drawn from
     * {@link java.util.concurrent.ThreadLocalRandom#current()} of the thread that pulls it, so the stream is fast
     * and does not contend across threads. The values are <b>not</b> cryptographically secure and cannot be
     * seeded; callers that need unpredictable values should use {@link java.security.SecureRandom} directly, and
     * callers that need a reproducible sequence can pass their own generator to {@link #generate(ShortSupplier)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate 10 random shorts
     * ShortStream.random()
     *     .limit(10)
     *     .toArray();   // returns 10 random shorts
     *
     * // Generate random shorts in a range
     * ShortStream.random()
     *     .map(s -> (short) Math.abs(s % 100))  // 0-99
     *     .limit(5)
     *     .toArray();   // returns 5 random shorts between 0 and 99
     *
     * // Generate until condition met
     * OptionalShort first = ShortStream.random()
     *     .filter(s -> s > 30000)
     *     .findFirst();   // returns first random short > 30000
     * }</pre>
     *
     * @return an infinite stream of pseudorandom {@code short} values
     */
    public static ShortStream random() {
        final int bound = Short.MAX_VALUE - Short.MIN_VALUE + 1;

        return generate(() -> (short) (ThreadLocalRandom.current().nextInt(bound) + Short.MIN_VALUE));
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
     * // Iterate with external counter
     * AtomicInteger counter = new AtomicInteger(0);
     * ShortStream.iterate(() -> counter.get() < 5,
     *                     () -> (short) counter.getAndIncrement())
     *     .toArray();   // returns [0, 1, 2, 3, 4]
     *
     * // Iterate from external source
     * Iterator<Short> source = Arrays.asList((short)10, (short)20, (short)30).iterator();
     * ShortStream.iterate(source::hasNext,
     *                     () -> source.next())
     *     .sum();   // returns 60
     * }</pre>
     *
     * @param hasNext a supplier that determines whether to produce another element
     * @param next the supplier of successive elements
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code next} is {@code null}.
     * @see Stream#iterate(BooleanSupplier, Supplier)
     */
    public static ShortStream iterate(final BooleanSupplier hasNext, final ShortSupplier next) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(next, cs.next);

        return of(ShortIterator.generate(hasNext, next));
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
     * // Generate sequence with external condition
     * AtomicBoolean condition = new AtomicBoolean(true);
     * ShortStream.iterate((short) 1, condition::get, s -> (short) (s * 2))
     *     .limit(5)
     *     .toArray();   // returns [1, 2, 4, 8, 16]
     *
     * // Arithmetic sequence with limit
     * AtomicInteger count = new AtomicInteger(0);
     * ShortStream.iterate((short) 1, () -> count.getAndIncrement() < 10, s -> (short) (s + 1))
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9, 10]
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext a supplier that determines whether to produce another element
     * @param f a function that computes the next candidate from the preceding value
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, BooleanSupplier, java.util.function.UnaryOperator)
     */
    public static ShortStream iterate(final short init, final BooleanSupplier hasNext, final ShortUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return of(ShortIterator.generate(hasNext, new ShortSupplier() {
            private short value = init;
            private boolean first = true;

            @Override
            public short getAsShort() {
                if (first) {
                    first = false;
                } else {
                    value = f.applyAsShort(value);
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
     * // Powers of 2 less than 1000
     * ShortStream.iterate((short) 1, s -> s < 1000, s -> (short) (s * 2))
     *     .toArray();   // returns [1, 2, 4, 8, 16, 32, 64, 128, 256, 512]
     *
     * // Countdown while positive
     * ShortStream.iterate((short) 10, s -> s > 0, s -> (short) (s - 1))
     *     .toArray();   // returns [10, 9, 8, 7, 6, 5, 4, 3, 2, 1]
     *
     * // Sequence with condition
     * ShortStream.iterate((short) 0, s -> s < 20, s -> (short) (s + 3))
     *     .toArray();   // returns [0, 3, 6, 9, 12, 15, 18]
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext a predicate that tests each candidate before it is emitted
     * @param f a function that computes the next candidate from the preceding value
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, java.util.function.Predicate, java.util.function.UnaryOperator)
     */
    public static ShortStream iterate(final short init, final ShortPredicate hasNext, final ShortUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        final class ConditionalIterator extends ShortIteratorEx {
            private ShortPredicate condition;
            private ShortUnaryOperator step;
            private short candidate;
            private byte state = UNTESTED;

            ConditionalIterator(final short seed, final ShortPredicate condition, final ShortUnaryOperator step) {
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
                        candidate = step.applyAsShort(candidate);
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
            public short nextShort() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return candidate;
            }
        }

        return new IteratorShortStream(new ConditionalIterator(init, hasNext, f));
    }

    /**
     * Returns an infinite stream starting with {@code init}. Each subsequent element is
     * the result of applying {@code f} to the preceding element.
     *
     * <p>Calling this iterator's {@code nextShort()} from {@code f} throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Infinite sequence of powers of 2
     * ShortStream.iterate((short) 1, s -> (short) (s * 2))
     *     .limit(10)
     *     .toArray();   // returns [1, 2, 4, 8, 16, 32, 64, 128, 256, 512]
     *
     * // Infinite sequence incrementing by 5
     * ShortStream.iterate((short) 0, s -> (short) (s + 5))
     *     .limit(5)
     *     .toArray();   // returns [0, 5, 10, 15, 20]
     *
     * // Natural numbers starting from 1
     * ShortStream.iterate((short) 1, s -> (short) (s + 1))
     *     .limit(20)
     *     .sum();   // returns 210 (sum of first 20 natural numbers)
     * }</pre>
     *
     * @param init the initial value
     * @param f a function that computes the next candidate from the preceding value
     * @return an infinite stream of the generated elements
     * @throws IllegalArgumentException if {@code f} is {@code null}
     * @see Stream#iterate(Object, java.util.function.UnaryOperator)
     */
    public static ShortStream iterate(final short init, final ShortUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(f, cs.f);

        return new IteratorShortStream(new ShortIteratorEx() {
            private short cur = init;
            // The seed is already available. Only later reads need a call to the step function.
            private byte state = BUFFERED;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public short nextShort() {
                if (state == UNBUFFERED) {
                    state = SELECTING;
                    try {
                        cur = f.applyAsShort(cur);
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
     * ShortStream.generate(() -> (short) 42)
     *     .limit(5)
     *     .toArray();   // returns [42, 42, 42, 42, 42]
     *
     * // Generate from counter
     * AtomicInteger counter = new AtomicInteger();
     * ShortStream.generate(() -> (short) counter.getAndIncrement())
     *     .limit(10)
     *     .toArray();   // returns [0, 1, 2, 3, 4, 5, 6, 7, 8, 9]
     *
     * // Generate random values
     * Random random = new Random();
     * ShortStream.generate(() -> (short) random.nextInt(100))
     *     .limit(5)
     *     .toArray();   // returns 5 random shorts between 0-99
     * }</pre>
     *
     * @param s the supplier of successive elements
     * @return an infinite stream of the supplied elements
     * @throws IllegalArgumentException if {@code s} is {@code null}
     * @see Stream#generate(Supplier)
     */
    public static ShortStream generate(final ShortSupplier s) throws IllegalArgumentException {
        N.checkArgNotNull(s, cs.s);

        return new IteratorShortStream(new ShortIteratorEx() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public short nextShort() {
                return s.getAsShort();
            }
        });
    }

    /**
     * Returns a stream that traverses the supplied arrays in order, one at a time.
     * The elements are concatenated in the order they appear in the input arrays.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] array1 = {1, 2, 3};
     * short[] array2 = {4, 5};
     * short[] array3 = {6, 7, 8, 9};
     *
     * ShortStream.concat(array1, array2, array3)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9]
     *
     * // Concatenate and sum
     * ShortStream.concat(array1, array2)
     *     .sum();   // returns 15
     *
     * // Empty varargs returns empty stream
     * ShortStream.concat(new short[0][0]).count();   // returns 0
     * }</pre>
     *
     * @param a the arrays of shorts to concatenate; may be {@code null} or empty, and {@code null} arrays are skipped.
     *        The arrays are not copied. Each row is selected when traversal reaches it.
     * @return a ShortStream containing all the shorts from the input arrays
     * @see Stream#concat(Object[][])
     */
    @SafeVarargs
    public static ShortStream concat(final short[]... a) {
        // No of(a[0]) shortcut for a single row (review 2026-11-26): rows are read when they are traversed, as in
        // r148, so a row replaced in the outer array before traversal is the one returned.
        if (N.isEmpty(a)) {
            return empty();
        }

        // A constructor argument avoids retaining the caller's outer array in a synthetic
        // field. Once the last row is selected, only that row is needed.
        final class Rows extends ShortIteratorEx {
            private short[][] rows;
            private short[] current;
            private int next;
            private int cursor;
            private int length;

            Rows(final short[][] rows) {
                this.rows = rows;
            }

            @Override
            public boolean hasNext() {
                return cursor < length || nextRow();
            }

            private boolean nextRow() {
                while (rows != null) {
                    final short[] row = rows[next++];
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
            public short nextShort() throws NoSuchElementException {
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
            public short[] toArray() {
                final long total = remainingCount();
                if (total > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + total);
                }

                final short[] result = total == 0 ? N.EMPTY_SHORT_ARRAY : new short[(int) total];
                int pos = length - cursor;

                if (pos > 0) {
                    System.arraycopy(current, cursor, result, 0, pos);
                }

                if (rows != null) {
                    for (int i = next; i < rows.length; i++) {
                        final short[] row = rows[i];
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
            public ShortList toList() {
                return ShortList.of(toArray());
            }
        }

        return of(new Rows(a));
    }

    /**
     * Returns a stream that traverses the supplied iterators in order, one at a time.
     * The elements are concatenated in the order they appear in the input iterators.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list1 = ShortList.of((short) 1, (short) 2);
     * ShortList list2 = ShortList.of((short) 3, (short) 4);
     *
     * ShortStream.concat(list1.iterator(), list2.iterator())
     *     .toArray();   // returns [1, 2, 3, 4]
     * }</pre>
     *
     * @param a the ShortIterators to concatenate; may be {@code null} or empty, and {@code null} iterators are skipped
     * @return a ShortStream containing all the shorts from the input iterators in order
     * @see Stream#concat(Iterator[])
     */
    @SafeVarargs
    public static ShortStream concat(final ShortIterator... a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        return concatIterators(Array.asList(a));
    }

    /**
     * Returns a stream that traverses the supplied streams in order, one at a time.
     * The elements are concatenated in the order they appear in the input streams.
     *
     * <p>The resulting stream will automatically close all input streams when it is closed.
     * As each input stream is exhausted during iteration, it is immediately closed before moving to the next stream
     * (the last one included). A failure thrown while closing an exhausted input
     * is thrown by the resulting stream's iteration, so a terminal operation ends there; a manual traversal that
     * catches it and continues goes on with the next input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream stream1 = ShortStream.of((short) 1, (short) 2);
     * ShortStream stream2 = ShortStream.of((short) 3, (short) 4);
     * ShortStream stream3 = ShortStream.of((short) 5);
     *
     * ShortStream.concat(stream1, stream2, stream3)
     *     .toArray();   // returns [1, 2, 3, 4, 5]
     *
     * // Concatenate ranges
     * ShortStream.concat(
     *     ShortStream.range((short) 1, (short) 4),
     *     ShortStream.range((short) 10, (short) 13)
     * ).toArray();   // returns [1, 2, 3, 10, 11, 12]
     * }</pre>
     *
     * @param a the ShortStreams to concatenate; may be {@code null} or empty, and {@code null} streams are treated as empty.
     *        An input is opened only when the traversal reaches it, so an input that is already closed is reported then,
     *        with an {@code IllegalStateException}, not by this method
     * @return a ShortStream containing all the shorts from the input streams in order
     * @see Stream#concat(Stream[])
     */
    @SafeVarargs
    public static ShortStream concat(final ShortStream... a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        return concat(Array.asList(a));
    }

    /**
     * Returns a stream that traverses the supplied arrays in order, one at a time.
     * The elements are concatenated in the order they appear in the input arrays.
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
     * List<short[]> arrays = Arrays.asList(
     *     new short[]{1, 2, 3},
     *     new short[]{4, 5},
     *     new short[]{6, 7, 8}
     * );
     *
     * ShortStream.concat(arrays)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8]
     *
     * ShortStream.concat(arrays)
     *     .sum();   // returns 36
     * }</pre>
     *
     * @param c the list of short arrays to concatenate; may be {@code null} or empty, and {@code null} arrays are skipped.
     * @return a ShortStream containing all the shorts from the input arrays
     * @see Stream#concat(Object[][])
     */
    @Beta
    public static ShortStream concat(final List<short[]> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        final List<?> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            final Object row = copies.getFirst();
            if (row == null) {
                return empty();
            }
            if (row instanceof short[] values) {
                if (values.length == 0) {
                    return empty();
                }

                return new IteratorShortStream(new ArrayShortStream.ArrayCycleIterator(values, 0, values.length, copies.size()));
            }
        }

        final ArrayChunks<short[]> chunks = new ArrayChunks<>(c, a -> a.length);

        return of(new ShortIteratorEx() {
            @Override
            public boolean hasNext() {
                return chunks.hasNext();
            }

            @Override
            public short nextShort() throws NoSuchElementException {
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
            public ShortList toList() {
                if (!chunks.hasNext()) {
                    return new ShortList();
                }

                final int size = chunks.stableSize();
                if (size >= 0) {
                    final short[] result = new short[size];
                    int offset = chunks.current.length - chunks.cursor;
                    System.arraycopy(chunks.current, chunks.cursor, result, 0, offset);
                    chunks.discardRow();

                    for (short[] next = chunks.nextRow(); next != null; next = chunks.nextRow()) {
                        if (next.length == 1) {
                            result[offset++] = next[0];
                        } else {
                            System.arraycopy(next, 0, result, offset, next.length);
                            offset += next.length;
                        }
                    }

                    return ShortList.of(result);
                }

                final ShortList values = ShortList.of(Arrays.copyOfRange(chunks.current, chunks.cursor, chunks.current.length));
                chunks.discardRow();

                for (short[] next = chunks.nextRow(); next != null; next = chunks.nextRow()) {
                    checkedArraySize((long) values.size() + next.length);
                    values.addAll(next);
                }

                return values;
            }
        });
    }

    /**
     * Returns a stream that traverses the supplied streams in order, one at a time.
     * The elements are concatenated in the order they appear in the input streams.
     * The resulting stream will automatically close all input streams when it is closed.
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
     * List<ShortStream> streams = Arrays.asList(
     *     ShortStream.of((short) 1, (short) 2),
     *     ShortStream.range((short) 10, (short) 13),
     *     ShortStream.of((short) 20)
     * );
     *
     * ShortStream.concat(streams)
     *     .toArray();   // returns [1, 2, 10, 11, 12, 20]
     *
     * // Use fresh source streams for a second terminal pipeline
     * ShortStream.concat(
     *         ShortStream.of((short) 1, (short) 2),
     *         ShortStream.range((short) 10, (short) 13),
     *         ShortStream.of((short) 20))
     *     .filter(s -> s > 5)
     *     .toArray();   // returns [10, 11, 12, 20]
     * }</pre>
     *
     * @param streams the collection of ShortStreams to concatenate; may be {@code null} or empty, and {@code null} elements
     *        are treated as empty streams. An input is opened only when the traversal reaches it, so an input that is
     *        already closed is reported then, with an {@code IllegalStateException}, not by this method
     * @return a ShortStream containing all the shorts from the input streams
     * @see Stream#concat(Collection)
     */
    public static ShortStream concat(final Collection<? extends ShortStream> streams) {
        if (N.isEmpty(streams)) {
            return empty();
        }

        final ConcatSources<ShortStream> sources = new ConcatSources<>(streams);
        final class ConcatIterator extends ShortIteratorEx implements Concatenated {
            private ConcatCursor<ShortStream, ShortIteratorEx> owner;

            ConcatIterator(final ConcatSources<ShortStream> inputs) {
                owner = new ConcatCursor<>(inputs, ShortStream::iteratorForPipeline);
            }

            @Override
            public ConcatCursor<?, ?> cursor() {
                return owner;
            }

            @Override
            public boolean hasNext() {
                final ConcatCursor<ShortStream, ShortIteratorEx> state = owner;
                return state != null && state.hasNext();
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                final ConcatCursor<ShortStream, ShortIteratorEx> state = owner;
                if (state == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                return state.nextInput().input.nextShort();
            }

            @Override
            public long count() {
                final ConcatCursor<ShortStream, ShortIteratorEx> state = owner;
                long result = 0;
                while (state != null && state.hasNext()) {
                    final ConcatCursor<ShortStream, ShortIteratorEx> leaf = state.nextInput();
                    // A known size allows bulk counting without omitting any source callbacks.
                    if (leaf.input.remainingForCount() >= 0) {
                        result = Math.addExact(result, leaf.input.count());
                    } else {
                        leaf.input.nextShort();
                        result = Math.incrementExact(result);
                    }
                }
                return result;
            }

            @Override
            public ShortList toList() {
                final ConcatCursor<ShortStream, ShortIteratorEx> state = owner;
                ShortList result = null;
                while (state != null && state.hasNext()) {
                    final ConcatCursor<ShortStream, ShortIteratorEx> leaf = state.nextInput();

                    if (leaf.source instanceof ArrayShortStream) {
                        final short[] part = leaf.input.toArray();
                        if (result == null) {
                            result = ShortList.of(part);
                        } else {
                            result.addAll(part);
                        }
                    } else {
                        if (result == null) {
                            result = new ShortList();
                        }
                        result.add(leaf.input.nextShort());
                    }
                }
                return result == null ? new ShortList() : result;
            }

            @Override
            public void closeResource() {
                // Detach the whole path. A buffered producer may still hold its local cursor.
                final ConcatCursor<ShortStream, ShortIteratorEx> state = owner;
                if (state != null) {
                    state.closed = true;
                    owner = null;
                }
            }
        }

        final ConcatIterator concatIter = new ConcatIterator(sources);
        return new IteratorShortStream(concatIter).onClose(concatIter::closeResource).onClose(newCloseHandler(sources));
    }

    /**
     * Returns a stream that traverses the supplied iterators in order, one at a time.
     * The elements are concatenated in the order they appear in the input iterators.
     *
     * <p>The collection's membership and encounter order are snapshotted when this method is called, so later
     * changes to the collection are not seen by the returned stream. Snapshotting does not traverse the supplied
     * iterators or modify the supplied collection.
     * Each occurrence of a repeated iterator continues from the same cursor position.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list1 = ShortList.of((short) 1, (short) 2, (short) 3);
     * ShortList list2 = ShortList.of((short) 4, (short) 5);
     * ShortList list3 = ShortList.of((short) 6, (short) 7);
     *
     * List<ShortIterator> iterators = Arrays.asList(
     *     list1.iterator(),
     *     list2.iterator(),
     *     list3.iterator()
     * );
     *
     * ShortStream.concatIterators(iterators)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6, 7]
     * }</pre>
     *
     * @param shortIterators the collection of ShortIterators to concatenate; may be {@code null} or empty, and {@code null}
     *        iterators are skipped
     * @return a ShortStream containing all the shorts from the input iterators
     * @see Stream#concatIterators(Collection)
     */
    @Beta
    public static ShortStream concatIterators(final Collection<? extends ShortIterator> shortIterators) {
        if (N.isEmpty(shortIterators)) {
            return empty();
        }

        final BorrowedIterators<ShortIterator> inputs = new BorrowedIterators<>(shortIterators);
        return new IteratorShortStream(new ShortIteratorEx() {
            @Override
            public boolean hasNext() {
                return inputs.hasNext();
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                return inputs.nextInput().nextShort();
            }
        });
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] a = {1, 2, 3};
     * short[] b = {10, 20, 30};
     * ShortStream.zip(a, b, (x, y) -> (short) (x + y))
     *         .toShortList();   // returns [11, 22, 33]
     * }</pre>
     *
     * @param a the first short array; {@code null} is treated as empty
     * @param b the second short array; {@code null} is treated as empty
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Object[], Object[], BiFunction)
     */
    public static ShortStream zip(final short[] a, final short[] b, final ShortBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) || N.isEmpty(b)) {
            return empty();
        }

        return new IteratorShortStream(new ShortIteratorEx() {
            private final int len = N.min(N.len(a), N.len(b));
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return zipFunction.applyAsShort(a[cursor], b[cursor++]);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextShort() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public ShortList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final short[] result = new short[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return ShortList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextShort();
                }

                return ShortList.of(result);
            }
        });
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] a = {1, 2, 3};
     * short[] b = {10, 20, 30};
     * short[] c = {100, 200, 300};
     * ShortStream.zip(a, b, c, (x, y, z) -> (short) (x + y + z))
     *         .toShortList();   // returns [111, 222, 333]
     * }</pre>
     *
     * @param a the first short array; {@code null} is treated as empty
     * @param b the second short array; {@code null} is treated as empty
     * @param c the third short array; {@code null} is treated as empty
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Object[], Object[], Object[], TriFunction)
     */
    public static ShortStream zip(final short[] a, final short[] b, final short[] c, final ShortTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) || N.isEmpty(b) || N.isEmpty(c)) {
            return empty();
        }

        return new IteratorShortStream(new ShortIteratorEx() {
            private final int len = N.min(N.len(a), N.len(b), N.len(c));
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return zipFunction.applyAsShort(a[cursor], b[cursor], c[cursor++]);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextShort() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public ShortList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final short[] result = new short[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return ShortList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextShort();
                }

                return ShortList.of(result);
            }
        });
    }

    /**
     * Combines pairs of {@code short} values in iterator order using {@code zipFunction}.
     * Stops when an input cannot complete the next row. A {@code null} iterator is empty.
     *
     * <p>When the same iterator occurs more than once, its columns draw successive values. A call to
     * {@code hasNext()} may consume an incomplete final group from that iterator. Distinct iterators
     * must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortIterator a = ShortIterator.of((short) 1, (short) 2, (short) 3);
     * ShortIterator b = ShortIterator.of((short) 10, (short) 20, (short) 30);
     * ShortStream.zip(a, b, (x, y) -> (short) (x + y))
     *         .toShortList();   // returns [11, 22, 33]
     * }</pre>
     *
     * <p>When iterating manually, if a later input throws, a retry keeps the values already read for that
     * pair. An exception from the zip function consumes the complete pair.
     * Once any input reports its end, the iterator stops probing all inputs.
     * Recursively probing or reading the result iterator from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first ShortIterator; {@code null} is treated as empty
     * @param b the second ShortIterator; {@code null} is treated as empty
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, BiFunction)
     */
    public static ShortStream zip(final ShortIterator a, final ShortIterator b, final ShortBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor arguments avoid retaining exhausted inputs in synthetic capture fields.
        class ZipIterator extends ShortIteratorEx {
            private ShortIterator iterA;
            private ShortIterator iterB;
            private byte state;
            private byte filled;
            private short valueA;

            ZipIterator(final ShortIterator iterA, final ShortIterator iterB) {
                final ZipInputs<ShortIterator> shared = ZipInputs.aliases(iterA, iterB, null, false, StreamBase::zipShortColumn);
                this.iterA = shared == null ? (iterA == null ? ShortIterator.empty() : iterA) : shared.first();
                this.iterB = shared == null ? (iterB == null ? ShortIterator.empty() : iterB) : shared.second();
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
            public short nextShort() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final short valueB;
                state = SELECTING;
                try {
                    if (filled == 0) {
                        valueA = iterA.nextShort();
                        filled = 1;
                    }

                    valueB = iterB.nextShort();
                } finally {
                    state = UNBUFFERED;
                }

                // Only input failures leave the tuple pending. A failing zip function consumes it.
                filled = 0;
                return zipFunction.applyAsShort(valueA, valueB);
            }
        }

        return new IteratorShortStream(new ZipIterator(a, b));
    }

    /**
     * Combines triples of {@code short} values in iterator order using {@code zipFunction}.
     * Stops when an input cannot complete the next row. A {@code null} iterator is empty.
     *
     * <p>When the same iterator occurs more than once, its columns draw successive values. A call to
     * {@code hasNext()} may consume an incomplete final group from that iterator. Distinct iterators
     * must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortIterator a = ShortIterator.of((short) 1, (short) 2, (short) 3);
     * ShortIterator b = ShortIterator.of((short) 10, (short) 20, (short) 30);
     * ShortIterator c = ShortIterator.of((short) 100, (short) 200, (short) 300);
     * ShortStream.zip(a, b, c, (x, y, z) -> (short) (x + y + z))
     *         .toShortList();   // returns [111, 222, 333]
     * }</pre>
     *
     * <p>When iterating manually, if a later input throws, a retry keeps the values already read for that
     * triple. An exception from the zip function consumes the complete triple.
     * Once any input reports its end, the iterator stops probing all inputs.
     * Recursively probing or reading the result iterator from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first ShortIterator; {@code null} is treated as empty
     * @param b the second ShortIterator; {@code null} is treated as empty
     * @param c the third ShortIterator; {@code null} is treated as empty
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, Iterator, TriFunction)
     */
    public static ShortStream zip(final ShortIterator a, final ShortIterator b, final ShortIterator c, final ShortTernaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor arguments avoid retaining exhausted inputs in synthetic capture fields.
        class ZipIterator extends ShortIteratorEx {
            private ShortIterator iterA;
            private ShortIterator iterB;
            private ShortIterator iterC;
            private byte state;
            private byte filled;
            private short valueA;
            private short valueB;

            ZipIterator(final ShortIterator iterA, final ShortIterator iterB, final ShortIterator iterC) {
                final ZipInputs<ShortIterator> shared = iterA == null || iterB == null || iterC == null ? null
                        : ZipInputs.aliases(iterA, iterB, iterC, false, StreamBase::zipShortColumn);
                this.iterA = shared == null ? (iterA == null ? ShortIterator.empty() : iterA) : shared.first();
                this.iterB = shared == null ? (iterB == null ? ShortIterator.empty() : iterB) : shared.second();
                this.iterC = shared == null ? (iterC == null ? ShortIterator.empty() : iterC) : shared.third();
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
            public short nextShort() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final short valueC;
                state = SELECTING;
                try {
                    if (filled == 0) {
                        valueA = iterA.nextShort();
                        filled = 1;
                    }

                    if (filled == 1) {
                        valueB = iterB.nextShort();
                        filled = 2;
                    }

                    valueC = iterC.nextShort();
                } finally {
                    state = UNBUFFERED;
                }

                // Only input failures leave the tuple pending. A failing zip function consumes it.
                filled = 0;
                return zipFunction.applyAsShort(valueA, valueB, valueC);
            }
        }

        return new IteratorShortStream(new ZipIterator(a, b, c));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     * Closing the result closes the input streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream a = ShortStream.of((short) 1, (short) 2, (short) 3);
     * ShortStream b = ShortStream.of((short) 10, (short) 20, (short) 30);
     * ShortStream.zip(a, b, (x, y) -> (short) (x + y))
     *         .toShortList();   // returns [11, 22, 33]
     * }</pre>
     *
     * @param a the first ShortStream; {@code null} is treated as empty
     * @param b the second ShortStream; {@code null} is treated as empty
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see Stream#zip(Stream, Stream, BiFunction)
     */
    public static ShortStream zip(final ShortStream a, final ShortStream b, final ShortBinaryOperator zipFunction)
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
     * ShortStream a = ShortStream.of((short) 1, (short) 2, (short) 3);
     * ShortStream b = ShortStream.of((short) 10, (short) 20, (short) 30);
     * ShortStream c = ShortStream.of((short) 100, (short) 200, (short) 300);
     * ShortStream.zip(a, b, c, (x, y, z) -> (short) (x + y + z))
     *         .toShortList();   // returns [111, 222, 333]
     * }</pre>
     *
     * @param a the first ShortStream; {@code null} is treated as empty
     * @param b the second ShortStream; {@code null} is treated as empty
     * @param c the third ShortStream; {@code null} is treated as empty
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Stream, Stream, Stream, TriFunction)
     */
    public static ShortStream zip(final ShortStream a, final ShortStream b, final ShortStream c, final ShortTernaryOperator zipFunction)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, c, () -> iterate(a), () -> iterate(b), () -> iterate(c),
                (ia, ib, ic) -> zip(ia, ib, ic, zipFunction).onClose(newCloseHandler(Array.asList(a, b, c))));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     * Closing the result closes the input streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream s1 = ShortStream.of((short) 1, (short) 2);
     * ShortStream s2 = ShortStream.of((short) 10, (short) 20);
     * ShortStream s3 = ShortStream.of((short) 100, (short) 200);
     * ShortStream.zip(Arrays.asList(s1, s2, s3), shorts -> (short) (shorts[0] + shorts[1] + shorts[2]))
     *         .toShortList();   // returns [111, 222]
     * }</pre>
     *
     * @param streams the collection of ShortStreams to zip; its contents are snapshotted, and {@code null} streams are treated as empty
     * @param zipFunction the function to combine elements from all the streams; must not return {@code null}
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if there are more than {@code Integer.MAX_VALUE - 8} columns or any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Collection, ShortNFunction)
     */
    public static ShortStream zip(final Collection<? extends ShortStream> streams, final ShortNFunction<Short> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        //noinspection resource
        return Stream.zip(streams, zipFunction).mapToShort(UNBOX_ZIP_RESULT);
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] a = {1, 2, 3};
     * short[] b = {10, 20};
     * ShortStream.zip(a, b, (short) 0, (short) 0, (x, y) -> (short) (x + y))
     *         .toShortList();   // returns [11, 22, 3]
     * }</pre>
     *
     * <p>A pair on which {@code zipFunction} throws is consumed: a retried {@code next()} returns the following pair.
     *
     * @param a the first short array; {@code null} is treated as empty
     * @param b the second short array; {@code null} is treated as empty
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Object[], Object[], Object, Object, BiFunction)
     */
    public static ShortStream zip(final short[] a, final short[] b, final short valueForNoneA, final short valueForNoneB, final ShortBinaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) && N.isEmpty(b)) {
            return empty();
        }

        return new IteratorShortStream(new ShortIteratorEx() {
            private final int aLen = N.len(a), bLen = N.len(b), len = N.max(aLen, bLen);
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-12-04 coordinator (from G21): the cursor moves first, so a pair on which zipFunction
                // throws is dropped, as in every other zip of Stream and Seq (it used to be retried by the next call).
                final int idx = cursor++;

                return zipFunction.applyAsShort(idx < aLen ? a[idx] : valueForNoneA, idx < bLen ? b[idx] : valueForNoneB);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextShort() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public ShortList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final short[] result = new short[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return ShortList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextShort();
                }

                return ShortList.of(result);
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
     * short[] a = {1, 2, 3};
     * short[] b = {10, 20};
     * short[] c = {100};
     * ShortStream.zip(a, b, c, (short) 0, (short) 0, (short) 0, (x, y, z) -> (short) (x + y + z))
     *         .toShortList();   // returns [111, 22, 3]
     * }</pre>
     *
     * <p>A triple on which {@code zipFunction} throws is consumed: a retried {@code next()} returns the following triple.
     *
     * @param a the first short array; {@code null} is treated as empty
     * @param b the second short array; {@code null} is treated as empty
     * @param c the third short array; {@code null} is treated as empty
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Object[], Object[], Object[], Object, Object, Object, TriFunction)
     */
    public static ShortStream zip(final short[] a, final short[] b, final short[] c, final short valueForNoneA, final short valueForNoneB,
            final short valueForNoneC, final ShortTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) && N.isEmpty(b) && N.isEmpty(c)) {
            return empty();
        }

        return new IteratorShortStream(new ShortIteratorEx() {
            private final int aLen = N.len(a), bLen = N.len(b), cLen = N.len(c), len = N.max(aLen, bLen, cLen);
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-12-04 coordinator (from G21): the cursor moves first, so a triple on which zipFunction
                // throws is dropped, as in every other zip of Stream and Seq (it used to be retried by the next call).
                final int idx = cursor++;

                return zipFunction.applyAsShort(idx < aLen ? a[idx] : valueForNoneA, idx < bLen ? b[idx] : valueForNoneB, idx < cLen ? c[idx] : valueForNoneC);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextShort() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public ShortList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final short[] result = new short[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return ShortList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextShort();
                }

                return ShortList.of(result);
            }
        });
    }

    /**
     * Combines pairs of {@code short} values in iterator order using {@code zipFunction}.
     * Uses each column's default for missing values until all inputs end. A {@code null} iterator is empty.
     *
     * <p>Repeated columns draw successive values from the same iterator and share its first end signal.
     * Distinct iterators must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortIterator a = ShortIterator.of((short) 1, (short) 2, (short) 3);
     * ShortIterator b = ShortIterator.of((short) 10, (short) 20);
     * ShortStream.zip(a, b, (short) 0, (short) 0, (x, y) -> (short) (x + y))
     *         .toShortList();   // returns [11, 22, 3]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current pair are kept: the next call completes that pair from the failed input on,
     * so no element is lost and the later pairs are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining input drains. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first ShortIterator; {@code null} is treated as empty
     * @param b the second ShortIterator; {@code null} is treated as empty
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, Object, Object, BiFunction)
     */
    public static ShortStream zip(final ShortIterator a, final ShortIterator b, final short valueForNoneA, final short valueForNoneB,
            final ShortBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor parameters avoid hidden captures that would retain each input after its field is cleared.
        class ZipIterator extends ShortIteratorEx {
            private ShortIterator iterA;
            private ShortIterator iterB;
            private boolean reading;

            ZipIterator(final ShortIterator iterA, final ShortIterator iterB) {
                final ZipInputs<ShortIterator> shared = ZipInputs.aliases(iterA, iterB, null, true, StreamBase::zipShortColumn);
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
            public short nextShort() throws NoSuchElementException {
                checkSelection(reading);
                final short nextA;
                final short nextB;

                // Only a successfully read input needs to be replayed after a later failure.
                reading = true;
                try {
                    nextA = hasA() ? iterA.nextShort() : valueForNoneA;

                    try {
                        nextB = hasB() ? iterB.nextShort() : valueForNoneB;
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

                return zipFunction.applyAsShort(nextA, nextB);
            }

            // Puts the element read from iterA for a pair that a failure of iterB interrupted back in front of iterA:
            // the next call reads it again.
            private void pushBackA(final short element) {
                final ShortIterator input = iterA;

                iterA = new ShortIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public short nextShort() {
                        iterA = input;
                        return element;
                    }
                };
            }
        }

        return new IteratorShortStream(new ZipIterator(a, b));
    }

    /**
     * Combines triples of {@code short} values in iterator order using {@code zipFunction}.
     * Uses each column's default for missing values until all inputs end. A {@code null} iterator is empty.
     *
     * <p>Repeated columns draw successive values from the same iterator and share its first end signal.
     * Distinct iterators must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortIterator a = ShortIterator.of((short) 1, (short) 2, (short) 3);
     * ShortIterator b = ShortIterator.of((short) 10, (short) 20);
     * ShortIterator c = ShortIterator.of((short) 100);
     * ShortStream.zip(a, b, c, (short) 0, (short) 0, (short) 0, (x, y, z) -> (short) (x + y + z))
     *         .toShortList();   // returns [111, 22, 3]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current triple are kept: the next call completes that triple from the failed input
     * on, so no element is lost and the later triples are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining inputs drain. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first ShortIterator; {@code null} is treated as empty
     * @param b the second ShortIterator; {@code null} is treated as empty
     * @param c the third ShortIterator; {@code null} is treated as empty
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, Iterator, Object, Object, Object, TriFunction)
     */
    public static ShortStream zip(final ShortIterator a, final ShortIterator b, final ShortIterator c, final short valueForNoneA, final short valueForNoneB,
            final short valueForNoneC, final ShortTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor parameters avoid hidden captures that would retain each input after its field is cleared.
        class ZipIterator extends ShortIteratorEx {
            private ShortIterator iterA;
            private ShortIterator iterB;
            private ShortIterator iterC;
            private boolean reading;

            ZipIterator(final ShortIterator iterA, final ShortIterator iterB, final ShortIterator iterC) {
                final ZipInputs<ShortIterator> shared = ZipInputs.aliases(iterA, iterB, iterC, true, StreamBase::zipShortColumn);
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
            public short nextShort() throws NoSuchElementException {
                checkSelection(reading);
                final short nextA;
                final short nextB;
                final short nextC;

                // Only a successfully read input needs to be replayed after a later failure.
                reading = true;
                try {
                    nextA = hasA() ? iterA.nextShort() : valueForNoneA;

                    try {
                        nextB = hasB() ? iterB.nextShort() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        if (iterA != null) {
                            pushBackA(nextA);
                        }
                        throw e;
                    }

                    try {
                        nextC = hasC() ? iterC.nextShort() : valueForNoneC;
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

                return zipFunction.applyAsShort(nextA, nextB, nextC);
            }

            // Puts the element read from iterA for a triple that a failure of iterB or iterC interrupted back in front of iterA:
            // the next call reads it again.
            private void pushBackA(final short element) {
                final ShortIterator input = iterA;

                iterA = new ShortIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public short nextShort() {
                        iterA = input;
                        return element;
                    }
                };
            }

            // Puts the element read from iterB for a triple that a failure of iterC interrupted back in front of iterB:
            // the next call reads it again.
            private void pushBackB(final short element) {
                final ShortIterator input = iterB;

                iterB = new ShortIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public short nextShort() {
                        iterB = input;
                        return element;
                    }
                };
            }
        }

        return new IteratorShortStream(new ZipIterator(a, b, c));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     * Closing the result closes the input streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream a = ShortStream.of((short) 1, (short) 2, (short) 3);
     * ShortStream b = ShortStream.of((short) 10, (short) 20);
     * ShortStream.zip(a, b, (short) 0, (short) 0, (x, y) -> (short) (x + y))
     *         .toShortList();   // returns [11, 22, 3]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current pair are kept: the next call completes that pair from the failed input on,
     * so no element is lost and the later pairs are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining input drains. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first ShortStream; {@code null} is treated as empty
     * @param b the second ShortStream; {@code null} is treated as empty
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see Stream#zip(Stream, Stream, Object, Object, BiFunction)
     */
    public static ShortStream zip(final ShortStream a, final ShortStream b, final short valueForNoneA, final short valueForNoneB,
            final ShortBinaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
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
     * ShortStream a = ShortStream.of((short) 1, (short) 2, (short) 3);
     * ShortStream b = ShortStream.of((short) 10, (short) 20);
     * ShortStream c = ShortStream.of((short) 100);
     * ShortStream.zip(a, b, c, (short) 0, (short) 0, (short) 0, (x, y, z) -> (short) (x + y + z))
     *         .toShortList();   // returns [111, 22, 3]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current triple are kept: the next call completes that triple from the failed input
     * on, so no element is lost and the later triples are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining inputs drain. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first ShortStream; {@code null} is treated as empty
     * @param b the second ShortStream; {@code null} is treated as empty
     * @param c the third ShortStream; {@code null} is treated as empty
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
    public static ShortStream zip(final ShortStream a, final ShortStream b, final ShortStream c, final short valueForNoneA, final short valueForNoneB,
            final short valueForNoneC, final ShortTernaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, c, () -> iterate(a), () -> iterate(b), () -> iterate(c),
                (ia, ib, ic) -> zip(ia, ib, ic, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction).onClose(newCloseHandler(Array.asList(a, b, c))));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     * Closing the result closes the input streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream s1 = ShortStream.of((short) 1, (short) 2, (short) 3);
     * ShortStream s2 = ShortStream.of((short) 10, (short) 20);
     * ShortStream s3 = ShortStream.of((short) 100);
     * short[] defaults = {0, 0, 0};
     * ShortStream.zip(Arrays.asList(s1, s2, s3), defaults, shorts -> (short) (shorts[0] + shorts[1] + shorts[2]))
     *         .toShortList();   // returns [111, 22, 3]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current tuple are kept: the next call completes that tuple from the failed input
     * on, so no element is lost and the later tuples are not shifted.</p>
     *
     * @param streams the collection of ShortStreams to zip; its contents are snapshotted, and {@code null} streams are treated as empty
     * @param valuesForNone the array of default values to use for streams that run out of values; must have the same length as {@code streams} (a {@code null} array is treated as length 0). The array is copied when this method is called so later changes are not seen
     * @param zipFunction the function to combine elements from all the streams; must not return {@code null}
     * @return a stream of combined values
     * @throws IllegalArgumentException if the size of {@code valuesForNone} doesn't match the size of the streams
     *         collection, or if {@code zipFunction} is {@code null}.
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if there are more than {@code Integer.MAX_VALUE - 8} columns or any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Collection, short[], ShortNFunction)
     */
    public static ShortStream zip(final Collection<? extends ShortStream> streams, final short[] valuesForNone, final ShortNFunction<Short> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        //noinspection resource
        return Stream.zip(streams, valuesForNone, zipFunction).mapToShort(UNBOX_ZIP_RESULT);
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge sorted arrays
     * short[] a = {1, 3, 5, 7};
     * short[] b = {2, 4, 6, 8};
     * ShortStream.merge(a, b, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8]
     *
     * // Merge with custom logic
     * short[] odds = {1, 3, 5};
     * short[] evens = {2, 4, 6};
     * ShortStream.merge(odds, evens, (x, y) -> MergeResult.TAKE_FIRST)
     *     .toArray();   // returns [1, 3, 5, 2, 4, 6]
     * }</pre>
     *
     * @param a the first short array ({@code null} is treated as empty)
     * @param b the second short array ({@code null} is treated as empty)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a ShortStream containing the merged elements from the two input arrays
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Object[], Object[], BiFunction)
     */
    public static ShortStream merge(final short[] a, final short[] b, final ShortBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        if (N.isEmpty(a)) {
            return of(b);
        } else if (N.isEmpty(b)) {
            return of(a);
        }

        return new IteratorShortStream(new ShortIteratorEx() {
            private final int lenA = a.length;
            private final int lenB = b.length;
            private int cursorA = 0;
            private int cursorB = 0;

            @Override
            public boolean hasNext() {
                return cursorA < lenA || cursorB < lenB;
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                if (cursorA < lenA) {
                    if (cursorB >= lenB) {
                        return a[cursorA++];
                    }

                    final short aVal = a[cursorA];
                    final short bVal = b[cursorB];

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
                    nextShort();
                    result++;
                }

                // No selector runs on the remaining suffix. Use the current cursors after any nested reads.
                result += lenA - cursorA;
                result += lenB - cursorB;
                cursorA = lenA;
                cursorB = lenB;
                return result;
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextShort() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public ShortList toList() {
                final long remaining = (long) (lenA - cursorA) + (lenB - cursorB);

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final short[] result = new short[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    if (!hasNext()) {
                        return ShortList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextShort();
                }

                return ShortList.of(result);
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
     * short[] a = {1, 4, 7};
     * short[] b = {2, 5, 8};
     * short[] c = {3, 6, 9};
     * ShortStream.merge(a, b, c, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9]
     * }</pre>
     *
     * @param a the first short array ({@code null} is treated as empty)
     * @param b the second short array ({@code null} is treated as empty)
     * @param c the third short array ({@code null} is treated as empty)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a ShortStream containing the merged elements from the three input arrays
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Object[], Object[], Object[], BiFunction)
     */
    public static ShortStream merge(final short[] a, final short[] b, final short[] c, final ShortBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        //noinspection resource
        return merge(merge(a, b, nextSelector).iteratorEx(), ShortIteratorEx.of(c), nextSelector);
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
     * ShortList list1 = ShortList.of((short) 1, (short) 3, (short) 5);
     * ShortList list2 = ShortList.of((short) 2, (short) 4, (short) 6);
     * ShortStream.merge(list1.iterator(), list2.iterator(),
     *                   (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6]
     * }</pre>
     *
     * @param a the first ShortIterator ({@code null} is treated as empty)
     * @param b the second ShortIterator ({@code null} is treated as empty)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a ShortStream containing the merged elements from the two input iterators
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, BiFunction)
     */
    public static ShortStream merge(final ShortIterator a, final ShortIterator b, final ShortBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return new IteratorShortStream(new MergeIterator(a, b, nextSelector));
    }

    private static final class MergeIterator extends ShortIteratorEx {
        private ShortIterator iterA;
        private ShortIterator iterB;
        private ShortBiFunction<MergeResult> selector;
        private short nextA;
        private short nextB;
        private boolean hasNextA;
        private boolean hasNextB;
        private boolean reading;

        MergeIterator(final ShortIterator iterA, final ShortIterator iterB, final ShortBiFunction<MergeResult> selector) {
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
        public short nextShort() throws NoSuchElementException {
            // Mark each head pending before probing the other input. A failed comparison
            // retries both heads, and a recursive read cannot take the selected one twice.
            checkSelection(reading);
            reading = true;
            try {
                if (!hasNextA && availableA()) {
                    nextA = iterA.nextShort();
                    hasNextA = true;
                }
                if (!hasNextB && availableB()) {
                    nextB = iterB.nextShort();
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
     * ShortList list1 = ShortList.of((short) 1, (short) 4);
     * ShortList list2 = ShortList.of((short) 2, (short) 5);
     * ShortList list3 = ShortList.of((short) 3, (short) 6);
     * ShortStream.merge(list1.iterator(), list2.iterator(), list3.iterator(),
     *                   (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6]
     * }</pre>
     *
     * @param a the first ShortIterator ({@code null} is treated as empty)
     * @param b the second ShortIterator ({@code null} is treated as empty)
     * @param c the third ShortIterator ({@code null} is treated as empty)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a ShortStream containing the merged elements from the three input iterators
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, Iterator, BiFunction)
     */
    public static ShortStream merge(final ShortIterator a, final ShortIterator b, final ShortIterator c, final ShortBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        //noinspection resource
        return merge(merge(a, b, nextSelector).iteratorEx(), c, nextSelector);
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     * The resulting stream will automatically close both input streams when it is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream stream1 = ShortStream.of((short) 1, (short) 3, (short) 5);
     * ShortStream stream2 = ShortStream.of((short) 2, (short) 4, (short) 6);
     * ShortStream.merge(stream1, stream2,
     *                   (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6]
     *
     * // Merge sorted streams
     * ShortStream sorted1 = ShortStream.range((short) 0, (short) 10).filter(s -> s % 2 == 0);
     * ShortStream sorted2 = ShortStream.range((short) 0, (short) 10).filter(s -> s % 2 == 1);
     * ShortStream.merge(sorted1, sorted2, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [0, 1, 2, 3, 4, 5, 6, 7, 8, 9]
     * }</pre>
     *
     * @param a the first ShortStream ({@code null} is treated as an empty stream)
     * @param b the second ShortStream ({@code null} is treated as an empty stream)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a ShortStream containing the merged elements from the two input streams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Stream, Stream, BiFunction)
     */
    public static ShortStream merge(final ShortStream a, final ShortStream b, final ShortBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b), (ia, ib) -> merge(ia, ib, nextSelector).onClose(newCloseHandler(a, b)));
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     * The resulting stream will automatically close all input streams when it is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortStream stream1 = ShortStream.of((short) 1, (short) 4, (short) 7);
     * ShortStream stream2 = ShortStream.of((short) 2, (short) 5, (short) 8);
     * ShortStream stream3 = ShortStream.of((short) 3, (short) 6, (short) 9);
     * ShortStream.merge(stream1, stream2, stream3,
     *                   (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9]
     * }</pre>
     *
     * @param a the first ShortStream ({@code null} is treated as an empty stream)
     * @param b the second ShortStream ({@code null} is treated as an empty stream)
     * @param c the third ShortStream ({@code null} is treated as an empty stream)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a ShortStream containing the merged elements from the three input streams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Stream, Stream, Stream, BiFunction)
     */
    public static ShortStream merge(final ShortStream a, final ShortStream b, final ShortStream c, final ShortBiFunction<MergeResult> nextSelector)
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
     * List<ShortStream> streams = Arrays.asList(
     *     ShortStream.of((short) 1, (short) 5, (short) 9),
     *     ShortStream.of((short) 2, (short) 6, (short) 10),
     *     ShortStream.of((short) 3, (short) 7, (short) 11),
     *     ShortStream.of((short) 4, (short) 8, (short) 12)
     * );
     * ShortStream.merge(streams,
     *                   (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // returns [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12]
     * }</pre>
     *
     * @param streams the collection of ShortStreams to merge; a {@code null} collection and {@code null} elements are treated as empty
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a ShortStream containing the merged elements from the input streams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code streams} contains more than one stream and any of them is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Collection, BiFunction)
     */
    public static ShortStream merge(final Collection<? extends ShortStream> streams, final ShortBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        final ShortStream result = StreamBase.<ShortStream> mergeBalanced(streams, (left, right) -> merge(left, right, nextSelector));
        return result == null ? empty() : result;
    }

    /**
     * Provides access to the static factories of {@link ShortStream} through the name
     * {@code ShortStreamEx}, for example {@code ShortStreamEx.empty()}. This class declares
     * no additional operations. Its private constructor prevents external subclassing.
     */
    public abstract static class ShortStreamEx extends ShortStream {
        /**
         * Constructor for ShortStreamEx.
         *
         * @param sorted whether the stream is sorted
         * @param closeHandlers collection of close handlers
         */
        private ShortStreamEx(final boolean sorted, final Collection<LocalRunnable> closeHandlers) { //NOSONAR
            super(sorted, closeHandlers);
        }
    }
}
