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

import java.io.File;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collection;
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
import java.util.function.UnaryOperator;
import java.util.stream.Collector;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.IntermediateOp;
import com.landawn.abacus.annotation.LazyEvaluation;
import com.landawn.abacus.annotation.ParallelSupported;
import com.landawn.abacus.annotation.SequentialOnly;
import com.landawn.abacus.annotation.TerminalOp;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.Array;
import com.landawn.abacus.util.BiConsumers;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.ByteSummaryStatistics;
import com.landawn.abacus.util.Fn.FB;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.IndexedByte;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.InternalUtil.ConcatSources;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Percentage;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.ByteBiFunction;
import com.landawn.abacus.util.function.ByteBiPredicate;
import com.landawn.abacus.util.function.ByteBinaryOperator;
import com.landawn.abacus.util.function.ByteConsumer;
import com.landawn.abacus.util.function.ByteFunction;
import com.landawn.abacus.util.function.ByteNFunction;
import com.landawn.abacus.util.function.BytePredicate;
import com.landawn.abacus.util.function.ByteSupplier;
import com.landawn.abacus.util.function.ByteTernaryOperator;
import com.landawn.abacus.util.function.ByteToIntFunction;
import com.landawn.abacus.util.function.ByteTriPredicate;
import com.landawn.abacus.util.function.ByteUnaryOperator;
import com.landawn.abacus.util.function.ObjByteConsumer;
import com.landawn.abacus.util.function.ToByteFunction;
import com.landawn.abacus.util.function.TriFunction;

/**
 * A stream of primitive {@code byte} values in the range {@code -128} to {@code 127}.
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
 * <h2>Working with {@code byte} values</h2>
 * <p><b>Set operations:</b> {@code intersection(Collection)} and {@code difference(Collection)} accept any
 * {@code Collection<?>} and compare each element as a boxed {@code Byte} using {@code equals}, so a collection of
 * another box type silently matches nothing: {@code ByteStream.of((byte) 1, (byte) 2).intersection(List.of(1, 2))} (a {@code List<Integer>}) is empty; use {@code List.of((byte) 1, (byte) 2)}.
 *
 * <h2>Usage examples</h2>
 * <pre>{@code
 * // Basic byte stream operations
 * ByteStream.of((byte)1, (byte)2, (byte)3, (byte)4, (byte)5)
 *     .filter(b -> b > 2)       // keeps bytes > 2
 *     .map(b -> (byte)(b * 2))  // transforms each byte by doubling
 *     .sum();                   // returns 24
 *
 * // File I/O operations
 * try (ByteStream bytes = ByteStream.of(new File("data.bin"))) {
 *     bytes.takeWhile(b -> b != 0)  // keeps bytes until null terminator
 *          .toArray();              // returns byte array
 * }                                 // closes the stream automatically
 *
 * // Statistical operations
 * ByteSummaryStatistics stats = ByteStream.of((byte) -1, (byte) 0, (byte) 1)
 *     .filter(b -> b >= 0)   // keeps only non-negative bytes
 *     .summaryStatistics();  // gets min, max, avg, count
 *
 * // Parallel processing for large datasets
 * ByteStream.of(new byte[16_384])
 *     .parallel()                 // switches to parallel processing
 *     .filter(b -> b >= 0)  // filters in parallel
 *     .sequential()               // switches back to sequential
 *     .toByteList();              // collects results
 *
 * // Integration with other streams
 * Stream<String> strings = Stream.of("Hello", "World");
 * IntStream bytes = strings
 *     .flatMapToInt(s -> ByteStream.of(s.getBytes(StandardCharsets.UTF_8)).asIntStream())  // maps each string to its bytes
 *     .map(b -> b & 0xFF);                                           // transforms to unsigned int
 * }</pre>
 *
 * @see BaseStream
 * @see Stream
 * @see EntryStream
 * @see CharStream
 * @see ShortStream
 * @see IntStream
 * @see LongStream
 * @see FloatStream
 * @see DoubleStream
 * @see ByteIterator
 * @see ByteList
 * @see ByteSummaryStatistics
 * @see java.nio.ByteBuffer
 *
 * @see <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/stream/package-summary.html">Java Stream API</a>
 * @see <a href="https://gee.cs.oswego.edu/dl/html/StreamParallelGuidance.html">When to use parallel streams</a>
 */
@LazyEvaluation
public abstract class ByteStream extends StreamBase<Byte, byte[], BytePredicate, ByteConsumer, OptionalByte, IndexedByte, ByteIterator, ByteStream> {

    // Unboxes the result of an N-ary zip function; a null result is a bug in the function, not a 0 value,
    // so it is rejected (house rule: a function returning null -> NullPointerException).
    private static final ToByteFunction<Byte> UNBOX_ZIP_RESULT = r -> N.requireNonNull(r, "zipFunction returned null");

    ByteStream(final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, null, closeHandlers);
    }

    /**
     * Returns a stream of the elements that match {@code predicate}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] values = {1, 2, 3, 4};
     * ByteStream.of(values).filter(x -> x % 2 == 0).toArray();   // [2, 4]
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
    public abstract ByteStream filter(final BytePredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the longest matching prefix of a sequential stream.
     * The first element for which {@code predicate} returns {@code false} is excluded.
     *
     * <p>In parallel, workers can test and emit matching elements beyond the first
     * nonmatching element. Use a sequential pipeline when the exact prefix matters.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5, (byte) 2, (byte) 1)
     *       .takeWhile(x -> x < 4)
     *       .toArray();   // returns [(byte) 1, (byte) 2, (byte) 3]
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
    public abstract ByteStream takeWhile(final BytePredicate predicate) throws IllegalStateException, IllegalArgumentException;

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
     * ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5, (byte) 2, (byte) 1)
     *       .dropWhile(x -> x < 4)
     *       .toArray();   // returns [(byte) 4, (byte) 5, (byte) 2, (byte) 1]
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
    public abstract ByteStream dropWhile(final BytePredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code byte} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4)
     *       .map(x -> (byte) (x * 2))
     *       .toArray();   // returns [(byte) 2, (byte) 4, (byte) 6, (byte) 8]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code byte} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#map(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream map(ByteUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code int} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2, (byte)3)
     *       .mapToInt(x -> x * 10)
     *       .toArray();   // [10, 20, 30]
     *
     * // Convert bytes to their unsigned int values
     * ByteStream.of((byte)-1, (byte)-2)
     *       .mapToInt(b -> b & 0xFF)
     *       .toArray();   // [255, 254]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code int} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(ByteUnaryOperator)
     * @see #mapToObj(ByteFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream mapToInt(ByteToIntFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the elements produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert bytes to characters
     * ByteStream.of((byte)65, (byte)66, (byte)67)
     *       .mapToObj(b -> String.valueOf((char)b))
     *       .toList();   // ["A", "B", "C"]
     *
     * // Convert bytes to hex strings (mask with 0xFF to treat as unsigned)
     * ByteStream.of((byte)1, (byte)15, (byte)127)
     *       .mapToObj(b -> String.format("%02X", b & 0xFF))
     *       .toList();   // ["01", "0F", "7F"]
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
     * @see #map(ByteUnaryOperator)
     * @see #mapToInt(ByteToIntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> mapToObj(ByteFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code byte} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2)
     *     .flatMap(x -> ByteStream.of(x, (byte)(x * 10)))
     *     .toArray();   // [1, 10, 2, 20]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code byte} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns this stream, the result itself, or a view sharing either iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapArray(ByteFunction)
     * @see #flatMapToInt(ByteFunction)
     * @see #flatMapToObj(ByteFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream flatMap(ByteFunction<? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting collections
     * into a single stream of {@code byte} values. A {@code null} result contributes no elements.
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for different {@code flatMap} variants:</p>
     * <ul>
     *   <li>{@link #flatMap(ByteFunction) flatMap} (uppercase 'M') - transforms each element into a {@link ByteStream}.</li>
     *   <li>{@link #flatmap(ByteFunction) flatmap} (this method, lowercase 'm') - transforms each element into a {@link java.util.Collection Collection} of {@link Byte}.</li>
     *   <li>{@link #flatMapArray(ByteFunction) flatMapArray} - transforms each element into a {@code byte[]}.</li>
     * </ul>
     *
     * <p><b>Null elements within a collection</b> returned by the mapper are <em>not</em> propagated as
     * exceptions. Each {@code null} {@link Byte} entry is replaced with the primitive default value
     * {@code (byte) 0} so that this operation never throws {@link NullPointerException} when unboxing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte) 1, (byte) 2)
     *           .flatmap(x -> Arrays.asList((byte) x, (byte) (x * 10)))
     *           .toArray();   // [1, 10, 2, 20]
     *
     * // null elements in a returned collection become (byte) 0
     * ByteStream.of((byte) 1)
     *           .flatmap(x -> Arrays.asList((Byte) null, (byte) 7))
     *           .toArray();   // [0, 7]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a collection
     * @return a stream of the {@code byte} values from the mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(ByteFunction)
     * @see #flatMapArray(ByteFunction)
     * @see Stream#flatmap(java.util.function.Function)
     */
    // @ai-ignore flatmap/flatMap naming - intentional: flatMap maps to ByteStream, flatmap maps to Collection<Byte>, flatMapArray maps to byte[]. Do not suggest renaming.
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream flatmap(ByteFunction<? extends Collection<Byte>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Applies {@code mapper} to each element and flattens the resulting arrays
     * into a single stream of {@code byte} values. A {@code null} result contributes no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2)
     *     .flatMapArray(x -> new byte[] {x, (byte)(x * 10)})
     *     .toArray();   // [1, 10, 2, 20]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to an array
     * @return a stream of the {@code byte} values from the mapped arrays
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(ByteFunction)
     * @see #flatMapToInt(ByteFunction)
     * @see #flatMapToObj(ByteFunction)
     */
    // @ai-ignore flatMapArray/flatMap naming - intentional: flatMap maps to ByteStream, flatMapArray maps to byte[]. Do not suggest renaming.
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream flatMapArray(ByteFunction<byte[]> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code int} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2)
     *       .flatMapToInt(b -> IntStream.range(0, b))
     *       .toArray();   // [0, 0, 1]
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
     * @see #flatMap(ByteFunction)
     * @see #flatMapToObj(ByteFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream flatMapToInt(ByteFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of elements. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2)
     *       .flatMapToObj(x -> Stream.of("byte:" + x, "doubled:" + (x * 2)))
     *       .toList();   // ["byte:1", "doubled:2", "byte:2", "doubled:4"]
     *
     * // Convert bytes to multiple strings
     * ByteStream.of((byte)65, (byte)66)
     *       .flatMapToObj(b -> Stream.of(String.valueOf((char)b), String.valueOf(b)))
     *       .toList();   // ["A", "65", "B", "66"]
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
     * @see #flatMap(ByteFunction)
     * @see #flatMapToInt(ByteFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapToObj(ByteFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting collections
     * into a single stream of elements. A {@code null} result contributes no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2)
     *       .flatmapToObj(b -> List.of("item" + b, "value" + b))
     *       .toList();   // ["item1", "value1", "item2", "value2"]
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
     * @see #flatMapToObj(ByteFunction)
     * @see #flatMapArrayToObj(ByteFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatmapToObj(ByteFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Applies {@code mapper} to each element and flattens the resulting arrays
     * into a single stream of elements. A {@code null} result contributes no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)2, (byte)3)
     *       .flatMapArrayToObj(b -> new String[] {"val" + b, "item" + b})
     *       .toList();   // ["val2", "item2", "val3", "item3"]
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
     * @see #flatMapToObj(ByteFunction)
     * @see #flatmapToObj(ByteFunction)
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapArrayToObj(ByteFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and returns a stream of the
     * values present in the resulting optionals. Empty optionals contribute no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert bytes to positive values only
     * ByteStream.of((byte)-2, (byte)-1, (byte)0, (byte)1, (byte)2)
     *     .mapPartial(b -> b > 0 ? OptionalByte.of(b) : OptionalByte.empty())
     *     .toArray();   // [1, 2]
     *
     * // Safe division operation
     * ByteStream.of((byte)10, (byte)20, (byte)0, (byte)30)
     *     .mapPartial(b -> b != 0 ? OptionalByte.of((byte)(100 / b)) : OptionalByte.empty())
     *     .toArray();   // [10, 5, 3]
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
     * @see #map(ByteUnaryOperator)
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream mapPartial(ByteFunction<OptionalByte> mapper) throws IllegalStateException, IllegalArgumentException;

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
     * // Group consecutive bytes within distance 2 and return the sum of first+last
     * ByteStream.of((byte)1, (byte)2, (byte)3, (byte)10, (byte)11)
     *     .rangeMap((first, next) -> next - first < 3, (first, last) -> (byte)(first + last))
     *     .toArray();   // [(byte)(1+3), (byte)(10+11)] = [4, 21]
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
    public abstract ByteStream rangeMap(final ByteBiPredicate sameRange, final ByteBinaryOperator mapper)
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
     * // Group consecutive bytes and map each range to a string summary
     * ByteStream.of((byte)1, (byte)2, (byte)3, (byte)10, (byte)11)
     *     .rangeMapToObj((first, next) -> next - first < 3, (first, last) -> first + ".." + last)
     *     .toList();   // ["1..3", "10..11"]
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
    public abstract <T> Stream<T> rangeMapToObj(final ByteBiPredicate sameRange, final ByteBiFunction<? extends T> mapper)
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
     * // Group consecutive bytes with difference <= 2
     * List<ByteList> groups = ByteStream.of((byte)1, (byte)2, (byte)5, (byte)6, (byte)7, (byte)10)
     *     .collapse((a, b) -> b - a <= 2)
     *     .toList();   // [[1, 2], [5, 6, 7], [10]]
     *
     * // Group identical consecutive bytes
     * List<ByteList> identical = ByteStream.of((byte)1, (byte)1, (byte)2, (byte)2, (byte)2, (byte)3)
     *     .collapse((a, b) -> a == b)
     *     .toList();   // [[1, 1], [2, 2, 2], [3]]
     *
     * // Empty stream returns empty result
     * List<ByteList> empty = ByteStream.empty()
     *     .collapse((a, b) -> true)
     *     .toList();   // []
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
    public abstract Stream<ByteList> collapse(final ByteBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException;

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
     * // Merge consecutive bytes with difference < 3 by summing
     * byte[] result1 = ByteStream.of((byte)1, (byte)2, (byte)5, (byte)6, (byte)7, (byte)10)
     *     .collapse((a, b) -> Math.abs(a - b) < 3, (a, b) -> (byte)(a + b))
     *     .toArray();   // [3, 18, 10]
     *
     * // Merge identical consecutive bytes by keeping the last
     * byte[] result2 = ByteStream.of((byte)1, (byte)1, (byte)2, (byte)3)
     *     .collapse((a, b) -> a == b, (a, b) -> b)
     *     .toArray();   // [1, 2, 3]
     *
     * // No collapsible elements — each element stays separate
     * byte[] result3 = ByteStream.of((byte)1, (byte)10, (byte)20)
     *     .collapse((a, b) -> Math.abs(a - b) < 3, (a, b) -> (byte)(a + b))
     *     .toArray();   // [1, 10, 20]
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
    public abstract ByteStream collapse(final ByteBiPredicate collapsible, final ByteBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements and reduces each group to a single value.
     * For each candidate, {@code collapsible} tests the first and last elements of the
     * current group together with the candidate.
     * A failed test starts a new group at the candidate.
     *
     * <p><b>Implementation Note:</b>
     * For example, if this stream contains elements [1, 3, 6, 10, 15, 16] and the predicate
     * tests whether the difference between the next element and the first element of the current group is less than 4,
     * and the merge function sums the elements, the resulting stream will contain [4, 6, 10, 31].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collapse using tri-predicate: collapse when next - first <= 3
     * byte[] result1 = ByteStream.of((byte)1, (byte)3, (byte)6, (byte)10, (byte)15, (byte)16)
     *     .collapse((first, last, next) -> next - first <= 3, (a, b) -> (byte)(a + b))
     *     .toArray();   // [4, 6, 10, 31]
     *
     * // Collapse ranges where next - first <= 2
     * byte[] result2 = ByteStream.of((byte)1, (byte)2, (byte)10, (byte)11)
     *     .collapse((first, last, next) -> next - first <= 2, (a, b) -> (byte)(a + b))
     *     .toArray();   // [3, 21]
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
    public abstract ByteStream collapse(final ByteTriPredicate collapsible, final ByteBinaryOperator mergeFunction)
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
     * ByteStream.of((byte)1, (byte)2, (byte)3, (byte)4)
     *     .scan((a, b) -> (byte)(a + b))
     *     .toArray();   // [1, 3, 6, 10]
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
    public abstract ByteStream scan(final ByteBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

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
     * ByteStream.of((byte)1, (byte)2, (byte)3, (byte)4)
     *     .scan((byte)10, (a, b) -> (byte)(a + b))
     *     .toArray();   // [11, 13, 16, 20]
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
    public abstract ByteStream scan(final byte init, final ByteBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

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
     * // Include the initial value in the result
     * ByteStream.of((byte)1, (byte)2, (byte)3)
     *     .scan((byte)10, true, (a, b) -> (byte)(a + b))
     *     .toArray();   // [10, 11, 13, 16]
     *
     * // Exclude the initial value from the result
     * ByteStream.of((byte)1, (byte)2, (byte)3)
     *     .scan((byte)10, false, (a, b) -> (byte)(a + b))
     *     .toArray();   // [11, 13, 16]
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
    public abstract ByteStream scan(final byte init, final boolean initIncluded, final ByteBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream with the values in {@code a} before the elements of this stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)3, (byte)4)
     *     .prepend((byte)1, (byte)2)
     *     .toArray();   // returns [(byte)1, (byte)2, (byte)3, (byte)4]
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
    public abstract ByteStream prepend(final byte... a) throws IllegalStateException;

    /**
     * Returns a stream with the values in {@code a} after the elements of this stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2)
     *     .append((byte)3, (byte)4)
     *     .toArray();   // returns [(byte)1, (byte)2, (byte)3, (byte)4]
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
    public abstract ByteStream append(final byte... a) throws IllegalStateException;

    /**
     * Returns a stream of the elements of this stream, or the values in {@code a} if this stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // With empty stream
     * ByteStream.empty()
     *     .appendIfEmpty((byte)1, (byte)2)
     *     .toArray();   // returns [(byte)1, (byte)2]
     *
     * // With non-empty stream
     * ByteStream.of((byte)10, (byte)20)
     *     .appendIfEmpty((byte)1, (byte)2)
     *     .toArray();   // returns [(byte)10, (byte)20]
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
    public abstract ByteStream appendIfEmpty(final byte... a) throws IllegalStateException;

    /**
     * Collects the elements of this stream into a {@link ByteList} without boxing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteStream.of((byte)1, (byte)2, (byte)3).toByteList();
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
    public abstract ByteList toByteList() throws IllegalStateException;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value.
     * Duplicate keys cause an {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<Byte, String> map = ByteStream.of((byte)1, (byte)2, (byte)3)
     *     .toMap(b -> b, b -> "Value" + b);
     * // Result: {1=Value1, 2=Value2, 3=Value3}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of the map keys
     * @param <V> the type of the map values
     * @param <E> the type of exception thrown by the key mapper
     * @param <E2> the type of exception thrown by the value mapper
     * @param keyMapper a function to produce keys for the map
     * @param valueMapper a function to produce values for the map
     * @return a map of the resulting keys and values
     * @throws IllegalStateException if the stream is already closed or duplicate keys are encountered
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper} is {@code null}
     * @throws E if the key mapper throws an exception
     * @throws E2 if the value mapper throws an exception
     * @see Collectors#toMap(Function, Function)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(Throwables.ByteFunction<? extends K, E> keyMapper,
            Throwables.ByteFunction<? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value. The {@code mapFactory} creates the result map.
     * Duplicate keys cause an {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LinkedHashMap<Byte, String> map = ByteStream.of((byte)3, (byte)1, (byte)2)
     *     .toMap(b -> b, b -> "Value" + b, () -> new LinkedHashMap<Byte, String>());
     * // Result: LinkedHashMap {3=Value3, 1=Value1, 2=Value2} (maintains insertion order)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of the map keys
     * @param <V> the type of the map values
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception thrown by the key mapper
     * @param <E2> the type of exception thrown by the value mapper
     * @param keyMapper a function to produce keys for the map
     * @param valueMapper a function to produce values for the map
     * @param mapFactory a function which returns a new, empty Map into which the results will be inserted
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
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.ByteFunction<? extends K, E> keyMapper,
            Throwables.ByteFunction<? extends V, E2> valueMapper, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value.
     * For duplicate keys, {@code mergeFunction} combines the values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = ByteStream.of((byte)1, (byte)2, (byte)11, (byte)12)
     *     .toMap(b -> b < 10 ? "small" : "large",
     *            b -> (int) b,
     *            Integer::sum);
     * // Result: {small=3, large=23} (HashMap iteration order is unspecified)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of the map keys
     * @param <V> the type of the map values
     * @param <E> the type of exception thrown by the key mapper
     * @param <E2> the type of exception thrown by the value mapper
     * @param keyMapper a function to produce keys for the map
     * @param valueMapper a function to produce values for the map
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
    public abstract <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(Throwables.ByteFunction<? extends K, E> keyMapper,
            Throwables.ByteFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction)
            throws IllegalStateException, IllegalArgumentException, E, E2;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value. The {@code mapFactory} creates the result map.
     * For duplicate keys, {@code mergeFunction} combines the values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TreeMap<String, Integer> map = ByteStream.of((byte)1, (byte)2, (byte)11, (byte)12)
     *     .toMap(b -> b < 10 ? "small" : "large",
     *            b -> (int) b,
     *            Integer::sum,
     *            Suppliers.ofTreeMap());
     * // Result: TreeMap {large=23, small=3} (sorted by key)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the type of the map keys
     * @param <V> the type of the map values
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception thrown by the key mapper
     * @param <E2> the type of exception thrown by the value mapper
     * @param keyMapper a function to produce keys for the map
     * @param valueMapper a function to produce values for the map
     * @param mergeFunction a merge function, used to resolve collisions between values associated with the same key
     * @param mapFactory a function which returns a new, empty Map into which the results will be inserted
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
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.ByteFunction<? extends K, E> keyMapper,
            Throwables.ByteFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Groups the elements by the keys returned by {@code keyMapper}.
     * The {@code downstream} collector reduces each group to a single result.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Long> grouped = ByteStream.of((byte)1, (byte)2, (byte)11, (byte)12, (byte)13)
     *     .groupTo(b -> b < 10 ? "small" : "large", Collectors.counting());
     * // Result: {small=2, large=3}
     * }</pre>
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
     * @throws E if the classifier function throws an exception
     * @see Collectors#groupingBy(Function, Collector)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, D, E extends Exception> Map<K, D> groupTo(Throwables.ByteFunction<? extends K, E> keyMapper,
            final Collector<? super Byte, ?, D> downstream) throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Groups the elements by the keys returned by {@code keyMapper}.
     * The {@code downstream} collector reduces each group to a single result. The {@code mapFactory} creates the result map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TreeMap<String, Long> grouped = ByteStream.of((byte)1, (byte)2, (byte)11, (byte)12, (byte)13)
     *     .groupTo(b -> b < 10 ? "small" : "large",
     *              Collectors.counting(),
     *              Suppliers.ofTreeMap());
     * // Result: TreeMap {large=3, small=2} (sorted by key)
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
     * @throws E if the classifier function throws an exception
     * @see Collectors#groupingBy(Function, Collector, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, D, M extends Map<K, D>, E extends Exception> M groupTo(Throwables.ByteFunction<? extends K, E> keyMapper,
            final Collector<? super Byte, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E;

    /**
     * Combines the elements of this stream using {@code accumulator}.
     * The reduction starts with {@code identity}, which is also the result for an empty stream.
     *
     * <p>The {@code identity} value must be an identity for the {@code accumulator} function, meaning that for all
     * {@code b}, {@code accumulator.applyAsByte(identity, b) == b} (and {@code accumulator.applyAsByte(b, identity) == b}
     * for parallel streams), because parallel execution seeds each active worker with {@code identity} (and returns
     * {@code identity} when the stream is empty). The {@code accumulator} function must be associative (and commutative
     * on parallel streams).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte sum = ByteStream.of((byte)1, (byte)2, (byte)3).reduce((byte)0, (a, b) -> (byte)(a + b));   // 6
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param identity the identity value for the accumulating function
     * @param accumulator an associative (and, for parallel streams, commutative) function for combining the current reduced value and the current stream element
     * @return the reduced value, or {@code identity} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(Object, BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract byte reduce(byte identity, ByteBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines the elements of this stream using {@code accumulator}.
     * The first element supplies the initial value. An empty stream produces an empty optional.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalByte product = ByteStream.of((byte)2, (byte)3, (byte)4)
     *     .reduce((a, b) -> (byte)(a * b));   // OptionalByte[24]
     *
     * OptionalByte max = ByteStream.of((byte)5, (byte)2, (byte)8, (byte)1)
     *     .reduce((a, b) -> a > b ? a : b);   // OptionalByte[8]
     *
     * OptionalByte empty = ByteStream.empty().reduce((a, b) -> (byte)(a + b));   // OptionalByte.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param accumulator the function for combining the current reduced value and the current stream element
     * @return the reduced value, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     */
    @ParallelSupported
    @TerminalOp
    public abstract OptionalByte reduce(ByteBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collects the elements into a mutable result container.
     * The {@code supplier} creates a fresh container and {@code accumulator} adds each element.
     * In parallel, workers can create separate containers. The {@code combiner} merges the
     * second container into the first. It must be associative and compatible with the accumulator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteStream.of((byte)1, (byte)2, (byte)3)
     *     .collect(ByteList::new, ByteList::add, ByteList::addAll);
     * // Result: ByteList [1, 2, 3]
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
    public abstract <R> R collect(Supplier<R> supplier, ObjByteConsumer<? super R> accumulator, BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Collects the elements into a mutable result container.
     * The {@code supplier} creates a fresh container and {@code accumulator} adds each element.
     *
     * <p>Only call this method when the returned type {@code R} is one of these types:
     * {@code Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}.
     * Otherwise, please call {@link #collect(Supplier, ObjByteConsumer, BiConsumer)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteStream.of((byte)1, (byte)2, (byte)3)
     *     .collect(ByteList::new, ByteList::add);
     * // Result: ByteList [1, 2, 3]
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
     *         {@link #collect(Supplier, ObjByteConsumer, BiConsumer)} with an explicit combiner.
     * @see #collect(Supplier, ObjByteConsumer, BiConsumer)
     * @see Stream#collect(Supplier, BiConsumer)
     * @see Stream#collect(Supplier, BiConsumer, BiConsumer)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <R> R collect(Supplier<R> supplier, ObjByteConsumer<? super R> accumulator)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Applies {@code action} to each element.
     *
     * <p>Parallel workers can invoke the action concurrently and in any order.
     * The action must coordinate access to any shared mutable state.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2, (byte)3, (byte)4, (byte)5)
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
    public abstract <E extends Exception> void forEach(Throwables.ByteConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E;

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
     * ByteStream.of((byte)10, (byte)20, (byte)30)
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
    public abstract <E extends Exception> void forEachIndexed(Throwables.IntByteConsumer<E> action)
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
     * boolean hasNegative = ByteStream.of((byte)1, (byte)-2, (byte)3)
     *     .anyMatch(b -> b < 0);   // true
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
    public abstract <E extends Exception> boolean anyMatch(final Throwables.BytePredicate<E> predicate)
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
     * boolean allPositive = ByteStream.of((byte)1, (byte)2, (byte)3)
     *     .allMatch(b -> b > 0);   // true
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
    public abstract <E extends Exception> boolean allMatch(final Throwables.BytePredicate<E> predicate)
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
     * boolean noNegatives = ByteStream.of((byte)1, (byte)2, (byte)3)
     *     .noneMatch(b -> b < 0);   // true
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
    public abstract <E extends Exception> boolean noneMatch(final Throwables.BytePredicate<E> predicate)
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
     * OptionalByte first = ByteStream.of((byte) 1, (byte) 2, (byte) 3).findFirst();  // returns OptionalByte.of((byte) 1)
     * OptionalByte none = ByteStream.empty().findFirst();                            // returns OptionalByte.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return the first element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #first()
     * @see #findAny()
     * @see #findFirst(Throwables.BytePredicate)
     * @see #findAny(Throwables.BytePredicate)
     * @see #last()
     */
    @SequentialOnly
    @TerminalOp
    public OptionalByte findFirst() throws IllegalStateException {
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
     * OptionalByte any = ByteStream.of((byte) 1, (byte) 2, (byte) 3).findAny();  // returns OptionalByte.of((byte) 1)
     * OptionalByte none = ByteStream.empty().findAny();                          // returns OptionalByte.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return the first element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #first()
     * @see #findFirst()
     * @see #findFirst(Throwables.BytePredicate)
     * @see #findAny(Throwables.BytePredicate)
     * @see #last()
     */
    @SequentialOnly
    @TerminalOp
    public OptionalByte findAny() throws IllegalStateException {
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
     * OptionalByte firstEven = ByteStream.of((byte) 1, (byte) 3, (byte) 4, (byte) 6)
     *     .findFirst(x -> x % 2 == 0);                                                             // returns OptionalByte.of((byte) 4)
     * OptionalByte none = ByteStream.of((byte) 1, (byte) 3, (byte) 5).findFirst(x -> x % 2 == 0);  // returns OptionalByte.empty()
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
     * @see #findAny(Throwables.BytePredicate)
     * @see #findLast(Throwables.BytePredicate)
     * @see #findFirst()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalByte findFirst(final Throwables.BytePredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns a matching element, or an empty optional if no element matches.
     *
     * <p>A sequential search returns the first match. A parallel search can return any
     * match, so repeated searches over the same source may give different results.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalByte anyEven = ByteStream.of((byte) 1, (byte) 3, (byte) 4, (byte) 6)
     *     .findAny(x -> x % 2 == 0);                                                             // returns a matching element, e.g. OptionalByte.of((byte) 4)
     * OptionalByte none = ByteStream.of((byte) 1, (byte) 3, (byte) 5).findAny(x -> x % 2 == 0);  // returns OptionalByte.empty()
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
     * @see #findFirst(Throwables.BytePredicate)
     * @see #findLast(Throwables.BytePredicate)
     * @see #findAny()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalByte findAny(final Throwables.BytePredicate<E> predicate)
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
     * OptionalByte lastEven = ByteStream.of((byte) 1, (byte) 3, (byte) 4, (byte) 6)
     *     .findLast(x -> x % 2 == 0);                                                             // returns OptionalByte.of((byte) 6)
     * OptionalByte none = ByteStream.of((byte) 1, (byte) 3, (byte) 5).findLast(x -> x % 2 == 0);  // returns OptionalByte.empty()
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
     * @see #findFirst(Throwables.BytePredicate)
     * @see #findAny(Throwables.BytePredicate)
     * @see #last()
     */
    @Beta
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalByte findLast(final Throwables.BytePredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns the minimum element, or an empty optional if the stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte) 5, (byte) 2, (byte) 8, (byte) 1, (byte) 9).min();                   // returns OptionalByte[1]
     *
     * ByteStream.empty().min();                                                                // returns OptionalByte.empty()
     *
     * // Safe retrieval with default value
     * byte minValue = ByteStream.of((byte) 10, (byte) 20, (byte) 30).min().orElse((byte) 0);   // returns 10
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the minimum element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalByte min() throws IllegalStateException;

    /**
     * Returns the maximum element, or an empty optional if the stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte) 5, (byte) 2, (byte) 8, (byte) 1, (byte) 9).max();                   // returns OptionalByte[9]
     *
     * ByteStream.empty().max();                                                                // returns OptionalByte.empty()
     *
     * // Safe retrieval with default value
     * byte maxValue = ByteStream.of((byte) 10, (byte) 20, (byte) 30).max().orElse((byte) 0);   // returns 30
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the maximum element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalByte max() throws IllegalStateException;

    /**
     * Returns the {@code k}th largest element, or an empty optional if the stream contains
     * fewer than {@code k} elements. The largest element has rank one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the 2nd largest element
     * ByteStream.of((byte) 10, (byte) 30, (byte) 20, (byte) 50, (byte) 40).kthLargest(2);   // returns OptionalByte[40]
     *
     * // Find the largest element (same as max)
     * ByteStream.of((byte) 5, (byte) 2, (byte) 8, (byte) 1).kthLargest(1);   // returns OptionalByte[8]
     *
     * // When k exceeds stream size
     * ByteStream.of((byte) 1, (byte) 2, (byte) 3).kthLargest(5);   // returns OptionalByte.empty()
     * }</pre>
     *
     * <p><b>Note:</b> {@code ByteStream} (like {@code CharStream}) intentionally omits the {@code top(n)} /
     * {@code top(n, Comparator)} family that the other primitive streams ({@code ShortStream}, {@code IntStream},
     * {@code LongStream}, {@code FloatStream}, {@code DoubleStream}) provide — for the small
     * {@code byte} domain the n largest elements are easily obtained otherwise: use {@code sorted()}
     * (ascending) and take the tail, or {@code boxed().top(n)} on the resulting {@code Stream<Byte>}.
     * This is by design.
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; needs only bounded extra memory
     * (a fixed table of 256 counts, or a buffer of at most {@code min(k, 1024)} elements): it never copies or sorts the whole stream.
     *
     * @param k the one-based rank in descending order
     * @return the {@code k}th largest element, or an empty optional if there are fewer than {@code k} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is not positive.
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalByte kthLargest(int k) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the sum of the elements as an {@code int}, or {@code 0} if the stream is empty.
     *
     * <p>The sum is accumulated in a {@code long} and then converted to {@code int}. For empty streams, returns 0.
     *
     * <p><b>Note:</b> if the accumulated long sum is outside the {@code int} range, an
     * {@link ArithmeticException} is thrown during conversion. That takes only about 17 million bytes: 16,909,321
     * elements of {@code 127}, or 16,777,217 elements of {@code -128}, which is an ordinary file size for
     * {@link #of(java.io.InputStream)}. {@code summaryStatistics().getSum()} returns the same total as a {@code long}
     * and cannot overflow in practice.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int total = ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).sum();   // returns 15
     *
     * // Sum of byte array
     * byte[] data = {10, 20, 30, 40};
     * int sum = ByteStream.of(data).sum();   // returns 100
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the sum of the elements, or zero if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the sum is outside the {@code int} range
     * @see #summaryStatistics()
     * @see #average()
     * @see #reduce(byte, ByteBinaryOperator)
     */
    @SequentialOnly
    @TerminalOp
    public abstract int sum() throws IllegalStateException, ArithmeticException;

    /**
     * Returns the arithmetic mean of the elements, or an empty optional if the stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).average();   // returns OptionalDouble[3.0]
     *
     * ByteStream.of((byte) 10, (byte) 20, (byte) 30).average();                    // returns OptionalDouble[20.0]
     *
     * ByteStream.empty().average();                                                // returns OptionalDouble.empty()
     *
     * // Safe retrieval with default value
     * double avg = ByteStream.of((byte) 100, (byte) 50).average().orElse(0.0);     // returns 75.0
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
     * ByteSummaryStatistics stats = ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).summaryStatistics();
     * System.out.println("Count: " + stats.getCount());      // count is 5
     * System.out.println("Sum: " + stats.getSum());          // sum is 15
     * System.out.println("Min: " + stats.getMin());          // min is 1
     * System.out.println("Max: " + stats.getMax());          // max is 5
     * System.out.println("Average: " + stats.getAverage());  // average is 3.0
     * }</pre>
     *
     * <p>For a direct {@link #repeat(byte, long)} source, this operation computes the statistics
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
    public abstract ByteSummaryStatistics summaryStatistics() throws IllegalStateException;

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
     * Pair<ByteSummaryStatistics, Optional<Map<Percentage, Byte>>> result =
     *     ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).summaryStatisticsAndPercentiles();
     * ByteSummaryStatistics stats = result.left();
     * Optional<Map<Percentage, Byte>> percentiles = result.right();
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
    public abstract Pair<ByteSummaryStatistics, Optional<Map<Percentage, Byte>>> summaryStatisticsAndPercentiles() throws IllegalStateException;

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p>This is an intermediate operation. The merge itself pulls elements sequentially, while preserving parallel mode if this stream is parallel.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)3, (byte)5)
     *     .mergeWith(ByteStream.of((byte)2, (byte)4, (byte)6), (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // [1, 2, 3, 4, 5, 6]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly sequential merge} (preserves parallel mode for downstream stages); does not buffer elements in memory.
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
    public abstract ByteStream mergeWith(final ByteStream b, final ByteBiFunction<MergeResult> nextSelector)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2, (byte)3)
     *           .zipWith(ByteStream.of((byte)10, (byte)20, (byte)30, (byte)40),
     *                    (a, b) -> (byte)(a + b))
     *           .toArray();   // returns [(byte)11, (byte)22, (byte)33]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the ByteStream to be combined with the current ByteStream. Must be {@code non-null}. Will be closed along with this ByteStream.
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     * @see #zipWith(ByteStream, byte, byte, ByteBinaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream zipWith(ByteStream b, ByteBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p>The resulting stream will have the length of the shortest of the three streams.
     * If any stream is longer, its remaining elements are ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2, (byte)3)
     *           .zipWith(ByteStream.of((byte)10, (byte)20), ByteStream.of((byte)100, (byte)100),
     *                    (a, b, c) -> (byte)(a + b + c))
     *           .toArray();   // returns [(byte)111, (byte)122]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the second ByteStream to be combined with the current ByteStream. Will be closed along with this ByteStream.
     * @param c the third ByteStream to be combined with the current ByteStream. Will be closed along with this ByteStream.
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     * @see #zipWith(ByteStream, ByteStream, byte, byte, byte, ByteTernaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream zipWith(ByteStream b, ByteStream c, ByteTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2, (byte)3)
     *           .zipWith(ByteStream.of((byte)10), (byte)0, (byte)0, (a, b) -> (byte)(a + b))
     *           .toArray();   // returns [(byte)11, (byte)2, (byte)3]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the ByteStream to be combined with the current ByteStream. Will be closed along with this ByteStream.
     * @param valueForNoneA the default value after this stream is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream zipWith(ByteStream b, byte valueForNoneA, byte valueForNoneB, ByteBinaryOperator zipFunction)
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
     * ByteStream.of((byte)1, (byte)2, (byte)3)
     *           .zipWith(ByteStream.of((byte)10), ByteStream.of((byte)100),
     *                    (byte)0, (byte)0, (byte)0,
     *                    (a, b, c) -> (byte)(a + b + c))
     *           .toArray();   // returns [(byte)111, (byte)2, (byte)3]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the second ByteStream to be combined with the current ByteStream. Will be closed along with this ByteStream.
     * @param c the third ByteStream to be combined with the current ByteStream. Will be closed along with this ByteStream.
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
    public abstract ByteStream zipWith(ByteStream b, ByteStream c, byte valueForNoneA, byte valueForNoneB, byte valueForNoneC, ByteTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream in which each {@code byte} value is converted to {@code int}.
     * The conversion preserves the sign of each value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2, (byte)3).asIntStream().toArray();   // [1, 2, 3]
     * }</pre>
     *
     * <p><b>Note:</b> {@code byte} widens directly only to {@code int} here, by design. To continue widening
     * to {@code long}/{@code double}, chain on the returned {@link IntStream} (e.g.
     * {@code asIntStream().asLongStream()}); {@code ByteStream} deliberately does not duplicate the full
     * widening ladder.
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
     * Returns a stream in which each {@code byte} value is boxed as a {@link Byte}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stream<Byte> boxedStream = ByteStream.of((byte)1, (byte)2, (byte)3)
     *     .boxed();   // returns Stream<Byte> containing [1, 2, 3]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a stream of the boxed values
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<Byte> boxed() throws IllegalStateException;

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
     * try (ByteStream stream = ByteStream.of((byte) 1, (byte) 2, (byte) 3)) {
     *     ByteIterator iter = stream.iterator();
     *
     *     while (iter.hasNext()) {
     *         byte value = iter.nextByte();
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
    public ByteIterator iterator() throws IllegalStateException {
        assertNotClosed();

        warnIfCloseHandlers();

        return iteratorEx();
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    abstract ByteIteratorEx iteratorEx() throws IllegalStateException;

    // Internal traversal must not mark a private cycle as retained. Preserve acquisition
    // hooks on custom streams and leave any previously exposed cursor marked.
    final ByteIteratorEx iteratorForPipeline() {
        if (getClass() == IteratorByteStream.class || this instanceof ParallelIteratorByteStream) {
            assertNotClosed();
            return ((IteratorByteStream) this).elements;
        }
        return iteratorEx();
    }

    /**
     * Returns an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream empty = ByteStream.empty();
     * long count = empty.count();   // 0
     *
     * // An absent payload contributes no bytes.
     * byte[] payload = null;
     * ByteStream bytes = payload == null ? ByteStream.empty() : ByteStream.of(payload);
     * bytes.toArray();   // []
     * }</pre>
     *
     * @return an empty stream
     * @see #ofNullable(Byte)
     */
    public static ByteStream empty() {
        return new ArrayByteStream(N.EMPTY_BYTE_ARRAY, true, null);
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
     * // Lazy creation — stream is built when first traversed
     * ByteStream stream = ByteStream.defer(() -> ByteStream.of((byte)1, (byte)2, (byte)3));
     * stream.toArray();   // [1, 2, 3]
     *
     * AtomicInteger loads = new AtomicInteger();
     * ByteStream deferred = ByteStream.defer(() -> {
     *     loads.incrementAndGet();
     *     return ByteStream.of((byte) 1, (byte) 2);
     * });
     * // Closing an unused stream leaves the supplier untouched.
     * deferred.close();
     * loads.get();   // returns 0
     * }</pre>
     *
     * @param supplier the supplier of the input stream
     * @return a sequential stream that obtains its input on demand
     * @throws IllegalArgumentException if {@code supplier} is {@code null}
     * @see Stream#defer(Supplier)
     */
    public static ByteStream defer(final Supplier<? extends ByteStream> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        // deep review 2026-11-30 (round 6, primitive defer): as Stream.defer (round 5, S-11) - the close handler never
        // invokes the supplier. Closing an untraversed deferred stream (close(), or an ordinary limit(0).toArray()) used
        // to call the supplier only to close what it returned, and a failing supplier made close() throw.
        final DeferredSupplier<ByteStream> deferred = deferredSupplier(supplier);

        final ByteIteratorEx.DeferredIterator iter = ByteIteratorEx.deferEx(() -> {
            final ByteStream source = deferred.get(); // null also when the deferred stream is already closed

            return source == null ? ByteIteratorEx.empty() : source.iteratorEx();
        });

        // deep review 2026-11-30 (round 6, primitive defer): as Stream.defer (round 5, S-12) - the handler also stops the
        // iterator, first, so that it is stopped even if closing the supplied stream fails. An iterator obtained before
        // close() went on delivering the elements of the closed supplied stream (or, first asked after the close, failed
        // with IllegalStateException); it now reports no further elements. Run-once: a derived stage reaches the handler
        // both through its inherited handlers and through the deferred stream's own close().
        final ByteStream result = ByteStream.of(iter).onClose(deferred.closeHandler(iter));

        deferred.setDeferredStream(result);

        return result;
    }

    /**
     * Returns a stream containing the unboxed value of {@code e}, or an empty stream if {@code e} is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Byte value = Byte.valueOf((byte)42);
     * ByteStream.ofNullable(value).toArray();   // [(byte)42]
     *
     * Byte nullValue = null;
     * ByteStream.ofNullable(nullValue).count();   // 0
     *
     * // Useful for optional values
     * Byte maybeByte = Map.of("a", (byte) 1).get("b");
     * ByteStream stream = ByteStream.ofNullable(maybeByte);
     * }</pre>
     *
     * @param e the element to include, or {@code null} for an empty stream
     * @return a stream containing zero or one element
     * @see #empty()
     * @see #of(byte...)
     */
    public static ByteStream ofNullable(final Byte e) {
        return e == null ? empty() : of(e);
    }

    /**
     * Returns a stream over the array in index order.
     * A {@code null} or empty array produces an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2, (byte)3).toArray();   // [1, 2, 3]
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @return a stream of the values in the array
     */
    public static ByteStream of(final byte... a) {
        return N.isEmpty(a) ? empty() : new ArrayByteStream(a);
    }

    /**
     * Returns a stream over the specified array range, from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). A {@code null} array has length zero.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] arr = {1, 2, 3, 4, 5};
     * ByteStream.of(arr, 1, 4).toArray();   // [2, 3, 4]
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @param fromIndex the inclusive start index
     * @param toIndex the exclusive end index
     * @return a stream of the values in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex} exceeds the array length, or {@code fromIndex > toIndex}
     */
    public static ByteStream of(final byte[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : new ArrayByteStream(a, fromIndex, toIndex);
    }

    /**
     * Returns a stream over the array in index order.
     * A {@code null} or empty array produces an empty stream.
     * Each {@code null} element contributes {@code 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Byte[] bytes = {Byte.valueOf((byte)1), Byte.valueOf((byte)2), Byte.valueOf((byte)3)};
     * ByteStream.of(bytes).toArray();   // [1, 2, 3]
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @return a stream of the unboxed values in the array
     */
    public static ByteStream of(final Byte[] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).mapToByte(FB.unbox());
    }

    /**
     * Returns a stream over the specified array range, from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). A {@code null} array has length zero.
     * Each {@code null} element contributes {@code 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Byte[] bytes = {Byte.valueOf((byte)1), Byte.valueOf((byte)2), Byte.valueOf((byte)3), Byte.valueOf((byte)4)};
     * ByteStream.of(bytes, 1, 3).toArray();   // [2, 3]
     * }</pre>
     *
     * @param a the source array, which may be {@code null}
     * @param fromIndex the inclusive start index
     * @param toIndex the exclusive end index
     * @return a stream of the unboxed values in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex} exceeds the array length, or {@code fromIndex > toIndex}
     */
    public static ByteStream of(final Byte[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : Stream.of(a, fromIndex, toIndex).mapToByte(FB.unbox());
    }

    /**
     * Returns a stream over the collection in iteration order.
     * A {@code null} or empty collection produces an empty stream.
     * Each {@code null} element contributes {@code 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Byte> list = Arrays.asList((byte)1, (byte)2, (byte)3);
     * ByteStream.of(list).toArray();   // [1, 2, 3]
     * }</pre>
     *
     * @param c the source collection, which may be {@code null}
     * @return a stream of the unboxed values in the collection
     */
    public static ByteStream of(final Collection<? extends Byte> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        final List<?> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            final Object value = copies.getFirst();
            if (value == null || value instanceof Byte) {
                return repeat(value == null ? (byte) 0 : (Byte) value, copies.size());
            }
        }

        return Stream.of(ObjIteratorEx.ofCollectionIterator(c)).mapToByte(FB.unbox());
    }

    /**
     * Returns a stream over the remaining elements of {@code iterator}.
     * A {@code null} iterator produces an empty stream. Traversal advances the supplied
     * iterator, so do not use it independently while the stream is open. A short-circuiting
     * operation may leave elements unread. Closing the stream does not drain the iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2, (byte)3);
     * ByteStream.of(iter).toArray();   // [1, 2, 3]
     * }</pre>
     *
     * @param iterator the source iterator, which may be {@code null}
     * @return a stream over the remaining elements
     */
    public static ByteStream of(final ByteIterator iterator) {
        return iterator == null ? empty() : new IteratorByteStream(iterator);
    }

    /**
     * Returns a stream over the remaining values of {@code buf}, from its current
     * position (inclusive) to its limit (exclusive). A {@code null} buffer produces an empty stream.
     *
     * <p>The window {@code [position, limit)} is fixed when this method is called. The elements are read from the
     * buffer when the stream is traversed (directly from its backing array when {@link ByteBuffer#hasArray()} is
     * {@code true}, otherwise by absolute {@code get(int)} on a {@link ByteBuffer#duplicate() duplicate} taken when this
     * method is called), so the stream is a live view of that window: a write to the buffer is seen by elements not
     * yet read. This method never changes the buffer's position or limit, and changing them afterwards (for example
     * with {@code limit(n)}, {@code flip()} or {@code clear()}) does not affect the stream, so the buffer remains
     * usable right away. For a buffer without an accessible backing array, exhaustion or stream closure
     * releases the stream's reference to the duplicate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteBuffer buffer = ByteBuffer.wrap(new byte[]{1, 2, 3});
     * ByteStream stream = ByteStream.of(buffer);
     * // Stream of bytes [1, 2, 3]
     * }</pre>
     *
     * @param buf the source buffer, which may be {@code null}
     * @return a stream over the remaining values in the buffer
     */
    public static ByteStream of(final ByteBuffer buf) {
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
            return IntStream.empty().mapToByte(i -> (byte) 0);
        }

        // Read through a duplicate taken now: it shares the content (so the stream stays a live view) but has its own
        // position and limit, so a later limit(n)/flip()/clear() on the caller's buffer cannot shrink the window under
        // the stream - get(int) checks the CURRENT limit and would throw mid-traversal. The array path above is immune.
        final BufferWindow<ByteBuffer> window = new BufferWindow<>(buf.duplicate());

        return new IteratorByteStream(new ByteIteratorEx() {
            @Override
            public boolean hasNext() {
                return window.view() != null;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                final byte result = window.current().get(window.position());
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
            public byte[] toArray() {
                final ByteBuffer current = window.view();
                if (current == null) {
                    return N.EMPTY_BYTE_ARRAY;
                }

                final byte[] result = new byte[current.limit() - window.position()];
                current.get(window.position(), result);
                window.run();
                return result;
            }

            @Override
            public ByteList toList() {
                return ByteList.of(toArray());
            }

            @Override
            public void closeResource() {
                window.run();
            }
        }, mergeCloseHandlers(window, null));
    }

    /**
     * Returns a ByteStream that reads bytes from the specified file. The underlying
     * {@code FileInputStream} is opened immediately and is closed automatically when
     * the returned stream is closed.
     *
     * <p>For correct resource cleanup, callers should use the returned stream with
     * try-with-resources or otherwise ensure {@link ByteStream#close()} is invoked.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (ByteStream stream = ByteStream.of(new File("data.bin"))) {
     *     byte[] bytes = stream.toArray();
     * }
     * }</pre>
     *
     * <p>After the file is opened, reading is deferred until the returned stream is consumed. Consumption throws {@link UncheckedIOException} if reading from the file fails.</p>
     *
     * @param file the file to read from
     * @return a new ByteStream over the bytes read from {@code file}
     * @throws IllegalArgumentException if {@code file} is {@code null} or a directory
     * @throws UncheckedIOException if the file cannot be opened for reading
     */
    public static ByteStream of(final File file) throws IllegalArgumentException, UncheckedIOException {
        return of(IOUtil.newFileInputStream(file), true);
    }

    /**
     * Returns a ByteStream that reads bytes from the specified {@link InputStream}.
     * The input stream is <b>not</b> closed when the returned stream is closed —
     * the caller retains ownership of {@code is}. Returns an empty stream if
     * {@code is} is {@code null}.
     *
     * <p>To have the underlying input stream closed automatically, use
     * {@link #of(InputStream, boolean) of(is, true)} or {@link #of(File)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * InputStream is = new ByteArrayInputStream(new byte[]{1, 2, 3});
     * ByteStream stream = ByteStream.of(is);
     * byte[] bytes = stream.toArray();   // [1, 2, 3]
     * }</pre>
     *
     * <p>Reading starts on demand. A short-circuiting operation can read ahead of the bytes it returns.
     * Closing the stream discards unread buffered bytes and detaches the input, even if the caller owns it.
     * An I/O failure during traversal is reported as an {@link UncheckedIOException}.
     * A {@code read} call that returns {@code 0} (which only a non-conforming or non-blocking {@code InputStream} does) is treated as the
     * end of the input, like {@code -1}.</p>
     *
     * @param is the input stream to read from (may be {@code null})
     * @return a new ByteStream over the bytes read from {@code is}, or an empty
     *         stream if {@code is} is {@code null}
     * @see #of(InputStream, boolean)
     */
    public static ByteStream of(final InputStream is) {
        return of(is, false);
    }

    /**
     * Returns a ByteStream reading bytes from the specified InputStream with configurable auto-close behavior.
     * This is a static factory method that allows control over whether the underlying input stream should be
     * automatically closed when the ByteStream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Auto-close the input stream when ByteStream is closed
     * try (InputStream is = new FileInputStream("data.bin");
     *      ByteStream stream = ByteStream.of(is, true)) {
     *     byte[] bytes = stream.toArray();
     * } // closes the input stream automatically
     *
     * // Keep input stream open after ByteStream is closed
     * try (InputStream sharedStream = new FileInputStream("data.bin")) {
     *     byte[] first = ByteStream.of(sharedStream, false).limit(4).toArray();
     *     // The caller still owns sharedStream.
     * }
     * }</pre>
     *
     * <p>Reading starts on demand. A short-circuiting operation can read ahead of the bytes it returns.
     * Closing the stream discards unread buffered bytes and detaches the input, even if the caller owns it.
     * An I/O failure during traversal is reported as an {@link UncheckedIOException}.
     * A {@code read} call that returns {@code 0} (which only a non-conforming or non-blocking {@code InputStream} does) is treated as the
     * end of the input, like {@code -1}.</p>
     *
     * @param is the input stream to read from (may be {@code null})
     * @param closeInputStreamWhenStreamIsClosed if {@code true}, the input stream will be closed when the ByteStream is closed;
     *                                           if {@code false}, the input stream remains open
     * @return a new ByteStream consisting of bytes read from the specified InputStream, or an empty stream if {@code is} is {@code null}
     * @see #of(InputStream)
     * @see #of(File)
     */
    public static ByteStream of(final InputStream is, final boolean closeInputStreamWhenStreamIsClosed) {
        if (is == null) {
            return empty();
        }

        final InputCursor<InputStream, byte[]> input = new InputCursor<>(is, closeInputStreamWhenStreamIsClosed, byte[]::new, InputStream::read);

        return new IteratorByteStream(new ByteIteratorEx() {
            @Override
            public boolean hasNext() throws UncheckedIOException {
                return input.nextBlock() != null;
            }

            @Override
            public byte nextByte() throws UncheckedIOException, NoSuchElementException {
                final var block = input.nextBlock();
                if (block == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return block[input.index++];
            }

            @Override
            public void advance(final long n) throws UncheckedIOException {
                input.advance(n, null);
            }

            @Override
            void advanceResumably(final long n, final long[] left) throws UncheckedIOException {
                input.advance(n, left);
            }

            @Override
            public long count() throws UncheckedIOException {
                return input.count();
            }

            @Override
            public byte[] toArray() throws UncheckedIOException {
                return input.readRemaining(N.EMPTY_BYTE_ARRAY);
            }

            @Override
            public ByteList toList() throws UncheckedIOException {
                final byte[] rest = toArray();
                return rest.length == 0 ? new ByteList() : ByteList.of(rest);
            }

            @Override
            public void closeResource() {
                input.run();
            }
        }, mergeCloseHandlers(input, null));
    }

    private static final Function<byte[][], ByteStream> flattMapper = ByteStream::flatten;

    /**
     * Returns a stream of the array elements in row order.
     * A {@code null} array produces an empty stream. Null rows are treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[][] array = {{1, 2}, {3, 4, 5}};
     * ByteStream.flatten(array).toArray();   // [1, 2, 3, 4, 5]
     * }</pre>
     *
     * @param a the two-dimensional array to flatten
     * @return a stream of the flattened elements
     */
    public static ByteStream flatten(final byte[][] a) {
        return concat(a);
    }

    /**
     * Returns a stream of the array elements in row order or column order.
     * Skips missing positions in shorter rows.
     * A {@code null} array produces an empty stream. Null rows are treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[][] array = {{1, 2}, {3, 4}};
     * ByteStream.flatten(array, false).toArray();  // [1, 2, 3, 4] (row by row)
     * ByteStream.flatten(array, true).toArray();   // [1, 3, 2, 4] (column by column)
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
    public static ByteStream flatten(final byte[][] a, final boolean vertically) {
        if (!vertically) {
            return concat(a);
        } else if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            return of(a[0]);
        }

        final VerticalCursor<byte[]> cursor = new VerticalCursor<>(a);
        if (!cursor.hasNext()) {
            return empty();
        }

        return of(new ByteIteratorEx() {
            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            @Override
            public byte nextByte() {
                final byte[] row = cursor.nextRow();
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
            public ByteList toList() {
                if (!cursor.hasNext()) {
                    return new ByteList();
                }

                final byte[] result = new byte[checkedArraySize(cursor.remaining)];
                for (int i = 0; i < result.length; i++) {
                    result[i] = nextByte();
                }
                cursor.count();
                return ByteList.of(result);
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
     * byte[][] array = {{1, 2}, {3}};
     * ByteStream.flatten(array, (byte)0, false).toArray();  // [1, 2, 3, 0] (row by row with padding)
     * ByteStream.flatten(array, (byte)0, true).toArray();   // [1, 3, 2, 0] (column by column with padding)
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
    public static ByteStream flatten(final byte[][] a, final byte valueForAlignment, final boolean vertically) {
        if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            // Sized from the rows at this call, like the vertical walk: a single row is taken here, as is.
            return of(a[0]);
        }

        final PaddedCursor<byte[]> cursor = new PaddedCursor<>(a, vertically);
        if (!cursor.hasNext()) {
            return empty();
        }

        return of(new ByteIteratorEx() {
            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            @Override
            public byte nextByte() {
                final byte[] row = cursor.nextRow();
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
            public ByteList toList() {
                if (!cursor.hasNext()) {
                    return new ByteList();
                }

                final byte[] result = new byte[checkedArraySize(cursor.remaining)];
                if (!vertically) {
                    cursor.copyRows(result, valueForAlignment == 0 ? null : (from, to) -> Arrays.fill(result, from, to, valueForAlignment));
                } else {
                    for (int i = 0; i < result.length; i++) {
                        result[i] = nextByte();
                    }
                }
                cursor.count();
                return ByteList.of(result);
            }
        });
    }

    /**
     * Returns a stream of the elements of the three-dimensional array in nested index order.
     * A {@code null} array produces an empty stream. Null subarrays at any level are treated as empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[][][] array = {{{1, 2}, {3}}, {{4, 5}}};
     * ByteStream.flatten(array).toArray();   // [1, 2, 3, 4, 5]
     * }</pre>
     *
     * @param a the three-dimensional array to flatten
     * @return a stream of the flattened elements
     */
    public static ByteStream flatten(final byte[][][] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).flatMapToByte(flattMapper);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code 1}.
     * The stream stops before {@code endExclusive}.
     * The stream is empty if {@code startInclusive >= endExclusive}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.range((byte)1, (byte)5).toArray();   // [1, 2, 3, 4]
     * }</pre>
     *
     * <p>This range is already sorted. Direct calls to {@link #sum()}, {@link #average()},
     * {@link #summaryStatistics()} and {@link #kthLargest(int)} take constant time.
     *
     * @param startInclusive the first value of a nonempty range
     * @param endExclusive the exclusive end of the range
     * @return a stream of values in the specified range
     */
    public static ByteStream range(final byte startInclusive, final byte endExclusive) {
        return range(startInclusive, endExclusive, (byte) 1);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code by}.
     * The stream stops before {@code endExclusive}.
     * A step pointing away from the end produces an empty stream.
     * Equal bounds produce an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.range((byte)0, (byte)10, (byte)2).toArray();   // [0, 2, 4, 6, 8]
     * ByteStream.range((byte)10, (byte)0, (byte)-2).toArray();  // [10, 8, 6, 4, 2]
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
    public static ByteStream range(final byte startInclusive, final byte endExclusive, final byte by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("'by' cannot be zero");
        }

        if (endExclusive == startInclusive || (endExclusive > startInclusive) != (by > 0)) {
            return empty();
        }

        final int span = endExclusive - startInclusive;
        final int count = span / by + (span % by == 0 ? 0 : 1);
        return new IteratorByteStream(new RangeIterator(startInclusive, by, count), by > 0, null);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code 1}.
     * The stream includes {@code endInclusive} if a step lands on it.
     * The stream is empty if {@code startInclusive > endInclusive}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.rangeClosed((byte)1, (byte)5).toArray();   // [1, 2, 3, 4, 5]
     * }</pre>
     *
     * <p>This range is already sorted. Direct calls to {@link #sum()}, {@link #average()},
     * {@link #summaryStatistics()} and {@link #kthLargest(int)} take constant time.
     *
     * @param startInclusive the first value of a nonempty range
     * @param endInclusive the inclusive end of the range
     * @return a stream of values in the specified range
     */
    public static ByteStream rangeClosed(final byte startInclusive, final byte endInclusive) {
        return rangeClosed(startInclusive, endInclusive, (byte) 1);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code by}.
     * The stream includes {@code endInclusive} if a step lands on it.
     * A step pointing away from the end produces an empty stream.
     * Equal bounds produce one element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.rangeClosed((byte)0, (byte)10, (byte)2).toArray();   // [0, 2, 4, 6, 8, 10]
     * ByteStream.rangeClosed((byte)10, (byte)0, (byte)-2).toArray();  // [10, 8, 6, 4, 2, 0]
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
    public static ByteStream rangeClosed(final byte startInclusive, final byte endInclusive, final byte by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("'by' cannot be zero");
        }

        if (endInclusive == startInclusive) {
            return new ArrayByteStream(new byte[] { startInclusive }, true, null); // one element: trivially sorted
        } else if ((endInclusive > startInclusive) != (by > 0)) {
            return empty();
        }

        final int count = (endInclusive - startInclusive) / by + 1;
        return new IteratorByteStream(new RangeIterator(startInclusive, by, count), by > 0, null);
    }

    // Only the direct range cursor qualifies. An intermediate operation may need to
    // invoke a user callback for each value even when the endpoints are known.
    static final class RangeIterator extends ByteIteratorEx implements PrimitiveSeries<Byte> {
        private final int by;
        private int next;
        private int remaining;

        private RangeIterator(final int start, final int by, final int count) {
            next = start;
            this.by = by;
            remaining = count;
        }

        @Override
        public Byte boxedAt(final long index) {
            return rawAt(index);
        }

        byte rawAt(final long index) {
            return (byte) (next + index * by);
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
        public byte nextByte() throws NoSuchElementException {
            if (remaining == 0) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final byte value = (byte) next;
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

        ByteSummaryStatistics drainStatistics() {
            if (remaining == 0) {
                return new ByteSummaryStatistics();
            }

            final int size = remaining;
            final byte first = (byte) next;
            final byte last = (byte) (next + (size - 1) * by);
            return new ByteSummaryStatistics(size, by > 0 ? first : last, by > 0 ? last : first, drainSum());
        }

        @Override
        public byte[] toArray() {
            final byte[] result = new byte[remaining];
            int value = next;
            for (int i = 0; i < result.length; i++, value += by) {
                result[i] = (byte) value;
            }

            remaining = 0;
            return result;
        }

        @Override
        public ByteList toList() {
            return remaining == 0 ? new ByteList() : ByteList.of(toArray());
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
     * ByteStream.repeat((byte)7, 3).toArray();   // [7, 7, 7]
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
    public static ByteStream repeat(final byte element, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return empty();
        } else if (n < 10) {
            return new ArrayByteStream(Array.repeat(element, (int) n), true, null);
        }

        class RepeatIterator extends ByteIteratorEx implements RepeatedIntegral, RepeatedPrimitive<Byte> {
            private long cnt = n;

            @Override
            RepeatedPrimitive<Byte> repeatedSource() {
                return this;
            }

            @Override
            public Byte boxedAt(final long index) {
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
            public byte nextByte() throws NoSuchElementException {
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
            public byte[] toArray() throws IllegalStateException {
                if (cnt == 0) {
                    return N.EMPTY_BYTE_ARRAY;
                }

                if (cnt > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + cnt);
                }

                final byte[] result = new byte[(int) cnt];

                if (element != 0) {
                    Arrays.fill(result, element);
                }

                cnt = 0;

                return result;
            }

            @Override
            public ByteList toList() throws IllegalStateException {
                if (cnt <= 0) {
                    return new ByteList();
                }

                return ByteList.of(toArray());
            }
        }

        return new IteratorByteStream(new RepeatIterator(), true, null);
    }

    /**
     * Returns an infinite stream of uniformly distributed pseudorandom {@code byte} values
     * over the full range of the type. The source uses {@link java.util.concurrent.ThreadLocalRandom}.
     *
     * <p><b>Source of randomness:</b> each value is drawn from
     * {@link java.util.concurrent.ThreadLocalRandom#current()} of the thread that pulls it, so the stream is fast
     * and does not contend across threads. The values are <b>not</b> cryptographically secure and cannot be
     * seeded; callers that need unpredictable values should use {@link java.security.SecureRandom} directly, and
     * callers that need a reproducible sequence can pass their own generator to {@link #generate(ByteSupplier)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.random().limit(5).forEach(System.out::println);   // prints 5 random bytes
     *
     * // Count positive bytes among 1000 random samples
     * long positiveCount = ByteStream.random().limit(1000).filter(b -> b > 0).count();
     * }</pre>
     *
     * @return an infinite stream of pseudorandom {@code byte} values
     * @see #generate(ByteSupplier)
     */
    public static ByteStream random() {
        final int bound = Byte.MAX_VALUE - Byte.MIN_VALUE + 1;

        return generate(() -> (byte) (ThreadLocalRandom.current().nextInt(bound) + Byte.MIN_VALUE));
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
     * // Iterate over bytes from an external source
     * byte[] src = {1, 2, 3, 4, 5};
     * int[] idx = {0};
     * ByteStream.iterate(() -> idx[0] < src.length, () -> src[idx[0]++])
     *     .toArray();   // [1, 2, 3, 4, 5]
     * }</pre>
     *
     * @param hasNext a supplier that determines whether to produce another element
     * @param next the supplier of successive elements
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code next} is {@code null}.
     * @see Stream#iterate(BooleanSupplier, Supplier)
     */
    public static ByteStream iterate(final BooleanSupplier hasNext, final ByteSupplier next) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(next, cs.next);

        return of(ByteIterator.generate(hasNext, next));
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
     * MutableByte count = MutableByte.of((byte)0);
     * ByteStream.iterate((byte)1, () -> count.incrementAndGet() < 5, x -> (byte)(x * 2))
     *     .toArray();   // [1, 2, 4, 8]
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext a supplier that determines whether to produce another element
     * @param f a function that computes the next candidate from the preceding value
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, BooleanSupplier, UnaryOperator)
     */
    public static ByteStream iterate(final byte init, final BooleanSupplier hasNext, final ByteUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return of(ByteIterator.generate(hasNext, new ByteSupplier() {
            private byte value = init;
            private boolean first = true;

            @Override
            public byte getAsByte() {
                if (first) {
                    first = false;
                } else {
                    value = f.applyAsByte(value);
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
     * ByteStream.iterate((byte)1, x -> x < 10, x -> (byte)(x * 2)).toArray();   // [1, 2, 4, 8]
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext a predicate that tests each candidate before it is emitted
     * @param f a function that computes the next candidate from the preceding value
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, Predicate, UnaryOperator)
     */
    public static ByteStream iterate(final byte init, final BytePredicate hasNext, final ByteUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        final class ConditionalIterator extends ByteIteratorEx {
            private BytePredicate condition;
            private ByteUnaryOperator step;
            private byte candidate;
            private byte state = UNTESTED;

            ConditionalIterator(final byte seed, final BytePredicate condition, final ByteUnaryOperator step) {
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
                        candidate = step.applyAsByte(candidate);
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
            public byte nextByte() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return candidate;
            }
        }

        return new IteratorByteStream(new ConditionalIterator(init, hasNext, f));
    }

    /**
     * Returns an infinite stream starting with {@code init}. Each subsequent element is
     * the result of applying {@code f} to the preceding element.
     *
     * <p>Calling this iterator's {@code nextByte()} from {@code f} throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.iterate((byte)1, x -> (byte)(x * 2)).limit(5).toArray();   // [1, 2, 4, 8, 16]
     * }</pre>
     *
     * @param init the initial value
     * @param f a function that computes the next candidate from the preceding value
     * @return an infinite stream of the generated elements
     * @throws IllegalArgumentException if {@code f} is {@code null}
     * @see Stream#iterate(Object, UnaryOperator)
     */
    public static ByteStream iterate(final byte init, final ByteUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(f, cs.f);

        return new IteratorByteStream(new ByteIteratorEx() {
            private byte cur = init;
            // The seed is already available. Only later reads need a call to the step function.
            private byte state = BUFFERED;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public byte nextByte() {
                if (state == UNBUFFERED) {
                    state = SELECTING;
                    try {
                        cur = f.applyAsByte(cur);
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
     * ByteStream.generate(() -> (byte)42).limit(3).toArray();   // [42, 42, 42]
     * }</pre>
     *
     * @param s the supplier of successive elements
     * @return an infinite stream of the supplied elements
     * @throws IllegalArgumentException if {@code s} is {@code null}
     * @see Stream#generate(Supplier)
     */
    public static ByteStream generate(final ByteSupplier s) throws IllegalArgumentException {
        N.checkArgNotNull(s, cs.s);

        return new IteratorByteStream(new ByteIteratorEx() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public byte nextByte() {
                return s.getAsByte();
            }
        });
    }

    /**
     * Returns a stream that traverses the supplied arrays in order, one at a time.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] arr1 = {1, 2};
     * byte[] arr2 = {3, 4};
     * ByteStream.concat(arr1, arr2).toArray();   // [1, 2, 3, 4]
     * }</pre>
     *
     * @param a the arrays of bytes to concatenate; may be {@code null} or empty, and {@code null} arrays are skipped. The
     *        arrays are not copied: each one is read when the traversal reaches it
     * @return a ByteStream containing all the bytes from the input arrays in order
     * @see Stream#concat(Object[][])
     */
    @SafeVarargs
    public static ByteStream concat(final byte[]... a) {
        // No of(a[0]) shortcut for a single row (review 2026-11-26): rows are read when they are traversed, as in
        // r148, so a row replaced in the outer array before traversal is the one returned.
        if (N.isEmpty(a)) {
            return empty();
        }

        // A constructor argument avoids retaining the caller's outer array in a synthetic
        // field. Once the last row is selected, only that row is needed.
        final class Rows extends ByteIteratorEx {
            private byte[][] rows;
            private byte[] current;
            private int next;
            private int cursor;
            private int length;

            Rows(final byte[][] rows) {
                this.rows = rows;
            }

            @Override
            public boolean hasNext() {
                return cursor < length || nextRow();
            }

            private boolean nextRow() {
                while (rows != null) {
                    final byte[] row = rows[next++];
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
            public byte nextByte() throws NoSuchElementException {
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
            public byte[] toArray() {
                final long total = remainingCount();
                if (total > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + total);
                }

                final byte[] result = total == 0 ? N.EMPTY_BYTE_ARRAY : new byte[(int) total];
                int pos = length - cursor;

                if (pos > 0) {
                    System.arraycopy(current, cursor, result, 0, pos);
                }

                if (rows != null) {
                    for (int i = next; i < rows.length; i++) {
                        final byte[] row = rows[i];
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
            public ByteList toList() {
                return ByteList.of(toArray());
            }
        }

        return of(new Rows(a));
    }

    /**
     * Returns a stream that traverses the supplied iterators in order, one at a time.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter1 = ByteIterator.of((byte)1, (byte)2);
     * ByteIterator iter2 = ByteIterator.of((byte)3, (byte)4);
     * ByteStream.concat(iter1, iter2).toArray();   // [1, 2, 3, 4]
     * }</pre>
     *
     * @param a the ByteIterators to concatenate; may be {@code null} or empty, and {@code null} iterators are skipped
     * @return a ByteStream containing all the bytes from the input ByteIterators in order
     * @see Stream#concat(Iterator[])
     */
    @SafeVarargs
    public static ByteStream concat(final ByteIterator... a) {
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
     * ByteStream s1 = ByteStream.of((byte)1, (byte)2);
     * ByteStream s2 = ByteStream.of((byte)3, (byte)4);
     * ByteStream.concat(s1, s2).toArray();   // [1, 2, 3, 4]
     * }</pre>
     *
     * @param a the ByteStreams to concatenate; may be {@code null} or empty, and {@code null} streams are treated as empty
     * @return a ByteStream containing all the bytes from the input ByteStreams in order
     * @see Stream#concat(Stream[])
     */
    @SafeVarargs
    public static ByteStream concat(final ByteStream... a) {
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
     * List<byte[]> list = Arrays.asList(new byte[]{1, 2}, new byte[]{3, 4});
     * ByteStream.concat(list).toArray();   // [1, 2, 3, 4]
     * }</pre>
     *
     * @param c the list of byte arrays to concatenate; may be {@code null} or empty, and {@code null} arrays are skipped
     * @return a ByteStream containing all the bytes from the input arrays in order
     * @see Stream#concat(Object[][])
     */
    @Beta
    public static ByteStream concat(final List<byte[]> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        final List<?> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            final Object row = copies.getFirst();
            if (row == null) {
                return empty();
            }
            if (row instanceof byte[] values) {
                if (values.length == 0) {
                    return empty();
                }

                return new IteratorByteStream(new ArrayByteStream.ArrayCycleIterator(values, 0, values.length, copies.size()));
            }
        }

        final ArrayChunks<byte[]> chunks = new ArrayChunks<>(c, a -> a.length);

        return of(new ByteIteratorEx() {
            @Override
            public boolean hasNext() {
                return chunks.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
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
            public ByteList toList() {
                if (!chunks.hasNext()) {
                    return new ByteList();
                }

                final int size = chunks.stableSize();
                if (size >= 0) {
                    final byte[] result = new byte[size];
                    int offset = chunks.current.length - chunks.cursor;
                    System.arraycopy(chunks.current, chunks.cursor, result, 0, offset);
                    chunks.discardRow();

                    for (byte[] next = chunks.nextRow(); next != null; next = chunks.nextRow()) {
                        if (next.length == 1) {
                            result[offset++] = next[0];
                        } else {
                            System.arraycopy(next, 0, result, offset, next.length);
                            offset += next.length;
                        }
                    }

                    return ByteList.of(result);
                }

                final ByteList values = ByteList.of(Arrays.copyOfRange(chunks.current, chunks.cursor, chunks.current.length));
                chunks.discardRow();

                for (byte[] next = chunks.nextRow(); next != null; next = chunks.nextRow()) {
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
     * List<ByteStream> streams = Arrays.asList(
     *     ByteStream.of((byte)1, (byte)2),
     *     ByteStream.of((byte)3, (byte)4)
     * );
     * ByteStream.concat(streams).toArray();   // [1, 2, 3, 4]
     * }</pre>
     *
     * @param streams the collection of ByteStream to concatenate; {@code null} elements are treated as empty streams
     * @return a ByteStream containing all the bytes from the input collection of ByteStream
     * @see Stream#concat(Collection)
     */
    public static ByteStream concat(final Collection<? extends ByteStream> streams) {
        if (N.isEmpty(streams)) {
            return empty();
        }

        final ConcatSources<ByteStream> sources = new ConcatSources<>(streams);
        final class ConcatIterator extends ByteIteratorEx implements Concatenated {
            private ConcatCursor<ByteStream, ByteIteratorEx> owner;

            ConcatIterator(final ConcatSources<ByteStream> inputs) {
                owner = new ConcatCursor<>(inputs, ByteStream::iteratorForPipeline);
            }

            @Override
            public ConcatCursor<?, ?> cursor() {
                return owner;
            }

            @Override
            public boolean hasNext() {
                final ConcatCursor<ByteStream, ByteIteratorEx> state = owner;
                return state != null && state.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                final ConcatCursor<ByteStream, ByteIteratorEx> state = owner;
                if (state == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                return state.nextInput().input.nextByte();
            }

            @Override
            public long count() {
                final ConcatCursor<ByteStream, ByteIteratorEx> state = owner;
                long result = 0;
                while (state != null && state.hasNext()) {
                    final ConcatCursor<ByteStream, ByteIteratorEx> leaf = state.nextInput();
                    // A known size allows bulk counting without omitting any source callbacks.
                    if (leaf.input.remainingForCount() >= 0) {
                        result = Math.addExact(result, leaf.input.count());
                    } else {
                        leaf.input.nextByte();
                        result = Math.incrementExact(result);
                    }
                }
                return result;
            }

            @Override
            public ByteList toList() {
                final ConcatCursor<ByteStream, ByteIteratorEx> state = owner;
                ByteList result = null;
                while (state != null && state.hasNext()) {
                    final ConcatCursor<ByteStream, ByteIteratorEx> leaf = state.nextInput();

                    if (leaf.source instanceof ArrayByteStream) {
                        final byte[] part = leaf.input.toArray();
                        if (result == null) {
                            result = ByteList.of(part);
                        } else {
                            result.addAll(part);
                        }
                    } else {
                        if (result == null) {
                            result = new ByteList();
                        }
                        result.add(leaf.input.nextByte());
                    }
                }
                return result == null ? new ByteList() : result;
            }

            @Override
            public void closeResource() {
                // Detach the whole path. A buffered producer may still hold its local cursor.
                final ConcatCursor<ByteStream, ByteIteratorEx> state = owner;
                if (state != null) {
                    state.closed = true;
                    owner = null;
                }
            }
        }

        final ConcatIterator concatIter = new ConcatIterator(sources);
        return new IteratorByteStream(concatIter).onClose(concatIter::closeResource).onClose(newCloseHandler(sources));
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
     * List<ByteIterator> iterators = Arrays.asList(
     *     ByteIterator.of((byte)1, (byte)2),
     *     ByteIterator.of((byte)3, (byte)4)
     * );
     * ByteStream.concatIterators(iterators).toArray();   // [1, 2, 3, 4]
     * }</pre>
     *
     * @param byteIterators the collection of ByteIterator to concatenate; may be {@code null} or empty, and {@code null}
     *        iterators are skipped
     * @return a ByteStream containing all the bytes from the input collection of ByteIterator
     * @see Stream#concatIterators(Collection)
     */
    @Beta
    public static ByteStream concatIterators(final Collection<? extends ByteIterator> byteIterators) {
        if (N.isEmpty(byteIterators)) {
            return empty();
        }

        final BorrowedIterators<ByteIterator> inputs = new BorrowedIterators<>(byteIterators);
        return new IteratorByteStream(new ByteIteratorEx() {
            @Override
            public boolean hasNext() {
                return inputs.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                return inputs.nextInput().nextByte();
            }
        });
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] a = {1, 2, 3};
     * byte[] b = {10, 20, 30};
     * ByteStream.zip(a, b, (x, y) -> (byte)(x + y))
     *           .toByteList();   // returns [11, 22, 33]
     * }</pre>
     *
     * @param a the first byte array (may be {@code null} or empty — yields an empty stream)
     * @param b the second byte array (may be {@code null} or empty — yields an empty stream)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of combined values, or an empty stream if either input array is
     *         {@code null} or empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Object[], Object[], BiFunction)
     */
    public static ByteStream zip(final byte[] a, final byte[] b, final ByteBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) || N.isEmpty(b)) {
            return empty();
        }

        return new IteratorByteStream(new ByteIteratorEx() {
            private final int len = N.min(N.len(a), N.len(b));
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return zipFunction.applyAsByte(a[cursor], b[cursor++]);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextByte() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public ByteList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final byte[] result = new byte[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return ByteList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextByte();
                }

                return ByteList.of(result);
            }
        });
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] a = {1, 2, 3};
     * byte[] b = {10, 20, 30};
     * byte[] c = {100, 100, 100};
     * ByteStream.zip(a, b, c, (x, y, z) -> (byte)(x + y - z))
     *           .toByteList();   // returns [-89, -78, -67]
     * }</pre>
     *
     * @param a the first byte array (may be {@code null} or empty — yields an empty stream)
     * @param b the second byte array (may be {@code null} or empty — yields an empty stream)
     * @param c the third byte array (may be {@code null} or empty — yields an empty stream)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of combined values, or an empty stream if any input array is
     *         {@code null} or empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Object[], Object[], Object[], TriFunction)
     */
    public static ByteStream zip(final byte[] a, final byte[] b, final byte[] c, final ByteTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) || N.isEmpty(b) || N.isEmpty(c)) {
            return empty();
        }

        return new IteratorByteStream(new ByteIteratorEx() {
            private final int len = N.min(N.len(a), N.len(b), N.len(c));
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return zipFunction.applyAsByte(a[cursor], b[cursor], c[cursor++]);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextByte() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public ByteList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final byte[] result = new byte[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return ByteList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextByte();
                }

                return ByteList.of(result);
            }
        });
    }

    /**
     * Combines pairs of {@code byte} values in iterator order using {@code zipFunction}.
     * Stops when an input cannot complete the next row. A {@code null} iterator is empty.
     *
     * <p>When the same iterator occurs more than once, its columns draw successive values. A call to
     * {@code hasNext()} may consume an incomplete final group from that iterator. Distinct iterators
     * must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator a = ByteIterator.of((byte)1, (byte)2, (byte)3);
     * ByteIterator b = ByteIterator.of((byte)10, (byte)20, (byte)30);
     * ByteStream.zip(a, b, (x, y) -> (byte)(x + y))
     *           .toByteList();   // returns [11, 22, 33]
     * }</pre>
     *
     * <p>When iterating manually, if a later input throws, a retry keeps the values already read for that
     * pair. An exception from the zip function consumes the complete pair.
     * Once any input reports its end, the iterator stops probing all inputs.
     * Recursively probing or reading the result iterator from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first ByteIterator. Can be {@code null} (treated as empty)
     * @param b the second ByteIterator. Can be {@code null} (treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, BiFunction)
     */
    public static ByteStream zip(final ByteIterator a, final ByteIterator b, final ByteBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor arguments avoid retaining exhausted inputs in synthetic capture fields.
        class ZipIterator extends ByteIteratorEx {
            private ByteIterator iterA;
            private ByteIterator iterB;
            private byte state;
            private byte filled;
            private byte valueA;

            ZipIterator(final ByteIterator iterA, final ByteIterator iterB) {
                final ZipInputs<ByteIterator> shared = ZipInputs.aliases(iterA, iterB, null, false, StreamBase::zipByteColumn);
                this.iterA = shared == null ? (iterA == null ? ByteIterator.empty() : iterA) : shared.first();
                this.iterB = shared == null ? (iterB == null ? ByteIterator.empty() : iterB) : shared.second();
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
            public byte nextByte() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final byte valueB;
                state = SELECTING;
                try {
                    if (filled == 0) {
                        valueA = iterA.nextByte();
                        filled = 1;
                    }

                    valueB = iterB.nextByte();
                } finally {
                    state = UNBUFFERED;
                }

                // Only input failures leave the tuple pending. A failing zip function consumes it.
                filled = 0;
                return zipFunction.applyAsByte(valueA, valueB);
            }
        }

        return new IteratorByteStream(new ZipIterator(a, b));
    }

    /**
     * Combines triples of {@code byte} values in iterator order using {@code zipFunction}.
     * Stops when an input cannot complete the next row. A {@code null} iterator is empty.
     *
     * <p>When the same iterator occurs more than once, its columns draw successive values. A call to
     * {@code hasNext()} may consume an incomplete final group from that iterator. Distinct iterators
     * must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator a = ByteIterator.of((byte)1, (byte)2, (byte)3);
     * ByteIterator b = ByteIterator.of((byte)10, (byte)20, (byte)30);
     * ByteIterator c = ByteIterator.of((byte)100, (byte)100, (byte)100);
     * ByteStream.zip(a, b, c, (x, y, z) -> (byte)(x + y - z))
     *           .toByteList();   // returns [-89, -78, -67]
     * }</pre>
     *
     * <p>When iterating manually, if a later input throws, a retry keeps the values already read for that
     * triple. An exception from the zip function consumes the complete triple.
     * Once any input reports its end, the iterator stops probing all inputs.
     * Recursively probing or reading the result iterator from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first ByteIterator. Can be {@code null} (treated as empty)
     * @param b the second ByteIterator. Can be {@code null} (treated as empty)
     * @param c the third ByteIterator. Can be {@code null} (treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, Iterator, TriFunction)
     */
    public static ByteStream zip(final ByteIterator a, final ByteIterator b, final ByteIterator c, final ByteTernaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor arguments avoid retaining exhausted inputs in synthetic capture fields.
        class ZipIterator extends ByteIteratorEx {
            private ByteIterator iterA;
            private ByteIterator iterB;
            private ByteIterator iterC;
            private byte state;
            private byte filled;
            private byte valueA;
            private byte valueB;

            ZipIterator(final ByteIterator iterA, final ByteIterator iterB, final ByteIterator iterC) {
                final ZipInputs<ByteIterator> shared = iterA == null || iterB == null || iterC == null ? null
                        : ZipInputs.aliases(iterA, iterB, iterC, false, StreamBase::zipByteColumn);
                this.iterA = shared == null ? (iterA == null ? ByteIterator.empty() : iterA) : shared.first();
                this.iterB = shared == null ? (iterB == null ? ByteIterator.empty() : iterB) : shared.second();
                this.iterC = shared == null ? (iterC == null ? ByteIterator.empty() : iterC) : shared.third();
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
            public byte nextByte() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final byte valueC;
                state = SELECTING;
                try {
                    if (filled == 0) {
                        valueA = iterA.nextByte();
                        filled = 1;
                    }

                    if (filled == 1) {
                        valueB = iterB.nextByte();
                        filled = 2;
                    }

                    valueC = iterC.nextByte();
                } finally {
                    state = UNBUFFERED;
                }

                // Only input failures leave the tuple pending. A failing zip function consumes it.
                filled = 0;
                return zipFunction.applyAsByte(valueA, valueB, valueC);
            }
        }

        return new IteratorByteStream(new ZipIterator(a, b, c));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     * Closing the result closes the input streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream a = ByteStream.of((byte)1, (byte)2, (byte)3);
     * ByteStream b = ByteStream.of((byte)10, (byte)20, (byte)30);
     * ByteStream.zip(a, b, (x, y) -> (byte)(x + y))
     *           .toByteList();   // returns [11, 22, 33]
     * }</pre>
     *
     * @param a the first ByteStream ({@code null} is treated as an empty stream)
     * @param b the second ByteStream ({@code null} is treated as an empty stream)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see Stream#zip(Stream, Stream, BiFunction)
     */
    public static ByteStream zip(final ByteStream a, final ByteStream b, final ByteBinaryOperator zipFunction)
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
     * ByteStream a = ByteStream.of((byte)1, (byte)2, (byte)3);
     * ByteStream b = ByteStream.of((byte)10, (byte)20, (byte)30);
     * ByteStream c = ByteStream.of((byte)100, (byte)100, (byte)100);
     * ByteStream.zip(a, b, c, (x, y, z) -> (byte)(x + y - z))
     *           .toByteList();   // returns [-89, -78, -67]
     * }</pre>
     *
     * @param a the first ByteStream ({@code null} is treated as an empty stream)
     * @param b the second ByteStream ({@code null} is treated as an empty stream)
     * @param c the third ByteStream ({@code null} is treated as an empty stream)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Stream, Stream, Stream, TriFunction)
     */
    public static ByteStream zip(final ByteStream a, final ByteStream b, final ByteStream c, final ByteTernaryOperator zipFunction)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, c, () -> iterate(a), () -> iterate(b), () -> iterate(c),
                (ia, ib, ic) -> zip(ia, ib, ic, zipFunction).onClose(newCloseHandler(Array.asList(a, b, c))));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     *
     * <p>The resulting stream ends when any stream runs out of values, even if the other
     * streams have remaining elements. Input streams are closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<ByteStream> streams = Arrays.asList(
     *     ByteStream.of((byte)1, (byte)2),
     *     ByteStream.of((byte)10, (byte)20),
     *     ByteStream.of((byte)100, (byte)100)
     * );
     * ByteStream.zip(streams, args -> (byte)(args[0] + args[1] - args[2]))
     *           .toByteList();   // returns [-89, -78]
     * }</pre>
     *
     * @param streams the collection of ByteStream instances to zip; its contents are snapshotted, and {@code null} streams are treated as empty
     * @param zipFunction the function to combine elements from all streams; it must not return {@code null}
     * @return a stream of combined values. Empty if the collection is {@code null} or empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if there are more than {@code Integer.MAX_VALUE - 8} columns or any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Collection, ByteNFunction)
     */
    public static ByteStream zip(final Collection<? extends ByteStream> streams, final ByteNFunction<Byte> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        //noinspection resource
        return Stream.zip(streams, zipFunction).mapToByte(UNBOX_ZIP_RESULT);
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] a = {1, 2, 3, 4};
     * byte[] b = {10, 20};
     * ByteStream.zip(a, b, (byte)0, (byte)0, (x, y) -> (byte)(x + y))
     *           .toByteList();   // returns [11, 22, 3, 4]
     * }</pre>
     *
     * <p>A pair on which {@code zipFunction} throws is consumed: a retried {@code next()} returns the following pair.
     *
     * @param a the first byte array ({@code null} is treated as empty)
     * @param b the second byte array ({@code null} is treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of combined values, as long as the longer array; empty if both arrays are {@code null} or empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Object[], Object[], Object, Object, BiFunction)
     */
    public static ByteStream zip(final byte[] a, final byte[] b, final byte valueForNoneA, final byte valueForNoneB, final ByteBinaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) && N.isEmpty(b)) {
            return empty();
        }

        return new IteratorByteStream(new ByteIteratorEx() {
            private final int aLen = N.len(a), bLen = N.len(b), len = N.max(aLen, bLen);
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-12-04 coordinator (from G21): the cursor moves first, so a pair on which zipFunction
                // throws is dropped, as in every other zip of Stream and Seq (it used to be retried by the next call).
                final int idx = cursor++;

                return zipFunction.applyAsByte(idx < aLen ? a[idx] : valueForNoneA, idx < bLen ? b[idx] : valueForNoneB);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextByte() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public ByteList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final byte[] result = new byte[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return ByteList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextByte();
                }

                return ByteList.of(result);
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
     * byte[] a = {1, 2, 3, 4};
     * byte[] b = {10, 20};
     * byte[] c = {100};
     * ByteStream.zip(a, b, c, (byte)0, (byte)0, (byte)0, (x, y, z) -> (byte)(x + y + z))
     *           .toByteList();   // returns [111, 22, 3, 4]
     * }</pre>
     *
     * <p>A triple on which {@code zipFunction} throws is consumed: a retried {@code next()} returns the following triple.
     *
     * @param a the first byte array ({@code null} is treated as empty)
     * @param b the second byte array ({@code null} is treated as empty)
     * @param c the third byte array ({@code null} is treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of combined values, as long as the longest array; empty if all three arrays are {@code null} or empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Object[], Object[], Object[], Object, Object, Object, TriFunction)
     */
    public static ByteStream zip(final byte[] a, final byte[] b, final byte[] c, final byte valueForNoneA, final byte valueForNoneB, final byte valueForNoneC,
            final ByteTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) && N.isEmpty(b) && N.isEmpty(c)) {
            return empty();
        }

        return new IteratorByteStream(new ByteIteratorEx() {
            private final int aLen = N.len(a), bLen = N.len(b), cLen = N.len(c), len = N.max(aLen, bLen, cLen);
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-12-04 coordinator (from G21): the cursor moves first, so a triple on which zipFunction
                // throws is dropped, as in every other zip of Stream and Seq (it used to be retried by the next call).
                final int idx = cursor++;

                return zipFunction.applyAsByte(idx < aLen ? a[idx] : valueForNoneA, idx < bLen ? b[idx] : valueForNoneB, idx < cLen ? c[idx] : valueForNoneC);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextByte() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public ByteList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final byte[] result = new byte[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return ByteList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextByte();
                }

                return ByteList.of(result);
            }
        });
    }

    /**
     * Combines pairs of {@code byte} values in iterator order using {@code zipFunction}.
     * Uses each column's default for missing values until all inputs end. A {@code null} iterator is empty.
     *
     * <p>Repeated columns draw successive values from the same iterator and share its first end signal.
     * Distinct iterators must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator a = ByteIterator.of((byte)1, (byte)2, (byte)3, (byte)4);
     * ByteIterator b = ByteIterator.of((byte)10, (byte)20);
     * ByteStream.zip(a, b, (byte)0, (byte)0, (x, y) -> (byte)(x + y))
     *           .toByteList();   // returns [11, 22, 3, 4]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current pair are kept: the next call completes that pair from the failed input on,
     * so no element is lost and the later pairs are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining input drains. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first ByteIterator, may be {@code null} (treated as empty)
     * @param b the second ByteIterator, may be {@code null} (treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, Object, Object, BiFunction)
     */
    public static ByteStream zip(final ByteIterator a, final ByteIterator b, final byte valueForNoneA, final byte valueForNoneB,
            final ByteBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor parameters avoid hidden captures that would retain each input after its field is cleared.
        class ZipIterator extends ByteIteratorEx {
            private ByteIterator iterA;
            private ByteIterator iterB;
            private boolean reading;

            ZipIterator(final ByteIterator iterA, final ByteIterator iterB) {
                final ZipInputs<ByteIterator> shared = ZipInputs.aliases(iterA, iterB, null, true, StreamBase::zipByteColumn);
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
            public byte nextByte() throws NoSuchElementException {
                checkSelection(reading);
                final byte nextA;
                final byte nextB;

                // Only a successfully read input needs to be replayed after a later failure.
                reading = true;
                try {
                    nextA = hasA() ? iterA.nextByte() : valueForNoneA;

                    try {
                        nextB = hasB() ? iterB.nextByte() : valueForNoneB;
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

                return zipFunction.applyAsByte(nextA, nextB);
            }

            // Puts the element read from iterA for a pair that a failure of iterB interrupted back in front of iterA:
            // the next call reads it again.
            private void pushBackA(final byte element) {
                final ByteIterator input = iterA;

                iterA = new ByteIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public byte nextByte() {
                        iterA = input;
                        return element;
                    }
                };
            }
        }

        return new IteratorByteStream(new ZipIterator(a, b));
    }

    /**
     * Combines triples of {@code byte} values in iterator order using {@code zipFunction}.
     * Uses each column's default for missing values until all inputs end. A {@code null} iterator is empty.
     *
     * <p>Repeated columns draw successive values from the same iterator and share its first end signal.
     * Distinct iterators must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator a = ByteIterator.of((byte)1, (byte)2, (byte)3, (byte)4);
     * ByteIterator b = ByteIterator.of((byte)10, (byte)20);
     * ByteIterator c = ByteIterator.of((byte)100);
     * ByteStream.zip(a, b, c, (byte)0, (byte)0, (byte)0, (x, y, z) -> (byte)(x + y + z))
     *           .toByteList();   // returns [111, 22, 3, 4]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current triple are kept: the next call completes that triple from the failed input
     * on, so no element is lost and the later triples are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining inputs drain. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first ByteIterator, may be {@code null} (treated as empty)
     * @param b the second ByteIterator, may be {@code null} (treated as empty)
     * @param c the third ByteIterator, may be {@code null} (treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, Iterator, Object, Object, Object, TriFunction)
     */
    public static ByteStream zip(final ByteIterator a, final ByteIterator b, final ByteIterator c, final byte valueForNoneA, final byte valueForNoneB,
            final byte valueForNoneC, final ByteTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor parameters avoid hidden captures that would retain each input after its field is cleared.
        class ZipIterator extends ByteIteratorEx {
            private ByteIterator iterA;
            private ByteIterator iterB;
            private ByteIterator iterC;
            private boolean reading;

            ZipIterator(final ByteIterator iterA, final ByteIterator iterB, final ByteIterator iterC) {
                final ZipInputs<ByteIterator> shared = ZipInputs.aliases(iterA, iterB, iterC, true, StreamBase::zipByteColumn);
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
            public byte nextByte() throws NoSuchElementException {
                checkSelection(reading);
                final byte nextA;
                final byte nextB;
                final byte nextC;

                // Only a successfully read input needs to be replayed after a later failure.
                reading = true;
                try {
                    nextA = hasA() ? iterA.nextByte() : valueForNoneA;

                    try {
                        nextB = hasB() ? iterB.nextByte() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        if (iterA != null) {
                            pushBackA(nextA);
                        }
                        throw e;
                    }

                    try {
                        nextC = hasC() ? iterC.nextByte() : valueForNoneC;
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

                return zipFunction.applyAsByte(nextA, nextB, nextC);
            }

            // Puts the element read from iterA for a triple that a failure of iterB or iterC interrupted back in front of iterA:
            // the next call reads it again.
            private void pushBackA(final byte element) {
                final ByteIterator input = iterA;

                iterA = new ByteIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public byte nextByte() {
                        iterA = input;
                        return element;
                    }
                };
            }

            // Puts the element read from iterB for a triple that a failure of iterC interrupted back in front of iterB:
            // the next call reads it again.
            private void pushBackB(final byte element) {
                final ByteIterator input = iterB;

                iterB = new ByteIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public byte nextByte() {
                        iterB = input;
                        return element;
                    }
                };
            }
        }

        return new IteratorByteStream(new ZipIterator(a, b, c));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     * Closing the result closes the input streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream a = ByteStream.of((byte)1, (byte)2, (byte)3, (byte)4);
     * ByteStream b = ByteStream.of((byte)10, (byte)20);
     * ByteStream.zip(a, b, (byte)0, (byte)0, (x, y) -> (byte)(x + y))
     *           .toByteList();   // returns [11, 22, 3, 4]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current pair are kept: the next call completes that pair from the failed input on,
     * so no element is lost and the later pairs are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining input drains. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first ByteStream ({@code null} is treated as an empty stream)
     * @param b the second ByteStream ({@code null} is treated as an empty stream)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see Stream#zip(Stream, Stream, Object, Object, BiFunction)
     */
    public static ByteStream zip(final ByteStream a, final ByteStream b, final byte valueForNoneA, final byte valueForNoneB,
            final ByteBinaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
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
     * ByteStream a = ByteStream.of((byte)1, (byte)2, (byte)3, (byte)4);
     * ByteStream b = ByteStream.of((byte)10, (byte)20);
     * ByteStream c = ByteStream.of((byte)100);
     * ByteStream.zip(a, b, c, (byte)0, (byte)0, (byte)0, (x, y, z) -> (byte)(x + y + z))
     *           .toByteList();   // returns [111, 22, 3, 4]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current triple are kept: the next call completes that triple from the failed input
     * on, so no element is lost and the later triples are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining inputs drain. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first ByteStream ({@code null} is treated as an empty stream)
     * @param b the second ByteStream ({@code null} is treated as an empty stream)
     * @param c the third ByteStream ({@code null} is treated as an empty stream)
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
    public static ByteStream zip(final ByteStream a, final ByteStream b, final ByteStream c, final byte valueForNoneA, final byte valueForNoneB,
            final byte valueForNoneC, final ByteTernaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, c, () -> iterate(a), () -> iterate(b), () -> iterate(c),
                (ia, ib, ic) -> zip(ia, ib, ic, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction).onClose(newCloseHandler(Array.asList(a, b, c))));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p>The resulting stream ends when all streams run out of values. If one stream runs out
     * before the others, the specified default value is used for the exhausted stream.
     * Input streams are closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<ByteStream> streams = Arrays.asList(
     *     ByteStream.of((byte)1, (byte)2, (byte)3),
     *     ByteStream.of((byte)10, (byte)20),
     *     ByteStream.of((byte)100)
     * );
     * byte[] defaults = {(byte)0, (byte)0, (byte)0};
     * ByteStream.zip(streams, defaults, args -> (byte)(args[0] + args[1] + args[2]))
     *           .toByteList();   // returns [111, 22, 3]
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current tuple are kept: the next call completes that tuple from the failed input
     * on, so no element is lost and the later tuples are not shifted.</p>
     *
     * @param streams the collection of ByteStream instances to zip; its contents are snapshotted, and {@code null} streams are treated as empty
     * @param valuesForNone the default values to use for exhausted streams, must have the same size as the streams collection;
     *        the array is copied when this method is called, so later changes to it are not seen
     * @param zipFunction the function to combine elements from all streams; it must not return {@code null}
     * @return a stream of combined values. Empty if the collection is {@code null} or empty
     * @throws IllegalArgumentException if the size of {@code valuesForNone} doesn't match the size of the streams
     *         collection, or if {@code zipFunction} is {@code null}.
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if there are more than {@code Integer.MAX_VALUE - 8} columns or any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Collection, byte[], ByteNFunction)
     */
    public static ByteStream zip(final Collection<? extends ByteStream> streams, final byte[] valuesForNone, final ByteNFunction<Byte> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        //noinspection resource
        return Stream.zip(streams, valuesForNone, zipFunction).mapToByte(UNBOX_ZIP_RESULT);
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] a = {1, 3, 5, 7};
     * byte[] b = {2, 4, 6};
     * ByteStream.merge(a, b, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // [1, 2, 3, 4, 5, 6, 7]
     * }</pre>
     *
     * @param a the first byte array ({@code null} is treated as empty)
     * @param b the second byte array ({@code null} is treated as empty)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a ByteStream containing the merged elements from the two input arrays
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Object[], Object[], BiFunction)
     */
    public static ByteStream merge(final byte[] a, final byte[] b, final ByteBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        if (N.isEmpty(a)) {
            return of(b);
        } else if (N.isEmpty(b)) {
            return of(a);
        }

        return new IteratorByteStream(new ByteIteratorEx() {
            private final int lenA = a.length;
            private final int lenB = b.length;
            private int cursorA = 0;
            private int cursorB = 0;

            @Override
            public boolean hasNext() {
                return cursorA < lenA || cursorB < lenB;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (cursorA < lenA) {
                    if (cursorB >= lenB) {
                        return a[cursorA++];
                    }

                    final byte aVal = a[cursorA];
                    final byte bVal = b[cursorB];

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
                    nextByte();
                    result++;
                }

                // No selector runs on the remaining suffix. Use the current cursors after any nested reads.
                result += lenA - cursorA;
                result += lenB - cursorB;
                cursorA = lenA;
                cursorB = lenB;
                return result;
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextByte() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public ByteList toList() {
                final long remaining = (long) (lenA - cursorA) + (lenB - cursorB);

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final byte[] result = new byte[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    if (!hasNext()) {
                        return ByteList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextByte();
                }

                return ByteList.of(result);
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
     * byte[] a = {1, 4, 7};
     * byte[] b = {2, 5, 8};
     * byte[] c = {3, 6, 9};
     * ByteStream.merge(a, b, c, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // [1, 2, 3, 4, 5, 6, 7, 8, 9]
     * }</pre>
     *
     * @param a the first byte array ({@code null} is treated as empty)
     * @param b the second byte array ({@code null} is treated as empty)
     * @param c the third byte array ({@code null} is treated as empty)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a ByteStream containing the merged elements from the three input arrays
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Object[], Object[], Object[], BiFunction)
     */
    public static ByteStream merge(final byte[] a, final byte[] b, final byte[] c, final ByteBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        //noinspection resource
        return merge(merge(a, b, nextSelector).iteratorEx(), ByteIteratorEx.of(c), nextSelector);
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
     * ByteIterator a = ByteIterator.of((byte)1, (byte)3, (byte)5);
     * ByteIterator b = ByteIterator.of((byte)2, (byte)4, (byte)6);
     * ByteStream.merge(a, b, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // [1, 2, 3, 4, 5, 6]
     * }</pre>
     *
     * @param a the first ByteIterator ({@code null} is treated as empty)
     * @param b the second ByteIterator ({@code null} is treated as empty)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a ByteStream containing the merged elements from the two input iterators
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, BiFunction)
     */
    public static ByteStream merge(final ByteIterator a, final ByteIterator b, final ByteBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return new IteratorByteStream(new MergeIterator(a, b, nextSelector));
    }

    private static final class MergeIterator extends ByteIteratorEx {
        private ByteIterator iterA;
        private ByteIterator iterB;
        private ByteBiFunction<MergeResult> selector;
        private byte nextA;
        private byte nextB;
        private boolean hasNextA;
        private boolean hasNextB;
        private boolean reading;

        MergeIterator(final ByteIterator iterA, final ByteIterator iterB, final ByteBiFunction<MergeResult> selector) {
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
        public byte nextByte() throws NoSuchElementException {
            // Mark each head pending before probing the other input. A failed comparison
            // retries both heads, and a recursive read cannot take the selected one twice.
            checkSelection(reading);
            reading = true;
            try {
                if (!hasNextA && availableA()) {
                    nextA = iterA.nextByte();
                    hasNextA = true;
                }
                if (!hasNextB && availableB()) {
                    nextB = iterB.nextByte();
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
     * ByteIterator a = ByteIterator.of((byte)1, (byte)4, (byte)7);
     * ByteIterator b = ByteIterator.of((byte)2, (byte)5, (byte)8);
     * ByteIterator c = ByteIterator.of((byte)3, (byte)6, (byte)9);
     * ByteStream.merge(a, b, c, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // [1, 2, 3, 4, 5, 6, 7, 8, 9]
     * }</pre>
     *
     * @param a the first ByteIterator ({@code null} is treated as empty)
     * @param b the second ByteIterator ({@code null} is treated as empty)
     * @param c the third ByteIterator ({@code null} is treated as empty)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a ByteStream containing the merged elements from the three input iterators
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, Iterator, BiFunction)
     */
    public static ByteStream merge(final ByteIterator a, final ByteIterator b, final ByteIterator c, final ByteBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        //noinspection resource
        return merge(merge(a, b, nextSelector).iteratorEx(), c, nextSelector);
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     * Input streams are closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream a = ByteStream.of((byte)1, (byte)3, (byte)5, (byte)7);
     * ByteStream b = ByteStream.of((byte)2, (byte)4, (byte)6);
     * ByteStream.merge(a, b, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // [1, 2, 3, 4, 5, 6, 7]
     * }</pre>
     *
     * @param a the first ByteStream ({@code null} is treated as an empty stream)
     * @param b the second ByteStream ({@code null} is treated as an empty stream)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a ByteStream containing the merged elements from the two input streams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Stream, Stream, BiFunction)
     */
    public static ByteStream merge(final ByteStream a, final ByteStream b, final ByteBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b), (ia, ib) -> merge(ia, ib, nextSelector).onClose(newCloseHandler(a, b)));
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
     * Input streams are closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream a = ByteStream.of((byte)1, (byte)4, (byte)7);
     * ByteStream b = ByteStream.of((byte)2, (byte)5, (byte)8);
     * ByteStream c = ByteStream.of((byte)3, (byte)6, (byte)9);
     * ByteStream.merge(a, b, c, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // [1, 2, 3, 4, 5, 6, 7, 8, 9]
     * }</pre>
     *
     * @param a the first ByteStream ({@code null} is treated as an empty stream)
     * @param b the second ByteStream ({@code null} is treated as an empty stream)
     * @param c the third ByteStream ({@code null} is treated as an empty stream)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a ByteStream containing the merged elements from the three input streams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Stream, Stream, Stream, BiFunction)
     */
    public static ByteStream merge(final ByteStream a, final ByteStream b, final ByteStream c, final ByteBiFunction<MergeResult> nextSelector)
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
     * List<ByteStream> streams = Arrays.asList(
     *     ByteStream.of((byte)1, (byte)4, (byte)7),
     *     ByteStream.of((byte)2, (byte)5, (byte)8),
     *     ByteStream.of((byte)3, (byte)6, (byte)9)
     * );
     * ByteStream.merge(streams, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .toArray();   // [1, 2, 3, 4, 5, 6, 7, 8, 9]
     * }</pre>
     *
     * @param streams the collection of ByteStream instances to merge; a {@code null} collection and {@code null} elements are treated as empty
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a ByteStream containing the merged elements from the input ByteStreams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code streams} contains more than one stream and any of them is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Collection, BiFunction)
     */
    public static ByteStream merge(final Collection<? extends ByteStream> streams, final ByteBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        final ByteStream result = StreamBase.<ByteStream> mergeBalanced(streams, (left, right) -> merge(left, right, nextSelector));
        return result == null ? empty() : result;
    }

    /**
     * Provides access to the static factories of {@link ByteStream} through the name
     * {@code ByteStreamEx}, for example {@code ByteStreamEx.empty()}. This class declares
     * no additional operations. Its private constructor prevents external subclassing.
     */
    public abstract static class ByteStreamEx extends ByteStream {
        private ByteStreamEx(final boolean sorted, final Collection<LocalRunnable> closeHandlers) { //NOSONAR
            super(sorted, closeHandlers);
        }
    }
}
