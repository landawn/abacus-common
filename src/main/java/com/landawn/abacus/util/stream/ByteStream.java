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
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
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
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.Fn.FB;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.IndexedByte;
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
 * A specialized stream implementation for processing sequences of primitive {@code byte} values
 * (range {@code -128} to {@code 127}) with functional-style operations.
 * This abstract class extends {@link StreamBase} and provides comprehensive byte-specific operations including
 * filtering, mapping, reduction, and collection operations optimized for byte data types.
 *
 * <p>ByteStream represents a sequence of primitive {@code byte} elements (each in the range
 * {@code Byte.MIN_VALUE} (-128) to {@code Byte.MAX_VALUE} (127)) supporting sequential and parallel
 * aggregate operations. It provides a more efficient alternative to generic {@link Stream} when working
 * specifically with byte values, avoiding boxing/unboxing overhead and offering byte-specific utility methods.
 *
 * <p><b>Parallel streams and order:</b> parallel stages such as {@code map}/{@code filter}/{@code flatMap}/{@code onEach}
 * emit results in completion order, so encounter order is <b>not</b> guaranteed after them. Parallel {@code collect} and
 * {@code reduce} need commutative functions, and the {@code mergeFunction} of {@code toMap} and the downstream collector of
 * {@code groupTo} receive the values of a key in an unspecified order. Sort the result or stay sequential when order matters.
 *
 * <p><b>Key Features:</b>
 * <ul>
 *   <li><b>Type Safety:</b> Strongly typed for byte operations, preventing ClassCastException</li>
 *   <li><b>Performance:</b> Optimized for byte primitives, avoiding boxing overhead</li>
 *   <li><b>Comprehensive API:</b> Full range of stream operations tailored for byte processing</li>
 *   <li><b>I/O Integration:</b> Direct support for file and stream I/O operations</li>
 *   <li><b>Parallel Support:</b> Efficient parallel processing capabilities for large byte datasets</li>
 *   <li><b>Resource Management:</b> Automatic resource cleanup and proper stream lifecycle management</li>
 * </ul>
 *
 * <p><b>IMPORTANT - one thread, one pipeline:</b></p>
 * <ol>
 *   <li><b>A stream must not be used by more than one thread.</b> {@code ByteStream} is not thread-safe: create it,
 *       call its operations and consume it on a single thread. A parallel {@code ByteStream} ({@code parallel(..)})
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
 *   <li><b>File Processing:</b> Reading and processing binary files, byte buffers</li>
 *   <li><b>Data Transformation:</b> Converting byte arrays, encoding/decoding operations</li>
 *   <li><b>Network I/O:</b> Processing network packets, protocol data</li>
 *   <li><b>Cryptography:</b> Processing cryptographic data, hash calculations</li>
 *   <li><b>Image Processing:</b> Basic byte-level image data manipulation</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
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
 * ByteSummaryStatistics stats = ByteStream.of(byteArray)
 *     .filter(b -> b >= 0)   // keeps only non-negative bytes
 *     .summaryStatistics();  // gets min, max, avg, count
 *
 * // Parallel processing for large datasets
 * ByteStream.of(largeByteArray)
 *     .parallel()                 // switches to parallel processing
 *     .filter(this::isValidByte)  // filters in parallel
 *     .sequential()               // switches back to sequential
 *     .toByteList();              // collects results
 *
 * // Integration with other streams
 * Stream<String> strings = Stream.of("Hello", "World");
 * IntStream bytes = strings
 *     .flatMapToInt(s -> ByteStream.of(s.getBytes()).asIntStream())  // maps each string to its bytes
 *     .map(b -> b & 0xFF);                                           // transforms to unsigned int
 * }</pre>
 *
 * <p><b>Performance Considerations:</b>
 * <ul>
 *   <li>Use ByteStream instead of {@code Stream<Byte>} to avoid boxing overhead</li>
 *   <li>The benefit of parallel processing depends on input size, operation cost, and available processors; benchmark representative workloads</li>
 *   <li>Sequential processing is more efficient for small datasets and simple operations</li>
 *   <li>Most intermediate operations defer processing until traversal; consult each operation for eager evaluation or buffering</li>
 * </ul>
 *
 * <p><b>Set operations:</b> {@code intersection(Collection)} and {@code difference(Collection)} accept any
 * {@code Collection<?>} and compare each element as a boxed {@code Byte} using {@code equals}, so a collection of
 * another box type silently matches nothing: {@code ByteStream.of((byte) 1, (byte) 2).intersection(List.of(1, 2))} (a {@code List<Integer>}) is empty; use {@code List.of((byte) 1, (byte) 2)}.
 *
 * @see StreamBase
 * @see IntStream
 * @see LongStream
 * @see DoubleStream
 * @see Stream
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
     * Returns a stream consisting of the elements of this stream that match the given predicate.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param predicate a non-interfering, stateless predicate to apply to each element to determine if it should be included
     * @return a new {@link ByteStream} consisting of the elements that match the given predicate
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see Stream#filter(Predicate)
     */
    @ParallelSupported
    @IntermediateOp
    @Override
    public abstract ByteStream filter(final BytePredicate predicate) throws IllegalStateException, IllegalArgumentException;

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
     * ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5, (byte) 2, (byte) 1)
     *       .takeWhile(x -> x < 4)
     *       .toArray();   // returns [(byte) 1, (byte) 2, (byte) 3]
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
    public abstract ByteStream takeWhile(final BytePredicate predicate) throws IllegalStateException, IllegalArgumentException;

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
     * ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5, (byte) 2, (byte) 1)
     *       .dropWhile(x -> x < 4)
     *       .toArray();   // returns [(byte) 4, (byte) 5, (byte) 2, (byte) 1]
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
    public abstract ByteStream dropWhile(final BytePredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a ByteStream consisting of the results of applying the given function to the elements of this stream.
     * This is an intermediate operation that transforms each byte element using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4)
     *       .map(x -> (byte) (x * 2))
     *       .toArray();   // returns [(byte) 2, (byte) 4, (byte) 6, (byte) 8]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from byte to byte
     * @return a new ByteStream consisting of the results of applying the mapper function to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#map(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream map(ByteUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an IntStream consisting of the results of applying the given function to the elements of this stream.
     * This is an intermediate operation that transforms each byte element to an int value using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from byte to int
     * @return a new IntStream consisting of the results of applying the mapper function to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(ByteUnaryOperator)
     * @see #mapToObj(ByteFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream mapToInt(ByteToIntFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an object-valued Stream consisting of the results of applying the given function to the elements of this stream.
     * This is an intermediate operation that transforms each byte element to an object of type T using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element from byte to T
     * @return a new Stream of objects resulting from applying the mapper function to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(ByteUnaryOperator)
     * @see #mapToInt(ByteToIntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> mapToObj(ByteFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of replacing each element of this stream with the contents
     * of a mapped stream produced by applying the provided mapping function to each element.
     * <p>Each non-null mapped stream is closed after its contents are consumed or when the resulting
     * stream is closed. A null mapped stream is treated as empty.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2)
     *     .flatMap(x -> ByteStream.of(x, (byte)(x * 10)))
     *     .toArray();   // [1, 10, 2, 20]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from byte to ByteStream
     * @return a new {@link ByteStream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns this stream or the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapArray(ByteFunction)
     * @see #flatMapToInt(ByteFunction)
     * @see #flatMapToObj(ByteFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream flatMap(ByteFunction<? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException;

    // @ParallelSupported
    // @IntermediateOp
    // public abstract ByteStream flatmap(ByteFunction<ByteIterator> mapper);

    /**
     * Returns a stream consisting of the results of replacing each element of this stream with the contents
     * of a mapped {@link java.util.Collection Collection} produced by applying the provided mapping function to each element.
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for different {@code flatMap} variants:</p>
     * <ul>
     *   <li>{@link #flatMap(ByteFunction) flatMap} (uppercase 'M') - transforms each element into a {@link ByteStream}.</li>
     *   <li>{@link #flatmap(ByteFunction) flatmap} (this method, lowercase 'm') - transforms each element into a {@link java.util.Collection Collection} of {@link Byte}.</li>
     *   <li>{@link #flatMapArray(ByteFunction) flatMapArray} - transforms each element into a {@code byte[]}.</li>
     * </ul>
     *
     * <p>Each element is transformed into a collection, and all resulting collections are flattened
     * into a single {@code ByteStream}. If the mapper returns {@code null} or an empty collection
     * for a given element, that element contributes no values to the resulting stream.
     *
     * <p><b>Null elements within a collection</b> returned by the mapper are <em>not</em> propagated as
     * exceptions. Each {@code null} {@link Byte} entry is replaced with the primitive default value
     * {@code (byte) 0} so that this operation never throws {@link NullPointerException} when unboxing.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from byte to {@code Collection<Byte>}
     * @return a new {@code ByteStream} consisting of the flattened contents of the collections produced by the mapper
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
     * Returns a stream consisting of the results of replacing each element of this stream with the contents
     * of the array produced by applying the provided mapping function to each element.
     * A {@code null} array returned by the mapper is treated as empty.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2)
     *     .flatMapArray(x -> new byte[] {x, (byte)(x * 10)})
     *     .toArray();   // [1, 10, 2, 20]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from byte to byte[]
     * @return a new {@code ByteStream} consisting of the flattened contents of the arrays produced by the mapper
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
     * Returns an IntStream consisting of the results of replacing each element of this stream with the contents
     * of a mapped stream produced by applying the provided mapping function to each element.
     * <p>Each non-null mapped stream is closed after its contents are consumed or when the resulting
     * stream is closed. A null mapped stream is treated as empty.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2)
     *       .flatMapToInt(b -> IntStream.range(0, b))
     *       .toArray();   // [0, 0, 1]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from byte to IntStream
     * @return a new {@link IntStream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(ByteFunction)
     * @see #flatMapToObj(ByteFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream flatMapToInt(ByteFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException;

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
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element from byte to Stream&lt;T&gt;
     * @return a new object-valued {@link Stream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(ByteFunction)
     * @see #flatMapToInt(ByteFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapToObj(ByteFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an object-valued Stream consisting of the results of replacing each element of this stream
     * with the contents of a collection produced by applying the provided mapping function to each element.
     * A {@code null} collection returned by the mapper is treated as empty.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2)
     *       .flatmapToObj(b -> List.of("item" + b, "value" + b))
     *       .toList();   // ["item1", "value1", "item2", "value2"]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element from byte to Collection&lt;T&gt;
     * @return a new object-valued {@link Stream} consisting of the flattened contents of the collections produced by the mapper
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMapToObj(ByteFunction)
     * @see #flatMapArrayToObj(ByteFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatmapToObj(ByteFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Returns an object-valued Stream consisting of the results of replacing each element of this stream
     * with the contents of an array produced by applying the provided mapping function to each element.
     * A {@code null} array returned by the mapper is treated as empty.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)2, (byte)3)
     *       .flatMapArrayToObj(b -> new String[] {"val" + b, "item" + b})
     *       .toList();   // ["val2", "item2", "val3", "item3"]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element from byte to T[]
     * @return a new object-valued {@link Stream} consisting of the flattened contents of the arrays produced by the mapper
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
     * Returns a stream consisting of the results of applying the given function to the elements of this stream,
     * and only including non-empty results. This is useful for operations that may produce optional values,
     * allowing you to filter out empty optionals in a single operation.
     *
     * <p>This is an intermediate operation.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from byte to OptionalByte
     * @return a new ByteStream containing only values from non-empty OptionalByte results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(ByteUnaryOperator)
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream mapPartial(ByteFunction<OptionalByte> mapper) throws IllegalStateException, IllegalArgumentException;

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
     * // Group consecutive bytes within distance 2 and return the sum of first+last
     * ByteStream.of((byte)1, (byte)2, (byte)3, (byte)10, (byte)11)
     *     .rangeMap((first, next) -> next - first < 3, (first, last) -> (byte)(first + last))
     *     .toArray();   // [(byte)(1+3), (byte)(10+11)] = [4, 21]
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
    public abstract ByteStream rangeMap(final ByteBiPredicate sameRange, final ByteBinaryOperator mapper)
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
     * // Group consecutive bytes and map each range to a string summary
     * ByteStream.of((byte)1, (byte)2, (byte)3, (byte)10, (byte)11)
     *     .rangeMapToObj((first, next) -> next - first < 3, (first, last) -> first + ".." + last)
     *     .toList();   // ["1..3", "10..11"]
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
    public abstract <T> Stream<T> rangeMapToObj(final ByteBiPredicate sameRange, final ByteBiFunction<? extends T> mapper)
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
     * <p>During manual iteration, lookahead is cached only after a successful source read. A failed later read does not
     * replay elements already incorporated into the unfinished group; a successfully read candidate remains cached if
     * the grouping predicate throws.</p>
     *
     * @param collapsible a predicate that determines if two consecutive elements should be collapsed into the same group.
     *        The first parameter is the last (not the first) element of the current group, and the second parameter is the next element to check.
     * @return a stream of lists, each containing a sequence of consecutive elements that are collapsible with each other
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code collapsible} is {@code null}
     * @see Stream#collapse(BiPredicate)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<ByteList> collapse(final ByteBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException;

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
     * <p>During manual iteration, lookahead is cached only after a successful source read. A failed later read does not
     * replay elements already incorporated into the unfinished group; a successfully read candidate remains cached if
     * the grouping predicate throws.</p>
     *
     * @param collapsible a predicate that determines if two consecutive elements should be collapsed into the same group.
     *        The first parameter is the last (not the first) element of the current group, and the second parameter is the next element to check.
     * @param mergeFunction a function to merge two collapsible elements into one
     * @return a stream of merged elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code collapsible}, {@code mergeFunction} is {@code null}
     * @see Stream#collapse(BiPredicate, BinaryOperator)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract ByteStream collapse(final ByteBiPredicate collapsible, final ByteBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Collapses consecutive elements in the stream by applying a merge function when elements satisfy a three-element predicate.
     * When adjacent elements satisfy the collapsible predicate (applied with the first and last elements of the current group and the next element), they are merged using the provided merge function.
     * The collapsible predicate takes three elements: the first and last elements of the group, and the next element in the stream.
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
    public abstract ByteStream collapse(final ByteTriPredicate collapsible, final ByteBinaryOperator mergeFunction)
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
     * ByteStream.of((byte)1, (byte)2, (byte)3, (byte)4)
     *     .scan((a, b) -> (byte)(a + b))
     *     .toArray();   // [1, 3, 6, 10]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * <p>The first successfully read source element initializes the result without invoking the accumulator.</p>
     *
     * @param accumulator a {@code ByteBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code ByteStream} consisting of the results of the scan operation on the elements of the original stream.
     *         Returns an empty stream if this stream is empty.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(BinaryOperator)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract ByteStream scan(final ByteBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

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
     * ByteStream.of((byte)1, (byte)2, (byte)3, (byte)4)
     *     .scan((byte)10, (a, b) -> (byte)(a + b))
     *     .toArray();   // [11, 13, 16, 20]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @param init the initial value. It's only used once by the accumulator to calculate the first element in the returned stream.
     *        It will be ignored if this stream is empty and won't be the first element of the returned stream.
     * @param accumulator a {@code ByteBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code ByteStream} consisting of the results of the scan operation on the elements of the original stream.
     *         Returns an empty stream if this stream is empty.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(Object, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract ByteStream scan(final byte init, final ByteBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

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
     * @param init the initial accumulated value; also emitted first when {@code initIncluded} is {@code true}
     * @param initIncluded if {@code true}, the {@code init} value is included as the first element of the returned stream;
     *        if {@code false}, the scan starts from the first stream element combined with {@code init}, and {@code init} itself is not emitted.
     * @param accumulator a {@code ByteBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code ByteStream} consisting of the results of the scan operation on the elements of the original stream.
     *         If this stream is empty and {@code initIncluded} is {@code false}, returns an empty stream;
     *         if this stream is empty and {@code initIncluded} is {@code true}, returns a single-element stream containing {@code init}.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(Object, boolean, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract ByteStream scan(final byte init, final boolean initIncluded, final ByteBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the specified elements followed by the elements of this stream.
     *
     * <p>This is an intermediate operation.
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
     * @param a the elements to prepend to this stream
     * @return a stream with the specified elements prepended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract ByteStream prepend(final byte... a) throws IllegalStateException;

    /**
     * Returns a stream consisting of the elements of this stream with the specified elements appended.
     *
     * <p>This is an intermediate operation.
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
     * @param a the elements to append to this stream
     * @return a stream with the specified elements appended, or this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract ByteStream append(final byte... a) throws IllegalStateException;

    /**
     * Returns a stream consisting of this stream's elements when it is non-empty, or the specified elements when it is empty.
     *
     * <p>This is an intermediate operation.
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
     * @param a the elements to append if this stream is empty
     * @return a stream containing this stream's elements if it is non-empty, otherwise the specified elements; this stream
     *         itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract ByteStream appendIfEmpty(final byte... a) throws IllegalStateException;

    /**
     * Collects all elements of this stream into a ByteList.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteStream.of((byte)1, (byte)2, (byte)3).toByteList();
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; buffers all elements in memory.
     *
     * @return a ByteList containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract ByteList toByteList() throws IllegalStateException;

    /**
     * Returns a Map containing the results of applying the given functions to the elements of this stream.
     *
     * <p>This is a terminal operation.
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
     * @return a Map whose keys and values are the result of applying the provided mapping functions to the input elements
     * @throws IllegalStateException if the stream is already closed, or if duplicate keys are encountered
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
     * Returns a Map containing the results of applying the given functions to the elements of this stream.
     *
     * <p>This is a terminal operation.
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
     * @return a Map whose keys and values are the result of applying the provided mapping functions to the input elements
     * @throws IllegalStateException if the stream is already closed, or if duplicate keys are encountered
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
     * Returns a Map containing the results of applying the given functions to the elements of this stream.
     * If the mapped keys contain duplicates, the value mapping function is applied to each equal element,
     * and the results are merged using the provided merging function.
     *
     * <p>This is a terminal operation.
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
     * @return a Map whose keys and values are the result of applying the provided mapping functions to the input elements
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
     * Returns a Map containing the results of applying the given functions to the elements of this stream.
     * If the mapped keys contain duplicates, the value mapping function is applied to each equal element,
     * and the results are merged using the provided merging function.
     *
     * <p>This is a terminal operation.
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
     * @return a Map whose keys and values are the result of applying the provided mapping functions to the input elements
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
     * Groups the elements of this stream according to a classification function,
     * and returns the results in a Map where the keys are produced by the classification function
     * and the mapped values are the results of applying the downstream collector to elements that map to the associated key.
     *
     * <p>This is a terminal operation.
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
     * @return a Map containing the results of the group-by operation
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
     * Groups the elements of this stream according to a classification function,
     * and returns the results in a Map where the keys are produced by the classification function
     * and the mapped values are the results of applying the downstream collector to elements that map to the associated key.
     *
     * <p>This is a terminal operation.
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
     * @param <K> the type of the keys
     * @param <D> the result type of the downstream reduction
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception thrown by the classifier
     * @param keyMapper a classifier function mapping input elements to keys; a {@code null} key is allowed
     *        when the map created by {@code mapFactory} permits it
     * @param downstream a Collector implementing the downstream reduction
     * @param mapFactory a function which, when called, produces a new empty Map of the desired type
     * @return a Map containing the results of the group-by operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream}, or {@code mapFactory} is {@code null}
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
     * Performs a reduction on the elements of this stream, using the provided identity value and associative
     * accumulator function, and returns the reduced value.
     * The accumulator function takes two parameters: the current reduced value and the current stream element.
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
     * @return the result of the reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(Object, BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract byte reduce(byte identity, ByteBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a reduction on the elements of this stream, using the provided accumulator function, and returns the reduced value.
     * The accumulator function takes two parameters: the current reduced value and the current stream element.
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
     * @return an OptionalByte describing the result of the reduction. If the stream is empty, an empty {@code OptionalByte} is returned.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     */
    @ParallelSupported
    @TerminalOp
    public abstract OptionalByte reduce(ByteBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a mutable reduction operation on the elements of this stream using a
     * Collector-like pattern with supplier, accumulator, and combiner functions.
     *
     * <p>This is a terminal operation.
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
    public abstract <R> R collect(Supplier<R> supplier, ObjByteConsumer<? super R> accumulator, BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Performs a mutable reduction operation on the elements of this stream using only
     * a supplier and an accumulator function. This is a simplified collect operation for
     * use when the result container type has a built-in combining operation.
     *
     * <p>Only call this method when the returned type {@code R} is one of these types:
     * {@code Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}.
     * Otherwise, please call {@link #collect(Supplier, ObjByteConsumer, BiConsumer)}.
     *
     * <p>This is a terminal operation.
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
     * ByteStream.of((byte)1, (byte)2, (byte)3, (byte)4, (byte)5)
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
    public abstract <E extends Exception> void forEach(Throwables.ByteConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E;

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
     * @param <E> the type of exception thrown by the action
     * @param action a non-interfering action to perform on the elements, where the first parameter is the index and the second is the element
     *        &#9888;&#65039; On a parallel stream that index is an invocation counter shared by the
     *        workers, not the element's position; only sequential execution pairs an element with its
     *        true index. It is an {@code int}; an {@link ArithmeticException} is thrown if it exceeds {@code Integer.MAX_VALUE}.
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
     * Returns whether any elements of this stream match the provided predicate.
     * May not evaluate the predicate on all elements if not necessary for determining the result.
     * If the stream is empty then {@code false} is returned and the predicate is not evaluated.
     *
     * <p>This is a short-circuiting terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean hasNegative = ByteStream.of((byte)1, (byte)-2, (byte)3)
     *     .anyMatch(b -> b < 0);   // true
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
    public abstract <E extends Exception> boolean anyMatch(final Throwables.BytePredicate<E> predicate)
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
     * boolean allPositive = ByteStream.of((byte)1, (byte)2, (byte)3)
     *     .allMatch(b -> b > 0);   // true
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
    public abstract <E extends Exception> boolean allMatch(final Throwables.BytePredicate<E> predicate)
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
     * boolean noNegatives = ByteStream.of((byte)1, (byte)2, (byte)3)
     *     .noneMatch(b -> b < 0);   // true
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
    public abstract <E extends Exception> boolean noneMatch(final Throwables.BytePredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns the first element of this stream wrapped in an {@code OptionalByte}, or an empty
     * {@code OptionalByte} if this stream is empty. This is a short-circuiting terminal operation:
     * it stops at the first element without processing the rest of the stream, which is then closed.
     *
     * <p>This method is an alias of {@link #first()} even in parallel: it reads the first element
     * from the current pipeline iterator. Sequential streams preserve encounter order; parallel
     * intermediate operations may already have reordered the original source. The {@code findFirst} name is kept to align with
     * the standard {@link java.util.stream.Stream#findFirst()} API naming conventions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalByte first = ByteStream.of((byte) 1, (byte) 2, (byte) 3).findFirst();  // returns OptionalByte.of((byte) 1)
     * OptionalByte none = ByteStream.empty().findFirst();                            // returns OptionalByte.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return an {@code OptionalByte} containing the first element of the stream, or an empty {@code OptionalByte} if the stream is empty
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
     * Returns the first element of this stream wrapped in an {@code OptionalByte}, or an empty
     * {@code OptionalByte} if this stream is empty. This is a short-circuiting terminal operation:
     * it stops at the first element without processing the rest of the stream, which is then closed.
     *
     * <p>This method is an alias of {@link #first()} even in parallel: it reads the first element
     * from the current pipeline iterator. Sequential streams preserve encounter order; parallel
     * intermediate operations may already have reordered the original source. Use {@link #findAny(Throwables.BytePredicate)} for an
     * unordered parallel search. The {@code findAny} name is kept to align with the standard Stream API naming conventions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalByte any = ByteStream.of((byte) 1, (byte) 2, (byte) 3).findAny();  // returns OptionalByte.of((byte) 1)
     * OptionalByte none = ByteStream.empty().findAny();                          // returns OptionalByte.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return an {@code OptionalByte} containing the first element of the stream, or an empty {@code OptionalByte} if the stream is empty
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
     * Returns the first element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalByte}, or an empty {@code OptionalByte} if no element matches. This is a
     * short-circuiting terminal operation: it stops at the first match, and the stream is then closed.
     *
     * <p>When several elements match, the one at the smallest encounter-order index in the current
     * pipeline wins. Parallel intermediate operations may already have reordered the original source.
     * If that ordering guarantee is not needed,
     * {@link #findAny(Throwables.BytePredicate)} may find a match faster in parallel.</p>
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
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalByte} containing the first element that matches the predicate, or an empty {@code OptionalByte} if no element matches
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
     * Returns any element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalByte}, or an empty {@code OptionalByte} if no element matches. This is a
     * short-circuiting terminal operation: it stops as soon as a match is found, and the stream is then closed.
     *
     * <p>In sequential streams this behaves exactly like {@link #findFirst(Throwables.BytePredicate)}. In parallel
     * streams there is no ordering guarantee: the matching element found first by any worker thread is
     * returned, so the result may differ between runs — which is what can make it faster than
     * {@link #findFirst(Throwables.BytePredicate)} in parallel. (Note the contrast with the no-arg {@link #findAny()},
     * which is an alias of {@link #first()}.)</p>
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
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalByte} containing a matching element, or an empty {@code OptionalByte} if no element matches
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
     * Returns the last element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalByte}, or an empty {@code OptionalByte} if no element matches. This is a terminal
     * operation, and the stream is then closed.
     *
     * <p>Finding the last match generally requires traversing the source. Array-backed streams may
     * instead search backwards and stop at the first matching element. When several elements match,
     * the one at the largest encounter-order index in the current pipeline wins. Parallel
     * intermediate operations may already have reordered the original source.</p>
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
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalByte} containing the last element that matches the predicate, or an empty {@code OptionalByte} if no element matches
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
     * Returns an {@link OptionalByte} describing the minimum element of this stream,
     * or an empty {@code OptionalByte} if this stream is empty.
     *
     * <p>This is a terminal operation.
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
     * @return an {@code OptionalByte} containing the minimum element of this stream,
     *         or an empty {@code OptionalByte} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalByte min() throws IllegalStateException;

    /**
     * Returns an {@link OptionalByte} describing the maximum element of this stream,
     * or an empty {@code OptionalByte} if this stream is empty.
     *
     * <p>This is a terminal operation.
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
     * @return an {@code OptionalByte} containing the maximum element of this stream,
     *         or an empty {@code OptionalByte} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalByte max() throws IllegalStateException;

    /**
     * Returns the <i>k-th</i> largest element in the stream.
     * If the stream is empty or the count of elements is less than k, an empty {@code OptionalByte} is returned.
     *
     * <p>This is a terminal operation.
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
     * (a fixed table of 256 counts, or a buffer of at most {@code min(k, 2048)} elements): it never copies or sorts the whole stream.
     *
     * @param k the position of the element to find (1-based, so k=1 returns the largest element,
     *          k=2 returns the second-largest, etc.)
     * @return an {@code OptionalByte} containing the k-th largest element, or an empty {@code OptionalByte}
     *         if the stream is empty or the count of elements is less than k
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is less than 1.
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalByte kthLargest(int k) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the sum of all elements in this stream as an int. This is a terminal operation.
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
     * @return the sum of elements in this stream as an int. Returns 0 if the stream is empty.
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the sum overflows an {@code int}
     * @see #summaryStatistics()
     * @see #average()
     * @see #reduce(byte, ByteBinaryOperator)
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
     * @return an OptionalDouble containing the arithmetic mean of the elements of this stream,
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
     * <p>This is a terminal operation.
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
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a {@code ByteSummaryStatistics} describing various summary data about the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract ByteSummaryStatistics summaryStatistics() throws IllegalStateException;

    /**
     * Returns a pair consisting of ByteSummaryStatistics for the elements of this stream,
     * and an Optional containing a map of percentiles if the stream is not empty.
     * To calculate the percentiles of the elements in the stream, all elements will be loaded into memory and sorted
     * (using parallel sort when this stream is parallel) if not already sorted.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Pair<ByteSummaryStatistics, Optional<Map<Percentage, Byte>>> result =
     *     ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).summaryStatisticsAndPercentiles();
     * ByteSummaryStatistics stats = result.left();
     * Optional<Map<Percentage, Byte>> percentiles = result.right();
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; buffers all elements in memory.
     *
     * @return a {@code Pair} containing a {@code ByteSummaryStatistics} describing various summary data
     *         and an {@code Optional<Map<Percentage, Byte>>} containing percentile values
     * @throws IllegalStateException if the stream is already closed
     */
    @ParallelSupported
    @TerminalOp
    public abstract Pair<ByteSummaryStatistics, Optional<Map<Percentage, Byte>>> summaryStatisticsAndPercentiles() throws IllegalStateException;

    /**
     * Merges this stream with another stream, selecting elements based on the provided selector function.
     * The selector function determines which element to take next from the two streams.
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
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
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
     * Zips this stream with the given stream using the provided zip function.
     * The zip function takes elements from this stream and the given stream until either the current stream or the given stream runs out of elements.
     * The resulting stream will have the length of the shorter of the current stream and the given stream.
     * This is an intermediate operation.
     *
     * <p>This operation can be parallelized if the stream supports parallel processing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2, (byte)3)
     *           .zipWith(ByteStream.of((byte)10, (byte)20, (byte)30, (byte)40),
     *                    (a, b) -> (byte)(a + b))
     *           .toArray();   // returns [(byte)11, (byte)22, (byte)33]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the ByteStream to be combined with the current ByteStream. Must be {@code non-null}. Will be closed along with this ByteStream.
     * @param zipFunction a ByteBinaryOperator that determines the combination of elements in the combined ByteStream.
     * @return a new ByteStream that is the result of combining the current ByteStream with the given ByteStream
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     * @see #zipWith(ByteStream, byte, byte, ByteBinaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream zipWith(ByteStream b, ByteBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Zips this stream with two other streams using the provided zip function.
     * This is an intermediate operation that combines elements from three streams.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the second ByteStream to be combined with the current ByteStream. Will be closed along with this ByteStream.
     * @param c the third ByteStream to be combined with the current ByteStream. Will be closed along with this ByteStream.
     * @param zipFunction a ByteTernaryOperator that determines the combination of elements in the combined ByteStream.
     * @return a new ByteStream that is the result of combining the current ByteStream with the given ByteStreams
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     * @see #zipWith(ByteStream, ByteStream, byte, byte, byte, ByteTernaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream zipWith(ByteStream b, ByteStream c, ByteTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Zips this stream with the given stream using the provided zip function, with default values for missing elements.
     * This is an intermediate operation that combines elements from two streams pairwise.
     *
     * <p>The resulting stream will have the length of the longer of the two streams.
     * Default values are used when one stream runs out of elements before the other.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2, (byte)3)
     *           .zipWith(ByteStream.of((byte)10), (byte)0, (byte)0, (a, b) -> (byte)(a + b))
     *           .toArray();   // returns [(byte)11, (byte)2, (byte)3]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the ByteStream to be combined with the current ByteStream. Will be closed along with this ByteStream.
     * @param valueForNoneA the default value to use for the current ByteStream when it runs out of elements
     * @param valueForNoneB the default value to use for the given ByteStream when it runs out of elements
     * @param zipFunction a ByteBinaryOperator that determines the combination of elements in the combined ByteStream.
     * @return a new ByteStream that is the result of combining the current ByteStream with the given ByteStream
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream zipWith(ByteStream b, byte valueForNoneA, byte valueForNoneB, ByteBinaryOperator zipFunction)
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
     * ByteStream.of((byte)1, (byte)2, (byte)3)
     *           .zipWith(ByteStream.of((byte)10), ByteStream.of((byte)100),
     *                    (byte)0, (byte)0, (byte)0,
     *                    (a, b, c) -> (byte)(a + b + c))
     *           .toArray();   // returns [(byte)111, (byte)2, (byte)3]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the second ByteStream to be combined with the current ByteStream. Will be closed along with this ByteStream.
     * @param c the third ByteStream to be combined with the current ByteStream. Will be closed along with this ByteStream.
     * @param valueForNoneA the default value to use for the current ByteStream when it runs out of elements
     * @param valueForNoneB the default value to use for the second ByteStream when it runs out of elements
     * @param valueForNoneC the default value to use for the third ByteStream when it runs out of elements
     * @param zipFunction a ByteTernaryOperator that determines the combination of elements in the combined ByteStream.
     * @return a new ByteStream that is the result of combining the current ByteStream with the given ByteStreams
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract ByteStream zipWith(ByteStream b, ByteStream c, byte valueForNoneA, byte valueForNoneB, byte valueForNoneC, ByteTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Converts this ByteStream to an IntStream by widening each byte value to an int.
     *
     * <p>This is an intermediate operation.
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
     * @return an IntStream consisting of the elements of this stream, converted to int
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream asIntStream() throws IllegalStateException;

    /**
     * Returns a Stream consisting of the elements of this stream, each boxed to a Byte.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stream<Byte> boxedStream = ByteStream.of((byte)1, (byte)2, (byte)3)
     *     .boxed();   // returns Stream<Byte> containing [1, 2, 3]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a Stream consisting of the elements of this stream, each boxed to a Byte
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<Byte> boxed() throws IllegalStateException;

    /**
     * Returns an iterator over the elements of this stream.
     *
     * <p><b>Warning:</b> this method does not close the stream. Close it once the iteration is done - with
     * try-with-resources, as below - or the resources behind it may leak; a warning is logged when the stream has
     * close handlers. Prefer an eager terminal operation such as {@link #toArray()} when lazy pulling is not needed.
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
    public ByteIterator iterator() throws IllegalStateException {
        assertNotClosed();

        if (!isEmptyCloseHandlers(closeHandlers()) && logger.isWarnEnabled()) {
            logger.warn("Remember to close {} after iteration because it has close handlers", ClassUtil.getSimpleClassName(getClass()));
        }

        return iteratorEx();
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    abstract ByteIteratorEx iteratorEx() throws IllegalStateException;

    // private static final ByteStream EMPTY_STREAM = new ArrayByteStream(N.EMPTY_BYTE_ARRAY, true, null);

    /**
     * Returns an empty ByteStream with no elements.
     * This is a static factory method that creates a stream with zero elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream empty = ByteStream.empty();
     * long count = empty.count();   // 0
     *
     * // Useful as a default return value
     * public ByteStream getBytes() {
     *     return hasBytes() ? ByteStream.of(bytes) : ByteStream.empty();
     * }
     * }</pre>
     *
     * @return a new, empty ByteStream (each call returns a fresh instance)
     * @see #ofNullable(Byte)
     */
    public static ByteStream empty() {
        return new ArrayByteStream(N.EMPTY_BYTE_ARRAY, true, null);
    }

    /**
     * Returns a ByteStream that is lazily populated by an input supplier.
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
     * // Lazy creation — stream is built when first traversed
     * ByteStream stream = ByteStream.defer(() -> ByteStream.of((byte)1, (byte)2, (byte)3));
     * stream.toArray();   // [1, 2, 3]
     *
     * // Defer an expensive computation
     * ByteStream deferred = ByteStream.defer(() -> {
     *     byte[] data = loadBytesFromNetwork(); // invokes an expensive call
     *     return ByteStream.of(data);
     * });
     * // loadBytesFromNetwork() is not called until deferred is consumed (closing it unused does not call it)
     * }</pre>
     *
     * @param supplier the supplier that provides the ByteStream
     * @return a new ByteStream supplied by the given supplier
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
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
        final ByteStream result = ByteStream.of(iter).onClose(newCloseHandler((Runnable) () -> {
            iter.stop();
            deferred.closeSupplied();
        }));

        deferred.setDeferredStream(result);

        return result;
    }

    /**
     * Returns a ByteStream containing a single element if the provided element is {@code non-null},
     * otherwise returns an empty ByteStream.
     * This is a static factory method that handles potential {@code null} values gracefully.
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
     * Byte maybeByte = getOptionalByte();
     * ByteStream stream = ByteStream.ofNullable(maybeByte);
     * }</pre>
     *
     * @param e the element, possibly null
     * @return a ByteStream containing the element if {@code non-null}, otherwise an empty stream
     * @see #empty()
     * @see #of(byte...)
     */
    public static ByteStream ofNullable(final Byte e) {
        return e == null ? empty() : of(e);
    }

    /**
     * Returns a ByteStream whose elements are the specified values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.of((byte)1, (byte)2, (byte)3).toArray();   // [1, 2, 3]
     * }</pre>
     *
     * @param a the elements of the new stream; may be {@code null}. The array is not copied, so it must not be modified
     *        while the stream is in use
     * @return a new ByteStream consisting of the specified elements, or an empty stream if {@code a} is {@code null} or empty
     */
    public static ByteStream of(final byte... a) {
        return N.isEmpty(a) ? empty() : new ArrayByteStream(a);
    }

    /**
     * Returns a ByteStream whose elements are the specified values from the array
     * between fromIndex (inclusive) and toIndex (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] arr = {1, 2, 3, 4, 5};
     * ByteStream.of(arr, 1, 4).toArray();   // [2, 3, 4]
     * }</pre>
     *
     * @param a the array containing the elements (not copied, so it must not be modified while the stream is in use);
     *        a {@code null} array is treated as empty, so only the range {@code [0, 0)} is valid
     * @param fromIndex the starting index, inclusive
     * @param toIndex the ending index, exclusive
     * @return a ByteStream containing the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than
     *         the array length, or {@code fromIndex} is greater than {@code toIndex}
     */
    public static ByteStream of(final byte[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : new ArrayByteStream(a, fromIndex, toIndex);
    }

    /**
     * Returns a ByteStream whose elements are the unboxed values from the specified Byte array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Byte[] bytes = {Byte.valueOf((byte)1), Byte.valueOf((byte)2), Byte.valueOf((byte)3)};
     * ByteStream.of(bytes).toArray();   // [1, 2, 3]
     * }</pre>
     *
     * @param a the array of Byte objects ({@code null} elements are unboxed to {@code (byte) 0})
     * @return a new ByteStream containing the unboxed values from the array, or an empty stream if the array is {@code null} or empty
     */
    public static ByteStream of(final Byte[] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).mapToByte(FB.unbox());
    }

    /**
     * Returns a ByteStream whose elements are the unboxed values from the specified Byte array
     * between fromIndex (inclusive) and toIndex (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Byte[] bytes = {Byte.valueOf((byte)1), Byte.valueOf((byte)2), Byte.valueOf((byte)3), Byte.valueOf((byte)4)};
     * ByteStream.of(bytes, 1, 3).toArray();   // [2, 3]
     * }</pre>
     *
     * @param a the array of Byte objects ({@code null} elements are unboxed to {@code (byte) 0}); a {@code null} array is
     *        treated as empty, so only the range {@code [0, 0)} is valid
     * @param fromIndex the starting index, inclusive
     * @param toIndex the ending index, exclusive
     * @return a new ByteStream containing the unboxed values from the specified array range
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than
     *         the array length, or {@code fromIndex} is greater than {@code toIndex}
     */
    public static ByteStream of(final Byte[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : Stream.of(a, fromIndex, toIndex).mapToByte(FB.unbox());
    }

    /**
     * Returns a ByteStream whose elements are the unboxed values from the specified collection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Byte> list = Arrays.asList((byte)1, (byte)2, (byte)3);
     * ByteStream.of(list).toArray();   // [1, 2, 3]
     * }</pre>
     *
     * @param c the collection of Byte objects ({@code null} elements are unboxed to {@code (byte) 0})
     * @return a new ByteStream containing the unboxed values from the collection, or an empty stream if the collection is {@code null} or empty
     */
    public static ByteStream of(final Collection<? extends Byte> c) {
        return N.isEmpty(c) ? empty() : Stream.of(c).mapToByte(FB.unbox());
    }

    /**
     * Returns a ByteStream whose elements are provided by the specified {@link ByteIterator}.
     * Returns an empty stream if {@code iterator} is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter = ByteIterator.of((byte)1, (byte)2, (byte)3);
     * ByteStream.of(iter).toArray();   // [1, 2, 3]
     * }</pre>
     *
     * @param iterator the iterator providing the elements (may be {@code null})
     * @return a new ByteStream backed by {@code iterator}, or an empty stream if {@code iterator} is {@code null}
     */
    public static ByteStream of(final ByteIterator iterator) {
        return iterator == null ? empty() : new IteratorByteStream(iterator);
    }

    /**
     * Returns a ByteStream whose elements are the bytes from the specified {@link ByteBuffer}
     * between its current {@link ByteBuffer#position() position} (inclusive) and
     * {@link ByteBuffer#limit() limit} (exclusive). Returns an empty stream if {@code buf}
     * is {@code null}.
     *
     * <p>The window {@code [position, limit)} is fixed when this method is called. The elements are read from the
     * buffer when the stream is traversed (directly from its backing array when {@link ByteBuffer#hasArray()} is
     * {@code true}, otherwise by absolute {@code get(int)} on a {@link ByteBuffer#duplicate() duplicate} taken when this
     * method is called), so the stream is a live view of that window: a write to the buffer is seen by elements not
     * yet read. This method never changes the buffer's position or limit, and changing them afterwards (for example
     * with {@code limit(n)}, {@code flip()} or {@code clear()}) does not affect the stream, so the buffer remains
     * usable right away.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteBuffer buffer = ByteBuffer.wrap(new byte[]{1, 2, 3});
     * ByteStream stream = ByteStream.of(buffer);
     * // Stream of bytes [1, 2, 3]
     * }</pre>
     *
     * @param buf the ByteBuffer containing the elements (may be {@code null})
     * @return a new ByteStream over bytes in {@code buf} from {@code position} (inclusive)
     *         to {@code limit} (exclusive), or an empty stream if {@code buf} is {@code null}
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
        final ByteBuffer view = buf.duplicate();

        // IntStream.range(..).mapToByte(view::get) gave its stream exactly one close handler: the run-once link to its
        // internal range stream, whose close() releases nothing. Keep that shape (one run-once no-op handler, not
        // EMPTY_CLOSE_HANDLER, which counts as none) so that iterator()'s close warning and the onClose()/close()
        // behaviour stay as they were.
        final Collection<LocalRunnable> closeHandlers = mergeCloseHandlers(() -> {
            // the internal range stream's close(): nothing to release
        }, null);

        // Local class avoids capturing view/buf in synthetic final fields so the buffer is released on exhaustion.
        final class BufferIterator extends ByteIteratorEx {
            private ByteBuffer buffer;
            private int cursor;
            private final int toIndex;

            BufferIterator(final ByteBuffer buffer) {
                this.buffer = buffer;
                this.cursor = buffer.position();
                this.toIndex = buffer.limit();
            }

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final byte ret = buffer.get(cursor++);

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
            public byte[] toArray() {
                if (cursor >= toIndex) {
                    return N.EMPTY_BYTE_ARRAY; // what the inherited toList().trimToSize().internalArray() returned
                }

                final byte[] result = new byte[toIndex - cursor];
                buffer.get(cursor, result);
                cursor = toIndex;
                buffer = null;
                return result;
            }

            @Override
            public ByteList toList() {
                return ByteList.of(toArray());
            }
        }

        return new IteratorByteStream(new BufferIterator(view), closeHandlers);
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
     * <p>Reading is deferred until the returned stream is consumed. Reads are buffered, so a short-circuiting operation can advance the input beyond the bytes it emits; closing the stream discards unread buffered bytes. Consumption throws {@link UncheckedIOException} if reading from {@code is} fails.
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
     * InputStream sharedStream = getSharedInputStream();
     * ByteStream sharedByteStream = ByteStream.of(sharedStream, false);
     * byte[] sharedBytes = sharedByteStream.toArray();
     * // sharedStream is still open for other operations
     * }</pre>
     *
     * <p>Reading is deferred until the returned stream is consumed. Reads are buffered, so a short-circuiting operation can advance the input beyond the bytes it emits; closing the stream discards unread buffered bytes. Consumption throws {@link UncheckedIOException} if reading from {@code is} fails.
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

        final ByteIteratorEx iter = new ByteIteratorEx() {
            private byte[] buf = null;
            private boolean isEnd = false;
            private int count = 0;
            private int idx = 0;

            /**
             * @throws UncheckedIOException if reading from the source fails.
             */
            @Override
            public boolean hasNext() throws UncheckedIOException {
                if (idx >= count && !isEnd) {
                    if (buf == null) {
                        buf = new byte[8192];
                    }

                    try {
                        count = is.read(buf);
                        idx = 0;
                        if (count <= 0) {
                            isEnd = true;
                            buf = null;
                        }
                    } catch (final IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }

                return count > idx;
            }

            /**
             * @throws UncheckedIOException if reading from the source fails.
             * @throws NoSuchElementException if there are no more elements to read.
             */
            @Override
            public byte nextByte() throws UncheckedIOException, NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return buf[idx++];
            }

            /*
             * The bulk operations below consume the buffer a chunk at a time instead of element by element. They go
             * through hasNext(), so they issue exactly the same read(buf) calls, in the same order, as iteration does.
             */

            /**
             * @throws UncheckedIOException if reading from the source fails.
             */
            @Override
            public void advance(final long n) throws UncheckedIOException {
                long remaining = n;

                while (remaining > 0 && hasNext()) {
                    final int step = (int) Math.min(remaining, count - idx);
                    idx += step;
                    remaining -= step;
                }
            }

            /**
             * @throws UncheckedIOException if reading from the source fails.
             */
            @Override
            public long count() throws UncheckedIOException {
                long result = 0;

                while (hasNext()) {
                    result += count - idx;
                    idx = count;
                }

                return result;
            }

            /**
             * @throws UncheckedIOException if reading from the source fails.
             */
            @Override
            public byte[] toArray() throws UncheckedIOException {
                return readRemaining();
            }

            /**
             * @throws UncheckedIOException if reading from the source fails.
             */
            @Override
            public ByteList toList() throws UncheckedIOException {
                final byte[] rest = readRemaining();

                return rest.length == 0 ? new ByteList() : ByteList.of(rest);
            }

            // deep review 2026-11-30 G44: collects the rest of the input in 8K blocks and copies them once into an exactly
            // sized array (the first chunk is kept at its exact size, so an input that one read delivers needs nothing
            // else). The bytes used to be appended to a growing ByteArrayOutputStream, which copied them again at every
            // growth step and once more to trim the result (8 MB from a ByteArrayInputStream: toArray() allocated 39.5 MB
            // and took about 3.9 ms, now 16.0 MB and about 3.0 ms; toByteList() 31.5 MB -> 16.0 MB; an input that returns
            // one byte per read takes the same time as before).
            private byte[] readRemaining() throws UncheckedIOException {
                if (!hasNext()) {
                    return N.EMPTY_BYTE_ARRAY;
                }

                final byte[] first = N.copyOfRange(buf, idx, count);
                idx = count;

                if (!hasNext()) {
                    return first;
                }

                final List<byte[]> blocks = new ArrayList<>();
                blocks.add(first);
                byte[] tail = new byte[8192];
                int tailLen = 0;
                long total = first.length;

                do {
                    final int len = count - idx;
                    total += len;

                    if (total > Integer.MAX_VALUE - 8) {
                        throw new OutOfMemoryError("Required array size too large");
                    }

                    final int room = tail.length - tailLen;

                    // N.copy: a plain loop for a few bytes (an input that dribbles), System.arraycopy otherwise.
                    if (len <= room) {
                        N.copy(buf, idx, tail, tailLen, len);
                        tailLen += len;
                    } else {
                        // A chunk is at most as long as a block (both have the read-buffer size): it spans at most two.
                        N.copy(buf, idx, tail, tailLen, room);
                        blocks.add(tail);
                        tail = new byte[8192];
                        tailLen = len - room;
                        N.copy(buf, idx + room, tail, 0, tailLen);
                    }

                    idx = count;
                } while (hasNext());

                final byte[] result = new byte[(int) total];
                int pos = 0;

                for (final byte[] block : blocks) {
                    System.arraycopy(block, 0, result, pos, block.length);
                    pos += block.length;
                }

                System.arraycopy(tail, 0, result, pos, tailLen);

                return result;
            }
        };

        if (closeInputStreamWhenStreamIsClosed) {
            //noinspection resource
            return of(iter).onClose(Fn.close(is));
        } else {
            return of(iter);
        }
    }

    private static final Function<byte[][], ByteStream> flattMapper = ByteStream::flatten;

    /**
     * Returns a ByteStream whose elements are all the elements from the input two-dimensional array, flattened in row-major order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[][] array = {{1, 2}, {3, 4, 5}};
     * ByteStream.flatten(array).toArray();   // [1, 2, 3, 4, 5]
     * }</pre>
     *
     * @param a the two-dimensional array to flatten; may be {@code null} or empty, and {@code null} rows are skipped
     * @return a new ByteStream containing all elements from the two-dimensional array,
     *         or an empty stream if the array is {@code null} or empty
     */
    public static ByteStream flatten(final byte[][] a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        return concat(a);
    }

    /**
     * Returns a ByteStream whose elements are all the elements from the input two-dimensional array, flattened either
     * in row-major order (vertically = false) or column-major order (vertically = true).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[][] array = {{1, 2}, {3, 4}};
     * ByteStream.flatten(array, false).toArray();  // [1, 2, 3, 4] (row by row)
     * ByteStream.flatten(array, true).toArray();   // [1, 3, 2, 4] (column by column)
     * }</pre>
     *
     * @param a the two-dimensional array to flatten; may be {@code null} or empty, and {@code null} rows are treated as empty
     * @param vertically if {@code true}, elements are read column by column; if {@code false}, row by row
     * @return a new ByteStream containing all elements from the two-dimensional array,
     *         or an empty stream if the array is {@code null} or empty
     */
    public static ByteStream flatten(final byte[][] a, final boolean vertically) {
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

        for (final byte[] e : a) {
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

        final ByteIterator iter = new ByteIteratorEx() {
            private int rowNum = 0;
            private int colNum = 0;
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                return cnt < count;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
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

            // The remaining size is known: fill an exactly sized list with the same nextByte() calls instead of growing
            // one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public ByteList toList() {
                final long remaining = count - cnt;

                if (remaining <= 0) {
                    return new ByteList();
                }

                if (remaining > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                }

                final byte[] result = new byte[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    result[i] = nextByte();
                }

                return ByteList.of(result);
            }
        };

        return of(iter);
    }

    /**
     * Column-major iterator over a jagged {@code byte[][]} (rows of different lengths, or {@code null} rows) holding
     * {@code count > 0} elements in total. It keeps the indices (in row order) of the rows that have an element in the
     * current column. A row that is too short for one column is too short for every later one, so it is dropped once
     * instead of being rescanned for every column: O(count + rows) in total instead of O(rows * longest row).
     */
    private static ByteIterator flattenJaggedVertically(final byte[][] a, final long count, final int nonEmptyRows) {
        return new ByteIteratorEx() {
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
            public byte nextByte() throws NoSuchElementException {
                if (cnt >= count) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cnt++;

                if (activeIndex == activeCount) {
                    nextColumn();
                }

                final byte ret = a[activeRows[activeIndex++]][colNum];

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

            // The remaining size is known: fill an exactly sized list with the same nextByte() calls instead of growing
            // one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public ByteList toList() {
                final long remaining = count - cnt;

                if (remaining <= 0) {
                    return new ByteList();
                }

                if (remaining > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                }

                final byte[] result = new byte[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    result[i] = nextByte();
                }

                return ByteList.of(result);
            }
        };
    }

    /**
     * Returns a ByteStream whose elements are all the elements from the input two-dimensional array, flattened either
     * in row-major order (vertically = false) or column-major order (vertically = true).
     * If rows have different lengths, the valueForAlignment is used to pad shorter rows.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[][] array = {{1, 2}, {3}};
     * ByteStream.flatten(array, (byte)0, false).toArray();  // [1, 2, 3, 0] (row by row with padding)
     * ByteStream.flatten(array, (byte)0, true).toArray();   // [1, 3, 2, 0] (column by column with padding)
     * }</pre>
     *
     * @param a the two-dimensional array to flatten; may be {@code null} or empty, and a {@code null} row is padded like an empty one
     * @param valueForAlignment the element to append so each row/column has the same number of elements
     * @param vertically if {@code true}, elements are read column by column; if {@code false}, row by row
     * @return a new ByteStream containing all elements from the two-dimensional array with alignment padding
     *         ({@code rows * longest row length} elements), or an empty stream if the array is {@code null}, empty,
     *         or holds no elements
     */
    public static ByteStream flatten(final byte[][] a, final byte valueForAlignment, final boolean vertically) {
        if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            // Sized from the rows at this call, like the vertical walk: a single row is taken here, as is.
            return of(a[0]);
        }

        long n = 0;
        int maxLen = 0;

        for (final byte[] e : a) {
            n += N.len(e);
            maxLen = N.max(maxLen, N.len(e));
        }

        if (n == 0) {
            return empty();
        }

        final int rows = N.len(a);
        final int cols = maxLen;
        final long count = (long) rows * cols;
        ByteIterator iter = null;

        if (vertically) {
            iter = new ByteIteratorEx() {
                private int rowNum = 0;
                private int colNum = 0;
                private long cnt = 0;

                @Override
                public boolean hasNext() {
                    return cnt < count;
                }

                @Override
                public byte nextByte() throws NoSuchElementException {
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
                    if (n <= 0 || cnt >= count) {
                        return;
                    }

                    if (n >= count - cnt) {
                        cnt = count;
                    } else {
                        cnt += n;
                        colNum = (int) (cnt / rows);
                        rowNum = (int) (cnt % rows);
                    }
                }

                @Override
                public long count() {
                    final long ret = count - cnt;
                    cnt = count;
                    return ret;
                }

                // The remaining size is known: fill an exactly sized list with the same nextByte() calls instead of
                // growing one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
                @Override
                public ByteList toList() {
                    final long remaining = count - cnt;

                    if (remaining <= 0) {
                        return new ByteList();
                    }

                    if (remaining > Integer.MAX_VALUE - 8) {
                        throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                    }

                    final byte[] result = new byte[(int) remaining];

                    for (int i = 0; i < result.length; i++) {
                        result[i] = nextByte();
                    }

                    return ByteList.of(result);
                }
            };

        } else {
            iter = new ByteIteratorEx() {
                private int rowNum = 0;
                private int colNum = 0;
                private long cnt = 0;

                @Override
                public boolean hasNext() {
                    return cnt < count;
                }

                @Override
                public byte nextByte() throws NoSuchElementException {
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
                    if (n <= 0 || cnt >= count) {
                        return;
                    }

                    if (n >= count - cnt) {
                        cnt = count;
                    } else {
                        cnt += n;
                        rowNum = (int) (cnt / cols);
                        colNum = (int) (cnt % cols);
                    }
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
                public ByteList toList() {
                    final long remaining = count - cnt;

                    if (remaining <= 0) {
                        return new ByteList();
                    }

                    if (remaining > Integer.MAX_VALUE - 8) {
                        throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                    }

                    final byte[] result = new byte[(int) remaining];
                    final boolean fillPadding = valueForAlignment != 0;

                    if (colNum >= cols) {
                        colNum = 0;
                        rowNum++;
                    }

                    int pos = 0;
                    int r = rowNum;
                    int startCol = colNum;

                    while (r < rows) {
                        final byte[] row = a[r++];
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

                    return ByteList.of(result);
                }
            };
        }

        return of(iter);
    }

    /**
     * Returns a ByteStream whose elements are all the elements from the input three-dimensional array, flattened in row-major order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[][][] array = {{{1, 2}, {3}}, {{4, 5}}};
     * ByteStream.flatten(array).toArray();   // [1, 2, 3, 4, 5]
     * }</pre>
     *
     * @param a the three-dimensional array to flatten; may be {@code null} or empty, and {@code null} sub-arrays
     *        (at either level) are skipped
     * @return a new ByteStream containing all elements from the three-dimensional array,
     *         or an empty stream if the array is {@code null} or empty
     */
    public static ByteStream flatten(final byte[][][] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).flatMapToByte(flattMapper);
    }

    /**
     * Returns a ByteStream whose elements are the values from startInclusive (inclusive)
     * to endExclusive (exclusive) by an incremental step of 1.
     *
     * <p>An empty stream is returned if startInclusive is greater than or equal to endExclusive.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.range((byte)1, (byte)5).toArray();   // [1, 2, 3, 4]
     * }</pre>
     *
     * <p>The returned stream is known to be sorted, so {@code sorted()} returns it as is and {@code distinct()},
     * {@code min()}, {@code max()} and {@code kthLargest(k)} use their streaming sorted paths (as for
     * {@link IntStream#range(int, int)}).
     *
     * @param startInclusive the (inclusive) initial value
     * @param endExclusive the exclusive upper bound
     * @return a new ByteStream consisting of values from startInclusive (inclusive) to endExclusive (exclusive)
     */
    public static ByteStream range(final byte startInclusive, final byte endExclusive) {
        if (startInclusive >= endExclusive) {
            return empty();
        }

        // Flagged sorted (strictly ascending, distinct), like IntStream.range: sorted()/distinct()/min()/max()/kthLargest()
        // take their sorted fast paths.
        return new IteratorByteStream(new ByteIteratorEx() {
            private byte next = startInclusive;
            private int cnt = endExclusive - startInclusive;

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

                cnt = n >= cnt ? 0 : cnt - (int) n;
                next += (byte) n;
            }

            @Override
            public long count() {
                final long ret = cnt;
                cnt = 0;
                return ret;
            }

            @Override
            public byte[] toArray() {
                final byte[] result = new byte[cnt];

                for (int i = 0; i < cnt; i++) {
                    result[i] = next++;
                }

                cnt = 0;

                return result;
            }

            // toByteList() reads this: wrap the exactly sized toArray() result instead of growing a list element by element.
            // An empty remainder keeps the inherited path (cnt is at most 256 here, so there is no size-limit case).
            @Override
            public ByteList toList() {
                if (cnt <= 0) {
                    return super.toList();
                }

                return ByteList.of(toArray());
            }
        }, true, null);
    }

    /**
     * Returns a ByteStream whose elements are the values from startInclusive (inclusive)
     * to endExclusive (exclusive) by the specified incremental step.
     *
     * <p>An empty stream is returned if startInclusive is equal to endExclusive or if the range
     * and step have opposing signs.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.range((byte)0, (byte)10, (byte)2).toArray();   // [0, 2, 4, 6, 8]
     * ByteStream.range((byte)10, (byte)0, (byte)-2).toArray();  // [10, 8, 6, 4, 2]
     * }</pre>
     *
     * <p>An ascending range ({@code by > 0}) is known to be sorted, so {@code sorted()} returns it as is;
     * see {@link #range(byte, byte)}.
     *
     * @param startInclusive the (inclusive) initial value
     * @param endExclusive the exclusive end value (an upper bound for a positive {@code by}, a lower bound for a negative one)
     * @param by the incremental step; must not be zero; can be negative for descending sequences
     * @return a new ByteStream consisting of values from startInclusive (inclusive) to endExclusive (exclusive) by the specified step
     * @throws IllegalArgumentException if {@code by} is zero.
     */
    public static ByteStream range(final byte startInclusive, final byte endExclusive, final byte by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("'by' cannot be zero");
        }

        if (endExclusive == startInclusive || endExclusive > startInclusive != by > 0) {
            return empty();
        }

        // An ascending range (by > 0) is flagged sorted so the sorted fast paths apply; a descending one is not.
        return new IteratorByteStream(new ByteIteratorEx() {
            private byte next = startInclusive;
            private int cnt = (endExclusive - startInclusive) / by + ((endExclusive - startInclusive) % by == 0 ? 0 : 1);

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
                final byte result = next;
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

                cnt -= (int) n;
                next += (byte) (n * by);
            }

            @Override
            public long count() {
                final long ret = cnt;
                cnt = 0;
                return ret;
            }

            @Override
            public byte[] toArray() {
                final byte[] result = new byte[cnt];

                for (int i = 0; i < cnt; i++, next += by) {
                    result[i] = next;
                }

                cnt = 0;

                return result;
            }

            // toByteList() reads this: wrap the exactly sized toArray() result instead of growing a list element by element.
            // An empty remainder keeps the inherited path (cnt is at most 256 here, so there is no size-limit case).
            @Override
            public ByteList toList() {
                if (cnt <= 0) {
                    return super.toList();
                }

                return ByteList.of(toArray());
            }
        }, by > 0, null);
    }

    /**
     * Returns a ByteStream whose elements are the values from startInclusive (inclusive)
     * to endInclusive (inclusive) by an incremental step of 1.
     *
     * <p>An empty stream is returned if startInclusive is greater than endInclusive.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.rangeClosed((byte)1, (byte)5).toArray();   // [1, 2, 3, 4, 5]
     * }</pre>
     *
     * <p>The returned stream is known to be sorted, so {@code sorted()} returns it as is and {@code distinct()},
     * {@code min()}, {@code max()} and {@code kthLargest(k)} use their streaming sorted paths (as for
     * {@link IntStream#range(int, int)}).
     *
     * @param startInclusive the (inclusive) initial value
     * @param endInclusive the inclusive upper bound
     * @return a new ByteStream consisting of values from startInclusive (inclusive) to endInclusive (inclusive)
     */
    public static ByteStream rangeClosed(final byte startInclusive, final byte endInclusive) {
        if (startInclusive > endInclusive) {
            return empty();
        } else if (startInclusive == endInclusive) {
            return new ArrayByteStream(new byte[] { startInclusive }, true, null); // one element: trivially sorted
        }

        // Flagged sorted (strictly ascending, distinct), like IntStream.range: sorted()/distinct()/min()/max()/kthLargest()
        // take their sorted fast paths.
        return new IteratorByteStream(new ByteIteratorEx() {
            private byte next = startInclusive;
            private int cnt = endInclusive - startInclusive + 1;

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

                cnt = n >= cnt ? 0 : cnt - (int) n;
                next += (byte) n;
            }

            @Override
            public long count() {
                final long ret = cnt;
                cnt = 0;
                return ret;
            }

            @Override
            public byte[] toArray() {
                final byte[] result = new byte[cnt];

                for (int i = 0; i < cnt; i++) {
                    result[i] = next++;
                }

                cnt = 0;

                return result;
            }

            // toByteList() reads this: wrap the exactly sized toArray() result instead of growing a list element by element.
            // An empty remainder keeps the inherited path (cnt is at most 256 here, so there is no size-limit case).
            @Override
            public ByteList toList() {
                if (cnt <= 0) {
                    return super.toList();
                }

                return ByteList.of(toArray());
            }
        }, true, null);
    }

    /**
     * Returns a ByteStream whose elements are the values from startInclusive (inclusive)
     * to endInclusive (inclusive) by the specified incremental step.
     *
     * <p>An empty stream is returned if the range and step have opposing signs. If {@code startInclusive} equals
     * {@code endInclusive}, the stream holds that single value, whatever the sign of {@code by}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.rangeClosed((byte)0, (byte)10, (byte)2).toArray();   // [0, 2, 4, 6, 8, 10]
     * ByteStream.rangeClosed((byte)10, (byte)0, (byte)-2).toArray();  // [10, 8, 6, 4, 2, 0]
     * }</pre>
     *
     * <p>An ascending range ({@code by > 0}) is known to be sorted, so {@code sorted()} returns it as is;
     * see {@link #range(byte, byte)}.
     *
     * @param startInclusive the (inclusive) initial value
     * @param endInclusive the inclusive end value (an upper bound for a positive {@code by}, a lower bound for a negative one)
     * @param by the incremental step; must not be zero; can be negative for descending sequences
     * @return a new ByteStream consisting of values from startInclusive (inclusive) to endInclusive (inclusive) by the specified step
     * @throws IllegalArgumentException if {@code by} is zero.
     */
    public static ByteStream rangeClosed(final byte startInclusive, final byte endInclusive, final byte by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("'by' cannot be zero");
        }

        if (endInclusive == startInclusive) {
            return new ArrayByteStream(new byte[] { startInclusive }, true, null); // one element: trivially sorted
        } else if (endInclusive > startInclusive != by > 0) {
            return empty();
        }

        // An ascending range (by > 0) is flagged sorted so the sorted fast paths apply; a descending one is not.
        return new IteratorByteStream(new ByteIteratorEx() {
            private byte next = startInclusive;
            private int cnt = (endInclusive - startInclusive) / by + 1;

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
                final byte result = next;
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

                cnt -= (int) n;
                next += (byte) (n * by);
            }

            @Override
            public long count() {
                final long ret = cnt;
                cnt = 0;
                return ret;
            }

            @Override
            public byte[] toArray() {
                final byte[] result = new byte[cnt];

                for (int i = 0; i < cnt; i++, next += by) {
                    result[i] = next;
                }

                cnt = 0;

                return result;
            }

            // toByteList() reads this: wrap the exactly sized toArray() result instead of growing a list element by element.
            // An empty remainder keeps the inherited path (cnt is at most 256 here, so there is no size-limit case).
            @Override
            public ByteList toList() {
                if (cnt <= 0) {
                    return super.toList();
                }

                return ByteList.of(toArray());
            }
        }, by > 0, null);
    }

    /**
     * Returns a sequential ByteStream where each element is equal to the supplied value, repeated n times.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.repeat((byte)7, 3).toArray();   // [7, 7, 7]
     * }</pre>
     *
     * @param element the element to repeat
     * @param n the number of times to repeat the element
     * @return a new ByteStream consisting of the element repeated n times
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public static ByteStream repeat(final byte element, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return empty();
        } else if (n < 10) {
            return new ArrayByteStream(Array.repeat(element, (int) n), true, null);
        }

        return new IteratorByteStream(new ByteIteratorEx() {
            private long cnt = n;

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
        }, true, null);
    }

    /**
     * Returns an infinite sequential unordered {@code ByteStream} where each element is a randomly
     * generated {@code byte}. The random values are uniformly distributed over the full signed
     * byte range: {@code Byte.MIN_VALUE} (-128) to {@code Byte.MAX_VALUE} (127), inclusive.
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
     * @return an infinite {@code ByteStream} of random {@code byte} values uniformly distributed
     *         over the range {@code [Byte.MIN_VALUE, Byte.MAX_VALUE]}
     * @see #generate(ByteSupplier)
     */
    public static ByteStream random() {
        final int bound = Byte.MAX_VALUE - Byte.MIN_VALUE + 1;

        return generate(() -> (byte) (ThreadLocalRandom.current().nextInt(bound) + Byte.MIN_VALUE));
    }

    /**
     * Creates a stream that iterates using the given <i>hasNext</i> and <i>next</i> suppliers.
     * The stream continues producing elements as long as the {@code hasNext} supplier returns {@code true}.
     * After that supplier first returns {@code false}, the stream remains exhausted and the supplier
     * is not invoked again.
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
     * @param hasNext a BooleanSupplier that returns {@code true} if the iteration should continue
     * @param next a ByteSupplier that provides the next byte in the iteration
     * @return a ByteStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code next} is {@code null}.
     * @see Stream#iterate(BooleanSupplier, Supplier)
     */
    public static ByteStream iterate(final BooleanSupplier hasNext, final ByteSupplier next) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(next, cs.next);

        return new IteratorByteStream(new ByteIteratorEx() {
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
            public byte nextByte() throws NoSuchElementException {
                if (!hasNextVal && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;
                return next.getAsByte();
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
     * MutableByte count = MutableByte.of((byte)0);
     * ByteStream.iterate((byte)1, () -> count.incrementAndGet() < 5, x -> (byte)(x * 2))
     *     .toArray();   // [1, 2, 4, 8]
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext a BooleanSupplier that returns {@code true} if the iteration should continue
     * @param f a function to apply to the previous element to generate the next element
     * @return a ByteStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, BooleanSupplier, UnaryOperator)
     */
    public static ByteStream iterate(final byte init, final BooleanSupplier hasNext, final ByteUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return new IteratorByteStream(new ByteIteratorEx() {
            private byte cur = 0;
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
            public byte nextByte() throws NoSuchElementException {
                if (!hasNextVal && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;

                if (isFirst) {
                    isFirst = false;
                    cur = init;
                } else {
                    cur = f.applyAsByte(cur);
                }

                return cur;
            }
        });
    }

    /**
     * Creates a stream that iterates from an initial value, applying a function to generate subsequent values,
     * and continues as long as a predicate is satisfied.
     * After the predicate first returns {@code false}, the stream remains exhausted: neither the predicate nor
     * {@code f} is invoked again.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.iterate((byte)1, x -> x < 10, x -> (byte)(x * 2)).toArray();   // [1, 2, 4, 8]
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext determines if the returned stream has next by hasNext.test(init) for the first time and hasNext.test(f.applyAsByte(previous)) for remaining.
     * @param f a function to apply to the previous element to generate the next element
     * @return a ByteStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, Predicate, UnaryOperator)
     */
    public static ByteStream iterate(final byte init, final BytePredicate hasNext, final ByteUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return new IteratorByteStream(new ByteIteratorEx() {
            private byte cur = 0;
            private boolean isFirst = true;
            private boolean hasMore = true;
            private boolean hasNextVal = false;
            private byte pending;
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
                            pending = f.applyAsByte(cur);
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
            public byte nextByte() throws NoSuchElementException {
                if (!hasNextVal && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;
                return cur;
            }
        });
    }

    /**
     * Creates an infinite stream that iterates from an initial value, applying a function to generate subsequent values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.iterate((byte)1, x -> (byte)(x * 2)).limit(5).toArray();   // [1, 2, 4, 8, 16]
     * }</pre>
     *
     * @param init the initial value
     * @param f a function to apply to the previous element to generate the next element
     * @return an infinite ByteStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code f} is {@code null}.
     * @see Stream#iterate(Object, UnaryOperator)
     */
    public static ByteStream iterate(final byte init, final ByteUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(f, cs.f);

        return new IteratorByteStream(new ByteIteratorEx() {
            private byte cur = 0;
            private boolean isFirst = true;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public byte nextByte() {
                if (isFirst) {
                    isFirst = false;
                    cur = init;
                } else {
                    cur = f.applyAsByte(cur);
                }

                return cur;
            }
        });
    }

    /**
     * Generates an infinite ByteStream using the provided ByteSupplier.
     * The supplier is used to generate each element of the stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteStream.generate(() -> (byte)42).limit(3).toArray();   // [42, 42, 42]
     * }</pre>
     *
     * @param s the ByteSupplier that provides the elements of the stream
     * @return an infinite ByteStream generated by the given supplier
     * @throws IllegalArgumentException if {@code s} is {@code null}.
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
     * Concatenates multiple arrays of bytes into a single ByteStream.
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

        return of(new ByteIteratorEx() {
            private int rowIndex = 0;
            private byte[] cur = null;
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
            public byte nextByte() throws NoSuchElementException {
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
            public byte[] toArray() {
                long total = cur == null ? 0 : cur.length - cursor;

                for (int i = rowIndex; i < a.length; i++) {
                    total += N.len(a[i]);
                }

                if (total == 0) {
                    cur = null;
                    cursor = 0;
                    rowIndex = a.length;
                    return N.EMPTY_BYTE_ARRAY;
                }

                if (total > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + total);
                }

                final byte[] result = new byte[(int) total];
                int pos = 0;

                if (cur != null && cursor < cur.length) {
                    final int len = cur.length - cursor;
                    System.arraycopy(cur, cursor, result, 0, len);
                    pos = len;
                }

                while (rowIndex < a.length) {
                    final byte[] row = a[rowIndex++];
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
            public ByteList toList() {
                return ByteList.of(toArray());
            }
        });
    }

    /**
     * Concatenates multiple ByteIterators into a single ByteStream.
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
     * Concatenates multiple ByteStreams into a single ByteStream.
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
     * Concatenates a list of byte arrays into a single ByteStream.
     *
     * <p>The list is not copied: it is read, while the stream is traversed, through an iterator obtained when this
     * method is called. It must therefore not be structurally modified between this call and the end of the traversal
     * (a change in between may fail the traversal with {@code ConcurrentModificationException}, or be seen by it: an
     * {@code ArrayList} cleared before the traversal gives an empty stream).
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

        return of(new ByteIteratorEx() {
            private final Iterator<byte[]> iter = c.iterator();
            private byte[] cur;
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
            public byte nextByte() throws NoSuchElementException {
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

            // deep review 2026-11-30 G44: the remaining arrays are taken from the list first, so that the result can be
            // allocated once at its exact size and every array copied into it once, as concat(byte[]...) does. They used
            // to be appended to a growing ByteArrayOutputStream, which copied the bytes again at every growth step and
            // once more to trim the result (4 arrays of 1M bytes: toArray() 1.46 ms and 16.6 MB, now 0.42 ms and 4.0 MB).
            @Override
            public byte[] toArray() {
                if (!hasNext()) {
                    return N.EMPTY_BYTE_ARRAY;
                }

                final byte[] first = cur;
                final int firstFrom = cursor;
                final List<byte[]> rest = new ArrayList<>();
                long total = first.length - firstFrom;

                cur = null;
                cursor = 0;

                while (iter.hasNext()) {
                    final byte[] next = iter.next();

                    if (N.notEmpty(next)) {
                        rest.add(next);
                        total += next.length;
                    }
                }

                if (total > Integer.MAX_VALUE - 8) {
                    throw new OutOfMemoryError("Required array size too large"); // as the growing buffer did
                }

                final byte[] result = new byte[(int) total];
                int pos = first.length - firstFrom;
                System.arraycopy(first, firstFrom, result, 0, pos);

                for (final byte[] next : rest) {
                    System.arraycopy(next, 0, result, pos, next.length);
                    pos += next.length;
                }

                return result;
            }

            @Override
            public ByteList toList() {
                final byte[] rest = toArray();

                return rest.length == 0 ? new ByteList() : ByteList.of(rest);
            }
        });
    }

    /**
     * Concatenates a collection of ByteStream into a single ByteStream.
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

        final List<? extends ByteStream> sources = new ArrayList<>(streams);

        // deep review 2026-11-30 G44: a named local class instead of an anonymous one, so that count()/toList() below can
        // recognize the iterator of a nested concat (a.append(b).append(c) is concat(concat(a, b), c)).
        final class ConcatIterator extends ByteIteratorEx {
            private final ListIterator<? extends ByteStream> iterators = sources.listIterator();
            private ByteStream cur;
            private ByteIterator iter;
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
                        final ByteStream toClose = cur;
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
            public byte nextByte() throws NoSuchElementException {
                if (closed || (!hasNextVal && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;
                return iter.nextByte();
            }

            // deep review 2026-11-30 G44: count() and toList() (which the inherited toArray() uses) take the rest of an
            // array-backed input in one step - an O(1) count or one array copy - instead of one hasNext()/nextByte() pair
            // per element (measured with two arrays of 1M bytes: of(a).append(b).toArray() 14 ms -> 1.4 ms, count() 9.7 ms
            // -> 0.02 ms). Only two kinds of input are taken that way, because for them the result is exactly the
            // element-wise one: an array-backed stream, whose iterator runs no callback (so nothing can close this stream
            // in the middle of the step), and a nested concat without further stages, whose own count()/toList() follow
            // this same rule and which is closed, and so stopped, together with this stream. Every other input is still
            // read element by element, with the same hasNext()/nextByte() calls as the inherited implementations: an input
            // whose callback closes this stream stops the concat with that element as the last one reported.
            private boolean isBulkInput() {
                return cur instanceof ArrayByteStream || iter instanceof ConcatIterator;
            }

            @Override
            public long count() {
                long result = 0;

                while (hasNext()) {
                    if (isBulkInput()) {
                        hasNextVal = false;
                        result += iter.count();
                    } else {
                        nextByte();
                        result++;
                    }
                }

                return result;
            }

            @Override
            public ByteList toList() {
                ByteList result = null;

                while (hasNext()) {
                    if (isBulkInput()) {
                        hasNextVal = false;
                        final byte[] part = iter.toArray();

                        if (result == null) {
                            result = ByteList.of(part);
                        } else {
                            result.addAll(part);
                        }
                    } else {
                        if (result == null) {
                            result = new ByteList();
                        }

                        result.add(nextByte());
                    }
                }

                return result == null ? new ByteList() : result;
            }

            @Override
            public void closeResource() {
                closed = true;
            }
        }

        final ConcatIterator concatIter = new ConcatIterator();

        return new IteratorByteStream(concatIter).onClose(concatIter::closeResource).onClose(newCloseHandler(sources));
    }

    /**
     * Concatenates a collection of ByteIterator into a single ByteStream.
     *
     * <p>The collection's membership and encounter order are snapshotted when this method is called, so later
     * changes to the collection are not seen by the returned stream. Snapshotting does not traverse the supplied
     * iterators or modify the supplied collection.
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

        // Snapshot the collection now: it used to be iterated lazily, so a later change by the caller either
        // leaked into the stream or raised ConcurrentModificationException during traversal.
        final List<ByteIterator> sources = new ArrayList<>(byteIterators);

        if (sources.isEmpty()) {
            return empty();
        }

        return new IteratorByteStream(new ByteIteratorEx() {
            private final ListIterator<ByteIterator> iter = sources.listIterator();
            private ByteIterator cur;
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
            public byte nextByte() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return cur.nextByte();
            }
        });
    }

    /**
     * Zips two byte arrays into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from two arrays by applying
     * the specified function to each pair of values at the same position.
     *
     * <p>The resulting stream ends when either array runs out of values, even if the other
     * array has remaining elements.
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
     * @param zipFunction the function to combine elements from both arrays
     * @return a stream of combined values, or an empty stream if either input array is
     *         {@code null} or empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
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
     * Zips three byte arrays into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from three arrays by applying
     * the specified function to each triple of values at the same position.
     *
     * <p>The resulting stream ends when any array runs out of values, even if the other
     * arrays have remaining elements.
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
     * @param zipFunction the function to combine elements from all three arrays
     * @return a stream of combined values, or an empty stream if any input array is
     *         {@code null} or empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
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
     * Zips two byte iterators into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from two iterators by applying
     * the specified function to each pair of values.
     *
     * <p>The resulting stream ends when either iterator runs out of values, even if the other
     * iterator has remaining elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator a = ByteIterator.of((byte)1, (byte)2, (byte)3);
     * ByteIterator b = ByteIterator.of((byte)10, (byte)20, (byte)30);
     * ByteStream.zip(a, b, (x, y) -> (byte)(x + y))
     *           .toByteList();   // returns [11, 22, 33]
     * }</pre>
     *
     * @param a the first ByteIterator. Can be {@code null} (treated as empty)
     * @param b the second ByteIterator. Can be {@code null} (treated as empty)
     * @param zipFunction the function to combine elements from both iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Iterator, Iterator, BiFunction)
     */
    public static ByteStream zip(final ByteIterator a, final ByteIterator b, final ByteBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorByteStream(new ByteIteratorEx() {
            private final ByteIterator iterA = a == null ? ByteIterator.empty() : a;
            private final ByteIterator iterB = b == null ? ByteIterator.empty() : b;
            // Cache the hasNext() result and guard nextByte() with it: without the guard, nextByte() on an exhausted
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
            public byte nextByte() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return zipFunction.applyAsByte(iterA.nextByte(), iterB.nextByte());
            }
        });
    }

    /**
     * Zips three byte iterators into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from three iterators by applying
     * the specified function to each triple of values.
     *
     * <p>The resulting stream ends when any iterator runs out of values, even if the other
     * iterators have remaining elements.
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
     * @param a the first ByteIterator. Can be {@code null} (treated as empty)
     * @param b the second ByteIterator. Can be {@code null} (treated as empty)
     * @param c the third ByteIterator. Can be {@code null} (treated as empty)
     * @param zipFunction the function to combine elements from all three iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Iterator, Iterator, Iterator, TriFunction)
     */
    public static ByteStream zip(final ByteIterator a, final ByteIterator b, final ByteIterator c, final ByteTernaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorByteStream(new ByteIteratorEx() {
            private final ByteIterator iterA = a == null ? ByteIterator.empty() : a;
            private final ByteIterator iterB = b == null ? ByteIterator.empty() : b;
            private final ByteIterator iterC = c == null ? ByteIterator.empty() : c;
            // Cache the hasNext() result and guard nextByte() with it: without the guard, nextByte() on an exhausted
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
            public byte nextByte() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return zipFunction.applyAsByte(iterA.nextByte(), iterB.nextByte(), iterC.nextByte());
            }
        });
    }

    /**
     * Zips two byte streams into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from two streams by applying
     * the specified function to each pair of values.
     *
     * <p>The resulting stream ends when either stream runs out of values, even if the other
     * stream has remaining elements. Input streams are closed when the returned stream is closed.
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
     * @param zipFunction the function to combine elements from both streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see Stream#zip(Stream, Stream, BiFunction)
     */
    public static ByteStream zip(final ByteStream a, final ByteStream b, final ByteBinaryOperator zipFunction)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b), (ia, ib) -> zip(ia, ib, zipFunction).onClose(newCloseHandler(a, b)));
    }

    /**
     * Zips three byte streams into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from three streams by applying
     * the specified function to each triple of values.
     *
     * <p>The resulting stream ends when any stream runs out of values, even if the other
     * streams have remaining elements. Input streams are closed when the returned stream is closed.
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
     * @param zipFunction the function to combine elements from all three streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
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
     * Zips multiple byte streams into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from multiple streams by applying
     * the specified function to each array of values at the same position.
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
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if any stream in {@code streams} is already closed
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
     * Zips two byte arrays into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from two arrays by applying
     * the specified function to each pair of values at the same position.
     *
     * <p>The resulting stream ends when all arrays run out of values. If one array runs out
     * before the others, the specified default value is used for the exhausted array.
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
     * @param valueForNoneA the default value to use if the first array is shorter
     * @param valueForNoneB the default value to use if the second array is shorter
     * @param zipFunction the function to combine elements from both arrays.
     * @return a stream of combined values, as long as the longer array; empty if both arrays are {@code null} or empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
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
     * Zips three byte arrays into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from three arrays by applying
     * the specified function to each triple of values at the same position.
     *
     * <p>The resulting stream ends when all arrays run out of values. If one array runs out
     * before the others, the specified default value is used for the exhausted array.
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
     * @param valueForNoneA the default value to use if the first array is shorter
     * @param valueForNoneB the default value to use if the second array is shorter
     * @param valueForNoneC the default value to use if the third array is shorter
     * @param zipFunction the function to combine elements from all three arrays.
     * @return a stream of combined values, as long as the longest array; empty if all three arrays are {@code null} or empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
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
     * Zips two byte iterators into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from two iterators by applying
     * the specified function to each pair of values.
     *
     * <p>The resulting stream ends when all iterators run out of values. If one iterator runs out
     * before the others, the specified default value is used for the exhausted iterator.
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
     * so no element is lost and the later pairs are not shifted.</p>
     *
     * @param a the first ByteIterator, may be {@code null} (treated as empty)
     * @param b the second ByteIterator, may be {@code null} (treated as empty)
     * @param valueForNoneA the default value to use if the first iterator is shorter
     * @param valueForNoneB the default value to use if the second iterator is shorter
     * @param zipFunction the function to combine elements from both iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Iterator, Iterator, Object, Object, BiFunction)
     */
    public static ByteStream zip(final ByteIterator a, final ByteIterator b, final byte valueForNoneA, final byte valueForNoneB,
            final ByteBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorByteStream(new ByteIteratorEx() {
            private ByteIterator iterA = a == null ? ByteIterator.empty() : a; // not final: see pushBackA
            private final ByteIterator iterB = b == null ? ByteIterator.empty() : b;

            @Override
            public boolean hasNext() {
                return iterA.hasNext() || iterB.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                // deep review 2026-11-30 (round 8, Z-1): the inputs are asked and read in the r169 order (iterA, then
                // iterB). If iterB fails after iterA was read, that element is pushed back in front of iterA
                // (pushBackA) and the exception is passed on: the next call reads it again, asks iterB again and so
                // completes the interrupted pair, so no element is lost and the later pairs are not shifted (the result
                // after a retry is that of Seq.zip). The normal path is the r169 code: a try/catch costs nothing until
                // something throws, whereas a per-tuple test of an "interrupted" field measured up to +20% per tuple in
                // the N-ary zip. An element whose next() failed counts as not read, and the number of hasNext() calls
                // is unchanged.
                if (iterA.hasNext()) {
                    final byte nextA = iterA.nextByte();
                    final byte nextB;

                    try {
                        nextB = iterB.hasNext() ? iterB.nextByte() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        throw e;
                    }

                    return zipFunction.applyAsByte(nextA, nextB);
                } else if (iterB.hasNext()) {
                    return zipFunction.applyAsByte(valueForNoneA, iterB.nextByte());
                } else {
                    // All inputs exhausted: this branch used to delegate to the last iterator's nextByte(), so the
                    // outcome depended on that iterator instead of always being NoSuchElementException.
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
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
        });
    }

    /**
     * Zips three byte iterators into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from three iterators by applying
     * the specified function to each triple of values.
     *
     * <p>The resulting stream ends when all iterators run out of values. If one iterator runs out
     * before the others, the specified default value is used for the exhausted iterator.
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
     * on, so no element is lost and the later triples are not shifted.</p>
     *
     * @param a the first ByteIterator, may be {@code null} (treated as empty)
     * @param b the second ByteIterator, may be {@code null} (treated as empty)
     * @param c the third ByteIterator, may be {@code null} (treated as empty)
     * @param valueForNoneA the default value to use if the first iterator is shorter
     * @param valueForNoneB the default value to use if the second iterator is shorter
     * @param valueForNoneC the default value to use if the third iterator is shorter
     * @param zipFunction the function to combine elements from all three iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Iterator, Iterator, Iterator, Object, Object, Object, TriFunction)
     */
    public static ByteStream zip(final ByteIterator a, final ByteIterator b, final ByteIterator c, final byte valueForNoneA, final byte valueForNoneB,
            final byte valueForNoneC, final ByteTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorByteStream(new ByteIteratorEx() {
            private ByteIterator iterA = a == null ? ByteIterator.empty() : a; // not final: see pushBackA
            private ByteIterator iterB = b == null ? ByteIterator.empty() : b; // not final: see pushBackB
            private final ByteIterator iterC = c == null ? ByteIterator.empty() : c;

            @Override
            public boolean hasNext() {
                return iterA.hasNext() || iterB.hasNext() || iterC.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                // deep review 2026-11-30 (round 8, Z-1): the inputs are asked and read in the r169 order (iterA, iterB,
                // iterC). If a later input fails after earlier ones were read, their elements are pushed back in front
                // of their inputs (pushBackA, pushBackB) and the exception is passed on: the next call reads them
                // again, asks the failed input again and so completes the interrupted triple, so no element is lost and
                // the later triples are not shifted (the result after a retry is that of Seq.zip). The normal path is
                // the r169 code: a try/catch costs nothing until something throws, whereas a per-tuple test of an
                // "interrupted" field measured up to +20% per tuple in the N-ary zip. An element whose next() failed
                // counts as not read, and the number of hasNext() calls is unchanged.
                if (iterA.hasNext()) {
                    final byte nextA = iterA.nextByte();
                    final byte nextB;

                    try {
                        nextB = iterB.hasNext() ? iterB.nextByte() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        throw e;
                    }

                    final byte nextC;

                    try {
                        nextC = iterC.hasNext() ? iterC.nextByte() : valueForNoneC;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        pushBackB(nextB);
                        throw e;
                    }

                    return zipFunction.applyAsByte(nextA, nextB, nextC);
                } else if (iterB.hasNext()) {
                    final byte nextB = iterB.nextByte();
                    final byte nextC;

                    try {
                        nextC = iterC.hasNext() ? iterC.nextByte() : valueForNoneC;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackB(nextB);
                        throw e;
                    }

                    return zipFunction.applyAsByte(valueForNoneA, nextB, nextC);
                } else if (iterC.hasNext()) {
                    return zipFunction.applyAsByte(valueForNoneA, valueForNoneB, iterC.nextByte());
                } else {
                    // All inputs exhausted: this branch used to delegate to the last iterator's nextByte(), so the
                    // outcome depended on that iterator instead of always being NoSuchElementException.
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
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
        });
    }

    /**
     * Zips two byte streams into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from two streams by applying
     * the specified function to each pair of values.
     *
     * <p>The resulting stream ends when all streams run out of values. If one stream runs out
     * before the others, the specified default value is used for the exhausted stream.
     * Input streams are closed when the returned stream is closed.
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
     * so no element is lost and the later pairs are not shifted.</p>
     *
     * @param a the first ByteStream ({@code null} is treated as an empty stream)
     * @param b the second ByteStream ({@code null} is treated as an empty stream)
     * @param valueForNoneA the default value to use if the first stream is shorter
     * @param valueForNoneB the default value to use if the second stream is shorter
     * @param zipFunction the function to combine elements from both streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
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
     * Zips three byte streams into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from three streams by applying
     * the specified function to each triple of values.
     *
     * <p>The resulting stream ends when all streams run out of values. If one stream runs out
     * before the others, the specified default value is used for the exhausted stream.
     * Input streams are closed when the returned stream is closed.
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
     * on, so no element is lost and the later triples are not shifted.</p>
     *
     * @param a the first ByteStream ({@code null} is treated as an empty stream)
     * @param b the second ByteStream ({@code null} is treated as an empty stream)
     * @param c the third ByteStream ({@code null} is treated as an empty stream)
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
    public static ByteStream zip(final ByteStream a, final ByteStream b, final ByteStream c, final byte valueForNoneA, final byte valueForNoneB,
            final byte valueForNoneC, final ByteTernaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, c, () -> iterate(a), () -> iterate(b), () -> iterate(c),
                (ia, ib, ic) -> zip(ia, ib, ic, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction).onClose(newCloseHandler(Array.asList(a, b, c))));
    }

    /**
     * Zips multiple byte streams into a single stream until all of them run out of values.
     * This is a static factory method that combines elements from multiple streams by applying
     * the specified function to each array of values at the same position.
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
     * @throws IllegalStateException if any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Collection, byte[], ByteNFunction)
     */
    public static ByteStream zip(final Collection<? extends ByteStream> streams, final byte[] valuesForNone, final ByteNFunction<Byte> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        //noinspection resource
        return Stream.zip(streams, valuesForNone, zipFunction).mapToByte(UNBOX_ZIP_RESULT);
    }

    /**
     * Merges two byte arrays into a single ByteStream based on the provided nextSelector function.
     * The nextSelector function determines which element to take next from the two arrays.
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
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a ByteStream containing the merged elements from the two input arrays
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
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
     * Merges three byte arrays into a single ByteStream based on the provided nextSelector function.
     * The nextSelector function determines which element to take next from the three arrays.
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
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a ByteStream containing the merged elements from the three input arrays
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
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
     * Merges two ByteIterators into a single ByteStream based on the provided nextSelector function.
     * The nextSelector function determines which element to take next from the two iterators.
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
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a ByteStream containing the merged elements from the two input iterators
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, BiFunction)
     */
    public static ByteStream merge(final ByteIterator a, final ByteIterator b, final ByteBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        // Local class avoids capturing a/b in synthetic final fields so exhausted subtrees can be collected and pruned in O(1).
        final class MergeIterator extends ByteIteratorEx {
            private ByteIterator iterA;
            private ByteIterator iterB;
            private byte nextA = 0;
            private byte nextB = 0;
            private boolean hasNextA = false;
            private boolean hasNextB = false;

            MergeIterator(final ByteIterator iterA, final ByteIterator iterB) {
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
            public byte nextByte() throws NoSuchElementException {
                // Peek both heads before calling the selector so a throwing selector retries the same values.
                if (!hasNextA && iterA != null) {
                    if (iterA.hasNext()) {
                        nextA = iterA.nextByte();
                        hasNextA = true;
                    } else {
                        iterA = null;
                    }
                }

                if (!hasNextB && iterB != null) {
                    if (iterB.hasNext()) {
                        nextB = iterB.nextByte();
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

        return new IteratorByteStream(new MergeIterator(a, b));
    }

    /**
     * Merges three ByteIterators into a single ByteStream based on the provided nextSelector function.
     * The nextSelector function determines which element to take next from the three iterators.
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
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a ByteStream containing the merged elements from the three input iterators
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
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
     * Merges two ByteStreams into a single ByteStream based on the provided nextSelector function.
     * The nextSelector function determines which element to take next from the two streams.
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
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a ByteStream containing the merged elements from the two input streams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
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
     * Merges three ByteStreams into a single ByteStream based on the provided nextSelector function.
     * The nextSelector function determines which element to take next from the three streams.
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
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a ByteStream containing the merged elements from the three input streams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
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
     * Merges a collection of ByteStream into a single ByteStream based on the provided nextSelector function.
     * The nextSelector function determines which element to take next from the multiple streams.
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
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return a ByteStream containing the merged elements from the input ByteStreams
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws IllegalStateException if {@code streams} contains more than one stream and any of them is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Collection, BiFunction)
     */
    public static ByteStream merge(final Collection<? extends ByteStream> streams, final ByteBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        if (N.isEmpty(streams)) {
            return empty();
        }

        // The pairs are taken straight from the collection's iterator - no up-front copy: the collection must not
        // change during this call.
        Iterator<? extends ByteStream> iter = streams.iterator();
        int size = streams.size();

        if (size == 1) {
            final ByteStream stream = iter.next();
            return stream == null ? empty() : stream;
        } else if (size == 2) {
            final ByteStream a = iter.next();
            final ByteStream b;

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
        final List<ByteStream> created = new ArrayList<>(size - 1);

        try {
            while (size > 1) {
                final List<ByteStream> nextLevel = new ArrayList<>((size + 1) / 2);

                for (int i = 0; i + 1 < size; i += 2) {
                    final ByteStream a = iter.next();
                    final ByteStream b;

                    try {
                        b = iter.next();
                    } catch (final RuntimeException | Error e) {
                        closeOpenedSource(a, e);
                        throw e;
                    }

                    final ByteStream merged = merge(a, b, nextSelector);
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
     * Reserved abstract extension of {@code ByteStream}; it declares no members of its own.
     * Its only constructor is private, so it cannot be subclassed outside {@code ByteStream}
     * (and no subclass currently exists).
     */
    public abstract static class ByteStreamEx extends ByteStream {
        private ByteStreamEx(final boolean sorted, final Collection<LocalRunnable> closeHandlers) { //NOSONAR
            super(sorted, closeHandlers);
        }
    }
}
